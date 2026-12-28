package com.senvia.workspace.ui

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.MotionEvent
import android.widget.FrameLayout
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.telecom.TelecomManager
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.senvia.workspace.config.SenviaAppVersion
import com.senvia.workspace.config.SenviaHardwareProfileManager
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.keypad.KeypadAlphabetEngine
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Intuitive Homepage & Phone Dialer Guided Introduction, Preferred Home/Phone Role Concierge,
 * and Grouped Runtime Permissions Manager (`SenviaPreferredAppsAndPermissionsManager` +
 * `SenviaDialerAndRolesConciergeOverlay`).
 */
object SenviaPreferredAppsAndPermissionsManager {

    private const val PREFS_ONBOARD = "senvia_dialer_roles_onboarding"
    private const val KEY_DIALER_INTRO_SEEN = "dialer_intro_seen_v1"
    private const val KEY_HOME_WELCOME_SEEN = "home_roles_welcome_seen_v1"

    const val REQ_ROLE_HOME = 7201
    const val REQ_ROLE_DIALER = 7202
    const val REQ_PERMS_BUNDLE = 7205

    enum class PermissionSuite(
        val title: String,
        val subtitle: String,
    ) {
        PHONE_CONTACTS_SMS(
            "📞 Phone, Call Log, Contacts & SMS",
            "Direct cellular dialing, in-call answer/hangup, T9 contact matching & SMS threads",
        ),
        VOICE_EAR_CAMERA(
            "🎙 Engine Ear, Voice Commands & ARK-64 Camera",
            "Live acoustic DSP, offline speech command inference & 720p/1080p ARK-64 optical stickers",
        ),
        BLUETOOTH_OBD_LOCATION(
            "🏎 Bluetooth OBD-II & Local Weather/Telemetry",
            "ELM327 Bluetooth telemetry auto-connect, DTC scanner & regional NOAA positioning",
        ),
        WORKSPACE_MEDIA_FILES(
            "📂 Media, Music, Documents & Workspace Files",
            "Lossless audio/MIDI library, ARK-64 universal file encoding & offline heritage scrolls",
        );

        fun permissionsForSdk(): List<String> = when (this) {
            PHONE_CONTACTS_SMS -> {
                val list = ArrayList<String>()
                list.add(Manifest.permission.CALL_PHONE)
                list.add(Manifest.permission.READ_PHONE_STATE)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    list.add(Manifest.permission.ANSWER_PHONE_CALLS)
                }
                list.add(Manifest.permission.READ_CALL_LOG)
                list.add(Manifest.permission.READ_CONTACTS)
                list.add(Manifest.permission.WRITE_CONTACTS)
                list.add(Manifest.permission.SEND_SMS)
                list.add(Manifest.permission.READ_SMS)
                list.add(Manifest.permission.RECEIVE_SMS)
                list
            }
            VOICE_EAR_CAMERA -> listOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.CAMERA,
            )
            BLUETOOTH_OBD_LOCATION -> {
                val list = ArrayList<String>()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    list.add(Manifest.permission.BLUETOOTH_CONNECT)
                    list.add(Manifest.permission.BLUETOOTH_SCAN)
                } else {
                    list.add(Manifest.permission.BLUETOOTH)
                    list.add(Manifest.permission.BLUETOOTH_ADMIN)
                }
                list.add(Manifest.permission.ACCESS_FINE_LOCATION)
                list.add(Manifest.permission.ACCESS_COARSE_LOCATION)
                list
            }
            WORKSPACE_MEDIA_FILES -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    listOf(
                        Manifest.permission.READ_MEDIA_AUDIO,
                        Manifest.permission.READ_MEDIA_IMAGES,
                        Manifest.permission.READ_MEDIA_VIDEO,
                    )
                } else {
                    listOf(
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    )
                }
            }
        }
    }

    data class DialerStepCard(
        val stepBadge: String,
        val headline: String,
        val body: String,
        val quickTip: String,
    )

    val DIALER_INTRO_CARDS: List<DialerStepCard> = listOf(
        DialerStepCard(
            stepBadge = "STEP 1 OF 4 • HOMEPAGE SLIDE-UP DIALER",
            headline = "Instant Canopy Phone Dialer — Always One Swipe Away",
            body = "Swipe up from the bottom Canopy edge (or tap KEYPAD) to reveal the tactile 3x4 phone deck without leaving your live telemetry view. Digits format automatically as you type; hold '0' for international '+', tap CALL with an empty buffer to open Recents & Contacts, or tap 'SPECS v' to tuck the deck away.",
            quickTip = "Tip: Tap the [?] pill inside the dialer readout anytime to reopen this guide or check Default App roles.",
        ),
        DialerStepCard(
            stepBadge = "STEP 2 OF 4 • SMART 123 / ABC / T9 MODES",
            headline = "Seamless Dialing, Multi-Tap & Predictive Kneser-Ney T9",
            body = "Tap the mode badge (123 -> ABC -> T9) in the readout bar to switch between numeric dialing, classic ABC multi-tap, and adaptive Kneser-Ney T9 predictive text. In T9 mode, press '#' to cycle word candidates, '*' to shift case (Abc/abc/ABC), and '0' for space.",
            quickTip = "Safety Guard: If you compose letters in ABC or T9 and tap CALL, SenviaOS safely opens SMS Composer instead of mis-dialing!",
        ),
        DialerStepCard(
            stepBadge = "STEP 3 OF 4 • SCIENTIFIC CALC fx & LIVE CALLS",
            headline = "Flip Between Phone & 24-Function Scientific Calculator",
            body = "Tap 'CALC fx' at the bottom-right of the dialer to transform the deck into a Lanczos-Gamma scientific calculator (trig, hyperbolic, combinatorics, memory, DEG/RAD). When a cellular call rings or connects, CALL automatically becomes ANSWER and CLR becomes END.",
            quickTip = "Tip: Tap the calculator's expression bar to copy results directly to your clipboard.",
        ),
        DialerStepCard(
            stepBadge = "STEP 4 OF 4 • PREFERRED HOME & PHONE APPS",
            headline = "Make SenviaOS Your Preferred Home Screen & Phone App",
            body = "Setting SenviaOS as your Preferred Home Screen keeps the System Home gesture anchored to your Canopy without launcher reloads, while setting SenviaOS as your Preferred Phone App activates native incoming-call rings, answer/hangup controls, and T9 call-log integration.",
            quickTip = "Use the 1-tap cards below to set Preferred Home, Preferred Phone, and core runtime permissions.",
        ),
    )

    @Volatile
    var hasSeenDialerIntroCached: Boolean = false

    fun hasSeenDialerIntro(context: Context): Boolean {
        val seen = context.getSharedPreferences(PREFS_ONBOARD, Context.MODE_PRIVATE)
            .getBoolean(KEY_DIALER_INTRO_SEEN, false)
        hasSeenDialerIntroCached = seen
        return seen
    }

    fun markDialerIntroSeen(context: Context) {
        hasSeenDialerIntroCached = true
        context.getSharedPreferences(PREFS_ONBOARD, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DIALER_INTRO_SEEN, true)
            .apply()
    }

    fun hasSeenHomeRolesWelcome(context: Context): Boolean =
        context.getSharedPreferences(PREFS_ONBOARD, Context.MODE_PRIVATE)
            .getBoolean(KEY_HOME_WELCOME_SEEN, false)

    fun markHomeRolesWelcomeSeen(context: Context) {
        context.getSharedPreferences(PREFS_ONBOARD, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HOME_WELCOME_SEEN, true)
            .apply()
    }

    fun isDefaultHomeApp(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val held = runCatching {
                val rm = context.getSystemService(RoleManager::class.java)
                rm != null && rm.isRoleHeld(RoleManager.ROLE_HOME)
            }.getOrDefault(false)
            if (held) return true
        }
        return runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val res = context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            res?.activityInfo?.packageName == context.packageName
        }.getOrDefault(false)
    }

    fun isDefaultPhoneApp(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val held = runCatching {
                val rm = context.getSystemService(RoleManager::class.java)
                rm != null && rm.isRoleHeld(RoleManager.ROLE_DIALER)
            }.getOrDefault(false)
            if (held) return true
        }
        return runCatching {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            tm?.defaultDialerPackage == context.packageName
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    fun requestPreferredHomeScreenRole(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val launchedRole = runCatching {
                val rm = activity.getSystemService(RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                    activity.startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), REQ_ROLE_HOME)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
            if (launchedRole) return
        }
        openHomeScreenSettings(activity)
    }

    fun openHomeScreenSettings(activity: Activity) {
        val candidates = listOf(
            Intent(Settings.ACTION_HOME_SETTINGS),
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")),
        )
        for (intent in candidates) {
            val ok = runCatching {
                activity.startActivity(intent)
                true
            }.getOrDefault(false)
            if (ok) return
        }
        Toast.makeText(activity, "Open Android Settings -> Apps -> Default Apps -> Home App", Toast.LENGTH_LONG).show()
    }

    @Suppress("DEPRECATION")
    fun requestPreferredPhoneDialerRole(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val launchedRole = runCatching {
                val rm = activity.getSystemService(RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_DIALER) && !rm.isRoleHeld(RoleManager.ROLE_DIALER)) {
                    activity.startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_DIALER), REQ_ROLE_DIALER)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
            if (launchedRole) return
        }
        val launchedTelecom = runCatching {
            val intent = Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).apply {
                this.putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, activity.packageName)
            }
            activity.startActivityForResult(intent, REQ_ROLE_DIALER)
            true
        }.getOrDefault(false)
        if (!launchedTelecom) {
            openPhoneAndDefaultAppSettings(activity)
        }
    }

    fun openPhoneAndDefaultAppSettings(activity: Activity) {
        val candidates = listOf(
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            Intent(TelecomManager.ACTION_CHANGE_PHONE_ACCOUNTS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")),
        )
        for (intent in candidates) {
            val ok = runCatching {
                activity.startActivity(intent)
                true
            }.getOrDefault(false)
            if (ok) return
        }
        Toast.makeText(activity, "Open Android Settings -> Apps -> Default Apps -> Phone App", Toast.LENGTH_LONG).show()
    }

    fun suitePermissionCounts(context: Context, suite: PermissionSuite): Pair<Int, Int> {
        val perms = suite.permissionsForSdk()
        val granted = perms.count { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        return granted to perms.size
    }

    fun missingPermissionsForSuite(context: Context, suite: PermissionSuite): List<String> =
        suite.permissionsForSdk().filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    fun allMissingCorePermissions(context: Context): List<String> {
        val set = LinkedHashSet<String>()
        for (s in PermissionSuite.values()) {
            set.addAll(missingPermissionsForSuite(context, s))
        }
        return set.toList()
    }

    fun requestSuitePermissions(activity: Activity, suite: PermissionSuite) {
        val missing = missingPermissionsForSuite(activity, suite)
        if (missing.isEmpty()) {
            Toast.makeText(activity, "${suite.title}: all permissions already granted", Toast.LENGTH_SHORT).show()
            return
        }
        activity.requestPermissions(missing.toTypedArray(), REQ_PERMS_BUNDLE)
    }

    fun requestAllMissingPermissions(activity: Activity) {
        val missing = allMissingCorePermissions(activity)
        if (missing.isEmpty()) {
            Toast.makeText(activity, "All core SenviaOS runtime permissions are granted!", Toast.LENGTH_SHORT).show()
            return
        }
        activity.requestPermissions(missing.toTypedArray(), REQ_PERMS_BUNDLE)
    }

    /**
     * Formats numeric phone input intuitively (e.g. `3605550199` -> `(360) 555-0199`,
     * `13605550199` -> `+1 (360) 555-0199`) while preserving special `*`, `#`, `+` codes and text modes.
     */
    fun formatIntuitiveDialDisplay(
        rawDigits: String,
        previewHint: String,
        mode: KeypadAlphabetEngine.InputMode,
    ): String {
        if (mode != KeypadAlphabetEngine.InputMode.DIAL_123) {
            return rawDigits + previewHint
        }
        val clean = rawDigits.trim()
        if (clean.isEmpty()) return ""
        if (clean.any { it == '*' || it == '#' || it.isLetter() }) return clean + previewHint

        val hasPlus = clean.startsWith("+")
        val digitsOnly = clean.filter { it.isDigit() }
        val formatted = when {
            !hasPlus && digitsOnly.length in 4..7 -> {
                "${digitsOnly.substring(0, 3)}-${digitsOnly.substring(3)}"
            }
            !hasPlus && digitsOnly.length in 8..10 -> {
                val area = digitsOnly.substring(0, 3)
                val mid = digitsOnly.substring(3, minOf(6, digitsOnly.length))
                val tail = if (digitsOnly.length > 6) "-${digitsOnly.substring(6)}" else ""
                "($area) $mid$tail"
            }
            (digitsOnly.length == 11 && digitsOnly.startsWith("1")) -> {
                val area = digitsOnly.substring(1, 4)
                val mid = digitsOnly.substring(4, 7)
                val tail = digitsOnly.substring(7)
                "+1 ($area) $mid-$tail"
            }
            hasPlus && digitsOnly.length > 3 -> {
                val ccLen = when {
                    digitsOnly.startsWith("1") -> 1
                    digitsOnly.length >= 11 -> 2
                    else -> 2
                }
                "+${digitsOnly.substring(0, ccLen)} ${digitsOnly.substring(ccLen)}"
            }
            else -> clean
        }
        return formatted + previewHint
    }

    fun intuitiveReadoutSubtitle(
        rawDigits: String,
        mode: KeypadAlphabetEngine.InputMode,
        caseLabel: String,
        isDefaultPhone: Boolean,
    ): String {
        val roleHint = if (isDefaultPhone) "Default Phone ✓" else "Tap ? to set Preferred Apps"
        return when (mode) {
            KeypadAlphabetEngine.InputMode.DIAL_123 -> {
                if (rawDigits.isEmpty()) {
                    "Hold 0 for '+' • CALL -> Recents • $roleHint"
                } else {
                    "Tap CALL to dial • SMS ✉ to text • 123->ABC/T9"
                }
            }
            KeypadAlphabetEngine.InputMode.ABC_MULTITAP -> {
                if (rawDigits.isEmpty()) {
                    "ABC ($caseLabel) • Repeat 2..9 for letters • * shifts case"
                } else {
                    "ABC ($caseLabel) • # commits letter • SMS ✉ sends text"
                }
            }
            KeypadAlphabetEngine.InputMode.T9_PREDICT -> {
                if (rawDigits.isEmpty()) {
                    "Predictive T9 ($caseLabel) • Type 2..9 • # next word • 0 space"
                } else {
                    "T9 ($caseLabel) • # cycles match • * case • SMS ✉ sends"
                }
            }
        }
    }
}

/**
 * Full-Screen Guided Dialer Introduction + Preferred Home & Phone App Role Onboarding Overlay
 * (`SenviaDialerAndRolesConciergeOverlay`).
 */
/**
 * Animated Mini-Home Gesture Canvas embedded inside the Concierge card so even outside Home
 * the user sees exact finger placement on the Orientation Cube + 0.5s hold + upward slide motion.
 */
private class MiniHomeGestureDiagramView(context: Context) : View(context) {
    private val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * d
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(7f * d, 5f * d), 0f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = SenviaPreferences.activeTypeface(context)
    }
    private val boxRect = RectF()
    private val arcRect = RectF()
    private val arrowPath = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 40f || h < 40f) return

        val tf = SenviaPreferences.activeTypeface(context)
        val fs = SenviaPreferences.fontScale(context)
        textPaint.typeface = tf

        boxRect.set(2f * d, 2f * d, w - 2f * d, h - 2f * d)
        bgPaint.color = 0xFF07131A.toInt()
        canvas.drawRoundRect(boxRect, 12f * d, 12f * d, bgPaint)
        strokePaint.color = 0xFF1F5C68.toInt()
        strokePaint.strokeWidth = 1.4f * d
        canvas.drawRoundRect(boxRect, 12f * d, 12f * d, strokePaint)

        // Left side: mini Home Screen Lower Deck + Orientation Cube target
        val deckW = (w * 0.42f).coerceIn(110f * d, 195f * d)
        val deckLeft = 12f * d
        val deckTop = 12f * d
        val deckBot = h - 12f * d
        boxRect.set(deckLeft, deckTop, deckLeft + deckW, deckBot)
        bgPaint.color = 0xFF0B1E26.toInt()
        canvas.drawRoundRect(boxRect, 10f * d, 10f * d, bgPaint)
        strokePaint.color = 0xFF2B6B78.toInt()
        strokePaint.strokeWidth = 1.2f * d
        canvas.drawRoundRect(boxRect, 10f * d, 10f * d, strokePaint)

        // Orientation Cube box at bottom-center of mini Home deck
        val cubeSize = min(deckW * 0.34f, (deckBot - deckTop) * 0.32f).coerceAtLeast(28f * d)
        val cubeCx = deckLeft + deckW * 0.5f
        val cubeCy = deckBot - cubeSize * 0.78f
        boxRect.set(cubeCx - cubeSize * 0.5f, cubeCy - cubeSize * 0.5f, cubeCx + cubeSize * 0.5f, cubeCy + cubeSize * 0.5f)
        bgPaint.color = 0x3322D3EE
        canvas.drawRoundRect(boxRect, 7f * d, 7f * d, bgPaint)
        strokePaint.color = SenviaUiChrome.PRIMARY_CYAN
        strokePaint.strokeWidth = 1.8f * d
        canvas.drawRoundRect(boxRect, 7f * d, 7f * d, strokePaint)

        // Draw wireframe isometric cube emblem inside cube box
        val r = cubeSize * 0.24f
        strokePaint.color = SenviaUiChrome.ACCENT_GOLD
        strokePaint.strokeWidth = 1.4f * d
        canvas.drawCircle(cubeCx, cubeCy, r, strokePaint)

        // Animation cycle: 2,400 ms (0..950ms hold 0.5s on cube, 950..2050ms swipe finger upward, 2050..2400ms settle)
        val phaseMs = (SystemClock.uptimeMillis() % 2400L).toFloat()
        val swipeStartY = cubeCy
        val swipeEndY = deckTop + (deckBot - deckTop) * 0.22f

        // Dashed upward motion track
        dashPaint.color = 0x9938BDF8.toInt()
        canvas.drawLine(cubeCx, swipeStartY - 6f * d, cubeCx, swipeEndY + 8f * d, dashPaint)
        arrowPath.reset()
        arrowPath.moveTo(cubeCx, swipeEndY)
        arrowPath.lineTo(cubeCx - 7f * d, swipeEndY + 10f * d)
        arrowPath.moveTo(cubeCx, swipeEndY)
        arrowPath.lineTo(cubeCx + 7f * d, swipeEndY + 10f * d)
        strokePaint.color = SenviaUiChrome.PRIMARY_CYAN
        strokePaint.strokeWidth = 2.4f * d
        canvas.drawPath(arrowPath, strokePaint)

        var fingerY = swipeStartY
        var holdSweepDeg = 0f
        var stageLabel = "1. HOLD FINGER ON CUBE (0.5s)" 
        if (phaseMs < 950f) {
            fingerY = swipeStartY
            holdSweepDeg = ((phaseMs / 820f).coerceIn(0f, 1f)) * 360f
            stageLabel = "1. HOLD FINGER ON CUBE (0.5s)"
        } else if (phaseMs < 2050f) {
            val t = ((phaseMs - 950f) / 1100f).coerceIn(0f, 1f)
            val eased = t * t * (3f - 2f * t)
            fingerY = swipeStartY + (swipeEndY - swipeStartY) * eased
            holdSweepDeg = 360f
            stageLabel = "2. SLIDE UP ↑ TO OPEN DIALER"
        } else {
            fingerY = swipeEndY
            holdSweepDeg = 360f
            stageLabel = "✓ PHONE & CALCULATOR READY"
        }

        // Radial hold progress ring around cube
        val ringR = cubeSize * 0.64f
        arcRect.set(cubeCx - ringR, cubeCy - ringR, cubeCx + ringR, cubeCy + ringR)
        strokePaint.color = SenviaUiChrome.ACCENT_GOLD
        strokePaint.strokeWidth = 2.6f * d
        canvas.drawArc(arcRect, -90f, holdSweepDeg, false, strokePaint)

        // Glowing animated finger touch circle + finger stem
        bgPaint.color = 0x55FBBF24
        canvas.drawCircle(cubeCx, fingerY, 13f * d, bgPaint)
        bgPaint.color = SenviaUiChrome.ACCENT_GOLD
        canvas.drawCircle(cubeCx, fingerY, 7.2f * d, bgPaint)
        strokePaint.color = Color.WHITE
        strokePaint.strokeWidth = 1.6f * d
        canvas.drawCircle(cubeCx, fingerY, 7.2f * d, strokePaint)

        // Right side legend
        val tx = deckLeft + deckW + 12f * d
        textPaint.color = SenviaUiChrome.ACCENT_GOLD
        textPaint.textSize = 11.2f * d * fs
        canvas.drawText(stageLabel, tx, deckTop + 18f * d, textPaint)

        textPaint.color = SenviaUiChrome.TEXT_ICE
        textPaint.textSize = 9.8f * d * fs
        canvas.drawText("• Put finger on Orientation Cube", tx, deckTop + 38f * d, textPaint)
        canvas.drawText("• Hold 0.5s until ring locks gold", tx, deckTop + 55f * d, textPaint)
        canvas.drawText("• Slide finger UP ↑ smoothly", tx, deckTop + 72f * d, textPaint)
        textPaint.color = SenviaUiChrome.PRIMARY_CYAN
        canvas.drawText("• Swipe DOWN ↓ anywhere to close", tx, deckTop + 89f * d, textPaint)

        if (this.isAttachedToWindow) {
            this.postInvalidateDelayed(36L)
        }
    }
}

