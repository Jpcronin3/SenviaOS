package com.senvia.workspace.obd

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.grove.GroveTrackLoopCarSimPanel
import com.senvia.workspace.files.SenviaFilesActivity
import com.senvia.workspace.shell.SenviaRootCanopyStack
import com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay
import com.senvia.workspace.ui.SenviaNavigation
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaAmbientThemeOverlayView
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.webui.SenviaWebUiActivity
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Stylish Twin-Arc Cyber-Cockpit OBD-II Telemetry Gauge Tile for:
 *   1. Cognitive Core Home HUD (`CognitiveCoreHomeBarView`)
 *   2. Resizable 5-Across Home Custom Canopy Tile (`KIND_OBD`)
 *   3. Hero Instrument Cluster inside `SenviaObdDashboardOverlay`
 */
class CognitiveCoreObdGaugeTileView(
    context: Context,
    private val compactTileMode: Boolean = false,
    private val heroClusterMode: Boolean = false,
) : View(context) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = SenviaPreferences.activeTypeface(context)
    }

    private val cardRect = RectF()
    private val leftArcRect = RectF()
    private val rightArcRect = RectF()
    private val pillRect = RectF()

    private val obdListener: (SenviaObdEngine.ObdTelemetrySnapshot) -> Unit = {
        postInvalidateOnAnimation()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        SenviaObdEngine.syncPrefs(context)
        SenviaObdEngine.addListener(obdListener)
    }

    override fun onDetachedFromWindow() {
        SenviaObdEngine.removeListener(obdListener)
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        val w = View.MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast((120 * d).roundToInt())
        val style = SenviaObdEngine.tileLayoutStyleCached
        val targetDp = when {
            compactTileMode -> 74
            heroClusterMode -> 182
            style == SenviaObdEngine.STYLE_COMPACT_HUD -> 68
            style == SenviaObdEngine.STYLE_HERO_CLUSTER -> 154
            style == SenviaObdEngine.STYLE_BIO_SPIRAL -> 148
            else -> 114
        }
        val h = View.resolveSize((targetDp * d).roundToInt(), heightMeasureSpec)
        this.setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 12f || h <= 12f) return
        val d = resources.displayMetrics.density
        val snap = SenviaObdEngine.snapshot
        val imperial = SenviaObdEngine.useImperialCached
        val soft = SenviaPreferences.softHomeSpecsCached

        val primaryCol = SenviaUiChrome.PRIMARY_CYAN
        val accentCol = SenviaUiChrome.ACCENT_GOLD
        val borderCol = if (snap.milIlluminated) 0xFFF59E0B.toInt() else SenviaUiChrome.BORDER_TEAL

        // 1. Cyber-cockpit gradient chassis + subtle corner HUD brackets
        cardRect.set(2f, 2f, w - 2f, h - 2f)
        bgPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            0xF2081B20.toInt(),
            0xF6040D10.toInt(),
            Shader.TileMode.CLAMP,
        )
        val rad = if (compactTileMode) 11f * d else 15f * d
        canvas.drawRoundRect(cardRect, rad, rad, bgPaint)
        bgPaint.shader = null

        borderPaint.strokeWidth = if (snap.milIlluminated) 2.0f * d else 1.3f * d
        borderPaint.color = borderCol
        canvas.drawRoundRect(cardRect, rad, rad, borderPaint)

        if (compactTileMode || w < 190f * d) {
            drawCompactCanopyTile(canvas, w, h, d, snap, imperial, primaryCol, accentCol)
            return
        }
        val layoutStyle = SenviaObdEngine.tileLayoutStyleCached
        if (!heroClusterMode && layoutStyle == SenviaObdEngine.STYLE_COMPACT_HUD) {
            drawSleekHorizontalHudStrip(canvas, w, h, d, snap, imperial, primaryCol, accentCol)
            return
        }
        if (!heroClusterMode && layoutStyle == SenviaObdEngine.STYLE_BIO_SPIRAL) {
            drawBioSpiralCanopyTile(canvas, w, h, d, snap, imperial)
            return
        }
        val effHero = heroClusterMode || layoutStyle == SenviaObdEngine.STYLE_HERO_CLUSTER
        val redlineRpm = SenviaObdEngine.redlineRpmCached.coerceAtLeast(4500)

        // 2. Top 12-LED Progressive Shift-Light Bar (configurable in Cfg)
        val ledH = if (effHero) 5.5f * d else 4.0f * d
        val ledY = 7f * d
        if (SenviaObdEngine.showShiftLightsCached) {
            val ledCount = 12
            val ledZoneW = w * 0.56f
            val ledStartX = (w - ledZoneW) * 0.5f
            val ledGap = 3.5f * d
            val ledW = ((ledZoneW - ledGap * (ledCount - 1)) / ledCount).coerceAtLeast(4f)
            val rpmFrac = (snap.rpm / (redlineRpm * 1.08f)).coerceIn(0f, 1f)
            val activeLeds = (rpmFrac * ledCount).roundToInt()

            for (i in 0 until ledCount) {
                val lx = ledStartX + i * (ledW + ledGap)
                pillRect.set(lx, ledY, lx + ledW, ledY + ledH)
                val lit = i < activeLeds && snap.rpm > 0
                bgPaint.color = if (!lit) {
                    0x33284B52
                } else when {
                    i >= 9 -> if (soft) 0xFFD96B6B.toInt() else 0xFFEF4444.toInt()
                    i >= 6 -> if (soft) 0xFFD6B265.toInt() else 0xFFF59E0B.toInt()
                    else -> primaryCol
                }
                canvas.drawRoundRect(pillRect, 2f * d, 2f * d, bgPaint)
            }
        }

        // 3. Left Swept Tachometer Arc (0..8000 RPM) & Right Swept Speedometer Arc
        val gaugeRadius = (min(w * 0.25f, h * 0.43f)).coerceAtLeast(24f * d)
        val leftCx = gaugeRadius + 16f * d
        val rightCx = w - gaugeRadius - 16f * d
        val arcCy = h * 0.58f
        val strokeW = if (heroClusterMode) 7.5f * d else 5.5f * d

        leftArcRect.set(leftCx - gaugeRadius, arcCy - gaugeRadius, leftCx + gaugeRadius, arcCy + gaugeRadius)
        rightArcRect.set(rightCx - gaugeRadius, arcCy - gaugeRadius, rightCx + gaugeRadius, arcCy + gaugeRadius)

        // Track backdrops (150°..390° -> 240° sweep)
        arcPaint.strokeWidth = strokeW
        arcPaint.color = 0x36486C72
        canvas.drawArc(leftArcRect, 150f, 240f, false, arcPaint)
        canvas.drawArc(rightArcRect, 150f, 240f, false, arcPaint)

        // Redline zone on Tachometer (345°..390°)
        arcPaint.color = 0x55EF4444
        canvas.drawArc(leftArcRect, 345f, 45f, false, arcPaint)

        // Active Tachometer Sweep (scaled to configured redline RPM)
        val maxDialRpm = (redlineRpm + 1500).coerceAtLeast(7000).toFloat()
        val tachSweep = (snap.rpm / maxDialRpm).coerceIn(0f, 1f) * 240f
        arcPaint.color = when {
            snap.rpm >= redlineRpm -> 0xFFEF4444.toInt()
            snap.rpm >= (redlineRpm * 0.78f).roundToInt() -> accentCol
            else -> primaryCol
        }
        if (tachSweep > 1f) {
            canvas.drawArc(leftArcRect, 150f, tachSweep, false, arcPaint)
        }

        // Active Speedometer Sweep
        val dispSpeed = snap.speedDisplay(imperial)
        val maxSpeedScale = if (imperial) 140f else 220f
        val spdSweep = (dispSpeed / maxSpeedScale).coerceIn(0f, 1f) * 240f
        arcPaint.color = accentCol
        if (spdSweep > 1f) {
            canvas.drawArc(rightArcRect, 150f, spdSweep, false, arcPaint)
        }

        // Glowing needle tip dots on both arcs
        drawArcTipDot(canvas, leftCx, arcCy, gaugeRadius, 150f + tachSweep, primaryCol, 3.2f * d)
        drawArcTipDot(canvas, rightCx, arcCy, gaugeRadius, 150f + spdSweep, accentCol, 3.2f * d)

        // Left Digital RPM Readout
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.typeface = Typeface.MONOSPACE
        textPaint.color = SenviaUiChrome.TEXT_ICE
        textPaint.textSize = (if (heroClusterMode) 20f else 14.5f) * d
        canvas.drawText(snap.rpm.toString(), leftCx, arcCy + 4f * d, textPaint)

        textPaint.color = primaryCol
        textPaint.textSize = (if (heroClusterMode) 9.6f else 8.0f) * d
        canvas.drawText("RPM • THR ${snap.throttlePct.roundToInt()}%", leftCx, arcCy + gaugeRadius * 0.62f, textPaint)

        // Right Digital Speed Readout
        textPaint.color = SenviaUiChrome.TEXT_ICE
        textPaint.textSize = (if (heroClusterMode) 21f else 15.5f) * d
        canvas.drawText(dispSpeed.toString(), rightCx, arcCy + 4f * d, textPaint)

        textPaint.color = accentCol
        textPaint.textSize = (if (heroClusterMode) 9.6f else 8.0f) * d
        canvas.drawText("${snap.speedUnit(imperial)} • ${snap.estimatedGear}", rightCx, arcCy + gaugeRadius * 0.62f, textPaint)

        // 4. Center Tactical Spine: Connection / CEL Badge / Coolant / Volts / MAP / Economy / Log
        val centerX = w * 0.5f
        val topLineY = ledY + ledH + (if (heroClusterMode) 16f else 12f) * d

        textPaint.textSize = (if (heroClusterMode) 10.2f else 8.4f) * d
        textPaint.color = when (snap.connectionState) {
            SenviaObdEngine.STATE_LIVE -> 0xFF22C55E.toInt()
            SenviaObdEngine.STATE_SIMULATING -> primaryCol
            SenviaObdEngine.STATE_ERROR -> 0xFFEF4444.toInt()
            else -> SenviaUiChrome.MUTED_SLATE
        }
        val logBadge = if (snap.loggingActive) " • ●LOG" else ""
        canvas.drawText("OBD-II // ${snap.connectionState}$logBadge", centerX, topLineY, textPaint)

        // Middle stats rows configurable via Cfg (THERMAL_ELEC | PERFORMANCE | MINIMAL)
        val statsPreset = SenviaObdEngine.secondaryStatsPresetCached
        val midY1 = topLineY + (if (effHero) 19f else 14f) * d
        val midY2 = midY1 + (if (effHero) 17f else 13f) * d
        if (statsPreset == SenviaObdEngine.STATS_PERFORMANCE) {
            textPaint.color = SenviaUiChrome.TEXT_ICE
            textPaint.textSize = (if (effHero) 11.2f else 8.9f) * d
            val advStr = String.format(Locale.US, "%+.0f°", snap.timingAdvanceDeg)
            val thrStr = "THR ${snap.throttlePct.roundToInt()}%"
            canvas.drawText("${snap.boostOrVacDisplay(imperial)}  •  $advStr  •  $thrStr", centerX, midY1, textPaint)

            textPaint.color = primaryCol
            textPaint.textSize = (if (effHero) 10.5f else 8.4f) * d
            val stftStr = String.format(Locale.US, "ST %+.1f%%", snap.shortFuelTrimPct)
            val ltftStr = String.format(Locale.US, "LT %+.1f%%", snap.longFuelTrimPct)
            canvas.drawText("$stftStr  •  $ltftStr", centerX, midY2, textPaint)
        } else if (statsPreset != SenviaObdEngine.STATS_MINIMAL) {
            textPaint.color = SenviaUiChrome.TEXT_ICE
            textPaint.textSize = (if (effHero) 11.2f else 8.9f) * d
            val coolStr = "${snap.coolantDisplay(imperial)}${snap.tempUnit(imperial)}"
            val voltStr = String.format(Locale.US, "%.1fV", snap.moduleVoltage)
            val loadStr = "LD ${snap.engineLoadPct.roundToInt()}%"
            canvas.drawText("$coolStr  •  $voltStr  •  $loadStr", centerX, midY1, textPaint)

            textPaint.color = primaryCol
            textPaint.textSize = (if (effHero) 10.5f else 8.4f) * d
            canvas.drawText("${snap.boostOrVacDisplay(imperial)}  •  ${snap.economyDisplay(imperial)}", centerX, midY2, textPaint)
        }

        // Bottom Center Pill: Check Engine Light (MIL) OR Nominal ECU Diagnostics
        val celY = if (statsPreset == SenviaObdEngine.STATS_MINIMAL) midY1 + 8f * d else midY2 + (if (effHero) 20f else 14.5f) * d
        if (SenviaObdEngine.showCelAlertBadgeCached && (snap.milIlluminated || snap.dtcs.isNotEmpty())) {
            val codesPreview = snap.dtcs.take(2).joinToString(",") { it.code }
            val celLabel = "⚠ CEL ON • ${snap.dtcs.size} DTC ($codesPreview)"
            val tw = textPaint.measureText(celLabel) + 16f * d
            pillRect.set(centerX - tw * 0.5f, celY - 10f * d, centerX + tw * 0.5f, celY + 4f * d)
            bgPaint.color = 0xCC451A03.toInt()
            canvas.drawRoundRect(pillRect, 6f * d, 6f * d, bgPaint)
            borderPaint.strokeWidth = 1f * d
            borderPaint.color = 0xFFF59E0B.toInt()
            canvas.drawRoundRect(pillRect, 6f * d, 6f * d, borderPaint)
            textPaint.color = 0xFFFCD34D.toInt()
            canvas.drawText(celLabel, centerX, celY, textPaint)
        } else {
            textPaint.color = SenviaUiChrome.MUTED_SLATE
            textPaint.textSize = (if (heroClusterMode) 9.4f else 7.8f) * d
            val hint = if (SenviaObdEngine.isTelemetryLive()) {
                "MIL OFF (0 DTC) • ${snap.tripDistanceDisplay(imperial)} • TAP COCKPIT"
            } else {
                "TAP TO PAIR BT OBD-II OR START SIM"
            }
            canvas.drawText(hint, centerX, celY, textPaint)
        }

        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawSleekHorizontalHudStrip(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        snap: SenviaObdEngine.ObdTelemetrySnapshot,
        imperial: Boolean,
        primaryCol: Int,
        accentCol: Int,
    ) {
        val redline = SenviaObdEngine.redlineRpmCached.coerceAtLeast(4500)
        textPaint.typeface = Typeface.MONOSPACE
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = SenviaUiChrome.TEXT_ICE
        textPaint.textSize = 18.0f * d
        val spdTxt = "${snap.speedDisplay(imperial)} ${snap.speedUnit(imperial)}"
        canvas.drawText(spdTxt, 12f * d, h * 0.46f, textPaint)

        textPaint.color = if (snap.rpm >= redline) 0xFFEF4444.toInt() else primaryCol
        textPaint.textSize = 14.0f * d
        canvas.drawText("${snap.rpm} RPM • ${snap.estimatedGear}", 12f * d + 96f * d, h * 0.44f, textPaint)

        textPaint.textAlign = Paint.Align.RIGHT
        val hasCel = SenviaObdEngine.showCelAlertBadgeCached && (snap.milIlluminated || snap.dtcs.isNotEmpty())
        textPaint.color = if (hasCel) 0xFFFCD34D.toInt() else accentCol
        textPaint.textSize = 10.0f * d
        val rightTop = if (hasCel) {
            "⚠ CEL (${snap.dtcs.size})"
        } else {
            "${snap.coolantDisplay(imperial)}${snap.tempUnit(imperial)} • ${String.format(Locale.US, "%.1fV", snap.moduleVoltage)}"
        }
        canvas.drawText(rightTop, w - 12f * d, h * 0.40f, textPaint)

        textPaint.color = SenviaUiChrome.MUTED_SLATE
        textPaint.textSize = 8.6f * d
        canvas.drawText("${snap.economyDisplay(imperial)} • ${snap.connectionState}", w - 12f * d, h * 0.68f, textPaint)

        // Bottom progressive RPM ribbon
        val barL = 12f * d
        val barR = w - 12f * d
        pillRect.set(barL, h - 10f * d, barR, h - 5f * d)
        bgPaint.color = 0x33284B52
        canvas.drawRoundRect(pillRect, 3f * d, 3f * d, bgPaint)
        val frac = (snap.rpm / (redline * 1.1f)).coerceIn(0f, 1f)
        pillRect.set(barL, h - 10f * d, barL + (barR - barL) * frac, h - 5f * d)
        bgPaint.color = if (snap.rpm >= redline) 0xFFEF4444.toInt() else primaryCol
        canvas.drawRoundRect(pillRect, 3f * d, 3f * d, bgPaint)
        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawCompactCanopyTile(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        snap: SenviaObdEngine.ObdTelemetrySnapshot,
        imperial: Boolean,
        primaryCol: Int,
        accentCol: Int,
    ) {
        textPaint.typeface = Typeface.MONOSPACE
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = 8.2f * d
        textPaint.color = if (snap.milIlluminated) 0xFFF59E0B.toInt() else primaryCol
        val hdr = if (snap.milIlluminated) "OBD ⚠${snap.dtcs.size}" else "OBD-II"
        canvas.drawText(hdr, 7f * d, 12.5f * d, textPaint)

        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = accentCol
        canvas.drawText("${snap.coolantDisplay(imperial)}${snap.tempUnit(imperial)}", w - 7f * d, 12.5f * d, textPaint)

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = SenviaUiChrome.TEXT_ICE
        textPaint.textSize = 11.2f * d
        canvas.drawText("${snap.speedDisplay(imperial)} ${snap.speedUnit(imperial)}", 7f * d, h * 0.56f, textPaint)

        textPaint.color = primaryCol
        textPaint.textSize = 9.0f * d
        canvas.drawText("${snap.rpm} RPM", 7f * d, h - 7f * d, textPaint)

        // Mini bottom RPM bar
        val barFrac = (snap.rpm / 7500f).coerceIn(0f, 1f)
        pillRect.set(7f * d, h - 3.6f * d, 7f * d + (w - 14f * d) * barFrac, h - 1.8f * d)
        bgPaint.color = if (snap.rpm >= 5800) 0xFFEF4444.toInt() else accentCol
        canvas.drawRoundRect(pillRect, 2f, 2f, bgPaint)
    }

    private fun drawBioSpiralCanopyTile(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        snap: SenviaObdEngine.ObdTelemetrySnapshot,
        imperial: Boolean,
    ) {
        val neonCyan = 0xFF14EEFF.toInt()
        // Top crimson laser bar
        arcPaint.strokeWidth = 4.6f * d
        arcPaint.color = 0x44FF1A2B
        canvas.drawLine(w * 0.06f, 10f * d, w * 0.94f, 10f * d, arcPaint)
        arcPaint.strokeWidth = 2.0f * d
        arcPaint.color = 0xFFFF2436.toInt()
        canvas.drawLine(w * 0.06f, 10f * d, w * 0.94f, 10f * d, arcPaint)

        // Left Fibonacci cyan spiral + Analog/Digital speed readout
        val r = (min(w * 0.20f, h * 0.36f)).coerceAtLeast(24f * d)
        val cx = 14f * d + r
        val cy = h * 0.56f
        val spPath = Path()
        val minR = r * 0.20f
        val growth = ln((r / minR).toDouble()).toFloat() / (2.2f * 2f * PI.toFloat())
        for (i in 0..64) {
            val u = i / 64f
            val th = u * 2.2f * 2f * PI.toFloat() + 0.5f
            val cr = minR * exp(growth * (u * 2.2f * 2f * PI.toFloat()))
            val px = cx + cos(th) * cr
            val py = cy - sin(th) * cr
            if (i == 0) spPath.moveTo(px, py) else spPath.lineTo(px, py)
        }
        arcPaint.strokeWidth = 1.4f * d
        arcPaint.color = neonCyan
        canvas.drawPath(spPath, arcPaint)

        val spd = snap.speedDisplay(imperial)
        textPaint.typeface = Typeface.MONOSPACE
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = SenviaUiChrome.TEXT_ICE
        textPaint.textSize = 18f * d
        canvas.drawText(spd.toString(), cx, cy + 5f * d, textPaint)
        textPaint.textSize = 8.2f * d
        textPaint.color = SenviaUiChrome.ACCENT_GOLD
        canvas.drawText("${snap.speedUnit(imperial)} • ${SenviaObdEngine.speedometerModeCached}", cx, cy + r + 8f * d, textPaint)

        // Right 3 bio-glyph stations (Blossom/B, Crescent, Gear)
        val rx0 = cx + r + 20f * d
        val span = (w - rx0 - 16f * d).coerceAtLeast(40f * d)
        val gy = cy
        bgPaint.color = neonCyan
        canvas.drawCircle(rx0 + span * 0.18f, gy, 7f * d, bgPaint)
        arcPaint.strokeWidth = 1.8f * d
        arcPaint.color = neonCyan
        leftArcRect.set(rx0 + span * 0.50f - 8f * d, gy - 8f * d, rx0 + span * 0.50f + 8f * d, gy + 8f * d)
        canvas.drawArc(leftArcRect, -110f, 220f, false, arcPaint)
        canvas.drawCircle(rx0 + span * 0.82f, gy, 8f * d, arcPaint)
        canvas.drawCircle(rx0 + span * 0.82f, gy, 2.5f * d, bgPaint)

        textPaint.textSize = 8.6f * d
        textPaint.color = neonCyan
        canvas.drawText("${snap.rpm} RPM • ${snap.coolantDisplay(imperial)}${snap.tempUnit(imperial)} • TAP COCKPIT", rx0 + span * 0.5f, h - 10f * d, textPaint)
        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawArcTipDot(canvas: Canvas, cx: Float, cy: Float, r: Float, deg: Float, col: Int, dotR: Float) {
        val rad = Math.toRadians(deg.toDouble())
        val px = cx + (cos(rad) * r).toFloat()
        val py = cy + (sin(rad) * r).toFloat()
        bgPaint.color = col
        canvas.drawCircle(px, py, dotR, bgPaint)
    }
}

/**
 * Real-time Dual-Trace Rolling Sparkline Chart (RPM in Primary Cyan + Vehicle Speed in Accent Gold).
 */
class ObdSparklineGraphView(context: Context) : View(context) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f
    }
    private val tracePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
    }
    private val rpmPath = Path()
    private val spdPath = Path()
    private val boxRect = RectF()

    private val listener: (SenviaObdEngine.ObdTelemetrySnapshot) -> Unit = {
        postInvalidateOnAnimation()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        SenviaObdEngine.addListener(listener)
    }

    override fun onDetachedFromWindow() {
        SenviaObdEngine.removeListener(listener)
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        val w = View.MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(180)
        val h = View.resolveSize((108 * d).roundToInt(), heightMeasureSpec)
        this.setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 12f || h <= 12f) return
        val d = resources.displayMetrics.density

        boxRect.set(2f, 2f, w - 2f, h - 2f)
        bgPaint.color = 0xFF051317.toInt()
        canvas.drawRoundRect(boxRect, 12f * d, 12f * d, bgPaint)
        gridPaint.color = SenviaUiChrome.BORDER_TEAL
        canvas.drawRoundRect(boxRect, 12f * d, 12f * d, gridPaint)

        gridPaint.color = 0x26486C72
        for (row in 1..3) {
            val gy = h * (row / 4f)
            canvas.drawLine(10f * d, gy, w - 10f * d, gy, gridPaint)
        }

        val (rpms, spds) = SenviaObdEngine.copyHistoryTraces()
        val n = rpms.size
        if (n >= 2) {
            val padL = 10f * d
            val padR = 10f * d
            val padT = 20f * d
            val padB = 10f * d
            val plotW = (w - padL - padR).coerceAtLeast(1f)
            val plotH = (h - padT - padB).coerceAtLeast(1f)

            rpmPath.reset()
            spdPath.reset()
            for (i in 0 until n) {
                val x = padL + (i.toFloat() / (SenviaObdEngine.HISTORY_CAPACITY - 1).coerceAtLeast(1)) * plotW
                val ry = padT + plotH * (1f - (rpms[i] / 7500f).coerceIn(0f, 1f))
                val sy = padT + plotH * (1f - (spds[i] / 180f).coerceIn(0f, 1f))
                if (i == 0) {
                    rpmPath.moveTo(x, ry)
                    spdPath.moveTo(x, sy)
                } else {
                    rpmPath.lineTo(x, ry)
                    spdPath.lineTo(x, sy)
                }
            }
            tracePaint.strokeWidth = 2.0f * d
            tracePaint.color = SenviaUiChrome.PRIMARY_CYAN
            canvas.drawPath(rpmPath, tracePaint)

            tracePaint.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawPath(spdPath, tracePaint)
        }

        val snap = SenviaObdEngine.snapshot
        val imp = SenviaObdEngine.useImperialCached
        labelPaint.textSize = 9.0f * d
        labelPaint.color = SenviaUiChrome.PRIMARY_CYAN
        canvas.drawText("━ RPM (Peak ${snap.peakRpm})", 12f * d, 14f * d, labelPaint)

        labelPaint.color = SenviaUiChrome.ACCENT_GOLD
        canvas.drawText(
            "━ SPEED (Peak ${snap.peakSpeedDisplay(imp)} ${snap.speedUnit(imp)})",
            w * 0.46f,
            14f * d,
            labelPaint,
        )
    }
}

