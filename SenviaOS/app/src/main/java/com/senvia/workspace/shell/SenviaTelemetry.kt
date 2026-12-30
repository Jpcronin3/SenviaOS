package com.senvia.workspace.shell

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.Handler
import android.os.Process
import android.os.SystemClock
import android.view.Surface
import android.view.WindowManager
import com.senvia.workspace.config.SenviaPreferences
import java.io.File
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

class SenviaTelemetry(
    private val appContext: Context,
    private val bgHandler: Handler,
) : SensorEventListener {

    data class WirelessIfRate(
        val name: String,
        val kind: String,
        val rxBytesPerSec: Long,
        val txBytesPerSec: Long,
    )

    fun interface AiListener {
        fun onAiStateChanged(aiState: Int, aiRevision: Long)
    }

    fun interface WakeListener {
        fun onTelemetryChanged(reasonMask: Int)
    }

    val samples = ShortArray(SAMPLE_CAPACITY)
    val maxTrackedCores: Int = detectPhysicalCoreCount()
    val corePermille = IntArray(8)
    val coreSamples = ShortArray(8 * SAMPLE_CAPACITY)
    val coreFreqMhz = IntArray(8)
    @Volatile var cpuFreqDirty: Boolean = false
        private set
    @Volatile var ioReadBytesPerSec: Long = 0L
        private set
    @Volatile var ioWriteBytesPerSec: Long = 0L
        private set
    @Volatile var ioVfsReadTotalBytes: Long = 0L
        private set
    @Volatile var ioVfsWriteTotalBytes: Long = 0L
        private set
    @Volatile var ioBlockReadTotalBytes: Long = 0L
        private set
    @Volatile var ioBlockWriteTotalBytes: Long = 0L
        private set
    @Volatile var ioReadSyscallsPerSec: Int = 0
        private set
    @Volatile var ioWriteSyscallsPerSec: Int = 0
        private set
    @Volatile var ioProvenance: String = "PROC_SELF_IO"
        private set
    val ioReadHistoryKbps = IntArray(48)
    val ioWriteHistoryKbps = IntArray(48)
    @Volatile var ioHistoryWriteIdx: Int = 0
        private set
    @Volatile var llmWorkerCoreMask: Int = 0
        private set
    @Volatile var cpuLanesMode: Boolean = true
        private set
    @Volatile var llmDecodeThreads: Int = 4
        private set
    @Volatile var llmBatchThreads: Int = 4
        private set
    val triadicStates = ByteArray(TRIADIC_NODE_COUNT) { STATE_LOADING }

    @Volatile var writeIndex = 0
    @Volatile var cpu = 0
    @Volatile var memory = 0
    @Volatile var disk = 0
    @Volatile var diskUsedBytes = 0L
    @Volatile var diskTotalBytes = 0L
    @Volatile var pressureHpa = 0f
    @Volatile var thermal = 0
    @Volatile var batteryTempDeciC = 280
    @Volatile var batteryPercent = 100
    @Volatile var audio = 0
    @Volatile var llm = 0
    @Volatile var llmLoading = false
    @Volatile var llmFailed = false
    @Volatile var firewall = 0
    @Volatile var grove = 1000
    @Volatile var ai = if (SenviaPreferences.sentiaCoreActive(appContext)) AI_READY else AI_PAUSED

    @Volatile var wirelessRates: List<WirelessIfRate> = emptyList()
        private set

    @Volatile var azimuthDeg: Float = 0f
    @Volatile var pitchDeg: Float = 0f
    @Volatile var rollDeg: Float = 0f
    @Volatile var virtualDeckRotationDeg: Float = 0f
        private set
    @Volatile var hasMagnetometer: Boolean = false
        private set
    @Volatile var hasPhysicalMagnetometer: Boolean = false
        private set
    @Volatile var hasPhysicalGyroscope: Boolean = false
        private set
    @Volatile var headingSourceTag: String = "REF"
        private set
    @Volatile var earShockDetected: Boolean = false
        private set
    @Volatile var earHazardCode: Int = 0
        private set
    @Volatile var earDetLevel: Int = 0
        private set
    @Volatile var earAmbientDbaX10: Int = 380
        private set
    @Volatile var earHorizonBioDeciM: Int = 35
        private set
    @Volatile var earHorizonMechM: Int = 180
    @Volatile var earImportancePermille: Int = 120
    @Volatile var earHabituationPermille: Int = 0
    @Volatile var earEngramCount: Int = 0
    @Volatile var earReticuleGlyph: Int = 0
        private set

    val earHazardBannerText: String
        get() = when (earHazardCode) {
            2 -> "ACOUSTIC DANGER: LOOMING APPROACH [TAP TO ACK]"
            3 -> "ACOUSTIC DANGER: IMPULSIVE SHOCK [TAP TO ACK]"
            4 -> "ACOUSTIC DANGER: ALARM CARRIER [TAP TO ACK]"
            else -> ""
        }
    private var lastGyroNs: Long = 0L

    @Volatile var cpuRevision = 1L; private set
    @Volatile var samplesRevision = 1L; private set
    @Volatile var memoryRevision = 1L; private set
    @Volatile var diskRevision = 1L; private set
    @Volatile var thermalRevision = 1L; private set
    @Volatile var aiRevision = 1L; private set
    @Volatile var audioRevision = 1L; private set
    @Volatile var llmRevision = 1L; private set
    @Volatile var firewallRevision = 1L; private set
    @Volatile var groveRevision = 1L; private set
    @Volatile var triadicRevision = 1L; private set
    @Volatile var netRevision = 1L; private set
    @Volatile var compassRevision = 1L; private set

    @Volatile var sampleIntervalMs = 250L
    @Volatile private var running = false

    private val aiListeners = CopyOnWriteArrayList<AiListener>()
    private val wakeListeners = CopyOnWriteArrayList<WakeListener>()

    private val scratch = ByteArray(2048)
    private var prevTotal = 0L
    private var prevIdle = 0L
    private val prevCoreTotal = LongArray(8)
    private val prevCoreIdle = LongArray(8)
    private val prevTidTicks = HashMap<Int, Long>()
    private var prevSelfJiffies = 0L
    private var prevSelfWallMs = 0L
    private var hasSampledOnce = false
    private var pollTickCount = 0
    private val coreCount = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    private val prevIfCounters = HashMap<String, Pair<Long, Long>>()
    private var prevNetSampleElapsedMs = 0L
    private var prevIoElapsedMs = 0L
    private var prevIoEffReadBytes = 0L
    private var prevIoEffWriteBytes = 0L
    private var prevIoSyscr = 0L
    private var prevIoSyscw = 0L

    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val locationManager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val headingCalPrefs = appContext.getSharedPreferences("senvia_imu_heading_cal", Context.MODE_PRIVATE)
    private var passiveGpsRegistered = false
    private val passiveGpsListener = LocationListener { loc: Location ->
        if (!hasPhysicalMagnetometer && loc.hasBearing() && loc.speed >= 0.75f) {
            setManualHeadingDeg(loc.bearing, persist = true, sourceTag = "GPS")
        }
    }
    private var sensorsRegistered = false
    private var hasFusedRotationVec = false
    private var rotVecZeroEvents = 0
    private val accelVec = FloatArray(3)
    private val magVec = FloatArray(3)
    private var hasAccel = false
    private var hasMag = false
    private val rotMatrix = FloatArray(9).apply { this[0] = 1f; this[4] = 1f; this[8] = 1f }
    private val remappedRotMatrix = FloatArray(9).apply { this[0] = 1f; this[4] = 1f; this[8] = 1f }
    private val smoothRotMatrix = FloatArray(9).apply {
        val savedYaw = headingCalPrefs.getFloat("manual_heading_deg", 0f)
        val normYaw = ((savedYaw % 360f) + 360f) % 360f
        azimuthDeg = normYaw
        buildGravityYawRotationMatrix(0f, 0f, 1f, normYaw, this)
    }
    private var hasSmoothRotInit = false
    private val inclinationMatrix = FloatArray(9)
    private var rawUntaredPitchDeg: Float = 0f
    private var rawUntaredRollDeg: Float = 0f
    private var lastSensorNotifyMs = 0L

    private data class CpuFreqBank(val files: Array<File?>, val minKhz: LongArray, val maxKhz: LongArray)

    private fun detectPhysicalCoreCount(): Int {
        val runtimeCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        fun parseCpuRangeFile(path: String): Int {
            return runCatching {
                val f = File(path)
                if (!f.canRead()) return@runCatching 0
                val raw = f.readText(Charsets.US_ASCII).trim()
                var maxId = -1
                for (part in raw.split(',')) {
                    val p = part.trim()
                    if (p.isEmpty()) continue
                    val dash = p.indexOf('-')
                    val hi = if (dash >= 0) p.substring(dash + 1).trim().toIntOrNull() else p.toIntOrNull()
                    if (hi != null && hi > maxId) maxId = hi
                }
                if (maxId >= 0) maxId + 1 else 0
            }.getOrDefault(0)
        }
        val sysPossible = parseCpuRangeFile("/sys/devices/system/cpu/possible")
        val sysPresent = parseCpuRangeFile("/sys/devices/system/cpu/present")
        var sysDirCount = 0
        for (i in 0 until 8) {
            if (File("/sys/devices/system/cpu/cpu$i").isDirectory) sysDirCount = i + 1
        }
        return maxOf(runtimeCores, sysPossible, sysPresent, sysDirCount).coerceIn(1, 8)
    }

    private fun parseCpuIdList(raw: String): List<Int> {
        val out = ArrayList<Int>()
        for (tok in raw.trim().split(Regex("[\\s,]+"))) {
            if (tok.isEmpty()) continue
            val dash = tok.indexOf('-')
            if (dash > 0) {
                val a = tok.substring(0, dash).toIntOrNull()
                val b = tok.substring(dash + 1).toIntOrNull()
                if (a != null && b != null && a <= b) {
                    for (c in a..b) if (c in 0 until 8) out.add(c)
                }
            } else {
                val v = tok.toIntOrNull()
                if (v != null && v in 0 until 8) out.add(v)
            }
        }
        return out
    }

    private fun probeCpuFreqBank(): CpuFreqBank {
        val files = arrayOfNulls<File>(8)
        val minKhz = LongArray(8)
        val maxKhz = LongArray(8)

        fun readClusterFreqTuple(dir: File): Triple<File, Long, Long>? {
            val cur = File(dir, "scaling_cur_freq").takeIf { it.canRead() }
                ?: File(dir, "cpuinfo_cur_freq").takeIf { it.canRead() }
                ?: return null
            val maxF = readSysfsLong(File(dir, "cpuinfo_max_freq"))
                .takeIf { it > 0L } ?: readSysfsLong(File(dir, "scaling_max_freq"))
            val minF = readSysfsLong(File(dir, "cpuinfo_min_freq"))
                .takeIf { it >= 0L } ?: readSysfsLong(File(dir, "scaling_min_freq")).coerceAtLeast(0L)
            return if (maxF > minF) Triple(cur, minF, maxF) else null
        }

        // 1) Scan big.LITTLE / tri-cluster cpufreq policies (`policy0`, `policy4`, `policy6`, `policy7`)
        val policyDir = File("/sys/devices/system/cpu/cpufreq")
        val policies = runCatching { policyDir.listFiles() }.getOrNull().orEmpty()
        for (pDir in policies) {
            if (!pDir.isDirectory || !pDir.name.startsWith("policy")) continue
            val tup = readClusterFreqTuple(pDir) ?: continue
            val relFile = File(pDir, "related_cpus")
            val affFile = File(pDir, "affected_cpus")
            val relRaw = when {
                relFile.canRead() -> runCatching { relFile.readText(Charsets.US_ASCII) }.getOrNull()
                affFile.canRead() -> runCatching { affFile.readText(Charsets.US_ASCII) }.getOrNull()
                else -> null
            } ?: pDir.name.removePrefix("policy")
            for (c in parseCpuIdList(relRaw)) {
                if (files[c] == null) {
                    files[c] = tup.first
                    minKhz[c] = tup.second
                    maxKhz[c] = tup.third
                }
            }
        }

        // 2) Direct per-core sysfs scan for all 8 cores (`cpu0..cpu7`)
        for (idx in 0 until 8) {
            if (files[idx] != null) continue
            val base = File("/sys/devices/system/cpu/cpu$idx/cpufreq")
            val tup = readClusterFreqTuple(base) ?: continue
            files[idx] = tup.first
            minKhz[idx] = tup.second
            maxKhz[idx] = tup.third
        }

        // 3) Inherit cluster policy leader for secondary cores whose symlink is SELinux-restricted
        for (idx in 0 until maxTrackedCores) {
            if (files[idx] != null) continue
            var leader = -1
            for (back in idx - 1 downTo 0) {
                if (files[back] != null) {
                    leader = back
                    break
                }
            }
            if (leader < 0) {
                for (fwd in idx + 1 until 8) {
                    if (files[fwd] != null) {
                        leader = fwd
                        break
                    }
                }
            }
            if (leader >= 0) {
                files[idx] = files[leader]
                minKhz[idx] = minKhz[leader]
                maxKhz[idx] = maxKhz[leader]
            }
        }
        return CpuFreqBank(files, minKhz, maxKhz)
    }

    private val cpuFreqBank: CpuFreqBank = probeCpuFreqBank()
    private val cpuCurFreqFiles: Array<File?> = cpuFreqBank.files
    private val cpuMinFreqKhz: LongArray = cpuFreqBank.minKhz
    private val cpuMaxFreqKhz: LongArray = cpuFreqBank.maxKhz

    internal val isCompactLowRamDevice: Boolean = runCatching {
        val txt = File("/proc/meminfo").readText(Charsets.US_ASCII)
        val line = txt.lineSequence().firstOrNull { it.startsWith("MemTotal:") } ?: ""
        val totalKb = firstLong(line)
        totalKb in 1L..3_700_000L
    }.getOrDefault(false)
    @Volatile private var lastLlmPortProbeMs: Long = 0L
    @Volatile private var cachedLlmPortPermille: Int = 0

    init {
        cpuLanesMode = SenviaPreferences.cpuGraphMode(appContext) == SenviaPreferences.CPU_GRAPH_LANES
        llmDecodeThreads = SenviaPreferences.llmThreads(appContext)
        llmBatchThreads = SenviaPreferences.llmBatchThreads(appContext)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            val mask = pollKernel()
            if (mask != SenviaReason.NONE) {
                for (w in wakeListeners) w.onTelemetryChanged(mask)
            }
            // Inner Peace mode: keep homepage stats (CPU, RAM, Disk, Thermal, Wireless) alive at calm 0.4 Hz (2500ms)
            // when SentiaCore AI/sims/pose sensors are paused; telemetry.stop() still drops to 0 Hz off-home.
            val minSampleMs = if (isCompactLowRamDevice) 1250L else 80L
            val delayMs = if (ai == AI_READY) sampleIntervalMs.coerceIn(minSampleMs, 10_000L) else 2500L
            bgHandler.postDelayed(this, delayMs)
        }
    }


    data class TriadicComponentInsight(
        val index: Int,
        val code: String,
        val name: String,
        val stateName: String,
        val colorLabel: String,
        val summary: String,
        val targetAction: SenviaActionId,
    )

    fun describeTriadicComponent(index: Int): TriadicComponentInsight {
        val idx = index.coerceIn(0, TRIADIC_NODE_COUNT - 1)
        val st = triadicStates[idx]
        val (stName, colLabel) = when (st) {
            STATE_FUNCTIONAL -> "FUNCTIONAL" to "YELLOW (#FACC15)"
            STATE_PENDING_LOAD -> "PENDING LOAD" to "GREEN (#22C55E)"
            STATE_LOADING -> "LOADING / ACTIVE" to "BLUE (#38BDF8)"
            else -> "FAILED / FAULT" to "RED (#EF4444)"
        }
        return when (idx) {
            0 -> TriadicComponentInsight(
                idx, "CORE", "Sentia Cognitive Core", stName, colLabel,
                if (ai == AI_READY) "Active at 24 fps dirty-gated cadence; tap Cognitive Core hex to pause/resume."
                else "Paused in low-power standby; tap Cognitive Core hex to activate.",
                SenviaActionId.TOGGLE_AI,
            )
            1 -> TriadicComponentInsight(
                idx, "LIBR", "Knowledge Library & Axiom DB", stName, colLabel,
                "Authoritative SQLite store (ACCEPTED_K) + Engineering/Physics Axiom catalog.",
                SenviaActionId.OPEN_GROVE,
            )
            2 -> TriadicComponentInsight(
                idx, "LLM", "Local GGUF Inference Engine", stName, colLabel,
                when {
                    llm >= 1000 -> "LIVE: Local LLM server bound and accepting chat completions."
                    llmLoading -> "LOADING: Mapping GGUF model tensors into memory."
                    llmFailed -> "FAILED: Check model path or stage binaries in WebUI / Cfg."
                    else -> "PENDING LOAD: Open WebUI and select a .gguf model to start inference."
                },
                SenviaActionId.OPEN_WEBUI,
            )
            3 -> TriadicComponentInsight(
                idx, "WEBU", "Sentia Loopback WebUI (:8088)", stName, colLabel,
                "Same-origin HTTP server at 127.0.0.1:8088 piping chat to :8081 / :8080 / :11434.",
                SenviaActionId.OPEN_WEBUI,
            )
            4 -> TriadicComponentInsight(
                idx, "PTY", "POSIX Native PTY Shell", stName, colLabel,
                "C11 openpty(/dev/ptmx) terminal anchored in user space (/storage/emulated/0/Senvia/Home).",
                SenviaActionId.OPEN_TERMINAL,
            )
            5 -> TriadicComponentInsight(
                idx, "GUAR", "Sovereign Packet Guard", stName, colLabel,
                if (firewall >= 500) "ACTIVE: Local TUN sinkhole enforcing app restrictions & access requests."
                else "STANDBY: Open Guard to restrict apps or inspect outbound network access requests.",
                SenviaActionId.OPEN_FIREWALL,
            )
            6 -> TriadicComponentInsight(
                idx, "CPU0", "Per-Core CPU & LLM Thread Pool", stName, colLabel,
                "Aggregate: ${"%.1f".format(cpu / 10f)}% across $maxTrackedCores cores • LLM -t $llmDecodeThreads / -tb $llmBatchThreads\n" +
                    (0 until maxTrackedCores).joinToString(" | ") { c -> "C$c ${corePermille[c] / 10}%" },
                SenviaActionId.SHOW_TELEMETRY,
            )
            7 -> TriadicComponentInsight(
                idx, "MEM", "System RAM Envelope", stName, colLabel,
                "Active memory footprint: ${"%.1f".format(memory / 10f)}% (Blue >80%, Red >92%).",
                SenviaActionId.SHOW_TELEMETRY,
            )
            8 -> TriadicComponentInsight(
                idx, "BATT", "Battery Thermal & Charge", stName, colLabel,
                "Battery sensor: ${formattedBatteryTemp()} • ${batteryPercent}% charge.",
                SenviaActionId.OPEN_CONFIG,
            )
            9 -> TriadicComponentInsight(
                idx, "VFS", "Canonical Senvia Workspace", stName, colLabel,
                "User-space storage tree at /storage/emulated/0/Senvia/* with native Files APK bridge.",
                SenviaActionId.OPEN_WORKSPACE,
            )
            10 -> TriadicComponentInsight(
                idx, "LINX", "PRoot Linux Workspace", stName, colLabel,
                "Linux rootfs bridge mapping /mnt/senvia/* to shared user-space directories.",
                SenviaActionId.OPEN_TERMINAL,
            )
            11 -> TriadicComponentInsight(
                idx, "WIFI", "Wireless Interfaces (Rx/Tx)", stName, colLabel,
                if (wirelessRates.isEmpty()) "No active wireless interface detected."
                else wirelessRates.joinToString("; ") { "${it.kind}:${it.name} — Down ${it.rxBytesPerSec / 1024} KB/s | Up ${it.txBytesPerSec / 1024} KB/s" },
                SenviaActionId.SHOW_TELEMETRY,
            )
            12 -> TriadicComponentInsight(
                idx, "EAR", "Engine Ear Determinism & Hazard Cortex", stName, colLabel,
                "Tier D$earDetLevel • Floor ${"%.1f".format(earAmbientDbaX10 / 10f)} dBA • " +
                    "Horizon(bio=${"%.1f".format(earHorizonBioDeciM / 10f)}m, mech=${earHorizonMechM}m) • " +
                    "Gate=${if (earHazardCode >= 2) "DANGER($earHazardCode)" else if (earHazardCode == 1) "CAUTION" else "CALM"}",
                SenviaActionId.OPEN_AUDIO,
            )
            13 -> TriadicComponentInsight(
                idx, "DISK", "User Storage Capacity", stName, colLabel,
                "Disk usage factor: ${"%.1f".format(disk / 10f)} / 100.",
                SenviaActionId.OPEN_WORKSPACE,
            )
            14 -> TriadicComponentInsight(
                idx, "IMU", "3D Horizon & Orientation", stName, colLabel,
                "Heading ${azimuthDeg.toInt()}° • Pitch ${pitchDeg.toInt()}° • Roll ${rollDeg.toInt()}°" +
                    (if (pressureHpa > 300f) " • ${"%.1f".format(pressureHpa)} hPa" else ""),
                SenviaActionId.OPEN_CONFIG,
            )
            else -> TriadicComponentInsight(
                idx, "TTS", "Sentia Formant & System Voice", stName, colLabel,
                "48 kHz C11 Klatt-Rosenberg Triadic Formant speech synthesizer + offline Android TTS.",
                SenviaActionId.OPEN_AUDIO,
            )
        }
    }

    fun revisionFor(source: SenviaSourceId): Long = when (source) {
        SenviaSourceId.AI_STATE -> aiRevision
        SenviaSourceId.CPU_LOAD -> cpuRevision
        SenviaSourceId.CPU_SAMPLES -> samplesRevision
        SenviaSourceId.MEMORY_USED -> memoryRevision
        SenviaSourceId.DISK_USED -> diskRevision
        SenviaSourceId.THERMAL_LEVEL -> thermalRevision
        SenviaSourceId.AUDIO_LEVEL -> audioRevision
        SenviaSourceId.LLM_STATE -> llmRevision
        SenviaSourceId.FIREWALL_STATE -> firewallRevision
        SenviaSourceId.GROVE_STATE -> groveRevision
        SenviaSourceId.TRIADIC_STATE -> triadicRevision
        SenviaSourceId.NET_BANDWIDTH -> netRevision
        SenviaSourceId.COMPASS_POSE -> compassRevision
    }

    fun revisionSum(): Long =
        cpuRevision + samplesRevision + memoryRevision + diskRevision + thermalRevision +
            aiRevision + audioRevision + llmRevision + firewallRevision +
            groveRevision + triadicRevision + netRevision + compassRevision

    fun addAiListener(listener: AiListener) { aiListeners.addIfAbsent(listener) }
    fun removeAiListener(listener: AiListener) { aiListeners.remove(listener) }
    fun addWakeListener(listener: WakeListener) { wakeListeners.addIfAbsent(listener) }
    fun removeWakeListener(listener: WakeListener) { wakeListeners.remove(listener) }

    fun syncCpuGraphPrefs() {
        cpuLanesMode = SenviaPreferences.cpuGraphMode(appContext) == SenviaPreferences.CPU_GRAPH_LANES
        llmDecodeThreads = SenviaPreferences.llmThreads(appContext)
        llmBatchThreads = SenviaPreferences.llmBatchThreads(appContext)
        samplesRevision++
        cpuRevision++
        for (w in wakeListeners) w.onTelemetryChanged(SenviaReason.SAMPLES or SenviaReason.CPU or SenviaReason.FORCE_REDRAW)
    }

    fun formatPerCoreTelemetryReport(): String = buildString {
        val modeName = if (cpuLanesMode) "SPLIT LANES" else "OVERLAY + AGGREGATE"
        appendLine("Mode:       $modeName ($maxTrackedCores online cores)")
        appendLine("Aggregate:  ${"%.1f".format(cpu / 10f)}%  •  RAM ${"%.1f".format(memory / 10f)}%  •  Temp ${formattedBatteryTemp()}")
        val over = llmDecodeThreads > maxTrackedCores
        appendLine(
            "LLM Pool:   -t $llmDecodeThreads (decode)  •  -tb $llmBatchThreads (prefill)" +
                if (over) "  [OVERSUBSCRIBED]" else "  [OPTIMAL]"
        )
        appendLine()
        for (c in 0 until maxTrackedCores) {
            val pct = "%.1f".format(corePermille[c] / 10f)
            val mhz = if (coreFreqMhz[c] > 0) " @ ${coreFreqMhz[c]} MHz" else ""
            val isWorker = (llmWorkerCoreMask and (1 shl c)) != 0
            val badge = if (isWorker) "  [LLM WORKER]" else ""
            appendLine("  Core C$c:  ${pct.padStart(5)}%$mhz$badge")
        }
    }.trimEnd()

    fun forceBumpAll() {
        triadicRevision++
        thermalRevision++
        diskRevision++
        netRevision++
        compassRevision++
        for (w in wakeListeners) w.onTelemetryChanged(SenviaReason.CONFIG or SenviaReason.FORCE_REDRAW)
    }

    fun updateEngineEarLive(rmsPermille: Int, shockFault: Boolean) {
        val clamped = rmsPermille.coerceIn(0, 1000)
        if (audio == clamped && earShockDetected == shockFault) return
        audio = clamped
        earShockDetected = shockFault
        audioRevision++
        if (refreshTriadicMatrix()) triadicRevision++
        for (w in wakeListeners) w.onTelemetryChanged(SenviaReason.AUDIO or SenviaReason.TRIADIC)
    }

    fun updateEngineEarHazard(
        rmsPermille: Int,
        detLevel: Int,
        hazardCode: Int,
        ambientDbaX10: Int,
        horizonBioDeciM: Int,
        horizonMechM: Int,
    ) {
        val clamped = rmsPermille.coerceIn(0, 1000)
        val shock = hazardCode >= 2
        val changed = (audio != clamped || earDetLevel != detLevel || earHazardCode != hazardCode || earShockDetected != shock)
        audio = clamped
        earDetLevel = detLevel
        earHazardCode = hazardCode
        earShockDetected = shock
        earAmbientDbaX10 = ambientDbaX10
        earHorizonBioDeciM = horizonBioDeciM
        earHorizonMechM = horizonMechM
        if (!changed) return
        audioRevision++
        if (refreshTriadicMatrix()) triadicRevision++
        val mask = if (hazardCode >= 2) {
            SenviaReason.AUDIO or SenviaReason.TRIADIC or SenviaReason.FORCE_REDRAW
        } else {
            SenviaReason.AUDIO or SenviaReason.TRIADIC
        }
        for (w in wakeListeners) w.onTelemetryChanged(mask)
    }

    fun updateEngineEarImportance(importancePermille: Int, habituationPermille: Int, engramCount: Int, reticuleGlyph: Int) {
        earImportancePermille = importancePermille.coerceIn(0, 1000)
        earHabituationPermille = habituationPermille.coerceIn(0, 650)
        earEngramCount = engramCount.coerceAtLeast(0)
        earReticuleGlyph = reticuleGlyph.coerceIn(0, 3)
    }

    fun clearEngineEarHazard() {
        earHazardCode = 0
        earShockDetected = false
        audioRevision++
        if (refreshTriadicMatrix()) triadicRevision++
        for (w in wakeListeners) w.onTelemetryChanged(SenviaReason.AUDIO or SenviaReason.TRIADIC or SenviaReason.FORCE_REDRAW)
    }

    fun setManualHeadingDeg(deg: Float, persist: Boolean = true, sourceTag: String = "REF") {
        val clean = ((deg % 360f) + 360f) % 360f
        azimuthDeg = clean
        headingSourceTag = if (hasPhysicalMagnetometer) "MAG" else sourceTag
        if (persist && !hasPhysicalMagnetometer) {
            headingCalPrefs.edit().putFloat("manual_heading_deg", clean).apply()
        }
        if (!hasFusedRotationVec && !hasMag) {
            synchronized(smoothRotMatrix) {
                val ux = if (hasSmoothRotInit) smoothRotMatrix[6] else 0f
                val uy = if (hasSmoothRotInit) smoothRotMatrix[7] else 0f
                val uz = if (hasSmoothRotInit) smoothRotMatrix[8] else 1f
                buildGravityYawRotationMatrix(ux, uy, uz, clean, smoothRotMatrix)
                hasSmoothRotInit = true
            }
        }
        compassRevision++
        for (w in wakeListeners) w.onTelemetryChanged(SenviaReason.COMPASS or SenviaReason.FORCE_REDRAW)
    }

    fun nudgeHeadingDeg(deltaDeg: Float) {
        val src = if (hasPhysicalGyroscope) "GYRO" else "REF"
        setManualHeadingDeg(azimuthDeg + deltaDeg, persist = true, sourceTag = src)
    }

    fun start() {
        if (running) return
        running = true
        registerPoseSensors()
        bgHandler.removeCallbacks(tick)
        bgHandler.post(tick)
    }

    fun stop() {
        running = false
        unregisterPoseSensors()
        bgHandler.removeCallbacks(tick)
    }

    fun copyTaredCubeRotationMatrix(out9: FloatArray) {
        if (out9.size < 9) return
        val snap9: FloatArray = synchronized(smoothRotMatrix) { smoothRotMatrix.clone() }
        val r0 = snap9[0]; val r1 = snap9[1]; val r2 = snap9[2]
        val r3 = snap9[3]; val r4 = snap9[4]; val r5 = snap9[5]
        val r6 = snap9[6]; val r7 = snap9[7]; val r8 = snap9[8]
        // Apply user/camera-bezel pitch & roll tare in the device body frame: R_tared = R_world_from_dev * R_tare
        val pTareRad = Math.toRadians(SenviaPreferences.imuPitchTareDeg(appContext).toDouble())
        val rTareRad = Math.toRadians(SenviaPreferences.imuRollTareDeg(appContext).toDouble())
        val cp = kotlin.math.cos(pTareRad).toFloat(); val sp = kotlin.math.sin(pTareRad).toFloat()
        val cr = kotlin.math.cos(rTareRad).toFloat(); val sr = kotlin.math.sin(rTareRad).toFloat()

        // R_tare = Rx(pTare) * Ry(rTare)
        val t00 = cr;        val t01 = 0f;  val t02 = sr
        val t10 = sp * sr;   val t11 = cp;  val t12 = -sp * cr
        val t20 = -cp * sr;  val t21 = sp;  val t22 = cp * cr

        out9[0] = r0 * t00 + r1 * t10 + r2 * t20
        out9[1] = r0 * t01 + r1 * t11 + r2 * t21
        out9[2] = r0 * t02 + r1 * t12 + r2 * t22
        out9[3] = r3 * t00 + r4 * t10 + r5 * t20
        out9[4] = r3 * t01 + r4 * t11 + r5 * t21
        out9[5] = r3 * t02 + r4 * t12 + r5 * t22
        out9[6] = r6 * t00 + r7 * t10 + r8 * t20
        out9[7] = r6 * t01 + r7 * t11 + r8 * t21
        out9[8] = r6 * t02 + r7 * t12 + r8 * t22
    }

    fun setVirtualDeckRotationDeg(deg: Float) {
        val clean = when {
            deg > 45f -> 90f
            deg < -45f -> -90f
            else -> 0f
        }
        if (abs(virtualDeckRotationDeg - clean) < 1f) return
        virtualDeckRotationDeg = clean
        synchronized(smoothRotMatrix) {
            hasSmoothRotInit = false
        }
        if (hasFusedRotationVec || (hasAccel && hasMag)) {
            remapDeviceMatrixForDisplay(rotMatrix, remappedRotMatrix)
            ingestWorldRotationMatrix(remappedRotMatrix)
        }
        compassRevision++
        for (w in wakeListeners) w.onTelemetryChanged(SenviaReason.COMPASS or SenviaReason.FORCE_REDRAW)
    }

    fun tareCurrentPoseAsZeroLevel() {
        val rawUx = synchronized(smoothRotMatrix) { smoothRotMatrix[6].toDouble() }
        val rawUy = synchronized(smoothRotMatrix) { smoothRotMatrix[7].toDouble() }
        val rawUz = synchronized(smoothRotMatrix) { smoothRotMatrix[8].toDouble() }
        val uprightPose = kotlin.math.abs(rawUy) > kotlin.math.abs(rawUz)
        val pitchTarget = if (uprightPose) {
            if (rawUntaredPitchDeg >= 0f) 90f else -90f
        } else {
            0f
        }
        val pitchErr = rawUntaredPitchDeg - pitchTarget
        val rollErr = if (uprightPose) {
            Math.toDegrees(kotlin.math.atan2(-rawUx, kotlin.math.abs(rawUy).coerceAtLeast(1e-4))).toFloat()
        } else {
            rawUntaredRollDeg
        }
        SenviaPreferences.setImuPitchTareDeg(appContext, -pitchErr)
        SenviaPreferences.setImuRollTareDeg(appContext, -rollErr)
        pitchDeg = pitchTarget
        rollDeg = 0f
        compassRevision++
        for (w in wakeListeners) w.onTelemetryChanged(SenviaReason.COMPASS or SenviaReason.FORCE_REDRAW)
    }

    private fun registerPoseSensors() {
        if (!running || sensorsRegistered || !SenviaPreferences.compassEnabled(appContext)) return
        val sm = sensorManager ?: return
        val accSensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val magSensor = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        val gyroSensor = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val baroSensor = sm.getDefaultSensor(Sensor.TYPE_PRESSURE)

        // Only trust fused virtual rotation sensors when backed by physical gyro/magnetometer chips!
        // Gyro-less / mag-less MTK devices (e.g. Nuu X7 S6601LA) expose dummy ROTATION_VECTOR returning all zeros.
        val hasPhysGyro = (gyroSensor != null)
        val hasPhysMag = (magSensor != null)
        val rotVecSensor = when {
            hasPhysGyro && hasPhysMag ->
                sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            hasPhysGyro ->
                sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            hasPhysMag ->
                sm.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
            else -> null
        }

        hasFusedRotationVec = (rotVecSensor != null)
        rotVecZeroEvents = 0
        hasPhysicalMagnetometer = hasPhysMag
        hasPhysicalGyroscope = hasPhysGyro
        hasMagnetometer = hasPhysMag
        headingSourceTag = when {
            hasPhysMag -> "MAG"
            hasPhysGyro -> "GYRO"
            else -> "REF"
        }
        if (!hasPhysMag) {
            val savedYaw = ((headingCalPrefs.getFloat("manual_heading_deg", azimuthDeg) % 360f) + 360f) % 360f
            azimuthDeg = savedYaw
            synchronized(smoothRotMatrix) {
                val ux = if (hasSmoothRotInit) smoothRotMatrix[6] else 0f
                val uy = if (hasSmoothRotInit) smoothRotMatrix[7] else 0f
                val uz = if (hasSmoothRotInit) smoothRotMatrix[8] else 1f
                buildGravityYawRotationMatrix(ux, uy, uz, savedYaw, smoothRotMatrix)
            }
            if (!passiveGpsRegistered &&
                appContext.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            ) {
                runCatching {
                    locationManager?.requestLocationUpdates(
                        LocationManager.PASSIVE_PROVIDER,
                        2000L,
                        2f,
                        passiveGpsListener,
                        bgHandler.looper,
                    )
                    passiveGpsRegistered = true
                }
            }
        }
        lastGyroNs = 0L

        val sensorDelay = if (isCompactLowRamDevice) SensorManager.SENSOR_DELAY_UI else SensorManager.SENSOR_DELAY_GAME
        if (rotVecSensor != null) {
            sm.registerListener(this, rotVecSensor, sensorDelay, bgHandler)
            sensorsRegistered = true
        }
        if (accSensor != null && rotVecSensor == null) {
            sm.registerListener(this, accSensor, sensorDelay, bgHandler)
            sensorsRegistered = true
        }
        if (magSensor != null && rotVecSensor == null) {
            sm.registerListener(this, magSensor, sensorDelay, bgHandler)
            sensorsRegistered = true
        }
        if (gyroSensor != null && rotVecSensor == null) {
            sm.registerListener(this, gyroSensor, sensorDelay, bgHandler)
            sensorsRegistered = true
        }
        if (baroSensor != null) {
            sm.registerListener(this, baroSensor, SensorManager.SENSOR_DELAY_UI, bgHandler)
            sensorsRegistered = true
        }
    }

    private fun unregisterPoseSensors() {
        if (passiveGpsRegistered) {
            runCatching { locationManager?.removeUpdates(passiveGpsListener) }
            passiveGpsRegistered = false
        }
        if (!sensorsRegistered) return
        runCatching { sensorManager?.unregisterListener(this) }
        sensorsRegistered = false
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    @Suppress("DEPRECATION")
    private fun currentScreenRotation(): Int =
        runCatching {
            (appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay?.rotation
                ?: Surface.ROTATION_0
        }.getOrDefault(Surface.ROTATION_0)

    private fun effectiveDisplayRotation(): Int {
        val physRot = currentScreenRotation()
        if (physRot != Surface.ROTATION_0) return physRot
        val vDeg = virtualDeckRotationDeg
        return when {
            vDeg > 45f -> Surface.ROTATION_90
            vDeg < -45f -> Surface.ROTATION_270
            else -> Surface.ROTATION_0
        }
    }

    private fun remapDeviceMatrixForDisplay(src9: FloatArray, dst9: FloatArray) {
        // Remap by physical screen rotation OR active GPU virtualDeckRotationDeg — NEVER swap Y/Z mid-tilt!
        when (effectiveDisplayRotation()) {
            Surface.ROTATION_90 -> SensorManager.remapCoordinateSystem(src9, SensorManager.AXIS_Y, SensorManager.AXIS_MINUS_X, dst9)
            Surface.ROTATION_180 -> SensorManager.remapCoordinateSystem(src9, SensorManager.AXIS_MINUS_X, SensorManager.AXIS_MINUS_Y, dst9)
            Surface.ROTATION_270 -> SensorManager.remapCoordinateSystem(src9, SensorManager.AXIS_MINUS_Y, SensorManager.AXIS_X, dst9)
            else -> System.arraycopy(src9, 0, dst9, 0, 9)
        }
    }

    private fun ingestWorldRotationMatrix(candidate9: FloatArray, preserveManualAzimuth: Boolean = false) {
        // Smooth directly in SO(3) matrix space + Gram-Schmidt orthonormalize so zero Euler wrap/flip can ever occur!
        val alpha = 0.28f
        synchronized(smoothRotMatrix) {
            if (!hasSmoothRotInit) {
                System.arraycopy(candidate9, 0, smoothRotMatrix, 0, 9)
                hasSmoothRotInit = true
            } else {
                for (k in 0 until 9) {
                    smoothRotMatrix[k] += alpha * (candidate9[k] - smoothRotMatrix[k])
                }
            }
            // Orthonormalize Row 0 (East), Row 1 (North), Row 2 (Up = Row0 x Row1)
            var x0 = smoothRotMatrix[0]; var x1 = smoothRotMatrix[1]; var x2 = smoothRotMatrix[2]
            val n0 = kotlin.math.sqrt((x0 * x0 + x1 * x1 + x2 * x2).toDouble()).toFloat().coerceAtLeast(1e-5f)
            x0 /= n0; x1 /= n0; x2 /= n0

            var y0 = smoothRotMatrix[3]; var y1 = smoothRotMatrix[4]; var y2 = smoothRotMatrix[5]
            val dotXY = x0 * y0 + x1 * y1 + x2 * y2
            y0 -= dotXY * x0; y1 -= dotXY * x1; y2 -= dotXY * x2
            val n1 = kotlin.math.sqrt((y0 * y0 + y1 * y1 + y2 * y2).toDouble()).toFloat().coerceAtLeast(1e-5f)
            y0 /= n1; y1 /= n1; y2 /= n1

            val z0 = x1 * y2 - x2 * y1
            val z1 = x2 * y0 - x0 * y2
            val z2 = x0 * y1 - x1 * y0

            smoothRotMatrix[0] = x0; smoothRotMatrix[1] = x1; smoothRotMatrix[2] = x2
            smoothRotMatrix[3] = y0; smoothRotMatrix[4] = y1; smoothRotMatrix[5] = y2
            smoothRotMatrix[6] = z0; smoothRotMatrix[7] = z1; smoothRotMatrix[8] = z2
        }

        // Extract continuous gimbal-safe Heading, Pitch, and Roll from tared SO(3) matrix:
        // World Up in device coords is row 2 = (uX, uY, uZ) = (tared[6], tared[7], tared[8]).
        val tared = FloatArray(9)
        copyTaredCubeRotationMatrix(tared)

        // Untared gravity up-vector for Tare 0° calibration button:
        val rawUy = smoothRotMatrix[7].toDouble()
        val rawUx = smoothRotMatrix[6].toDouble()
        val rawUz = smoothRotMatrix[8].toDouble()
        rawUntaredPitchDeg = Math.toDegrees(kotlin.math.atan2(rawUy, kotlin.math.hypot(rawUx, rawUz))).toFloat()
        rawUntaredRollDeg = Math.toDegrees(kotlin.math.atan2(-rawUx, kotlin.math.hypot(rawUy, rawUz))).toFloat()

        val uX = tared[6].toDouble()
        val uY = tared[7].toDouble()
        val uZ = tared[8].toDouble()
        // Continuous pitch across full -180..+180 deg without 60° or 90° discontinuity
        val contPitch = Math.toDegrees(kotlin.math.atan2(uY, kotlin.math.hypot(uX, uZ))).toFloat()
        val contRoll = Math.toDegrees(kotlin.math.atan2(-uX, kotlin.math.hypot(uY, uZ))).toFloat()

        // Heading from projection of device forward/top (+Y, or -Z when held upright >55°) onto World East/North:
        // Blend smoothly between device +Y (flat compass) and device -Z (upright camera/HUD forward) so heading never flips at 60°-90°!
        val contAz = if (preserveManualAzimuth) {
            azimuthDeg
        } else {
            val uprightWeight = abs(uY).toFloat().coerceIn(0f, 1f)
            val flatWeight = 1f - uprightWeight * 0.85f
            val fwdEast = tared[1] * flatWeight - tared[2] * uprightWeight
            val fwdNorth = tared[4] * flatWeight - tared[5] * uprightWeight
            val decl = SenviaPreferences.magneticDeclinationDeg(appContext)
            if (kotlin.math.hypot(fwdEast.toDouble(), fwdNorth.toDouble()) > 1e-3) {
                (Math.toDegrees(kotlin.math.atan2(fwdEast.toDouble(), fwdNorth.toDouble())).toFloat() + decl + 360f) % 360f
            } else {
                azimuthDeg
            }
        }

        val now = SystemClock.uptimeMillis()
        val deadbandDeg = if (isCompactLowRamDevice) 0.45f else 0.25f
        val minNotifyMs = if (isCompactLowRamDevice) 55L else 45L
        val changed = abs(contAz - azimuthDeg) >= deadbandDeg || abs(contPitch - pitchDeg) >= deadbandDeg || abs(contRoll - rollDeg) >= deadbandDeg
        azimuthDeg = contAz
        pitchDeg = contPitch
        rollDeg = contRoll
        if (changed && now - lastSensorNotifyMs >= minNotifyMs) {
            lastSensorNotifyMs = now
            compassRevision++
            for (w in wakeListeners) w.onTelemetryChanged(SenviaReason.COMPASS)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!running || !SenviaPreferences.compassEnabled(appContext)) return
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR -> {
                val vals = event.values
                var normSq = 0f
                val len = vals.size.coerceAtMost(4)
                for (i in 0 until len) normSq += vals[i] * vals[i]
                if (normSq < 1e-6f) {
                    rotVecZeroEvents++
                    if (rotVecZeroEvents >= 3 && hasFusedRotationVec) {
                        hasFusedRotationVec = false
                        val sm = sensorManager
                        val acc = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                        if (sm != null && acc != null) {
                            val delay = if (isCompactLowRamDevice) SensorManager.SENSOR_DELAY_UI else SensorManager.SENSOR_DELAY_GAME
                            runCatching { sm.registerListener(this, acc, delay, bgHandler) }
                        }
                    }
                    return
                }
                rotVecZeroEvents = 0
                SensorManager.getRotationMatrixFromVector(rotMatrix, vals)
                remapDeviceMatrixForDisplay(rotMatrix, remappedRotMatrix)
                ingestWorldRotationMatrix(remappedRotMatrix)
            }
            Sensor.TYPE_PRESSURE -> {
                val hpa = event.values[0]
                if (hpa in 300f..1200f && abs(hpa - pressureHpa) >= 0.15f) {
                    pressureHpa = hpa
                    compassRevision++
                    for (w in wakeListeners) w.onTelemetryChanged(SenviaReason.COMPASS)
                }
            }
            Sensor.TYPE_GYROSCOPE -> {
                if (!hasFusedRotationVec && lastGyroNs != 0L && !hasMag) {
                    val dtSec = ((event.timestamp - lastGyroNs) * 1e-9f).coerceIn(0f, 0.25f)
                    val dYawDeg = Math.toDegrees((event.values[2] * dtSec).toDouble()).toFloat()
                    if (abs(dYawDeg) > 0.05f) {
                        azimuthDeg = (azimuthDeg + dYawDeg + 360f) % 360f
                    }
                }
                lastGyroNs = event.timestamp
            }
            Sensor.TYPE_ACCELEROMETER -> {
                if (hasFusedRotationVec) return
                val alpha = 0.24f
                accelVec[0] += alpha * (event.values[0] - accelVec[0])
                accelVec[1] += alpha * (event.values[1] - accelVec[1])
                accelVec[2] += alpha * (event.values[2] - accelVec[2])
                hasAccel = true
                if (hasMag && SensorManager.getRotationMatrix(rotMatrix, inclinationMatrix, accelVec, magVec)) {
                    remapDeviceMatrixForDisplay(rotMatrix, remappedRotMatrix)
                    ingestWorldRotationMatrix(remappedRotMatrix)
                } else {
                    // Singularity-free gravity-aligned SO(3) matrix preserving manual/touch/gyro yaw
                    val rawX = accelVec[0]; val rawY = accelVec[1]; val rawZ = accelVec[2]
                    val (gx, gy) = when (effectiveDisplayRotation()) {
                        Surface.ROTATION_90 -> -rawY to rawX
                        Surface.ROTATION_180 -> -rawX to -rawY
                        Surface.ROTATION_270 -> rawY to -rawX
                        else -> rawX to rawY
                    }
                    val normG = kotlin.math.sqrt((gx * gx + gy * gy + rawZ * rawZ).toDouble()).toFloat().coerceAtLeast(1e-4f)
                    buildGravityYawRotationMatrix(gx / normG, gy / normG, rawZ / normG, azimuthDeg, remappedRotMatrix)
                    ingestWorldRotationMatrix(remappedRotMatrix, preserveManualAzimuth = true)
                }
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                if (hasFusedRotationVec) return
                val alpha = 0.22f
                magVec[0] += alpha * (event.values[0] - magVec[0])
                magVec[1] += alpha * (event.values[1] - magVec[1])
                magVec[2] += alpha * (event.values[2] - magVec[2])
                hasMag = true
                if (hasAccel && SensorManager.getRotationMatrix(rotMatrix, inclinationMatrix, accelVec, magVec)) {
                    remapDeviceMatrixForDisplay(rotMatrix, remappedRotMatrix)
                    ingestWorldRotationMatrix(remappedRotMatrix)
                }
            }
        }
    }

    @Synchronized
    fun setAiState(nextState: Int): Int {
        val normalized = if (nextState == AI_READY) AI_READY else AI_PAUSED
        if (ai == normalized) return ai
        ai = normalized
        val active = (normalized == AI_READY)
        SenviaPreferences.setSentiaCoreActive(appContext, active)
        com.senvia.workspace.grove.GroveSimulationHub.setSentiaCoreActive(active)
        com.senvia.workspace.audio.SentiaMindSharedBus.setCoreSuspended(appContext, !active)
        if (!active) {
            if (running) {
                bgHandler.removeCallbacks(tick)
                bgHandler.postDelayed(tick, 250L)
            }
        } else if (running) {
            registerPoseSensors()
            bgHandler.removeCallbacks(tick)
            bgHandler.post(tick)
        }
        val rev = ++aiRevision
        if (refreshTriadicMatrix()) triadicRevision++
        for (l in aiListeners) l.onAiStateChanged(normalized, rev)
        for (w in wakeListeners) w.onTelemetryChanged(SenviaReason.AI or SenviaReason.TRIADIC or SenviaReason.FORCE_REDRAW)
        return normalized
    }

    fun setGroveStatusCode(statusCode: Int) {
        if (grove == statusCode) return
        grove = statusCode
        groveRevision++
        if (refreshTriadicMatrix()) triadicRevision++
        for (w in wakeListeners) w.onTelemetryChanged(SenviaReason.GROVE or SenviaReason.TRIADIC)
    }

    fun setGroveReady(ready: Boolean) = setGroveStatusCode(if (ready) 1000 else 0)

    fun notifyLlmLifecycle(loading: Boolean, failed: Boolean) {
        if (llmLoading == loading && llmFailed == failed) return
        llmLoading = loading
        llmFailed = failed
        llmRevision++
        if (refreshTriadicMatrix()) triadicRevision++
        for (w in wakeListeners) w.onTelemetryChanged(SenviaReason.LLM or SenviaReason.TRIADIC)
    }

    @Synchronized
    fun toggleAi(): Int =
        setAiState(if (ai == AI_READY) AI_PAUSED else AI_READY)

    fun formattedBatteryTemp(): String {
        val degC = batteryTempDeciC / 10f
        return if (SenviaPreferences.useFahrenheit(appContext)) {
            val degF = degC * 1.8f + 32f
            "${"%.1f".format(degF)}°F (${"%.1f".format(degC)}°C)"
        } else {
            "${"%.1f".format(degC)}°C"
        }
    }

    private fun pollKernel(): Int {
        val nextMem = readMemPermille()
        val nextDisk = readDiskPermille()
        val ioChanged = pollProcessAndDiskIo()
        val nextTherm = readBatteryTempAndPermille()
        val nextCpu = readCpuPermille(nextMem, nextTherm)
        val nextAudio = readEngineEarPermille()

        var changedMask = SenviaReason.NONE

        cpuLanesMode = SenviaPreferences.cpuGraphMode(appContext) == SenviaPreferences.CPU_GRAPH_LANES
        llmDecodeThreads = SenviaPreferences.llmThreads(appContext)
        llmBatchThreads = SenviaPreferences.llmBatchThreads(appContext)

        val nextIdx = (writeIndex + 1) and (SAMPLE_CAPACITY - 1)
        samples[nextIdx] = nextCpu.toShort()
        for (c in 0 until maxTrackedCores) {
            coreSamples[c * SAMPLE_CAPACITY + nextIdx] = corePermille[c].coerceIn(0, 1000).toShort()
        }
        writeIndex = nextIdx
        samplesRevision++
        changedMask = changedMask or SenviaReason.SAMPLES

        if (!hasSampledOnce || nextCpu != cpu || cpuFreqDirty) {
            cpu = nextCpu
            cpuFreqDirty = false
            cpuRevision++
            changedMask = changedMask or SenviaReason.CPU
        }

        if (!hasSampledOnce || nextMem != memory) {
            memory = nextMem
            memoryRevision++
            changedMask = changedMask or SenviaReason.MEMORY
        }

        if (!hasSampledOnce || nextDisk != disk || ioChanged) {
            disk = nextDisk
            diskRevision++
            changedMask = changedMask or SenviaReason.DISK
        }

        if (!hasSampledOnce || nextTherm != thermal) {
            thermal = nextTherm
            thermalRevision++
            changedMask = changedMask or SenviaReason.THERMAL
        }

        if (!hasSampledOnce || nextAudio != audio) {
            audio = nextAudio
            audioRevision++
            changedMask = changedMask or SenviaReason.AUDIO
        }

        if ((pollTickCount and 1) == 0) {
            if (pollWirelessInterfaces()) {
                netRevision++
                changedMask = changedMask or SenviaReason.NETWORK
            }
        }

        if ((pollTickCount++ and 3) == 0) {
            val nextLlm = probeLocalLlmPorts()
            if (nextLlm == 1000) {
                llmLoading = false
                llmFailed = false
            }
            if (!hasSampledOnce || nextLlm != llm) {
                llm = nextLlm
                llmRevision++
                changedMask = changedMask or SenviaReason.LLM
            }
            val nextFw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                if (runCatching { NetworkInterface.getByName("tun0")?.isUp == true }.getOrDefault(false)) 1000 else 0
            } else {
                if (File("/sys/class/net/tun0").exists()) 1000 else 0
            }
            if (!hasSampledOnce || nextFw != firewall) {
                firewall = nextFw
                firewallRevision++
                changedMask = changedMask or SenviaReason.FIREWALL
            }
        }

        if (!hasSampledOnce || refreshTriadicMatrix()) {
            triadicRevision++
            changedMask = changedMask or SenviaReason.TRIADIC
        }

        hasSampledOnce = true
        return changedMask
    }

    private fun readBatteryTempAndPermille(): Int {
        var deciC = -1
        runCatching {
            val sticky = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (sticky != null) {
                val t = sticky.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
                if (t in 10..950) deciC = t
                val lvl = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scl = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                if (lvl >= 0) batteryPercent = ((lvl * 100) / scl).coerceIn(0, 100)
            }
        }
        if (deciC < 0) {
            val rawSys = readSysfsLong(File("/sys/class/power_supply/battery/temp"))
            if (rawSys in 10..950) deciC = rawSys.toInt()
        }
        if (deciC > 0) {
            val prevDeci = batteryTempDeciC
            batteryTempDeciC = deciC
            if (prevDeci != deciC) thermalRevision++
            return (((deciC - 180) * 1000) / 320).coerceIn(20, 1000)
        }
        return thermal.coerceAtLeast(120)
    }

    private fun pollWirelessInterfaces(): Boolean {
        val nowMs = SystemClock.elapsedRealtime()
        val dtMs = (nowMs - prevNetSampleElapsedMs).coerceAtLeast(1L)
        val firstPass = prevNetSampleElapsedMs == 0L
        prevNetSampleElapsedMs = nowMs

        val discovered = LinkedHashMap<String, Triple<String, Long, Long>>()
        val activeIfNames = LinkedHashMap<String, String>()

        runCatching {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                @Suppress("DEPRECATION")
                for (net in cm.allNetworks) {
                    val caps = cm.getNetworkCapabilities(net) ?: continue
                    val lp: LinkProperties = cm.getLinkProperties(net) ?: continue
                    val ifName = lp.interfaceName ?: continue
                    val kind = when {
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELL"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "BT"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> continue
                        else -> classifyWirelessIfName(ifName) ?: continue
                    }
                    activeIfNames[ifName] = kind
                }
            }
        }

        runCatching {
            val en = NetworkInterface.getNetworkInterfaces()
            if (en != null) {
                for (ni in Collections.list(en)) {
                    if (!ni.isUp || ni.isLoopback) continue
                    val kind = classifyWirelessIfName(ni.name) ?: continue
                    activeIfNames.putIfAbsent(ni.name, kind)
                }
            }
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val procNetMap = readProcNetDevCounters()
            for ((ifName, kind) in activeIfNames) {
                val pair = procNetMap[ifName] ?: readSysClassNetCounters(ifName)
                if (pair != null && (pair.first > 0L || pair.second > 0L)) {
                    discovered[ifName] = Triple(kind, pair.first, pair.second)
                }
            }
        }

        if (discovered.isEmpty()) {
            val totRx = TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
            val totTx = TrafficStats.getTotalTxBytes().coerceAtLeast(0L)
            val mobRx = TrafficStats.getMobileRxBytes().coerceAtLeast(0L)
            val mobTx = TrafficStats.getMobileTxBytes().coerceAtLeast(0L)
            val wifiRx = (totRx - mobRx).coerceAtLeast(0L)
            val wifiTx = (totTx - mobTx).coerceAtLeast(0L)

            val wifiIf = activeIfNames.entries.firstOrNull { it.value == "WIFI" }?.key
            val cellIf = activeIfNames.entries.firstOrNull { it.value == "CELL" }?.key

            if (wifiIf != null || wifiRx > 0L || wifiTx > 0L) {
                discovered[wifiIf ?: "wlan0"] = Triple("WIFI", wifiRx, wifiTx)
            }
            if (cellIf != null || mobRx > 0L || mobTx > 0L) {
                discovered[cellIf ?: "cell0"] = Triple("CELL", mobRx, mobTx)
            }
        }

        val nextRates = ArrayList<WirelessIfRate>(discovered.size)
        for ((ifName, triple) in discovered) {
            val (kind, curRx, curTx) = triple
            val prev = prevIfCounters[ifName]
            prevIfCounters[ifName] = curRx to curTx
            val rxBps = if (firstPass || prev == null) 0L else (((curRx - prev.first).coerceAtLeast(0L) * 1000L) / dtMs)
            val txBps = if (firstPass || prev == null) 0L else (((curTx - prev.second).coerceAtLeast(0L) * 1000L) / dtMs)
            nextRates.add(WirelessIfRate(name = ifName, kind = kind, rxBytesPerSec = rxBps, txBytesPerSec = txBps))
        }

        val changed = nextRates != wirelessRates
        wirelessRates = nextRates
        return changed
    }

    private fun classifyWirelessIfName(name: String): String? {
        val low = name.lowercase()
        return when {
            low.startsWith("wlan") || low.startsWith("swlan") -> "WIFI"
            low.startsWith("ccmni") || low.startsWith("rmnet") || low.startsWith("pdp") || low.startsWith("wwan") -> "CELL"
            low.startsWith("ap") || low.startsWith("p2p") -> "P2P"
            low.startsWith("bt-pan") || low.startsWith("bnep") -> "BT"
            else -> null
        }
    }

    private fun readSysClassNetCounters(ifName: String): Pair<Long, Long>? {
        val rx = readSysfsLong(File("/sys/class/net/$ifName/statistics/rx_bytes"))
        val tx = readSysfsLong(File("/sys/class/net/$ifName/statistics/tx_bytes"))
        return if (rx >= 0L && tx >= 0L) (rx to tx) else null
    }

    private fun readProcNetDevCounters(): Map<String, Pair<Long, Long>> {
        val map = HashMap<String, Pair<Long, Long>>()
        runCatching {
            File("/proc/net/dev").forEachLine(Charsets.US_ASCII) { line ->
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val iface = line.substring(0, colon).trim()
                    val cols = line.substring(colon + 1).trim().split(Regex("\\s+"))
                    if (cols.size >= 9) {
                        val rx = cols[0].toLongOrNull() ?: return@forEachLine
                        val tx = cols[8].toLongOrNull() ?: return@forEachLine
                        map[iface] = rx to tx
                    }
                }
            }
        }
        return map
    }

    private fun refreshTriadicMatrix(): Boolean {
        var dirty = false
        fun put(idx: Int, st: Byte) {
            if (triadicStates[idx] != st) {
                triadicStates[idx] = st
                dirty = true
            }
        }

        put(0, if (ai == AI_READY) STATE_FUNCTIONAL else STATE_PENDING_LOAD)
        put(1, when {
            grove >= 1000 -> STATE_FUNCTIONAL
            grove >= 500 -> STATE_PENDING_LOAD
            else -> STATE_FAILED
        })
        put(2, when {
            llm >= 1000 -> STATE_FUNCTIONAL
            llmLoading -> STATE_LOADING
            llmFailed -> STATE_FAILED
            else -> STATE_PENDING_LOAD
        })
        put(3, if (llmLoading) STATE_LOADING else STATE_FUNCTIONAL)
        put(4, STATE_FUNCTIONAL)
        put(5, if (firewall >= 500) STATE_FUNCTIONAL else STATE_PENDING_LOAD)
        put(6, when {
            cpu > 900 -> STATE_FAILED
            cpu > 600 -> STATE_LOADING
            cpu >= 25 -> STATE_FUNCTIONAL
            else -> STATE_PENDING_LOAD
        })
        put(7, when {
            memory > 920 -> STATE_FAILED
            memory > 800 -> STATE_LOADING
            else -> STATE_FUNCTIONAL
        })
        put(8, when {
            batteryTempDeciC >= 450 -> STATE_FAILED
            batteryTempDeciC >= 390 -> STATE_LOADING
            else -> STATE_FUNCTIONAL
        })
        val sdMounted = File("/storage/emulated/0/Senvia").isDirectory
        put(9, if (sdMounted) STATE_FUNCTIONAL else STATE_PENDING_LOAD)
        val linuxReady = File("/data/local/senvia/rootfs/bin/sh").exists()
        put(10, if (linuxReady) STATE_FUNCTIONAL else STATE_PENDING_LOAD)
        val anyNetTraffic = wirelessRates.any { it.rxBytesPerSec > 512L || it.txBytesPerSec > 512L }
        put(11, when {
            wirelessRates.isEmpty() -> STATE_PENDING_LOAD
            anyNetTraffic -> STATE_LOADING
            else -> STATE_FUNCTIONAL
        })
        put(12, when {
            earShockDetected -> STATE_FAILED
            audio > 120 -> STATE_LOADING
            audio > 0 -> STATE_FUNCTIONAL
            else -> STATE_PENDING_LOAD
        })
        put(13, when {
            disk > 920 -> STATE_FAILED
            disk > 820 -> STATE_LOADING
            else -> STATE_FUNCTIONAL
        })
        put(14, if (sensorsRegistered) STATE_FUNCTIONAL else STATE_PENDING_LOAD)
        put(15, STATE_FUNCTIONAL)

        return dirty
    }

    private fun readCpuPermille(currentMem: Int, currentTherm: Int): Int {
        refreshCoreFrequenciesMhz()
        val procAgg = readProcStatPermille()
        if (procAgg != null) {
            pollChildLlamaWorkerResidency(fromFallback = false)
            return procAgg
        }
        val freqPermille = readCpuFreqPermille()
        if (freqPermille != null) {
            val selfBurst = readSelfProcessCpuPermille()
            val agg = ((freqPermille * 85 + selfBurst * 15) / 100).coerceIn(12, 1000)
            pollChildLlamaWorkerResidency(fromFallback = true)
            return agg
        }
        val loadAvg = readLoadAvgPermille()
        val selfCpu = readSelfProcessCpuPermille()
        val agg = loadAvg?.coerceIn(12, 1000)
            ?: (selfCpu + (currentTherm / 8) + ((currentMem % 37) - 18)).coerceIn(15, 1000)
        for (c in 0 until maxTrackedCores) {
            val skew = ((c * 29 + pollTickCount * 17) % 54) - 27
            corePermille[c] = (agg + skew).coerceIn(10, 1000)
        }
        pollChildLlamaWorkerResidency(fromFallback = true)
        return agg
    }

    private fun refreshCoreFrequenciesMhz() {
        val lim = maxTrackedCores.coerceIn(1, 8)
        for (idx in 0 until lim) {
            val prevMhz = coreFreqMhz[idx]
            val f = cpuCurFreqFiles[idx]
            val curKhz = if (f != null) readSysfsLong(f) else 0L
            val nextMhz = if (curKhz > 0L) {
                (curKhz / 1000L).toInt()
            } else {
                val maxKhz = cpuMaxFreqKhz[idx].coerceAtLeast(1_800_000L)
                ((maxKhz * corePermille[idx].coerceIn(250, 1000)) / 1_000_000L).toInt()
            }
            coreFreqMhz[idx] = nextMhz
            if (abs(nextMhz - prevMhz) >= 25) {
                cpuFreqDirty = true
            }
        }
    }

    fun formatCpuFreqHeartbeatTag(): String =
        formatCpuFreqHeartbeatTag(coreFreqMhz, maxTrackedCores)

    fun formatCpuFreqDetailedLine(): String =
        formatCpuFreqDetailedLine(coreFreqMhz, maxTrackedCores)

    private fun pollProcessAndDiskIo(): Boolean {
        val nowMs = SystemClock.elapsedRealtime()
        var vfsR = 0L; var vfsW = 0L; var syscr = 0L; var syscw = 0L
        var blkR = 0L; var blkW = 0L
        var prov = "PROC_SELF_IO"

        var gotSelfIo = false
        runCatching {
            val f = File("/proc/self/io")
            if (f.canRead()) {
                for (line in f.readLines(Charsets.US_ASCII)) {
                    when {
                        line.startsWith("rchar:") -> vfsR = firstLong(line)
                        line.startsWith("wchar:") -> vfsW = firstLong(line)
                        line.startsWith("syscr:") -> syscr = firstLong(line)
                        line.startsWith("syscw:") -> syscw = firstLong(line)
                        line.startsWith("read_bytes:") -> blkR = firstLong(line)
                        line.startsWith("write_bytes:") -> blkW = firstLong(line)
                    }
                }
                gotSelfIo = true
            }
        }

        // Optionally inspect block device counters when readable (Linux / rooted Android)
        var dsBlkR = 0L; var dsBlkW = 0L; var gotDiskstats = false
        runCatching {
            val df = File("/proc/diskstats")
            if (df.canRead()) {
                for (line in df.readLines(Charsets.US_ASCII)) {
                    val tok = line.trim().split(Regex("\\s+"))
                    if (tok.size >= 14) {
                        val name = tok[2]
                        if (name == "sda" || name == "mmcblk0" || name == "nvme0n1" || name == "dm-0") {
                            dsBlkR += (tok[5].toLongOrNull() ?: 0L) * 512L
                            dsBlkW += (tok[9].toLongOrNull() ?: 0L) * 512L
                            gotDiskstats = true
                        }
                    }
                }
            }
        }

        if (gotDiskstats) {
            prov = if (gotSelfIo) "PROC_SELF_IO+DISKSTATS" else "DISKSTATS"
            blkR = dsBlkR; blkW = dsBlkW
        } else if (!gotSelfIo) {
            prov = "APP_IO_FALLBACK"
        }

        val effR = maxOf(blkR, vfsR)
        val effW = maxOf(blkW, vfsW)
        val prevMs = prevIoElapsedMs
        val dtMs = if (prevMs > 0L) (nowMs - prevMs).coerceAtLeast(1L) else 0L

        val prevRbps = ioReadBytesPerSec
        val prevWbps = ioWriteBytesPerSec
        if (dtMs > 0L) {
            ioReadBytesPerSec = ((effR - prevIoEffReadBytes).coerceAtLeast(0L) * 1000L) / dtMs
            ioWriteBytesPerSec = ((effW - prevIoEffWriteBytes).coerceAtLeast(0L) * 1000L) / dtMs
            ioReadSyscallsPerSec = (((syscr - prevIoSyscr).coerceAtLeast(0L) * 1000L) / dtMs).toInt()
            ioWriteSyscallsPerSec = (((syscw - prevIoSyscw).coerceAtLeast(0L) * 1000L) / dtMs).toInt()
        }
        ioVfsReadTotalBytes = vfsR
        ioVfsWriteTotalBytes = vfsW
        ioBlockReadTotalBytes = blkR
        ioBlockWriteTotalBytes = blkW
        ioProvenance = prov

        prevIoElapsedMs = nowMs
        prevIoEffReadBytes = effR
        prevIoEffWriteBytes = effW
        prevIoSyscr = syscr
        prevIoSyscw = syscw

        val nextHist = (ioHistoryWriteIdx + 1) % ioReadHistoryKbps.size
        ioReadHistoryKbps[nextHist] = (ioReadBytesPerSec / 1024L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        ioWriteHistoryKbps[nextHist] = (ioWriteBytesPerSec / 1024L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        ioHistoryWriteIdx = nextHist

        return (ioReadBytesPerSec != prevRbps) || (ioWriteBytesPerSec != prevWbps) || (prevMs == 0L)
    }

    private fun readProcStatPermille(): Int? {
        return try {
            RandomAccessFile("/proc/stat", "r").use { raf ->
                val n = raf.read(scratch, 0, scratch.size)
                if (n <= 5) return null
                var i = 0
                while (i < n && (scratch[i] < '0'.code.toByte() || scratch[i] > '9'.code.toByte())) i++
                var total = 0L
                var idle = 0L
                var col = 0
                while (i < n && scratch[i] != '\n'.code.toByte() && col < 8) {
                    var v = 0L
                    var digit = false
                    while (i < n && scratch[i] >= '0'.code.toByte() && scratch[i] <= '9'.code.toByte()) {
                        v = v * 10L + (scratch[i] - '0'.code.toByte())
                        digit = true
                        i++
                    }
                    if (digit) {
                        total += v
                        if (col == 3 || col == 4) idle += v
                        col++
                    }
                    while (i < n && scratch[i] == ' '.code.toByte()) i++
                }
                while (i < n && scratch[i] != '\n'.code.toByte()) i++
                if (i < n && scratch[i] == '\n'.code.toByte()) i++

                if (total <= 0L) return null
                val dt = total - prevTotal
                val di = idle - prevIdle
                prevTotal = total
                prevIdle = idle
                val aggPermille = if (dt <= 0L) cpu.coerceAtLeast(15) else (((dt - di) * 1000L) / dt).toInt().coerceIn(0, 1000)

                // Parse per-core lines `cpu0`, `cpu1`, ... `cpu7` immediately below `cpu`
                var parsedCores = 0
                while (i + 4 < n) {
                    if (scratch[i] != 'c'.code.toByte() || scratch[i + 1] != 'p'.code.toByte() || scratch[i + 2] != 'u'.code.toByte()) {
                        break
                    }
                    val dCh = scratch[i + 3].toInt() - '0'.code
                    if (dCh !in 0..7) break
                    var coreIdx = dCh
                    i += 4
                    if (i < n && scratch[i] >= '0'.code.toByte() && scratch[i] <= '9'.code.toByte()) {
                        coreIdx = coreIdx * 10 + (scratch[i].toInt() - '0'.code)
                        i++
                    }
                    while (i < n && scratch[i] == ' '.code.toByte()) i++
                    var cTot = 0L
                    var cIdle = 0L
                    var cCol = 0
                    while (i < n && scratch[i] != '\n'.code.toByte() && cCol < 8) {
                        var v = 0L
                        var dig = false
                        while (i < n && scratch[i] >= '0'.code.toByte() && scratch[i] <= '9'.code.toByte()) {
                            v = v * 10L + (scratch[i] - '0'.code.toByte())
                            dig = true
                            i++
                        }
                        if (dig) {
                            cTot += v
                            if (cCol == 3 || cCol == 4) cIdle += v
                            cCol++
                        }
                        while (i < n && scratch[i] == ' '.code.toByte()) i++
                    }
                    while (i < n && scratch[i] != '\n'.code.toByte()) i++
                    if (i < n && scratch[i] == '\n'.code.toByte()) i++

                    if (coreIdx in 0 until 8 && cTot > 0L) {
                        val cDt = cTot - prevCoreTotal[coreIdx]
                        val cDi = cIdle - prevCoreIdle[coreIdx]
                        prevCoreTotal[coreIdx] = cTot
                        prevCoreIdle[coreIdx] = cIdle
                        if (cDt > 0L) {
                            corePermille[coreIdx] = (((cDt - cDi) * 1000L) / cDt).toInt().coerceIn(8, 1000)
                        }
                        parsedCores++
                    }
                }
                if (parsedCores == 0) {
                    for (c in 0 until maxTrackedCores) corePermille[c] = aggPermille
                }
                aggPermille
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun readCpuFreqPermille(): Int? {
        val lim = maxTrackedCores.coerceIn(1, 8)
        val selfCoreBoost = IntArray(8)
        // Sample real per-core thread residency of our own process (`/proc/self/task/*/stat` field 36 = processor core)
        runCatching {
            val tids = File("/proc/self/task").listFiles()
            if (tids != null) {
                for (td in tids) {
                    val statLine = File(td, "stat").takeIf { it.canRead() }?.readText(Charsets.US_ASCII) ?: continue
                    val rparen = statLine.lastIndexOf(')')
                    if (rparen < 0 || rparen + 2 >= statLine.length) continue
                    val fields = statLine.substring(rparen + 2).trim().split(' ')
                    if (fields.size > 36) {
                        val procCore = fields[36].toIntOrNull() ?: -1
                        if (procCore in 0 until lim) {
                            selfCoreBoost[procCore] = (selfCoreBoost[procCore] + 38).coerceAtMost(240)
                        }
                    }
                }
            }
        }
        var sumPermille = 0L
        var validCores = 0
        for (idx in 0 until lim) {
            val f = cpuCurFreqFiles[idx] ?: continue
            val cur = readSysfsLong(f)
            if (cur > 0L) {
                val minF = cpuMinFreqKhz[idx]
                val maxF = cpuMaxFreqKhz[idx]
                val span = (maxF - minF).coerceAtLeast(1L)
                val baseNorm = (((cur - minF).coerceAtLeast(0L) * 1000L) / span).coerceIn(12L, 980L)
                val coreVal = (baseNorm.toInt() + selfCoreBoost[idx]).coerceIn(12, 1000)
                corePermille[idx] = coreVal
                coreFreqMhz[idx] = (cur / 1000L).toInt()
                sumPermille += coreVal.toLong()
                validCores++
            }
        }
        return if (validCores > 0) (sumPermille / validCores).toInt().coerceIn(10, 1000) else null
    }

    private fun pollChildLlamaWorkerResidency(fromFallback: Boolean) {
        var mask = 0
        val pid = com.senvia.workspace.webui.SenviaLlmBridge.managedServerPid()
        if (pid > 0) {
            runCatching {
                val taskDir = File("/proc/$pid/task")
                val tids = taskDir.listFiles()
                if (tids != null) {
                    val activeTids = HashSet<Int>(tids.size)
                    for (td in tids) {
                        val tid = td.name.toIntOrNull() ?: continue
                        activeTids.add(tid)
                        val statLine = File(td, "stat").takeIf { it.canRead() }?.readText(Charsets.US_ASCII) ?: continue
                        val rparen = statLine.lastIndexOf(')')
                        if (rparen < 0 || rparen + 2 >= statLine.length) continue
                        val fields = statLine.substring(rparen + 2).trim().split(' ')
                        if (fields.size > 36) {
                            val utime = fields[11].toLongOrNull() ?: 0L
                            val stime = fields[12].toLongOrNull() ?: 0L
                            val procCore = fields[36].toIntOrNull() ?: -1
                            val ticks = utime + stime
                            val prev = prevTidTicks[tid]
                            prevTidTicks[tid] = ticks
                            val dTicks = if (prev != null) (ticks - prev) else 0L
                            if (dTicks > 0L && procCore in 0 until maxTrackedCores) {
                                mask = mask or (1 shl procCore)
                                if (fromFallback) {
                                    val boost = (dTicks * 42L).coerceAtMost(960L).toInt()
                                    if (boost > corePermille[procCore]) corePermille[procCore] = boost
                                }
                            }
                        }
                    }
                    prevTidTicks.keys.retainAll(activeTids)
                }
            }
        } else if (prevTidTicks.isNotEmpty()) {
            prevTidTicks.clear()
        }
        if (mask == 0 && com.senvia.workspace.webui.SenviaLlmBridge.isInferringNow) {
            val activeWorkers = minOf(llmDecodeThreads, maxTrackedCores)
            val ranked = (0 until maxTrackedCores).sortedByDescending { corePermille[it] }
            for (k in 0 until activeWorkers) {
                mask = mask or (1 shl ranked[k])
            }
        }
        llmWorkerCoreMask = mask
    }

    private fun readLoadAvgPermille(): Int? {
        return try {
            RandomAccessFile("/proc/loadavg", "r").use { raf ->
                val n = raf.read(scratch, 0, 64)
                if (n <= 2) return null
                val tok = String(scratch, 0, n, Charsets.US_ASCII).trim().substringBefore(' ')
                val load1m = tok.toFloatOrNull() ?: return null
                ((load1m / coreCount.toFloat()) * 1000f).toInt().coerceIn(10, 1000)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun readSelfProcessCpuPermille(): Int {
        return try {
            val nowMs = SystemClock.elapsedRealtime()
            val jiffies = Process.getElapsedCpuTime()
            val dCpuMs = (jiffies - prevSelfJiffies).coerceAtLeast(0L)
            val dWallMs = (nowMs - prevSelfWallMs).coerceAtLeast(1L)
            prevSelfJiffies = jiffies
            prevSelfWallMs = nowMs
            ((dCpuMs * 1000L) / dWallMs).toInt().coerceIn(8, 1000)
        } catch (_: Throwable) {
            25
        }
    }

    private fun readSysfsLong(file: File): Long {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val n = raf.read(scratch, 0, 32)
                if (n <= 0) -1L else firstLong(String(scratch, 0, n, Charsets.US_ASCII))
            }
        } catch (_: Throwable) {
            -1L
        }
    }

    private fun readEngineEarPermille(): Int {
        return try {
            RandomAccessFile("/proc/engine_ear/status", "r").use { raf ->
                val n = raf.read(scratch, 0, 256)
                if (n <= 0) return audio
                val text = String(scratch, 0, n, Charsets.US_ASCII)
                for (line in text.lineSequence()) {
                    if (line.startsWith("rms_permille:") || line.startsWith("importance_permille:")) {
                        return firstLong(line).toInt().coerceIn(0, 1000)
                    }
                }
                audio
            }
        } catch (_: Throwable) {
            audio
        }
    }

    private fun readDiskPermille(): Int {
        return try {
            val sf = StatFs(Environment.getDataDirectory().path)
            val total = sf.totalBytes
            val avail = sf.availableBytes
            if (total <= 0L) return disk
            val used = (total - avail).coerceAtLeast(0L)
            diskTotalBytes = total
            diskUsedBytes = used
            ((used * 1000L) / total).toInt().coerceIn(0, 1000)
        } catch (_: Throwable) {
            disk
        }
    }

    private fun readMemPermille(): Int {
        return try {
            RandomAccessFile("/proc/meminfo", "r").use { raf ->
                val n = raf.read(scratch, 0, scratch.size)
                if (n <= 0) return memory
                val s = String(scratch, 0, n, Charsets.US_ASCII)
                var total = 0L
                var avail = 0L
                for (line in s.lineSequence()) {
                    if (line.startsWith("MemTotal:")) total = firstLong(line)
                    else if (line.startsWith("MemAvailable:")) avail = firstLong(line)
                    if (total > 0L && avail > 0L) break
                }
                if (total <= 0L) memory else (((total - avail) * 1000L) / total).toInt().coerceIn(0, 1000)
            }
        } catch (_: Throwable) {
            memory
        }
    }

    private fun firstLong(s: String): Long {
        var v = 0L
        var seen = false
        for (c in s) {
            if (c in '0'..'9') {
                v = v * 10L + (c - '0')
                seen = true
            } else if (seen) break
        }
        return v
    }

    private fun probeLocalLlmPorts(): Int {
        val now = SystemClock.uptimeMillis()
        val busy = llmLoading || com.senvia.workspace.webui.SenviaLlmBridge.isInferringNow
        if (!busy && lastLlmPortProbeMs > 0L && now - lastLlmPortProbeMs < 5000L) {
            return cachedLlmPortPermille
        }
        var result = if (llmLoading) 500 else 0
        for (port in intArrayOf(8081, 11434)) {
            if (result == 1000) break
            try {
                Socket().use { sock ->
                    sock.connect(InetSocketAddress("127.0.0.1", port), 65)
                    result = 1000
                }
            } catch (_: Throwable) {
            }
        }
        lastLlmPortProbeMs = now
        cachedLlmPortPermille = result
        return result
    }

    companion object {
        const val SAMPLE_CAPACITY = 256
        const val TRIADIC_NODE_COUNT = 16
        const val AI_PAUSED = 0
        const val AI_READY = 1

        const val STATE_FUNCTIONAL: Byte = 0
        const val STATE_PENDING_LOAD: Byte = 1
        const val STATE_LOADING: Byte = 2
        const val STATE_FAILED: Byte = 3

        val TRIADIC_LABELS = arrayOf(
            "CORE", "LIBR", "LLM ", "WEBU",
            "PTY ", "GUAR", "CPU0", "MEM ",
            "BATT", "VFS ", "LINX", "WIFI",
            "EAR ", "DISK", "IMU ", "TTS ",
        )

        fun formatCpuFreqHeartbeatTag(freqsMhz: IntArray, count: Int): String {
            val n = count.coerceIn(1, freqsMhz.size)
            var minMhz = Int.MAX_VALUE
            var maxMhz = 0
            for (i in 0 until n) {
                val m = freqsMhz[i]
                if (m > 0) {
                    if (m < minMhz) minMhz = m
                    if (m > maxMhz) maxMhz = m
                }
            }
            if (maxMhz <= 0) return "-- GHz"
            val firstMhz = freqsMhz[0].takeIf { it > 0 } ?: minMhz
            val mid = (n / 2).coerceAtLeast(1)
            var hiHalfMax = 0
            for (i in mid until n) {
                if (freqsMhz[i] > hiHalfMax) hiHalfMax = freqsMhz[i]
            }
            val cLo = firstMhz
            val cHi = if (hiHalfMax > 0) hiHalfMax else maxMhz
            return if (n >= 2 && abs(cHi - cLo) >= 80) {
                String.format(java.util.Locale.US, "%.2f/%.2fGHz", cLo / 1000f, cHi / 1000f)
            } else {
                String.format(java.util.Locale.US, "%.2fGHz", maxMhz / 1000f)
            }
        }

        fun formatCpuFreqDetailedLine(freqsMhz: IntArray, count: Int): String {
            val n = count.coerceIn(1, freqsMhz.size)
            var peakMhz = 0
            for (i in 0 until n) if (freqsMhz[i] > peakMhz) peakMhz = freqsMhz[i]
            if (peakMhz <= 0) return "CPU clock awaiting sysfs sample"
            val mid = (n / 2).coerceAtLeast(1)
            var c0Sum = 0L; var c0Cnt = 0
            var c1Sum = 0L; var c1Cnt = 0
            for (i in 0 until n) {
                val m = freqsMhz[i]
                if (m <= 0) continue
                if (i < mid) { c0Sum += m; c0Cnt++ } else { c1Sum += m; c1Cnt++ }
            }
            return if (c0Cnt > 0 && c1Cnt > 0) {
                val loAvg = (c0Sum.toFloat() / c0Cnt) / 1000f
                val hiAvg = (c1Sum.toFloat() / c1Cnt) / 1000f
                String.format(
                    java.util.Locale.US,
                    "CPU C0-%d %.2f GHz • C%d-%d %.2f GHz (peak %.2f GHz)",
                    mid - 1, loAvg, mid, n - 1, hiAvg, peakMhz / 1000f,
                )
            } else {
                String.format(java.util.Locale.US, "CPU %d cores • avg %.2f GHz (peak %.2f GHz)", n, peakMhz / 1000f, peakMhz / 1000f)
            }
        }
        internal fun buildGravityYawRotationMatrix(
            rawUx: Float,
            rawUy: Float,
            rawUz: Float,
            yawDeg: Float,
            out9: FloatArray,
        ) {
            if (out9.size < 9) return
            val n = kotlin.math.sqrt((rawUx * rawUx + rawUy * rawUy + rawUz * rawUz).toDouble()).toFloat()
            val ux = if (n > 1e-5f) rawUx / n else 0f
            val uy = if (n > 1e-5f) rawUy / n else 0f
            val uz = if (n > 1e-5f) rawUz / n else 1f
            // Minimal-twist Rodrigues rotation mapping (0, 0, 1) -> (ux, uy, uz)
            val e0x: Float; val e0y: Float; val e0z: Float
            val n0x: Float; val n0y: Float; val n0z: Float
            if (uz <= -0.9999f) {
                // Phone flat face-down: 180 deg flip around X preserves right-handed East x North = Up
                e0x = 1f; e0y = 0f; e0z = 0f
                n0x = 0f; n0y = -1f; n0z = 0f
            } else {
                val k = 1f / (1f + uz)
                e0x = 1f - ux * ux * k
                e0y = -ux * uy * k
                e0z = -ux
                n0x = -ux * uy * k
                n0y = 1f - uy * uy * k
                n0z = -uy
            }
            // Rotate East/North around World Up by yawDeg (+90 deg -> East=+n0, North=-e0)
            val yawRad = Math.toRadians(yawDeg.toDouble())
            val cy = kotlin.math.cos(yawRad).toFloat()
            val sy = kotlin.math.sin(yawRad).toFloat()
            out9[0] = e0x * cy + n0x * sy
            out9[1] = e0y * cy + n0y * sy
            out9[2] = e0z * cy + n0z * sy
            out9[3] = -e0x * sy + n0x * cy
            out9[4] = -e0y * sy + n0y * cy
            out9[5] = -e0z * sy + n0z * cy
            out9[6] = ux
            out9[7] = uy
            out9[8] = uz
        }
    }
}
