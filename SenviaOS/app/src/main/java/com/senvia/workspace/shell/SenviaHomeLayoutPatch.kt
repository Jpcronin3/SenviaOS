package com.senvia.workspace.shell

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.SenviaPackageCache
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.ui.SenviaThemePreset
import com.senvia.workspace.ui.SenviaUiChrome
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Root 3-layer stack for SenviaShellApp Home / Canopy Workspace with Lock-Safe GPU Deck Rotation
 * and Android 15 / Android 16 (`targetSdk = 35`) Edge-to-Edge `WindowInsets` support:
 *   - Outer `SenviaRootCanopyStack` occupies the physical window (`BG_ABYSS` behind status/gesture bars)
 *     and computes non-double-counted safe-area bounds `(safeLeft, safeTop, safeW, safeH)`.
 *   - Inner `deckHost` holds Layer 0 (`canopySurface` + `FixedVineCanopyView`), Layer 1 (`tileContainer`),
 *     and Layer 2 (`headerBar` + `keypadOverlay`). When Lock-Safe Auto-Rotate tilts to Landscape (`+-90f`),
 *     `deckHost` measures at swapped `(safeH, safeW)` and rotates on the GPU around the safe-area center
 *     while Android `SystemUI` never leaves `ROTATION_0` — eliminating OEM SystemUI rotation lock bugs!
 */
