package com.senvia.workspace.obd

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.audio.EngineEarActiveBus
import com.senvia.workspace.audio.SenviaAudioActivity
import com.senvia.workspace.audio.SenviaAudioPlayer
import com.senvia.workspace.audio.SenviaVideoPlayerUi
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.ui.SenviaNavigation
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Live GNSS/GPS + Simulated Scenic Route Navigator for the SenviaOS Cockpit Display & Integrated Map.
 */
object SenviaCockpitNavigator : LocationListener {

    data class BreadcrumbPoint(
        val lat: Double,
        val lon: Double,
        val speedKmh: Float,
        val timestampMs: Long,
    )

    data class MapWaypoint(
        val name: String,
        val lat: Double,
        val lon: Double,
        val category: String,
    )

    // Default anchor: Bellingham Bay / Fairhaven / Chuckanut Drive (48.7519 N, -122.4787 W)
    const val DEFAULT_LAT = 48.7519
    const val DEFAULT_LON = -122.4787
    private const val MAX_BREADCRUMBS = 600

    val builtInLandmarks: List<MapWaypoint> = listOf(
        MapWaypoint("Bellingham Core", 48.7519, -122.4787, "CITY"),
        MapWaypoint("Bellingham Bay Marina", 48.7235, -122.5028, "HARBOR"),
        MapWaypoint("Historic Fairhaven", 48.7196, -122.5034, "DISTRICT"),
        MapWaypoint("Lake Whatcom Overlook", 48.7575, -122.4110, "LAKE"),
        MapWaypoint("Larrabee / Chuckanut WA-11", 48.6538, -122.4912, "SCENIC"),
        MapWaypoint("Oyster Dome Trailhead", 48.6184, -122.4395, "VISTA"),
        MapWaypoint("Sehome Arboretum", 48.7358, -122.4820, "GROVE"),
        MapWaypoint("Whatcom Falls", 48.7524, -122.4357, "PARK"),
    )

    // Scenic loop polyline along Bellingham -> Fairhaven -> Chuckanut Drive -> Lake Whatcom
    val regionalHighwayVectors: List<List<Pair<Double, Double>>> = listOf(
        listOf(
            48.8150 to -122.5190,
            48.7840 to -122.4930,
            48.7540 to -122.4675,
            48.7320 to -122.4745,
            48.7090 to -122.4820,
            48.6680 to -122.4190,
            48.6100 to -122.3680,
        ),
        listOf(
            48.7519 to -122.4787,
            48.7370 to -122.4950,
            48.7196 to -122.5034,
            48.6960 to -122.5015,
            48.6720 to -122.4985,
            48.6538 to -122.4912,
            48.6285 to -122.4640,
            48.6040 to -122.4290,
        ),
        listOf(
            48.7780 to -122.5480,
            48.7620 to -122.5120,
            48.7495 to -122.4915,
            48.7295 to -122.5085,
            48.7120 to -122.5110,
            48.6850 to -122.5065,
            48.6510 to -122.4970,
        ),
        listOf(
            48.7675 to -122.4235,
            48.7580 to -122.4110,
            48.7425 to -122.3980,
            48.7260 to -122.3730,
            48.7480 to -122.3660,
            48.7685 to -122.4040,
            48.7675 to -122.4235,
        ),
    )

    val userWaypoints = CopyOnWriteArrayList<MapWaypoint>()
    private val breadcrumbs = ArrayList<BreadcrumbPoint>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile var currentLat: Double = DEFAULT_LAT
        private set
    @Volatile var currentLon: Double = DEFAULT_LON
        private set
    @Volatile var gpsSpeedKmh: Float = 0f
        private set
    @Volatile var gpsBearingDeg: Float = 0f
        private set
    @Volatile var gpsAltitudeM: Float = 24f
        private set
    @Volatile var gpsAccuracyM: Float = 0f
        private set
    @Volatile var hasLiveGpsFix: Boolean = false
        private set
    @Volatile private var lastGpsFixElapsedMs: Long = 0L
    @Volatile private var trackingRegistered: Boolean = false
    @Volatile private var simRouteArcKm: Double = 0.0
    @Volatile private var lastSimStepMs: Long = 0L

    fun addListener(l: () -> Unit) {
        listeners.addIfAbsent(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    fun hasLocationPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun startLocationTracking(context: Context) {
        if (trackingRegistered || !hasLocationPermission(context)) return
        val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        runCatching {
            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            var bestLast: Location? = null
            for (p in providers) {
                if (lm.isProviderEnabled(p)) {
                    lm.requestLocationUpdates(p, 750L, 1.5f, this, Looper.getMainLooper())
                    trackingRegistered = true
                    val last = lm.getLastKnownLocation(p)
                    if (last != null && (bestLast == null || last.time > bestLast.time)) {
                        bestLast = last
                    }
                }
            }
            if (bestLast != null) {
                ingestLocation(bestLast)
            }
        }
    }

    fun stopLocationTracking(context: Context) {
        if (!trackingRegistered) return
        val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        runCatching { lm?.removeUpdates(this) }
        trackingRegistered = false
    }

    override fun onLocationChanged(location: Location) {
        ingestLocation(location)
    }

    @Deprecated("Deprecated in Android API")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit

    private fun ingestLocation(loc: Location) {
        currentLat = loc.latitude
        currentLon = loc.longitude
        gpsSpeedKmh = if (loc.hasSpeed()) (loc.speed * 3.6f).coerceAtLeast(0f) else 0f
        if (loc.hasBearing() && gpsSpeedKmh > 1.5f) {
            gpsBearingDeg = (loc.bearing + 360f) % 360f
        }
        if (loc.hasAltitude()) {
            gpsAltitudeM = loc.altitude.toFloat()
        }
        gpsAccuracyM = if (loc.hasAccuracy()) loc.accuracy else 12f
        hasLiveGpsFix = true
        lastGpsFixElapsedMs = SystemClock.elapsedRealtime()
        appendBreadcrumb(currentLat, currentLon, effectiveVehicleSpeedKmh())
        notifyListeners()
    }

    fun stepSimulatedDriveIfActive(obdSnap: SenviaObdEngine.ObdTelemetrySnapshot) {
        val now = SystemClock.elapsedRealtime()
        val realGpsFresh = hasLiveGpsFix && (now - lastGpsFixElapsedMs) < 5_000L && gpsSpeedKmh > 1.0f
        if (realGpsFresh || obdSnap.connectionState != SenviaObdEngine.STATE_SIMULATING) {
            lastSimStepMs = now
            return
        }
        val dtSec = if (lastSimStepMs == 0L) 0.10 else ((now - lastSimStepMs).coerceIn(16L, 500L) / 1000.0)
        lastSimStepMs = now

        val spdKmh = obdSnap.speedKmh.toDouble().coerceAtLeast(0.0)
        simRouteArcKm += (spdKmh / 3600.0) * dtSec

        val route = regionalHighwayVectors[1]
        val loopPts = route + route.drop(1).dropLast(1).reversed()
        if (loopPts.size < 2) return

        var totalKm = 0.0
        val segKm = DoubleArray(loopPts.size - 1)
        for (i in 0 until loopPts.size - 1) {
            val dKm = haversineKm(loopPts[i].first, loopPts[i].second, loopPts[i + 1].first, loopPts[i + 1].second)
            segKm[i] = dKm.coerceAtLeast(0.01)
            totalKm += segKm[i]
        }
        var rem = simRouteArcKm % totalKm.coerceAtLeast(0.1)
        var segIdx = 0
        while (segIdx < segKm.lastIndex && rem > segKm[segIdx]) {
            rem -= segKm[segIdx]
            segIdx++
        }
        val frac = (rem / segKm[segIdx]).coerceIn(0.0, 1.0)
        val a = loopPts[segIdx]
        val b = loopPts[segIdx + 1]
        currentLat = a.first + (b.first - a.first) * frac
        currentLon = a.second + (b.second - a.second) * frac

        val dLon = Math.toRadians(b.second - a.second) * cos(Math.toRadians((a.first + b.first) * 0.5))
        val dLat = Math.toRadians(b.first - a.first)
        gpsBearingDeg = ((Math.toDegrees(atan2(dLon, dLat)).toFloat() + 360f) % 360f)
        appendBreadcrumb(currentLat, currentLon, obdSnap.speedKmh.toFloat())
        notifyListeners()
    }

    fun effectiveVehicleSpeedKmh(): Float {
        val snap = SenviaObdEngine.snapshot
        return if (SenviaObdEngine.isTelemetryLive()) {
            snap.speedKmh.toFloat()
        } else if (hasLiveGpsFix && (SystemClock.elapsedRealtime() - lastGpsFixElapsedMs) < 8_000L) {
            gpsSpeedKmh
        } else {
            0f
        }
    }

    fun effectiveSpeedSourceLabel(): String {
        val snap = SenviaObdEngine.snapshot
        return when {
            snap.connectionState == SenviaObdEngine.STATE_LIVE -> "ECU OBD"
            snap.connectionState == SenviaObdEngine.STATE_SIMULATING -> "BENCH SIM"
            hasLiveGpsFix -> "GNSS GPS"
            else -> "STANDBY"
        }
    }

    fun addUserWaypointHere(label: String): MapWaypoint {
        val wp = MapWaypoint(label, currentLat, currentLon, "PIN")
        userWaypoints.add(wp)
        notifyListeners()
        return wp
    }

    fun clearBreadcrumbs() {
        synchronized(breadcrumbs) { breadcrumbs.clear() }
        notifyListeners()
    }

    fun copyBreadcrumbs(): List<BreadcrumbPoint> =
        synchronized(breadcrumbs) { ArrayList(breadcrumbs) }

    fun totalBreadcrumbDistanceKm(): Double {
        val pts = copyBreadcrumbs()
        if (pts.size < 2) return 0.0
        var total = 0.0
        for (i in 0 until pts.size - 1) {
            total += haversineKm(pts[i].lat, pts[i].lon, pts[i + 1].lat, pts[i + 1].lon)
        }
        return total
    }

    private fun escapeXmlText(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    fun exportBreadcrumbsAndWaypointsGpx(context: Context): File {
        val pts = copyBreadcrumbs()
        val wpts = userWaypoints.toList()
        val gpx = buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine("""<gpx version="1.1" creator="SenviaOS Cockpit Navigator" xmlns="http://www.topografix.com/GPX/1/1">""")
            for (wp in wpts) {
                appendLine(
                    String.format(
                        Locale.US,
                        """  <wpt lat="%.6f" lon="%.6f"><name>%s</name><type>%s</type></wpt>""",
                        wp.lat,
                        wp.lon,
                        escapeXmlText(wp.name),
                        escapeXmlText(wp.category),
                    )
                )
            }
            appendLine("""  <trk>""")
            appendLine("""    <name>SenviaOS Cockpit Route</name>""")
            appendLine("""    <trkseg>""")
            if (pts.isEmpty()) {
                appendLine(
                    String.format(
                        Locale.US,
                        """      <trkpt lat="%.6f" lon="%.6f"><ele>%.1f</ele></trkpt>""",
                        currentLat,
                        currentLon,
                        gpsAltitudeM,
                    )
                )
            } else {
                for (pt in pts) {
                    appendLine(
                        String.format(
                            Locale.US,
                            """      <trkpt lat="%.6f" lon="%.6f"><ele>%.1f</ele></trkpt>""",
                            pt.lat,
                            pt.lon,
                            gpsAltitudeM,
                        )
                    )
                }
            }
            appendLine("""    </trkseg>""")
            appendLine("""  </trk>""")
            appendLine("""</gpx>""")
        }
        val appCtx = context.applicationContext
        val primary = File(appCtx.filesDir, "telemetry/cockpit_route_latest.gpx")
        runCatching {
            primary.parentFile?.mkdirs()
            primary.writeText(gpx, Charsets.UTF_8)
        }
        val hasShared = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R ||
            android.os.Environment.isExternalStorageManager()
        if (hasShared) {
            val sharedDir = File(android.os.Environment.getExternalStorageDirectory(), "Senvia/Telemetry")
            if (sharedDir.isDirectory || runCatching { sharedDir.mkdirs() }.getOrDefault(false)) {
                val mirror = File(sharedDir, "cockpit_route_latest.gpx")
                if (runCatching { mirror.writeText(gpx, Charsets.UTF_8); true }.getOrDefault(false)) {
                    return mirror
                }
            }
        }
        return primary
    }

    private fun appendBreadcrumb(lat: Double, lon: Double, speedKmh: Float) {
        synchronized(breadcrumbs) {
            val last = breadcrumbs.lastOrNull()
            if (last != null) {
                val distM = haversineKm(last.lat, last.lon, lat, lon) * 1000.0
                if (distM < 3.5) return
            }
            if (breadcrumbs.size >= MAX_BREADCRUMBS) {
                breadcrumbs.removeAt(0)
            }
            breadcrumbs.add(BreadcrumbPoint(lat, lon, speedKmh, SystemClock.elapsedRealtime()))
        }
    }

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val rEarthKm = 6371.0088
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val s1 = sin(dLat * 0.5)
        val s2 = sin(dLon * 0.5)
        val a = s1 * s1 + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * s2 * s2
        return 2.0 * rEarthKm * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
    }

    private fun notifyListeners() {
        mainHandler.post {
            for (l in listeners) runCatching { l() }
        }
    }
}

/**
 * Web-Mercator (EPSG:3857) Mathematical Projection & Slippy Tile Coordinate Utilities.
 */
object CockpitMercatorMath {
    const val TILE_PX = 256.0

    fun lonToTileX(lonDeg: Double, zoom: Int): Double {
        val n = 1 shl zoom
        return ((lonDeg + 180.0) / 360.0) * n
    }

    fun latToTileY(latDeg: Double, zoom: Int): Double {
        val clamped = latDeg.coerceIn(-85.05112878, 85.05112878)
        val latRad = Math.toRadians(clamped)
        val n = 1 shl zoom
        return (1.0 - asinh(tan(latRad)) / PI) * 0.5 * n
    }

    fun tileXToLon(tileX: Double, zoom: Int): Double {
        val n = 1 shl zoom
        return (tileX / n) * 360.0 - 180.0
    }

    fun tileYToLat(tileY: Double, zoom: Int): Double {
        val n = 1 shl zoom
        val mercN = PI * (1.0 - 2.0 * tileY / n)
        return Math.toDegrees(atan(sinh(mercN)))
    }

