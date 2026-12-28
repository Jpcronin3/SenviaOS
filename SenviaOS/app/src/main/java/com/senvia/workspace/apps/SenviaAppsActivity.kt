package com.senvia.workspace.apps

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.SenviaPackageCache
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.audio.SenviaSpeechCommandOverlay
import com.senvia.workspace.cad.SenviaWavefrontObjCadStudioOverlay
import com.senvia.workspace.config.SenviaSystemUpdateOverlay
import com.senvia.workspace.crypto.SenviaArk64CryptoStudioOverlay
import com.senvia.workspace.hardware.SenviaHardwareCatalogOverlay
import com.senvia.workspace.hardware.SenviaRpiHardwareControlOverlay
import com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay
import com.senvia.workspace.ui.SenviaDialerAndRolesConciergeOverlay
import com.senvia.workspace.ui.SenviaNavigation
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.ui.WorkspaceNavBar
import java.util.Locale
import kotlin.math.abs

/**
 * Graphical Senvia App Drawer (`SenviaAppsActivity`) with Off-UI-Thread Package Cache
 * and Zero-Latency Swipe-Down-to-Close.
 */
class SenviaAppsActivity : Activity() {

    private var allApps: List<SenviaPackageCache.LaunchableAppEntry> = emptyList()
    private var currentFilterQuery: String = ""
    private lateinit var gridContainer: LinearLayout
    private lateinit var scrollContainer: ScrollView
    private lateinit var countBadge: TextView
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var startedAtScrollTop = false
    private var startedNearEdgeForBack = false
    private var hasRenderedAppsOnce = false
    private var backInvokedCallback: Any? = null

