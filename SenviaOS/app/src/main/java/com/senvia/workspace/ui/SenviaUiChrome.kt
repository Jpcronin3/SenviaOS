package com.senvia.workspace.ui

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import com.senvia.workspace.config.SenviaPreferences
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class SenviaThemePreset(
    val id: String,
    val label: String,
    val jsonFileName: String,
    val bgHex: String,
    val deepHex: String,
    val cardTopArgb: Int,
    val cardBottomArgb: Int,
    val gridHex: String,
    val primaryHex: String,
    val specularHex: String,
    val secondaryHex: String,
    val accentHex: String,
    val mutedHex: String,
    val textHex: String,
) {
    CANOPY_CYAN(
        id = "canopy_cyan",
        label = "Canopy Cyan (Default)",
        jsonFileName = "canopy_cyan.json",
        bgHex = "#030B0E",
        deepHex = "#071417",
        cardTopArgb = 0xEE0D2227.toInt(),
        cardBottomArgb = 0xF4061215.toInt(),
        gridHex = "#1627848A",
        primaryHex = "#63D5D8",
        specularHex = "#A7EAF2",
        secondaryHex = "#1F5E66",
        accentHex = "#D9C598",
        mutedHex = "#486C72",
        textHex = "#E4F9FA",
    ),
    HOT_PINK(
        id = "hot_pink",
        label = "Hot Pink",
        jsonFileName = "hot_pink.json",
        bgHex = "#0D030A",
        deepHex = "#180612",
        cardTopArgb = 0xEE2B0B20.toInt(),
        cardBottomArgb = 0xF414050E.toInt(),
        gridHex = "#1EFF2E93",
        primaryHex = "#FF2E93",
        specularHex = "#FF85C2",
        secondaryHex = "#8A1450",
        accentHex = "#FF9CEE",
        mutedHex = "#9E527B",
        textHex = "#FFF0F7",
    ),
    DARK_RED_DUO(
        id = "dark_red_duo",
        label = "Dark Red Duo (Crimson & Oxblood)",
        jsonFileName = "dark_red_duo.json",
        bgHex = "#0B0204",
        deepHex = "#170508",
        cardTopArgb = 0xEE2A080E.toInt(),
        cardBottomArgb = 0xF4150307.toInt(),
        gridHex = "#209E1B2B",
        primaryHex = "#C41E3A",
        specularHex = "#E35368",
        secondaryHex = "#5C0A16",
        accentHex = "#8B1A2B",
        mutedHex = "#7E3B45",
        textHex = "#FAE8EB",
    ),
    NATURAL_GREENS(
        id = "natural_greens",
        label = "Natural Greens (Forest & Sage)",
        jsonFileName = "natural_greens.json",
        bgHex = "#040B06",
        deepHex = "#09160D",
        cardTopArgb = 0xEE102617.toInt(),
        cardBottomArgb = 0xF407130B.toInt(),
        gridHex = "#1C4E8C5E",
        primaryHex = "#68B684",
        specularHex = "#A8DEC0",
        secondaryHex = "#265336",
        accentHex = "#B7D39C",
        mutedHex = "#567A61",
        textHex = "#ECF6EE",
    ),
    AFTER_DUSK(
        id = "after_dusk",
        label = "After Dusk (Twilight Grey & Fireflies)",
        jsonFileName = "after_dusk.json",
        bgHex = "#1B1F24",
        deepHex = "#242A30",
        cardTopArgb = 0xEE2E353D.toInt(),
        cardBottomArgb = 0xF41E2329.toInt(),
        gridHex = "#2454606A",
        primaryHex = "#94B4AC",
        specularHex = "#C5DBD5",
        secondaryHex = "#434E58",
        accentHex = "#E8CA78",
        mutedHex = "#8896A0",
        textHex = "#E6ECEF",
    ),
    RETRO_AMBER_CRT(
        id = "retro_amber_crt",
        label = "Retro Amber CRT (Orange & Black)",
        jsonFileName = "retro_amber_crt.json",
        bgHex = "#030200",
        deepHex = "#0D0700",
        cardTopArgb = 0xF21A0E02.toInt(),
        cardBottomArgb = 0xF6090400.toInt(),
        gridHex = "#24FF8C00",
        primaryHex = "#FF8C00",
        specularHex = "#FFD07B",
        secondaryHex = "#7A3E00",
        accentHex = "#FFB000",
        mutedHex = "#9A5B1A",
        textHex = "#FFE0A3",
    ),
    RETRO_GREEN_CRT(
        id = "retro_green_crt",
        label = "Retro Green CRT (Phosphor & Black)",
        jsonFileName = "retro_green_crt.json",
        bgHex = "#010401",
        deepHex = "#031004",
        cardTopArgb = 0xF2071F0A.toInt(),
        cardBottomArgb = 0xF6020B03.toInt(),
        gridHex = "#2433FF33",
        primaryHex = "#33FF33",
        specularHex = "#99FF99",
        secondaryHex = "#116618",
        accentHex = "#66FF66",
        mutedHex = "#259632",
        textHex = "#CCFFCC",
    ),
    COGNITIVE_HEX_GOLD(
        id = "cognitive_hex_gold",
        label = "Cognitive Hex Gold (Cockpit)",
        jsonFileName = "cognitive_hex_gold.json",
        bgHex = "#050C12",
        deepHex = "#0A1620",
        cardTopArgb = 0xEE0D2230.toInt(),
        cardBottomArgb = 0xF4061119.toInt(),
        gridHex = "#1E29E3F5",
        primaryHex = "#29E3F5",
        specularHex = "#A5F3FC",
        secondaryHex = "#1B4D5C",
        accentHex = "#F0B849",
        mutedHex = "#5B7B8A",
        textHex = "#E6F8FC",
    ),
    BIOLUM_EMERALD(
        id = "biolum_emerald",
        label = "Bioluminescent Emerald (Lexicon)",
        jsonFileName = "biolum_emerald.json",
        bgHex = "#02130D",
        deepHex = "#052117",
        cardTopArgb = 0xEE0A2E21.toInt(),
        cardBottomArgb = 0xF403160F.toInt(),
        gridHex = "#1E1ED796",
        primaryHex = "#1ED796",
        specularHex = "#86EFAC",
        secondaryHex = "#0F5138",
        accentHex = "#6EE7B7",
        mutedHex = "#3E7B63",
        textHex = "#E6FFF5",
    ),
    PARCHMENT_RITUAL_AMBER(
        id = "parchment_amber",
        label = "Scriptorium Amber & Brass",
        jsonFileName = "parchment_amber.json",
        bgHex = "#140D05",
        deepHex = "#211609",
        cardTopArgb = 0xEE2E1F0D.toInt(),
        cardBottomArgb = 0xF4170F06.toInt(),
        gridHex = "#1EE5B54F",
        primaryHex = "#E5B54F",
        specularHex = "#FDE68A",
        secondaryHex = "#6B4E1B",
        accentHex = "#F59E0B",
        mutedHex = "#9C7C44",
        textHex = "#FAF0D7",
    ),
    ALPHEU_OBSERVATORY_INDIGO(
        id = "alpheu_indigo",
        label = "Alpheu Observatory Indigo",
        jsonFileName = "alpheu_indigo.json",
        bgHex = "#060D1A",
        deepHex = "#0C182E",
        cardTopArgb = 0xEE11223E.toInt(),
        cardBottomArgb = 0xF4081122.toInt(),
        gridHex = "#1E38BDF8",
        primaryHex = "#38BDF8",
        specularHex = "#BAE6FD",
        secondaryHex = "#1E3A5F",
        accentHex = "#F59E0B",
        mutedHex = "#64748B",
        textHex = "#F0F9FF",
    );

    val isRetroComputerCrt: Boolean
        get() = this == RETRO_AMBER_CRT || this == RETRO_GREEN_CRT

    companion object {
        fun fromId(raw: String?): SenviaThemePreset =
            values().firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: CANOPY_CYAN
    }
}