/**
 * Full-Screen 4-Tab OBD-II Cockpit Dashboard, Check Engine Light (DTC) Reader,
 * Bluetooth Classic/BLE Dongle Manager & CSV/JSON Trip Logger Studio.
 *
 * Opens instantaneously in 0ms inside any Workspace Activity without mutating Android's Activity back-stack.
 */
object SenviaObdDashboardOverlay {

    const val OVERLAY_TAG = "senvia_obd2_cockpit_dashboard_overlay"
    const val TAB_COCKPIT = "COCKPIT"
    const val TAB_TRACK_SIM = "TRACK_SIM"
    const val TAB_MAPS = "MAPS"
    const val TAB_DTC = "DTC"
    const val TAB_BLUETOOTH = "BLUETOOTH"
    const val TAB_LOGS = "LOGS"

    private const val REQ_BT_PERMS = 7412
    private var forcedLandscapeSavedOrientation: Int? = null

    @Suppress("DEPRECATION")
    private fun applyCockpitImmersiveFullScreen(activity: Activity, enableFullScreen: Boolean) {
        val win = activity.window ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val ctrl = win.insetsController
                if (ctrl != null) {
                    if (enableFullScreen) {
                        ctrl.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                        ctrl.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    } else {
                        ctrl.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    }
                }
            } else {
                val decor = win.decorView
                decor.systemUiVisibility = if (enableFullScreen) {
                    (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
                } else {
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                }
            }
        }
    }

    private fun resolveOverlayHost(activity: Activity): Pair<FrameLayout, SenviaRootCanopyStack?>? {
        val content = activity.window?.decorView?.findViewById<FrameLayout>(android.R.id.content) ?: return null
        val canopyStack = (0 until content.childCount)
            .asSequence()
            .mapNotNull { content.getChildAt(it) as? SenviaRootCanopyStack }
            .firstOrNull()
        val host = canopyStack?.overlayHostContainer() ?: content
        return host to canopyStack
    }

    fun isOverlayOpen(activity: Activity): Boolean {
        val decor = activity.window?.decorView ?: return false
        return decor.findViewWithTag<View>(OVERLAY_TAG) != null
    }

    fun closeOverlayIfOpen(activity: Activity): Boolean {
        val decor = activity.window?.decorView ?: return false
        val existing = decor.findViewWithTag<View>(OVERLAY_TAG) ?: return false
        (existing.parent as? ViewGroup)?.removeView(existing)
        applyCockpitImmersiveFullScreen(activity, enableFullScreen = false)
        SenviaUiChrome.applyImmersiveSystemBars(activity)
        val savedOrient = forcedLandscapeSavedOrientation
        if (savedOrient != null) {
            forcedLandscapeSavedOrientation = null
            val content = decor.findViewById<FrameLayout>(android.R.id.content)
            val stack = content?.let { c -> (0 until c.childCount).mapNotNull { c.getChildAt(it) as? SenviaRootCanopyStack }.firstOrNull() }
            if (stack != null && abs(stack.virtualDeckRotationDeg) > 45f) {
                stack.setVirtualDeckRotation(0f)
            } else {
                runCatching { activity.requestedOrientation = savedOrient }
            }
        }
        return true
    }

    fun open(activity: Activity, initialTab: String = TAB_COCKPIT) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val (hostContainer, canopyStack) = resolveOverlayHost(activity) ?: return
        activity.window?.decorView?.findViewWithTag<View>(OVERLAY_TAG)?.let {
            (it.parent as? ViewGroup)?.removeView(it)
        }
        SenviaObdEngine.syncPrefs(activity)
        SenviaCockpitNavigator.startLocationTracking(activity)

        val d = activity.resources.displayMetrics.density
        val tf = SenviaPreferences.activeTypeface(activity)
        var activeTab = initialTab
        var landscapeFullMapExpanded = false
        var landscapeRightTrackSim = false

        var rootRef: CockpitAdaptiveRootLayout? = null

        fun detectLandscapeNow(): Boolean {
            if (canopyStack != null) return canopyStack.isCurrentlyLandscapeDeck()
            val r = rootRef
            if (r != null) return r.isEffectiveDeckLandscape(hostContainer.width, hostContainer.height)
            val hw = hostContainer.width
            val hh = hostContainer.height
            if (hw > 100 && hh > 100) return hw > hh
            val dm = activity.resources.displayMetrics
            return dm.widthPixels > dm.heightPixels
        }

        var isLandscapeMode = detectLandscapeNow()
        var rebuildFnRef: (() -> Unit)? = null

        val root = CockpitAdaptiveRootLayout(activity) { nowLandscape ->
            if (isLandscapeMode != nowLandscape) {
                isLandscapeMode = nowLandscape
                rebuildFnRef?.invoke()
            }
        }.apply {
            tag = OVERLAY_TAG
            isClickable = true
            isFocusable = true
            SenviaUiChrome.syncFromContext(activity)
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
        }
        rootRef = root

        fun pill(lbl: String, strokeCol: Int, selected: Boolean = false, compact: Boolean = false, onClick: () -> Unit): Button =
            Button(activity).apply {
                text = lbl
                typeface = tf
                textSize = if (compact) 9.2f else 10.0f
                isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                val ph = ((if (compact) 8 else 11) * d).roundToInt()
                val pv = ((if (compact) 4 else 6) * d).roundToInt()
                setPadding(ph, pv, ph, pv)
                background = SenviaUiChrome.roundedPanel(
                    if (selected) 0xFF15454E.toInt() else 0xFF06161B.toInt(),
                    strokeCol,
                    (if (compact) 9f else 11f) * d,
                    if (selected) 2 else 1,
                )
                setTextColor(if (selected) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = (4 * d).roundToInt()
                }
                setOnClickListener { onClick() }
            }

        fun toggleForcedFullScreenLandscape() {
            // In-window virtual stage rotation ONLY — never forces ActivityInfo.SCREEN_ORIENTATION_PORTRAIT or overrides Activity requestedOrientation!
            val currentlyLandscape = detectLandscapeNow()
            if (canopyStack != null) {
                if (currentlyLandscape && abs(canopyStack.virtualDeckRotationDeg) > 45f) {
                    canopyStack.setVirtualDeckRotation(0f)
                } else if (!currentlyLandscape) {
                    canopyStack.setVirtualDeckRotation(90f)
                }
            } else {
                val physW = hostContainer.width.takeIf { it > 100 } ?: activity.resources.displayMetrics.widthPixels
                val physH = hostContainer.height.takeIf { it > 100 } ?: activity.resources.displayMetrics.heightPixels
                if (currentlyLandscape) {
                    root.setVirtualLandscape(false)
                } else {
                    root.setVirtualLandscape(physW <= physH)
                }
            }
            root.postDelayed({
                isLandscapeMode = detectLandscapeNow()
                rebuildFnRef?.invoke()
            }, 40L)
        }

        // Top Title / Compact Widescreen HUD Bar
        val topBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val hdrTitle = TextView(activity).apply {
            typeface = tf
            textSize = 11.4f
            setTextColor(0xFF18E8F8.toInt())
            setSingleLine(true)
            text = "SENVIA COCKPIT // BIO-HUD, SPEEDO, MEDIA & MAPS"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        root.stageDeck.addView(topBar)
        root.stageDeck.addView(com.senvia.workspace.audio.SenviaTopPageDspMediaBannerView(activity))

        // Pinned 5-Tab Studio Bar (hidden in compact Full-Screen Landscape Cockpit since top HUD integrates quick tabs)
        val tabBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        root.stageDeck.addView(tabBar)

        // Dynamic Stage Container: holds Full-Screen Non-Scrolling Widescreen Deck in Landscape Cockpit/Maps, or ScrollView in Portrait/Diagnostics
        val stageHost = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val scroll = ScrollView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val bodyCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(bodyCol)
        stageHost.addView(scroll)
        root.stageDeck.addView(stageHost)

        // Live metric TextViews updated at 10 Hz without rebuilding the View tree!
        val liveValueMap = HashMap<String, TextView>()
        var liveStatusSubTv: TextView? = null

        fun refreshLiveTextValues(s: SenviaObdEngine.ObdTelemetrySnapshot) {
            val imp = SenviaObdEngine.useImperialCached
            liveStatusSubTv?.text = "${s.adapterName} • ${s.protocolName} • VIN: ${s.vin}\n${s.statusNote}"
            liveValueMap["RPM"]?.text = "${s.rpm} RPM\nPeak: ${s.peakRpm} RPM"
            liveValueMap["SPEED"]?.text = "${s.speedDisplay(imp)} ${s.speedUnit(imp)}\nPeak: ${s.peakSpeedDisplay(imp)} • ${s.estimatedGear}"
            liveValueMap["THERMAL"]?.text = "Coolant: ${s.coolantDisplay(imp)}${s.tempUnit(imp)}\nIntake: ${s.intakeDisplay(imp)}${s.tempUnit(imp)}"
            liveValueMap["THROTTLE"]?.text = "Throttle: ${String.format(Locale.US, "%.1f%%", s.throttlePct)}\nLoad: ${String.format(Locale.US, "%.1f%%", s.engineLoadPct)}"
            liveValueMap["MANIFOLD"]?.text = "${s.boostOrVacDisplay(imp)}\nBaro: ${s.baroKpa} kPa"
            liveValueMap["ECONOMY"]?.text = "${s.economyDisplay(imp)}\nMAF: ${String.format(Locale.US, "%.1f g/s", s.mafGramsPerSec)}"
            liveValueMap["TRIMS"]?.text = "STFT: ${String.format(Locale.US, "%+.1f%%", s.shortFuelTrimPct)}\nLTFT: ${String.format(Locale.US, "%+.1f%%", s.longFuelTrimPct)}"
            liveValueMap["TIMING"]?.text = "${String.format(Locale.US, "%+.1f° BTDC", s.timingAdvanceDeg)}\nVoltage: ${String.format(Locale.US, "%.2f V", s.moduleVoltage)}"
            liveValueMap["FUEL_TRIP"]?.text = "Fuel: ${String.format(Locale.US, "%.0f%%", s.fuelLevelPct)}\nTrip: ${s.tripDistanceDisplay(imp)} (${s.runtimeSec}s)"
            liveValueMap["CEL"]?.apply {
                text = if (s.milIlluminated || s.dtcs.isNotEmpty()) {
                    "⚠ MIL ON (${s.dtcs.size} DTC)\n${s.dtcs.joinToString(", ") { it.code }}"
                } else {
                    "MIL OFF (0 DTC)\nMonitors Nominal"
                }
                setTextColor(if (s.milIlluminated || s.dtcs.isNotEmpty()) 0xFFFCD34D.toInt() else 0xFF22C55E.toInt())
            }
        }

        fun rebuildTabContent() {
            isLandscapeMode = detectLandscapeNow()
            applyCockpitImmersiveFullScreen(activity, enableFullScreen = isLandscapeMode)

            val padH = ((if (isLandscapeMode) 6 else 12) * d).roundToInt()
            val padTop = ((if (isLandscapeMode) 5 else 22) * d).roundToInt()
            val padBot = ((if (isLandscapeMode) 5 else 10) * d).roundToInt()
            root.stageDeck.setPadding(padH, padTop, padH, padBot)

            topBar.removeAllViews()
            tabBar.removeAllViews()
            bodyCol.removeAllViews()
            // Remove any direct full-screen children from stageHost while keeping `scroll`
            for (cIdx in stageHost.childCount - 1 downTo 0) {
                val ch = stageHost.getChildAt(cIdx)
                if (ch !== scroll) stageHost.removeViewAt(cIdx)
            }
            liveValueMap.clear()
            liveStatusSubTv = null

            val snap = SenviaObdEngine.snapshot
            val imp = SenviaObdEngine.useImperialUnits(activity)
            val isAnalog = SenviaObdEngine.speedometerMode(activity) == SenviaObdEngine.SPEEDO_MODE_ANALOG
            val dtcBadge = if (snap.dtcs.isNotEmpty()) " (${snap.dtcs.size})" else ""
            val logBadge = if (snap.loggingActive) " ●" else ""

            val tabSpecs = listOf(
                TAB_COCKPIT to "Cockpit",
                TAB_TRACK_SIM to "3D Track",
                TAB_MAPS to "Maps",
                TAB_DTC to "CEL$dtcBadge",
                TAB_BLUETOOTH to "BT / Sim",
                TAB_LOGS to "Logs$logBadge",
            )

            if (isLandscapeMode) {
                // Sleek single-line Full-Screen Landscape Header Strip (maximizes vertical cockpit & map canvas!)
                topBar.setPadding(0, 0, 0, (4 * d).roundToInt())
                val hudScroll = HorizontalScrollView(activity).apply {
                    isHorizontalScrollBarEnabled = false
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val hudRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                for ((tKey, tTitle) in tabSpecs) {
                    hudRow.addView(pill(tTitle, if (activeTab == tKey) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, selected = activeTab == tKey, compact = true) {
                        activeTab = tKey
                        rebuildTabContent()
                    })
                }
                if (activeTab == TAB_COCKPIT) {
                    hudRow.addView(pill(if (landscapeRightTrackSim) "🗺 Split Map" else "🏎 Split Track", 0xFF38F8FF.toInt(), selected = landscapeRightTrackSim, compact = true) {
                        landscapeRightTrackSim = !landscapeRightTrackSim
                        rebuildTabContent()
                    })
                }
                hudRow.addView(pill(if (isAnalog) "◉ Analog" else "▣ Digital", 0xFF00F0FF.toInt(), selected = true, compact = true) {
                    SenviaObdEngine.toggleSpeedometerMode(activity)
                    rebuildTabContent()
                })
                hudRow.addView(pill(if (SenviaObdEngine.isTelemetryLive()) "■ Stop" else "▶ Sim", if (SenviaObdEngine.isTelemetryLive()) Color.parseColor("#EF4444") else SenviaUiChrome.ACCENT_GOLD, compact = true) {
                    if (SenviaObdEngine.isTelemetryLive()) {
                        SenviaObdEngine.disconnect()
                    } else {
                        SenviaObdEngine.startBenchSimulator(activity, injectSampleCelFaults = false)
                    }
                    rebuildTabContent()
                })
                hudRow.addView(pill(if (imp) "MPH" else "KM/H", SenviaUiChrome.BORDER_TEAL, compact = true) {
                    SenviaObdEngine.setUseImperialUnits(activity, !imp)
                    rebuildTabContent()
                })
                val curPreset = SenviaObdEngine.secondaryStatsPreset(activity)
                val presetShort = when (curPreset) {
                    SenviaObdEngine.STATS_PERFORMANCE -> "HUD: Perf"
                    SenviaObdEngine.STATS_MINIMAL -> "HUD: Min"
                    else -> "HUD: Therm"
                }
                hudRow.addView(pill("✈ Flight Sim", Color.parseColor("#38BDF8"), compact = true) {
                    closeOverlayIfOpen(activity)
                    SenviaSimulatorsStudioOverlay.open(activity, SenviaSimulatorsStudioOverlay.TAB_FLIGHT)
                })
                hudRow.addView(pill(presetShort, SenviaUiChrome.PRIMARY_CYAN, compact = true) {
                    val nxt = when (curPreset) {
                        SenviaObdEngine.STATS_THERMAL_ELEC -> SenviaObdEngine.STATS_PERFORMANCE
                        SenviaObdEngine.STATS_PERFORMANCE -> SenviaObdEngine.STATS_MINIMAL
                        else -> SenviaObdEngine.STATS_THERMAL_ELEC
                    }
                    SenviaObdEngine.setSecondaryStatsPreset(activity, nxt)
                    rebuildTabContent()
                })
                hudScroll.addView(hudRow)
                topBar.addView(hudScroll)
                topBar.addView(pill("⊡ Portrait", SenviaUiChrome.PRIMARY_CYAN, compact = true) {
                    toggleForcedFullScreenLandscape()
                })
                topBar.addView(pill("✕", Color.parseColor("#EF4444"), compact = true) {
                    SenviaObdEngine.stopBleScan(activity)
                    closeOverlayIfOpen(activity)
                })
                tabBar.visibility = View.GONE
            } else {
                topBar.setPadding(0, 0, 0, (6 * d).roundToInt())
                topBar.addView(hdrTitle)
                topBar.addView(pill("⛶ Full Landscape", SenviaUiChrome.ACCENT_GOLD) {
                    toggleForcedFullScreenLandscape()
                })
                topBar.addView(pill("✕ Close", SenviaUiChrome.BORDER_TEAL) {
                    SenviaObdEngine.stopBleScan(activity)
                    closeOverlayIfOpen(activity)
                })
                tabBar.visibility = View.VISIBLE
                tabBar.setPadding(0, 0, 0, (7 * d).roundToInt())
                for ((tKey, tTitle) in tabSpecs) {
                    val sel = activeTab == tKey
                    tabBar.addView(Button(activity).apply {
                        text = tTitle
                        typeface = tf
                        textSize = 9.8f
                        isAllCaps = false
                        minHeight = 0; minimumHeight = 0
                        setPadding(4, (8 * d).roundToInt(), 4, (8 * d).roundToInt())
                        background = SenviaUiChrome.roundedPanel(
                            if (sel) 0xFF1A4D55.toInt() else 0xFF0A1B1F.toInt(),
                            if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                            12f * d,
                            if (sel) 2 else 1,
                        )
                        setTextColor(if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
                        }
                        setOnClickListener {
                            activeTab = tKey
                            rebuildTabContent()
                        }
                    })
                }
            }

            // Determine whether stageHost uses Full-Screen Non-Scrolling Deck vs ScrollView
            val useFullScreenStage = (activeTab == TAB_MAPS) || (activeTab == TAB_TRACK_SIM) || (isLandscapeMode && activeTab == TAB_COCKPIT)
            scroll.visibility = if (useFullScreenStage) View.GONE else View.VISIBLE

            when (activeTab) {
                TAB_TRACK_SIM -> {
                    val trackCol = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    }
                    val trackPanel = GroveTrackLoopCarSimPanel(
                        context = activity,
                        tf = tf,
                        fillHeight = true,
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                            bottomMargin = (5 * d).roundToInt()
                        }
                    }
                    trackCol.addView(trackPanel)
                    trackCol.addView(CockpitSquareMediaBarView(activity, activity, compactLandscape = isLandscapeMode))
                    stageHost.addView(trackCol)
                }

                TAB_MAPS -> {
                    // Full-Bleed Integrated Cockpit Navigation Map + Docked 4-Square Media Player Strip
                    val mapCol = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    }
                    val fullMap = SenviaCockpitMapView(
                        context = activity,
                        hostActivity = activity,
                        onToggleFullScreenMap = {
                            activeTab = TAB_COCKPIT
                            rebuildTabContent()
                        },
                        isFullScreenExpanded = true,
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                            bottomMargin = (5 * d).roundToInt()
                        }
                    }
                    mapCol.addView(fullMap)
                    mapCol.addView(CockpitSquareMediaBarView(activity, activity, compactLandscape = isLandscapeMode))
                    stageHost.addView(mapCol)
                }

                TAB_COCKPIT -> {
                    if (isLandscapeMode) {
                        // === 100% FULL-SCREEN LANDSCAPE DUAL-DECK AUTOMOTIVE COCKPIT ===
                        val wideDeck = LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        }
                        if (!landscapeFullMapExpanded) {
                            val leftPane = LinearLayout(activity).apply {
                                orientation = LinearLayout.VERTICAL
                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.08f).apply {
                                    rightMargin = (6 * d).roundToInt()
                                }
                            }
                            val bioCluster = BioCyberneticCockpitClusterView(
                                context = activity,
                                compactLandscape = true,
                                onRequestBluetoothOrSim = {
                                    if (!SenviaObdEngine.isTelemetryLive()) {
                                        SenviaObdEngine.startBenchSimulator(activity, injectSampleCelFaults = false)
                                        rebuildTabContent()
                                    } else {
                                        activeTab = TAB_BLUETOOTH
                                        rebuildTabContent()
                                    }
                                },
                                onRequestFocusMap = {
                                    landscapeFullMapExpanded = true
                                    rebuildTabContent()
                                },
                                onRequestDtcScan = {
                                    activeTab = TAB_DTC
                                    rebuildTabContent()
                                },
                            ).apply {
                                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                                    bottomMargin = (5 * d).roundToInt()
                                }
                            }
                            leftPane.addView(bioCluster)
                            leftPane.addView(CockpitSquareMediaBarView(activity, activity, compactLandscape = true))
                            wideDeck.addView(leftPane)
                        }

                        if (landscapeRightTrackSim) {
                            val rightTrack = GroveTrackLoopCarSimPanel(
                                context = activity,
                                tf = tf,
                                fillHeight = true,
                            ).apply {
                                layoutParams = LinearLayout.LayoutParams(
                                    0,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    if (landscapeFullMapExpanded) 1.0f else 0.92f,
                                )
                            }
                            wideDeck.addView(rightTrack)
                        } else {
                            val rightMap = SenviaCockpitMapView(
                                context = activity,
                                hostActivity = activity,
                                onToggleFullScreenMap = {
                                    landscapeFullMapExpanded = !landscapeFullMapExpanded
                                    rebuildTabContent()
                                },
                                isFullScreenExpanded = landscapeFullMapExpanded,
                            ).apply {
                                layoutParams = LinearLayout.LayoutParams(
                                    0,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    if (landscapeFullMapExpanded) 1.0f else 0.92f,
                                )
                            }
                            wideDeck.addView(rightMap)
                        }
                        stageHost.addView(wideDeck)
                        return
                    }

                    // === PORTRAIT BIO-CYBERNETIC COCKPIT STACK ===
                    // 1. Bio-Cybernetic Spiral + 3 Cabin Silhouettes + Analog/Digital Speedometer Cluster
                    val bioHero = BioCyberneticCockpitClusterView(
                        context = activity,
                        compactLandscape = false,
                        onRequestBluetoothOrSim = {
                            if (!SenviaObdEngine.isTelemetryLive()) {
                                SenviaObdEngine.startBenchSimulator(activity, injectSampleCelFaults = false)
                                rebuildTabContent()
                            } else {
                                activeTab = TAB_BLUETOOTH
                                rebuildTabContent()
                            }
                        },
                        onRequestFocusMap = {
                            activeTab = TAB_MAPS
                            rebuildTabContent()
                        },
                        onRequestDtcScan = {
                            activeTab = TAB_DTC
                            rebuildTabContent()
                        },
                        onTapDashSwitchToLandscape = {
                            toggleForcedFullScreenLandscape()
                        },
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = (7 * d).roundToInt()
                        }
                    }
                    bodyCol.addView(bioHero)

                    // 2. 4 Rounded-Square Neon-Cyan Media Player Buttons ([ ⏮ ] [ ▶/❚❚ ] [ ⏭ ] [ + ])
                    val mediaDeck = CockpitSquareMediaBarView(activity, activity, compactLandscape = false).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = (8 * d).roundToInt()
                        }
                    }
                    bodyCol.addView(mediaDeck)

                    // 3. Quick Action Strip (Analog/Digital Speedo • Start Sim / BT • Units • CSV Log • Home Pin)
                    val qScroll = HorizontalScrollView(activity).apply {
                        isHorizontalScrollBarEnabled = false
                        setPadding(0, 0, 0, (8 * d).roundToInt())
                    }
                    val qRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    qRow.addView(pill(if (isAnalog) "Speedo: ◉ Analog" else "Speedo: ▣ Digital", 0xFF00F0FF.toInt(), selected = true) {
                        SenviaObdEngine.toggleSpeedometerMode(activity)
                        rebuildTabContent()
                    })
                    if (!SenviaObdEngine.isTelemetryLive()) {
                        qRow.addView(pill("▶ Start Bench Sim", SenviaUiChrome.ACCENT_GOLD, selected = true) {
                            SenviaObdEngine.startBenchSimulator(activity, injectSampleCelFaults = false)
                            rebuildTabContent()
                        })
                        qRow.addView(pill("Pair Bluetooth OBD", SenviaUiChrome.PRIMARY_CYAN) {
                            activeTab = TAB_BLUETOOTH
                            rebuildTabContent()
                        })
                    } else {
                        qRow.addView(pill("■ Disconnect", Color.parseColor("#EF4444")) {
                            SenviaObdEngine.disconnect()
                            rebuildTabContent()
                        })
                    }
                    qRow.addView(pill(if (imp) "Units: MPH / °F" else "Units: KM/H / °C", SenviaUiChrome.BORDER_TEAL) {
                        SenviaObdEngine.setUseImperialUnits(activity, !imp)
                        rebuildTabContent()
                    })
                    qRow.addView(pill(if (snap.loggingActive) "■ Stop CSV Log" else "● Record CSV Log", if (snap.loggingActive) Color.parseColor("#EF4444") else SenviaUiChrome.PRIMARY_CYAN, selected = snap.loggingActive) {
                        if (SenviaObdEngine.snapshot.loggingActive) {
                            val saved = SenviaObdEngine.stopCsvTripLog()
                            Toast.makeText(activity, "Saved ${saved?.name ?: "trip log"}", Toast.LENGTH_SHORT).show()
                        } else {
                            val f = SenviaObdEngine.startCsvTripLog(activity)
                            Toast.makeText(activity, "Logging to ${f?.name ?: "CSV"}", Toast.LENGTH_SHORT).show()
                        }
                        rebuildTabContent()
                    })
                    val curMode = SenviaObdEngine.displayMode(activity)
                    val modeLbl = when (curMode) {
                        SenviaObdEngine.DISPLAY_MODE_ALWAYS_PINNED -> "Home: Always Pinned"
                        SenviaObdEngine.DISPLAY_MODE_HIDDEN -> "Home: Cockpit Only"
                        else -> "Home: Auto on Connect"
                    }
                    qRow.addView(pill(modeLbl, SenviaUiChrome.ACCENT_GOLD, selected = curMode != SenviaObdEngine.DISPLAY_MODE_HIDDEN) {
                        val nextMode = when (curMode) {
                            SenviaObdEngine.DISPLAY_MODE_AUTO_ON_CONNECT -> SenviaObdEngine.DISPLAY_MODE_ALWAYS_PINNED
                            SenviaObdEngine.DISPLAY_MODE_ALWAYS_PINNED -> SenviaObdEngine.DISPLAY_MODE_HIDDEN
                            else -> SenviaObdEngine.DISPLAY_MODE_AUTO_ON_CONNECT
                        }
                        SenviaObdEngine.setDisplayMode(activity, nextMode)
                        rebuildTabContent()
                    })
                    qScroll.addView(qRow)
                    bodyCol.addView(qScroll)

                    // 4. Integrated Interactive Cockpit Navigation Map Card
                    val inlineMap = SenviaCockpitMapView(
                        context = activity,
                        hostActivity = activity,
                        onToggleFullScreenMap = {
                            activeTab = TAB_MAPS
                            rebuildTabContent()
                        },
                        isFullScreenExpanded = false,
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            (228 * d).roundToInt(),
                        ).apply {
                            bottomMargin = (8 * d).roundToInt()
                        }
                    }
                    bodyCol.addView(inlineMap)

                    // 5. Classic Twin-Arc Secondary Cluster + Live Rolling RPM & Speed Sparkline Graph
                    bodyCol.addView(ObdSparklineGraphView(activity).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = (8 * d).roundToInt()
                        }
                    })

                    val subTv = TextView(activity).apply {
                        typeface = tf
                        textSize = 10.2f
                        setTextColor(SenviaUiChrome.MUTED_SLATE)
                        setPadding((4 * d).roundToInt(), 0, (4 * d).roundToInt(), (8 * d).roundToInt())
                    }
                    liveStatusSubTv = subTv
                    bodyCol.addView(subTv)

                    // 2-Column 10-Metric Precision Telemetry Cards
                    val metricPairs = listOf(
                        Triple("ENGINE SPEED", "RPM", SenviaUiChrome.PRIMARY_CYAN),
                        Triple("VEHICLE SPEED", "SPEED", SenviaUiChrome.ACCENT_GOLD),
                        Triple("TEMPERATURES", "THERMAL", SenviaUiChrome.PRIMARY_CYAN),
                        Triple("THROTTLE & LOAD", "THROTTLE", SenviaUiChrome.BORDER_TEAL),
                        Triple("MANIFOLD / BOOST", "MANIFOLD", SenviaUiChrome.PRIMARY_CYAN),
                        Triple("FUEL ECONOMY & MAF", "ECONOMY", SenviaUiChrome.ACCENT_GOLD),
                        Triple("FUEL TRIMS (B1)", "TRIMS", SenviaUiChrome.BORDER_TEAL),
                        Triple("IGNITION & VOLTS", "TIMING", SenviaUiChrome.PRIMARY_CYAN),
                        Triple("TANK & ODOMETER", "FUEL_TRIP", SenviaUiChrome.BORDER_TEAL),
                        Triple("CHECK ENGINE (MIL)", "CEL", SenviaUiChrome.ACCENT_GOLD),
                    )
                    var idx = 0
                    while (idx < metricPairs.size) {
                        val row = LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = (7 * d).roundToInt()
                            }
                        }
                        for (colOffset in 0..1) {
                            if (idx + colOffset >= metricPairs.size) break
                            val (mTitle, mKey, mCol) = metricPairs[idx + colOffset]
                            val mCard = LinearLayout(activity).apply {
                                orientation = LinearLayout.VERTICAL
                                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, mCol, 13f * d, 1)
                                setPadding((11 * d).roundToInt(), (9 * d).roundToInt(), (11 * d).roundToInt(), (9 * d).roundToInt())
                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                    if (colOffset == 0) rightMargin = (4 * d).roundToInt() else leftMargin = (4 * d).roundToInt()
                                }
                                if (mKey == "CEL") {
                                    setOnClickListener {
                                        activeTab = TAB_DTC
                                        rebuildTabContent()
                                    }
                                }
                            }
                            mCard.addView(TextView(activity).apply {
                                typeface = tf
                                textSize = 9.2f
                                setTextColor(SenviaUiChrome.MUTED_SLATE)
                                text = mTitle
                            })
                            val valTv = TextView(activity).apply {
                                typeface = tf
                                textSize = 11.6f
                                setTextColor(SenviaUiChrome.TEXT_ICE)
                                setPadding(0, (3 * d).roundToInt(), 0, 0)
                            }
                            liveValueMap[mKey] = valTv
                            mCard.addView(valTv)
                            row.addView(mCard)
                        }
                        bodyCol.addView(row)
                        idx += 2
                    }
                    refreshLiveTextValues(snap)
                }

                TAB_DTC -> {
                    // Check Engine Light (MIL) Banner + Mode 03/07/0A Scan + Safety-Gated Mode 04 Clear
                    val milOn = snap.milIlluminated || snap.dtcs.isNotEmpty()
                    val milCard = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = SenviaUiChrome.roundedPanel(
                            if (milOn) 0xEE2B1606.toInt() else 0xEE072118.toInt(),
                            if (milOn) Color.parseColor("#F59E0B") else Color.parseColor("#22C55E"),
                            15f * d,
                            2,
                        )
                        setPadding((14 * d).roundToInt(), (12 * d).roundToInt(), (14 * d).roundToInt(), (12 * d).roundToInt())
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = (10 * d).roundToInt()
                        }
                    }
                    milCard.addView(TextView(activity).apply {
                        typeface = tf
                        textSize = 13.0f
                        setTextColor(if (milOn) Color.parseColor("#FCD34D") else Color.parseColor("#4ADE80"))
                        text = if (milOn) {
                            "⚠ CHECK ENGINE LIGHT (MIL) ACTIVE • ${snap.dtcs.size} TROUBLE CODE(S)"
                        } else {
                            "✓ CHECK ENGINE LIGHT OFF • ZERO ACTIVE TROUBLE CODES"
                        }
                    })
                    milCard.addView(TextView(activity).apply {
                        typeface = tf
                        textSize = 10.4f
                        setTextColor(SenviaUiChrome.TEXT_ICE)
                        setPadding(0, (4 * d).roundToInt(), 0, (8 * d).roundToInt())
                        text = "VIN: ${snap.vin} • Protocol: ${snap.protocolName} • Adapter: ${snap.adapterName}"
                    })

                    val dtcBtnScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
                    val dtcBtns = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    dtcBtns.addView(pill("Scan ECU DTCs (03/07/0A)", SenviaUiChrome.PRIMARY_CYAN, selected = true) {
                        Toast.makeText(activity, "Scanning Stored, Pending & Permanent DTCs…", Toast.LENGTH_SHORT).show()
                        SenviaObdEngine.requestDtcScanAsync { found ->
                            SenviaSafeUi.runOnUiIfAlive(activity, "SenviaObdDashboardOverlay#dtcScan") {
                                Toast.makeText(activity, "Scan complete: ${found.size} code(s)", Toast.LENGTH_SHORT).show()
                                rebuildTabContent()
                            }
                        }
                    })
                    dtcBtns.addView(pill("Clear CEL (Mode 04)", Color.parseColor("#EF4444")) {
                        SenviaSafeUi.showDialogSafely(activity) { b ->
                            b.setTitle("Clear Check Engine Light (SAE Mode 04)?")
                                .setMessage("Sending Mode 04 erases Stored & Pending DTCs, Freeze-Frame data, and resets Emissions Readiness Monitors to INCOMPLETE.\n\nBest practice: perform with Ignition ON and Engine OFF after recording or exporting your diagnostic report.")
                                .setPositiveButton("Export Report & Clear") { _, _ ->
                                    SenviaObdEngine.exportDiagnosticReportJson(activity)
                                    SenviaObdEngine.requestClearDtcsMode04Async { resp ->
                                        SenviaSafeUi.runOnUiIfAlive(activity, "SenviaObdDashboardOverlay#clearCel") {
                                            Toast.makeText(activity, "ECU Response: $resp", Toast.LENGTH_LONG).show()
                                            rebuildTabContent()
                                        }
                                    }
                                }
                                .setNegativeButton("Cancel", null)
                        }
                    })
                    dtcBtns.addView(pill("Demo CEL Faults", SenviaUiChrome.ACCENT_GOLD) {
                        val nextState = snap.dtcs.isEmpty()
                        SenviaObdEngine.setSimulatorFaults(nextState)
                        rebuildTabContent()
                    })
                    dtcBtns.addView(pill("Export JSON Report", SenviaUiChrome.BORDER_TEAL) {
                        val f = SenviaObdEngine.exportDiagnosticReportJson(activity)
                        Toast.makeText(activity, if (f != null) "Saved ${f.name} in Senvia/Logs/OBD" else "Export failed", Toast.LENGTH_LONG).show()
                    })
                    dtcBtnScroll.addView(dtcBtns)
                    milCard.addView(dtcBtnScroll)
                    bodyCol.addView(milCard)

                    // DTC Cards
                    if (snap.dtcs.isNotEmpty()) {
                        for (dtc in snap.dtcs) {
                            val sevCol = when (dtc.severity) {
                                ObdDtcCatalog.SEV_CRITICAL -> Color.parseColor("#EF4444")
                                ObdDtcCatalog.SEV_MODERATE -> Color.parseColor("#F59E0B")
                                else -> SenviaUiChrome.PRIMARY_CYAN
                            }
                            val dCard = LinearLayout(activity).apply {
                                orientation = LinearLayout.VERTICAL
                                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, sevCol, 14f * d, 2)
                                setPadding((14 * d).roundToInt(), (11 * d).roundToInt(), (14 * d).roundToInt(), (11 * d).roundToInt())
                                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                    bottomMargin = (9 * d).roundToInt()
                                }
                            }
                            dCard.addView(TextView(activity).apply {
                                typeface = tf
                                textSize = 13.0f
                                setTextColor(sevCol)
                                text = "${dtc.code} — ${dtc.title}\n[${dtc.severity} • ${dtc.subsystem} • ${dtc.statusKind}]"
                            })
                            dCard.addView(TextView(activity).apply {
                                typeface = tf
                                textSize = 11.0f
                                setTextColor(SenviaUiChrome.TEXT_ICE)
                                setPadding(0, (6 * d).roundToInt(), 0, (6 * d).roundToInt())
                                text = "Likely Causes: ${dtc.likelyCauses}\n\nDiagnostic Check: ${dtc.recommendedCheck}"
                            })
                            val dRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                            dRow.addView(pill("Copy DTC Brief", SenviaUiChrome.BORDER_TEAL) {
                                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText(dtc.code, "${dtc.code}: ${dtc.title}\nCauses: ${dtc.likelyCauses}\nCheck: ${dtc.recommendedCheck}"))
                                Toast.makeText(activity, "Copied ${dtc.code}", Toast.LENGTH_SHORT).show()
                            })
                            dRow.addView(pill("Ask Sentia AI", SenviaUiChrome.ACCENT_GOLD) {
                                closeOverlayIfOpen(activity)
                                SenviaNavigation.switchToTab(activity, SenviaWebUiActivity::class.java)
                            })
                            dCard.addView(dRow)
                            bodyCol.addView(dCard)
                        }
                    }

                    // Manual DTC Code Lookup Box (look up ANY P/C/B/U code offline anytime!)
                    val lookupCard = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = SenviaUiChrome.roundedPanel(0xDD07181D.toInt(), SenviaUiChrome.BORDER_TEAL, 14f * d, 1)
                        setPadding((12 * d).roundToInt(), (10 * d).roundToInt(), (12 * d).roundToInt(), (10 * d).roundToInt())
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = (10 * d).roundToInt()
                        }
                    }
                    lookupCard.addView(TextView(activity).apply {
                        typeface = tf; textSize = 10.6f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                        text = "OFFLINE SAE J2012 DTC ENCYCLOPEDIA LOOKUP (Pxxxx / Cxxxx / Bxxxx / Uxxxx)"
                    })
                    val lookupRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, (6 * d).roundToInt(), 0, (4 * d).roundToInt())
                    }
                    val codeInput = EditText(activity).apply {
                        hint = "Enter code e.g. P0300, P0171, P0420, U0100…"
                        setTextColor(SenviaUiChrome.TEXT_ICE)
                        setHintTextColor(SenviaUiChrome.MUTED_SLATE)
                        typeface = tf; textSize = 12f; setSingleLine(true)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val lookupResultTv = TextView(activity).apply {
                        typeface = tf; textSize = 10.8f; setTextColor(SenviaUiChrome.TEXT_ICE)
                        setPadding(0, (4 * d).roundToInt(), 0, 0)
                    }
                    lookupRow.addView(codeInput)
                    lookupRow.addView(pill("Decode", SenviaUiChrome.ACCENT_GOLD) {
                        val q = codeInput.text?.toString().orEmpty().trim()
                        if (q.isNotEmpty()) {
                            val info = ObdDtcCatalog.lookupDtc(q)
                            lookupResultTv.text = "${info.code} [${info.severity} • ${info.subsystem}]\n${info.title}\nCauses: ${info.likelyCauses}\nCheck: ${info.recommendedCheck}"
                        }
                    })
                    lookupCard.addView(lookupRow)
                    lookupCard.addView(lookupResultTv)
                    bodyCol.addView(lookupCard)

                    // Emissions Readiness Monitors Card
                    if (snap.readinessMonitors.isNotEmpty()) {
                        val monCard = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 14f * d, 1)
                            setPadding((12 * d).roundToInt(), (10 * d).roundToInt(), (12 * d).roundToInt(), (10 * d).roundToInt())
                        }
                        monCard.addView(TextView(activity).apply {
                            typeface = tf; textSize = 10.6f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                            text = "IM / EMISSIONS READINESS MONITORS (PID 0101)"
                        })
                        for ((mName, mState) in snap.readinessMonitors) {
                            monCard.addView(TextView(activity).apply {
                                typeface = tf; textSize = 11.0f
                                setTextColor(
                                    when (mState) {
                                        "READY" -> Color.parseColor("#4ADE80")
                                        "INCOMPLETE" -> Color.parseColor("#FCD34D")
                                        else -> SenviaUiChrome.MUTED_SLATE
                                    }
                                )
                                setPadding(0, (3 * d).roundToInt(), 0, 0)
                                text = "• ${mName.padEnd(16, ' ')}  [$mState]"
                            })
                        }
                        bodyCol.addView(monCard)
                    }
                }

                TAB_BLUETOOTH -> {
                    // Bluetooth Permissions + Classic SPP & BLE Dongle Discovery + Bench Simulator + Wi-Fi ELM327
                    val btHdrCard = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.PRIMARY_CYAN, 14f * d, 1)
                        setPadding((13 * d).roundToInt(), (11 * d).roundToInt(), (13 * d).roundToInt(), (11 * d).roundToInt())
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = (10 * d).roundToInt()
                        }
                    }
                    btHdrCard.addView(TextView(activity).apply {
                        typeface = tf; textSize = 11.6f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                        text = "BLUETOOTH OBD-II DONGLE & BENCH SIMULATOR"
                    })
                    btHdrCard.addView(TextView(activity).apply {
                        typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.MUTED_SLATE)
                        setPadding(0, (3 * d).roundToInt(), 0, (8 * d).roundToInt())
                        text = "Supports Bluetooth Classic SPP (ELM327 v1.5/v2.1, OBDLink LX/MX+, BAFX, Veepeak) and BLE GATT UART (OBDLink CX, Vgate iCar BLE, Veepeak BLE), plus Wi-Fi TCP adapters."
                    })

                    val btBtnScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
                    val btBtns = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    if (!SenviaObdEngine.hasBluetoothConnectPermission(activity) || !SenviaObdEngine.hasBluetoothScanPermission(activity)) {
                        btBtns.addView(pill("Grant Bluetooth Permission", SenviaUiChrome.ACCENT_GOLD, selected = true) {
                            activity.requestPermissions(SenviaObdEngine.requiredBluetoothPermissions(), REQ_BT_PERMS)
                        })
                    }
                    btBtns.addView(pill("Refresh Paired + Scan BLE", SenviaUiChrome.PRIMARY_CYAN) {
                        if (!SenviaObdEngine.hasBluetoothConnectPermission(activity) || !SenviaObdEngine.hasBluetoothScanPermission(activity)) {
                            activity.requestPermissions(SenviaObdEngine.requiredBluetoothPermissions(), REQ_BT_PERMS)
                        } else {
                            Toast.makeText(activity, "Scanning BLE OBD-II dongles for 6s…", Toast.LENGTH_SHORT).show()
                            SenviaObdEngine.startBleScan(activity) {
                                SenviaSafeUi.runOnUiIfAlive(activity, "SenviaObdDashboardOverlay#bleScanUpdate") {
                                    if (activeTab == TAB_BLUETOOTH) rebuildTabContent()
                                }
                            }
                            rebuildTabContent()
                        }
                    })
                    btBtns.addView(pill("▶ Bench Simulator", SenviaUiChrome.ACCENT_GOLD) {
                        SenviaObdEngine.startBenchSimulator(activity, injectSampleCelFaults = false)
                        activeTab = TAB_COCKPIT
                        rebuildTabContent()
                    })
                    btBtns.addView(pill("▶ Sim + CEL Faults", Color.parseColor("#F59E0B")) {
                        SenviaObdEngine.startBenchSimulator(activity, injectSampleCelFaults = true)
                        activeTab = TAB_COCKPIT
                        rebuildTabContent()
                    })
                    btBtnScroll.addView(btBtns)
                    btHdrCard.addView(btBtnScroll)
                    bodyCol.addView(btHdrCard)

                    val dongles = SenviaObdEngine.listPairedAndDiscoveredDongles(activity)
                    if (dongles.isEmpty()) {
                        bodyCol.addView(TextView(activity).apply {
                            typeface = tf; textSize = 10.8f; setTextColor(SenviaUiChrome.MUTED_SLATE)
                            setPadding((6 * d).roundToInt(), (4 * d).roundToInt(), (6 * d).roundToInt(), (10 * d).roundToInt())
                            text = "No paired Bluetooth OBD-II dongles listed yet. Pair your ELM327 dongle in Android Bluetooth settings (PIN 1234 or 0000) or tap [Refresh Paired + Scan BLE]."
                        })
                    } else {
                        for (dg in dongles) {
                            val dRow = LinearLayout(activity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 13f * d, 1)
                                setPadding((12 * d).roundToInt(), (9 * d).roundToInt(), (12 * d).roundToInt(), (9 * d).roundToInt())
                                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                    bottomMargin = (7 * d).roundToInt()
                                }
                            }
                            val kindTag = if (dg.isBle) "BLE" else "Bonded Classic/Dual"
                            val rssiTag = if (dg.rssi != 0) " • ${dg.rssi} dBm" else ""
                            dRow.addView(TextView(activity).apply {
                                typeface = tf; textSize = 11.2f; setTextColor(SenviaUiChrome.TEXT_ICE)
                                text = "${dg.name}\n${dg.address} • $kindTag$rssiTag"
                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            })
                            if (!dg.isBle) {
                                dRow.addView(pill("RFCOMM", SenviaUiChrome.ACCENT_GOLD) {
                                    SenviaObdEngine.connectBluetoothDongle(activity, dg.address, dg.name, useBleGatt = false)
                                    activeTab = TAB_COCKPIT
                                    rebuildTabContent()
                                })
                            }
                            dRow.addView(pill("BLE", SenviaUiChrome.PRIMARY_CYAN) {
                                SenviaObdEngine.connectBluetoothDongle(activity, dg.address, dg.name, useBleGatt = true)
                                activeTab = TAB_COCKPIT
                                rebuildTabContent()
                            })
                            bodyCol.addView(dRow)
                        }
                    }

                    // Wi-Fi TCP ELM327 Adapter Connect Card
                    val wifiCard = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = SenviaUiChrome.roundedPanel(0xDD07181D.toInt(), SenviaUiChrome.BORDER_TEAL, 13f * d, 1)
                        setPadding((12 * d).roundToInt(), (9 * d).roundToInt(), (12 * d).roundToInt(), (9 * d).roundToInt())
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = (10 * d).roundToInt()
                        }
                    }
                    wifiCard.addView(TextView(activity).apply {
                        typeface = tf; textSize = 10.4f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                        text = "WI-FI TCP ELM327 ADAPTER (OPTIONAL)"
                    })
                    val wifiRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    }
                    val wifiInput = EditText(activity).apply {
                        setText(SenviaObdEngine.lastWifiEndpoint(activity))
                        setTextColor(SenviaUiChrome.TEXT_ICE); typeface = tf; textSize = 11.5f; setSingleLine(true)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    wifiRow.addView(wifiInput)
                    wifiRow.addView(pill("Connect TCP", SenviaUiChrome.PRIMARY_CYAN) {
                        SenviaObdEngine.connectWifiElm327(activity, wifiInput.text?.toString().orEmpty())
                        activeTab = TAB_COCKPIT
                        rebuildTabContent()
                    })
                    wifiCard.addView(wifiRow)
                    bodyCol.addView(wifiCard)

                    // Raw ELM327 AT / PID Interactive Console
                    val termCard = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 13f * d, 1)
                        setPadding((12 * d).roundToInt(), (9 * d).roundToInt(), (12 * d).roundToInt(), (9 * d).roundToInt())
                    }
                    termCard.addView(TextView(activity).apply {
                        typeface = tf; textSize = 10.4f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                        text = "RAW ELM327 AT / OBD HEX CONSOLE"
                    })
                    val consoleOutTv = TextView(activity).apply {
                        typeface = Typeface.MONOSPACE; textSize = 10.0f; setTextColor(SenviaUiChrome.TEXT_ICE)
                        setPadding(0, (5 * d).roundToInt(), 0, (6 * d).roundToInt())
                        setTextIsSelectable(true)
                        text = SenviaObdEngine.recentConsoleLines().takeLast(16).joinToString("\n").ifEmpty { "Ready for ATZ / ATRV / ATDP / 010C / 03 / 0902…" }
                    }
                    val cmdRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    val cmdEt = EditText(activity).apply {
                        hint = "ATRV, ATDP, 010C, 03, 0902…"
                        setTextColor(SenviaUiChrome.TEXT_ICE); setHintTextColor(SenviaUiChrome.MUTED_SLATE)
                        typeface = Typeface.MONOSPACE; textSize = 11.5f; setSingleLine(true)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    cmdRow.addView(cmdEt)
                    cmdRow.addView(pill("Send", SenviaUiChrome.ACCENT_GOLD) {
                        val c = cmdEt.text?.toString().orEmpty().trim()
                        if (c.isNotEmpty()) {
                            SenviaObdEngine.sendManualCommandAsync(c) {
                                SenviaSafeUi.runOnUiIfAlive(activity, "SenviaObdDashboardOverlay#elmConsole") {
                                    consoleOutTv.text = SenviaObdEngine.recentConsoleLines().takeLast(18).joinToString("\n")
                                }
                            }
                        }
                    })
                    termCard.addView(cmdRow)
                    termCard.addView(consoleOutTv)
                    bodyCol.addView(termCard)
                }

                TAB_LOGS -> {
                    // CSV Trip Logger & Diagnostic Reports Manager
                    val logDir = SenviaObdEngine.resolveObdLogDirectory(activity)
                    val logCtrlCard = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.ACCENT_GOLD, 14f * d, 1)
                        setPadding((14 * d).roundToInt(), (11 * d).roundToInt(), (14 * d).roundToInt(), (11 * d).roundToInt())
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = (10 * d).roundToInt()
                        }
                    }
                    logCtrlCard.addView(TextView(activity).apply {
                        typeface = tf; textSize = 12.0f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                        text = if (snap.loggingActive) {
                            "● RECORDING CSV TRIP LOG: ${snap.activeLogFileName} (${snap.loggedRows} rows)"
                        } else {
                            "OBD-II CSV TELEMETRY & JSON DIAGNOSTIC LOGGER"
                        }
                    })
                    logCtrlCard.addView(TextView(activity).apply {
                        typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.MUTED_SLATE)
                        setPadding(0, (3 * d).roundToInt(), 0, (8 * d).roundToInt())
                        text = "Directory: ${logDir.absolutePath}\nLogs 20 columns at 10 Hz (RPM, Speed, Coolant, IAT, Throttle, Load, MAP, MAF, STFT, LTFT, Timing, Volts, Fuel, MPG, Odometer, MIL, DTC count)."
                    })
                    val lBtns = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    lBtns.addView(pill(if (snap.loggingActive) "■ Stop CSV Log" else "● Start CSV Trip Log", if (snap.loggingActive) Color.parseColor("#EF4444") else SenviaUiChrome.PRIMARY_CYAN, selected = true) {
                        if (SenviaObdEngine.snapshot.loggingActive) {
                            SenviaObdEngine.stopCsvTripLog()
                        } else {
                            SenviaObdEngine.startCsvTripLog(activity)
                        }
                        rebuildTabContent()
                    })
                    lBtns.addView(pill("Save DTC Report JSON", SenviaUiChrome.ACCENT_GOLD) {
                        val f = SenviaObdEngine.exportDiagnosticReportJson(activity)
                        Toast.makeText(activity, if (f != null) "Saved ${f.name}" else "Export failed", Toast.LENGTH_SHORT).show()
                        rebuildTabContent()
                    })
                    lBtns.addView(pill("Open Files Tab", SenviaUiChrome.BORDER_TEAL) {
                        closeOverlayIfOpen(activity)
                        SenviaNavigation.switchToTab(activity, SenviaFilesActivity::class.java)
                    })
                    logCtrlCard.addView(lBtns)
                    bodyCol.addView(logCtrlCard)

                    val files = SenviaObdEngine.listRecordedLogFiles(activity)
                    if (files.isEmpty()) {
                        bodyCol.addView(TextView(activity).apply {
                            typeface = tf; textSize = 10.8f; setTextColor(SenviaUiChrome.MUTED_SLATE)
                            setPadding((6 * d).roundToInt(), (6 * d).roundToInt(), (6 * d).roundToInt(), (6 * d).roundToInt())
                            text = "No recorded OBD trip logs yet. Tap [● Start CSV Trip Log] while connected or running Bench Simulator."
                        })
                    } else {
                        for (lf in files.take(30)) {
                            val fCard = LinearLayout(activity).apply {
                                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 13f * d, 1)
                                setPadding((12 * d).roundToInt(), (9 * d).roundToInt(), (12 * d).roundToInt(), (9 * d).roundToInt())
                                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                    bottomMargin = (7 * d).roundToInt()
                                }
                            }
                            val kb = String.format(Locale.US, "%.1f KB", lf.length() / 1024f)
                            fCard.addView(TextView(activity).apply {
                                typeface = tf; textSize = 10.8f; setTextColor(SenviaUiChrome.TEXT_ICE)
                                text = "${lf.name}\n$kb"
                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            })
                            fCard.addView(pill("Preview", SenviaUiChrome.PRIMARY_CYAN) {
                                showLogFilePreviewDialog(activity, lf)
                            })
                            fCard.addView(pill("Delete", Color.parseColor("#EF4444")) {
                                lf.delete()
                                rebuildTabContent()
                            })
                            bodyCol.addView(fCard)
                        }
                    }
                }
            }
        }

        val liveSub: (SenviaObdEngine.ObdTelemetrySnapshot) -> Unit = { s ->
            if (activeTab == TAB_COCKPIT && SenviaSafeUi.isActivityAlive(activity)) {
                refreshLiveTextValues(s)
            }
        }

        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                SenviaObdEngine.addListener(liveSub)
            }
            override fun onViewDetachedFromWindow(v: View) {
                SenviaObdEngine.removeListener(liveSub)
            }
        })

        rebuildFnRef = { rebuildTabContent() }
        rebuildTabContent()
        SenviaAmbientThemeOverlayView.attachToContainer(root, isObdHost = true)
        hostContainer.addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun showLogFilePreviewDialog(activity: Activity, file: File) {
        val preview = runCatching {
            val raw = file.readText(StandardCharsets.UTF_8)
            if (raw.length > 6000) raw.take(3000) + "\n… [truncated] …\n" + raw.takeLast(2500) else raw
        }.getOrElse { "Unable to read ${file.name}: ${it.message}" }

        SenviaSafeUi.showDialogSafely(activity) { b ->
            b.setTitle(file.name)
                .setMessage(preview)
                .setPositiveButton("Copy") { _, _ ->
                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText(file.name, preview))
                    Toast.makeText(activity, "Copied ${file.name}", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Close", null)
        }
    }
}