    fun metersPerPixel(latDeg: Double, zoom: Int): Double {
        val earthCircumM = 40_075_016.686
        return (earthCircumM * cos(Math.toRadians(latDeg.coerceIn(-85.0, 85.0)))) / (TILE_PX * (1 shl zoom))
    }
}

/**
 * Cockpit Media Player Controller & 4 Full-Width Rounded-Square Neon-Cyan Buttons (`[ ⏮ ]`, `[ ▶/❚❚ ]`, `[ ⏭ ]`, `[ + ]`)
 * wired directly to `SenviaAudioPlayer`.
 */
object CockpitMediaDeckController {

    private const val SYNTH_FALLBACK_FILENAME = "Senvia_Cockpit_NightDrive.wav"

    fun ensureQueueReady(context: Context): Int {
        val existing = SenviaAudioPlayer.queueSnapshot()
        if (existing.isNotEmpty()) return existing.size

        val folders = SenviaAudioPlayer.discoverAudioFolders(context)
        val musicAndDownloads = folders.firstOrNull { it.first == "Music + Downloads" }?.second
        if (musicAndDownloads != null && SenviaAudioPlayer.hasSharedAudioReadAccess(context)) {
            val loaded = SenviaAudioPlayer.loadFolderQueue(musicAndDownloads, context)
            if (loaded > 0) return loaded
        }
        val senviaAudio = folders.firstOrNull { it.first == "Senvia Audio" }?.second
            ?: File(AndroidWorkspaceStorage(context).sharedRoot(), "Media/Audio").apply { mkdirs() }
        val loadedSenvia = SenviaAudioPlayer.loadFolderQueue(senviaAudio, context)
        if (loadedSenvia > 0) return loadedSenvia

        val fallbackWav = File(senviaAudio, SYNTH_FALLBACK_FILENAME)
        if (!fallbackWav.isFile || fallbackWav.length() < 1024L) {
            runCatching { writeAmbientCockpitSynthWav(fallbackWav, durationSec = 12, sampleRate = 22050) }
        }
        if (fallbackWav.isFile) {
            SenviaAudioPlayer.enqueueSingleFile(fallbackWav, playImmediately = false)
        }
        return SenviaAudioPlayer.queueSnapshot().size
    }

    fun writeAmbientCockpitSynthWav(target: File, durationSec: Int = 8, sampleRate: Int = 22050) {
        target.parentFile?.mkdirs()
        val channels = 2
        val totalFrames = durationSec * sampleRate
        val pcmBytes = totalFrames * channels * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + pcmBytes)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1)
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(sampleRate * channels * 2)
        header.putShort((channels * 2).toShort())
        header.putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(pcmBytes)

        val chords = arrayOf(
            doubleArrayOf(146.83, 220.00, 261.63, 329.63),
            doubleArrayOf(116.54, 174.61, 220.00, 293.66),
            doubleArrayOf(98.00, 146.83, 174.61, 220.00),
            doubleArrayOf(110.00, 164.81, 220.00, 246.94),
        )
        FileOutputStream(target).use { fos ->
            fos.write(header.array())
            val chunkFrames = 1024
            val buf = ByteBuffer.allocate(chunkFrames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
            var frame = 0
            while (frame < totalFrames) {
                buf.clear()
                val batch = min(chunkFrames, totalFrames - frame)
                for (i in 0 until batch) {
                    val fIdx = frame + i
                    val t = fIdx.toDouble() / sampleRate.toDouble()
                    val chordIdx = ((t / (durationSec / 4.0)).toInt()).coerceIn(0, 3)
                    val notes = chords[chordIdx]
                    val env = min(1.0, min(t / 0.35, (durationSec - t) / 0.35)).coerceAtLeast(0.08)
                    val lfo = 0.78 + 0.22 * sin(2.0 * PI * 0.25 * t)
                    var sigL = 0.0
                    var sigR = 0.0
                    for (nIdx in notes.indices) {
                        val freq = notes[nIdx]
                        val detune = if ((nIdx and 1) == 0) 1.0015 else 0.9985
                        sigL += sin(2.0 * PI * freq * t) * 0.20
                        sigR += sin(2.0 * PI * freq * detune * t + 0.35) * 0.20
                    }
                    val bass = sin(2.0 * PI * (notes[0] * 0.5) * t) * 0.16 * (0.65 + 0.35 * sin(2.0 * PI * 1.0 * t))
                    val sL = ((sigL + bass) * env * lfo * 14000.0).roundToInt().coerceIn(-32000, 32000).toShort()
                    val sR = ((sigR + bass) * env * lfo * 14000.0).roundToInt().coerceIn(-32000, 32000).toShort()
                    buf.putShort(sL)
                    buf.putShort(sR)
                }
                fos.write(buf.array(), 0, batch * channels * 2)
                frame += batch
            }
        }
    }

    fun showMediaQueueAndSourceDialog(activity: Activity, onQueueUpdated: () -> Unit) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val d = activity.resources.displayMetrics.density
        val tf = SenviaPreferences.activeTypeface(activity)
        val folders = SenviaAudioPlayer.discoverAudioFolders(activity)

        SenviaSafeUi.showDialogSafely(activity) { dlg ->
            val scroll = ScrollView(activity)
            val col = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((16 * d).roundToInt(), (12 * d).roundToInt(), (16 * d).roundToInt(), (12 * d).roundToInt())
                setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            }

            val st = SenviaAudioPlayer.state
            col.addView(TextView(activity).apply {
                typeface = tf
                textSize = 11.2f
                setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                text = "ACTIVE QUEUE (${st.queueSize} tracks) • ${st.repeatMode.label}${if (st.shuffled) " • SHUFFLE" else ""}"
                setPadding(0, 0, 0, (8 * d).roundToInt())
            })

            val modeRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, (10 * d).roundToInt())
            }
            fun miniBtn(lbl: String, colStroke: Int, action: () -> Unit): Button = Button(activity).apply {
                text = lbl; typeface = tf; textSize = 10f; isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (7 * d).roundToInt())
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, colStroke, 10f * d, 1)
                setTextColor(SenviaUiChrome.TEXT_ICE)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    rightMargin = (5 * d).roundToInt()
                }
                setOnClickListener { action() }
            }
            modeRow.addView(miniBtn(if (SenviaAudioPlayer.shuffled) "Shuffle: ON" else "Shuffle: OFF", SenviaUiChrome.PRIMARY_CYAN) {
                SenviaAudioPlayer.toggleShuffle()
                onQueueUpdated()
                Toast.makeText(activity, "Shuffle ${if (SenviaAudioPlayer.shuffled) "ON" else "OFF"}", Toast.LENGTH_SHORT).show()
            })
            modeRow.addView(miniBtn("Loop: ${SenviaAudioPlayer.repeatMode.name}", SenviaUiChrome.ACCENT_GOLD) {
                SenviaAudioPlayer.repeatMode = SenviaAudioPlayer.repeatMode.next()
                onQueueUpdated()
                Toast.makeText(activity, SenviaAudioPlayer.repeatMode.label, Toast.LENGTH_SHORT).show()
            })
            modeRow.addView(miniBtn("🎬 Video", SenviaUiChrome.PRIMARY_CYAN) {
                SenviaVideoPlayerUi.showCognitiveCoreVideoPopupDialog(activity)
            })
            modeRow.addView(miniBtn("⛶ Fullscreen", SenviaUiChrome.ACCENT_GOLD) {
                SenviaVideoPlayerUi.showFullscreenVideoDialog(activity)
            })
            modeRow.addView(miniBtn("Ear Studio", SenviaUiChrome.BORDER_TEAL) {
                SenviaObdDashboardOverlay.closeOverlayIfOpen(activity)
                SenviaNavigation.switchToTab(activity, SenviaAudioActivity::class.java) {
                    it.putExtra("senvia.ear_focus", EngineEarActiveBus.MOD_PLAYER)
                }
            })
            col.addView(modeRow)

            col.addView(TextView(activity).apply {
                typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "LOAD FOLDER INTO COCKPIT PLAYER:"
                setPadding(0, 0, 0, (6 * d).roundToInt())
            })
            for ((fName, fDir) in folders) {
                col.addView(Button(activity).apply {
                    text = "📁 $fName"
                    typeface = tf; textSize = 10.8f; isAllCaps = false
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    minHeight = 0; minimumHeight = 0
                    setPadding((12 * d).roundToInt(), (8 * d).roundToInt(), (12 * d).roundToInt(), (8 * d).roundToInt())
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = (5 * d).roundToInt()
                    }
                    setOnClickListener {
                        if (SenviaAudioPlayer.isSharedPublicAudioFolder(fDir) &&
                            !SenviaAudioPlayer.requestSharedAudioReadAccessIfNeeded(activity, 7421)
                        ) {
                            Toast.makeText(activity, "Grant Audio permission then tap $fName again", Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        val cnt = SenviaAudioPlayer.loadFolderQueue(fDir, activity)
                        if (cnt > 0) {
                            SenviaAudioPlayer.playTrackAt(0)
                            Toast.makeText(activity, "Playing $cnt track(s) from $fName", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(activity, "No audio tracks found in $fName", Toast.LENGTH_SHORT).show()
                        }
                        onQueueUpdated()
                    }
                })
            }

            val tracks = SenviaAudioPlayer.queueSnapshot()
            if (tracks.isNotEmpty()) {
                col.addView(TextView(activity).apply {
                    typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                    text = "TAP TRACK TO PLAY:"
                    setPadding(0, (8 * d).roundToInt(), 0, (6 * d).roundToInt())
                })
                tracks.take(30).forEachIndexed { idx, file ->
                    val isCur = idx == SenviaAudioPlayer.currentIndex
                    col.addView(Button(activity).apply {
                        text = "${if (isCur) "▶ " else "${idx + 1}. "}${file.name}"
                        typeface = tf; textSize = 10.4f; isAllCaps = false
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        minHeight = 0; minimumHeight = 0
                        setPadding((11 * d).roundToInt(), (7 * d).roundToInt(), (11 * d).roundToInt(), (7 * d).roundToInt())
                        background = SenviaUiChrome.roundedPanel(
                            if (isCur) 0xFF143C44.toInt() else SenviaUiChrome.BG_DEEP,
                            if (isCur) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL,
                            9f * d,
                            if (isCur) 2 else 1,
                        )
                        setTextColor(if (isCur) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = (4 * d).roundToInt()
                        }
                        setOnClickListener {
                            SenviaAudioPlayer.playTrackAt(idx)
                            onQueueUpdated()
                        }
                    })
                }
            }

            scroll.addView(col)
            dlg.setTitle("Cockpit Media Player // Queue & Sources")
                .setView(scroll)
                .setNegativeButton("Done", null)
        }
    }
}

/**
 * Large Full-Deck Rounded-Square Bioluminescent Neon-Cyan Media Button (`[ ⏮ ]`, `[ ▶/❚❚ ]`, `[ ⏭ ]`, `[ + ]`)
 * filling the entire width and space below the Cockpit Dash!
 */
class CockpitSquareMediaButtonView(
    context: Context,
    val buttonKind: Int,
    val fillSlotWidth: Boolean = true,
    private val onTap: () -> Unit,
) : View(context) {

    companion object {
        const val KIND_PREV = 0
        const val KIND_PLAY_PAUSE = 1
        const val KIND_NEXT = 2
        const val KIND_PLUS_QUEUE = 3
    }

    var activeHighlight: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private var pressedState: Boolean = false
    private val boxRect = RectF()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconPath = Path()

    init {
        isClickable = true
        isFocusable = true
        setOnClickListener { onTap() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        val defPx = (78f * d).roundToInt()
        val w = View.resolveSize(defPx, widthMeasureSpec)
        val h = View.resolveSize(defPx, heightMeasureSpec)
        if (fillSlotWidth && View.MeasureSpec.getMode(widthMeasureSpec) == View.MeasureSpec.EXACTLY) {
            val effH = if (View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.EXACTLY) h else min(w, (92f * d).roundToInt()).coerceAtLeast((66f * d).roundToInt())
            this.setMeasuredDimension(w, effH)
            return
        }
        val side = min(w, h).coerceAtLeast((58f * d).roundToInt())
        this.setMeasuredDimension(side, side)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressedState = true
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pressedState = false
                invalidate()
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 8f || h <= 8f) return
        val d = resources.displayMetrics.density
        val pad = 3.0f * d
        if (fillSlotWidth) {
            boxRect.set(pad, pad, w - pad, h - pad)
        } else {
            val side = min(w, h)
            boxRect.set((w - side) * 0.5f + pad, (h - side) * 0.5f + pad, (w + side) * 0.5f - pad, (h + side) * 0.5f - pad)
        }
        val corner = 11.0f * d

        val neonCyan = if (activeHighlight) 0xFF00F6FF.toInt() else 0xFF1CE2F2.toInt()
        fillPaint.color = when {
            pressedState -> 0xFF154752.toInt()
            activeHighlight -> 0xFF0B313A.toInt()
            else -> 0xFF041116.toInt()
        }
        canvas.drawRoundRect(boxRect, corner, corner, fillPaint)

        // Outer bioluminescent bloom halo
        strokePaint.strokeWidth = (if (activeHighlight || pressedState) 4.8f else 3.2f) * d
        strokePaint.color = if (activeHighlight) 0x5200F6FF else 0x2A1CE2F2
        canvas.drawRoundRect(boxRect, corner, corner, strokePaint)

        // Crisp neon-cyan hardware key frame
        strokePaint.strokeWidth = (if (activeHighlight) 2.1f else 1.55f) * d
        strokePaint.color = neonCyan
        canvas.drawRoundRect(boxRect, corner, corner, strokePaint)

        val cx = boxRect.centerX()
        val cy = boxRect.centerY()
        val minSpan = min(boxRect.width(), boxRect.height())
        val innerR = minSpan * 0.34f

        // Etched circular instrument ring inside transport keys 0..2
        if (buttonKind != KIND_PLUS_QUEUE) {
            strokePaint.strokeWidth = 1.15f * d
            strokePaint.color = if (activeHighlight) 0x8800F6FF.toInt() else 0x4C1CE2F2
            canvas.drawCircle(cx, cy, innerR, strokePaint)
        }

        strokePaint.strokeWidth = 2.4f * d
        strokePaint.color = if (activeHighlight) 0xFFECFEFF.toInt() else neonCyan
        fillPaint.color = if (activeHighlight) 0xFF00F6FF.toInt() else neonCyan

        val s = innerR * 0.56f
        when (buttonKind) {
            KIND_PREV -> {
                canvas.drawLine(cx - s * 0.86f, cy - s * 0.80f, cx - s * 0.86f, cy + s * 0.80f, strokePaint)
                iconPath.reset()
                iconPath.moveTo(cx - s * 0.54f, cy)
                iconPath.lineTo(cx + s * 0.80f, cy - s * 0.82f)
                iconPath.lineTo(cx + s * 0.80f, cy + s * 0.82f)
                iconPath.close()
                canvas.drawPath(iconPath, fillPaint)
            }
            KIND_PLAY_PAUSE -> {
                if (activeHighlight) {
                    val bw = s * 0.44f
                    canvas.drawRoundRect(cx - s * 0.80f, cy - s * 0.84f, cx - s * 0.80f + bw, cy + s * 0.84f, 1.8f * d, 1.8f * d, fillPaint)
                    canvas.drawRoundRect(cx + s * 0.80f - bw, cy - s * 0.84f, cx + s * 0.80f, cy + s * 0.84f, 1.8f * d, 1.8f * d, fillPaint)
                } else {
                    iconPath.reset()
                    iconPath.moveTo(cx - s * 0.56f, cy - s * 0.88f)
                    iconPath.lineTo(cx + s * 0.94f, cy)
                    iconPath.lineTo(cx - s * 0.56f, cy + s * 0.88f)
                    iconPath.close()
                    canvas.drawPath(iconPath, fillPaint)
                }
            }
            KIND_NEXT -> {
                iconPath.reset()
                iconPath.moveTo(cx + s * 0.54f, cy)
                iconPath.lineTo(cx - s * 0.80f, cy - s * 0.82f)
                iconPath.lineTo(cx - s * 0.80f, cy + s * 0.82f)
                iconPath.close()
                canvas.drawPath(iconPath, fillPaint)
                canvas.drawLine(cx + s * 0.86f, cy - s * 0.80f, cx + s * 0.86f, cy + s * 0.80f, strokePaint)
            }
            KIND_PLUS_QUEUE -> {
                val arm = minSpan * 0.24f
                strokePaint.strokeWidth = 2.4f * d
                canvas.drawLine(cx - arm, cy, cx + arm, cy, strokePaint)
                canvas.drawLine(cx, cy - arm, cx, cy + arm, strokePaint)
            }
        }
    }
}

