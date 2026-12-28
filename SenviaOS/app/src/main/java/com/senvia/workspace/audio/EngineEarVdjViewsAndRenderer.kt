package com.senvia.workspace.audio

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.audiofx.Equalizer
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin


// Extracted from EngineEarVdjStudio.kt to stay under 100 declarations per file.

class VdjBeatgridOverlayView(
    context: Context,
    private val posProviderMs: () -> Pair<Long, Long>,
) : View(context) {

    private val bgPaint = Paint().apply { color = 0x7A040C10.toInt(); style = Paint.Style.FILL }
    private val gridAPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC38BDF8.toInt(); strokeWidth = 2.2f }
    private val gridBPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFACC15.toInt(); strokeWidth = 2.2f }
    private val playheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEEFF3B5C.toInt(); strokeWidth = 3.0f }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE2F7FB.toInt()
        typeface = Typeface.MONOSPACE
        textSize = 22f
    }
    private val vuPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    init {
        isClickable = false
        isFocusable = false
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 40f || h < 40f) return
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        textPaint.textSize = 9.5f * d

        // 1) Compact Unified Output Master VU Strip along right edge
        val vuW = 6f * d
        val vuX = w - vuW - 5f * d
        val vuTop = 34f * d
        val vuBot = h - 8f * d
        val vuH = (vuBot - vuTop).coerceAtLeast(16f)
        val (gA, gB) = EngineEarVdjController.unifiedMasterDeckGains()
        val masterLvl = ((EngineEarVdjController.specSubBass * 0.6f + EngineEarVdjController.specMidPunch * 0.4f + 0.18f) * max(gA, gB) * EngineEarVdjController.masterOutputGain01).coerceIn(0f, 1f)
        canvas.drawRect(vuX, vuTop, vuX + vuW, vuBot, bgPaint)
        vuPaint.color = when {
            masterLvl > 0.85f -> 0xFFEF4444.toInt()
            masterLvl > 0.60f -> 0xFFFACC15.toInt()
            else -> 0xFF34D399.toInt()
        }
        canvas.drawRect(vuX, vuBot - vuH * masterLvl, vuX + vuW, vuBot, vuPaint)

        if (!EngineEarVdjController.beatgridVisible) return

        // 2) Dual-Deck Scrolling 4-Beat Beatgrid + Live Waveform Strip across top of stage
        val bandH = 34f * d
        canvas.drawRect(0f, 0f, w, bandH, bgPaint)
        val waveLen = EngineEarVdjController.waveformA.size
        val cursorNow = EngineEarVdjController.waveformCursor
        val barW = (w / waveLen.toFloat()).coerceAtLeast(1.5f)
        val midY = bandH * 0.5f
        for (i in 0 until waveLen) {
            val sIdx = (cursorNow + i) and 63
            val eA = EngineEarVdjController.waveformA[sIdx]
            val eB = EngineEarVdjController.waveformB[sIdx]
            val bx = i * barW
            if (eA > 0.03f) {
                vuPaint.color = 0x5538BDF8
                canvas.drawRect(bx, midY - eA * (midY - 2f * d), bx + barW * 0.82f, midY, vuPaint)
            }
            if (eB > 0.03f) {
                vuPaint.color = 0x55FACC15
                canvas.drawRect(bx, midY, bx + barW * 0.82f, midY + eB * (midY - 2f * d), vuPaint)
            }
        }
        val (posA, posB) = posProviderMs()
        val nowFallback = SystemClock.uptimeMillis()
        val effPosA = if (posA > 0L) posA else nowFallback
        val effPosB = if (posB > 0L) posB else nowFallback

        val centerX = w * 0.5f
        val windowMs = 4000.0 // +/- 2 seconds visible around center playhead

        fun drawDeckTicks(posMs: Long, bpm: Float, phaseOffMs: Long, topY: Float, botY: Float, p: Paint) {
            val beatMs = 60_000.0 / bpm.toDouble().coerceAtLeast(40.0)
            val adjPos = (posMs + phaseOffMs).toDouble()
            val startBeat = ((adjPos - windowMs * 0.5) / beatMs).toLong() - 1L
            val endBeat = ((adjPos + windowMs * 0.5) / beatMs).toLong() + 1L
            for (b in startBeat..endBeat) {
                val bTime = b * beatMs
                val x = centerX + (((bTime - adjPos) / windowMs) * w).toFloat()
                if (x < 0f || x > w) continue
                val isDownbeat = ((b % 4L + 4L) % 4L) == 0L
                p.strokeWidth = if (isDownbeat) (2.4f * d) else (1.1f * d)
                val y0 = if (isDownbeat) topY else (topY + (botY - topY) * 0.30f)
                canvas.drawLine(x, y0, x, botY, p)
            }
        }

        drawDeckTicks(effPosA, EngineEarVdjController.channelA.effectiveBpm, EngineEarVdjController.channelA.phaseOffsetMs, 2f * d, bandH * 0.48f, gridAPaint)
        drawDeckTicks(effPosB, EngineEarVdjController.channelB.effectiveBpm, EngineEarVdjController.channelB.phaseOffsetMs, bandH * 0.52f, bandH - 2f * d, gridBPaint)

        // Center red playhead needle
        playheadPaint.strokeWidth = 2.0f * d
        canvas.drawLine(centerX, 0f, centerX, bandH, playheadPaint)

        // Phase lock badge
        val phDelta = EngineEarVdjController.computeBeatPhaseDelta(effPosA, effPosB)
        val locked = abs(phDelta) < 0.08f && abs(EngineEarVdjController.channelA.effectiveBpm - EngineEarVdjController.channelB.effectiveBpm) < 1.2f
        val badge = if (locked) {
            String.format(Locale.US, "LOCK ✓ %.1f BPM", EngineEarVdjController.channelA.effectiveBpm)
        } else {
            String.format(Locale.US, "A:%.1f | B:%.1f %s", EngineEarVdjController.channelA.effectiveBpm, EngineEarVdjController.channelB.effectiveBpm, if (phDelta > 0f) "◀" else "▶")
        }
        textPaint.color = if (locked) 0xFF34D399.toInt() else 0xFFFACC15.toInt()
        canvas.drawText(badge, 6f * d, bandH - 5f * d, textPaint)
    }
}

