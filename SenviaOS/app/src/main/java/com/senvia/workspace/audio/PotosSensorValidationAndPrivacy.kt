package com.senvia.workspace.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * POTOS Epistemic Data Provenance & Zero-Retention Biometric Validation Layer.
 *
 * Guarantees:
 * - No fabricated live heart rate or HRV when unmeasured or below SQI threshold (`>= 0.65f`).
 * - Raw camera frames and pulse rings live exclusively in volatile RAM and are zeroed on stop/zeroize.
 * - Zero `org.json.*` imports so host JVM unit tests verify PPG, BLE `0x2A37`, and privacy logic directly.
 */
enum class PotosDataProvenance(val wire: String, val label: String) {
    MEASURED_VALIDATED("MEASURED_VALIDATED", "MEASURED (VALID SQI)"),
    MEASURED_LOW_SQI_ABSTAIN("MEASURED_LOW_SQI_ABSTAIN", "LOW SQI • ABSTAIN"),
    USER_TACTILE_OR_DECLARED("USER_TACTILE_OR_DECLARED", "TACTILE / DECLARED"),
    SIMULATED_OR_PREDEFINED("SIMULATED_OR_PREDEFINED", "BASELINE / PREDEFINED"),
}

data class PpgEvaluation(
    val accepted: Boolean,
    val provenance: PotosDataProvenance,
    val bpm: Float?,
    val sqi01: Float,
    val hrvRmssdMs: Float?,
    val rrIntervalsCount: Int,
    val fingerDetected: Boolean,
    val meanRed: Float,
    val meanGreen: Float,
    val meanBlue: Float,
    val reason: String,
)

data class BleHrmReading(
    val heartRateBpm: Int,
    val sensorContactSupported: Boolean,
    val sensorContactDetected: Boolean,
    val energyExpendedKj: Int?,
    val rrIntervalsMs: List<Float>,
    val hrvRmssdMs: Float?,
    val sqi01: Float,
    val provenance: PotosDataProvenance,
)

data class ZeroRetentionAuditResult(
    val compliant: Boolean,
    val persistedBiometricKeys: List<String>,
    val persistedBiometricFiles: List<String>,
    val legacyKeyPresent: Boolean,
    val summary: String,
)

object PotosPpgSignalValidator {
    const val MIN_ACCEPT_SQI = 0.65f
    const val MIN_RR_COUNT = 3
    private const val RING_CAPACITY = 128
    private const val AUTO_STOP_MS = 25_000L

    private val ringLock = Any()
    private val redRing = FloatArray(RING_CAPACITY)
    private val tsRing = LongArray(RING_CAPACITY)
    private var ringHead = 0
    private var ringCount = 0

    @Volatile var sessionActive: Boolean = false
        private set
    @Volatile var sessionStartedAtMs: Long = 0L
        private set
    @Volatile var lastEvaluation: PpgEvaluation = PpgEvaluation(
        accepted = false,
        provenance = PotosDataProvenance.SIMULATED_OR_PREDEFINED,
        bpm = null,
        sqi01 = 0f,
        hrvRmssdMs = null,
        rrIntervalsCount = 0,
        fingerDetected = false,
        meanRed = 0f,
        meanGreen = 0f,
        meanBlue = 0f,
        reason = "idle",
    )
        private set

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var autoStopRunnable: Runnable? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var statusCallback: ((String) -> Unit)? = null

    fun isFingerCoveringLens(meanRed: Float, meanGreen: Float, meanBlue: Float): Boolean =
        meanRed >= 95f && meanRed > meanGreen * 1.42f && meanRed > meanBlue * 1.60f

