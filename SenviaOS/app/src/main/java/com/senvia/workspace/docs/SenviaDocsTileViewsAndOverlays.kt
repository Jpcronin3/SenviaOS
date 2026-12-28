package com.senvia.workspace.docs

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Base64
import android.view.GestureDetector
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.view.ViewOutlineProvider
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaAppVersion
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.crypto.Ark64UniversalFilePickerDialog
import com.senvia.workspace.crypto.SenviaArk64HighResOpticalEngine
import com.senvia.workspace.obd.CognitiveCoreObdGaugeTileView
import com.senvia.workspace.obd.SenviaObdDashboardOverlay
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.vision.AlpheuVisionBridge
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import com.senvia.workspace.docs.SenviaDocsAndRegistry.CustomPageTile
import com.senvia.workspace.docs.SenviaDocsAndRegistry.camPool
import com.senvia.workspace.docs.SenviaDocsAndRegistry.computeAspectLockedScale
import com.senvia.workspace.docs.SenviaDocsAndRegistry.evaluateFrameLineageDelta
import com.senvia.workspace.docs.SenviaDocsAndRegistry.fetchWebcamFrameBitmap
import com.senvia.workspace.docs.SenviaDocsAndRegistry.updateTileScaleAndZoom
import com.senvia.workspace.docs.SenviaDocsAndRegistry.webcamPollingPaused

// Extracted from SenviaDocsAndRegistry.kt to stay under 100 declarations per file.

class ZoomableBitmapSurfaceView(
    context: Context,
    initialZoom: Float = 1.0f,
    initialPanX: Float = 0.0f,
    initialPanY: Float = 0.0f,
    private val fitInside: Boolean = false,
    private val onTransformChanged: ((Float, Float, Float) -> Unit)? = null,
) : ImageView(context) {
    var zoomFactor: Float = initialZoom.coerceIn(1.0f, 4.0f)
        private set
    var normPanX: Float = initialPanX.coerceIn(-1.0f, 1.0f)
        private set
    var normPanY: Float = initialPanY.coerceIn(-1.0f, 1.0f)
        private set

    private val drawMatrix = Matrix()
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var draggingPan = false

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                zoomFactor = (zoomFactor * detector.scaleFactor).coerceIn(1.0f, 4.0f)
                if (zoomFactor <= 1.02f) {
                    normPanX = 0f
                    normPanY = 0f
                }
                applyZoomMatrix()
                onTransformChanged?.invoke(zoomFactor, normPanX, normPanY)
                return true
            }
        },
    )

    init {
        scaleType = ScaleType.MATRIX
    }

    fun setZoomAndPan(zoom: Float, px: Float = normPanX, py: Float = normPanY) {
        zoomFactor = zoom.coerceIn(1.0f, 4.0f)
        normPanX = if (zoomFactor <= 1.02f) 0f else px.coerceIn(-1.0f, 1.0f)
        normPanY = if (zoomFactor <= 1.02f) 0f else py.coerceIn(-1.0f, 1.0f)
        applyZoomMatrix()
        onTransformChanged?.invoke(zoomFactor, normPanX, normPanY)
    }

    override fun setImageBitmap(bm: Bitmap?) {
        super.setImageBitmap(bm)
        applyZoomMatrix()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyZoomMatrix()
    }

    private fun applyZoomMatrix() {
        val d = drawable ?: return
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (dw <= 0f || dh <= 0f || vw <= 0f || vh <= 0f) return

        val baseScale = if (fitInside) min(vw / dw, vh / dh) else max(vw / dw, vh / dh)
        val totalScale = baseScale * zoomFactor
        val scaledW = dw * totalScale
        val scaledH = dh * totalScale
        val maxShiftX = max(0f, (scaledW - vw) * 0.5f)
        val maxShiftY = max(0f, (scaledH - vh) * 0.5f)
        val tx = (vw - scaledW) * 0.5f + normPanX * maxShiftX
        val ty = (vh - scaledH) * 0.5f + normPanY * maxShiftY

        drawMatrix.reset()
        drawMatrix.postScale(totalScale, totalScale)
        drawMatrix.postTranslate(tx, ty)
        imageMatrix = drawMatrix
    }

    fun handleZoomTouch(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        if (scaleDetector.isInProgress) {
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }
        if (zoomFactor > 1.04f) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchX = event.x
                    lastTouchY = event.y
                    draggingPan = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - lastTouchX
                    val dy = event.y - lastTouchY
                    if (abs(dx) > 4f || abs(dy) > 4f) {
                        draggingPan = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                        val vw = width.toFloat().coerceAtLeast(40f)
                        val vh = height.toFloat().coerceAtLeast(40f)
                        normPanX = (normPanX + dx / (vw * 0.6f)).coerceIn(-1.0f, 1.0f)
                        normPanY = (normPanY + dy / (vh * 0.6f)).coerceIn(-1.0f, 1.0f)
                        lastTouchX = event.x
                        lastTouchY = event.y
                        applyZoomMatrix()
                        onTransformChanged?.invoke(zoomFactor, normPanX, normPanY)
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (draggingPan) {
                        draggingPan = false
                        return true
                    }
                }
            }
        }
        return false
    }
}

