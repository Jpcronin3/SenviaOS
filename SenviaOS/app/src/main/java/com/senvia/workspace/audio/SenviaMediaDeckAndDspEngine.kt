package com.senvia.workspace.audio

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.TextUtils
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.android.SenviaRuntimeBootstrap
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.files.SenviaFilesActivity
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.ui.SenviaWrapFlowLayout
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan


// Extracted from SenviaAudioPlayer.kt to stay under 100 declarations per file.

class SenviaEmbeddedVideoScreenView(
    context: Context,
    private val tf: Typeface,
    private val compactMode: Boolean = false,
    private val isFullscreenHost: Boolean = false,
    private val onRequestFullscreen: (() -> Unit)? = null,
    private val onDismissPopup: (() -> Unit)? = null,
) : FrameLayout(context) {

    private val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
    private val uiHandler = Handler(Looper.getMainLooper())
    private val textureView = TextureView(context)
    private val videoTransformMatrix = Matrix()
    private var lastMeasuredVideoW: Int = 0
    private var lastMeasuredVideoH: Int = 0
    private var boundSurface: Surface? = null
    private var fillAspectMode: Boolean = false
    private var controlsVisible: Boolean = true
    private var userScrubbing: Boolean = false

    private val titleTv = TextView(context)
    private val codecTv = TextView(context)
    private val timeTv = TextView(context)
    private lateinit var playBtn: Button
    private lateinit var speedBtn: Button
    private val seekBar = SeekBar(context)
    private val controlsOverlay = LinearLayout(context)
    private val topOverlay = LinearLayout(context)

    private val visualizerBgView = object : View(context) {
        private val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val pLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf }
        private var animPhase = 0f

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat().coerceAtLeast(1f)
            val h = height.toFloat().coerceAtLeast(1f)
            val st = SenviaAudioPlayer.state
            if (st.videoWidth > 0 && st.playing) {
                canvas.drawColor(0xFF030B10.toInt())
                return
            }
            if (st.playing) animPhase += 0.085f else animPhase += 0.015f
            SenviaDspEquationEngine.drawDspVisualization(
                canvas = canvas,
                w = w,
                h = h,
                d = d,
                phaseRad = animPhase,
                playing = st.playing,
                compact = compactMode,
                fillPaint = pFill,
                linePaint = pLine,
                textPaint = pText,
            )
        }
    }

    private val syncRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            refreshHud()
            if (SenviaAudioPlayer.state.videoWidth <= 0 || !SenviaAudioPlayer.state.playing) {
                visualizerBgView.invalidate()
            }
            uiHandler.postDelayed(this, if (SenviaAudioPlayer.state.playing) 55L else 140L)
        }
    }

    init {
        setBackgroundColor(0xFF02090D.toInt())
        addView(visualizerBgView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val tv = textureView
        tv.setOpaque(false)
        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surfaceTex: SurfaceTexture, width: Int, height: Int) {
                boundSurface?.release()
                val surf = Surface(surfaceTex)
                boundSurface = surf
                SenviaAudioPlayer.attachVideoSurface(surf)
            }
            override fun onSurfaceTextureSizeChanged(surfaceTex: SurfaceTexture, width: Int, height: Int) = Unit
            override fun onSurfaceTextureDestroyed(surfaceTex: SurfaceTexture): Boolean {
                val s = boundSurface
                boundSurface = null
                SenviaAudioPlayer.detachVideoSurface(s)
                runCatching { s?.release() }
                return true
            }
            override fun onSurfaceTextureUpdated(surfaceTex: SurfaceTexture) = Unit
        }
        val tvLp = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER)
        addView(tv, tvLp)

        tv.setOnClickListener {
            if (isFullscreenHost) {
                controlsVisible = !controlsVisible
                val vis = if (controlsVisible) View.VISIBLE else View.GONE
                controlsOverlay.visibility = vis
                topOverlay.visibility = vis
            } else {
                onRequestFullscreen?.invoke()
            }
        }

        // Top Title + Codec + Aspect/Close bar
        topOverlay.orientation = LinearLayout.HORIZONTAL
        topOverlay.gravity = Gravity.CENTER_VERTICAL
        topOverlay.setBackgroundColor(0x99020A10.toInt())
        topOverlay.setPadding((8 * d).roundToInt(), (5 * d).roundToInt(), (8 * d).roundToInt(), (5 * d).roundToInt())
        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleTv.typeface = tf
        titleTv.textSize = if (compactMode) 10.0f else 11.2f
        titleTv.setTextColor(0xFF96F8FF.toInt())
        titleTv.setSingleLine(true)
        codecTv.typeface = tf
        codecTv.textSize = if (compactMode) 8.4f else 9.4f
        codecTv.setTextColor(SenviaUiChrome.ACCENT_GOLD)
        codecTv.setSingleLine(true)
        titleCol.addView(titleTv)
        titleCol.addView(codecTv)
        topOverlay.addView(titleCol)

        if (isFullscreenHost) {
            topOverlay.addView(ctrlBtn(if (fillAspectMode) "Fit" else "Fill", 0xFF38BDF8.toInt()) {
                fillAspectMode = !fillAspectMode
                applyVideoAspectLayout()
            })
        }
        if (onRequestFullscreen != null) {
            topOverlay.addView(ctrlBtn(if (isFullscreenHost) "🗗 Exit Full" else "⛶ Fullscreen", SenviaUiChrome.ACCENT_GOLD) {
                onRequestFullscreen.invoke()
            })
        }
        if (onDismissPopup != null) {
            topOverlay.addView(ctrlBtn("✕ Hide", 0xFFEF4444.toInt()) {
                onDismissPopup.invoke()
            })
        }
        addView(topOverlay, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        // Bottom Media Controls Overlay
        controlsOverlay.orientation = LinearLayout.VERTICAL
        controlsOverlay.setBackgroundColor(0xB8030E15.toInt())
        controlsOverlay.setPadding((8 * d).roundToInt(), (4 * d).roundToInt(), (8 * d).roundToInt(), (6 * d).roundToInt())

        val seekRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        seekBar.max = 1000
        seekBar.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) = Unit
            override fun onStartTrackingTouch(sb: SeekBar?) { userScrubbing = true }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                userScrubbing = false
                SenviaAudioPlayer.seekToFraction((sb?.progress ?: 0) / 1000f)
            }
        })
        timeTv.typeface = Typeface.MONOSPACE
        timeTv.textSize = if (compactMode) 9.0f else 10.0f
        timeTv.setTextColor(Color.WHITE)
        seekRow.addView(seekBar)
        seekRow.addView(timeTv)
        controlsOverlay.addView(seekRow)

        val btnScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btnRow.addView(ctrlBtn("|<<", SenviaUiChrome.BORDER_TEAL) { SenviaAudioPlayer.prevTrack(); refreshHud() })
        btnRow.addView(ctrlBtn("-10s", SenviaUiChrome.PRIMARY_CYAN) { SenviaAudioPlayer.seekBySeconds(-10); refreshHud() })
        playBtn = ctrlBtn("▶", SenviaUiChrome.ACCENT_GOLD) { SenviaAudioPlayer.togglePlayPause(); refreshHud() }
        btnRow.addView(playBtn)
        btnRow.addView(ctrlBtn("⏹", 0xFFEF4444.toInt()) { SenviaAudioPlayer.stop(); refreshHud() })
        btnRow.addView(ctrlBtn("+10s", SenviaUiChrome.PRIMARY_CYAN) { SenviaAudioPlayer.seekBySeconds(10); refreshHud() })
        btnRow.addView(ctrlBtn(">>|", SenviaUiChrome.BORDER_TEAL) { SenviaAudioPlayer.nextTrack(); refreshHud() })
        speedBtn = ctrlBtn("1.0x", SenviaUiChrome.PRIMARY_CYAN) {}
        speedBtn.setOnClickListener {
            val spd = SenviaAudioPlayer.cyclePlaybackSpeed()
            speedBtn.text = "${spd}x"
        }
        btnRow.addView(speedBtn)
        if (!compactMode) {
            btnRow.addView(ctrlBtn("𝑓(x) Eq", 0xFF34D399.toInt()) {
                SenviaDspEquationEngine.showDspEquationEditorDialog(context, tf) {
                    visualizerBgView.invalidate()
                }
            })
        }
        btnScroll.addView(btnRow)
        controlsOverlay.addView(btnScroll)
        addView(controlsOverlay, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        refreshHud()
    }

    private fun ctrlBtn(lbl: String, stroke: Int, onClick: () -> Unit): Button {
        val btn = Button(context)
        btn.text = lbl
        btn.typeface = tf
        btn.textSize = if (compactMode) 9.4f else 10.4f
        btn.isAllCaps = false
        btn.minHeight = 0
        btn.minimumHeight = 0
        btn.minWidth = 0
        btn.minimumWidth = 0
        btn.setTextColor(Color.WHITE)
        btn.background = SenviaUiChrome.roundedPanel(0xCC0A222B.toInt(), stroke, 9f * d, 1)
        val hp = ((if (compactMode) 8 else 11) * d).roundToInt()
        val vp = ((if (compactMode) 4 else 6) * d).roundToInt()
        btn.setPadding(hp, vp, hp, vp)
        btn.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = (4 * d).roundToInt()
        }
        btn.setOnClickListener { onClick() }
        return btn
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val fullW = View.MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        if (!isFullscreenHost) {
            val st = SenviaAudioPlayer.state
            val vw = st.videoWidth
            val vh = st.videoHeight
            val targetH = if (vw > 0 && vh > 0) {
                val minH = ((if (compactMode) 132f else 184f) * d).roundToInt()
                val maxH = (resources.displayMetrics.heightPixels * (if (compactMode) 0.42f else 0.62f))
                    .roundToInt()
                    .coerceAtLeast(minH)
                (fullW.toFloat() * vh.toFloat() / vw.toFloat()).roundToInt().coerceIn(minH, maxH)
            } else {
                val hMode = View.MeasureSpec.getMode(heightMeasureSpec)
                val hSize = View.MeasureSpec.getSize(heightMeasureSpec)
                if (hMode == View.MeasureSpec.EXACTLY && hSize > 0) hSize
                else ((if (compactMode) 140f else 210f) * d).roundToInt()
            }
            super.onMeasure(
                View.MeasureSpec.makeMeasureSpec(fullW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(targetH, View.MeasureSpec.EXACTLY),
            )
            return
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post { applyVideoAspectLayout() }
    }

    private fun applyVideoAspectLayout() {
        val vw = SenviaAudioPlayer.state.videoWidth
        val vh = SenviaAudioPlayer.state.videoHeight
        val pw = width
        val ph = height
        val lp = textureView.layoutParams as? LayoutParams
        if (lp == null || lp.width != ViewGroup.LayoutParams.MATCH_PARENT || lp.height != ViewGroup.LayoutParams.MATCH_PARENT) {
            textureView.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER)
        }
        if (vw <= 0 || vh <= 0 || pw <= 0 || ph <= 0) {
            videoTransformMatrix.reset()
            textureView.setTransform(videoTransformMatrix)
            return
        }
        // Span full width of the player / miniplayer container by default (`scaleX = 1.0f`)
        val scaledVideoH = pw.toFloat() * (vh.toFloat() / vw.toFloat())
        val (sx, sy) = if (isFullscreenHost && !fillAspectMode && scaledVideoH > ph.toFloat()) {
            val fitW = ph.toFloat() * (vw.toFloat() / vh.toFloat())
            (fitW / pw.toFloat()).coerceIn(0.05f, 1.0f) to 1.0f
        } else {
            1.0f to (scaledVideoH / ph.toFloat()).coerceAtLeast(0.05f)
        }
        videoTransformMatrix.reset()
        videoTransformMatrix.setScale(sx, sy, pw * 0.5f, ph * 0.5f)
        textureView.setTransform(videoTransformMatrix)
    }

    fun refreshHud() {
        val st = SenviaAudioPlayer.state
        val prefix = if (st.isVideo || st.videoWidth > 0) "🎬" else "🎵"
        titleTv.text = "$prefix ${st.trackTitle}"
        codecTv.text = st.codecInfo
        val posM = st.positionSec / 60; val posS = st.positionSec % 60
        val durM = st.durationSec / 60; val durS = st.durationSec % 60
        timeTv.text = String.format(Locale.US, " %02d:%02d/%02d:%02d", posM, posS, durM, durS)
        playBtn.text = if (st.playing) "⏸" else "▶"
        speedBtn.text = "${st.playbackSpeed}x"
        if (!userScrubbing && st.durationSec > 0) {
            seekBar.progress = ((st.positionSec * 1000) / st.durationSec).coerceIn(0, 1000)
        }
        if (st.videoWidth > 0) {
            textureView.visibility = View.VISIBLE
            if (st.videoWidth != lastMeasuredVideoW || st.videoHeight != lastMeasuredVideoH) {
                lastMeasuredVideoW = st.videoWidth
                lastMeasuredVideoH = st.videoHeight
                requestLayout()
            }
            applyVideoAspectLayout()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        uiHandler.removeCallbacks(syncRunnable)
        uiHandler.post(syncRunnable)
    }

    override fun onDetachedFromWindow() {
        uiHandler.removeCallbacks(syncRunnable)
        val s = boundSurface
        boundSurface = null
        SenviaAudioPlayer.detachVideoSurface(s)
        runCatching { s?.release() }
        super.onDetachedFromWindow()
    }
}