/**
 * Dynamic Systemwide Theme & Glassmorphic Surface Factory (`v1.0.9`).
 * Exposes live theme colors across all Workspace screens while staying source-compatible
 * with all `SenviaUiChrome.*` color references.
 */
object SenviaUiChrome {
    @Volatile var activePreset: SenviaThemePreset = SenviaThemePreset.CANOPY_CYAN
        private set

    @Volatile var BG_ABYSS: Int = Color.parseColor(SenviaThemePreset.CANOPY_CYAN.bgHex)
        private set
    @Volatile var BG_DEEP: Int = Color.parseColor(SenviaThemePreset.CANOPY_CYAN.deepHex)
        private set
    @Volatile var CARD_TOP: Int = SenviaThemePreset.CANOPY_CYAN.cardTopArgb
        private set
    @Volatile var CARD_BOTTOM: Int = SenviaThemePreset.CANOPY_CYAN.cardBottomArgb
        private set
    @Volatile var BORDER_TEAL: Int = Color.parseColor(SenviaThemePreset.CANOPY_CYAN.secondaryHex)
        private set
    @Volatile var PRIMARY_CYAN: Int = Color.parseColor(SenviaThemePreset.CANOPY_CYAN.primaryHex)
        private set
    @Volatile var SPECULAR_CYAN: Int = Color.parseColor(SenviaThemePreset.CANOPY_CYAN.specularHex)
        private set
    @Volatile var ACCENT_GOLD: Int = Color.parseColor(SenviaThemePreset.CANOPY_CYAN.accentHex)
        private set
    @Volatile var MUTED_SLATE: Int = Color.parseColor(SenviaThemePreset.CANOPY_CYAN.mutedHex)
        private set
    @Volatile var TEXT_ICE: Int = Color.parseColor(SenviaThemePreset.CANOPY_CYAN.textHex)
        private set

