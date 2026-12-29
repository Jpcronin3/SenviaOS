package com.senvia.workspace.shell

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import com.senvia.workspace.android.SenviaPackageCache
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.ui.SenviaThemePreset
import com.senvia.workspace.webui.SentiaNavigableBackendAndCreativity
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class AppOrStudioCandidate(
    val id: String,
    val label: String,
    val kind: String, // "studio" | "app"
    val routeOrPackage: String,
    val detail: String = "",
)

/**
 * Sentia Controller for Active Living Canopy Tiles, Homescreen Layouts/Themes/Pins,
 * and App/Studio Discovery & Launch (`v1.8.5`).
 *
 * Every preference/renderer/UI mutation runs on the main Looper via [runOnMainSync]
 * because `SenviaHomeActivity.prefListener` updates UI synchronously.
 */
object SentiaSystemTilesHomeAndAppsController {

    private val BUILT_IN_CANOPY_TILE_ALIASES: List<Pair<String, SenviaActionId>> = listOf(
        "ai" to SenviaActionId.TOGGLE_AI,
        "core" to SenviaActionId.TOGGLE_AI,
        "sentia_core" to SenviaActionId.TOGGLE_AI,
        "sentia" to SenviaActionId.OPEN_WEBUI,
        "webui" to SenviaActionId.OPEN_WEBUI,
        "chat" to SenviaActionId.OPEN_WEBUI,
        "apps" to SenviaActionId.OPEN_APPS,
        "files" to SenviaActionId.OPEN_WORKSPACE,
        "workspace" to SenviaActionId.OPEN_WORKSPACE,
        "grove" to SenviaActionId.OPEN_GROVE,
        "library" to SenviaActionId.OPEN_GROVE,
        "term" to SenviaActionId.OPEN_TERMINAL,
        "terminal" to SenviaActionId.OPEN_TERMINAL,
        "shell" to SenviaActionId.OPEN_TERMINAL,
        "guard" to SenviaActionId.OPEN_FIREWALL,
        "firewall" to SenviaActionId.OPEN_FIREWALL,
        "audio" to SenviaActionId.OPEN_AUDIO,
        "midi" to SenviaActionId.OPEN_AUDIO,
        "vdj" to SenviaActionId.OPEN_AUDIO,
        "media" to SenviaActionId.OPEN_MEDIA_PLAYER,
        "player" to SenviaActionId.OPEN_MEDIA_PLAYER,
        "config" to SenviaActionId.OPEN_CONFIG,
        "cfg" to SenviaActionId.OPEN_CONFIG,
        "settings" to SenviaActionId.OPEN_CONFIG,
        "keypad" to SenviaActionId.OPEN_KEYPAD,
        "phone" to SenviaActionId.OPEN_KEYPAD,
        "reload" to SenviaActionId.RELOAD_CONFIG,
        "wallpaper" to SenviaActionId.SYNC_WALLPAPER,
        "telemetry" to SenviaActionId.SHOW_TELEMETRY,
    )

    private fun <T> runOnMainSync(timeoutMs: Long = 1500L, block: () -> T): T {
        val mainLooper = Looper.getMainLooper()
        if (mainLooper == null || Thread.currentThread() == mainLooper.thread) {
            return block()
        }
        val latch = CountDownLatch(1)
        var result: Result<T>? = null
        Handler(mainLooper).post {
            result = runCatching(block)
            latch.countDown()
        }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return result?.getOrThrow() ?: error("Main-thread UI/pref mutation timed out after ${timeoutMs}ms")
    }

