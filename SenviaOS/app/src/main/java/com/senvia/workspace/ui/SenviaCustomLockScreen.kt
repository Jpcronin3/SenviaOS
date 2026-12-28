package com.senvia.workspace.ui

import android.app.Activity
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.app.AlertDialog
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.R
import com.senvia.workspace.audio.EngineEarActiveBus
import com.senvia.workspace.audio.EngineEarMidiEngine
import com.senvia.workspace.audio.EngineEarVdjController
import com.senvia.workspace.audio.SenviaAudioActivity
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.grove.GroveCalendarPhenology
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Snapshot of an active Android status-bar notification retained for display & interaction
 * on the SenviaOS Custom Lock Screen while preserving all native Android notification permissions.
 */
data class SenviaLockNotificationItem(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val body: String,
    val postTimeMs: Long,
    val isClearable: Boolean,
    val isOngoing: Boolean,
    val contentIntent: PendingIntent?,
)

object SenviaLockNotificationStore {
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile var items: List<SenviaLockNotificationItem> = emptyList()
        private set
    @Volatile var listenerConnected: Boolean = false
        internal set

    fun addListener(l: () -> Unit) {
        listeners.addIfAbsent(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    fun updateSnapshot(next: List<SenviaLockNotificationItem>) {
        items = next
        mainHandler.post {
            for (l in listeners) runCatching { l() }
        }
    }

    fun isNotificationAccessGranted(context: Context): Boolean {
        val enabled = runCatching {
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        }.getOrNull().orEmpty()
        val pkg = context.packageName
        return enabled.contains("$pkg/") || enabled.contains(SenviaNotificationListenerService::class.java.name)
    }

    fun openNotificationAccessSettings(context: Context) {
        runCatching {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                this.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            Toast.makeText(context, "Open Settings -> Notifications -> Notification Access -> SenviaOS", Toast.LENGTH_LONG).show()
        }
    }
}

/**
 * Android NotificationListenerService that streams live device notifications into the
 * SenviaOS Custom Lock Screen, preserving tap-to-open PendingIntents and dismiss actions.
 */
class SenviaNotificationListenerService : NotificationListenerService() {

    companion object {
        @Volatile private var activeInstance: SenviaNotificationListenerService? = null

        fun dismissNotification(key: String) {
            runCatching { activeInstance?.cancelNotification(key) }
        }

        fun requestSyncNow() {
            runCatching { activeInstance?.syncAllNotifications() }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = this
        SenviaLockNotificationStore.listenerConnected = true
        syncAllNotifications()
    }

    override fun onListenerDisconnected() {
        SenviaLockNotificationStore.listenerConnected = false
        if (activeInstance === this) activeInstance = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        syncAllNotifications()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        syncAllNotifications()
    }

    private fun syncAllNotifications() {
        val active = runCatching { this.getActiveNotifications() }.getOrNull() ?: return
        val pm = packageManager
        val list = ArrayList<SenviaLockNotificationItem>(active.size)
        for (sbn in active) {
            if (sbn.packageName == packageName && sbn.id == SenviaPersistentSystemService.NOTIF_ID) continue
            val n = sbn.notification ?: continue
            val extras = n.extras
            val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val text = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
                ?.ifBlank { null }
                ?: extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
            if (title.isBlank() && text.isBlank()) continue
            val appName = runCatching {
                val ai = pm.getApplicationInfo(sbn.packageName, 0)
                pm.getApplicationLabel(ai).toString()
            }.getOrDefault(sbn.packageName.substringAfterLast('.'))
            list.add(
                SenviaLockNotificationItem(
                    key = sbn.key,
                    packageName = sbn.packageName,
                    appLabel = appName,
                    title = title.ifBlank { appName },
                    body = text,
                    postTimeMs = sbn.postTime,
                    isClearable = sbn.isClearable,
                    isOngoing = sbn.isOngoing,
                    contentIntent = n.contentIntent,
                ),
            )
        }
        list.sortByDescending { it.postTimeMs }
        SenviaLockNotificationStore.updateSnapshot(list.take(24))
    }
}

enum class SenviaLockClockStyle(val id: String, val label: String, val sizeSp: Float) {
    DIGITAL_24H("24H", "24h Digital", 56f),
    DIGITAL_12H("12H", "12h AM/PM", 52f),
    MINIMAL_COMPACT("MINIMAL", "Minimal Compact", 38f);

    companion object {
        fun fromId(id: String?): SenviaLockClockStyle =
            values().firstOrNull { it.id == id } ?: DIGITAL_24H
    }
}

enum class SenviaLockAccentTheme(val id: String, val label: String, val primaryArgb: Int, val secondaryArgb: Int) {
    CYAN("CYAN", "Senvia Cyan", 0xFF22D3EE.toInt(), 0xFFBAE6FD.toInt()),
    GOLD("GOLD", "Amber Gold", 0xFFFACC15.toInt(), 0xFFFEF08A.toInt()),
    EMERALD("EMERALD", "Emerald Grove", 0xFF34D399.toInt(), 0xFFA7F3D0.toInt()),
    VIOLET("VIOLET", "Ultraviolet VDJ", 0xFFE879F9.toInt(), 0xFFF5D0FE.toInt()),
    ICE("ICE", "Glacier White", 0xFFF8FAFC.toInt(), 0xFFCBD5E1.toInt());

    companion object {
        fun fromId(id: String?): SenviaLockAccentTheme =
            values().firstOrNull { it.id == id } ?: CYAN
    }
}

enum class SenviaLockBackdropStyle(val id: String, val label: String) {
    WALLPAPER_SCRIM("WALLPAPER", "Wallpaper + Scrim"),
    DEEP_ABYSS("ABYSS", "Deep Abyss Gradient"),
    PURE_OLED_BLACK("OLED", "Pure OLED Black");

    companion object {
        fun fromId(id: String?): SenviaLockBackdropStyle =
            values().firstOrNull { it.id == id } ?: WALLPAPER_SCRIM
    }
}

object SenviaCustomLockScreenPrefs {
    private const val PREFS_NAME = "senvia_global_config"
    private const val KEY_CUSTOM_LOCK_ENABLED = "senvia_custom_lock_screen_enabled"
    private const val KEY_CLOCK_STYLE = "senvia_lock_clock_style"
    private const val KEY_ACCENT_THEME = "senvia_lock_accent_theme"
    private const val KEY_BACKDROP_STYLE = "senvia_lock_backdrop_style"
    private const val KEY_SHOW_DATE_SEASON = "senvia_lock_show_date_season"
    private const val KEY_SHOW_BATTERY = "senvia_lock_show_battery"
    private const val KEY_SHOW_MEDIA = "senvia_lock_show_media"
    private const val KEY_SHOW_NOTIFICATIONS = "senvia_lock_show_notifications"
    private const val KEY_SHOW_SHORTCUTS = "senvia_lock_show_shortcuts"
    private const val KEY_OWNER_GREETING = "senvia_lock_owner_greeting"
    private const val KEY_CUSTOM_WALLPAPER_URI = "senvia_lock_custom_wallpaper_uri"

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_CUSTOM_LOCK_ENABLED, false)

    fun setEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_CUSTOM_LOCK_ENABLED, enabled).apply()
        SenviaPersistentSystemService.syncServiceState(ctx.applicationContext)
    }