    fun applyPreset(preset: SenviaThemePreset) {
        activePreset = preset
        BG_ABYSS = Color.parseColor(preset.bgHex)
        BG_DEEP = Color.parseColor(preset.deepHex)
        CARD_TOP = preset.cardTopArgb
        CARD_BOTTOM = preset.cardBottomArgb
        BORDER_TEAL = Color.parseColor(preset.secondaryHex)
        PRIMARY_CYAN = Color.parseColor(preset.primaryHex)
        SPECULAR_CYAN = Color.parseColor(preset.specularHex)
        ACCENT_GOLD = Color.parseColor(preset.accentHex)
        MUTED_SLATE = Color.parseColor(preset.mutedHex)
        TEXT_ICE = Color.parseColor(preset.textHex)
    }

    fun applyNatureGreenModifier(dusk: Boolean = activePreset == SenviaThemePreset.AFTER_DUSK) {
        if (dusk) {
            BG_ABYSS = Color.parseColor("#1A1F22")
            BG_DEEP = Color.parseColor("#232A2D")
            CARD_TOP = 0xEE2B3438.toInt()
            CARD_BOTTOM = 0xF41C2326.toInt()
            BORDER_TEAL = Color.parseColor("#445B56")
            PRIMARY_CYAN = Color.parseColor("#86B89E")
            SPECULAR_CYAN = Color.parseColor("#BCE0CD")
            ACCENT_GOLD = Color.parseColor("#EBD07E")
            MUTED_SLATE = Color.parseColor("#829492")
            TEXT_ICE = Color.parseColor("#E4ECE9")
        } else {
            BG_ABYSS = Color.parseColor("#040E07")
            BG_DEEP = Color.parseColor("#081A0E")
            CARD_TOP = 0xEE0F2918.toInt()
            CARD_BOTTOM = 0xF406140B.toInt()
            BORDER_TEAL = Color.parseColor("#286B43")
            PRIMARY_CYAN = Color.parseColor("#5EE08E")
            SPECULAR_CYAN = Color.parseColor("#B5F7CA")
            ACCENT_GOLD = Color.parseColor("#E3DC8C")
            MUTED_SLATE = Color.parseColor("#558366")
            TEXT_ICE = Color.parseColor("#ECFAF0")
        }
    }

    fun syncFromContext(context: Context) {
        val prefs = context.applicationContext
            .getSharedPreferences("senvia_global_config", Context.MODE_PRIVATE)
        val raw = prefs.getString("theme_preset", SenviaThemePreset.CANOPY_CYAN.id)
        applyPreset(SenviaThemePreset.fromId(raw))
        if (prefs.getBoolean("nature_modifier_enabled", false)) {
            applyNatureGreenModifier(activePreset == SenviaThemePreset.AFTER_DUSK)
        }
    }