object SenviaVideoPlayerUi {
    @Volatile var cognitiveCorePopupVisible: Boolean = false
    @Volatile var isFullscreenActive: Boolean = false
    @Volatile var primaryPlayerViewportAttached: Boolean = false

    private val attachedDecks = CopyOnWriteArrayList<SenviaMediaDeckView>()
    private val attachedBanners = CopyOnWriteArrayList<SenviaTopPageDspMediaBannerView>()

    fun registerFullDeck(deck: SenviaMediaDeckView) {
        if (!attachedDecks.contains(deck)) attachedDecks.add(deck)
        EngineEarActiveBus.notifyChanged()
    }

    fun unregisterFullDeck(deck: SenviaMediaDeckView) {
        attachedDecks.remove(deck)
        EngineEarActiveBus.notifyChanged()
    }

    fun hasVisibleFullMediaDeck(forView: View? = null): Boolean {
        val targetRoot = if (forView != null && forView.isAttachedToWindow) forView.rootView else null
        return attachedDecks.any { deck ->
            if (!deck.isAttachedToWindow) return@any false
            if (deck.windowVisibility != View.VISIBLE) return@any false
            if (targetRoot != null && deck.rootView !== targetRoot) return@any false
            var cur: Any? = deck
            while (cur is View) {
                if (cur.visibility != View.VISIBLE) return@any false
                cur = cur.parent
            }
            true
        }
    }

    fun registerBanner(banner: SenviaTopPageDspMediaBannerView) {
        attachedBanners.remove(banner)
        attachedBanners.add(banner)
        EngineEarActiveBus.notifyChanged()
    }

    fun unregisterBanner(banner: SenviaTopPageDspMediaBannerView) {
        attachedBanners.remove(banner)
        EngineEarActiveBus.notifyChanged()
    }

    fun isTopmostActiveBanner(banner: SenviaTopPageDspMediaBannerView): Boolean {
        if (!banner.isAttachedToWindow) return false
        val targetRoot = banner.rootView
        val requireWinVis = (banner.windowVisibility == View.VISIBLE)
        val top = attachedBanners.lastOrNull { cand ->
            if (!cand.isAttachedToWindow) return@lastOrNull false
            if (cand.rootView !== targetRoot) return@lastOrNull false
            if (requireWinVis && cand.windowVisibility != View.VISIBLE) return@lastOrNull false
            var cur: Any? = cand.parent
            while (cur is View) {
                if (cur.visibility != View.VISIBLE) return@lastOrNull false
                cur = cur.parent
            }
            true
        }
        return top === banner
    }