/**
 * 8-Handle Aspect-Ratio-Locked Resize Overlay (4 corners + 4 midpoints) activated by double-tap!
 */
class TileAspectResizeFrameView(
    context: Context,
    private val childContent: View,
    private val spec: CustomPageTile,
    private val baseW: Int,
    private val baseH: Int,
    private val isResizeActive: Boolean,
    private val isMoveSource: Boolean,
    private val onSingleTap: () -> Unit,
    private val onDoubleTapToggleResize: () -> Unit,
    private val onLongPressMenu: () -> Unit,
    private val onScaleCommitted: (Float) -> Unit,
) : FrameLayout(context) {

    private val d = resources.displayMetrics.density
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * d
        color = 0xFF041014.toInt()
    }
    private val frameStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * d
    }
    private val boxRect = RectF()
    private var activeHandleIdx = -1
    private var dragStartRawX = 0f
    private var dragStartRawY = 0f
    private var dragStartScale = spec.scaleFactor
    private var liveScale = spec.scaleFactor

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                onSingleTap()
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                onDoubleTapToggleResize()
                return true
            }
            override fun onLongPress(e: MotionEvent) {
                onLongPressMenu()
            }
        },
    )

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        val pad = if (isResizeActive) (7 * d).roundToInt() else (2 * d).roundToInt()
        setPadding(pad, pad, pad, pad)
        addView(childContent, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun handleCenters(w: Float, h: Float): Array< FloatArray > {
        val inset = 5f * d
        val l = inset
        val cx = w * 0.5f
        val r = (w - inset).coerceAtLeast(l)
        val t = inset
        val cy = h * 0.5f
        val b = (h - inset).coerceAtLeast(t)
        return arrayOf(
            floatArrayOf(l, t),   // 0: TL corner
            floatArrayOf(cx, t),  // 1: TC midpoint
            floatArrayOf(r, t),   // 2: TR corner
            floatArrayOf(l, cy),  // 3: ML midpoint
            floatArrayOf(r, cy),  // 4: MR midpoint
            floatArrayOf(l, b),   // 5: BL corner
            floatArrayOf(cx, b),  // 6: BC midpoint
            floatArrayOf(r, b),   // 7: BR corner
        )
    }

    private fun hitResizeHandle(x: Float, y: Float): Int {
        if (!isResizeActive) return -1
        val hitR = 14f * d
        val pts = handleCenters(width.toFloat(), height.toFloat())
        for (i in pts.indices) {
            if (abs(x - pts[i][0]) <= hitR && abs(y - pts[i][1]) <= hitR) {
                return i
            }
        }
        return -1
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!isResizeActive && !isMoveSource) return
        val w = width.toFloat()
        val h = height.toFloat()
        val inset = 4.5f * d
        boxRect.set(inset, inset, w - inset, h - inset)
        frameStroke.color = if (isResizeActive) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN
        canvas.drawRoundRect(boxRect, 12f * d, 12f * d, frameStroke)

        if (isResizeActive) {
            val halfBox = 4.6f * d
            val pts = handleCenters(w, h)
            for (i in pts.indices) {
                val hx = pts[i][0]
                val hy = pts[i][1]
                handlePaint.color = if (i == activeHandleIdx) Color.WHITE else SenviaUiChrome.ACCENT_GOLD
                boxRect.set(hx - halfBox, hy - halfBox, hx + halfBox, hy + halfBox)
                canvas.drawRect(boxRect, handlePaint)
                canvas.drawRect(boxRect, handleStroke)
            }
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (isResizeActive && ev.actionMasked == MotionEvent.ACTION_DOWN && hitResizeHandle(ev.x, ev.y) >= 0) {
            return true
        }
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isResizeActive) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val hIdx = hitResizeHandle(event.x, event.y)
                    if (hIdx >= 0) {
                        activeHandleIdx = hIdx
                        dragStartRawX = event.rawX
                        dragStartRawY = event.rawY
                        dragStartScale = liveScale
                        parent?.requestDisallowInterceptTouchEvent(true)
                        invalidate()
                        return true
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (activeHandleIdx >= 0) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        val dx = event.rawX - dragStartRawX
                        val dy = event.rawY - dragStartRawY
                        liveScale = computeAspectLockedScale(
                            startScale = dragStartScale,
                            baseWidthPx = baseW.toFloat(),
                            baseHeightPx = baseH.toFloat(),
                            handleIndex = activeHandleIdx,
                            dxPx = dx,
                            dyPx = dy,
                        )
                        val lp = layoutParams
                        if (lp != null) {
                            lp.width = (baseW * liveScale).roundToInt()
                            lp.height = (baseH * liveScale).roundToInt()
                            layoutParams = lp
                        }
                        invalidate()
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (activeHandleIdx >= 0) {
                        activeHandleIdx = -1
                        onScaleCommitted(liveScale)
                        invalidate()
                        return true
                    }
                }
            }
        }

        if (childContent is WebcamLiveTileView && childContent.dispatchPinchOrPan(event)) {
            return true
        }

        gestureDetector.onTouchEvent(event)
        return true
    }
}