    fun clockStyle(ctx: Context): SenviaLockClockStyle =
        SenviaLockClockStyle.fromId(prefs(ctx).getString(KEY_CLOCK_STYLE, SenviaLockClockStyle.DIGITAL_24H.id))

    fun setClockStyle(ctx: Context, style: SenviaLockClockStyle) {
        prefs(ctx).edit().putString(KEY_CLOCK_STYLE, style.id).apply()
    }

    fun accentTheme(ctx: Context): SenviaLockAccentTheme =
        SenviaLockAccentTheme.fromId(prefs(ctx).getString(KEY_ACCENT_THEME, SenviaLockAccentTheme.CYAN.id))

    fun setAccentTheme(ctx: Context, theme: SenviaLockAccentTheme) {
        prefs(ctx).edit().putString(KEY_ACCENT_THEME, theme.id).apply()
    }

    fun backdropStyle(ctx: Context): SenviaLockBackdropStyle =
        SenviaLockBackdropStyle.fromId(prefs(ctx).getString(KEY_BACKDROP_STYLE, SenviaLockBackdropStyle.WALLPAPER_SCRIM.id))

    fun setBackdropStyle(ctx: Context, style: SenviaLockBackdropStyle) {
        prefs(ctx).edit().putString(KEY_BACKDROP_STYLE, style.id).apply()
    }

    fun showDateSeason(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_SHOW_DATE_SEASON, true)
    fun setShowDateSeason(ctx: Context, v: Boolean) { prefs(ctx).edit().putBoolean(KEY_SHOW_DATE_SEASON, v).apply() }

    fun showBattery(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_SHOW_BATTERY, true)
    fun setShowBattery(ctx: Context, v: Boolean) { prefs(ctx).edit().putBoolean(KEY_SHOW_BATTERY, v).apply() }

    fun showMediaCard(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_SHOW_MEDIA, true)
    fun setShowMediaCard(ctx: Context, v: Boolean) { prefs(ctx).edit().putBoolean(KEY_SHOW_MEDIA, v).apply() }

    fun showNotifications(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_SHOW_NOTIFICATIONS, true)
    fun setShowNotifications(ctx: Context, v: Boolean) { prefs(ctx).edit().putBoolean(KEY_SHOW_NOTIFICATIONS, v).apply() }

    fun showShortcuts(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_SHOW_SHORTCUTS, true)
    fun setShowShortcuts(ctx: Context, v: Boolean) { prefs(ctx).edit().putBoolean(KEY_SHOW_SHORTCUTS, v).apply() }

    fun ownerGreeting(ctx: Context): String = prefs(ctx).getString(KEY_OWNER_GREETING, "").orEmpty()
    fun setOwnerGreeting(ctx: Context, msg: String) {
        prefs(ctx).edit().putString(KEY_OWNER_GREETING, msg.trim().take(80)).apply()
    }

    fun customWallpaperUri(ctx: Context): String = prefs(ctx).getString(KEY_CUSTOM_WALLPAPER_URI, "").orEmpty()
    fun setCustomWallpaperUri(ctx: Context, uriStr: String) {
        prefs(ctx).edit().putString(KEY_CUSTOM_WALLPAPER_URI, uriStr.trim()).apply()
    }

    fun launchPreviewNow(context: Context) {
        val intent = Intent(context, SenviaLockScreenActivity::class.java).apply {
            this.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            this.putExtra(SenviaLockScreenActivity.EXTRA_PREVIEW_MODE, true)
        }
        context.startActivity(intent)
    }

