package com.senvia.workspace.firewall

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.TrafficStats
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import com.senvia.workspace.net.SenviaClusterMeshEngine
import com.senvia.workspace.terminal.SenviaLocalShellServer
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

enum class NetworkTrafficType(val id: String, val badge: String, val sortRank: Int) {
    RESTRICTED_HAZARD("restricted_hazard", "⚠ Restricted/Hazard", 1),
    LOOPBACK_IPC("loopback_ipc", "🔄 Local Loopback IPC", 2),
    LAN_CLUSTER_MESH("lan_cluster_mesh", "🖧 LAN & Cluster Mesh", 3),
    DNS_NAME_RESOLUTION("dns_resolver", "🧭 DNS / DoT / DoH", 4),
    TLS_HTTPS_API("tls_https", "🔒 TLS / HTTPS", 5),
    QUIC_REALTIME_MEDIA("quic_media", "⚡ QUIC / UDP Media", 6),
    SSH_REMOTE_ADMIN("ssh_admin", "🔐 SSH / Admin", 7),
    CLEARTEXT_HTTP("cleartext_http", "🌐 Cleartext HTTP", 8),
    TIME_AND_INFRA("time_infra", "⏱ NTP / Infra", 9),
    PUSH_MESSAGING("push_sync", "📨 Push & Sync", 10),
    EPHEMERAL_OTHER("ephemeral_other", "📡 Ephemeral Socket", 11);

    companion object {
        fun fromId(raw: String?): NetworkTrafficType? =
            values().firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) }
    }
}

data class DeterministicPurposeInquiry(
    val trafficType: NetworkTrafficType,
    val serviceName: String,
    val inferredPurpose: String,
    val softwareRationale: String,
    val riskScore0to100: Int,
)

data class PacketInspectionHint(
    val ipVersion: Int,
    val protocol: String,
    val srcPort: Int,
    val dstPort: Int,
    val tcpFlags: String,
    val payloadHint: String,
    val purposeNote: String,
)

data class WhoisRecord(
    val ipKey: String,
    val cidr: String,
    val orgName: String,
    val asn: String,
    val country: String,
    val netName: String,
    val source: String,
    val rawExcerpt: String,
    val fetchedAtMs: Long,
)

data class TrackedNetworkFlow(
    val flowKey: String,
    val packageName: String,
    val appLabel: String,
    val isSystem: Boolean,
    val protocol: String,
    val localEp: String,
    val remoteIp: String,
    val remotePort: Int,
    val trafficType: NetworkTrafficType,
    val socketState: String,
    val guardStatus: String,
    val whoisOrg: String,
    val whoisAsn: String,
    val purpose: String,
    val rationale: String,
    val riskScore: Int,
    val hitCount: Long,
    val blockedPackets: Long,
    val blockedBytes: Long,
    val uidRxBytes: Long,
    val uidTxBytes: Long,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val lastInspectNote: String,
)

data class PacketInspectionEntry(
    val id: Long,
    val tsMs: Long,
    val flowKey: String,
    val packageName: String,
    val protocol: String,
    val dstEp: String,
    val pktLen: Int,
    val flagsOrHint: String,
    val payloadHint: String,
    val purposeNote: String,
)

/**
 * Sovereign SQLite Network Intelligence Tracker, Deterministic Purpose Inquiry,
 * Occasional Packet Inspector & Offline/Live `:43` WHOIS Collector (`v1.8.5`).
 *
 * 100% software-based and LLM-independent so network awareness runs calmly at minimal CPU.
 */
object SenviaNetworkSqlAndWhoisEngine {
    private const val DB_NAME = "senvia_network_intel.db"
    private const val DB_VERSION = 1
    private const val PREFS_UI = "senvia_ui_prefs"
    private const val KEY_AUTO_POLL_SEC = "senvia_net_sql_auto_poll_sec"
    private const val WHOIS_TTL_MS = 7L * 24L * 3600L * 1000L
    private const val DEEP_INSPECT_FLOW_INTERVAL_MS = 45_000L
    private const val MAX_FLOWS = 2500
    private const val MAX_INSPECTIONS = 400

    private val restrictedPortSet = setOf(21, 23, 135, 137, 139, 445, 1433, 3389, 4444, 5555, 6667, 31337)
    private val lastDeepInspectByFlow = ConcurrentHashMap<String, Long>()
    private val pendingBlockedPkts = ConcurrentHashMap<String, AtomicLong>()
    private val pendingBlockedBytes = ConcurrentHashMap<String, AtomicLong>()
    private val lastFlushMs = AtomicLong(0L)

    @Volatile private var sqlHelper: SqlHelper? = null
    @Volatile private var bgThread: HandlerThread? = null
    @Volatile private var bgHandler: Handler? = null
    @Volatile private var autoPollRunnable: Runnable? = null
    @Volatile private var lastPollSignature: Int = 0
    @Volatile private var backoffMultiplier: Int = 1