/**
 * Custom Home Canopy Tile View that pipes live webcam frames directly into the tile face
 * with pinch-to-zoom & pan support!
 */
class WebcamLiveTileView(
    context: Context,
    private val spec: CustomPageTile,
) : FrameLayout(context) {
    private val uiHandler = Handler(Looper.getMainLooper())
    private val imgView: ZoomableBitmapSurfaceView = ZoomableBitmapSurfaceView(
        context = context,
        initialZoom = spec.contentZoom,
        initialPanX = spec.panX,
        initialPanY = spec.panY,
        fitInside = false,
    ) { z, px, py ->
        updateTileScaleAndZoom(context, spec.id, newZoom = z, newPanX = px, newPanY = py)
    }.apply {
        setBackgroundColor(0xFF051014.toInt())
    }
    private val motionBadge: TextView = TextView(context).apply {
        val d = resources.displayMetrics.density
        typeface = SenviaPreferences.activeTypeface(context)
        textSize = 7.2f
        maxLines = 1
        visibility = View.GONE
        setPadding((5 * d).roundToInt(), (2 * d).roundToInt(), (5 * d).roundToInt(), (2 * d).roundToInt())
    }
    private val statusLabel: TextView = TextView(context).apply {
        val d = resources.displayMetrics.density
        typeface = SenviaPreferences.activeTypeface(context)
        textSize = 7.8f
        maxLines = 1
        setTextColor(SenviaUiChrome.ACCENT_GOLD)
        setBackgroundColor(0xBF030B0E.toInt())
        setPadding((5 * d).roundToInt(), (2 * d).roundToInt(), (5 * d).roundToInt(), (2 * d).roundToInt())
        text = "● ${spec.title} • LIVE"
    }
    private var attached = false
    private var windowVisible = true
    private var prevPerceptualHash64: Long? = null
    private val refreshIntervalMs: Long = parseRefreshIntervalMs(spec.subtitle)

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!attached) return
            if (webcamPollingPaused || !windowVisible) {
                uiHandler.postDelayed(this, refreshIntervalMs)
                return
            }
            camPool.execute {
                val bmp = fetchWebcamFrameBitmap(spec.payload, targetMaxPx = 420)
                val obs = if (bmp != null) evaluateFrameLineageDelta(bmp, prevPerceptualHash64) else null
                if (obs != null) prevPerceptualHash64 = obs.perceptualHash64
                val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
                uiHandler.post {
                    if (!attached) return@post
                    if (obs != null) {
                        imgView.setImageBitmap(obs.bitmap)
                        val zTag = if (imgView.zoomFactor > 1.05f) " ${"%.1f".format(Locale.US, imgView.zoomFactor)}x" else ""
                        statusLabel.text = "● ${spec.title}$zTag • $stamp"
                        val pct = obs.motionPermille / 10
                        if (obs.motionDetected) {
                            motionBadge.text = "Δ MOTION ${pct}%"
                            motionBadge.setTextColor(Color.parseColor("#041014"))
                            motionBadge.background = SenviaUiChrome.roundedPanel(SenviaUiChrome.ACCENT_GOLD, SenviaUiChrome.ACCENT_GOLD, 8f, 1)
                        } else {
                            motionBadge.text = "Δ${pct}%"
                            motionBadge.setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                            motionBadge.background = SenviaUiChrome.roundedPanel(0xCC041014.toInt(), SenviaUiChrome.BORDER_TEAL, 8f, 1)
                        }
                        motionBadge.visibility = View.VISIBLE
                    } else {
                        statusLabel.text = "○ ${spec.title} • RETRY"
                    }
                }
            }
            uiHandler.postDelayed(this, refreshIntervalMs)
        }
    }

    init {
        val d = resources.displayMetrics.density
        val rad = 12f * d
        background = SenviaUiChrome.roundedPanel(0xF208191E.toInt(), SenviaUiChrome.PRIMARY_CYAN, rad, 2)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, rad)
            }
        }
        clipToOutline = true

        addView(imgView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(
            motionBadge,
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                setMargins((3 * d).roundToInt(), (3 * d).roundToInt(), (3 * d).roundToInt(), 0)
            },
        )
        addView(
            statusLabel,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM),
        )
    }

    fun dispatchPinchOrPan(event: MotionEvent): Boolean = imgView.handleZoomTouch(event)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        windowVisible = (windowVisibility == View.VISIBLE)
        uiHandler.removeCallbacks(pollRunnable)
        uiHandler.post(pollRunnable)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        val nowVis = (visibility == View.VISIBLE)
        val becameVisible = !windowVisible && nowVis
        windowVisible = nowVis
        if (attached && becameVisible && !webcamPollingPaused) {
            uiHandler.removeCallbacks(pollRunnable)
            uiHandler.post(pollRunnable)
        }
    }

    override fun onDetachedFromWindow() {
        attached = false
        uiHandler.removeCallbacks(pollRunnable)
        super.onDetachedFromWindow()
    }

    private fun parseRefreshIntervalMs(sub: String): Long {
        val sec = Regex("(\\d+)\\s*s", RegexOption.IGNORE_CASE).find(sub)?.groupValues?.getOrNull(1)?.toLongOrNull()
        return ((sec ?: 6L).coerceIn(2L, 120L)) * 1000L
    }
}

