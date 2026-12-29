package com.senvia.workspace.sims

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt


// Extracted from SenviaSimulatorSchedulerAndConfig.kt to stay under 100 declarations per file.

enum class NetSessionRole(val shortLabel: String) {
    SINGLE_PLAYER("Solo"),
    HOST_SERVER("Host"),
    CLIENT_PEER("Client"),
}

enum class NetMatchMode(val shortLabel: String, val desc: String) {
    CO_OP("🤝 Co-Op", "Allied Squad (Friendly / Wingman / Team Lap)"),
    COMPETITIVE("⚔ Competitive", "Versus PvP Combat / Head-to-Head"),
}

data class PeerSimState(
    val peerId: String,
    val domain: String,
    val mode: NetMatchMode,
    val x: Float,
    val y: Float,
    val z: Float,
    val yaw: Float,
    val pitch: Float,
    val roll: Float,
    val speed: Float,
    val hpFrac: Float,
    val firing: Boolean,
    val lastRxMs: Long,
)

object SenviaMultiplayerNetEngine {
    const val DEFAULT_PORT: Int = 17420

    @Volatile var role: NetSessionRole = NetSessionRole.SINGLE_PLAYER
        private set
    @Volatile var matchMode: NetMatchMode = NetMatchMode.CO_OP
        private set
    @Volatile var targetHostIp: String = "192.168.1.10"
        private set
    @Volatile var targetPort: Int = DEFAULT_PORT
        private set
    @Volatile var statusText: String = "Single Player (Offline)"
        private set
    @Volatile var localNodeId: String = "NODE-${(SystemClock.uptimeMillis() % 8999 + 1000)}"
        private set

    private val peers = ConcurrentHashMap<String, PeerSimState>()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var running: Boolean = false
    @Volatile private var udpSocket: DatagramSocket? = null
    @Volatile private var tcpServer: ServerSocket? = null
    @Volatile private var tcpClientSocket: Socket? = null
    @Volatile private var tcpWriter: PrintWriter? = null
    private val serverClientWriters = CopyOnWriteArrayList<PrintWriter>()
    @Volatile private var lastTxMs: Long = 0L

    fun isMultiplayerActive(): Boolean = role != NetSessionRole.SINGLE_PLAYER