    private fun registerModernBackToHomeCallback() {
        if (Build.VERSION.SDK_INT >= 33 && backInvokedCallback == null) {
            val cb = OnBackInvokedCallback {
                handleBackToHomeGesture()
            }
            backInvokedCallback = cb
            this.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb,
            )
        }
    }

    private fun handleBackToHomeGesture() {
        if (SenviaNavigation.hasAnyOpenOverlay(this)) {
            SenviaNavigation.dismissAllOverlaysOn(this)
            return
        }
        SenviaNavigation.returnToHomeScreen(this)
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) {
            val cb = backInvokedCallback as? OnBackInvokedCallback
            if (cb != null) {
                runCatching { this.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb) }
            }
            backInvokedCallback = null
        }
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        handleBackToHomeGesture()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            handleBackToHomeGesture()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerModernBackToHomeCallback()
        allApps = SenviaPackageCache.peekLaunchables()

        val flingDetector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onFling(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    velocityX: Float,
                    velocityY: Float,
                ): Boolean {
                    if (e1 != null && startedAtScrollTop) {
                        val dy = e2.y - e1.y
                        val dx = abs(e2.x - e1.x)
                        if (dy > 95f && dy > dx * 1.2f && velocityY > 220f) {
                            closeDrawer()
                            return true
                        }
                    }
                    return false
                }
            },
        )

        val root = object : LinearLayout(this) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        touchStartX = ev.rawX
                        touchStartY = ev.rawY
                        val edgePx = 32f * resources.displayMetrics.density
                        val screenW = resources.displayMetrics.widthPixels.toFloat().coerceAtLeast(320f)
                        startedNearEdgeForBack = (ev.rawX <= edgePx || ev.rawX >= screenW - edgePx)
                        startedAtScrollTop = (!::scrollContainer.isInitialized || scrollContainer.scrollY <= 4)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dy = ev.rawY - touchStartY
                        val dx = abs(ev.rawX - touchStartX)
                        if (startedNearEdgeForBack && dx > 110f && dx > abs(dy) * 1.4f) {
                            handleBackToHomeGesture()
                            return true
                        }
                        if (startedAtScrollTop && scrollContainer.scrollY <= 4) {
                            if (dy > 165f && dy > dx * 1.35f) {
                                closeDrawer()
                                return true
                            }
                        }
                    }
                }
                if (flingDetector.onTouchEvent(ev)) {
                    return true
                }
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            setPadding(16, 20, 16, 16)
        }

        val handleWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, 4, 0, 10)
            setOnClickListener { closeDrawer() }
        }
        handleWrap.addView(
            View(this).apply {
                background = SenviaUiChrome.roundedPanel(
                    fillColor = SenviaUiChrome.PRIMARY_CYAN,
                    strokeColor = SenviaUiChrome.PRIMARY_CYAN,
                    radiusPx = 8f,
                    strokeWidthPx = 0,
                )
                layoutParams = LinearLayout.LayoutParams(96, 8)
            }
        )
        handleWrap.addView(
            TextView(this).apply {
                text = "← BACK OR SWIPE DOWN FOR HOME SCREEN"
                typeface = SenviaPreferences.activeTypeface(this@SenviaAppsActivity)
                textSize = 9.5f
                setTextColor(SenviaUiChrome.MUTED_SLATE)
                setPadding(0, 4, 0, 0)
            }
        )
        root.addView(handleWrap)

        root.addView(WorkspaceNavBar.create(this, activeTab = "apps"))

        val searchBarRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(4, 12, 4, 10)
        }

        val searchInput = EditText(this).apply {
            hint = "Filter apps (Phone, Camera, Settings, Termux)..."
            setHintTextColor(0xFF64748B.toInt())
            setTextColor(SenviaUiChrome.TEXT_ICE)
            typeface = SenviaPreferences.activeTypeface(this@SenviaAppsActivity)
            textSize = 13f
            setSingleLine(true)
            background = SenviaUiChrome.roundedPanel(
                fillColor = SenviaUiChrome.CARD_TOP,
                strokeColor = SenviaUiChrome.BORDER_TEAL,
                radiusPx = 20f,
                strokeWidthPx = 2,
            )
            setPadding(22, 14, 22, 14)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    currentFilterQuery = s?.toString().orEmpty()
                    populateGrid(currentFilterQuery)
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        searchBarRow.addView(searchInput)

        countBadge = TextView(this).apply {
            typeface = SenviaPreferences.activeTypeface(this@SenviaAppsActivity)
            textSize = 11f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(14, 0, 6, 0)
        }
        searchBarRow.addView(countBadge)
        root.addView(searchBarRow)

        val studiosScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(4, 0, 4, 8)
        }
        val studiosRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val studioTf = SenviaPreferences.activeTypeface(this)
        fun studioChip(label: String, border: Int, onClick: () -> Unit): Button = Button(this).apply {
            typeface = studioTf
            textSize = 10.2f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            text = label
            setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(0xFF0A2027.toInt(), border, 14f, 1)
            setPadding(20, 10, 20, 10)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = 10
            }
            setOnClickListener { onClick() }
        }
        studiosRow.addView(studioChip("🌲 Sanctuary Sim", Color.parseColor("#4ADE80")) {
            SenviaSimulatorsStudioOverlay.open(this, SenviaSimulatorsStudioOverlay.TAB_SANCTUARY)
        })
        studiosRow.addView(studioChip("Simple Home", SenviaUiChrome.ACCENT_GOLD) {
            SenviaPreferences.setShellHomeMode(this, SenviaPreferences.HOME_MODE_SIMPLE)
            SenviaNavigation.returnToHomeScreen(this)
        })
        studiosRow.addView(studioChip("📞 Dialer & Roles", SenviaUiChrome.PRIMARY_CYAN) {
            SenviaDialerAndRolesConciergeOverlay.open(this)
        })
        studiosRow.addView(studioChip("🎤 Voice Command", SenviaUiChrome.ACCENT_GOLD) {
            SenviaSpeechCommandOverlay.open(this)
        })
        studiosRow.addView(studioChip("🤖 RPi PID & Servo", SenviaUiChrome.PRIMARY_CYAN) {
            SenviaRpiHardwareControlOverlay.open(this)
        })
        studiosRow.addView(studioChip("🖧 Cluster Mesh", SenviaUiChrome.ACCENT_GOLD) {
            com.senvia.workspace.net.SenviaClusterMeshOverlay.open(this)
        })
        studiosRow.addView(studioChip("🧭 Limits & Catalog", SenviaUiChrome.ACCENT_GOLD) {
            SenviaHardwareCatalogOverlay.open(this)
        })
        studiosRow.addView(studioChip("🔄 System Update", SenviaUiChrome.BORDER_TEAL) {
            SenviaSystemUpdateOverlay.open(this)
        })
        studiosRow.addView(studioChip("🛡 ARK-64 Vault", SenviaUiChrome.ACCENT_GOLD) {
            SenviaArk64CryptoStudioOverlay.open(this)
        })
        studiosRow.addView(studioChip("📐 3D .OBJ CAD", SenviaUiChrome.PRIMARY_CYAN) {
            SenviaWavefrontObjCadStudioOverlay.open(this, null)
        })
        studiosRow.addView(studioChip("✒ Stylus Studio", SenviaUiChrome.ACCENT_GOLD) {
            com.senvia.workspace.stylus.SenviaStylusStudioOverlay.open(this)
        })
        studiosRow.addView(studioChip("⚙ Core VM & Keep", SenviaUiChrome.PRIMARY_CYAN) {
            com.senvia.workspace.core.SenviaCorePackagesOverlay.open(this)
        })
        studiosRow.addView(studioChip("🗺 World Atlas", SenviaUiChrome.ACCENT_GOLD) {
            com.senvia.workspace.grove.SenviaWorldAtlasAndNavigationLineage.showWorldAtlasDialog(this)
        })
        studiosRow.addView(studioChip("🛰 ISS Space Sim", SenviaUiChrome.ACCENT_GOLD) {
            SenviaSimulatorsStudioOverlay.open(this, SenviaSimulatorsStudioOverlay.TAB_SPACE_ISS)
        })
        studiosRow.addView(studioChip("🤿 Reef & Shipwreck", SenviaUiChrome.PRIMARY_CYAN) {
            SenviaSimulatorsStudioOverlay.open(this, SenviaSimulatorsStudioOverlay.TAB_UNDERWATER)
        })
        studiosRow.addView(studioChip("✈ Flight & Dogfight", SenviaUiChrome.BORDER_TEAL) {
            SenviaSimulatorsStudioOverlay.open(this, SenviaSimulatorsStudioOverlay.TAB_FLIGHT)
        })
        studiosScroll.addView(studiosRow)
        root.addView(studiosScroll)

        scrollContainer = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        gridContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 4, 0, 20)
        }
        scrollContainer.addView(gridContainer)
        root.addView(scrollContainer)

        populateGrid(currentFilterQuery)
        setContentView(root)
        refreshLaunchablesOffUi(force = false)
    }

    private fun closeDrawer() {
        handleBackToHomeGesture()
    }

    override fun onResume() {
        super.onResume()
        refreshLaunchablesOffUi(force = false)
    }

    private fun refreshLaunchablesOffUi(force: Boolean) {
        SenviaPackageCache.loadLaunchablesAsync(
            context = this,
            force = force,
            activityForCallback = this,
        ) { fresh ->
            val changed = fresh.size != allApps.size ||
                (fresh.isNotEmpty() && allApps.isNotEmpty() && fresh.first().packageName != allApps.first().packageName)
            allApps = fresh
            if (changed || !hasRenderedAppsOnce) {
                populateGrid(currentFilterQuery)
            }
        }
    }

    private fun populateGrid(queryRaw: String) {
        if (!SenviaSafeUi.isActivityAlive(this) || !::gridContainer.isInitialized) return
        gridContainer.removeAllViews()
        val tf = SenviaPreferences.activeTypeface(this)
        val q = queryRaw.trim().lowercase(Locale.US)
        val filtered = if (q.isEmpty()) {
            allApps
        } else {
            allApps.filter { it.labelLower.contains(q) || it.packageLower.contains(q) }
        }
        countBadge.text = if (allApps.isEmpty()) "..." else "${filtered.size}"

        if (allApps.isEmpty()) {
            gridContainer.addView(
                TextView(this).apply {
                    typeface = tf
                    textSize = 12f
                    setTextColor(SenviaUiChrome.MUTED_SLATE)
                    setPadding(16, 24, 16, 24)
                    text = "Indexing installed applications..."
                }
            )
            return
        }

        hasRenderedAppsOnce = true
        val showSanctuaryCard = q.isEmpty() || "sanctuary grove sim ecology".contains(q) || q in "sanctuary"
        if (showSanctuaryCard) {
            val sanctBanner = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = SenviaUiChrome.roundedPanel(0xFF0B2724.toInt(), Color.parseColor("#4ADE80"), 18f, 2)
                setPadding(18, 12, 18, 12)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(4, 2, 4, 8) }
                setOnClickListener {
                    SenviaSimulatorsStudioOverlay.open(this@SenviaAppsActivity, SenviaSimulatorsStudioOverlay.TAB_SANCTUARY)
                }
            }
            sanctBanner.addView(TextView(this).apply {
                typeface = tf
                textSize = 12.2f
                setTextColor(Color.parseColor("#86EFAC"))
                text = "🌲 Sanctuary Grove 3D Simulator\nOpenGL ES 2.0 Ecology, Biomes, Fauna & Weather (Silent Launch)"
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            sanctBanner.addView(TextView(this).apply {
                typeface = tf
                textSize = 10.5f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "OPEN ▸"
            })
            gridContainer.addView(sanctBanner)
        }
        val cols = 4
        var rowLayout: LinearLayout? = null
        for ((idx, app) in filtered.withIndex()) {
            if (idx % cols == 0) {
                rowLayout = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { setMargins(0, 6, 0, 6) }
                }
                gridContainer.addView(rowLayout)
            }

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = SenviaUiChrome.roundedPanel(
                    fillColor = SenviaUiChrome.CARD_TOP,
                    strokeColor = SenviaUiChrome.BORDER_TEAL,
                    radiusPx = 22f,
                    strokeWidthPx = 1,
                )
                setPadding(10, 18, 10, 14)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(5, 0, 5, 0)
                }
                setOnClickListener { launchApp(app) }
                setOnLongClickListener {
                    val entryId = "app:${app.packageName}/${app.activityName}"
                    val alreadyPinned = SenviaPreferences.isSimpleHomeEntryPinned(this@SenviaAppsActivity, entryId)
                    val pinLabel = if (alreadyPinned) "Remove from Simple Homescreen" else "Add to Simple Homescreen"
                    android.app.AlertDialog.Builder(this@SenviaAppsActivity)
                        .setTitle(app.label)
                        .setItems(arrayOf(pinLabel, "Launch ${app.label}", "Android App Info")) { _, which ->
                            when (which) {
                                0 -> {
                                    if (alreadyPinned) {
                                        SenviaPreferences.removeSimpleHomeApp(this@SenviaAppsActivity, entryId)
                                        Toast.makeText(this@SenviaAppsActivity, "Removed ${app.label} from Simple Home", Toast.LENGTH_SHORT).show()
                                    } else {
                                        SenviaPreferences.addSimpleHomeApp(
                                            this@SenviaAppsActivity,
                                            SenviaPreferences.SimpleHomeAppEntry(
                                                id = entryId,
                                                kind = "app",
                                                label = app.label,
                                                packageName = app.packageName,
                                                activityName = app.activityName,
                                            ),
                                        )
                                        Toast.makeText(this@SenviaAppsActivity, "Added ${app.label} to Simple Home", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                1 -> launchApp(app)
                                2 -> openAppDetails(app)
                            }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                    true
                }
            }

            card.addView(
                ImageView(this).apply {
                    setImageDrawable(app.icon)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(104, 104)
                }
            )

            card.addView(
                TextView(this).apply {
                    text = app.label
                    typeface = tf
                    textSize = 11f
                    gravity = Gravity.CENTER
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    setPadding(4, 10, 4, 0)
                }
            )
            rowLayout?.addView(card)
        }

        val rem = filtered.size % cols
        if (rem != 0 && rowLayout != null) {
            for (pad in 0 until (cols - rem)) {
                rowLayout.addView(
                    LinearLayout(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply { setMargins(5, 0, 5, 0) }
                    }
                )
            }
        }
    }

    private fun launchApp(app: SenviaPackageCache.LaunchableAppEntry) {
        runCatching {
            val launch = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                component = ComponentName(app.packageName, app.activityName)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            }
            startActivity(launch)
        }.onFailure { err ->
            Toast.makeText(this, "Launch failed: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openAppDetails(app: SenviaPackageCache.LaunchableAppEntry) {
        runCatching {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${app.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
