package com.senvia.workspace.shell

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.CornerPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.telecom.Call
import com.senvia.workspace.R
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaPreferredAppsAndPermissionsManager
import com.senvia.workspace.ui.SenviaThemePreset
import com.senvia.workspace.keypad.KeypadAlphabetEngine
import com.senvia.workspace.keypad.SenviaInCallService
import com.senvia.workspace.keypad.SenviaScientificCalculator
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class SenviaRenderer(private val appContext: Context? = null) {

    data class ViewportTransform(
        val scale: Float,
        val dx: Float,
        val dy: Float,
        val isLandscape: Boolean = false,
        val logicalWidth: Float = 720f,
        val logicalHeight: Float = 1612f,
    )

    private val backdropBitmap: Bitmap? = runCatching {
        appContext?.resources?.let { BitmapFactory.decodeResource(it, R.drawable.senvia_shell_backdrop) }
    }.getOrNull()

    private var baseBitmap: Bitmap? = null
    private var baseWidth = 0
    private var baseHeight = 0
    private var baseGeneration = -1L
    @Volatile private var lockedSafeTopPx: Int = 0
    @Volatile private var lockedSafeBottomPx: Int = 0
    private var lastBaseSafeTopPx: Int = -1
    private var lastBaseSafeBottomPx: Int = -1

    fun lockSafeViewportBounds(safeTopPx: Int, safeBottomPx: Int) {
        if (safeBottomPx <= safeTopPx + 120) return
        if (lockedSafeTopPx != safeTopPx || lockedSafeBottomPx != safeBottomPx) {
            lockedSafeTopPx = safeTopPx
            lockedSafeBottomPx = safeBottomPx
            baseGeneration = -1L
        }
    }

    @Volatile var keypadSlideProgress: Float = 0f
    @Volatile var keypadDefaultPhoneActive: Boolean = false
    @Volatile var keypadDigits: String = ""
    @Volatile var keypadMode: KeypadAlphabetEngine.InputMode = KeypadAlphabetEngine.InputMode.DIAL_123
    @Volatile var keypadCase: KeypadAlphabetEngine.CaseState = KeypadAlphabetEngine.CaseState.SENTENCE
    @Volatile var keypadPreviewHint: String = ""
    @Volatile var keypadCalcActive: Boolean = false

    private var lastRenderedSlide: Float = 0f
    private var lastRenderedDigits: String = ""
    private var lastRenderedMode: KeypadAlphabetEngine.InputMode = KeypadAlphabetEngine.InputMode.DIAL_123
    private var lastRenderedPreview: String = ""
    private var lastRenderedCalcActive: Boolean = false
    private var lastRenderedCalcSig: String = ""
    private var lastRenderedHazard: Int = 0
    private var lastRenderedCallState: Int = -1
    private var lastRenderedCpuLanes: Boolean = true
    private var lastRenderedDecThreads: Int = -1
    private var lastRenderedBatThreads: Int = -1
    private var lastRenderedNatureMod: Boolean = false
    private var lastRenderedSoftSpecs: Boolean = false
    private var lastRenderedLangCode: String = "en"

    var lastInvalidation: Invalidation = Invalidation(false, SenviaReason.NONE, 0L, 0L)
        private set

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val hexRoundedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.2f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        pathEffect = CornerPathEffect(16f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
        alpha = 215
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = 22f
    }
    private val scratchPath = Path()
    private val frameRect = RectF()
    private val insetRect = RectF()
    private val keyRect = RectF()

    fun computeViewport(surfaceW: Int, surfaceH: Int, snap: SenviaConfig.Snapshot): ViewportTransform {
        val isLand = surfaceW > surfaceH
        val lw = if (isLand) LAND_DESIGN_W else snap.designWidth
        val lh = if (isLand) LAND_DESIGN_H else snap.designHeight
        val topBound = lockedSafeTopPx.coerceIn(0, (surfaceH / 8).coerceAtLeast(0))
        val botBound = if (lockedSafeBottomPx >= (surfaceH * 85) / 100 && lockedSafeBottomPx > topBound + 120) {
            lockedSafeBottomPx.coerceAtMost(surfaceH)
        } else {
            surfaceH
        }
        val usableH = (botBound - topBound).coerceAtLeast(120)
        val sx = surfaceW / lw
        val sy = usableH / lh
        val s = min(sx, sy)
        val dx = (surfaceW - lw * s) * 0.5f
        val dy = topBound + (usableH - lh * s) * 0.5f
        return ViewportTransform(s, dx, dy, isLand, lw, lh)
    }

    fun toCanonicalDesignPoint(
        xPx: Float,
        yPx: Float,
        surfaceWidth: Int,
        surfaceHeight: Int,
        snapshot: SenviaConfig.Snapshot,
    ): Pair<Float, Float>? {
        if (surfaceWidth <= 0 || surfaceHeight <= 0) return null
        val vp = computeViewport(surfaceWidth, surfaceHeight, snapshot)
        if (vp.scale <= 0f) return null
        val lx = (xPx - vp.dx) / vp.scale
        val ly = (yPx - vp.dy) / vp.scale
        return if (!vp.isLandscape) {
            lx to ly
        } else if (lx < LAND_SPLIT_X) {
            (lx - LAND_LEFT_DX) to (ly - LAND_LEFT_DY).coerceAtMost(LOWER_DECK_TOP_Y - 1f)
        } else {
            (lx - LAND_RIGHT_DX) to (ly - LAND_RIGHT_DY).coerceAtLeast(LOWER_DECK_TOP_Y)
        }
    }

    fun evaluateInvalidation(
        snapshot: SenviaConfig.Snapshot,
        telemetry: SenviaTelemetry,
        extraReasons: Int,
    ): Invalidation {
        var mask = extraReasons
        if (snapshot.generation != baseGeneration) {
            mask = mask or SenviaReason.CONFIG
        }
        val natureActive = appContext?.let { SenviaPreferences.natureModifierEnabled(it) } ?: false
        val softSpecsActive = appContext?.let { SenviaPreferences.softHomeSpecsDisplay(it) } ?: false
        val curLang = appContext?.let { com.senvia.workspace.config.SenviaLocaleManager.effectiveLanguageCode(it) } ?: "en"
        if (natureActive != lastRenderedNatureMod || softSpecsActive != lastRenderedSoftSpecs || curLang != lastRenderedLangCode) {
            mask = mask or SenviaReason.CONFIG or SenviaReason.FORCE_REDRAW
            if (curLang != lastRenderedLangCode) {
                baseGeneration = -1L
            }
        } else if (natureActive && (extraReasons and SenviaReason.IDLE_TICK) != 0) {
            mask = mask or SenviaReason.IDLE_TICK
        }
        val callState = SenviaInCallService.callStateOf(SenviaInCallService.activeCall)
        val calcSig = if (keypadCalcActive) SenviaScientificCalculator.stateSignature() else ""
        if (abs(keypadSlideProgress - lastRenderedSlide) > 0.001f ||
            keypadDigits != lastRenderedDigits ||
            keypadMode != lastRenderedMode ||
            keypadPreviewHint != lastRenderedPreview ||
            keypadCalcActive != lastRenderedCalcActive ||
            calcSig != lastRenderedCalcSig ||
            callState != lastRenderedCallState
        ) {
            mask = mask or SenviaReason.TOUCH
        }
        if (telemetry.earHazardCode != lastRenderedHazard) {
            mask = mask or SenviaReason.AUDIO
        }
        if (telemetry.cpuLanesMode != lastRenderedCpuLanes ||
            telemetry.llmDecodeThreads != lastRenderedDecThreads ||
            telemetry.llmBatchThreads != lastRenderedBatThreads
        ) {
            mask = mask or SenviaReason.SAMPLES or SenviaReason.TOUCH
        }
        for (node in snapshot.nodes) {
            mask = mask or node.consumeDirtyBit(telemetry)
        }
        val result = Invalidation(
            changed = mask != SenviaReason.NONE,
            reasonMask = mask,
            configGeneration = snapshot.generation,
            telemetryRevisionSum = telemetry.revisionSum(),
        )
        lastInvalidation = result
        return result
    }

    fun invalidateAll(snapshot: SenviaConfig.Snapshot) {
        baseGeneration = -1L
        for (node in snapshot.nodes) {
            node.resetRevision()
        }
    }

    fun render(
        canvas: Canvas,
        surfaceWidth: Int,
        surfaceHeight: Int,
        snapshot: SenviaConfig.Snapshot,
        telemetry: SenviaTelemetry,
    ) {
        if (surfaceWidth <= 0 || surfaceHeight <= 0) return
        ensureBase(surfaceWidth, surfaceHeight, snapshot)
        baseBitmap?.let { canvas.drawBitmap(it, 0f, 0f, null) }

        val slide = keypadSlideProgress.coerceIn(0f, 1f)
        val eased = slide * slide * (3f - 2f * slide)
        lastRenderedSlide = slide
        lastRenderedDigits = keypadDigits
        lastRenderedMode = keypadMode
        lastRenderedPreview = keypadPreviewHint
        lastRenderedCalcActive = keypadCalcActive
        lastRenderedCalcSig = if (keypadCalcActive) SenviaScientificCalculator.stateSignature() else ""
        lastRenderedHazard = telemetry.earHazardCode
        lastRenderedCallState = SenviaInCallService.callStateOf(SenviaInCallService.activeCall)
        lastRenderedCpuLanes = telemetry.cpuLanesMode
        lastRenderedDecThreads = telemetry.llmDecodeThreads
        lastRenderedBatThreads = telemetry.llmBatchThreads

        val vp = computeViewport(surfaceWidth, surfaceHeight, snapshot)
        canvas.save()
        canvas.translate(vp.dx, vp.dy)
        canvas.scale(vp.scale, vp.scale)
        val theme = snapshot.theme
        val cornerR = snapshot.cornerRadius
        val fontScale = appContext?.let { SenviaPreferences.fontScale(it) } ?: 1.0f
        textPaint.typeface = appContext?.let { SenviaPreferences.activeTypeface(it) } ?: Typeface.MONOSPACE

        val isLand = vp.isLandscape
        val upDx = if (isLand) LAND_LEFT_DX else 0f
        val upDy = if (isLand) LAND_LEFT_DY else 0f
        val loDx = if (isLand) LAND_RIGHT_DX else 0f
        val loDy = if (isLand) LAND_RIGHT_DY else 0f

        // 1. Render Upper Deck (Portrait top / Landscape Left Cockpit Pane: Hex Core + 8 Launcher Tiles)
        val langCodeNow = appContext?.let { com.senvia.workspace.config.SenviaLocaleManager.effectiveLanguageCode(it) } ?: "en"
        canvas.save()
        canvas.translate(upDx, upDy)
        for (node in snapshot.nodes) {
            if (node.radius > 0f || node.bounds.top < LOWER_DECK_TOP_Y) {
                node.activeUiLangCode = langCodeNow
                node.draw(
                    canvas = canvas,
                    telemetry = telemetry,
                    theme = theme,
                    cornerRadius = cornerR,
                    strokePaint = strokePaint,
                    hexPaint = hexRoundedPaint,
                    fillPaint = fillPaint,
                    textPaint = textPaint,
                    fontScale = fontScale,
                    scratchPath = scratchPath,
                )
            }
        }
        canvas.restore()

        // 2. Render Sliding Lower Deck (Portrait bottom / Landscape Right Cockpit Pane: Telemetry <-> Phone & Scientific Calc)
        canvas.save()
        if (isLand) {
            canvas.clipRect(LAND_SPLIT_X + 6f, 16f, LAND_DESIGN_W - 18f, LAND_DESIGN_H - 16f)
        } else {
            canvas.clipRect(22f, LOWER_DECK_TOP_Y, snapshot.designWidth - 22f, snapshot.designHeight - 26f)
        }

        if (slide < 0.999f) {
            canvas.save()
            canvas.translate(loDx, loDy - SLIDE_SPAN_Y * eased)
            for (node in snapshot.nodes) {
                if (node.radius <= 0f && node.bounds.top >= LOWER_DECK_TOP_Y) {
                    node.activeUiLangCode = langCodeNow
                    drawNodeCardFrame(canvas, node.bounds, node.type == SenviaNodeType.LAUNCHER, cornerR, theme)
                    node.draw(
                        canvas = canvas,
                        telemetry = telemetry,
                        theme = theme,
                        cornerRadius = cornerR,
                        strokePaint = strokePaint,
                        hexPaint = hexRoundedPaint,
                        fillPaint = fillPaint,
                        textPaint = textPaint,
                        fontScale = fontScale,
                        scratchPath = scratchPath,
                    )
                }
            }
            canvas.restore()
        }

        if (slide > 0.001f) {
            canvas.save()
            canvas.translate(loDx, loDy + SLIDE_SPAN_Y * (1f - eased))
            if (keypadCalcActive) {
                drawScientificCalculator(canvas, theme, cornerR, fontScale)
            } else {
                drawNumericKeypad(canvas, theme, cornerR, fontScale)
            }
            canvas.restore()
        }
        canvas.restore()

        // Subtle discoverability hint along lower bezel
        if (slide < 0.05f) {
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.textSize = 11.2f * fontScale
            textPaint.color = (theme.muted and 0x00FFFFFF) or 0xAA000000.toInt()
            val hx = if (isLand) (360f + LAND_LEFT_DX) else 360f
            val hy = if (isLand) (LAND_DESIGN_H - 30f) else 1584f
            canvas.drawText("HOLD CUBE 0.5S + SWIPE UP FOR PHONE & SCIENTIFIC CALC", hx, hy, textPaint)
            textPaint.textAlign = Paint.Align.LEFT
        }

        // 3. Living Canopy Botanical Nature Modifier (Vines, Small Wildflowers & Autonomous AI Birds)
        val natureOn = appContext?.let { SenviaPreferences.natureModifierEnabled(it) } ?: false
        val softSpecsOn = appContext?.let { SenviaPreferences.softHomeSpecsDisplay(it) } ?: false
        val isDuskTheme = appContext?.let { SenviaPreferences.themePreset(it) == SenviaThemePreset.AFTER_DUSK } ?: false
        lastRenderedNatureMod = natureOn
        lastRenderedSoftSpecs = softSpecsOn
        lastRenderedLangCode = appContext?.let { com.senvia.workspace.config.SenviaLocaleManager.effectiveLanguageCode(it) } ?: "en"
        if (natureOn) {
            val flStyle = appContext?.let { SenviaPreferences.natureFlowerStyle(it) } ?: SenviaPreferences.FLOWER_STYLE_WILDFLOWER
            val bCount = appContext?.let {
                if (SenviaPreferences.aiBirdsEnabled(it)) SenviaPreferences.natureBirdCount(it) else 0
            } ?: 0
            LivingCanopyNatureEngine.renderCanopyNatureLayer(
                canvas = canvas,
                isLandscape = isLand,
                lowerDeckSlideOffsetPx = -SLIDE_SPAN_Y * eased,
                keypadSlideProgress = slide,
                flowerStyle = flStyle,
                birdCount = bCount,
                duskMode = isDuskTheme || softSpecsOn,
                telemetry = telemetry,
            )
        }

        // 4. Acoustic Danger Awareness Overlay
        if (telemetry.earHazardCode >= 2) {
            drawAcousticDangerOverlay(canvas, snapshot, vp, telemetry, fontScale)
        }

        // 5. Subtle vintage CRT scanlines & faint phosphor bezel for Retro Amber/Green themes
        val activeThemePreset = appContext?.let { SenviaPreferences.themePreset(it) }
        if (activeThemePreset != null && activeThemePreset.isRetroComputerCrt) {
            val prevColor = strokePaint.color
            val prevStroke = strokePaint.strokeWidth
            strokePaint.style = Paint.Style.STROKE
            strokePaint.strokeWidth = 1.0f
            strokePaint.color = 0x24000000
            val scanStep = 4.0f
            var scanY = 0f
            while (scanY < surfaceHeight.toFloat()) {
                canvas.drawLine(0f, scanY, surfaceWidth.toFloat(), scanY, strokePaint)
                scanY += scanStep
            }
            strokePaint.strokeWidth = 2.0f
            strokePaint.color = (theme.primary and 0x00FFFFFF) or 0x30000000
            canvas.drawRect(1f, 1f, surfaceWidth.toFloat() - 1f, surfaceHeight.toFloat() - 1f, strokePaint)
            strokePaint.color = prevColor
            strokePaint.strokeWidth = prevStroke
        }

        canvas.restore()
    }

    fun getOrientationCubeScreenBounds(
        surfaceWidth: Int,
        surfaceHeight: Int,
        snapshot: SenviaConfig.Snapshot,
        outRect: RectF,
    ): Boolean {
        if (surfaceWidth <= 0 || surfaceHeight <= 0) return false
        val cubeNode = snapshot.nodes.firstOrNull { it.type == SenviaNodeType.INTEGRITY } ?: return false
        val vp = computeViewport(surfaceWidth, surfaceHeight, snapshot)
        if (vp.scale <= 0f) return false
        val isLower = cubeNode.radius <= 0f && cubeNode.bounds.top >= LOWER_DECK_TOP_Y
        val offX = if (!vp.isLandscape) 0f else if (isLower) LAND_RIGHT_DX else LAND_LEFT_DX
        val offY = if (!vp.isLandscape) 0f else if (isLower) LAND_RIGHT_DY else LAND_LEFT_DY
        outRect.set(
            vp.dx + (cubeNode.bounds.left + offX) * vp.scale,
            vp.dy + (cubeNode.bounds.top + offY) * vp.scale,
            vp.dx + (cubeNode.bounds.right + offX) * vp.scale,
            vp.dy + (cubeNode.bounds.bottom + offY) * vp.scale,
        )
        return outRect.width() > 8f && outRect.height() > 8f
    }

    fun hitFirstBootOrientationCubeHelp(
        xPx: Float,
        yPx: Float,
        surfaceWidth: Int,
        surfaceHeight: Int,
        snapshot: SenviaConfig.Snapshot,
    ): Boolean {
        if (keypadSlideProgress >= 0.25f) return false
        val (dx, dy) = toCanonicalDesignPoint(xPx, yPx, surfaceWidth, surfaceHeight, snapshot) ?: return false
        return snapshot.nodes.any { n -> n.hitFirstBootCubeDialerHelp(dx, dy) }
    }

    fun hit(
        xPx: Float,
        yPx: Float,
        surfaceWidth: Int,
        surfaceHeight: Int,
        snapshot: SenviaConfig.Snapshot,
    ): Node? {
        val (dx, dy) = toCanonicalDesignPoint(xPx, yPx, surfaceWidth, surfaceHeight, snapshot) ?: return null
        val allowLowerDeck = keypadSlideProgress < 0.25f
        return snapshot.nodes.lastOrNull { n ->
            n.isInteractive && (allowLowerDeck || n.radius > 0f || n.bounds.top < LOWER_DECK_TOP_Y) && n.hit(dx, dy)
        }
    }

    fun isLowerDeckTouch(
        xPx: Float,
        yPx: Float,
        surfaceWidth: Int,
        surfaceHeight: Int,
        snapshot: SenviaConfig.Snapshot,
    ): Boolean {
        val (_, dy) = toCanonicalDesignPoint(xPx, yPx, surfaceWidth, surfaceHeight, snapshot) ?: return false
        return dy >= LOWER_DECK_TOP_Y
    }

    fun hitHazardBanner(
        xPx: Float,
        yPx: Float,
        surfaceWidth: Int,
        surfaceHeight: Int,
        snapshot: SenviaConfig.Snapshot,
        telemetry: SenviaTelemetry,
    ): Boolean {
        if (telemetry.earHazardCode < 2 || surfaceWidth <= 0 || surfaceHeight <= 0) return false
        val vp = computeViewport(surfaceWidth, surfaceHeight, snapshot)
        if (vp.scale <= 0f) return false
        val lx = (xPx - vp.dx) / vp.scale
        val ly = (yPx - vp.dy) / vp.scale
        return if (vp.isLandscape) {
            lx in 390f..1090f && ly in 24f..92f
        } else {
            lx in 32f..688f && ly in 30f..98f
        }
    }

    fun hitKeypadToken(
        xPx: Float,
        yPx: Float,
        surfaceWidth: Int,
        surfaceHeight: Int,
        snapshot: SenviaConfig.Snapshot,
    ): String? {
        if (keypadSlideProgress < 0.75f || surfaceWidth <= 0 || surfaceHeight <= 0) return null
        val (dx, dy) = toCanonicalDesignPoint(xPx, yPx, surfaceWidth, surfaceHeight, snapshot) ?: return null
        if (dy < LOWER_DECK_TOP_Y) return null

        if (keypadCalcActive) {
            return hitScientificCalculatorToken(dx, dy)
        }

        // Readout bar [?] INTRO/ROLES, MODE, CLR/END & DEL buttons
        if (dy in 752f..834f) {
            if (dx in 344f..398f) return "INTRO"
            if (dx in 402f..490f) return "MODE"
            if (dx in 494f..584f) return "CLR"
            if (dx in 588f..684f) return "DEL"
            if (dx in 42f..340f && keypadDigits.isEmpty() && keypadPreviewHint.isEmpty()) return "INTRO"
            return null
        }

        // 4 x 3 Digit & Alphabet Grid (y = 848..1444)
        val colW = 208f
        val gapX = 12f
        val rowH = 138f
        val gapY = 13f
        for (r in 0 until 4) {
            val top = 848f + r * (rowH + gapY)
            val bot = top + rowH
            if (dy in top..bot) {
                for (c in 0 until 3) {
                    val left = 36f + c * (colW + gapX)
                    val right = left + colW
                    if (dx in left..right) {
                        return KEY_TOKENS[r * 3 + c]
                    }
                }
            }
        }

        // Bottom Action Row (y = 1456..1568): SPECS v | CALL | SMS | CALC fx (Modifier)
        if (dy in 1456f..1568f) {
            if (dx in 36f..190f) return "CLOSE"
            if (dx in 198f..350f) return "DIAL"
            if (dx in 368f..520f) return "SMS"
            if (dx in 524f..684f) return "CALC_MOD"
        }
        return null
    }

    private fun hitScientificCalculatorToken(dx: Float, dy: Float): String? {
        // 1. Readout Display Header Controls (y = 750..856)
        if (dy in 750f..856f) {
            if (dy <= 804f) {
                if (dx in 424f..512f) return "CALC_DEG"
                if (dx in 516f..596f) return "CALC_AC"
                if (dx in 600f..684f) return "CALC_DEL"
            }
            if (dx in 36f..420f && dy in 796f..856f) return "CALC_COPY"
            return null
        }

        // 2. 4 x 6 Scientific Function Matrix (y = 866..1132)
        val sciRows = SenviaScientificCalculator.sciMatrixRows()
        val sciW = 103f
        val sciGapX = 6f
        val sciH = 62f
        val sciGapY = 6f
        for (r in 0 until 4) {
            val top = 866f + r * (sciH + sciGapY)
            val bot = top + sciH
            if (dy in top..bot) {
                for (c in 0 until 6) {
                    val left = 36f + c * (sciW + sciGapX)
                    val right = left + sciW
                    if (dx in left..right) {
                        return sciRows[r][c].token
                    }
                }
            }
        }

        // 3. 4 x 4 Numeric & Arithmetic Grid (y = 1142..1444)
        val numRows = SenviaScientificCalculator.NUMERIC_PAD_ROWS
        val numW = 156f
        val numGapX = 8f
        val numH = 71f
        val numGapY = 6f
        for (r in 0 until 4) {
            val top = 1142f + r * (numH + numGapY)
            val bot = top + numH
            if (dy in top..bot) {
                for (c in 0 until 4) {
                    val left = 36f + c * (numW + numGapX)
                    val right = left + numW
                    if (dx in left..right) {
                        return numRows[r][c].first
                    }
                }
            }
        }

        // 4. Bottom Action & Modifier Row (y = 1456..1566): SPECS v | ANS | = | PHONE
        if (dy in 1456f..1566f) {
            if (dx in 36f..184f) return "CLOSE"
            if (dx in 192f..326f) return "CALC_ANS"
            if (dx in 334f..518f) return "CALC_EQ"
            if (dx in 526f..684f) return "CALC_MOD"
        }
        return null
    }

    fun release() {
        baseBitmap?.recycle()
        baseBitmap = null
        baseWidth = 0
        baseHeight = 0
        baseGeneration = -1L
    }

    private fun ensureBase(width: Int, height: Int, snapshot: SenviaConfig.Snapshot) {
        val curTop = lockedSafeTopPx
        val curBot = lockedSafeBottomPx
        if (baseBitmap != null &&
            baseWidth == width &&
            baseHeight == height &&
            baseGeneration == snapshot.generation &&
            lastBaseSafeTopPx == curTop &&
            lastBaseSafeBottomPx == curBot
        ) {
            return
        }
        baseBitmap?.recycle()
        baseWidth = width
        baseHeight = height
        baseGeneration = snapshot.generation
        lastBaseSafeTopPx = curTop
        lastBaseSafeBottomPx = curBot

        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bgCol = snapshot.theme.background
        val bgTrans = bgCol and 0x00FFFFFF
        c.drawColor(bgCol)

        val dstTop = curTop.coerceIn(0, (height / 8).coerceAtLeast(0))
        val dstBot = if (curBot >= (height * 85) / 100 && curBot > dstTop + 120) curBot.coerceAtMost(height) else height
        val dstH = (dstBot - dstTop).coerceAtLeast(1)
        val vp = computeViewport(width, height, snapshot)

        if (!vp.isLandscape) {
            backdropBitmap?.let { bg ->
                // Isotropic 1:1 aspect-preserving Portrait backdrop (CENTER_CROP) — zero horizontal or vertical squish!
                val bgW = bg.width.coerceAtLeast(1).toFloat()
                val bgH = bg.height.coerceAtLeast(1).toFloat()
                val isoPortraitScale = max(width.toFloat() / bgW, dstH.toFloat() / bgH)
                val drawW = bgW * isoPortraitScale
                val drawH = bgH * isoPortraitScale
                val drawL = (width.toFloat() - drawW) * 0.5f
                val drawT = dstTop.toFloat() + (dstH.toFloat() - drawH) * 0.18f
                frameRect.set(drawL, drawT, drawL + drawW, drawT + drawH)
                c.save()
                c.clipRect(0, dstTop, width, dstBot)
                c.drawBitmap(bg, null, frameRect, bitmapPaint)
                c.restore()

                // Suppress baked "Senvia OS / COGNITIVE ARCHITECTURE" watermark & sub-cards in the
                // middle band (0.405..0.805) + bottom baked caption (0.925..1.0) so it never collides
                // with live launcher pills, CPU•LANES / CPU•OVLY border, or SENVIA footer text.
                val wmTop = dstTop + dstH * 0.405f
                val wmBot = dstTop + dstH * 0.825f
                fillPaint.color = 0xFFFFFFFF.toInt()
                fillPaint.shader = LinearGradient(
                    0f, wmTop, 0f, wmBot,
                    intArrayOf(bgTrans, bgCol, bgCol, bgTrans),
                    floatArrayOf(0f, 0.04f, 0.92f, 1f),
                    Shader.TileMode.CLAMP,
                )
                c.drawRect(0f, wmTop, width.toFloat(), wmBot, fillPaint)
                fillPaint.shader = null

                val footTop = dstTop + dstH * 0.925f
                fillPaint.color = 0xFFFFFFFF.toInt()
                fillPaint.shader = LinearGradient(
                    0f, footTop, 0f, height.toFloat(),
                    bgTrans, bgCol,
                    Shader.TileMode.CLAMP,
                )
                c.drawRect(0f, footTop, width.toFloat(), height.toFloat(), fillPaint)
                fillPaint.shader = null
            }
        }

        c.save()
        c.translate(vp.dx, vp.dy)
        c.scale(vp.scale, vp.scale)
        if (vp.isLandscape) {
            backdropBitmap?.let { bg ->
                drawLandscapeDualDeckBackdropIsotropic(c, bg, snapshot, bgCol, bgTrans)
            }
        }
        drawBase(c, snapshot, vp.isLandscape)
        c.restore()
        baseBitmap = bmp
    }

    private fun drawLandscapeDualDeckBackdropIsotropic(
        c: Canvas,
        bg: Bitmap,
        snapshot: SenviaConfig.Snapshot,
        bgCol: Int,
        bgTrans: Int,
    ) {
        val bgW = bg.width.coerceAtLeast(1)
        val bgH = bg.height.coerceAtLeast(1)
        // Strict 1:1 uniform scale matching canonical 720-px deck width (aspectX == aspectY, zero horizontal squish!)
        val isoScale = snapshot.designWidth / bgW.toFloat()

        // 1. Left Widescreen Pane (0..LAND_SPLIT_X): Upper Hexagonal Brain Circuit Medallion (free of baked middle text)
        val hexSrcTop = (bgH * 0.015f).toInt().coerceIn(0, bgH - 1)
        val hexSrcBot = (bgH * 0.402f).toInt().coerceIn(hexSrcTop + 1, bgH)
        val hexSrcRect = Rect(0, hexSrcTop, bgW, hexSrcBot)
        val hexDstH = (hexSrcBot - hexSrcTop) * isoScale
        val hexDstTop = LAND_LEFT_DY + hexSrcTop * isoScale
        val hexDstBot = hexDstTop + hexDstH
        frameRect.set(LAND_LEFT_DX, hexDstTop, LAND_LEFT_DX + bgW * isoScale, hexDstBot)

        c.save()
        c.clipRect(0f, 0f, LAND_SPLIT_X - 4f, LAND_DESIGN_H)
        c.drawBitmap(bg, hexSrcRect, frameRect, bitmapPaint)
        // Soft bottom & right seam feathering into bgCol
        val leftFadeTop = hexDstBot - 68f
        fillPaint.color = 0xFFFFFFFF.toInt()
        fillPaint.shader = LinearGradient(
            0f, leftFadeTop, 0f, hexDstBot + 4f,
            bgTrans, bgCol,
            Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, leftFadeTop, LAND_SPLIT_X, hexDstBot + 6f, fillPaint)
        fillPaint.shader = null
        c.restore()

        // 2. Right Widescreen Pane (LAND_SPLIT_X..LAND_DESIGN_W): Lower 3D Hexagonal Wireframe Medallion behind 3D Horizon Cube
        val cubeSrcTop = (bgH * 0.772f).toInt().coerceIn(0, bgH - 1)
        val cubeSrcBot = (bgH * 0.926f).toInt().coerceIn(cubeSrcTop + 1, bgH)
        val cubeSrcRect = Rect(0, cubeSrcTop, bgW, cubeSrcBot)
        val cubePortraitTop = cubeSrcTop * (snapshot.designHeight / bgH.toFloat())
        val cubeDstTop = LAND_RIGHT_DY + cubePortraitTop
        val cubeDstH = (cubeSrcBot - cubeSrcTop) * isoScale
        val cubeDstBot = cubeDstTop + cubeDstH
        frameRect.set(LAND_RIGHT_DX, cubeDstTop, LAND_RIGHT_DX + bgW * isoScale, cubeDstBot)

        c.save()
        c.clipRect(LAND_SPLIT_X + 4f, 0f, LAND_DESIGN_W, LAND_DESIGN_H)
        c.drawBitmap(bg, cubeSrcRect, frameRect, bitmapPaint)
        val rightTopFadeBot = cubeDstTop + 44f
        fillPaint.color = 0xFFFFFFFF.toInt()
        fillPaint.shader = LinearGradient(
            0f, cubeDstTop - 4f, 0f, rightTopFadeBot,
            bgCol, bgTrans,
            Shader.TileMode.CLAMP,
        )
        c.drawRect(LAND_SPLIT_X, cubeDstTop - 6f, LAND_DESIGN_W, rightTopFadeBot, fillPaint)
        fillPaint.shader = null

        val rightBotFadeTop = cubeDstBot - 44f
        fillPaint.color = 0xFFFFFFFF.toInt()
        fillPaint.shader = LinearGradient(
            0f, rightBotFadeTop, 0f, cubeDstBot + 4f,
            bgTrans, bgCol,
            Shader.TileMode.CLAMP,
        )
        c.drawRect(LAND_SPLIT_X, rightBotFadeTop, LAND_DESIGN_W, cubeDstBot + 6f, fillPaint)
        fillPaint.shader = null
        c.restore()
    }

    private fun drawBase(c: Canvas, snapshot: SenviaConfig.Snapshot, isLandscape: Boolean) {
        val w = if (isLandscape) LAND_DESIGN_W else snapshot.designWidth
        val h = if (isLandscape) LAND_DESIGN_H else snapshot.designHeight
        val theme = snapshot.theme
        val cardRadius = snapshot.cornerRadius
        val outerRadius = (cardRadius * 1.5f).coerceAtLeast(22f)

        val coreCx = if (isLandscape) (360f + LAND_LEFT_DX) else (w * 0.5f)
        val coreCy = if (isLandscape) (274f + LAND_LEFT_DY) else 274f

        fillPaint.color = 0xFFFFFFFF.toInt()
        fillPaint.shader = RadialGradient(
            coreCx,
            coreCy,
            310f,
            intArrayOf(tintColor(theme.accent, 0x44, 40), tintColor(theme.secondary, 0x38, 85), theme.background and 0x00FFFFFF),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, if (isLandscape) LAND_SPLIT_X else w, if (isLandscape) h else 620f, fillPaint)
        fillPaint.shader = null

        if (isLandscape) {
            fillPaint.color = 0xFFFFFFFF.toInt()
            fillPaint.shader = RadialGradient(
                1100f,
                h * 0.5f,
                360f,
                intArrayOf(tintColor(theme.secondary, 0x2E, 75), theme.background and 0x00FFFFFF),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            c.drawRect(LAND_SPLIT_X, 0f, w, h, fillPaint)
            fillPaint.shader = null
        }

        drawBootCircuitConduits(c, coreCx, coreCy, theme)

        strokePaint.strokeWidth = 0.8f
        strokePaint.color = (theme.grid and 0x00FFFFFF) or 0x10000000
        var gx = 60f
        while (gx < w) {
            c.drawLine(gx, 24f, gx, h - 24f, strokePaint)
            gx += 60f
        }
        var gy = 60f
        while (gy < h) {
            c.drawLine(24f, gy, w - 24f, gy, strokePaint)
            gy += 60f
        }

        if (isLandscape) {
            frameRect.set(16f, 12f, w - 16f, h - 12f)
        } else {
            frameRect.set(20f, 24f, w - 20f, h - 24f)
        }
        strokePaint.strokeWidth = 1.8f
        strokePaint.color = (theme.secondary and 0x00FFFFFF) or 0xAA000000.toInt()
        c.drawRoundRect(frameRect, outerRadius, outerRadius, strokePaint)
        drawHudCornerBrackets(c, frameRect, 28f, theme.primary, 2.8f)

        if (isLandscape) {
            strokePaint.strokeWidth = 1.4f
            strokePaint.color = (theme.secondary and 0x00FFFFFF) or 0x7A000000
            c.drawLine(LAND_SPLIT_X, 28f, LAND_SPLIT_X, h - 28f, strokePaint)
            fillPaint.color = (theme.primary and 0x00FFFFFF) or 0x88000000.toInt()
            c.drawCircle(LAND_SPLIT_X, 28f, 3.6f, fillPaint)
            c.drawCircle(LAND_SPLIT_X, h - 28f, 3.6f, fillPaint)
        }

        c.save()
        if (isLandscape) c.translate(LAND_LEFT_DX, LAND_LEFT_DY)
        for (node in snapshot.nodes) {
            if (node.radius <= 0f && node.bounds.top < LOWER_DECK_TOP_Y) {
                drawNodeCardFrame(c, node.bounds, node.type == SenviaNodeType.LAUNCHER, cardRadius, theme)
            }
        }
        c.restore()
    }

    private fun drawNodeCardFrame(
        c: Canvas,
        b: RectF,
        isLauncher: Boolean,
        cardRadius: Float,
        theme: SenviaConfig.Theme,
    ) {
        val r = if (isLauncher) cardRadius * 1.1f else cardRadius
        fillPaint.color = 0xFFFFFFFF.toInt()
        fillPaint.shader = LinearGradient(
            b.left, b.top, b.left, b.bottom,
            tintColor(theme.secondary, 0xA8, 42),
            tintColor(theme.background, 0xCA, 125),
            Shader.TileMode.CLAMP,
        )
        c.drawRoundRect(b, r, r, fillPaint)
        fillPaint.shader = null

        val softSpecCard = !isLauncher && SenviaPreferences.softHomeSpecsCached
        strokePaint.strokeWidth = if (softSpecCard) 1.05f else 1.4f
        strokePaint.color = (theme.secondary and 0x00FFFFFF) or (if (softSpecCard) 0x72000000 else 0xB8000000.toInt())
        c.drawRoundRect(b, r, r, strokePaint)

        insetRect.set(b.left + 1.5f, b.top + 1.5f, b.right - 1.5f, b.bottom - 1.5f)
        strokePaint.strokeWidth = 0.8f
        strokePaint.color = (theme.primary and 0x00FFFFFF) or 0x26000000
        c.drawRoundRect(insetRect, (r - 1.5f).coerceAtLeast(2f), (r - 1.5f).coerceAtLeast(2f), strokePaint)

        if (!isLauncher) {
            drawHudCornerBrackets(c, b, 13f, (theme.primary and 0x00FFFFFF) or 0x99000000.toInt(), 2.0f)
        }
    }

    private fun drawNumericKeypad(
        c: Canvas,
        theme: SenviaConfig.Theme,
        cardRadius: Float,
        fontScale: Float,
    ) {
        val liveCall = SenviaInCallService.activeCall
        val callState = SenviaInCallService.callStateOf(liveCall)
        val ringing = callState == Call.STATE_RINGING
        val inCall = liveCall != null && callState != Call.STATE_DISCONNECTED

        // 1. Readout Display Bar (36, 752 .. 684, 834)
        keyRect.set(36f, 752f, 684f, 834f)
        fillPaint.color = 0xFFFFFFFF.toInt()
        fillPaint.shader = LinearGradient(36f, 752f, 36f, 834f, tintColor(theme.secondary, 0xE6, 42), tintColor(theme.background, 0xF0, 120), Shader.TileMode.CLAMP)
        c.drawRoundRect(keyRect, cardRadius, cardRadius, fillPaint)
        fillPaint.shader = null
        strokePaint.strokeWidth = 1.8f
        strokePaint.color = if (ringing) 0xFF22C55E.toInt() else theme.accent
        c.drawRoundRect(keyRect, cardRadius, cardRadius, strokePaint)
        drawHudCornerBrackets(c, keyRect, 12f, theme.primary, 2.0f)

        val formattedValue = SenviaPreferredAppsAndPermissionsManager.formatIntuitiveDialDisplay(
            rawDigits = keypadDigits,
            previewHint = keypadPreviewHint,
            mode = keypadMode,
        )
        val subGuide = SenviaPreferredAppsAndPermissionsManager.intuitiveReadoutSubtitle(
            rawDigits = keypadDigits,
            mode = keypadMode,
            caseLabel = keypadCase.label,
            isDefaultPhone = keypadDefaultPhoneActive,
        )
        textPaint.textAlign = Paint.Align.LEFT
        if (inCall && formattedValue.isEmpty()) {
            textPaint.textSize = 15.8f * fontScale
            textPaint.color = 0xFF22C55E.toInt()
            val num = SenviaInCallService.extractHandleNumber(liveCall)
            c.drawText("${SenviaInCallService.stateLabel(callState)} $num".take(22), 52f, 786f, textPaint)
            textPaint.textSize = 10.6f * fontScale
            textPaint.color = theme.primary
            c.drawText("CALL answers • END hangs up • ? Roles", 52f, 816f, textPaint)
        } else if (formattedValue.isEmpty()) {
            textPaint.textSize = 14.2f * fontScale
            textPaint.color = theme.text
            val headline = when (keypadMode) {
                KeypadAlphabetEngine.InputMode.DIAL_123 -> "PHONE // DIAL OR TAP ? INTRO"
                KeypadAlphabetEngine.InputMode.ABC_MULTITAP -> "ABC (${keypadCase.label}) // MULTI-TAP"
                KeypadAlphabetEngine.InputMode.T9_PREDICT -> "T9 (${keypadCase.label}) // PREDICTIVE"
            }
            c.drawText(headline, 52f, 786f, textPaint)
            textPaint.textSize = 10.2f * fontScale
            textPaint.color = theme.muted
            c.drawText(subGuide.take(34), 52f, 816f, textPaint)
        } else {
            textPaint.textSize = 21.5f * fontScale
            textPaint.color = theme.accent
            val tail = if (formattedValue.length > 16) formattedValue.takeLast(16) else formattedValue
            c.drawText(tail, 52f, 789f, textPaint)
            textPaint.textSize = 10.0f * fontScale
            textPaint.color = theme.primary
            c.drawText(subGuide.take(34), 52f, 817f, textPaint)
        }

        // [?] Guided Introduction & Preferred Roles Pill (346..398)
        keyRect.set(346f, 764f, 398f, 822f)
        fillPaint.color = tintColor(theme.secondary, 0xCC, 54)
        c.drawRoundRect(keyRect, 12f, 12f, fillPaint)
        strokePaint.strokeWidth = 1.3f
        strokePaint.color = theme.accent
        c.drawRoundRect(keyRect, 12f, 12f, strokePaint)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = 15.0f * fontScale
        textPaint.color = theme.accent
        c.drawText("?", keyRect.centerX(), 800f, textPaint)

        // MODE Pill (404..490)
        keyRect.set(404f, 764f, 490f, 822f)
        fillPaint.color = tintColor(theme.secondary, 0xCC, 58)
        c.drawRoundRect(keyRect, 12f, 12f, fillPaint)
        strokePaint.strokeWidth = 1.2f
        strokePaint.color = theme.primary
        c.drawRoundRect(keyRect, 12f, 12f, strokePaint)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = 13.5f * fontScale
        textPaint.color = theme.primary
        val modeShort = when (keypadMode) {
            KeypadAlphabetEngine.InputMode.DIAL_123 -> "123"
            KeypadAlphabetEngine.InputMode.ABC_MULTITAP -> "ABC"
            KeypadAlphabetEngine.InputMode.T9_PREDICT -> "T9"
        }
        c.drawText(modeShort, keyRect.centerX(), 799f, textPaint)

        // CLR / END Pill (496..582)
        keyRect.set(496f, 764f, 582f, 822f)
        fillPaint.color = if (inCall) 0xCC3B1218.toInt() else tintColor(theme.secondary, 0xCC, 48)
        c.drawRoundRect(keyRect, 12f, 12f, fillPaint)
        strokePaint.color = if (inCall) 0xFFEF4444.toInt() else theme.secondary
        c.drawRoundRect(keyRect, 12f, 12f, strokePaint)
        textPaint.color = if (inCall) 0xFFFCA5A5.toInt() else theme.text
        c.drawText(if (inCall) "END" else "CLR", keyRect.centerX(), 799f, textPaint)

        // DEL Pill (590..672)
        keyRect.set(590f, 764f, 672f, 822f)
        fillPaint.color = 0xCC241518.toInt()
        c.drawRoundRect(keyRect, 12f, 12f, fillPaint)
        strokePaint.color = 0xFFEF4444.toInt()
        c.drawRoundRect(keyRect, 12f, 12f, strokePaint)
        textPaint.color = 0xFFFCA5A5.toInt()
        c.drawText("DEL", keyRect.centerX(), 799f, textPaint)

        // 2. 4 x 3 Tactile Numeric & Alphabet Grid
        val colW = 208f
        val gapX = 12f
        val rowH = 138f
        val gapY = 13f
        for (r in 0 until 4) {
            val top = 848f + r * (rowH + gapY)
            val bot = top + rowH
            for (col in 0 until 3) {
                val idx = r * 3 + col
                val left = 36f + col * (colW + gapX)
                val right = left + colW
                keyRect.set(left, top, right, bot)

                fillPaint.color = 0xFFFFFFFF.toInt()
                fillPaint.shader = LinearGradient(left, top, left, bot, tintColor(theme.secondary, 0xDC, 48), tintColor(theme.background, 0xEC, 120), Shader.TileMode.CLAMP)
                c.drawRoundRect(keyRect, cardRadius, cardRadius, fillPaint)
                fillPaint.shader = null

                strokePaint.strokeWidth = 1.5f
                strokePaint.color = (theme.primary and 0x00FFFFFF) or 0x90000000.toInt()
                c.drawRoundRect(keyRect, cardRadius, cardRadius, strokePaint)
                drawHudCornerBrackets(c, keyRect, 10f, (theme.accent and 0x00FFFFFF) or 0x88000000.toInt(), 1.6f)

                textPaint.textAlign = Paint.Align.CENTER
                textPaint.textSize = 36f * fontScale
                textPaint.color = theme.text
                c.drawText(KEY_TOKENS[idx], keyRect.centerX(), keyRect.centerY() + 4f, textPaint)

                textPaint.textSize = 12.5f * fontScale
                textPaint.color = theme.accent
                c.drawText(KEY_SUBLABELS[idx], keyRect.centerX(), bot - 18f, textPaint)
            }
        }

        // 3. Bottom Action Bar: SPECS v | CALL / ANSWER | SMS | CALC fx
        val callLabel = if (ringing) "ANSWER" else "CALL"
        val actions = arrayOf(
            Triple(RectF(36f, 1458f, 188f, 1564f), "SPECS v", theme.primary),
            Triple(RectF(198f, 1458f, 354f, 1564f), callLabel, 0xFF22C55E.toInt()),
            Triple(RectF(368f, 1458f, 520f, 1564f), "SMS ✉", 0xFF38BDF8.toInt()),
            Triple(RectF(530f, 1458f, 684f, 1564f), "CALC fx", theme.accent),
        )
        for ((rect, lbl, borderCol) in actions) {
            fillPaint.color = 0xFFFFFFFF.toInt()
            fillPaint.shader = LinearGradient(rect.left, rect.top, rect.left, rect.bottom, tintColor(theme.secondary, 0xE6, 55), tintColor(theme.background, 0xF0, 125), Shader.TileMode.CLAMP)
            c.drawRoundRect(rect, cardRadius, cardRadius, fillPaint)
            fillPaint.shader = null
            strokePaint.strokeWidth = 2.0f
            strokePaint.color = borderCol
            c.drawRoundRect(rect, cardRadius, cardRadius, strokePaint)

            textPaint.textAlign = Paint.Align.CENTER
            textPaint.textSize = 17.0f * fontScale
            textPaint.color = borderCol
            c.drawText(lbl, rect.centerX(), rect.centerY() + 7f, textPaint)
        }
        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawScientificCalculator(
        c: Canvas,
        theme: SenviaConfig.Theme,
        cardRadius: Float,
        fontScale: Float,
    ) {
        val smallR = (cardRadius * 0.72f).coerceIn(10f, 16f)

        // 1. Dual-Line Scientific Expression & Result Card (36, 750 .. 684, 856)
        keyRect.set(36f, 750f, 684f, 856f)
        fillPaint.color = 0xFFFFFFFF.toInt()
        fillPaint.shader = LinearGradient(
            36f, 750f, 36f, 856f,
            tintColor(theme.secondary, 0xEC, 44),
            tintColor(theme.background, 0xF5, 115),
            Shader.TileMode.CLAMP,
        )
        c.drawRoundRect(keyRect, cardRadius, cardRadius, fillPaint)
        fillPaint.shader = null
        strokePaint.strokeWidth = 1.9f
        strokePaint.color = theme.accent
        c.drawRoundRect(keyRect, cardRadius, cardRadius, strokePaint)
        drawHudCornerBrackets(c, keyRect, 12f, theme.primary, 2.0f)

        // Status badges (top-left of readout)
        val badges = buildString {
            append("SCI // ").append(SenviaScientificCalculator.angleMode.label)
            if (SenviaScientificCalculator.secondShift) append(" • 2ND")
            if (SenviaScientificCalculator.hypActive) append(" • HYP")
            if (SenviaScientificCalculator.hasMemory) append(" • MEM")
        }
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = 12.2f * fontScale
        textPaint.color = theme.primary
        c.drawText(badges, 52f, 777f, textPaint)

        // Top-right quick pills inside display card: DEG/RAD | AC | DEL
        val hdrPills = arrayOf(
            Triple(RectF(428f, 758f, 510f, 794f), SenviaScientificCalculator.angleMode.label, theme.primary),
            Triple(RectF(516f, 758f, 594f, 794f), "AC", theme.accent),
            Triple(RectF(600f, 758f, 674f, 794f), "DEL", 0xFFFCA5A5.toInt()),
        )
        for ((r, lbl, col) in hdrPills) {
            fillPaint.color = tintColor(theme.secondary, 0xD2, 52)
            c.drawRoundRect(r, 9f, 9f, fillPaint)
            strokePaint.strokeWidth = 1.2f
            strokePaint.color = col
            c.drawRoundRect(r, 9f, 9f, strokePaint)
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.textSize = 12.0f * fontScale
            textPaint.color = col
            c.drawText(lbl, r.centerX(), r.centerY() + 4.5f, textPaint)
        }

        // Expression line (left) + Result line (right)
        val exprStr = SenviaScientificCalculator.expression
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = 14.0f * fontScale
        textPaint.color = if (exprStr.isEmpty()) theme.muted else theme.text
        val shownExpr = if (exprStr.isEmpty()) "Enter scientific expression..." else exprStr.takeLast(32)
        c.drawText(shownExpr, 52f, 811f, textPaint)

        val resStr = SenviaScientificCalculator.displayResult
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.textSize = 24.5f * fontScale
        textPaint.color = if (resStr == "Math Error") 0xFFFCA5A5.toInt() else theme.accent
        c.drawText(resStr.take(22), 670f, 845f, textPaint)

        // 2. 4 x 6 Scientific Function Matrix (y = 866..1132)
        val sciRows = SenviaScientificCalculator.sciMatrixRows()
        val sciW = 103f
        val sciGapX = 6f
        val sciH = 62f
        val sciGapY = 6f
        for (r in 0 until 4) {
            val top = 866f + r * (sciH + sciGapY)
            val bot = top + sciH
            for (col in 0 until 6) {
                val spec = sciRows[r][col]
                val left = 36f + col * (sciW + sciGapX)
                val right = left + sciW
                keyRect.set(left, top, right, bot)

                fillPaint.color = when {
                    spec.activeToggle -> tintColor(theme.accent, 0xE8, 48)
                    spec.accent -> tintColor(theme.secondary, 0xE0, 56)
                    else -> tintColor(theme.secondary, 0xCC, 42)
                }
                c.drawRoundRect(keyRect, smallR, smallR, fillPaint)
                strokePaint.strokeWidth = if (spec.activeToggle) 2.2f else 1.2f
                strokePaint.color = when {
                    spec.activeToggle -> theme.accent
                    spec.accent -> theme.accent
                    else -> (theme.primary and 0x00FFFFFF) or 0x99000000.toInt()
                }
                c.drawRoundRect(keyRect, smallR, smallR, strokePaint)

                textPaint.textAlign = Paint.Align.CENTER
                textPaint.textSize = (if (spec.label.length >= 5) 13.5f else 15.2f) * fontScale
                textPaint.color = if (spec.activeToggle || spec.accent) theme.accent else theme.text
                c.drawText(spec.label, keyRect.centerX(), keyRect.centerY() + 5.5f, textPaint)
            }
        }

        // 3. 4 x 4 Numeric & Arithmetic Grid (y = 1142..1444)
        val numRows = SenviaScientificCalculator.NUMERIC_PAD_ROWS
        val numW = 156f
        val numGapX = 8f
        val numH = 71f
        val numGapY = 6f
        for (r in 0 until 4) {
            val top = 1142f + r * (numH + numGapY)
            val bot = top + numH
            for (col in 0 until 4) {
                val (_, lbl) = numRows[r][col]
                val isOp = col == 3
                val left = 36f + col * (numW + numGapX)
                val right = left + numW
                keyRect.set(left, top, right, bot)

                fillPaint.color = 0xFFFFFFFF.toInt()
                fillPaint.shader = LinearGradient(
                    left, top, left, bot,
                    tintColor(if (isOp) theme.primary else theme.secondary, 0xDF, if (isOp) 34 else 48),
                    tintColor(theme.background, 0xEE, 120),
                    Shader.TileMode.CLAMP,
                )
                c.drawRoundRect(keyRect, smallR, smallR, fillPaint)
                fillPaint.shader = null

                strokePaint.strokeWidth = if (isOp) 1.8f else 1.4f
                strokePaint.color = if (isOp) theme.accent else (theme.primary and 0x00FFFFFF) or 0x95000000.toInt()
                c.drawRoundRect(keyRect, smallR, smallR, strokePaint)

                textPaint.textAlign = Paint.Align.CENTER
                textPaint.textSize = (if (isOp) 26f else 24f) * fontScale
                textPaint.color = if (isOp) theme.accent else theme.text
                c.drawText(lbl, keyRect.centerX(), keyRect.centerY() + 8.5f, textPaint)
            }
        }

        // 4. Bottom Bar (y = 1456..1564): SPECS v | ANS | = | PHONE
        val bottomActions = arrayOf(
            Triple(RectF(36f, 1458f, 184f, 1564f), "SPECS v", theme.primary),
            Triple(RectF(192f, 1458f, 326f, 1564f), "ANS", theme.accent),
            Triple(RectF(334f, 1458f, 518f, 1564f), "=", 0xFF22C55E.toInt()),
            Triple(RectF(526f, 1458f, 684f, 1564f), "PHONE", theme.primary),
        )
        for ((rect, lbl, borderCol) in bottomActions) {
            val isEq = lbl == "="
            fillPaint.color = 0xFFFFFFFF.toInt()
            fillPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.bottom,
                if (isEq) 0xE614432A.toInt() else tintColor(theme.secondary, 0xE8, 56),
                tintColor(theme.background, 0xF2, 125),
                Shader.TileMode.CLAMP,
            )
            c.drawRoundRect(rect, cardRadius, cardRadius, fillPaint)
            fillPaint.shader = null
            strokePaint.strokeWidth = 2.1f
            strokePaint.color = borderCol
            c.drawRoundRect(rect, cardRadius, cardRadius, strokePaint)

            textPaint.textAlign = Paint.Align.CENTER
            textPaint.textSize = (if (isEq) 28f else 17f) * fontScale
            textPaint.color = borderCol
            c.drawText(lbl, rect.centerX(), rect.centerY() + (if (isEq) 10f else 7f), textPaint)
        }
        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawAcousticDangerOverlay(
        c: Canvas,
        snapshot: SenviaConfig.Snapshot,
        vp: ViewportTransform,
        telemetry: SenviaTelemetry,
        fontScale: Float,
    ) {
        val outerRadius = (snapshot.cornerRadius * 1.5f).coerceAtLeast(22f)
        if (vp.isLandscape) {
            frameRect.set(16f, 12f, LAND_DESIGN_W - 16f, LAND_DESIGN_H - 12f)
        } else {
            frameRect.set(20f, 24f, snapshot.designWidth - 20f, snapshot.designHeight - 24f)
        }
        strokePaint.strokeWidth = 4.2f
        strokePaint.color = 0xFFEF4444.toInt()
        c.drawRoundRect(frameRect, outerRadius, outerRadius, strokePaint)

        if (vp.isLandscape) {
            keyRect.set(390f, 24f, 1090f, 88f)
        } else {
            keyRect.set(36f, 34f, snapshot.designWidth - 36f, 94f)
        }
        fillPaint.color = 0xEE3B0D12.toInt()
        c.drawRoundRect(keyRect, 16f, 16f, fillPaint)
        strokePaint.strokeWidth = 2.2f
        strokePaint.color = 0xFFFCA5A5.toInt()
        c.drawRoundRect(keyRect, 16f, 16f, strokePaint)

        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = 16.5f * fontScale
        textPaint.color = 0xFFFECACA.toInt()
        c.drawText(telemetry.earHazardBannerText, keyRect.centerX(), 70f, textPaint)
        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawBootCircuitConduits(c: Canvas, cx: Float, cy: Float, theme: SenviaConfig.Theme) {
        strokePaint.strokeWidth = 1.6f
        strokePaint.color = (theme.primary and 0x00FFFFFF) or 0x44000000
        fillPaint.color = (theme.primary and 0x00FFFFFF) or 0x77000000

        val wingAngles = doubleArrayOf(-150.0, -30.0, 150.0, 30.0, -165.0, -15.0)
        for ((idx, deg) in wingAngles.withIndex()) {
            val rad = Math.toRadians(deg)
            val r0 = 188f
            val r1 = if (idx < 4) 248f else 224f
            val x0 = cx + (cos(rad) * r0).toFloat()
            val y0 = cy + (sin(rad) * r0).toFloat()
            val x1 = cx + (cos(rad) * r1).toFloat()
            val y1 = cy + (sin(rad) * r1).toFloat()
            val x2 = if (x1 < cx) (cx - 322f) else (cx + 322f)

            c.drawLine(x0, y0, x1, y1, strokePaint)
            c.drawLine(x1, y1, x2, y1, strokePaint)
            c.drawCircle(x2, y1, 4.0f, fillPaint)
            c.drawCircle(x1, y1, 2.8f, fillPaint)
        }
    }

    private fun drawHudCornerBrackets(c: Canvas, r: RectF, len: Float, color: Int, widthPx: Float) {
        strokePaint.strokeWidth = widthPx
        strokePaint.color = color
        val pad = 4f
        val l = r.left + pad; val t = r.top + pad; val ri = r.right - pad; val b = r.bottom - pad
        c.drawLine(l, t + len, l, t, strokePaint); c.drawLine(l, t, l + len, t, strokePaint)
        c.drawLine(ri - len, t, ri, t, strokePaint); c.drawLine(ri, t, ri, t + len, strokePaint)
        c.drawLine(l, b - len, l, b, strokePaint); c.drawLine(l, b, l + len, b, strokePaint)
        c.drawLine(ri - len, b, ri, b, strokePaint); c.drawLine(ri, b - len, ri, b, strokePaint)
    }

    private fun tintColor(rgbColor: Int, alpha: Int, scalePct: Int): Int {
        val r = (((rgbColor ushr 16) and 0xFF) * scalePct / 100).coerceIn(0, 255)
        val g = (((rgbColor ushr 8) and 0xFF) * scalePct / 100).coerceIn(0, 255)
        val b = ((rgbColor and 0xFF) * scalePct / 100).coerceIn(0, 255)
        return ((alpha and 0xFF) shl 24) or (r shl 16) or (g shl 8) or b
    }

    companion object {
        const val LOWER_DECK_TOP_Y = 746f
        const val LAND_DESIGN_W = 1480f
        const val LAND_DESIGN_H = 868f
        const val LAND_SPLIT_X = 740f
        const val LAND_LEFT_DX = 10f
        const val LAND_LEFT_DY = 46f
        const val LAND_RIGHT_DX = 740f
        const val LAND_RIGHT_DY = -730f
        private const val SLIDE_SPAN_Y = 850f

        private val KEY_TOKENS = arrayOf(
            "1", "2", "3",
            "4", "5", "6",
            "7", "8", "9",
            "*", "0", "#",
        )
        private val KEY_SUBLABELS = arrayOf(
            ".,?!", "ABC", "DEF",
            "GHI", "JKL", "MNO",
            "PQRS", "TUV", "WXYZ",
            "* SHIFT", "0 ␣ +", "# NEXT",
        )
    }
}