/**
 * Live Translucent Home Screen Gesture Coach (`HomeDialerGestureCoachView`):
 * Draws directly over the visible `SenviaHomeActivity` canvas, spotlighting the real Orientation Cube
 * on the Home Screen and animating exact finger placement (0.5s hold) + upward swipe motion trail,
 * while letting the user perform the actual hold + swipe-up gesture right on the cube!
 */
private class HomeDialerGestureCoachView(
    private val activity: Activity,
    private val cubeBoundsProvider: (RectF) -> Boolean,
    private val onRevealDialer: () -> Unit,
    private val onTareCompassZero: (() -> Unit)?,
    private val onDismissCoach: () -> Unit,
) : View(activity) {
    private val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
    private val cubeRect = RectF()
    private val spotRect = RectF()
    private val arcRect = RectF()
    private val badgeRect = RectF()
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * d
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(10f * d, 7f * d), 0f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arrowPath = Path()

    // 0 = Hold 0.5s + Slide UP (Phone/Calc), 1 = Tap / Double-Tap Compass Cube (Attitude & 0° Tare), 2 = Swipe DOWN (Fold Back)
    var gestureModeIndex: Int = 0
    var practiceFeedbackBanner: String = ""
    var practiceFeedbackUntilMs: Long = 0L

    private var touchStartedInCube = false
    private var downX = 0f
    private var downY = 0f
    private var downAtUptimeMs = 0L
    private var lastCubeTapUptimeMs = 0L

    private fun resolveCubeRect() {
        val ok = cubeBoundsProvider(cubeRect)
        if (!ok || cubeRect.width() < 12f) {
            val w = width.toFloat().coerceAtLeast(320f)
            val h = height.toFloat().coerceAtLeast(480f)
            val sz = min(w, h) * 0.20f
            val cx = if (w > h) w * 0.74f else w * 0.50f
            val cy = h * 0.80f
            cubeRect.set(cx - sz * 0.5f, cy - sz * 0.5f, cx + sz * 0.5f, cy + sz * 0.5f)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 40f || h < 40f) return

        resolveCubeRect()
        val tf = SenviaPreferences.activeTypeface(activity)
        val fs = SenviaPreferences.fontScale(activity)
        textPaint.typeface = tf

        val pad = 10f * d
        spotRect.set(
            (cubeRect.left - pad).coerceAtLeast(6f * d),
            (cubeRect.top - pad).coerceAtLeast(6f * d),
            (cubeRect.right + pad).coerceAtMost(w - 6f * d),
            (cubeRect.bottom + pad).coerceAtMost(h - 6f * d),
        )

        // 4-band translucent scrim leaving the real Home Screen Compass / Orientation Cube bright & clear
        scrimPaint.color = 0xAA040B10.toInt()
        canvas.drawRect(0f, 0f, w, spotRect.top, scrimPaint)
        canvas.drawRect(0f, spotRect.bottom, w, h, scrimPaint)
        canvas.drawRect(0f, spotRect.top, spotRect.left, spotRect.bottom, scrimPaint)
        canvas.drawRect(spotRect.right, spotRect.top, w, spotRect.bottom, scrimPaint)

        val nowMs = SystemClock.uptimeMillis()
        val pulse = 0.5f + 0.5f * sin(nowMs / 210.0).toFloat()
        strokePaint.color = SenviaUiChrome.PRIMARY_CYAN
        strokePaint.strokeWidth = (2.4f + 1.2f * pulse) * d
        canvas.drawRoundRect(spotRect, 16f * d, 16f * d, strokePaint)

        val cx = spotRect.centerX()
        val startY = spotRect.centerY()
        val swipeSpan = min(h * 0.28f, 220f * d).coerceAtLeast(108f * d)
        val topTrackY = (startY - swipeSpan).coerceAtLeast(165f * d)

        var fingerX = cx
        var fingerY = startY
        var holdSweep = 0f
        var calloutText = "1. PUT FINGER ON COMPASS CUBE & HOLD 0.5s"

        when (gestureModeIndex) {
            0 -> {
                // Mode 0: Hold 0.5s on Compass Cube + Slide UP ↑ for Phone & Scientific Calculator
                dashPaint.color = 0xCC38BDF8.toInt()
                canvas.drawLine(cx, startY - 12f * d, cx, topTrackY + 12f * d, dashPaint)
                arrowPath.reset()
                arrowPath.moveTo(cx, topTrackY)
                arrowPath.lineTo(cx - 12f * d, topTrackY + 16f * d)
                arrowPath.moveTo(cx, topTrackY)
                arrowPath.lineTo(cx + 12f * d, topTrackY + 16f * d)
                strokePaint.color = SenviaUiChrome.ACCENT_GOLD
                strokePaint.strokeWidth = 3.4f * d
                canvas.drawPath(arrowPath, strokePaint)

                val cycleMs = (nowMs % 2500L).toFloat()
                if (touchStartedInCube) {
                    val heldMs = (nowMs - downAtUptimeMs).coerceAtLeast(0L)
                    holdSweep = ((heldMs / 450f).coerceIn(0f, 1f)) * 360f
                    fingerY = startY
                    calloutText = if (heldMs >= 450L) "LOCKED! NOW SLIDE FINGER UP ↑" else "HOLDING 0.5s..."
                } else if (cycleMs < 950f) {
                    fingerY = startY
                    holdSweep = ((cycleMs / 800f).coerceIn(0f, 1f)) * 360f
                    calloutText = "1. HOLD FINGER ON COMPASS CUBE (0.5s)"
                } else if (cycleMs < 2100f) {
                    val t = ((cycleMs - 950f) / 1150f).coerceIn(0f, 1f)
                    val eased = t * t * (3f - 2f * t)
                    fingerY = startY + (topTrackY - startY) * eased
                    holdSweep = 360f
                    calloutText = "2. SLIDE FINGER UP ↑ FOR PHONE & CALC"
                } else {
                    fingerY = topTrackY
                    holdSweep = 360f
                    calloutText = "TRY IT ON THE COMPASS CUBE BELOW!"
                }
            }

            1 -> {
                // Mode 1: Tap / Double-Tap Compass Cube -> 3D Magnetic Heading, Pitch/Roll Attitude & 0° Zero-Level Tare!
                val compassR = (min(spotRect.width(), spotRect.height()) * 0.72f).coerceAtLeast(44f * d)
                strokePaint.color = 0xAA38F8FF.toInt()
                strokePaint.strokeWidth = 1.8f * d
                canvas.drawCircle(cx, startY, compassR, strokePaint)

                // Cardinal N / E / S / W compass rose ticks around the spotlighted 3D Compass Cube
                textPaint.textSize = 10.2f * d * fs
                textPaint.color = SenviaUiChrome.ACCENT_GOLD
                canvas.drawText("N 0°", cx - 11f * d, startY - compassR - 6f * d, textPaint)
                textPaint.color = SenviaUiChrome.PRIMARY_CYAN
                canvas.drawText("E", cx + compassR + 6f * d, startY + 4f * d, textPaint)
                canvas.drawText("W", cx - compassR - 15f * d, startY + 4f * d, textPaint)

                // Animated double-tap ripple rings on the Compass Cube
                val tapCycle = (nowMs % 1800L).toFloat()
                val tapPulse1 = ((tapCycle / 650f).coerceIn(0f, 1f))
                val tapPulse2 = (((tapCycle - 420f) / 650f).coerceIn(0f, 1f))
                if (tapCycle < 650f) {
                    strokePaint.color = Color.argb(((1f - tapPulse1) * 235f).toInt(), 250, 204, 21)
                    strokePaint.strokeWidth = 3.0f * d
                    canvas.drawCircle(cx, startY, 14f * d + tapPulse1 * compassR * 0.75f, strokePaint)
                }
                if (tapCycle in 420f..1070f) {
                    strokePaint.color = Color.argb(((1f - tapPulse2) * 235f).toInt(), 56, 248, 255)
                    strokePaint.strokeWidth = 3.0f * d
                    canvas.drawCircle(cx, startY, 14f * d + tapPulse2 * compassR * 0.85f, strokePaint)
                }
                holdSweep = 360f
                fingerY = startY + sin(nowMs / 180.0).toFloat() * 5f * d
                calloutText = "TAP = ATTITUDE • DOUBLE-TAP CUBE = TARE 0° LEVEL"
            }

            else -> {
                // Mode 2: Swipe DOWN ↓ -> Smoothly Fold Phone & Calculator Deck Back Into Compass Cube
                dashPaint.color = 0xCC34D399.toInt()
                canvas.drawLine(cx, topTrackY + 12f * d, cx, startY - 12f * d, dashPaint)
                arrowPath.reset()
                arrowPath.moveTo(cx, startY - 8f * d)
                arrowPath.lineTo(cx - 12f * d, startY - 24f * d)
                arrowPath.moveTo(cx, startY - 8f * d)
                arrowPath.lineTo(cx + 12f * d, startY - 24f * d)
                strokePaint.color = 0xFF34D399.toInt()
                strokePaint.strokeWidth = 3.4f * d
                canvas.drawPath(arrowPath, strokePaint)

                val cycleMs = (nowMs % 2000L).toFloat()
                val t = (cycleMs / 1450f).coerceIn(0f, 1f)
                val eased = t * t * (3f - 2f * t)
                fingerY = topTrackY + (startY - topTrackY) * eased
                holdSweep = (1f - t) * 360f
                calloutText = "SWIPE FINGER DOWN ↓ TO FOLD DIALER INTO CUBE"
            }
        }

        if (nowMs < practiceFeedbackUntilMs && practiceFeedbackBanner.isNotEmpty()) {
            calloutText = practiceFeedbackBanner
        }

        // Radial progress ring around Compass Cube
        val ringR = (min(spotRect.width(), spotRect.height()) * 0.46f).coerceAtLeast(28f * d)
        arcRect.set(cx - ringR, startY - ringR, cx + ringR, startY + ringR)
        strokePaint.color = SenviaUiChrome.ACCENT_GOLD
        strokePaint.strokeWidth = 3.5f * d
        canvas.drawArc(arcRect, -90f, holdSweep, false, strokePaint)

        // Glowing Finger Touch Target
        fillPaint.color = 0x44FBBF24
        canvas.drawCircle(fingerX, fingerY, 24f * d, fillPaint)
        fillPaint.color = 0xAA22D3EE.toInt()
        canvas.drawCircle(fingerX, fingerY, 15f * d, fillPaint)
        fillPaint.color = SenviaUiChrome.ACCENT_GOLD
        canvas.drawCircle(fingerX, fingerY, 9.5f * d, fillPaint)
        strokePaint.color = Color.WHITE
        strokePaint.strokeWidth = 2.0f * d
        canvas.drawCircle(fingerX, fingerY, 9.5f * d, strokePaint)

        // Floating step callout pill
        textPaint.textSize = 11.0f * d * fs
        val tw = textPaint.measureText(calloutText)
        val pillW = (tw + 26f * d).coerceAtMost(w - 24f * d)
        val pillH = 30f * d
        val pillLeft = (cx - pillW * 0.5f).coerceIn(12f * d, (w - pillW - 12f * d).coerceAtLeast(12f * d))
        val pillTop = (topTrackY - pillH - 12f * d).coerceAtLeast(14f * d)
        badgeRect.set(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH)
        fillPaint.color = 0xEE091D24.toInt()
        canvas.drawRoundRect(badgeRect, 15f * d, 15f * d, fillPaint)
        strokePaint.color = SenviaUiChrome.ACCENT_GOLD
        strokePaint.strokeWidth = 1.6f * d
        canvas.drawRoundRect(badgeRect, 15f * d, 15f * d, strokePaint)
        textPaint.color = SenviaUiChrome.ACCENT_GOLD
        canvas.drawText(
            calloutText,
            badgeRect.centerX() - tw * 0.5f,
            badgeRect.centerY() + 4.2f * d,
            textPaint,
        )

        if (this.isAttachedToWindow) {
            this.postInvalidateDelayed(33L)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        resolveCubeRect()
        val hitPad = 26f * d
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downAtUptimeMs = SystemClock.uptimeMillis()
                touchStartedInCube =
                    event.x in (cubeRect.left - hitPad)..(cubeRect.right + hitPad) &&
                    event.y in (cubeRect.top - hitPad)..(cubeRect.bottom + hitPad)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val heldMs = SystemClock.uptimeMillis() - downAtUptimeMs
                val dyUp = downY - event.y
                val dyDown = event.y - downY
                if (touchStartedInCube && heldMs >= 380L && dyUp >= 42f * d) {
                    touchStartedInCube = false
                    onDismissCoach()
                    onRevealDialer()
                    return true
                }
                if (gestureModeIndex == 2 && dyDown >= 52f * d) {
                    practiceFeedbackBanner = "✓ SWIPE-DOWN FOLD GESTURE VERIFIED!"
                    practiceFeedbackUntilMs = SystemClock.uptimeMillis() + 2000L
                    invalidate()
                } else if (touchStartedInCube) {
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val now = SystemClock.uptimeMillis()
                val moved = hypot(event.x - downX, event.y - downY)
                if (touchStartedInCube && moved < 22f * d && (now - downAtUptimeMs) < 380L) {
                    if (now - lastCubeTapUptimeMs <= 420L) {
                        onTareCompassZero?.invoke()
                        practiceFeedbackBanner = "✓ COMPASS CUBE TARED TO 0° PITCH / 0° ROLL!"
                        practiceFeedbackUntilMs = now + 2400L
                        lastCubeTapUptimeMs = 0L
                    } else {
                        lastCubeTapUptimeMs = now
                        gestureModeIndex = 1
                        practiceFeedbackBanner = "COMPASS CUBE SELECTED — TAP AGAIN TO TARE 0°!"
                        practiceFeedbackUntilMs = now + 1800L
                    }
                }
                touchStartedInCube = false
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                touchStartedInCube = false
                invalidate()
                return true
            }
        }
        return true
    }
}