    fun queryLocalIpAddresses(): List<String> {
        val out = ArrayList<String>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            for (iface in Collections.list(ifaces)) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in Collections.list(iface.inetAddresses)) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (!out.contains(ip)) out.add(ip)
                    }
                }
            }
        }
        if (out.isEmpty()) out.add("127.0.0.1")
        return out
    }

    fun primaryLocalIp(): String = queryLocalIpAddresses().firstOrNull() ?: "127.0.0.1"

    fun queryPrimaryLocalIp(): String = primaryLocalIp()

    @Volatile var cachedExposedIp: String = ""
        private set
    @Volatile private var fetchingExposedIp: Boolean = false

    fun copyIpToClipboard(context: Context, label: String, ipValue: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, ipValue))
        Toast.makeText(context, "$label copied: $ipValue", Toast.LENGTH_SHORT).show()
    }

    fun fetchExposedPublicIpAsync(onResult: (String) -> Unit) {
        val cached = cachedExposedIp
        if (cached.isNotBlank()) {
            mainHandler.post { onResult(cached) }
            return
        }
        if (fetchingExposedIp) return
        fetchingExposedIp = true
        Thread({
            var resolved = ""
            val endpoints = arrayOf("https://api.ipify.org", "https://checkip.amazonaws.com")
            for (ep in endpoints) {
                if (resolved.isNotBlank()) break
                runCatching {
                    val conn = (URL(ep).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 3500
                        readTimeout = 3500
                        requestMethod = "GET"
                        setRequestProperty("User-Agent", "SenviaOS-Net/1.8.5")
                    }
                    try {
                        if (conn.responseCode in 200..299) {
                            val token = conn.inputStream.bufferedReader().use { it.readText() }.trim()
                            val clean = token.lineSequence().firstOrNull()?.trim().orEmpty()
                            if (clean.length in 7..45 && clean.all { it.isDigit() || it == '.' || it == ':' || it in 'a'..'f' || it in 'A'..'F' }) {
                                resolved = clean
                            }
                        }
                    } finally {
                        conn.disconnect()
                    }
                }
            }
            if (resolved.isNotBlank()) {
                cachedExposedIp = resolved
            }
            fetchingExposedIp = false
            mainHandler.post { onResult(resolved) }
        }, "SenviaNet-WanIp").apply { isDaemon = true; start() }
    }

    fun activePeersFor(domain: String): List<PeerSimState> {
        if (!isMultiplayerActive()) return emptyList()
        val now = SystemClock.uptimeMillis()
        val out = ArrayList<PeerSimState>()
        for (p in peers.values) {
            if (p.domain == domain && (now - p.lastRxMs) <= 4500L) {
                out.add(p)
            }
        }
        return out
    }

    fun shortChipLabel(domain: String): String {
        val count = activePeersFor(domain).size
        return when (role) {
            NetSessionRole.SINGLE_PLAYER -> "🌐 Solo"
            NetSessionRole.HOST_SERVER -> "🌐 Host($count)"
            NetSessionRole.CLIENT_PEER -> "🌐 Net($count)"
        }
    }

    fun setMatchMode(nextMode: NetMatchMode) {
        matchMode = nextMode
    }

    @Synchronized
    fun disconnectToSinglePlayer() {
        running = false
        role = NetSessionRole.SINGLE_PLAYER
        statusText = "Single Player (Offline)"
        peers.clear()
        runCatching { udpSocket?.close() }
        runCatching { tcpServer?.close() }
        runCatching { tcpClientSocket?.close() }
        for (w in serverClientWriters) runCatching { w.close() }
        serverClientWriters.clear()
        udpSocket = null
        tcpServer = null
        tcpClientSocket = null
        tcpWriter = null
    }

    @Synchronized
    fun startHostServer(port: Int = DEFAULT_PORT, mode: NetMatchMode = matchMode) {
        disconnectToSinglePlayer()
        matchMode = mode
        targetPort = port.coerceIn(1024, 65535)
        role = NetSessionRole.HOST_SERVER
        running = true
        val localIp = primaryLocalIp()
        statusText = "Hosting ${mode.shortLabel} @ $localIp:$targetPort"

        Thread({
            runCatching {
                val ds = DatagramSocket(targetPort)
                udpSocket = ds
                val buf = ByteArray(1024)
                while (running) {
                    val pkt = DatagramPacket(buf, buf.size)
                    ds.receive(pkt)
                    val msg = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                    ingestPacketLine(msg)
                }
            }
        }, "SenviaNet-HostUDP").apply { isDaemon = true; start() }

        Thread({
            runCatching {
                val ss = ServerSocket(targetPort)
                tcpServer = ss
                while (running) {
                    val sock = ss.accept()
                    val pw = PrintWriter(sock.getOutputStream(), true)
                    serverClientWriters.add(pw)
                    targetHostIp = sock.inetAddress?.hostAddress ?: targetHostIp
                    Thread({
                        runCatching {
                            BufferedReader(InputStreamReader(sock.getInputStream())).use { br ->
                                while (running) {
                                    val line = br.readLine() ?: break
                                    ingestPacketLine(line)
                                    for (other in serverClientWriters) {
                                        if (other !== pw) runCatching { other.println(line) }
                                    }
                                }
                            }
                        }
                        serverClientWriters.remove(pw)
                        runCatching { sock.close() }
                    }, "SenviaNet-PeerRx").apply { isDaemon = true; start() }
                }
            }
        }, "SenviaNet-HostTCP").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun connectAsClient(hostInput: String, port: Int = DEFAULT_PORT, mode: NetMatchMode = matchMode) {
        disconnectToSinglePlayer()
        val parts = hostInput.trim().split(":")
        val ip = parts[0].ifBlank { "127.0.0.1" }
        val p = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(1024, 65535) ?: port.coerceIn(1024, 65535)
        targetHostIp = ip
        targetPort = p
        matchMode = mode
        role = NetSessionRole.CLIENT_PEER
        running = true
        statusText = "Connecting to $ip:$p..."

        Thread({
            runCatching {
                val ds = DatagramSocket()
                ds.soTimeout = 1000
                udpSocket = ds
                val buf = ByteArray(1024)
                while (running) {
                    val pkt = DatagramPacket(buf, buf.size)
                    runCatching {
                        ds.receive(pkt)
                        val msg = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        ingestPacketLine(msg)
                    }
                }
            }
        }, "SenviaNet-ClientUDP").apply { isDaemon = true; start() }

        Thread({
            val ok = runCatching {
                val sock = Socket()
                sock.connect(InetSocketAddress(ip, p), 3500)
                tcpClientSocket = sock
                tcpWriter = PrintWriter(sock.getOutputStream(), true)
                statusText = "Connected ($ip:$p) • ${mode.shortLabel}"
                BufferedReader(InputStreamReader(sock.getInputStream())).use { br ->
                    while (running) {
                        val line = br.readLine() ?: break
                        ingestPacketLine(line)
                    }
                }
                true
            }.getOrDefault(false)
            if (!ok && running) {
                statusText = "UDP Peer Mode ($ip:$p) • Waiting for Host"
            }
        }, "SenviaNet-ClientTCP").apply { isDaemon = true; start() }
    }

    fun publishLocalState(
        domain: String,
        x: Float,
        y: Float,
        z: Float,
        yaw: Float,
        pitch: Float,
        roll: Float,
        speed: Float,
        hpFrac: Float,
        firing: Boolean = false,
    ) {
        if (!isMultiplayerActive() || !running) return
        val now = SystemClock.uptimeMillis()
        if (now - lastTxMs < 55L) return
        lastTxMs = now

        val line = String.format(
            Locale.US,
            "SENVIA|%s|%s|%s|%.2f|%.2f|%.2f|%.3f|%.3f|%.3f|%.2f|%.3f|%d",
            localNodeId, domain, matchMode.name, x, y, z, yaw, pitch, roll, speed, hpFrac, if (firing) 1 else 0,
        )
        Thread({
            runCatching {
                tcpWriter?.println(line)
                for (cw in serverClientWriters) runCatching { cw.println(line) }
                val ds = udpSocket
                if (ds != null && !ds.isClosed) {
                    val data = line.toByteArray(Charsets.UTF_8)
                    if (role == NetSessionRole.CLIENT_PEER || targetHostIp.isNotBlank()) {
                        val addr = InetAddress.getByName(targetHostIp)
                        ds.send(DatagramPacket(data, data.size, addr, targetPort))
                    }
                }
            }
        }, "SenviaNet-Tx").apply { isDaemon = true; start() }
    }

    private fun ingestPacketLine(raw: String) {
        val parts = raw.trim().split("|")
        if (parts.size < 13 || parts[0] != "SENVIA") return
        val id = parts[1]
        if (id == localNodeId) return
        val dom = parts[2]
        val mMode = runCatching { NetMatchMode.valueOf(parts[3]) }.getOrDefault(matchMode)
        val state = PeerSimState(
            peerId = id,
            domain = dom,
            mode = mMode,
            x = parts[4].toFloatOrNull() ?: 0f,
            y = parts[5].toFloatOrNull() ?: 0f,
            z = parts[6].toFloatOrNull() ?: 0f,
            yaw = parts[7].toFloatOrNull() ?: 0f,
            pitch = parts[8].toFloatOrNull() ?: 0f,
            roll = parts[9].toFloatOrNull() ?: 0f,
            speed = parts[10].toFloatOrNull() ?: 0f,
            hpFrac = (parts[11].toFloatOrNull() ?: 1f).coerceIn(0f, 1f),
            firing = parts[12] == "1",
            lastRxMs = SystemClock.uptimeMillis(),
        )
        peers[id] = state
    }

    fun showMultiplayerConnectionDialog(context: Context, domain: String, onChanged: () -> Unit = {}) {
        val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(context)
        val ips = queryLocalIpAddresses().joinToString("  •  ")

        val sv = ScrollView(context).apply { setBackgroundColor(0xFF041016.toInt()) }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (14 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        val titleTv = TextView(context).apply {
            typeface = tf; textSize = 14.5f; setTextColor(0xFF00F0FF.toInt())
            text = "🌐 LAN & INTERNET MULTIPLAYER ($domain SIM)"
        }
        fun renderIpSummary(): String {
            val wanTxt = cachedExposedIp.ifBlank { "Resolving WAN IP..." }
            return "Local IP: $ips   •   Port: $DEFAULT_PORT\nExposed IP: $wanTxt\nStatus: $statusText   •   Active Peers: ${activePeersFor(domain).size}"
        }
        val ipTv = TextView(context).apply {
            typeface = TypefaceHolder.monoOrDefault(tf); textSize = 10.8f; setTextColor(0xFF34D399.toInt())
            text = renderIpSummary()
            setPadding(0, (6 * d).roundToInt(), 0, (6 * d).roundToInt())
        }
        var exposedBtn: Button? = null
        val copyIpRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, (10 * d).roundToInt())
        }
        val copyLocalBtn = Button(context).apply {
            typeface = tf; textSize = 10.2f; isAllCaps = false; setTextColor(Color.WHITE)
            text = "📋 Copy Local IP"
            background = SenviaUiChrome.roundedPanel(0xFF0A2A22.toInt(), 0xFF34D399.toInt(), 10f * d, 1)
            setOnClickListener {
                copyIpToClipboard(context, "Local IP", queryPrimaryLocalIp())
            }
        }
        val copyExposedBtn = Button(context).apply {
            typeface = tf; textSize = 10.2f; isAllCaps = false; setTextColor(Color.WHITE)
            text = "📋 Copy Exposed IP"
            background = SenviaUiChrome.roundedPanel(0xFF0D2536.toInt(), 0xFF38BDF8.toInt(), 10f * d, 1)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.leftMargin = (8 * d).roundToInt()
            layoutParams = lp
            setOnClickListener {
                val wanNow = cachedExposedIp
                if (wanNow.isNotBlank()) {
                    copyIpToClipboard(context, "Exposed IP", wanNow)
                } else {
                    fetchExposedPublicIpAsync { fetched ->
                        ipTv.text = renderIpSummary()
                        if (fetched.isNotBlank()) {
                            copyIpToClipboard(context, "Exposed IP", fetched)
                        } else {
                            Toast.makeText(context, "Exposed WAN IP unavailable offline", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
        exposedBtn = copyExposedBtn
        copyIpRow.addView(copyLocalBtn)
        copyIpRow.addView(copyExposedBtn)
        fetchExposedPublicIpAsync { fetched ->
            ipTv.text = renderIpSummary()
            exposedBtn?.text = if (fetched.isNotBlank()) "📋 Copy Exposed IP" else "📋 Copy Exposed IP (N/A)"
        }
        val modeLabel = TextView(context).apply {
            typeface = tf; textSize = 11.2f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "Match Mode: ${matchMode.shortLabel} (${matchMode.desc})"
        }
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (4 * d).roundToInt(), 0, (10 * d).roundToInt())
        }
        val coopBtn = Button(context).apply {
            typeface = tf; textSize = 10.5f; isAllCaps = false; setTextColor(Color.WHITE)
            text = NetMatchMode.CO_OP.shortLabel
            background = SenviaUiChrome.roundedPanel(0xFF0A2A22.toInt(), 0xFF34D399.toInt(), 10f * d, 1)
            setOnClickListener {
                setMatchMode(NetMatchMode.CO_OP)
                modeLabel.text = "Match Mode: ${matchMode.shortLabel} (${matchMode.desc})"
                onChanged()
            }
        }
        val pvpBtn = Button(context).apply {
            typeface = tf; textSize = 10.5f; isAllCaps = false; setTextColor(Color.WHITE)
            text = NetMatchMode.COMPETITIVE.shortLabel
            background = SenviaUiChrome.roundedPanel(0xFF2D1216.toInt(), 0xFFEF4444.toInt(), 10f * d, 1)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.leftMargin = (8 * d).roundToInt()
            layoutParams = lp
            setOnClickListener {
                setMatchMode(NetMatchMode.COMPETITIVE)
                modeLabel.text = "Match Mode: ${matchMode.shortLabel} (${matchMode.desc})"
                onChanged()
            }
        }
        modeRow.addView(coopBtn); modeRow.addView(pvpBtn)

        val ipInputLabel = TextView(context).apply {
            typeface = tf; textSize = 10.5f; setTextColor(0xFF94A3B8.toInt())
            text = "Host / Peer IPv4 (LAN IP or Internet Public IP[:Port]):"
        }
        val ipEdit = EditText(context).apply {
            textSize = 12f; setTextColor(Color.WHITE)
            setText(targetHostIp)
            background = SenviaUiChrome.roundedPanel(0xFF071A24.toInt(), 0xFF38BDF8.toInt(), 10f * d, 1)
            val ep = (10 * d).roundToInt()
            setPadding(ep, ep, ep, ep)
        }

        val btnCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (10 * d).roundToInt(), 0, 0)
        }
        var dlgRef: AlertDialog? = null
        fun makeActBtn(lbl: String, fill: Int, stroke: Int, action: () -> Unit): Button = Button(context).apply {
            typeface = tf; textSize = 11.2f; isAllCaps = false; setTextColor(Color.WHITE)
            text = lbl
            background = SenviaUiChrome.roundedPanel(fill, stroke, 10f * d, 1)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (6 * d).roundToInt()
            layoutParams = lp
            setOnClickListener {
                action()
                ipTv.text = renderIpSummary()
                onChanged()
            }
        }
        btnCol.addView(makeActBtn("📡 Host Server (Listen LAN & Internet :$DEFAULT_PORT)", 0xFF0D2E38.toInt(), 0xFF00F0FF.toInt()) {
            startHostServer(DEFAULT_PORT, matchMode)
        })
        btnCol.addView(makeActBtn("🔗 Connect to Host as Client", 0xFF142D40.toInt(), 0xFFFACC15.toInt()) {
            connectAsClient(ipEdit.text?.toString().orEmpty(), DEFAULT_PORT, matchMode)
        })
        btnCol.addView(makeActBtn("👤 Disconnect / Return to Single Player", 0xFF28191E.toInt(), 0xFFF43F5E.toInt()) {
            disconnectToSinglePlayer()
        })
        val closeBtn = Button(context).apply {
            typeface = tf; textSize = 11f; isAllCaps = false; setTextColor(Color.WHITE)
            text = "Close"
            background = SenviaUiChrome.roundedPanel(0xFF1E293B.toInt(), 0xFF64748B.toInt(), 10f * d, 1)
            setOnClickListener { dlgRef?.dismiss() }
        }
        btnCol.addView(closeBtn)

        col.addView(titleTv); col.addView(ipTv); col.addView(copyIpRow); col.addView(modeLabel); col.addView(modeRow)
        col.addView(ipInputLabel); col.addView(ipEdit); col.addView(btnCol)
        sv.addView(col)

        val dlg = AlertDialog.Builder(context).setView(sv).create()
        dlgRef = dlg
        dlg.show()
    }

    private object TypefaceHolder {
        fun monoOrDefault(fallback: android.graphics.Typeface): android.graphics.Typeface =
            runCatching { android.graphics.Typeface.MONOSPACE }.getOrDefault(fallback)
    }
}

// =================================================================================================
// PHASE 4 — UNIFIED MULTI-ENVIRONMENT WORLD CONTINUITY, WGS-84 ↔ ENU COORDINATE REGISTRY &
//           DETERMINISTIC `.senvia.sim.json` / ARK-64 SCENARIO BUNDLE PACKAGER
// =================================================================================================

enum class SenviaWorldCorridor(
    val id: String,
    val label: String,
    val sourceTab: String,
    val targetTab: String,
    val summary: String,
) {
    SANCTUARY_TO_COASTAL_FLIGHT(
        id = "SANCTUARY_TO_FLIGHT",
        label = "✈ Lift Off Over Sanctuary",
        sourceTab = SenviaSimulatorsStudioOverlay.TAB_SANCTUARY,
        targetTab = SenviaSimulatorsStudioOverlay.TAB_FLIGHT,
        summary = "Launch fixed-wing flight over the active Sanctuary biome sector with synced NOAA weather & solar clock",
    ),
    FLIGHT_OVER_SANCTUARY(
        id = "FLIGHT_TO_SANCTUARY",
        label = "🌲 Descend to Sanctuary Sector",
        sourceTab = SenviaSimulatorsStudioOverlay.TAB_FLIGHT,
        targetTab = SenviaSimulatorsStudioOverlay.TAB_SANCTUARY,
        summary = "Map aircraft ENU coordinates into Sanctuary sector (sx, sz) & land Steward with synced weather",
    ),
    FLIGHT_ASCENT_TO_ORBIT(
        id = "FLIGHT_TO_SPACE",
        label = "🚀 Ascend to Orbital Shuttle",
        sourceTab = SenviaSimulatorsStudioOverlay.TAB_FLIGHT,
        targetTab = SenviaSimulatorsStudioOverlay.TAB_SPACE_ISS,
        summary = "Continue high-altitude ascent into Orbital Shuttle / ISS rendezvous, transferring active CAD airframe",
    ),
    SPACE_REENTRY_TO_FLIGHT(
        id = "SPACE_TO_FLIGHT",
        label = "🛬 Re-enter to Coastal Flight",
        sourceTab = SenviaSimulatorsStudioOverlay.TAB_SPACE_ISS,
        targetTab = SenviaSimulatorsStudioOverlay.TAB_FLIGHT,
        summary = "Hand off orbital re-entry into high-altitude atmospheric glide under live NOAA weather",
    ),
    SPACE_ORBIT_TO_LUNAR_COLONY(
        id = "SPACE_TO_LUNAR",
        label = "🌙 Trans-Lunar → Tranquility Base",
        sourceTab = SenviaSimulatorsStudioOverlay.TAB_SPACE_ISS,
        targetTab = SenviaSimulatorsStudioOverlay.TAB_SPACE_ISS,
        summary = "Switch orbital scenario directly to powered lunar descent at Tranquility Colony (1/6 G)",
    ),
    COASTAL_DIVE_TO_REEF(
        id = "COASTAL_TO_REEF",
        label = "🤿 Dive to SS Salish Star Reef",
        sourceTab = SenviaSimulatorsStudioOverlay.TAB_SANCTUARY,
        targetTab = SenviaSimulatorsStudioOverlay.TAB_UNDERWATER,
        summary = "Submerge into the coastal reef lagoon with synced day/night bioluminescence & surface storm swell",
    ),
    REEF_SURFACE_TO_SALISH_BOAT(
        id = "REEF_TO_BOAT",
        label = "⛵ Surface to Salish Boat",
        sourceTab = SenviaSimulatorsStudioOverlay.TAB_UNDERWATER,
        targetTab = SenviaSimulatorsStudioOverlay.TAB_UNDERWATER,
        summary = "Break surface at the SS Salish Star dive buoy and pilot the launch across waves to Sanctuary Shore",
    ),
    SALISH_BOAT_TO_SANCTUARY_SHORE(
        id = "BOAT_TO_SHORE",
        label = "⚓ Dock at Sanctuary Salish Shore",
        sourceTab = SenviaSimulatorsStudioOverlay.TAB_UNDERWATER,
        targetTab = SenviaSimulatorsStudioOverlay.TAB_SANCTUARY,
        summary = "Moor alongside the timber pier at Sanctuary Salish Shore and step onto the coastline",
    ),
    SANCTUARY_SHORE_TO_SALISH_BOAT(
        id = "SHORE_TO_BOAT",
        label = "⛵ Board Salish Dive Boat",
        sourceTab = SenviaSimulatorsStudioOverlay.TAB_SANCTUARY,
        targetTab = SenviaSimulatorsStudioOverlay.TAB_UNDERWATER,
        summary = "Cast off from the Sanctuary Salish Shore dock and cross the waves to the SS Salish Star dive site",
    ),
    SECTOR_DROP_TO_MECH(
        id = "SECTOR_TO_MECH",
        label = "🤖 Deploy Mech to Sector Biome",
        sourceTab = SenviaSimulatorsStudioOverlay.TAB_SANCTUARY,
        targetTab = SenviaSimulatorsStudioOverlay.TAB_MECH_WARRIOR,
        summary = "Match Mech combat locale to active Sanctuary biome (Desert/Forest/City) with live NOAA thermal weather",
    );

    companion object {
        fun fromIdOrName(raw: String): SenviaWorldCorridor? {
            val u = raw.trim().uppercase(Locale.US)
            return values().firstOrNull { it.id == u || it.name == u } ?: when {
                "ORBIT" in u || "ASCENT" in u || "FLIGHT_TO_SPACE" in u -> FLIGHT_ASCENT_TO_ORBIT
                "REENTRY" in u || "RE-ENTRY" in u || "SPACE_TO_FLIGHT" in u -> SPACE_REENTRY_TO_FLIGHT
                "LUNAR" in u || "MOON" in u -> SPACE_ORBIT_TO_LUNAR_COLONY
                "REEF" in u || "DIVE" in u || "SEA" in u -> COASTAL_DIVE_TO_REEF
                "MECH" in u || "DROP" in u -> SECTOR_DROP_TO_MECH
                "SANCTUARY_TO" in u || "LIFTOFF" in u -> SANCTUARY_TO_COASTAL_FLIGHT
                "SANCTUARY" in u || "GROVE" in u -> FLIGHT_OVER_SANCTUARY
                else -> null
            }
        }
    }
}

data class Wgs84GeodeticCoord(
    val latDeg: Double,
    val lonDeg: Double,
    val altM: Double,
    val regionLabel: String,
) {
    fun formatCompact(): String = String.format(
        Locale.US,
        "%.4f°%s  %.4f°%s  Alt %.0fm (%s)",
        abs(latDeg), if (latDeg >= 0.0) "N" else "S",
        abs(lonDeg), if (lonDeg >= 0.0) "E" else "W",
        altM, regionLabel,
    )

    fun toJson(): org.json.JSONObject = org.json.JSONObject()
        .put("latDeg", latDeg)
        .put("lonDeg", lonDeg)
        .put("altM", altM)
        .put("regionLabel", regionLabel)
}

object SenviaWorldContinuityEngine {
    const val BUNDLE_SCHEMA_ID = "senvia.phase4.sim_bundle.v1"
    const val BUNDLE_EXTENSION = ".senvia.sim.json"
    private const val R_EARTH_WGS84_M = 6378137.0
    private const val R_MOON_M = 1737400.0
    private const val SECTOR_SPAN_M = 36.0

    @Volatile var pendingUnderseaStartInBoatingMode: Boolean = false
    @Volatile var pendingBoatingSpawnNearDock: Boolean = false
    @Volatile var pendingSanctuarySpawnAtSalishDock: Boolean = false

    fun stationAnchorLatLon(stationCode: String): Pair<Double, Double> =
        when (stationCode.trim().uppercase(Locale.US)) {
            "KSEA" -> 47.4502 to -122.3088
            "KDEN" -> 39.8561 to -104.6737
            "PAJN" -> 58.3550 to -134.5764
            "KTTS" -> 28.6150 to -80.6945
            "SALISH_REEF" -> 48.5420 to -123.0120
            "TRANQUILITY_BASE" -> 0.6741 to 23.4730
            else -> 48.7928 to -122.5375 // KBLI Bellingham WA Sanctuary Prime
        }

    fun enuToWgs84(
        anchorLatDeg: Double,
        anchorLonDeg: Double,
        anchorAltM: Double,
        eastM: Double,
        upM: Double,
        southM: Double,
        bodyRadiusM: Double = R_EARTH_WGS84_M,
        regionLabel: String = "WGS-84",
    ): Wgs84GeodeticCoord {
        val latRad = Math.toRadians(anchorLatDeg)
        val dLat = Math.toDegrees((-southM) / bodyRadiusM)
        val cosLat = kotlin.math.cos(latRad).coerceAtLeast(0.05)
        val dLon = Math.toDegrees(eastM / (bodyRadiusM * cosLat))
        return Wgs84GeodeticCoord(
            latDeg = (anchorLatDeg + dLat).coerceIn(-89.99, 89.99),
            lonDeg = ((anchorLonDeg + dLon + 540.0) % 360.0) - 180.0,
            altM = anchorAltM + upM,
            regionLabel = regionLabel,
        )
    }

    fun wgs84ToEnu(
        anchorLatDeg: Double,
        anchorLonDeg: Double,
        anchorAltM: Double,
        latDeg: Double,
        lonDeg: Double,
        altM: Double,
        bodyRadiusM: Double = R_EARTH_WGS84_M,
    ): DoubleArray {
        val latRad = Math.toRadians(anchorLatDeg)
        val cosLat = kotlin.math.cos(latRad).coerceAtLeast(0.05)
        val eastM = Math.toRadians(lonDeg - anchorLonDeg) * bodyRadiusM * cosLat
        val southM = -Math.toRadians(latDeg - anchorLatDeg) * bodyRadiusM
        val upM = altM - anchorAltM
        return doubleArrayOf(eastM, upM, southM)
    }

    fun currentGeodeticForTab(tab: String): Wgs84GeodeticCoord {
        val noaa = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
        val (baseLat, baseLon) = stationAnchorLatLon(noaa.noaaStationCode)
        return when (tab) {
            SenviaSimulatorsStudioOverlay.TAB_SANCTUARY -> {
                val sim = com.senvia.workspace.grove.GroveSimulationHub.simulation
                enuToWgs84(
                    baseLat, baseLon, 24.0,
                    eastM = noaa.sectorX * SECTOR_SPAN_M + sim.steward.x.toDouble(),
                    upM = sim.steward.y.toDouble(),
                    southM = noaa.sectorZ * SECTOR_SPAN_M + sim.steward.z.toDouble(),
                    regionLabel = "${noaa.noaaStationCode} • Sector (${noaa.sectorX},${noaa.sectorZ})",
                )
            }
            SenviaSimulatorsStudioOverlay.TAB_FLIGHT -> {
                val fl = SenviaSimulatorsStudioOverlay.sharedFlightEngine
                enuToWgs84(
                    baseLat, baseLon, 34.0,
                    eastM = fl.posX.toDouble(),
                    upM = fl.posY.toDouble(),
                    southM = fl.posZ.toDouble(),
                    regionLabel = "${noaa.noaaStationCode} Airspace",
                )
            }
            SenviaSimulatorsStudioOverlay.TAB_TRACK_CAR -> {
                val car = SenviaSimulatorsStudioOverlay.sharedTrackCarEngine.playerCar
                enuToWgs84(
                    baseLat, baseLon, 28.0,
                    eastM = car.x.toDouble(),
                    upM = car.y.toDouble(),
                    southM = car.z.toDouble(),
                    regionLabel = "${noaa.noaaStationCode} Circuit",
                )
            }
            SenviaSimulatorsStudioOverlay.TAB_MECH_WARRIOR -> {
                val m = SenviaSimulatorsStudioOverlay.sharedMechEngine
                enuToWgs84(
                    baseLat, baseLon, 42.0,
                    eastM = m.posX.toDouble(),
                    upM = m.posY.toDouble(),
                    southM = m.posZ.toDouble(),
                    regionLabel = "${m.locale.shortLabel} Sector",
                )
            }
            SenviaSimulatorsStudioOverlay.TAB_UNDERWATER -> {
                val (rLat, rLon) = stationAnchorLatLon("SALISH_REEF")
                val u = SenviaSimulatorsStudioOverlay.sharedUnderwaterEngine
                enuToWgs84(
                    rLat, rLon, 0.0,
                    eastM = u.posX.toDouble(),
                    upM = -u.depthMeters.toDouble(),
                    southM = u.posZ.toDouble(),
                    regionLabel = "Salish Sea • SS Salish Star",
                )
            }
            SenviaSimulatorsStudioOverlay.TAB_SPACE_ISS -> {
                val sp = SenviaSimulatorsStudioOverlay.sharedSpaceEngine
                if (sp.simMode == SpaceSimMode.LUNAR_COLONY_LANDING) {
                    val (lLat, lLon) = stationAnchorLatLon("TRANQUILITY_BASE")
                    enuToWgs84(
                        lLat, lLon, 0.0,
                        eastM = sp.posX.toDouble(),
                        upM = max(0.0, sp.posY.toDouble()),
                        southM = sp.posZ.toDouble(),
                        bodyRadiusM = R_MOON_M,
                        regionLabel = "Lunar • Tranquility Base",
                    )
                } else {
                    val (kLat, kLon) = stationAnchorLatLon("KTTS")
                    val altM = if (sp.simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY) {
                        sp.shuttleAltitudeKm * 1000.0
                    } else {
                        408_000.0 + sp.posY.toDouble()
                    }
                    enuToWgs84(
                        kLat, kLon, 0.0,
                        eastM = (kotlin.math.sin(sp.orbitPhaseRad.toDouble()) * 1_650_000.0),
                        upM = altM,
                        southM = (kotlin.math.cos(sp.orbitPhaseRad.toDouble()) * 950_000.0),
                        regionLabel = "LEO • ${sp.simMode.name}",
                    )
                }
            }
            else -> enuToWgs84(baseLat, baseLon, 24.0, 0.0, 0.0, 0.0, regionLabel = noaa.noaaStationCode)
        }
    }

    fun executeCorridorTransition(context: Context, corridor: SenviaWorldCorridor): org.json.JSONObject {
        val noaa = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
        val sim = com.senvia.workspace.grove.GroveSimulationHub.simulation
        val fl = SenviaSimulatorsStudioOverlay.sharedFlightEngine
        val sp = SenviaSimulatorsStudioOverlay.sharedSpaceEngine
        val sub = SenviaSimulatorsStudioOverlay.sharedUnderwaterEngine
        val mech = SenviaSimulatorsStudioOverlay.sharedMechEngine

        when (corridor) {
            SenviaWorldCorridor.SANCTUARY_TO_COASTAL_FLIGHT -> synchronized(fl.renderSyncLock) {
                fl.posX = noaa.sectorX * 180f + (sim.steward.x - 18f) * 4f
                fl.posY = 440f
                fl.posZ = noaa.sectorZ * 180f + (sim.steward.z - 18f) * 4f
                fl.localClockHours = (sim.diurnalPhase * 24.0f).coerceIn(0f, 24f)
                fl.autopilotMode = FlightAutopilotMode.CRUISE_LEVEL_TRIM
                fl.setLevelHeadingPose(headingNorth = true, climbPitchRad = 0.05f, speedMps = 88f)
            }
            SenviaWorldCorridor.FLIGHT_OVER_SANCTUARY -> {
                val targetSx = (fl.posX / 450f).roundToInt().coerceIn(-6, 6)
                val targetSz = (fl.posZ / 450f).roundToInt().coerceIn(-6, 6)
                noaa.applyProceduralSectorToSimulation(sim, targetSx, targetSz)
                sim.setDiurnalPhaseExternal(fl.localClockHours / 24.0f)
            }
            SenviaWorldCorridor.FLIGHT_ASCENT_TO_ORBIT -> synchronized(sp.renderSyncLock) {
                val airframe = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
                    com.senvia.workspace.cad.CadSimHotSwapTarget.FLIGHT_SIM,
                )
                if (airframe != null) {
                    com.senvia.workspace.cad.SenviaGroveObjStudioBridge.deployCompiledAssetToSim(
                        context,
                        com.senvia.workspace.cad.CadSimHotSwapTarget.SPACE_SIM,
                        airframe,
                    )
                }
                sp.selectScenario("SHUTTLE_REENTRY")
            }
            SenviaWorldCorridor.SPACE_REENTRY_TO_FLIGHT -> synchronized(fl.renderSyncLock) {
                fl.posX = 0f
                fl.posY = 2400f
                fl.posZ = 600f
                fl.autopilotMode = FlightAutopilotMode.FREE_STICK
                fl.setLevelHeadingPose(headingNorth = true, climbPitchRad = -0.06f, speedMps = 115f)
            }
            SenviaWorldCorridor.SPACE_ORBIT_TO_LUNAR_COLONY -> synchronized(sp.renderSyncLock) {
                sp.selectScenario("LUNAR_COLONY")
            }
            SenviaWorldCorridor.COASTAL_DIVE_TO_REEF -> synchronized(sub.renderSyncLock) {
                sub.posX = 0f
                sub.posY = -8.5f
                sub.posZ = -10f
                sub.depthMeters = 8.5f
                sub.nightBiolumMode = !sim.solarTracker.sunAboveHorizon
                sub.syncSharedNoaaWeather = true
            }
            SenviaWorldCorridor.SECTOR_DROP_TO_MECH -> synchronized(mech.renderSyncLock) {
                val b = noaa.activeBiome
                val targetLocale = when {
                    b.isAridDesert || b == com.senvia.workspace.grove.GroveBiomeEnvironment.RED_ROCK_CANYON_MESA ->
                        MechCombatLocale.MOUNTAIN_DESERT_VALLEY
                    b == com.senvia.workspace.grove.GroveBiomeEnvironment.PNW_SANCTUARY_FOREST ||
                        b == com.senvia.workspace.grove.GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID ||
                        b == com.senvia.workspace.grove.GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU ||
                        b == com.senvia.workspace.grove.GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE ->
                        MechCombatLocale.TROPICAL_JUNGLE
                    else -> MechCombatLocale.CYBER_CITY
                }
                mech.syncSharedNoaaWeather = true
                mech.inMechBayState = false
                mech.selectLocale(targetLocale)
            }
            SenviaWorldCorridor.REEF_SURFACE_TO_SALISH_BOAT -> synchronized(sub.renderSyncLock) {
                pendingBoatingSpawnNearDock = false
                pendingUnderseaStartInBoatingMode = true
                sub.enterBoatingFromSurface()
            }
            SenviaWorldCorridor.SALISH_BOAT_TO_SANCTUARY_SHORE -> {
                pendingSanctuarySpawnAtSalishDock = true
                val dx = sim.fieldRegistry.worldExtentX() * 0.50f
                val dz = sim.fieldRegistry.worldExtentZ() - 2.35f
                sim.steward.x = dx
                sim.steward.z = dz
                sim.steward.y = sim.fieldRegistry.terrainHeightAt(dx, dz) + 0.28f
            }
            SenviaWorldCorridor.SANCTUARY_SHORE_TO_SALISH_BOAT -> synchronized(sub.renderSyncLock) {
                pendingUnderseaStartInBoatingMode = true
                pendingBoatingSpawnNearDock = true
                sub.enterBoatingFromSurface()
            }
        }

        val coord = currentGeodeticForTab(corridor.targetTab)
        return org.json.JSONObject()
            .put("ok", true)
            .put("corridor", corridor.id)
            .put("label", corridor.label)
            .put("targetTab", corridor.targetTab)
            .put("geodetic", coord.toJson())
            .put("summary", "${corridor.label} -> ${coord.formatCompact()}")
    }

    fun scenariosDir(context: Context): File {
        val shared = runCatching {
            File(com.senvia.workspace.android.AndroidWorkspaceStorage(context).sharedRoot(), "Sims/Scenarios")
        }.getOrNull()
        if (shared != null && (shared.isDirectory || runCatching { shared.mkdirs() }.getOrDefault(false)) && shared.canWrite()) {
            return shared
        }
        return File(context.applicationContext.filesDir, "scenarios").apply { mkdirs() }
    }

    fun listScenarioBundles(context: Context): List<File> {
        val dir = scenariosDir(context)
        return dir.listFiles { f -> f.isFile && f.name.endsWith(BUNDLE_EXTENSION, ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()
    }

    fun exportScenarioBundle(
        context: Context,
        title: String = "senvia_world_snapshot",
    ): File {
        val appCtx = context.applicationContext
        val noaa = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
        val sim = com.senvia.workspace.grove.GroveSimulationHub.simulation
        val fl = SenviaSimulatorsStudioOverlay.sharedFlightEngine
        val carSim = SenviaSimulatorsStudioOverlay.sharedTrackCarEngine
        val sp = SenviaSimulatorsStudioOverlay.sharedSpaceEngine
        val sub = SenviaSimulatorsStudioOverlay.sharedUnderwaterEngine
        val mech = SenviaSimulatorsStudioOverlay.sharedMechEngine
        val activeTab = SenviaSimulatorsStudioOverlay.currentActiveTab()

        val root = org.json.JSONObject().apply {
            put("schema", BUNDLE_SCHEMA_ID)
            put("title", title.trim().ifBlank { "SenviaOS World Snapshot" })
            put("createdAtMs", System.currentTimeMillis())
            put("activeTab", activeTab)
            put("geodetic", currentGeodeticForTab(activeTab).toJson())

            put("world", org.json.JSONObject()
                .put("worldId", noaa.activeWorldId)
                .put("sectorX", noaa.sectorX)
                .put("sectorZ", noaa.sectorZ)
                .put("biome", noaa.activeBiome.name)
                .put("season", noaa.activeSeason.name)
                .put("sectorSeed", noaa.sectorSeed)
                .put("localTimeHours", (sim.diurnalPhase * 24.0f).toDouble())
                .put("stewardX", sim.steward.x.toDouble())
                .put("stewardZ", sim.steward.z.toDouble()))

            put("noaaWeather", org.json.JSONObject()
                .put("station", noaa.noaaStationCode)
                .put("tempC", noaa.noaaTempC.toDouble())
                .put("humidity01", noaa.noaaHumidity01.toDouble())
                .put("windMps", noaa.noaaWindSpeedMps.toDouble())
                .put("windDirDeg", noaa.noaaWindDirDeg.toDouble())
                .put("skySummary", noaa.noaaSkySummary)
                .put("snowAccum01", noaa.dynamicSnowAccumulation01.toDouble())
                .put("cloudFront01", noaa.synopticCloudFrontCoverage01.toDouble())
                .put("playheadHours", noaa.noaaTimelinePlayheadHours.toDouble())
                .put("playbackActive", noaa.noaaTimelinePlaybackActive)
                .put("stormMode", sim.skyClouds.weatherMode.name))

            put("renderConfig", org.json.JSONObject()
                .put("backend", SenviaSimulatorConfig.renderBackendCached.key)
                .put("msaa", SenviaSimulatorConfig.antiAliasingModeCached.key)
                .put("lod", SenviaSimulatorConfig.lodPresetCached.key)
                .put("targetFps", SenviaSimulatorConfig.targetFpsCached.key)
                .put("predictor", SenviaSimulatorConfig.predictorModeCached.key))

            put("sims", org.json.JSONObject()
                .put("flight", org.json.JSONObject()
                    .put("posX", fl.posX.toDouble()).put("posY", fl.posY.toDouble()).put("posZ", fl.posZ.toDouble())
                    .put("airspeedMps", fl.airspeedMps.toDouble())
                    .put("localClockHours", fl.localClockHours.toDouble())
                    .put("autopilotMode", fl.autopilotMode.name)
                    .put("wingIceAccum01", fl.wingIceAccum01.toDouble()))
                .put("driving", org.json.JSONObject()
                    .put("trackPreset", carSim.activeTrackPreset.name)
                    .put("weatherPreset", carSim.weatherPreset.name)
                    .put("x", carSim.playerCar.x.toDouble())
                    .put("z", carSim.playerCar.z.toDouble())
                    .put("wetness01", carSim.trackWetness01.toDouble())
                    .put("iceAccum01", carSim.trackIceAccum01.toDouble()))
                .put("space", org.json.JSONObject()
                    .put("simMode", sp.simMode.name)
                    .put("scenarioId", sp.lastSelectedScenarioId)
                    .put("posX", sp.posX.toDouble()).put("posY", sp.posY.toDouble()).put("posZ", sp.posZ.toDouble())
                    .put("orbitPhaseRad", sp.orbitPhaseRad.toDouble())
                    .put("shuttleAltitudeKm", sp.shuttleAltitudeKm.toDouble()))
                .put("undersea", org.json.JSONObject()
                    .put("posX", sub.posX.toDouble()).put("posY", sub.posY.toDouble()).put("posZ", sub.posZ.toDouble())
                    .put("depthMeters", sub.depthMeters.toDouble())
                    .put("nightBiolumMode", sub.nightBiolumMode)
                    .put("syncSharedNoaaWeather", sub.syncSharedNoaaWeather))
                .put("mech", org.json.JSONObject()
                    .put("chassis", mech.chassis.name)
                    .put("locale", mech.locale.name)
                    .put("missionType", mech.missionType.name)
                    .put("posX", mech.posX.toDouble()).put("posY", mech.posY.toDouble()).put("posZ", mech.posZ.toDouble())
                    .put("heat01", mech.heat01.toDouble())
                    .put("syncSharedNoaaWeather", mech.syncSharedNoaaWeather)))

            val cadArr = org.json.JSONArray()
            for (tgt in com.senvia.workspace.cad.CadSimHotSwapTarget.values()) {
                val asset = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(tgt) ?: continue
                val objText = runCatching { com.senvia.workspace.cad.SenviaWavefrontObjIo.exportToWavefrontObjString(asset.mesh) }.getOrDefault("")
                if (objText.isBlank()) continue
                cadArr.put(
                    org.json.JSONObject()
                        .put("target", tgt.name)
                        .put("title", asset.title)
                        .put("materialId", asset.material.id)
                        .put("scaleMeters", asset.scaleMeters.toDouble())
                        .put("shellFill01", asset.shellFillFactor01.toDouble())
                        .put("objText", objText),
                )
            }
            put("compiledCadAssets", cadArr)
        }

        val slug = title.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').take(32).ifEmpty { "world_bundle" }
        val outFile = File(scenariosDir(appCtx), "${slug}_${System.currentTimeMillis() / 1000L}$BUNDLE_EXTENSION")
        outFile.writeText(root.toString(2), java.nio.charset.StandardCharsets.UTF_8)
        return outFile
    }

    fun importScenarioBundle(context: Context, file: File): Result<String> = runCatching {
        require(file.isFile && file.length() > 16L) { "Scenario bundle file missing or empty: ${file.name}" }
        val root = org.json.JSONObject(file.readText(java.nio.charset.StandardCharsets.UTF_8))
        val schema = com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(root, "schema", "")
        require(schema.startsWith("senvia.phase4.sim_bundle")) { "Unsupported scenario schema: $schema" }

        val appCtx = context.applicationContext
        val noaa = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
        val sim = com.senvia.workspace.grove.GroveSimulationHub.simulation

        root.optJSONObject("world")?.let { wObj ->
            val sx = wObj.optInt("sectorX", 0)
            val sz = wObj.optInt("sectorZ", 0)
            noaa.sectorSeed = wObj.optInt("sectorSeed", noaa.sectorSeed)
            noaa.applyProceduralSectorToSimulation(sim, sx, sz)
            val sName = com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(wObj, "season", "")
            runCatching {
                if (sName.isNotBlank()) noaa.activeSeason = com.senvia.workspace.grove.GroveSeason.valueOf(sName)
            }
            sim.setDiurnalPhaseExternal(wObj.optDouble("localTimeHours", (sim.diurnalPhase * 24.0f).toDouble()).toFloat() / 24.0f)
            sim.steward.x = wObj.optDouble("stewardX", sim.steward.x.toDouble()).toFloat()
            sim.steward.z = wObj.optDouble("stewardZ", sim.steward.z.toDouble()).toFloat()
        }

        root.optJSONObject("noaaWeather")?.let { nObj ->
            noaa.noaaStationCode = com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(nObj, "station", noaa.noaaStationCode)
            noaa.noaaTempC = nObj.optDouble("tempC", noaa.noaaTempC.toDouble()).toFloat()
            noaa.noaaHumidity01 = nObj.optDouble("humidity01", noaa.noaaHumidity01.toDouble()).toFloat().coerceIn(0f, 1f)
            noaa.noaaWindSpeedMps = nObj.optDouble("windMps", noaa.noaaWindSpeedMps.toDouble()).toFloat().coerceIn(0f, 45f)
            noaa.noaaWindDirDeg = nObj.optDouble("windDirDeg", noaa.noaaWindDirDeg.toDouble()).toFloat()
            noaa.noaaSkySummary = com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(nObj, "skySummary", noaa.noaaSkySummary)
            noaa.dynamicSnowAccumulation01 = nObj.optDouble("snowAccum01", 0.0).toFloat().coerceIn(0f, 1f)
            noaa.synopticCloudFrontCoverage01 = nObj.optDouble("cloudFront01", 0.34).toFloat().coerceIn(0f, 1f)
            noaa.noaaTimelinePlayheadHours = nObj.optDouble("playheadHours", 0.0).toFloat()
            noaa.noaaTimelinePlaybackActive = nObj.optBoolean("playbackActive", false)
            val stormMode = com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(nObj, "stormMode", "")
            runCatching {
                if (stormMode.isNotBlank()) {
                    sim.skyClouds.weatherMode = com.senvia.workspace.grove.GroveWeatherMode.valueOf(stormMode)
                }
            }
        }

        root.optJSONObject("renderConfig")?.let { rc ->
            SenviaSimulatorConfig.setRenderBackend(appCtx, Sim3dRenderBackend.fromKey(com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(rc, "backend", "")))
            SenviaSimulatorConfig.setAntiAliasingMode(appCtx, SimAntiAliasingMode.fromKey(com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(rc, "msaa", "")))
            SenviaSimulatorConfig.setLodPreset(appCtx, SimLodPreset.fromKey(com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(rc, "lod", "")))
            SenviaSimulatorConfig.setTargetFpsPreset(appCtx, SimTargetFpsPreset.fromKey(com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(rc, "targetFps", "")))
            SenviaSimulatorConfig.setPredictorMode(appCtx, SimPredictorMode.fromKey(com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(rc, "predictor", "")))
        }

        root.optJSONObject("sims")?.let { sims ->
            sims.optJSONObject("flight")?.let { fj ->
                val fl = SenviaSimulatorsStudioOverlay.sharedFlightEngine
                synchronized(fl.renderSyncLock) {
                    fl.posX = fj.optDouble("posX", fl.posX.toDouble()).toFloat()
                    fl.posY = fj.optDouble("posY", fl.posY.toDouble()).toFloat().coerceAtLeast(120f)
                    fl.posZ = fj.optDouble("posZ", fl.posZ.toDouble()).toFloat()
                    fl.localClockHours = fj.optDouble("localClockHours", fl.localClockHours.toDouble()).toFloat().coerceIn(0f, 24f)
                    fl.restoreWingIceAccum01(fj.optDouble("wingIceAccum01", 0.0).toFloat())
                    runCatching {
                        val ap = com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(fj, "autopilotMode", "")
                        if (ap.isNotBlank()) fl.autopilotMode = FlightAutopilotMode.valueOf(ap)
                    }
                    fl.setLevelHeadingPose(true, 0.02f, fj.optDouble("airspeedMps", 88.0).toFloat().coerceIn(42f, 260f))
                }
            }
            sims.optJSONObject("driving")?.let { dj ->
                val carSim = SenviaSimulatorsStudioOverlay.sharedTrackCarEngine
                val tp = com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(dj, "trackPreset", "")
                runCatching {
                    if (tp.isNotBlank()) {
                        carSim.seedControlNodesForPreset(com.senvia.workspace.grove.TrackLayoutPreset.valueOf(tp))
                    }
                }
                val wp = com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(dj, "weatherPreset", "")
                runCatching {
                    if (wp.isNotBlank()) carSim.weatherPreset = com.senvia.workspace.grove.TrackWeatherPreset.valueOf(wp)
                }
                carSim.trackWetness01 = dj.optDouble("wetness01", 0.0).toFloat().coerceIn(0f, 1f)
                carSim.trackIceAccum01 = dj.optDouble("iceAccum01", 0.0).toFloat().coerceIn(0f, 1f)
            }
            sims.optJSONObject("space")?.let { spj ->
                val sp = SenviaSimulatorsStudioOverlay.sharedSpaceEngine
                synchronized(sp.renderSyncLock) {
                    val scen = com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(spj, "scenarioId", "VBAR_FINAL")
                    sp.selectScenario(scen)
                    sp.orbitPhaseRad = spj.optDouble("orbitPhaseRad", sp.orbitPhaseRad.toDouble()).toFloat()
                    sp.shuttleAltitudeKm = spj.optDouble("shuttleAltitudeKm", sp.shuttleAltitudeKm.toDouble()).toFloat()
                }
            }
            sims.optJSONObject("undersea")?.let { uj ->
                val sub = SenviaSimulatorsStudioOverlay.sharedUnderwaterEngine
                synchronized(sub.renderSyncLock) {
                    sub.posX = uj.optDouble("posX", sub.posX.toDouble()).toFloat()
                    sub.posY = uj.optDouble("posY", sub.posY.toDouble()).toFloat().coerceIn(-88f, -1.2f)
                    sub.posZ = uj.optDouble("posZ", sub.posZ.toDouble()).toFloat()
                    sub.depthMeters = (-sub.posY).coerceAtLeast(0f)
                    sub.nightBiolumMode = uj.optBoolean("nightBiolumMode", false)
                    sub.syncSharedNoaaWeather = uj.optBoolean("syncSharedNoaaWeather", true)
                }
            }
            sims.optJSONObject("mech")?.let { mj ->
                val mech = SenviaSimulatorsStudioOverlay.sharedMechEngine
                synchronized(mech.renderSyncLock) {
                    runCatching {
                        val loc = com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(mj, "locale", "")
                        if (loc.isNotBlank()) mech.selectLocale(MechCombatLocale.valueOf(loc))
                    }
                    runCatching {
                        val ch = com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(mj, "chassis", "")
                        if (ch.isNotBlank()) mech.selectChassis(MechChassisClass.valueOf(ch), preserveHpFrac = false)
                    }
                    mech.syncSharedNoaaWeather = mj.optBoolean("syncSharedNoaaWeather", true)
                    mech.posX = mj.optDouble("posX", mech.posX.toDouble()).toFloat()
                    mech.posZ = mj.optDouble("posZ", mech.posZ.toDouble()).toFloat()
                    mech.heat01 = mj.optDouble("heat01", 0.08).toFloat().coerceIn(0.04f, 1.0f)
                }
            }
        }

        val cadArr = root.optJSONArray("compiledCadAssets")
        if (cadArr != null) {
            for (i in 0 until cadArr.length()) {
                val cObj = cadArr.optJSONObject(i) ?: continue
                val tgtName = com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(cObj, "target", "")
                val objTxt = com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(cObj, "objText", "")
                if (tgtName.isBlank() || objTxt.isBlank()) continue
                runCatching {
                    val target = com.senvia.workspace.cad.CadSimHotSwapTarget.valueOf(tgtName)
                    val title = com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(cObj, "title", "Imported_CAD")
                    val matId = com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(cObj, "materialId", "mat:6061")
                    val scaleM = cObj.optDouble("scaleMeters", target.defaultScaleMeters.toDouble()).toFloat().coerceIn(0.2f, 40f)
                    val fill01 = cObj.optDouble("shellFill01", target.defaultShellFill01.toDouble()).toFloat().coerceIn(0.05f, 1.0f)
                    val mesh = com.senvia.workspace.cad.SenviaWavefrontObjIo.parseObjText(title, objTxt)
                    val mat = com.senvia.workspace.grove.GroveEngineeringAndMaterialsTables.findMaterialSpec(matId)
                    val compiled = com.senvia.workspace.cad.SenviaCadPhysicsCompiler.compile(mesh, mat, scaleM, fill01)
                    com.senvia.workspace.cad.SenviaGroveObjStudioBridge.deployCompiledAssetToSim(appCtx, target, compiled)
                }
            }
        }

        com.senvia.workspace.webui.SentiaBrainConfig.safeJsonString(root, "activeTab", SenviaSimulatorsStudioOverlay.TAB_FLIGHT)
            .ifBlank { SenviaSimulatorsStudioOverlay.TAB_FLIGHT }
    }

    fun buildWorldContinuityStatusJson(context: Context): org.json.JSONObject {
        val activeTab = SenviaSimulatorsStudioOverlay.currentActiveTab()
        val bundles = listScenarioBundles(context)
        val bArr = org.json.JSONArray()
        for (bf in bundles.take(15)) {
            bArr.put(org.json.JSONObject().put("name", bf.name).put("path", bf.absolutePath).put("sizeBytes", bf.length()))
        }
        val cArr = org.json.JSONArray()
        for (c in SenviaWorldCorridor.values()) {
            cArr.put(org.json.JSONObject().put("id", c.id).put("label", c.label).put("targetTab", c.targetTab).put("summary", c.summary))
        }
        return org.json.JSONObject()
            .put("ok", true)
            .put("schema", BUNDLE_SCHEMA_ID)
            .put("activeTab", activeTab)
            .put("geodetic", currentGeodeticForTab(activeTab).toJson())
            .put("noaaStation", com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.noaaStationCode)
            .put("corridors", cArr)
            .put("savedBundles", bArr)
    }

    fun showWorldContinuityAndBundleDialog(
        activity: android.app.Activity,
        onNavigateTab: ((String) -> Unit)? = null,
    ) {
        if (!com.senvia.workspace.ui.SenviaSafeUi.canShowDialog(activity)) return
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(activity)
        val activeTab = SenviaSimulatorsStudioOverlay.currentActiveTab()
        val coord = currentGeodeticForTab(activeTab)
        val bundles = listScenarioBundles(activity)

        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF051319.toInt())
            val p = (14 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 11.2f; setTextColor(0xFF34D399.toInt())
            text = "🌍 Live WGS-84 Position:\n${coord.formatCompact()}"
            setPadding(0, 0, 0, (8 * d).roundToInt())
        })
        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "Cross-Environment Corridors (Seamless State Handoff):"
            setPadding(0, (4 * d).roundToInt(), 0, (4 * d).roundToInt())
        })

        var dlgRef: AlertDialog? = null
        fun actionBtn(lbl: String, stroke: Int, onTap: () -> Unit): Button = Button(activity).apply {
            typeface = tf; textSize = 10.6f; isAllCaps = false; setTextColor(Color.WHITE)
            text = lbl
            background = SenviaUiChrome.roundedPanel(0xFF0B222B.toInt(), stroke, 10f * d, 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = (5 * d).roundToInt() }
            setOnClickListener { onTap() }
        }

        for (corridor in SenviaWorldCorridor.values()) {
            col.addView(actionBtn(corridor.label, SenviaUiChrome.BORDER_TEAL) {
                val res = executeCorridorTransition(activity, corridor)
                Toast.makeText(activity, res.optString("summary", corridor.label), Toast.LENGTH_SHORT).show()
                dlgRef?.dismiss()
                if (onNavigateTab != null) {
                    onNavigateTab(corridor.targetTab)
                } else {
                    SenviaSimulatorsStudioOverlay.switchActiveTabAndRebuild(activity, corridor.targetTab)
                }
            })
        }

        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "Deterministic Scenario Bundles (${bundles.size} saved in Sims/Scenarios):"
            setPadding(0, (8 * d).roundToInt(), 0, (4 * d).roundToInt())
        })
        col.addView(actionBtn("💾 Export Current World → .senvia.sim.json", 0xFF34D399.toInt()) {
            val out = runCatching { exportScenarioBundle(activity) }.getOrNull()
            Toast.makeText(
                activity,
                if (out != null) "Saved ${out.name}" else "Bundle export failed",
                Toast.LENGTH_LONG,
            ).show()
        })
        col.addView(actionBtn("🔐 Export & Seal Bundle → ARK-64 Optical PNG", SenviaUiChrome.ACCENT_GOLD) {
            val out = runCatching { exportScenarioBundle(activity, "ark64_world_bundle") }.getOrNull()
            dlgRef?.dismiss()
            if (out != null) {
                com.senvia.workspace.crypto.SenviaArk64CryptoStudioOverlay.open(activity, out)
            }
        })
        for (bf in bundles.take(6)) {
            col.addView(actionBtn("📂 Restore ${bf.name}", SenviaUiChrome.PRIMARY_CYAN) {
                importScenarioBundle(activity, bf).onSuccess { restoredTab ->
                    Toast.makeText(activity, "Restored ${bf.name} -> $restoredTab", Toast.LENGTH_SHORT).show()
                    dlgRef?.dismiss()
                    if (onNavigateTab != null) {
                        onNavigateTab(restoredTab)
                    } else {
                        SenviaSimulatorsStudioOverlay.switchActiveTabAndRebuild(activity, restoredTab)
                    }
                }.onFailure { err ->
                    Toast.makeText(activity, "Import error: ${err.message}", Toast.LENGTH_LONG).show()
                }
            })
        }

        val sv = ScrollView(activity).apply { addView(col) }
        val dlg = AlertDialog.Builder(activity)
            .setTitle("🌐 Phase 4 World Continuity & Bundles")
            .setView(sv)
            .setNegativeButton("Close", null)
            .create()
        dlgRef = dlg
        dlg.show()
    }
}