    fun ingestRgbMeanSample(r: Float, g: Float, b: Float, tsMs: Long): PpgEvaluation {
        val finger = isFingerCoveringLens(r, g, b)
        if (!finger) {
            val res = PpgEvaluation(
                accepted = false,
                provenance = PotosDataProvenance.MEASURED_LOW_SQI_ABSTAIN,
                bpm = null,
                sqi01 = 0f,
                hrvRmssdMs = null,
                rrIntervalsCount = 0,
                fingerDetected = false,
                meanRed = r,
                meanGreen = g,
                meanBlue = b,
                reason = "no_finger_red_dominance",
            )
            lastEvaluation = res
            return res
        }

        val orderedRed: FloatArray
        val orderedTs: LongArray
        synchronized(ringLock) {
            // Reset ring if gap > 2.5s between frames
            if (ringCount > 0) {
                val prevIdx = (ringHead + RING_CAPACITY - 1) % RING_CAPACITY
                if (tsMs < tsRing[prevIdx] || (tsMs - tsRing[prevIdx]) > 2500L) {
                    redRing.fill(0f)
                    tsRing.fill(0L)
                    ringHead = 0
                    ringCount = 0
                }
            }
            redRing[ringHead] = r
            tsRing[ringHead] = tsMs
            ringHead = (ringHead + 1) % RING_CAPACITY
            if (ringCount < RING_CAPACITY) ringCount++

            orderedRed = FloatArray(ringCount)
            orderedTs = LongArray(ringCount)
            val start = (ringHead + RING_CAPACITY - ringCount) % RING_CAPACITY
            for (i in 0 until ringCount) {
                val idx = (start + i) % RING_CAPACITY
                orderedRed[i] = redRing[idx]
                orderedTs[i] = tsRing[idx]
            }
        }

        val eval = evaluateOrderedRedSeries(orderedRed, orderedTs, r, g, b)
        lastEvaluation = eval
        return eval
    }