    fun applyImmersiveSystemBars(activity: Activity) {
        syncFromContext(activity)
        runCatching {
            val w = activity.window ?: return
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            @Suppress("DEPRECATION")
            run {
                w.statusBarColor = BG_ABYSS
                w.navigationBarColor = BG_ABYSS
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    w.navigationBarDividerColor = 0x00000000
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val attrs = w.attributes
                if (attrs.layoutInDisplayCutoutMode != WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS) {
                    attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    w.attributes = attrs
                }
                val ic = w.insetsController
                ic?.setSystemBarsAppearance(
                    0,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val attrs = w.attributes
                if (attrs.layoutInDisplayCutoutMode != WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES) {
                    attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    w.attributes = attrs
                }
            }

            // Android 15 (API 35) & Android 16 (API 36) targetSdk >= 35 Edge-to-Edge safe-area inset guard
            // for all non-Home Workspace Activities (SenviaHomeActivity manages its own SenviaRootCanopyStack).
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                activity.javaClass.simpleName != "SenviaHomeActivity"
            ) {
                val content = activity.findViewById<View>(android.R.id.content)
                if (content != null) {
                    content.setBackgroundColor(BG_ABYSS)
                    content.setOnApplyWindowInsetsListener { v, insets ->
                        val bars = insets.getInsetsIgnoringVisibility(
                            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                        )
                        val ime = insets.getInsets(WindowInsets.Type.ime())
                        val loc = IntArray(2)
                        v.getLocationOnScreen(loc)
                        val dispH = v.resources.displayMetrics.heightPixels
                        val dispW = v.resources.displayMetrics.widthPixels
                        val myH = if (v.height > 0) v.height else dispH
                        val myW = if (v.width > 0) v.width else dispW
                        val padL = (bars.left - loc[0].coerceAtLeast(0)).coerceAtLeast(0)
                        val padT = (bars.top - loc[1].coerceAtLeast(0)).coerceAtLeast(0)
                        val padR = (bars.right - (dispW - (loc[0].coerceAtLeast(0) + myW)).coerceAtLeast(0)).coerceAtLeast(0)
                        val rawBot = max(bars.bottom, ime.bottom)
                        val padB = (rawBot - (dispH - (loc[1].coerceAtLeast(0) + myH)).coerceAtLeast(0)).coerceAtLeast(0)
                        if (v.paddingLeft != padL || v.paddingTop != padT || v.paddingRight != padR || v.paddingBottom != padB) {
                            v.setPadding(padL, padT, padR, padB)
                        }
                        insets
                    }
                }
            }
        }
    }

    fun roundedPanel(
        fillColor: Int = CARD_TOP,
        strokeColor: Int = BORDER_TEAL,
        radiusPx: Float = 22f,
        strokeWidthPx: Int = 2,
    ): GradientDrawable {
        val r = (fillColor ushr 16) and 0xFF
        val g = (fillColor ushr 8) and 0xFF
        val b = fillColor and 0xFF
        val a = (fillColor ushr 24) and 0xFF
        val darker = (a shl 24) or (((r * 65) / 100) shl 16) or (((g * 68) / 100) shl 8) or ((b * 72) / 100)
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(fillColor, darker),
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            if (strokeWidthPx > 0) {
                setStroke(strokeWidthPx, strokeColor)
            }
        }
    }
}

/**
 * Dynamic Display Adaptation & Multi-Form-Factor Layout Scaler (`SenviaResponsiveMetrics`, `vSovereign`):
 * Adapts canvas heights, 1:1 square synth viewports, simulator touch-pad dimensions, outer gutters,
 * and typography smoothly across compact phones (< 360dp), standard phones (360..599dp),
 * foldables/phablets (600..839dp), and widescreen tablets/desktop displays (>= 840dp).
 */
object SenviaResponsiveMetrics {
    data class ScreenProfile(
        val density: Float,
        val widthPx: Int,
        val heightPx: Int,
        val widthDp: Float,
        val heightDp: Float,
        val smallestWidthDp: Float,
        val isLandscape: Boolean,
        val isTabletOrFoldable: Boolean,
        val isCompactPhone: Boolean,
        val controlScale: Float,
        val horizontalPadPx: Int,
        val squareSynthSidePx: Int,
        val spectrumHeightPx: Int,
        val simViewportHeightPx: Int,
    )

    fun of(context: Context): ScreenProfile {
        val dm = context.resources.displayMetrics
        val d = dm.density.coerceAtLeast(1f)
        val wPx = dm.widthPixels.coerceAtLeast(320)
        val hPx = dm.heightPixels.coerceAtLeast(480)
        val wDp = wPx / d
        val hDp = hPx / d
        val minDp = kotlin.math.min(wDp, hDp)
        val isLand = wPx > hPx
        val isTab = minDp >= 600f
        val isCompact = minDp < 355f
        val ctrlScale = when {
            minDp >= 720f -> 1.48f
            minDp >= 600f -> 1.38f
            isCompact -> 1.18f
            else -> 1.32f
        }
        val hPad = when {
            wDp >= 960f -> (28f * d).toInt()
            wDp >= 640f -> (18f * d).toInt()
            isCompact -> (8f * d).toInt()
            else -> (12f * d).toInt()
        }
        val maxSquareDp = if (isLand) (hDp * 0.78f).coerceIn(260f, 540f) else (wDp - 36f).coerceIn(268f, 520f)
        val sqSidePx = (maxSquareDp * d).toInt()
        val specH = ((if (isTab) 246f else if (isCompact) 188f else 212f) * d).toInt()
        val simH = ((if (isTab) 490f else if (isLand) (hDp * 0.76f).coerceAtLeast(270f) else 392f) * d).toInt()
        return ScreenProfile(
            density = d,
            widthPx = wPx,
            heightPx = hPx,
            widthDp = wDp,
            heightDp = hDp,
            smallestWidthDp = minDp,
            isLandscape = isLand,
            isTabletOrFoldable = isTab,
            isCompactPhone = isCompact,
            controlScale = ctrlScale,
            horizontalPadPx = hPad,
            squareSynthSidePx = sqSidePx,
            spectrumHeightPx = specH,
            simViewportHeightPx = simH,
        )
    }
}