class SenviaRootCanopyStack @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    private var lockedTopInsetPx: Int = 0
    private var lockedBottomInsetPx: Int = 0
    private var lockedLeftInsetPx: Int = 0
    private var lockedRightInsetPx: Int = 0
    private val screenLocScratch = IntArray(2)

    private var safeLeftPx: Int = 0
    private var safeTopPx: Int = 0
    private var safeRightInsetPx: Int = 0
    private var safeBottomInsetPx: Int = 0

    private val deckHost = FrameLayout(context)
    var virtualDeckRotationDeg: Float = 0f
        private set

    private var boundVineView: FixedVineCanopyView? = null
    private var boundHeaderBar: View? = null
    private var boundTileContainer: View? = null
    private var boundKeypadOverlay: View? = null
    private var boundViewportCallback: ((Int, Int) -> Unit)? = null
    private var onDeckOrientationChanged: ((Int) -> Unit)? = null
    private var headerLayoutHookAttached: View? = null
    private var lastObservedHdrH: Int = -1
    private var hudBoundsPostQueued: Boolean = false
    private val headerLayoutChangeListener = View.OnLayoutChangeListener { v, _, top, _, bottom, _, oldTop, _, oldBottom ->
        val newH = (bottom - top).coerceAtLeast(0)
        val oldH = (oldBottom - oldTop).coerceAtLeast(0)
        if ((newH != oldH || newH != lastObservedHdrH) && !hudBoundsPostQueued) {
            hudBoundsPostQueued = true
            v.post {
                hudBoundsPostQueued = false
                refreshBoundsForCurrentSize()
            }
        }
    }

    var isKeypadRevealed: Boolean = false
        private set

    var lockedVineTopOriginPx: Int = 0
        private set

    var lockedVineBottomLimitPx: Int = 0
        private set

    init {
        setBackgroundColor(SenviaUiChrome.BG_ABYSS)
        clipChildren = false
        clipToPadding = false
    }

    /**
     * Detects whether Android WindowManager has physically rotated this Activity window into Landscape
     * (e.g. Android 15/16 large-screen / OEM `ignoreOrientationRequest` override or `ORIENT_SYSTEM_AUTO`).
     * Whenever the physical window is already Landscape, effective GPU deck rotation MUST be 0 deg so
     * virtual rotation and OS window rotation are strictly mutually exclusive — eliminating the 1-second
     * delayed double-rotation / sideways Portrait aspect-crush glitch!
     */
    fun isPhysicalWindowLandscape(fullW: Int = width, fullH: Int = height): Boolean {
        if (fullW > 0 && fullH > 0) return fullW > fullH
        val rot = runCatching { this.display?.rotation }.getOrNull()
        return rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270
    }

    fun effectiveDeckRotationDeg(fullW: Int = width, fullH: Int = height): Float =
        if (isPhysicalWindowLandscape(fullW, fullH)) 0f else virtualDeckRotationDeg

    fun overlayHostContainer(): FrameLayout = deckHost

    fun isCurrentlyLandscapeDeck(): Boolean =
        isPhysicalWindowLandscape() || abs(effectiveDeckRotationDeg()) > 45f

    fun activeDeckWidthPx(): Int {
        val rawW = (width - safeLeftPx - safeRightInsetPx).coerceAtLeast(0)
        val rawH = (height - safeTopPx - safeBottomInsetPx).coerceAtLeast(0)
        if (rawW <= 0 || rawH <= 0) return resources.displayMetrics.widthPixels
        val effRot = effectiveDeckRotationDeg(width, height)
        return if (abs(effRot) > 45f) rawH else rawW
    }

    /**
     * Returns the exact pixel width of the Cognitive Core workspace pane:
     *   - Portrait: full `activeDeckWidthPx()`
     *   - Landscape: Left Cognitive Core half-deck (`0 .. LAND_SPLIT_X` == `50%` of `deckW`),
     *     ensuring webcam/custom tiles & Cognitive Core HUD never spill over the right-hand System Stats pane!
     */
    fun activeCognitiveCoreWidthPx(): Int {
        val rawW = (width - safeLeftPx - safeRightInsetPx).coerceAtLeast(0)
        val rawH = (height - safeTopPx - safeBottomInsetPx).coerceAtLeast(0)
        if (rawW <= 0 || rawH <= 0) {
            val dm = resources.displayMetrics
            return if (dm.widthPixels > dm.heightPixels) (dm.widthPixels / 2) else dm.widthPixels
        }
        val effRot = effectiveDeckRotationDeg(width, height)
        val deckW = if (abs(effRot) > 45f) rawH else rawW
        val deckH = if (abs(effRot) > 45f) rawW else rawH
        return if (deckW > deckH) (deckW / 2) else deckW
    }

    fun setOnDeckOrientationChangedListener(listener: ((Int) -> Unit)?) {
        onDeckOrientationChanged = listener
    }

    fun setVirtualDeckRotation(deg: Float): Boolean {
        val clean = if (isPhysicalWindowLandscape()) {
            0f
        } else {
            when {
                deg > 45f -> 90f
                deg < -45f -> -90f
                else -> 0f
            }
        }
        if (abs(virtualDeckRotationDeg - clean) < 1f) return false
        virtualDeckRotationDeg = clean
        runCatching { SenviaWorkspaceRoot.get(context).telemetry.setVirtualDeckRotationDeg(clean) }
        requestLayout()
        post {
            refreshBoundsForCurrentSize()
            onDeckOrientationChanged?.invoke(activeDeckWidthPx())
        }
        return true
    }

    fun bindLayers(
        vineView: FixedVineCanopyView,
        headerBar: View,
        tileContainer: View,
        keypadOverlay: View,
        canopySurface: View? = null,
        onViewportLocked: ((Int, Int) -> Unit)? = null,
    ) {
        removeAllViews()
        deckHost.removeAllViews()
        setBackgroundColor(SenviaUiChrome.BG_ABYSS)

        boundVineView = vineView
        boundHeaderBar = headerBar
        boundTileContainer = tileContainer
        boundKeypadOverlay = keypadOverlay
        boundViewportCallback = onViewportLocked

        addView(deckHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // Layer 0a: Unified Hardware-Accelerated Canopy View (full unshrunk scaling)
        if (canopySurface != null) {
            deckHost.addView(canopySurface, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            vineView.deferDrawingToHardwareRenderer = true
        } else {
            vineView.deferDrawingToHardwareRenderer = false
        }

        // Layer 0b: Stationary vine anchor frame
        vineView.isClickable = false
        vineView.isFocusable = false
        deckHost.addView(vineView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // Layer 1: Custom tile workspace padded clear of side vine stems & upper vine boughs
        deckHost.addView(tileContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // Layer 2a: Compact floating top-right toolbar ("Move" | "Vault (N)" | "+ Tile")
        deckHost.addView(headerBar, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
        if (headerLayoutHookAttached !== headerBar) {
            headerLayoutHookAttached?.removeOnLayoutChangeListener(headerLayoutChangeListener)
            headerBar.addOnLayoutChangeListener(headerLayoutChangeListener)
            headerLayoutHookAttached = headerBar
        }

        // Layer 2b: Sliding Canopy Keypad isolated in bottom overlay — never mutates sibling layout bounds
        deckHost.addView(keypadOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        this.setOnApplyWindowInsetsListener { _, insets ->
            extractImmutableSystemInsets(insets)
            refreshBoundsForCurrentSize()
            insets
        }

        post {
            this.rootWindowInsets?.let { extractImmutableSystemInsets(it) }
            refreshBoundsForCurrentSize()
            if (!isKeypadRevealed) {
                val h = keypadOverlay.height.takeIf { it > 0 } ?: dp(320)
                keypadOverlay.translationY = h.toFloat()
            }
        }
    }

    private fun computeEffectiveSafeInsets(containerW: Int, containerH: Int) {
        getLocationOnScreen(screenLocScratch)
        val viewLeftOnScreen = screenLocScratch[0].coerceAtLeast(0)
        val viewTopOnScreen = screenLocScratch[1].coerceAtLeast(0)
        val dm = resources.displayMetrics
        val dispMax = max(dm.widthPixels, dm.heightPixels)
        val dispMin = kotlin.math.min(dm.widthPixels, dm.heightPixels)
        val orientedDispW = if (containerW > containerH) dispMax else dispMin
        val orientedDispH = if (containerW > containerH) dispMin else dispMax
        val displayW = orientedDispW.coerceAtLeast(containerW)
        val displayH = orientedDispH.coerceAtLeast(containerH)

        // Works seamlessly on BOTH Android 15/16 Edge-to-Edge (viewTopOnScreen == 0) AND
        // Android 9-14 fitSystemWindows (viewTopOnScreen == statusBarHeight) with zero double-counting!
        safeLeftPx = (lockedLeftInsetPx - viewLeftOnScreen).coerceAtLeast(0)
        safeTopPx = (lockedTopInsetPx - viewTopOnScreen).coerceAtLeast(0)
        val alreadyRight = (displayW - (viewLeftOnScreen + containerW)).coerceAtLeast(0)
        val alreadyBottom = (displayH - (viewTopOnScreen + containerH)).coerceAtLeast(0)
        safeRightInsetPx = (lockedRightInsetPx - alreadyRight).coerceAtLeast(0)
        safeBottomInsetPx = (lockedBottomInsetPx - alreadyBottom).coerceAtLeast(0)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val fullW = View.MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        val fullH = View.MeasureSpec.getSize(heightMeasureSpec).coerceAtLeast(1)
        computeEffectiveSafeInsets(fullW, fullH)

        val safeW = (fullW - safeLeftPx - safeRightInsetPx).coerceAtLeast(1)
        val safeH = (fullH - safeTopPx - safeBottomInsetPx).coerceAtLeast(1)
        val effRot = effectiveDeckRotationDeg(fullW, fullH)
        val rotated = abs(effRot) > 45f
        val deckW = if (rotated) safeH else safeW
        val deckH = if (rotated) safeW else safeH

        deckHost.measure(
            View.MeasureSpec.makeMeasureSpec(deckW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(deckH, View.MeasureSpec.EXACTLY),
        )
        for (i in 0 until childCount) {
            val ch = getChildAt(i)
            if (ch !== deckHost && ch.visibility != View.GONE) {
                measureChildWithMargins(ch, widthMeasureSpec, 0, heightMeasureSpec, 0)
            }
        }
        this.setMeasuredDimension(fullW, fullH)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val fullW = (right - left).coerceAtLeast(1)
        val fullH = (bottom - top).coerceAtLeast(1)
        if (isPhysicalWindowLandscape(fullW, fullH) && virtualDeckRotationDeg != 0f) {
            virtualDeckRotationDeg = 0f
        }
        val safeW = (fullW - safeLeftPx - safeRightInsetPx).coerceAtLeast(1)
        val safeH = (fullH - safeTopPx - safeBottomInsetPx).coerceAtLeast(1)
        val effRot = effectiveDeckRotationDeg(fullW, fullH)
        runCatching { SenviaWorkspaceRoot.get(context).telemetry.setVirtualDeckRotationDeg(effRot) }
        val rotated = abs(effRot) > 45f
        val deckW = if (rotated) safeH else safeW
        val deckH = if (rotated) safeW else safeH

        val cx = safeLeftPx + safeW * 0.5f
        val cy = safeTopPx + safeH * 0.5f
        val dl = (cx - deckW * 0.5f).roundToInt()
        val dt = (cy - deckH * 0.5f).roundToInt()
        deckHost.layout(dl, dt, dl + deckW, dt + deckH)
        deckHost.pivotX = deckW * 0.5f
        deckHost.pivotY = deckH * 0.5f
        if (deckHost.rotation != virtualDeckRotationDeg) {
            deckHost.rotation = virtualDeckRotationDeg
        }

        for (i in 0 until childCount) {
            val ch = getChildAt(i)
            if (ch !== deckHost && ch.visibility != View.GONE) {
                ch.layout(safeLeftPx, safeTopPx, safeLeftPx + safeW, safeTopPx + safeH)
            }
        }
    }

    fun refreshBoundsForCurrentSize() {
        val vineView = boundVineView ?: return
        val headerBar = boundHeaderBar ?: return
        val tileContainer = boundTileContainer ?: return

        val fullW = width.takeIf { it > dp(120) } ?: resources.displayMetrics.widthPixels
        val fullH = height.takeIf { it > dp(160) } ?: resources.displayMetrics.heightPixels
        computeEffectiveSafeInsets(fullW, fullH)

        if (fullW > fullH && virtualDeckRotationDeg != 0f) {
            virtualDeckRotationDeg = 0f
        }
        val safeW = (fullW - safeLeftPx - safeRightInsetPx).coerceAtLeast(dp(120))
        val safeH = (fullH - safeTopPx - safeBottomInsetPx).coerceAtLeast(dp(160))
        val effRot = effectiveDeckRotationDeg(fullW, fullH)
        val rotated = abs(effRot) > 45f
        val deckW = if (rotated) safeH else safeW
        val deckH = if (rotated) safeW else safeH

        val isLand = deckW > deckH
        val cogCoreW = if (isLand) (deckW / 2).coerceAtLeast(dp(160)) else deckW

        val hdrVisH = if (headerBar.visibility == View.VISIBLE) {
            val h = headerBar.height.takeIf { it > 0 } ?: headerBar.measuredHeight
            h.coerceAtLeast(0)
        } else {
            0
        }
        lastObservedHdrH = hdrVisH
        val slotMode = SenviaHomeObjectTileHandler.hudSlotMode(context)
        val hudBelowTiles = (slotMode == SenviaHomeObjectTileHandler.SLOT_BELOW_TILES)

        val hdrLp = (headerBar.layoutParams as? LayoutParams)
            ?: LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END)
        val targetHdrGrav = if (hudBelowTiles) (Gravity.BOTTOM or Gravity.END) else (Gravity.TOP or Gravity.END)
        val targetTopMargin = if (hudBelowTiles) 0 else dp(4)
        val targetBottomMargin = if (hudBelowTiles) dp(10) else 0
        val targetLeftMargin = dp(14)
        // In Landscape, anchor topHud inside the Left Cognitive Core pane (`0 .. cogCoreW`) so it never overlays Right System Stats!
        val targetRightMargin = if (isLand) ((deckW - cogCoreW) + dp(12)) else dp(16)
        var layoutMutated = false
        if (hdrLp.topMargin != targetTopMargin ||
            hdrLp.bottomMargin != targetBottomMargin ||
            hdrLp.rightMargin != targetRightMargin ||
            hdrLp.leftMargin != targetLeftMargin ||
            hdrLp.gravity != targetHdrGrav
        ) {
            hdrLp.gravity = targetHdrGrav
            hdrLp.topMargin = targetTopMargin
            hdrLp.bottomMargin = targetBottomMargin
            hdrLp.leftMargin = targetLeftMargin
            hdrLp.rightMargin = targetRightMargin
            headerBar.layoutParams = hdrLp
            layoutMutated = true
        }

        lockedVineTopOriginPx = 0
        lockedVineBottomLimitPx = deckH
        vineView.lockViewport(0, deckH)

        val tileLp = (tileContainer.layoutParams as? LayoutParams)
            ?: LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.TOP or Gravity.START)
        val targetTileW = if (isLand) cogCoreW else LayoutParams.MATCH_PARENT
        val targetTileH = if (isLand && !hudBelowTiles && hdrVisH <= dp(4)) LayoutParams.WRAP_CONTENT else LayoutParams.MATCH_PARENT
        val targetTileGrav = Gravity.TOP or Gravity.START
        if (tileLp.width != targetTileW || tileLp.height != targetTileH || tileLp.gravity != targetTileGrav) {
            tileLp.width = targetTileW
            tileLp.height = targetTileH
            tileLp.gravity = targetTileGrav
            tileContainer.layoutParams = tileLp
            layoutMutated = true
        }

        // Dynamic non-overlapping band reservation: tileContainer never starts under Media Player / Guard / Cognitive HUD!
        val hasMeasuredHud = hdrVisH > dp(4)
        val topTilePad = if (!hudBelowTiles && hasMeasuredHud) {
            dp(4) + hdrVisH + dp(8)
        } else if (isLand) {
            dp(34)
        } else {
            dp(18)
        }
        val botTilePad = if (hudBelowTiles && hasMeasuredHud) {
            dp(10) + hdrVisH + dp(8)
        } else {
            dp(12)
        }
        val sideVinePad = if (isLand) dp(12) else dp(18)
        if (tileContainer.paddingLeft != sideVinePad ||
            tileContainer.paddingTop != topTilePad ||
            tileContainer.paddingRight != sideVinePad ||
            tileContainer.paddingBottom != botTilePad
        ) {
            tileContainer.setPadding(
                sideVinePad,
                topTilePad,
                sideVinePad,
                botTilePad,
            )
            layoutMutated = true
        }

        if (layoutMutated) {
            requestLayout()
        }
        boundViewportCallback?.invoke(0, deckH)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0 && (w != oldw || h != oldh)) {
            if (w > h && virtualDeckRotationDeg != 0f) {
                virtualDeckRotationDeg = 0f
                deckHost.rotation = 0f
            }
            post {
                refreshBoundsForCurrentSize()
                onDeckOrientationChanged?.invoke(activeDeckWidthPx())
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        setBackgroundColor(SenviaUiChrome.BG_ABYSS)
        post {
            this.rootWindowInsets?.let { extractImmutableSystemInsets(it) }
            refreshBoundsForCurrentSize()
        }
    }

    @Suppress("DEPRECATION")
    private fun extractImmutableSystemInsets(insets: WindowInsets) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val sysBars = insets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            lockedTopInsetPx = sysBars.top
            lockedBottomInsetPx = sysBars.bottom
            lockedLeftInsetPx = sysBars.left
            lockedRightInsetPx = sysBars.right
        } else {
            val cutout = insets.displayCutout
            lockedTopInsetPx = max(insets.systemWindowInsetTop, cutout?.safeInsetTop ?: 0)
            lockedBottomInsetPx = max(insets.systemWindowInsetBottom, cutout?.safeInsetBottom ?: 0)
            lockedLeftInsetPx = max(insets.systemWindowInsetLeft, cutout?.safeInsetLeft ?: 0)
            lockedRightInsetPx = max(insets.systemWindowInsetRight, cutout?.safeInsetRight ?: 0)
        }
    }

    fun setKeypadRevealFraction(keypadOverlay: View, progress: Float) {
        val clamped = progress.coerceIn(0f, 1f)
        val rawH = keypadOverlay.height.takeIf { it > 0 } ?: keypadOverlay.measuredHeight
        val h = if (rawH > 0) rawH else dp(320)
        keypadOverlay.translationY = h * (1f - clamped)
        isKeypadRevealed = clamped > 0.01f
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}

class FixedVineCanopyView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var deferDrawingToHardwareRenderer: Boolean = false

    private var lockedTopY: Float = 0f
    private var lockedBottomY: Float = 0f
    private var horizontalRungsY: FloatArray = FloatArray(0)

    private val vineStemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val leafPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val blossomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val splinePath = Path()
    private val leafPath = Path()

    fun isViewportLocked(): Boolean = horizontalRungsY.isNotEmpty()

    fun getHorizontalRungsY(): FloatArray = horizontalRungsY.copyOf()

    fun lockViewport(topPx: Int, bottomPx: Int) {
        val topF = topPx.toFloat()
        val botF = bottomPx.toFloat()
        if (lockedTopY == topF && lockedBottomY == botF && horizontalRungsY.isNotEmpty()) return

        lockedTopY = topF
        lockedBottomY = botF
        val span = (lockedBottomY - lockedTopY).coerceAtLeast(1f)

        horizontalRungsY = floatArrayOf(
            lockedTopY,
            lockedTopY + span * 0.355f,
            lockedTopY + span * 0.455f,
            lockedTopY + span * 0.775f,
            lockedBottomY,
        )
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (deferDrawingToHardwareRenderer) return
        if (horizontalRungsY.isEmpty()) return
        if (!SenviaPreferences.natureModifierEnabled(context)) return

        val dusk = SenviaPreferences.softHomeSpecsDisplay(context)
        drawVerticalStems(canvas, lockedTopY, lockedBottomY, dusk)
        drawHorizontalVineSpline(canvas, horizontalRungsY[0], rungIdx = 0, dusk = dusk)
        drawHorizontalVineSpline(canvas, horizontalRungsY[horizontalRungsY.lastIndex], rungIdx = 4, dusk = dusk)
    }

    private fun drawVerticalStems(canvas: Canvas, topY: Float, bottomY: Float, dusk: Boolean) {
        val w = width.toFloat().coerceAtLeast(1f)
        if (w <= 48f || bottomY <= topY + 24f) return
        val d = resources.displayMetrics.density
        val leftX = 7f * d
        val rightX = w - 7f * d
        val segs = 7
        val dy = (bottomY - topY) / segs.toFloat()

        for (side in 0..1) {
            val baseX = if (side == 0) leftX else rightX
            val dir = if (side == 0) 1f else -1f
            splinePath.reset()
            splinePath.moveTo(baseX, topY)
            for (i in 0 until segs) {
                val y0 = topY + i * dy
                val y1 = y0 + dy
                val wave = if (i % 2 == 0) 4.2f * d * dir else -2.8f * d * dir
                splinePath.quadTo(baseX + wave, (y0 + y1) * 0.5f, baseX, y1)
            }
            vineStemPaint.strokeWidth = 2.4f * d
            vineStemPaint.color = if (dusk) 0xAA173E2B.toInt() else 0xBB1E5637.toInt()
            canvas.drawPath(splinePath, vineStemPaint)

            vineStemPaint.strokeWidth = 1.2f * d
            vineStemPaint.color = if (dusk) 0x99387D58.toInt() else 0xAA48A86E.toInt()
            canvas.drawPath(splinePath, vineStemPaint)
        }
    }

    private fun drawHorizontalVineSpline(canvas: Canvas, rungY: Float, rungIdx: Int, dusk: Boolean) {
        val w = width.toFloat().coerceAtLeast(1f)
        if (w <= 48f) return
        val d = resources.displayMetrics.density
        val xStart = 8f * d
        val xEnd = w - 8f * d
        val segs = 6
        val dx = (xEnd - xStart) / segs.toFloat()

        splinePath.reset()
        splinePath.moveTo(xStart, rungY)
        for (i in 0 until segs) {
            val x0 = xStart + i * dx
            val x1 = x0 + dx
            val amp = (if ((i + rungIdx) % 2 == 0) -2.8f else 2.8f) * d
            val cx = (x0 + x1) * 0.5f
            val cy = rungY + amp
            splinePath.quadTo(cx, cy, x1, rungY)

            val ang = atan2(rungY - cy, x1 - cx) + (if (i % 2 == 0) 0.72f else -0.72f)
            drawSmallBorderLeaf(canvas, cx, cy, ang, 6.2f * d, dusk)
        }

        vineStemPaint.strokeWidth = 2.2f * d
        vineStemPaint.color = if (dusk) 0xBB1A4731.toInt() else 0xCC236841.toInt()
        canvas.drawPath(splinePath, vineStemPaint)

        vineStemPaint.strokeWidth = 1.0f * d
        vineStemPaint.color = if (dusk) 0x99529E73.toInt() else 0xAA7CE8A2.toInt()
        canvas.drawPath(splinePath, vineStemPaint)

        blossomPaint.color = if (dusk) 0xCCE8CA78.toInt() else 0xDDFFE074.toInt()
        canvas.drawCircle(xStart + 10f * d, rungY, 2.2f * d, blossomPaint)
        canvas.drawCircle(xEnd - 10f * d, rungY, 2.2f * d, blossomPaint)
    }

    private fun drawSmallBorderLeaf(
        canvas: Canvas,
        ox: Float,
        oy: Float,
        ang: Float,
        len: Float,
        dusk: Boolean,
    ) {
        val ca = cos(ang)
        val sa = sin(ang)
        val nx = -sa
        val ny = ca
        val hw = len * 0.36f
        val tx = ox + ca * len
        val ty = oy + sa * len
        val mx = ox + ca * (len * 0.45f)
        val my = oy + sa * (len * 0.45f)

        leafPath.reset()
        leafPath.moveTo(ox, oy)
        leafPath.quadTo(mx + nx * hw, my + ny * hw, tx, ty)
        leafPath.quadTo(mx - nx * hw, my - ny * hw, ox, oy)
        leafPath.close()

        leafPaint.color = if (dusk) 0xC82F7550.toInt() else 0xD83FA868.toInt()
        canvas.drawPath(leafPath, leafPaint)
    }
}

/**
 * SenviaHomeObjectTileHandler manages placement, visibility, and stacking order of Home screen objects
 * (`MEDIA_PLAYER`, `WEBCAM_TILES`, `GUARD_ALERTS`, `COGNITIVE_BAR`) so Media Player & HUD never collide with tiles.
 */
object SenviaHomeObjectTileHandler {
    private const val PREF_FILE = "senvia_home_objects_v1"
    private const val KEY_SLOT_MODE = "hud_slot_mode"
    private const val KEY_ALWAYS_SHOW_MEDIA = "always_show_media_playing"
    private const val KEY_HUD_ORDER = "hud_objects_order"

    const val SLOT_ABOVE_TILES = "ABOVE_TILES"
    const val SLOT_BELOW_TILES = "BELOW_TILES"

    const val OBJ_MEDIA = "media_player"
    const val OBJ_TILES = "webcam_tiles"
    const val OBJ_GUARD = "guard_alerts"
    const val OBJ_COGNITIVE = "cognitive_bar"
    const val OBJ_SENTIA_MIND = "sentia_mind"
    const val OBJ_SENTIA_USER_STATE = "sentia_user_state"

    private val defaultHudOrder = listOf(OBJ_MEDIA, OBJ_GUARD, OBJ_COGNITIVE)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    fun hudSlotMode(ctx: Context): String {
        val raw = prefs(ctx).getString(KEY_SLOT_MODE, SLOT_ABOVE_TILES) ?: SLOT_ABOVE_TILES
        return if (raw == SLOT_BELOW_TILES) SLOT_BELOW_TILES else SLOT_ABOVE_TILES
    }

    fun setHudSlotMode(ctx: Context, mode: String) {
        val safe = if (mode == SLOT_BELOW_TILES) SLOT_BELOW_TILES else SLOT_ABOVE_TILES
        prefs(ctx).edit().putString(KEY_SLOT_MODE, safe).apply()
    }

    fun isAlwaysShowMediaWhilePlaying(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_ALWAYS_SHOW_MEDIA, true)

    fun setAlwaysShowMediaWhilePlaying(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ALWAYS_SHOW_MEDIA, enabled).apply()
    }

    fun isObjectVisible(ctx: Context, objectId: String): Boolean =
        prefs(ctx).getBoolean("vis_$objectId", true)

    fun setObjectVisible(ctx: Context, objectId: String, visible: Boolean) {
        prefs(ctx).edit().putBoolean("vis_$objectId", visible).apply()
    }

    fun hudOrder(ctx: Context): List<String> {
        val raw = prefs(ctx).getString(KEY_HUD_ORDER, null).orEmpty()
        val parsed = raw.split(',').map { it.trim() }.filter { it in defaultHudOrder }.distinct()
        return if (parsed.size == defaultHudOrder.size) parsed else defaultHudOrder
    }

    fun moveHudObject(ctx: Context, objectId: String, delta: Int) {
        val list = hudOrder(ctx).toMutableList()
        val idx = list.indexOf(objectId)
        if (idx < 0) return
        val next = (idx + delta).coerceIn(0, list.lastIndex)
        if (next == idx) return
        list.removeAt(idx)
        list.add(next, objectId)
        prefs(ctx).edit().putString(KEY_HUD_ORDER, list.joinToString(",")).apply()
    }

    fun resetDefaults(ctx: Context) {
        prefs(ctx).edit()
            .putString(KEY_SLOT_MODE, SLOT_ABOVE_TILES)
            .putBoolean(KEY_ALWAYS_SHOW_MEDIA, true)
            .putString(KEY_HUD_ORDER, defaultHudOrder.joinToString(","))
            .putBoolean("vis_$OBJ_MEDIA", true)
            .putBoolean("vis_$OBJ_TILES", true)
            .putBoolean("vis_$OBJ_GUARD", true)
            .putBoolean("vis_$OBJ_COGNITIVE", true)
            .putBoolean("vis_$OBJ_SENTIA_MIND", true)
            .putBoolean("vis_$OBJ_SENTIA_USER_STATE", true)
            .apply()
    }

    fun applyToHomeHud(
        ctx: Context,
        topHud: LinearLayout,
        headerView: View,
        mediaView: View,
        guardView: View,
        cognitiveView: View,
        tileStripHost: View,
        mediaIsPlaying: Boolean,
    ) {
        val order = hudOrder(ctx)
        val viewForId = mapOf(
            OBJ_MEDIA to mediaView,
            OBJ_GUARD to guardView,
            OBJ_COGNITIVE to cognitiveView,
        )
        val desiredViews = listOf(headerView) + order.mapNotNull { viewForId[it] }
        var sameOrder = topHud.childCount == desiredViews.size
        if (sameOrder) {
            for (i in desiredViews.indices) {
                if (topHud.getChildAt(i) !== desiredViews[i]) {
                    sameOrder = false
                    break
                }
            }
        }
        if (!sameOrder) {
            topHud.removeAllViews()
            for (v in desiredViews) {
                topHud.addView(v)
            }
        }

        tileStripHost.visibility = if (isObjectVisible(ctx, OBJ_TILES)) View.VISIBLE else View.GONE
        if (!isObjectVisible(ctx, OBJ_GUARD)) {
            guardView.visibility = View.GONE
        }
        if (!isObjectVisible(ctx, OBJ_COGNITIVE)) {
            cognitiveView.visibility = View.GONE
        }
        val allowMedia = isObjectVisible(ctx, OBJ_MEDIA) || (isAlwaysShowMediaWhilePlaying(ctx) && mediaIsPlaying)
        if (!allowMedia) {
            mediaView.visibility = View.GONE
        }
    }

    private fun labelForObject(id: String): String = when (id) {
        OBJ_MEDIA -> "Media Player Deck & Video"
        OBJ_TILES -> "Webcam & Custom Tiles Grid"
        OBJ_GUARD -> "Guard Security Alert Banner"
        OBJ_COGNITIVE -> "Cognitive Core & Telemetry"
        OBJ_SENTIA_MIND -> "Sentia Situational Mind Tile (64x32)"
        OBJ_SENTIA_USER_STATE -> "Sentia User State Model Tile (64x32)"
        else -> id
    }

    fun showHomeObjectsDialog(activity: Activity, onApplied: () -> Unit) {
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val root = ScrollView(activity)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = (14f * d).toInt()
            setPadding(p, p, p, p)
            setBackgroundColor(SenviaUiChrome.BG_DEEP)
        }
        root.addView(col)

        fun pillBtn(label: String, stroke: Int, fill: Int = 0xFF0E252B.toInt(), fn: () -> Unit): Button =
            Button(activity).apply {
                text = label
                typeface = tf
                textSize = 10.6f
                isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((10f * d).toInt(), (7f * d).toInt(), (10f * d).toInt(), (7f * d).toInt())
                setTextColor(SenviaUiChrome.TEXT_ICE)
                background = SenviaUiChrome.roundedPanel(fill, stroke, 9f * d, 1)
                setOnClickListener { fn() }
            }

        lateinit var rebuildDialog: () -> Unit
        rebuildDialog = {
            col.removeAllViews()
            col.addView(TextView(activity).apply {
                text = "HOME OBJECTS & TILE PLACEMENT // ZERO-OVERLAP"
                typeface = tf; textSize = 12f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                setPadding(0, 0, 0, (4f * d).toInt())
            })
            col.addView(TextView(activity).apply {
                text = "Controls Home object slots, non-overlapping Media Player vs Webcam Tile geometry, and HUD stack order."
                typeface = tf; textSize = 10.4f
                setTextColor(SenviaUiChrome.MUTED_SLATE)
                setPadding(0, 0, 0, (8f * d).toInt())
            })

            val alwaysPlaying = isAlwaysShowMediaWhilePlaying(activity)
            col.addView(pillBtn(
                label = "Always Show Media Player While Playing: ${if (alwaysPlaying) "ON ✓" else "OFF"}",
                stroke = if (alwaysPlaying) 0xFF22C55E.toInt() else SenviaUiChrome.MUTED_SLATE,
                fill = if (alwaysPlaying) 0xFF103321.toInt() else 0xFF161D24.toInt(),
            ) {
                setAlwaysShowMediaWhilePlaying(activity, !alwaysPlaying)
                onApplied()
                rebuildDialog()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (8f * d).toInt()
                }
            })

            val slotMode = hudSlotMode(activity)
            val slotRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (10f * d).toInt()
                }
            }
            slotRow.addView(pillBtn(
                label = "Media & HUD Above Tiles${if (slotMode == SLOT_ABOVE_TILES) " ✓" else ""}",
                stroke = if (slotMode == SLOT_ABOVE_TILES) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL,
                fill = if (slotMode == SLOT_ABOVE_TILES) 0xFF103542.toInt() else 0xFF0A171D.toInt(),
            ) {
                setHudSlotMode(activity, SLOT_ABOVE_TILES)
                onApplied()
                rebuildDialog()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (5f * d).toInt() }
            })
            slotRow.addView(pillBtn(
                label = "Media & HUD Below Tiles${if (slotMode == SLOT_BELOW_TILES) " ✓" else ""}",
                stroke = if (slotMode == SLOT_BELOW_TILES) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL,
                fill = if (slotMode == SLOT_BELOW_TILES) 0xFF103542.toInt() else 0xFF0A171D.toInt(),
            ) {
                setHudSlotMode(activity, SLOT_BELOW_TILES)
                onApplied()
                rebuildDialog()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            col.addView(slotRow)

            col.addView(TextView(activity).apply {
                text = "HUD Stack Order & Visibility"
                typeface = tf; textSize = 11f
                setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                setPadding(0, 0, 0, (4f * d).toInt())
            })

            val orderedHud = hudOrder(activity)
            for ((idx, id) in orderedHud.withIndex()) {
                val vis = isObjectVisible(activity, id)
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = SenviaUiChrome.roundedPanel(0xFF0B1C23.toInt(), SenviaUiChrome.BORDER_TEAL, 9f * d, 1)
                    setPadding((8f * d).toInt(), (6f * d).toInt(), (8f * d).toInt(), (6f * d).toInt())
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = (5f * d).toInt()
                    }
                }
                row.addView(TextView(activity).apply {
                    text = "${idx + 1}. ${labelForObject(id)}"
                    typeface = tf; textSize = 10.6f
                    setTextColor(if (vis) SenviaUiChrome.TEXT_ICE else SenviaUiChrome.MUTED_SLATE)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(pillBtn(
                    if (vis) "Shown" else "Hidden",
                    if (vis) 0xFF22C55E.toInt() else 0xFFEF4444.toInt(),
                    if (vis) 0xFF103321.toInt() else 0xFF2C1317.toInt(),
                ) {
                    setObjectVisible(activity, id, !vis)
                    onApplied()
                    rebuildDialog()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = (4f * d).toInt() }
                })
                row.addView(pillBtn("▲", SenviaUiChrome.PRIMARY_CYAN) {
                    moveHudObject(activity, id, -1)
                    onApplied()
                    rebuildDialog()
                }.apply {
                    isEnabled = idx > 0
                    alpha = if (idx > 0) 1f else 0.4f
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = (4f * d).toInt() }
                })
                row.addView(pillBtn("▼", SenviaUiChrome.PRIMARY_CYAN) {
                    moveHudObject(activity, id, 1)
                    onApplied()
                    rebuildDialog()
                }.apply {
                    isEnabled = idx < orderedHud.lastIndex
                    alpha = if (idx < orderedHud.lastIndex) 1f else 0.4f
                })
                col.addView(row)
            }

            val tilesVis = isObjectVisible(activity, OBJ_TILES)
            val tilesRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = SenviaUiChrome.roundedPanel(0xFF0B1C23.toInt(), SenviaUiChrome.BORDER_TEAL, 9f * d, 1)
                setPadding((8f * d).toInt(), (6f * d).toInt(), (8f * d).toInt(), (6f * d).toInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (2f * d).toInt()
                    bottomMargin = (8f * d).toInt()
                }
            }
            tilesRow.addView(TextView(activity).apply {
                text = labelForObject(OBJ_TILES)
                typeface = tf; textSize = 10.6f
                setTextColor(if (tilesVis) SenviaUiChrome.TEXT_ICE else SenviaUiChrome.MUTED_SLATE)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            tilesRow.addView(pillBtn(
                if (tilesVis) "Shown" else "Hidden",
                if (tilesVis) 0xFF22C55E.toInt() else 0xFFEF4444.toInt(),
                if (tilesVis) 0xFF103321.toInt() else 0xFF2C1317.toInt(),
            ) {
                setObjectVisible(activity, OBJ_TILES, !tilesVis)
                onApplied()
                rebuildDialog()
            })
            col.addView(tilesRow)

            col.addView(TextView(activity).apply {
                text = "Sentia Situational Mind & User State Model Tiles"
                typeface = tf; textSize = 11f
                setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                setPadding(0, 0, 0, (4f * d).toInt())
            })
            for (sObj in listOf(OBJ_SENTIA_MIND, OBJ_SENTIA_USER_STATE)) {
                val sVis = isObjectVisible(activity, sObj)
                val sRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = SenviaUiChrome.roundedPanel(0xFF0B1C23.toInt(), SenviaUiChrome.BORDER_TEAL, 9f * d, 1)
                    setPadding((8f * d).toInt(), (6f * d).toInt(), (8f * d).toInt(), (6f * d).toInt())
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = (5f * d).toInt()
                    }
                }
                sRow.addView(TextView(activity).apply {
                    text = labelForObject(sObj)
                    typeface = tf; textSize = 10.4f
                    setTextColor(if (sVis) SenviaUiChrome.TEXT_ICE else SenviaUiChrome.MUTED_SLATE)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                sRow.addView(pillBtn(
                    if (sVis) "Active ✓" else "Off",
                    if (sVis) 0xFF22C55E.toInt() else 0xFFEF4444.toInt(),
                    if (sVis) 0xFF103321.toInt() else 0xFF2C1317.toInt(),
                ) {
                    setObjectVisible(activity, sObj, !sVis)
                    com.senvia.workspace.audio.EngineEarActiveBus.notifyChanged()
                    onApplied()
                    rebuildDialog()
                })
                col.addView(sRow)
            }
            col.addView(pillBtn(
                "🎨 Pixel Renderer Palette: ${com.senvia.workspace.audio.SentiaPixelRenderer.activePalette.label}",
                SenviaUiChrome.PRIMARY_CYAN,
            ) {
                com.senvia.workspace.audio.SentiaPixelRenderer.activePalette =
                    com.senvia.workspace.audio.SentiaPixelRenderer.activePalette.next()
                com.senvia.workspace.audio.SentiaMindSharedBus.notifyEngineFrameUpdated()
                com.senvia.workspace.audio.EngineEarActiveBus.notifyChanged()
                onApplied()
                rebuildDialog()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (8f * d).toInt()
                }
            })

            col.addView(pillBtn("Reset Home Objects to Default", SenviaUiChrome.ACCENT_GOLD, 0xFF241B0B.toInt()) {
                resetDefaults(activity)
                onApplied()
                rebuildDialog()
                Toast.makeText(activity, "Home Objects layout reset to default", Toast.LENGTH_SHORT).show()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
        }
        rebuildDialog()

        AlertDialog.Builder(activity)
            .setView(root)
            .setPositiveButton("Done", null)
            .show()
    }
}

