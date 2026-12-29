package com.senvia.workspace.vision

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.view.PixelCopy
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.audio.EngineEarMidiEngine
import com.senvia.workspace.audio.SenviaAudioPlayer
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.firewall.SenviaNetworkSqlAndWhoisEngine
import com.senvia.workspace.firewall.SenviaNetworkSqlConsoleOverlay
import com.senvia.workspace.grove.GroveSimulationHub
import com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
import com.senvia.workspace.sims.SenviaSimulatorConfig
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.webui.SentiaNavigableBackendAndCreativity
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Calm Opt-In On-Device Screenshot Poller & Single-Frame Camera2 Burst Poller (`v1.8.5`).
 *
 * - Default **0 Hz (OFF)** for inner-peace CPU/power discipline.
 * - Feeds compact frames directly into `AlpheuVisionBridge` (Sobel/DoG/optical-flow/layout).
 * - Immediately closes `CameraCaptureSession`, `CameraDevice`, and `ImageReader` between bursts (0 mW idle).
 * - Includes 100% LLM-independent cross-module awareness summary tying together Kernel/Homepage stats,
 *   Simulations/Grove pause state, SQLite Network DB + WHOIS, Alpheu Vision, and Audio Suite.
 */
object SenviaCameraAndScreenshotPoller {
    private const val PREFS_UI = "senvia_ui_prefs"
    private const val KEY_SCREEN_POLL_SEC = "senvia_screen_poll_sec"
    private const val KEY_CAM_POLL_SEC = "senvia_cam_poll_sec"
    const val REQ_CAMERA_PERM = 4207

    @Volatile private var workerThread: HandlerThread? = null
    @Volatile private var workerHandler: Handler? = null
    @Volatile private var screenPollRunnable: Runnable? = null
    @Volatile private var camPollRunnable: Runnable? = null
    @Volatile private var lastScreenHash64: Long = 0L
    @Volatile private var hasScreenHash: Boolean = false
    @Volatile private var lastCamHash64: Long = 0L
    @Volatile private var hasCamHash: Boolean = false
    @Volatile var lastScreenDeltaPct: Int = 0
        private set
    @Volatile var lastCamDeltaPct: Int = 0
        private set
    @Volatile var lastScreenStatus: String = "IDLE (0 Hz)"
        private set
    @Volatile var lastCamStatus: String = "IDLE (0 Hz)"
        private set
    @Volatile var lastPolledBitmap: Bitmap? = null
        private set
    private val screenPollCount = AtomicLong(0L)
    private val camPollCount = AtomicLong(0L)
    private val camBurstBusy = AtomicBoolean(false)

    private fun ensureWorker(): Handler {
        val cur = workerHandler
        if (cur != null) return cur
        synchronized(this) {
            val t = workerThread ?: HandlerThread("senvia-vision-poller", Process.THREAD_PRIORITY_BACKGROUND).apply {
                isDaemon = true
                start()
            }.also { workerThread = it }
            return Handler(t.looper).also { workerHandler = it }
        }
    }

    /** Pure-Kotlin 64-bit perceptual difference hash (`9 x 8` Rec.709 luma gradient). */
    fun computePerceptualDHash64(argb: IntArray, w: Int, h: Int): Long {
        if (w < 9 || h < 8 || argb.size < w * h) return 0L
        var hash = 0L
        var bit = 0
        for (y in 0 until 8) {
            val sy = ((y + 0.5f) * h / 8f).toInt().coerceIn(0, h - 1)
            for (x in 0 until 8) {
                val sx0 = ((x + 0.25f) * w / 9f).toInt().coerceIn(0, w - 1)
                val sx1 = ((x + 1.25f) * w / 9f).toInt().coerceIn(0, w - 1)
                val p0 = argb[sy * w + sx0]
                val p1 = argb[sy * w + sx1]
                val l0 = 0.2126f * ((p0 ushr 16) and 0xFF) + 0.7152f * ((p0 ushr 8) and 0xFF) + 0.0722f * (p0 and 0xFF)
                val l1 = 0.2126f * ((p1 ushr 16) and 0xFF) + 0.7152f * ((p1 ushr 8) and 0xFF) + 0.0722f * (p1 and 0xFF)
                if (l0 > l1) {
                    hash = hash or (1L shl bit)
                }
                bit++
            }
        }
        return hash
    }