    /** Pure-Kotlin deterministic tile action resolver (unit-test friendly). */
    fun resolveCanopyTileAction(query: String): SenviaActionId? {
        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty()) return null
        SenviaActionId.fromWire(q)?.let { if (it != SenviaActionId.NONE) return it }
        BUILT_IN_CANOPY_TILE_ALIASES.firstOrNull { it.first == q }?.let { return it.second }
        BUILT_IN_CANOPY_TILE_ALIASES.firstOrNull { q.contains(it.first) }?.let { return it.second }
        return null
    }

    /** Pure-Kotlin deterministic app/studio resolver (unit-test friendly). */
    fun resolveBestAppOrStudio(query: String, candidates: List<AppOrStudioCandidate>): AppOrStudioCandidate? {
        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty() || candidates.isEmpty()) return null
        var best: AppOrStudioCandidate? = null
        var bestScore = Int.MIN_VALUE
        for (c in candidates) {
            val id = c.id.lowercase(Locale.US)
            val lbl = c.label.lowercase(Locale.US)
            val rp = c.routeOrPackage.lowercase(Locale.US)
            val baseScore = when {
                id == q || rp == q -> 1000
                lbl == q -> 950
                rp.endsWith(".$q") -> 880
                lbl.startsWith(q) -> 800 - (lbl.length - q.length).coerceAtMost(80)
                id.startsWith(q) || rp.startsWith(q) -> 760 - (id.length - q.length).coerceAtMost(80)
                lbl.contains(q) -> 600 - lbl.indexOf(q).coerceAtMost(80)
                id.contains(q) || rp.contains(q) -> 520 - rp.indexOf(q).coerceAtMost(80)
                c.detail.lowercase(Locale.US).contains(q) -> 350
                else -> Int.MIN_VALUE
            }
            if (baseScore == Int.MIN_VALUE) continue
            val score = baseScore + if (c.kind == "studio") 10 else 0
            if (score > bestScore || (score == bestScore && best != null && c.id < best.id)) {
                bestScore = score
                best = c
            }
        }
        return best
    }

    fun inspectActiveTiles(context: Context): String {
        val ws = SenviaWorkspaceRoot.get(context)
        val snap = ws.shellConfig.current
        val t = ws.telemetry
        val sb = StringBuilder()
        sb.appendLine("=== Active Living Canopy Tiles (${snap.nodes.size} nodes, gen=${snap.generation}) ===")
        sb.appendLine(
            "Core=${if (SenviaPreferences.sentiaCoreActiveCached) "ON" else "PAUSED"} | " +
                "GlyphstreamHome=${SenviaPreferences.homeGlyphstreamSystemView(context)} | " +
                "CpuGraph=${SenviaPreferences.cpuGraphMode(context)} | " +
                "Az=${t.azimuthDeg.toInt()}° Pitch=${t.pitchDeg.toInt()}° Roll=${t.rollDeg.toInt()}°",
        )
        for (n in snap.nodes) {
            sb.appendLine(
                "• ${n.id.padEnd(18)} [${n.type.wireName}] label='${n.label}' src=${n.source.wireName} " +
                    "action=${n.action.wireName} interactive=${n.isInteractive}",
            )
        }
        return sb.toString().trimEnd()
    }

    fun controlActiveTile(context: Context, subAction: String, targetOrVal: String = ""): String {
        val appCtx = context.applicationContext
        val act = subAction.trim().lowercase(Locale.US)
        val arg = targetOrVal.trim()
        val ws = SenviaWorkspaceRoot.get(appCtx)

        return when (act) {
            "", "list", "status" -> inspectActiveTiles(appCtx)
            "glyphstream" -> {
                val next = runOnMainSync {
                    when (arg.lowercase(Locale.US)) {
                        "on", "true", "1" -> { SenviaPreferences.setHomeGlyphstreamSystemView(appCtx, true); true }
                        "off", "false", "0" -> { SenviaPreferences.setHomeGlyphstreamSystemView(appCtx, false); false }
                        else -> SenviaPreferences.toggleHomeGlyphstreamSystemView(appCtx)
                    }.also {
                        ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                        ws.telemetry.forceBumpAll()
                    }
                }
                "Active tile Glyphstream System View -> ${if (next) "ON" else "OFF"}"
            }
            "cpu_mode" -> {
                val mode = runOnMainSync {
                    SenviaPreferences.toggleCpuGraphMode(appCtx).also {
                        ws.telemetry.syncCpuGraphPrefs()
                        ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                    }
                }
                "Active CPU tile graph mode -> $mode"
            }
            "zero_imu", "tare_imu" -> {
                runOnMainSync {
                    ws.telemetry.tareCurrentPoseAsZeroLevel()
                    ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                }
                "IMU orientation tile tared to zero level (pitch=${ws.telemetry.pitchDeg.toInt()}°, roll=${ws.telemetry.rollDeg.toInt()}°)"
            }
            "core" -> {
                val next = runOnMainSync {
                    val cur = SenviaPreferences.sentiaCoreActiveCached
                    val want = when (arg.lowercase(Locale.US)) {
                        "on", "true", "1", "ready" -> true
                        "off", "false", "0", "pause" -> false
                        else -> !cur
                    }
                    if (want != cur) SenviaAdaptiveFormFactorAndEcoGovernor.toggleSentiaCoreEverywhere(appCtx)
                    else cur
                }
                "SentiaCore active tile -> ${if (next) "ACTIVE" else "ECO PAUSED (0 Hz)"}"
            }
            "reload" -> {
                runOnMainSync {
                    ws.shellConfig.reloadNow()
                    ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                    ws.telemetry.forceBumpAll()
                }
                "Reloaded senvia_root.json (${ws.shellConfig.current.nodes.size} nodes)"
            }
            "trigger" -> {
                val node = ws.shellConfig.current.nodes.firstOrNull {
                    it.id.equals(arg, true) || it.label.equals(arg, true) || it.action.wireName.equals(arg, true)
                }
                val actionId = node?.action?.takeIf { it != SenviaActionId.NONE }
                    ?: resolveCanopyTileAction(arg)
                    ?: return "Unknown canopy tile '$arg'. Available: ${ws.shellConfig.current.nodes.joinToString(", ") { it.id }}"
                when (actionId) {
                    SenviaActionId.TOGGLE_AI -> controlActiveTile(appCtx, "core", "toggle")
                    SenviaActionId.RELOAD_CONFIG -> controlActiveTile(appCtx, "reload")
                    SenviaActionId.SYNC_WALLPAPER -> {
                        SenviaWallpaperSync.ensureSyncedAsync(appCtx, force = true) {}
                        "Triggered tile action SYNC_WALLPAPER"
                    }
                    SenviaActionId.SHOW_TELEMETRY -> inspectActiveTiles(appCtx)
                    SenviaActionId.OPEN_APPS -> openAppOrStudio(appCtx, "apps")
                    SenviaActionId.OPEN_WORKSPACE -> openAppOrStudio(appCtx, "files")
                    SenviaActionId.OPEN_GROVE -> openAppOrStudio(appCtx, "library")
                    SenviaActionId.OPEN_TERMINAL -> openAppOrStudio(appCtx, "term")
                    SenviaActionId.OPEN_WEBUI -> openAppOrStudio(appCtx, "sentia")
                    SenviaActionId.OPEN_FIREWALL -> openAppOrStudio(appCtx, "guard")
                    SenviaActionId.OPEN_AUDIO, SenviaActionId.OPEN_MEDIA_PLAYER -> openAppOrStudio(appCtx, "audio")
                    SenviaActionId.OPEN_CONFIG, SenviaActionId.OPEN_SENVIA_SETTINGS -> openAppOrStudio(appCtx, "cfg")
                    SenviaActionId.OPEN_KEYPAD -> openAppOrStudio(appCtx, "phone")
                    else -> "Tile '${node?.id ?: arg}' has action ${actionId.wireName} (no direct dispatch)"
                }
            }
            else -> "Unknown tile sub-action '$act'. Valid: list|status|trigger|glyphstream|cpu_mode|zero_imu|core|reload"
        }
    }

    fun controlHomescreen(context: Context, subAction: String, targetOrVal: String = ""): String {
        val appCtx = context.applicationContext
        val act = subAction.trim().lowercase(Locale.US)
        val arg = targetOrVal.trim()
        val ws = SenviaWorkspaceRoot.get(appCtx)

        return when (act) {
            "", "status" -> {
                val pins = SenviaPreferences.listSimpleHomeApps(appCtx)
                buildString {
                    appendLine("=== SenviaOS Homescreen Status ===")
                    appendLine("Layout     : ${SenviaWatchFaceAndHomeLayouts.homeLayoutMode(appCtx).id} (${SenviaWatchFaceAndHomeLayouts.homeLayoutMode(appCtx).label})")
                    appendLine("Shell Mode : ${SenviaPreferences.shellHomeMode(appCtx)}")
                    appendLine("FormFactor : ${SenviaAdaptiveFormFactorAndEcoGovernor.configuredMode(appCtx).id} (active=${SenviaAdaptiveFormFactorAndEcoGovernor.resolveActiveMode(appCtx).id})")
                    appendLine("Theme      : ${SenviaPreferences.themePreset(appCtx).id}")
                    appendLine("Watch Face : ${SenviaWatchFaceAndHomeLayouts.watchFaceStyle(appCtx).id}")
                    appendLine("NatureMod  : ${SenviaPreferences.natureModifierEnabled(appCtx)} (birds=${SenviaPreferences.natureBirdCount(appCtx)}) | SoftSpecs=${SenviaPreferences.softHomeSpecsDisplay(appCtx)}")
                    appendLine("Pinned (${pins.size}): ${pins.joinToString(", ") { "${it.id}(${it.label})" }}")
                }.trimEnd()
            }
            "layout" -> {
                val mode = AlternateHomeLayoutMode.values().firstOrNull {
                    it.id.equals(arg, true) || it.name.equals(arg, true) || it.label.lowercase(Locale.US).contains(arg.lowercase(Locale.US))
                } ?: return "Unknown layout '$arg'. Valid: ${AlternateHomeLayoutMode.values().joinToString(", ") { it.id }}"
                runOnMainSync {
                    SenviaWatchFaceAndHomeLayouts.setHomeLayoutMode(appCtx, mode)
                    ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                }
                "Homescreen layout -> ${mode.id} (${mode.label})"
            }
            "theme" -> {
                val preset = SenviaThemePreset.values().firstOrNull {
                    it.id.equals(arg, true) || it.name.equals(arg, true)
                } ?: return "Unknown theme '$arg'. Valid: ${SenviaThemePreset.values().joinToString(", ") { it.id }}"
                runOnMainSync { SenviaWatchFaceAndHomeLayouts.applyThemePresetById(appCtx, preset.id) }
                "Homescreen theme -> ${preset.id} (${preset.label})"
            }
            "form_factor" -> {
                val mode = HomeFormFactorMode.values().firstOrNull {
                    it.id.equals(arg, true) || it.name.equals(arg, true)
                } ?: return "Unknown form_factor '$arg'. Valid: ${HomeFormFactorMode.values().joinToString(", ") { it.id }}"
                runOnMainSync {
                    SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(appCtx, mode)
                    ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                    ws.telemetry.forceBumpAll()
                }
                "Homescreen form factor -> ${mode.id} (resolved=${SenviaAdaptiveFormFactorAndEcoGovernor.resolveActiveMode(appCtx).id})"
            }
            "watch_face" -> {
                val style = WatchFaceStyle.values().firstOrNull {
                    it.id.equals(arg, true) || it.name.equals(arg, true)
                } ?: return "Unknown watch_face '$arg'. Valid: ${WatchFaceStyle.values().joinToString(", ") { it.id }}"
                runOnMainSync {
                    SenviaWatchFaceAndHomeLayouts.setWatchFaceStyle(appCtx, style)
                    ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                }
                "Watch face -> ${style.id} (${style.label})"
            }
            "nature" -> {
                val low = arg.lowercase(Locale.US)
                if (low.startsWith("birds:")) {
                    val n = low.removePrefix("birds:").toIntOrNull()?.coerceIn(0, 12) ?: return "Use nature:birds:<0..12>"
                    runOnMainSync { SenviaPreferences.setNatureBirdCount(appCtx, n) }
                    "Nature ambient bird count -> $n"
                } else {
                    val en = when (low) {
                        "on", "true", "1" -> true
                        "off", "false", "0" -> false
                        else -> !SenviaPreferences.natureModifierEnabled(appCtx)
                    }
                    runOnMainSync { SenviaPreferences.setNatureModifierEnabled(appCtx, en, ws.shellConfig.configFile) }
                    "Nature modifier -> ${if (en) "ON" else "OFF"}"
                }
            }
            "soft_specs" -> {
                val en = when (arg.lowercase(Locale.US)) {
                    "on", "true", "1" -> true
                    "off", "false", "0" -> false
                    else -> !SenviaPreferences.softHomeSpecsDisplay(appCtx)
                }
                runOnMainSync { SenviaPreferences.setSoftHomeSpecsDisplay(appCtx, en) }
                "Soft home specs display -> ${if (en) "ON" else "OFF"}"
            }
            "pin" -> {
                val entry = parsePinTarget(appCtx, arg)
                    ?: return "No matching built-in or installed app found for '$arg'"
                val added = runOnMainSync { SenviaPreferences.addSimpleHomeApp(appCtx, entry) }
                if (added) "Pinned '${entry.label}' (${entry.id}) to homescreen" else "'${entry.label}' (${entry.id}) was already pinned"
            }
            "unpin" -> {
                val existing = SenviaPreferences.listSimpleHomeApps(appCtx).firstOrNull {
                    it.id.equals(arg, true) || it.packageName.equals(arg, true) || it.label.equals(arg, true)
                } ?: return "Pinned entry '$arg' not found"
                runOnMainSync { SenviaPreferences.removeSimpleHomeApp(appCtx, existing.id) }
                "Unpinned '${existing.label}' (${existing.id}) from homescreen"
            }
            "move_pinned" -> {
                val parts = arg.split(':')
                val id = parts.getOrNull(0).orEmpty().trim()
                val delta = parts.getOrNull(1)?.toIntOrNull() ?: 1
                runOnMainSync { SenviaPreferences.moveSimpleHomeApp(appCtx, id, delta) }
                "Moved pinned '$id' by delta=$delta"
            }
            "reset_pinned" -> {
                runOnMainSync { SenviaPreferences.resetSimpleHomeAppsToDefault(appCtx) }
                "Reset homescreen pinned tiles to defaults (${SenviaPreferences.listSimpleHomeApps(appCtx).size} entries)"
            }
            "altar_note" -> {
                if (arg.isBlank()) return "Provide non-empty note text."
                SenviaWatchFaceAndHomeLayouts.recordLocalConsoleNote(appCtx, arg)
                "Recorded Steward Altar console note: '$arg'"
            }
            else -> "Unknown home sub-action '$act'. Valid: status|layout|theme|form_factor|watch_face|nature|soft_specs|pin|unpin|move_pinned|reset_pinned|altar_note"
        }
    }

    private fun parsePinTarget(context: Context, query: String): SenviaPreferences.SimpleHomeAppEntry? {
        val q = query.trim().lowercase(Locale.US)
        SenviaPreferences.BUILT_IN_SENVIA_HOME_APPS.firstOrNull {
            it.id.equals(q, true) || it.id.equals("senvia:$q", true) || it.label.lowercase(Locale.US).contains(q)
        }?.let { return it }
        val app = discoverAppsAndStudios(context, query).firstOrNull { it.kind == "app" } ?: return null
        return SenviaPreferences.SimpleHomeAppEntry(
            id = "pkg:${app.routeOrPackage}",
            kind = "android",
            label = app.label,
            packageName = app.routeOrPackage,
            badgeGlyph = app.label.take(2).uppercase(Locale.US),
        )
    }

    private fun buildBuiltInStudioCandidates(): List<AppOrStudioCandidate> =
        SenviaQuickNavAndAdbStream.CANONICAL_ROUTES.map { (route, label) ->
            AppOrStudioCandidate(
                id = "studio:$route",
                label = label,
                kind = "studio",
                routeOrPackage = route,
                detail = "SenviaOS route '$route'",
            )
        }

    fun discoverAppsAndStudios(context: Context, query: String = ""): List<AppOrStudioCandidate> {
        val appCtx = context.applicationContext
        val all = ArrayList<AppOrStudioCandidate>()
        all.addAll(buildBuiltInStudioCandidates())

        val cached = SenviaPackageCache.peekLaunchables()
        if (cached.isNotEmpty()) {
            for (e in cached) {
                all.add(AppOrStudioCandidate("app:${e.packageName}", e.label, "app", e.packageName, e.activityName))
            }
        } else {
            val pm = appCtx.packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
            @Suppress("DEPRECATION")
            val resolved = runCatching { pm.queryIntentActivities(mainIntent, 0) }.getOrNull().orEmpty()
            val seen = HashSet<String>()
            for (ri in resolved) {
                val ai = ri.activityInfo ?: continue
                if (!seen.add(ai.packageName)) continue
                val lbl = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(ai.packageName)
                all.add(AppOrStudioCandidate("app:${ai.packageName}", lbl, "app", ai.packageName, ai.name))
            }
        }

        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty()) return all.sortedWith(compareBy({ it.kind != "studio" }, { it.label.lowercase(Locale.US) }))
        return all.filter {
            it.label.lowercase(Locale.US).contains(q) ||
                it.routeOrPackage.lowercase(Locale.US).contains(q) ||
                it.id.lowercase(Locale.US).contains(q)
        }.sortedWith(compareBy({ it.kind != "studio" }, { it.label.lowercase(Locale.US) }))
    }

    fun openAppOrStudio(context: Context, query: String): String {
        val appCtx = context.applicationContext
        val q = query.trim()
        if (q.isEmpty()) return "[MISSING_TARGET] Specify an app name, package name, or SenviaOS route."
        val candidates = discoverAppsAndStudios(appCtx, "")
        val match = resolveBestAppOrStudio(q, candidates)
            ?: return "[NOT_FOUND] No SenviaOS studio or launchable Android app matched '$q'."

        if (match.kind == "studio") {
            val activeAct = SentiaNavigableBackendAndCreativity.lastActiveActivityRef?.get()
            if (activeAct != null && !activeAct.isFinishing && !activeAct.isDestroyed) {
                runOnMainSync {
                    SenviaQuickNavAndAdbStream.dispatchRoute(activeAct, match.routeOrPackage)
                }
                return "OPENED_STUDIO route='${match.routeOrPackage}' (${match.label})"
            }
            val i = Intent(appCtx, SenviaHomeActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("senvia_nav", match.routeOrPackage)
            }
            appCtx.startActivity(i)
            return "LAUNCHED_STUDIO_INTENT route='${match.routeOrPackage}' (${match.label})"
        }

        val launch = appCtx.packageManager.getLaunchIntentForPackage(match.routeOrPackage)
            ?: return "[NO_LAUNCH_INTENT] App '${match.label}' (${match.routeOrPackage}) has no launcher Activity."
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            appCtx.startActivity(launch)
            "OPENED_APP pkg='${match.routeOrPackage}' (${match.label})"
        }.getOrElse { e ->
            "[LAUNCH_FAILED] ${match.routeOrPackage}: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    fun statusJson(context: Context): JSONObject = JSONObject()
        .put("homeLayout", SenviaWatchFaceAndHomeLayouts.homeLayoutMode(context).id)
        .put("theme", SenviaPreferences.themePreset(context).id)
        .put("formFactor", SenviaAdaptiveFormFactorAndEcoGovernor.configuredMode(context).id)
        .put("watchFace", SenviaWatchFaceAndHomeLayouts.watchFaceStyle(context).id)
        .put("pinnedCount", SenviaPreferences.listSimpleHomeApps(context).size)
        .put("canopyNodeCount", SenviaWorkspaceRoot.get(context).shellConfig.current.nodes.size)
        .put("launchableCandidates", discoverAppsAndStudios(context, "").size)
}