/**
 * Full-Width Cockpit Media Deck Strip: Live Track Title + Scrubbable Progress Bar + 4 Large Equal-Weight
 * Rounded-Square Neon-Cyan Media Buttons filling the entire width below the Cockpit Dash!
 */
class CockpitSquareMediaBarView(
    context: Context,
    private val hostActivity: Activity,
    private val compactLandscape: Boolean = false,
) : LinearLayout(context) {

    private val titleTv = TextView(context)
    private val timeTv = TextView(context)
    private var progressViewRef: View? = null
    private var btnPlayRef: CockpitSquareMediaButtonView? = null

    private val uiHandler = Handler(Looper.getMainLooper())
    private var attached = false
    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!attached) return
            refreshFromPlayerState()
            uiHandler.postDelayed(this, 250L)
        }
    }

    init {
        orientation = VERTICAL
        val d = resources.displayMetrics.density
        val tf = SenviaPreferences.activeTypeface(context)
        background = SenviaUiChrome.roundedPanel(0xF2030C10.toInt(), 0xFF145966.toInt(), 14f * d, 1)
        val padH = (10 * d).roundToInt()
        val padV = ((if (compactLandscape) 7 else 9) * d).roundToInt()
        setPadding(padH, padV, padH, padV)

        val infoRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleTv.apply {
            typeface = tf
            textSize = if (compactLandscape) 10.6f else 11.4f
            setTextColor(0xFF96F8FF.toInt())
            setSingleLine(true)
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        timeTv.apply {
            typeface = Typeface.MONOSPACE
            textSize = if (compactLandscape) 9.8f else 10.4f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
        }
        infoRow.addView(titleTv)
        val vidBtn = Button(context)
        vidBtn.text = "🎬 Video"
        vidBtn.typeface = tf
        vidBtn.textSize = if (compactLandscape) 9.0f else 9.6f
        vidBtn.isAllCaps = false
        vidBtn.minHeight = 0
        vidBtn.minimumHeight = 0
        vidBtn.minWidth = 0
        vidBtn.minimumWidth = 0
        vidBtn.setTextColor(SenviaUiChrome.PRIMARY_CYAN)
        vidBtn.background = SenviaUiChrome.roundedPanel(0xFF0A232B.toInt(), SenviaUiChrome.PRIMARY_CYAN, 8f * d, 1)
        vidBtn.setPadding((7 * d).roundToInt(), (3 * d).roundToInt(), (7 * d).roundToInt(), (3 * d).roundToInt())
        vidBtn.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = (5 * d).roundToInt()
        }
        vidBtn.setOnClickListener {
            SenviaVideoPlayerUi.showCognitiveCoreVideoPopupDialog(hostActivity)
        }
        infoRow.addView(vidBtn)
        val fullBtn = Button(context)
        fullBtn.text = "⛶ Full"
        fullBtn.typeface = tf
        fullBtn.textSize = if (compactLandscape) 9.0f else 9.6f
        fullBtn.isAllCaps = false
        fullBtn.minHeight = 0
        fullBtn.minimumHeight = 0
        fullBtn.minWidth = 0
        fullBtn.minimumWidth = 0
        fullBtn.setTextColor(SenviaUiChrome.ACCENT_GOLD)
        fullBtn.background = SenviaUiChrome.roundedPanel(0xFF0A232B.toInt(), SenviaUiChrome.ACCENT_GOLD, 8f * d, 1)
        fullBtn.setPadding((7 * d).roundToInt(), (3 * d).roundToInt(), (7 * d).roundToInt(), (3 * d).roundToInt())
        fullBtn.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = (6 * d).roundToInt()
        }
        fullBtn.setOnClickListener {
            SenviaVideoPlayerUi.showFullscreenVideoDialog(hostActivity)
        }
        infoRow.addView(fullBtn)
        infoRow.addView(timeTv)
        addView(infoRow)

        val progressView = object : View(context) {
            private val pBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val rBar = RectF()
            override fun onDraw(c: Canvas) {
                val w = width.toFloat()
                val h = height.toFloat()
                val st = SenviaAudioPlayer.state
                val frac = if (st.durationSec > 0) (st.positionSec.toFloat() / st.durationSec.toFloat()).coerceIn(0f, 1f) else 0f
                rBar.set(0f, h * 0.25f, w, h * 0.75f)
                pBg.color = 0x3A1CE2F2
                c.drawRoundRect(rBar, h, h, pBg)
                if (frac > 0.002f) {
                    rBar.set(0f, h * 0.25f, w * frac, h * 0.75f)
                    pBg.color = 0xFF00F0FF.toInt()
                    c.drawRoundRect(rBar, h, h, pBg)
                }
            }

            override fun onTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked == MotionEvent.ACTION_DOWN || ev.actionMasked == MotionEvent.ACTION_MOVE) {
                    val frac = (ev.x / width.coerceAtLeast(1).toFloat()).coerceIn(0f, 0.99f)
                    SenviaAudioPlayer.seekToFraction(frac)
                    invalidate()
                    return true
                }
                return super.onTouchEvent(ev)
            }
        }.apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ((if (compactLandscape) 9 else 11) * d).roundToInt()).apply {
                topMargin = (3 * d).roundToInt()
                bottomMargin = ((if (compactLandscape) 5 else 7) * d).roundToInt()
            }
        }
        progressViewRef = progressView
        addView(progressView)

        // 4 Large Equal-Weight Rounded-Square Neon-Cyan Media Buttons filling 100% of the horizontal deck below the dash!
        val btnRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val btnHeightPx = ((if (compactLandscape) 72 else 84) * d).roundToInt()
        val gapPx = ((if (compactLandscape) 8 else 10) * d).roundToInt()

        val btnPrev = CockpitSquareMediaButtonView(context, CockpitSquareMediaButtonView.KIND_PREV, fillSlotWidth = true) {
            CockpitMediaDeckController.ensureQueueReady(hostActivity)
            SenviaAudioPlayer.prevTrack()
            refreshFromPlayerState()
        }
        val btnPlay = CockpitSquareMediaButtonView(context, CockpitSquareMediaButtonView.KIND_PLAY_PAUSE, fillSlotWidth = true) {
            CockpitMediaDeckController.ensureQueueReady(hostActivity)
            SenviaAudioPlayer.togglePlayPause()
            refreshFromPlayerState()
        }
        val btnNext = CockpitSquareMediaButtonView(context, CockpitSquareMediaButtonView.KIND_NEXT, fillSlotWidth = true) {
            CockpitMediaDeckController.ensureQueueReady(hostActivity)
            SenviaAudioPlayer.nextTrack()
            refreshFromPlayerState()
        }
        val btnPlus = CockpitSquareMediaButtonView(context, CockpitSquareMediaButtonView.KIND_PLUS_QUEUE, fillSlotWidth = true) {
            CockpitMediaDeckController.ensureQueueReady(hostActivity)
            CockpitMediaDeckController.showMediaQueueAndSourceDialog(hostActivity) {
                refreshFromPlayerState()
            }
        }

        btnPlayRef = btnPlay
        val buttons = listOf(btnPrev, btnPlay, btnNext, btnPlus)
        buttons.forEachIndexed { idx, b ->
            b.layoutParams = LayoutParams(0, btnHeightPx, 1f).apply {
                if (idx < buttons.lastIndex) rightMargin = gapPx
            }
            btnRow.addView(b)
        }
        addView(btnRow)
        refreshFromPlayerState()
    }

    fun refreshFromPlayerState() {
        val st = SenviaAudioPlayer.state
        val qPrefix = if (st.queueSize > 0 && st.currentIndex >= 0) "[${st.currentIndex + 1}/${st.queueSize}] " else ""
        val cleanTitle = st.trackTitle.removeSuffix(".mp3").removeSuffix(".flac").removeSuffix(".wav").removeSuffix(".m4a").removeSuffix(".ogg")
        titleTv.text = "♪ $qPrefix$cleanTitle"
        val posM = st.positionSec / 60
        val posS = st.positionSec % 60
        val durM = st.durationSec / 60
        val durS = st.durationSec % 60
        timeTv.text = if (st.durationSec > 0) {
            String.format(Locale.US, "%02d:%02d / %02d:%02d", posM, posS, durM, durS)
        } else if (st.playing) {
            "LIVE"
        } else {
            "READY"
        }
        btnPlayRef?.activeHighlight = st.playing
        progressViewRef?.invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        refreshFromPlayerState()
        uiHandler.post(pollRunnable)
    }

    override fun onDetachedFromWindow() {
        attached = false
        uiHandler.removeCallbacks(pollRunnable)
        super.onDetachedFromWindow()
    }
}

/**
 * Bio-Cybernetic Twin-Gauge Cockpit Instrument Cluster View:
 * 1. Top Progressive 12-LED Shift-Light Bar (`showShiftLightsCached`) + Prominent Gear & `▲ SHIFT` Indicator + Cfg Telemetry Strip.
 * 2. Paired Left **RPM Tachometer Gauge** (`0..8 x1000 RPM`, Analog Needle or Digital HUD) + Right **Bio-Spiral Speedometer**
 *    (Analog Needle or Digital HUD, with zero encroaching red bar!).
 * 3. Dedicated Interactive Bio-Station & Dial-Mode **Buttons Row BELOW the RPM/Speedometer** (`[BT/Sim]`, `[Map Nav]`, `[ECU ⊙]`, `[Analog/Digital]`).
 * 4. Signature Glowing Neon-Crimson Horizontal Laser Beam positioned cleanly **BELOW the Buttons**!
 * 5. Tapping the Dash in Portrait immediately shifts to **Full-Screen Landscape** (`onTapDashSwitchToLandscape`).
 */