/**
 * Reusable 2-Layer Persistent Toolbox Menu (`SenviaTwoLayerToolboxPopup`):
 *   - Layer 1: 100%-visible category selector bar at the top of the panel
 *   - Layer 2: Scrollable persistent sub-panel for that category's actions & toggles
 * Selecting an item with `closeOnSelect = false` updates the view immediately while keeping
 * the toolbox open so users can configure multiple options without reopening the menu.
 */
object SenviaTwoLayerToolboxPopup {

    data class ToolboxItem(
        val labelProvider: () -> String,
        val activeProvider: () -> Boolean = { false },
        val accentArgb: Int = SenviaUiChrome.PRIMARY_CYAN,
        val closeOnSelect: Boolean = false,
        val onSelect: () -> Unit,
    )

    data class ToolboxCategory(
        val title: String,
        val accentArgb: Int = SenviaUiChrome.ACCENT_GOLD,
        val items: List<ToolboxItem>,
    )

    fun show(
        context: Context,
        anchor: View,
        title: String,
        categories: List<ToolboxCategory>,
        initialCategoryIdx: Int = 0,
        onAnyActionApplied: (() -> Unit)? = null,
    ): PopupWindow? {
        if (categories.isEmpty()) return null
        val dm = context.resources.displayMetrics
        val d = dm.density.coerceAtLeast(1f)
        val screenW = dm.widthPixels.coerceAtLeast(320)
        val screenH = dm.heightPixels.coerceAtLeast(480)
        val tf = SenviaPreferences.activeTypeface(context)
        val fs = SenviaPreferences.fontScale(context)

        val anchorLoc = IntArray(2)
        anchor.getLocationInWindow(anchorLoc)
        val ax = anchorLoc[0]
        val ay = anchorLoc[1]
        val ah = anchor.height.coerceAtLeast(1)
        val aw = anchor.width.coerceAtLeast(1)

        val padScreen = (8f * d).roundToInt()
        val gapAnchor = (6f * d).roundToInt()
        val spaceAbove = (ay - gapAnchor - padScreen).coerceAtLeast(0)
        val spaceBelow = (screenH - (ay + ah) - gapAnchor - padScreen).coerceAtLeast(0)
        val openAbove = spaceAbove > spaceBelow && spaceAbove >= (175f * d).roundToInt()
        val availableVerticalPx = (if (openAbove) spaceAbove else spaceBelow).coerceAtLeast((130f * d).roundToInt())
        val maxPopupH = min((screenH * 0.68f).roundToInt(), availableVerticalPx)
        val chromeOverheadPx = (92f * d).roundToInt()
        val maxLayer2H = (maxPopupH - chromeOverheadPx).coerceIn((78f * d).roundToInt(), (screenH * 0.44f).roundToInt())

        val popW = (screenW - padScreen * 2).coerceAtLeast((280f * d).roundToInt())
        val quarterScreenMinW = (screenW * 0.25f).roundToInt()
        val targetX = (ax + aw - popW).coerceIn(padScreen, (screenW - popW - padScreen).coerceAtLeast(padScreen))
        fun computeTargetY(measuredH: Int): Int {
            return if (openAbove) {
                (ay - measuredH - gapAnchor).coerceAtLeast(padScreen)
            } else {
                (ay + ah + gapAnchor).coerceAtMost((screenH - measuredH - padScreen).coerceAtLeast(padScreen))
            }
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xF606151B.toInt(), SenviaUiChrome.ACCENT_GOLD, 14f * d, 2)
            setPadding((8f * d).roundToInt(), (7f * d).roundToInt(), (8f * d).roundToInt(), (8f * d).roundToInt())
            elevation = 18f * d
        }