private const val SQUARE_DONATE_CHECKOUT_URL = "https://square.link/u/v6iReS0g?src=embed"
private const val SQUARE_DONATE_EMBED_HTML = """<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width, initial-scale=1.0"/>
<style>
  html, body {
    margin: 0;
    padding: 4px 0;
    background: transparent;
    display: flex;
    justify-content: center;
    align-items: center;
  }
</style>
</head>
<body>
<div>
  <div style="
  overflow: auto;
  display: flex;
  flex-direction: column;
  justify-content: flex-end;
  align-items: center;
  width: 259px;
  background: #FFFFFF;
  border: 1px solid rgba(0, 0, 0, 0.1);
  box-shadow: -2px 10px 5px rgba(0, 0, 0, 0);
  border-radius: 10px;
  font-family: SQ Market, SQ Market, Helvetica, Arial, sans-serif;
  ">
  <div style="padding: 20px;">
    <a id="embedded-checkout-modal-checkout-button" target="_blank" data-url="https://square.link/u/v6iReS0g?src=embd" href="https://square.link/u/v6iReS0g?src=embed" style="
    display: inline-block;
    font-size: 18px;
    line-height: 48px;
    height: 48px;
    color: #ffffff;
    min-width: 212px;
    background-color: #006aff;
    text-align: center;
    box-shadow: 0 0 0 1px rgba(0,0,0,.1) inset;
    border-radius: 6px;
    text-decoration: none;
  ">Donate</a>
  </div>
</div>

  <script>
    function showCheckoutWindow(e) {
      e.preventDefault();

      const btn = document.getElementById('embedded-checkout-modal-checkout-button');
      const url = btn ? btn.getAttribute('data-url') : 'https://square.link/u/v6iReS0g?src=embed';
      const title = 'Square Payment Links';

      const topWindow = window.top ? window.top : window;

      const dualScreenLeft = topWindow.screenLeft !== undefined ? topWindow.screenLeft : topWindow.screenX;
      const dualScreenTop = topWindow.screenTop !== undefined ? topWindow.screenTop : topWindow.screenY;

      const width = topWindow.innerWidth ? topWindow.innerWidth : document.documentElement.clientWidth ? document.documentElement.clientWidth : screen.width;
      const height = topWindow.innerHeight ? topWindow.innerHeight : document.documentElement.clientHeight ? document.documentElement.clientHeight : screen.height;

      const h = height * .75;
      const w = 500;

      const systemZoom = width / topWindow.screen.availWidth;
      const left = (width - w) / 2 / systemZoom + dualScreenLeft;
      const top = (height - h) / 2 / systemZoom + dualScreenTop;
      const newWindow = window.open(url, title, `scrollbars=yes, width=${'$'}{w / systemZoom}, height=${'$'}{h / systemZoom}, top=${'$'}{top}, left=${'$'}{left}`);

      if (window.focus && newWindow) newWindow.focus();
    }

    const checkoutBtn = document.getElementById('embedded-checkout-modal-checkout-button');
    if (checkoutBtn) {
      checkoutBtn.addEventListener('click', function (e) {
        showCheckoutWindow(e);
      });
    }
  </script>
</div>
</body>
</html>"""