    fun showCognitiveCoreVideoPopupDialog(activity: Activity) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        cognitiveCorePopupVisible = true
        EngineEarActiveBus.notifyChanged()
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val dlg = Dialog(activity)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        var dlgRef: Dialog? = null
        dlgRef = dlg
        dlg.setOnDismissListener {
            cognitiveCorePopupVisible = false
            EngineEarActiveBus.notifyChanged()
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF041016.toInt())
            setPadding(0, 0, 0, (4 * d).roundToInt())
        }
        val videoView = SenviaEmbeddedVideoScreenView(
            context = activity,
            tf = tf,
            compactMode = true,
            isFullscreenHost = false,
            onRequestFullscreen = {
                runCatching { dlgRef?.dismiss() }
                showFullscreenVideoDialog(activity)
            },
            onDismissPopup = {
                cognitiveCorePopupVisible = false
                runCatching { dlgRef?.dismiss() }
            },
        )
        container.addView(videoView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dlg.setContentView(container)
        val win = dlg.window
        win?.setBackgroundDrawable(ColorDrawable(0xFF041016.toInt()))
        win?.decorView?.setPadding(0, 0, 0, 0)
        win?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    @Suppress("DEPRECATION")
    fun showFullscreenVideoDialog(activity: Activity) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val tf = SenviaPreferences.activeTypeface(activity)
        val dlg = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        var dlgRef: Dialog? = null
        dlgRef = dlg
        isFullscreenActive = true
        EngineEarActiveBus.notifyChanged()
        dlg.setOnDismissListener {
            isFullscreenActive = false
            EngineEarActiveBus.notifyChanged()
        }
        val fullView = SenviaEmbeddedVideoScreenView(
            context = activity,
            tf = tf,
            compactMode = false,
            isFullscreenHost = true,
            onRequestFullscreen = {
                runCatching { dlgRef?.dismiss() }
            },
            onDismissPopup = null,
        )
        dlg.setContentView(fullView)
        val win = dlg.window
        if (win != null) {
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val ctrl = win.insetsController
                    ctrl?.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    ctrl?.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                } else {
                    win.decorView.systemUiVisibility = (
                        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            or View.SYSTEM_UI_FLAG_FULLSCREEN
                            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        )
                }
            }
        }
        dlg.show()
    }

    fun resolvePickedMediaUriToFile(context: Context, uri: Uri): File? {
        runCatching {
            if (DocumentsContract.isDocumentUri(context, uri)) {
                val docId = DocumentsContract.getDocumentId(uri)
                if (docId.startsWith("primary:")) {
                    val f = File("/storage/emulated/0/" + docId.removePrefix("primary:"))
                    if (f.isFile) return f
                }
            }
        }
        return runCatching {
            val cacheDir = File(SenviaRuntimeBootstrap.runtimeRoot(context), "audio_cache").apply { mkdirs() }
            val name = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')
                ?: "media_${System.currentTimeMillis()}.mp3"
            val out = File(cacheDir, name)
            context.contentResolver.openInputStream(uri)?.use { ins -> out.outputStream().use { outs -> ins.copyTo(outs) } }
            out.takeIf { it.length() > 256L }
        }.getOrNull()
    }
}

