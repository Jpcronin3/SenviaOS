package com.senvia.workspace.obd

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Universal Bluetooth Classic SPP (RFCOMM), Bluetooth Low Energy (BLE GATT UART),
 * Wi-Fi TCP ELM327, and Live Bench Drive Simulator OBD-II Telemetry & Diagnostics Engine.
 *
 * Features:
 *   - Deterministic ELM327 AT handshake (ATZ -> ATE0 -> ATL0 -> ATS0 -> ATH0 -> ATSP0 -> ATDP -> 0100 -> 0101 -> 0902)
 *   - Two-tier polling loop (~10 Hz fast RPM/Speed/Throttle/Load/MAP + ~1 Hz Coolant/IAT/MAF/FuelTrims/Timing/Volts/Fuel)
 *   - Check Engine Light (MIL) & Mode 03 (Stored), Mode 07 (Pending), Mode 0A (Permanent) DTC scanning + Mode 04 Clear
 *   - Streaming CSV trip logger & JSON diagnostic snapshot exporter (`Senvia/Logs/OBD/`)
 *   - Live Cognitive Core & Canopy Custom Tile broadcast bus
 */
object SenviaObdEngine {

    const val TRANSPORT_DISCONNECTED = "DISCONNECTED"
    const val TRANSPORT_BT_CLASSIC = "BT_RFCOMM"
    const val TRANSPORT_BLE_GATT = "BLE_GATT"
    const val TRANSPORT_WIFI_TCP = "WIFI_TCP"
    const val TRANSPORT_SIMULATOR = "SIMULATOR"

    const val STATE_OFFLINE = "OFFLINE"
    const val STATE_CONNECTING = "CONNECTING"
    const val STATE_HANDSHAKE = "ELM327 INIT"
    const val STATE_LIVE = "LIVE ECU"
    const val STATE_SIMULATING = "BENCH SIM"
    const val STATE_ERROR = "FAULT"

    const val DISPLAY_MODE_AUTO_ON_CONNECT = "AUTO_ON_CONNECT"
    const val DISPLAY_MODE_ALWAYS_PINNED = "ALWAYS_PINNED"
    const val DISPLAY_MODE_HIDDEN = "HIDDEN_COCKPIT_ONLY"

    const val STYLE_TWIN_ARC = "TWIN_ARC"
    const val STYLE_COMPACT_HUD = "COMPACT_HUD"
    const val STYLE_HERO_CLUSTER = "HERO_CLUSTER"
    const val STYLE_BIO_SPIRAL = "BIO_SPIRAL"

    const val SPEEDO_MODE_ANALOG = "ANALOG"
    const val SPEEDO_MODE_DIGITAL = "DIGITAL"

    const val STATS_THERMAL_ELEC = "THERMAL_ELEC"
    const val STATS_PERFORMANCE = "PERFORMANCE"
    const val STATS_MINIMAL = "MINIMAL"

    private const val PREFS_OBD = "senvia_obd_prefs"
    private const val KEY_USE_IMPERIAL = "use_imperial_units"
    private const val KEY_PIN_COGNITIVE_CORE = "pin_obd_to_cognitive_core"
    private const val KEY_DISPLAY_MODE = "obd_display_mode_v142"
    private const val KEY_AUTO_CONNECT_ON_FOUND = "obd_auto_connect_on_found"
    private const val KEY_KEEP_VISIBLE_ON_CEL = "obd_keep_visible_on_cel"
    private const val KEY_TILE_LAYOUT_STYLE = "obd_tile_layout_style"
    private const val KEY_SPEEDOMETER_MODE = "obd_speedometer_mode"
    private const val KEY_SECONDARY_STATS_PRESET = "obd_secondary_stats_preset"
    private const val KEY_SHOW_SHIFT_LIGHTS = "obd_show_shift_lights"
    private const val KEY_SHOW_HEX_CORE_ARC = "obd_show_hex_core_arc"
    private const val KEY_SHOW_CEL_BADGE = "obd_show_cel_badge"
    private const val KEY_REDLINE_RPM = "obd_redline_rpm"
    private const val KEY_LAST_BT_ADDR = "last_bt_mac"
    private const val KEY_LAST_BT_NAME = "last_bt_name"
    private const val KEY_LAST_WIFI_ENDPOINT = "last_wifi_endpoint"

    private val OBD_DONGLE_KEYWORDS = listOf(
        "OBD", "ELM327", "OBDII", "OBDLINK", "V-LINK", "VLINK",
        "VGATE", "ICAR", "VEEPEAK", "BAFX", "VIECAR", "KONNWEI",
        "SCANTOOL", "IOS-VLINK", "CHX",
    )

    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    // Standard BLE OBD-II UART service/characteristic profiles (Veepeak/Vgate FFF0, Viecar/HM-10 FFE0, OBDLink/NUS 6E40)
    private val BLE_SERVICE_CANDIDATES = listOf(
        UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb"),
        UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb"),
        UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e"),
    )

    const val HISTORY_CAPACITY = 160

    data class DiscoveredDongle(
        val name: String,
        val address: String,
        val isBle: Boolean,
        val rssi: Int,
        val bonded: Boolean,
    )