class BioCyberneticCockpitClusterView(
    context: Context,
    private val compactLandscape: Boolean = false,
    private val onRequestBluetoothOrSim: (() -> Unit)? = null,
    private val onRequestFocusMap: (() -> Unit)? = null,
    private val onRequestDtcScan: (() -> Unit)? = null,
    private val onTapDashSwitchToLandscape: (() -> Unit)? = null,
) : View(context) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.MONOSPACE
    }

    private val frameRect = RectF()
    private val dialRect = RectF()
    private val badgeRect = RectF()
    private val ledRect = RectF()
    private val btnCardRect = RectF()
    private val spiralPath = Path()
    private val silhouettePath = Path()
    private val vinePath = Path()
    private val crescentPath = Path()
    private val needlePath = Path()

    private var smoothSpeedDisp: Float = 0f
    private var smoothRpm: Float = 0f
    private var animPhaseRad: Float = 0f
    private var lastFrameMs: Long = 0L

    // Interactive touch hitboxes
    private val rpmHitRect = RectF()
    private val speedoHitRect = RectF()
    private val dashUpperBodyHitRect = RectF()
    private val station1HitRect = RectF()
    private val station2HitRect = RectF()
    private val station3HitRect = RectF()
    private val modeToggleHitRect = RectF()

    private val obdListener: (SenviaObdEngine.ObdTelemetrySnapshot) -> Unit = {
        SenviaCockpitNavigator.stepSimulatedDriveIfActive(it)
        postInvalidateOnAnimation()
    }
    private val gpsListener: () -> Unit = {
        postInvalidateOnAnimation()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        SenviaObdEngine.syncPrefs(context)
        SenviaObdEngine.addListener(obdListener)
        SenviaCockpitNavigator.addListener(gpsListener)
        SenviaCockpitNavigator.startLocationTracking(context)
    }

    override fun onDetachedFromWindow() {
        SenviaObdEngine.removeListener(obdListener)
        SenviaCockpitNavigator.removeListener(gpsListener)
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        val w = View.MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast((240 * d).roundToInt())
        val defDp = if (compactLandscape) 226 else 292
        val h = View.resolveSize((defDp * d).roundToInt(), heightMeasureSpec)
        this.setMeasuredDimension(w, h)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val x = event.x
            val y = event.y
            when {
                modeToggleHitRect.contains(x, y) -> {
                    val nextMode = SenviaObdEngine.toggleSpeedometerMode(context)
                    Toast.makeText(context, "Gauges -> $nextMode", Toast.LENGTH_SHORT).show()
                    invalidate()
                    return true
                }
                station1HitRect.contains(x, y) -> {
                    if (onRequestBluetoothOrSim != null) {
                        onRequestBluetoothOrSim.invoke()
                    } else if (!SenviaObdEngine.isTelemetryLive()) {
                        SenviaObdEngine.startBenchSimulator(context, injectSampleCelFaults = false)
                    }
                    invalidate()
                    return true
                }
                station2HitRect.contains(x, y) -> {
                    onRequestFocusMap?.invoke()
                    return true
                }
                station3HitRect.contains(x, y) -> {
                    onRequestDtcScan?.invoke()
                    return true
                }
                !compactLandscape && onTapDashSwitchToLandscape != null && dashUpperBodyHitRect.contains(x, y) -> {
                    // Clicking the Dash in Portrait immediately shifts the Cockpit into Full-Screen Landscape!
                    onTapDashSwitchToLandscape.invoke()
                    return true
                }
                rpmHitRect.contains(x, y) || speedoHitRect.contains(x, y) -> {
                    val nextMode = SenviaObdEngine.toggleSpeedometerMode(context)
                    Toast.makeText(context, "Gauges -> $nextMode", Toast.LENGTH_SHORT).show()
                    invalidate()
                    return true
                }
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 20f || h <= 20f) return
        val d = resources.displayMetrics.density
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrameMs == 0L) 0.033f else ((now - lastFrameMs).coerceIn(8L, 120L) / 1000f)
        lastFrameMs = now

        val snap = SenviaObdEngine.snapshot
        val imperial = SenviaObdEngine.useImperialCached
        val isAnalog = SenviaObdEngine.speedometerModeCached == SenviaObdEngine.SPEEDO_MODE_ANALOG
        val redline = SenviaObdEngine.redlineRpmCached.coerceIn(4500, 8000)
        val showShiftLights = SenviaObdEngine.showShiftLightsCached
        val showCelBadge = SenviaObdEngine.showCelAlertBadgeCached
        val statsPreset = SenviaObdEngine.secondaryStatsPresetCached

        val rawKmh = SenviaCockpitNavigator.effectiveVehicleSpeedKmh()
        val targetSpeedDisp = if (imperial) (rawKmh * 0.621371f) else rawKmh
        val maxSpeedScale = if (imperial) 140f else 220f
        val maxRpmScale = max(8000f, (redline + 1500).toFloat())

        val alpha = (dt * 9.5f).coerceIn(0.08f, 1.0f)
        smoothSpeedDisp += (targetSpeedDisp - smoothSpeedDisp) * alpha
        smoothRpm += (snap.rpm.toFloat() - smoothRpm) * alpha
        if (abs(targetSpeedDisp - smoothSpeedDisp) > 0.15f || abs(snap.rpm - smoothRpm) > 6f || SenviaObdEngine.isTelemetryLive()) {
            animPhaseRad = (animPhaseRad + dt * (1.2f + smoothRpm / 2400f)) % (2f * PI.toFloat())
            postInvalidateOnAnimation()
        }

        val speedNorm = (smoothSpeedDisp / maxSpeedScale).coerceIn(0f, 1f)
        val rpmNorm = (smoothRpm / redline.toFloat()).coerceIn(0f, 1.15f)
        val shiftNow = smoothRpm >= redline * 0.84f
        val shiftFlashOn = !shiftNow || ((now / 140L) % 2L == 0L)

        // 1. Theme-Synchronized Bio-Abyssal Chassis (honors After Dusk grey, Canopy Cyan, Hot Pink, Dark Red, Natural Greens)
        frameRect.set(1.5f, 1.5f, w - 1.5f, h - 1.5f)
        bgPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            SenviaUiChrome.BG_ABYSS,
            SenviaUiChrome.BG_DEEP,
            Shader.TileMode.CLAMP,
        )
        val cornerR = 16f * d
        canvas.drawRoundRect(frameRect, cornerR, cornerR, bgPaint)
        bgPaint.shader = null

        linePaint.strokeWidth = 1.3f * d
        linePaint.color = when {
            showCelBadge && snap.milIlluminated -> 0xCCF59E0B.toInt()
            shiftNow && shiftFlashOn -> 0xCCFF2436.toInt()
            else -> (0xAA shl 24) or (SenviaUiChrome.PRIMARY_CYAN and 0x00FFFFFF)
        }
        canvas.drawRoundRect(frameRect, cornerR, cornerR, linePaint)

        // 2. Top Progressive 12-LED Shift-Light Array + Configured Cfg Display Studio Status Strip
        var curTopY = 7f * d
        if (showShiftLights) {
            val ledCount = 12
            val ledSpanW = min(w * 0.68f, 260f * d)
            val ledStartX = (w - ledSpanW) * 0.5f
            val ledGap = 3.5f * d
            val ledW = ((ledSpanW - ledGap * (ledCount - 1)) / ledCount).coerceAtLeast(4f)
            val ledH = 4.8f * d
            val activeLeds = ((smoothRpm / (redline * 1.04f)).coerceIn(0f, 1f) * ledCount).roundToInt()

            for (i in 0 until ledCount) {
                val lx = ledStartX + i * (ledW + ledGap)
                ledRect.set(lx, curTopY, lx + ledW, curTopY + ledH)
                val lit = i < activeLeds && smoothRpm > 80f && shiftFlashOn
                bgPaint.color = if (!lit) {
                    0x2E244850
                } else when {
                    i >= 9 -> 0xFFFF2436.toInt()
                    i >= 6 -> 0xFFF59E0B.toInt()
                    else -> 0xFF00F0FF.toInt()
                }
                canvas.drawRoundRect(ledRect, 2.2f * d, 2.2f * d, bgPaint)
            }
            curTopY += ledH + 5f * d
        }

        // Configured Cfg Display Studio Top Telemetry Line + CEL Alert / Portrait-Tap-to-Landscape Hint
        val wsHeading = runCatching { SenviaWorkspaceRoot.get(context).telemetry.azimuthDeg.roundToInt() % 360 }.getOrDefault(0)
        val navHdg = if (SenviaCockpitNavigator.effectiveVehicleSpeedKmh() > 2f) SenviaCockpitNavigator.gpsBearingDeg.roundToInt() else wsHeading
        val statsLine = when (statsPreset) {
            SenviaObdEngine.STATS_PERFORMANCE -> {
                val adv = String.format(Locale.US, "%+.0f°", snap.timingAdvanceDeg)
                val trims = String.format(Locale.US, "ST %+.1f%%", snap.shortFuelTrimPct)
                "${snap.boostOrVacDisplay(imperial)} • THR ${snap.throttlePct.roundToInt()}% • LD ${snap.engineLoadPct.roundToInt()}% • $adv • $trims"
            }
            SenviaObdEngine.STATS_MINIMAL -> {
                "${SenviaCockpitNavigator.effectiveSpeedSourceLabel()} • HDG ${"%03d".format(navHdg)}° • ${snap.tripDistanceDisplay(imperial)}"
            }
            else -> {
                val coolTxt = "${snap.coolantDisplay(imperial)}${snap.tempUnit(imperial)}"
                val iatTxt = "IAT ${snap.intakeDisplay(imperial)}${snap.tempUnit(imperial)}"
                val voltTxt = String.format(Locale.US, "%.1fV", snap.moduleVoltage)
                "$coolTxt • $iatTxt • $voltTxt • ${snap.economyDisplay(imperial)} • HDG ${"%03d".format(navHdg)}°"
            }
        }
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = (if (compactLandscape) 8.2f else 8.6f) * d
        textPaint.color = 0xFF88EEF8.toInt()
        canvas.drawText(statsLine, 12f * d, curTopY + 7.5f * d, textPaint)

        textPaint.textAlign = Paint.Align.RIGHT
        if (showCelBadge && (snap.milIlluminated || snap.dtcs.isNotEmpty())) {
            textPaint.color = 0xFFFCD34D.toInt()
            canvas.drawText("⚠ CEL (${snap.dtcs.size} DTC)", w - 12f * d, curTopY + 7.5f * d, textPaint)
        } else if (!compactLandscape) {
            textPaint.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawText("⛶ TAP DASH -> LANDSCAPE", w - 12f * d, curTopY + 7.5f * d, textPaint)
        } else {
            textPaint.color = SenviaUiChrome.MUTED_SLATE
            canvas.drawText("REDLINE ${redline} RPM", w - 12f * d, curTopY + 7.5f * d, textPaint)
        }
        curTopY += 13f * d

        // 3. Vertical Partitioning:
        //    - Upper Gauge Stage: Paired RPM Tachometer (Left) + Central Shift Indicator + Bio-Spiral Speedometer (Right)
        //    - Lower Button Deck (BELOW RPM/Speedometer): 3 Bio-Cabin Station Buttons + Analog/Digital Toggle Button
        //    - Bottom Crimson Laser Beam (BELOW the Buttons — zero encroachment on Speedometer!)
        val laserY = h - 9.5f * d
        val btnRowH = (if (compactLandscape) 46f else 56f) * d
        val btnRowBottom = laserY - 8.5f * d
        val btnRowTop = btnRowBottom - btnRowH

        val gaugeTop = curTopY + 2f * d
        val gaugeBottom = (btnRowTop - 5f * d).coerceAtLeast(gaugeTop + 64f * d)
        val gaugeCy = (gaugeTop + gaugeBottom) * 0.52f
        val gaugeSpanH = (gaugeBottom - gaugeTop).coerceAtLeast(60f * d)
        val dialRadius = min(w * 0.215f, gaugeSpanH * 0.47f).coerceAtLeast(36f * d)

        val rpmCx = w * 0.245f
        val spdCx = w * 0.755f

        dashUpperBodyHitRect.set(0f, 0f, w, btnRowTop)
        rpmHitRect.set(rpmCx - dialRadius, gaugeCy - dialRadius, rpmCx + dialRadius, gaugeCy + dialRadius)
        speedoHitRect.set(spdCx - dialRadius, gaugeCy - dialRadius, spdCx + dialRadius, gaugeCy + dialRadius)

        // 4. Left Dedicated RPM Tachometer Gauge (Analog 0..8 x1000 RPM Needle OR Digital HUD)
        drawRpmTachometerGauge(
            canvas = canvas,
            cx = rpmCx,
            cy = gaugeCy,
            radius = dialRadius,
            d = d,
            isAnalog = isAnalog,
            rpmVal = smoothRpm,
            maxRpm = maxRpmScale,
            redlineRpm = redline,
            throttlePct = snap.throttlePct,
            engineLoadPct = snap.engineLoadPct,
        )

        // 5. Right Bio-Spiral Speedometer Gauge (Analog 270-deg Needle OR Digital HUD — NO encroaching red bar!)
        drawBioSpiralAndSpeedometer(
            canvas = canvas,
            cx = spdCx,
            cy = gaugeCy,
            radius = dialRadius,
            d = d,
            isAnalog = isAnalog,
            speedVal = smoothSpeedDisp,
            maxSpeed = maxSpeedScale,
            unitStr = snap.speedUnit(imperial),
            rpm = smoothRpm.roundToInt(),
            redline = redline,
            gear = snap.estimatedGear,
            sourceLbl = SenviaCockpitNavigator.effectiveSpeedSourceLabel(),
        )

        // 6. Central Gear & Upshift/Downshift Indicator Pod between RPM Tachometer & Speedometer
        drawCentralGearAndShiftIndicator(
            canvas = canvas,
            cx = w * 0.50f,
            cy = gaugeCy,
            d = d,
            gear = snap.estimatedGear,
            rpm = smoothRpm.roundToInt(),
            redline = redline,
            speedKmh = rawKmh,
            shiftFlashOn = shiftFlashOn,
        )

        // 7. Interactive Bio-Cybernetic Buttons Row BELOW the RPM/Speedometer Gauges!
        drawCabinSilhouettesAndBioGlyphs(
            canvas = canvas,
            leftX = 10f * d,
            rightX = w - 10f * d,
            topY = btnRowTop,
            bottomY = btnRowBottom,
            d = d,
            snap = snap,
            isAnalog = isAnalog,
            rpmNorm = rpmNorm.coerceIn(0f, 1f),
        )

        // 8. Signature Glowing Neon-Crimson Horizontal Laser Bar BELOW the Buttons!
        val beamL = w * 0.05f
        val beamR = w * 0.95f
        val energyNorm = max(speedNorm, (rpmNorm * 0.88f).coerceAtMost(1f)).coerceIn(0.18f, 1.0f)

        glowPaint.strokeWidth = 10.5f * d
        glowPaint.color = 0x26FF1628
        canvas.drawLine(beamL, laserY, beamR, laserY, glowPaint)
        glowPaint.strokeWidth = 5.6f * d
        glowPaint.color = 0x5CFF1B2D
        canvas.drawLine(beamL, laserY, beamR, laserY, glowPaint)
        glowPaint.strokeWidth = 2.6f * d
        glowPaint.color = 0xEAFF2436.toInt()
        canvas.drawLine(beamL, laserY, beamR, laserY, glowPaint)

        val hotEnd = beamL + (beamR - beamL) * energyNorm
        glowPaint.strokeWidth = 1.5f * d
        glowPaint.color = 0xFFFF949E.toInt()
        canvas.drawLine(beamL, laserY, hotEnd, laserY, glowPaint)
    }

    private fun drawRpmTachometerGauge(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        d: Float,
        isAnalog: Boolean,
        rpmVal: Float,
        maxRpm: Float,
        redlineRpm: Int,
        throttlePct: Float,
        engineLoadPct: Float,
    ) {
        val neonCyan = 0xFF14EEFF.toInt()
        val crimsonRed = 0xFFFF2436.toInt()
        val rpmFrac = (rpmVal / maxRpm.coerceAtLeast(1000f)).coerceIn(0f, 1f)
        val redlineFrac = (redlineRpm.toFloat() / maxRpm.coerceAtLeast(1000f)).coerceIn(0.55f, 0.96f)

        if (isAnalog) {
            dialRect.set(cx - radius * 0.88f, cy - radius * 0.88f, cx + radius * 0.88f, cy + radius * 0.88f)
            linePaint.strokeWidth = 4.4f * d
            linePaint.color = 0x331CE2F2
            canvas.drawArc(dialRect, 135f, 270f, false, linePaint)

            // Pre-shift amber zone & Redline crimson zone on Tachometer perimeter
            val warnStartDeg = 135f + (redlineFrac - 0.12f).coerceAtLeast(0.45f) * 270f
            val redStartDeg = 135f + redlineFrac * 270f
            linePaint.color = 0x66F59E0B
            canvas.drawArc(dialRect, warnStartDeg, (redStartDeg - warnStartDeg).coerceAtLeast(6f), false, linePaint)
            linePaint.color = 0x88FF2436.toInt()
            canvas.drawArc(dialRect, redStartDeg, (405f - redStartDeg).coerceAtLeast(8f), false, linePaint)

            val sweepDeg = rpmFrac * 270f
            if (sweepDeg > 0.8f) {
                val activeCol = when {
                    rpmVal >= redlineRpm -> crimsonRed
                    rpmVal >= redlineRpm * 0.84f -> SenviaUiChrome.ACCENT_GOLD
                    else -> neonCyan
                }
                glowPaint.strokeWidth = 6.8f * d
                glowPaint.color = (activeCol and 0x00FFFFFF) or 0x38000000
                canvas.drawArc(dialRect, 135f, sweepDeg, false, glowPaint)
                linePaint.strokeWidth = 4.2f * d
                linePaint.color = activeCol
                canvas.drawArc(dialRect, 135f, sweepDeg, false, linePaint)
            }

            // Major x1000 RPM numerals (0..8) & quarter ticks
            val maxK = (maxRpm / 1000f).roundToInt().coerceAtLeast(7)
            val totalTicks = maxK * 4
            val tickOuterR = radius * 0.84f
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.textSize = (radius * 0.145f).coerceIn(7.4f * d, 10.6f * d)
            for (tIdx in 0..totalTicks) {
                val frac = tIdx.toFloat() / totalTicks.toFloat()
                val angRad = Math.toRadians(135.0 + frac * 270.0)
                val isMajor = (tIdx % 4) == 0
                val innerR = if (isMajor) radius * 0.70f else radius * 0.78f
                val cA = cos(angRad).toFloat()
                val sA = sin(angRad).toFloat()
                linePaint.strokeWidth = (if (isMajor) 1.65f else 0.9f) * d
                linePaint.color = when {
                    frac >= redlineFrac -> 0xEEFF4D5E.toInt()
                    isMajor -> 0xEE98F8FF.toInt()
                    else -> 0x661CE2F2
                }
                canvas.drawLine(cx + cA * innerR, cy + sA * innerR, cx + cA * tickOuterR, cy + sA * tickOuterR, linePaint)

                if (isMajor) {
                    val kVal = tIdx / 4
                    val numR = radius * 0.56f
                    textPaint.color = if (frac >= redlineFrac) 0xFFFF7A88.toInt() else if (frac <= rpmFrac + 0.02f) 0xFFECFEFF.toInt() else 0x9978C6D0.toInt()
                    canvas.drawText(kVal.toString(), cx + cA * numR, cy + sA * numR + 3.0f * d, textPaint)
                }
            }

            // Tapered glowing tachometer needle
            val needleDeg = 135.0 + rpmFrac * 270.0
            val nRad = Math.toRadians(needleDeg)
            val nCos = cos(nRad).toFloat()
            val nSin = sin(nRad).toFloat()
            val pCos = -nSin
            val pSin = nCos
            val tipLen = radius * 0.76f
            val tailLen = radius * 0.16f
            val halfBase = 2.5f * d

            glowPaint.strokeWidth = 4.8f * d
            glowPaint.color = if (rpmVal >= redlineRpm * 0.85f) 0x55FF2436 else 0x4800F0FF
            canvas.drawLine(cx - nCos * tailLen, cy - nSin * tailLen, cx + nCos * tipLen, cy + nSin * tipLen, glowPaint)

            needlePath.reset()
            needlePath.moveTo(cx + nCos * tipLen, cy + nSin * tipLen)
            needlePath.lineTo(cx + pCos * halfBase, cy + pSin * halfBase)
            needlePath.lineTo(cx - nCos * tailLen, cy - nSin * tailLen)
            needlePath.lineTo(cx - pCos * halfBase, cy - pSin * halfBase)
            needlePath.close()
            bgPaint.color = if (rpmVal >= redlineRpm * 0.85f) crimsonRed else 0xFF00F6FF.toInt()
            canvas.drawPath(needlePath, bgPaint)

            bgPaint.color = 0xFF07252C.toInt()
            canvas.drawCircle(cx, cy, 6.6f * d, bgPaint)
            linePaint.strokeWidth = 1.7f * d
            linePaint.color = neonCyan
            canvas.drawCircle(cx, cy, 6.6f * d, linePaint)
            bgPaint.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawCircle(cx, cy, 2.4f * d, bgPaint)

            textPaint.color = 0xFFECFEFF.toInt()
            textPaint.textSize = (radius * 0.21f).coerceIn(10f * d, 15f * d)
            canvas.drawText(rpmVal.roundToInt().toString(), cx, cy + radius * 0.48f, textPaint)
            textPaint.color = neonCyan
            textPaint.textSize = 7.8f * d
            canvas.drawText("RPM×1000 • THR ${throttlePct.roundToInt()}%", cx, cy + radius * 0.67f, textPaint)
        } else {
            val plateR = radius * 0.76f
            bgPaint.shader = RadialGradient(cx, cy, plateR, 0xE6020B0F.toInt(), 0x22020B0F, Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, plateR, bgPaint)
            bgPaint.shader = null

            dialRect.set(cx - radius * 0.88f, cy - radius * 0.88f, cx + radius * 0.88f, cy + radius * 0.88f)
            val numSegs = 24
            val activeSegs = (rpmFrac * numSegs).roundToInt()
            val redSeg = (redlineFrac * numSegs).roundToInt()
            for (sIdx in 0 until numSegs) {
                val a0 = 135f + sIdx * (270f / numSegs)
                val lit = sIdx < activeSegs && rpmVal >= 40f
                linePaint.strokeWidth = 3.8f * d
                linePaint.color = when {
                    !lit -> 0x261CE2F2
                    sIdx >= redSeg -> crimsonRed
                    sIdx >= redSeg - 4 -> SenviaUiChrome.ACCENT_GOLD
                    else -> neonCyan
                }
                canvas.drawArc(dialRect, a0, (270f / numSegs) - 2.4f, false, linePaint)
            }

            textPaint.textAlign = Paint.Align.CENTER
            val bigSize = (radius * 0.46f).coerceIn(16f * d, 32f * d)
            textPaint.textSize = bigSize
            textPaint.color = 0x3800F0FF
            canvas.drawText(rpmVal.roundToInt().toString(), cx, cy + bigSize * 0.24f + 1.4f * d, textPaint)
            textPaint.color = if (rpmVal >= redlineRpm) crimsonRed else 0xFFECFEFF.toInt()
            canvas.drawText(rpmVal.roundToInt().toString(), cx, cy + bigSize * 0.24f, textPaint)

            textPaint.textSize = 8.6f * d
            textPaint.color = neonCyan
            canvas.drawText("RPM • THR ${throttlePct.roundToInt()}%", cx, cy + bigSize * 0.24f + 13f * d, textPaint)
            textPaint.textSize = 7.8f * d
            textPaint.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawText("LOAD ${engineLoadPct.roundToInt()}%", cx, cy - bigSize * 0.54f, textPaint)
        }
    }

    private fun drawCentralGearAndShiftIndicator(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        d: Float,
        gear: String,
        rpm: Int,
        redline: Int,
        speedKmh: Float,
        shiftFlashOn: Boolean,
    ) {
        val upshiftCue = rpm >= (redline * 0.84f).roundToInt()
        val downshiftCue = !upshiftCue && speedKmh > 18f && rpm in 1..1280 && gear != "N" && gear != "G1"
        val boxW = 54f * d
        val boxH = 54f * d
        badgeRect.set(cx - boxW * 0.5f, cy - boxH * 0.54f, cx + boxW * 0.5f, cy + boxH * 0.46f)

        bgPaint.color = when {
            upshiftCue && shiftFlashOn -> 0xEE3B0B12.toInt()
            downshiftCue -> 0xEE2B1D06.toInt()
            else -> 0xDD051A20.toInt()
        }
        canvas.drawRoundRect(badgeRect, 10f * d, 10f * d, bgPaint)

        linePaint.strokeWidth = (if (upshiftCue) 1.9f else 1.2f) * d
        linePaint.color = when {
            upshiftCue && shiftFlashOn -> 0xFFFF2A3C.toInt()
            downshiftCue -> SenviaUiChrome.ACCENT_GOLD
            else -> 0xFF19C8DC.toInt()
        }
        canvas.drawRoundRect(badgeRect, 10f * d, 10f * d, linePaint)

        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = 7.4f * d
        textPaint.color = 0xAA90E8F2.toInt()
        canvas.drawText("GEAR", cx, badgeRect.top + 10.5f * d, textPaint)

        textPaint.textSize = 17.5f * d
        textPaint.color = if (upshiftCue && shiftFlashOn) 0xFFFF8A96.toInt() else 0xFFECFEFF.toInt()
        canvas.drawText(gear, cx, badgeRect.centerY() + 6.5f * d, textPaint)

        val cueLabel = when {
            upshiftCue -> "▲ SHIFT!"
            downshiftCue -> "▼ DOWN"
            rpm <= 950 && speedKmh < 2f -> "IDLE"
            else -> "OPT"
        }
        textPaint.textSize = 7.8f * d
        textPaint.color = when {
            upshiftCue -> 0xFFFF384C.toInt()
            downshiftCue -> SenviaUiChrome.ACCENT_GOLD
            else -> 0xFF22D3EE.toInt()
        }
        canvas.drawText(cueLabel, cx, badgeRect.bottom + 11.5f * d, textPaint)
    }

    private fun drawBioSpiralAndSpeedometer(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        d: Float,
        isAnalog: Boolean,
        speedVal: Float,
        maxSpeed: Float,
        unitStr: String,
        rpm: Int,
        redline: Int,
        gear: String,
        sourceLbl: String,
    ) {
        val neonCyan = 0xFF14EEFF.toInt()
        val crimsonRed = 0xFFFF1E30.toInt()
        val spdFrac = (speedVal / maxSpeed.coerceAtLeast(1f)).coerceIn(0f, 1f)

        // Outer subtle logarithmic/Fibonacci cyan spiral halo (zero encroaching red bar inside the dial!)
        spiralPath.reset()
        val spiralCenterY = cy + radius * 0.10f
        val totalTurns = if (isAnalog) 1.45f else 2.65f
        val steps = 88
        val minR = if (isAnalog) radius * 0.86f else radius * 0.14f
        val maxR = radius * 1.03f
        val growthB = ln((maxR / minR.coerceAtLeast(1f)).toDouble()).toFloat() / (totalTurns * 2f * PI.toFloat())
        for (i in 0..steps) {
            val u = i.toFloat() / steps.toFloat()
            val theta = u * totalTurns * 2f * PI.toFloat() + 0.55f
            val r = minR * exp(growthB * (u * totalTurns * 2f * PI.toFloat()))
            val px = cx + cos(theta) * r
            val py = (if (isAnalog) cy else spiralCenterY) - sin(theta) * r
            if (i == 0) spiralPath.moveTo(px, py) else spiralPath.lineTo(px, py)
        }
        glowPaint.strokeWidth = 3.6f * d
        glowPaint.color = if (isAnalog) 0x1A00F0FF else 0x2C00F0FF
        canvas.drawPath(spiralPath, glowPaint)
        linePaint.strokeWidth = (if (isAnalog) 1.1f else 1.65f) * d
        linePaint.color = if (isAnalog) 0x7214EEFF else neonCyan
        canvas.drawPath(spiralPath, linePaint)

        // 6-petal glowing cyan botanical star-flower (`*`) tucked neatly outside outer-left rim of spiral
        drawSixPetalStarFlower(canvas, cx - radius * 0.96f, cy - radius * 0.68f, radius * 0.14f, d, neonCyan)

        if (isAnalog) {
            // === ANALOG SPEEDOMETER DIAL MODE ===
            dialRect.set(cx - radius * 0.88f, cy - radius * 0.88f, cx + radius * 0.88f, cy + radius * 0.88f)
            linePaint.strokeWidth = 4.5f * d
            linePaint.color = 0x331CE2F2
            canvas.drawArc(dialRect, 135f, 270f, false, linePaint)

            linePaint.color = 0x55FF1E30
            canvas.drawArc(dialRect, 355f, 50f, false, linePaint)

            val sweepDeg = spdFrac * 270f
            if (sweepDeg > 0.8f) {
                glowPaint.strokeWidth = 7.0f * d
                glowPaint.color = 0x3600F0FF
                canvas.drawArc(dialRect, 135f, sweepDeg, false, glowPaint)
                linePaint.strokeWidth = 4.2f * d
                linePaint.color = if (spdFrac > 0.82f) crimsonRed else neonCyan
                canvas.drawArc(dialRect, 135f, sweepDeg, false, linePaint)
            }

            val stepUnit = if (maxSpeed <= 150f) 20 else 40
            val majorCount = (maxSpeed.roundToInt() / stepUnit).coerceAtLeast(5)
            val totalTicks = majorCount * 4
            val tickOuterR = radius * 0.84f
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.textSize = (radius * 0.135f).coerceIn(7.2f * d, 10.5f * d)
            for (tIdx in 0..totalTicks) {
                val frac = tIdx.toFloat() / totalTicks.toFloat()
                val angRad = Math.toRadians(135.0 + frac * 270.0)
                val isMajor = (tIdx % 4) == 0
                val innerR = if (isMajor) radius * 0.71f else radius * 0.78f
                val cA = cos(angRad).toFloat()
                val sA = sin(angRad).toFloat()
                linePaint.strokeWidth = (if (isMajor) 1.6f else 0.9f) * d
                linePaint.color = if (frac > 0.82f) 0xCCFF4D5E.toInt() else if (isMajor) 0xEE98F8FF.toInt() else 0x661CE2F2
                canvas.drawLine(cx + cA * innerR, cy + sA * innerR, cx + cA * tickOuterR, cy + sA * tickOuterR, linePaint)

                if (isMajor) {
                    val labelVal = ((frac * maxSpeed) / 10f).roundToInt() * 10
                    val numR = radius * 0.56f
                    textPaint.color = if (frac <= spdFrac + 0.02f) 0xFFECFEFF.toInt() else 0x9978C6D0.toInt()
                    canvas.drawText(labelVal.toString(), cx + cA * numR, cy + sA * numR + 3.0f * d, textPaint)
                }
            }

            val needleDeg = 135.0 + spdFrac * 270.0
            val nRad = Math.toRadians(needleDeg)
            val nCos = cos(nRad).toFloat()
            val nSin = sin(nRad).toFloat()
            val pCos = -nSin
            val pSin = nCos
            val tipLen = radius * 0.76f
            val tailLen = radius * 0.16f
            val halfBase = 2.6f * d

            glowPaint.strokeWidth = 5.0f * d
            glowPaint.color = 0x55FF1A2B
            canvas.drawLine(cx - nCos * tailLen, cy - nSin * tailLen, cx + nCos * tipLen, cy + nSin * tipLen, glowPaint)

            needlePath.reset()
            needlePath.moveTo(cx + nCos * tipLen, cy + nSin * tipLen)
            needlePath.lineTo(cx + pCos * halfBase, cy + pSin * halfBase)
            needlePath.lineTo(cx - nCos * tailLen, cy - nSin * tailLen)
            needlePath.lineTo(cx - pCos * halfBase, cy - pSin * halfBase)
            needlePath.close()
            bgPaint.color = 0xFFFF2A3C.toInt()
            canvas.drawPath(needlePath, bgPaint)

            bgPaint.color = 0xFF07252C.toInt()
            canvas.drawCircle(cx, cy, 6.6f * d, bgPaint)
            linePaint.strokeWidth = 1.8f * d
            linePaint.color = neonCyan
            canvas.drawCircle(cx, cy, 6.6f * d, linePaint)
            bgPaint.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawCircle(cx, cy, 2.4f * d, bgPaint)

            textPaint.color = 0xFFECFEFF.toInt()
            textPaint.textSize = (radius * 0.23f).coerceIn(11f * d, 16.5f * d)
            canvas.drawText(speedVal.roundToInt().toString(), cx, cy + radius * 0.48f, textPaint)
            textPaint.color = SenviaUiChrome.ACCENT_GOLD
            textPaint.textSize = 7.9f * d
            canvas.drawText("$unitStr • $sourceLbl", cx, cy + radius * 0.67f, textPaint)
        } else {
            // === DIGITAL HUD SPEEDOMETER MODE ===
            val plateR = radius * 0.74f
            bgPaint.shader = RadialGradient(cx, cy, plateR, 0xE6020B0F.toInt(), 0x22020B0F, Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, plateR, bgPaint)
            bgPaint.shader = null

            dialRect.set(cx - radius * 0.88f, cy - radius * 0.88f, cx + radius * 0.88f, cy + radius * 0.88f)
            val numSegs = 24
            val activeSegs = (spdFrac * numSegs).roundToInt()
            for (sIdx in 0 until numSegs) {
                val a0 = 135f + sIdx * (270f / numSegs)
                val lit = sIdx < activeSegs && speedVal >= 0.5f
                linePaint.strokeWidth = 3.8f * d
                linePaint.color = when {
                    !lit -> 0x261CE2F2
                    sIdx >= 19 -> crimsonRed
                    sIdx >= 14 -> SenviaUiChrome.ACCENT_GOLD
                    else -> neonCyan
                }
                canvas.drawArc(dialRect, a0, (270f / numSegs) - 2.4f, false, linePaint)
            }

            val spdInt = speedVal.roundToInt()
            textPaint.textAlign = Paint.Align.CENTER
            val bigSize = (radius * 0.62f).coerceIn(20f * d, 42f * d)
            textPaint.textSize = bigSize
            textPaint.color = 0x4000F0FF
            canvas.drawText(spdInt.toString(), cx, cy + bigSize * 0.24f + 1.5f * d, textPaint)
            textPaint.color = 0xFFECFEFF.toInt()
            canvas.drawText(spdInt.toString(), cx, cy + bigSize * 0.24f, textPaint)

            textPaint.textSize = 8.8f * d
            textPaint.color = neonCyan
            canvas.drawText("$unitStr • $gear", cx, cy + bigSize * 0.24f + 13f * d, textPaint)

            textPaint.textSize = 7.8f * d
            textPaint.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawText(sourceLbl, cx, cy - bigSize * 0.44f, textPaint)
        }
    }

    /**
     * Renders the 4 interactive Cockpit Buttons cleanly BELOW the RPM/Speedometer gauges
     * (preserving the 3 bio-cybernetic cabin silhouettes, flowing vine spline, Blossom/`B` orb,
     * Cyan Crescent, Sun-Gear `⊙` + leaf sprig, and `[Analog / Digital]` mode toggle button!).
     */
    private fun drawCabinSilhouettesAndBioGlyphs(
        canvas: Canvas,
        leftX: Float,
        rightX: Float,
        topY: Float,
        bottomY: Float,
        d: Float,
        snap: SenviaObdEngine.ObdTelemetrySnapshot,
        isAnalog: Boolean,
        rpmNorm: Float,
    ) {
        val neonCyan = 0xFF14EEFF.toInt()
        val totalW = (rightX - leftX).coerceAtLeast(80f * d)
        val gap = 6f * d
        val cellW = (totalW - gap * 3f) / 4f
        val centerY = (topY + bottomY) * 0.5f
        val sc = ((bottomY - topY) / (58f * d)).coerceIn(0.56f, 0.95f)

        val rects = arrayOf(station1HitRect, station2HitRect, station3HitRect, modeToggleHitRect)
        for (i in 0..3) {
            val cl = leftX + i * (cellW + gap)
            rects[i].set(cl, topY, cl + cellW, bottomY)
            btnCardRect.set(cl, topY, cl + cellW, bottomY)
            bgPaint.color = 0xD804141A.toInt()
            canvas.drawRoundRect(btnCardRect, 9f * d, 9f * d, bgPaint)
            linePaint.strokeWidth = 1.15f * d
            linePaint.color = when {
                i == 2 && snap.milIlluminated -> 0xFFF59E0B.toInt()
                i == 3 -> 0xFF00E8FF.toInt()
                else -> 0x881898AA.toInt()
            }
            canvas.drawRoundRect(btnCardRect, 9f * d, 9f * d, linePaint)
        }

        val s1X = station1HitRect.centerX()
        val s2X = station2HitRect.centerX()
        val s3X = station3HitRect.centerX()
        val s4X = modeToggleHitRect.centerX()
        val glyphY = topY + (bottomY - topY) * 0.42f
        val lblY = bottomY - 5.2f * d

        // Subtle rim-lit head-and-shoulders silhouettes inside stations 1..3 + flowing connecting cyan vine
        for (sx in floatArrayOf(s1X, s2X, s3X)) {
            drawSingleCabinSilhouette(canvas, sx, glyphY + 3f * d, sc * 0.68f, d)
        }
        vinePath.reset()
        vinePath.moveTo(leftX + 8f * d, glyphY + 6f * d)
        vinePath.cubicTo(s1X, glyphY + 12f * d, s2X - 18f * d, glyphY + 2f * d, s2X, glyphY + 6f * d)
        vinePath.cubicTo(s2X + 18f * d, glyphY + 10f * d, s3X - 14f * d, glyphY + 8f * d, s3X + 18f * d, glyphY + 3f * d)
        linePaint.strokeWidth = 0.9f * d
        linePaint.color = 0x6618D8E8
        canvas.drawPath(vinePath, linePaint)

        // Button 1: Bluetooth / Bench Sim (Blossom when idle, glowing `B` orb when live!)
        val obdLive = SenviaObdEngine.isTelemetryLive()
        val orbR = 8.6f * d * sc.coerceAtLeast(0.75f)
        if (obdLive) {
            bgPaint.shader = RadialGradient(s1X, glyphY, orbR * 1.7f, 0xCC00F6FF.toInt(), 0x0000F6FF, Shader.TileMode.CLAMP)
            canvas.drawCircle(s1X, glyphY, orbR * 1.7f, bgPaint)
            bgPaint.shader = null
            bgPaint.color = 0xFF12F2FF.toInt()
            canvas.drawCircle(s1X, glyphY, orbR * 0.88f, bgPaint)
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.textSize = 9.5f * d
            textPaint.color = 0xFF022026.toInt()
            canvas.drawText("B", s1X, glyphY + 3.3f * d, textPaint)
        } else {
            drawFourPetalBlossom(canvas, s1X, glyphY, orbR * 0.86f, d, neonCyan)
        }

        // Button 2: Map Nav Focus (Glowing Cyan Crescent)
        drawGlowingCyanCrescent(canvas, s2X, glyphY, orbR * 1.02f, d, neonCyan)

        // Button 3: ECU / CEL Diagnostics (Animated Sun-Gear `⊙` + 5-Leaf Sprig)
        val gearCol = if (snap.milIlluminated) 0xFFF59E0B.toInt() else neonCyan
        drawGlowingSunGearRing(canvas, s3X - 4f * d, glyphY, orbR * 0.96f, d, gearCol, animPhaseRad, rpmNorm)
        drawBotanicalLeafSprig(canvas, s3X + 12f * d, glyphY + 7f * d, sc * 0.72f, d, neonCyan)

        // Button 4: Analog / Digital Gauge Mode Toggle
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = 10.5f * d
        textPaint.color = 0xFF00F6FF.toInt()
        canvas.drawText(if (isAnalog) "◉ DIAL" else "▣ HUD", s4X, glyphY + 3.6f * d, textPaint)

        // Button Labels
        textPaint.textSize = 7.6f * d
        textPaint.color = 0xCC9AF4FC.toInt()
        canvas.drawText(if (obdLive) snap.connectionState else "BT / SIM", s1X, lblY, textPaint)
        canvas.drawText("MAP NAV", s2X, lblY, textPaint)
        canvas.drawText(if (snap.milIlluminated) "CEL ⚠ (${snap.dtcs.size})" else "ECU / CEL", s3X, lblY, textPaint)
        canvas.drawText(if (isAnalog) "ANALOG" else "DIGITAL", s4X, lblY, textPaint)
    }

    private fun drawSingleCabinSilhouette(canvas: Canvas, cx: Float, cy: Float, sc: Float, d: Float) {
        val headR = 9.5f * d * sc
        val headCy = cy - 16f * d * sc
        val neckY = headCy + headR + 2.5f * d * sc
        val shHalfW = 18f * d * sc
        val shTopY = neckY + 4f * d * sc
        val shBotY = cy + 16f * d * sc

        silhouettePath.reset()
        silhouettePath.moveTo(cx - shHalfW, shBotY)
        silhouettePath.cubicTo(cx - shHalfW, shTopY, cx - headR * 0.65f, neckY + 2f * d * sc, cx - headR * 0.45f, neckY)
        silhouettePath.moveTo(cx + headR * 0.45f, neckY)
        silhouettePath.cubicTo(cx + headR * 0.65f, neckY + 2f * d * sc, cx + shHalfW, shTopY, cx + shHalfW, shBotY)

        linePaint.strokeWidth = 0.95f * d
        linePaint.color = 0x44267B88
        canvas.drawCircle(cx, headCy, headR, linePaint)
        canvas.drawPath(silhouettePath, linePaint)
    }

    private fun drawSixPetalStarFlower(canvas: Canvas, cx: Float, cy: Float, r: Float, d: Float, col: Int) {
        glowPaint.strokeWidth = 2.8f * d
        glowPaint.color = 0x3600F0FF
        linePaint.strokeWidth = 1.25f * d
        linePaint.color = col
        for (i in 0 until 6) {
            val ang = (i * PI / 3.0) + 0.25
            val px = cx + (cos(ang) * r).toFloat()
            val py = cy + (sin(ang) * r).toFloat()
            canvas.drawLine(cx, cy, px, py, glowPaint)
            canvas.drawLine(cx, cy, px, py, linePaint)
        }
        bgPaint.color = 0xFFECFEFF.toInt()
        canvas.drawCircle(cx, cy, 1.6f * d, bgPaint)
    }

    private fun drawFourPetalBlossom(canvas: Canvas, cx: Float, cy: Float, r: Float, d: Float, col: Int) {
        bgPaint.shader = RadialGradient(cx, cy, r * 1.8f, 0x5500F0FF, 0x0000F0FF, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r * 1.8f, bgPaint)
        bgPaint.shader = null

        bgPaint.color = col
        for (i in 0 until 4) {
            val ang = i * (PI * 0.5) + PI * 0.25
            val px = cx + (cos(ang) * r * 0.58f).toFloat()
            val py = cy + (sin(ang) * r * 0.58f).toFloat()
            canvas.drawCircle(px, py, r * 0.36f, bgPaint)
        }
        bgPaint.color = 0xFFECFEFF.toInt()
        canvas.drawCircle(cx, cy, r * 0.20f, bgPaint)
    }

    private fun drawGlowingCyanCrescent(canvas: Canvas, cx: Float, cy: Float, r: Float, d: Float, col: Int) {
        bgPaint.shader = RadialGradient(cx, cy, r * 1.8f, 0x6000F6FF, 0x0000F6FF, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r * 1.8f, bgPaint)
        bgPaint.shader = null

        crescentPath.reset()
        badgeRect.set(cx - r, cy - r, cx + r, cy + r)
        crescentPath.addArc(badgeRect, -115f, 250f)
        val cutR = r * 0.78f
        badgeRect.set(cx - cutR - r * 0.32f, cy - cutR + r * 0.08f, cx + cutR - r * 0.32f, cy + cutR + r * 0.08f)
        crescentPath.arcTo(badgeRect, 125f, -230f, false)
        crescentPath.close()

        bgPaint.color = col
        canvas.drawPath(crescentPath, bgPaint)
    }

    private fun drawGlowingSunGearRing(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        d: Float,
        col: Int,
        phaseRad: Float,
        rpmNorm: Float,
    ) {
        glowPaint.strokeWidth = 4.0f * d
        glowPaint.color = if (rpmNorm > 0.75f) 0x55F59E0B else 0x4800F6FF
        canvas.drawCircle(cx, cy, r, glowPaint)

        linePaint.strokeWidth = 1.7f * d
        linePaint.color = col
        canvas.drawCircle(cx, cy, r, linePaint)

        val innerR = r * 0.36f
        linePaint.strokeWidth = 1.15f * d
        canvas.drawCircle(cx, cy, innerR, linePaint)
        for (i in 0 until 8) {
            val a = phaseRad + i * (PI.toFloat() * 0.25f)
            val cA = cos(a)
            val sA = sin(a)
            canvas.drawLine(cx + cA * innerR, cy + sA * innerR, cx + cA * (r * 0.60f), cy + sA * (r * 0.60f), linePaint)
        }
    }

    private fun drawBotanicalLeafSprig(canvas: Canvas, baseX: Float, baseY: Float, sc: Float, d: Float, col: Int) {
        val stemH = 22f * d * sc
        linePaint.strokeWidth = 1.2f * d
        linePaint.color = col
        canvas.drawLine(baseX, baseY + 3f * d * sc, baseX + 3.5f * d * sc, baseY - stemH, linePaint)

        bgPaint.color = col
        val leafOffsets = arrayOf(
            floatArrayOf(-4.5f, -5f),
            floatArrayOf(6f, -8f),
            floatArrayOf(-3.5f, -13f),
            floatArrayOf(7f, -15f),
            floatArrayOf(3.5f, -21f),
        )
        for (lf in leafOffsets) {
            val lx = baseX + lf[0] * d * sc
            val ly = baseY + lf[1] * d * sc
            canvas.drawCircle(lx, ly, 2.0f * d * sc, bgPaint)
        }
    }
}