    fun showCustomizationDialog(
        context: Context,
        onPickWallpaper: (() -> Unit)? = null,
        onChanged: () -> Unit = {},
    ) {
        val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(context)
        val sv = ScrollView(context).apply { this.setBackgroundColor(0xFF041017.toInt()) }
        val col = LinearLayout(context).apply {
            this.orientation = LinearLayout.VERTICAL
            val pad = (14 * d).roundToInt()
            this.setPadding(pad, pad, pad, pad)
        }
        sv.addView(col)

        val greetingEdit = EditText(context).apply {
            this.typeface = tf
            this.textSize = 11.5f
            this.setTextColor(0xFFF8FAFC.toInt())
            this.setHintTextColor(0xFF64748B.toInt())
            this.hint = "Optional Lock Banner / Owner Greeting..."
            this.setText(ownerGreeting(context))
            this.background = SenviaUiChrome.roundedPanel(0xFF0A1D26.toInt(), SenviaUiChrome.BORDER_TEAL, 8f * d, 1)
            val ep = (8 * d).roundToInt()
            this.setPadding(ep, ep, ep, ep)
        }

        var refreshFn: (() -> Unit)? = null
        refreshFn = {
            val savedGreeting = greetingEdit.text?.toString().orEmpty()
            col.removeAllViews()

            fun header(title: String): TextView = TextView(context).apply {
                this.typeface = tf
                this.textSize = 10.2f
                this.setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                this.text = title
                this.setPadding(0, (8 * d).roundToInt(), 0, (4 * d).roundToInt())
            }

            fun pill(lbl: String, selected: Boolean, accentCol: Int, onClick: () -> Unit): Button = Button(context).apply {
                this.text = lbl
                this.typeface = tf
                this.textSize = 9.5f
                this.setTextColor(if (selected) 0xFFF8FAFC.toInt() else 0xFF94A3B8.toInt())
                this.background = SenviaUiChrome.roundedPanel(
                    if (selected) 0xFF10333B.toInt() else 0xFF081820.toInt(),
                    if (selected) accentCol else SenviaUiChrome.BORDER_TEAL,
                    8f * d,
                    if (selected) 2 else 1,
                )
                this.minWidth = 0; this.minimumWidth = 0; this.minHeight = 0; this.minimumHeight = 0
                val ph = (8 * d).roundToInt(); val pv = (6 * d).roundToInt()
                this.setPadding(ph, pv, ph, pv)
                this.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    this.rightMargin = (4 * d).roundToInt()
                }
                this.setOnClickListener { onClick() }
            }

            col.addView(header("CLOCK FORMAT:"))
            val clkRow = LinearLayout(context).apply { this.orientation = LinearLayout.HORIZONTAL }
            val curClk = clockStyle(context)
            for (st in SenviaLockClockStyle.values()) {
                clkRow.addView(pill(st.label, curClk == st, SenviaUiChrome.PRIMARY_CYAN) {
                    setClockStyle(context, st)
                    refreshFn?.invoke()
                })
            }
            col.addView(clkRow)

            col.addView(header("ACCENT THEME:"))
            val accRow = LinearLayout(context).apply { this.orientation = LinearLayout.HORIZONTAL }
            val curAcc = accentTheme(context)
            for (th in SenviaLockAccentTheme.values()) {
                accRow.addView(pill(th.id, curAcc == th, th.primaryArgb) {
                    setAccentTheme(context, th)
                    refreshFn?.invoke()
                })
            }
            col.addView(accRow)

            col.addView(header("BACKDROP STYLE:"))
            val bgRow = LinearLayout(context).apply { this.orientation = LinearLayout.HORIZONTAL }
            val curBg = backdropStyle(context)
            for (bg in SenviaLockBackdropStyle.values()) {
                bgRow.addView(pill(bg.label, curBg == bg, SenviaUiChrome.ACCENT_GOLD) {
                    setBackdropStyle(context, bg)
                    refreshFn?.invoke()
                })
            }
            col.addView(bgRow)

            if (onPickWallpaper != null) {
                val hasCustomWp = customWallpaperUri(context).isNotBlank()
                val wpRow = LinearLayout(context).apply {
                    this.orientation = LinearLayout.HORIZONTAL
                    this.setPadding(0, (6 * d).roundToInt(), 0, 0)
                }
                wpRow.addView(pill(if (hasCustomWp) "🖼 Change Gallery Wallpaper" else "🖼 Pick Gallery Wallpaper", hasCustomWp, SenviaUiChrome.PRIMARY_CYAN) {
                    setBackdropStyle(context, SenviaLockBackdropStyle.WALLPAPER_SCRIM)
                    onPickWallpaper.invoke()
                })
                if (hasCustomWp) {
                    wpRow.addView(pill("↺ Default Wallpaper", false, SenviaUiChrome.BORDER_TEAL) {
                        setCustomWallpaperUri(context, "")
                        Toast.makeText(context, "Restored default Senvia lock wallpaper", Toast.LENGTH_SHORT).show()
                        refreshFn?.invoke()
                    })
                }
                col.addView(wpRow)
            }

            col.addView(header("OWNER BANNER / GREETING:"))
            greetingEdit.setText(savedGreeting)
            col.addView(greetingEdit)

            col.addView(header("LOCK SCREEN WIDGET VISIBILITY:"))
            fun addToggle(label: String, initial: Boolean, onToggle: (Boolean) -> Unit) {
                col.addView(Switch(context).apply {
                    this.text = label
                    this.typeface = tf
                    this.textSize = 10.6f
                    this.setTextColor(SenviaUiChrome.TEXT_ICE)
                    this.isChecked = initial
                    this.setPadding(4, (5 * d).roundToInt(), 4, (5 * d).roundToInt())
                    this.setOnCheckedChangeListener { _, checked -> onToggle(checked) }
                })
            }
            addToggle("Show Date & Real-Calendar Sanctuary Season", showDateSeason(context)) { setShowDateSeason(context, it) }
            addToggle("Show Battery Level & Charging Icon", showBattery(context)) { setShowBattery(context, it) }
            addToggle("Show Persistent Media / VDJ Controls Card", showMediaCard(context)) { setShowMediaCard(context, it) }
            addToggle("Show Retained Android Notifications", showNotifications(context)) { setShowNotifications(context, it) }
            addToggle("Show Bottom Phone & Camera Shortcuts", showShortcuts(context)) { setShowShortcuts(context, it) }
        }
        refreshFn?.invoke()