    private class SqlHelper(context: Context) : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {
        override fun onConfigure(db: SQLiteDatabase) {
            super.onConfigure(db)
            runCatching { db.enableWriteAheadLogging() }
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS network_flows (
                    flow_key TEXT PRIMARY KEY,
                    package_name TEXT NOT NULL,
                    app_label TEXT NOT NULL,
                    is_system INTEGER NOT NULL,
                    protocol TEXT NOT NULL,
                    local_ep TEXT NOT NULL,
                    remote_ip TEXT NOT NULL,
                    remote_port INTEGER NOT NULL,
                    traffic_type TEXT NOT NULL,
                    sort_rank INTEGER NOT NULL,
                    socket_state TEXT NOT NULL,
                    guard_status TEXT NOT NULL,
                    whois_org TEXT NOT NULL,
                    whois_asn TEXT NOT NULL,
                    purpose TEXT NOT NULL,
                    rationale TEXT NOT NULL,
                    risk_score INTEGER NOT NULL,
                    hit_count INTEGER NOT NULL,
                    blocked_packets INTEGER NOT NULL,
                    blocked_bytes INTEGER NOT NULL,
                    uid_rx_bytes INTEGER NOT NULL,
                    uid_tx_bytes INTEGER NOT NULL,
                    first_seen_ms INTEGER NOT NULL,
                    last_seen_ms INTEGER NOT NULL,
                    last_inspect_note TEXT NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_flows_rank_time ON network_flows(sort_rank ASC, last_seen_ms DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_flows_type ON network_flows(traffic_type)")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS whois_cache (
                    ip_key TEXT PRIMARY KEY,
                    cidr TEXT NOT NULL,
                    org_name TEXT NOT NULL,
                    asn TEXT NOT NULL,
                    country TEXT NOT NULL,
                    net_name TEXT NOT NULL,
                    source TEXT NOT NULL,
                    raw_excerpt TEXT NOT NULL,
                    fetched_at_ms INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS packet_inspections (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    ts_ms INTEGER NOT NULL,
                    flow_key TEXT NOT NULL,
                    package_name TEXT NOT NULL,
                    protocol TEXT NOT NULL,
                    dst_ep TEXT NOT NULL,
                    pkt_len INTEGER NOT NULL,
                    flags_or_hint TEXT NOT NULL,
                    payload_hint TEXT NOT NULL,
                    purpose_note TEXT NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_pkt_ts ON packet_inspections(ts_ms DESC)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    private fun db(context: Context): SQLiteDatabase {
        val h = sqlHelper ?: synchronized(this) {
            sqlHelper ?: SqlHelper(context).also { sqlHelper = it }
        }
        return h.writableDatabase
    }

    private fun ensureBgHandler(): Handler {
        val cur = bgHandler
        if (cur != null) return cur
        synchronized(this) {
            val t = bgThread ?: HandlerThread("senvia-net-sql", Process.THREAD_PRIORITY_BACKGROUND).apply {
                isDaemon = true
                start()
            }.also { bgThread = it }
            return Handler(t.looper).also { bgHandler = it }
        }
    }

    private fun extractIpHost(endpoint: String): String {
        val s = endpoint.trim()
        if (s.startsWith("[") && s.contains("]")) {
            return s.substring(1, s.indexOf(']')).trim()
        }
        val colonIdx = s.lastIndexOf(':')
        return if (colonIdx > 0 && s.count { it == ':' } == 1) s.substring(0, colonIdx).trim() else s
    }

    private fun isLoopbackIp(ip: String): Boolean =
        ip == "127.0.0.1" || ip == "::1" || ip.startsWith("127.") || ip.equals("localhost", true)

    private fun isPrivateLanIp(ip: String): Boolean {
        val p = ip.split('.')
        if (p.size != 4) return false
        val o0 = p[0].toIntOrNull() ?: return false
        val o1 = p[1].toIntOrNull() ?: return false
        return o0 == 10 || (o0 == 172 && o1 in 16..31) || (o0 == 192 && o1 == 168) || (o0 == 169 && o1 == 254)
    }

    /** Pure-Kotlin LLM-independent traffic classification & deterministic purpose inquiry. */
    fun classifyTrafficAndInquirePurpose(
        pkg: String,
        isSystemApp: Boolean,
        protocol: String,
        localEp: String,
        remoteIp: String,
        remotePort: Int,
        socketState: String,
        guardStatus: String,
        whoisOrg: String = "",
    ): DeterministicPurposeInquiry {
        val proto = protocol.trim().uppercase(Locale.US)
        val ip = extractIpHost(remoteIp)
        val orgTag = if (whoisOrg.isNotBlank()) " via $whoisOrg" else ""
        val blockedOrRestricted = guardStatus.contains("RESTRICT", true) ||
            guardStatus.contains("BLOCK", true) ||
            guardStatus.contains("DENY", true)

        return when {
            remotePort in restrictedPortSet || blockedOrRestricted -> {
                val whyPort = if (remotePort in restrictedPortSet) "Port $remotePort is on the high-risk/legacy containment list."
                else "Guard marked this flow '$guardStatus'."
                DeterministicPurposeInquiry(
                    trafficType = NetworkTrafficType.RESTRICTED_HAZARD,
                    serviceName = if (remotePort in restrictedPortSet) "Restricted Port :$remotePort" else "Guard Restricted Flow",
                    inferredPurpose = "Blocked or flagged socket ($proto :$remotePort)$orgTag",
                    softwareRationale = "$whyPort App='$pkg' (sys=$isSystemApp), state=$socketState. Inspect before allowing.",
                    riskScore0to100 = if (remotePort in restrictedPortSet) 88 else 72,
                )
            }
            isLoopbackIp(ip) || (socketState.equals("LISTEN", true) && isLoopbackIp(extractIpHost(localEp))) -> {
                val (svc, desc) = when (remotePort.takeIf { it > 0 } ?: localEp.substringAfterLast(':').toIntOrNull() ?: 0) {
                    8022, 8023, 8024 -> "Senvia Local Shell" to "Zero-crypto loopback terminal IPC bridge"
                    8088 -> "Local LLM Server" to "On-device GGUF llama-server completion endpoint"
                    else -> "Loopback IPC" to "Local host inter-process communication"
                }
                DeterministicPurposeInquiry(
                    trafficType = NetworkTrafficType.LOOPBACK_IPC,
                    serviceName = svc,
                    inferredPurpose = "$desc (stays inside device)",
                    softwareRationale = "Traffic stays on 127.0.0.1/::1 loopback with zero external exposure. App='$pkg'.",
                    riskScore0to100 = 5,
                )
            }
            isPrivateLanIp(ip) || remotePort in setOf(8105, 17425, 5353) -> {
                val (svc, desc) = when (remotePort) {
                    8105 -> "Cluster Mesh HTTP" to "SenviaOS LAN compute cluster coordinator"
                    17425 -> "Cluster Mesh Beacon" to "Private RFC-1918 UDP peer discovery"
                    5353 -> "mDNS / Bonjour" to "Local subnet hostname/service discovery"
                    else -> "Private LAN" to "Local RFC-1918 network peer$orgTag"
                }
                DeterministicPurposeInquiry(
                    trafficType = NetworkTrafficType.LAN_CLUSTER_MESH,
                    serviceName = svc,
                    inferredPurpose = desc,
                    softwareRationale = "Scoped to private LAN/link-local subnet ($ip:$remotePort). Verify peer trust under Guard posture.",
                    riskScore0to100 = if (remotePort in setOf(8105, 17425, 5353)) 18 else 32,
                )
            }
            remotePort == 53 || remotePort == 853 -> DeterministicPurposeInquiry(
                trafficType = NetworkTrafficType.DNS_NAME_RESOLUTION,
                serviceName = if (remotePort == 853) "DNS-over-TLS (DoT)" else "DNS Resolver",
                inferredPurpose = "Domain name -> IP lookup$orgTag",
                softwareRationale = "Port $remotePort/$proto resolves hostnames prior to app connections. Unencrypted :53 exposes queried names.",
                riskScore0to100 = if (remotePort == 853) 14 else 28,
            )
            proto.startsWith("UDP") && remotePort in setOf(443, 3478, 19302) -> DeterministicPurposeInquiry(
                trafficType = NetworkTrafficType.QUIC_REALTIME_MEDIA,
                serviceName = if (remotePort == 443) "QUIC / HTTP3" else "STUN / WebRTC",
                inferredPurpose = "Encrypted low-latency UDP stream or HTTP/3$orgTag",
                softwareRationale = "UDP :$remotePort carries multiplexed QUIC/WebRTC media or API frames. Check org & app need.",
                riskScore0to100 = if (isSystemApp) 24 else 38,
            )
            remotePort == 443 || remotePort == 8443 -> DeterministicPurposeInquiry(
                trafficType = NetworkTrafficType.TLS_HTTPS_API,
                serviceName = "HTTPS / TLS",
                inferredPurpose = "Encrypted web, cloud API, or sync channel$orgTag",
                softwareRationale = "Standard TCP :$remotePort TLS transport. App='$pkg' (sys=$isSystemApp). Verify WHOIS org matches app owner.",
                riskScore0to100 = if (isSystemApp) 20 else 36,
            )
            remotePort == 22 || remotePort == 2222 -> DeterministicPurposeInquiry(
                trafficType = NetworkTrafficType.SSH_REMOTE_ADMIN,
                serviceName = "SSH Remote Shell",
                inferredPurpose = "Encrypted remote terminal or Git-over-SSH$orgTag",
                softwareRationale = "Port :$remotePort grants remote shell/file access. Ensure intentional host key & user.",
                riskScore0to100 = 48,
            )
            remotePort in setOf(80, 8080, 8000) -> DeterministicPurposeInquiry(
                trafficType = NetworkTrafficType.CLEARTEXT_HTTP,
                serviceName = "Cleartext HTTP",
                inferredPurpose = "Unencrypted web/local API request$orgTag",
                softwareRationale = "Plaintext port :$remotePort lacks TLS confidentiality/integrity; inspect Host header if unexpected.",
                riskScore0to100 = 64,
            )
            remotePort == 123 -> DeterministicPurposeInquiry(
                trafficType = NetworkTrafficType.TIME_AND_INFRA,
                serviceName = "NTP Time Sync",
                inferredPurpose = "System clock synchronization$orgTag",
                softwareRationale = "Standard UDP :123 keeps TLS/ephemeris timestamps accurate.",
                riskScore0to100 = 10,
            )
            remotePort in 5228..5230 || remotePort in setOf(993, 587, 465) -> DeterministicPurposeInquiry(
                trafficType = NetworkTrafficType.PUSH_MESSAGING,
                serviceName = if (remotePort in 5228..5230) "Push Channel (FCM)" else "Encrypted Mail",
                inferredPurpose = "Persistent push notification or email transport$orgTag",
                softwareRationale = "Maintains low-rate keepalive socket for incoming alerts/messages ($proto :$remotePort).",
                riskScore0to100 = if (isSystemApp) 22 else 34,
            )
            else -> DeterministicPurposeInquiry(
                trafficType = NetworkTrafficType.EPHEMERAL_OTHER,
                serviceName = "$proto :$remotePort",
                inferredPurpose = "Unclassified $proto endpoint ($ip:$remotePort)$orgTag",
                softwareRationale = "Port :$remotePort is outside standard service profiles. Run WHOIS or occasional packet inspection.",
                riskScore0to100 = if (isSystemApp) 30 else 52,
            )
        }
    }

    /** Pure-Kotlin IPv4/IPv6 + TCP/UDP header parser & capped safe L7 metadata extractor. */
    fun inspectPacketHeaderAndOccasionalPayload(pkt: ByteArray, len: Int): PacketInspectionHint? {
        if (len < 20 || pkt.isEmpty()) return null
        val safeLen = min(len, pkt.size)
        val version = (pkt[0].toInt() ushr 4) and 0x0F
        val protoNum: Int
        val l4Off: Int
        if (version == 4 && safeLen >= 28) {
            val ihl = (pkt[0].toInt() and 0x0F) * 4
            if (ihl < 20 || safeLen < ihl + 8) return null
            protoNum = pkt[9].toInt() and 0xFF
            l4Off = ihl
        } else if (version == 6 && safeLen >= 48) {
            protoNum = pkt[6].toInt() and 0xFF
            l4Off = 40
        } else {
            return null
        }

        val protoName = when (protoNum) {
            6 -> "TCP"
            17 -> "UDP"
            else -> return null
        }
        val srcPort = ((pkt[l4Off].toInt() and 0xFF) shl 8) or (pkt[l4Off + 1].toInt() and 0xFF)
        val dstPort = ((pkt[l4Off + 2].toInt() and 0xFF) shl 8) or (pkt[l4Off + 3].toInt() and 0xFF)

        val tcpFlags: String
        val payloadOff: Int
        if (protoNum == 6) {
            if (safeLen < l4Off + 20) return null
            val dataOff = ((pkt[l4Off + 12].toInt() ushr 4) and 0x0F) * 4
            if (dataOff < 20) return null
            val f = pkt[l4Off + 13].toInt() and 0xFF
            val flags = ArrayList<String>(5)
            if ((f and 0x02) != 0) flags.add("SYN")
            if ((f and 0x10) != 0) flags.add("ACK")
            if ((f and 0x08) != 0) flags.add("PSH")
            if ((f and 0x01) != 0) flags.add("FIN")
            if ((f and 0x04) != 0) flags.add("RST")
            tcpFlags = if (flags.isEmpty()) "TCP_NONE" else flags.joinToString("+")
            payloadOff = l4Off + dataOff
        } else {
            val udpLen = ((pkt[l4Off + 4].toInt() and 0xFF) shl 8) or (pkt[l4Off + 5].toInt() and 0xFF)
            tcpFlags = "UDP_LEN=$udpLen"
            payloadOff = l4Off + 8
        }

        val payloadLen = (safeLen - payloadOff).coerceAtLeast(0).coerceAtMost(256)
        var payloadHint = "header-only (${payloadLen}B)"
        var purposeNote = "Transport metadata only"
        if (payloadLen >= 4) {
            val b0 = pkt[payloadOff].toInt() and 0xFF
            val b1 = pkt[payloadOff + 1].toInt() and 0xFF
            if (protoNum == 6 && b0 == 0x16 && b1 == 0x03) {
                val sni = extractTlsClientHelloSni(pkt, payloadOff, payloadOff + payloadLen)
                payloadHint = if (sni.isNotEmpty()) "TLS ClientHello SNI=$sni" else "TLS Handshake v3.$b1"
                purposeNote = "Encrypted TLS session initiation"
            } else if (protoNum == 17 && (dstPort == 53 || srcPort == 53) && payloadLen >= 13) {
                val qname = extractDnsQName(pkt, payloadOff + 12, payloadOff + payloadLen)
                payloadHint = if (qname.isNotEmpty()) "DNS QNAME=$qname" else "DNS datagram"
                purposeNote = "Domain name resolution query"
            } else {
                val ascii = String(pkt, payloadOff, payloadLen, StandardCharsets.ISO_8859_1)
                when {
                    ascii.startsWith("GET ") || ascii.startsWith("POST ") || ascii.startsWith("HEAD ") || ascii.startsWith("PUT ") || ascii.startsWith("HTTP/1.") -> {
                        val firstLine = ascii.substringBefore('\r').substringBefore('\n').take(48)
                        val hostIdx = ascii.indexOf("Host:", ignoreCase = true)
                        val host = if (hostIdx >= 0) ascii.substring(hostIdx + 5).substringBefore('\r').substringBefore('\n').trim().take(48) else ""
                        payloadHint = if (host.isNotEmpty()) "HTTP '$firstLine' Host=$host" else "HTTP '$firstLine'"
                        purposeNote = "Cleartext HTTP request/response"
                    }
                    ascii.startsWith("SSH-2.0-") || ascii.startsWith("SSH-1.") -> {
                        payloadHint = "SSH banner=${ascii.substringBefore('\r').substringBefore('\n').take(40)}"
                        purposeNote = "SSH protocol handshake"
                    }
                }
            }
        }
        return PacketInspectionHint(version, protoName, srcPort, dstPort, tcpFlags, payloadHint, purposeNote)
    }

    private fun extractDnsQName(buf: ByteArray, start: Int, end: Int): String {
        val sb = StringBuilder()
        var idx = start
        var labels = 0
        while (idx < end && labels < 12) {
            val l = buf[idx].toInt() and 0xFF
            if (l == 0 || l > 63 || idx + 1 + l > end) break
            if (sb.isNotEmpty()) sb.append('.')
            for (k in 0 until l) {
                val ch = buf[idx + 1 + k].toInt() and 0xFF
                if (ch in 33..126) sb.append(ch.toChar()) else return ""
            }
            idx += 1 + l
            labels++
        }
        return sb.toString().take(96)
    }

    private fun extractTlsClientHelloSni(buf: ByteArray, start: Int, end: Int): String {
        var i = start + 5 // TLS record hdr
        if (i + 38 >= end || (buf[i].toInt() and 0xFF) != 0x01) return ""
        i += 38 // handshake hdr(4) + ver(2) + random(32)
        if (i >= end) return ""
        val sidLen = buf[i].toInt() and 0xFF
        i += 1 + sidLen
        if (i + 2 > end) return ""
        val csLen = ((buf[i].toInt() and 0xFF) shl 8) or (buf[i + 1].toInt() and 0xFF)
        i += 2 + csLen
        if (i >= end) return ""
        val cmLen = buf[i].toInt() and 0xFF
        i += 1 + cmLen
        if (i + 2 > end) return ""
        val extEnd = min(end, i + 2 + (((buf[i].toInt() and 0xFF) shl 8) or (buf[i + 1].toInt() and 0xFF)))
        i += 2
        while (i + 4 <= extEnd) {
            val eType = ((buf[i].toInt() and 0xFF) shl 8) or (buf[i + 1].toInt() and 0xFF)
            val eLen = ((buf[i + 2].toInt() and 0xFF) shl 8) or (buf[i + 3].toInt() and 0xFF)
            i += 4
            if (eType == 0x0000 && i + 5 <= extEnd && i + eLen <= extEnd) {
                val nType = buf[i + 2].toInt() and 0xFF
                val nLen = ((buf[i + 3].toInt() and 0xFF) shl 8) or (buf[i + 4].toInt() and 0xFF)
                if (nType == 0 && i + 5 + nLen <= extEnd) {
                    val out = StringBuilder(nLen)
                    for (k in 0 until nLen) {
                        val c = buf[i + 5 + k].toInt() and 0xFF
                        if (c in 45..122) out.append(c.toChar())
                    }
                    return out.toString().take(96)
                }
            }
            i += eLen
        }
        return ""
    }

    /** Pure-Kotlin offline CIDR & well-known autonomous-system seed lookup (zero network cost). */
    fun lookupOfflineWhoisSeed(ipLiteral: String): WhoisRecord? {
        val ip = extractIpHost(ipLiteral)
        if (ip.isEmpty()) return null
        val now = System.currentTimeMillis()
        fun rec(cidr: String, org: String, asn: String, cc: String, net: String) =
            WhoisRecord(ip, cidr, org, asn, cc, net, "offline_cidr_seed", "$org ($asn) $cidr", now)
        if (ip == "::1" || ip.startsWith("127.")) return rec("127.0.0.0/8", "Loopback / Host IPC", "AS0-LOCAL", "LOCAL", "LOOPBACK")
        val parts = ip.split('.')
        if (parts.size != 4) return null
        val o0 = parts[0].toIntOrNull() ?: return null
        val o1 = parts[1].toIntOrNull() ?: return null
        val o2 = parts[2].toIntOrNull() ?: return null
        return when {
            o0 == 10 -> rec("10.0.0.0/8", "Private LAN RFC-1918", "AS0-LAN", "LAN", "RFC1918-10")
            o0 == 172 && o1 in 16..31 -> rec("172.16.0.0/12", "Private LAN RFC-1918", "AS0-LAN", "LAN", "RFC1918-172")
            o0 == 192 && o1 == 168 -> rec("192.168.0.0/16", "Private LAN RFC-1918", "AS0-LAN", "LAN", "RFC1918-192")
            o0 == 100 && o1 in 64..127 -> rec("100.64.0.0/10", "Carrier-Grade NAT (RFC-6598)", "AS0-CGNAT", "INT", "CGNAT")
            o0 == 169 && o1 == 254 -> rec("169.254.0.0/16", "Link-Local", "AS0-LL", "LAN", "LINK-LOCAL")
            o0 in 224..239 -> rec("224.0.0.0/4", "IPv4 Multicast", "AS0-MCAST", "INT", "MULTICAST")
            (o0 == 1 && (o1 == 1 || o1 == 0)) || (o0 == 104 && o1 in 16..31) ->
                rec(if (o0 == 1) "1.0.0.0/24" else "104.16.0.0/12", "Cloudflare Inc.", "AS13335", "US", "CLOUDFLARENET")
            (o0 == 8 && o1 == 8 && (o2 == 8 || o2 == 4)) || (o0 == 142 && (o1 == 250 || o1 == 251)) || (o0 == 172 && o1 == 217) ->
                rec(if (o0 == 8) "8.8.8.0/24" else "142.250.0.0/15", "Google LLC", "AS15169", "US", "GOOGLE")
            o0 == 9 && o1 == 9 && o2 == 9 -> rec("9.9.9.0/24", "Quad9", "AS19281", "CH", "QUAD9")
            (o0 == 140 && o1 == 82 && o2 in 112..127) || (o0 == 185 && o1 == 199 && o2 in 108..111) ->
                rec(if (o0 == 140) "140.82.112.0/20" else "185.199.108.0/22", "GitHub Inc.", "AS36459", "US", "GITHUB")
            o0 == 151 && o1 == 101 -> rec("151.101.0.0/16", "Fastly Inc.", "AS54113", "US", "FASTLY")
            o0 == 17 -> rec("17.0.0.0/8", "Apple Inc.", "AS714", "US", "APPLE-WWNET")
            o0 == 13 || o0 == 52 || o0 == 54 -> rec("$o0.0.0.0/8", "Amazon AWS", "AS16509", "US", "AMAZON-AES")
            o0 == 20 || o0 == 40 -> rec("$o0.0.0.0/8", "Microsoft Corporation", "AS8075", "US", "MSFT")
            else -> null
        }
    }

    /** Pure-Kotlin ARIN / RIPE / APNIC / IANA WHOIS response text parser. */
    fun parseWhoisResponseText(rawText: String, ipKey: String, sourceServer: String = "whois"): WhoisRecord {
        var org = ""
        var asn = ""
        var cidr = ""
        var netName = ""
        var country = ""
        val clean = rawText.replace("\r\n", "\n")
        for (line in clean.lineSequence()) {
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#") || t.startsWith("%")) continue
            val colon = t.indexOf(':')
            if (colon <= 0) continue
            val k = t.substring(0, colon).trim().lowercase(Locale.US)
            val v = t.substring(colon + 1).trim()
            if (v.isEmpty()) continue
            when (k) {
                "orgname", "org-name", "organization", "owner", "descr" -> if (org.isEmpty()) org = v
                "originas", "origin", "aut-num" -> if (asn.isEmpty()) asn = v.uppercase(Locale.US)
                "cidr", "inetnum", "inet6num", "route" -> if (cidr.isEmpty()) cidr = v
                "netname" -> if (netName.isEmpty()) netName = v
                "country" -> if (country.isEmpty()) country = v.uppercase(Locale.US).take(4)
            }
        }
        val excerpt = clean.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("%") }.take(6).joinToString(" | ").take(300)
        return WhoisRecord(
            ipKey = ipKey,
            cidr = cidr,
            orgName = org.ifBlank { netName.ifBlank { "Unknown" } },
            asn = asn,
            country = country,
            netName = netName,
            source = sourceServer,
            rawExcerpt = excerpt,
            fetchedAtMs = System.currentTimeMillis(),
        )
    }

    private fun extractWhoisRefer(rawText: String): String {
        for (line in rawText.lineSequence()) {
            val t = line.trim()
            if (t.startsWith("refer:", ignoreCase = true)) {
                return t.substringAfter(':').trim().takeIf { it.contains('.') }.orEmpty()
            }
        }
        return ""
    }

    private fun queryPort43Raw(server: String, query: String): String {
        Socket().use { sock ->
            sock.connect(InetSocketAddress(server, 43), 2200)
            sock.soTimeout = 2200
            sock.getOutputStream().write("$query\r\n".toByteArray(StandardCharsets.US_ASCII))
            sock.getOutputStream().flush()
            val br = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
            val sb = StringBuilder(2048)
            while (sb.length < 12_288) {
                val l = br.readLine() ?: break
                sb.appendLine(l)
            }
            return sb.toString()
        }
    }

    private fun cacheWhois(context: Context, rec: WhoisRecord) {
        runCatching {
            val cv = ContentValues().apply {
                put("ip_key", rec.ipKey)
                put("cidr", rec.cidr)
                put("org_name", rec.orgName)
                put("asn", rec.asn)
                put("country", rec.country)
                put("net_name", rec.netName)
                put("source", rec.source)
                put("raw_excerpt", rec.rawExcerpt)
                put("fetched_at_ms", rec.fetchedAtMs)
            }
            db(context).insertWithOnConflict("whois_cache", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    private fun readCachedWhois(context: Context, ipKey: String): WhoisRecord? = runCatching {
        db(context).rawQuery(
            "SELECT ip_key,cidr,org_name,asn,country,net_name,source,raw_excerpt,fetched_at_ms FROM whois_cache WHERE ip_key=?",
            arrayOf(ipKey),
        ).use { c ->
            if (!c.moveToFirst()) return@use null
            val ts = c.getLong(8)
            if ((System.currentTimeMillis() - ts) > WHOIS_TTL_MS) return@use null
            WhoisRecord(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getString(7), ts)
        }
    }.getOrNull()

    fun resolveWhois(context: Context, ipOrHost: String, allowNetworkPort43: Boolean = true): WhoisRecord {
        val cleanIp = extractIpHost(ipOrHost)
        if (cleanIp.isEmpty() || cleanIp == "*" || cleanIp == "0.0.0.0") {
            return WhoisRecord(cleanIp, "", "Policy-only (no remote IP)", "", "", "", "policy_rule", "Per-app firewall rule entry without active remote IP", System.currentTimeMillis())
        }
        readCachedWhois(context, cleanIp)?.let { return it }
        lookupOfflineWhoisSeed(cleanIp)?.let { seed ->
            cacheWhois(context, seed)
            return seed
        }
        val onMain = runCatching { Looper.getMainLooper()?.thread == Thread.currentThread() }.getOrDefault(false)
        if (!allowNetworkPort43 || onMain || cleanIp.isEmpty() || cleanIp == "0.0.0.0") {
            return WhoisRecord(cleanIp, "", "Unresolved (offline)", "", "", "", "unresolved", "Offline / deferred WHOIS lookup", System.currentTimeMillis())
        }
        val pol = SenviaGuardEngine.evaluatePolicyV3(context, context.packageName, "TCP", 43, "whois.iana.org:43", isSystemPackage = true)
        if (pol.decision != SenviaGuardPolicyV3.Decision.DENY) {
            val live = runCatching {
                val iana = queryPort43Raw("whois.iana.org", cleanIp)
                val refer = extractWhoisRefer(iana)
                val finalRaw = if (refer.isNotEmpty()) runCatching { queryPort43Raw(refer, cleanIp) }.getOrDefault(iana) else iana
                parseWhoisResponseText(finalRaw, cleanIp, refer.ifBlank { "whois.iana.org" })
            }.getOrNull()
            if (live != null && live.orgName.isNotBlank() && live.orgName != "Unknown") {
                cacheWhois(context, live)
                return live
            }
        }
        val rdns = runCatching { InetAddress.getByName(cleanIp).canonicalHostName }.getOrDefault("")
        val fallback = WhoisRecord(
            ipKey = cleanIp,
            cidr = "",
            orgName = if (rdns.isNotBlank() && rdns != cleanIp) "rDNS: $rdns" else if (pol.decision == SenviaGuardPolicyV3.Decision.DENY) "WHOIS blocked (${pol.reason})" else "Unresolved",
            asn = "",
            country = "",
            netName = "",
            source = if (rdns.isNotBlank() && rdns != cleanIp) "reverse_dns" else "guard_or_timeout",
            rawExcerpt = "Guard=${pol.decision.name} (${pol.reason}) rDNS=$rdns",
            fetchedAtMs = System.currentTimeMillis(),
        )
        cacheWhois(context, fallback)
        return fallback
    }

    /** Rate-limited blocked-packet hook called from VPN sinkhole (never stalls packet loop). */
    fun recordBlockedPacketSample(
        context: Context,
        pkg: String,
        dstIp: String,
        dstPort: Int,
        protoName: String,
        pkt: ByteArray,
        len: Int,
    ) {
        val cleanIp = extractIpHost(dstIp)
        val flowKey = "$pkg|${protoName.uppercase(Locale.US)}|$cleanIp:$dstPort"
        pendingBlockedPkts.computeIfAbsent(flowKey) { AtomicLong(0L) }.incrementAndGet()
        pendingBlockedBytes.computeIfAbsent(flowKey) { AtomicLong(0L) }.addAndGet(len.toLong())

        val now = System.currentTimeMillis()
        val prevDeep = lastDeepInspectByFlow[flowKey] ?: 0L
        val doDeep = (now - prevDeep) >= DEEP_INSPECT_FLOW_INTERVAL_MS
        val doFlush = doDeep || (now - lastFlushMs.get()) >= 10_000L
        if (!doFlush) return
        if (doDeep) lastDeepInspectByFlow[flowKey] = now
        lastFlushMs.set(now)

        val hint = if (doDeep) inspectPacketHeaderAndOccasionalPayload(pkt, len) else null
        val appCtx = context.applicationContext
        ensureBgHandler().post {
            runCatching {
                val pCnt = pendingBlockedPkts[flowKey]?.getAndSet(0L) ?: 0L
                val bCnt = pendingBlockedBytes[flowKey]?.getAndSet(0L) ?: 0L
                val w = resolveWhois(appCtx, cleanIp, allowNetworkPort43 = false)
                val inq = classifyTrafficAndInquirePurpose(pkg, false, protoName, "tun0", cleanIp, dstPort, "DROP", "BLOCKED", w.orgName)
                val sql = db(appCtx)
                sql.beginTransaction()
                try {
                    sql.execSQL(
                        """
                        INSERT INTO network_flows(
                            flow_key,package_name,app_label,is_system,protocol,local_ep,remote_ip,remote_port,
                            traffic_type,sort_rank,socket_state,guard_status,whois_org,whois_asn,purpose,rationale,
                            risk_score,hit_count,blocked_packets,blocked_bytes,uid_rx_bytes,uid_tx_bytes,first_seen_ms,last_seen_ms,last_inspect_note
                        ) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,1,?,?,0,0,?,?,?)
                        ON CONFLICT(flow_key) DO UPDATE SET
                            hit_count=hit_count+1,
                            blocked_packets=blocked_packets+excluded.blocked_packets,
                            blocked_bytes=blocked_bytes+excluded.blocked_bytes,
                            last_seen_ms=excluded.last_seen_ms,
                            guard_status='BLOCKED',
                            last_inspect_note=CASE WHEN excluded.last_inspect_note!='' THEN excluded.last_inspect_note ELSE last_inspect_note END
                        """.trimIndent(),
                        arrayOf<Any>(
                            flowKey, pkg, SenviaGuardEngine.shortAppName(pkg), 0, protoName.uppercase(Locale.US), "tun0", cleanIp, dstPort,
                            inq.trafficType.id, inq.trafficType.sortRank, "DROP", "BLOCKED", w.orgName, w.asn, inq.inferredPurpose, inq.softwareRationale,
                            inq.riskScore0to100, pCnt, bCnt, now, now, hint?.payloadHint.orEmpty(),
                        ),
                    )
                    if (hint != null) {
                        val cv = ContentValues().apply {
                            put("ts_ms", now)
                            put("flow_key", flowKey)
                            put("package_name", pkg)
                            put("protocol", hint.protocol)
                            put("dst_ep", "$cleanIp:$dstPort")
                            put("pkt_len", len)
                            put("flags_or_hint", hint.tcpFlags)
                            put("payload_hint", hint.payloadHint)
                            put("purpose_note", hint.purposeNote)
                        }
                        sql.insert("packet_inspections", null, cv)
                    }
                    sql.setTransactionSuccessful()
                } finally {
                    sql.endTransaction()
                }
            }
        }
    }

    fun pollNetworkSnapshotOnce(context: Context, runOccasionalDeepInspect: Boolean = false): String {
        val appCtx = context.applicationContext
        val now = System.currentTimeMillis()
        SenviaGuardEngine.ensureLoaded(appCtx)
        val conns = runCatching { SenviaGuardEngine.scanLiveAndRetainedConnections(appCtx) }.getOrDefault(emptyList())
        val sig = conns.joinToString(",") { "${it.packageName}:${it.protocol}:${it.remoteEndpoint}:${it.socketState}" }.hashCode()
        backoffMultiplier = if (sig == lastPollSignature) (backoffMultiplier * 2).coerceAtMost(4) else 1
        lastPollSignature = sig

        val rowsToWrite = ArrayList<SenviaGuardEngine.NetworkConnectionEntry>(conns.size + 2)
        rowsToWrite.addAll(conns)
        rowsToWrite.add(
            SenviaGuardEngine.NetworkConnectionEntry(
                idKey = "local|8022",
                packageName = appCtx.packageName,
                appLabel = "SenviaOS",
                isSystemPackage = true,
                protocol = "TCP",
                localEndpoint = "127.0.0.1:${SenviaLocalShellServer.activePort}",
                remoteEndpoint = "127.0.0.1:${SenviaLocalShellServer.activePort}",
                remotePort = SenviaLocalShellServer.activePort,
                socketState = "LISTEN",
                status = "APPROVED",
                lastSeenMs = now,
            ),
        )
        if (SenviaClusterMeshEngine.workerRunning) {
            rowsToWrite.add(
                SenviaGuardEngine.NetworkConnectionEntry(
                    idKey = "cluster|8105",
                    packageName = appCtx.packageName,
                    appLabel = "ClusterMesh",
                    isSystemPackage = true,
                    protocol = "TCP",
                    localEndpoint = "0.0.0.0:${SenviaClusterMeshEngine.DEFAULT_HTTP_PORT}",
                    remoteEndpoint = "192.168.0.0:${SenviaClusterMeshEngine.DEFAULT_HTTP_PORT}",
                    remotePort = SenviaClusterMeshEngine.DEFAULT_HTTP_PORT,
                    socketState = "LISTEN",
                    status = "APPROVED",
                    lastSeenMs = now,
                ),
            )
        }

        var whoisLiveAttempted = false
        val sql = db(appCtx)
        sql.beginTransaction()
        try {
            for (c in rowsToWrite) {
                val rIp = extractIpHost(c.remoteEndpoint)
                val flowKey = "${c.packageName}|${c.protocol.uppercase(Locale.US)}|$rIp:${c.remotePort}"
                val allowLiveNow = runOccasionalDeepInspect && !whoisLiveAttempted &&
                    !isLoopbackIp(rIp) && !isPrivateLanIp(rIp) && rIp != "*" && rIp != "0.0.0.0" && rIp.isNotEmpty() && lookupOfflineWhoisSeed(rIp) == null && readCachedWhois(appCtx, rIp) == null
                if (allowLiveNow) whoisLiveAttempted = true
                val whois = resolveWhois(appCtx, rIp, allowNetworkPort43 = allowLiveNow)
                val inq = classifyTrafficAndInquirePurpose(c.packageName, c.isSystemPackage, c.protocol, c.localEndpoint, rIp, c.remotePort, c.socketState, c.status, whois.orgName)
                val uid = runCatching { appCtx.packageManager.getApplicationInfo(c.packageName, 0).uid }.getOrDefault(-1)
                val rx = if (uid > 0) runCatching { TrafficStats.getUidRxBytes(uid) }.getOrDefault(0L).coerceAtLeast(0L) else 0L
                val tx = if (uid > 0) runCatching { TrafficStats.getUidTxBytes(uid) }.getOrDefault(0L).coerceAtLeast(0L) else 0L
                val pCnt = pendingBlockedPkts[flowKey]?.getAndSet(0L) ?: 0L
                val bCnt = pendingBlockedBytes[flowKey]?.getAndSet(0L) ?: 0L
                sql.execSQL(
                    """
                    INSERT INTO network_flows(
                        flow_key,package_name,app_label,is_system,protocol,local_ep,remote_ip,remote_port,
                        traffic_type,sort_rank,socket_state,guard_status,whois_org,whois_asn,purpose,rationale,
                        risk_score,hit_count,blocked_packets,blocked_bytes,uid_rx_bytes,uid_tx_bytes,first_seen_ms,last_seen_ms,last_inspect_note
                    ) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,1,?,?,?,?,?,?,?)
                    ON CONFLICT(flow_key) DO UPDATE SET
                        traffic_type=excluded.traffic_type,
                        sort_rank=excluded.sort_rank,
                        socket_state=excluded.socket_state,
                        guard_status=excluded.guard_status,
                        whois_org=excluded.whois_org,
                        whois_asn=excluded.whois_asn,
                        purpose=excluded.purpose,
                        rationale=excluded.rationale,
                        risk_score=excluded.risk_score,
                        hit_count=hit_count+1,
                        blocked_packets=blocked_packets+excluded.blocked_packets,
                        blocked_bytes=blocked_bytes+excluded.blocked_bytes,
                        uid_rx_bytes=MAX(uid_rx_bytes,excluded.uid_rx_bytes),
                        uid_tx_bytes=MAX(uid_tx_bytes,excluded.uid_tx_bytes),
                        last_seen_ms=excluded.last_seen_ms
                    """.trimIndent(),
                    arrayOf<Any>(
                        flowKey, c.packageName, c.appLabel, if (c.isSystemPackage) 1 else 0, c.protocol.uppercase(Locale.US),
                        c.localEndpoint, rIp, c.remotePort, inq.trafficType.id, inq.trafficType.sortRank, c.socketState,
                        c.status, whois.orgName, whois.asn, inq.inferredPurpose, inq.softwareRationale, inq.riskScore0to100,
                        pCnt, bCnt, rx, tx, now, now, if (allowLiveNow) "WHOIS:${whois.source}" else "",
                    ),
                )
            }
            pruneInternal(sql)
            sql.setTransactionSuccessful()
        } finally {
            sql.endTransaction()
        }
        return queryTypeBreakdownSummary(appCtx)
    }

    private fun pruneInternal(sql: SQLiteDatabase) {
        sql.execSQL("DELETE FROM network_flows WHERE flow_key NOT IN (SELECT flow_key FROM network_flows ORDER BY last_seen_ms DESC LIMIT $MAX_FLOWS)")
        sql.execSQL("DELETE FROM packet_inspections WHERE id NOT IN (SELECT id FROM packet_inspections ORDER BY ts_ms DESC LIMIT $MAX_INSPECTIONS)")
    }

    fun pruneDatabase(context: Context): Int = runCatching {
        val sql = db(context)
        val before = countRows(sql, "network_flows")
        sql.execSQL("DELETE FROM network_flows WHERE last_seen_ms < ?", arrayOf(System.currentTimeMillis() - 14L * 86_400_000L))
        pruneInternal(sql)
        (before - countRows(sql, "network_flows")).coerceAtLeast(0)
    }.getOrDefault(0)

    private fun countRows(sql: SQLiteDatabase, table: String): Int =
        sql.rawQuery("SELECT COUNT(*) FROM $table", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun autoPollIntervalSec(context: Context): Int =
        context.applicationContext.getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE).getInt(KEY_AUTO_POLL_SEC, 0)

    fun setAutoPollIntervalSec(context: Context, sec: Int) {
        val appCtx = context.applicationContext
        val clean = when {
            sec <= 0 -> 0
            sec <= 20 -> 20
            else -> 60
        }
        appCtx.getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE).edit().putInt(KEY_AUTO_POLL_SEC, clean).apply()
        val h = ensureBgHandler()
        autoPollRunnable?.let { h.removeCallbacks(it) }
        autoPollRunnable = null
        if (clean > 0) {
            val r = object : Runnable {
                override fun run() {
                    val cur = autoPollIntervalSec(appCtx)
                    if (cur <= 0) return
                    runCatching { pollNetworkSnapshotOnce(appCtx, runOccasionalDeepInspect = false) }
                    h.postDelayed(this, cur * 1000L * backoffMultiplier)
                }
            }
            autoPollRunnable = r
            h.postDelayed(r, clean * 1000L)
        }
    }

    fun queryTrackedFlows(
        context: Context,
        typeFilter: String = "",
        sortBy: String = "type",
        limit: Int = 60,
    ): List<TrackedNetworkFlow> = runCatching {
        val order = when (sortBy.lowercase(Locale.US)) {
            "risk" -> "risk_score DESC, last_seen_ms DESC"
            "traffic", "bytes" -> "(uid_rx_bytes + uid_tx_bytes + blocked_bytes) DESC, last_seen_ms DESC"
            "recent" -> "last_seen_ms DESC"
            else -> "sort_rank ASC, risk_score DESC, last_seen_ms DESC"
        }
        val cleanFilter = typeFilter.trim().lowercase(Locale.US)
        val where = if (cleanFilter.isNotEmpty() && cleanFilter != "all") "WHERE traffic_type=?" else ""
        val args = if (where.isNotEmpty()) arrayOf(cleanFilter) else null
        val out = ArrayList<TrackedNetworkFlow>()
        db(context).rawQuery("SELECT flow_key,package_name,app_label,is_system,protocol,local_ep,remote_ip,remote_port,traffic_type,socket_state,guard_status,whois_org,whois_asn,purpose,rationale,risk_score,hit_count,blocked_packets,blocked_bytes,uid_rx_bytes,uid_tx_bytes,first_seen_ms,last_seen_ms,last_inspect_note FROM network_flows $where ORDER BY $order LIMIT ${limit.coerceIn(1, 300)}", args).use { c ->
            while (c.moveToNext()) {
                out.add(
                    TrackedNetworkFlow(
                        c.getString(0), c.getString(1), c.getString(2), c.getInt(3) != 0,
                        c.getString(4), c.getString(5), c.getString(6), c.getInt(7),
                        NetworkTrafficType.fromId(c.getString(8)) ?: NetworkTrafficType.EPHEMERAL_OTHER,
                        c.getString(9), c.getString(10), c.getString(11), c.getString(12),
                        c.getString(13), c.getString(14), c.getInt(15), c.getLong(16),
                        c.getLong(17), c.getLong(18), c.getLong(19), c.getLong(20),
                        c.getLong(21), c.getLong(22), c.getString(23),
                    ),
                )
            }
        }
        out
    }.getOrDefault(emptyList())

    fun queryRecentPacketInspections(context: Context, limit: Int = 20): List<PacketInspectionEntry> = runCatching {
        val out = ArrayList<PacketInspectionEntry>()
        db(context).rawQuery("SELECT id,ts_ms,flow_key,package_name,protocol,dst_ep,pkt_len,flags_or_hint,payload_hint,purpose_note FROM packet_inspections ORDER BY ts_ms DESC LIMIT ${limit.coerceIn(1, 100)}", null).use { c ->
            while (c.moveToNext()) {
                out.add(PacketInspectionEntry(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getInt(6), c.getString(7), c.getString(8), c.getString(9)))
            }
        }
        out
    }.getOrDefault(emptyList())

    fun queryTypeBreakdownSummary(context: Context): String = runCatching {
        val sql = db(context)
        val flows = countRows(sql, "network_flows")
        val whoisCnt = countRows(sql, "whois_cache")
        val pktCnt = countRows(sql, "packet_inspections")
        val pollSec = autoPollIntervalSec(context)
        val sb = StringBuilder()
        sb.appendLine("=== SQLite Network Intelligence (senvia_network_intel.db • WAL) ===")
        sb.appendLine("Flows=$flows | CachedWHOIS=$whoisCnt | PacketInspections=$pktCnt | AutoPoll=${if (pollSec == 0) "OFF (0 Hz)" else "${pollSec}s (x$backoffMultiplier)"}")
        sql.rawQuery("SELECT traffic_type, COUNT(*), MAX(risk_score) FROM network_flows GROUP BY traffic_type ORDER BY MIN(sort_rank) ASC", null).use { c ->
            while (c.moveToNext()) {
                val tt = NetworkTrafficType.fromId(c.getString(0)) ?: NetworkTrafficType.EPHEMERAL_OTHER
                sb.appendLine("  ${tt.badge.padEnd(24)} : ${c.getInt(1)} flow(s)  maxRisk=${c.getInt(2)}")
            }
        }
        sb.toString().trimEnd()
    }.getOrElse { "SQLite Network DB unavailable: ${it.message}" }

    fun exportSqlLedgerJson(context: Context): JSONObject {
        val flows = queryTrackedFlows(context, limit = 120)
        val pkts = queryRecentPacketInspections(context, limit = 40)
        return JSONObject()
            .put("db", DB_NAME)
            .put("autoPollSec", autoPollIntervalSec(context))
            .put("flowCount", flows.size)
            .put("flows", JSONArray().apply {
                for (f in flows) {
                    put(JSONObject().put("key", f.flowKey).put("type", f.trafficType.id).put("pkg", f.packageName).put("remote", "${f.remoteIp}:${f.remotePort}").put("whoisOrg", f.whoisOrg).put("asn", f.whoisAsn).put("purpose", f.purpose).put("rationale", f.rationale).put("risk", f.riskScore).put("hits", f.hitCount).put("blockedPkts", f.blockedPackets))
                }
            })
            .put("inspections", JSONArray().apply {
                for (p in pkts) {
                    put(JSONObject().put("dst", p.dstEp).put("pkg", p.packageName).put("flags", p.flagsOrHint).put("payload", p.payloadHint).put("note", p.purposeNote))
                }
            })
    }
}