/**
 * Integrated Interactive Cockpit Navigation Map View (`SenviaCockpitMapView`):
 *   - Uses 100% keyless OpenStreetMap tiles for BOTH `STYLE_DARK_COCKPIT` (rendered through a GPU dark cyber-cyan
 *     `ColorMatrixColorFilter` so no `"API KEY REQUIRED"` watermark ever appears!) and `STYLE_STREET_OSM`, plus
 *     100% offline `STYLE_VECTOR_RADAR`!
 */
class SenviaCockpitMapView(
    context: Context,
    private val hostActivity: Activity,
    private val onToggleFullScreenMap: (() -> Unit)? = null,
    var isFullScreenExpanded: Boolean = false,
) : FrameLayout(context) {

    companion object {
        const val STYLE_DARK_COCKPIT = 0
        const val STYLE_STREET_OSM = 1
        const val STYLE_VECTOR_RADAR = 2

        private val tileMemoryCache = object : LruCache<String, Bitmap>(96) {}
        private val inFlightTiles = ConcurrentHashMap.newKeySet<String>()
        private val tileExecutor = Executors.newFixedThreadPool(2) { r ->
            Thread(r, "senvia-cockpit-map-tile").apply { isDaemon = true }
        }
    }

    var mapStyle: Int = STYLE_DARK_COCKPIT
    var zoomLevel: Int = 13
    var centerLat: Double = SenviaCockpitNavigator.currentLat
    var centerLon: Double = SenviaCockpitNavigator.currentLon
    var followVehicle: Boolean = true
    var headingUpMode: Boolean = false

    private val mapCanvasView = CockpitMapSurfaceCanvasView(context, this)
    private var followBtnRef: Button? = null
    private var styleBtnRef: Button? = null
    private var hdgModeBtnRef: Button? = null

    private val navListener: () -> Unit = {
        if (followVehicle) {
            centerLat = SenviaCockpitNavigator.currentLat
            centerLon = SenviaCockpitNavigator.currentLon
        }
        mapCanvasView.postInvalidateOnAnimation()
    }
    private val obdStepListener: (SenviaObdEngine.ObdTelemetrySnapshot) -> Unit = { snap ->
        SenviaCockpitNavigator.stepSimulatedDriveIfActive(snap)
        if (followVehicle) {
            centerLat = SenviaCockpitNavigator.currentLat
            centerLon = SenviaCockpitNavigator.currentLon
        }
        mapCanvasView.postInvalidateOnAnimation()
    }

    init {
        val d = resources.displayMetrics.density
        val tf = SenviaPreferences.activeTypeface(context)
        background = SenviaUiChrome.roundedPanel(0xFF030D11.toInt(), 0xFF155E6B.toInt(), 14f * d, 1)
        val pad = (2 * d).roundToInt()
        setPadding(pad, pad, pad, pad)

        addView(mapCanvasView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val topHud = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
            setPadding((6 * d).roundToInt(), (6 * d).roundToInt(), (6 * d).roundToInt(), 0)
        }
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        fun mapChip(lbl: String, strokeCol: Int = 0xFF19B8CC.toInt(), onClick: () -> Unit): Button =
            Button(context).apply {
                text = lbl
                typeface = tf
                textSize = 9.0f
                isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((8 * d).roundToInt(), (5 * d).roundToInt(), (8 * d).roundToInt(), (5 * d).roundToInt())
                background = SenviaUiChrome.roundedPanel(0xD804161C.toInt(), strokeCol, 8f * d, 1)
                setTextColor(0xFFECFEFF.toInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = (4 * d).roundToInt()
                }
                setOnClickListener { onClick() }
            }

        val followBtn = mapChip("◎ GPS Follow", 0xFF00F0FF.toInt()) {
            if (!SenviaCockpitNavigator.hasLocationPermission(hostActivity)) {
                hostActivity.requestPermissions(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    7430,
                )
            } else {
                SenviaCockpitNavigator.startLocationTracking(hostActivity)
            }
            followVehicle = true
            centerLat = SenviaCockpitNavigator.currentLat
            centerLon = SenviaCockpitNavigator.currentLon
            updateControlLabels()
            mapCanvasView.invalidate()
        }
        followBtnRef = followBtn
        topRow.addView(followBtn)

        val hdgModeBtn = mapChip("N UP", SenviaUiChrome.ACCENT_GOLD) {
            headingUpMode = !headingUpMode
            updateControlLabels()
            mapCanvasView.invalidate()
        }
        hdgModeBtnRef = hdgModeBtn
        topRow.addView(hdgModeBtn)

        val styleBtn = mapChip("Dark Map") {
            mapStyle = (mapStyle + 1) % 3
            updateControlLabels()
            mapCanvasView.invalidate()
        }
        styleBtnRef = styleBtn
        topRow.addView(styleBtn)

        topRow.addView(mapChip("+ Pin") {
            val num = SenviaCockpitNavigator.userWaypoints.size + 1
            val wp = SenviaCockpitNavigator.addUserWaypointHere("Pin #$num")
            Toast.makeText(
                context,
                String.format(Locale.US, "Saved %s (%.4f, %.4f)", wp.name, wp.lat, wp.lon),
                Toast.LENGTH_SHORT,
            ).show()
            mapCanvasView.invalidate()
        })

        topRow.addView(mapChip("💾 GPX", SenviaUiChrome.ACCENT_GOLD) {
            val f = SenviaCockpitNavigator.exportBreadcrumbsAndWaypointsGpx(context)
            val km = SenviaCockpitNavigator.totalBreadcrumbDistanceKm()
            Toast.makeText(
                context,
                String.format(Locale.US, "Exported GPX (%.2f km) -> %s", km, f.name),
                Toast.LENGTH_SHORT,
            ).show()
        })

        topRow.addView(mapChip("↗ Nav") {
            val uri = Uri.parse(String.format(Locale.US, "geo:%.5f,%.5f?z=%d&q=%.5f,%.5f(Senvia+Cockpit)", centerLat, centerLon, zoomLevel, centerLat, centerLon))
            val ok = runCatching {
                hostActivity.startActivity(Intent(Intent.ACTION_VIEW, uri))
                true
            }.getOrDefault(false)
            if (!ok) {
                Toast.makeText(context, "No external map app installed — using built-in Cockpit Map", Toast.LENGTH_SHORT).show()
            }
        })

        if (onToggleFullScreenMap != null) {
            topRow.addView(mapChip(if (isFullScreenExpanded) "◫ Split" else "⛶ Expand", SenviaUiChrome.ACCENT_GOLD) {
                onToggleFullScreenMap.invoke()
            })
        }

        topHud.addView(topRow)
        addView(topHud)

        val zoomCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = (8 * d).roundToInt()
                bottomMargin = (22 * d).roundToInt()
            }
        }
        val zSide = (34 * d).roundToInt()
        fun zoomSquare(lbl: String, delta: Int): Button = Button(context).apply {
            text = lbl
            typeface = Typeface.MONOSPACE
            textSize = 13f
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(0, 0, 0, 0)
            background = SenviaUiChrome.roundedPanel(0xDD04181F.toInt(), 0xFF00E8FF.toInt(), 7f * d, 1)
            setTextColor(0xFFECFEFF.toInt())
            layoutParams = LinearLayout.LayoutParams(zSide, zSide).apply {
                bottomMargin = (5 * d).roundToInt()
            }
            setOnClickListener {
                zoomLevel = (zoomLevel + delta).coerceIn(5, 18)
                mapCanvasView.invalidate()
            }
        }
        zoomCol.addView(zoomSquare("+", +1))
        zoomCol.addView(zoomSquare("−", -1))
        addView(zoomCol)

        updateControlLabels()
    }

    fun updateControlLabels() {
        followBtnRef?.text = if (followVehicle) "◎ GPS Locked" else "◎ Re-Center"
        hdgModeBtnRef?.text = if (headingUpMode) "HDG UP" else "N UP"
        styleBtnRef?.text = when (mapStyle) {
            STYLE_DARK_COCKPIT -> "Dark Map"
            STYLE_STREET_OSM -> "Street OSM"
            else -> "Vector Radar"
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        SenviaCockpitNavigator.addListener(navListener)
        SenviaObdEngine.addListener(obdStepListener)
        SenviaCockpitNavigator.startLocationTracking(context)
    }

    override fun onDetachedFromWindow() {
        SenviaCockpitNavigator.removeListener(navListener)
        SenviaObdEngine.removeListener(obdStepListener)
        super.onDetachedFromWindow()
    }

    fun fetchSlippyTileForSurface(z: Int, tx: Int, ty: Int, surface: View): Bitmap? {
        // Unified keyless OpenStreetMap slippy tile cache (`osm_v2`) — immune to Carto API-key watermarks!
        val key = "osm_v2_${z}_${tx}_${ty}"
        tileMemoryCache.get(key)?.let { return it }

        val diskFile = File(context.cacheDir, "senvia_map_tiles_v2/osm/$z/${tx}_${ty}.png")
        if (!inFlightTiles.add(key)) return null

        tileExecutor.execute {
            try {
                var bmp: Bitmap? = null
                if (diskFile.isFile && diskFile.length() > 128L) {
                    bmp = BitmapFactory.decodeFile(diskFile.absolutePath)
                }
                if (bmp == null) {
                    val urlStr = "https://tile.openstreetmap.org/$z/$tx/$ty.png"
                    val conn = URL(urlStr).openConnection() as HttpURLConnection
                    conn.connectTimeout = 4000
                    conn.readTimeout = 4500
                    conn.setRequestProperty(
                        "User-Agent",
                        "SenviaOS-Cockpit-Navigator/1.6 (Android; OpenStreetMap Slippy Client)",
                    )
                    try {
                        if (conn.responseCode == 200) {
                            val bytes = conn.inputStream.use { it.readBytes() }
                            if (bytes.size > 128) {
                                diskFile.parentFile?.mkdirs()
                                runCatching { diskFile.writeBytes(bytes) }
                                bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            }
                        }
                    } finally {
                        conn.disconnect()
                    }
                }
                if (bmp != null) {
                    tileMemoryCache.put(key, bmp)
                    surface.postInvalidateOnAnimation()
                }
            } catch (_: Throwable) {
            } finally {
                inFlightTiles.remove(key)
            }
        }
        return null
    }
}