@SuppressLint("SetJavaScriptEnabled")
internal fun buildSquareDonateEmbedView(context: Context): View {
    val d = context.resources.displayMetrics.density
    val openDonateBrowser: (String?) -> Unit = { rawUrl ->
        val safeUrl = rawUrl?.takeIf { it.startsWith("https://square.link/") } ?: SQUARE_DONATE_CHECKOUT_URL
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            Toast.makeText(context, "Open in browser: $SQUARE_DONATE_CHECKOUT_URL", Toast.LENGTH_LONG).show()
        }
    }
    val host = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, (10f * d).roundToInt(), 0, (6f * d).roundToInt())
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
    }
    val web = runCatching {
        WebView(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.setSupportMultipleWindows(true)
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.useWideViewPort = false
            settings.loadWithOverviewMode = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    openDonateBrowser(request?.url?.toString())
                    return true
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: android.os.Message?,
                ): Boolean {
                    openDonateBrowser(SQUARE_DONATE_CHECKOUT_URL)
                    return false
                }
            }
            loadDataWithBaseURL("https://square.link/", SQUARE_DONATE_EMBED_HTML, "text/html", "UTF-8", null)
        }
    }.getOrNull()

    if (web != null) {
        host.addView(
            web,
            LinearLayout.LayoutParams((275f * d).roundToInt(), (104f * d).roundToInt()),
        )
    } else {
        val fallbackCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding((20f * d).roundToInt(), (20f * d).roundToInt(), (20f * d).roundToInt(), (20f * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFFFFFFFF.toInt(), 0x1A000000, 10f * d, 1)
        }
        fallbackCard.addView(
            Button(context).apply {
                text = "Donate"
                isAllCaps = false
                textSize = 18f
                setTextColor(0xFFFFFFFF.toInt())
                minWidth = (212f * d).roundToInt()
                minimumHeight = (48f * d).roundToInt()
                background = SenviaUiChrome.roundedPanel(0xFF006AFF.toInt(), 0x1A000000, 6f * d, 1)
                setOnClickListener { openDonateBrowser(SQUARE_DONATE_CHECKOUT_URL) }
            }
        )
        host.addView(fallbackCard, LinearLayout.LayoutParams((259f * d).roundToInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    return host
}


