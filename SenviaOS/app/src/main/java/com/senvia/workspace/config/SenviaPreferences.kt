package com.senvia.workspace.config

import android.content.Context
import android.graphics.Typeface
import android.opengl.GLSurfaceView
import android.os.Build
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import com.senvia.workspace.R
import com.senvia.workspace.ui.SenviaThemePreset
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONArray
import org.json.JSONObject

object SenviaPreferences {

    enum class FontPreset(val id: String, val label: String) {
        MONOSPACE("monospace", "Monospace (Technical)"),
        RETRO_DIGITAL("retro_digital", "Retro Digital (Early CRT / 7-Seg)"),
        SANS_SERIF("sans", "Sans-Serif (Clean)"),
        SERIF("serif", "Serif (Literary Scroll)"),
        CONDENSED("condensed", "Condensed (High-Density)"),
        CUSTOM_TTF("custom", "Custom TTF/OTF (Senvia/Config/fonts/)");

        companion object {
            fun fromId(id: String): FontPreset =
                values().firstOrNull { it.id == id } ?: MONOSPACE
        }
    }

    fun interface Listener {
        fun onPreferencesChanged()
    }

    private const val PREFS_NAME = "senvia_global_config"
    private val listeners = CopyOnWriteArrayList<Listener>()

    @Volatile private var cachedTypeface: Typeface = Typeface.MONOSPACE
    @Volatile private var cachedFontKey: String = ""
    @Volatile var fontScaleCached: Float = 1.0f
        private set

    val cachedActiveTypeface: Typeface
        get() = cachedTypeface

    fun syncTypographyCache(ctx: Context) {
        cachedFontKey = ""
        activeTypeface(ctx)
        fontScale(ctx)
    }

    fun addListener(l: Listener) { listeners.addIfAbsent(l) }
    fun removeListener(l: Listener) { listeners.remove(l) }

    private fun notifyListeners() {
        cachedFontKey = ""
        for (l in listeners) l.onPreferencesChanged()
    }

    fun themePreset(ctx: Context): SenviaThemePreset {
        val raw = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("theme_preset", SenviaThemePreset.CANOPY_CYAN.id)
        return SenviaThemePreset.fromId(raw)
    }

    fun setThemePreset(ctx: Context, preset: SenviaThemePreset, configFile: File? = null) {
        val appCtx = ctx.applicationContext
        val autoSoft = preset == SenviaThemePreset.AFTER_DUSK
        val isCrt = preset.isRetroComputerCrt
        softHomeSpecsCached = autoSoft
        val ed = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        ed.putString("theme_preset", preset.id)
        ed.putBoolean("soft_home_specs_display", autoSoft)
        if (isCrt) {
            // Keep early-computer orange/black & green/black CRT themes pure and activate the old digital font
            ed.putBoolean("nature_modifier_enabled", false)
            ed.putString("font_preset", FontPreset.RETRO_DIGITAL.id)
            cachedFontKey = ""
        }
        ed.apply()
        SenviaUiChrome.applyPreset(preset)
        val natureActive = if (isCrt) false else natureModifierEnabled(appCtx)
        if (natureActive) {
            SenviaUiChrome.applyNatureGreenModifier(preset == SenviaThemePreset.AFTER_DUSK)
        }
        if (isCrt) {
            activeTypeface(appCtx)
        }

        if (configFile != null) {
            writeEffectiveThemeToRootJson(appCtx, preset, natureActive, configFile)
        }
        notifyListeners()
    }

    private fun writeEffectiveThemeToRootJson(
        appCtx: Context,
        preset: SenviaThemePreset,
        natureGreenActive: Boolean,
        configFile: File,
    ) {
        runCatching {
            val raw = if (configFile.isFile && configFile.length() > 0L) {
                configFile.readText(Charsets.UTF_8)
            } else {
                appCtx.resources.openRawResource(R.raw.senvia_root).bufferedReader().use { it.readText() }
            }
            val rootObj = JSONObject(raw)
            val themeObj = if (natureGreenActive && preset == SenviaThemePreset.AFTER_DUSK) {
                JSONObject().apply {
                    put("background", "#1A1F22")
                    put("grid", "#24445B56")
                    put("primary", "#86B89E")
                    put("secondary", "#445B56")
                    put("accent", "#EBD07E")
                    put("muted", "#829492")
                    put("text", "#E4ECE9")
                }
            } else if (natureGreenActive) {
                JSONObject().apply {
                    put("background", "#040E07")
                    put("grid", "#1E3F8F5C")
                    put("primary", "#5EE08E")
                    put("secondary", "#286B43")
                    put("accent", "#E3DC8C")
                    put("muted", "#558366")
                    put("text", "#ECFAF0")
                }
            } else {
                JSONObject().apply {
                    put("background", preset.bgHex)
                    put("grid", preset.gridHex)
                    put("primary", preset.primaryHex)
                    put("secondary", preset.secondaryHex)
                    put("accent", preset.accentHex)
                    put("muted", preset.mutedHex)
                    put("text", preset.textHex)
                }
            }
            rootObj.put("theme", themeObj)
            configFile.parentFile?.mkdirs()
            val tmp = File(configFile.parentFile, "${configFile.name}.theme.tmp")
            tmp.writeText(rootObj.toString(2), Charsets.UTF_8)
            tmp.renameTo(configFile)
        }
    }