private class CockpitMapSurfaceCanvasView(
    ctx: Context,
    private val owner: SenviaCockpitMapView,
) : View(ctx) {
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    // Dark Cyber-Cyan ColorMatrix transforming standard keyless OSM daylight tiles into an abyssal bioluminescent night map!
    private val darkCyberFilter = ColorMatrixColorFilter(
        ColorMatrix(
            floatArrayOf(
                -0.24f, -0.32f, -0.10f, 0f, 172f,
                -0.14f, -0.34f, -0.18f, 0f, 206f,
                -0.08f, -0.28f, -0.32f, 0f, 224f,
                0f, 0f, 0f, 1f, 0f,
            )
        )
    )
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val vecPath = Path()
    private val chevPath = Path()
    private val tileDst = RectF()
    private val clipRect = RectF()
    private val clipPath = Path()

    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isDragging = false

    private val scaleDetector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        private var accumScale = 1f
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            accumScale *= detector.scaleFactor
            if (accumScale > 1.35f) {
                owner.zoomLevel = (owner.zoomLevel + 1).coerceIn(5, 18)
                accumScale = 1f
                invalidate()
            } else if (accumScale < 0.72f) {
                owner.zoomLevel = (owner.zoomLevel - 1).coerceIn(5, 18)
                accumScale = 1f
                invalidate()
            }
            return true
        }
    })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                lastTouchY = event.y
                isDragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                    val dx = event.x - lastTouchX
                    val dy = event.y - lastTouchY
                    if (hypot(dx.toDouble(), dy.toDouble()) > 4.0) {
                        isDragging = true
                        owner.followVehicle = false
                        owner.updateControlLabels()

                        val rotRad = if (owner.headingUpMode) Math.toRadians(currentMapHeadingDeg().toDouble()) else 0.0
                        val cR = cos(rotRad)
                        val sR = sin(rotRad)
                        val worldDx = dx * cR - dy * sR
                        val worldDy = dx * sR + dy * cR

                        val cxTile = CockpitMercatorMath.lonToTileX(owner.centerLon, owner.zoomLevel) - worldDx / CockpitMercatorMath.TILE_PX
                        val cyTile = CockpitMercatorMath.latToTileY(owner.centerLat, owner.zoomLevel) - worldDy / CockpitMercatorMath.TILE_PX
                        val maxT = (1 shl owner.zoomLevel).toDouble()
                        owner.centerLon = CockpitMercatorMath.tileXToLon((cxTile % maxT + maxT) % maxT, owner.zoomLevel)
                        owner.centerLat = CockpitMercatorMath.tileYToLat(cyTile.coerceIn(0.05, maxT - 0.05), owner.zoomLevel)
                        lastTouchX = event.x
                        lastTouchY = event.y
                        invalidate()
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!isDragging) performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun currentMapHeadingDeg(): Float {
        val spd = SenviaCockpitNavigator.effectiveVehicleSpeedKmh()
        return if (spd > 2.0f) {
            SenviaCockpitNavigator.gpsBearingDeg
        } else {
            runCatching { SenviaWorkspaceRoot.get(context).telemetry.azimuthDeg }.getOrDefault(SenviaCockpitNavigator.gpsBearingDeg)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 16f || h <= 16f) return
        val d = resources.displayMetrics.density

        clipRect.set(0f, 0f, w, h)
        val saveOuter = canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(clipRect, 12f * d, 12f * d, Path.Direction.CW)
        canvas.clipPath(clipPath)

        canvas.drawColor(0xFF030D12.toInt())

        val cxScreen = w * 0.5f
        val cyScreen = h * 0.53f
        val z = owner.zoomLevel
        val centerTileX = CockpitMercatorMath.lonToTileX(owner.centerLon, z)
        val centerTileY = CockpitMercatorMath.latToTileY(owner.centerLat, z)
        val hdgDeg = currentMapHeadingDeg()

        val saveRot = canvas.save()
        if (owner.headingUpMode) {
            canvas.rotate(-hdgDeg, cxScreen, cyScreen)
        }

        var rasterTilesDrawn = 0
        if (owner.mapStyle != SenviaCockpitMapView.STYLE_VECTOR_RADAR) {
            bmpPaint.colorFilter = if (owner.mapStyle == SenviaCockpitMapView.STYLE_DARK_COCKPIT) darkCyberFilter else null
            val halfDiagTiles = (hypot(w.toDouble(), h.toDouble()) / (2.0 * CockpitMercatorMath.TILE_PX)).toInt() + 1
            val minTx = floor(centerTileX).toInt() - halfDiagTiles
            val maxTx = floor(centerTileX).toInt() + halfDiagTiles
            val minTy = floor(centerTileY).toInt() - halfDiagTiles
            val maxTy = floor(centerTileY).toInt() + halfDiagTiles
            val worldTiles = 1 shl z

            for (ty in minTy..maxTy) {
                if (ty < 0 || ty >= worldTiles) continue
                for (txRaw in minTx..maxTx) {
                    val tx = ((txRaw % worldTiles) + worldTiles) % worldTiles
                    val sx = cxScreen + ((txRaw - centerTileX) * CockpitMercatorMath.TILE_PX).toFloat()
                    val sy = cyScreen + ((ty - centerTileY) * CockpitMercatorMath.TILE_PX).toFloat()
                    tileDst.set(sx, sy, sx + 256f, sy + 256f)
                    val bmp = owner.fetchSlippyTileForSurface(z, tx, ty, this)
                    if (bmp != null && !bmp.isRecycled) {
                        canvas.drawBitmap(bmp, null, tileDst, bmpPaint)
                        rasterTilesDrawn++
                    }
                }
            }
            bmpPaint.colorFilter = null
        }

        val vectorAlphaScale = if (owner.mapStyle == SenviaCockpitMapView.STYLE_VECTOR_RADAR || rasterTilesDrawn == 0) 1.0f else 0.38f
        drawVectorGraticuleAndCoastlines(canvas, cxScreen, cyScreen, centerTileX, centerTileY, z, w, h, d, vectorAlphaScale)

        val crumbs = SenviaCockpitNavigator.copyBreadcrumbs()
        if (crumbs.size >= 2) {
            lineP.strokeWidth = 3.0f * d
            for (i in 1 until crumbs.size) {
                val a = crumbs[i - 1]
                val b = crumbs[i]
                val ax = cxScreen + ((CockpitMercatorMath.lonToTileX(a.lon, z) - centerTileX) * CockpitMercatorMath.TILE_PX).toFloat()
                val ay = cyScreen + ((CockpitMercatorMath.latToTileY(a.lat, z) - centerTileY) * CockpitMercatorMath.TILE_PX).toFloat()
                val bx = cxScreen + ((CockpitMercatorMath.lonToTileX(b.lon, z) - centerTileX) * CockpitMercatorMath.TILE_PX).toFloat()
                val by = cyScreen + ((CockpitMercatorMath.latToTileY(b.lat, z) - centerTileY) * CockpitMercatorMath.TILE_PX).toFloat()
                lineP.color = when {
                    b.speedKmh > 85f -> 0xFFFF384C.toInt()
                    b.speedKmh > 45f -> SenviaUiChrome.ACCENT_GOLD
                    else -> 0xFF00F0FF.toInt()
                }
                canvas.drawLine(ax, ay, bx, by, lineP)
            }
        }

        val allWps = SenviaCockpitNavigator.builtInLandmarks + SenviaCockpitNavigator.userWaypoints
        txtP.textSize = 8.4f * d
        for (wp in allWps) {
            val wx = cxScreen + ((CockpitMercatorMath.lonToTileX(wp.lon, z) - centerTileX) * CockpitMercatorMath.TILE_PX).toFloat()
            val wy = cyScreen + ((CockpitMercatorMath.latToTileY(wp.lat, z) - centerTileY) * CockpitMercatorMath.TILE_PX).toFloat()
            if (wx in -60f..(w + 60f) && wy in -60f..(h + 60f)) {
                val isPin = wp.category == "PIN"
                fillP.color = if (isPin) 0xFFFF2A3C.toInt() else 0xFF14EEFF.toInt()
                canvas.drawCircle(wx, wy, (if (isPin) 4.2f else 2.8f) * d, fillP)
                lineP.strokeWidth = 1.1f * d
                lineP.color = if (isPin) SenviaUiChrome.ACCENT_GOLD else 0x8800F0FF.toInt()
                canvas.drawCircle(wx, wy, (if (isPin) 7.5f else 5.4f) * d, lineP)
                if (z >= 11 || isPin) {
                    txtP.color = if (isPin) 0xFFFFE082.toInt() else 0xCCBDF8FF.toInt()
                    canvas.drawText(wp.name, wx + 7f * d, wy + 3f * d, txtP)
                }
            }
        }

        val vx = cxScreen + ((CockpitMercatorMath.lonToTileX(SenviaCockpitNavigator.currentLon, z) - centerTileX) * CockpitMercatorMath.TILE_PX).toFloat()
        val vy = cyScreen + ((CockpitMercatorMath.latToTileY(SenviaCockpitNavigator.currentLat, z) - centerTileY) * CockpitMercatorMath.TILE_PX).toFloat()

        fillP.color = 0x2600F0FF
        canvas.drawCircle(vx, vy, 18f * d, fillP)
        lineP.strokeWidth = 1.2f * d
        lineP.color = 0x8800F0FF.toInt()
        canvas.drawCircle(vx, vy, 18f * d, lineP)

        val saveChev = canvas.save()
        canvas.translate(vx, vy)
        canvas.rotate(hdgDeg)
        val cs = 9.5f * d
        chevPath.reset()
        chevPath.moveTo(0f, -cs * 1.35f)
        chevPath.lineTo(cs * 0.92f, cs * 1.05f)
        chevPath.lineTo(0f, cs * 0.52f)
        chevPath.lineTo(-cs * 0.92f, cs * 1.05f)
        chevPath.close()
        fillP.color = 0xFF00F6FF.toInt()
        canvas.drawPath(chevPath, fillP)
        lineP.strokeWidth = 1.4f * d
        lineP.color = 0xFFFF2436.toInt()
        canvas.drawLine(0f, -cs * 1.35f, 0f, -cs * 2.25f, lineP)
        canvas.restoreToCount(saveChev)

        canvas.restoreToCount(saveRot)

        fillP.color = 0xCC020B0F.toInt()
        canvas.drawRect(0f, h - 19f * d, w, h, fillP)

        val imp = SenviaObdEngine.useImperialCached
        val mPerPx = CockpitMercatorMath.metersPerPixel(owner.centerLat, z)
        val targetBarPx = 56.0 * d
        val barMeters = mPerPx * targetBarPx
        val scaleStr = if (imp) {
            val feet = barMeters * 3.28084
            if (feet >= 5280.0) String.format(Locale.US, "%.1f mi", feet / 5280.0) else String.format(Locale.US, "%.0f ft", feet)
        } else {
            if (barMeters >= 1000.0) String.format(Locale.US, "%.1f km", barMeters / 1000.0) else String.format(Locale.US, "%.0f m", barMeters)
        }

        txtP.textSize = 8.4f * d
        txtP.color = 0xFF8FF7FF.toInt()
        val gpsTag = if (SenviaCockpitNavigator.hasLiveGpsFix) "GPS" else SenviaCockpitNavigator.effectiveSpeedSourceLabel()
        canvas.drawText(
            String.format(Locale.US, "%s %.4f°, %.4f° • Z%d • HDG %03d°", gpsTag, owner.centerLat, owner.centerLon, z, hdgDeg.roundToInt() % 360),
            8f * d,
            h - 5.5f * d,
            txtP,
        )

        val sbRight = w - 8f * d
        val sbLeft = sbRight - targetBarPx.toFloat()
        val sbY = h - 6f * d
        lineP.strokeWidth = 1.4f * d
        lineP.color = SenviaUiChrome.ACCENT_GOLD
        canvas.drawLine(sbLeft, sbY, sbRight, sbY, lineP)
        canvas.drawLine(sbLeft, sbY - 3f * d, sbLeft, sbY, lineP)
        canvas.drawLine(sbRight, sbY - 3f * d, sbRight, sbY, lineP)
        txtP.color = SenviaUiChrome.ACCENT_GOLD
        val sw = txtP.measureText(scaleStr)
        canvas.drawText(scaleStr, sbLeft - sw - 5f * d, h - 5.5f * d, txtP)

        canvas.restoreToCount(saveOuter)
    }

    private fun drawVectorGraticuleAndCoastlines(
        canvas: Canvas,
        cxScreen: Float,
        cyScreen: Float,
        centerTileX: Double,
        centerTileY: Double,
        z: Int,
        w: Float,
        h: Float,
        d: Float,
        alphaScale: Float,
    ) {
        val gridStepDeg = when {
            z >= 15 -> 0.005
            z >= 13 -> 0.02
            z >= 11 -> 0.05
            z >= 9 -> 0.25
            else -> 1.0
        }
        val gridAlpha = (52 * alphaScale).roundToInt().coerceIn(14, 70)
        lineP.strokeWidth = 0.85f * d
        lineP.color = Color.argb(gridAlpha, 24, 226, 242)

        val startLon = floor(owner.centerLon / gridStepDeg - 4.0) * gridStepDeg
        val endLon = startLon + gridStepDeg * 9.0
        var gLon = startLon
        while (gLon <= endLon) {
            val gx = cxScreen + ((CockpitMercatorMath.lonToTileX(gLon, z) - centerTileX) * CockpitMercatorMath.TILE_PX).toFloat()
            canvas.drawLine(gx, -h * 0.5f, gx, h * 1.5f, lineP)
            gLon += gridStepDeg
        }

        val startLat = floor(owner.centerLat / gridStepDeg - 4.0) * gridStepDeg
        val endLat = startLat + gridStepDeg * 9.0
        var gLat = startLat
        while (gLat <= endLat) {
            if (gLat in -84.0..84.0) {
                val gy = cyScreen + ((CockpitMercatorMath.latToTileY(gLat, z) - centerTileY) * CockpitMercatorMath.TILE_PX).toFloat()
                canvas.drawLine(-w * 0.5f, gy, w * 1.5f, gy, lineP)
            }
            gLat += gridStepDeg
        }

        SenviaCockpitNavigator.regionalHighwayVectors.forEachIndexed { idx, poly ->
            if (poly.size < 2) return@forEachIndexed
            vecPath.reset()
            poly.forEachIndexed { pIdx, (pLat, pLon) ->
                val px = cxScreen + ((CockpitMercatorMath.lonToTileX(pLon, z) - centerTileX) * CockpitMercatorMath.TILE_PX).toFloat()
                val py = cyScreen + ((CockpitMercatorMath.latToTileY(pLat, z) - centerTileY) * CockpitMercatorMath.TILE_PX).toFloat()
                if (pIdx == 0) vecPath.moveTo(px, py) else vecPath.lineTo(px, py)
            }
            val aVal = (195 * alphaScale).roundToInt().coerceIn(45, 220)
            when (idx) {
                0 -> {
                    lineP.strokeWidth = 2.4f * d
                    lineP.color = Color.argb(aVal, 245, 185, 66)
                }
                1 -> {
                    lineP.strokeWidth = 2.1f * d
                    lineP.color = Color.argb(aVal, 20, 238, 255)
                }
                else -> {
                    lineP.strokeWidth = 1.6f * d
                    lineP.color = Color.argb(aVal, 38, 166, 196)
                }
            }
            canvas.drawPath(vecPath, lineP)
        }
    }
}