        val popup = PopupWindow(
            root,
            popW,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true,
        )
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.isOutsideTouchable = true
        popup.isFocusable = true
        popup.elevation = 18f * d

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((2f * d).roundToInt(), 0, (2f * d).roundToInt(), (5f * d).roundToInt())
        }
        val titleTv = TextView(context).apply {
            typeface = Typeface.create(tf, Typeface.BOLD)
            textSize = 12.6f * fs
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            text = title
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = (6f * d).roundToInt()
            }
        }
        val closeBtn = Button(context).apply {
            text = "✕ Done"
            typeface = Typeface.create(tf, Typeface.BOLD)
            textSize = 12.4f * fs
            isAllCaps = false
            minHeight = 0; minimumHeight = 0
            minWidth = quarterScreenMinW; minimumWidth = quarterScreenMinW
            setPadding((10f * d).roundToInt(), (8f * d).roundToInt(), (10f * d).roundToInt(), (8f * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF281216.toInt(), Color.parseColor("#EF4444"), 9f * d, 1)
            setTextColor(Color.WHITE)
            setOnClickListener { popup.dismiss() }
        }
        headerRow.addView(titleTv)
        headerRow.addView(closeBtn)
        root.addView(headerRow)

        val layer1Container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, (5f * d).roundToInt())
        }
        root.addView(layer1Container)

        root.addView(View(context).apply {
            setBackgroundColor(SenviaUiChrome.BORDER_TEAL)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1f * d).roundToInt().coerceAtLeast(1)).apply {
                bottomMargin = (5f * d).roundToInt()
            }
        })

        val layer2Col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val layer2Scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cappedH = View.MeasureSpec.makeMeasureSpec(maxLayer2H, View.MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, cappedH)
            }
        }.apply {
            isVerticalScrollBarEnabled = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(layer2Col)
        }
        root.addView(layer2Scroll)

        var selectedCatIdx = initialCategoryIdx.coerceIn(0, categories.lastIndex)
        var rebuildFn: (() -> Unit)? = null
        rebuildFn = {
            layer1Container.removeAllViews()
            layer2Col.removeAllViews()

            val catsPerRow = if (categories.size <= 3) categories.size else 3
            var startIdx = 0
            while (startIdx < categories.size) {
                val endIdx = min(startIdx + catsPerRow, categories.size)
                val catRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        if (endIdx < categories.size) bottomMargin = (4f * d).roundToInt()
                    }
                }
                for (idx in startIdx until endIdx) {
                    val cat = categories[idx]
                    val sel = (idx == selectedCatIdx)
                    catRow.addView(Button(context).apply {
                        text = cat.title
                        typeface = tf
                        textSize = 12.6f * fs
                        isAllCaps = false
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                        minHeight = 0; minimumHeight = 0
                        minWidth = quarterScreenMinW; minimumWidth = quarterScreenMinW
                        setPadding((8f * d).roundToInt(), (10f * d).roundToInt(), (8f * d).roundToInt(), (10f * d).roundToInt())
                        background = SenviaUiChrome.roundedPanel(
                            if (sel) 0xFF16434E.toInt() else 0xFF0A1D24.toInt(),
                            if (sel) cat.accentArgb else SenviaUiChrome.BORDER_TEAL,
                            9f * d,
                            if (sel) 2 else 1,
                        )
                        setTextColor(if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            setMargins((2f * d).roundToInt(), 0, (2f * d).roundToInt(), 0)
                        }
                        setOnClickListener {
                            if (selectedCatIdx != idx) {
                                selectedCatIdx = idx
                                layer2Scroll.scrollTo(0, 0)
                                rebuildFn?.invoke()
                            }
                        }
                    })
                }
                layer1Container.addView(catRow)
                startIdx = endIdx
            }

            val activeCat = categories[selectedCatIdx]
            for (item in activeCat.items) {
                val active = item.activeProvider()
                val itemCol = item.accentArgb
                layer2Col.addView(Button(context).apply {
                    text = item.labelProvider()
                    typeface = tf
                    textSize = 13.2f * fs
                    isAllCaps = false
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    minHeight = 0; minimumHeight = 0
                    minWidth = quarterScreenMinW; minimumWidth = quarterScreenMinW
                    setPadding((12f * d).roundToInt(), (11f * d).roundToInt(), (12f * d).roundToInt(), (11f * d).roundToInt())
                    background = SenviaUiChrome.roundedPanel(
                        if (active) 0xFF15444D.toInt() else 0xFF091B22.toInt(),
                        if (active) itemCol else SenviaUiChrome.BORDER_TEAL,
                        10f * d,
                        if (active) 2 else 1,
                    )
                    setTextColor(if (active) 0xFFFDE047.toInt() else SenviaUiChrome.TEXT_ICE)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = (5f * d).roundToInt()
                    }
                    setOnClickListener {
                        item.onSelect()
                        onAnyActionApplied?.invoke()
                        if (item.closeOnSelect) {
                            popup.dismiss()
                        } else {
                            rebuildFn?.invoke()
                        }
                    }
                })
            }
            root.measure(
                View.MeasureSpec.makeMeasureSpec(popW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(maxPopupH, View.MeasureSpec.AT_MOST),
            )
            if (popup.isShowing) {
                val updatedH = root.measuredHeight.coerceIn((100f * d).roundToInt(), maxPopupH)
                popup.update(targetX, computeTargetY(updatedH), popW, updatedH)
            }
        }
        rebuildFn?.invoke()

        val measuredH = root.measuredHeight.coerceIn((100f * d).roundToInt(), maxPopupH)
        popup.height = measuredH
        val targetY = computeTargetY(measuredH)

        val host = anchor.rootView ?: anchor
        runCatching {
            popup.showAtLocation(host, Gravity.NO_GRAVITY, targetX, targetY)
        }.onFailure {
            runCatching { popup.showAsDropDown(anchor) }
        }
        return popup
    }
}