/**
 * Full-Screen Guided Dialer Introduction + Live Home Screen Gesture Coach + Preferred Home & Phone App
 * Role Onboarding Overlay (`SenviaDialerAndRolesConciergeOverlay`).
 */
object SenviaDialerAndRolesConciergeOverlay {
    const val OVERLAY_TAG = "senvia_dialer_roles_concierge_overlay"

    @Volatile
    var homeGestureCoachLauncher: ((Activity) -> Boolean)? = null

    fun resolveStatusBarSafeTopPx(activity: Activity, insets: WindowInsets? = null): Int {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val resId = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
        val resPx = if (resId > 0) activity.resources.getDimensionPixelSize(resId) else 0
        val winInsets = insets ?: activity.window?.decorView?.rootWindowInsets
        var insetTop = 0
        if (winInsets != null) {
            insetTop = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val vis = winInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).top
                val ign = winInsets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                ).top
                max(vis, ign)
            } else {
                @Suppress("DEPRECATION")
                winInsets.systemWindowInsetTop
            }
        }
        // Guaranteed >= 54dp top clearance + 12dp breathing room so nothing ever lands behind battery %!
        val oemTopDp = SenviaHardwareProfileManager.recommendedSafeTopDp(activity)
        return max(max(resPx, insetTop), (oemTopDp * d).roundToInt()) + (12 * d).roundToInt()
    }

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

    fun maybeShowFirstTimeDialerIntro(activity: Activity, onReadyToDial: (() -> Unit)? = null): Boolean {
        if (SenviaPreferredAppsAndPermissionsManager.hasSeenDialerIntro(activity)) return false
        SenviaPreferredAppsAndPermissionsManager.markDialerIntroSeen(activity)
        val coachHook = homeGestureCoachLauncher
        if (coachHook != null && activity.javaClass.simpleName == "SenviaHomeActivity") {
            if (coachHook.invoke(activity)) return true
        }
        open(activity, initialStep = 0, onStartDialing = onReadyToDial)
        return true
    }

    /**
     * Opens the live translucent Home Screen Gesture Coach directly over `SenviaHomeActivity`,
     * showing exact finger placement on the Orientation Cube and the upward swipe motion, with
     * `✕ Close` safely placed in a mid-screen floating card well clear of the battery percentage.
     */
    fun openHomeGestureCoach(
        activity: Activity,
        cubeBoundsProvider: (RectF) -> Boolean,
        onRevealDialerNow: () -> Unit,
        onOpenRolesAndSetup: () -> Unit,
        onTareCompassZero: (() -> Unit)? = null,
    ) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        closeIfOpen(activity)
        SenviaPreferredAppsAndPermissionsManager.markDialerIntroSeen(activity)

        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(activity)

        var backCb: OnBackInvokedCallback? = null
        fun dismissCoach() {
            if (Build.VERSION.SDK_INT >= 33 && backCb != null) {
                runCatching { activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCb!!) }
                backCb = null
            }
            closeIfOpen(activity)
        }

        val host = object : FrameLayout(activity) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismissCoach()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            tag = OVERLAY_TAG
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
        }

        val coachCanvas = HomeDialerGestureCoachView(
            activity = activity,
            cubeBoundsProvider = cubeBoundsProvider,
            onRevealDialer = onRevealDialerNow,
            onTareCompassZero = onTareCompassZero,
            onDismissCoach = { dismissCoach() },
        )
        host.addView(
            coachCanvas,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        // Safe Floating Control Card positioned well below the status bar & battery percentage
        val safeTop = resolveStatusBarSafeTopPx(activity) + (12 * d).roundToInt()
        val cardMarginX = (16 * d).roundToInt()
        val controlCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xF008161C.toInt(), SenviaUiChrome.ACCENT_GOLD, 16f * d, 2)
            val p = (12 * d).roundToInt()
            setPadding(p, p, p, p)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL,
            ).apply {
                setMargins(cardMarginX, safeTop, cardMarginX, 0)
            }
        }
        host.setOnApplyWindowInsetsListener { _, insets ->
            val updatedTop = resolveStatusBarSafeTopPx(activity, insets) + (12 * d).roundToInt()
            (controlCard.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.topMargin = updatedTop
                controlCard.layoutParams = lp
            }
            insets
        }

        controlCard.addView(TextView(activity).apply {
            typeface = tf
            textSize = 12.2f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "🧭 INTERACTIVE COMPASS CUBE GESTURE GUIDE"
        })
        val descTv = TextView(activity).apply {
            typeface = tf
            textSize = 10.2f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(0, (4 * d).roundToInt(), 0, (8 * d).roundToInt())
            text = "1) Hold 0.5s + Slide UP ↑ on the Compass Cube for Phone & Calculator • 2) Double-Tap Cube to Tare 0° Level • 3) Swipe DOWN ↓ to fold back."
        }
        controlCard.addView(descTv)

        // 3 Interactive Gesture Mode Selector Pills + Live 0° Tare Action
        val modeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (8 * d).roundToInt())
        }
        fun modeTab(lbl: String, idx: Int): Button = Button(activity).apply {
            text = lbl
            typeface = tf
            textSize = 9.5f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((8 * d).roundToInt(), (7 * d).roundToInt(), (8 * d).roundToInt(), (7 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(
                if (coachCanvas.gestureModeIndex == idx) 0xFF17454E.toInt() else SenviaUiChrome.BG_DEEP,
                if (coachCanvas.gestureModeIndex == idx) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                10f * d,
                1,
            )
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
            }
            setOnClickListener {
                coachCanvas.gestureModeIndex = idx
                descTv.text = when (idx) {
                    0 -> "Gesture 1 (Phone & Calc): Hold your finger 0.5s on the Compass Cube until the gold ring locks, then slide UP ↑."
                    1 -> "Gesture 2 (Compass & 0° Tare): Single-tap the Compass Cube for Attitude Insight, or Double-Tap it now to Zero-Tare 0° Pitch & Roll!"
                    else -> "Gesture 3 (Fold Back): When the Phone or Calculator is open, swipe DOWN ↓ anywhere on the deck to fold it back into the Compass Cube."
                }
                coachCanvas.invalidate()
            }
        }
        modeRow.addView(modeTab("1. Hold + ↑", 0))
        modeRow.addView(modeTab("2. Compass Tare", 1))
        modeRow.addView(modeTab("3. Swipe ↓", 2))
        controlCard.addView(modeRow)

        fun actionBtn(lbl: String, stroke: Int, fill: Int = SenviaUiChrome.BG_DEEP, weight: Float = 1f, onClick: () -> Unit): Button =
            Button(activity).apply {
                text = lbl
                typeface = tf
                textSize = 10.2f
                isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((10 * d).roundToInt(), (9 * d).roundToInt(), (10 * d).roundToInt(), (9 * d).roundToInt())
                background = SenviaUiChrome.roundedPanel(fill, stroke, 12f * d, 1)
                setTextColor(SenviaUiChrome.TEXT_ICE)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply {
                    setMargins((3 * d).roundToInt(), 0, (3 * d).roundToInt(), 0)
                }
                setOnClickListener { onClick() }
            }

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        // Close button placed on the LEFT/CENTER of the mid-screen card — completely clear of top-right battery %!
        btnRow.addView(actionBtn("✕ Close", Color.parseColor("#EF4444"), 0xFF2A1014.toInt(), 0.85f) {
            dismissCoach()
        })
        btnRow.addView(actionBtn("📞 Open Dialer", Color.parseColor("#22C55E"), 0xFF0E2E1F.toInt(), 1.15f) {
            dismissCoach()
            onRevealDialerNow()
        })
        btnRow.addView(actionBtn("⚙ Roles & Setup", SenviaUiChrome.PRIMARY_CYAN, SenviaUiChrome.BG_DEEP, 1.15f) {
            dismissCoach()
            onOpenRolesAndSetup()
        })
        controlCard.addView(btnRow)
        SenviaPreferences.applyGlobalTypography(controlCard, activity, forceTraversal = true)
        host.addView(controlCard)

        content.addView(
            host,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        host.requestFocus()

        if (Build.VERSION.SDK_INT >= 33) {
            val cb = OnBackInvokedCallback { dismissCoach() }
            backCb = cb
            runCatching {
                activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    cb,
                )
            }
        }
    }

    fun open(
        activity: Activity,
        initialStep: Int = 0,
        onStartDialing: (() -> Unit)? = null,
    ) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        closeIfOpen(activity)
        SenviaPreferredAppsAndPermissionsManager.markDialerIntroSeen(activity)

        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(activity)
        val cards = SenviaPreferredAppsAndPermissionsManager.DIALER_INTRO_CARDS
        var stepIdx = initialStep.coerceIn(0, cards.lastIndex)

        var backCb: OnBackInvokedCallback? = null
        fun dismissConcierge() {
            if (Build.VERSION.SDK_INT >= 33 && backCb != null) {
                runCatching { activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCb!!) }
                backCb = null
            }
            closeIfOpen(activity)
        }

        val pad = (12 * d).roundToInt()
        val initialSafeTop = resolveStatusBarSafeTopPx(activity)
        val root = object : LinearLayout(activity) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismissConcierge()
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
            setPadding(pad, initialSafeTop, pad, (16 * d).roundToInt())
            this.setOnApplyWindowInsetsListener { v, insets ->
                val safeTop = resolveStatusBarSafeTopPx(activity, insets)
                val botInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    insets.getInsets(WindowInsets.Type.systemBars()).bottom
                } else {
                    @Suppress("DEPRECATION")
                    insets.systemWindowInsetBottom
                }
                v.setPadding(pad, safeTop, pad, max(botInset, (12 * d).roundToInt()) + (8 * d).roundToInt())
                insets
            }
        }

        fun pill(lbl: String, stroke: Int, active: Boolean = false, onClick: () -> Unit): Button =
            Button(activity).apply {
                text = lbl
                typeface = tf
                textSize = 10.4f
                isAllCaps = false
                minHeight = 0
                minimumHeight = 0
                minWidth = 0
                minimumWidth = 0
                setPadding((12 * d).roundToInt(), (8 * d).roundToInt(), (12 * d).roundToInt(), (8 * d).roundToInt())
                background = SenviaUiChrome.roundedPanel(
                    if (active) 0xFF17454E.toInt() else SenviaUiChrome.BG_DEEP,
                    if (active) SenviaUiChrome.ACCENT_GOLD else stroke,
                    14f,
                    if (active) 2 else 1,
                )
                setTextColor(if (active) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { rightMargin = (6 * d).roundToInt() }
                setOnClickListener { onClick() }
            }

        // Title Banner + Dedicated Below-Title Action Row (never places Close under top-right battery %!)
        val hdrCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 14f * d, 1)
            setPadding(pad, (10 * d).roundToInt(), pad, (10 * d).roundToInt())
        }
        hdrCard.addView(
            TextView(activity).apply {
                typeface = tf
                textSize = 11.6f
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "📞 PHONE GESTURE, PREFERRED APPS & PERMISSIONS (${SenviaAppVersion.bannerTag(activity)})"
            },
        )
        val topActionRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (8 * d).roundToInt(), 0, 0)
        }
        topActionRow.addView(pill("✕ Close Help", Color.parseColor("#EF4444"), active = false) {
            dismissConcierge()
        })
        topActionRow.addView(pill("👆 Show Gesture on Home", SenviaUiChrome.PRIMARY_CYAN, active = true) {
            dismissConcierge()
            val hook = homeGestureCoachLauncher
            if (hook != null && activity.javaClass.simpleName == "SenviaHomeActivity") {
                hook.invoke(activity)
            } else {
                val intent = Intent()
                intent.setClassName(activity.packageName, "com.senvia.workspace.shell.SenviaHomeActivity")
                intent.putExtra("senvia.home.show_gesture_coach", true)
                intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                runCatching { activity.startActivity(intent) }
            }
        })
        if (onStartDialing != null) {
            topActionRow.addView(pill("📞 Dialer", Color.parseColor("#22C55E")) {
                dismissConcierge()
                onStartDialing.invoke()
            })
        }
        hdrCard.addView(HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(topActionRow)
        })
        root.addView(hdrCard)

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                topMargin = (8 * d).roundToInt()
            }
        }
        val bodyCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(bodyCol)
        root.addView(scroll)

        fun rebuildConcierge() {
            bodyCol.removeAllViews()
            val curCard = cards[stepIdx]

            // 1. Guided Homepage Phone Dialer Walkthrough Card + Animated Visual Finger Motion Canvas
            val introCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_BOTTOM, SenviaUiChrome.ACCENT_GOLD, 16f, 2)
                val p = (12 * d).roundToInt()
                setPadding(p, p, p, p)
            }
            introCard.addView(
                TextView(activity).apply {
                    typeface = tf
                    textSize = 9.8f
                    setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                    text = curCard.stepBadge
                },
            )
            introCard.addView(
                TextView(activity).apply {
                    typeface = tf
                    textSize = 13.5f
                    setTextColor(SenviaUiChrome.ACCENT_GOLD)
                    setPadding(0, (4 * d).roundToInt(), 0, (6 * d).roundToInt())
                    text = curCard.headline
                },
            )

            // Animated visual finger-placement & hold+swipe-up diagram right inside the card!
            introCard.addView(
                MiniHomeGestureDiagramView(activity).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (114 * d).roundToInt(),
                    ).apply { bottomMargin = (8 * d).roundToInt() }
                },
            )

            introCard.addView(
                TextView(activity).apply {
                    typeface = tf
                    textSize = 11.2f
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = curCard.body
                },
            )
            introCard.addView(
                TextView(activity).apply {
                    typeface = tf
                    textSize = 10f
                    setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                    setPadding(0, (8 * d).roundToInt(), 0, (8 * d).roundToInt())
                    text = curCard.quickTip
                },
            )

            val stepScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
            val stepRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            stepRow.addView(
                pill("◀ Prev", SenviaUiChrome.BORDER_TEAL) {
                    stepIdx = (stepIdx - 1 + cards.size) % cards.size
                    rebuildConcierge()
                },
            )
            for (i in cards.indices) {
                stepRow.addView(
                    pill("${i + 1}", SenviaUiChrome.PRIMARY_CYAN, active = (i == stepIdx)) {
                        stepIdx = i
                        rebuildConcierge()
                    },
                )
            }
            stepRow.addView(
                pill("Next ▶", SenviaUiChrome.PRIMARY_CYAN) {
                    stepIdx = (stepIdx + 1) % cards.size
                    rebuildConcierge()
                },
            )
            stepRow.addView(
                pill("📞 Start Dialing", Color.parseColor("#22C55E"), active = true) {
                    dismissConcierge()
                    onStartDialing?.invoke()
                },
            )
            stepRow.addView(
                pill("✕ Close", Color.parseColor("#EF4444")) {
                    dismissConcierge()
                },
            )
            stepScroll.addView(stepRow)
            introCard.addView(stepScroll)
            bodyCol.addView(introCard)

            // 2. Preferred Home Screen & Preferred Phone App Role Cards
            val isHome = SenviaPreferredAppsAndPermissionsManager.isDefaultHomeApp(activity)
            val isPhone = SenviaPreferredAppsAndPermissionsManager.isDefaultPhoneApp(activity)

            val rolesCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_BOTTOM, SenviaUiChrome.PRIMARY_CYAN, 16f, 1)
                val p = (12 * d).roundToInt()
                setPadding(p, p, p, p)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = (10 * d).roundToInt() }
            }
            rolesCard.addView(
                TextView(activity).apply {
                    typeface = tf
                    textSize = 12.2f
                    setTextColor(SenviaUiChrome.ACCENT_GOLD)
                    text = "🏠 PREFERRED HOME SCREEN & 📞 PREFERRED PHONE APP"
                },
            )
            rolesCard.addView(
                TextView(activity).apply {
                    typeface = tf
                    textSize = 10.6f
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    setPadding(0, (4 * d).roundToInt(), 0, (8 * d).roundToInt())
                    text = buildString {
                        append("Home Launcher Status: ")
                        appendLine(if (isHome) "✅ ACTIVE DEFAULT HOME" else "⚪ Not yet default Home Launcher")
                        append("Phone Dialer Status:  ")
                        append(if (isPhone) "✅ ACTIVE DEFAULT PHONE" else "⚪ Not yet default Phone App (required for InCallService)")
                    }
                },
            )

            val roleBtnsScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
            val roleBtnsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            roleBtnsRow.addView(
                pill(
                    if (isHome) "✅ Default Home Set" else "🏠 Set Preferred Home",
                    if (isHome) Color.parseColor("#22C55E") else SenviaUiChrome.ACCENT_GOLD,
                    active = !isHome,
                ) {
                    SenviaPreferredAppsAndPermissionsManager.requestPreferredHomeScreenRole(activity)
                },
            )
            roleBtnsRow.addView(
                pill(
                    if (isPhone) "✅ Default Phone Set" else "📞 Set Preferred Phone",
                    if (isPhone) Color.parseColor("#22C55E") else SenviaUiChrome.PRIMARY_CYAN,
                    active = !isPhone,
                ) {
                    SenviaPreferredAppsAndPermissionsManager.requestPreferredPhoneDialerRole(activity)
                },
            )
            roleBtnsRow.addView(
                pill("⚙ System Default Apps", SenviaUiChrome.BORDER_TEAL) {
                    SenviaPreferredAppsAndPermissionsManager.openPhoneAndDefaultAppSettings(activity)
                },
            )
            roleBtnsRow.addView(
                pill("🔄 Refresh Status", SenviaUiChrome.BORDER_TEAL) {
                    rebuildConcierge()
                },
            )
            roleBtnsScroll.addView(roleBtnsRow)
            rolesCard.addView(roleBtnsScroll)
            bodyCol.addView(rolesCard)

            // 3. Grouped Runtime Permissions Concierge Card
            val missingTotal = SenviaPreferredAppsAndPermissionsManager.allMissingCorePermissions(activity).size
            val permsCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_BOTTOM, SenviaUiChrome.BORDER_TEAL, 16f, 1)
                val p = (12 * d).roundToInt()
                setPadding(p, p, p, p)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = (10 * d).roundToInt() }
            }
            permsCard.addView(
                TextView(activity).apply {
                    typeface = tf
                    textSize = 12.2f
                    setTextColor(SenviaUiChrome.ACCENT_GOLD)
                    text = "🔐 RUNTIME PERMISSIONS CONCIERGE (${if (missingTotal == 0) "ALL GRANTED" else "$missingTotal MISSING"})"
                },
            )

            val grantAllRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, (6 * d).roundToInt(), 0, (6 * d).roundToInt())
            }
            grantAllRow.addView(
                pill(
                    if (missingTotal == 0) "✅ All Core Permissions Granted" else "⚡ Request All Core Permissions ($missingTotal)",
                    if (missingTotal == 0) Color.parseColor("#22C55E") else SenviaUiChrome.ACCENT_GOLD,
                    active = missingTotal > 0,
                ) {
                    SenviaPreferredAppsAndPermissionsManager.requestAllMissingPermissions(activity)
                },
            )
            permsCard.addView(grantAllRow)

            for (suite in SenviaPreferredAppsAndPermissionsManager.PermissionSuite.values()) {
                val (granted, total) = SenviaPreferredAppsAndPermissionsManager.suitePermissionCounts(activity, suite)
                val done = granted == total
                val rowCard = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = SenviaUiChrome.roundedPanel(
                        SenviaUiChrome.BG_DEEP,
                        if (done) Color.parseColor("#22C55E") else SenviaUiChrome.PRIMARY_CYAN,
                        12f,
                        1,
                    )
                    val p = (9 * d).roundToInt()
                    setPadding(p, p, p, p)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = (6 * d).roundToInt() }
                }
                rowCard.addView(
                    TextView(activity).apply {
                        typeface = tf
                        textSize = 10.6f
                        setTextColor(SenviaUiChrome.TEXT_ICE)
                        text = "${suite.title}  [$granted/$total]\n${suite.subtitle}"
                    },
                )
                if (!done) {
                    val bRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, (6 * d).roundToInt(), 0, 0)
                    }
                    bRow.addView(
                        pill("Grant ${total - granted} Missing", SenviaUiChrome.PRIMARY_CYAN) {
                            SenviaPreferredAppsAndPermissionsManager.requestSuitePermissions(activity, suite)
                        },
                    )
                    rowCard.addView(bRow)
                }
                permsCard.addView(rowCard)
            }
            bodyCol.addView(permsCard)
            SenviaPreferences.applyGlobalTypography(bodyCol, activity, forceTraversal = true)
        }

        rebuildConcierge()
        SenviaPreferences.applyGlobalTypography(root, activity, forceTraversal = true)
        content.addView(
            root,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        root.requestFocus()

        if (Build.VERSION.SDK_INT >= 33) {
            val cb = OnBackInvokedCallback { dismissConcierge() }
            backCb = cb
            runCatching {
                activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    cb,
                )
            }
        }
    }
}
