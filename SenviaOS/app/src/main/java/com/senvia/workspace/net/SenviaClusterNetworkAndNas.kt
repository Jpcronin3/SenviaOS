package com.senvia.workspace.net

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.hardware.SenviaRpiControlEngine
import com.senvia.workspace.ui.SenviaUiChrome
import org.json.JSONObject
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

data class DeterministicIpRole(
    val ip: String,
    val lastOctet: Int,
    val roleCode: String,
    val label: String,
)

data class ClusterNasFileEntry(
    val relPath: String,
    val sizeBytes: Long,
    val sha256Hex: String,
)

/**
 * Deterministic RFC-1918 IP topology interpreter, RFC 1001/1002 NetBIOS NBNS discovery codec,
 * and Automatic Sovereign Cluster NAS vault synchronization (`/sdcard/Senvia/ClusterNAS/`).
 */
object SenviaClusterNetworkAndNas {
    const val DEFAULT_NBNS_PORT = 13700
    const val PRIV_NBNS_PORT = 137
    const val DEFAULT_CLUSTER_NBNS_NAME = "SENVIA-CLUSTER"
    private const val PREFS_NET = "senvia_cluster_netbios_v1"
    private const val KEY_NBNS_NAME = "nbns_node_name"
    private const val KEY_AUTO_NAS = "auto_nas_sync"
    private val ioPool = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "senvia-cluster-nas").apply { isDaemon = true }
    }

    fun interpretDeterministicIp(ip: String): DeterministicIpRole {
        val clean = ip.trim().substringBefore(':').substringBefore('/')
        val parts = clean.split('.')
        val octet = if (parts.size == 4) parts[3].toIntOrNull() ?: -1 else -1
        return when (octet) {
            in 10..19 -> DeterministicIpRole(clean, octet, "MASTER_NAS_COORDINATOR", "Master Coordinator & NAS Vault")
            in 20..29 -> DeterministicIpRole(clean, octet, "DESKTOP_CAD_WORKSTATION", "Desktop / CAD / LLM Workstation")
            in 30..39 -> DeterministicIpRole(clean, octet, "EDGE_GPIO_ROBOTICS", "Edge Raspberry Pi / GPIO PID")
            in 40..49 -> DeterministicIpRole(clean, octet, "LEGACY_COMPANION", "Legacy 32-bit Companion")
            in 50..59 -> DeterministicIpRole(clean, octet, "MOBILE_SENTIA_STYLUS", "Mobile Sentia / Stylus Node")
            else -> DeterministicIpRole(clean, octet, "DYNAMIC_DHCP_PEER", "Dynamic DHCP Peer")
        }
    }

    fun recommendDeterministicIp(target: String, subnetPrefix: String = "192.168.1", slot: Int = 0): String {
        val base = when {
            target.contains("macmini") || target.contains("nas") -> 10
            target.contains("desktop") || target.contains("l64") || target.contains("x86_64") -> 20
            target.contains("rpi") || target.contains("gpio") -> 30
            target.contains("lhpup") || target.contains("i686") || target.contains("503") -> 40
            target.contains("android") || target.contains("mobile") -> 50
            else -> 25
        }
        return "$subnetPrefix.${base + slot.coerceIn(0, 9)}"
    }

    fun deterministicSubnetCandidates(localIp: String): List<String> {
        val parts = localIp.trim().split('.')
        if (parts.size != 4) return emptyList()
        val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
        return (10..59).map { "$prefix.$it:${SenviaClusterMeshEngine.DEFAULT_HTTP_PORT}" }
            .filter { !it.startsWith("$localIp:") }
    }

    // --- RFC 1001 / 1002 NetBIOS First-Level Encoding (32-byte nibble wire format) ---

    fun encodeRfc1002Name(rawName: String, suffix: Int = 0x20): ByteArray {
        val clean = rawName.uppercase(Locale.US).replace(Regex("[^A-Z0-9-]"), "").take(15).padEnd(15, ' ')
        val padded = ByteArray(16) { i -> if (i < 15) clean[i].code.toByte() else (suffix and 0xFF).toByte() }
        val out = ByteArray(32)
        for (i in 0 until 16) {
            val v = padded[i].toInt() and 0xFF
            out[i * 2] = ('A'.code + ((v ushr 4) and 0x0F)).toByte()
            out[i * 2 + 1] = ('A'.code + (v and 0x0F)).toByte()
        }
        return out
    }

    fun decodeRfc1002Name(encoded: ByteArray): Pair<String, Int>? {
        if (encoded.size != 32) return null
        val raw = ByteArray(16)
        for (i in 0 until 16) {
            val hi = (encoded[i * 2].toInt() and 0xFF) - 'A'.code
            val lo = (encoded[i * 2 + 1].toInt() and 0xFF) - 'A'.code
            if (hi !in 0..15 || lo !in 0..15) return null
            raw[i] = ((hi shl 4) or lo).toByte()
        }
        val name = String(raw, 0, 15, StandardCharsets.US_ASCII).trimEnd(' ')
        return name to (raw[15].toInt() and 0xFF)
    }

    fun buildNbnsQuery(name: String = DEFAULT_CLUSTER_NBNS_NAME, txId: Int = 0x5E7A): ByteArray {
        val enc = encodeRfc1002Name(name, 0x20)
        val out = ByteArray(12 + 1 + 32 + 1 + 4)
        out[0] = ((txId ushr 8) and 0xFF).toByte()
        out[1] = (txId and 0xFF).toByte()
        out[2] = 0x01; out[3] = 0x10 // Flags: Recursion desired + Broadcast
        out[4] = 0x00; out[5] = 0x01 // QDCOUNT = 1
        out[12] = 32
        System.arraycopy(enc, 0, out, 13, 32)
        out[45] = 0 // end label
        out[46] = 0x00; out[47] = 0x20 // QTYPE = NB
        out[48] = 0x00; out[49] = 0x01 // QCLASS = IN
        return out
    }

    fun parseNbnsResponseIp(packet: ByteArray): String? {
        if (packet.size < 62) return null
        val flags = ((packet[2].toInt() and 0xFF) shl 8) or (packet[3].toInt() and 0xFF)
        if ((flags and 0x8000) == 0) return null // Not a response
        // Simple NBNS single-question/single-answer A-record parse
        var pos = 12
        if (pos >= packet.size || packet[pos].toInt() != 32) return null
        pos += 34 // len(1) + name(32) + null(1)
        pos += 4 // QTYPE + QCLASS
        if (pos + 12 > packet.size) return null
        // Skip compressed pointer (0xC0 0x0C) or full label
        val tag = packet[pos].toInt() and 0xFF
        pos += if ((tag and 0xC0) == 0xC0) 2 else 34
        if (pos + 16 > packet.size) return null
        val rdLen = ((packet[pos + 8].toInt() and 0xFF) shl 8) or (packet[pos + 9].toInt() and 0xFF)
        if (rdLen < 6 || pos + 10 + rdLen > packet.size) return null
        // NB_FLAGS (2 bytes) followed by 4-byte IPv4
        val b0 = packet[pos + 12].toInt() and 0xFF
        val b1 = packet[pos + 13].toInt() and 0xFF
        val b2 = packet[pos + 14].toInt() and 0xFF
        val b3 = packet[pos + 15].toInt() and 0xFF
        val ip = "$b0.$b1.$b2.$b3"
        return if (SenviaClusterMeshEngine.isStrictLanOrLoopback(ip)) ip else null
    }

    fun sendNbnsDiscoveryProbes(timeoutMs: Int = 450): List<String> {
        val found = HashSet<String>()
        val query = buildNbnsQuery()
        for (port in intArrayOf(DEFAULT_NBNS_PORT, PRIV_NBNS_PORT)) {
            runCatching {
                DatagramSocket().use { sock ->
                    sock.broadcast = true
                    sock.soTimeout = timeoutMs
                    val bcast = InetAddress.getByName("255.255.255.255")
                    sock.send(DatagramPacket(query, query.size, bcast, port))
                    val buf = ByteArray(512)
                    val endAt = System.currentTimeMillis() + timeoutMs
                    while (System.currentTimeMillis() < endAt) {
                        val pkt = DatagramPacket(buf, buf.size)
                        runCatching { sock.receive(pkt) }.getOrNull() ?: break
                        val ip = parseNbnsResponseIp(pkt.data.copyOf(pkt.length))
                        if (ip != null) found.add("$ip:${SenviaClusterMeshEngine.DEFAULT_HTTP_PORT}")
                    }
                }
            }
        }
        return found.toList()
    }

    fun localNasDir(context: Context): File =
        File(AndroidWorkspaceStorage(context).sharedRoot(), "ClusterNAS").apply { mkdirs() }

    private fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { inp ->
            val buf = ByteArray(8192)
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        val d = md.digest()
        return buildString(d.size * 2) { for (b in d) append(String.format(Locale.US, "%02x", b.toInt() and 0xFF)) }
    }

    fun syncNasVaultAsync(
        context: Context,
        roster: List<ClusterNodeInfo>,
        onDone: (String) -> Unit,
    ) {
        val coord = roster.firstOrNull { !it.isSelf && interpretDeterministicIp(it.hostPort).roleCode == "MASTER_NAS_COORDINATOR" }
            ?: roster.firstOrNull { !it.isSelf }
        if (coord == null) {
            val localCount = localNasDir(context).listFiles()?.count { it.isFile } ?: 0
            onDone("NAS Vault ready locally ($localCount file(s)). Join a Linux coordinator to sync.")
            return
        }
        ioPool.execute {
            val dir = localNasDir(context)
            var pushed = 0; var pulled = 0
            val errMsg = runCatching {
                val listPath = "/api/cluster/nas/list"
                val listConn = (URL("http://${coord.hostPort}$listPath").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"; connectTimeout = 3000; readTimeout = 4000
                    setRequestProperty("X-Senvia-Edge-Auth", SenviaClusterMeshEngine.computeEdgeV1Sig(SenviaRpiControlEngine.edgeSharedSecretToken, "GET:$listPath"))
                }
                val listText = listConn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                listConn.disconnect()
                val arr = JSONObject(listText).optJSONArray("files") ?: org.json.JSONArray()
                val remoteMap = HashMap<String, String>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val p = o.optString("path")
                    if (p.isNotBlank() && !p.contains("..")) remoteMap[p] = o.optString("sha256")
                }
                // Push local files missing or differing on remote coordinator
                val localFiles = dir.listFiles()?.filter { it.isFile && it.length() <= 16L * 1024L * 1024L }.orEmpty()
                for (lf in localFiles) {
                    val sha = sha256File(lf)
                    if (remoteMap[lf.name] == sha) continue
                    val encName = URLEncoder.encode(lf.name, "UTF-8")
                    val putPath = "/api/cluster/nas/put"
                    val conn = (URL("http://${coord.hostPort}$putPath?path=$encName").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"; doOutput = true; connectTimeout = 4000; readTimeout = 10000
                        setRequestProperty("Content-Type", "application/octet-stream")
                        setRequestProperty("X-Senvia-Edge-Auth", SenviaClusterMeshEngine.computeEdgeV1Sig(SenviaRpiControlEngine.edgeSharedSecretToken, "POST:$putPath"))
                    }
                    lf.inputStream().use { inp -> conn.outputStream.use { out -> inp.copyTo(out) } }
                    if (conn.responseCode in 200..299) pushed++
                    conn.disconnect()
                }
                // Pull remote files missing locally
                for ((rPath, rSha) in remoteMap) {
                    val safeName = File(rPath).name
                    if (safeName != rPath) continue
                    val dst = File(dir, safeName)
                    if (dst.isFile && sha256File(dst) == rSha) continue
                    val encName = URLEncoder.encode(safeName, "UTF-8")
                    val getPath = "/api/cluster/nas/get"
                    val conn = (URL("http://${coord.hostPort}$getPath?path=$encName").openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"; connectTimeout = 4000; readTimeout = 10000
                        setRequestProperty("X-Senvia-Edge-Auth", SenviaClusterMeshEngine.computeEdgeV1Sig(SenviaRpiControlEngine.edgeSharedSecretToken, "GET:$getPath"))
                    }
                    if (conn.responseCode in 200..299) {
                        val tmp = File(dir, "$safeName.tmp")
                        conn.inputStream.use { inp -> tmp.outputStream().use { out -> inp.copyTo(out) } }
                        if (rSha.isBlank() || sha256File(tmp).equals(rSha, ignoreCase = true)) {
                            tmp.renameTo(dst)
                            pulled++
                        } else {
                            tmp.delete()
                        }
                    }
                    conn.disconnect()
                }
            }.exceptionOrNull()?.message

            val msg = if (errMsg != null) "NAS sync warning (${coord.nodeId}): $errMsg"
            else "🗄 NAS Vault synced ↔ ${coord.nodeId} (pushed $pushed, pulled $pulled)"
            android.os.Handler(android.os.Looper.getMainLooper()).post { onDone(msg) }
        }
    }

    fun showClusterConfigAndNetbiosDialog(
        activity: Activity,
        tf: Typeface,
        onRefresh: (String) -> Unit,
    ) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val self = SenviaClusterMeshEngine.localNodeInfo()
        val role = interpretDeterministicIp(self.hostPort)
        val prefs = activity.getSharedPreferences(PREFS_NET, Context.MODE_PRIVATE)
        val savedName = prefs.getString(KEY_NBNS_NAME, DEFAULT_CLUSTER_NBNS_NAME).orEmpty()

        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = (14 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = buildString {
                appendLine("Self Node: ${self.nodeId} (${self.hostPort})")
                appendLine("Detected Role: ${role.label} [${role.roleCode}]")
                appendLine("Suggested Static IP: ${recommendDeterministicIp("android-arm64")}")
                appendLine("Topology Bands: .10-19 NAS/Coord • .20-29 CAD/LLM • .30-39 RPi GPIO • .40-49 Legacy • .50-59 Mobile")
                appendLine("RFC 1002 NBNS Ports: UDP :$DEFAULT_NBNS_PORT (unpriv) + :$PRIV_NBNS_PORT")
                appendLine("Local NAS Vault: ${localNasDir(activity).absolutePath}")
            }
        })
        val nbnsInput = EditText(activity).apply {
            typeface = Typeface.MONOSPACE; textSize = 10.8f
            hint = "NetBIOS Cluster Name (<=15 chars)"
            setText(savedName)
            setTextColor(SenviaUiChrome.TEXT_ICE)
        }
        col.addView(nbnsInput)
        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 9.4f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            val encHex = encodeRfc1002Name(savedName.ifBlank { DEFAULT_CLUSTER_NBNS_NAME }).toString(StandardCharsets.US_ASCII)
            text = "RFC 1002 32-Byte Wire Tag: $encHex"
        })

        AlertDialog.Builder(activity)
            .setTitle("⚙ Cluster Topology, NetBIOS & NAS Config")
            .setView(ScrollView(activity).apply { addView(col) })
            .setPositiveButton("Save & NBNS Scan") { _, _ ->
                val clean = nbnsInput.text?.toString()?.trim()?.uppercase(Locale.US)?.take(15).orEmpty().ifBlank { DEFAULT_CLUSTER_NBNS_NAME }
                prefs.edit().putString(KEY_NBNS_NAME, clean).putBoolean(KEY_AUTO_NAS, true).apply()
                onRefresh("Saved NetBIOS '$clean' — running NBNS + .10..59 deterministic scan")
                Toast.makeText(activity, "NetBIOS cluster tag saved: $clean", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Sync NAS Now") { _, _ ->
                syncNasVaultAsync(activity, SenviaClusterMeshEngine.activeRoster()) { msg ->
                    onRefresh(msg)
                    Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }
}