class SenviaWrapFlowLayout(
    context: Context,
    private val hGapDp: Float = 5f,
    private val vGapDp: Float = 5f,
) : ViewGroup(context) {

    private val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
    private val hGapPx = (hGapDp * d).roundToInt().coerceAtLeast(2)
    private val vGapPx = (vGapDp * d).roundToInt().coerceAtLeast(2)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availW = View.MeasureSpec.getSize(widthMeasureSpec)
        val wMode = View.MeasureSpec.getMode(widthMeasureSpec)
        val maxContentW = if (wMode == View.MeasureSpec.UNSPECIFIED || availW <= 0) {
            Int.MAX_VALUE
        } else {
            (availW - paddingLeft - paddingRight).coerceAtLeast(1)
        }
        val childWSpec = if (maxContentW == Int.MAX_VALUE) {
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        } else {
            View.MeasureSpec.makeMeasureSpec(maxContentW, View.MeasureSpec.AT_MOST)
        }
        val childHSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)

        var rowW = 0
        var rowH = 0
        var totalH = paddingTop + paddingBottom
        var maxUsedW = 0
        var visibleInRow = 0

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            child.measure(childWSpec, childHSpec)
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            val neededW = if (visibleInRow == 0) cw else rowW + hGapPx + cw
            if (visibleInRow > 0 && neededW > maxContentW) {
                totalH += rowH + vGapPx
                maxUsedW = max(maxUsedW, rowW)
                rowW = cw
                rowH = ch
                visibleInRow = 1
            } else {
                rowW = neededW
                rowH = max(rowH, ch)
                visibleInRow += 1
            }
        }
        if (visibleInRow > 0) {
            totalH += rowH
            maxUsedW = max(maxUsedW, rowW)
        }
        val desiredW = (maxUsedW + paddingLeft + paddingRight).coerceAtLeast(this.suggestedMinimumWidth)
        val desiredH = totalH.coerceAtLeast(this.suggestedMinimumHeight)
        setMeasuredDimension(
            View.resolveSize(if (wMode == View.MeasureSpec.EXACTLY) availW else desiredW, widthMeasureSpec),
            View.resolveSize(desiredH, heightMeasureSpec),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val innerRight = (r - l - paddingRight).coerceAtLeast(paddingLeft + 1)
        val maxContentW = (innerRight - paddingLeft).coerceAtLeast(1)
        var curY = paddingTop
        var idx = 0
        while (idx < childCount) {
            var rowEnd = idx
            var rowW = 0
            var rowH = 0
            var countInRow = 0
            while (rowEnd < childCount) {
                val child = getChildAt(rowEnd)
                if (child.visibility != View.GONE) {
                    val cw = child.measuredWidth
                    val ch = child.measuredHeight
                    val nextW = if (countInRow == 0) cw else rowW + hGapPx + cw
                    if (countInRow > 0 && nextW > maxContentW) break
                    rowW = nextW
                    rowH = max(rowH, ch)
                    countInRow++
                }
                rowEnd++
            }
            var curX = paddingLeft
            for (k in idx until rowEnd) {
                val child = getChildAt(k)
                if (child.visibility == View.GONE) continue
                val cw = child.measuredWidth
                val ch = child.measuredHeight
                val topY = curY + ((rowH - ch) / 2)
                child.layout(curX, topY, curX + cw, topY + ch)
                curX += cw + hGapPx
            }
            if (countInRow > 0) curY += rowH + vGapPx
            idx = if (rowEnd > idx) rowEnd else idx + 1
        }
    }
}