        AlertDialog.Builder(context)
            .setTitle("🎨 Customize Senvia Lock Screen")
            .setView(sv)
            .setPositiveButton("Save & Preview") { _, _ ->
                setOwnerGreeting(context, greetingEdit.text?.toString().orEmpty())
                onChanged()
                launchPreviewNow(context)
            }
            .setNeutralButton("Save Only") { _, _ ->
                setOwnerGreeting(context, greetingEdit.text?.toString().orEmpty())
                onChanged()
                Toast.makeText(context, "Lock screen customization saved", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}

/**
 * Unified Persistent Foreground Service for SenviaOS:
 *  1. Keeps persistent VDJ Mixer, Media Player, and MIDI Sequencer playback alive when the screen
 *     locks or switches apps, exposing live Android notification controls (Pause/Resume/Stop).
 *  2. When Custom Lock Screen Replacement is enabled, listens to `ACTION_SCREEN_ON` / `ACTION_SCREEN_OFF`
 *     to present `SenviaLockScreenActivity` over the lock screen while preserving full Android
 *     Keyguard security (PIN/Pattern/Biometrics) and all Android notifications.
 */
class SenviaPersistentSystemService : Service() {

    companion object {
        const val CHANNEL_ID = "senvia_persistent_media_lock"
        const val NOTIF_ID = 7708
        const val ACTION_SYNC = "com.senvia.workspace.action.SYNC_PERSISTENT"
        const val ACTION_MEDIA_TOGGLE = "com.senvia.workspace.action.MEDIA_TOGGLE"
        const val ACTION_MEDIA_STOP = "com.senvia.workspace.action.MEDIA_STOP"

        @Volatile var isRunning: Boolean = false
            private set

        fun syncServiceState(context: Context) {
            val appCtx = context.applicationContext
            val needLock = SenviaCustomLockScreenPrefs.isEnabled(appCtx)
            val needMedia = EngineEarActiveBus.vdjInUse || EngineEarActiveBus.midiInUse || EngineEarActiveBus.recorderInUse
            if (!needLock && !needMedia) {
                if (isRunning) {
                    runCatching { appCtx.stopService(Intent(appCtx, SenviaPersistentSystemService::class.java)) }
                }
                return
            }
            val intent = Intent(appCtx, SenviaPersistentSystemService::class.java).apply {
                this.action = ACTION_SYNC
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appCtx.startForegroundService(intent)
                } else {
                    appCtx.startService(intent)
                }
            }
        }
    }

    private var screenReceiverRegistered = false
    private val busRefreshFn: () -> Unit = { updateForegroundNotification() }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent?) {
            val action = intent?.action ?: return
            if (!SenviaCustomLockScreenPrefs.isEnabled(ctx)) return
            if (action == Intent.ACTION_SCREEN_OFF || action == Intent.ACTION_SCREEN_ON) {
                val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                val locked = (km?.isKeyguardLocked == true) || (action == Intent.ACTION_SCREEN_OFF)
                if (locked) {
                    SenviaNotificationListenerService.requestSyncNow()
                    val lockIntent = Intent(ctx, SenviaLockScreenActivity::class.java).apply {
                        this.addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                Intent.FLAG_ACTIVITY_NO_ANIMATION,
                        )
                    }
                    runCatching { ctx.startActivity(lockIntent) }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        ensureNotificationChannel()
        EngineEarActiveBus.addListener(busRefreshFn)
        registerScreenReceiverIfNeeded()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_MEDIA_TOGGLE -> {
                if (EngineEarActiveBus.vdjInUse) {
                    EngineEarVdjController.togglePauseResumeAllActive()
                }
            }
            ACTION_MEDIA_STOP -> {
                if (EngineEarActiveBus.vdjInUse) EngineEarVdjController.stopAllDecks()
                if (EngineEarActiveBus.midiInUse) EngineEarMidiEngine.stopSequencerAndPad()
            }
        }

        val needLock = SenviaCustomLockScreenPrefs.isEnabled(this)
        val needMedia = EngineEarActiveBus.vdjInUse || EngineEarActiveBus.midiInUse || EngineEarActiveBus.recorderInUse
        if (!needLock && !needMedia) {
            this.stopForeground(Service.STOP_FOREGROUND_REMOVE)
            this.stopSelf()
            return Service.START_NOT_STICKY
        }

        val notif = buildForegroundNotification(needLock, needMedia)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val fgsType = if (needMedia) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            runCatching { this.startForeground(NOTIF_ID, notif, fgsType) }
                .onFailure { this.startForeground(NOTIF_ID, notif) }
        } else {
            this.startForeground(NOTIF_ID, notif)
        }
        return Service.START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        EngineEarActiveBus.removeListener(busRefreshFn)
        if (screenReceiverRegistered) {
            runCatching { this.unregisterReceiver(screenReceiver) }
            screenReceiverRegistered = false
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun registerScreenReceiverIfNeeded() {
        if (screenReceiverRegistered) return
        val filter = IntentFilter().apply {
            this.addAction(Intent.ACTION_SCREEN_OFF)
            this.addAction(Intent.ACTION_SCREEN_ON)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                this.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                this.registerReceiver(screenReceiver, filter)
            }
            screenReceiverRegistered = true
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = this.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val ch = NotificationChannel(
                CHANNEL_ID,
                "SenviaOS Persistent Audio & Lock Screen",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                this.description = "Keeps VDJ Mixer / Audio playback persistent and powers SenviaOS Lock Screen."
                this.setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun updateForegroundNotification() {
        val needLock = SenviaCustomLockScreenPrefs.isEnabled(this)
        val needMedia = EngineEarActiveBus.vdjInUse || EngineEarActiveBus.midiInUse || EngineEarActiveBus.recorderInUse
        if (!needLock && !needMedia) {
            this.stopForeground(Service.STOP_FOREGROUND_REMOVE)
            this.stopSelf()
            return
        }
        val nm = this.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.notify(NOTIF_ID, buildForegroundNotification(needLock, needMedia))
    }

    private fun buildForegroundNotification(needLock: Boolean, needMedia: Boolean): Notification {
        val title = when {
            EngineEarActiveBus.vdjInUse -> "SenviaOS VDJ Mixer Active"
            EngineEarActiveBus.midiInUse -> "SenviaOS MIDI Workstation Active"
            EngineEarActiveBus.recorderInUse -> "SenviaOS Audio Recorder Active"
            else -> "SenviaOS Sovereign Lock Screen Ready"
        }
        val body = buildString {
            if (EngineEarActiveBus.vdjInUse) append("VDJ: ").append(EngineEarActiveBus.vdjStatus)
            else if (EngineEarActiveBus.midiInUse) append("MIDI: ").append(EngineEarActiveBus.midiStatus)
            else if (EngineEarActiveBus.recorderInUse) append("REC: ").append(EngineEarActiveBus.recorderStatus)
            if (needLock) {
                if (isNotEmpty()) append(" • ")
                append("Custom Lock Screen ON")
            }
        }
        val openIntent = Intent(this, SenviaAudioActivity::class.java).apply {
            this.putExtra("senvia.ear_focus", if (EngineEarActiveBus.vdjInUse) EngineEarActiveBus.MOD_VDJ else EngineEarActiveBus.MOD_MIDI)
            this.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        val openPi = PendingIntent.getActivity(
            this, 101, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        builder.setSmallIcon(R.drawable.ic_qs_senvia_ai)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setContentIntent(openPi)

        if (needMedia) {
            val togglePi = PendingIntent.getService(
                this, 102,
                Intent(this, SenviaPersistentSystemService::class.java).setAction(ACTION_MEDIA_TOGGLE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val stopPi = PendingIntent.getService(
                this, 103,
                Intent(this, SenviaPersistentSystemService::class.java).setAction(ACTION_MEDIA_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val playing = EngineEarVdjController.deckAPlaying || EngineEarVdjController.deckBPlaying || EngineEarVdjController.beatChop.remixLoopActive
            builder.addAction(
                Notification.Action.Builder(null, if (playing) "Pause" else "Play", togglePi).build(),
            )
            builder.addAction(
                Notification.Action.Builder(null, "Stop", stopPi).build(),
            )
        }
        return builder.build()
    }
}

/**
 * Full-Screen SenviaOS Custom Lock Screen Activity.
 *  - Shows over the lock screen (`showWhenLocked = true`, `turnScreenOn = true`)
 *  - Displays live clock, real-calendar Sanctuary season, battery telemetry, persistent VDJ/Media
 *    controls, and all live Android notifications from `SenviaNotificationListenerService`.
 *  - Unlocks through `KeyguardManager.requestDismissKeyguard()` so Android's PIN/Pattern/Biometric
 *    security & system permissions remain 100% intact.
 */
class SenviaLockScreenActivity : Activity() {

    companion object {
        const val EXTRA_PREVIEW_MODE = "senvia.lock_preview_mode"
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private var isPreviewMode: Boolean = false
    private var dragStartY: Float = 0f

    private lateinit var clockTv: TextView
    private lateinit var dateAndStatusTv: TextView
    private lateinit var mediaSlot: LinearLayout
    private lateinit var notifContainer: LinearLayout
    private lateinit var unlockHintTv: TextView

    private val timeFmt24 = SimpleDateFormat("HH:mm", Locale.US)
    private val timeFmt12 = SimpleDateFormat("h:mm a", Locale.US)
    private val dateFmt = SimpleDateFormat("EEEE, MMM d", Locale.US)
    private val notifTimeFmt = SimpleDateFormat("HH:mm", Locale.US)

    private val notifListener: () -> Unit = { rebuildNotificationsUi() }
    private val mediaListener: () -> Unit = { rebuildMediaSlotUi() }
    private val clockTicker = object : Runnable {
        override fun run() {
            updateClockAndStatus()
            uiHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isPreviewMode = intent?.getBooleanExtra(EXTRA_PREVIEW_MODE, false) == true

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            this.setShowWhenLocked(true)
            this.setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        SenviaUiChrome.applyImmersiveSystemBars(this)
        buildLockScreenUi()
    }

    override fun onResume() {
        super.onResume()
        SenviaLockNotificationStore.addListener(notifListener)
        EngineEarActiveBus.addListener(mediaListener)
        SenviaNotificationListenerService.requestSyncNow()
        updateClockAndStatus()
        rebuildMediaSlotUi()
        rebuildNotificationsUi()
        uiHandler.removeCallbacks(clockTicker)
        uiHandler.post(clockTicker)
    }

    override fun onPause() {
        uiHandler.removeCallbacks(clockTicker)
        SenviaLockNotificationStore.removeListener(notifListener)
        EngineEarActiveBus.removeListener(mediaListener)
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (isPreviewMode) {
            finish()
        }
    }

    private fun buildLockScreenUi() {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(this)
        val clkStyle = SenviaCustomLockScreenPrefs.clockStyle(this)
        val accent = SenviaCustomLockScreenPrefs.accentTheme(this)
        val backdrop = SenviaCustomLockScreenPrefs.backdropStyle(this)
        val customGreeting = SenviaCustomLockScreenPrefs.ownerGreeting(this)
        val showShortcuts = SenviaCustomLockScreenPrefs.showShortcuts(this)

        val root = FrameLayout(this).apply {
            this.setBackgroundColor(if (backdrop == SenviaLockBackdropStyle.PURE_OLED_BLACK) 0xFF000000.toInt() else 0xFF030B10.toInt())
        }

        // Configurable Backdrop: Wallpaper + Scrim (supports custom gallery image URI!), Deep Abyss Gradient, or Pure OLED Black
        if (backdrop == SenviaLockBackdropStyle.WALLPAPER_SCRIM) {
            val hostLockAct: Activity = this
            val customUriStr = SenviaCustomLockScreenPrefs.customWallpaperUri(this)
            val bgImg = ImageView(this).apply {
                this.scaleType = ImageView.ScaleType.CENTER_CROP
                this.alpha = 0.48f
                var loadedCustom = false
                if (customUriStr.isNotBlank()) {
                    runCatching {
                        val uri = Uri.parse(customUriStr)
                        val dm = hostLockAct.resources.displayMetrics
                        val bounds = BitmapFactory.Options().apply { this.inJustDecodeBounds = true }
                        hostLockAct.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                        val reqW = dm.widthPixels.coerceAtLeast(720)
                        val reqH = dm.heightPixels.coerceAtLeast(1280)
                        var sample = 1
                        while (bounds.outWidth / sample > reqW * 2 || bounds.outHeight / sample > reqH * 2) {
                            sample *= 2
                        }
                        val decOpts = BitmapFactory.Options().apply { this.inSampleSize = sample }
                        val bmp = hostLockAct.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decOpts) }
                        if (bmp != null) {
                            this.setImageBitmap(bmp)
                            loadedCustom = true
                        }
                    }
                }
                if (!loadedCustom) {
                    runCatching { this.setImageResource(R.drawable.senvia_lock_wallpaper) }
                }
            }
            root.addView(bgImg, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val scrim = View(this).apply {
                this.background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0xAA030D14.toInt(), 0x7705151E.toInt(), 0xDD02090D.toInt()),
                )
            }
            root.addView(scrim, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        } else if (backdrop == SenviaLockBackdropStyle.DEEP_ABYSS) {
            val abyss = View(this).apply {
                this.background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0xFF020810.toInt(), 0xFF071A26.toInt(), 0xFF02060B.toInt()),
                )
            }
            root.addView(abyss, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        val mainCol = LinearLayout(this).apply {
            this.orientation = LinearLayout.VERTICAL
            this.gravity = Gravity.CENTER_HORIZONTAL
            val padH = (18 * d).roundToInt()
            this.setPadding(padH, (36 * d).roundToInt(), padH, (20 * d).roundToInt())
        }

        // Top Header: Sovereign Badge + Security State + Optional Custom Greeting
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val secureLock = km?.isKeyguardSecure == true
        mainCol.addView(
            TextView(this).apply {
                this.typeface = tf
                this.textSize = 10.2f
                this.setTextColor(accent.primaryArgb)
                this.gravity = Gravity.CENTER
                this.text = if (customGreeting.isNotBlank()) {
                    "✦ $customGreeting"
                } else if (secureLock) {
                    "🛡 SENVIA OS // SECURE KEYGUARD PROTECTED"
                } else {
                    "✦ SENVIA OS // SOVEREIGN LOCK SCREEN"
                }
            },
        )

        // Hero Clock (Respects 24H / 12H AM-PM / Minimal Compact size!)
        clockTv = TextView(this).apply {
            this.typeface = tf
            this.textSize = clkStyle.sizeSp
            this.setTextColor(0xFFF8FAFC.toInt())
            this.gravity = Gravity.CENTER
            this.setPadding(0, (4 * d).roundToInt(), 0, 0)
        }
        mainCol.addView(clockTv)

        dateAndStatusTv = TextView(this).apply {
            this.typeface = tf
            this.textSize = 11.4f
            this.setTextColor(accent.secondaryArgb)
            this.gravity = Gravity.CENTER
            this.setPadding(0, 0, 0, (12 * d).roundToInt())
        }
        mainCol.addView(dateAndStatusTv)

        // Persistent Media / VDJ Controls Card
        mediaSlot = LinearLayout(this).apply {
            this.orientation = LinearLayout.VERTICAL
            this.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                this.bottomMargin = (10 * d).roundToInt()
            }
        }
        mainCol.addView(mediaSlot)

        // Scrollable Retained Android Notifications List
        val notifScroll = ScrollView(this).apply {
            this.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            this.isVerticalScrollBarEnabled = false
        }
        notifContainer = LinearLayout(this).apply {
            this.orientation = LinearLayout.VERTICAL
        }
        notifScroll.addView(notifContainer)
        mainCol.addView(notifScroll)

        // Bottom Swipe-Up / Tap-to-Unlock Dock + Optional Quick Shortcuts (Phone & Camera)
        val bottomDock = LinearLayout(this).apply {
            this.orientation = LinearLayout.HORIZONTAL
            this.gravity = Gravity.CENTER_VERTICAL
            this.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                this.topMargin = (10 * d).roundToInt()
            }
        }
        val hostAct: Activity = this
        val phoneBtn = lockShortcutBtn("📞", tf, d) {
            unlockThenRun {
                runCatching { hostAct.startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        }
        unlockHintTv = TextView(this).apply {
            this.typeface = tf
            this.textSize = 11.5f
            this.setTextColor(accent.primaryArgb)
            this.gravity = Gravity.CENTER
            this.text = if (isPreviewMode) "▲ Swipe Up or Tap to Exit Preview" else if (secureLock) "🔓 Swipe Up or Tap to Unlock (PIN/Biometric)" else "▲ Swipe Up or Tap to Unlock"
            this.background = SenviaUiChrome.roundedPanel(0xAA0A2029.toInt(), accent.primaryArgb, 20f * d, 1)
            val ph = (14 * d).roundToInt()
            val pv = (12 * d).roundToInt()
            this.setPadding(ph, pv, ph, pv)
            this.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                this.leftMargin = (8 * d).roundToInt()
                this.rightMargin = (8 * d).roundToInt()
            }
            this.setOnClickListener { requestSystemUnlock(null) }
        }
        val camBtn = lockShortcutBtn("📷", tf, d) {
            runCatching {
                hostAct.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure {
                unlockThenRun {
                    runCatching { hostAct.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            }
        }
        if (showShortcuts) bottomDock.addView(phoneBtn)
        bottomDock.addView(unlockHintTv)
        if (showShortcuts) bottomDock.addView(camBtn)
        mainCol.addView(bottomDock)

        root.addView(mainCol, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Global swipe-up unlock gesture on the root lock surface
        root.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dragStartY = ev.rawY; false }
                MotionEvent.ACTION_UP -> {
                    val dy = dragStartY - ev.rawY
                    if (dy > 95f * d) {
                        requestSystemUnlock(null)
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }
        setContentView(root)
    }

    private fun lockShortcutBtn(lbl: String, tf: android.graphics.Typeface, d: Float, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = lbl
            this.typeface = tf
            this.textSize = 16f
            this.setTextColor(0xFFF8FAFC.toInt())
            this.background = SenviaUiChrome.roundedPanel(0xAA0C222B.toInt(), SenviaUiChrome.BORDER_TEAL, 22f * d, 1)
            this.minWidth = 0; this.minimumWidth = 0
            this.minHeight = 0; this.minimumHeight = 0
            val sz = (44 * d).roundToInt()
            this.layoutParams = LinearLayout.LayoutParams(sz, sz)
            this.setOnClickListener { onClick() }
        }

    private fun updateClockAndStatus() {
        val now = Date()
        val clkStyle = SenviaCustomLockScreenPrefs.clockStyle(this)
        clockTv.text = if (clkStyle == SenviaLockClockStyle.DIGITAL_12H) timeFmt12.format(now) else timeFmt24.format(now)
        val showDate = SenviaCustomLockScreenPrefs.showDateSeason(this)
        val showBatt = SenviaCustomLockScreenPrefs.showBattery(this)
        val parts = ArrayList<String>(3)
        if (showDate) {
            val doy = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
            val phen = GroveCalendarPhenology.evaluate(doy)
            parts.add(dateFmt.format(now))
            parts.add(phen.season.label)
        }
        if (showBatt) {
            val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
            val charging = bm?.isCharging == true
            if (pct != null) parts.add("${if (charging) "⚡" else "🔋"} $pct%")
        }
        dateAndStatusTv.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
        dateAndStatusTv.text = parts.joinToString(" • ")
    }

    private fun rebuildMediaSlotUi() {
        mediaSlot.removeAllViews()
        if (!SenviaCustomLockScreenPrefs.showMediaCard(this)) return
        if (!EngineEarActiveBus.vdjInUse && !EngineEarActiveBus.midiInUse) return
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(this)
        val isVdj = EngineEarActiveBus.vdjInUse
        val card = LinearLayout(this).apply {
            this.orientation = LinearLayout.VERTICAL
            this.background = SenviaUiChrome.roundedPanel(
                if (isVdj) 0xDD1A0D28.toInt() else 0xDD092028.toInt(),
                if (isVdj) 0xFFE879F9.toInt() else SenviaUiChrome.PRIMARY_CYAN,
                14f * d,
                1,
            )
            val p = (10 * d).roundToInt()
            this.setPadding(p, (8 * d).roundToInt(), p, (8 * d).roundToInt())
        }
        val topRow = LinearLayout(this).apply {
            this.orientation = LinearLayout.HORIZONTAL
            this.gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(
            TextView(this).apply {
                this.typeface = tf
                this.textSize = 10.6f
                this.setTextColor(0xFFF8FAFC.toInt())
                this.text = if (isVdj) "🎛 VDJ: ${EngineEarActiveBus.vdjStatus}" else "🎹 MIDI: ${EngineEarActiveBus.midiStatus}"
                this.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        fun mediaChipBtn(lbl: String, fillCol: Int, strokeCol: Int, wDp: Int, onTap: () -> Unit): Button = Button(this).apply {
            this.text = lbl
            this.typeface = tf
            this.textSize = 11f
            this.setTextColor(0xFFF8FAFC.toInt())
            this.background = SenviaUiChrome.roundedPanel(fillCol, strokeCol, 8f * d, 1)
            this.minWidth = 0; this.minimumWidth = 0; this.minHeight = 0; this.minimumHeight = 0
            this.layoutParams = LinearLayout.LayoutParams((wDp * d).roundToInt(), (30 * d).roundToInt()).apply { this.rightMargin = (4 * d).roundToInt() }
            this.setOnClickListener { onTap() }
        }
        if (isVdj) {
            val playing = EngineEarVdjController.deckAPlaying || EngineEarVdjController.deckBPlaying || EngineEarVdjController.beatChop.remixLoopActive
            topRow.addView(mediaChipBtn("◀", 0xFF2E1065.toInt(), 0xFFC084FC.toInt(), 32) {
                EngineEarVdjController.skipActiveDecksByMs(-8_000L)
            })
            topRow.addView(mediaChipBtn(if (playing) "⏸" else "▶", 0xFF3B0764.toInt(), 0xFFE879F9.toInt(), 36) {
                EngineEarVdjController.togglePauseResumeAllActive()
            })
            topRow.addView(mediaChipBtn("▶|", 0xFF2E1065.toInt(), 0xFFC084FC.toInt(), 32) {
                EngineEarVdjController.skipActiveDecksByMs(8_000L)
            })
        }
        topRow.addView(
            Button(this).apply {
                this.text = "■"
                this.typeface = tf
                this.setTextColor(0xFFFECACA.toInt())
                this.background = SenviaUiChrome.roundedPanel(0xFF4C0519.toInt(), 0xFFF43F5E.toInt(), 8f * d, 1)
                this.minWidth = 0; this.minimumWidth = 0; this.minHeight = 0; this.minimumHeight = 0
                this.layoutParams = LinearLayout.LayoutParams((32 * d).roundToInt(), (30 * d).roundToInt())
                this.setOnClickListener {
                    if (isVdj) EngineEarVdjController.stopAllDecks() else EngineEarMidiEngine.stopSequencerAndPad()
                }
            },
        )
        card.addView(topRow)

        // Compact Lock Screen VDJ Crossfader (A ━━●━━ B) when VDJ Mixer is active!
        if (isVdj) {
            val xfRow = LinearLayout(this).apply {
                this.orientation = LinearLayout.HORIZONTAL
                this.gravity = Gravity.CENTER_VERTICAL
                this.setPadding(0, (6 * d).roundToInt(), 0, 0)
            }
            xfRow.addView(
                TextView(this).apply {
                    this.typeface = tf; this.textSize = 9.5f; this.setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                    this.text = "A"
                },
            )
            xfRow.addView(
                SeekBar(this).apply {
                    this.max = 100
                    this.progress = (EngineEarVdjController.crossfader01 * 100f).roundToInt().coerceIn(0, 100)
                    this.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        this.leftMargin = (6 * d).roundToInt()
                        this.rightMargin = (6 * d).roundToInt()
                    }
                    this.setOnSeekBarChangeListener(
                        object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                                if (!fromUser) return
                                EngineEarVdjController.crossfader01 = (progress / 100f).coerceIn(0f, 1f)
                                EngineEarVdjController.applyPersistentDeckAudioGains()
                                EngineEarVdjController.pushPersistentYouTubeMixState()
                            }
                            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                        },
                    )
                },
            )
            xfRow.addView(
                TextView(this).apply {
                    this.typeface = tf; this.textSize = 9.5f; this.setTextColor(SenviaUiChrome.ACCENT_GOLD)
                    this.text = "B"
                },
            )
            card.addView(xfRow)
        }
        mediaSlot.addView(card)
    }

    private fun rebuildNotificationsUi() {
        notifContainer.removeAllViews()
        if (!SenviaCustomLockScreenPrefs.showNotifications(this)) return
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(this)

        if (!SenviaLockNotificationStore.isNotificationAccessGranted(this)) {
            val promptCard = LinearLayout(this).apply {
                this.orientation = LinearLayout.VERTICAL
                this.background = SenviaUiChrome.roundedPanel(0xCC0A1C24.toInt(), SenviaUiChrome.ACCENT_GOLD, 12f * d, 1)
                val p = (12 * d).roundToInt()
                this.setPadding(p, p, p, p)
            }
            promptCard.addView(
                TextView(this).apply {
                    this.typeface = tf
                    this.textSize = 11f
                    this.setTextColor(0xFFFEF08A.toInt())
                    this.text = "🔔 Notification Access Not Yet Granted\nGrant Android Notification Listener permission so all calls, messages & app alerts appear right here on your Senvia Lock Screen."
                },
            )
            promptCard.addView(
                Button(this).apply {
                    this.text = "Grant Notification Access"
                    this.typeface = tf
                    this.isAllCaps = false
                    this.setTextColor(0xFFF8FAFC.toInt())
                    this.background = SenviaUiChrome.roundedPanel(0xFF14532D.toInt(), 0xFF22C55E.toInt(), 10f * d, 1)
                    this.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        this.topMargin = (8 * d).roundToInt()
                    }
                    this.setOnClickListener {
                        unlockThenRun { SenviaLockNotificationStore.openNotificationAccessSettings(this@SenviaLockScreenActivity) }
                    }
                },
            )
            notifContainer.addView(promptCard)
            return
        }

        val items = SenviaLockNotificationStore.items
        if (items.isEmpty()) {
            notifContainer.addView(
                TextView(this).apply {
                    this.typeface = tf
                    this.textSize = 10.6f
                    this.setTextColor(0x9994A3B8.toInt())
                    this.gravity = Gravity.CENTER
                    this.text = "No unread notifications • All Android notification permissions retained"
                    this.setPadding(0, (16 * d).roundToInt(), 0, (8 * d).roundToInt())
                },
            )
            return
        }

        for (item in items) {
            val card = LinearLayout(this).apply {
                this.orientation = LinearLayout.HORIZONTAL
                this.gravity = Gravity.CENTER_VERTICAL
                this.background = SenviaUiChrome.roundedPanel(0xCC071922.toInt(), SenviaUiChrome.BORDER_TEAL, 12f * d, 1)
                val p = (10 * d).roundToInt()
                this.setPadding(p, (8 * d).roundToInt(), p, (8 * d).roundToInt())
                this.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    this.bottomMargin = (6 * d).roundToInt()
                }
            }
            val textCol = LinearLayout(this).apply {
                this.orientation = LinearLayout.VERTICAL
                this.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(
                TextView(this).apply {
                    this.typeface = tf
                    this.textSize = 9.4f
                    this.setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                    this.text = "${item.appLabel} • ${notifTimeFmt.format(Date(item.postTimeMs))}"
                },
            )
            textCol.addView(
                TextView(this).apply {
                    this.typeface = tf
                    this.textSize = 11.4f
                    this.setTextColor(0xFFF8FAFC.toInt())
                    this.text = item.title
                    this.maxLines = 1
                },
            )
            if (item.body.isNotBlank()) {
                textCol.addView(
                    TextView(this).apply {
                        this.typeface = tf
                        this.textSize = 10.2f
                        this.setTextColor(0xFFCBD5E1.toInt())
                        this.text = item.body
                        this.maxLines = 2
                    },
                )
            }
            textCol.setOnClickListener {
                val pi = item.contentIntent
                if (pi != null) {
                    unlockThenRun {
                        runCatching { pi.send() }
                    }
                } else {
                    requestSystemUnlock(null)
                }
            }
            card.addView(textCol)
            if (item.isClearable) {
                card.addView(
                    Button(this).apply {
                        this.text = "✕"
                        this.typeface = tf
                        this.textSize = 10f
                        this.setTextColor(0xFF94A3B8.toInt())
                        this.background = SenviaUiChrome.roundedPanel(0xFF0E232C.toInt(), SenviaUiChrome.BORDER_TEAL, 8f * d, 1)
                        this.minWidth = 0; this.minimumWidth = 0; this.minHeight = 0; this.minimumHeight = 0
                        this.layoutParams = LinearLayout.LayoutParams((30 * d).roundToInt(), (28 * d).roundToInt()).apply {
                            this.leftMargin = (6 * d).roundToInt()
                        }
                        this.setOnClickListener { SenviaNotificationListenerService.dismissNotification(item.key) }
                    },
                )
            }
            notifContainer.addView(card)
        }
    }

    private fun unlockThenRun(action: () -> Unit) {
        requestSystemUnlock(action)
    }

    private fun requestSystemUnlock(afterUnlock: (() -> Unit)?) {
        if (isPreviewMode) {
            finish()
            afterUnlock?.invoke()
            return
        }
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km != null && km.isKeyguardLocked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            km.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        finish()
                        afterUnlock?.invoke()
                    }
                    override fun onDismissCancelled() {
                        // User cancelled PIN/biometric prompt — remain safely locked!
                    }
                    override fun onDismissError() {
                        finish()
                    }
                },
            )
        } else {
            finish()
            afterUnlock?.invoke()
        }
    }
}