    private fun evaluateOrderedRedSeries(
        red: FloatArray,
        ts: LongArray,
        meanR: Float,
        meanG: Float,
        meanB: Float,
    ): PpgEvaluation {
        val n = red.size
        if (n < 28 || (ts[n - 1] - ts[0]) < 2600L) {
            val fill = (n / 36f).coerceIn(0f, 0.35f)
            return PpgEvaluation(
                accepted = false,
                provenance = PotosDataProvenance.MEASURED_LOW_SQI_ABSTAIN,
                bpm = null,
                sqi01 = fill,
                hrvRmssdMs = null,
                rrIntervalsCount = 0,
                fingerDetected = true,
                meanRed = meanR,
                meanGreen = meanG,
                meanBlue = meanB,
                reason = "warming_buffer_${n}",
            )
        }

        val durationSec = ((ts[n - 1] - ts[0]).coerceAtLeast(1L)) / 1000f
        val fs = ((n - 1) / durationSec).coerceIn(4f, 60f)

        // Approximate 0.75..2.80 Hz band-pass in RAM: remove slow baseline mean, smooth high-freq noise
        val slowWin = max(5, (fs * 1.33f).toInt() or 1)
        val fastWin = max(1, (fs * 0.12f).toInt())
        val detrended = FloatArray(n)
        for (i in 0 until n) {
            val lo = max(0, i - slowWin / 2)
            val hi = min(n - 1, i + slowWin / 2)
            var sum = 0f
            for (k in lo..hi) sum += red[k]
            detrended[i] = red[i] - (sum / (hi - lo + 1))
        }
        val filtered = FloatArray(n)
        var meanF = 0f
        for (i in 0 until n) {
            val lo = max(0, i - fastWin)
            val hi = min(n - 1, i + fastWin)
            var sum = 0f
            for (k in lo..hi) sum += detrended[k]
            val v = sum / (hi - lo + 1)
            filtered[i] = v
            meanF += v
        }
        meanF /= n.toFloat()

        var varSum = 0f
        var maxAbs = 0f
        for (v in filtered) {
            val d = v - meanF
            varSum += d * d
            if (abs(d) > maxAbs) maxAbs = abs(d)
        }
        val std = sqrt(varSum / n.toFloat())
        if (std < 0.08f) {
            return PpgEvaluation(
                accepted = false,
                provenance = PotosDataProvenance.MEASURED_LOW_SQI_ABSTAIN,
                bpm = null,
                sqi01 = 0.15f,
                hrvRmssdMs = null,
                rrIntervalsCount = 0,
                fingerDetected = true,
                meanRed = meanR,
                meanGreen = meanG,
                meanBlue = meanB,
                reason = "flat_signal_low_ac",
            )
        }

        // Peak detection with physiological refractory window (350..1450 ms -> ~41..171 BPM)
        val threshold = meanF + std * 0.38f
        val peakTimes = ArrayList<Long>(16)
        for (i in 1 until n - 1) {
            val cur = filtered[i]
            if (cur >= threshold && cur >= filtered[i - 1] && cur > filtered[i + 1]) {
                val t = ts[i]
                if (peakTimes.isEmpty() || (t - peakTimes.last()) >= 350L) {
                    peakTimes.add(t)
                } else {
                    val prevIdx = ts.indexOfFirst { it == peakTimes.last() }
                    if (prevIdx >= 0 && cur > filtered[prevIdx]) {
                        peakTimes[peakTimes.lastIndex] = t
                    }
                }
            }
        }

        val rrMs = ArrayList<Float>(16)
        for (i in 1 until peakTimes.size) {
            val dt = (peakTimes[i] - peakTimes[i - 1]).toFloat()
            if (dt in 350f..1450f) rrMs.add(dt)
        }
        if (rrMs.size < MIN_RR_COUNT) {
            return PpgEvaluation(
                accepted = false,
                provenance = PotosDataProvenance.MEASURED_LOW_SQI_ABSTAIN,
                bpm = null,
                sqi01 = (0.20f + 0.12f * rrMs.size).coerceAtMost(0.55f),
                hrvRmssdMs = null,
                rrIntervalsCount = rrMs.size,
                fingerDetected = true,
                meanRed = meanR,
                meanGreen = meanG,
                meanBlue = meanB,
                reason = "insufficient_rr_${rrMs.size}",
            )
        }

        val sortedRr = rrMs.sorted()
        val medianRr = sortedRr[sortedRr.size / 2]
        val meanRr = rrMs.average().toFloat()
        var rrVar = 0f
        for (x in rrMs) {
            val d = x - meanRr
            rrVar += d * d
        }
        val rrStd = sqrt(rrVar / rrMs.size.toFloat())
        val cv = (rrStd / meanRr.coerceAtLeast(1f)).coerceIn(0f, 1f)

        var diffSqSum = 0f
        var diffCount = 0
        for (i in 1 until rrMs.size) {
            val diff = rrMs[i] - rrMs[i - 1]
            diffSqSum += diff * diff
            diffCount++
        }
        val rmssd = if (diffCount > 0) sqrt(diffSqSum / diffCount.toFloat()) else null

        val bpm = (60_000f / medianRr).coerceIn(38f, 185f)
        val regularity = (1f - cv * 2.6f).coerceIn(0f, 1f)
        val acScore = (std / 0.85f).coerceIn(0.15f, 1f)
        val coverage = (rrMs.size / 5f).coerceIn(0.5f, 1f)
        val sqi = (0.58f * regularity + 0.24f * acScore + 0.18f * coverage).coerceIn(0f, 1f)
        val accepted = rrMs.size >= MIN_RR_COUNT && sqi >= MIN_ACCEPT_SQI && bpm in 38f..185f

        return PpgEvaluation(
            accepted = accepted,
            provenance = if (accepted) PotosDataProvenance.MEASURED_VALIDATED else PotosDataProvenance.MEASURED_LOW_SQI_ABSTAIN,
            bpm = if (accepted) bpm else null,
            sqi01 = sqi,
            hrvRmssdMs = if (accepted) rmssd else null,
            rrIntervalsCount = rrMs.size,
            fingerDetected = true,
            meanRed = meanR,
            meanGreen = meanG,
            meanBlue = meanB,
            reason = if (accepted) "valid_ppg_lock" else String.format(Locale.US, "low_sqi_%.2f", sqi),
        )
    }

    fun resetBuffers() {
        synchronized(ringLock) {
            redRing.fill(0f)
            tsRing.fill(0L)
            ringHead = 0
            ringCount = 0
        }
        lastEvaluation = PpgEvaluation(
            accepted = false,
            provenance = PotosDataProvenance.SIMULATED_OR_PREDEFINED,
            bpm = null,
            sqi01 = 0f,
            hrvRmssdMs = null,
            rrIntervalsCount = 0,
            fingerDetected = false,
            meanRed = 0f,
            meanGreen = 0f,
            meanBlue = 0f,
            reason = "zeroized",
        )
    }