/**
 * Cognitive Architecture corner-reticle card drawable inspired by SenviaOS design studies:
 * renders an abyssal-teal rounded panel with crisp corner L-brackets (`[ ]`) and an optional
 * top specular accent hairline for active tabs and telemetry headers.
 */
class SenviaReticlePanelDrawable(
    private val fillTopArgb: Int,
    private val fillBotArgb: Int,
    private val borderArgb: Int,
    private val accentArgb: Int,
    private val cornerRadiusPx: Float,
    private val density: Float,
    private val topGlowBar: Boolean = false,
) : android.graphics.drawable.Drawable() {
    private val fillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
    }
    private val rect = android.graphics.RectF()
    private var cachedShaderH = -1

    override fun draw(canvas: android.graphics.Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 2f || h <= 2f) return
        val ins = 1.0f * density
        rect.set(b.left + ins, b.top + ins, b.right - ins, b.bottom - ins)

        if (cachedShaderH != b.height() || fillPaint.shader == null) {
            cachedShaderH = b.height()
            fillPaint.shader = android.graphics.LinearGradient(
                0f, rect.top, 0f, rect.bottom,
                fillTopArgb, fillBotArgb, android.graphics.Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, fillPaint)

        strokePaint.color = borderArgb
        strokePaint.strokeWidth = 1.1f * density
        canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, strokePaint)

        if (topGlowBar) {
            val barInset = (cornerRadiusPx * 0.85f).coerceAtLeast(8f * density)
            if (rect.right - rect.left > barInset * 2f + 4f) {
                strokePaint.color = accentArgb
                strokePaint.strokeWidth = 2.1f * density
                canvas.drawLine(rect.left + barInset, rect.top + 0.8f * density, rect.right - barInset, rect.top + 0.8f * density, strokePaint)
            }
        }

        // Architectural `[ ]` corner reticle ticks
        val tk = (6.5f * density).coerceAtMost(min(w, h) * 0.24f)
        val pad = 2.0f * density
        strokePaint.color = accentArgb
        strokePaint.strokeWidth = 1.35f * density
        val lx = b.left + pad
        val rx = b.right - pad
        val ty = b.top + pad
        val by = b.bottom - pad
        canvas.drawLine(lx, ty, lx + tk, ty, strokePaint)
        canvas.drawLine(lx, ty, lx, ty + tk, strokePaint)
        canvas.drawLine(rx, ty, rx - tk, ty, strokePaint)
        canvas.drawLine(rx, ty, rx, ty + tk, strokePaint)
        canvas.drawLine(lx, by, lx + tk, by, strokePaint)
        canvas.drawLine(lx, by, lx, by - tk, strokePaint)
        canvas.drawLine(rx, by, rx - tk, by, strokePaint)
        canvas.drawLine(rx, by, rx, by - tk, strokePaint)
    }

    override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha; strokePaint.alpha = alpha }
    override fun setColorFilter(cf: android.graphics.ColorFilter?) { fillPaint.colorFilter = cf; strokePaint.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}

fun SenviaUiChrome.reticlePanelDrawable(
    fillTopArgb: Int,
    fillBotArgb: Int,
    borderArgb: Int,
    accentArgb: Int,
    cornerRadiusPx: Float,
    density: Float,
    topGlowBar: Boolean = false,
): android.graphics.drawable.Drawable = SenviaReticlePanelDrawable(
    fillTopArgb, fillBotArgb, borderArgb, accentArgb, cornerRadiusPx, density, topGlowBar,
)

fun SenviaUiChrome.provenanceStatusPill(
    context: Context,
    label: String,
    dotArgb: Int,
    tf: Typeface,
): TextView {
    val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
    return TextView(context).apply {
        text = "● $label"
        typeface = Typeface.create(tf, Typeface.BOLD)
        textSize = 8.4f
        setTextColor(dotArgb)
        setPadding((7 * d).roundToInt(), (2.5f * d).roundToInt(), (7 * d).roundToInt(), (2.5f * d).roundToInt())
        val bgCol = Color.argb(46, Color.red(dotArgb), Color.green(dotArgb), Color.blue(dotArgb))
        background = roundedPanel(bgCol, dotArgb, 99f * d, 1)
    }
}