class VdjGles3VideoMixerRenderer(
    private val onSurfacesReady: (Surface, Surface) -> Unit,
) : GLSurfaceView.Renderer {

    private var programId = 0
    private var texDeckA = 0
    private var texDeckB = 0
    private var texSoftA = 0
    private var texSoftB = 0
    private var softSizeA = 0 to 0
    private var softSizeB = 0 to 0
    private var hasSoftArtA = false
    private var hasSoftArtB = false
    private var surfaceTexA: SurfaceTexture? = null
    private var surfaceTexB: SurfaceTexture? = null
    internal var surfaceA: Surface? = null
    internal var surfaceB: Surface? = null

    private val frameReadyA = AtomicBoolean(false)
    private val frameReadyB = AtomicBoolean(false)
    @Volatile var deckAHasVideo: Boolean = false
    @Volatile var deckBHasVideo: Boolean = false
    @Volatile var viewportWidth: Int = 640
    @Volatile var viewportHeight: Int = 360
    @Volatile var videoWidthA: Int = 16
    @Volatile var videoHeightA: Int = 9
    @Volatile var videoWidthB: Int = 16
    @Volatile var videoHeightB: Int = 9

    private val texMatrixA = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val texMatrixB = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val startUptimeMs = SystemClock.uptimeMillis()

    private var uTexALoc = -1
    private var uTexBLoc = -1
    private var uSoftTexALoc = -1
    private var uSoftTexBLoc = -1
    private var uTexMatALoc = -1
    private var uTexMatBLoc = -1
    private var uHasVideoLoc = -1
    private var uDeckModeLoc = -1
    private var uHasSoftArtLoc = -1
    private var uPlatterAngleLoc = -1
    private var uMixParamsLoc = -1
    private var uFxAmountsLoc = -1
    private var uSpecEnvLoc = -1
    private var uAspectScaleLoc = -1
    private var uCutMaskLoc = -1

    private val quadBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(4 * 4 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            this.put(
                floatArrayOf(
                    -1f, -1f, 0f, 0f,
                    1f, -1f, 1f, 0f,
                    -1f, 1f, 0f, 1f,
                    1f, 1f, 1f, 1f,
                ),
            )
            this.position(0)
        }

    fun setDeckVideoSize(isDeckA: Boolean, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        if (isDeckA) {
            videoWidthA = width
            videoHeightA = height
        } else {
            videoWidthB = width
            videoHeightB = height
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.03f, 0.07f, 0.09f, 1.0f)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)

        programId = buildProgram(VERT_SHADER_300_ES, FRAG_SHADER_300_ES)
        uTexALoc = GLES30.glGetUniformLocation(programId, "uDeckA")
        uTexBLoc = GLES30.glGetUniformLocation(programId, "uDeckB")
        uSoftTexALoc = GLES30.glGetUniformLocation(programId, "uSoftTexA")
        uSoftTexBLoc = GLES30.glGetUniformLocation(programId, "uSoftTexB")
        uTexMatALoc = GLES30.glGetUniformLocation(programId, "uTexMatA")
        uTexMatBLoc = GLES30.glGetUniformLocation(programId, "uTexMatB")
        uHasVideoLoc = GLES30.glGetUniformLocation(programId, "uHasVideo")
        uDeckModeLoc = GLES30.glGetUniformLocation(programId, "uDeckMode")
        uHasSoftArtLoc = GLES30.glGetUniformLocation(programId, "uHasSoftArt")
        uPlatterAngleLoc = GLES30.glGetUniformLocation(programId, "uPlatterAngle")
        uMixParamsLoc = GLES30.glGetUniformLocation(programId, "uMixParams")
        uFxAmountsLoc = GLES30.glGetUniformLocation(programId, "uFxAmounts")
        uSpecEnvLoc = GLES30.glGetUniformLocation(programId, "uSpecEnv")
        uAspectScaleLoc = GLES30.glGetUniformLocation(programId, "uAspectScale")
        uCutMaskLoc = GLES30.glGetUniformLocation(programId, "uCutMask")

        val textures = IntArray(4)
        GLES30.glGenTextures(4, textures, 0)
        texDeckA = initExternalOesTexture(textures[0])
        texDeckB = initExternalOesTexture(textures[1])
        texSoftA = initSoft2dTexture(textures[2])
        texSoftB = initSoft2dTexture(textures[3])
        softSizeA = 0 to 0; softSizeB = 0 to 0
        hasSoftArtA = false; hasSoftArtB = false

        releaseSurfaces()
        val stA = SurfaceTexture(texDeckA).apply {
            this.setOnFrameAvailableListener { frameReadyA.set(true) }
        }
        val stB = SurfaceTexture(texDeckB).apply {
            this.setOnFrameAvailableListener { frameReadyB.set(true) }
        }
        val sA = Surface(stA)
        val sB = Surface(stB)
        surfaceTexA = stA
        surfaceTexB = stB
        surfaceA = sA
        surfaceB = sB
        onSurfacesReady(sA, sB)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportWidth = width.coerceAtLeast(1)
        viewportHeight = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (frameReadyA.compareAndSet(true, false)) {
            runCatching {
                surfaceTexA?.updateTexImage()
                surfaceTexA?.getTransformMatrix(texMatrixA)
            }
        }
        if (frameReadyB.compareAndSet(true, false)) {
            runCatching {
                surfaceTexB?.updateTexImage()
                surfaceTexB?.getTransformMatrix(texMatrixB)
            }
        }

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        if (programId == 0) return

        // Upload any newly decoded software RGBA frames (AVI MJPEG/RGB/YUY2, C11 MPEG-1/2, or cover art)
        EngineEarVdjController.pollPendingSoftFrame(true)?.let { sf ->
            uploadSoftFrame(texSoftA, sf, isDeckA = true)
        }
        EngineEarVdjController.pollPendingSoftFrame(false)?.let { sf ->
            uploadSoftFrame(texSoftB, sf, isDeckA = false)
        }

        GLES30.glUseProgram(programId)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texDeckA)
        GLES30.glUniform1i(uTexALoc, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texDeckB)
        GLES30.glUniform1i(uTexBLoc, 1)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texSoftA)
        GLES30.glUniform1i(uSoftTexALoc, 2)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texSoftB)
        GLES30.glUniform1i(uSoftTexBLoc, 3)

        GLES30.glUniformMatrix4fv(uTexMatALoc, 1, false, texMatrixA, 0)
        GLES30.glUniformMatrix4fv(uTexMatBLoc, 1, false, texMatrixB, 0)
        GLES30.glUniform2f(
            uHasVideoLoc,
            if (EngineEarVdjController.deckAHasVideo) 1.0f else 0.0f,
            if (EngineEarVdjController.deckBHasVideo) 1.0f else 0.0f,
        )
        GLES30.glUniform2f(
            uDeckModeLoc,
            EngineEarVdjController.deckVisualModeA.shaderCode,
            EngineEarVdjController.deckVisualModeB.shaderCode,
        )
        GLES30.glUniform2f(
            uHasSoftArtLoc,
            if (hasSoftArtA && EngineEarVdjController.deckSessionA.hasCoverArt()) 1.0f else 0.0f,
            if (hasSoftArtB && EngineEarVdjController.deckSessionB.hasCoverArt()) 1.0f else 0.0f,
        )
        GLES30.glUniform2f(
            uPlatterAngleLoc,
            EngineEarVdjController.deckSpinAngleRadA,
            EngineEarVdjController.deckSpinAngleRadB,
        )

        val (asAx, asAy) = EngineEarVdjController.computeAspectUvScale(
            EngineEarVdjController.videoWidthA,
            EngineEarVdjController.videoHeightA,
            viewportWidth,
            viewportHeight,
            EngineEarVdjController.videoScaleMode,
        )
        val (asBx, asBy) = EngineEarVdjController.computeAspectUvScale(
            EngineEarVdjController.videoWidthB,
            EngineEarVdjController.videoHeightB,
            viewportWidth,
            viewportHeight,
            EngineEarVdjController.videoScaleMode,
        )
        GLES30.glUniform4f(uAspectScaleLoc, asAx, asAy, asBx, asBy)
        val chopVisA = !EngineEarVdjController.beatChop.remixLoopActive || EngineEarVdjController.beatChop.chopGateOpenA
        val chopVisB = !EngineEarVdjController.beatChop.remixLoopActive || EngineEarVdjController.beatChop.chopGateOpenB
        GLES30.glUniform2f(
            uCutMaskLoc,
            if (EngineEarVdjController.channelA.cutoffSwitchActive || !chopVisA) 0.0f else EngineEarVdjController.channelA.gainFader01.coerceIn(0.15f, 1.0f),
            if (EngineEarVdjController.channelB.cutoffSwitchActive || !chopVisB) 0.0f else EngineEarVdjController.channelB.gainFader01.coerceIn(0.15f, 1.0f),
        )

        val react = EngineEarVdjController.beatReactiveEnabled
        val timeSec = ((SystemClock.uptimeMillis() - startUptimeMs) % 3_600_000L) / 1000.0f

        GLES30.glUniform4f(
            uMixParamsLoc,
            EngineEarVdjController.crossfader01.coerceIn(0f, 1f),
            EngineEarVdjController.lumaKeyBase.coerceIn(0.02f, 0.98f),
            EngineEarVdjController.lumaSoftness.coerceIn(0.02f, 0.45f),
            EngineEarVdjController.blendMode.id.toFloat(),
        )
        GLES30.glUniform4f(
            uFxAmountsLoc,
            EngineEarVdjController.rgbSplitAmount.coerceIn(0f, 1f),
            EngineEarVdjController.strobeSensitivity.coerceIn(0f, 1f),
            timeSec,
            if (EngineEarVdjController.stutterRollActive) 1.0f else 0.0f,
        )
        GLES30.glUniform4f(
            uSpecEnvLoc,
            if (react) EngineEarVdjController.specSubBass else 0.0f,
            if (react) EngineEarVdjController.specMidPunch else 0.0f,
            if (react) EngineEarVdjController.specHighAir else 0.0f,
            if (react) EngineEarVdjController.specBeatStrobe else 0.0f,
        )

        quadBuffer.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quadBuffer)

        quadBuffer.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quadBuffer)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }

    fun releaseSurfaces() {
        runCatching { surfaceA?.release() }
        runCatching { surfaceB?.release() }
        runCatching { surfaceTexA?.release() }
        runCatching { surfaceTexB?.release() }
        surfaceA = null
        surfaceB = null
        surfaceTexA = null
        surfaceTexB = null
    }

    private fun initSoft2dTexture(texId: Int): Int {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        val initBuf = ByteBuffer.allocateDirect(16)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, 2, 2, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, initBuf)
        return texId
    }

    private fun uploadSoftFrame(texId: Int, frame: VdjSoftFrame, isDeckA: Boolean) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        frame.rgbaBuffer.position(0)
        val prev = if (isDeckA) softSizeA else softSizeB
        if (prev.first == frame.width && prev.second == frame.height) {
            GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, frame.width, frame.height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, frame.rgbaBuffer)
        } else {
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, frame.width, frame.height, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, frame.rgbaBuffer)
            if (isDeckA) softSizeA = frame.width to frame.height else softSizeB = frame.width to frame.height
        }
        if (frame.isCoverArt) {
            if (isDeckA) hasSoftArtA = true else hasSoftArtB = true
        }
    }

    private fun initExternalOesTexture(texId: Int): Int {
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return texId
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun buildProgram(vSrc: String, fSrc: String): Int {
        val v = compileShader(GLES30.GL_VERTEX_SHADER, vSrc)
        val f = compileShader(GLES30.GL_FRAGMENT_SHADER, fSrc)
        if (v == 0 || f == 0) return 0
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, v)
        GLES30.glAttachShader(p, f)
        GLES30.glLinkProgram(p)
        val linked = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, linked, 0)
        GLES30.glDeleteShader(v)
        GLES30.glDeleteShader(f)
        if (linked[0] == 0) {
            GLES30.glDeleteProgram(p)
            return 0
        }
        return p
    }

    companion object {
        private const val VERT_SHADER_300_ES = """#version 300 es
            layout(location = 0) in vec2 aPos;
            layout(location = 1) in vec2 aUv;
            out vec2 vUvRaw;
            void main() {
                gl_Position = vec4(aPos, 0.0, 1.0);
                vUvRaw = aUv;
            }
        """

        private const val FRAG_SHADER_300_ES = """#version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision mediump float;

            in vec2 vUvRaw;

            uniform samplerExternalOES uDeckA;
            uniform samplerExternalOES uDeckB;
            uniform sampler2D uSoftTexA;
            uniform sampler2D uSoftTexB;
            uniform mat4 uTexMatA;
            uniform mat4 uTexMatB;
            uniform vec2 uHasVideo;
            uniform vec2 uDeckMode;
            uniform vec2 uHasSoftArt;
            uniform vec2 uPlatterAngle;
            uniform vec4 uMixParams;
            uniform vec4 uFxAmounts;
            uniform vec4 uSpecEnv;
            uniform vec4 uAspectScale;
            uniform vec2 uCutMask;

            out vec4 fragColor;

            vec3 synthFallbackPattern(vec2 uv, float deckIdx, float t, vec4 spec) {
                vec2 p = uv * 2.0 - 1.0;
                float r = length(p);
                float ring = 0.5 + 0.5 * sin(18.0 * r - t * (3.2 + deckIdx * 1.4) - spec.x * 5.0);
                float grid = smoothstep(0.92, 0.99, abs(sin(uv.x * 24.0 * 3.14159))) +
                             smoothstep(0.92, 0.99, abs(sin(uv.y * 14.0 * 3.14159)));
                vec3 palA = vec3(0.08, 0.36, 0.48) * ring + vec3(0.22, 0.74, 0.97) * grid * (0.25 + spec.y);
                vec3 palB = vec3(0.42, 0.12, 0.34) * ring + vec3(0.98, 0.78, 0.18) * grid * (0.25 + spec.z);
                return mix(palA, palB, deckIdx);
            }

            vec2 computePlatterArtUv(vec2 uv, float angle) {
                vec2 p = (uv * 2.0 - 1.0) * vec2(1.45, 1.0);
                float c = cos(-angle); float s = sin(-angle);
                vec2 rp = vec2(c * p.x - s * p.y, s * p.x + c * p.y) / 0.34;
                vec2 artUv = clamp(rp * 0.5 + vec2(0.5), 0.0, 1.0);
                return vec2(artUv.x, 1.0 - artUv.y);
            }

            vec3 renderVinylPlatter(vec2 uv, float deckIdx, float angle, float hasArt, vec3 artRgb, vec4 spec) {
                vec2 p = (uv * 2.0 - 1.0) * vec2(1.45, 1.0);
                float r = length(p);
                float ang = atan(p.y, p.x);
                vec3 accent = mix(vec3(0.18, 0.85, 0.98), vec3(0.98, 0.78, 0.18), deckIdx);
                vec3 bg = vec3(0.025, 0.055, 0.075) + accent * (0.08 + spec.x * 0.22) * exp(-abs(r - 0.82) * 5.0);
                if (r > 0.90) return bg;
                float strobe = smoothstep(0.92, 0.98, sin(ang * 36.0 + angle * 4.0)) * smoothstep(0.82, 0.85, r) * (1.0 - smoothstep(0.88, 0.90, r));
                float groove = 0.5 + 0.5 * sin(r * 195.0 + spec.y * 2.0);
                float sheen = pow(max(0.0, cos(ang * 2.0 - angle * 0.6)), 6.0) * 0.22;
                vec3 vinyl = vec3(0.04, 0.05, 0.065) + vec3(0.03) * groove + accent * (sheen + strobe * 0.85);
                if (r < 0.34) {
                    float c = cos(-angle); float s = sin(-angle);
                    vec2 rp = vec2(c * p.x - s * p.y, s * p.x + c * p.y) / 0.34;
                    if (hasArt > 0.5) {
                        vinyl = artRgb;
                    } else {
                        vinyl = accent * (0.65 + 0.35 * sin(rp.y * 12.0)) * (1.0 - 0.35 * length(rp));
                    }
                    if (r < 0.045) vinyl = vec3(0.92, 0.96, 1.0);
                }
                float halo = exp(-abs(r - 0.90 - spec.x * 0.05) * 32.0) * (0.35 + spec.y * 0.95);
                return mix(bg, vinyl, smoothstep(0.90, 0.88, r)) + accent * halo;
            }

            vec3 sampleDeckA(vec2 uvLogical, vec2 splitOff, float t) {
                if (uDeckMode.x > 2.5) {
                    vec2 uvP = uvLogical + splitOff * 0.4;
                    vec3 artRgb = texture(uSoftTexA, computePlatterArtUv(uvP, uPlatterAngle.x)).rgb;
                    return renderVinylPlatter(uvP, 0.0, uPlatterAngle.x, uHasSoftArt.x, artRgb, uSpecEnv);
                }
                if (uDeckMode.x > 1.5) {
                    vec2 uvFit = (uvLogical - vec2(0.5)) * uAspectScale.xy + vec2(0.5);
                    if (uvFit.x < 0.0 || uvFit.x > 1.0 || uvFit.y < 0.0 || uvFit.y > 1.0) {
                        return vec3(0.02, 0.04, 0.055);
                    }
                    vec2 uvBase = vec2(uvFit.x, 1.0 - uvFit.y);
                    return vec3(
                        texture(uSoftTexA, clamp(uvBase + splitOff, 0.001, 0.999)).r,
                        texture(uSoftTexA, clamp(uvBase, 0.001, 0.999)).g,
                        texture(uSoftTexA, clamp(uvBase - splitOff, 0.001, 0.999)).b
                    );
                }
                if (uDeckMode.x < 0.5) {
                    vec3 cR = synthFallbackPattern(clamp(uvLogical + splitOff, 0.0, 1.0), 0.0, t, uSpecEnv);
                    vec3 cG = synthFallbackPattern(uvLogical, 0.0, t, uSpecEnv);
                    vec3 cB = synthFallbackPattern(clamp(uvLogical - splitOff, 0.0, 1.0), 0.0, t, uSpecEnv);
                    return vec3(cR.r, cG.g, cB.b);
                }
                vec2 uvFit = (uvLogical - vec2(0.5)) * uAspectScale.xy + vec2(0.5);
                if (uvFit.x < 0.0 || uvFit.x > 1.0 || uvFit.y < 0.0 || uvFit.y > 1.0) {
                    return vec3(0.02, 0.04, 0.055);
                }
                vec2 uvR = (uTexMatA * vec4(clamp(uvFit + splitOff, 0.001, 0.999), 0.0, 1.0)).xy;
                vec2 uvG = (uTexMatA * vec4(clamp(uvFit, 0.001, 0.999), 0.0, 1.0)).xy;
                vec2 uvB = (uTexMatA * vec4(clamp(uvFit - splitOff, 0.001, 0.999), 0.0, 1.0)).xy;
                return vec3(texture(uDeckA, uvR).r, texture(uDeckA, uvG).g, texture(uDeckA, uvB).b);
            }

            vec3 sampleDeckB(vec2 uvLogical, vec2 splitOff, float t) {
                if (uDeckMode.y > 2.5) {
                    vec2 uvP = uvLogical + splitOff * 0.4;
                    vec3 artRgb = texture(uSoftTexB, computePlatterArtUv(uvP, uPlatterAngle.y)).rgb;
                    return renderVinylPlatter(uvP, 1.0, uPlatterAngle.y, uHasSoftArt.y, artRgb, uSpecEnv);
                }
                if (uDeckMode.y > 1.5) {
                    vec2 uvFit = (uvLogical - vec2(0.5)) * uAspectScale.zw + vec2(0.5);
                    if (uvFit.x < 0.0 || uvFit.x > 1.0 || uvFit.y < 0.0 || uvFit.y > 1.0) {
                        return vec3(0.02, 0.04, 0.055);
                    }
                    vec2 uvBase = vec2(uvFit.x, 1.0 - uvFit.y);
                    return vec3(
                        texture(uSoftTexB, clamp(uvBase + splitOff, 0.001, 0.999)).r,
                        texture(uSoftTexB, clamp(uvBase, 0.001, 0.999)).g,
                        texture(uSoftTexB, clamp(uvBase - splitOff, 0.001, 0.999)).b
                    );
                }
                if (uDeckMode.y < 0.5) {
                    vec3 cR = synthFallbackPattern(clamp(uvLogical + splitOff, 0.0, 1.0), 1.0, t, uSpecEnv);
                    vec3 cG = synthFallbackPattern(uvLogical, 1.0, t, uSpecEnv);
                    vec3 cB = synthFallbackPattern(clamp(uvLogical - splitOff, 0.0, 1.0), 1.0, t, uSpecEnv);
                    return vec3(cR.r, cG.g, cB.b);
                }
                vec2 uvFit = (uvLogical - vec2(0.5)) * uAspectScale.zw + vec2(0.5);
                if (uvFit.x < 0.0 || uvFit.x > 1.0 || uvFit.y < 0.0 || uvFit.y > 1.0) {
                    return vec3(0.02, 0.04, 0.055);
                }
                vec2 uvR = (uTexMatB * vec4(clamp(uvFit + splitOff, 0.001, 0.999), 0.0, 1.0)).xy;
                vec2 uvG = (uTexMatB * vec4(clamp(uvFit, 0.001, 0.999), 0.0, 1.0)).xy;
                vec2 uvB = (uTexMatB * vec4(clamp(uvFit - splitOff, 0.001, 0.999), 0.0, 1.0)).xy;
                return vec3(texture(uDeckB, uvR).r, texture(uDeckB, uvG).g, texture(uDeckB, uvB).b);
            }

            void main() {
                float xfade = uMixParams.x;
                float lumaBase = uMixParams.y;
                float lumaSoft = uMixParams.z;
                int mode = int(uMixParams.w + 0.5);

                float rgbAmt = uFxAmounts.x;
                float strobeSens = uFxAmounts.y;
                float t = uFxAmounts.z;
                float rollOn = uFxAmounts.w;

                float bass = uSpecEnv.x;
                float mid = uSpecEnv.y;
                float high = uSpecEnv.z;
                float beatPulse = uSpecEnv.w;

                vec2 uvWork = vUvRaw;
                if (mode == 5) {
                    // 4-Way Club Kaleidoscope Mirror FX
                    uvWork = abs(uvWork * 2.0 - 1.0);
                } else if (mode == 6) {
                    // Glitch / VHS Horizontal Scanline Jitter FX
                    float band = floor(uvWork.y * 28.0 + t * 8.0);
                    float jitter = (fract(sin(band * 91.7 + floor(t * 12.0)) * 43758.5) - 0.5) * (0.018 + bass * 0.045);
                    uvWork.x = clamp(uvWork.x + jitter, 0.0, 1.0);
                }

                float splitMag = rgbAmt * (0.002 + bass * 0.024 + high * 0.010 + rollOn * 0.018);
                float angle = t * 1.7 + high * 3.14159;
                vec2 splitVec = vec2(cos(angle), sin(angle)) * splitMag;

                vec3 colA = sampleDeckA(uvWork, splitVec, t) * uCutMask.x;
                vec3 colB = sampleDeckB(uvWork, -splitVec, t) * uCutMask.y;

                const vec3 LUMA_W = vec3(0.2126, 0.7152, 0.0722);
                float lumB = dot(colB, LUMA_W);
                float dynThresh = clamp(lumaBase - mid * 0.24, 0.02, 0.96);

                vec3 mixed;
                if (mode == 1) {
                    float keyMask = smoothstep(dynThresh - lumaSoft, dynThresh + lumaSoft, lumB);
                    float effMask = clamp(keyMask * smoothstep(0.0, 0.65, xfade * 1.35), 0.0, 1.0);
                    mixed = mix(colA, colB, max(effMask, smoothstep(0.82, 1.0, xfade)));
                } else if (mode == 2) {
                    float invMask = 1.0 - smoothstep(dynThresh - lumaSoft, dynThresh + lumaSoft, lumB);
                    float effMask = clamp(invMask * smoothstep(0.0, 0.65, xfade * 1.35), 0.0, 1.0);
                    mixed = mix(colA, colB, max(effMask, smoothstep(0.82, 1.0, xfade)));
                } else if (mode == 3) {
                    float seam = clamp(xfade + (bass - 0.3) * 0.06, 0.0, 1.0);
                    float edge = smoothstep(seam - 0.012, seam + 0.012, vUvRaw.x);
                    float lineGlow = exp(-abs(vUvRaw.x - seam) * 140.0) * (0.4 + bass * 0.9);
                    mixed = mix(colB, colA, edge) + vec3(0.22, 0.85, 0.98) * lineGlow;
                } else if (mode == 4) {
                    float gA = cos(xfade * 1.5707963);
                    float gB = sin(xfade * 1.5707963);
                    mixed = clamp(colA * gA + colB * gB * (1.0 + mid * 0.25), 0.0, 1.0);
                } else {
                    mixed = mix(colA, colB, xfade);
                }

                if (mode == 6) {
                    float scan = 0.88 + 0.12 * sin(vUvRaw.y * 280.0);
                    mixed *= scan;
                }

                float strobeGate = step(0.5, fract(t * 14.0));
                float flash = clamp((beatPulse * strobeSens + rollOn * 0.35) * (0.55 + 0.45 * strobeGate), 0.0, 0.85);
                vec3 strobeTint = mix(vec3(1.0, 0.98, 0.92), vec3(0.55, 0.92, 1.0), high);
                mixed = mix(mixed, strobeTint, flash);

                fragColor = vec4(mixed, 1.0);
            }
        """
    }
}