    fun fontPreset(ctx: Context): FontPreset {
        val raw = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("font_preset", FontPreset.MONOSPACE.id) ?: FontPreset.MONOSPACE.id
        return FontPreset.fromId(raw)
    }

    fun setFontPreset(ctx: Context, preset: FontPreset) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString("font_preset", preset.id).apply()
        cachedFontKey = ""
        activeTypeface(ctx)
        notifyListeners()
    }

    fun customFontPath(ctx: Context): String =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("custom_font_path", "") ?: ""

    fun setCustomFontPath(ctx: Context, path: String) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString("custom_font_path", path).apply()
        cachedFontKey = ""
        activeTypeface(ctx)
        notifyListeners()
    }

    fun discoverCustomFonts(): List<File> {
        val dirs = listOf(
            File("/storage/emulated/0/Senvia/Config/fonts"),
            File("/storage/emulated/0/Senvia/Fonts"),
        )
        val out = ArrayList<File>()
        for (d in dirs) {
            val list = runCatching { d.listFiles() }.getOrNull() ?: continue
            for (f in list) {
                if (f.isFile && (f.name.endsWith(".ttf", true) || f.name.endsWith(".otf", true))) {
                    out.add(f)
                }
            }
        }
        return out.sortedBy { it.name.lowercase() }
    }

    fun activeTypeface(ctx: Context): Typeface {
        val preset = fontPreset(ctx)
        val customPath = customFontPath(ctx)
        val key = "${preset.id}|$customPath"
        if (key == cachedFontKey) return cachedTypeface

        val tf = when (preset) {
            FontPreset.MONOSPACE -> Typeface.MONOSPACE
            FontPreset.RETRO_DIGITAL -> SenviaRetroDigitalFontGenerator.loadOrBuild(ctx)
            FontPreset.SANS_SERIF -> Typeface.SANS_SERIF
            FontPreset.SERIF -> Typeface.SERIF
            FontPreset.CONDENSED -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
            FontPreset.CUSTOM_TTF -> {
                val cand = if (customPath.isNotBlank()) File(customPath) else discoverCustomFonts().firstOrNull()
                if (cand != null && cand.isFile) {
                    runCatching { Typeface.createFromFile(cand) }.getOrDefault(Typeface.MONOSPACE)
                } else {
                    Typeface.MONOSPACE
                }
            }
        }
        cachedTypeface = tf
        cachedFontKey = key
        return tf
    }

    fun fontScale(ctx: Context): Float {
        val sc = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getFloat("font_scale", 1.0f).coerceIn(0.80f, 1.35f)
        fontScaleCached = sc
        return sc
    }

    fun setFontScale(ctx: Context, scale: Float) {
        val clamped = scale.coerceIn(0.80f, 1.35f)
        fontScaleCached = clamped
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putFloat("font_scale", clamped).apply()
        notifyListeners()
    }

    fun useFahrenheit(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("use_fahrenheit", true)

    fun setUseFahrenheit(ctx: Context, fahrenheit: Boolean) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean("use_fahrenheit", fahrenheit).apply()
        notifyListeners()
    }

    fun compassEnabled(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("compass_enabled", true)

    fun setCompassEnabled(ctx: Context, enabled: Boolean) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean("compass_enabled", enabled).apply()
        notifyListeners()
    }

    fun magneticDeclinationDeg(ctx: Context): Float =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getFloat("mag_declination_deg", 15.5f).coerceIn(-30f, 30f)

    fun setMagneticDeclinationDeg(ctx: Context, deg: Float) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putFloat("mag_declination_deg", deg.coerceIn(-30f, 30f)).apply()
        notifyListeners()
    }

    const val ORIENT_AUTO = "AUTO"
    const val ORIENT_SYSTEM_AUTO = "SYSTEM_AUTO"
    const val ORIENT_PORTRAIT = "PORTRAIT"
    const val ORIENT_LANDSCAPE = "LANDSCAPE"

    const val HOME_MODE_CANOPY = "CANOPY"
    const val HOME_MODE_SIMPLE = "SIMPLE"
    private const val KEY_SHELL_HOME_MODE = "shell_home_mode"
    private const val KEY_SIMPLE_HOME_APPS = "simple_home_pinned_apps_v1"

    data class SimpleHomeAppEntry(
        val id: String,
        val kind: String,
        val label: String,
        val packageName: String = "",
        val activityName: String = "",
        val senviaAction: String = "",
        val badgeGlyph: String = "",
    )

    val BUILT_IN_SENVIA_HOME_APPS: List<SimpleHomeAppEntry> = listOf(
        SimpleHomeAppEntry("senvia:keypad", "senvia", "Phone & Calc", senviaAction = "open_keypad", badgeGlyph = "PH"),
        SimpleHomeAppEntry("senvia:sentia", "senvia", "Sentia AI", senviaAction = "open_webui", badgeGlyph = "AI"),
        SimpleHomeAppEntry("senvia:files", "senvia", "Files", senviaAction = "open_workspace", badgeGlyph = "FL"),
        SimpleHomeAppEntry("senvia:terminal", "senvia", "Terminal", senviaAction = "open_terminal", badgeGlyph = "SH"),
        SimpleHomeAppEntry("senvia:audio", "senvia", "Audio & Synth", senviaAction = "open_audio", badgeGlyph = "AU"),
        SimpleHomeAppEntry("senvia:sanctuary", "senvia", "Sanctuary 3D", senviaAction = "open_sanctuary", badgeGlyph = "3D"),
        SimpleHomeAppEntry("senvia:library", "senvia", "Library", senviaAction = "open_grove", badgeGlyph = "LB"),
        SimpleHomeAppEntry("senvia:guard", "senvia", "Guard", senviaAction = "open_firewall", badgeGlyph = "GD"),
        SimpleHomeAppEntry("senvia:cad", "senvia", "3D .OBJ CAD", senviaAction = "open_cad", badgeGlyph = "CD"),
        SimpleHomeAppEntry("senvia:sims", "senvia", "Simulators", senviaAction = "open_sims", badgeGlyph = "SM"),
        SimpleHomeAppEntry("senvia:config", "senvia", "Settings", senviaAction = "open_config", badgeGlyph = "CF"),
    )

    private val DEFAULT_SIMPLE_HOME_IDS: List<String> = listOf(
        "senvia:keypad",
        "senvia:sentia",
        "senvia:files",
        "senvia:terminal",
        "senvia:audio",
        "senvia:sanctuary",
    )

    fun shellHomeMode(ctx: Context): String {
        val raw = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SHELL_HOME_MODE, HOME_MODE_CANOPY) ?: HOME_MODE_CANOPY
        return if (raw == HOME_MODE_SIMPLE) HOME_MODE_SIMPLE else HOME_MODE_CANOPY
    }

    fun isSimpleHomeMode(ctx: Context): Boolean = shellHomeMode(ctx) == HOME_MODE_SIMPLE

    fun setShellHomeMode(ctx: Context, mode: String) {
        val clean = if (mode == HOME_MODE_SIMPLE) HOME_MODE_SIMPLE else HOME_MODE_CANOPY
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_SHELL_HOME_MODE, clean).apply()
        notifyListeners()
    }

    fun toggleShellHomeMode(ctx: Context): String {
        val next = if (isSimpleHomeMode(ctx)) HOME_MODE_CANOPY else HOME_MODE_SIMPLE
        setShellHomeMode(ctx, next)
        return next
    }

    fun listSimpleHomeApps(ctx: Context): List<SimpleHomeAppEntry> {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!sp.contains(KEY_SIMPLE_HOME_APPS)) {
            val defaults = DEFAULT_SIMPLE_HOME_IDS.mapNotNull { id ->
                BUILT_IN_SENVIA_HOME_APPS.firstOrNull { it.id == id }
            }
            saveSimpleHomeAppsInternal(sp, defaults)
            return defaults
        }
        val raw = sp.getString(KEY_SIMPLE_HOME_APPS, "[]").orEmpty()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<SimpleHomeAppEntry>(arr.length())
            val seen = HashSet<String>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim()
                val label = o.optString("label", "").trim()
                if (id.isEmpty() || label.isEmpty() || !seen.add(id)) continue
                out.add(
                    SimpleHomeAppEntry(
                        id = id,
                        kind = o.optString("kind", "senvia"),
                        label = label,
                        packageName = o.optString("packageName", ""),
                        activityName = o.optString("activityName", ""),
                        senviaAction = o.optString("senviaAction", ""),
                        badgeGlyph = o.optString("badgeGlyph", ""),
                    )
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun saveSimpleHomeAppsInternal(sp: android.content.SharedPreferences, list: List<SimpleHomeAppEntry>) {
        val arr = JSONArray()
        for (item in list) {
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("kind", item.kind)
            obj.put("label", item.label)
            obj.put("packageName", item.packageName)
            obj.put("activityName", item.activityName)
            obj.put("senviaAction", item.senviaAction)
            obj.put("badgeGlyph", item.badgeGlyph)
            arr.put(obj)
        }
        sp.edit().putString(KEY_SIMPLE_HOME_APPS, arr.toString()).apply()
    }

    fun saveSimpleHomeApps(ctx: Context, list: List<SimpleHomeAppEntry>) {
        val sp = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        saveSimpleHomeAppsInternal(sp, list)
        notifyListeners()
    }

    fun isSimpleHomeEntryPinned(ctx: Context, id: String): Boolean =
        listSimpleHomeApps(ctx).any { it.id == id }

    fun addSimpleHomeApp(ctx: Context, entry: SimpleHomeAppEntry): Boolean {
        val cur = listSimpleHomeApps(ctx).toMutableList()
        if (cur.any { it.id == entry.id }) return false
        cur.add(entry)
        saveSimpleHomeApps(ctx, cur)
        return true
    }

    fun removeSimpleHomeApp(ctx: Context, id: String) {
        val cur = listSimpleHomeApps(ctx).filterNot { it.id == id }
        saveSimpleHomeApps(ctx, cur)
    }

    fun moveSimpleHomeApp(ctx: Context, id: String, delta: Int) {
        val cur = listSimpleHomeApps(ctx).toMutableList()
        val idx = cur.indexOfFirst { it.id == id }
        if (idx < 0) return
        val next = (idx + delta).coerceIn(0, cur.lastIndex)
        if (next == idx) return
        val item = cur.removeAt(idx)
        cur.add(next, item)
        saveSimpleHomeApps(ctx, cur)
    }

    fun resetSimpleHomeAppsToDefault(ctx: Context) {
        val defaults = DEFAULT_SIMPLE_HOME_IDS.mapNotNull { id ->
            BUILT_IN_SENVIA_HOME_APPS.firstOrNull { it.id == id }
        }
        saveSimpleHomeApps(ctx, defaults)
    }

    fun shellOrientationMode(ctx: Context): String {
        val raw = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("shell_orient_mode", ORIENT_AUTO) ?: ORIENT_AUTO
        return when (raw) {
            ORIENT_PORTRAIT -> ORIENT_PORTRAIT
            ORIENT_LANDSCAPE -> ORIENT_LANDSCAPE
            ORIENT_SYSTEM_AUTO -> ORIENT_SYSTEM_AUTO
            else -> ORIENT_AUTO
        }
    }

    fun setShellOrientationMode(ctx: Context, mode: String) {
        val clean = when (mode) {
            ORIENT_PORTRAIT -> ORIENT_PORTRAIT
            ORIENT_LANDSCAPE -> ORIENT_LANDSCAPE
            ORIENT_SYSTEM_AUTO -> ORIENT_SYSTEM_AUTO
            else -> ORIENT_AUTO
        }
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString("shell_orient_mode", clean).apply()
        notifyListeners()
    }

    const val CPU_GRAPH_LANES = "LANES"
    const val CPU_GRAPH_OVERLAY = "OVERLAY"

    fun cpuGraphMode(ctx: Context): String {
        val raw = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("cpu_graph_mode", CPU_GRAPH_LANES) ?: CPU_GRAPH_LANES
        return if (raw == CPU_GRAPH_OVERLAY) CPU_GRAPH_OVERLAY else CPU_GRAPH_LANES
    }

    fun setCpuGraphMode(ctx: Context, mode: String) {
        val clean = if (mode == CPU_GRAPH_OVERLAY) CPU_GRAPH_OVERLAY else CPU_GRAPH_LANES
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString("cpu_graph_mode", clean).apply()
        notifyListeners()
    }

    fun toggleCpuGraphMode(ctx: Context): String {
        val next = if (cpuGraphMode(ctx) == CPU_GRAPH_LANES) CPU_GRAPH_OVERLAY else CPU_GRAPH_LANES
        setCpuGraphMode(ctx, next)
        return next
    }

    fun llmThreads(ctx: Context): Int {
        val defT = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        return ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt("llm_threads", defT).coerceIn(1, 8)
    }

    fun setLlmThreads(ctx: Context, threads: Int) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt("llm_threads", threads.coerceIn(1, 8)).apply()
        notifyListeners()
    }

    fun llmBatchThreads(ctx: Context): Int {
        val defTb = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        return ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt("llm_batch_threads", defTb).coerceIn(1, 8)
    }

    fun setLlmBatchThreads(ctx: Context, threads: Int) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt("llm_batch_threads", threads.coerceIn(1, 8)).apply()
        notifyListeners()
    }

    fun cycleLlmBatchThreads(ctx: Context): Int {
        val cores = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        val decT = llmThreads(ctx)
        val presets = listOf(decT, cores, 8, 2).map { it.coerceIn(1, 8) }.distinct()
        val cur = llmBatchThreads(ctx)
        val idx = presets.indexOf(cur)
        val next = presets[(idx + 1) % presets.size]
        setLlmBatchThreads(ctx, next)
        return next
    }

    private const val TAG_TYPO_STAMP = 0x53454E57

    fun applyGlobalTypography(root: android.view.View, ctx: Context, forceTraversal: Boolean = false) {
        if (ctx is android.app.Activity) {
            if (ctx.isFinishing || ctx.isDestroyed) return
            SenviaLocaleManager.applyLocaleAndDirectionToActivity(ctx)
        }
        val tf = activeTypeface(ctx)
        val scale = fontScale(ctx)
        val langCode = SenviaLocaleManager.effectiveLanguageCode(ctx)
        val topChildren = (root as? android.view.ViewGroup)?.childCount ?: 0
        val stamp = "${fontPreset(ctx).id}|${customFontPath(ctx)}|${(scale * 1000f).toInt()}|$langCode|$topChildren"
        if (!forceTraversal && root.getTag(TAG_TYPO_STAMP) == stamp) {
            return
        }
        root.setTag(TAG_TYPO_STAMP, stamp)
        SenviaLocaleManager.localizeViewTreeLabels(root, ctx)
        applyNodeRecursive(root, tf, scale)
        root.invalidate()
    }

    private fun applyNodeRecursive(v: android.view.View, tf: Typeface, scale: Float) {
        if (v is android.widget.TextView) {
            if (v.typeface !== tf) {
                v.typeface = tf
            }
            val basePx = (v.getTag(0x53454E56) as? Float) ?: v.textSize.also { v.setTag(0x53454E56, it) }
            val targetPx = basePx * scale
            if (kotlin.math.abs(v.textSize - targetPx) > 0.25f) {
                v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, targetPx)
            }
        }
        if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) {
                applyNodeRecursive(v.getChildAt(i), tf, scale)
            }
        }
    }

    fun llmCtxSize(ctx: Context): Int =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt("llm_ctx_size", 2048).coerceIn(512, 8192)

    fun setLlmCtxSize(ctx: Context, ctxTokens: Int) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt("llm_ctx_size", ctxTokens.coerceIn(512, 8192)).apply()
        notifyListeners()
    }

    @Volatile var hideHomeBrandingCached: Boolean = false
        private set

    fun hideHomeBranding(ctx: Context): Boolean {
        val v = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("hide_home_branding", false)
        hideHomeBrandingCached = v
        return v
    }

    fun setHideHomeBranding(ctx: Context, hide: Boolean) {
        hideHomeBrandingCached = hide
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean("hide_home_branding", hide).apply()
        notifyListeners()
    }

    @Volatile var homeGlyphstreamViewCached: Boolean = false
        private set

    fun homeGlyphstreamSystemView(ctx: Context): Boolean {
        val v = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("home_glyphstream_system_view", false)
        homeGlyphstreamViewCached = v
        return v
    }

    fun setHomeGlyphstreamSystemView(ctx: Context, enabled: Boolean) {
        homeGlyphstreamViewCached = enabled
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean("home_glyphstream_system_view", enabled).apply()
        notifyListeners()
    }

    fun toggleHomeGlyphstreamSystemView(ctx: Context): Boolean {
        val next = !homeGlyphstreamSystemView(ctx)
        setHomeGlyphstreamSystemView(ctx, next)
        return next
    }

    const val TTS_ENGINE_GOOGLE = "GOOGLE_TTS"
    const val TTS_ENGINE_ANDROID_SYSTEM = "ANDROID_SYSTEM"
    const val TTS_ENGINE_FORMANT_BARITONE = "FORMANT_BARITONE"

    const val TTS_GENDER_MALE = "MALE"
    const val TTS_GENDER_FEMALE = "FEMALE"

    const val TTS_VOICE_GOOGLE_MALE = "GOOGLE_MALE"
    const val TTS_VOICE_GOOGLE_FEMALE = "GOOGLE_FEMALE"
    const val TTS_VOICE_CONSOLE_BARITONE = "CONSOLE_BARITONE"
    const val TTS_VOICE_DRY_TACTICAL = "DRY_TACTICAL"
    const val TTS_VOICE_DEEP_STEWARD = "DEEP_STEWARD"
    const val TTS_VOICE_INTERCEPT_ALERT = "INTERCEPT_ALERT"

    fun systemTtsEnabled(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("system_tts_enabled", true)

    fun setSystemTtsEnabled(ctx: Context, enabled: Boolean) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean("system_tts_enabled", enabled).apply()
        notifyListeners()
    }

    fun ttsEngineMode(ctx: Context): String {
        val raw = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("tts_engine_mode_v129", TTS_ENGINE_GOOGLE) ?: TTS_ENGINE_GOOGLE
        return if (raw == TTS_ENGINE_ANDROID_SYSTEM) TTS_ENGINE_ANDROID_SYSTEM else TTS_ENGINE_GOOGLE
    }

    fun setTtsEngineMode(ctx: Context, mode: String) {
        val clean = if (mode == TTS_ENGINE_ANDROID_SYSTEM) TTS_ENGINE_ANDROID_SYSTEM else TTS_ENGINE_GOOGLE
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString("tts_engine_mode_v129", clean).apply()
        notifyListeners()
    }

    fun ttsVoiceGender(ctx: Context): String {
        val raw = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("tts_voice_gender", TTS_GENDER_MALE) ?: TTS_GENDER_MALE
        return if (raw == TTS_GENDER_FEMALE) TTS_GENDER_FEMALE else TTS_GENDER_MALE
    }

    fun setTtsVoiceGender(ctx: Context, gender: String) {
        val clean = if (gender == TTS_GENDER_FEMALE) TTS_GENDER_FEMALE else TTS_GENDER_MALE
        val defaultPitch = if (clean == TTS_GENDER_FEMALE) 1.06f else 0.90f
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("tts_voice_gender", clean)
            .putFloat("tts_google_pitch_mult", defaultPitch)
            .putString("tts_explicit_voice_name", "")
            .apply()
        notifyListeners()
    }

    fun ttsExplicitVoiceName(ctx: Context): String =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("tts_explicit_voice_name", "") ?: ""

    fun setTtsExplicitVoiceName(ctx: Context, voiceName: String) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString("tts_explicit_voice_name", voiceName.trim()).apply()
        notifyListeners()
    }

    fun ttsGooglePitch(ctx: Context): Float {
        val defP = if (ttsVoiceGender(ctx) == TTS_GENDER_FEMALE) 1.06f else 0.90f
        return ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getFloat("tts_google_pitch_mult", defP).coerceIn(0.65f, 1.45f)
    }

    fun setTtsGooglePitch(ctx: Context, pitchMult: Float) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putFloat("tts_google_pitch_mult", pitchMult.coerceIn(0.65f, 1.45f)).apply()
        notifyListeners()
    }

    fun imuPitchTareDeg(ctx: Context): Float =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getFloat("imu_pitch_tare_deg", -7.0f).coerceIn(-35f, 35f)

    fun setImuPitchTareDeg(ctx: Context, deg: Float) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putFloat("imu_pitch_tare_deg", deg.coerceIn(-35f, 35f)).apply()
        notifyListeners()
    }

    fun imuRollTareDeg(ctx: Context): Float =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getFloat("imu_roll_tare_deg", 0.0f).coerceIn(-35f, 35f)

    fun setImuRollTareDeg(ctx: Context, deg: Float) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putFloat("imu_roll_tare_deg", deg.coerceIn(-35f, 35f)).apply()
        notifyListeners()
    }

    fun ttsVoicePreset(ctx: Context): String {
        val raw = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("tts_voice_preset", TTS_VOICE_CONSOLE_BARITONE) ?: TTS_VOICE_CONSOLE_BARITONE
        return when (raw) {
            TTS_VOICE_DRY_TACTICAL, TTS_VOICE_DEEP_STEWARD, TTS_VOICE_INTERCEPT_ALERT -> raw
            else -> TTS_VOICE_CONSOLE_BARITONE
        }
    }

    fun setTtsVoicePreset(ctx: Context, preset: String) {
        val clean = when (preset) {
            TTS_VOICE_DRY_TACTICAL, TTS_VOICE_DEEP_STEWARD, TTS_VOICE_INTERCEPT_ALERT -> preset
            else -> TTS_VOICE_CONSOLE_BARITONE
        }
        val defaultHz = when (clean) {
            TTS_VOICE_DRY_TACTICAL -> 96f
            TTS_VOICE_DEEP_STEWARD -> 90f
            TTS_VOICE_INTERCEPT_ALERT -> 112f
            else -> 102f
        }
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("tts_voice_preset", clean)
            .putFloat("tts_baritone_pitch_hz", defaultHz)
            .apply()
        notifyListeners()
    }

    fun ttsBaritonePitchHz(ctx: Context): Float =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getFloat("tts_baritone_pitch_hz", 102f).coerceIn(78f, 135f)

    fun setTtsBaritonePitchHz(ctx: Context, hz: Float) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putFloat("tts_baritone_pitch_hz", hz.coerceIn(78f, 135f)).apply()
        notifyListeners()
    }

    fun ttsCadenceSpeed(ctx: Context): Float =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getFloat("tts_cadence_speed", 1.00f).coerceIn(0.75f, 1.35f)

    fun setTtsCadenceSpeed(ctx: Context, speed: Float) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putFloat("tts_cadence_speed", speed.coerceIn(0.75f, 1.35f)).apply()
        notifyListeners()
    }

    fun webUiAutoSpeakReplies(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("webui_auto_speak_replies", false)

    fun setWebUiAutoSpeakReplies(ctx: Context, autoSpeak: Boolean) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean("webui_auto_speak_replies", autoSpeak).apply()
        notifyListeners()
    }

    const val EAR_MODE_AURAL_PRIMARY_OPTICAL = "aural_primary_optical_confirm"
    const val EAR_MODE_AURAL_ONLY = "aural_only"

    fun engineEarMode(ctx: Context): String {
        val raw = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("engine_ear_mode", EAR_MODE_AURAL_PRIMARY_OPTICAL) ?: EAR_MODE_AURAL_PRIMARY_OPTICAL
        return if (raw == EAR_MODE_AURAL_ONLY) EAR_MODE_AURAL_ONLY else EAR_MODE_AURAL_PRIMARY_OPTICAL
    }

    fun setEngineEarMode(ctx: Context, mode: String) {
        val clean = if (mode == EAR_MODE_AURAL_ONLY) EAR_MODE_AURAL_ONLY else EAR_MODE_AURAL_PRIMARY_OPTICAL
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString("engine_ear_mode", clean).apply()
        notifyListeners()
    }

    const val FLOWER_STYLE_WILDFLOWER = "wildflower"
    const val FLOWER_STYLE_JASMINE = "jasmine"
    const val FLOWER_STYLE_SUNLIT = "sunlit"

    @Volatile private var natureCacheLoaded: Boolean = false
    @Volatile private var natureModCached: Boolean = false
    @Volatile private var natureBirdsCached: Int = 4
    @Volatile private var aiBirdsEnabledCached: Boolean = true
    @Volatile private var natureFlowerCached: String = FLOWER_STYLE_WILDFLOWER
    @Volatile var softHomeSpecsCached: Boolean = false
        private set

    private fun ensureNatureCache(ctx: Context) {
        if (natureCacheLoaded) return
        val sp = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        natureModCached = sp.getBoolean("nature_modifier_enabled", false)
        natureBirdsCached = sp.getInt("nature_bird_count", 4).coerceIn(0, 6)
        aiBirdsEnabledCached = sp.getBoolean("ai_birds_enabled", natureBirdsCached > 0) && natureBirdsCached > 0
        val rawFl = sp.getString("nature_flower_style", FLOWER_STYLE_WILDFLOWER) ?: FLOWER_STYLE_WILDFLOWER
        natureFlowerCached = when (rawFl) {
            FLOWER_STYLE_JASMINE, FLOWER_STYLE_SUNLIT -> rawFl
            else -> FLOWER_STYLE_WILDFLOWER
        }
        val curPresetId = sp.getString("theme_preset", SenviaThemePreset.CANOPY_CYAN.id)
        softHomeSpecsCached = sp.getBoolean(
            "soft_home_specs_display",
            curPresetId.equals(SenviaThemePreset.AFTER_DUSK.id, ignoreCase = true),
        )
        natureCacheLoaded = true
    }

    fun softHomeSpecsDisplay(ctx: Context): Boolean {
        ensureNatureCache(ctx)
        return softHomeSpecsCached
    }

    fun setSoftHomeSpecsDisplay(ctx: Context, enabled: Boolean) {
        val appCtx = ctx.applicationContext
        ensureNatureCache(appCtx)
        softHomeSpecsCached = enabled
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean("soft_home_specs_display", enabled).apply()
        notifyListeners()
    }

    fun natureModifierEnabled(ctx: Context): Boolean {
        ensureNatureCache(ctx)
        return natureModCached
    }

    fun setNatureModifierEnabled(ctx: Context, enabled: Boolean, configFile: File? = null) {
        val appCtx = ctx.applicationContext
        ensureNatureCache(appCtx)
        natureModCached = enabled
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean("nature_modifier_enabled", enabled).apply()
        SenviaUiChrome.syncFromContext(appCtx)
        if (configFile != null) {
            writeEffectiveThemeToRootJson(appCtx, themePreset(appCtx), enabled, configFile)
        }
        notifyListeners()
    }

    fun aiBirdsEnabled(ctx: Context): Boolean {
        ensureNatureCache(ctx)
        return aiBirdsEnabledCached && natureBirdsCached > 0
    }

    fun setAiBirdsEnabled(ctx: Context, enabled: Boolean) {
        val appCtx = ctx.applicationContext
        ensureNatureCache(appCtx)
        aiBirdsEnabledCached = enabled
        val nextCount = if (!enabled) 0 else if (natureBirdsCached <= 0) 4 else natureBirdsCached
        natureBirdsCached = nextCount
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean("ai_birds_enabled", enabled)
            .putInt("nature_bird_count", nextCount)
            .apply()
        notifyListeners()
    }

    fun natureBirdCount(ctx: Context): Int {
        ensureNatureCache(ctx)
        return if (aiBirdsEnabledCached) natureBirdsCached else 0
    }

    fun setNatureBirdCount(ctx: Context, count: Int) {
        val appCtx = ctx.applicationContext
        ensureNatureCache(appCtx)
        val clean = count.coerceIn(0, 6)
        natureBirdsCached = clean
        aiBirdsEnabledCached = clean > 0
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt("nature_bird_count", clean)
            .putBoolean("ai_birds_enabled", clean > 0)
            .apply()
        notifyListeners()
    }

    fun natureFlowerStyle(ctx: Context): String {
        ensureNatureCache(ctx)
        return natureFlowerCached
    }

    fun setNatureFlowerStyle(ctx: Context, style: String) {
        val appCtx = ctx.applicationContext
        ensureNatureCache(appCtx)
        val clean = when (style) {
            FLOWER_STYLE_JASMINE, FLOWER_STYLE_SUNLIT -> style
            else -> FLOWER_STYLE_WILDFLOWER
        }
        natureFlowerCached = clean
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString("nature_flower_style", clean).apply()
        notifyListeners()
    }

    private const val KEY_SENTIA_CORE_ACTIVE = "sentia_core_active"

    @Volatile
    var sentiaCoreActiveCached: Boolean = true
        private set

    fun sentiaCoreActive(ctx: Context): Boolean {
        val v = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SENTIA_CORE_ACTIVE, true)
        sentiaCoreActiveCached = v
        return v
    }

    fun setSentiaCoreActive(ctx: Context, active: Boolean) {
        sentiaCoreActiveCached = active
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SENTIA_CORE_ACTIVE, active).apply()
        com.senvia.workspace.shell.SenviaAdaptiveFormFactorAndEcoGovernor.onCognitiveCoreActiveChanged(ctx, active)
        notifyListeners()
    }
}