    @SuppressLint("MissingPermission")
    fun startOptInFingerPpgSession(
        context: Context,
        useTorch: Boolean = true,
        onStatus: ((String) -> Unit)? = null,
    ): Boolean {
        val appCtx = context.applicationContext
        if (!PotosBiometricEngine.consentMode(appCtx).allowsSensors) {
            onStatus?.invoke("Consent abstained: switch to Local Sensors (Opt-In) first.")
            return false
        }
        if (appCtx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            onStatus?.invoke("Camera permission not granted for opt-in finger PPG.")
            return false
        }
        stopFingerPpgSession()
        resetBuffers()
        statusCallback = onStatus

        return runCatching {
            val cm = appCtx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return false
            val backId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: return false
            val hasFlash = cm.getCameraCharacteristics(backId)
                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true

            val ht = HandlerThread("senvia-potos-ppg").also { it.start() }
            cameraThread = ht
            val handler = Handler(ht.looper)
            cameraHandler = handler

            val reader = ImageReader.newInstance(176, 144, ImageFormat.YUV_420_888, 2)
            imageReader = reader
            reader.setOnImageAvailableListener({ rdr ->
                val img = rdr.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val planes = img.planes
                    val yBuf = planes[0].buffer
                    val uBuf = planes[1].buffer
                    val vBuf = planes[2].buffer
                    val yRow = planes[0].rowStride
                    val yPix = planes[0].pixelStride
                    val uRow = planes[1].rowStride
                    val uPix = planes[1].pixelStride
                    val vRow = planes[2].rowStride
                    val vPix = planes[2].pixelStride
                    val cw = min(64, img.width)
                    val ch = min(64, img.height)
                    val x0 = (img.width - cw) / 2
                    val y0 = (img.height - ch) / 2
                    var rSum = 0.0
                    var gSum = 0.0
                    var bSum = 0.0
                    var count = 0
                    for (py in y0 until y0 + ch step 2) {
                        for (px in x0 until x0 + cw step 2) {
                            val yIdx = py * yRow + px * yPix
                            val uIdx = (py / 2) * uRow + (px / 2) * uPix
                            val vIdx = (py / 2) * vRow + (px / 2) * vPix
                            val yVal = (yBuf.get(yIdx).toInt() and 0xFF).toFloat()
                            val uVal = (uBuf.get(uIdx).toInt() and 0xFF) - 128f
                            val vVal = (vBuf.get(vIdx).toInt() and 0xFF) - 128f
                            val r = (yVal + 1.402f * vVal).coerceIn(0f, 255f)
                            val g = (yVal - 0.344136f * uVal - 0.714136f * vVal).coerceIn(0f, 255f)
                            val b = (yVal + 1.772f * uVal).coerceIn(0f, 255f)
                            rSum += r; gSum += g; bSum += b; count++
                        }
                    }
                    if (count > 0) {
                        val ev = ingestRgbMeanSample(
                            (rSum / count).toFloat(),
                            (gSum / count).toFloat(),
                            (bSum / count).toFloat(),
                            SystemClock.elapsedRealtime(),
                        )
                        PotosBiometricEngine.ingestValidatedPpgEvaluation(ev)
                    }
                } catch (_: Throwable) {
                } finally {
                    img.close()
                }
            }, handler)

            cm.openCamera(backId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    runCatching {
                        val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                            addTarget(reader.surface)
                            set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                            if (useTorch && hasFlash) {
                                set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
                            }
                        }
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(listOf(reader.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(session: CameraCaptureSession) {
                                captureSession = session
                                runCatching { session.setRepeatingRequest(req.build(), null, handler) }
                                sessionActive = true
                                sessionStartedAtMs = SystemClock.uptimeMillis()
                                statusCallback?.invoke("Finger PPG active (RAM-only, 25s auto-stop)")
                            }
                            override fun onConfigureFailed(session: CameraCaptureSession) {
                                stopFingerPpgSession()
                                statusCallback?.invoke("Finger PPG camera session failed")
                            }
                        }, handler)
                    }.onFailure {
                        stopFingerPpgSession()
                        statusCallback?.invoke("Finger PPG start error")
                    }
                }
                override fun onDisconnected(camera: CameraDevice) {
                    stopFingerPpgSession()
                }
                override fun onError(camera: CameraDevice, error: Int) {
                    stopFingerPpgSession()
                    statusCallback?.invoke("Finger PPG camera error ($error)")
                }
            }, handler)

            val rStop = Runnable {
                stopFingerPpgSession()
                statusCallback?.invoke("Finger PPG auto-stopped (25s privacy window)")
            }
            autoStopRunnable = rStop
            mainHandler.postDelayed(rStop, AUTO_STOP_MS)
            sessionActive = true
            sessionStartedAtMs = SystemClock.uptimeMillis()
            true
        }.getOrElse {
            stopFingerPpgSession()
            onStatus?.invoke("Finger PPG unavailable: ${it.javaClass.simpleName}")
            false
        }
    }

    fun stopFingerPpgSession() {
        autoStopRunnable?.let { mainHandler.removeCallbacks(it) }
        autoStopRunnable = null
        sessionActive = false
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { cameraThread?.quitSafely() }
        cameraThread = null
        cameraHandler = null
        statusCallback = null
    }
}