    fun hammingDistance64(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    private fun pollDir(context: Context): File =
        File(context.applicationContext.filesDir, "vision_poll").apply { mkdirs() }

    fun screenshotPollIntervalSec(context: Context): Int =
        context.applicationContext.getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE).getInt(KEY_SCREEN_POLL_SEC, 0)

    fun cameraPollIntervalSec(context: Context): Int =
        context.applicationContext.getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE).getInt(KEY_CAM_POLL_SEC, 0)

    fun setScreenshotPollIntervalSec(context: Context, sec: Int) {
        val appCtx = context.applicationContext
        val clean = when { sec <= 0 -> 0; sec <= 5 -> 5; sec <= 15 -> 15; else -> 60 }
        appCtx.getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE).edit().putInt(KEY_SCREEN_POLL_SEC, clean).apply()
        val h = ensureWorker()
        screenPollRunnable?.let { h.removeCallbacks(it) }
        screenPollRunnable = null
        if (clean > 0) {
            val r = object : Runnable {
                override fun run() {
                    val cur = screenshotPollIntervalSec(appCtx)
                    if (cur <= 0) return
                    runCatching { pollScreenshotOnce(appCtx) }
                    h.postDelayed(this, cur * 1000L)
                }
            }
            screenPollRunnable = r
            h.postDelayed(r, clean * 1000L)
        } else {
            lastScreenStatus = "PAUSED (0 Hz)"
        }
    }

    fun setCameraPollIntervalSec(context: Context, sec: Int) {
        val appCtx = context.applicationContext
        val clean = when { sec <= 0 -> 0; sec <= 10 -> 10; sec <= 30 -> 30; else -> 60 }
        appCtx.getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE).edit().putInt(KEY_CAM_POLL_SEC, clean).apply()
        val h = ensureWorker()
        camPollRunnable?.let { h.removeCallbacks(it) }
        camPollRunnable = null
        if (clean > 0) {
            val r = object : Runnable {
                override fun run() {
                    val cur = cameraPollIntervalSec(appCtx)
                    if (cur <= 0) return
                    runCatching { pollCameraOnce(appCtx) }
                    h.postDelayed(this, cur * 1000L)
                }
            }
            camPollRunnable = r
            h.postDelayed(r, clean * 1000L)
        } else {
            lastCamStatus = "PAUSED (0 Hz)"
        }
    }

    fun hasCameraPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun requestCameraPermissionIfPossible(activity: Activity) {
        if (!hasCameraPermission(activity)) {
            activity.requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA_PERM)
        }
    }

    fun pollScreenshotOnce(context: Context, explicitActivity: Activity? = null): String {
        val act = explicitActivity ?: SentiaNavigableBackendAndCreativity.lastActiveActivityRef?.get()
        if (act == null || act.isFinishing || act.isDestroyed) {
            lastScreenStatus = "NO_ACTIVE_ACTIVITY"
            return "[NO_ACTIVE_ACTIVITY] Bring a SenviaOS screen to foreground to poll screenshot."
        }
        val win = act.window ?: return "[NO_WINDOW] Activity window unavailable."
        val decor = win.decorView
        val srcW = decor.width.coerceAtLeast(1)
        val srcH = decor.height.coerceAtLeast(1)
        val scale = (320f / maxOf(srcW, srcH).toFloat()).coerceAtMost(1f)
        val tw = (srcW * scale).roundToInt().coerceIn(64, 360)
        val th = (srcH * scale).roundToInt().coerceIn(64, 360)
        val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)

        var ok = false
        val mainHandler = Handler(Looper.getMainLooper())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val latch = CountDownLatch(1)
            PixelCopy.request(win, bmp, { code ->
                ok = (code == PixelCopy.SUCCESS)
                latch.countDown()
            }, ensureWorker())
            latch.await(1500L, TimeUnit.MILLISECONDS)
        }
        if (!ok) {
            val latch = CountDownLatch(1)
            val drawWork = Runnable {
                runCatching {
                    val c = Canvas(bmp)
                    c.scale(tw.toFloat() / srcW.toFloat(), th.toFloat() / srcH.toFloat())
                    decor.draw(c)
                    ok = true
                }
                latch.countDown()
            }
            if (Thread.currentThread() == Looper.getMainLooper().thread) drawWork.run()
            else { mainHandler.post(drawWork); latch.await(1200L, TimeUnit.MILLISECONDS) }
        }
        if (!ok) {
            bmp.recycle()
            lastScreenStatus = "CAPTURE_FAILED"
            return "[CAPTURE_FAILED] Unable to snapshot foreground window."
        }

        val argb = IntArray(tw * th)
        bmp.getPixels(argb, 0, tw, 0, 0, tw, th)
        val h64 = computePerceptualDHash64(argb, tw, th)
        val dist = if (hasScreenHash) hammingDistance64(lastScreenHash64, h64) else 64
        lastScreenHash64 = h64
        hasScreenHash = true
        lastScreenDeltaPct = ((dist * 100f) / 64f).roundToInt()
        val count = screenPollCount.incrementAndGet()

        val outFile = File(pollDir(context), "latest_screen_poll.png")
        runCatching { FileOutputStream(outFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) } }
        lastPolledBitmap = bmp.copy(Bitmap.Config.ARGB_8888, false)
        val skipDeep = count > 1L && dist <= 1
        if (!skipDeep) {
            AlpheuVisionBridge.ensureGlyphstreamVisionWired()
            AlpheuVisionBridge.analyzeBitmap(bmp, "ScreenPoll:${act.javaClass.simpleName}", publishToBus = true)
        }
        bmp.recycle()
        val m = AlpheuVisionBridge.latestVisualMetrics
        lastScreenStatus = "OK #$count (${tw}x${th}) dHashDelta=${lastScreenDeltaPct}% ${if (skipDeep) "[STEADY_SKIP]" else "[ALPHEU_UPDATED]"}"
        return "ScreenPoll #$count ${tw}x${th} act=${act.javaClass.simpleName} dHashDelta=${lastScreenDeltaPct}% luma=${"%.2f".format(Locale.US, m.meanLuma01)} edges=${"%.2f".format(Locale.US, m.sobelEdgeDensity01)} file=${outFile.name}"
    }

    @SuppressLint("MissingPermission")
    fun pollCameraOnce(context: Context, useFrontCamera: Boolean = false): String {
        val appCtx = context.applicationContext
        if (!hasCameraPermission(appCtx)) {
            lastCamStatus = "CAMERA_PERMISSION_REQUIRED"
            return "[CAMERA_PERMISSION_REQUIRED] Grant android.permission.CAMERA to poll live hardware frames."
        }
        if (runCatching { Looper.getMainLooper()?.thread == Thread.currentThread() || Thread.currentThread() == workerThread }.getOrDefault(false)) {
            val out = AtomicReference("[CAMERA_BUSY]")
            val l = CountDownLatch(1)
            Thread({ out.set(pollCameraOnce(appCtx, useFrontCamera)); l.countDown() }, "senvia-cam-burst").apply { isDaemon = true; start() }
            l.await(6500L, TimeUnit.MILLISECONDS)
            return out.get()
        }
        if (!camBurstBusy.compareAndSet(false, true)) {
            return "[CAMERA_BUSY] Previous single-frame camera burst still finishing."
        }
        var camDevice: CameraDevice? = null
        var capSession: CameraCaptureSession? = null
        var reader: ImageReader? = null
        val h = ensureWorker()
        try {
            val cm = appCtx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                ?: return "[NO_CAMERA_SERVICE] CameraManager unavailable."
            val wantFacing = if (useFrontCamera) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
            val camId = cm.cameraIdList.firstOrNull { id ->
                runCatching { cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == wantFacing }.getOrDefault(false)
            } ?: cm.cameraIdList.firstOrNull() ?: return "[NO_CAMERA_FOUND] Device reports 0 cameras."

            val map = cm.getCameraCharacteristics(camId).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val jpegSizes = map?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
            val pickSize = jpegSizes.filter { it.width in 320..960 }.minByOrNull { abs(it.width - 640) }
                ?: jpegSizes.minByOrNull { it.width * it.height }
                ?: android.util.Size(640, 480)

            val doneLatch = CountDownLatch(1)
            val errMsg = AtomicReference("")
            val bmpRef = AtomicReference<Bitmap?>(null)

            reader = ImageReader.newInstance(pickSize.width, pickSize.height, ImageFormat.JPEG, 2)
            reader.setOnImageAvailableListener({ ir ->
                val img = ir.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val buf = img.planes[0].buffer
                    val bytes = ByteArray(buf.remaining())
                    buf.get(bytes)
                    val outJpg = File(pollDir(appCtx), "latest_camera_poll.jpg")
                    runCatching { outJpg.writeBytes(bytes) }
                    bmpRef.set(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
                } finally {
                    img.close()
                    doneLatch.countDown()
                }
            }, h)

            val openedLatch = CountDownLatch(1)
            val openedRef = AtomicReference<CameraDevice?>(null)
            cm.openCamera(camId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) { openedRef.set(camera); openedLatch.countDown() }
                override fun onDisconnected(camera: CameraDevice) { camera.close(); errMsg.set("disconnected"); openedLatch.countDown(); doneLatch.countDown() }
                override fun onError(camera: CameraDevice, error: Int) { camera.close(); errMsg.set("camera_error_$error"); openedLatch.countDown(); doneLatch.countDown() }
            }, h)
            openedLatch.await(3200L, TimeUnit.MILLISECONDS)
            camDevice = openedRef.get()
            if (camDevice == null) {
                lastCamStatus = "OPEN_FAILED (${errMsg.get().ifBlank { "timeout" }})"
                return "[CAMERA_OPEN_FAILED] cam=$camId (${errMsg.get().ifBlank { "timeout" }})"
            }

            val surface = reader.surface
            @Suppress("DEPRECATION")
            camDevice.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    capSession = session
                    runCatching {
                        val req = camDevice.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                            addTarget(surface)
                            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                            set(CaptureRequest.JPEG_QUALITY, 82.toByte())
                        }.build()
                        session.capture(req, null, h)
                    }.onFailure {
                        errMsg.set(it.message ?: "capture_failed")
                        doneLatch.countDown()
                    }
                }
                override fun onConfigureFailed(session: CameraCaptureSession) {
                    errMsg.set("session_cfg_failed")
                    doneLatch.countDown()
                }
            }, h)

            doneLatch.await(3800L, TimeUnit.MILLISECONDS)
            val bmp = bmpRef.get()
            if (bmp == null) {
                lastCamStatus = "FRAME_TIMEOUT (${errMsg.get().ifBlank { "no_frame" }})"
                return "[CAMERA_FRAME_TIMEOUT] cam=$camId (${errMsg.get().ifBlank { "no_frame" }})"
            }

            val small = Bitmap.createScaledBitmap(bmp, 160, 100, true)
            val argb = IntArray(160 * 100)
            small.getPixels(argb, 0, 160, 0, 0, 160, 100)
            val h64 = computePerceptualDHash64(argb, 160, 100)
            val dist = if (hasCamHash) hammingDistance64(lastCamHash64, h64) else 64
            lastCamHash64 = h64
            hasCamHash = true
            lastCamDeltaPct = ((dist * 100f) / 64f).roundToInt()
            val cnt = camPollCount.incrementAndGet()

            AlpheuVisionBridge.ensureGlyphstreamVisionWired()
            AlpheuVisionBridge.loadRealityVisualBitmap(bmp, "LiveCameraPoll:cam$camId")
            lastPolledBitmap = small.copy(Bitmap.Config.ARGB_8888, false)
            if (small !== bmp) small.recycle()
            bmp.recycle()

            val m = AlpheuVisionBridge.latestVisualMetrics
            lastCamStatus = "OK #$cnt cam=$camId (${pickSize.width}x${pickSize.height}) dHashDelta=${lastCamDeltaPct}% (0mW idle)"
            return "CameraPoll #$cnt cam=$camId ${pickSize.width}x${pickSize.height} dHashDelta=${lastCamDeltaPct}% luma=${"%.2f".format(Locale.US, m.meanLuma01)} edges=${"%.2f".format(Locale.US, m.sobelEdgeDensity01)} layout='${m.spatialLayoutSummary}'"
        } catch (t: Throwable) {
            lastCamStatus = "ERROR: ${t.javaClass.simpleName}"
            return "[CAMERA_ERROR] ${t.javaClass.simpleName}: ${t.message}"
        } finally {
            runCatching { capSession?.close() }
            runCatching { camDevice?.close() }
            runCatching { reader?.close() }
            camBurstBusy.set(false)
        }
    }

    /** 100% LLM-independent deterministic awareness summary uniting all calm subsystems. */
    fun buildInnerPeaceAwarenessReport(context: Context): String {
        val ws = SenviaWorkspaceRoot.get(context)
        val t = ws.telemetry
        val coreOn = SenviaPreferences.sentiaCoreActiveCached
        val simPaused = SenviaSimulatorConfig.simulationsPaused
        val vis = AlpheuVisionBridge.latestVisualMetrics
        return buildString {
            appendLine("=== SenviaOS Inner Peace Awareness Report (100% Software • Zero LLM) ===")
            appendLine("Core Mode   : ${if (coreOn) "ACTIVE (4 Hz full)" else "INNER PEACE ECO (0.4 Hz stats alive)"}")
            appendLine("Home Stats  : CPU=${"%.1f".format(Locale.US, t.cpu / 10f)}% | RAM=${"%.1f".format(Locale.US, t.memory / 10f)}% | Disk=${"%.1f".format(Locale.US, t.disk / 10f)}% | Temp=${t.formattedBatteryTemp()} | Bat=${t.batteryPercent}%")
            appendLine("Wireless    : ${t.wirelessRates.joinToString("; ") { "${it.name} ↓${it.rxBytesPerSec / 1024}KB/s ↑${it.txBytesPerSec / 1024}KB/s" }.ifBlank { "(quiet)" }}")
            appendLine("Simulations : ${if (simPaused) "PAUSED (0 Hz Choreographer halted)" else "RUNNING"} | GrovePausedByCore=${GroveSimulationHub.backgroundSimPausedByCore} | Biome=${SenviaNoaaBiomeAndWorldManager.activeBiome.name}")
            appendLine("Audio Suite : Player=${if (SenviaAudioPlayer.state.playing) "PLAYING" else "IDLE"} | MIDI=${if (EngineEarMidiEngine.seqPlaying) "PLAYING" else "IDLE"} | Ambient=${"%.1f".format(Locale.US, t.earAmbientDbaX10 / 10f)}dBA (hazard=${t.earHazardCode})")
            appendLine("AlpheuVis   : src='${vis.sourceLabel}' luma=${"%.2f".format(Locale.US, vis.meanLuma01)} edges=${"%.2f".format(Locale.US, vis.sobelEdgeDensity01)} foliage=${"%.2f".format(Locale.US, vis.foliageGreenRatio01)} water=${"%.2f".format(Locale.US, vis.waterBlueRatio01)} motion=${"%.2f".format(Locale.US, vis.opticalMotionMps)}")
            appendLine("Vision Poll : Screen='$lastScreenStatus' (auto=${screenshotPollIntervalSec(context)}s) | Cam='$lastCamStatus' (auto=${cameraPollIntervalSec(context)}s, perm=${hasCameraPermission(context)})")
            appendLine(SenviaNetworkSqlAndWhoisEngine.queryTypeBreakdownSummary(context))
        }.trimEnd()
    }

    fun showVisionPollerAndPeaceDialog(activity: Activity) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        fun dp(v: Int) = (v * d).roundToInt()
        val tf = SenviaPreferences.activeTypeface(activity)

        val sv = ScrollView(activity).apply { setBackgroundColor(SenviaUiChrome.BG_ABYSS) }
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        sv.addView(col)

        val preview = ImageView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(148)).apply { bottomMargin = dp(8) }
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = SenviaUiChrome.roundedPanel(0xFF071B22.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setImageBitmap(lastPolledBitmap)
        }
        val reportTv = TextView(activity).apply {
            typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(0xFF071B22.toInt(), SenviaUiChrome.PRIMARY_CYAN, 10f * d, 1)
            setPadding(dp(9), dp(8), dp(9), dp(8))
        }
        col.addView(preview)
        col.addView(reportTv)

        fun btn(lbl: String, accent: Int, onClick: () -> Unit): Button = Button(activity).apply {
            text = lbl; typeface = tf; isAllCaps = false; textSize = 10.2f
            minHeight = dp(36); minimumHeight = dp(36)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(0xFF0E2A33.toInt(), accent, 9f * d, 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
            setOnClickListener { onClick() }
        }

        val simBtn = btn("", SenviaUiChrome.ACCENT_GOLD) {}
        val scrAutoBtn = btn("", SenviaUiChrome.PRIMARY_CYAN) {}
        val camAutoBtn = btn("", SenviaUiChrome.PRIMARY_CYAN) {}

        fun refresh() {
            preview.setImageBitmap(lastPolledBitmap)
            reportTv.text = buildInnerPeaceAwarenessReport(activity)
            val paused = SenviaSimulatorConfig.simulationsPaused
            simBtn.text = if (paused) "▶ Resume All 6 Simulations" else "⏸ Pause All 6 Simulations (0 Hz)"
            val ss = screenshotPollIntervalSec(activity)
            scrAutoBtn.text = "⏱ Screen Auto-Poll: ${if (ss == 0) "OFF (0 Hz)" else "${ss}s"} (Tap to Cycle)"
            val cs = cameraPollIntervalSec(activity)
            camAutoBtn.text = "⏱ Camera Auto-Poll: ${if (cs == 0) "OFF (0 Hz)" else "${cs}s"} (Tap to Cycle)"
        }

        col.addView(btn("📸 Poll Screen Now -> Alpheu Vision", SenviaUiChrome.PRIMARY_CYAN) {
            Thread {
                val msg = pollScreenshotOnce(activity, activity)
                SenviaSafeUi.runOnUiIfAlive(activity, "VisionPoller#screen") {
                    Toast.makeText(activity, msg.take(90), Toast.LENGTH_SHORT).show()
                    refresh()
                }
            }.start()
        })
        col.addView(btn("📷 Poll Hardware Camera Burst -> Alpheu Vision", SenviaUiChrome.ACCENT_GOLD) {
            if (!hasCameraPermission(activity)) {
                requestCameraPermissionIfPossible(activity)
                Toast.makeText(activity, "Grant CAMERA permission then tap again", Toast.LENGTH_LONG).show()
            } else {
                Thread {
                    val msg = pollCameraOnce(activity)
                    SenviaSafeUi.runOnUiIfAlive(activity, "VisionPoller#cam") {
                        Toast.makeText(activity, msg.take(90), Toast.LENGTH_SHORT).show()
                        refresh()
                    }
                }.start()
            }
        })
        col.addView(scrAutoBtn.apply {
            setOnClickListener {
                val next = when (screenshotPollIntervalSec(activity)) { 0 -> 5; 5 -> 15; 15 -> 60; else -> 0 }
                setScreenshotPollIntervalSec(activity, next)
                refresh()
            }
        })
        col.addView(camAutoBtn.apply {
            setOnClickListener {
                val next = when (cameraPollIntervalSec(activity)) { 0 -> 10; 10 -> 30; 30 -> 60; else -> 0 }
                setCameraPollIntervalSec(activity, next)
                refresh()
            }
        })
        col.addView(simBtn.apply {
            setOnClickListener {
                SenviaSimulatorConfig.toggleSimulationsPaused()
                refresh()
            }
        })
        col.addView(btn("🗄 Open Guard SQLite Network DB & WHOIS", 0xFF34D399.toInt()) {
            SenviaNetworkSqlConsoleOverlay.open(activity)
        })

        refresh()
        AlertDialog.Builder(activity)
            .setTitle("🧘 Inner Peace & Alpheu Vision Poller")
            .setView(sv)
            .setNegativeButton("Close", null)
            .show()
    }
}