    data class ObdTelemetrySnapshot(
        val connectionState: String = STATE_OFFLINE,
        val transportKind: String = TRANSPORT_DISCONNECTED,
        val adapterName: String = "No OBD-II Dongle",
        val adapterVersion: String = "--",
        val protocolName: String = "--",
        val vin: String = "--",
        val rpm: Int = 0,
        val speedKmh: Int = 0,
        val coolantC: Int = 0,
        val intakeAirC: Int = 0,
        val oilTempC: Int = 0,
        val throttlePct: Float = 0f,
        val engineLoadPct: Float = 0f,
        val mapKpa: Int = 101,
        val baroKpa: Int = 101,
        val mafGramsPerSec: Float = 0f,
        val shortFuelTrimPct: Float = 0f,
        val longFuelTrimPct: Float = 0f,
        val timingAdvanceDeg: Float = 0f,
        val moduleVoltage: Float = 12.6f,
        val fuelLevelPct: Float = 0f,
        val runtimeSec: Int = 0,
        val instantMpg: Float = 0f,
        val instantLPer100Km: Float = 0f,
        val fuelRateLph: Float = 0f,
        val estimatedGear: String = "N",
        val tripDistanceKm: Float = 0f,
        val peakRpm: Int = 0,
        val peakSpeedKmh: Int = 0,
        val milIlluminated: Boolean = false,
        val storedDtcCount: Int = 0,
        val dtcs: List<ObdDtcCatalog.DtcEntry> = emptyList(),
        val readinessMonitors: List<Pair<String, String>> = emptyList(),
        val loggingActive: Boolean = false,
        val activeLogFileName: String = "",
        val loggedRows: Long = 0L,
        val statusNote: String = "Idle — Pair Bluetooth ELM327 dongle or start Bench Simulator",
        val updatedUptimeMs: Long = 0L,
    ) {
        fun speedDisplay(imperial: Boolean): Int =
            if (imperial) (speedKmh * 0.621371f).roundToInt() else speedKmh

        fun peakSpeedDisplay(imperial: Boolean): Int =
            if (imperial) (peakSpeedKmh * 0.621371f).roundToInt() else peakSpeedKmh

        fun speedUnit(imperial: Boolean): String = if (imperial) "MPH" else "KM/H"

        fun coolantDisplay(imperial: Boolean): Int =
            if (imperial) ((coolantC * 9f / 5f) + 32f).roundToInt() else coolantC

        fun intakeDisplay(imperial: Boolean): Int =
            if (imperial) ((intakeAirC * 9f / 5f) + 32f).roundToInt() else intakeAirC

        fun tempUnit(imperial: Boolean): String = if (imperial) "°F" else "°C"

        fun boostOrVacDisplay(imperial: Boolean): String {
            val deltaKpa = mapKpa - baroKpa
            return if (imperial) {
                val psi = deltaKpa * 0.145038f
                if (psi >= -0.3f) String.format(Locale.US, "+%.1f PSI", max(0f, psi))
                else String.format(Locale.US, "%.1f inHg", deltaKpa * 0.2953f)
            } else {
                String.format(Locale.US, "%d kPa", mapKpa)
            }
        }

        fun economyDisplay(imperial: Boolean): String =
            if (speedKmh < 3) {
                String.format(Locale.US, "%.1f L/h", fuelRateLph)
            } else if (imperial) {
                String.format(Locale.US, "%.1f MPG", instantMpg.coerceIn(0f, 99.9f))
            } else {
                String.format(Locale.US, "%.1f L/100", instantLPer100Km.coerceIn(0f, 45f))
            }

        fun tripDistanceDisplay(imperial: Boolean): String =
            if (imperial) String.format(Locale.US, "%.2f mi", tripDistanceKm * 0.621371f)
            else String.format(Locale.US, "%.2f km", tripDistanceKm)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(ObdTelemetrySnapshot) -> Unit>()
    private val consoleHistory = CopyOnWriteArrayList<String>()
    private val discoveredBleDevices = CopyOnWriteArrayList<DiscoveredDongle>()

    @Volatile var snapshot: ObdTelemetrySnapshot = ObdTelemetrySnapshot()
        private set

    @Volatile private var workerThread: Thread? = null
    @Volatile private var workerRunning: Boolean = false
    @Volatile private var simFaultsInjected: Boolean = false

    // Live socket / GATT handles for raw command injection & clean teardown
    @Volatile private var activeBtSocket: BluetoothSocket? = null
    @Volatile private var activeTcpSocket: Socket? = null
    @Volatile private var activeInStream: InputStream? = null
    @Volatile private var activeOutStream: OutputStream? = null
    @Volatile private var activeBleGatt: BluetoothGatt? = null
    @Volatile private var activeBleWriteChar: BluetoothGattCharacteristic? = null
    private val blePromptQueue = LinkedBlockingQueue<String>()
    private val bleAccumBuffer = StringBuilder()
    private val commandQueue = LinkedBlockingQueue<Pair<String, (String) -> Unit>>()
    private val ioLock = Any()

    // Rolling sparkline ring buffers (RPM & Speed KM/H)
    private val rpmHistoryRing = IntArray(HISTORY_CAPACITY)
    private val speedHistoryRing = IntArray(HISTORY_CAPACITY)
    @Volatile private var historyWriteIdx: Int = 0
    @Volatile private var historyCount: Int = 0

    // CSV Trip Logger state
    @Volatile private var csvWriter: BufferedWriter? = null
    @Volatile private var activeCsvFile: File? = null
    @Volatile private var loggedRowCount: Long = 0L

    // Cached preferences & connectionFound state for 0-overhead Canvas reads
    @Volatile var useImperialCached: Boolean = true
        private set
    @Volatile var displayModeCached: String = DISPLAY_MODE_AUTO_ON_CONNECT
        private set
    @Volatile var autoConnectOnFoundCached: Boolean = true
        private set
    @Volatile var keepVisibleOnCelCached: Boolean = true
        private set
    @Volatile var tileLayoutStyleCached: String = STYLE_TWIN_ARC
        private set
    @Volatile var speedometerModeCached: String = SPEEDO_MODE_ANALOG
        private set
    @Volatile var secondaryStatsPresetCached: String = STATS_THERMAL_ELEC
        private set
    @Volatile var showShiftLightsCached: Boolean = true
        private set
    @Volatile var showHexCoreArcCached: Boolean = true
        private set
    @Volatile var showCelAlertBadgeCached: Boolean = true
        private set
    @Volatile var redlineRpmCached: Int = 6000
        private set
    @Volatile var connectionFoundActive: Boolean = false
        private set
    @Volatile private var activeConnectedBtAddress: String = ""
    @Volatile private var btWatcherRegistered: Boolean = false

    fun syncPrefs(context: Context) {
        val sp = context.getSharedPreferences(PREFS_OBD, Context.MODE_PRIVATE)
        useImperialCached = sp.getBoolean(KEY_USE_IMPERIAL, true)
        val rawMode = sp.getString(KEY_DISPLAY_MODE, DISPLAY_MODE_AUTO_ON_CONNECT).orEmpty()
        displayModeCached = when (rawMode) {
            DISPLAY_MODE_ALWAYS_PINNED, DISPLAY_MODE_HIDDEN, DISPLAY_MODE_AUTO_ON_CONNECT -> rawMode
            else -> DISPLAY_MODE_AUTO_ON_CONNECT
        }
        autoConnectOnFoundCached = sp.getBoolean(KEY_AUTO_CONNECT_ON_FOUND, true)
        keepVisibleOnCelCached = sp.getBoolean(KEY_KEEP_VISIBLE_ON_CEL, true)
        val rawStyle = sp.getString(KEY_TILE_LAYOUT_STYLE, STYLE_TWIN_ARC).orEmpty()
        tileLayoutStyleCached = when (rawStyle) {
            STYLE_COMPACT_HUD, STYLE_HERO_CLUSTER, STYLE_BIO_SPIRAL, STYLE_TWIN_ARC -> rawStyle
            else -> STYLE_TWIN_ARC
        }
        val rawSpeedo = sp.getString(KEY_SPEEDOMETER_MODE, SPEEDO_MODE_ANALOG).orEmpty()
        speedometerModeCached = if (rawSpeedo == SPEEDO_MODE_DIGITAL) SPEEDO_MODE_DIGITAL else SPEEDO_MODE_ANALOG
        val rawStats = sp.getString(KEY_SECONDARY_STATS_PRESET, STATS_THERMAL_ELEC).orEmpty()
        secondaryStatsPresetCached = when (rawStats) {
            STATS_PERFORMANCE, STATS_MINIMAL, STATS_THERMAL_ELEC -> rawStats
            else -> STATS_THERMAL_ELEC
        }
        showShiftLightsCached = sp.getBoolean(KEY_SHOW_SHIFT_LIGHTS, true)
        showHexCoreArcCached = sp.getBoolean(KEY_SHOW_HEX_CORE_ARC, true)
        showCelAlertBadgeCached = sp.getBoolean(KEY_SHOW_CEL_BADGE, true)
        redlineRpmCached = sp.getInt(KEY_REDLINE_RPM, 6000).coerceIn(4500, 8000)
    }

    fun useImperialUnits(context: Context): Boolean {
        syncPrefs(context)
        return useImperialCached
    }

    fun setUseImperialUnits(context: Context, imperial: Boolean) {
        useImperialCached = imperial
        context.getSharedPreferences(PREFS_OBD, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_USE_IMPERIAL, imperial).apply()
        notifyListeners()
    }

    fun displayMode(context: Context): String {
        syncPrefs(context)
        return displayModeCached
    }

    fun setDisplayMode(context: Context, mode: String) {
        val norm = when (mode) {
            DISPLAY_MODE_ALWAYS_PINNED, DISPLAY_MODE_HIDDEN -> mode
            else -> DISPLAY_MODE_AUTO_ON_CONNECT
        }
        displayModeCached = norm
        context.getSharedPreferences(PREFS_OBD, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DISPLAY_MODE, norm)
            .putBoolean(KEY_PIN_COGNITIVE_CORE, norm == DISPLAY_MODE_ALWAYS_PINNED)
            .apply()
        notifyListeners()
    }

    fun isPinnedToCognitiveCore(context: Context): Boolean =
        displayMode(context) == DISPLAY_MODE_ALWAYS_PINNED

    fun setPinnedToCognitiveCore(context: Context, pinned: Boolean) {
        setDisplayMode(context, if (pinned) DISPLAY_MODE_ALWAYS_PINNED else DISPLAY_MODE_AUTO_ON_CONNECT)
    }

    fun autoConnectOnFound(context: Context): Boolean {
        syncPrefs(context)
        return autoConnectOnFoundCached
    }

    fun setAutoConnectOnFound(context: Context, enabled: Boolean) {
        autoConnectOnFoundCached = enabled
        context.getSharedPreferences(PREFS_OBD, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_CONNECT_ON_FOUND, enabled).apply()
        if (enabled) ensureAutoConnectWatcherRegistered(context)
        notifyListeners()
    }

    fun keepVisibleOnCel(context: Context): Boolean {
        syncPrefs(context)
        return keepVisibleOnCelCached
    }

    fun setKeepVisibleOnCel(context: Context, keep: Boolean) {
        keepVisibleOnCelCached = keep
        context.getSharedPreferences(PREFS_OBD, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_KEEP_VISIBLE_ON_CEL, keep).apply()
        notifyListeners()
    }

    fun tileLayoutStyle(context: Context): String {
        syncPrefs(context)
        return tileLayoutStyleCached
    }

    fun setTileLayoutStyle(context: Context, style: String) {
        val norm = when (style) {
            STYLE_COMPACT_HUD, STYLE_HERO_CLUSTER, STYLE_BIO_SPIRAL -> style
            else -> STYLE_TWIN_ARC
        }
        tileLayoutStyleCached = norm
        context.getSharedPreferences(PREFS_OBD, Context.MODE_PRIVATE)
            .edit().putString(KEY_TILE_LAYOUT_STYLE, norm).apply()
        notifyListeners()
    }

    fun speedometerMode(context: Context): String {
        syncPrefs(context)
        return speedometerModeCached
    }

    fun setSpeedometerMode(context: Context, mode: String) {
        val norm = if (mode == SPEEDO_MODE_DIGITAL) SPEEDO_MODE_DIGITAL else SPEEDO_MODE_ANALOG
        speedometerModeCached = norm
        context.getSharedPreferences(PREFS_OBD, Context.MODE_PRIVATE)
            .edit().putString(KEY_SPEEDOMETER_MODE, norm).apply()
        notifyListeners()
    }

    fun toggleSpeedometerMode(context: Context): String {
        val next = if (speedometerMode(context) == SPEEDO_MODE_ANALOG) SPEEDO_MODE_DIGITAL else SPEEDO_MODE_ANALOG
        setSpeedometerMode(context, next)
        return next
    }

    fun secondaryStatsPreset(context: Context): String {
        syncPrefs(context)
        return secondaryStatsPresetCached
    }

    fun setSecondaryStatsPreset(context: Context, preset: String) {
        val norm = when (preset) {
            STATS_PERFORMANCE, STATS_MINIMAL -> preset
            else -> STATS_THERMAL_ELEC
        }
        secondaryStatsPresetCached = norm
        context.getSharedPreferences(PREFS_OBD, Context.MODE_PRIVATE)
            .edit().putString(KEY_SECONDARY_STATS_PRESET, norm).apply()
        notifyListeners()
    }

    fun showShiftLights(context: Context): Boolean {
        syncPrefs(context)
        return showShiftLightsCached
    }

    fun setShowShiftLights(context: Context, show: Boolean) {
        showShiftLightsCached = show
        context.getSharedPreferences(PREFS_OBD, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SHOW_SHIFT_LIGHTS, show).apply()
        notifyListeners()
    }

    fun showHexCoreArc(context: Context): Boolean {
        syncPrefs(context)
        return showHexCoreArcCached
    }

    fun setShowHexCoreArc(context: Context, show: Boolean) {
        showHexCoreArcCached = show
        context.getSharedPreferences(PREFS_OBD, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SHOW_HEX_CORE_ARC, show).apply()
        notifyListeners()
    }

    fun showCelAlertBadge(context: Context): Boolean {
        syncPrefs(context)
        return showCelAlertBadgeCached
    }

    fun setShowCelAlertBadge(context: Context, show: Boolean) {
        showCelAlertBadgeCached = show
        context.getSharedPreferences(PREFS_OBD, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SHOW_CEL_BADGE, show).apply()
        notifyListeners()
    }

    fun redlineRpm(context: Context): Int {
        syncPrefs(context)
        return redlineRpmCached
    }

    fun setRedlineRpm(context: Context, rpm: Int) {
        val clamped = rpm.coerceIn(4500, 8000)
        redlineRpmCached = clamped
        context.getSharedPreferences(PREFS_OBD, Context.MODE_PRIVATE)
            .edit().putInt(KEY_REDLINE_RPM, clamped).apply()
        notifyListeners()
    }

    fun isLikelyObdDongleName(deviceName: String?, address: String? = null, lastSavedAddress: String? = null): Boolean {
        if (!address.isNullOrBlank() && !lastSavedAddress.isNullOrBlank() && address.equals(lastSavedAddress, ignoreCase = true)) {
            return true
        }
        val up = deviceName?.trim()?.uppercase(Locale.US).orEmpty()
        if (up.isEmpty()) return false
        return OBD_DONGLE_KEYWORDS.any { kw -> up.contains(kw) }
    }

    @SuppressLint("MissingPermission", "UnspecifiedRegisterReceiverFlag")
    fun ensureAutoConnectWatcherRegistered(context: Context) {
        val appCtx = context.applicationContext ?: context
        syncPrefs(appCtx)
        if (btWatcherRegistered) return
        synchronized(ioLock) {
            if (btWatcherRegistered) return
            val filter = IntentFilter()
            filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    val c = ctx ?: appCtx
                    val act = intent?.action ?: return
                    if (!autoConnectOnFoundCached) return
                    when (act) {
                        BluetoothDevice.ACTION_ACL_CONNECTED -> {
                            if (!hasBluetoothConnectPermission(c) || isTelemetryLive()) return
                            @Suppress("DEPRECATION")
                            val dev: BluetoothDevice? = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                            if (dev != null) {
                                val sp = c.getSharedPreferences(PREFS_OBD, Context.MODE_PRIVATE)
                                val lastMac = sp.getString(KEY_LAST_BT_ADDR, "").orEmpty()
                                val dName = runCatching { dev.name }.getOrNull().orEmpty()
                                val dAddr = dev.address.orEmpty()
                                if (dAddr.isNotEmpty() && isLikelyObdDongleName(dName, dAddr, lastMac)) {
                                    val isBleOnly = runCatching { dev.type == BluetoothDevice.DEVICE_TYPE_LE }.getOrDefault(false)
                                    onConnectionFound(c, dAddr, dName.ifBlank { "OBD-II Dongle" }, isBleOnly)
                                }
                            }
                        }
                        BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                            @Suppress("DEPRECATION")
                            val dev: BluetoothDevice? = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                            val dAddr = dev?.address.orEmpty()
                            if (dAddr.isNotEmpty() && dAddr.equals(activeConnectedBtAddress, ignoreCase = true)) {
                                pushConsole("BT ACL DISCONNECTED ($dAddr) -> toggling OBD-II display off")
                                stopCsvTripLog()
                                disconnect()
                            }
                        }
                    }
                }
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    appCtx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    appCtx.registerReceiver(receiver, filter)
                }
                btWatcherRegistered = true
            }
        }
    }

    /**
     * Invoked automatically when a paired/nearby OBD-II dongle connection is found,
     * immediately latching `connectionFoundActive = true` so the Cognitive Core display toggles ON.
     */
    fun onConnectionFound(context: Context, address: String, name: String, useBleGatt: Boolean) {
        connectionFoundActive = true
        pushConsole("CONNECTION FOUND -> $name [$address] (Auto-toggling OBD-II display ON)")
        connectBluetoothDongle(context, address, name, useBleGatt)
    }

    fun lastWifiEndpoint(context: Context): String =
        context.getSharedPreferences(PREFS_OBD, Context.MODE_PRIVATE)
            .getString(KEY_LAST_WIFI_ENDPOINT, "192.168.0.10:35000").orEmpty()

    fun isTelemetryLive(): Boolean {
        val st = snapshot.connectionState
        return st == STATE_LIVE || st == STATE_SIMULATING || st == STATE_CONNECTING || st == STATE_HANDSHAKE
    }

    /**
     * Strictly true only when an actual Bluetooth car / OBD-II dongle connection is found or live
     * (never triggered by offline state or bench simulation).
     */
    fun isBluetoothCarConnected(): Boolean {
        val st = snapshot.connectionState
        val tr = snapshot.transportKind
        val isBtTransport = (tr == TRANSPORT_BT_CLASSIC || tr == TRANSPORT_BLE_GATT)
        val isBtActive = (st == STATE_LIVE || st == STATE_HANDSHAKE || st == STATE_CONNECTING)
        return (isBtTransport && isBtActive) || activeConnectedBtAddress.isNotBlank() || connectionFoundActive
    }

    fun shouldShowInCognitiveCore(context: Context): Boolean {
        syncPrefs(context)
        if (displayModeCached == DISPLAY_MODE_HIDDEN) return false
        return isBluetoothCarConnected()
    }

    fun addListener(listener: (ObdTelemetrySnapshot) -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: (ObdTelemetrySnapshot) -> Unit) {
        listeners.remove(listener)
    }

    fun copyHistoryTraces(): Pair<IntArray, IntArray> {
        val count = historyCount.coerceIn(0, HISTORY_CAPACITY)
        val rpms = IntArray(count)
        val spds = IntArray(count)
        val start = (historyWriteIdx - count + HISTORY_CAPACITY * 2) % HISTORY_CAPACITY
        for (i in 0 until count) {
            val slot = (start + i) % HISTORY_CAPACITY
            rpms[i] = rpmHistoryRing[slot]
            spds[i] = speedHistoryRing[slot]
        }
        return rpms to spds
    }

    fun recentConsoleLines(): List<String> = consoleHistory.toList().takeLast(60)

    private fun pushConsole(line: String) {
        val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        consoleHistory.add("[$stamp] $line")
        while (consoleHistory.size > 120) {
            consoleHistory.removeAt(0)
        }
    }

    private fun pushHistorySample(rpm: Int, speedKmh: Int) {
        val slot = historyWriteIdx % HISTORY_CAPACITY
        rpmHistoryRing[slot] = rpm
        speedHistoryRing[slot] = speedKmh
        historyWriteIdx = (slot + 1) % HISTORY_CAPACITY
        if (historyCount < HISTORY_CAPACITY) historyCount += 1
    }

    fun hasBluetoothConnectPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    fun hasBluetoothScanPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }

    fun requiredBluetoothPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    @SuppressLint("MissingPermission")
    fun listPairedAndDiscoveredDongles(context: Context): List<DiscoveredDongle> {
        val out = ArrayList<DiscoveredDongle>()
        val seenAddr = HashSet<String>()
        if (hasBluetoothConnectPermission(context)) {
            runCatching {
                val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                val adapter: BluetoothAdapter? = bm?.adapter
                val bonded = adapter?.bondedDevices.orEmpty()
                for (dev in bonded) {
                    val addr = dev.address.orEmpty()
                    if (addr.isNotEmpty() && seenAddr.add(addr)) {
                        val nm = dev.name?.takeIf { it.isNotBlank() } ?: "Paired Bluetooth Device"
                        val isBleType = dev.type == BluetoothDevice.DEVICE_TYPE_LE
                        out.add(DiscoveredDongle(nm, addr, isBle = isBleType, rssi = 0, bonded = true))
                    }
                }
            }
        }
        for (ble in discoveredBleDevices) {
            if (seenAddr.add(ble.address)) {
                out.add(ble)
            }
        }
        // Sort likely OBD/ELM327/Vgate/OBDLink/Veepeak/BAFX adapters to the top!
        return out.sortedWith(
            compareByDescending<DiscoveredDongle> { d ->
                val u = d.name.uppercase(Locale.US)
                u.contains("OBD") || u.contains("ELM") || u.contains("VLINK") ||
                    u.contains("VGATE") || u.contains("VEEPEAK") || u.contains("ICAR") || u.contains("BAFX") || u.contains("IOS-VLINK")
            }.thenByDescending { it.bonded }
        )
    }

    @Volatile private var activeBleScannerCallback: ScanCallback? = null

    @SuppressLint("MissingPermission")
    fun startBleScan(context: Context, durationMs: Long = 6500L, onUpdate: (() -> Unit)? = null) {
        if (!hasBluetoothScanPermission(context)) return
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
        val scanner = bm.adapter?.bluetoothLeScanner ?: return
        stopBleScan(context)
        discoveredBleDevices.clear()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult?) {
                val dev = result?.device ?: return
                val addr = dev.address ?: return
                val name = runCatching { dev.name }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: result.scanRecord?.deviceName?.takeIf { it.isNotBlank() }
                    ?: return
                val entry = DiscoveredDongle(
                    name = name,
                    address = addr,
                    isBle = true,
                    rssi = result.rssi,
                    bonded = dev.bondState == BluetoothDevice.BOND_BONDED,
                )
                val existingIdx = discoveredBleDevices.indexOfFirst { it.address == addr }
                if (existingIdx >= 0) {
                    discoveredBleDevices[existingIdx] = entry
                } else {
                    discoveredBleDevices.add(entry)
                }
                mainHandler.post { onUpdate?.invoke() }
            }
        }
        activeBleScannerCallback = cb
        runCatching { scanner.startScan(cb) }
        mainHandler.postDelayed({ stopBleScan(context); onUpdate?.invoke() }, durationMs)
    }

    @SuppressLint("MissingPermission")
    fun stopBleScan(context: Context) {
        val cb = activeBleScannerCallback ?: return
        activeBleScannerCallback = null
        runCatching {
            val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            bm?.adapter?.bluetoothLeScanner?.stopScan(cb)
        }
    }

    // -------------------------------------------------------------------------
    // Connection Lifecycles: Classic RFCOMM, BLE GATT, Wi-Fi TCP, Bench Sim
    // -------------------------------------------------------------------------
    @SuppressLint("MissingPermission")
    fun connectBluetoothDongle(context: Context, address: String, name: String, useBleGatt: Boolean) {
        val appCtx = context.applicationContext ?: context
        disconnect()
        appCtx.getSharedPreferences(PREFS_OBD, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST_BT_ADDR, address)
            .putString(KEY_LAST_BT_NAME, name)
            .apply()

        activeConnectedBtAddress = address
        connectionFoundActive = true
        workerRunning = true
        updateSnapshot(
            snapshot.copy(
                connectionState = STATE_CONNECTING,
                transportKind = if (useBleGatt) TRANSPORT_BLE_GATT else TRANSPORT_BT_CLASSIC,
                adapterName = "$name ($address)",
                statusNote = "Opening ${if (useBleGatt) "BLE GATT UART" else "Bluetooth RFCOMM SPP"} socket to $name…",
            )
        )
        pushConsole("CONNECT -> $name [$address] mode=${if (useBleGatt) "BLE" else "RFCOMM"}")

        val th = Thread({
            try {
                val bm = appCtx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                val adapter = bm?.adapter ?: error("Bluetooth adapter unavailable on device")
                if (!adapter.isEnabled) error("Bluetooth is turned OFF — enable Bluetooth first")
                runCatching { adapter.cancelDiscovery() }
                val device = adapter.getRemoteDevice(address)

                if (useBleGatt) {
                    openBleGattSession(appCtx, device, name)
                } else {
                    val sock = try {
                        device.createRfcommSocketToServiceRecord(SPP_UUID).also { it.connect() }
                    } catch (primaryErr: Throwable) {
                        pushConsole("Secure RFCOMM fallback -> trying insecure SPP channel (${primaryErr.message})")
                        device.createInsecureRfcommSocketToServiceRecord(SPP_UUID).also { it.connect() }
                    }
                    activeBtSocket = sock
                    activeInStream = sock.inputStream
                    activeOutStream = sock.outputStream
                    runElm327PollingSession(appCtx, isBle = false)
                }
            } catch (t: Throwable) {
                if (workerRunning) {
                    pushConsole("ERROR: ${t.message}")
                    updateSnapshot(
                        snapshot.copy(
                            connectionState = STATE_ERROR,
                            statusNote = "Connection failed: ${t.message ?: t.javaClass.simpleName}",
                        )
                    )
                }
            } finally {
                closeTransportsQuietly()
            }
        }, "senvia-obd-bt-worker").apply { isDaemon = true }
        workerThread = th
        th.start()
    }

    fun connectWifiElm327(context: Context, endpointRaw: String) {
        val appCtx = context.applicationContext ?: context
        disconnect()
        val clean = endpointRaw.trim().ifEmpty { "192.168.0.10:35000" }
        val host = clean.substringBefore(':').trim()
        val port = clean.substringAfter(':', "35000").trim().toIntOrNull()?.coerceIn(1, 65535) ?: 35000
        appCtx.getSharedPreferences(PREFS_OBD, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST_WIFI_ENDPOINT, "$host:$port")
            .apply()

        connectionFoundActive = true
        workerRunning = true
        updateSnapshot(
            snapshot.copy(
                connectionState = STATE_CONNECTING,
                transportKind = TRANSPORT_WIFI_TCP,
                adapterName = "Wi-Fi ELM327 ($host:$port)",
                statusNote = "Connecting TCP socket to $host:$port…",
            )
        )
        pushConsole("CONNECT TCP -> $host:$port")

        val th = Thread({
            try {
                val sock = Socket()
                sock.soTimeout = 3500
                sock.connect(InetSocketAddress(host, port), 3500)
                activeTcpSocket = sock
                activeInStream = sock.getInputStream()
                activeOutStream = sock.getOutputStream()
                runElm327PollingSession(appCtx, isBle = false)
            } catch (t: Throwable) {
                if (workerRunning) {
                    pushConsole("TCP ERROR: ${t.message}")
                    updateSnapshot(
                        snapshot.copy(
                            connectionState = STATE_ERROR,
                            statusNote = "Wi-Fi OBD error: ${t.message}",
                        )
                    )
                }
            } finally {
                closeTransportsQuietly()
            }
        }, "senvia-obd-tcp-worker").apply { isDaemon = true }
        workerThread = th
        th.start()
    }

    @SuppressLint("MissingPermission")
    private fun openBleGattSession(appCtx: Context, device: BluetoothDevice, displayName: String) {
        blePromptQueue.clear()
        synchronized(bleAccumBuffer) { bleAccumBuffer.clear() }
        val readyLatch = LinkedBlockingQueue<Boolean>()

        val gattCb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    pushConsole("BLE connected -> discovering OBD GATT UART services…")
                    gatt.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    readyLatch.offer(false)
                    workerRunning = false
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    readyLatch.offer(false)
                    return
                }
                var notifyCh: BluetoothGattCharacteristic? = null
                var writeCh: BluetoothGattCharacteristic? = null

                for (svcUuid in BLE_SERVICE_CANDIDATES) {
                    val svc = gatt.getService(svcUuid) ?: continue
                    for (ch in svc.characteristics) {
                        val props = ch.properties
                        if (notifyCh == null && (props and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE)) != 0) {
                            notifyCh = ch
                        }
                        if (writeCh == null && (props and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0) {
                            writeCh = ch
                        }
                    }
                    if (notifyCh != null && writeCh != null) break
                }

                if (notifyCh == null || writeCh == null) {
                    pushConsole("BLE UART characteristics not found on $displayName")
                    readyLatch.offer(false)
                    return
                }

                activeBleWriteChar = writeCh
                gatt.setCharacteristicNotification(notifyCh, true)
                val cccd: BluetoothGattDescriptor? = notifyCh.getDescriptor(CCCD_UUID)
                if (cccd != null) {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(cccd)
                }
                readyLatch.offer(true)
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                @Suppress("DEPRECATION")
                val chunk = characteristic.value?.toString(StandardCharsets.US_ASCII).orEmpty()
                onBleAsciiChunk(chunk)
            }
        }

        val gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(appCtx, false, gattCb, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(appCtx, false, gattCb)
        }
        activeBleGatt = gatt
        val ok = readyLatch.poll(8, TimeUnit.SECONDS) == true
        if (!ok) error("BLE GATT UART handshake timed out on $displayName")
        Thread.sleep(250L)
        runElm327PollingSession(appCtx, isBle = true)
    }

    private fun onBleAsciiChunk(chunk: String) {
        if (chunk.isEmpty()) return
        synchronized(bleAccumBuffer) {
            bleAccumBuffer.append(chunk)
            while (true) {
                val promptIdx = bleAccumBuffer.indexOf(">")
                if (promptIdx < 0) break
                val frame = bleAccumBuffer.substring(0, promptIdx).trim()
                bleAccumBuffer.delete(0, promptIdx + 1)
                blePromptQueue.offer(frame)
            }
        }
    }

    fun startBenchSimulator(context: Context, injectSampleCelFaults: Boolean = false) {
        val appCtx = context.applicationContext ?: context
        disconnect()
        simFaultsInjected = injectSampleCelFaults
        connectionFoundActive = true
        workerRunning = true
        pushConsole("SIMULATOR STARTED (Realistic 5-speed drive cycle + SAE J1979 telemetry)")

        val th = Thread({
            var tSec = 0.0
            var tripKm = 0f
            var peakR = 820
            var peakS = 0
            var lastTickMs = SystemClock.elapsedRealtime()

            while (workerRunning) {
                val nowMs = SystemClock.elapsedRealtime()
                val dt = ((nowMs - lastTickMs) / 1000f).coerceIn(0.02f, 0.5f)
                lastTickMs = nowMs
                tSec += dt

                // Smooth 48-second urban/highway acceleration, gear shifts, cruise & engine-braking cycle
                val phase = (tSec % 48.0)
                val targetSpeedKmh: Float = when {
                    phase < 4.0 -> 0f // Warm idle
                    phase < 18.0 -> ((phase - 4.0) / 14.0 * 104.0).toFloat() // Accel through gears 1..5 to ~65 MPH
                    phase < 34.0 -> (104.0 + sin(phase * 0.7) * 5.5).toFloat() // Highway cruise
                    phase < 43.0 -> ((43.0 - phase) / 9.0 * 104.0).toFloat() // Decel / DFCO
                    else -> 0f
                }
                val gearIdx: Int = when {
                    targetSpeedKmh < 2f -> 0
                    targetSpeedKmh < 24f -> 1
                    targetSpeedKmh < 46f -> 2
                    targetSpeedKmh < 70f -> 3
                    targetSpeedKmh < 92f -> 4
                    else -> 5
                }
                val gearRatios = floatArrayOf(0f, 115f, 68f, 47f, 36f, 28.5f)
                val rawRpm = if (gearIdx == 0) {
                    (785.0 + sin(tSec * 2.3) * 18.0).roundToInt()
                } else {
                    (920f + targetSpeedKmh * gearRatios[gearIdx]).roundToInt().coerceIn(1100, 6450)
                }
                val decel = phase in 34.0..43.0
                val throttle = when {
                    gearIdx == 0 -> 11.4f
                    decel -> 4.2f
                    phase < 18.0 -> (38f + (rawRpm % 1400) / 35f).coerceIn(22f, 84f)
                    else -> (23f + (sin(tSec * 0.9) * 4.0).toFloat())
                }
                val load = if (decel) 12.5f else (throttle * 0.92f + 8f).coerceIn(16f, 94f)
                val mapKpa = if (decel) 24 else (32 + (load * 0.88f).roundToInt()).coerceIn(28, 138)
                val mafGps = (rawRpm / 1000f) * (mapKpa / 101f) * 8.4f
                val fuelLph = if (decel && targetSpeedKmh > 18f) 0.3f else (mafGps / 14.7f) * 3.6f / 0.74f
                val lPer100 = if (targetSpeedKmh >= 3f) ((fuelLph / targetSpeedKmh) * 100f).coerceIn(1.5f, 38f) else 0f
                val mpg = if (lPer100 > 0.1f) (235.215f / lPer100).coerceIn(4f, 99.9f) else 0f
                val coolant = (72f + minOf(21f, (tSec * 0.6f).toFloat())).roundToInt()
                val iat = 27 + (sin(tSec * 0.1) * 2.0).roundToInt()
                val stft = if (simFaultsInjected) 8.6f else (sin(tSec * 1.4) * 2.3).toFloat()
                val ltft = if (simFaultsInjected) 19.5f else 1.6f
                val timing = if (gearIdx == 0) 14.5f else (18f + (rawRpm / 320f)).coerceIn(10f, 36f)
                val volts = 14.18f + (cos(tSec * 1.7) * 0.06f).toFloat()

                val spdInt = targetSpeedKmh.roundToInt().coerceAtLeast(0)
                tripKm += (spdInt / 3600f) * dt
                peakR = max(peakR, rawRpm)
                peakS = max(peakS, spdInt)

                // Queue-drained manual AT/OBD commands in simulator mode
                while (true) {
                    val cmdPair = commandQueue.poll() ?: break
                    val simReply = simulateElmCommand(cmdPair.first, rawRpm, spdInt, coolant)
                    pushConsole("TX> ${cmdPair.first}  RX< $simReply")
                    cmdPair.second(simReply)
                }

                val simDtcs = if (simFaultsInjected) {
                    listOf(
                        ObdDtcCatalog.lookupDtc("P0171", ObdDtcCatalog.STATUS_STORED),
                        ObdDtcCatalog.lookupDtc("P0302", ObdDtcCatalog.STATUS_PENDING),
                        ObdDtcCatalog.lookupDtc("P0420", ObdDtcCatalog.STATUS_STORED),
                    )
                } else emptyList()

                val simMonitors = listOf(
                    "Misfire" to "READY",
                    "Fuel System" to "READY",
                    "Components" to "READY",
                    "Catalyst" to if (simFaultsInjected) "INCOMPLETE" else "READY",
                    "EVAP System" to "READY",
                    "O2 Sensor" to "READY",
                    "O2 Heater" to "READY",
                    "EGR / VVT" to "READY",
                )

                val nextSnap = ObdTelemetrySnapshot(
                    connectionState = STATE_SIMULATING,
                    transportKind = TRANSPORT_SIMULATOR,
                    adapterName = "Senvia Bench ECU Simulator",
                    adapterVersion = "ELM327 v2.2-SIM",
                    protocolName = "ISO 15765-4 (CAN 11/500)",
                    vin = "1SENVIAOS41OBD2SIM",
                    rpm = rawRpm,
                    speedKmh = spdInt,
                    coolantC = coolant,
                    intakeAirC = iat,
                    oilTempC = coolant + 6,
                    throttlePct = throttle,
                    engineLoadPct = load,
                    mapKpa = mapKpa,
                    baroKpa = 101,
                    mafGramsPerSec = mafGps,
                    shortFuelTrimPct = stft,
                    longFuelTrimPct = ltft,
                    timingAdvanceDeg = timing,
                    moduleVoltage = volts,
                    fuelLevelPct = (74.5f - tripKm * 0.12f).coerceAtLeast(12f),
                    runtimeSec = tSec.roundToInt(),
                    instantMpg = mpg,
                    instantLPer100Km = lPer100,
                    fuelRateLph = fuelLph,
                    estimatedGear = if (gearIdx == 0) "N" else "G$gearIdx",
                    tripDistanceKm = tripKm,
                    peakRpm = peakR,
                    peakSpeedKmh = peakS,
                    milIlluminated = simFaultsInjected,
                    storedDtcCount = if (simFaultsInjected) 2 else 0,
                    dtcs = simDtcs,
                    readinessMonitors = simMonitors,
                    loggingActive = csvWriter != null,
                    activeLogFileName = activeCsvFile?.name.orEmpty(),
                    loggedRows = loggedRowCount,
                    statusNote = if (simFaultsInjected) "SIMULATED CEL ACTIVE (P0171 Lean + P0302 Misfire + P0420)" else "Bench Drive Cycle Nominal • 10 Hz Stream",
                    updatedUptimeMs = SystemClock.uptimeMillis(),
                )
                pushHistorySample(rawRpm, spdInt)
                appendCsvRowIfLogging(nextSnap)
                updateSnapshot(nextSnap)

                try {
                    Thread.sleep(115L)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "senvia-obd-sim-worker").apply { isDaemon = true }
        workerThread = th
        th.start()
        @Suppress("UNUSED_VARIABLE")
        val unusedCtx = appCtx
    }

    fun pushTrackSimulatorTelemetry(
        rpm: Int,
        speedKmh: Int,
        throttlePct: Float,
        brakePct: Float,
        estimatedGear: String,
        lateralGs: Float,
        tripDistanceKm: Float,
        statusNote: String,
    ) {
        val curKind = snapshot.transportKind
        if (curKind == TRANSPORT_BT_CLASSIC || curKind == TRANSPORT_BLE_GATT || curKind == TRANSPORT_WIFI_TCP) {
            // Never override an active physical ELM327 vehicle connection
            return
        }
        if (workerRunning) {
            workerRunning = false
            workerThread?.interrupt()
            workerThread = null
        }
        connectionFoundActive = true
        val safeRpm = rpm.coerceIn(0, 8200)
        val safeSpd = speedKmh.coerceIn(0, 320)
        val load = (throttlePct * 0.78f + (safeRpm / 7500f) * 22f).coerceIn(8f, 100f)
        val mapKpa = (34 + (load * 0.92f).roundToInt()).coerceIn(30, 145)
        val maf = ((safeRpm / 600f) * (mapKpa / 38f)).coerceIn(2.1f, 145f)
        val fuelLph = (maf * 0.33f).coerceIn(0.8f, 44f)
        val l100 = if (safeSpd >= 4) ((fuelLph / safeSpd) * 100f).coerceIn(3.5f, 38f) else 0f
        val mpg = if (l100 > 0.2f) (235.215f / l100).coerceIn(4f, 85f) else 0f
        val nextSnap = snapshot.copy(
            connectionState = STATE_SIMULATING,
            transportKind = TRANSPORT_SIMULATOR,
            adapterName = "Senvia 3D π-Track Engine",
            protocolName = "SI-VEHICLE-DYN (20 Hz)",
            vin = "1SENVIA3DTRACK167",
            rpm = safeRpm,
            speedKmh = safeSpd,
            coolantC = 91,
            intakeAirC = 24,
            oilTempC = (97 + (safeRpm / 900)).coerceIn(90, 114),
            throttlePct = throttlePct.coerceIn(0f, 100f),
            engineLoadPct = load,
            mapKpa = mapKpa,
            baroKpa = 101,
            mafGramsPerSec = maf,
            timingAdvanceDeg = (12f + (safeRpm / 340f) - brakePct * 0.05f),
            moduleVoltage = 14.18f,
            fuelLevelPct = (78.0f - tripDistanceKm * 0.35f).coerceAtLeast(15f),
            instantMpg = mpg,
            instantLPer100Km = l100,
            fuelRateLph = fuelLph,
            estimatedGear = estimatedGear,
            tripDistanceKm = tripDistanceKm,
            peakRpm = max(snapshot.peakRpm, safeRpm),
            peakSpeedKmh = max(snapshot.peakSpeedKmh, safeSpd),
            statusNote = statusNote + String.format(Locale.US, " • Lat %.2fG", abs(lateralGs)),
            updatedUptimeMs = SystemClock.uptimeMillis(),
        )
        pushHistorySample(safeRpm, safeSpd)
        appendCsvRowIfLogging(nextSnap)
        updateSnapshot(nextSnap)
    }

    fun setSimulatorFaults(inject: Boolean) {
        simFaultsInjected = inject
        pushConsole(if (inject) "SIM: Injected Check Engine DTCs (P0171, P0302, P0420)" else "SIM: Cleared simulated DTCs (Mode 04)")
        if (!isTelemetryLive()) {
            val dtcs = if (inject) listOf(
                ObdDtcCatalog.lookupDtc("P0171", ObdDtcCatalog.STATUS_STORED),
                ObdDtcCatalog.lookupDtc("P0302", ObdDtcCatalog.STATUS_PENDING),
                ObdDtcCatalog.lookupDtc("P0420", ObdDtcCatalog.STATUS_STORED),
            ) else emptyList()
            updateSnapshot(
                snapshot.copy(
                    milIlluminated = inject,
                    storedDtcCount = if (inject) 2 else 0,
                    dtcs = dtcs,
                    statusNote = if (inject) "Sample DTCs loaded for diagnostic inspection" else "MIL & DTCs cleared",
                )
            )
        }
    }

    fun disconnect() {
        workerRunning = false
        connectionFoundActive = false
        activeConnectedBtAddress = ""
        workerThread?.interrupt()
        workerThread = null
        closeTransportsQuietly()
        commandQueue.clear()
        updateSnapshot(
            snapshot.copy(
                connectionState = STATE_OFFLINE,
                transportKind = TRANSPORT_DISCONNECTED,
                rpm = 0,
                speedKmh = 0,
                statusNote = "Disconnected",
                updatedUptimeMs = SystemClock.uptimeMillis(),
            )
        )
    }

    @SuppressLint("MissingPermission")
    private fun closeTransportsQuietly() {
        runCatching { activeInStream?.close() }
        runCatching { activeOutStream?.close() }
        runCatching { activeBtSocket?.close() }
        runCatching { activeTcpSocket?.close() }
        runCatching { activeBleGatt?.disconnect() }
        runCatching { activeBleGatt?.close() }
        activeInStream = null
        activeOutStream = null
        activeBtSocket = null
        activeTcpSocket = null
        activeBleGatt = null
        activeBleWriteChar = null
    }

    // -------------------------------------------------------------------------
    // Real ELM327 Hardware Handshake & Two-Tier SAE J1979 PID Polling Loop
    // -------------------------------------------------------------------------
    private fun runElm327PollingSession(appCtx: Context, isBle: Boolean) {
        updateSnapshot(snapshot.copy(connectionState = STATE_HANDSHAKE, statusNote = "Initializing ELM327 AT handshake…"))

        val elmVer = sendElmCommandSync("ATZ", isBle, timeoutMs = 2400L).lineSequence()
            .map { it.trim() }.firstOrNull { it.contains("ELM", ignoreCase = true) || it.contains("STN", ignoreCase = true) || it.contains("OBD", ignoreCase = true) }
            ?: "ELM327 Compatible"
        sendElmCommandSync("ATE0", isBle, 900L)
        sendElmCommandSync("ATL0", isBle, 900L)
        sendElmCommandSync("ATS0", isBle, 900L)
        sendElmCommandSync("ATH0", isBle, 900L)
        sendElmCommandSync("ATSP0", isBle, 1200L)

        // Probe supported PIDs 01-20 (forces ECU protocol lock)
        val pid00Resp = sendElmCommandSync("0100", isBle, 4200L)
        val proto = sendElmCommandSync("ATDP", isBle, 1000L).replace("AUTO,", "").trim().ifEmpty { "SAE J1979 AUTO" }
        val vinRaw = sendElmCommandSync("0902", isBle, 2500L)
        val vinParsed = ObdDtcCatalog.parseVinMode09(vinRaw) ?: "--"
        val milStatus = ObdDtcCatalog.parseMilAndMonitors(sendElmCommandSync("0101", isBle, 1600L))

        pushConsole("READY: $elmVer | Proto=$proto | VIN=$vinParsed | 0100=$pid00Resp")

        val initialDtcs = if ((milStatus?.storedDtcCount ?: 0) > 0 || milStatus?.milIlluminated == true) {
            scanAllDtcsInternal(isBle)
        } else emptyList()

        var curSnap = snapshot.copy(
            connectionState = STATE_LIVE,
            adapterVersion = elmVer,
            protocolName = proto,
            vin = vinParsed,
            milIlluminated = milStatus?.milIlluminated ?: false,
            storedDtcCount = milStatus?.storedDtcCount ?: 0,
            readinessMonitors = milStatus?.monitors ?: emptyList(),
            dtcs = initialDtcs,
            statusNote = "ECU Locked ($proto) • Streaming live SAE J1979 PIDs",
        )
        updateSnapshot(curSnap)

        var cycle = 0
        var lastTickMs = SystemClock.elapsedRealtime()

        while (workerRunning) {
            // 1. Drain any user-requested action commands (Scan DTCs, Clear CEL Mode 04, Manual AT Console)
            while (true) {
                val queued = commandQueue.poll() ?: break
                val rawCmd = queued.first.trim().uppercase(Locale.US)
                if (rawCmd == "__SCAN_ALL_DTCS__") {
                    val m0101 = ObdDtcCatalog.parseMilAndMonitors(sendElmCommandSync("0101", isBle, 1800L))
                    val scannedDtcs = scanAllDtcsInternal(isBle)
                    curSnap = curSnap.copy(
                        milIlluminated = m0101?.milIlluminated ?: scannedDtcs.any { it.statusKind == ObdDtcCatalog.STATUS_STORED },
                        storedDtcCount = m0101?.storedDtcCount ?: scannedDtcs.count { it.statusKind == ObdDtcCatalog.STATUS_STORED },
                        readinessMonitors = m0101?.monitors ?: curSnap.readinessMonitors,
                        dtcs = scannedDtcs,
                        statusNote = "Scanned Modes 03/07/0A: ${scannedDtcs.size} fault code(s)",
                    )
                    updateSnapshot(curSnap)
                    queued.second("DTC_SCAN_OK:${scannedDtcs.size}")
                } else if (rawCmd == "__CLEAR_DTCS_MODE04__") {
                    val clrResp = sendElmCommandSync("04", isBle, 2600L)
                    pushConsole("MODE 04 CLEAR -> $clrResp")
                    curSnap = curSnap.copy(
                        milIlluminated = false,
                        storedDtcCount = 0,
                        dtcs = emptyList(),
                        statusNote = "Sent Mode 04 Clear DTCs & Reset MIL ($clrResp)",
                    )
                    updateSnapshot(curSnap)
                    queued.second(clrResp)
                } else {
                    val resp = sendElmCommandSync(rawCmd, isBle, 2200L)
                    pushConsole("TX> $rawCmd  RX< $resp")
                    queued.second(resp)
                }
            }

            // 2. Fast-tier PIDs: RPM (010C), Speed (010D), Throttle (0111), Engine Load (0104), MAP (010B)
            parsePid01(sendElmCommandSync("010C", isBle, 900L), 0x0C)?.let { bytes ->
                if (bytes.size >= 2) {
                    val rpm = ((bytes[0] * 256) + bytes[1]) / 4
                    curSnap = curSnap.copy(rpm = rpm, peakRpm = max(curSnap.peakRpm, rpm))
                }
            }
            parsePid01(sendElmCommandSync("010D", isBle, 900L), 0x0D)?.let { bytes ->
                if (bytes.isNotEmpty()) {
                    val nowMs = SystemClock.elapsedRealtime()
                    val dtHr = ((nowMs - lastTickMs) / 3_600_000f).coerceIn(0f, 0.01f)
                    lastTickMs = nowMs
                    val kmh = bytes[0]
                    curSnap = curSnap.copy(
                        speedKmh = kmh,
                        peakSpeedKmh = max(curSnap.peakSpeedKmh, kmh),
                        tripDistanceKm = curSnap.tripDistanceKm + kmh * dtHr,
                    )
                }
            }
            parsePid01(sendElmCommandSync("0111", isBle, 800L), 0x11)?.let { b ->
                if (b.isNotEmpty()) curSnap = curSnap.copy(throttlePct = (b[0] * 100f) / 255f)
            }
            parsePid01(sendElmCommandSync("0104", isBle, 800L), 0x04)?.let { b ->
                if (b.isNotEmpty()) curSnap = curSnap.copy(engineLoadPct = (b[0] * 100f) / 255f)
            }
            parsePid01(sendElmCommandSync("010B", isBle, 800L), 0x0B)?.let { b ->
                if (b.isNotEmpty()) curSnap = curSnap.copy(mapKpa = b[0])
            }

            // 3. Slow-tier interleaved PIDs (1 slow PID per fast cycle so gauge framerate stays crisp!)
            when (cycle % 8) {
                0 -> parsePid01(sendElmCommandSync("0105", isBle, 900L), 0x05)?.firstOrNull()?.let { a ->
                    curSnap = curSnap.copy(coolantC = a - 40)
                }
                1 -> parsePid01(sendElmCommandSync("010F", isBle, 900L), 0x0F)?.firstOrNull()?.let { a ->
                    curSnap = curSnap.copy(intakeAirC = a - 40)
                }
                2 -> parsePid01(sendElmCommandSync("0110", isBle, 900L), 0x10)?.let { b ->
                    if (b.size >= 2) {
                        val maf = ((b[0] * 256) + b[1]) / 100f
                        val lph = (maf / 14.7f) * 3.6f / 0.74f
                        val l100 = if (curSnap.speedKmh >= 3) ((lph / curSnap.speedKmh) * 100f).coerceIn(0f, 50f) else 0f
                        val mpg = if (l100 > 0.1f) (235.215f / l100).coerceIn(0f, 99.9f) else 0f
                        curSnap = curSnap.copy(mafGramsPerSec = maf, fuelRateLph = lph, instantLPer100Km = l100, instantMpg = mpg)
                    }
                }
                3 -> parsePid01(sendElmCommandSync("0106", isBle, 900L), 0x06)?.firstOrNull()?.let { a ->
                    curSnap = curSnap.copy(shortFuelTrimPct = ((a - 128) * 100f) / 128f)
                }
                4 -> parsePid01(sendElmCommandSync("0107", isBle, 900L), 0x07)?.firstOrNull()?.let { a ->
                    curSnap = curSnap.copy(longFuelTrimPct = ((a - 128) * 100f) / 128f)
                }
                5 -> parsePid01(sendElmCommandSync("010E", isBle, 900L), 0x0E)?.firstOrNull()?.let { a ->
                    curSnap = curSnap.copy(timingAdvanceDeg = (a / 2f) - 64f)
                }
                6 -> {
                    val v42 = parsePid01(sendElmCommandSync("0142", isBle, 900L), 0x42)
                    if (v42 != null && v42.size >= 2) {
                        curSnap = curSnap.copy(moduleVoltage = ((v42[0] * 256) + v42[1]) / 1000f)
                    } else {
                        val atrv = sendElmCommandSync("ATRV", isBle, 800L).replace("V", "", ignoreCase = true).trim().toFloatOrNull()
                        if (atrv != null && atrv > 4f) curSnap = curSnap.copy(moduleVoltage = atrv)
                    }
                }
                7 -> {
                    parsePid01(sendElmCommandSync("012F", isBle, 850L), 0x2F)?.firstOrNull()?.let { a ->
                        curSnap = curSnap.copy(fuelLevelPct = (a * 100f) / 255f)
                    }
                    parsePid01(sendElmCommandSync("011F", isBle, 850L), 0x1F)?.let { b ->
                        if (b.size >= 2) curSnap = curSnap.copy(runtimeSec = (b[0] * 256) + b[1])
                    }
                }
            }

            cycle += 1
            curSnap = curSnap.copy(
                loggingActive = csvWriter != null,
                activeLogFileName = activeCsvFile?.name.orEmpty(),
                loggedRows = loggedRowCount,
                updatedUptimeMs = SystemClock.uptimeMillis(),
            )
            pushHistorySample(curSnap.rpm, curSnap.speedKmh)
            appendCsvRowIfLogging(curSnap)
            updateSnapshot(curSnap)
        }
        @Suppress("UNUSED_VARIABLE")
        val unused = appCtx
    }

    private fun scanAllDtcsInternal(isBle: Boolean): List<ObdDtcCatalog.DtcEntry> {
        val merged = LinkedHashMap<String, ObdDtcCatalog.DtcEntry>()
        val r03 = sendElmCommandSync("03", isBle, 2400L)
        for (d in ObdDtcCatalog.parseDtcResponse(r03, 0x43, ObdDtcCatalog.STATUS_STORED)) {
            merged[d.code] = d
        }
        val r07 = sendElmCommandSync("07", isBle, 2200L)
        for (d in ObdDtcCatalog.parseDtcResponse(r07, 0x47, ObdDtcCatalog.STATUS_PENDING)) {
            merged.putIfAbsent(d.code, d)
        }
        val r0A = sendElmCommandSync("0A", isBle, 2200L)
        for (d in ObdDtcCatalog.parseDtcResponse(r0A, 0x4A, ObdDtcCatalog.STATUS_PERMANENT)) {
            merged.putIfAbsent(d.code, d)
        }
        return merged.values.toList()
    }

    fun requestDtcScanAsync(onComplete: ((List<ObdDtcCatalog.DtcEntry>) -> Unit)? = null) {
        if (snapshot.transportKind == TRANSPORT_SIMULATOR) {
            onComplete?.invoke(snapshot.dtcs)
            return
        }
        if (!workerRunning) {
            onComplete?.invoke(snapshot.dtcs)
            return
        }
        commandQueue.offer("__SCAN_ALL_DTCS__" to {
            mainHandler.post { onComplete?.invoke(snapshot.dtcs) }
        })
    }

    fun requestClearDtcsMode04Async(onComplete: ((String) -> Unit)? = null) {
        if (snapshot.transportKind == TRANSPORT_SIMULATOR) {
            setSimulatorFaults(false)
            onComplete?.invoke("44 (SIMULATED MIL CLEARED)")
            return
        }
        if (!workerRunning) {
            onComplete?.invoke("Not connected to ECU")
            return
        }
        commandQueue.offer("__CLEAR_DTCS_MODE04__" to { resp ->
            mainHandler.post { onComplete?.invoke(resp) }
        })
    }

    fun sendManualCommandAsync(cmd: String, onResponse: (String) -> Unit) {
        val clean = cmd.trim()
        if (clean.isEmpty()) return
        if (!workerRunning) {
            onResponse("OBD offline — connect Bluetooth dongle or start Bench Simulator first")
            return
        }
        commandQueue.offer(clean to { resp ->
            mainHandler.post { onResponse(resp) }
        })
    }

    @SuppressLint("MissingPermission")
    private fun sendElmCommandSync(cmd: String, isBle: Boolean, timeoutMs: Long): String {
        synchronized(ioLock) {
            val payload = (cmd.trim() + "\r").toByteArray(StandardCharsets.US_ASCII)
            if (isBle) {
                blePromptQueue.clear()
                val gatt = activeBleGatt ?: return "NO GATT"
                val wChar = activeBleWriteChar ?: return "NO CHAR"
                @Suppress("DEPRECATION")
                wChar.value = payload
                @Suppress("DEPRECATION")
                val ok = gatt.writeCharacteristic(wChar)
                if (!ok) return "BLE WRITE ERR"
                return blePromptQueue.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: "TIMEOUT"
            } else {
                val out = activeOutStream ?: return "NO STREAM"
                val inp = activeInStream ?: return "NO STREAM"
                while (inp.available() > 0) {
                    inp.read()
                }
                out.write(payload)
                out.flush()

                val sb = StringBuilder()
                val deadline = SystemClock.elapsedRealtime() + timeoutMs
                while (SystemClock.elapsedRealtime() < deadline) {
                    if (inp.available() > 0) {
                        val b = inp.read()
                        if (b < 0) break
                        val ch = b.toChar()
                        if (ch == '>') break
                        sb.append(ch)
                    } else {
                        Thread.sleep(10L)
                    }
                }
                return sb.toString().trim()
            }
        }
    }

    /**
     * Parses a Mode 01 response (`41 <PID> A B C D`) into the data bytes following `<PID>`.
     */
    fun parsePid01(rawResponse: String, expectedPid: Int): List<Int>? {
        val bytes = ObdDtcCatalog.tokenizeHexBytes(rawResponse)
        var i = 0
        while (i + 2 < bytes.size) {
            if (bytes[i] == 0x41 && bytes[i + 1] == (expectedPid and 0xFF)) {
                return bytes.subList(i + 2, bytes.size)
            }
            i++
        }
        return null
    }

    private fun simulateElmCommand(cmdRaw: String, rpm: Int, speedKmh: Int, coolantC: Int): String {
        val u = cmdRaw.trim().uppercase(Locale.US)
        return when (u) {
            "ATZ" -> "ELM327 v2.2-SENVIA-SIM"
            "ATDP" -> "ISO 15765-4 (CAN 11/500)"
            "ATRV" -> "14.2V"
            "010C" -> {
                val v = rpm * 4
                String.format(Locale.US, "41 0C %02X %02X", (v ushr 8) and 0xFF, v and 0xFF)
            }
            "010D" -> String.format(Locale.US, "41 0D %02X", speedKmh and 0xFF)
            "0105" -> String.format(Locale.US, "41 05 %02X", (coolantC + 40) and 0xFF)
            "03" -> if (simFaultsInjected) "43 02 01 71 04 20" else "43 00"
            "07" -> if (simFaultsInjected) "47 01 03 02" else "47 00"
            "04" -> {
                simFaultsInjected = false
                "44"
            }
            "0902" -> "014\n0: 49 02 01 31 53 45\n1: 4E 56 49 41 4F 53 34\n2: 31 4F 42 44 32 53 49"
            else -> "OK"
        }
    }

    // -------------------------------------------------------------------------
    // Trip CSV & Diagnostic JSON Logging (`Senvia/Logs/OBD/`)
    // -------------------------------------------------------------------------
    fun resolveObdLogDirectory(context: Context): File {
        val ext = runCatching {
            val d = File(Environment.getExternalStorageDirectory(), "Senvia/Logs/OBD")
            if (d.exists() || d.mkdirs()) d else null
        }.getOrNull()
        if (ext != null && ext.canWrite()) return ext
        return File(context.filesDir, "logs/obd").apply { mkdirs() }
    }

    @Synchronized
    fun startCsvTripLog(context: Context): File? {
        stopCsvTripLog()
        return runCatching {
            val dir = resolveObdLogDirectory(context)
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val f = File(dir, "obd_trip_$stamp.csv")
            val w = BufferedWriter(OutputStreamWriter(FileOutputStream(f, false), StandardCharsets.UTF_8))
            w.write("iso_timestamp,uptime_ms,rpm,speed_kmh,speed_mph,coolant_c,intake_c,throttle_pct,engine_load_pct,map_kpa,maf_gps,stft_pct,ltft_pct,timing_adv_deg,voltage_v,fuel_level_pct,instant_mpg,trip_km,mil_on,dtc_count\n")
            w.flush()
            activeCsvFile = f
            csvWriter = w
            loggedRowCount = 0L
            pushConsole("CSV LOG STARTED -> ${f.absolutePath}")
            updateSnapshot(snapshot.copy(loggingActive = true, activeLogFileName = f.name, loggedRows = 0L))
            f
        }.getOrNull()
    }

    @Synchronized
    fun stopCsvTripLog(): File? {
        val f = activeCsvFile
        runCatching { csvWriter?.flush() }
        runCatching { csvWriter?.close() }
        csvWriter = null
        activeCsvFile = null
        if (f != null) {
            pushConsole("CSV LOG SAVED -> ${f.name} ($loggedRowCount rows)")
        }
        updateSnapshot(snapshot.copy(loggingActive = false))
        return f
    }

    @Synchronized
    private fun appendCsvRowIfLogging(s: ObdTelemetrySnapshot) {
        val w = csvWriter ?: return
        runCatching {
            val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US).format(Date())
            val mph = s.speedKmh * 0.621371f
            val row = String.format(
                Locale.US,
                "%s,%d,%d,%d,%.1f,%d,%d,%.1f,%.1f,%d,%.2f,%.1f,%.1f,%.1f,%.2f,%.1f,%.1f,%.3f,%d,%d\n",
                iso, s.updatedUptimeMs, s.rpm, s.speedKmh, mph, s.coolantC, s.intakeAirC,
                s.throttlePct, s.engineLoadPct, s.mapKpa, s.mafGramsPerSec,
                s.shortFuelTrimPct, s.longFuelTrimPct, s.timingAdvanceDeg,
                s.moduleVoltage, s.fuelLevelPct, s.instantMpg, s.tripDistanceKm,
                if (s.milIlluminated) 1 else 0, s.dtcs.size,
            )
            w.write(row)
            loggedRowCount += 1L
            if (loggedRowCount % 10L == 0L) w.flush()
        }
    }

    fun exportDiagnosticReportJson(context: Context): File? {
        return runCatching {
            val dir = resolveObdLogDirectory(context)
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val f = File(dir, "obd_dtc_report_$stamp.json")
            val s = snapshot
            val dtcArr = JSONArray()
            for (d in s.dtcs) {
                dtcArr.put(
                    JSONObject()
                        .put("code", d.code)
                        .put("status", d.statusKind)
                        .put("severity", d.severity)
                        .put("subsystem", d.subsystem)
                        .put("title", d.title)
                        .put("likelyCauses", d.likelyCauses)
                        .put("recommendedCheck", d.recommendedCheck)
                )
            }
            val monObj = JSONObject()
            for ((mk, mv) in s.readinessMonitors) monObj.put(mk, mv)

            val doc = JSONObject()
                .put("timestamp", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()))
                .put("adapter", s.adapterName)
                .put("adapterVersion", s.adapterVersion)
                .put("protocol", s.protocolName)
                .put("vin", s.vin)
                .put("milIlluminated", s.milIlluminated)
                .put("storedDtcCount", s.storedDtcCount)
                .put("freezeFrameSnapshot", JSONObject()
                    .put("rpm", s.rpm)
                    .put("speedKmh", s.speedKmh)
                    .put("coolantC", s.coolantC)
                    .put("intakeAirC", s.intakeAirC)
                    .put("engineLoadPct", s.engineLoadPct.toDouble())
                    .put("shortFuelTrimPct", s.shortFuelTrimPct.toDouble())
                    .put("longFuelTrimPct", s.longFuelTrimPct.toDouble())
                    .put("moduleVoltage", s.moduleVoltage.toDouble())
                )
                .put("readinessMonitors", monObj)
                .put("dtcs", dtcArr)
            f.writeText(doc.toString(2) + "\n", StandardCharsets.UTF_8)
            pushConsole("EXPORTED DTC REPORT -> ${f.absolutePath}")
            f
        }.getOrNull()
    }

    fun listRecordedLogFiles(context: Context): List<File> {
        val files = LinkedHashSet<File>()
        runCatching {
            val ext = File(Environment.getExternalStorageDirectory(), "Senvia/Logs/OBD")
            ext.listFiles()?.filter { it.isFile && (it.name.endsWith(".csv") || it.name.endsWith(".json")) }?.let { files.addAll(it) }
        }
        runCatching {
            val loc = File(context.filesDir, "logs/obd")
            loc.listFiles()?.filter { it.isFile && (it.name.endsWith(".csv") || it.name.endsWith(".json")) }?.let { files.addAll(it) }
        }
        return files.sortedByDescending { it.lastModified() }
    }

    /**
     * Cross-correlates OBD-II ECU RPM against an acoustic fundamental frequency (Hz) from Engine Ear:
     * For a 4-stroke N-cylinder engine, firing frequency f_fire = (RPM / 60) * (cylinders / 2).
     */
    fun computeAcousticRpmCorrelation(acousticHz: Float, cylinderCount: Int = 4): String {
        val ecuRpm = snapshot.rpm
        if (ecuRpm <= 0 || acousticHz <= 5f) return "Connect OBD-II + enable Engine Ear mic for live ECU vs Acoustic RPM slip check"
        val cyl = cylinderCount.coerceIn(2, 12)
        val acousticEquivRpm = ((acousticHz * 120f) / cyl).roundToInt()
        val delta = abs(acousticEquivRpm - ecuRpm)
        val pct = (delta * 100f) / ecuRpm.coerceAtLeast(1)
        return if (pct <= 6.5f) {
            "LOCKED: ECU $ecuRpm RPM vs Acoustic $acousticEquivRpm RPM (${String.format(Locale.US, "%.1f%%", pct)} delta)"
        } else {
            "HARMONIC / SLIP DELTA: ECU $ecuRpm RPM vs Acoustic ${String.format(Locale.US, "%.1f Hz", acousticHz)} ($acousticEquivRpm eq-RPM)"
        }
    }

    private fun updateSnapshot(next: ObdTelemetrySnapshot) {
        snapshot = next
        notifyListeners()
    }

    private fun notifyListeners() {
        val cur = snapshot
        mainHandler.post {
            for (l in listeners) {
                runCatching { l(cur) }
            }
        }
    }
}