/**
 * Bluetooth SIG Heart Rate Service (`0x180D`) / Heart Rate Measurement (`0x2A37`) parser.
 */
object PotosBleHrsParser {
    const val SERVICE_HEART_RATE_UUID = "0000180d-0000-1000-8000-00805f9b34fb"
    const val CHAR_HEART_RATE_MEASUREMENT_UUID = "00002a37-0000-1000-8000-00805f9b34fb"

    fun parseBleHrmPacket(payload: ByteArray): BleHrmReading? {
        if (payload.size < 2) return null
        val flags = payload[0].toInt() and 0xFF
        val isUint16Hr = (flags and 0x01) != 0
        val contactBits = (flags shr 1) and 0x03
        val contactSupported = (contactBits and 0x02) != 0
        val contactDetected = contactBits == 0x03
        val energyPresent = (flags and 0x08) != 0
        val rrPresent = (flags and 0x10) != 0

        var idx = 1
        val hrBpm = if (isUint16Hr) {
            if (idx + 2 > payload.size) return null
            val lo = payload[idx].toInt() and 0xFF
            val hi = payload[idx + 1].toInt() and 0xFF
            idx += 2
            lo or (hi shl 8)
        } else {
            val v = payload[idx].toInt() and 0xFF
            idx += 1
            v
        }

        val energyKj: Int? = if (energyPresent) {
            if (idx + 2 > payload.size) return null
            val lo = payload[idx].toInt() and 0xFF
            val hi = payload[idx + 1].toInt() and 0xFF
            idx += 2
            lo or (hi shl 8)
        } else null

        val rrList = ArrayList<Float>()
        if (rrPresent) {
            while (idx + 1 < payload.size) {
                val lo = payload[idx].toInt() and 0xFF
                val hi = payload[idx + 1].toInt() and 0xFF
                idx += 2
                val ticks1024 = lo or (hi shl 8)
                rrList.add((ticks1024 * 1000f) / 1024f)
            }
        }

        var rmssd: Float? = null
        if (rrList.size >= 2) {
            var sumSq = 0f
            for (i in 1 until rrList.size) {
                val d = rrList[i] - rrList[i - 1]
                sumSq += d * d
            }
            rmssd = sqrt(sumSq / (rrList.size - 1).toFloat())
        }

        val validRange = hrBpm in 30..220
        val contactOk = !contactSupported || contactDetected
        val valid = validRange && contactOk
        val sqi = when {
            !valid -> 0.20f
            rrList.size >= 2 -> 0.94f
            else -> 0.85f
        }
        return BleHrmReading(
            heartRateBpm = hrBpm,
            sensorContactSupported = contactSupported,
            sensorContactDetected = contactDetected,
            energyExpendedKj = energyKj,
            rrIntervalsMs = rrList,
            hrvRmssdMs = if (valid) rmssd else null,
            sqi01 = sqi,
            provenance = if (valid) PotosDataProvenance.MEASURED_VALIDATED else PotosDataProvenance.MEASURED_LOW_SQI_ABSTAIN,
        )
    }
}

/**
 * Enforces strict zero-retention RAM-only storage for all physiological signals.
 */