/**
 * Clean, distraction-free alternate Shell Homescreen (`SenviaPreferences.HOME_MODE_SIMPLE`).
 * Users can pin any installed Android app or built-in Senvia module, reorder/remove shortcuts
 * via long-press, launch the Phone/Sentia/Apps drawer from the bottom dock, switch themes
 * (including early-computer Amber/Green CRT + Retro Digital font), or jump back to Canopy.
 * Pure Android SDK (`android.*`) — zero `androidx.*` imports.
 */
class SimpleShellHomeView(
    private val hostActivity: Activity,
) : LinearLayout(hostActivity) {

    var onSwitchToCanopy: (() -> Unit)? = null
    var onOpenSenviaModule: ((String) -> Unit)? = null
    var onOpenAllApps: (() -> Unit)? = null
    var onOpenSettings: (() -> Unit)? = null
    var onOpenDialer: (() -> Unit)? = null
    var onOpenSentia: (() -> Unit)? = null

    private val uiHandler = Handler(Looper.getMainLooper())
    private val clockPaint = Paint()
    private val clockText: TextView = TextView(hostActivity)
    private val dateSubText: TextView = TextView(hostActivity)
    private val addHeaderBtn: Button = Button(hostActivity)
    private val canopyHeaderBtn: Button = Button(hostActivity)
    private val cfgHeaderBtn: Button = Button(hostActivity)
    private val gridScroll: ScrollView = ScrollView(hostActivity)
    private val gridCol: LinearLayout = LinearLayout(hostActivity)
    private val dockRow: LinearLayout = LinearLayout(hostActivity)
    private val topBar: LinearLayout = LinearLayout(hostActivity)
    private var lastColCount: Int = 0
    private var iconRefreshRequested: Boolean = false
    private var clockAttached: Boolean = false

    private val clockFmt = SimpleDateFormat("HH:mm", Locale.US)
    private val dateFmt = SimpleDateFormat("EEE, MMM d", Locale.US)

    private val clockTick = object : Runnable {
        override fun run() {
            if (visibility == View.VISIBLE && clockAttached) {
                updateClockLabels()
                val nextMs = if (SenviaPreferences.sentiaCoreActiveCached) 15_000L else 60_000L
                uiHandler.postDelayed(this, nextMs)
            }
        }
    }

    init {
        orientation = VERTICAL
        setWillNotDraw(false)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val padH = (14f * d).roundToInt()
        val padV = (12f * d).roundToInt()
        setPadding(padH, padV, padH, padV)

        topBar.apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (4f * d).roundToInt(), 0, (12f * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val clockCol = LinearLayout(hostActivity).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        clockText.apply {
            maxLines = 1
            text = "00:00"
        }
        dateSubText.apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, (2f * d).roundToInt(), 0, 0)
        }
        clockCol.addView(clockText)
        clockCol.addView(dateSubText)
        topBar.addView(clockCol)

        configureHeaderPill(addHeaderBtn, "+ Add App") {
            showAddAppsDialog(hostActivity) { refreshHomeGrid() }
        }
        configureHeaderPill(canopyHeaderBtn, "⊞ Canopy") {
            SenviaPreferences.setShellHomeMode(hostActivity, SenviaPreferences.HOME_MODE_CANOPY)
            onSwitchToCanopy?.invoke()
        }
        configureHeaderPill(cfgHeaderBtn, "⚙ Config") {
            onOpenSettings?.invoke()
        }
        topBar.addView(addHeaderBtn)
        topBar.addView(canopyHeaderBtn)
        topBar.addView(cfgHeaderBtn)
        addView(topBar)

        gridScroll.apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
        }
        gridCol.apply {
            orientation = VERTICAL
            setPadding(0, (4f * d).roundToInt(), 0, (14f * d).roundToInt())
        }
        gridScroll.addView(gridCol)
        addView(gridScroll)

        dockRow.apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (10f * d).roundToInt(), 0, (2f * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        addView(dockRow)

        refreshHomeGrid()
    }

    private fun configureHeaderPill(btn: Button, label: String, onClick: () -> Unit) {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        btn.apply {
            text = label
            isAllCaps = false
            maxLines = 1
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            setPadding((10f * d).roundToInt(), (8f * d).roundToInt(), (10f * d).roundToInt(), (8f * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = (5f * d).roundToInt()
            }
            setOnClickListener { onClick() }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        clockAttached = true
        updateClockLabels()
        uiHandler.removeCallbacks(clockTick)
        uiHandler.postDelayed(clockTick, 15_000L)
    }

    override fun onDetachedFromWindow() {
        clockAttached = false
        uiHandler.removeCallbacks(clockTick)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val cols = if (w > h && w > 0) 6 else 4
        if (cols != lastColCount && w > 0) {
            post { refreshHomeGrid() }
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val preset = SenviaPreferences.themePreset(context)
        if (preset.isRetroComputerCrt) {
            val d = resources.displayMetrics.density.coerceAtLeast(1f)
            clockPaint.style = Paint.Style.STROKE
            clockPaint.strokeWidth = 1.0f
            clockPaint.color = 0x22000000
            val stepY = (4.0f * d).coerceAtLeast(3.0f)
            var y = 0f
            val hF = height.toFloat()
            val wF = width.toFloat()
            while (y < hF) {
                canvas.drawLine(0f, y, wF, y, clockPaint)
                y += stepY
            }
            clockPaint.strokeWidth = (1.6f * d).coerceAtLeast(1.5f)
            clockPaint.color = (SenviaUiChrome.PRIMARY_CYAN and 0x00FFFFFF) or 0x38000000
            canvas.drawRect(1f, 1f, wF - 1f, hF - 1f, clockPaint)
        }
    }

    private fun updateClockLabels() {
        val now = Date()
        val preset = SenviaPreferences.themePreset(context)
        val tf = SenviaPreferences.activeTypeface(context)
        val fs = SenviaPreferences.fontScale(context)
        clockText.typeface = tf
        clockText.textSize = 30.0f * fs
        clockText.setTextColor(SenviaUiChrome.PRIMARY_CYAN)
        clockText.text = clockFmt.format(now)

        dateSubText.typeface = tf
        dateSubText.textSize = 10.2f * fs
        dateSubText.setTextColor(SenviaUiChrome.ACCENT_GOLD)
        dateSubText.text = "${dateFmt.format(now)}  •  ${preset.label.substringBefore(" (")}"
    }

    fun refreshHomeGrid() {
        SenviaUiChrome.syncFromContext(hostActivity)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(hostActivity)
        val fs = SenviaPreferences.fontScale(hostActivity)
        val preset = SenviaPreferences.themePreset(hostActivity)

        setBackgroundColor(SenviaUiChrome.BG_ABYSS)
        updateClockLabels()

        fun styleTopPill(b: Button, stroke: Int) {
            b.typeface = tf
            b.textSize = 10.6f * fs
            b.setTextColor(SenviaUiChrome.TEXT_ICE)
            b.background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, stroke, 12f * d, 2)
        }
        styleTopPill(addHeaderBtn, SenviaUiChrome.PRIMARY_CYAN)
        styleTopPill(canopyHeaderBtn, SenviaUiChrome.ACCENT_GOLD)
        styleTopPill(cfgHeaderBtn, SenviaUiChrome.BORDER_TEAL)
        val langCode = com.senvia.workspace.config.SenviaLocaleManager.effectiveLanguageCode(hostActivity)
        addHeaderBtn.text = com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes.translateUiText(langCode, "+ Add App") ?: "+ Add App"
        canopyHeaderBtn.text = com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes.translateUiText(langCode, "⊞ Canopy") ?: "⊞ Canopy"
        cfgHeaderBtn.text = com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes.translateUiText(langCode, "⚙ Config") ?: "⚙ Config"

        val entries = SenviaPreferences.listSimpleHomeApps(hostActivity)
        val cachedLaunchables = SenviaPackageCache.peekLaunchables()
        if (cachedLaunchables.isEmpty() && !iconRefreshRequested && entries.any { it.kind == "app" }) {
            iconRefreshRequested = true
            SenviaPackageCache.loadLaunchablesAsync(hostActivity, force = false, activityForCallback = hostActivity) {
                refreshHomeGrid()
            }
        }
        val iconByKey = HashMap<String, android.graphics.drawable.Drawable>(cachedLaunchables.size)
        for (la in cachedLaunchables) {
            iconByKey["${la.packageName}/${la.activityName}"] = la.icon
        }

        val wPx = if (width > 0) width else resources.displayMetrics.widthPixels
        val hPx = if (height > 0) height else resources.displayMetrics.heightPixels
        val formFactor = SenviaAdaptiveFormFactorAndEcoGovernor.resolveActiveMode(hostActivity, wPx, hPx)
        val cols = when {
            formFactor == HomeFormFactorMode.FOLDABLE_DUAL_PANE -> 3
            wPx > hPx -> 6
            else -> 4
        }
        lastColCount = cols

        gridCol.removeAllViews()
        if (formFactor == HomeFormFactorMode.WATCH_COMPACT) {
            topBar.visibility = View.GONE
            dockRow.visibility = View.GONE
            SenviaAdaptiveFormFactorAndEcoGovernor.populateWatchCompactHome(
                hostActivity, gridCol, clockFmt.format(System.currentTimeMillis()), tf
            ) { refreshHomeGrid() }
            invalidate()
            return
        }
        if (formFactor == HomeFormFactorMode.FOLDABLE_OUTER_COVER) {
            topBar.visibility = View.GONE
            dockRow.visibility = View.GONE
            SenviaWatchFaceAndHomeLayouts.populateFoldableOuterCoverHome(
                hostActivity, gridCol, tf
            ) { refreshHomeGrid() }
            invalidate()
            return
        }
        topBar.visibility = View.VISIBLE
        dockRow.visibility = View.VISIBLE
        val activeAltLayout = SenviaWatchFaceAndHomeLayouts.homeLayoutMode(hostActivity)
        val explicitForm = SenviaAdaptiveFormFactorAndEcoGovernor.configuredMode(hostActivity)
        if (explicitForm != HomeFormFactorMode.FOLDABLE_DUAL_PANE &&
            (activeAltLayout == AlternateHomeLayoutMode.COGNITIVE_HEX_COCKPIT || activeAltLayout == AlternateHomeLayoutMode.STEWARD_CONSOLE_ALTAR)
        ) {
            if (activeAltLayout == AlternateHomeLayoutMode.COGNITIVE_HEX_COCKPIT) {
                SenviaWatchFaceAndHomeLayouts.buildCognitiveHexCockpit(hostActivity, gridCol, tf) { refreshHomeGrid() }
            } else {
                SenviaWatchFaceAndHomeLayouts.buildStewardConsoleAltar(hostActivity, gridCol, tf) { refreshHomeGrid() }
            }
            dockRow.removeAllViews()
            fun addAltDockBtn(label: String, stroke: Int, onClick: () -> Unit) {
                dockRow.addView(Button(hostActivity).apply {
                    text = label; typeface = tf; textSize = 9.8f * fs; isAllCaps = false; maxLines = 1
                    minHeight = 0; minimumHeight = 0; setTextColor(SenviaUiChrome.TEXT_ICE)
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, stroke, 14f * d, 2)
                    setPadding((4f * d).roundToInt(), (10f * d).roundToInt(), (4f * d).roundToInt(), (10f * d).roundToInt())
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins((3f * d).roundToInt(), 0, (3f * d).roundToInt(), 0) }
                    setOnClickListener { onClick() }
                })
            }
            addAltDockBtn("Phone", SenviaUiChrome.PRIMARY_CYAN) { onOpenDialer?.invoke() }
            addAltDockBtn("Sentia", SenviaUiChrome.PRIMARY_CYAN) { onOpenSentia?.invoke() }
            addAltDockBtn("🧭 Nav", SenviaUiChrome.ACCENT_GOLD) { SenviaQuickNavAndAdbStream.showQuickNavDialog(hostActivity, tf, dockRow) }
            addAltDockBtn("All Apps", SenviaUiChrome.ACCENT_GOLD) { onOpenAllApps?.invoke() }
            addAltDockBtn("Theme", SenviaUiChrome.BORDER_TEAL) { showQuickThemeAndHomeDialog() }
            invalidate()
            return
        }
        if (formFactor == HomeFormFactorMode.FOLDABLE_DUAL_PANE) {
            val splitRow = LinearLayout(hostActivity).apply {
                orientation = HORIZONTAL
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val leftCol = LinearLayout(hostActivity).apply {
                orientation = VERTICAL
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            val hingeGap = View(hostActivity).apply {
                layoutParams = LayoutParams((20f * d).roundToInt(), 1)
            }
            val rightDeck = SenviaAdaptiveFormFactorAndEcoGovernor.buildFoldableCompanionDeck(hostActivity, tf) {
                refreshHomeGrid()
            }.apply {
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            val gridHeader = TextView(hostActivity).apply {
                text = "PINNED WORKSPACE APPS (${entries.size})"
                typeface = tf; textSize = 9.2f * fs; setTextColor(SenviaUiChrome.MUTED_SLATE)
                setPadding(0, 0, 0, (6f * d).roundToInt())
            }
            leftCol.addView(gridHeader)
            entries.chunked(3).forEach { chunk ->
                val r = LinearLayout(hostActivity).apply {
                    orientation = HORIZONTAL
                    layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (6f * d).roundToInt() }
                }
                chunk.forEach { e ->
                    r.addView(Button(hostActivity).apply {
                        text = e.label; typeface = tf; textSize = 9.2f * fs; isAllCaps = false; maxLines = 1
                        minHeight = 0; minimumHeight = 0
                        setPadding((6 * d).roundToInt(), (10 * d).roundToInt(), (6 * d).roundToInt(), (10 * d).roundToInt())
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 11f * d, 1)
                        setTextColor(SenviaUiChrome.TEXT_ICE)
                        layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0) }
                        setOnClickListener { launchEntry(e) }
                    })
                }
                repeat(3 - chunk.size) { r.addView(View(hostActivity).apply { layoutParams = LayoutParams(0, 1, 1f) }) }
                leftCol.addView(r)
            }
            splitRow.addView(leftCol); splitRow.addView(hingeGap); splitRow.addView(rightDeck)
            gridCol.addView(splitRow)
            dockRow.removeAllViews()
            fun addFoldDockBtn(label: String, stroke: Int, onClick: (View) -> Unit) {
                dockRow.addView(Button(hostActivity).apply {
                    text = label; typeface = tf; textSize = 9.8f * fs; isAllCaps = false; maxLines = 1
                    minHeight = 0; minimumHeight = 0; setTextColor(SenviaUiChrome.TEXT_ICE)
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, stroke, 14f * d, 2)
                    setPadding((4f * d).roundToInt(), (10f * d).roundToInt(), (4f * d).roundToInt(), (10f * d).roundToInt())
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins((3f * d).roundToInt(), 0, (3f * d).roundToInt(), 0) }
                    setOnClickListener { onClick(it) }
                })
            }
            addFoldDockBtn("Phone", SenviaUiChrome.PRIMARY_CYAN) { onOpenDialer?.invoke() }
            addFoldDockBtn("Sentia", SenviaUiChrome.PRIMARY_CYAN) { onOpenSentia?.invoke() }
            addFoldDockBtn("🧭 Nav", SenviaUiChrome.ACCENT_GOLD) { btn -> SenviaQuickNavAndAdbStream.showQuickNavDialog(hostActivity, tf, btn) }
            addFoldDockBtn("Cover", SenviaUiChrome.PRIMARY_CYAN) { SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(hostActivity, HomeFormFactorMode.FOLDABLE_OUTER_COVER); refreshHomeGrid() }
            addFoldDockBtn("Auto Mode", SenviaUiChrome.BORDER_TEAL) { SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(hostActivity, HomeFormFactorMode.AUTO); refreshHomeGrid() }
            invalidate()
            return
        }
        if (entries.isEmpty()) {
            gridCol.addView(TextView(hostActivity).apply {
                typeface = tf
                textSize = 12f * fs
                gravity = Gravity.CENTER
                setTextColor(SenviaUiChrome.MUTED_SLATE)
                setPadding(0, (24f * d).roundToInt(), 0, (14f * d).roundToInt())
                text = "Simple Homescreen is empty — tap + Add App to pin your apps."
            })
        }

        // Render pinned entries + trailing "+ Add App" slot
        val totalCells = entries.size + 1
        var rowLayout: LinearLayout? = null
        val cellMargin = (5f * d).roundToInt()
        for (idx in 0 until totalCells) {
            if (idx % cols == 0) {
                rowLayout = LinearLayout(hostActivity).apply {
                    orientation = HORIZONTAL
                    layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = (10f * d).roundToInt()
                    }
                }
                gridCol.addView(rowLayout)
            }
            if (idx < entries.size) {
                val entry = entries[idx]
                val card = LinearLayout(hostActivity).apply {
                    orientation = VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 16f * d, if (preset.isRetroComputerCrt) 2 else 1)
                    setPadding((6f * d).roundToInt(), (12f * d).roundToInt(), (6f * d).roundToInt(), (10f * d).roundToInt())
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(cellMargin, 0, cellMargin, 0)
                    }
                    setOnClickListener { launchEntry(entry) }
                    setOnLongClickListener {
                        showPinnedEntryMenu(entry, idx, entries.size)
                        true
                    }
                }
                val iconSide = (46f * d).roundToInt()
                val resolvedDrawable = if (entry.kind == "app") {
                    iconByKey["${entry.packageName}/${entry.activityName}"]
                        ?: runCatching { hostActivity.packageManager.getApplicationIcon(entry.packageName) }.getOrNull()
                } else null
                if (resolvedDrawable != null) {
                    card.addView(ImageView(hostActivity).apply {
                        setImageDrawable(resolvedDrawable)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        layoutParams = LayoutParams(iconSide, iconSide)
                    })
                } else {
                    val glyphStr = entry.badgeGlyph.ifBlank { entry.label.take(2).uppercase(Locale.US) }
                    card.addView(TextView(hostActivity).apply {
                        text = glyphStr
                        typeface = tf
                        textSize = 15.5f * fs
                        gravity = Gravity.CENTER
                        setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.PRIMARY_CYAN, 12f * d, 2)
                        layoutParams = LayoutParams(iconSide, iconSide)
                    })
                }
                card.addView(TextView(hostActivity).apply {
                    text = entry.label
                    typeface = tf
                    textSize = 10.6f * fs
                    gravity = Gravity.CENTER
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    setPadding(0, (7f * d).roundToInt(), 0, 0)
                })
                rowLayout?.addView(card)
            } else {
                val addTile = LinearLayout(hostActivity).apply {
                    orientation = VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.ACCENT_GOLD, 16f * d, 2)
                    setPadding((6f * d).roundToInt(), (12f * d).roundToInt(), (6f * d).roundToInt(), (10f * d).roundToInt())
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(cellMargin, 0, cellMargin, 0)
                    }
                    setOnClickListener {
                        showAddAppsDialog(hostActivity) { refreshHomeGrid() }
                    }
                }
                val iconSide = (46f * d).roundToInt()
                addTile.addView(TextView(hostActivity).apply {
                    text = "+"
                    typeface = tf
                    textSize = 22f * fs
                    gravity = Gravity.CENTER
                    setTextColor(SenviaUiChrome.ACCENT_GOLD)
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.ACCENT_GOLD, 12f * d, 1)
                    layoutParams = LayoutParams(iconSide, iconSide)
                })
                addTile.addView(TextView(hostActivity).apply {
                    text = com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes.translateUiText(langCode, "Add App") ?: "Add App"
                    typeface = tf
                    textSize = 10.6f * fs
                    gravity = Gravity.CENTER
                    maxLines = 2
                    setTextColor(SenviaUiChrome.ACCENT_GOLD)
                    setPadding(0, (7f * d).roundToInt(), 0, 0)
                })
                rowLayout?.addView(addTile)
            }
        }
        val rem = totalCells % cols
        if (rem != 0 && rowLayout != null) {
            for (pad in 0 until (cols - rem)) {
                rowLayout.addView(View(hostActivity).apply {
                    layoutParams = LayoutParams(0, 1, 1f).apply { setMargins(cellMargin, 0, cellMargin, 0) }
                })
            }
        }

        // Bottom 4-button dock (1/4 width each)
        dockRow.removeAllViews()
        fun addDockBtn(label: String, stroke: Int, onClick: () -> Unit) {
            dockRow.addView(Button(hostActivity).apply {
                text = label
                typeface = tf
                textSize = 9.9f * fs
                isAllCaps = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                minHeight = 0
                minimumHeight = 0
                minWidth = 0
                minimumWidth = 0
                setTextColor(SenviaUiChrome.TEXT_ICE)
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, stroke, 14f * d, 2)
                setPadding((4f * d).roundToInt(), (11f * d).roundToInt(), (4f * d).roundToInt(), (11f * d).roundToInt())
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins((3f * d).roundToInt(), 0, (3f * d).roundToInt(), 0)
                }
                setOnClickListener { onClick() }
            })
        }
        addDockBtn(com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes.localizeNavTab(langCode, "keypad", "Phone"), SenviaUiChrome.PRIMARY_CYAN) { onOpenDialer?.invoke() }
        addDockBtn(com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes.localizeNavTab(langCode, "webui", "Sentia"), SenviaUiChrome.PRIMARY_CYAN) { onOpenSentia?.invoke() }
        addDockBtn(com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes.localizeNavTab(langCode, "nav", "🧭 Nav"), SenviaUiChrome.ACCENT_GOLD) {
            SenviaQuickNavAndAdbStream.showQuickNavDialog(hostActivity, tf, dockRow)
        }
        addDockBtn(com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes.translateUiText(langCode, "All Apps") ?: "All Apps", SenviaUiChrome.ACCENT_GOLD) { onOpenAllApps?.invoke() }
        addDockBtn(com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes.translateUiText(langCode, "Theme") ?: "Theme", SenviaUiChrome.BORDER_TEAL) { showQuickThemeAndHomeDialog() }
        invalidate()
    }

    private fun launchEntry(entry: SenviaPreferences.SimpleHomeAppEntry) {
        if (entry.kind == "app" && entry.packageName.isNotBlank()) {
            runCatching {
                val intent = if (entry.activityName.isNotBlank()) {
                    val li = Intent(Intent.ACTION_MAIN)
                    li.addCategory(Intent.CATEGORY_LAUNCHER)
                    li.component = ComponentName(entry.packageName, entry.activityName)
                    li.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                    li
                } else {
                    hostActivity.packageManager.getLaunchIntentForPackage(entry.packageName)
                        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        ?: error("No launcher activity")
                }
                hostActivity.startActivity(intent)
            }.onFailure { err ->
                Toast.makeText(hostActivity, "Launch failed: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        } else {
            onOpenSenviaModule?.invoke(entry.senviaAction)
        }
    }

    private fun showPinnedEntryMenu(entry: SenviaPreferences.SimpleHomeAppEntry, idx: Int, count: Int) {
        val opts = ArrayList<String>(4)
        if (idx > 0) opts.add("◀ Move Left")
        if (idx < count - 1) opts.add("▶ Move Right")
        if (entry.kind == "app" && entry.packageName.isNotBlank()) opts.add("⚙ Android App Info")
        opts.add("✕ Remove from Homescreen")
        AlertDialog.Builder(hostActivity)
            .setTitle(entry.label)
            .setItems(opts.toTypedArray()) { _, which ->
                val picked = opts[which]
                when {
                    picked.startsWith("◀") -> {
                        SenviaPreferences.moveSimpleHomeApp(hostActivity, entry.id, -1)
                        refreshHomeGrid()
                    }
                    picked.startsWith("▶") -> {
                        SenviaPreferences.moveSimpleHomeApp(hostActivity, entry.id, 1)
                        refreshHomeGrid()
                    }
                    picked.startsWith("⚙") -> {
                        runCatching {
                            hostActivity.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${entry.packageName}"),
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                    picked.startsWith("✕") -> {
                        SenviaPreferences.removeSimpleHomeApp(hostActivity, entry.id)
                        refreshHomeGrid()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showQuickThemeAndHomeDialog() {
        val ws = SenviaWorkspaceRoot.get(hostActivity)
        val presets = SenviaThemePreset.values()
        val curPreset = SenviaPreferences.themePreset(hostActivity)
        val labels = ArrayList<String>(presets.size + 6)
        for (p in presets) {
            val mark = if (p == curPreset) "● " else "○ "
            labels.add("$mark${p.label}")
        }
        labels.add("Toggle Digital Font (${SenviaPreferences.fontPreset(hostActivity).label.substringBefore(" (")})")
        labels.add("⊞ Layout: Living Canopy (3D Core)")
        labels.add("⬡ Layout: Cognitive Hex Cockpit")
        labels.add("✦ Layout: Steward Console Altar")
        labels.add("▦ Layout: Simple Tile Grid")
        labels.add("⌚ Layout: Watch Chrono Face")
        labels.add("📱 Layout: Foldable Outer Cover")
        labels.add("📖 Layout: Foldable Dual-Pane")
        AlertDialog.Builder(hostActivity)
            .setTitle("Quick Theme & Shell Home")
            .setItems(labels.toTypedArray()) { _, which ->
                when (which) {
                    in 0 until presets.size -> {
                        val chosen = presets[which]
                        SenviaPreferences.setThemePreset(hostActivity, chosen, ws.shellConfig.configFile)
                        ws.shellConfig.reloadNow()
                        ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                        refreshHomeGrid()
                    }
                    presets.size -> {
                        val curF = SenviaPreferences.fontPreset(hostActivity)
                        val nxtF = if (curF == SenviaPreferences.FontPreset.RETRO_DIGITAL) {
                            SenviaPreferences.FontPreset.MONOSPACE
                        } else {
                            SenviaPreferences.FontPreset.RETRO_DIGITAL
                        }
                        SenviaPreferences.setFontPreset(hostActivity, nxtF)
                        ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                        refreshHomeGrid()
                    }
                    presets.size + 1 -> {
                        SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(hostActivity, HomeFormFactorMode.AUTO)
                        SenviaWatchFaceAndHomeLayouts.setHomeLayoutMode(hostActivity, AlternateHomeLayoutMode.LIVING_CANOPY)
                        onSwitchToCanopy?.invoke()
                    }
                    presets.size + 2 -> {
                        SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(hostActivity, HomeFormFactorMode.AUTO)
                        SenviaWatchFaceAndHomeLayouts.setHomeLayoutMode(hostActivity, AlternateHomeLayoutMode.COGNITIVE_HEX_COCKPIT)
                        refreshHomeGrid()
                    }
                    presets.size + 3 -> {
                        SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(hostActivity, HomeFormFactorMode.AUTO)
                        SenviaWatchFaceAndHomeLayouts.setHomeLayoutMode(hostActivity, AlternateHomeLayoutMode.STEWARD_CONSOLE_ALTAR)
                        refreshHomeGrid()
                    }
                    presets.size + 4 -> {
                        SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(hostActivity, HomeFormFactorMode.AUTO)
                        SenviaWatchFaceAndHomeLayouts.setHomeLayoutMode(hostActivity, AlternateHomeLayoutMode.SIMPLE_TILE_GRID)
                        refreshHomeGrid()
                    }
                    presets.size + 5 -> {
                        SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(hostActivity, HomeFormFactorMode.WATCH_COMPACT)
                        SenviaWatchFaceAndHomeLayouts.setHomeLayoutMode(hostActivity, AlternateHomeLayoutMode.SIMPLE_TILE_GRID)
                        refreshHomeGrid()
                    }
                    presets.size + 6 -> {
                        SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(hostActivity, HomeFormFactorMode.FOLDABLE_OUTER_COVER)
                        SenviaWatchFaceAndHomeLayouts.setHomeLayoutMode(hostActivity, AlternateHomeLayoutMode.SIMPLE_TILE_GRID)
                        refreshHomeGrid()
                    }
                    else -> {
                        SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(hostActivity, HomeFormFactorMode.FOLDABLE_DUAL_PANE)
                        SenviaWatchFaceAndHomeLayouts.setHomeLayoutMode(hostActivity, AlternateHomeLayoutMode.SIMPLE_TILE_GRID)
                        refreshHomeGrid()
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    companion object {
        fun showAddAppsDialog(activity: Activity, onChanged: (() -> Unit)? = null) {
            val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
            val tf = SenviaPreferences.activeTypeface(activity)
            val fs = SenviaPreferences.fontScale(activity)

            val root = LinearLayout(activity).apply {
                orientation = VERTICAL
                val pad = (12f * d).roundToInt()
                setPadding(pad, pad, pad, pad)
                setBackgroundColor(SenviaUiChrome.BG_DEEP)
            }
            val searchEd = EditText(activity).apply {
                hint = "Search installed apps or Senvia tools..."
                setHintTextColor(SenviaUiChrome.MUTED_SLATE)
                setTextColor(SenviaUiChrome.TEXT_ICE)
                typeface = tf
                textSize = 12f * fs
                setSingleLine(true)
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_ABYSS, SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
                setPadding((12f * d).roundToInt(), (9f * d).roundToInt(), (12f * d).roundToInt(), (9f * d).roundToInt())
            }
            root.addView(searchEd)

            val chipScroll = HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, (8f * d).roundToInt(), 0, (6f * d).roundToInt())
            }
            val chipRow = LinearLayout(activity).apply { orientation = HORIZONTAL }
            chipScroll.addView(chipRow)
            root.addView(chipScroll)

            val listScroll = ScrollView(activity).apply {
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (360f * d).roundToInt())
            }
            val listCol = LinearLayout(activity).apply { orientation = VERTICAL }
            listScroll.addView(listCol)
            root.addView(listScroll)

            var filterCat = 0 // 0=All, 1=Installed Apps, 2=Senvia OS
            var queryStr = ""
            var installedApps: List<SenviaPackageCache.LaunchableAppEntry> = SenviaPackageCache.peekLaunchables()

            lateinit var renderPicker: () -> Unit
            renderPicker = {
                chipRow.removeAllViews()
                val cats = arrayOf("All", "Installed Apps", "Senvia OS")
                for (ci in cats.indices) {
                    val sel = ci == filterCat
                    chipRow.addView(Button(activity).apply {
                        text = cats[ci]
                        typeface = tf
                        textSize = 10.5f * fs
                        isAllCaps = false
                        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                        setTextColor(if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                        background = SenviaUiChrome.roundedPanel(
                            if (sel) SenviaUiChrome.CARD_TOP else SenviaUiChrome.BG_ABYSS,
                            if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                            10f * d,
                            if (sel) 2 else 1,
                        )
                        setPadding((10f * d).roundToInt(), (6f * d).roundToInt(), (10f * d).roundToInt(), (6f * d).roundToInt())
                        layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            rightMargin = (6f * d).roundToInt()
                        }
                        setOnClickListener { filterCat = ci; renderPicker() }
                    })
                }
                chipRow.addView(Button(activity).apply {
                    text = "Reset Defaults"
                    typeface = tf
                    textSize = 10.5f * fs
                    isAllCaps = false
                    minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                    setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_ABYSS, SenviaUiChrome.PRIMARY_CYAN, 10f * d, 1)
                    setPadding((10f * d).roundToInt(), (6f * d).roundToInt(), (10f * d).roundToInt(), (6f * d).roundToInt())
                    setOnClickListener {
                        SenviaPreferences.resetSimpleHomeAppsToDefault(activity)
                        onChanged?.invoke()
                        renderPicker()
                    }
                })

                listCol.removeAllViews()
                val q = queryStr.trim().lowercase(Locale.US)
                val pinnedIds = SenviaPreferences.listSimpleHomeApps(activity).map { it.id }.toHashSet()

                fun addPickerRow(entry: SenviaPreferences.SimpleHomeAppEntry, subLabelStr: String, iconDrawable: android.graphics.drawable.Drawable?) {
                    val pinned = entry.id in pinnedIds
                    val row = LinearLayout(activity).apply {
                        orientation = HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
                        setPadding((8f * d).roundToInt(), (7f * d).roundToInt(), (8f * d).roundToInt(), (7f * d).roundToInt())
                        layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = (5f * d).roundToInt()
                        }
                    }
                    val icSide = (34f * d).roundToInt()
                    if (iconDrawable != null) {
                        row.addView(ImageView(activity).apply {
                            setImageDrawable(iconDrawable)
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            layoutParams = LayoutParams(icSide, icSide).apply { rightMargin = (8f * d).roundToInt() }
                        })
                    } else {
                        row.addView(TextView(activity).apply {
                            text = entry.badgeGlyph.ifBlank { entry.label.take(2).uppercase(Locale.US) }
                            typeface = tf
                            textSize = 11.5f * fs
                            gravity = Gravity.CENTER
                            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.PRIMARY_CYAN, 8f * d, 1)
                            layoutParams = LayoutParams(icSide, icSide).apply { rightMargin = (8f * d).roundToInt() }
                        })
                    }
                    val txtCol = LinearLayout(activity).apply {
                        orientation = VERTICAL
                        layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    txtCol.addView(TextView(activity).apply {
                        text = entry.label
                        typeface = tf
                        textSize = 11.5f * fs
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(SenviaUiChrome.TEXT_ICE)
                    })
                    txtCol.addView(TextView(activity).apply {
                        text = subLabelStr
                        typeface = tf
                        textSize = 9.0f * fs
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(SenviaUiChrome.MUTED_SLATE)
                    })
                    row.addView(txtCol)

                    row.addView(Button(activity).apply {
                        text = if (pinned) "Added" else "+ Add"
                        typeface = tf
                        textSize = 10.5f * fs
                        isAllCaps = false
                        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                        setTextColor(if (pinned) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                        background = SenviaUiChrome.roundedPanel(
                            if (pinned) SenviaUiChrome.BG_ABYSS else SenviaUiChrome.BG_DEEP,
                            if (pinned) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN,
                            9f * d,
                            if (pinned) 2 else 1,
                        )
                        setPadding((10f * d).roundToInt(), (6f * d).roundToInt(), (10f * d).roundToInt(), (6f * d).roundToInt())
                        setOnClickListener {
                            if (pinned) {
                                SenviaPreferences.removeSimpleHomeApp(activity, entry.id)
                            } else {
                                SenviaPreferences.addSimpleHomeApp(activity, entry)
                            }
                            onChanged?.invoke()
                            renderPicker()
                        }
                    })
                    listCol.addView(row)
                }

                if (filterCat == 0 || filterCat == 2) {
                    for (bi in SenviaPreferences.BUILT_IN_SENVIA_HOME_APPS) {
                        if (q.isEmpty() || bi.label.lowercase(Locale.US).contains(q) || bi.id.contains(q)) {
                            addPickerRow(bi, "Senvia OS Module", null)
                        }
                    }
                }
                if (filterCat == 0 || filterCat == 1) {
                    if (installedApps.isEmpty()) {
                        listCol.addView(TextView(activity).apply {
                            text = "Loading installed apps..."
                            typeface = tf
                            textSize = 11f * fs
                            setTextColor(SenviaUiChrome.MUTED_SLATE)
                            setPadding(0, (10f * d).roundToInt(), 0, (10f * d).roundToInt())
                        })
                    } else {
                        for (app in installedApps) {
                            if (q.isEmpty() || app.labelLower.contains(q) || app.packageLower.contains(q)) {
                                val appEntry = SenviaPreferences.SimpleHomeAppEntry(
                                    id = "app:${app.packageName}/${app.activityName}",
                                    kind = "app",
                                    label = app.label,
                                    packageName = app.packageName,
                                    activityName = app.activityName,
                                )
                                addPickerRow(appEntry, app.packageName, app.icon)
                            }
                        }
                    }
                }
            }

            searchEd.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    queryStr = s?.toString().orEmpty()
                    renderPicker()
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })

            renderPicker()
            if (installedApps.isEmpty()) {
                SenviaPackageCache.loadLaunchablesAsync(activity, force = false, activityForCallback = activity) { fresh ->
                    installedApps = fresh
                    renderPicker()
                }
            }

            AlertDialog.Builder(activity)
                .setTitle("Add Apps to Simple Homescreen")
                .setView(root)
                .setPositiveButton("Done", null)
                .show()
        }
    }
}