class CockpitAdaptiveRootLayout(
    context: Context,
    private val onLandscapeChanged: (Boolean) -> Unit,
) : FrameLayout(context) {
    val stageDeck: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }
    var virtualLandscapeRequested: Boolean = false
        private set
    private var lastReportedLandscape: Boolean? = null

    init {
        clipChildren = false
        clipToPadding = false
        addView(stageDeck, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun isEffectiveDeckLandscape(w: Int = width, h: Int = height): Boolean {
        if (w > 120 && h > 120) {
            return (w > h) || virtualLandscapeRequested
        }
        val dm = resources.displayMetrics
        return (dm.widthPixels > dm.heightPixels) || virtualLandscapeRequested
    }

    fun setVirtualLandscape(enabled: Boolean) {
        if (virtualLandscapeRequested == enabled) return
        virtualLandscapeRequested = enabled
        requestLayout()
        post {
            val nowLand = isEffectiveDeckLandscape()
            if (lastReportedLandscape != nowLand) {
                lastReportedLandscape = nowLand
                onLandscapeChanged(nowLand)
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val fullW = View.MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        val fullH = View.MeasureSpec.getSize(heightMeasureSpec).coerceAtLeast(1)
        val useVirtual90 = virtualLandscapeRequested && fullW < fullH
        val deckW = if (useVirtual90) fullH else fullW
        val deckH = if (useVirtual90) fullW else fullH
        stageDeck.measure(
            View.MeasureSpec.makeMeasureSpec(deckW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(deckH, View.MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(fullW, fullH)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val fullW = (right - left).coerceAtLeast(1)
        val fullH = (bottom - top).coerceAtLeast(1)
        if (fullW > fullH && virtualLandscapeRequested) {
            virtualLandscapeRequested = false
        }
        val useVirtual90 = virtualLandscapeRequested && fullW < fullH
        val deckW = if (useVirtual90) fullH else fullW
        val deckH = if (useVirtual90) fullW else fullH
        val dl = ((fullW - deckW) * 0.5f).roundToInt()
        val dt = ((fullH - deckH) * 0.5f).roundToInt()
        stageDeck.layout(dl, dt, dl + deckW, dt + deckH)
        stageDeck.pivotX = deckW * 0.5f
        stageDeck.pivotY = deckH * 0.5f
        val targetRot = if (useVirtual90) 90f else 0f
        if (stageDeck.rotation != targetRot) {
            stageDeck.rotation = targetRot
        }
        if (fullW > 120 && fullH > 120) {
            val nowLand = (fullW > fullH) || useVirtual90
            if (lastReportedLandscape != nowLand) {
                lastReportedLandscape = nowLand
                post { onLandscapeChanged(nowLand) }
            }
        }
    }
}