object PotosPrivacyAndRetentionGuard {
    const val LEGACY_MANUAL_BPM_KEY = "potos_manual_target_bpm"
    private val FORBIDDEN_KEY_TOKENS = listOf("bpm", "heart", "hrv", "ppg", "ecg", "pulse", "rr_interval", "biometric_sample")
    private val FORBIDDEN_FILE_TOKENS = listOf("ppg_", "hrv_", "ecg_", "biometric_dump", "heart_history")

    fun auditZeroRetentionKeysAndFiles(
        prefKeys: Set<String>,
        fileNames: List<String>,
    ): ZeroRetentionAuditResult {
        val badKeys = prefKeys.filter { k ->
            val low = k.lowercase(Locale.US)
            FORBIDDEN_KEY_TOKENS.any { it in low }
        }.sorted()
        val badFiles = fileNames.filter { name ->
            val low = name.lowercase(Locale.US)
            FORBIDDEN_FILE_TOKENS.any { it in low }
        }.sorted()
        val legacy = LEGACY_MANUAL_BPM_KEY in prefKeys
        val compliant = badKeys.isEmpty() && badFiles.isEmpty() && !legacy
        val summary = if (compliant) {
            "PASS (zero persisted biometric keys/files)"
        } else {
            "FAIL (keys=$badKeys, files=$badFiles, legacy=$legacy)"
        }
        return ZeroRetentionAuditResult(compliant, badKeys, badFiles, legacy, summary)
    }

    fun auditZeroRetentionCompliance(context: Context): ZeroRetentionAuditResult {
        val appCtx = context.applicationContext
        val prefKeys = appCtx.getSharedPreferences(PotosBiometricEngine.PREFS_NAME, Context.MODE_PRIVATE).all.keys
        val files = ArrayList<String>()
        appCtx.filesDir?.listFiles()?.forEach { files.add(it.name) }
        appCtx.cacheDir?.listFiles()?.forEach { files.add(it.name) }
        return auditZeroRetentionKeysAndFiles(prefKeys, files)
    }

    fun scrubLegacyBiometricPrefs(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(PotosBiometricEngine.PREFS_NAME, Context.MODE_PRIVATE)
        val keysToRemove = prefs.all.keys.filter { k ->
            val low = k.lowercase(Locale.US)
            k == LEGACY_MANUAL_BPM_KEY || FORBIDDEN_KEY_TOKENS.any { it in low }
        }
        if (keysToRemove.isNotEmpty()) {
            val ed = prefs.edit()
            for (k in keysToRemove) ed.remove(k)
            ed.apply()
        }
        return keysToRemove.size
    }

    fun zeroizeAllBiometricState(context: Context): String {
        val appCtx = context.applicationContext
        PotosPpgSignalValidator.stopFingerPpgSession()
        PotosPpgSignalValidator.resetBuffers()
        PotosBiometricEngine.zeroizeVolatileState()
        PotosBiometricEngine.detachLocalSensors()
        PotosBiometricEngine.setConsentMode(appCtx, PotosBiometricEngine.PotosConsentMode.ABSTAIN_BASELINE_ONLY)
        val scrubbedKeys = scrubLegacyBiometricPrefs(appCtx)
        var deletedFiles = 0
        listOfNotNull(appCtx.filesDir, appCtx.cacheDir).forEach { dir ->
            dir.listFiles()?.forEach { f: File ->
                val low = f.name.lowercase(Locale.US)
                if (FORBIDDEN_FILE_TOKENS.any { it in low } && f.delete()) deletedFiles++
            }
        }
        val purgedMem = runCatching { SentiaUserMemoryAndCareEngine.purgeSensitiveAndLegacyMemory(appCtx) }.getOrDefault(0)
        runCatching {
            PotosHumanCoordinationHub.emitGovernanceDecisionToGlyphstream(
                "POTOS_ZEROIZE",
                "consent=abstain_baseline_only scrubbedKeys=$scrubbedKeys deletedFiles=$deletedFiles purgedMem=$purgedMem",
            )
        }
        return "{\"event\":\"potos_zeroize\",\"ok\":true,\"scrubbedKeys\":$scrubbedKeys,\"deletedFiles\":$deletedFiles,\"purgedMemoryItems\":$purgedMem,\"consent\":\"abstain_baseline_only\"}"
    }
}
