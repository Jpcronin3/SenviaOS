package com.senvia.workspace.shell
import kotlin.math.floor

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.glyphstream.GlyphstreamHomeCardRenderer
import com.senvia.workspace.obd.SenviaObdEngine
import com.senvia.workspace.ui.SenviaPreferredAppsAndPermissionsManager

class Node(
    val id: String,
    val type: SenviaNodeType,
    val label: String,
    val source: SenviaSourceId,
    val bounds: RectF,
    val cx: Float,
    val cy: Float,
    val radius: Float,
    val sampleCount: Int,
    val updatePolicy: SenviaUpdatePolicy,
    val action: SenviaActionId,
) {
    @Volatile var activeUiLangCode: String = "en"
    private var lastSourceRevision: Long = -1L
    private fun localizedLabel(raw: String = label): String =
        com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes.localizeHomeCanvasLabelForCode(activeUiLangCode, raw)
    private val tmpRect = RectF()
    private val projX = FloatArray(8)
    private val projY = FloatArray(8)

    val isInteractive: Boolean
        get() = action != SenviaActionId.NONE


    fun hitTriadicSystemViewControl(x: Float, y: Float): String? {
        if (type != SenviaNodeType.TRIADIC_MATRIX && type != SenviaNodeType.MATRIX) return null
        if (!bounds.contains(x, y)) return null
        val gsActive = SenviaPreferences.homeGlyphstreamViewCached
        if (y in bounds.top..(bounds.top + 39f)) {
            if (gsActive) {
                if (x in (bounds.right - 84f)..bounds.right) return "TOGGLE_RGB"
                if (x in (bounds.right - 158f)..(bounds.right - 85f)) return "OPEN_OBSERVATORY"
            } else {
                if (x in (bounds.right - 148f)..(bounds.right - 70f)) return "TOGGLE_GLYPHSTREAM"
            }
        } else if (gsActive) {
            return "OPEN_OBSERVATORY"
        }
        return null
    }

    fun hitTriadicCell(x: Float, y: Float): Int {
        if (type != SenviaNodeType.TRIADIC_MATRIX && type != SenviaNodeType.MATRIX) return -1
        if (!bounds.contains(x, y)) return -1
        if (y < bounds.top + 40f || SenviaPreferences.homeGlyphstreamViewCached) return -1
        val cols = 4
        val rows = 4
        val padX = 16f
        val topY = bounds.top + 42f
        val gap = 6.5f
        val cellW = ((bounds.width() - padX * 2 - gap * (cols - 1)) / cols).coerceAtLeast(16f)
        val cellH = ((bounds.bottom - 14f - topY - gap * (rows - 1)) / rows).coerceAtLeast(16f)

        val col = ((x - (bounds.left + padX)) / (cellW + gap)).toInt().coerceIn(0, 3)
        val row = ((y - topY) / (cellH + gap)).toInt().coerceIn(0, 3)
        return row * cols + col
    }

    fun hitWaveformControl(x: Float, y: Float): String? {
        if (type != SenviaNodeType.WAVEFORM || source != SenviaSourceId.CPU_SAMPLES) return null
        if (!bounds.contains(x, y)) return null
        if (y in bounds.top..(bounds.top + 42f)) {
            val r = bounds.right
            if (x in (r - 294f)..(r - 206f)) return "CPU_MODE"
            if (x in (r - 200f)..(r - 158f)) return "THR_DEC"
            if (x in (r - 154f)..(r - 56f)) return "THR_BATCH_CYCLE"
            if (x in (r - 52f)..(r - 10f)) return "THR_INC"
        }
        return null
    }

    fun hit(x: Float, y: Float): Boolean =
        if (radius > 0f) hypot(x - cx, y - cy) <= radius else bounds.contains(x, y)

    fun hitFirstBootCubeDialerHelp(x: Float, y: Float): Boolean {
        if (type != SenviaNodeType.INTEGRITY) return false
        if (SenviaPreferredAppsAndPermissionsManager.hasSeenDialerIntroCached) return false
        return bounds.contains(x, y)
    }

    fun overlapsInteractive(other: Node): Boolean {
        if (!isInteractive || !other.isInteractive) return false
        if (radius > 0f && other.radius > 0f) {
            return hypot(cx - other.cx, cy - other.cy) < (radius + other.radius)
        }
        return RectF.intersects(bounds, other.bounds)
    }

    fun consumeDirtyBit(telemetry: SenviaTelemetry): Int {
        val rev = telemetry.revisionFor(source)
        if (updatePolicy == SenviaUpdatePolicy.STATIC && lastSourceRevision >= 0L) {
            return SenviaReason.NONE
        }
        if (rev != lastSourceRevision) {
            lastSourceRevision = rev
            return source.reasonBit
        }
        return SenviaReason.NONE
    }

    fun resetRevision() {
        lastSourceRevision = -1L
    }

    private fun readScalarPermille(t: SenviaTelemetry): Int = when (source) {
        SenviaSourceId.AI_STATE -> if (t.ai == SenviaTelemetry.AI_READY) 1000 else 0
        SenviaSourceId.CPU_LOAD, SenviaSourceId.CPU_SAMPLES -> t.cpu
        SenviaSourceId.MEMORY_USED -> t.memory
        SenviaSourceId.DISK_USED -> t.disk
        SenviaSourceId.THERMAL_LEVEL -> t.thermal
        SenviaSourceId.AUDIO_LEVEL -> t.audio
        SenviaSourceId.LLM_STATE -> t.llm
        SenviaSourceId.FIREWALL_STATE -> t.firewall
        SenviaSourceId.GROVE_STATE -> t.grove
        SenviaSourceId.TRIADIC_STATE, SenviaSourceId.NET_BANDWIDTH, SenviaSourceId.COMPASS_POSE -> 1000
    }

    fun draw(
        canvas: Canvas,
        telemetry: SenviaTelemetry,
        theme: SenviaConfig.Theme,
        cornerRadius: Float,
        strokePaint: Paint,
        hexPaint: Paint,
        fillPaint: Paint,
        textPaint: Paint,
        fontScale: Float,
        scratchPath: Path,
    ) {
        when (type) {
            SenviaNodeType.HEX_CORE -> drawHexCore(canvas, telemetry, theme, strokePaint, hexPaint, fillPaint, textPaint, fontScale, scratchPath)
            SenviaNodeType.METER -> drawMeter(canvas, telemetry, theme, fillPaint, textPaint, fontScale)
            SenviaNodeType.WAVEFORM -> drawWaveform(canvas, telemetry, theme, strokePaint, fillPaint, textPaint, fontScale, scratchPath)
            SenviaNodeType.MATRIX, SenviaNodeType.TRIADIC_MATRIX ->
                drawTriadicGlyphMatrix(canvas, telemetry, theme, fillPaint, strokePaint, textPaint, fontScale, scratchPath)
            SenviaNodeType.NET_INTERFACES ->
                drawWirelessBandwidth(canvas, telemetry, theme, fillPaint, strokePaint, textPaint, fontScale)
            SenviaNodeType.INTEGRITY ->
                drawGeospatialHorizonCube(canvas, telemetry, theme, strokePaint, fillPaint, textPaint, fontScale, scratchPath)
            SenviaNodeType.LAUNCHER ->
                drawLauncher(canvas, telemetry, theme, cornerRadius, strokePaint, fillPaint, textPaint, fontScale)
        }
    }

    private fun drawHexCore(
        c: Canvas,
        t: SenviaTelemetry,
        theme: SenviaConfig.Theme,
        stroke: Paint,
        hexPaint: Paint,
        fill: Paint,
        text: Paint,
        fs: Float,
        path: Path,
    ) {
        val ready = t.ai == SenviaTelemetry.AI_READY
        val activeColor = if (ready) theme.primary else theme.muted
        val innerColor = if (ready) theme.accent else theme.muted

        fill.shader = RadialGradient(
            cx, cy, radius * 1.12f,
            intArrayOf((innerColor and 0x00FFFFFF) or 0x48000000, (activeColor and 0x00FFFFFF) or 0x1E000000, 0x00000000),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawCircle(cx, cy, radius * 1.12f, fill)
        fill.shader = null

        // v1.8.6 instrument bezel: minute dial, diurnal Dodecagram ring, CPU/MEM arcs, Quadrivium marks
        SenviaHomeInstrumentBezel.draw(
            c = c,
            cx = cx,
            cy = cy,
            radius = radius,
            cpuPermille = t.cpu,
            memPermille = t.memory,
            primary = theme.primary,
            accent = theme.accent,
            secondary = theme.secondary,
            textColor = theme.text,
            coreReady = ready,
            brandingVisible = !SenviaPreferences.hideHomeBrandingCached,
            stroke = stroke,
            fill = fill,
            text = text,
            fs = fs,
        )

        stroke.strokeWidth = 1.4f
        stroke.color = (theme.secondary and 0x00FFFFFF) or 0x99000000.toInt()
        for (i in 0 until 6) {
            val a = Math.toRadians(60.0 * i - 90.0)
            val cosA = cos(a).toFloat(); val sinA = sin(a).toFloat()
            c.drawLine(cx + cosA * (radius * 0.66f), cy + sinA * (radius * 0.66f), cx + cosA * radius, cy + sinA * radius, stroke)
        }

        hexPaint.strokeWidth = 7.0f
        hexPaint.color = (activeColor and 0x00FFFFFF) or 0x26000000
        polygonPath(path, cx, cy, radius, 6)
        c.drawPath(path, hexPaint)

        hexPaint.strokeWidth = 3.2f
        hexPaint.color = activeColor
        c.drawPath(path, hexPaint)

        hexPaint.strokeWidth = 2.6f
        hexPaint.color = innerColor
        polygonPath(path, cx, cy, radius * 0.66f, 6)
        c.drawPath(path, hexPaint)

        val pulseR = (radius * 0.22f) + (t.cpu / 1000f) * (radius * 0.08f)
        stroke.strokeWidth = 2.2f
        stroke.color = innerColor
        c.drawCircle(cx, cy, pulseR, stroke)

        fill.color = innerColor
        c.drawCircle(cx, cy, 24f, fill)
        fill.color = 0xFFF7EBD2.toInt()
        c.drawCircle(cx, cy, 9f, fill)

        for (i in 0 until 6) {
            val a = Math.toRadians(60.0 * i - 90.0)
            val vx = cx + (cos(a) * radius).toFloat()
            val vy = cy + (sin(a) * radius).toFloat()
            fill.color = if (i % 2 == 0) activeColor else innerColor
            c.drawCircle(vx, vy, if (i % 2 == 0) 9.5f else 6.5f, fill)
        }

        val obdSnap = SenviaObdEngine.snapshot
        val showHexObd = SenviaObdEngine.showHexCoreArcCached &&
            SenviaObdEngine.isBluetoothCarConnected()
        if (showHexObd) {
            val redline = SenviaObdEngine.redlineRpmCached.coerceAtLeast(4500)
            val arcR = radius * 0.82f
            tmpRect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
            stroke.strokeWidth = 4.2f
            stroke.color = 0x44183C44
            c.drawArc(tmpRect, 135f, 270f, false, stroke)
            val rpmSweep = ((obdSnap.rpm / (redline * 1.15f)).coerceIn(0f, 1f)) * 270f
            stroke.strokeWidth = 5.0f
            stroke.color = when {
                obdSnap.rpm >= redline -> 0xFFEF4444.toInt()
                obdSnap.milIlluminated -> 0xFFF59E0B.toInt()
                else -> theme.accent
            }
            if (rpmSweep > 1f) {
                c.drawArc(tmpRect, 135f, rpmSweep, false, stroke)
            }
        }

        text.textAlign = Paint.Align.CENTER
        if (!SenviaPreferences.hideHomeBrandingCached) {
            val lex = com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes.lexiconFor(activeUiLangCode)
            text.letterSpacing = 0.08f
            text.textSize = 46f * fs
            text.color = theme.text
            c.drawText("${lex.senviaNative} OS", cx, cy + radius + 58f, text)
            text.letterSpacing = 0.11f
            text.textSize = 17.5f * fs
            text.color = if (ready) theme.primary else theme.accent
            val coreLoc = localizedLabel(label)
            val readyLoc = localizedLabel("READY")
            c.drawText(if (ready) "$coreLoc • $readyLoc" else "$coreLoc • OFF (ECO)", cx, cy + radius + 86f, text)
        } else if (!ready) {
            text.letterSpacing = 0.12f
            text.textSize = 14.5f * fs
            text.color = theme.accent
            c.drawText("ECO OFF", cx, cy + radius * 0.44f, text)
        }
        if (showHexObd) {
            val imp = SenviaObdEngine.useImperialCached
            val celBadge = if (obdSnap.milIlluminated) " • ⚠CEL(${obdSnap.dtcs.size})" else ""
            val hudLine = "${obdSnap.speedDisplay(imp)} ${obdSnap.speedUnit(imp)} • ${obdSnap.rpm} RPM • ${obdSnap.estimatedGear} • ${obdSnap.coolantDisplay(imp)}${obdSnap.tempUnit(imp)}$celBadge"
            val obdY = if (SenviaPreferences.hideHomeBrandingCached) cy + radius + 44f else cy + radius + 110f
            text.letterSpacing = 0.06f
            text.textSize = 15.0f * fs
            text.color = if (obdSnap.milIlluminated) 0xFFF59E0B.toInt() else theme.accent
            c.drawText(hudLine, cx, obdY, text)
        }
        text.letterSpacing = 0f
        text.textAlign = Paint.Align.LEFT
    }

    private fun drawMeter(
        c: Canvas,
        t: SenviaTelemetry,
        theme: SenviaConfig.Theme,
        fill: Paint,
        text: Paint,
        fs: Float,
    ) {
        val permille = readScalarPermille(t).coerceIn(0, 1000)
        tmpRect.set(bounds.left + 2f, bounds.top + 2f, bounds.right - 2f, bounds.bottom - 2f)
        fill.shader = null
        fill.color = (theme.background and 0x00FFFFFF) or 0xFF000000.toInt()
        c.drawRoundRect(tmpRect, 16f, 16f, fill)

        text.letterSpacing = 0.04f
        text.textSize = 17f * fs
        text.color = theme.text
        val meterLabel = localizedLabel(label)
        c.drawText(meterLabel, bounds.left + 16f, bounds.top + 30f, text)
        val labelEnd = bounds.left + 16f + text.measureText(meterLabel) + 10f

        text.textAlign = Paint.Align.RIGHT
        val baseValSize = 15.5f * fs
        text.textSize = baseValSize
        val isDisk = source == SenviaSourceId.DISK_USED
        var valueStr = when {
            source == SenviaSourceId.THERMAL_LEVEL -> "${t.formattedBatteryTemp().substringBefore(' ')} • ${t.batteryPercent}%"
            isDisk -> {
                val usedGb = t.diskUsedBytes / (1024f * 1024f * 1024f)
                val totGb = (t.diskTotalBytes / (1024f * 1024f * 1024f)).coerceAtLeast(1f)
                "${"%.1f".format(permille / 10f)}% (${"%.1f".format(usedGb)}/${"%.0f".format(totGb)}G)"
            }
            else -> "${"%.1f".format(permille / 10f)}%"
        }
        val availW = (bounds.right - 16f - labelEnd).coerceAtLeast(36f)
        if (isDisk && text.measureText(valueStr) > availW) {
            val usedGb = t.diskUsedBytes / (1024f * 1024f * 1024f)
            val totGb = (t.diskTotalBytes / (1024f * 1024f * 1024f)).coerceAtLeast(1f)
            valueStr = "${"%.0f".format(permille / 10f)}% (${"%.0f".format(usedGb)}/${"%.0f".format(totGb)}G)"
        }
        val measW = text.measureText(valueStr)
        if (measW > availW) {
            text.textSize = (baseValSize * (availW / measW)).coerceAtLeast(10f * fs)
        }
        val soft = SenviaPreferences.softHomeSpecsCached
        text.color = when {
            permille >= 880 -> specRed(soft)
            isDisk || permille >= 720 -> specYellow(soft)
            else -> if (soft) softenSpecOpaque(theme.primary, 82) else theme.primary
        }
        c.drawText(valueStr, bounds.right - 16f, bounds.top + 28f, text)
        text.textSize = baseValSize
        text.textAlign = Paint.Align.LEFT
        text.letterSpacing = 0f

        val barLeft = bounds.left + 14f
        val barRight = bounds.right - 14f
        val barTop = bounds.top + 40f
        val barBottom = (barTop + 18f).coerceAtMost(bounds.bottom - 8f)

        tmpRect.set(barLeft - 2f, barTop - 2f, barRight + 2f, barBottom + 2f)
        fill.color = if (soft) softenSpecOpaque(theme.secondary, 70) else ((theme.secondary and 0x00FFFFFF) or 0xFF000000.toInt())
        c.drawRoundRect(tmpRect, 6f, 6f, fill)
        tmpRect.set(barLeft, barTop, barRight, barBottom)
        fill.color = if (soft) 0xFF070E12.toInt() else 0xFF07161B.toInt()
        c.drawRoundRect(tmpRect, 5f, 5f, fill)

        val totalSegs = 18
        val gap = 2.4f
        val innerPad = 2.2f
        val usableW = (barRight - barLeft - innerPad * 2f - gap * (totalSegs - 1)).coerceAtLeast(18f)
        val segW = usableW / totalSegs
        val litSegs = ((permille / 1000f) * totalSegs).roundToInt().coerceIn(0, totalSegs)

        for (i in 0 until totalSegs) {
            val sx = barLeft + innerPad + i * (segW + gap)
            tmpRect.set(sx, barTop + innerPad, sx + segW, barBottom - innerPad)
            if (i < litSegs) {
                val ratio = (i + 1f) / totalSegs
                val rawSeg = when {
                    ratio >= 0.88f -> specRed(soft)
                    ratio >= 0.72f -> specYellow(soft)
                    isDisk -> if (soft) 0xFF9E8758.toInt() else 0xFFEAB308.toInt()
                    else -> (theme.primary and 0x00FFFFFF) or 0xFF000000.toInt()
                }
                fill.color = if (soft) softenSpecOpaque(rawSeg, 76) else rawSeg
            } else {
                fill.color = if (soft) 0xFF0E1A1E.toInt() else 0xFF10282E.toInt()
            }
            c.drawRoundRect(tmpRect, 2.2f, 2.2f, fill)
        }

        if (litSegs > 0) {
            val capIdx = (litSegs - 1).coerceIn(0, totalSegs - 1)
            val cxCap = barLeft + innerPad + capIdx * (segW + gap) + segW - 2f
            tmpRect.set(cxCap, barTop + 1f, cxCap + 2f, barBottom - 1f)
            fill.color = if (soft) 0xFF95AEA9.toInt() else 0xFFE4F9FA.toInt()
            c.drawRect(tmpRect, fill)
        }
    }

    private fun drawWirelessBandwidth(
        c: Canvas,
        t: SenviaTelemetry,
        theme: SenviaConfig.Theme,
        fill: Paint,
        stroke: Paint,
        text: Paint,
        fs: Float,
    ) {
        text.letterSpacing = 0.04f
        text.textSize = 16f * fs
        text.color = theme.text
        c.drawText(localizedLabel(label), bounds.left + 16f, bounds.top + 27f, text)

        val soft = SenviaPreferences.softHomeSpecsCached
        val dnCol = specGreen(soft)
        val upCol = specRed(soft)
        text.textAlign = Paint.Align.RIGHT
        text.textSize = 13f * fs
        text.color = dnCol
        c.drawText("▼DN", bounds.right - 56f, bounds.top + 27f, text)
        text.color = upCol
        c.drawText("▲UP", bounds.right - 16f, bounds.top + 27f, text)
        text.textAlign = Paint.Align.LEFT
        text.letterSpacing = 0f

        val interfaces = t.wirelessRates.take(2)
        if (interfaces.isEmpty()) {
            text.textSize = 14f * fs
            text.color = theme.muted
            c.drawText("No active wireless link", bounds.left + 16f, bounds.centerY() + 10f, text)
            return
        }

        val leftX = bounds.left + 16f
        val rightX = bounds.right - 16f
        val availH = (bounds.bottom - 8f) - (bounds.top + 36f)
        val rowH = (availH / interfaces.size.coerceAtLeast(1)).coerceAtMost(46f)

        for ((idx, wif) in interfaces.withIndex()) {
            val ry = bounds.top + 38f + idx * rowH
            text.textSize = 12.5f * fs
            text.color = theme.text
            c.drawText("${wif.kind}:${wif.name}", leftX, ry + 13f, text)

            text.textAlign = Paint.Align.RIGHT
            text.color = if (soft) theme.muted else dnCol
            val dnTxt = "▼${formatByteRate(wif.rxBytesPerSec)}"
            val upTxt = " ▲${formatByteRate(wif.txBytesPerSec)}"
            c.drawText("$dnTxt$upTxt", rightX, ry + 13f, text)
            text.textAlign = Paint.Align.LEFT

            val barTop = ry + 18f
            val barMid = barTop + 6.5f
            val barBot = barMid + 6.5f
            val fullW = (rightX - leftX).coerceAtLeast(12f)

            tmpRect.set(leftX, barTop, rightX, barBot + 1f)
            fill.color = 0x3314383F
            c.drawRoundRect(tmpRect, 5f, 5f, fill)

            val dnFrac = logRateFraction(wif.rxBytesPerSec)
            val dnW = (fullW * dnFrac).coerceAtLeast(if (wif.rxBytesPerSec > 0L) 6f else 2f)
            tmpRect.set(leftX, barTop, (leftX + dnW).coerceAtMost(rightX), barMid - 0.8f)
            fill.color = dnCol
            c.drawRoundRect(tmpRect, 3.5f, 3.5f, fill)

            val upFrac = logRateFraction(wif.txBytesPerSec)
            val upW = (fullW * upFrac).coerceAtLeast(if (wif.txBytesPerSec > 0L) 6f else 2f)
            tmpRect.set(leftX, barMid + 0.8f, (leftX + upW).coerceAtMost(rightX), barBot + 1f)
            fill.color = upCol
            c.drawRoundRect(tmpRect, 3.5f, 3.5f, fill)
        }
        stroke.strokeWidth = 1f
    }

    private fun logRateFraction(bytesPerSec: Long): Float {
        if (bytesPerSec <= 0L) return 0.02f
        val maxRef = 25.0 * 1024.0 * 1024.0
        return (ln(1.0 + bytesPerSec.toDouble()) / ln(1.0 + maxRef)).toFloat().coerceIn(0.04f, 1.0f)
    }

    private fun formatByteRate(bps: Long): String = when {
        bps >= 1_048_576L -> "${"%.1f".format(bps / 1_048_576f)}MB/s"
        bps >= 1_024L -> "${(bps / 1_024L)}KB/s"
        else -> "${bps}B/s"
    }

    private fun drawWaveform(
        c: Canvas,
        t: SenviaTelemetry,
        theme: SenviaConfig.Theme,
        stroke: Paint,
        fill: Paint,
        text: Paint,
        fs: Float,
        path: Path,
    ) {
        if (source != SenviaSourceId.CPU_SAMPLES) {
            drawSingleSeriesWaveform(c, t, theme, stroke, fill, text, fs, path)
            return
        }

        val nCores = t.maxTrackedCores.coerceIn(1, 8)
        val lanesMode = t.cpuLanesMode
        val decT = t.llmDecodeThreads.coerceIn(1, 8)
        val batT = t.llmBatchThreads.coerceIn(1, 8)
        val oversub = decT > nCores
        val workerMask = t.llmWorkerCoreMask

        // 1. Header Title + Interactive Mode & Live LLM Thread Stepper Pills
        text.textAlign = Paint.Align.LEFT
        text.letterSpacing = 0.04f
        text.textSize = 15.5f * fs
        text.color = theme.text
        val modeShort = if (lanesMode) "LANES" else "OVLY"
        c.drawText("CPU•${nCores}C $modeShort ${"%.0f".format(t.cpu / 10f)}%", bounds.left + 16f, bounds.top + 28f, text)
        text.letterSpacing = 0f

        val r = bounds.right
        val pillTop = bounds.top + 8f
        val pillBot = bounds.top + 36f
        drawWaveformHeaderPill(
            c, r - 292f, pillTop, r - 208f, pillBot,
            if (lanesMode) "LANES" else "OVERLAY",
            if (lanesMode) theme.accent else theme.primary,
            lanesMode, fill, stroke, text, fs,
        )
        drawWaveformHeaderPill(
            c, r - 198f, pillTop, r - 160f, pillBot,
            "-", theme.primary, false, fill, stroke, text, fs,
        )
        val thrColor = when {
            oversub -> COLOR_YELLOW_FUNC
            workerMask != 0 -> theme.accent
            else -> theme.primary
        }
        drawWaveformHeaderPill(
            c, r - 154f, pillTop, r - 58f, pillBot,
            "t${decT}•b${batT}", thrColor, workerMask != 0, fill, stroke, text, fs,
        )
        drawWaveformHeaderPill(
            c, r - 52f, pillTop, r - 14f, pillBot,
            "+", theme.primary, false, fill, stroke, text, fs,
        )

        // 2. Left Multi-Core Waveform Stage (bounds.left + 16 .. bounds.right - 178)
        val count = sampleCount.coerceIn(24, 128)
        val plotLeft = bounds.left + 16f
        val plotRight = bounds.right - 178f
        val plotTop = bounds.top + 44f
        val plotBottom = bounds.bottom - 12f
        val w = (plotRight - plotLeft).coerceAtLeast(12f)
        val h = (plotBottom - plotTop).coerceAtLeast(12f)
        val dx = w / (count - 1).toFloat()
        val head = t.writeIndex

        if (lanesMode) {
            val laneH = h / nCores.toFloat()
            for (core in 0 until nCores) {
                val lTop = plotTop + core * laneH
                val lBot = lTop + laneH
                if (core > 0) {
                    stroke.strokeWidth = 0.8f
                    stroke.color = (theme.secondary and 0x00FFFFFF) or 0x44000000
                    c.drawLine(plotLeft, lTop, plotRight, lTop, stroke)
                }
                val isWorker = (workerMask and (1 shl core)) != 0
                val traceCol = coreSeriesColor(core, theme, isWorker, oversub)
                val innerTop = lTop + 2.2f
                val innerSpan = (laneH - 4.4f).coerceAtLeast(3f)

                path.reset()
                val baseOff = core * SenviaTelemetry.SAMPLE_CAPACITY
                for (i in 0 until count) {
                    val ringIdx = (head - (count - 1 - i)) and (SenviaTelemetry.SAMPLE_CAPACITY - 1)
                    val norm = (t.coreSamples[baseOff + ringIdx].toInt().coerceIn(0, 1000) / 1000f).coerceIn(0.04f, 0.97f)
                    val px = plotLeft + i * dx
                    val py = (innerTop + innerSpan * (1f - norm))
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                if (isWorker) {
                    stroke.strokeWidth = 3.8f
                    stroke.color = (traceCol and 0x00FFFFFF) or 0x2E000000
                    c.drawPath(path, stroke)
                }
                stroke.strokeWidth = if (isWorker) 2.0f else 1.5f
                stroke.color = traceCol
                c.drawPath(path, stroke)

                text.textAlign = Paint.Align.LEFT
                text.textSize = (if (nCores <= 6) 9.5f else 8.0f) * fs
                text.color = (traceCol and 0x00FFFFFF) or 0xCC000000.toInt()
                c.drawText("C$core", plotLeft + 2f, lTop + minOf(10.5f, laneH * 0.84f), text)
            }
        } else {
            var peakVal = 300
            for (i in 0 until count) {
                val ringIdx = (head - (count - 1 - i)) and (SenviaTelemetry.SAMPLE_CAPACITY - 1)
                val s = t.samples[ringIdx].toInt()
                if (s > peakVal) peakVal = s
            }
            val denom = max(320f, peakVal * 1.12f)

            for (core in 0 until nCores) {
                val isWorker = (workerMask and (1 shl core)) != 0
                val traceCol = coreSeriesColor(core, theme, isWorker, oversub)
                path.reset()
                val baseOff = core * SenviaTelemetry.SAMPLE_CAPACITY
                for (i in 0 until count) {
                    val ringIdx = (head - (count - 1 - i)) and (SenviaTelemetry.SAMPLE_CAPACITY - 1)
                    val norm = (t.coreSamples[baseOff + ringIdx].toInt().coerceIn(0, 1000) / denom).coerceIn(0.03f, 0.98f)
                    val px = plotLeft + i * dx
                    val py = plotBottom - norm * h
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                stroke.strokeWidth = 1.35f
                stroke.color = (traceCol and 0x00FFFFFF) or 0x7A000000
                c.drawPath(path, stroke)
            }

            path.reset()
            var lastPx = plotLeft
            var lastPy = plotBottom
            for (i in 0 until count) {
                val ringIdx = (head - (count - 1 - i)) and (SenviaTelemetry.SAMPLE_CAPACITY - 1)
                val norm = (t.samples[ringIdx].toInt().coerceIn(0, 1000) / denom).coerceIn(0.03f, 0.98f)
                val px = plotLeft + i * dx
                val py = plotBottom - norm * h
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                lastPx = px
                lastPy = py
            }
            stroke.strokeWidth = 5.4f
            stroke.color = (theme.primary and 0x00FFFFFF) or 0x2A000000
            c.drawPath(path, stroke)

            stroke.strokeWidth = 2.4f
            stroke.color = theme.primary
            c.drawPath(path, stroke)

            fill.color = (theme.accent and 0x00FFFFFF) or 0x55000000
            c.drawCircle(lastPx, lastPy, 8f, fill)
            fill.color = theme.accent
            c.drawCircle(lastPx, lastPy, 3.8f, fill)

            path.lineTo(plotRight, plotBottom)
            path.lineTo(plotLeft, plotBottom)
            path.close()
            fill.shader = LinearGradient(
                plotLeft, plotTop, plotLeft, plotBottom,
                (theme.primary and 0x00FFFFFF) or 0x28000000,
                0x00000000,
                Shader.TileMode.CLAMP,
            )
            c.drawPath(path, fill)
            fill.shader = null
        }

        // 3. Right Per-Core Live Bar Stack (`C0..CN` + % + Worker Highlighting)
        val sepX = bounds.right - 170f
        stroke.strokeWidth = 1.0f
        stroke.color = (theme.secondary and 0x00FFFFFF) or 0x66000000
        c.drawLine(sepX, plotTop, sepX, plotBottom, stroke)

        val rowH = h / nCores.toFloat()
        val barLeft = bounds.right - 134f
        val barRight = bounds.right - 52f
        val barFullW = (barRight - barLeft).coerceAtLeast(16f)

        for (core in 0 until nCores) {
            val ry = plotTop + core * rowH
            val bh = (rowH * 0.52f).coerceIn(5.5f, 13.5f)
            val by = ry + (rowH - bh) * 0.5f
            val isWorker = (workerMask and (1 shl core)) != 0
            val barCol = coreSeriesColor(core, theme, isWorker, oversub)
            val cPerm = t.corePermille[core].coerceIn(0, 1000)

            text.textAlign = Paint.Align.LEFT
            text.textSize = (if (nCores <= 4) 11.5f else 9.8f) * fs
            text.color = if (isWorker) theme.accent else theme.text
            c.drawText("C$core", sepX + 7f, by + bh * 0.82f, text)

            tmpRect.set(barLeft, by, barRight, by + bh)
            fill.color = (theme.secondary and 0x00FFFFFF) or 0x38000000
            c.drawRoundRect(tmpRect, bh * 0.45f, bh * 0.45f, fill)

            val fw = (barFullW * (cPerm / 1000f)).coerceAtLeast(3.5f)
            tmpRect.set(barLeft, by, (barLeft + fw).coerceAtMost(barRight), by + bh)
            fill.color = barCol
            c.drawRoundRect(tmpRect, bh * 0.45f, bh * 0.45f, fill)

            text.textAlign = Paint.Align.RIGHT
            text.color = if (isWorker) theme.accent else theme.muted
            c.drawText("${cPerm / 10}%", bounds.right - 12f, by + bh * 0.82f, text)
        }
        text.textAlign = Paint.Align.LEFT
        path.reset()
    }

    private fun drawWaveformHeaderPill(
        c: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        labelText: String,
        borderColor: Int,
        activeFill: Boolean,
        fill: Paint,
        stroke: Paint,
        text: Paint,
        fs: Float,
    ) {
        tmpRect.set(left, top, right, bottom)
        fill.color = if (activeFill) {
            (borderColor and 0x00FFFFFF) or 0x2C000000
        } else {
            (borderColor and 0x00FFFFFF) or 0x14000000
        }
        c.drawRoundRect(tmpRect, 9f, 9f, fill)
        stroke.strokeWidth = 1.25f
        stroke.color = (borderColor and 0x00FFFFFF) or 0xCC000000.toInt()
        c.drawRoundRect(tmpRect, 9f, 9f, stroke)

        text.textAlign = Paint.Align.CENTER
        text.textSize = 11.5f * fs
        text.color = borderColor
        c.drawText(labelText, (left + right) * 0.5f, (top + bottom) * 0.5f + 4.2f, text)
        text.textAlign = Paint.Align.LEFT
    }

    private fun coreSeriesColor(core: Int, theme: SenviaConfig.Theme, isWorker: Boolean, oversub: Boolean): Int {
        val soft = SenviaPreferences.softHomeSpecsCached
        if (oversub && isWorker) return specYellow(soft)
        if (isWorker) return if (soft) softenSpecOpaque(theme.accent, 82) else theme.accent
        val base = when (core and 3) {
            0 -> theme.primary
            1 -> specBlue(soft)
            2 -> specGreen(soft)
            else -> theme.accent
        }
        return if (soft) softenSpecOpaque(base, 76) else base
    }

    private fun drawSingleSeriesWaveform(
        c: Canvas,
        t: SenviaTelemetry,
        theme: SenviaConfig.Theme,
        stroke: Paint,
        fill: Paint,
        text: Paint,
        fs: Float,
        path: Path,
    ) {
        text.letterSpacing = 0.06f
        text.textSize = 18f * fs
        text.color = theme.text
        c.drawText(localizedLabel(label), bounds.left + 18f, bounds.top + 31f, text)

        text.textAlign = Paint.Align.RIGHT
        text.textSize = 16f * fs
        text.color = theme.primary
        c.drawText("${"%.1f".format(t.cpu / 10f)}% LIVE", bounds.right - 18f, bounds.top + 31f, text)
        text.textAlign = Paint.Align.LEFT
        text.letterSpacing = 0f

        val count = sampleCount.coerceIn(16, SenviaTelemetry.SAMPLE_CAPACITY)
        val plotLeft = bounds.left + 18f
        val plotRight = bounds.right - 18f
        val plotTop = bounds.top + 46f
        val plotBottom = bounds.bottom - 18f
        val w = (plotRight - plotLeft).coerceAtLeast(1f)
        val h = (plotBottom - plotTop).coerceAtLeast(1f)
        val dx = w / (count - 1).toFloat()
        val head = t.writeIndex

        var peakVal = 280
        for (i in 0 until count) {
            val ringIdx = (head - (count - 1 - i)) and (SenviaTelemetry.SAMPLE_CAPACITY - 1)
            val s = t.samples[ringIdx].toInt()
            if (s > peakVal) peakVal = s
        }
        val denom = max(280f, peakVal * 1.12f)

        path.reset()
        for (i in 0 until count) {
            val ringIdx = (head - (count - 1 - i)) and (SenviaTelemetry.SAMPLE_CAPACITY - 1)
            val norm = (t.samples[ringIdx].toInt().coerceIn(0, 1000) / denom).coerceIn(0.03f, 0.98f)
            val px = plotLeft + i * dx
            val py = plotBottom - norm * h
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        stroke.strokeWidth = 2.5f
        stroke.color = theme.primary
        c.drawPath(path, stroke)
    }

    private fun drawTriadicGlyphMatrix(
        c: Canvas,
        t: SenviaTelemetry,
        theme: SenviaConfig.Theme,
        fill: Paint,
        stroke: Paint,
        text: Paint,
        fs: Float,
        path: Path,
    ) {
        if (SenviaPreferences.homeGlyphstreamViewCached) {
            GlyphstreamHomeCardRenderer.drawCompactHomeCard(c, bounds, fill, stroke, text, fs, path)
            return
        }

        val headerX = bounds.left + 16f
        val headerMaxW = (bounds.right - 150f - headerX).coerceAtLeast(48f)
        val baseTitleSize = 17f * fs
        text.letterSpacing = if (fs > 1.15f) 0.02f else 0.05f
        text.textSize = baseTitleSize
        text.color = theme.text
        val triadicLbl = localizedLabel(label)
        val titleW = text.measureText(triadicLbl)
        if (titleW > headerMaxW) {
            text.textSize = (baseTitleSize * (headerMaxW / titleW) * 0.96f).coerceAtLeast(10f)
        }
        val titleFm = text.fontMetrics
        val titleBaseY = (bounds.top + 21f) - (titleFm.ascent + titleFm.descent) * 0.5f
        c.drawText(triadicLbl, headerX, titleBaseY, text)
        text.letterSpacing = 0f

        GlyphstreamHomeCardRenderer.drawTriadicHeaderSwitchPill(c, bounds, fill, stroke, text, fs)

        val soft = SenviaPreferences.softHomeSpecsCached
        val legColors = intArrayOf(specYellow(soft), specGreen(soft), specBlue(soft), specRed(soft))
        var lx = bounds.right - 60f
        val ly = bounds.top + 21f
        for (lc in legColors) {
            fill.color = lc
            c.drawCircle(lx, ly, if (soft) 3.4f else 3.9f, fill)
            lx += 13f
        }

        val cols = 4
        val rows = 4
        val padX = 16f
        val topY = bounds.top + 42f
        val gap = 6.5f
        val cellW = ((bounds.width() - padX * 2 - gap * (cols - 1)) / cols).coerceAtLeast(16f)
        val cellH = ((bounds.bottom - 14f - topY - gap * (rows - 1)) / rows).coerceAtLeast(16f)

        for (r in 0 until rows) {
            for (col in 0 until cols) {
                val idx = r * cols + col
                val st = t.triadicStates[idx]
                val baseColor = when (st) {
                    SenviaTelemetry.STATE_FUNCTIONAL -> specYellow(soft)
                    SenviaTelemetry.STATE_PENDING_LOAD -> specGreen(soft)
                    SenviaTelemetry.STATE_LOADING -> specBlue(soft)
                    else -> specRed(soft)
                }

                val x = bounds.left + padX + col * (cellW + gap)
                val y = topY + r * (cellH + gap)
                tmpRect.set(x, y, x + cellW, y + cellH)

                fill.color = (baseColor and 0x00FFFFFF) or (if (soft) 0x16000000 else 0x26000000)
                c.drawRoundRect(tmpRect, 8f, 8f, fill)

                stroke.strokeWidth = if (soft) 1.15f else 1.4f
                stroke.color = (baseColor and 0x00FFFFFF) or (if (soft) 0x7A000000 else 0xB8000000.toInt())
                c.drawRoundRect(tmpRect, 8f, 8f, stroke)

                val gx = x + cellW * 0.5f
                val gy = y + cellH * 0.38f
                val gr = (cellH * 0.20f).coerceIn(4.5f, 8.5f)
                stroke.strokeWidth = 1.8f
                stroke.color = baseColor
                fill.color = baseColor

                when (st) {
                    SenviaTelemetry.STATE_FUNCTIONAL -> {
                        c.drawCircle(gx, gy, gr, stroke)
                        c.drawCircle(gx, gy, gr * 0.36f, fill)
                    }
                    SenviaTelemetry.STATE_PENDING_LOAD -> {
                        path.reset()
                        path.moveTo(gx, gy - gr); path.lineTo(gx + gr, gy); path.lineTo(gx, gy + gr); path.lineTo(gx - gr, gy); path.close()
                        c.drawPath(path, stroke)
                    }
                    SenviaTelemetry.STATE_LOADING -> {
                        path.reset()
                        path.moveTo(gx, gy - gr); path.lineTo(gx + gr, gy + gr * 0.85f); path.lineTo(gx - gr, gy + gr * 0.85f); path.close()
                        c.drawPath(path, stroke)
                    }
                    else -> {
                        val d = gr * 0.78f
                        c.drawLine(gx - d, gy - d, gx + d, gy + d, stroke)
                        c.drawLine(gx + d, gy - d, gx - d, gy + d, stroke)
                    }
                }

                text.textAlign = Paint.Align.CENTER
                text.textSize = 10.5f * fs
                text.color = theme.text
                c.drawText(SenviaTelemetry.TRIADIC_LABELS[idx].trim(), gx, y + cellH - 5.5f, text)
            }
        }
        text.textAlign = Paint.Align.LEFT
    }

    private fun drawGeospatialHorizonCube(
        c: Canvas,
        t: SenviaTelemetry,
        theme: SenviaConfig.Theme,
        stroke: Paint,
        fill: Paint,
        text: Paint,
        fs: Float,
        path: Path,
    ) {
        val midX = bounds.centerX()
        val midY = bounds.centerY() - 8f
        val ringR = (bounds.height() * 0.34f).coerceAtMost(94f)
        val cubeHalf = ringR * 0.50f

        val yawRad = Math.toRadians((-t.azimuthDeg).toDouble())

        // Direct SO(3) 3x3 Rotation Matrix projection (world East/North/Up -> device screen X/Y/Z):
        // Project BOTH the 3D Horizon Line (`wUp == 0`) and the 3D Cube from `rMat` so they never diverge by 90 deg!
        val rMat = FloatArray(9)
        t.copyTaredCubeRotationMatrix(rMat)
        val uX = rMat[6]
        val uY = rMat[7]
        val uZ = rMat[8]
        val hXY = hypot(uX.toDouble(), uY.toDouble()).toFloat()

        // Singularity-free continuous inclinometer angles (0 deg / 0 deg = flat level; never flips to +/-173 deg near flat!)
        val levelPitchRad = atan2(uY.toDouble(), hypot(uX.toDouble(), uZ.toDouble()))
        val levelRollRad = atan2((-uX).toDouble(), hypot(uY.toDouble(), uZ.toDouble()))
        val levelPitchDeg = Math.toDegrees(levelPitchRad).toFloat()
        val levelRollDeg = Math.toDegrees(levelRollRad).toFloat()

        // Upright horizon sighting angles (active when |uY| > |uZ|):
        val elevRad = atan2((-uZ).toDouble(), hXY.toDouble())
        val horizonElevDeg = Math.toDegrees(elevRad).toFloat()
        val uprightRollDeg = Math.toDegrees(atan2((-uX).toDouble(), kotlin.math.abs(uY).toDouble().coerceAtLeast(1e-4))).toFloat()
        val tabletopMode = kotlin.math.abs(uZ) >= kotlin.math.abs(uY)

        // Blend green horizon / spirit-level chord smoothly between spirit-level normal (near flat) and 3D sky normal (upright)
        val skyBlend = ((hXY - 0.35f) / 0.30f).coerceIn(0f, 1f)
        val lvlNx = kotlin.math.sin(levelRollRad).toFloat()
        val lvlNy = -kotlin.math.cos(levelRollRad).toFloat()
        val skyNx = if (hXY > 0.05f) (uX / hXY) else lvlNx
        val skyNy = if (hXY > 0.05f) (-uY / hXY) else lvlNy
        var nSkyX = lvlNx * (1f - skyBlend) + skyNx * skyBlend
        var nSkyY = lvlNy * (1f - skyBlend) + skyNy * skyBlend
        val nLen = hypot(nSkyX.toDouble(), nSkyY.toDouble()).toFloat().coerceAtLeast(1e-4f)
        nSkyX /= nLen
        nSkyY /= nLen
        val tHorizX = -nSkyY
        val tHorizY = nSkyX

        stroke.strokeWidth = 1.4f
        stroke.color = (theme.secondary and 0x00FFFFFF) or 0x90000000.toInt()
        c.drawCircle(midX, midY, ringR, stroke)

        val hSpan = ringR * 0.92f
        val chordRad = (if (tabletopMode) levelPitchRad else elevRad)
        val shiftPx = ((chordRad / (Math.PI * 0.5)).toFloat() * ringR * 0.68f).coerceIn(-ringR * 0.76f, ringR * 0.76f)
        val halfChord = sqrt(max(16f, hSpan * hSpan - shiftPx * shiftPx))
        val hx = midX - nSkyX * shiftPx
        val hy = midY - nSkyY * shiftPx
        stroke.strokeWidth = 1.6f
        stroke.color = (COLOR_GREEN_PEND and 0x00FFFFFF) or 0x88000000.toInt()
        c.drawLine(
            hx - tHorizX * halfChord,
            hy - tHorizY * halfChord,
            hx + tHorizX * halfChord,
            hy + tHorizY * halfChord,
            stroke,
        )

        text.textAlign = Paint.Align.CENTER
        val cardinals = arrayOf("N", "E", "S", "W")
        for (i in 0 until 4) {
            val ang = yawRad + Math.toRadians(90.0 * i - 90.0)
            val tx = midX + (cos(ang) * (ringR + 14f)).toFloat()
            val ty = midY + (sin(ang) * (ringR + 14f)).toFloat() + 5f
            text.textSize = (if (i == 0) 15f else 12.5f) * fs
            text.color = if (i == 0) COLOR_RED_FAIL else theme.muted
            c.drawText(cardinals[i], tx, ty, text)
        }

        val camDist = ringR * 3.6f

        for (i in 0 until 8) {
            // World cube vertices: wx = East (-/+), wy_ground = Down/Up (-/+ for ground face bit 2), wz = South/North (-/+)
            val wEast = if ((i and 1) == 0) -cubeHalf else cubeHalf
            val wUp = if ((i and 2) == 0) cubeHalf else -cubeHalf
            val wNorth = if ((i and 4) == 0) cubeHalf else -cubeHalf

            // Transform world vector into device screen coordinates via R^T * w:
            // Device +X = right, Device +Y = up on screen (Canvas Y is down -> -devY), Device +Z = out of screen toward viewer
            val devX = rMat[0] * wEast + rMat[3] * wNorth + rMat[6] * wUp
            val devY = rMat[1] * wEast + rMat[4] * wNorth + rMat[7] * wUp
            val devZ = rMat[2] * wEast + rMat[5] * wNorth + rMat[8] * wUp

            val depthZ = -devZ
            val persp = camDist / (camDist + depthZ).coerceAtLeast(48f)
            projX[i] = midX + devX * persp
            projY[i] = midY - devY * persp
        }

        val softCube = SenviaPreferences.softHomeSpecsCached
        stroke.strokeWidth = if (softCube) 1.75f else 2.1f
        for (e in CUBE_EDGES.indices step 2) {
            val a = CUBE_EDGES[e]
            val b = CUBE_EDGES[e + 1]
            val isGroundFace = ((a and 2) != 0) && ((b and 2) != 0)
            val edgeCol = if (isGroundFace) theme.accent else theme.primary
            stroke.color = if (softCube) ((edgeCol and 0x00FFFFFF) or 0xB8000000.toInt()) else edgeCol
            c.drawLine(projX[a], projY[a], projX[b], projY[b], stroke)
        }

        val northAng = yawRad - Math.PI / 2.0
        val nx = midX + (cos(northAng) * (ringR * 0.84f)).toFloat()
        val ny = midY + (sin(northAng) * (ringR * 0.84f)).toFloat()
        stroke.strokeWidth = if (softCube) 2.2f else 2.8f
        stroke.color = specRed(softCube)
        c.drawLine(midX, midY, nx, ny, stroke)
        fill.color = specRed(softCube)
        c.drawCircle(nx, ny, 5.0f, fill)

        val hdgInt = t.azimuthDeg.roundToInt() % 360
        val cardStr = headingCardinal(t.azimuthDeg)
        text.textAlign = Paint.Align.LEFT
        text.textSize = 14f * fs
        text.color = theme.primary
        val srcTag = if (t.hasPhysicalMagnetometer) "" else " [${t.headingSourceTag}]"
        val baroSuffix = if (t.pressureHpa > 300f) " • ${"%.0f".format(t.pressureHpa)}hPa" else ""
        c.drawText("HDG ${"%03d".format(hdgInt)}° $cardStr$srcTag$baroSuffix", bounds.left + 18f, bounds.top + 27f, text)

        text.textAlign = Paint.Align.RIGHT
        text.color = theme.accent
        val poseReadout = if (tabletopMode) {
            "LVL P${"%+d".format(levelPitchDeg.roundToInt())}°  R${"%+d".format(levelRollDeg.roundToInt())}°"
        } else {
            "PITCH ${"%+d".format(horizonElevDeg.roundToInt())}°  ROLL ${"%+d".format(uprightRollDeg.roundToInt())}°"
        }
        c.drawText(poseReadout, bounds.right - 18f, bounds.top + 27f, text)

        if (!SenviaPreferredAppsAndPermissionsManager.hasSeenDialerIntroCached) {
            // First-boot Help Icon (`?`) & Dialer Reveal Cue anchored directly on the Orientation Cube
            val helpR = 17.5f
            val helpCx = bounds.right - 28f
            val helpCy = bounds.bottom - 26f
            fill.color = 0xE608222B.toInt()
            c.drawCircle(helpCx, helpCy, helpR, fill)
            stroke.strokeWidth = 2.0f
            stroke.color = COLOR_YELLOW_FUNC
            c.drawCircle(helpCx, helpCy, helpR, stroke)
            stroke.strokeWidth = 1.1f
            stroke.color = (theme.primary and 0x00FFFFFF) or 0xAA000000.toInt()
            c.drawCircle(helpCx, helpCy, helpR + 4.5f, stroke)

            text.textAlign = Paint.Align.CENTER
            text.letterSpacing = 0f
            text.textSize = 18.5f * fs
            text.color = COLOR_YELLOW_FUNC
            c.drawText("?", helpCx, helpCy + 6.5f * fs, text)

            // Compact callout pill pointing to the cube touch zone on first boot
            val pillRight = helpCx - helpR - 8f
            val pillLeft = (bounds.left + 16f).coerceAtMost(pillRight - 90f)
            tmpRect.set(pillLeft, helpCy - 14.5f, pillRight, helpCy + 14.5f)
            fill.color = 0xDD071C24.toInt()
            c.drawRoundRect(tmpRect, 11f, 11f, fill)
            stroke.strokeWidth = 1.4f
            stroke.color = (COLOR_YELLOW_FUNC and 0x00FFFFFF) or 0xCC000000.toInt()
            c.drawRoundRect(tmpRect, 11f, 11f, stroke)
            text.letterSpacing = 0.04f
            text.textSize = 11.8f * fs
            text.color = COLOR_YELLOW_FUNC
            c.drawText("PRESS CUBE • REVEAL DIALER", tmpRect.centerX(), helpCy + 4.2f * fs, text)
        } else {
            text.textAlign = Paint.Align.CENTER
            text.letterSpacing = 0.06f
            text.textSize = if (!t.hasPhysicalMagnetometer) 12.6f * fs else 14f * fs
            text.color = theme.text
            val footerText = if (!t.hasPhysicalMagnetometer) {
                "TAP CUBE TO ALIGN N/E/S/W • TARE 0°"
            } else {
                localizedLabel(label)
            }
            c.drawText(footerText, midX, bounds.bottom - 15f, text)
        }
        text.letterSpacing = 0f
        text.textAlign = Paint.Align.LEFT
        path.reset()
    }

    private fun headingCardinal(deg: Float): String {
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val idx = (((deg + 22.5f) % 360f) / 45f).toInt().coerceIn(0, 7)
        return dirs[idx]
    }

    private fun drawLauncher(
        c: Canvas,
        t: SenviaTelemetry,
        theme: SenviaConfig.Theme,
        cornerRadius: Float,
        stroke: Paint,
        fill: Paint,
        text: Paint,
        fs: Float,
    ) {
        val scalar = readScalarPermille(t)
        val active = scalar >= 1000
        val loading = scalar in 400..999

        val dotColor = when {
            source == SenviaSourceId.LLM_STATE && t.llmFailed -> COLOR_RED_FAIL
            loading -> COLOR_BLUE_LOAD
            active -> COLOR_YELLOW_FUNC
            else -> COLOR_GREEN_PEND
        }
        val borderColor = if (active) theme.primary else theme.secondary
        val pillR = (cornerRadius * 1.15f).coerceAtMost(bounds.height() * 0.48f)

        if (active) {
            fill.color = (theme.primary and 0x00FFFFFF) or 0x16000000
            c.drawRoundRect(bounds, pillR, pillR, fill)
        }

        stroke.strokeWidth = 2.0f
        stroke.color = borderColor
        c.drawRoundRect(bounds, pillR, pillR, stroke)

        fill.color = (dotColor and 0x00FFFFFF) or 0x40000000
        c.drawCircle(bounds.left + 20f, bounds.centerY(), 9.5f, fill)
        fill.color = dotColor
        c.drawCircle(bounds.left + 20f, bounds.centerY(), 4.8f, fill)

        val dispLabel = localizedLabel(label)
        val baseTextPx = 16f * fs
        text.letterSpacing = if (fs > 1.15f) 0.01f else 0.03f
        text.textSize = baseTextPx
        text.color = theme.text
        val textStartX = bounds.left + 33f
        val availW = (bounds.right - 8f - textStartX).coerceAtLeast(32f)
        val measuredW = text.measureText(dispLabel)
        if (measuredW > availW) {
            text.textSize = (baseTextPx * (availW / measuredW) * 0.96f).coerceAtLeast(10f)
        }
        val fm = text.fontMetrics
        val textBaseY = bounds.centerY() - (fm.ascent + fm.descent) * 0.5f
        c.drawText(dispLabel, textStartX, textBaseY, text)
        text.letterSpacing = 0f
    }

    private fun polygonPath(path: Path, cx: Float, cy: Float, r: Float, sides: Int) {
        path.reset()
        for (i in 0 until sides) {
            val a = Math.toRadians(60.0 * i - 90.0)
            val px = cx + (cos(a) * r).toFloat()
            val py = cy + (sin(a) * r).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
    }

    companion object {
        private const val COLOR_YELLOW_FUNC: Int = 0xFFFACC15.toInt()
        private const val COLOR_GREEN_PEND: Int = 0xFF22C55E.toInt()
        private const val COLOR_BLUE_LOAD: Int = 0xFF38BDF8.toInt()
        private const val COLOR_RED_FAIL: Int = 0xFFEF4444.toInt()

        private const val SOFT_YELLOW_FUNC: Int = 0xFFBFA168.toInt()
        private const val SOFT_GREEN_PEND: Int = 0xFF609976.toInt()
        private const val SOFT_BLUE_LOAD: Int = 0xFF658DA8.toInt()
        private const val SOFT_RED_FAIL: Int = 0xFFB36B6B.toInt()

        private fun specYellow(soft: Boolean): Int = if (soft) SOFT_YELLOW_FUNC else COLOR_YELLOW_FUNC
        private fun specGreen(soft: Boolean): Int = if (soft) SOFT_GREEN_PEND else COLOR_GREEN_PEND
        private fun specBlue(soft: Boolean): Int = if (soft) SOFT_BLUE_LOAD else COLOR_BLUE_LOAD
        private fun specRed(soft: Boolean): Int = if (soft) SOFT_RED_FAIL else COLOR_RED_FAIL

        private fun softenSpecOpaque(rgb: Int, scalePct: Int): Int {
            val r = (((rgb ushr 16) and 0xFF) * scalePct / 100).coerceIn(0, 255)
            val g = (((rgb ushr 8) and 0xFF) * scalePct / 100).coerceIn(0, 255)
            val b = ((rgb and 0xFF) * scalePct / 100).coerceIn(0, 255)
            return 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
        }

        private val CUBE_EDGES = intArrayOf(
            0, 1, 1, 3, 3, 2, 2, 0,
            4, 5, 5, 7, 7, 6, 6, 4,
            0, 4, 1, 5, 2, 6, 3, 7,
        )
    }
}