class SenviaMediaDeckView(
    private val activity: Activity,
    private val tf: Typeface,
    private val nestedInOuterScroll: Boolean = false,
    private val onOpenFileClick: () -> Unit,
    private val onRequestFolderPermission: (folder: File, label: String) -> Unit,
    val videoDeck: SenviaEmbeddedVideoScreenView = SenviaEmbeddedVideoScreenView(
        context = activity,
        tf = tf,
        compactMode = false,
        isFullscreenHost = false,
        onRequestFullscreen = { SenviaVideoPlayerUi.showFullscreenVideoDialog(activity) },
        onDismissPopup = null,
    ),
) : LinearLayout(activity) {

    private val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
    private var userScrubbing: Boolean = false
    private var showFullQueue: Boolean = false

    private val titleTv = TextView(activity)
    private val codecTv = TextView(activity)
    private val seekBar = SeekBar(activity)
    private val playPauseBtn: Button = deckChip(
        if (SenviaAudioPlayer.state.playing) "⏸ Pause" else "▶ Play",
        true,
        true,
    ) {
        SenviaAudioPlayer.togglePlayPause()
        val st = SenviaAudioPlayer.state
        EngineEarActiveBus.setPlayerState(st.playing, st.trackTitle, keepPinnedWhenPaused = true)
        refreshHud(st)
        refreshQueue()
    }
    private val speedBtn: Button = deckChip("${SenviaAudioPlayer.playbackSpeed}x", false, false) {
        SenviaAudioPlayer.cyclePlaybackSpeed()
        refreshHud()
    }
    private val repeatBtn: Button = deckChip(SenviaAudioPlayer.repeatMode.label, false, false) {
        SenviaAudioPlayer.repeatMode = SenviaAudioPlayer.repeatMode.next()
        refreshHud()
    }
    private val shuffleBtn: Button = deckChip(
        if (SenviaAudioPlayer.shuffled) "Shuffle: ON" else "Shuffle: OFF",
        SenviaAudioPlayer.shuffled,
        false,
    ) {
        SenviaAudioPlayer.toggleShuffle()
        refreshHud()
        refreshQueue()
    }
    private val queueCol = LinearLayout(activity).apply { orientation = VERTICAL }

    init {
        orientation = VERTICAL
        background = SenviaUiChrome.roundedPanel(0xF2071519.toInt(), SenviaUiChrome.PRIMARY_CYAN, 18f, 1)
        setPadding(0, 0, 0, (12 * d).roundToInt())

        if (SenviaAudioPlayer.queueSnapshot().isEmpty()) {
            val folders = SenviaAudioPlayer.discoverAudioFolders(activity)
            for ((_, dir) in folders) {
                if (SenviaAudioPlayer.isSharedPublicAudioFolder(dir) && !SenviaAudioPlayer.hasSharedAudioReadAccess(activity)) {
                    continue
                }
                if (SenviaAudioPlayer.loadFolderQueue(dir, activity) > 0) break
            }
        }

        val pState = SenviaAudioPlayer.state
        addView(
            videoDeck,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            },
        )

        val ctrlCol = LinearLayout(activity).apply {
            orientation = VERTICAL
            val hPad = (12 * d).roundToInt()
            setPadding(hPad, 0, hPad, 0)
        }

        titleTv.apply {
            typeface = tf
            textSize = 13f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            text = pState.trackTitle
        }
        ctrlCol.addView(titleTv)

        codecTv.apply {
            typeface = tf
            textSize = 11f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(0, (4 * d).roundToInt(), 0, (8 * d).roundToInt())
            text = "${pState.codecInfo}  •  ${formatClockSec(pState.positionSec)} / ${formatClockSec(pState.durationSec)}"
        }
        ctrlCol.addView(codecTv)

        seekBar.apply {
            max = 1000
            progress = if (pState.durationSec > 0) ((pState.positionSec * 1000) / pState.durationSec).coerceIn(0, 1000) else 0
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) = Unit
                override fun onStartTrackingTouch(sb: SeekBar?) { userScrubbing = true }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    userScrubbing = false
                    SenviaAudioPlayer.seekToFraction((sb?.progress ?: 0) / 1000f)
                }
            })
        }
        ctrlCol.addView(seekBar)

        val transportFlow = SenviaWrapFlowLayout(activity, 5f, 5f).apply {
            setPadding(0, (6 * d).roundToInt(), 0, (6 * d).roundToInt())
        }
        transportFlow.addView(deckChip("|<<", false, false) {
            SenviaAudioPlayer.prevTrack()
            refreshHud()
            refreshQueue()
        })
        transportFlow.addView(deckChip("-10s", false, false) {
            SenviaAudioPlayer.seekBySeconds(-10)
            refreshHud()
        })
        transportFlow.addView(playPauseBtn)
        transportFlow.addView(deckChip("⏹ Stop", false, false) {
            SenviaAudioPlayer.stop()
            EngineEarActiveBus.dismissPinnedPlayer()
            refreshHud()
            refreshQueue()
        })
        transportFlow.addView(deckChip("+10s", false, false) {
            SenviaAudioPlayer.seekBySeconds(10)
            refreshHud()
        })
        transportFlow.addView(deckChip(">>|", false, false) {
            SenviaAudioPlayer.nextTrack()
            refreshHud()
            refreshQueue()
        })
        ctrlCol.addView(transportFlow)

        val optionsFlow = SenviaWrapFlowLayout(activity, 5f, 5f).apply {
            setPadding(0, 0, 0, (8 * d).roundToInt())
        }
        optionsFlow.addView(deckChip("EQ f(x)", true, false) {
            SenviaDspEquationEngine.showDspEquationEditorDialog(activity, tf) { videoDeck.refreshHud() }
        })
        optionsFlow.addView(speedBtn)
        optionsFlow.addView(deckChip("⧉ Pop Video", false, true) {
            SenviaVideoPlayerUi.showCognitiveCoreVideoPopupDialog(activity)
        })
        optionsFlow.addView(deckChip("⛶ Fullscreen", false, false) {
            SenviaVideoPlayerUi.showFullscreenVideoDialog(activity)
        })
        optionsFlow.addView(deckChip("📂 Queue Folder", true, false) {
            showFolderPickerPopup()
        })
        optionsFlow.addView(deckChip("+ Open File", false, true) {
            onOpenFileClick()
        })
        optionsFlow.addView(repeatBtn)
        optionsFlow.addView(shuffleBtn)
        ctrlCol.addView(optionsFlow)

        if (nestedInOuterScroll) {
            ctrlCol.addView(queueCol, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        } else {
            val qScroll = ScrollView(activity).apply {
                isVerticalScrollBarEnabled = true
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
            }
            qScroll.addView(queueCol)
            ctrlCol.addView(qScroll)
        }
        addView(ctrlCol, LayoutParams(LayoutParams.MATCH_PARENT, if (nestedInOuterScroll) LayoutParams.WRAP_CONTENT else 0, if (nestedInOuterScroll) 0f else 1f))
        refreshQueue()
    }

    private fun showFolderPickerPopup() {
        val folders = SenviaAudioPlayer.discoverAudioFolders(activity)
        val labels = folders.map { (lbl, _) -> lbl }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle("Queue Media Folder (Audio & Video)")
            .setItems(labels) { _, idx ->
                val (lbl, dir) = folders[idx]
                if (SenviaAudioPlayer.isSharedPublicAudioFolder(dir) && !SenviaAudioPlayer.hasSharedAudioReadAccess(activity)) {
                    onRequestFolderPermission(dir, lbl)
                } else {
                    val n = SenviaAudioPlayer.loadFolderQueue(dir, activity)
                    Toast.makeText(activity, "Queued $n media file(s) from $lbl", Toast.LENGTH_SHORT).show()
                    refreshHud()
                    refreshQueue()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun refreshHud(pState: SenviaAudioPlayer.PlayerState = SenviaAudioPlayer.state) {
        val idxBadge = if (pState.queueSize > 0 && pState.currentIndex >= 0) {
            "[${pState.currentIndex + 1}/${pState.queueSize}] "
        } else ""
        titleTv.text = "$idxBadge${pState.trackTitle}"
        codecTv.text = "${pState.codecInfo}  •  ${formatClockSec(pState.positionSec)} / ${formatClockSec(pState.durationSec)}"
        playPauseBtn.text = if (pState.playing) "⏸ Pause" else "▶ Play"
        if (!userScrubbing && pState.durationSec > 0) {
            seekBar.progress = ((pState.positionSec * 1000) / pState.durationSec).coerceIn(0, 1000)
        }
        speedBtn.text = "${pState.playbackSpeed}x"
        repeatBtn.text = SenviaAudioPlayer.repeatMode.label
        shuffleBtn.text = if (SenviaAudioPlayer.shuffled) "Shuffle: ON" else "Shuffle: OFF"
        videoDeck.refreshHud()
    }

    fun refreshQueue() {
        queueCol.removeAllViews()
        val items = SenviaAudioPlayer.queueSnapshot()
        val curIdx = SenviaAudioPlayer.currentIndex
        if (items.isEmpty()) {
            queueCol.addView(TextView(activity).apply {
                typeface = tf
                textSize = 11f
                setTextColor(SenviaUiChrome.MUTED_SLATE)
                setPadding(6, 8, 6, 4)
                text = "Playlist queue empty — tap 'Queue Folder' or '+ Open File' to load MP3, FLAC, WAV, OPUS, MP4, MKV, WEBM, or MOV."
            })
            return
        }
        val cap = if (nestedInOuterScroll && !showFullQueue) 16 else 48
        for ((idx, f) in items.take(cap).withIndex()) {
            val active = idx == curIdx
            val kindTag = if (SenviaAudioPlayer.isVideoFile(f)) "🎬 " else "♫ "
            queueCol.addView(Button(activity).apply {
                typeface = tf
                textSize = 11f
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                text = "${if (active) "▶ " else ""}$kindTag${idx + 1}. ${f.name} (${formatSizeCompact(f.length())})"
                background = SenviaUiChrome.roundedPanel(
                    if (active) 0xFF173D44.toInt() else 0xFF081619.toInt(),
                    if (active) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                    12f,
                    1,
                )
                setTextColor(if (active) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                val pH = (12 * d).roundToInt()
                val pV = (8 * d).roundToInt()
                setPadding(pH, pV, pH, pV)
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    setMargins(0, (3 * d).roundToInt(), 0, (3 * d).roundToInt())
                }
                setOnClickListener {
                    SenviaAudioPlayer.playTrackAt(idx)
                    val st = SenviaAudioPlayer.state
                    EngineEarActiveBus.setPlayerState(st.playing, st.trackTitle, keepPinnedWhenPaused = true)
                    refreshHud(st)
                    refreshQueue()
                }
            })
        }
        if (nestedInOuterScroll && items.size > 16) {
            queueCol.addView(deckChip(if (showFullQueue) "▴ Show Less Tracks" else "▾ Show More (${items.size} tracks)", false, true) {
                showFullQueue = !showFullQueue
                refreshQueue()
            })
        }
    }

    private fun deckChip(label: String, highlight: Boolean, gold: Boolean, onClick: () -> Unit): Button {
        val stroke = if (gold) SenviaUiChrome.ACCENT_GOLD else if (highlight) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL
        val fill = if (highlight) 0xFF133A42.toInt() else 0xFF0A1D22.toInt()
        return Button(activity).apply {
            text = label
            typeface = tf
            textSize = 10.6f
            isAllCaps = false
            setSingleLine(true)
            setTextColor(if (gold) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(fill, stroke, 10f * d, 1)
            minHeight = (34 * d).roundToInt()
            minimumHeight = (34 * d).roundToInt()
            minWidth = 0
            minimumWidth = 0
            val pH = (10 * d).roundToInt()
            val pV = (6 * d).roundToInt()
            setPadding(pH, pV, pH, pV)
            setOnClickListener { onClick() }
        }
    }

    private fun formatClockSec(totalSec: Int): String {
        val s = totalSec.coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
    }

    private fun formatSizeCompact(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        SenviaVideoPlayerUi.registerFullDeck(this)
    }

    override fun onDetachedFromWindow() {
        SenviaVideoPlayerUi.unregisterFullDeck(this)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        EngineEarActiveBus.notifyChanged()
    }
}

// =================================================================================================
// REAL-TIME DSP EQUATION VISUALIZATION ENGINE, EXAMPLES, EQUATION EDITOR & TOP PAGE BANNER
// =================================================================================================

data class DspEquationPreset(
    val name: String,
    val expr: String,
    val colorHex: Int,
)

object SenviaDspEquationEngine {
    val PRESETS: List<DspEquationPreset> = listOf(
        DspEquationPreset(
            name = "Harmonic Lissajous",
            expr = "sin(x * 3.5 + t * 0.9) * (0.38 + 0.55 * bass) + 0.24 * sin(x * 7.5 - t * 1.15) * mid",
            colorHex = 0xFF00F0FF.toInt(),
        ),
        DspEquationPreset(
            name = "Chladni Standing Wave",
            expr = "cos(x * 4.5) * sin(t * 0.95 + bass * 1.6) * (0.40 + 0.65 * rms) + 0.18 * cos(x * 10.0 + t * 1.3) * high",
            colorHex = 0xFFFACC15.toInt(),
        ),
        DspEquationPreset(
            name = "Fourier Spirograph",
            expr = "(sin(x * 2.8 + t * 0.75) + 0.42 * sin(x * 6.5 - t * 1.1) * mid + 0.22 * cos(x * 11.0 + t * 1.4) * high) * (0.42 + 0.58 * rms)",
            colorHex = 0xFF34D399.toInt(),
        ),
        DspEquationPreset(
            name = "Soliton Pulse",
            expr = "exp(-abs(x) * (1.5 - 0.8 * bass)) * sin(x * 8.0 - t * 1.45) * (0.55 + 0.60 * rms)",
            colorHex = 0xFFF43F5E.toInt(),
        ),
        DspEquationPreset(
            name = "Plasma Interference",
            expr = "sin(x * 4.8 + t * 0.85) * cos(x * 3.4 - t * 0.72) * (0.45 + 0.65 * mid) + 0.20 * sin(x * 12.0 + t * 1.55) * high",
            colorHex = 0xFFA855F7.toInt(),
        ),
    )

    private sealed class AstNode {
        abstract fun eval(x: Float, t: Float, bass: Float, mid: Float, high: Float, rms: Float): Float
        data class Const(val v: Float) : AstNode() {
            override fun eval(x: Float, t: Float, bass: Float, mid: Float, high: Float, rms: Float) = v
        }
        data class Var(val kind: Int) : AstNode() {
            override fun eval(x: Float, t: Float, bass: Float, mid: Float, high: Float, rms: Float) = when (kind) {
                0 -> x
                1 -> t
                2 -> bass
                3 -> mid
                4 -> high
                else -> rms
            }
        }
        data class Neg(val a: AstNode) : AstNode() {
            override fun eval(x: Float, t: Float, bass: Float, mid: Float, high: Float, rms: Float) = -a.eval(x, t, bass, mid, high, rms)
        }
        data class Func(val fn: Int, val a: AstNode) : AstNode() {
            override fun eval(x: Float, t: Float, bass: Float, mid: Float, high: Float, rms: Float): Float {
                val v = a.eval(x, t, bass, mid, high, rms)
                return when (fn) {
                    0 -> sin(v)
                    1 -> cos(v)
                    2 -> tan(v).coerceIn(-4f, 4f)
                    3 -> abs(v)
                    4 -> sqrt(abs(v))
                    else -> exp(v.coerceIn(-8f, 4f))
                }
            }
        }
        data class Bin(val op: Char, val l: AstNode, val r: AstNode) : AstNode() {
            override fun eval(x: Float, t: Float, bass: Float, mid: Float, high: Float, rms: Float): Float {
                val a = l.eval(x, t, bass, mid, high, rms)
                val b = r.eval(x, t, bass, mid, high, rms)
                return when (op) {
                    '+' -> a + b
                    '-' -> a - b
                    '*' -> a * b
                    '/' -> if (abs(b) < 1e-4f) a * 100f else a / b
                    '^' -> a.toDouble().pow(b.coerceIn(-6f, 6f).toDouble()).toFloat()
                    else -> 0f
                }
            }
        }
    }

    @Volatile var activePresetName: String = PRESETS[0].name
    @Volatile var activeExpression: String = PRESETS[0].expr
    @Volatile var activeAccentArgb: Int = PRESETS[0].colorHex
    @Volatile private var compiledRoot: AstNode = compileOrFallback(PRESETS[0].expr).first
    @Volatile private var lastParseError: String = ""
    private val pathMain = Path()
    private val pathHarm = Path()
    private val pathArea = Path()
    private val addXfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val smoothBands = FloatArray(16) { 0.08f }
    private val blurredBands = FloatArray(16) { 0.08f }
    private val peakCaps = FloatArray(16) { 0.10f }
    private val peakHoldSec = FloatArray(16)
    private val peakFallVel = FloatArray(16)
    private val splineXs = FloatArray(96)
    private val splineYs = FloatArray(96)
    private val splineHys = FloatArray(96)
    private var smoothBass = 0.12f
    private var smoothMid = 0.12f
    private var smoothHigh = 0.10f
    private var smoothRms = 0.12f
    private var internalFlowPhase = 0f
    private var lastVizFrameNs: Long = 0L

    fun setEquation(expr: String, presetName: String = "Custom y(x,t)", accentArgb: Int = activeAccentArgb): String {
        val (node, err) = compileOrFallback(expr)
        lastParseError = err
        if (err.isEmpty()) {
            activeExpression = expr.trim()
            activePresetName = presetName
            activeAccentArgb = accentArgb
            compiledRoot = node
        }
        return err
    }

    private fun compileOrFallback(src: String): Pair<AstNode, String> {
        var pos = 0
        val s = src.trim()
        if (s.isEmpty()) return AstNode.Var(0) to "Equation cannot be empty"
        fun skipWs() { while (pos < s.length && s[pos].isWhitespace()) pos++ }
        lateinit var parseExpr: () -> AstNode

        fun parsePrimary(): AstNode {
            skipWs()
            if (pos >= s.length) throw IllegalArgumentException("Unexpected end of expression")
            val ch = s[pos]
            if (ch == '(') {
                pos++
                val inner = parseExpr()
                skipWs()
                if (pos >= s.length || s[pos] != ')') throw IllegalArgumentException("Missing ')'")
                pos++
                return inner
            }
            if (ch == '+' || ch == '-') {
                pos++
                val sub = parsePrimary()
                return if (ch == '-') AstNode.Neg(sub) else sub
            }
            if (ch.isDigit() || ch == '.') {
                val start = pos
                while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
                val num = s.substring(start, pos).toFloatOrNull()
                    ?: throw IllegalArgumentException("Invalid number near index $start")
                return AstNode.Const(num)
            }
            if (ch.isLetter()) {
                val start = pos
                while (pos < s.length && (s[pos].isLetterOrDigit() || s[pos] == '_')) pos++
                val id = s.substring(start, pos).lowercase(Locale.US)
                skipWs()
                if (pos < s.length && s[pos] == '(') {
                    pos++
                    val arg = parseExpr()
                    skipWs()
                    if (pos >= s.length || s[pos] != ')') throw IllegalArgumentException("Missing ')' after $id(")
                    pos++
                    val fnCode = when (id) {
                        "sin" -> 0; "cos" -> 1; "tan" -> 2; "abs" -> 3; "sqrt" -> 4; "exp" -> 5
                        else -> throw IllegalArgumentException("Unknown function '$id'")
                    }
                    return AstNode.Func(fnCode, arg)
                }
                return when (id) {
                    "x" -> AstNode.Var(0)
                    "t" -> AstNode.Var(1)
                    "bass" -> AstNode.Var(2)
                    "mid" -> AstNode.Var(3)
                    "high" -> AstNode.Var(4)
                    "rms" -> AstNode.Var(5)
                    "pi" -> AstNode.Const(PI.toFloat())
                    else -> throw IllegalArgumentException("Unknown variable '$id'")
                }
            }
            throw IllegalArgumentException("Unexpected symbol '$ch'")
        }

        fun parsePow(): AstNode {
            var left = parsePrimary()
            skipWs()
            if (pos < s.length && s[pos] == '^') {
                pos++
                val right = parsePow()
                left = AstNode.Bin('^', left, right)
            }
            return left
        }

        fun parseMulDiv(): AstNode {
            var left = parsePow()
            while (true) {
                skipWs()
                if (pos < s.length && (s[pos] == '*' || s[pos] == '/')) {
                    val op = s[pos++]
                    left = AstNode.Bin(op, left, parsePow())
                } else break
            }
            return left
        }

        parseExpr = {
            var left = parseMulDiv()
            while (true) {
                skipWs()
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) {
                    val op = s[pos++]
                    left = AstNode.Bin(op, left, parseMulDiv())
                } else break
            }
            left
        }

        return try {
            val root = parseExpr()
            skipWs()
            if (pos < s.length) throw IllegalArgumentException("Unexpected trailing text '${s.substring(pos)}'")
            root to ""
        } catch (t: Throwable) {
            AstNode.Func(0, AstNode.Bin('+', AstNode.Bin('*', AstNode.Var(0), AstNode.Const(4f)), AstNode.Var(1))) to (t.message ?: "Syntax error")
        }
    }

    fun drawDspVisualization(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        phaseRad: Float,
        playing: Boolean,
        compact: Boolean,
        fillPaint: Paint,
        linePaint: Paint,
        textPaint: Paint,
    ) {
        canvas.drawColor(0xFF030B10.toInt())
        val nowNs = System.nanoTime()
        val dt = if (lastVizFrameNs == 0L) 0.033f else ((nowNs - lastVizFrameNs) * 1.0e-9f).coerceIn(0.004f, 0.06f)
        lastVizFrameNs = nowNs

        // Asymmetric EQ envelope attack/decay smoothing + spatial blur + peak-hold gravity
        val hasRealSpectrum = SenviaPlaybackSpectrumBus.hasRecentLiveSpectrum(520L)
        val busBands = if (hasRealSpectrum) SenviaPlaybackSpectrumBus.latestBandsCopy() else IntArray(16)
        val snap = EngineEarBridge.latest
        val anyNativeBand = snap.bands16.any { it > 12 }
        val useLiveSpectrum = hasRealSpectrum || EngineEarBridge.isCapturing || anyNativeBand

        val alphaAttack = 1f - exp(-dt / (if (useLiveSpectrum) 0.020f else 0.036f))
        val alphaDecay = 1f - exp(-dt / (if (useLiveSpectrum) 0.165f else 0.255f))
        for (i in 0 until 16) {
            val snapVal = snap.bands16.getOrElse(i) { 0 }
            val busVal = busBands.getOrElse(i) { 0 }
            val live = (max(snapVal, busVal) / 1000f).coerceIn(0f, 1f)
            val tgt = if (useLiveSpectrum) {
                live.coerceIn(0.03f, 1f)
            } else if (playing) {
                // Soft fallback breath only when OS audio session capture is unavailable
                (0.10f + 0.22f * (0.5f + 0.5f * sin(internalFlowPhase * 0.72f + i * 0.38f)) *
                    (0.55f + 0.45f * cos(internalFlowPhase * 0.36f - i * 0.19f))).coerceIn(0.04f, 0.42f)
            } else {
                0.04f
            }
            val a = if (tgt > smoothBands[i]) alphaAttack else alphaDecay
            smoothBands[i] = (smoothBands[i] + (tgt - smoothBands[i]) * a).coerceIn(0.03f, 1f)
        }
        var rawBass = 0f; var rawMid = 0f; var rawHigh = 0f
        for (i in 0 until 16) {
            val prev = smoothBands[(i - 1).coerceAtLeast(0)]
            val cur = smoothBands[i]
            val next = smoothBands[(i + 1).coerceAtMost(15)]
            val bVal = (0.22f * prev + 0.56f * cur + 0.22f * next).coerceIn(0.03f, 1f)
            blurredBands[i] = bVal
            if (bVal >= peakCaps[i]) {
                peakCaps[i] = bVal
                peakHoldSec[i] = 0.36f
                peakFallVel[i] = 0f
            } else if (peakHoldSec[i] > 0f) {
                peakHoldSec[i] = (peakHoldSec[i] - dt).coerceAtLeast(0f)
            } else {
                peakFallVel[i] = (peakFallVel[i] + 0.62f * dt).coerceAtMost(1.4f)
                peakCaps[i] = (peakCaps[i] - peakFallVel[i] * dt).coerceAtLeast(bVal)
            }
            when {
                i < 4 -> rawBass += bVal * 0.25f
                i < 11 -> rawMid += bVal / 7f
                else -> rawHigh += bVal * 0.2f
            }
        }
        val busRms = if (hasRealSpectrum) SenviaPlaybackSpectrumBus.latestRmsPermille / 1000f else 0f
        val measuredRms = max(snap.rmsPermille / 1000f, busRms)
        val rawRms = if (useLiveSpectrum) {
            measuredRms.coerceIn(0.04f, 1f)
        } else {
            max(measuredRms, if (playing) (0.14f + 0.10f * abs(sin(internalFlowPhase * 0.5f))) else 0.05f).coerceIn(0.04f, 1f)
        }
        val drvAlpha = 1f - exp(-dt / 0.12f)
        smoothBass += (rawBass - smoothBass) * drvAlpha
        smoothMid += (rawMid - smoothMid) * drvAlpha
        smoothHigh += (rawHigh - smoothHigh) * drvAlpha
        smoothRms += (rawRms - smoothRms) * drvAlpha
        val flowStep = dt * (if (playing) (0.58f + 0.62f * smoothRms) else 0.14f)
        internalFlowPhase = (internalFlowPhase + flowStep) % (200f * PI.toFloat())
        val flowPhase = (phaseRad * 0.12f) + internalFlowPhase
        val accentRgb = activeAccentArgb and 0x00FFFFFF

        // 0. Gentle Atmospheric Radial Glow
        fillPaint.style = Paint.Style.FILL
        val glowR = max(w, h) * (0.62f + 0.22f * smoothBass)
        val glowAlpha = ((if (playing) 40f else 18f) + 48f * smoothRms).toInt().coerceIn(16, 102)
        fillPaint.shader = RadialGradient(
            w * (0.5f + 0.14f * cos(flowPhase * 0.32f)),
            h * 0.52f,
            glowR.coerceAtLeast(8f),
            intArrayOf((glowAlpha shl 24) or accentRgb, ((glowAlpha / 3) shl 24) or 0x0038BDF8, 0x00030B10),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, h, fillPaint)
        fillPaint.shader = null

        // 1. Smoothed 16-Band EQ Spectrum Bars + Soft Floating Peak Caps
        val bw = w / 16f
        fillPaint.xfermode = addXfermode
        for (b in 0 until 16) {
            val bh = (h * 0.64f * blurredBands[b]).coerceAtLeast(2f * d)
            val peakY = (h - h * 0.64f * peakCaps[b]).coerceIn(2f * d, h - 2f * d)
            val xL = b * bw + bw * 0.18f
            val xR = (b + 1) * bw - bw * 0.18f
            val barCol = if ((b and 1) == 0) accentRgb else 0x0038BDF8
            fillPaint.shader = LinearGradient(
                xL, h - bh, xL, h,
                intArrayOf((0x56 shl 24) or barCol, (0x24 shl 24) or barCol, 0x06030B10),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(xL, h - bh, xR, h, 2.5f * d, 2.5f * d, fillPaint)
            fillPaint.shader = null
            fillPaint.color = (0x74 shl 24) or 0x00D8F3FF
            canvas.drawRoundRect(xL, peakY, xR, (peakY + 2.2f * d).coerceAtMost(h), 1.5f * d, 1.5f * d, fillPaint)
        }
        fillPaint.xfermode = null

        // 2. Oscilloscope Grid + Axis
        linePaint.style = Paint.Style.STROKE
        linePaint.color = 0x2038BDF8.toInt()
        linePaint.strokeWidth = 1f * d
        canvas.drawLine(0f, h * 0.5f, w, h * 0.5f, linePaint)
        if (!compact) {
            canvas.drawLine(w * 0.5f, 0f, w * 0.5f, h, linePaint)
        }

        // 3. Smooth Quadratic Bezier Spline Curves over Smoothed Audio Drivers
        val nPts = if (compact) 48 else 84
        val node = compiledRoot
        val ampPx = h * 0.30f
        val cy = h * 0.5f
        for (i in 0 until nPts) {
            val u = i.toFloat() / (nPts - 1).toFloat()
            val xRad = (u * 2f - 1f) * PI.toFloat()
            val rawY = node.eval(xRad, flowPhase, smoothBass, smoothMid, smoothHigh, smoothRms)
            val clampedY = if (rawY.isNaN() || rawY.isInfinite()) 0f else rawY.coerceIn(-1.15f, 1.15f)
            splineXs[i] = u * w
            splineYs[i] = cy - clampedY * ampPx
            splineHys[i] = cy + clampedY * ampPx * 0.44f
        }
        pathMain.reset()
        pathHarm.reset()
        pathArea.reset()
        pathMain.moveTo(splineXs[0], splineYs[0])
        pathHarm.moveTo(splineXs[0], splineHys[0])
        pathArea.moveTo(splineXs[0], cy)
        pathArea.lineTo(splineXs[0], splineYs[0])
        for (i in 1 until nPts - 1) {
            val midX = 0.5f * (splineXs[i] + splineXs[i + 1])
            val midY = 0.5f * (splineYs[i] + splineYs[i + 1])
            val midHy = 0.5f * (splineHys[i] + splineHys[i + 1])
            pathMain.quadTo(splineXs[i], splineYs[i], midX, midY)
            pathHarm.quadTo(splineXs[i], splineHys[i], midX, midHy)
            pathArea.quadTo(splineXs[i], splineYs[i], midX, midY)
        }
        pathMain.lineTo(splineXs[nPts - 1], splineYs[nPts - 1])
        pathHarm.lineTo(splineXs[nPts - 1], splineHys[nPts - 1])
        pathArea.lineTo(splineXs[nPts - 1], splineYs[nPts - 1])
        pathArea.lineTo(w, cy)
        pathArea.close()

        // 4. Translucent Area Ribbon Blend + Multi-Pass Additive Halo
        fillPaint.xfermode = addXfermode
        fillPaint.shader = LinearGradient(
            0f, cy - ampPx, 0f, cy + ampPx,
            intArrayOf((0x3A shl 24) or accentRgb, (0x14 shl 24) or accentRgb, (0x2A shl 24) or 0x0038BDF8),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(pathArea, fillPaint)
        fillPaint.shader = null
        fillPaint.xfermode = null

        linePaint.xfermode = addXfermode
        linePaint.color = (0x38 shl 24) or 0x0038BDF8
        linePaint.strokeWidth = if (compact) 3.2f * d else 5.0f * d
        canvas.drawPath(pathHarm, linePaint)

        linePaint.color = (0x74 shl 24) or accentRgb
        linePaint.strokeWidth = if (compact) 1.4f * d else 2.0f * d
        canvas.drawPath(pathHarm, linePaint)

        linePaint.color = (0x34 shl 24) or accentRgb
        linePaint.strokeWidth = if (compact) 6.0f * d else 9.0f * d
        canvas.drawPath(pathMain, linePaint)

        linePaint.color = (0x86 shl 24) or accentRgb
        linePaint.strokeWidth = if (compact) 3.0f * d else 4.4f * d
        canvas.drawPath(pathMain, linePaint)

        linePaint.color = 0xE6FFFFFF.toInt()
        linePaint.strokeWidth = if (compact) 1.3f * d else 1.7f * d
        canvas.drawPath(pathMain, linePaint)
        linePaint.xfermode = null

        if (!compact) {
            textPaint.color = 0xCC96F8FF.toInt()
            textPaint.textSize = 9.8f * d
            canvas.drawText("DSP: $activePresetName  •  y = $activeExpression", 10f * d, h - 10f * d, textPaint)
        }
    }

    fun showDspEquationEditorDialog(context: Context, tf: Typeface, onUpdated: () -> Unit = {}) {
        val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val sv = ScrollView(context).apply { setBackgroundColor(0xFF041016.toInt()) }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (14 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        val title = TextView(context).apply {
            typeface = tf; textSize = 14.2f; setTextColor(0xFF00F0FF.toInt())
            text = "DSP EQUATION VISUALIZER & EDITOR"
        }
        val sub = TextView(context).apply {
            typeface = tf; textSize = 10.2f; setTextColor(0xFF94A3B8.toInt())
            text = "Vars: x (-pi..pi), t (time), bass, mid, high, rms\nFuncs: sin(), cos(), tan(), abs(), sqrt(), exp()  •  Ops: + - * / ^"
            setPadding(0, (4 * d).roundToInt(), 0, (8 * d).roundToInt())
        }
        val edit = EditText(context).apply {
            typeface = Typeface.MONOSPACE; textSize = 11.4f; setTextColor(Color.WHITE)
            setText(activeExpression)
            background = SenviaUiChrome.roundedPanel(0xFF071A24.toInt(), 0xFF38BDF8.toInt(), 10f * d, 1)
            val ep = (10 * d).roundToInt()
            setPadding(ep, ep, ep, ep)
        }
        val statusTv = TextView(context).apply {
            typeface = tf; textSize = 10.2f; setTextColor(0xFF34D399.toInt())
            text = "Active Preset: $activePresetName"
            setPadding(0, (6 * d).roundToInt(), 0, (8 * d).roundToInt())
        }
        val exHeader = TextView(context).apply {
            typeface = tf; textSize = 11.2f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "DSP Visualization Examples (Tap to Load):"
            setPadding(0, (4 * d).roundToInt(), 0, (6 * d).roundToInt())
        }
        col.addView(title); col.addView(sub); col.addView(edit); col.addView(statusTv); col.addView(exHeader)

        for (preset in PRESETS) {
            val btn = Button(context).apply {
                typeface = tf; textSize = 10.4f; isAllCaps = false; setTextColor(Color.WHITE)
                text = "★ ${preset.name}:  ${preset.expr.take(42)}..."
                background = SenviaUiChrome.roundedPanel(0xFF0A212B.toInt(), preset.colorHex, 10f * d, 1)
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.bottomMargin = (6 * d).roundToInt()
                layoutParams = lp
                setOnClickListener {
                    edit.setText(preset.expr)
                    setEquation(preset.expr, preset.name, preset.colorHex)
                    statusTv.setTextColor(0xFF34D399.toInt())
                    statusTv.text = "Loaded Example: ${preset.name}"
                    onUpdated()
                }
            }
            col.addView(btn)
        }

        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, (8 * d).roundToInt(), 0, 0)
        }
        var dlgRef: AlertDialog? = null
        val applyBtn = Button(context).apply {
            typeface = tf; textSize = 11.0f; isAllCaps = false; setTextColor(Color.WHITE)
            text = "✔ Apply Equation"
            background = SenviaUiChrome.roundedPanel(0xFF14532D.toInt(), 0xFF22C55E.toInt(), 10f * d, 1)
            setOnClickListener {
                val err = setEquation(edit.text?.toString().orEmpty(), "Custom y(x,t)", activeAccentArgb)
                if (err.isEmpty()) {
                    statusTv.setTextColor(0xFF34D399.toInt())
                    statusTv.text = "Compiled OK!"
                    onUpdated()
                    dlgRef?.dismiss()
                } else {
                    statusTv.setTextColor(0xFFEF4444.toInt())
                    statusTv.text = "Syntax error: $err"
                }
            }
        }
        val closeBtn = Button(context).apply {
            typeface = tf; textSize = 11.0f; isAllCaps = false; setTextColor(Color.WHITE)
            text = "Close"
            background = SenviaUiChrome.roundedPanel(0xFF1E293B.toInt(), 0xFF64748B.toInt(), 10f * d, 1)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.leftMargin = (8 * d).roundToInt()
            layoutParams = lp
            setOnClickListener { dlgRef?.dismiss() }
        }
        actionRow.addView(applyBtn); actionRow.addView(closeBtn)
        col.addView(actionRow)
        sv.addView(col)

        val dlg = AlertDialog.Builder(context).setView(sv).create()
        dlgRef = dlg
        dlg.show()
    }
}

class SenviaTopPageDspMediaBannerView(context: Context) : LinearLayout(context) {
    private val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
    private val tf = SenviaPreferences.activeTypeface(context)
    private val uiHandler = Handler(Looper.getMainLooper())
    private val busListener: () -> Unit = { syncState() }
    private var inlineVideoExpanded: Boolean = true
    private var inlineVideoView: SenviaEmbeddedVideoScreenView? = null
    private val headerRow = LinearLayout(context)
    private val miniEqStrip = object : View(context) {
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xDDF0FDFA.toInt()
        }
        private val eqSmooth = FloatArray(16) { 0.04f }
        private val eqPeaks = FloatArray(16) { 0.05f }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 8f || h <= 4f) return
            val hasReal = SenviaPlaybackSpectrumBus.hasRecentLiveSpectrum(520L)
            val bus = if (hasReal) SenviaPlaybackSpectrumBus.latestBandsCopy() else IntArray(16)
            val snap = EngineEarBridge.latest
            val playingNow = SenviaAudioPlayer.state.playing || EngineEarActiveBus.playerInUse

            val slotW = w / 16f
            val padX = (slotW * 0.16f).coerceAtLeast(1.2f * d)
            val rad = 1.6f * d
            for (b in 0 until 16) {
                val realV = (max(bus[b], snap.bands16.getOrElse(b) { 0 }) / 1000f).coerceIn(0f, 1f)
                val target = if (hasReal || snap.bands16.any { it > 10 }) {
                    realV.coerceIn(0.04f, 1f)
                } else if (playingNow) {
                    (0.14f + 0.18f * abs(sin(System.currentTimeMillis() * 0.004f + b * 0.45f))).coerceIn(0.05f, 0.45f)
                } else {
                    0.04f
                }
                val alpha = if (target > eqSmooth[b]) 0.46f else 0.20f
                eqSmooth[b] += (target - eqSmooth[b]) * alpha
                eqPeaks[b] = if (eqSmooth[b] >= eqPeaks[b]) eqSmooth[b] else (eqPeaks[b] - 0.025f).coerceAtLeast(eqSmooth[b])

                val xL = b * slotW + padX
                val xR = (b + 1) * slotW - padX
                val barH = (h * eqSmooth[b]).coerceAtLeast(2f * d)
                val norm = eqSmooth[b]
                barPaint.color = when {
                    norm >= 0.78f -> 0xFFEAB308.toInt()
                    norm >= 0.45f -> 0xFF22D3EE.toInt()
                    else -> 0xFF34D399.toInt()
                }
                canvas.drawRoundRect(xL, h - barH, xR, h, rad, rad, barPaint)
                val capY = (h - h * eqPeaks[b]).coerceIn(0f, h - 2f * d)
                canvas.drawRoundRect(xL, capY, xR, (capY + 1.8f * d).coerceAtMost(h), rad, rad, capPaint)
            }
            if (playingNow && isBannerVisible()) {
                this.postInvalidateDelayed(36L)
            }
        }
    }
    private val inlineVideoHost = FrameLayout(context)

    var isHomeSurfaceBanner: Boolean = false
    var homeAlwaysShowWhilePlaying: Boolean = true
    var homeHandlerAllowsVisible: Boolean = true

    private fun isBannerVisible(): Boolean = (visibility == View.VISIBLE)

    private val trackTv = TextView(context).apply {
        typeface = tf
        textSize = 11.4f
        setTextColor(0xFF96F8FF.toInt())
        setSingleLine(true)
        ellipsize = TextUtils.TruncateAt.END
        setPadding((4 * d).roundToInt(), (6 * d).roundToInt(), (4 * d).roundToInt(), (6 * d).roundToInt())
    }

    private val playPauseBtn: Button = miniBtn("▶", SenviaUiChrome.ACCENT_GOLD) {
        SenviaAudioPlayer.togglePlayPause()
        syncState()
    }

    private val popupVideoBtn: Button = miniBtn("⧉", SenviaUiChrome.PRIMARY_CYAN) {
        val act = context as? Activity
        if (act != null) SenviaVideoPlayerUi.showCognitiveCoreVideoPopupDialog(act)
    }

    private val fullscreenBtn: Button = miniBtn("⛶", SenviaUiChrome.ACCENT_GOLD) {
        val act = context as? Activity
        if (act != null) SenviaVideoPlayerUi.showFullscreenVideoDialog(act)
    }

    private val homeObjectsBtn: Button = miniBtn("⊞", SenviaUiChrome.PRIMARY_CYAN) {
        onOpenHomeObjectsManager?.invoke()
    }.apply {
        visibility = View.GONE
    }

    var onOpenHomeObjectsManager: (() -> Unit)? = null
        set(value) {
            field = value
            homeObjectsBtn.visibility = if (isHomeSurfaceBanner && value != null) View.VISIBLE else View.GONE
        }

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            syncState()
            val delayMs = if (visibility == View.VISIBLE) 180L else 420L
            uiHandler.postDelayed(this, delayMs)
        }
    }

    init {
        orientation = VERTICAL
        background = SenviaUiChrome.roundedPanel(0xEB04121A.toInt(), 0x8800F0FF.toInt(), 12f * d, 1)
        setPadding(0, 0, 0, 0)
        visibility = View.GONE

        val openAudioPlayer = {
            context.startActivity(
                Intent(context, SenviaAudioActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    .putExtra("senvia.ear_focus", EngineEarActiveBus.MOD_PLAYER)
            )
        }

        val hp = (8 * d).roundToInt()
        val vp = (5 * d).roundToInt()
        headerRow.orientation = HORIZONTAL
        headerRow.gravity = Gravity.CENTER_VERTICAL
        headerRow.setPadding(hp, vp, hp, vp)

        trackTv.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = (6 * d).roundToInt()
        }
        trackTv.setOnClickListener { openAudioPlayer() }
        headerRow.addView(trackTv)
        headerRow.addView(miniBtn("⏮", SenviaUiChrome.PRIMARY_CYAN) { SenviaAudioPlayer.prevTrack(); syncState() })
        headerRow.addView(playPauseBtn)
        headerRow.addView(miniBtn("⏭", SenviaUiChrome.PRIMARY_CYAN) { SenviaAudioPlayer.nextTrack(); syncState() })
        headerRow.addView(popupVideoBtn)
        headerRow.addView(fullscreenBtn)
        headerRow.addView(homeObjectsBtn)
        headerRow.addView(miniBtn("✕", 0xFFEF4444.toInt()) {
            detachInlineVideo()
            SenviaAudioPlayer.stop()
            EngineEarActiveBus.dismissPinnedPlayer()
            visibility = View.GONE
        })
        addView(headerRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        miniEqStrip.setPadding(hp, 0, hp, 0)
        addView(
            miniEqStrip,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (14 * d).roundToInt()).apply {
                leftMargin = hp
                rightMargin = hp
                bottomMargin = (3 * d).roundToInt()
            },
        )

        inlineVideoHost.visibility = View.GONE
        addView(inlineVideoHost, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun attachInlineVideoIfNeeded() {
        if (inlineVideoView != null) {
            inlineVideoHost.visibility = View.VISIBLE
            return
        }
        val act = context as? Activity
        val v = SenviaEmbeddedVideoScreenView(
            context = context,
            tf = tf,
            compactMode = true,
            isFullscreenHost = false,
            onRequestFullscreen = {
                if (act != null) SenviaVideoPlayerUi.showFullscreenVideoDialog(act)
            },
            onDismissPopup = {
                inlineVideoExpanded = false
                detachInlineVideo()
            },
        )
        inlineVideoView = v
        inlineVideoHost.removeAllViews()
        inlineVideoHost.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        inlineVideoHost.visibility = View.VISIBLE
    }

    private fun detachInlineVideo() {
        inlineVideoHost.visibility = View.GONE
        if (inlineVideoView != null) {
            inlineVideoHost.removeAllViews()
            inlineVideoView = null
        }
    }

    private fun miniBtn(lbl: String, stroke: Int, onClick: () -> Unit): Button {
        val btn = Button(context)
        btn.text = lbl
        btn.typeface = tf
        btn.textSize = 12.0f
        btn.isAllCaps = false
        btn.minHeight = (36 * d).roundToInt()
        btn.minimumHeight = (36 * d).roundToInt()
        btn.minWidth = (36 * d).roundToInt()
        btn.minimumWidth = (36 * d).roundToInt()
        btn.setTextColor(Color.WHITE)
        btn.background = SenviaUiChrome.roundedPanel(0xCC0A222B.toInt(), stroke, 10f * d, 1)
        val pH = (10 * d).roundToInt()
        val pV = (6 * d).roundToInt()
        btn.setPadding(pH, pV, pH, pV)
        btn.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = (5 * d).roundToInt()
        }
        btn.setOnClickListener { onClick() }
        return btn
    }

    fun syncNow() {
        syncState()
    }

    private fun syncState() {
        val st = SenviaAudioPlayer.state
        val suppressedByPrimaryOrOverlay = SenviaVideoPlayerUi.primaryPlayerViewportAttached ||
            SenviaVideoPlayerUi.hasVisibleFullMediaDeck(this) ||
            !SenviaVideoPlayerUi.isTopmostActiveBanner(this)
        val busLiveOrPinned = EngineEarActiveBus.playerInUse || EngineEarActiveBus.playerPinnedPaused
        val activePlaying = st.playing || EngineEarActiveBus.playerInUse
        if (activePlaying && EngineEarActiveBus.playerBannerDismissed) {
            EngineEarActiveBus.clearBannerDismissedForActivePlayback()
        }
        val pausedOrPinned = st.paused || EngineEarActiveBus.playerPinnedPaused
        val playbackActiveForBanner = if (isHomeSurfaceBanner && homeAlwaysShowWhilePlaying) {
            activePlaying || (pausedOrPinned && !EngineEarActiveBus.playerBannerDismissed)
        } else {
            (st.playing || st.paused || busLiveOrPinned) && !EngineEarActiveBus.playerBannerDismissed
        }
        val allowedByHomeObjects = !isHomeSurfaceBanner || homeHandlerAllowsVisible || (homeAlwaysShowWhilePlaying && activePlaying)
        val shouldShow = playbackActiveForBanner &&
            allowedByHomeObjects &&
            !SenviaVideoPlayerUi.isFullscreenActive &&
            !suppressedByPrimaryOrOverlay
        visibility = if (shouldShow) View.VISIBLE else View.GONE
        homeObjectsBtn.visibility = if (isHomeSurfaceBanner && onOpenHomeObjectsManager != null) View.VISIBLE else View.GONE
        if (!shouldShow) {
            detachInlineVideo()
            return
        }
        miniEqStrip.postInvalidateOnAnimation()
        val isVidNow = st.isVideo || SenviaAudioPlayer.isCurrentTrackVideo()
        val icon = if (isVidNow) "🎬" else "♫"
        trackTv.text = "$icon ${st.trackTitle}"
        playPauseBtn.text = if (st.playing) "⏸" else "▶"
        popupVideoBtn.visibility = if (isVidNow) View.VISIBLE else View.GONE
        fullscreenBtn.visibility = if (isVidNow) View.VISIBLE else View.GONE

        val hostHasOwnSurface = SenviaVideoPlayerUi.primaryPlayerViewportAttached ||
            SenviaVideoPlayerUi.hasVisibleFullMediaDeck(this) ||
            SenviaVideoPlayerUi.cognitiveCorePopupVisible ||
            SenviaVideoPlayerUi.isFullscreenActive
        if (isVidNow && inlineVideoExpanded && !hostHasOwnSurface) {
            attachInlineVideoIfNeeded()
        } else {
            detachInlineVideo()
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) {
            post { syncState() }
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) {
            post { syncState() }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        SenviaVideoPlayerUi.registerBanner(this)
        EngineEarActiveBus.addListener(busListener)
        syncState()
        uiHandler.removeCallbacks(tickRunnable)
        uiHandler.post(tickRunnable)
    }

    override fun onDetachedFromWindow() {
        SenviaVideoPlayerUi.unregisterBanner(this)
        EngineEarActiveBus.removeListener(busListener)
        uiHandler.removeCallbacks(tickRunnable)
        detachInlineVideo()
        super.onDetachedFromWindow()
    }
}