/**
 * Interactive Single-Line 16-Bar Sample Loop Strip & 2x16 Dual-Deck Beat-Chop Pad Grid.
 *  - In Live Tap-Play mode: tapping ANY pad immediately jumps to & plays that sample bar/slice live!
 *  - In Pattern Edit mode: tap/drag pads to toggle active loop steps.
 *  - Supports Single-Line 16-Pad view (targeted to Left Deck A, Right Deck B, or Dual A+B)
 *    as well as classic 2x16 Dual-Deck matrix view.
 */
class VdjBeatChopGridView(
    context: Context,
    private val onPatternEdited: (String?) -> Unit,
) : View(context) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xFF061116.toInt() }
    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
    }

    private var dragTargetState: Boolean? = null
    private var lastTouchedRow = -1
    private var lastTouchedCol = -1

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val seq = EngineEarVdjController.beatChop
        val labelMargin = 22f * d
        val gridW = (width.toFloat() - labelMargin - 4f * d).coerceAtLeast(32f)
        val topPad = 14f * d
        val gridH = (height.toFloat() - topPad - 4f * d).coerceAtLeast(24f)
        val col = (((event.x - labelMargin) / gridW) * 16f).toInt()
        val row = if (seq.singleLineMode) {
            if (seq.activeSamplerDeck == 1) 1 else 0
        } else {
            (((event.y - topPad) / gridH) * 2f).toInt()
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                if (col in 0..15 && (seq.singleLineMode || row in 0..1)) {
                    if (seq.liveTapPlayMode) {
                        val targetMode = if (seq.singleLineMode) seq.activeSamplerDeck else row
                        val msg = EngineEarVdjController.triggerSamplerPadLive(targetMode, col)
                        lastTouchedRow = row
                        lastTouchedCol = col
                        invalidate()
                        onPatternEdited(msg)
                    } else {
                        val next = if (seq.singleLineMode && seq.activeSamplerDeck == 2) {
                            val n = seq.toggleStep(0, col)
                            seq.setStep(1, col, n)
                            n
                        } else {
                            seq.toggleStep(row.coerceIn(0, 1), col)
                        }
                        dragTargetState = next
                        lastTouchedRow = row
                        lastTouchedCol = col
                        invalidate()
                        onPatternEdited(null)
                    }
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (col in 0..15 && (seq.singleLineMode || row in 0..1) && (row != lastTouchedRow || col != lastTouchedCol)) {
                    if (seq.liveTapPlayMode) {
                        val targetMode = if (seq.singleLineMode) seq.activeSamplerDeck else row
                        val msg = EngineEarVdjController.triggerSamplerPadLive(targetMode, col)
                        lastTouchedRow = row
                        lastTouchedCol = col
                        invalidate()
                        onPatternEdited(msg)
                    } else {
                        val target = dragTargetState
                        if (target != null) {
                            if (seq.singleLineMode && seq.activeSamplerDeck == 2) {
                                seq.setStep(0, col, target)
                                seq.setStep(1, col, target)
                            } else {
                                seq.setStep(row.coerceIn(0, 1), col, target)
                            }
                            lastTouchedRow = row
                            lastTouchedCol = col
                            invalidate()
                            onPatternEdited(null)
                        }
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                dragTargetState = null
                lastTouchedRow = -1
                lastTouchedCol = -1
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 60f || h < 36f) return
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val seq = EngineEarVdjController.beatChop
        val nowMs = SystemClock.uptimeMillis()
        val flashActive = (nowMs - seq.lastTriggeredPadAtMs) in 0L..260L

        canvas.drawRoundRect(0f, 0f, w, h, 8f * d, 8f * d, bgPaint)

        val labelMargin = 22f * d
        val topPad = 14f * d
        val gridW = (w - labelMargin - 4f * d).coerceAtLeast(32f)
        val gridH = (h - topPad - 4f * d).coerceAtLeast(24f)
        val cellW = gridW / 16f
        val gap = 1.5f * d
        val playhead = if (seq.remixLoopActive || seq.loopActiveA || seq.loopActiveB) seq.currentStep else -1

        // Top Phrase / Beat markers
        labelPaint.textSize = 7.8f * d
        for (grp in 0 until 4) {
            val bx = labelMargin + (grp * 4 + 2) * cellW
            labelPaint.color = 0xFF94A3B8.toInt()
            val lbl = if (seq.loopBars >= 16) "BAR ${grp * 4 + 1}-${grp * 4 + 4}" else "B${grp + 1}"
            canvas.drawText(lbl, bx, 10.5f * d, labelPaint)
        }

        if (seq.singleLineMode) {
            val deckMode = seq.activeSamplerDeck
            val rowRef = if (deckMode == 1) 1 else 0
            labelPaint.textSize = 9.0f * d
            labelPaint.color = when (deckMode) {
                0 -> SenviaUiChrome.PRIMARY_CYAN
                1 -> SenviaUiChrome.ACCENT_GOLD
                else -> 0xFFE879F9.toInt()
            }
            val rowTag = when (deckMode) {
                0 -> "L-A"
                1 -> "R-B"
                else -> "A+B"
            }
            canvas.drawText(rowTag, labelMargin * 0.5f, topPad + gridH * 0.56f, labelPaint)

            val onCol = when (deckMode) {
                0 -> 0xFF0284C7.toInt()
                1 -> 0xFFCA8A04.toInt()
                else -> 0xFF9333EA.toInt()
            }
            val onPlayCol = when (deckMode) {
                0 -> 0xFF38BDF8.toInt()
                1 -> 0xFFFACC15.toInt()
                else -> 0xFFE879F9.toInt()
            }
            val offCol = when (deckMode) {
                0 -> 0xFF0C222C.toInt()
                1 -> 0xFF211C0E.toInt()
                else -> 0xFF1E1029.toInt()
            }

            for (col in 0 until 16) {
                val left = labelMargin + col * cellW + gap
                val top = topPad + gap
                val right = labelMargin + (col + 1) * cellW - gap
                val bottom = topPad + gridH - gap
                val active = if (deckMode == 2) (seq.isStepActive(0, col) || seq.isStepActive(1, col)) else seq.isStepActive(rowRef, col)
                val isHead = (col == playhead)
                val isTapped = flashActive && seq.lastTriggeredPadCol == col
                val isArmed = (seq.pendingLivePadCol == col && seq.pendingLivePadFireMs > nowMs)

                cellPaint.color = when {
                    isTapped -> 0xFFFFFFFF.toInt()
                    active && isHead -> onPlayCol
                    active -> onCol
                    else -> offCol
                }
                canvas.drawRoundRect(left, top, right, bottom, 4.2f * d, 4.2f * d, cellPaint)

                // Per-Pad Mini Waveform Slice Energy Preview bars along lower third of each pad
                val padW = (right - left).coerceAtLeast(4f)
                val padH = (bottom - top).coerceAtLeast(8f)
                val wfArr = if (deckMode == 1) EngineEarVdjController.waveformB else EngineEarVdjController.waveformA
                cellPaint.color = if (isTapped) 0x88041017.toInt() else 0x55FFFFFF
                for (bi in 0 until 3) {
                    val sampleIdx = (col * 4 + bi) and 63
                    val rawAmp = wfArr[sampleIdx]
                    val synthFallback = 0.22f + 0.55f * abs(sin((col * 1.35 + bi * 0.95))).toFloat()
                    val amp = max(rawAmp, if (active) synthFallback * 0.55f else 0.10f).coerceIn(0.10f, 0.95f)
                    val bw = (padW - 4f * d) / 3f
                    val bx0 = left + 2f * d + bi * bw
                    val bh = padH * 0.36f * amp
                    canvas.drawRect(bx0 + 0.6f * d, bottom - 2f * d - bh, bx0 + bw - 0.6f * d, bottom - 2f * d, cellPaint)
                }

                // Crisp pad number (1..16) inside upper-mid of each single-line pad
                labelPaint.textSize = (if (cellW > 20f * d) 9.0f else 7.4f) * d
                labelPaint.color = if (isTapped) 0xFF041017.toInt() else if (active) 0xFFF8FAFC.toInt() else 0xFF64748B.toInt()
                canvas.drawText("${col + 1}", (left + right) * 0.5f, top + padH * 0.44f, labelPaint)

                if (isArmed) {
                    strokePaint.strokeWidth = 2.1f * d
                    strokePaint.color = 0xFFFACC15.toInt()
                    canvas.drawRoundRect(left, top, right, bottom, 4.2f * d, 4.2f * d, strokePaint)
                } else if (isHead || isTapped) {
                    strokePaint.strokeWidth = 1.8f * d
                    strokePaint.color = 0xFFFFFFFF.toInt()
                    canvas.drawRoundRect(left, top, right, bottom, 4.2f * d, 4.2f * d, strokePaint)
                } else if (active) {
                    strokePaint.strokeWidth = 0.9f * d
                    strokePaint.color = 0x77FFFFFF
                    canvas.drawRoundRect(left, top, right, bottom, 4.2f * d, 4.2f * d, strokePaint)
                }
            }
        } else {
            val cellH = gridH / 2f
            labelPaint.textSize = 9.4f * d
            labelPaint.color = SenviaUiChrome.PRIMARY_CYAN
            canvas.drawText("A", labelMargin * 0.5f, topPad + cellH * 0.65f, labelPaint)
            labelPaint.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawText("B", labelMargin * 0.5f, topPad + cellH * 1.65f, labelPaint)

            for (row in 0..1) {
                val onCol = if (row == 0) 0xFF0EA5E9.toInt() else 0xFFEAB308.toInt()
                val onPlayCol = if (row == 0) 0xFF7DD3FC.toInt() else 0xFFFEF08A.toInt()
                val offCol = if (row == 0) 0xFF0E222A.toInt() else 0xFF1F1C10.toInt()
                val offBeatCol = if (row == 0) 0xFF132D37.toInt() else 0xFF282313.toInt()

                for (col in 0 until 16) {
                    val left = labelMargin + col * cellW + gap
                    val top = topPad + row * cellH + gap
                    val right = labelMargin + (col + 1) * cellW - gap
                    val bottom = topPad + (row + 1) * cellH - gap
                    val active = seq.isStepActive(row, col)
                    val isHead = (col == playhead)
                    val isTapped = flashActive && seq.lastTriggeredPadDeck == row && seq.lastTriggeredPadCol == col

                    cellPaint.color = when {
                        isTapped -> 0xFFFFFFFF.toInt()
                        active && isHead -> onPlayCol
                        active -> onCol
                        (col % 4) == 0 -> offBeatCol
                        else -> offCol
                    }
                    canvas.drawRoundRect(left, top, right, bottom, 3.2f * d, 3.2f * d, cellPaint)

                    if (isHead || isTapped) {
                        strokePaint.strokeWidth = 1.6f * d
                        strokePaint.color = 0xFFFFFFFF.toInt()
                        canvas.drawRoundRect(left, top, right, bottom, 3.2f * d, 3.2f * d, strokePaint)
                    } else if (active) {
                        strokePaint.strokeWidth = 0.8f * d
                        strokePaint.color = 0x88FFFFFF.toInt()
                        canvas.drawRoundRect(left, top, right, bottom, 3.2f * d, 3.2f * d, strokePaint)
                    }
                }
            }
        }

        // Crisp vertical 4-bar / beat dividers (cols 4, 8, 12)
        strokePaint.strokeWidth = 1.2f * d
        strokePaint.color = 0x66475569
        for (beat in 1..3) {
            val x = labelMargin + beat * 4 * cellW
            canvas.drawLine(x, topPad, x, topPad + gridH, strokePaint)
        }
    }
}

class EngineEarVdjStudioView(
    context: Context,
    private val onActivated: () -> Unit = {},
) : LinearLayout(context) {

    private lateinit var renderer: VdjGles3VideoMixerRenderer
    private lateinit var glStageView: GLSurfaceView
    private lateinit var beatgridOverlay: VdjBeatgridOverlayView
    private lateinit var dualDeckLoopBeatgridView: VdjDualDeckLoopBeatgridView
    private lateinit var tempoLinkBtn: Button
    private lateinit var beatChopGridView: VdjBeatChopGridView
    private lateinit var stageFrame: FrameLayout
    private var ytWebView: WebView? = null

    private lateinit var sourceModeBtn: Button
    private lateinit var scaleModeBtn: Button
    private lateinit var blendModeBtn: Button
    private lateinit var beatgridToggleBtn: Button
    private lateinit var tapBpmBtn: Button
    private lateinit var stutterRollBtn: Button
    private lateinit var recMixBtn: Button
    private lateinit var ytQueueBtn: Button
    private lateinit var chopCapABtn: Button
    private lateinit var chopLoopABtn: Button
    private lateinit var chopCapBBtn: Button
    private lateinit var chopLoopBBtn: Button
    private lateinit var chopDeckTargetBtn: Button
    private lateinit var chopPadModeBtn: Button
    private lateinit var chopQSnapBtn: Button
    private lateinit var chopLayoutBtn: Button
    private lateinit var chopBarsBtn: Button
    private lateinit var chopPresetBtn: Button
    private lateinit var statusTv: TextView
    private lateinit var deckALabelTv: TextView
    private lateinit var deckBLabelTv: TextView
    private lateinit var deckAPlayBtn: Button
    private lateinit var deckBPlayBtn: Button
    private lateinit var deckABpmTv: TextView
    private lateinit var deckBBpmTv: TextView
    private lateinit var deckACutBtn: Button
    private lateinit var deckBCutBtn: Button
    private var chopPresetIdx: Int = 0

    private val spectrumTap: (IntArray, EngineEarMidiEngine.AudioBusDiagnosticsSnapshot) -> Unit = { bands16, _ ->
        EngineEarVdjController.ingest16BandSpectrum(bands16)
    }

    init {
        orientation = VERTICAL
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(context)

        // Row 1: Source Mode, Video Aspect Scale Mode, FX Blend Mode, Beatgrid Overlay
        val topRow = LinearLayout(context).apply {
            this.orientation = HORIZONTAL
            this.gravity = Gravity.CENTER_VERTICAL
            this.setPadding(0, 0, 0, (4 * d).roundToInt())
        }
        sourceModeBtn = vdjBtn(EngineEarVdjController.stageSourceMode.label, tf, primary = true) {
            EngineEarVdjController.stageSourceMode = EngineEarVdjController.stageSourceMode.next()
            syncStageSourceVisibility()
        }.apply {
            this.layoutParams = LayoutParams(0, (36 * d).roundToInt(), 1.15f).apply { this.rightMargin = (4 * d).roundToInt() }
        }
        scaleModeBtn = vdjBtn(EngineEarVdjController.videoScaleMode.label, tf) {
            EngineEarVdjController.videoScaleMode = EngineEarVdjController.videoScaleMode.next()
            updateHeaderLabels()
            Toast.makeText(context, "Video Scaling: ${EngineEarVdjController.videoScaleMode.label}", Toast.LENGTH_SHORT).show()
        }.apply {
            this.layoutParams = LayoutParams(0, (36 * d).roundToInt(), 0.95f).apply { this.rightMargin = (4 * d).roundToInt() }
        }
        blendModeBtn = vdjBtn("FX: ${EngineEarVdjController.blendMode.label}", tf) {
            EngineEarVdjController.blendMode = EngineEarVdjController.blendMode.next()
            updateHeaderLabels()
            pushYouTubeMixState()
        }.apply {
            this.layoutParams = LayoutParams(0, (36 * d).roundToInt(), 1.05f)
        }
        topRow.addView(sourceModeBtn)
        topRow.addView(scaleModeBtn)
        topRow.addView(blendModeBtn)
        addView(topRow)

        // Row 2: Beatgrid Toggle, Tap BPM, 1/4-Beat Stutter Roll FX, YouTube Cue Playlists
        val topRow2 = LinearLayout(context).apply {
            this.orientation = HORIZONTAL
            this.gravity = Gravity.CENTER_VERTICAL
            this.setPadding(0, 0, 0, (6 * d).roundToInt())
        }
        beatgridToggleBtn = vdjBtn("⊞ Grid: ON", tf) {
            EngineEarVdjController.beatgridVisible = !EngineEarVdjController.beatgridVisible
            updateHeaderLabels()
            beatgridOverlay.invalidate()
        }.apply {
            this.layoutParams = LayoutParams(0, (34 * d).roundToInt(), 0.9f).apply { this.rightMargin = (4 * d).roundToInt() }
        }
        tapBpmBtn = vdjBtn("TAP ${EngineEarVdjController.channelA.baseBpm.roundToInt()}", tf) {
            val bpm = EngineEarVdjController.registerTapTempo()
            updateHeaderLabels()
            Toast.makeText(context, "Master & MIDI Beatgrid locked to $bpm BPM", Toast.LENGTH_SHORT).show()
        }.apply {
            this.layoutParams = LayoutParams(0, (34 * d).roundToInt(), 0.85f).apply { this.rightMargin = (4 * d).roundToInt() }
        }
        stutterRollBtn = vdjBtn("🔁 Roll", tf) {
            EngineEarVdjController.stutterRollActive = !EngineEarVdjController.stutterRollActive
            updateHeaderLabels()
        }.apply {
            this.layoutParams = LayoutParams(0, (34 * d).roundToInt(), 0.82f).apply { this.rightMargin = (3 * d).roundToInt() }
        }
        recMixBtn = vdjBtn("● Rec Mix", tf) {
            if (!EngineEarVdjController.mixRecordingActive) {
                val outFile = EngineEarBridge.startWavRecording(context)
                if (outFile != null) {
                    EngineEarVdjController.mixRecordingActive = true
                    EngineEarActiveBus.setRecorderState(true, "VDJ MIX WAV")
                    statusTv.text = "● Recording VDJ Master Mix -> ${outFile.name}"
                } else {
                    Toast.makeText(context, "Grant microphone/audio recording permission to capture VDJ mix WAV", Toast.LENGTH_SHORT).show()
                }
            } else {
                val saved = EngineEarBridge.stopWavRecording()
                EngineEarVdjController.mixRecordingActive = false
                EngineEarActiveBus.setRecorderState(false, "SAVED")
                statusTv.text = "■ Saved VDJ Master Mix: ${saved?.name ?: "mix.wav"}"
            }
            updateHeaderLabels()
        }.apply {
            this.layoutParams = LayoutParams(0, (34 * d).roundToInt(), 0.86f).apply { this.rightMargin = (3 * d).roundToInt() }
        }
        ytQueueBtn = vdjBtn("📋 YT (${EngineEarVdjController.youtubeCueQueue.size})", tf, primary = true) {
            showYouTubeCuePlaylistDialog()
        }.apply {
            this.layoutParams = LayoutParams(0, (34 * d).roundToInt(), 0.92f)
        }
        topRow2.addView(beatgridToggleBtn)
        topRow2.addView(tapBpmBtn)
        topRow2.addView(stutterRollBtn)
        topRow2.addView(recMixBtn)
        topRow2.addView(ytQueueBtn)
        addView(topRow2)

        // Unified Master Output Stage (16:9 / 228dp container housing GLES3, YouTube Unified Stage, & Beatgrid HUD)
        stageFrame = FrameLayout(context).apply {
            this.background = SenviaUiChrome.roundedPanel(0xFF050E12.toInt(), SenviaUiChrome.PRIMARY_CYAN, 12f * d, 2)
            val pad = (3 * d).roundToInt()
            this.setPadding(pad, pad, pad, pad)
            this.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (228 * d).roundToInt()).apply {
                this.bottomMargin = (6 * d).roundToInt()
            }
        }

        renderer = VdjGles3VideoMixerRenderer { sA, sB ->
            post {
                EngineEarVdjController.attachVideoSurfaces(sA, sB)
            }
        }
        glStageView = GLSurfaceView(context).apply {
            this.setEGLContextClientVersion(3)
            this.preserveEGLContextOnPause = true
            this.setRenderer(renderer)
            this.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        stageFrame.addView(glStageView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val web = acquirePersistentYouTubeWebView()
        ytWebView = web
        (web.parent as? ViewGroup)?.removeView(web)
        stageFrame.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        beatgridOverlay = VdjBeatgridOverlayView(context) {
            EngineEarVdjController.currentDeckPositionsMs()
        }
        stageFrame.addView(beatgridOverlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(stageFrame)

        // Unified Master Output Level & Crossfader Row
        addView(
            macroSliderRow("MASTER", (EngineEarVdjController.masterOutputGain01 * 100f).roundToInt(), tf) { p ->
                EngineEarVdjController.masterOutputGain01 = (p / 100f).coerceIn(0f, 1f)
                applyDeckAudioGains()
                pushYouTubeMixState()
            },
        )

        val xfRow = LinearLayout(context).apply {
            this.orientation = HORIZONTAL
            this.gravity = Gravity.CENTER_VERTICAL
            this.setPadding((4 * d).roundToInt(), (2 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt())
        }
        xfRow.addView(
            TextView(context).apply {
                this.text = "A"
                this.typeface = tf
                this.textSize = 11f
                this.setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            },
        )
        val xfBar = SeekBar(context).apply {
            this.max = 100
            this.progress = (EngineEarVdjController.crossfader01 * 100f).roundToInt()
            this.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                this.leftMargin = (6 * d).roundToInt()
                this.rightMargin = (6 * d).roundToInt()
            }
            this.setOnSeekBarChangeListener(
                object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        EngineEarVdjController.crossfader01 = (p / 100f).coerceIn(0f, 1f)
                        applyDeckAudioGains()
                        pushYouTubeMixState()
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                },
            )
        }
        xfRow.addView(xfBar)
        xfRow.addView(
            TextView(context).apply {
                this.text = "B"
                this.typeface = tf
                this.textSize = 11f
                this.setTextColor(SenviaUiChrome.ACCENT_GOLD)
            },
        )
        addView(xfRow)

        // VDJ FX Sliders: Luma Key, RGB Split, Beat Strobe
        val fxRow = LinearLayout(context).apply {
            this.orientation = HORIZONTAL
            this.setPadding(0, (2 * d).roundToInt(), 0, (6 * d).roundToInt())
        }
        fxRow.addView(
            macroSliderRow("Luma", (EngineEarVdjController.lumaKeyBase * 100f).roundToInt(), tf) { p ->
                EngineEarVdjController.lumaKeyBase = (p / 100f).coerceIn(0.02f, 0.98f)
            }.apply { this.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) },
        )
        fxRow.addView(
            macroSliderRow("RGB", (EngineEarVdjController.rgbSplitAmount * 100f).roundToInt(), tf) { p ->
                EngineEarVdjController.rgbSplitAmount = (p / 100f).coerceIn(0f, 1f)
            }.apply { this.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) },
        )
        fxRow.addView(
            macroSliderRow("Strobe", (EngineEarVdjController.strobeSensitivity * 100f).roundToInt(), tf) { p ->
                EngineEarVdjController.strobeSensitivity = (p / 100f).coerceIn(0f, 1f)
            }.apply { this.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) },
        )
        addView(fxRow)

        // Side-by-Side Deck A & Deck B Channels (Transport, Hot Cues, BPM Beat-Match SYNC, Per-Channel 3-Band EQ, Filter & CUT!)
        val decksRow = LinearLayout(context).apply {
            this.orientation = HORIZONTAL
            this.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                this.bottomMargin = (5 * d).roundToInt()
            }
        }
        decksRow.addView(
            buildDeckControlColumn(isDeckA = true, tf = tf, d = d).apply {
                this.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { this.rightMargin = (4 * d).roundToInt() }
            },
        )
        decksRow.addView(
            buildDeckControlColumn(isDeckA = false, tf = tf, d = d).apply {
                this.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        addView(decksRow)

        // Directly BELOW Deck A & Deck B: Dual-Deck Loop Beat Grid + Split L/R Sampler & 16-Bar Loop Pads!
        val chopPanel = LinearLayout(context).apply {
            this.orientation = VERTICAL
            this.background = SenviaUiChrome.roundedPanel(0xFF08141A.toInt(), 0xFFE879F9.toInt(), 10f * d, 1)
            val p = (6 * d).roundToInt()
            this.setPadding(p, p, p, p)
            this.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                this.bottomMargin = (6 * d).roundToInt()
            }
        }
        val bgHdrRow = LinearLayout(context).apply {
            this.orientation = HORIZONTAL
            this.gravity = Gravity.CENTER_VERTICAL
            this.setPadding(0, 0, 0, (4 * d).roundToInt())
        }
        bgHdrRow.addView(
            TextView(context).apply {
                this.typeface = tf
                this.textSize = 9.0f
                this.setTextColor(0xFFF5D0FE.toInt())
                this.text = "⊞ DECK A / B BEAT GRID & ACTIVE LOOPS"
                this.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        tempoLinkBtn = vdjBtn(
            if (SenviaMasterBeatClock.vdjToMidiTempoLink) "🔗 MIDI/AV Link" else "⛓ Unlinked",
            tf,
            primary = SenviaMasterBeatClock.vdjToMidiTempoLink,
        ) {
            SenviaMasterBeatClock.vdjToMidiTempoLink = !SenviaMasterBeatClock.vdjToMidiTempoLink
            if (SenviaMasterBeatClock.vdjToMidiTempoLink) {
                val bpm = SenviaMasterBeatClock.syncMidiAndAvToBpm(EngineEarVdjController.channelA.effectiveBpm)
                statusTv.text = "🔗 Linked MIDI & AV Generative Synth to Deck A ($bpm BPM)"
            } else {
                statusTv.text = "⛓ VDJ tempo unlinked from MIDI/AV clock"
            }
            updateHeaderLabels()
        }.apply {
            this.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (26 * d).roundToInt())
        }
        bgHdrRow.addView(tempoLinkBtn)
        chopPanel.addView(bgHdrRow)

        dualDeckLoopBeatgridView = VdjDualDeckLoopBeatgridView(context) { isDeckA, targetMs ->
            EngineEarVdjController.seekDeckExactMs(isDeckA, targetMs)
            if (isDeckA) {
                EngineEarVdjController.beatChop.loopStartMsA = targetMs
                EngineEarVdjController.beatChop.bufferedA = true
            } else {
                EngineEarVdjController.beatChop.loopStartMsB = targetMs
                EngineEarVdjController.beatChop.bufferedB = true
            }
            statusTv.text = String.format(
                Locale.US,
                "Deck %s Loop & Playhead -> %.1fs",
                if (isDeckA) "A" else "B",
                targetMs / 1000.0,
            )
            updateHeaderLabels()
        }.apply {
            this.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (84 * d).roundToInt()).apply {
                this.bottomMargin = (5 * d).roundToInt()
            }
        }
        chopPanel.addView(dualDeckLoopBeatgridView)
        // Row 1: Split Left Deck A Sampler Controls | Right Deck B Sampler Controls
        val splitDeckRow = LinearLayout(context).apply {
            this.orientation = HORIZONTAL
            this.gravity = Gravity.CENTER_VERTICAL
            this.setPadding(0, 0, 0, (4 * d).roundToInt())
        }
        chopCapABtn = vdjBtn("📥 Cap A", tf) {
            statusTv.text = EngineEarVdjController.captureSingleDeckLoopBuffer(isDeckA = true)
            updateHeaderLabels()
        }.apply {
            this.layoutParams = LayoutParams(0, (30 * d).roundToInt(), 1.0f).apply { this.rightMargin = (3 * d).roundToInt() }
        }
        chopLoopABtn = vdjBtn("▶ Loop A", tf, primary = true) {
            onActivated()
            val on = EngineEarVdjController.toggleDeckSamplerLoop(isDeckA = true)
            statusTv.text = if (on) "▶ Left Deck A ${EngineEarVdjController.beatChop.loopBars}-Bar Sample Loop ACTIVE" else "Left Deck A sample loop paused"
            updateHeaderLabels()
        }.apply {
            this.layoutParams = LayoutParams(0, (30 * d).roundToInt(), 1.05f).apply { this.rightMargin = (7 * d).roundToInt() }
        }
        chopCapBBtn = vdjBtn("📥 Cap B", tf) {
            statusTv.text = EngineEarVdjController.captureSingleDeckLoopBuffer(isDeckA = false)
            updateHeaderLabels()
        }.apply {
            this.layoutParams = LayoutParams(0, (30 * d).roundToInt(), 1.0f).apply { this.rightMargin = (3 * d).roundToInt() }
        }
        chopLoopBBtn = vdjBtn("▶ Loop B", tf) {
            onActivated()
            val on = EngineEarVdjController.toggleDeckSamplerLoop(isDeckA = false)
            statusTv.text = if (on) "▶ Right Deck B ${EngineEarVdjController.beatChop.loopBars}-Bar Sample Loop ACTIVE" else "Right Deck B sample loop paused"
            updateHeaderLabels()
        }.apply {
            this.layoutParams = LayoutParams(0, (30 * d).roundToInt(), 1.05f)
        }
        splitDeckRow.addView(chopCapABtn)
        splitDeckRow.addView(chopLoopABtn)
        splitDeckRow.addView(chopCapBBtn)
        splitDeckRow.addView(chopLoopBBtn)
        chopPanel.addView(splitDeckRow)

        // Row 2: Pad Deck Target, Live Tap-Play vs Edit, 16-Bar Span, Single-Line vs 2x16, Preset
        val chopBtnRow = LinearLayout(context).apply {
            this.orientation = HORIZONTAL
            this.gravity = Gravity.CENTER_VERTICAL
            this.setPadding(0, 0, 0, (5 * d).roundToInt())
        }
        chopDeckTargetBtn = vdjBtn(EngineEarVdjController.beatChop.activeSamplerDeckLabel(), tf) {
            EngineEarVdjController.beatChop.cycleActiveSamplerDeck()
            beatChopGridView.invalidate()
            updateHeaderLabels()
        }.apply {
            this.layoutParams = LayoutParams(0, (28 * d).roundToInt(), 1.0f).apply { this.rightMargin = (3 * d).roundToInt() }
        }
        chopPadModeBtn = vdjBtn("🎹 Tap", tf, primary = true) {
            EngineEarVdjController.beatChop.liveTapPlayMode = !EngineEarVdjController.beatChop.liveTapPlayMode
            statusTv.text = if (EngineEarVdjController.beatChop.liveTapPlayMode) {
                "🎹 Live Tap-Play ON: tap any pad 1..16 to play that sample bar/slice!"
            } else {
                "⊞ Pattern Edit ON: tap or drag pads to customize active loop steps"
            }
            updateHeaderLabels()
        }.apply {
            this.layoutParams = LayoutParams(0, (28 * d).roundToInt(), 1.05f).apply { this.rightMargin = (3 * d).roundToInt() }
        }
        chopQSnapBtn = vdjBtn("⏱ Q-Snap", tf) {
            EngineEarVdjController.beatChop.quantizeLiveTap = !EngineEarVdjController.beatChop.quantizeLiveTap
            statusTv.text = if (EngineEarVdjController.beatChop.quantizeLiveTap) {
                "⏱ Quantized Live Tap ON — pads snap cleanly to the next beat!"
            } else {
                "⚡ Instant Live Tap ON — pads trigger with zero latency!"
            }
            updateHeaderLabels()
        }.apply {
            this.layoutParams = LayoutParams(0, (28 * d).roundToInt(), 0.92f).apply { this.rightMargin = (3 * d).roundToInt() }
        }
        chopBarsBtn = vdjBtn("${EngineEarVdjController.beatChop.loopBars} Bar", tf) {
            val bars = EngineEarVdjController.beatChop.cycleLoopBars()
            beatChopGridView.invalidate()
            dualDeckLoopBeatgridView.invalidate()
            statusTv.text = "Sampler loop span: $bars-Bar (${if (bars >= 16) "1 full bar per pad" else "16 quantized slices"})"
            updateHeaderLabels()
        }.apply {
            this.layoutParams = LayoutParams(0, (28 * d).roundToInt(), 0.72f).apply { this.rightMargin = (3 * d).roundToInt() }
        }
        chopLayoutBtn = vdjBtn("1×16", tf) {
            EngineEarVdjController.beatChop.singleLineMode = !EngineEarVdjController.beatChop.singleLineMode
            beatChopGridView.invalidate()
            updateHeaderLabels()
        }.apply {
            this.layoutParams = LayoutParams(0, (28 * d).roundToInt(), 0.72f).apply { this.rightMargin = (3 * d).roundToInt() }
        }
        chopPresetBtn = vdjBtn("⊞ ${EngineEarVdjController.beatChop.activePresetName}", tf) {
            chopPresetIdx = (chopPresetIdx + 1) % 6
            val name = EngineEarVdjController.beatChop.applyPreset(chopPresetIdx)
            beatChopGridView.invalidate()
            EngineEarVdjController.publishBusState()
            updateHeaderLabels()
            statusTv.text = "Loaded Sampler Pattern: $name"
        }.apply {
            this.layoutParams = LayoutParams(0, (28 * d).roundToInt(), 1.0f)
        }
        chopBtnRow.addView(chopDeckTargetBtn)
        chopBtnRow.addView(chopPadModeBtn)
        chopBtnRow.addView(chopQSnapBtn)
        chopBtnRow.addView(chopBarsBtn)
        chopBtnRow.addView(chopLayoutBtn)
        chopBtnRow.addView(chopPresetBtn)
        chopPanel.addView(chopBtnRow)

        beatChopGridView = VdjBeatChopGridView(context) { liveMsg ->
            if (liveMsg != null) {
                onActivated()
                statusTv.text = liveMsg
            }
            updateHeaderLabels()
        }.apply {
            this.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (66 * d).roundToInt())
        }
        chopPanel.addView(beatChopGridView)
        addView(chopPanel)

        statusTv = TextView(context).apply {
            this.typeface = tf
            this.textSize = 9.4f
            this.setTextColor(0xFF9EEAF9.toInt())
            this.setPadding((4 * d).roundToInt(), (5 * d).roundToInt(), (4 * d).roundToInt(), (2 * d).roundToInt())
            this.text = "Unified VDJ Master Ready • Aspect-Fit Video + Beatgrid + Per-Ch EQ/CUT + YouTube Playlists"
        }
        addView(statusTv)

        syncStageSourceVisibility()
        updateHeaderLabels()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        EngineEarMidiEngine.registerSynthSpectrumListener(spectrumTap)
        runCatching { glStageView.onResume() }
        // Re-attach persistent YouTube WebView if it was detached by another view instance
        val web = acquirePersistentYouTubeWebView()
        ytWebView = web
        if (web.parent !== stageFrame) {
            (web.parent as? ViewGroup)?.removeView(web)
            val idx = stageFrame.indexOfChild(beatgridOverlay).coerceAtLeast(1)
            stageFrame.addView(web, idx, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        EngineEarVdjController.onUiTickListener = {
            if (::beatgridOverlay.isInitialized) beatgridOverlay.invalidate()
            if (::dualDeckLoopBeatgridView.isInitialized) dualDeckLoopBeatgridView.invalidate()
            if (::beatChopGridView.isInitialized) beatChopGridView.invalidate()
        }
        EngineEarVdjController.onUiStateChangedListener = {
            post { updateHeaderLabels() }
        }
        EngineEarVdjController.ensurePersistentClockRunning()
        syncStageSourceVisibility()
        updateHeaderLabels()
    }

    override fun onDetachedFromWindow() {
        EngineEarVdjController.onUiTickListener = null
        EngineEarVdjController.onUiStateChangedListener = null
        EngineEarMidiEngine.unregisterSynthSpectrumListener(spectrumTap)
        runCatching { glStageView.onPause() }
        // IMPORTANT: Detach surfaces ONLY — NEVER stop or release active persistent VDJ players!
        EngineEarVdjController.detachVideoSurfaces(renderer.surfaceA, renderer.surfaceB)
        renderer.releaseSurfaces()
        super.onDetachedFromWindow()
    }

    private fun buildDeckControlColumn(isDeckA: Boolean, tf: Typeface, d: Float): LinearLayout {
        val accent = if (isDeckA) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.ACCENT_GOLD
        val ch = if (isDeckA) EngineEarVdjController.channelA else EngineEarVdjController.channelB
        val col = LinearLayout(context).apply {
            this.orientation = VERTICAL
            this.background = SenviaUiChrome.roundedPanel(0xFF0A171C.toInt(), accent, 10f * d, 1)
            val p = (6 * d).roundToInt()
            this.setPadding(p, p, p, p)
        }

        // Deck Header + Channel CUT (Cutoff Switch)
        val hdrRow = LinearLayout(context).apply {
            this.orientation = HORIZONTAL
            this.gravity = Gravity.CENTER_VERTICAL
            this.setPadding(0, 0, 0, (4 * d).roundToInt())
        }
        val lbl = TextView(context).apply {
            this.typeface = tf
            this.textSize = 10f
            this.setTextColor(accent)
            this.text = if (isDeckA) "DECK A • Ready" else "DECK B • Ready"
            this.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        if (isDeckA) deckALabelTv = lbl else deckBLabelTv = lbl

        val cutBtn = vdjBtn("CUT", tf) {
            ch.cutoffSwitchActive = !ch.cutoffSwitchActive
            applyDeckAudioGains()
            pushYouTubeMixState()
            updateHeaderLabels()
        }.apply {
            this.layoutParams = LayoutParams((48 * d).roundToInt(), (28 * d).roundToInt())
        }
        if (isDeckA) deckACutBtn = cutBtn else deckBCutBtn = cutBtn
        hdrRow.addView(lbl)
        hdrRow.addView(cutBtn)
        col.addView(hdrRow)

        // Load + Play/Pause + YT Prev/Next Playlist buttons
        val ctlRow = LinearLayout(context).apply {
            this.orientation = HORIZONTAL
            this.setPadding(0, 0, 0, (4 * d).roundToInt())
        }
        val loadBtn = vdjBtn("📂 Load", tf) { showDeckSourceDialog(isDeckA) }.apply {
            this.layoutParams = LayoutParams(0, (32 * d).roundToInt(), 1f).apply { this.rightMargin = (3 * d).roundToInt() }
        }
        val playBtn = vdjBtn("▶ Play", tf, primary = true) { toggleDeckPlayback(isDeckA) }.apply {
            this.layoutParams = LayoutParams(0, (32 * d).roundToInt(), 1f).apply { this.rightMargin = (3 * d).roundToInt() }
        }
        if (isDeckA) deckAPlayBtn = playBtn else deckBPlayBtn = playBtn
        val nextTrackBtn = vdjBtn("⏭", tf) {
            if (EngineEarVdjController.stageSourceMode == EngineEarVdjController.StageSourceMode.YOUTUBE_DUAL_WEB) {
                ytWebView?.evaluateJavascript("vdjPlaylistNext('${if (isDeckA) "A" else "B"}');", null)
            } else {
                EngineEarVdjController.seekDeckExactMs(isDeckA, 0L)
            }
        }.apply {
            this.layoutParams = LayoutParams((34 * d).roundToInt(), (32 * d).roundToInt())
        }
        ctlRow.addView(loadBtn)
        ctlRow.addView(playBtn)
        ctlRow.addView(nextTrackBtn)
        col.addView(ctlRow)

        // Beat-Matching Row: BPM readout, -/+ BPM, 1-tap SYNC & Phase Nudge
        val bpmTv = TextView(context).apply {
            this.typeface = tf
            this.textSize = 9.0f
            this.setTextColor(0xFFD8F3F8.toInt())
            this.text = String.format(Locale.US, "%.1f BPM (%.2f×)", ch.effectiveBpm, ch.playbackRate)
        }
        if (isDeckA) deckABpmTv = bpmTv else deckBBpmTv = bpmTv
        col.addView(bpmTv)

        val syncRow = LinearLayout(context).apply {
            this.orientation = HORIZONTAL
            this.setPadding(0, (2 * d).roundToInt(), 0, (4 * d).roundToInt())
        }
        syncRow.addView(
            vdjBtn("◀", tf) {
                nudgeDeckPhase(isDeckA, -28L)
            }.apply { this.layoutParams = LayoutParams(0, (28 * d).roundToInt(), 0.7f).apply { this.rightMargin = (2 * d).roundToInt() } },
        )
        syncRow.addView(
            vdjBtn("🔗 SYNC", tf, primary = true) {
                syncDeckBpmToOther(isDeckA)
            }.apply { this.layoutParams = LayoutParams(0, (28 * d).roundToInt(), 1.35f).apply { this.rightMargin = (2 * d).roundToInt() } },
        )
        syncRow.addView(
            vdjBtn("▶", tf) {
                nudgeDeckPhase(isDeckA, +28L)
            }.apply { this.layoutParams = LayoutParams(0, (28 * d).roundToInt(), 0.7f).apply { this.rightMargin = (2 * d).roundToInt() } },
        )
        syncRow.addView(
            vdjBtn("1×", tf) {
                applyDeckPlaybackRate(isDeckA, 1.0f)
                ch.phaseOffsetMs = 0L
                updateHeaderLabels()
            }.apply { this.layoutParams = LayoutParams(0, (28 * d).roundToInt(), 0.7f) },
        )
        col.addView(syncRow)

        // 4 Hot Cue Buttons
        val cueRow = LinearLayout(context).apply {
            this.orientation = HORIZONTAL
            this.setPadding(0, 0, 0, (4 * d).roundToInt())
        }
        for (slot in 0 until 4) {
            val cb = vdjBtn("C${slot + 1}", tf) { triggerOrStoreHotCue(isDeckA, slot) }.apply {
                this.layoutParams = LayoutParams(0, (28 * d).roundToInt(), 1f).apply {
                    if (slot < 3) this.rightMargin = (2 * d).roundToInt()
                }
            }
            cueRow.addView(cb)
        }
        col.addView(cueRow)

        // Channel Gain & Filter Sweep (LPF <-> OPEN <-> HPF)
        col.addView(
            macroSliderRow("Gain", (ch.gainFader01 * 100f).roundToInt(), tf) { p ->
                ch.gainFader01 = (p / 100f).coerceIn(0f, 1f)
                applyDeckAudioGains()
                pushYouTubeMixState()
            },
        )
        col.addView(
            macroSliderRow("Filter", (ch.filterSweep01 * 100f).roundToInt(), tf) { p ->
                ch.filterSweep01 = (p / 100f).coerceIn(0f, 1f)
                applyChannelEqualizer(isDeckA)
                applyDeckAudioGains()
                pushYouTubeMixState()
            },
        )

        // Per-Channel 3-Band EQ Sliders (LOW / MID / HIGH)
        col.addView(
            macroSliderRow("EQ LO", (ch.eqLow01 * 100f).roundToInt(), tf) { p ->
                ch.eqLow01 = (p / 100f).coerceIn(0f, 1f)
                applyChannelEqualizer(isDeckA)
                applyDeckAudioGains()
                pushYouTubeMixState()
            },
        )
        col.addView(
            macroSliderRow("EQ MID", (ch.eqMid01 * 100f).roundToInt(), tf) { p ->
                ch.eqMid01 = (p / 100f).coerceIn(0f, 1f)
                applyChannelEqualizer(isDeckA)
                applyDeckAudioGains()
                pushYouTubeMixState()
            },
        )
        col.addView(
            macroSliderRow("EQ HI", (ch.eqHigh01 * 100f).roundToInt(), tf) { p ->
                ch.eqHigh01 = (p / 100f).coerceIn(0f, 1f)
                applyChannelEqualizer(isDeckA)
                applyDeckAudioGains()
                pushYouTubeMixState()
            },
        )

        // Per-Channel EQ Kill Switches (LO KILL / MID KILL / HI KILL)
        val killRow = LinearLayout(context).apply {
            this.orientation = HORIZONTAL
            this.setPadding(0, (3 * d).roundToInt(), 0, 0)
        }
        lateinit var kLoBtn: Button
        lateinit var kMidBtn: Button
        lateinit var kHiBtn: Button
        kLoBtn = vdjBtn("LO Ø", tf) {
            ch.killLow = !ch.killLow
            kLoBtn.background = SenviaUiChrome.roundedPanel(if (ch.killLow) 0xFF5A1624.toInt() else 0xFF0E252B.toInt(), if (ch.killLow) 0xFFEF4444.toInt() else SenviaUiChrome.BORDER_TEAL, 6f * d, 1)
            applyChannelEqualizer(isDeckA); applyDeckAudioGains(); pushYouTubeMixState()
        }.apply { this.layoutParams = LayoutParams(0, (26 * d).roundToInt(), 1f).apply { this.rightMargin = (2 * d).roundToInt() } }
        kMidBtn = vdjBtn("MID Ø", tf) {
            ch.killMid = !ch.killMid
            kMidBtn.background = SenviaUiChrome.roundedPanel(if (ch.killMid) 0xFF5A1624.toInt() else 0xFF0E252B.toInt(), if (ch.killMid) 0xFFEF4444.toInt() else SenviaUiChrome.BORDER_TEAL, 6f * d, 1)
            applyChannelEqualizer(isDeckA); applyDeckAudioGains(); pushYouTubeMixState()
        }.apply { this.layoutParams = LayoutParams(0, (26 * d).roundToInt(), 1f).apply { this.rightMargin = (2 * d).roundToInt() } }
        kHiBtn = vdjBtn("HI Ø", tf) {
            ch.killHigh = !ch.killHigh
            kHiBtn.background = SenviaUiChrome.roundedPanel(if (ch.killHigh) 0xFF5A1624.toInt() else 0xFF0E252B.toInt(), if (ch.killHigh) 0xFFEF4444.toInt() else SenviaUiChrome.BORDER_TEAL, 6f * d, 1)
            applyChannelEqualizer(isDeckA); applyDeckAudioGains(); pushYouTubeMixState()
        }.apply { this.layoutParams = LayoutParams(0, (26 * d).roundToInt(), 1f) }
        killRow.addView(kLoBtn)
        killRow.addView(kMidBtn)
        killRow.addView(kHiBtn)
        col.addView(killRow)

        return col
    }

    private fun syncDeckBpmToOther(isDeckA: Boolean) {
        val src = if (isDeckA) EngineEarVdjController.channelA else EngineEarVdjController.channelB
        val other = if (isDeckA) EngineEarVdjController.channelB else EngineEarVdjController.channelA
        val targetRate = EngineEarVdjController.computeBeatMatchRate(src.baseBpm, other.effectiveBpm)
        applyDeckPlaybackRate(isDeckA, targetRate)
        src.phaseOffsetMs = other.phaseOffsetMs
        updateHeaderLabels()
        statusTv.text = String.format(
            Locale.US,
            "🔗 Beat-Matched Deck %s -> %.1f BPM (%.2f×)",
            src.deckLabel,
            src.effectiveBpm,
            targetRate,
        )
    }

    private fun nudgeDeckPhase(isDeckA: Boolean, deltaMs: Long) {
        val ch = if (isDeckA) EngineEarVdjController.channelA else EngineEarVdjController.channelB
        ch.phaseOffsetMs += deltaMs
        if (EngineEarVdjController.stageSourceMode == EngineEarVdjController.StageSourceMode.GLES_LOCAL_DECKS &&
            EngineEarVdjController.isDeckLoaded(isDeckA)
        ) {
            val pos = EngineEarVdjController.sessionFor(isDeckA).positionMs()
            EngineEarVdjController.seekDeckExactMs(isDeckA, pos + deltaMs)
        }
        beatgridOverlay.invalidate()
    }

    private fun applyChannelEqualizer(isDeckA: Boolean) {
        EngineEarVdjController.applyChannelEqualizer(isDeckA)
    }

    private fun triggerOrStoreHotCue(isDeckA: Boolean, slot: Int) {
        if (EngineEarVdjController.stageSourceMode == EngineEarVdjController.StageSourceMode.YOUTUBE_DUAL_WEB) {
            ytWebView?.evaluateJavascript("vdjHotCue('${if (isDeckA) "A" else "B"}', $slot);", null)
            return
        }
        if (!EngineEarVdjController.isDeckLoaded(isDeckA)) return
        val cues = if (isDeckA) EngineEarVdjController.hotCuesMsA else EngineEarVdjController.hotCuesMsB
        if (cues[slot] < 0) {
            cues[slot] = EngineEarVdjController.sessionFor(isDeckA).positionMs().toInt()
            statusTv.text = "Deck ${if (isDeckA) "A" else "B"} Hot Cue ${slot + 1} stored @ ${cues[slot] / 1000.0f}s"
        } else {
            EngineEarVdjController.seekDeckExactMs(isDeckA, cues[slot].toLong())
        }
    }

    private fun showDeckSourceDialog(isDeckA: Boolean) {
        val deckTag = if (isDeckA) "Deck A" else "Deck B"
        val qSize = SenviaAudioPlayer.queueSnapshot().size
        val items = arrayOf(
            "📂 Browse Any Audio / Video File (MP3/OGG/FLAC/MPG/AVI…)",
            "🎵 Local Audio Library (MP3 / OGG / FLAC / WAV / OPUS / M4A / AIFF)",
            "🎬 Local Video Library (MP4 / MKV / WEBM / AVI / MPG / MOV / TS / FLV)",
            "🎶 From Active Media Player Queue ($qSize)",
            "📺 Paste YouTube Video or Playlist URL…",
            "📋 Pick from YouTube Cue Mix Queue (${EngineEarVdjController.youtubeCueQueue.size})",
            "🎚 Set Deck Base BPM Manually…",
        )
        AlertDialog.Builder(context)
            .setTitle("Load Source into $deckTag")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> (context as? SenviaAudioActivity)?.launchVdjDeckFilePicker(isDeckA)
                    1 -> showLocalMediaPicker(isDeckA, includeAudio = true, includeVideo = false)
                    2 -> showLocalMediaPicker(isDeckA, includeAudio = false, includeVideo = true)
                    3 -> showMediaQueuePicker(isDeckA)
                    4 -> showYouTubeUrlPrompt(isDeckA)
                    5 -> showYouTubeCuePlaylistDialog(preselectDeckA = isDeckA)
                    6 -> showDeckBpmPrompt(isDeckA)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showDeckBpmPrompt(isDeckA: Boolean) {
        val ch = if (isDeckA) EngineEarVdjController.channelA else EngineEarVdjController.channelB
        val input = EditText(context).apply {
            this.hint = "e.g. 124.0 (50..220)"
            this.setText(String.format(Locale.US, "%.1f", ch.baseBpm))
        }
        AlertDialog.Builder(context)
            .setTitle("Set Deck ${if (isDeckA) "A" else "B"} Base BPM")
            .setView(input)
            .setPositiveButton("Apply") { _, _ ->
                val v = input.text?.toString()?.toFloatOrNull()
                if (v != null && v in 50f..220f) {
                    ch.baseBpm = v
                    updateHeaderLabels()
                    statusTv.text = "Deck ${if (isDeckA) "A" else "B"} Base BPM -> ${String.format(Locale.US, "%.1f", v)}"
                } else {
                    Toast.makeText(context, "Enter a BPM between 50 and 220", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showMediaQueuePicker(isDeckA: Boolean) {
        val q = SenviaAudioPlayer.queueSnapshot()
        if (q.isEmpty()) {
            Toast.makeText(context, "Media Player queue is empty — use Browse or Local Audio/Video Library", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = q.map { "${it.name} [${it.extension.uppercase(Locale.US)}]" }.toTypedArray()
        AlertDialog.Builder(context)
            .setTitle("Load Queue Track -> Deck ${if (isDeckA) "A" else "B"}")
            .setItems(labels) { _, which -> loadLocalFileIntoDeck(isDeckA, q[which]) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showLocalMediaPicker(isDeckA: Boolean, includeAudio: Boolean, includeVideo: Boolean) {
        val files = EngineEarVdjController.scanLocalMediaFiles(context, includeAudio = includeAudio, includeVideo = includeVideo)
        if (files.isEmpty()) {
            val hint = if (includeAudio) "MP3/OGG/FLAC/WAV/OPUS/M4A/AIFF" else "MP4/MKV/WEBM/AVI/MPG/MOV/TS/FLV"
            Toast.makeText(context, "No local $hint files found — tap Browse Any File instead", Toast.LENGTH_LONG).show()
            return
        }
        val labels = files.map { "${it.name} [${it.extension.uppercase(Locale.US)}] (${it.parentFile?.name ?: ""})" }.toTypedArray()
        AlertDialog.Builder(context)
            .setTitle("Select ${if (includeAudio && !includeVideo) "Audio" else "Video"} for Deck ${if (isDeckA) "A" else "B"}")
            .setItems(labels) { _, which ->
                loadLocalFileIntoDeck(isDeckA, files[which])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun loadLocalFileIntoDeck(isDeckA: Boolean, file: File) {
        onActivated()
        EngineEarVdjController.loadLocalFileIntoDeck(context, isDeckA, file) { statusMsg ->
            post {
                syncStageSourceVisibility()
                updateHeaderLabels()
                statusTv.text = statusMsg
            }
        }
    }

    private fun showYouTubeUrlPrompt(isDeckA: Boolean) {
        val input = EditText(context).apply {
            this.hint = "YouTube Video or Playlist URL (watch?v=..., playlist?list=...)"
        }
        AlertDialog.Builder(context)
            .setTitle("Load YouTube Track / Playlist -> Deck ${if (isDeckA) "A" else "B"}")
            .setView(input)
            .setPositiveButton("Load & Queue") { _, _ ->
                val raw = input.text?.toString().orEmpty()
                val cue = EngineEarVdjController.enqueueYouTubeInput(raw)
                if (cue == null) {
                    Toast.makeText(context, "Invalid YouTube video or playlist URL", Toast.LENGTH_SHORT).show()
                } else {
                    loadYouTubeCueIntoDeck(isDeckA, cue)
                    updateHeaderLabels()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun loadYouTubeCueIntoDeck(isDeckA: Boolean, cue: VdjYouTubeCueItem) {
        EngineEarVdjController.stageSourceMode = EngineEarVdjController.StageSourceMode.YOUTUBE_DUAL_WEB
        syncStageSourceVisibility()
        ensureYouTubeStageLoaded()
        onActivated()
        EngineEarActiveBus.setVdjState(true, "YT MIX: ${cue.title.take(16)}")
        val dTag = if (isDeckA) "A" else "B"
        val jsCall = if (cue.playlistId != null) {
            "vdjLoadPlaylist('$dTag', '${cue.playlistId}');"
        } else {
            "vdjLoadVideo('$dTag', '${cue.videoId ?: ""}');"
        }
        ytWebView?.postDelayed({
            ytWebView?.evaluateJavascript(jsCall, null)
            pushYouTubeMixState()
        }, 350L)
        if (isDeckA) {
            EngineEarVdjController.deckAPlaying = true
            EngineEarVdjController.deckALabel = "A YT: ${cue.title.take(12)}"
            EngineEarVdjController.beatChop.bufferedA = true
        } else {
            EngineEarVdjController.deckBPlaying = true
            EngineEarVdjController.deckBLabel = "B YT: ${cue.title.take(12)}"
            EngineEarVdjController.beatChop.bufferedB = true
        }
        EngineEarVdjController.ensurePersistentClockRunning()
        EngineEarVdjController.publishBusState()
        updateHeaderLabels()
        statusTv.text = "Cued ${cue.title} -> Deck $dTag (Unified Persistent Output)"
    }

    private fun showYouTubeCuePlaylistDialog(preselectDeckA: Boolean? = null) {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(context)
        val root = ScrollView(context)
        val col = LinearLayout(context).apply {
            this.orientation = VERTICAL
            val pad = (12 * d).roundToInt()
            this.setPadding(pad, pad, pad, pad)
        }
        root.addView(col)

        val addInput = EditText(context).apply {
            this.hint = "Paste YouTube URL or Playlist URL (one per line)…"
            this.minLines = 2
        }
        col.addView(addInput)

        val modeToggle = vdjBtn(
            if (EngineEarVdjController.unifiedYouTubeBlend) "🔀 YT Stage: Unified Overlap Blend" else "◫ YT Stage: Side-by-Side Cue",
            tf,
        ) {
            EngineEarVdjController.unifiedYouTubeBlend = !EngineEarVdjController.unifiedYouTubeBlend
            pushYouTubeMixState()
            Toast.makeText(context, if (EngineEarVdjController.unifiedYouTubeBlend) "Unified Overlapping Master Stage" else "Side-by-Side Cue Stage", Toast.LENGTH_SHORT).show()
        }
        col.addView(modeToggle)

        val queue = EngineEarVdjController.youtubeCueQueue
        for (cue in queue) {
            val row = LinearLayout(context).apply {
                this.orientation = HORIZONTAL
                this.gravity = Gravity.CENTER_VERTICAL
                this.setPadding(0, (4 * d).roundToInt(), 0, (4 * d).roundToInt())
            }
            val tv = TextView(context).apply {
                this.text = if (cue.playlistId != null) "📑 ${cue.title}" else "🎵 ${cue.title}"
                this.textSize = 10.5f
                this.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(tv)
            row.addView(
                vdjBtn("→A", tf, primary = (preselectDeckA == true)) {
                    loadYouTubeCueIntoDeck(true, cue)
                }.apply { this.layoutParams = LayoutParams((44 * d).roundToInt(), (30 * d).roundToInt()).apply { this.rightMargin = (3 * d).roundToInt() } },
            )
            row.addView(
                vdjBtn("→B", tf, primary = (preselectDeckA == false)) {
                    loadYouTubeCueIntoDeck(false, cue)
                }.apply { this.layoutParams = LayoutParams((44 * d).roundToInt(), (30 * d).roundToInt()) },
            )
            col.addView(row)
        }

        AlertDialog.Builder(context)
            .setTitle("📋 YouTube Cue Mix & Playlist Queue")
            .setView(root)
            .setPositiveButton("+ Add URL(s) to Cue") { _, _ ->
                val lines = addInput.text?.toString().orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
                var added = 0
                for (ln in lines) {
                    if (EngineEarVdjController.enqueueYouTubeInput(ln) != null) added++
                }
                updateHeaderLabels()
                Toast.makeText(context, if (added > 0) "Queued $added YouTube mix/track item(s)" else "No valid YouTube URLs found", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun toggleDeckPlayback(isDeckA: Boolean) {
        onActivated()
        if (EngineEarVdjController.stageSourceMode == EngineEarVdjController.StageSourceMode.YOUTUBE_DUAL_WEB) {
            ensureYouTubeStageLoaded()
            val next = if (isDeckA) !EngineEarVdjController.deckAPlaying else !EngineEarVdjController.deckBPlaying
            if (isDeckA) {
                EngineEarVdjController.deckAPlaying = next
            } else {
                EngineEarVdjController.deckBPlaying = next
            }
            ytWebView?.evaluateJavascript("vdjSetPlaying('${if (isDeckA) "A" else "B"}', $next);", null)
            if (next) EngineEarVdjController.ensurePersistentClockRunning()
            EngineEarVdjController.publishBusState()
            updateHeaderLabels()
            return
        }
        if (!EngineEarVdjController.isDeckLoaded(isDeckA)) {
            showDeckSourceDialog(isDeckA)
            return
        }
        EngineEarVdjController.toggleSingleDeckPlayPause(isDeckA)
        updateHeaderLabels()
    }

    private fun applyDeckAudioGains() {
        EngineEarVdjController.applyPersistentDeckAudioGains()
    }

    private fun applyDeckPlaybackRate(isDeckA: Boolean, rate: Float) {
        EngineEarVdjController.applyDeckPlaybackRate(isDeckA, rate)
    }

    private fun syncStageSourceVisibility() {
        val yt = (EngineEarVdjController.stageSourceMode == EngineEarVdjController.StageSourceMode.YOUTUBE_DUAL_WEB)
        glStageView.visibility = if (yt) View.GONE else View.VISIBLE
        ytWebView?.visibility = if (yt) View.VISIBLE else View.GONE
        if (yt) ensureYouTubeStageLoaded()
        updateHeaderLabels()
    }

    private fun updateHeaderLabels() {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        sourceModeBtn.text = EngineEarVdjController.stageSourceMode.label
        scaleModeBtn.text = EngineEarVdjController.videoScaleMode.label
        blendModeBtn.text = "FX: ${EngineEarVdjController.blendMode.label}"
        beatgridToggleBtn.text = if (EngineEarVdjController.beatgridVisible) "⊞ Grid: ON" else "⊞ Grid: OFF"
        tapBpmBtn.text = "TAP ${EngineEarVdjController.channelA.baseBpm.roundToInt()}"
        stutterRollBtn.text = if (EngineEarVdjController.stutterRollActive) "🔁 ON" else "🔁 Roll"
        stutterRollBtn.background = SenviaUiChrome.roundedPanel(
            if (EngineEarVdjController.stutterRollActive) 0xFF4C1D95.toInt() else 0xFF0E252B.toInt(),
            if (EngineEarVdjController.stutterRollActive) 0xFFE879F9.toInt() else SenviaUiChrome.BORDER_TEAL,
            8f * d,
            1,
        )
        if (::recMixBtn.isInitialized) {
            val recOn = EngineEarVdjController.mixRecordingActive
            recMixBtn.text = if (recOn) "■ REC ON" else "● Rec Mix"
            recMixBtn.background = SenviaUiChrome.roundedPanel(
                if (recOn) 0xFF7F1D1D.toInt() else 0xFF0E252B.toInt(),
                if (recOn) 0xFFEF4444.toInt() else SenviaUiChrome.BORDER_TEAL,
                8f * d,
                1,
            )
        }
        ytQueueBtn.text = "📋 YT (${EngineEarVdjController.youtubeCueQueue.size})"

        if (::deckALabelTv.isInitialized) deckALabelTv.text = EngineEarVdjController.deckALabel
        if (::deckBLabelTv.isInitialized) deckBLabelTv.text = EngineEarVdjController.deckBLabel
        if (::deckAPlayBtn.isInitialized) deckAPlayBtn.text = if (EngineEarVdjController.deckAPlaying) "⏸ Pause" else "▶ Play"
        if (::deckBPlayBtn.isInitialized) deckBPlayBtn.text = if (EngineEarVdjController.deckBPlaying) "⏸ Pause" else "▶ Play"
        if (::chopCapABtn.isInitialized) {
            chopCapABtn.text = if (EngineEarVdjController.beatChop.bufferedA) "✓ A Buf" else "📥 Cap A"
        }
        if (::chopLoopABtn.isInitialized) {
            val liveA = EngineEarVdjController.beatChop.loopActiveA
            chopLoopABtn.text = if (liveA) "■ Loop A ON" else "▶ Loop A"
            chopLoopABtn.background = SenviaUiChrome.roundedPanel(
                if (liveA) 0xFF0C4A6E.toInt() else 0xFF10333B.toInt(),
                SenviaUiChrome.PRIMARY_CYAN,
                8f * d,
                1,
            )
        }
        if (::chopCapBBtn.isInitialized) {
            chopCapBBtn.text = if (EngineEarVdjController.beatChop.bufferedB) "✓ B Buf" else "📥 Cap B"
        }
        if (::chopLoopBBtn.isInitialized) {
            val liveB = EngineEarVdjController.beatChop.loopActiveB
            chopLoopBBtn.text = if (liveB) "■ Loop B ON" else "▶ Loop B"
            chopLoopBBtn.background = SenviaUiChrome.roundedPanel(
                if (liveB) 0xFF713F12.toInt() else 0xFF0E252B.toInt(),
                SenviaUiChrome.ACCENT_GOLD,
                8f * d,
                1,
            )
        }
        if (::chopDeckTargetBtn.isInitialized) chopDeckTargetBtn.text = EngineEarVdjController.beatChop.activeSamplerDeckLabel()
        if (::chopPadModeBtn.isInitialized) {
            val liveTap = EngineEarVdjController.beatChop.liveTapPlayMode
            chopPadModeBtn.text = if (liveTap) "🎹 Tap" else "⊞ Edit"
            chopPadModeBtn.background = SenviaUiChrome.roundedPanel(
                if (liveTap) 0xFF4C1D95.toInt() else 0xFF0E252B.toInt(),
                if (liveTap) 0xFFE879F9.toInt() else SenviaUiChrome.BORDER_TEAL,
                8f * d,
                1,
            )
        }
        if (::chopQSnapBtn.isInitialized) {
            val qOn = EngineEarVdjController.beatChop.quantizeLiveTap
            chopQSnapBtn.text = if (qOn) "⏱ Q-Snap" else "⚡ Instant"
            chopQSnapBtn.background = SenviaUiChrome.roundedPanel(
                if (qOn) 0xFF164E63.toInt() else 0xFF0E252B.toInt(),
                if (qOn) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                8f * d,
                1,
            )
        }
        if (::chopBarsBtn.isInitialized) chopBarsBtn.text = "${EngineEarVdjController.beatChop.loopBars} Bar"
        if (::chopLayoutBtn.isInitialized) chopLayoutBtn.text = if (EngineEarVdjController.beatChop.singleLineMode) "1×16" else "2×16"
        if (::chopPresetBtn.isInitialized) chopPresetBtn.text = "⊞ ${EngineEarVdjController.beatChop.activePresetName}"
        if (::tempoLinkBtn.isInitialized) {
            val linked = SenviaMasterBeatClock.vdjToMidiTempoLink
            tempoLinkBtn.text = if (linked) "🔗 MIDI/AV Link" else "⛓ Unlinked"
            tempoLinkBtn.background = SenviaUiChrome.roundedPanel(
                if (linked) 0xFF134B54.toInt() else 0xFF0E252B.toInt(),
                if (linked) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL,
                8f * d,
                1,
            )
        }
        if (::dualDeckLoopBeatgridView.isInitialized) dualDeckLoopBeatgridView.invalidate()
        if (::beatChopGridView.isInitialized) beatChopGridView.invalidate()

        if (::deckABpmTv.isInitialized) {
            val a = EngineEarVdjController.channelA
            val srcA = EngineEarVdjController.deckSessionA.detectedBpmSource
            val tagA = if (srcA.isNotBlank()) " [$srcA]" else ""
            deckABpmTv.text = String.format(Locale.US, "%.1f BPM%s (%.2f×)", a.effectiveBpm, tagA, a.playbackRate)
        }
        if (::deckBBpmTv.isInitialized) {
            val b = EngineEarVdjController.channelB
            val srcB = EngineEarVdjController.deckSessionB.detectedBpmSource
            val tagB = if (srcB.isNotBlank()) " [$srcB]" else ""
            deckBBpmTv.text = String.format(Locale.US, "%.1f BPM%s (%.2f×)", b.effectiveBpm, tagB, b.playbackRate)
        }
        if (::deckACutBtn.isInitialized) {
            val cutA = EngineEarVdjController.channelA.cutoffSwitchActive
            deckACutBtn.text = if (cutA) "🔇 CUT" else "CUT"
            deckACutBtn.background = SenviaUiChrome.roundedPanel(if (cutA) 0xFF7F1D1D.toInt() else 0xFF0E252B.toInt(), if (cutA) 0xFFEF4444.toInt() else SenviaUiChrome.BORDER_TEAL, 6f * d, 1)
        }
        if (::deckBCutBtn.isInitialized) {
            val cutB = EngineEarVdjController.channelB.cutoffSwitchActive
            deckBCutBtn.text = if (cutB) "🔇 CUT" else "CUT"
            deckBCutBtn.background = SenviaUiChrome.roundedPanel(if (cutB) 0xFF7F1D1D.toInt() else 0xFF0E252B.toInt(), if (cutB) 0xFFEF4444.toInt() else SenviaUiChrome.BORDER_TEAL, 6f * d, 1)
        }
    }

    private fun pushYouTubeMixState() {
        EngineEarVdjController.pushPersistentYouTubeMixState()
    }

    @Suppress("SetJavaScriptEnabled")
    private fun acquirePersistentYouTubeWebView(): WebView {
        val existing = EngineEarVdjController.persistentYtWebView
        if (existing != null) return existing
        val created = WebView(context.applicationContext).apply {
            this.setBackgroundColor(Color.BLACK)
            this.settings.javaScriptEnabled = true
            this.settings.domStorageEnabled = true
            this.settings.mediaPlaybackRequiresUserGesture = false
            this.settings.cacheMode = WebSettings.LOAD_DEFAULT
            this.webChromeClient = WebChromeClient()
            this.addJavascriptInterface(
                object {
                    @JavascriptInterface
                    fun onYtDeckStatus(deck: String, msg: String) {
                        EngineEarVdjController.lastYtStatusText = "YT Deck $deck: $msg"
                        EngineEarVdjController.onUiStateChangedListener?.invoke()
                    }
                },
                "SenviaVdjBridge",
            )
            this.visibility = View.GONE
        }
        EngineEarVdjController.persistentYtWebView = created
        return created
    }

    private fun ensureYouTubeStageLoaded() {
        if (EngineEarVdjController.ytPageLoaded) return
        EngineEarVdjController.ytPageLoaded = true
        val html = """
            <!DOCTYPE html>
            <html>
            <head>
            <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0">
            <style>
              html, body { margin:0; padding:0; width:100%; height:100%; background:#050E12; overflow:hidden; }
              #stage { position:relative; width:100%; height:100%; display:flex; flex-direction:row; }
              .deckWrap { position:absolute; inset:0; width:100%; height:100%; transition:opacity 75ms linear; }
              #stage.split .deckWrap { position:relative; width:50%; height:100%; }
              iframe { width:100%; height:100%; border:0; }
            </style>
            </head>
            <body>
            <div id="stage">
              <div id="wrapA" class="deckWrap"><div id="ytA"></div></div>
              <div id="wrapB" class="deckWrap" style="mix-blend-mode:screen;"><div id="ytB"></div></div>
            </div>
            <script>
              var pA = null, pB = null, cuesA = [-1,-1,-1,-1], cuesB = [-1,-1,-1,-1];
              var tag = document.createElement('script');
              tag.src = "https://www.youtube.com/iframe_api";
              document.head.appendChild(tag);

              function onYouTubeIframeAPIReady() {
                pA = new YT.Player('ytA', {
                  height: '100%', width: '100%',
                  playerVars: { playsinline: 1, controls: 1, rel: 0, modestbranding: 1, origin: 'https://senvia.local' },
                  events: {
                    onReady: function() { notify('A', 'Unified Deck Ready'); },
                    onError: function(e) { notify('A', 'Embed restricted (code ' + e.data + ') — pick another mix'); }
                  }
                });
                pB = new YT.Player('ytB', {
                  height: '100%', width: '100%',
                  playerVars: { playsinline: 1, controls: 1, rel: 0, modestbranding: 1, origin: 'https://senvia.local' },
                  events: {
                    onReady: function() { notify('B', 'Unified Deck Ready'); },
                    onError: function(e) { notify('B', 'Embed restricted (code ' + e.data + ') — pick another mix'); }
                  }
                });
              }
              function notify(d, m) { if (window.SenviaVdjBridge) window.SenviaVdjBridge.onYtDeckStatus(d, m); }
              function vdjLoadVideo(d, id) {
                var p = (d === 'A') ? pA : pB;
                if (p && p.loadVideoById) { p.loadVideoById(id); notify(d, 'Playing ' + id); }
              }
              function vdjLoadPlaylist(d, listId) {
                var p = (d === 'A') ? pA : pB;
                if (p && p.loadPlaylist) { p.loadPlaylist({ listType: 'playlist', list: listId, index: 0 }); notify(d, 'Playlist ' + listId); }
              }
              function vdjPlaylistNext(d) {
                var p = (d === 'A') ? pA : pB;
                if (p && p.nextVideo) { p.nextVideo(); notify(d, 'Next track'); }
              }
              function vdjSetPlaying(d, on) {
                var p = (d === 'A') ? pA : pB;
                if (!p) return;
                if (on && p.playVideo) p.playVideo();
                else if (!on && p.pauseVideo) p.pauseVideo();
              }
              function vdjSeekSec(d, sec) {
                var p = (d === 'A') ? pA : pB;
                if (p && p.seekTo) p.seekTo(Math.max(0, sec), true);
              }
              function vdjSetMix(volA, volB, xf, unified) {
                if (pA && pA.setVolume) pA.setVolume(volA);
                if (pB && pB.setVolume) pB.setVolume(volB);
                var st = document.getElementById('stage');
                var wA = document.getElementById('wrapA');
                var wB = document.getElementById('wrapB');
                if (unified) {
                  st.classList.remove('split');
                  wA.style.opacity = Math.max(0.0, 1.0 - xf * 0.95).toFixed(2);
                  wB.style.opacity = Math.max(0.0, xf).toFixed(2);
                } else {
                  st.classList.add('split');
                  wA.style.opacity = (0.35 + (1.0 - xf) * 0.65).toFixed(2);
                  wB.style.opacity = (0.35 + xf * 0.65).toFixed(2);
                }
              }
              function vdjSetRate(d, r) {
                var p = (d === 'A') ? pA : pB;
                if (p && p.setPlaybackRate) p.setPlaybackRate(r);
              }
              function vdjHotCue(d, idx) {
                var p = (d === 'A') ? pA : pB;
                var arr = (d === 'A') ? cuesA : cuesB;
                if (!p || !p.getCurrentTime) return;
                if (arr[idx] < 0) arr[idx] = p.getCurrentTime();
                else p.seekTo(arr[idx], true);
              }
            </script>
            </body>
            </html>
        """.trimIndent()
        ytWebView?.loadDataWithBaseURL("https://senvia.local", html, "text/html", "UTF-8", null)
    }

    private fun macroSliderRow(lbl: String, initVal: Int, tf: Typeface, onChange: (Int) -> Unit): LinearLayout {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val row = LinearLayout(context).apply {
            this.orientation = HORIZONTAL
            this.gravity = Gravity.CENTER_VERTICAL
        }
        val tv = TextView(context).apply {
            this.text = lbl
            this.typeface = tf
            this.textSize = 8.4f
            this.setSingleLine(true)
            this.setTextColor(SenviaUiChrome.TEXT_ICE)
            this.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                minWidth = (42 * d).roundToInt()
                rightMargin = (3 * d).roundToInt()
            }
        }
        val sb = SeekBar(context).apply {
            this.max = 100
            this.progress = initVal.coerceIn(0, 100)
            this.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            this.setOnSeekBarChangeListener(
                object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        onChange(p)
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) = Unit
                    override fun onStopTrackingTouch(s: SeekBar?) = Unit
                },
            )
        }
        row.addView(tv)
        row.addView(sb)
        return row
    }

    private fun vdjBtn(lbl: String, tf: Typeface, primary: Boolean = false, onClick: () -> Unit): Button {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        return Button(context).apply {
            this.text = lbl
            this.typeface = tf
            this.textSize = 9.0f
            this.isAllCaps = false
            this.setSingleLine(true)
            this.ellipsize = android.text.TextUtils.TruncateAt.END
            this.minHeight = 0
            this.minimumHeight = 0
            this.setPadding((5 * d).roundToInt(), (3 * d).roundToInt(), (5 * d).roundToInt(), (3 * d).roundToInt())
            this.setTextColor(if (primary) Color.WHITE else SenviaUiChrome.TEXT_ICE)
            this.background = SenviaUiChrome.roundedPanel(
                if (primary) 0xFF134B54.toInt() else 0xFF0E252B.toInt(),
                if (primary) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL,
                8f * d,
                1,
            )
            this.setOnClickListener { onClick() }
        }
    }
}
