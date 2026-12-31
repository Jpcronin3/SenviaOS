package com.senvia.workspace.shell

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.audio.PotosBiometricEngine
import com.senvia.workspace.audio.SenviaSystemTts
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.hardware.SenviaBrailleTranslationCore
import com.senvia.workspace.sky.SenviaSkyEphemeris
import com.senvia.workspace.ui.SenviaThemePreset
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.ui.reticlePanelDrawable
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class WatchFaceStyle(val id: String, val label: String) {
    CHRONO_HEX_RESONANCE("chrono_hex", "Chrono Hex Resonance"),
    SANCTUARY_CELESTIAL_DIAL("celestial_dial", "Sanctuary Celestial Dial"),
    FIELD_TACTICAL_BRAILLE("tactical_braille", "Field Tactical Braille");

    companion object {
        fun fromId(raw: String?): WatchFaceStyle =
            values().firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: CHRONO_HEX_RESONANCE
    }
}

enum class AlternateHomeLayoutMode(val id: String, val label: String) {
    LIVING_CANOPY("living_canopy", "Living Canopy (3D Core)"),
    COGNITIVE_HEX_COCKPIT("cognitive_hex_cockpit", "Cognitive Hex Cockpit"),
    STEWARD_CONSOLE_ALTAR("steward_console_altar", "Steward Console Altar"),
    SIMPLE_TILE_GRID("simple_tile_grid", "Simple Tile Grid");

    companion object {
        fun fromId(raw: String?): AlternateHomeLayoutMode =
            values().firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: LIVING_CANOPY
    }
}

/**
 * Watch face suite (inspired by Senvia OS Cognitive Hex & POTOS biometrics + real-time ephemeris + Braille)
 * and alternate home screen layouts (Cognitive Hex Cockpit & Steward Console Altar).
 * Preferences live in `senvia_ui_prefs` to leave `SenviaPreferences.kt` untouched (`95/99` declarations).
 */
object SenviaWatchFaceAndHomeLayouts {
    private const val PREFS_NAME = "senvia_ui_prefs"
    private const val KEY_WATCH_FACE = "senvia_watch_face_style"
    private const val KEY_ALT_HOME_LAYOUT = "senvia_alt_home_layout_mode"
    private const val CHANGELOG_REL = "sentia_memory/console_changelog.md"

    // Default Salish Sea sanctuary reference coordinates (Seattle region)
    private const val DEFAULT_LAT_DEG = 47.6062
    private const val DEFAULT_LON_EAST_DEG = -122.3321

    fun watchFaceStyle(context: Context): WatchFaceStyle {
        val raw = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_WATCH_FACE, WatchFaceStyle.CHRONO_HEX_RESONANCE.id)
        return WatchFaceStyle.fromId(raw)
    }

    fun setWatchFaceStyle(context: Context, style: WatchFaceStyle) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_WATCH_FACE, style.id).apply()
    }

    fun cycleWatchFaceStyle(context: Context): WatchFaceStyle {
        val all = WatchFaceStyle.values()
        val cur = watchFaceStyle(context)
        val next = all[(cur.ordinal + 1) % all.size]
        setWatchFaceStyle(context, next)
        return next
    }

    fun homeLayoutMode(context: Context): AlternateHomeLayoutMode {
        val raw = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ALT_HOME_LAYOUT, null)
        if (raw != null) return AlternateHomeLayoutMode.fromId(raw)
        return if (SenviaPreferences.shellHomeMode(context) == SenviaPreferences.HOME_MODE_SIMPLE) {
            AlternateHomeLayoutMode.SIMPLE_TILE_GRID
        } else {
            AlternateHomeLayoutMode.LIVING_CANOPY
        }
    }

    fun setHomeLayoutMode(context: Context, mode: AlternateHomeLayoutMode) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_ALT_HOME_LAYOUT, mode.id).apply()
        val targetShell = if (mode == AlternateHomeLayoutMode.LIVING_CANOPY) {
            SenviaPreferences.HOME_MODE_CANOPY
        } else {
            SenviaPreferences.HOME_MODE_SIMPLE
        }
        SenviaPreferences.setShellHomeMode(context, targetShell)
    }

    /** 4-4-6 somatic breath cycle (14s period): inhale (0..4s), hold (4..8s), exhale (8..14s). */
    fun somaticBreathState(epochMs: Long): Pair<String, Float> {
        val tSec = ((epochMs % 14_000L).toFloat() / 1000f)
        return when {
            tSec < 4f -> "INHALE" to (tSec / 4f).coerceIn(0f, 1f)
            tSec < 8f -> "HOLD" to 1f
            else -> "EXHALE" to (1f - ((tSec - 8f) / 6f)).coerceIn(0f, 1f)
        }
    }

    /** Pure ephemeris watch angles: (sunAzDeg, sunAltDeg, moonAzDeg, moonAltDeg, moonPhase01). */
    fun celestialDialAngles(
        epochMs: Long,
        latDeg: Double = DEFAULT_LAT_DEG,
        lonEastDeg: Double = DEFAULT_LON_EAST_DEG,
    ): DoubleArray {
        val jd = SenviaSkyEphemeris.julianDay(epochMs)
        val lst = SenviaSkyEphemeris.lstDeg(jd, lonEastDeg)
        val s = SenviaSkyEphemeris.sun(jd)
        val m = SenviaSkyEphemeris.moon(jd)
        val sh = SenviaSkyEphemeris.toHorizontal(s.raDeg, s.decDeg, lst, latDeg)
        val mh = SenviaSkyEphemeris.toHorizontal(m.raDeg, m.decDeg, lst, latDeg)
        val mp = SenviaSkyEphemeris.moonPhase(jd)
        return doubleArrayOf(sh.azDeg, sh.altDeg, mh.azDeg, mh.altDeg, mp.phase01)
    }

    fun formatBrailleTime(hour24: Int, minute: Int): String {
        val hhmm = String.format(Locale.US, "%02d:%02d", hour24.coerceIn(0, 23), minute.coerceIn(0, 59))
        val cells = SenviaBrailleTranslationCore.translateToBrailleCells(
            hhmm,
            SenviaBrailleTranslationCore.BrailleGradeMode.UEB_GRADE_2,
        )
        return SenviaBrailleTranslationCore.cellsToUnicodeString(cells)
    }

    fun changelogFile(context: Context): File =
        File(context.applicationContext.filesDir, CHANGELOG_REL)

    fun recordLocalConsoleNote(context: Context, note: String) {
        val clean = note.trim()
        if (clean.isEmpty()) return
        runCatching {
            val f = changelogFile(context)
            f.parentFile?.mkdirs()
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            f.appendText("- [$stamp] $clean\n")
        }
    }

    fun readRecentConsoleChangelog(context: Context, maxLines: Int = 4): List<String> {
        val f = changelogFile(context)
        if (!f.exists()) return listOf("Local session ledger empty — tap '+ Log' to note a quiet milestone.")
        val lines = runCatching { f.readLines() }.getOrDefault(emptyList())
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return if (lines.isEmpty()) listOf("Local session ledger empty.") else lines.takeLast(maxLines)
    }

    private fun drawHex(canvas: Canvas, cx: Float, cy: Float, radius: Float, paint: Paint) {
        val path = Path()
        for (i in 0 until 6) {
            val a = (PI / 3.0) * i - PI / 6.0
            val x = cx + cos(a).toFloat() * radius
            val y = cy + sin(a).toFloat() * radius
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun drawRingGauge(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        fraction01: Float,
        label: String,
        valueText: String,
        color: Int,
        trackColor: Int,
        stroke: Float,
        tf: Typeface,
    ) {
        val rect = RectF(cx - r, cy - r, cx + r, cy + r)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            this.color = trackColor
        }
        canvas.drawArc(rect, 0f, 360f, false, p)
        p.color = color
        canvas.drawArc(rect, -90f, 360f * fraction01.coerceIn(0.02f, 1f), false, p)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(tf, Typeface.BOLD)
            this.color = SenviaUiChrome.TEXT_ICE
            textSize = r * 0.44f
        }
        canvas.drawText(valueText, cx, cy + r * 0.14f, tp)
        tp.typeface = tf
        tp.color = SenviaUiChrome.MUTED_SLATE
        tp.textSize = r * 0.28f
        canvas.drawText(label, cx, cy + r * 1.44f, tp)
    }

    /**
     * Populates the full watch compact bezel UI (`CHRONO_HEX_RESONANCE`, `SANCTUARY_CELESTIAL_DIAL`,
     * or `FIELD_TACTICAL_BRAILLE`) inside `targetCol`.
     */
    fun populateWatchSuite(
        activity: Activity,
        targetCol: LinearLayout,
        tf: Typeface,
        onExitWatch: () -> Unit,
    ) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val coreOn = SenviaPreferences.sentiaCoreActiveCached
        val activeStyle = watchFaceStyle(activity)
        targetCol.removeAllViews()
        targetCol.gravity = Gravity.CENTER_HORIZONTAL

        val faceSize = (min(activity.resources.displayMetrics.widthPixels, 250 * d.roundToInt())).coerceAtLeast((180 * d).roundToInt())
        val faceView = WatchChronoFaceView(activity, tf).apply {
            layoutParams = LinearLayout.LayoutParams(faceSize, faceSize).apply {
                bottomMargin = (8 * d).roundToInt()
            }
            setOnClickListener {
                val next = cycleWatchFaceStyle(activity)
                Toast.makeText(activity, "Watch Face: ${next.label}", Toast.LENGTH_SHORT).show()
                if (next == WatchFaceStyle.FIELD_TACTICAL_BRAILLE) {
                    val cal = Calendar.getInstance()
                    SenviaSystemTts.speak(
                        activity,
                        String.format(Locale.US, "Time %02d %02d, %s mode", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), next.label),
                        urgentFlush = true,
                    )
                }
                populateWatchSuite(activity, targetCol, tf, onExitWatch)
            }
        }
        targetCol.addView(faceView)

        targetCol.addView(TextView(activity).apply {
            text = "${activeStyle.label}  •  Tap bezel to switch"
            typeface = tf; textSize = 9.2f; gravity = Gravity.CENTER
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(0, 0, 0, (6 * d).roundToInt())
        })

        val pillRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            }
        }
        pillRow.addView(Button(activity).apply {
            text = if (coreOn) "● Sentia ON" else "○ Eco Sleep"
            typeface = tf; textSize = 9.8f; isAllCaps = false; minHeight = 0; minimumHeight = 0
            setPadding((10 * d).roundToInt(), (6 * d).roundToInt(), (10 * d).roundToInt(), (6 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(if (coreOn) 0xFF12362C.toInt() else 0xFF281A12.toInt(), if (coreOn) 0xFF34D399.toInt() else SenviaUiChrome.ACCENT_GOLD, 14f * d, 2)
            setTextColor(if (coreOn) 0xFF6EE7B7.toInt() else SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = (6 * d).roundToInt() }
            setOnClickListener {
                SenviaAdaptiveFormFactorAndEcoGovernor.toggleSentiaCoreEverywhere(activity)
                populateWatchSuite(activity, targetCol, tf, onExitWatch)
            }
        })
        pillRow.addView(Button(activity).apply {
            text = "🔊 Speak"
            typeface = tf; textSize = 9.8f; isAllCaps = false; minHeight = 0; minimumHeight = 0
            setPadding((10 * d).roundToInt(), (6 * d).roundToInt(), (10 * d).roundToInt(), (6 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.PRIMARY_CYAN, 14f * d, 1)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setOnClickListener {
                val cal = Calendar.getInstance()
                val (phase, _) = somaticBreathState(System.currentTimeMillis())
                SenviaSystemTts.speak(
                    activity,
                    String.format(Locale.US, "%02d:%02d. Breath %s. Battery %d percent.", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), phase.lowercase(Locale.US), SenviaWorkspaceRoot.get(activity).telemetry.batteryPercent),
                    urgentFlush = true,
                    forceSpeakEvenIfSystemMuted = true,
                )
            }
        })
        targetCol.addView(pillRow)

        val controlsMaxW = min(activity.resources.displayMetrics.widthPixels - (24 * d).roundToInt(), (290 * d).roundToInt())
            .coerceAtLeast((180 * d).roundToInt())
        val controlsCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(controlsMaxW, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val tiles = listOf(
            "🌿 Grove" to "grove",
            "📐 CAD" to "cad",
            "⠿ Braille" to "braille",
            "🧭 Nav" to "quicknav",
        )
        for (r in 0..1) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (6 * d).roundToInt()
                }
            }
            for (c in 0..1) {
                val (lbl, route) = tiles[r * 2 + c]
                row.addView(Button(activity).apply {
                    text = lbl; typeface = tf; textSize = 11.8f; isAllCaps = false
                    minHeight = (50 * d).roundToInt()
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.PRIMARY_CYAN, 14f * d, 2)
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    layoutParams = LinearLayout.LayoutParams(0, (50 * d).roundToInt(), 1f).apply {
                        setMargins((3 * d).roundToInt(), 0, (3 * d).roundToInt(), 0)
                    }
                    setOnClickListener {
                        if (route == "quicknav") SenviaQuickNavAndAdbStream.showQuickNavDialog(activity, tf, this)
                        else SenviaQuickNavAndAdbStream.dispatchRoute(activity, route)
                    }
                })
            }
            controlsCol.addView(row)
        }
        controlsCol.addView(Button(activity).apply {
            text = "↺ Auto Form Factor"
            typeface = tf; textSize = 9.8f; isAllCaps = false
            minHeight = 0; minimumHeight = 0
            setPadding((10 * d).roundToInt(), (6 * d).roundToInt(), (10 * d).roundToInt(), (6 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF0A1D24.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setTextColor(SenviaUiChrome.MUTED_SLATE)
            setOnClickListener {
                SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(activity, HomeFormFactorMode.AUTO)
                onExitWatch()
            }
        })
        targetCol.addView(controlsCol)
    }

    /**
     * Alternate desktop/phone home layout: Cognitive Hex Cockpit (double-concentric cyan PCB + gold hex core,
     * dual HOLOGRAPHIC STATUS rings, live NEURAL ACTIVITY waveform, KERNEL 2V-16 16-slot matrix, 2x4 launchers).
     */
    fun buildCognitiveHexCockpit(
        activity: Activity,
        targetCol: LinearLayout,
        tf: Typeface,
        onRefresh: () -> Unit,
    ) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val ws = SenviaWorkspaceRoot.get(activity)
        val tel = ws.telemetry
        targetCol.removeAllViews()
        targetCol.addView(CognitiveHexHeaderView(activity, tf, tel).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (238 * d).roundToInt()).apply {
                bottomMargin = (8 * d).roundToInt()
            }
            setOnClickListener {
                SenviaAdaptiveFormFactorAndEcoGovernor.toggleSentiaCoreEverywhere(activity)
                onRefresh()
            }
        })
        val matrixHeader = TextView(activity).apply {
            text = "KERNEL 2V-16  •  SYNAPTIC MATRIX (${if (SenviaPreferences.sentiaCoreActiveCached) "LIVE" else "ECO SLEEP"})"
            typeface = Typeface.MONOSPACE; textSize = 8.4f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding((2 * d).roundToInt(), 0, 0, (4 * d).roundToInt())
        }
        targetCol.addView(matrixHeader)
        for (rowIdx in 0..1) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (4 * d).roundToInt()
                }
            }
            for (cIdx in 0 until 8) {
                val slot = rowIdx * 8 + cIdx
                val st = if (slot < tel.triadicStates.size) tel.triadicStates[slot].toInt() else 0
                val activeCol = when (st) {
                    2 -> 0xFF34D399.toInt()
                    1 -> SenviaUiChrome.ACCENT_GOLD
                    3 -> 0xFFEF4444.toInt()
                    else -> SenviaUiChrome.BORDER_TEAL
                }
                row.addView(TextView(activity).apply {
                    text = String.format(Locale.US, "%X", slot)
                    typeface = Typeface.MONOSPACE; textSize = 8.5f; gravity = Gravity.CENTER
                    setTextColor(if (st >= 1) SenviaUiChrome.TEXT_ICE else SenviaUiChrome.MUTED_SLATE)
                    background = SenviaUiChrome.roundedPanel(if (st == 2) 0xFF0E342A.toInt() else SenviaUiChrome.BG_DEEP, activeCol, 6f * d, 1)
                    layoutParams = LinearLayout.LayoutParams(0, (24 * d).roundToInt(), 1f).apply {
                        setMargins((1.5f * d).roundToInt(), 0, (1.5f * d).roundToInt(), 0)
                    }
                })
            }
            targetCol.addView(row)
        }
        targetCol.addView(TextView(activity).apply {
            text = "MODULES & WORKSPACES  (Tap core above to toggle Eco)"
            typeface = tf; textSize = 8.8f
            setTextColor(SenviaUiChrome.MUTED_SLATE)
            setPadding((2 * d).roundToInt(), (6 * d).roundToInt(), 0, (4 * d).roundToInt())
        })
        val launchers = listOf(
            "🌿 Grove 3D" to "grove",
            "📐 CAD / CAB" to "cad",
            "🎹 Audio / MIDI" to "audio",
            "🧠 Sentia AI" to "sentia",
            "⠿ Braille & HID" to "braille",
            "📖 Field Guides" to "field_guides",
            "♥ POTOS Visor" to "potos_visor",
            "⚙ Themes" to "config",
        )
        for (r in 0..3) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (6 * d).roundToInt()
                }
            }
            for (c in 0..1) {
                val (lbl, route) = launchers[r * 2 + c]
                row.addView(Button(activity).apply {
                    text = lbl; typeface = tf; textSize = 10.6f; isAllCaps = false; maxLines = 1
                    minHeight = (44 * d).roundToInt()
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, if (c == 0) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.ACCENT_GOLD, 11f * d, 1)
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    layoutParams = LinearLayout.LayoutParams(0, (44 * d).roundToInt(), 1f).apply {
                        setMargins((3 * d).roundToInt(), 0, (3 * d).roundToInt(), 0)
                    }
                    setOnClickListener { SenviaQuickNavAndAdbStream.dispatchRoute(activity, route) }
                })
            }
            targetCol.addView(row)
        }
        val modeBtnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (2 * d).roundToInt()
            }
        }
        modeBtnRow.addView(Button(activity).apply {
            text = "✦ Steward Altar"
            typeface = tf; textSize = 9.4f; isAllCaps = false; minHeight = 0; minimumHeight = 0
            setPadding((8 * d).roundToInt(), (7 * d).roundToInt(), (8 * d).roundToInt(), (7 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (4 * d).roundToInt() }
            setOnClickListener { setHomeLayoutMode(activity, AlternateHomeLayoutMode.STEWARD_CONSOLE_ALTAR); onRefresh() }
        })
        modeBtnRow.addView(Button(activity).apply {
            text = "▦ Tile Grid"
            typeface = tf; textSize = 9.4f; isAllCaps = false; minHeight = 0; minimumHeight = 0
            setPadding((8 * d).roundToInt(), (7 * d).roundToInt(), (8 * d).roundToInt(), (7 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { setHomeLayoutMode(activity, AlternateHomeLayoutMode.SIMPLE_TILE_GRID); onRefresh() }
        })
        targetCol.addView(modeBtnRow)
    }

    /**
     * Alternate home layout: Steward Console Altar (Somatic 4-4-6 Breath ring, Integrity-before-Appearance
     * telemetry strip, local-only `console_changelog.md` ledger, and quiet studio launchers).
     */
    fun buildStewardConsoleAltar(
        activity: Activity,
        targetCol: LinearLayout,
        tf: Typeface,
        onRefresh: () -> Unit,
    ) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tel = SenviaWorkspaceRoot.get(activity).telemetry
        val coreOn = SenviaPreferences.sentiaCoreActiveCached
        targetCol.removeAllViews()

        targetCol.addView(TextView(activity).apply {
            text = "CONSOLE ALTAR  •  INTEGRITY BEFORE APPEARANCE"
            typeface = Typeface.create(tf, Typeface.BOLD); textSize = 9.6f; gravity = Gravity.CENTER
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(0, (2 * d).roundToInt(), 0, (4 * d).roundToInt())
        })
        targetCol.addView(SomaticBreathRingView(activity, tf).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (148 * d).roundToInt()).apply {
                bottomMargin = (8 * d).roundToInt()
            }
            setOnClickListener {
                val (phase, _) = somaticBreathState(System.currentTimeMillis())
                Toast.makeText(activity, "Somatic cadence: $phase (4-4-6 calm rhythm)", Toast.LENGTH_SHORT).show()
            }
        })

        // Honest epistemic separation strip (observation vs inference vs core state)
        targetCol.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 12f * d, 1)
            setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (8 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            }
            addView(TextView(activity).apply {
                text = "OBSERVED: CPU ${tel.cpu / 10}% • RAM ${tel.memory / 10}% • BAT ${tel.batteryPercent}% • ${String.format(Locale.US, "%.1f", tel.batteryTempDeciC / 10f)}°C"
                typeface = Typeface.MONOSPACE; textSize = 8.4f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            })
            addView(TextView(activity).apply {
                text = "INFERRED: Firewall ${if (tel.firewall > 0) "Active" else "Idle"} • Grove ${tel.grove / 10}% • Core ${if (coreOn) "Awake" else "Eco Paused"}"
                typeface = Typeface.MONOSPACE; textSize = 8.2f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                setPadding(0, (2 * d).roundToInt(), 0, 0)
            })
            addView(TextView(activity).apply {
                text = "HEART: ${PotosBiometricEngine.currentHeartDisplayMode().paneHeader} • ${tel.formatCpuFreqHeartbeatTag()}"
                typeface = Typeface.MONOSPACE; textSize = 7.9f; setTextColor(SenviaUiChrome.MUTED_SLATE)
                setPadding(0, (2 * d).roundToInt(), 0, 0)
            })
        })

        // Local-only session changelog reflection card
        val ledgerBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.ACCENT_GOLD, 12f * d, 1)
            setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (8 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            }
        }
        val hdrRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        hdrRow.addView(TextView(activity).apply {
            text = "SESSION LEDGER (Local Only)"
            typeface = Typeface.create(tf, Typeface.BOLD); textSize = 9.4f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        hdrRow.addView(Button(activity).apply {
            text = "+ Log"; typeface = tf; textSize = 9f; isAllCaps = false; minHeight = 0; minimumHeight = 0
            setPadding((8 * d).roundToInt(), (4 * d).roundToInt(), (8 * d).roundToInt(), (4 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.PRIMARY_CYAN, 8f * d, 1)
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setOnClickListener {
                val input = EditText(activity).apply { hint = "Record quiet observation or session note..." }
                AlertDialog.Builder(activity)
                    .setTitle("Local Console Changelog")
                    .setView(input)
                    .setPositiveButton("Save Local") { _, _ ->
                        recordLocalConsoleNote(activity, input.text?.toString().orEmpty())
                        onRefresh()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        })
        ledgerBox.addView(hdrRow)
        readRecentConsoleChangelog(activity, 3).forEach { ln ->
            ledgerBox.addView(TextView(activity).apply {
                text = ln; typeface = tf; textSize = 8.6f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(0, (3 * d).roundToInt(), 0, 0)
            })
        }
        targetCol.addView(ledgerBox)

        val quietActions = listOf(
            "🌿 Enter Sanctuary Grove" to "grove",
            "📖 Field Guides & Heritage" to "field_guides",
            "⠿ Braille & Blind Comms" to "braille",
            "🧠 Sentia Companion" to "sentia",
        )
        quietActions.chunked(2).forEach { pair ->
            val r = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (6 * d).roundToInt()
                }
            }
            pair.forEach { (lbl, route) ->
                r.addView(Button(activity).apply {
                    text = lbl; typeface = tf; textSize = 10f; isAllCaps = false; maxLines = 1
                    minHeight = (44 * d).roundToInt()
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 12f * d, 1)
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    layoutParams = LinearLayout.LayoutParams(0, (44 * d).roundToInt(), 1f).apply {
                        setMargins((3 * d).roundToInt(), 0, (3 * d).roundToInt(), 0)
                    }
                    setOnClickListener { SenviaQuickNavAndAdbStream.dispatchRoute(activity, route) }
                })
            }
            targetCol.addView(r)
        }
        targetCol.addView(Button(activity).apply {
            text = "⬡ Switch to Cognitive Hex Cockpit"
            typeface = tf; textSize = 9.4f; isAllCaps = false; minHeight = 0; minimumHeight = 0
            setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (7 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.PRIMARY_CYAN, 10f * d, 1)
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener { setHomeLayoutMode(activity, AlternateHomeLayoutMode.COGNITIVE_HEX_COCKPIT); onRefresh() }
        })
    }

    /** Custom circular watch bezel view supporting all 3 WatchFaceStyle modes. */
    private class WatchChronoFaceView(
        context: Context,
        private val tf: Typeface,
    ) : View(context) {
        private val handler = Handler(Looper.getMainLooper())
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val timeFmt = SimpleDateFormat("HH:mm", Locale.US)
        private val secFmt = SimpleDateFormat("ss", Locale.US)
        private val ticker = object : Runnable {
            override fun run() {
                if (isAttachedToWindow && visibility == VISIBLE) {
                    invalidate()
                    handler.postDelayed(this, if (SenviaPreferences.sentiaCoreActiveCached) 1000L else 5000L)
                }
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            handler.removeCallbacks(ticker)
            handler.postDelayed(ticker, if (SenviaPreferences.sentiaCoreActiveCached) 1000L else 5000L)
        }

        override fun onDetachedFromWindow() {
            handler.removeCallbacks(ticker)
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat(); val h = height.toFloat()
            val cx = w * 0.5f; val cy = h * 0.5f
            val r = min(w, h) * 0.46f
            val nowMs = System.currentTimeMillis()
            val cal = Calendar.getInstance()
            val style = watchFaceStyle(context)
            val primary = SenviaUiChrome.PRIMARY_CYAN
            val gold = SenviaUiChrome.ACCENT_GOLD
            val border = SenviaUiChrome.BORDER_TEAL

            // Outer bezel disc
            p.style = Paint.Style.FILL
            p.color = SenviaUiChrome.BG_ABYSS
            canvas.drawCircle(cx, cy, r, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = r * 0.045f
            p.color = primary
            canvas.drawCircle(cx, cy, r * 0.96f, p)
            p.strokeWidth = r * 0.015f
            p.color = border
            canvas.drawCircle(cx, cy, r * 0.87f, p)

            // 60 radial minute/hour ticks
            for (i in 0 until 60) {
                val a = (i * 6.0 - 90.0) * PI / 180.0
                val major = (i % 5 == 0)
                val rIn = r * (if (major) 0.78f else 0.83f)
                val rOut = r * 0.91f
                p.strokeWidth = if (major) r * 0.024f else r * 0.01f
                p.color = if (major) gold else border
                canvas.drawLine(
                    cx + cos(a).toFloat() * rIn, cy + sin(a).toFloat() * rIn,
                    cx + cos(a).toFloat() * rOut, cy + sin(a).toFloat() * rOut, p,
                )
            }

            // 4-4-6 Somatic breath arc along top-right quadrant
            val (breathLabel, breath01) = somaticBreathState(nowMs)
            p.strokeWidth = r * 0.032f
            p.strokeCap = Paint.Cap.ROUND
            p.color = 0x5534D399
            canvas.drawArc(RectF(cx - r * 0.73f, cy - r * 0.73f, cx + r * 0.73f, cy + r * 0.73f), -125f, 70f * breath01, false, p)

            val hr = cal.get(Calendar.HOUR_OF_DAY)
            val mn = cal.get(Calendar.MINUTE)
            val sc = cal.get(Calendar.SECOND)
            val heartMode = PotosBiometricEngine.currentHeartDisplayMode().paneHeader
            val telSnap = runCatching { SenviaWorkspaceRoot.get(context).telemetry }.getOrNull()
            val batPct = telSnap?.batteryPercent ?: 100
            val cpuFreqTag = telSnap?.formatCpuFreqHeartbeatTag() ?: "--"

            // 12-segment diurnal Dodecagram chevron ring + peripheral CPU/MEM arcs around watch bezel
            val seg = SenviaHomeInstrumentBezel.currentDiurnalSegment(nowMs)
            val cpuFrac = ((telSnap?.cpu ?: 0) / 1000f).coerceIn(0f, 1f)
            val memFrac = ((telSnap?.memory ?: 0) / 1000f).coerceIn(0f, 1f)
            val arcR = r * 0.72f
            val arcRect = RectF(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
            p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.022f; p.strokeCap = Paint.Cap.ROUND
            p.color = primary
            if (cpuFrac > 0.02f) canvas.drawArc(arcRect, 210f, -60f * cpuFrac, false, p)
            p.color = gold
            if (memFrac > 0.02f) canvas.drawArc(arcRect, 330f, 60f * memFrac, false, p)
            for (k in 0 until 12) {
                val a = ((k * 30.0) - 90.0 + 15.0) * PI / 180.0
                val active = (k == seg)
                val dotR = r * (if (active) 0.026f else 0.012f)
                val ringPos = r * 0.80f
                p.style = Paint.Style.FILL
                p.color = if (active) gold else (border and 0x00FFFFFF) or 0xAA000000.toInt()
                canvas.drawCircle(cx + cos(a).toFloat() * ringPos, cy + sin(a).toFloat() * ringPos, dotR, p)
            }
            val qSyms = arrayOf("0", "1", "φ", "π")
            p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.create(tf, Typeface.BOLD)
            p.textSize = r * 0.088f
            for (q in 0..3) {
                val qa = (q * 90.0 - 45.0) * PI / 180.0
                p.color = if (q % 2 == 0) (SenviaUiChrome.TEXT_ICE and 0x00FFFFFF) or 0xBB000000.toInt() else (gold and 0x00FFFFFF) or 0xBB000000.toInt()
                canvas.drawText(qSyms[q], cx + cos(qa).toFloat() * r * 0.65f, cy + sin(qa).toFloat() * r * 0.65f + r * 0.03f, p)
            }
            val virtueNow = com.senvia.workspace.grove.GroveOriginAndDodecagramSanctuary.virtueTitle(seg)

            when (style) {
                WatchFaceStyle.CHRONO_HEX_RESONANCE -> {
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = r * 0.026f
                    p.color = primary
                    drawHex(canvas, cx, cy, r * 0.56f, p)
                    p.strokeWidth = r * 0.02f
                    p.color = gold
                    drawHex(canvas, cx, cy, r * 0.45f, p)

                    // Analog hands drawn behind the central digital readout pill
                    val hrAng = (((hr % 12) + mn / 60f) * 30f - 90f) * (PI / 180.0)
                    val mnAng = ((mn + sc / 60f) * 6f - 90f) * (PI / 180.0)
                    p.strokeWidth = r * 0.036f; p.color = (SenviaUiChrome.TEXT_ICE and 0x00FFFFFF) or 0xB8000000.toInt()
                    canvas.drawLine(cx, cy, cx + cos(hrAng).toFloat() * r * 0.36f, cy + sin(hrAng).toFloat() * r * 0.36f, p)
                    p.strokeWidth = r * 0.022f; p.color = (primary and 0x00FFFFFF) or 0xCC000000.toInt()
                    canvas.drawLine(cx, cy, cx + cos(mnAng).toFloat() * r * 0.58f, cy + sin(mnAng).toFloat() * r * 0.58f, p)

                    // Dark translucent pill keeps digital readout & SYS tag strictly inside the gold hex (inradius 0.389r)
                    p.style = Paint.Style.FILL
                    p.color = (SenviaUiChrome.BG_ABYSS and 0x00FFFFFF) or 0xCC000000.toInt()
                    val pillRect = RectF(cx - r * 0.29f, cy - r * 0.18f, cx + r * 0.29f, cy + r * 0.26f)
                    canvas.drawRoundRect(pillRect, r * 0.08f, r * 0.08f, p)

                    p.textAlign = Paint.Align.CENTER
                    p.typeface = Typeface.create(tf, Typeface.BOLD)
                    p.color = SenviaUiChrome.TEXT_ICE; p.textSize = r * 0.22f
                    canvas.drawText(timeFmt.format(Date(nowMs)), cx, cy + r * 0.03f, p)
                    p.color = gold; p.textSize = r * 0.078f
                    canvas.drawText("$heartMode • $batPct% • $cpuFreqTag", cx, cy + r * 0.15f, p)
                    p.color = primary; p.textSize = r * 0.068f
                    canvas.drawText(virtueNow.uppercase(Locale.US), cx, cy + r * 0.23f, p)
                }
                WatchFaceStyle.SANCTUARY_CELESTIAL_DIAL -> {
                    val sky = celestialDialAngles(nowMs)
                    val sunAzRad = (sky[0] - 90.0) * PI / 180.0
                    val sunFrac = (0.56 + (sky[1].coerceIn(-30.0, 90.0) + 30.0) / 120.0 * 0.11).toFloat()
                    val moonAzRad = (sky[2] - 90.0) * PI / 180.0
                    val moonFrac = (0.56 + (sky[3].coerceIn(-30.0, 90.0) + 30.0) / 120.0 * 0.11).toFloat()
                    p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.015f; p.color = border
                    canvas.drawCircle(cx, cy, r * 0.47f, p)
                    p.color = (border and 0x00FFFFFF) or 0x66000000
                    canvas.drawCircle(cx, cy, r * 0.615f, p)
                    p.style = Paint.Style.FILL; p.color = 0xFFFCD34D.toInt()
                    canvas.drawCircle(cx + cos(sunAzRad).toFloat() * r * sunFrac, cy + sin(sunAzRad).toFloat() * r * sunFrac, r * 0.058f, p)
                    p.color = 0xFFE2E8F0.toInt()
                    canvas.drawCircle(cx + cos(moonAzRad).toFloat() * r * moonFrac, cy + sin(moonAzRad).toFloat() * r * moonFrac, r * 0.046f, p)
                    p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.create(tf, Typeface.BOLD)
                    p.color = 0xFF6EE7B7.toInt(); p.textSize = r * 0.092f
                    canvas.drawText("$breathLabel • ${seg + 1}/12", cx, cy - r * 0.19f, p)
                    p.color = SenviaUiChrome.TEXT_ICE; p.textSize = r * 0.25f
                    canvas.drawText(timeFmt.format(Date(nowMs)), cx, cy + r * 0.06f, p)
                    p.color = primary; p.textSize = r * 0.088f
                    canvas.drawText("SUN ${sky[1].roundToInt()}° • PH ${(sky[4] * 100).roundToInt()}%", cx, cy + r * 0.21f, p)
                    p.color = gold; p.textSize = r * 0.072f
                    canvas.drawText(virtueNow.uppercase(Locale.US), cx, cy + r * 0.32f, p)
                }
                WatchFaceStyle.FIELD_TACTICAL_BRAILLE -> {
                    val braille = formatBrailleTime(hr, mn)
                    p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER
                    p.typeface = Typeface.create(tf, Typeface.BOLD)
                    p.color = primary; p.textSize = r * 0.34f
                    canvas.drawText(timeFmt.format(Date(nowMs)), cx, cy - r * 0.04f, p)
                    p.color = gold; p.textSize = r * 0.20f
                    canvas.drawText(braille, cx, cy + r * 0.22f, p)
                    p.color = SenviaUiChrome.MUTED_SLATE; p.textSize = r * 0.11f
                    canvas.drawText(":${secFmt.format(Date(nowMs))} • $batPct% • $breathLabel", cx, cy + r * 0.42f, p)
                }
            }
        }
    }

    /** Custom cockpit header view mirroring the Senvia OS Cognitive Hex PCB + Dual Rings + Waveform. */
    private class CognitiveHexHeaderView(
        context: Context,
        private val tf: Typeface,
        private val tel: SenviaTelemetry,
    ) : View(context) {
        private val handler = Handler(Looper.getMainLooper())
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ticker = object : Runnable {
            override fun run() {
                if (isAttachedToWindow && visibility == VISIBLE) {
                    invalidate()
                    handler.postDelayed(this, if (SenviaPreferences.sentiaCoreActiveCached) 600L else 2500L)
                }
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            handler.removeCallbacks(ticker)
            handler.postDelayed(ticker, if (SenviaPreferences.sentiaCoreActiveCached) 600L else 2500L)
        }

        override fun onDetachedFromWindow() {
            handler.removeCallbacks(ticker)
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat(); val h = height.toFloat()
            val primary = SenviaUiChrome.PRIMARY_CYAN
            val gold = SenviaUiChrome.ACCENT_GOLD
            val border = SenviaUiChrome.BORDER_TEAL

            // Outer chamfered cockpit frame
            p.style = Paint.Style.FILL; p.color = SenviaUiChrome.CARD_BOTTOM
            canvas.drawRoundRect(RectF(2f, 2f, w - 2f, h - 2f), 22f, 22f, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f; p.color = border
            canvas.drawRoundRect(RectF(2f, 2f, w - 2f, h - 2f), 22f, 22f, p)

            // PCB radial trace lines
            val cx = w * 0.5f; val cy = h * 0.42f
            val hexR = min(w * 0.22f, h * 0.34f)
            p.strokeWidth = 2f; p.color = (primary and 0x00FFFFFF) or 0x44000000
            for (angDeg in listOf(0, 60, 120, 180, 240, 300)) {
                val a = angDeg * PI / 180.0
                canvas.drawLine(cx + cos(a).toFloat() * hexR * 1.15f, cy + sin(a).toFloat() * hexR * 1.15f, cx + cos(a).toFloat() * w * 0.45f, cy + sin(a).toFloat() * hexR * 1.32f, p)
            }

            // Double concentric hex core (cyan PCB + gold inner core)
            val pulse = if (SenviaPreferences.sentiaCoreActiveCached) (sin(SystemClock.uptimeMillis() * 0.004) * 3f).toFloat() else 0f
            p.strokeWidth = 4f; p.color = primary
            drawHex(canvas, cx, cy, hexR + pulse * 0.5f, p)
            p.strokeWidth = 3f; p.color = gold
            drawHex(canvas, cx, cy, hexR * 0.72f - pulse * 0.3f, p)
            p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER
            p.typeface = Typeface.create(tf, Typeface.BOLD)
            p.color = gold; p.textSize = hexR * 0.24f
            canvas.drawText("SENVIA", cx, cy - 2f, p)
            p.color = primary; p.textSize = hexR * 0.18f
            canvas.drawText(if (SenviaPreferences.sentiaCoreActiveCached) "CORE ON" else "ECO", cx, cy + hexR * 0.22f, p)

            // Left & right HOLOGRAPHIC STATUS dual rings (CPU & RAM)
            val ringR = min(w * 0.095f, h * 0.19f)
            val cpuPct = (tel.cpu / 10).coerceIn(0, 100)
            val ramPct = (tel.memory / 10).coerceIn(0, 100)
            drawRingGauge(canvas, w * 0.16f, cy, ringR, cpuPct / 100f, "CPU LOAD", "$cpuPct%", primary, border, ringR * 0.22f, tf)
            drawRingGauge(canvas, w * 0.84f, cy, ringR, ramPct / 100f, "RAM USED", "$ramPct%", gold, border, ringR * 0.22f, tf)

            // Bottom NEURAL ACTIVITY dual-trace live waveform from tel.samples
            val waveTop = h * 0.72f; val waveBot = h * 0.93f
            val waveMid = (waveTop + waveBot) * 0.5f
            val waveH = (waveBot - waveTop) * 0.42f
            val waveL = w * 0.06f; val waveR = w * 0.94f
            p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = primary
            val pathA = Path()
            val pathB = Path()
            val n = 48
            val cap = tel.samples.size.coerceAtLeast(1)
            for (i in 0 until n) {
                val x = waveL + (waveR - waveL) * (i.toFloat() / (n - 1))
                val sIdx = (tel.writeIndex - n + i + cap * 4) % cap
                val vA = (tel.samples[sIdx].toFloat() / 1000f).coerceIn(-1f, 1f)
                val vB = vA * 0.6f + sin(i * 0.35 + SystemClock.uptimeMillis() * 0.003).toFloat() * 0.25f
                val yA = waveMid - vA * waveH
                val yB = waveMid + vB * waveH * 0.75f
                if (i == 0) { pathA.moveTo(x, yA); pathB.moveTo(x, yB) } else { pathA.lineTo(x, yA); pathB.lineTo(x, yB) }
            }
            canvas.drawPath(pathA, p)
            p.color = (gold and 0x00FFFFFF) or 0xAA000000.toInt()
            p.strokeWidth = 1.6f
            canvas.drawPath(pathB, p)
        }
    }

    /** Custom calm 4-4-6 somatic breath modulation ring for Steward Console Altar. */
    private class SomaticBreathRingView(context: Context, private val tf: Typeface) : View(context) {
        private val handler = Handler(Looper.getMainLooper())
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ticker = object : Runnable {
            override fun run() {
                if (isAttachedToWindow && visibility == VISIBLE) {
                    invalidate()
                    if (SenviaPreferences.sentiaCoreActiveCached) handler.postDelayed(this, 80L)
                }
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            handler.removeCallbacks(ticker)
            if (SenviaPreferences.sentiaCoreActiveCached) handler.postDelayed(ticker, 80L)
        }

        override fun onDetachedFromWindow() {
            handler.removeCallbacks(ticker)
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat(); val h = height.toFloat()
            val cx = w * 0.5f; val cy = h * 0.5f
            val baseR = min(w, h) * 0.34f
            val (phase, amp) = somaticBreathState(System.currentTimeMillis())
            val r = baseR * (0.76f + 0.32f * amp)
            p.style = Paint.Style.FILL; p.color = (SenviaUiChrome.PRIMARY_CYAN and 0x00FFFFFF) or 0x1F000000
            canvas.drawCircle(cx, cy, r * 1.15f, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 4f; p.color = SenviaUiChrome.PRIMARY_CYAN
            canvas.drawCircle(cx, cy, r, p)
            p.strokeWidth = 2f; p.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawCircle(cx, cy, baseR * 0.72f, p)
            p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER
            p.typeface = Typeface.create(tf, Typeface.BOLD)
            p.color = SenviaUiChrome.TEXT_ICE; p.textSize = baseR * 0.32f
            canvas.drawText(phase, cx, cy + baseR * 0.08f, p)
            p.typeface = tf; p.color = SenviaUiChrome.MUTED_SLATE; p.textSize = baseR * 0.19f
            canvas.drawText("4s Inhale • 4s Hold • 6s Exhale", cx, h - 10f, p)
        }
    }

    /** Reusable compact Hex Core + Instrument Bezel view shared by Watch, Outer Cover, and Foldable Deck. */
    fun buildCompactInstrumentBezelView(context: Context, tf: Typeface, tel: SenviaTelemetry): View =
        object : View(context) {
            private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(tf, Typeface.BOLD) }
            private val hexPath = Path()
            override fun onDraw(canvas: Canvas) {
                val w = width.toFloat().coerceAtLeast(10f)
                val h = height.toFloat().coerceAtLeast(10f)
                val cx = w * 0.5f; val cy = h * 0.5f
                val r = min(w, h) * 0.34f
                val coreOn = SenviaPreferences.sentiaCoreActiveCached
                val pri = SenviaUiChrome.PRIMARY_CYAN
                val gold = SenviaUiChrome.ACCENT_GOLD
                SenviaHomeInstrumentBezel.draw(
                    c = canvas, cx = cx, cy = cy, radius = r,
                    cpuPermille = tel.cpu, memPermille = tel.memory,
                    primary = pri, accent = gold, secondary = SenviaUiChrome.BORDER_TEAL,
                    textColor = SenviaUiChrome.TEXT_ICE, coreReady = coreOn,
                    brandingVisible = false, stroke = stroke, fill = fill, text = text,
                    fs = (r / 92f).coerceIn(0.45f, 1.15f),
                )
                hexPath.reset()
                drawHex(canvas, cx, cy, r, stroke.apply { strokeWidth = 2.4f; color = if (coreOn) pri else SenviaUiChrome.MUTED_SLATE })
                drawHex(canvas, cx, cy, r * 0.66f, stroke.apply { strokeWidth = 1.6f; color = if (coreOn) gold else SenviaUiChrome.MUTED_SLATE })
                fill.color = if (coreOn) gold else SenviaUiChrome.MUTED_SLATE
                canvas.drawCircle(cx, cy, r * 0.16f, fill)
            }
        }

    /** Purpose-built futuristic Foldable Outer / Cover display home screen. */
    fun populateFoldableOuterCoverHome(
        activity: Activity,
        targetCol: LinearLayout,
        tf: Typeface,
        onRefresh: () -> Unit,
    ) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tel = SenviaWorkspaceRoot.get(activity).telemetry
        val coreOn = SenviaPreferences.sentiaCoreActiveCached
        val seg = SenviaHomeInstrumentBezel.currentDiurnalSegment()
        val virtue = com.senvia.workspace.grove.GroveOriginAndDodecagramSanctuary.virtueTitle(seg)
        val timeStr = SimpleDateFormat("HH:mm", Locale.US).format(Date())

        targetCol.removeAllViews()
        targetCol.gravity = Gravity.CENTER_HORIZONTAL
        val cardMaxW = min(activity.resources.displayMetrics.widthPixels - (24 * d).roundToInt(), (350 * d).roundToInt())
            .coerceAtLeast((200 * d).roundToInt())
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = SenviaUiChrome.reticlePanelDrawable(
                0xF406161E.toInt(), 0xFA030B10.toInt(),
                SenviaUiChrome.BORDER_TEAL, SenviaUiChrome.ACCENT_GOLD,
                16f * d, d, topGlowBar = true,
            )
            val p = (12 * d).roundToInt(); setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(cardMaxW, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        card.addView(TextView(activity).apply {
            text = timeStr
            typeface = Typeface.create(tf, Typeface.BOLD); textSize = 26f
            setTextColor(SenviaUiChrome.TEXT_ICE)
        })
        card.addView(TextView(activity).apply {
            text = "SENVIA COVER  •  ${seg + 1}/12 ${virtue.uppercase(Locale.US)}"
            typeface = Typeface.MONOSPACE; textSize = 9.0f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
        })
        val bezelSz = (min(cardMaxW, (186 * d).roundToInt())).coerceAtLeast((130 * d).roundToInt())
        card.addView(buildCompactInstrumentBezelView(activity, tf, tel).apply {
            layoutParams = LinearLayout.LayoutParams(bezelSz, bezelSz).apply {
                topMargin = (6 * d).roundToInt(); bottomMargin = (6 * d).roundToInt()
            }
            setOnClickListener {
                SenviaAdaptiveFormFactorAndEcoGovernor.toggleSentiaCoreEverywhere(activity)
                onRefresh()
            }
        })
        // Telemetry strip
        val statsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            }
        }
        for ((lbl, valStr, col) in listOf(
            Triple("CPU", "${tel.cpu / 10}%", SenviaUiChrome.PRIMARY_CYAN),
            Triple("RAM", "${tel.memory / 10}%", SenviaUiChrome.ACCENT_GOLD),
            Triple("BAT", "${tel.batteryPercent}%", if (coreOn) 0xFF34D399.toInt() else 0xFFFCD34D.toInt()),
        )) {
            statsRow.addView(TextView(activity).apply {
                text = "$lbl $valStr"
                typeface = Typeface.MONOSPACE; textSize = 9.6f; gravity = Gravity.CENTER
                setTextColor(col)
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, col, 10f * d, 1)
                setPadding((4 * d).roundToInt(), (5 * d).roundToInt(), (4 * d).roundToInt(), (5 * d).roundToInt())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins((3 * d).roundToInt(), 0, (3 * d).roundToInt(), 0)
                }
            })
        }
        card.addView(statsRow)

        val tiles = listOf("🌿 Grove" to "grove", "📚 Library" to "library", "🧠 Sentia" to "sentia", "⌨ Terminal" to "terminal")
        for (r in 0..1) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (6 * d).roundToInt()
                }
            }
            for (c in 0..1) {
                val (lbl, route) = tiles[r * 2 + c]
                row.addView(Button(activity).apply {
                    text = lbl; typeface = tf; textSize = 11.0f; isAllCaps = false
                    minHeight = 0; minimumHeight = 0
                    setPadding((4 * d).roundToInt(), (10 * d).roundToInt(), (4 * d).roundToInt(), (10 * d).roundToInt())
                    background = SenviaUiChrome.reticlePanelDrawable(
                        SenviaUiChrome.CARD_TOP, SenviaUiChrome.BG_DEEP,
                        if (c == 0) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.ACCENT_GOLD,
                        if (c == 0) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN,
                        12f * d, d, topGlowBar = false,
                    )
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins((3 * d).roundToInt(), 0, (3 * d).roundToInt(), 0)
                    }
                    setOnClickListener { SenviaQuickNavAndAdbStream.dispatchRoute(activity, route) }
                })
            }
            card.addView(row)
        }
        val foot = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
        foot.addView(Button(activity).apply {
            text = if (coreOn) "● Core ON" else "○ Eco Sleep"
            typeface = tf; textSize = 9.8f; isAllCaps = false; minHeight = 0; minimumHeight = 0
            setPadding((8 * d).roundToInt(), (7 * d).roundToInt(), (8 * d).roundToInt(), (7 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, if (coreOn) 0xFF34D399.toInt() else SenviaUiChrome.ACCENT_GOLD, 12f * d, 1)
            setTextColor(if (coreOn) 0xFF6EE7B7.toInt() else SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (4 * d).roundToInt() }
            setOnClickListener { SenviaAdaptiveFormFactorAndEcoGovernor.toggleSentiaCoreEverywhere(activity); onRefresh() }
        })
        foot.addView(Button(activity).apply {
            text = "↩ Auto Home"
            typeface = tf; textSize = 9.8f; isAllCaps = false; minHeight = 0; minimumHeight = 0
            setPadding((8 * d).roundToInt(), (7 * d).roundToInt(), (8 * d).roundToInt(), (7 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 12f * d, 1)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(activity, HomeFormFactorMode.AUTO); onRefresh() }
        })
        card.addView(foot)
        targetCol.addView(card)
    }

    /** Convenience helper to cycle theme presets by ID from ADB. */
    fun applyThemePresetById(context: Context, themeId: String): SenviaThemePreset {
        val preset = SenviaThemePreset.fromId(themeId)
        val ws = SenviaWorkspaceRoot.get(context)
        SenviaPreferences.setThemePreset(context, preset, ws.shellConfig.configFile)
        ws.shellConfig.reloadNow()
        ws.shellRenderer.invalidateAll(ws.shellConfig.current)
        ws.telemetry.forceBumpAll()
        return preset
    }
}
