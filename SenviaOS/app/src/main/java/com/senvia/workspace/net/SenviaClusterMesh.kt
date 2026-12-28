package com.senvia.workspace.net

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.firewall.SenviaAppIntegrityHardener
import com.senvia.workspace.firewall.SenviaFirewallRules
import com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
import com.senvia.workspace.hardware.SenviaRpiControlEngine
import com.senvia.workspace.sky.SenviaCelestialGlomeS3
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.webui.SenviaPhase0Router
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class ClusterNodeInfo(
    val nodeId: String,
    val hostPort: String,
    val target: String,
    val arch: String,
    val cores: Int,
    val freeRamMb: Int,
    val load1m: Float,
    val latencyMs: Float,
    val hasLlm: Boolean,
    val llmUrl: String,
    val hasGpioPid: Boolean,
    val isSelf: Boolean = false,
)

data class ClusterShardAssignment(
    val node: ClusterNodeInfo,
    val shardIndices: List<Int>,
)

data class ClusterJobReport(
    val task: String,
    val totalShards: Int,
    val nodesParticipating: Int,
    val pooledCores: Int,
    val pooledRamMb: Int,
    val elapsedMs: Float,
    val quorumSha256: String,
    val summaryLines: List<String>,
)

/**
 * SenviaOS v1.8.4 Sovereign Multi-Node Compute Cluster Mesh Engine.
 * Links Android devices with Linux (`rpi-arm64`, `macmini-lts-x64`, `x86_64-l64-601`, `x86-lhpup-503`)
 * nodes over private RFC-1918 LAN (`:8105` HTTP + `:17425` UDP beacon) with strict CIDR guards
 * and `SENVIA_EDGE_V1` SHA-256 request authentication.
 */
object SenviaClusterMeshEngine {
    const val DEFAULT_HTTP_PORT = 8105
    const val DEFAULT_UDP_PORT = 17425
    private const val PREFS_CLUSTER = "senvia_cluster_mesh_v1"
    private const val KEY_SEED_PEERS = "seed_peers_csv"

    private val workerPool = Executors.newCachedThreadPool { r ->
        Thread(r, "senvia-cluster-io").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val peers = ConcurrentHashMap<String, ClusterNodeInfo>()

    @Volatile var workerRunning: Boolean = false
        private set
    @Volatile var lastStatusSummary: String = "Cluster idle — loopback/RFC-1918 private LAN guard active"
    @Volatile var lastJobReport: ClusterJobReport? = null
    @Volatile private var workerServer: ServerSocket? = null
    @Volatile private var udpSocket: DatagramSocket? = null

    fun isStrictLanOrLoopback(hostPort: String): Boolean {
        val raw = hostPort.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').trim()
        val host = raw.substringBefore(':').lowercase(Locale.US)
        if (host == "localhost" || host == "127.0.0.1" || host == "::1") return true
        val parts = host.split('.')
        if (parts.size != 4) return false
        val o0 = parts[0].toIntOrNull() ?: return false
        val o1 = parts[1].toIntOrNull() ?: return false
        val o2 = parts[2].toIntOrNull() ?: return false
        val o3 = parts[3].toIntOrNull() ?: return false
        if (o0 !in 0..255 || o1 !in 0..255 || o2 !in 0..255 || o3 !in 0..255) return false
        return o0 == 127 || o0 == 10 || (o0 == 172 && o1 in 16..31) || (o0 == 192 && o1 == 168)
    }

    fun computeEdgeV1Sig(secret: String, payload: String): String {
        val sec = secret.trim().ifBlank { "senvia-edge-lan-v175" }
        val bytes = "SENVIA_EDGE_V1|$sec|$payload".toByteArray(StandardCharsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    private fun sha256Short(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(StandardCharsets.UTF_8))
        val sb = StringBuilder(24)
        for (i in 0 until min(12, digest.size)) {
            sb.append(String.format(Locale.US, "%02x", digest[i].toInt() and 0xFF))
        }
        return sb.toString()
    }

    fun nodeComputeScore(node: ClusterNodeInfo): Double {
        val cores = max(1.0, node.cores.toDouble())
        val load = (node.load1m.toDouble() / cores).coerceIn(0.0, 0.95)
        val lat = max(0.0, node.latencyMs.toDouble())
        val archFactor = when {
            node.target.contains("macmini") || node.target.contains("darwin") -> 1.35
            node.target.contains("x86_64") -> 1.20
            node.target.contains("503") -> 0.70
            else -> 1.0
        }
        return max(0.15, cores * archFactor * (1.0 - 0.65 * load) / (1.0 + lat / 80.0))
    }

    /**
     * Capability-weighted Hamilton / Largest-Remainder shard apportionment matching
     * `linux/src/senvia_cluster_scheduler.c` and `linux/senvia_cluster_mesh.py`.
     */
    fun planWeightedShards(nodes: List<ClusterNodeInfo>, totalShards: Int): List<ClusterShardAssignment> {
        if (nodes.isEmpty() || totalShards <= 0) return emptyList()
        val scores = nodes.map { nodeComputeScore(it) }
        val sum = scores.sum().coerceAtLeast(1e-6)
        val exact = scores.map { totalShards * (it / sum) }
        val counts = exact.map { floor(it).toInt() }.toIntArray()
        val rems = exact.mapIndexed { i, x -> x - counts[i] }.toDoubleArray()
        var left = totalShards - counts.sum()
        val used = BooleanArray(nodes.size)
        while (left > 0) {
            var bestIdx = -1
            var bestRem = -1.0
            for (i in nodes.indices) {
                if (used[i]) continue
                if (rems[i] > bestRem + 1e-12 ||
                    (kotlin.math.abs(rems[i] - bestRem) <= 1e-12 && bestIdx >= 0 && scores[i] > scores[bestIdx])
                ) {
                    bestRem = rems[i]
                    bestIdx = i
                }
            }
            if (bestIdx < 0) {
                used.fill(false)
                continue
            }
            counts[bestIdx]++
            used[bestIdx] = true
            left--
        }
        val out = ArrayList<ClusterShardAssignment>(nodes.size)
        var cursor = 0
        for (i in nodes.indices) {
            val c = counts[i]
            if (c <= 0) continue
            val list = (cursor until cursor + c).toList()
            cursor += c
            out.add(ClusterShardAssignment(nodes[i], list))
        }
        return out
    }

    fun localNodeInfo(): ClusterNodeInfo {
        var ip = "127.0.0.1"
        runCatching {
            val ifs = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            for (ifc in Collections.list(ifs)) {
                if (!ifc.isUp || ifc.isLoopback) continue
                for (addr in Collections.list(ifc.inetAddresses)) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val h = addr.hostAddress ?: continue
                        if (isStrictLanOrLoopback(h)) {
                            ip = h
                            break
                        }
                    }
                }
                if (ip != "127.0.0.1") break
            }
        }
        val rt = Runtime.getRuntime()
        val freeMb = max(64, ((rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())) / (1024L * 1024L)).toInt())
        val arch = runCatching { Build.SUPPORTED_ABIS.firstOrNull() }.getOrNull() ?: "arm64-v8a"
        return ClusterNodeInfo(
            nodeId = "android-${(Build.MODEL ?: "node").replace(' ', '_').take(14)}",
            hostPort = "$ip:$DEFAULT_HTTP_PORT",
            target = "android-arm64",
            arch = arch,
            cores = max(1, rt.availableProcessors()),
            freeRamMb = freeMb,
            load1m = 0.4f,
            latencyMs = 0f,
            hasLlm = false,
            llmUrl = "",
            hasGpioPid = false,
            isSelf = true,
        )
    }

    fun activeRoster(): List<ClusterNodeInfo> =
        buildList {
            add(localNodeInfo())
            addAll(peers.values.sortedBy { it.nodeId })
        }

    fun executeLocalShard(task: String, shardIndices: List<Int>, nodeId: String): JSONObject {
        val t0 = System.nanoTime()
        val arr = JSONArray()
        if (task == "quadrivium_world_sweep") {
            val nowHr = ((System.currentTimeMillis() / 3600000L) % 24L).toDouble()
            for (idx in shardIndices) {
                val si = ((idx % 9) + 9) % 9
                val sx = (si % 3) - 1
                val sz = (si / 3) - 1
                val biome = SenviaNoaaBiomeAndWorldManager.deterministicSectorBiome(sx, sz)
                val lat = 48.75 - sz * 14.0
                val lon = -122.4 + sx * 12.0
                val prec9 = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
                val q4 = DoubleArray(4)
                SenviaCelestialGlomeS3.observerQuaternion(lat, lon, nowHr * 15.0, prec9, q4)
                val qNorm = sqrt(q4[0] * q4[0] + q4[1] * q4[1] + q4[2] * q4[2] + q4[3] * q4[3])
                val sunElev = Math.toDegrees(
                    asin((sin(Math.toRadians(lat)) * 0.25 + cos(Math.toRadians(lat)) * cos(Math.toRadians((nowHr - 12.0) * 15.0))).coerceIn(-1.0, 1.0)),
                )
                arr.put(
                    JSONObject()
                        .put("sector_idx", si)
                        .put("biome", biome.title)
                        .put("glome_q_norm", qNorm)
                        .put("sun_elev_deg", sunElev)
                        .put("sector_sha", sha256Short("$si:${biome.id}:${q4[0]}").take(16)),
                )
            }
        } else {
            val iters = 2400
            for (idx in shardIndices) {
                var y = 1.0 + idx * 0.01
                var v = 0.0
                val dt = 0.01
                for (k in 0 until iters) {
                    val k1y = v; val k1v = -y
                    val k2y = v + 0.5 * dt * k1v; val k2v = -(y + 0.5 * dt * k1y)
                    val k3y = v + 0.5 * dt * k2v; val k3v = -(y + 0.5 * dt * k2y)
                    val k4y = v + dt * k3v; val k4v = -(y + dt * k3y)
                    y += (dt / 6.0) * (k1y + 2.0 * k2y + 2.0 * k3y + k4y)
                    v += (dt / 6.0) * (k1v + 2.0 * k2v + 2.0 * k3v + k4v)
                }
                arr.put(
                    JSONObject()
                        .put("shard_idx", idx)
                        .put("ops_completed", iters)
                        .put("rk4_energy", 0.5 * (y * y + v * v))
                        .put("result_sha256", sha256Short("bench:$idx:$y").take(16)),
                )
            }
        }
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        return JSONObject()
            .put("ok", true)
            .put("node_id", nodeId)
            .put("task", task)
            .put("shard_count", shardIndices.size)
            .put("elapsed_ms", elapsedMs)
            .put("results", arr)
    }

    fun onSentiaCoreStateChanged(active: Boolean) {
        if (!active && workerRunning) {
            stopWorker()
        }
    }

    fun setWorkerEnabled(context: Context, enabled: Boolean, onDone: ((String) -> Unit)? = null) {
        if (!enabled) {
            stopWorker()
            onDone?.invoke(lastStatusSummary)
            return
        }
        if (workerRunning) {
            onDone?.invoke(lastStatusSummary)
            return
        }
        workerRunning = true
        val self = localNodeInfo()
        workerPool.execute {
            runCatching {
                val srv = ServerSocket(DEFAULT_HTTP_PORT)
                workerServer = srv
                lastStatusSummary = "Android worker listening on ${self.hostPort} (RFC-1918 LAN only)"
                mainHandler.post { onDone?.invoke(lastStatusSummary) }
                while (workerRunning && !srv.isClosed) {
                    val sock = runCatching { srv.accept() }.getOrNull() ?: break
                    workerPool.execute { handleWorkerHttpClient(sock, self) }
                }
            }.onFailure { exc ->
                workerRunning = false
                lastStatusSummary = "Worker stopped: ${exc.message}"
                mainHandler.post { onDone?.invoke(lastStatusSummary) }
            }
        }
        workerPool.execute {
            runCatching {
                val ds = DatagramSocket(DEFAULT_UDP_PORT).apply { soTimeout = 1500; reuseAddress = true }
                udpSocket = ds
                val buf = ByteArray(4096)
                while (workerRunning && !ds.isClosed) {
                    val pkt = DatagramPacket(buf, buf.size)
                    runCatching { ds.receive(pkt) }.getOrNull() ?: continue
                    val srcIp = pkt.address?.hostAddress ?: continue
                    if (!isStrictLanOrLoopback(srcIp)) continue
                    val raw = String(pkt.data, 0, pkt.length, StandardCharsets.UTF_8)
                    val msg = runCatching { JSONObject(raw) }.getOrNull() ?: continue
                    if (msg.optString("type") != "SENVIA_CLUSTER_BEACON") continue
                    val payload = msg.optString("payload")
                    val sig = msg.optString("sig")
                    if (sig != computeEdgeV1Sig(SenviaRpiControlEngine.edgeSharedSecretToken, "UDP:$payload")) continue
                    val pObj = runCatching { JSONObject(payload) }.getOrNull() ?: continue
                    val hp = pObj.optString("host_port")
                    if (hp.isNotBlank() && isStrictLanOrLoopback(hp) && hp != self.hostPort) {
                        probePeerBlocking(hp)
                    }
                }
            }
        }
    }

    fun pauseBackgroundActivity() {
        if (workerRunning || workerServer != null || udpSocket != null) {
            stopWorker()
        }
    }

    private fun stopWorker() {
        workerRunning = false
        runCatching { workerServer?.close() }
        workerServer = null
        runCatching { udpSocket?.close() }
        udpSocket = null
        lastStatusSummary = "Cluster worker stopped (Eco Standby)"
    }

    private fun handleWorkerHttpClient(sock: java.net.Socket, self: ClusterNodeInfo) {
        sock.use { s ->
            s.soTimeout = 4000
            val srcIp = s.inetAddress?.hostAddress.orEmpty()
            if (!isStrictLanOrLoopback(srcIp)) return
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))
            val reqLine = reader.readLine() ?: return
            val toks = reqLine.split(' ')
            if (toks.size < 2) return
            val method = toks[0].uppercase(Locale.US)
            val path = toks[1].substringBefore('?')
            var contentLen = 0
            var authHdr = ""
            while (true) {
                val h = reader.readLine() ?: break
                if (h.isEmpty()) break
                val low = h.lowercase(Locale.US)
                if (low.startsWith("content-length:")) contentLen = h.substringAfter(':').trim().toIntOrNull() ?: 0
                if (low.startsWith("x-senvia-edge-auth:")) authHdr = h.substringAfter(':').trim()
            }
            val bodyBuf = CharArray(contentLen.coerceIn(0, 65536))
            var readTot = 0
            while (readTot < bodyBuf.size) {
                val n = reader.read(bodyBuf, readTot, bodyBuf.size - readTot)
                if (n <= 0) break
                readTot += n
            }
            val respObj = when {
                method == "GET" && (path == "/health" || path == "/api/cluster/node") -> JSONObject()
                    .put("node_id", self.nodeId)
                    .put("host_port", self.hostPort)
                    .put("target", self.target)
                    .put("arch", self.arch)
                    .put("cores", self.cores)
                    .put("free_ram_mb", self.freeRamMb)
                    .put("load_1m", self.load1m.toDouble())
                    .put("has_llm", self.hasLlm)
                    .put("llm_url", self.llmUrl)
                    .put("has_gpio_pid", self.hasGpioPid)
                method == "POST" && path == "/api/cluster/exec_shard" -> {
                    val expect = computeEdgeV1Sig(SenviaRpiControlEngine.edgeSharedSecretToken, "POST:$path")
                    if (authHdr != expect) {
                        JSONObject().put("ok", false).put("error", "invalid_edge_auth")
                    } else {
                        val bObj = runCatching { JSONObject(String(bodyBuf, 0, readTot)) }.getOrDefault(JSONObject())
                        val shArr = bObj.optJSONArray("shards") ?: JSONArray().put(0)
                        val shList = (0 until shArr.length()).map { shArr.optInt(it) }
                        executeLocalShard(bObj.optString("task", "compute_bench"), shList, self.nodeId)
                    }
                }
                else -> JSONObject().put("ok", false).put("error", "not_found")
            }
            val outBytes = respObj.toString().toByteArray(StandardCharsets.UTF_8)
            val status = if (respObj.optString("error") == "invalid_edge_auth") "403 Forbidden" else "200 OK"
            val hdr = "HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${outBytes.size}\r\nConnection: close\r\n\r\n"
            s.getOutputStream().write(hdr.toByteArray(StandardCharsets.US_ASCII))
            s.getOutputStream().write(outBytes)
            s.getOutputStream().flush()
        }
    }

    private fun httpJsonBlocking(url: String, method: String = "GET", body: JSONObject? = null, timeoutMs: Int = 2800): JSONObject {
        val hp = url.removePrefix("http://").removePrefix("https://").substringBefore('/')
        require(isStrictLanOrLoopback(hp)) { "Blocked non-RFC1918 destination: $hp" }
        val path = "/" + url.removePrefix("http://").removePrefix("https://").substringAfter('/', "")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("X-Senvia-Edge-Auth", computeEdgeV1Sig(SenviaRpiControlEngine.edgeSharedSecretToken, "$method:$path"))
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (body != null) {
                conn.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) error("HTTP $code: ${text.take(80)}")
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun probePeerBlocking(rawHp: String): ClusterNodeInfo? {
        val clean = rawHp.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').trim()
        val hp = if (':' in clean) clean else "$clean:$DEFAULT_HTTP_PORT"
        if (!isStrictLanOrLoopback(hp)) return null
        val t0 = System.nanoTime()
        val obj = runCatching { httpJsonBlocking("http://$hp/api/cluster/node") }.getOrNull() ?: return null
        val rttMs = ((System.nanoTime() - t0) / 1_000_000.0).toFloat()
        val info = ClusterNodeInfo(
            nodeId = obj.optString("node_id", hp),
            hostPort = hp,
            target = obj.optString("target", "linux"),
            arch = obj.optString("arch", "unknown"),
            cores = obj.optInt("cores", 1).coerceAtLeast(1),
            freeRamMb = obj.optInt("free_ram_mb", 512).coerceAtLeast(64),
            load1m = obj.optDouble("load_1m", 0.0).toFloat(),
            latencyMs = rttMs,
            hasLlm = obj.optBoolean("has_llm", false),
            llmUrl = obj.optString("llm_url", ""),
            hasGpioPid = obj.optBoolean("has_gpio_pid", false),
            isSelf = false,
        )
        peers[hp] = info
        return info
    }

    fun discoverAndProbePeersAsync(
        context: Context,
        extraSeedHostPort: String = "",
        onUpdate: (List<ClusterNodeInfo>, String) -> Unit,
    ) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_CLUSTER, Context.MODE_PRIVATE)
        val savedSeeds = prefs.getString(KEY_SEED_PEERS, "").orEmpty()
            .split(',').map { it.trim() }.filter { it.isNotBlank() }.toMutableSet()
        if (extraSeedHostPort.isNotBlank()) {
            if (!isStrictLanOrLoopback(extraSeedHostPort)) {
                mainHandler.post { onUpdate(activeRoster(), "BLOCKED: '$extraSeedHostPort' is not RFC-1918 LAN") }
                return
            }
            val norm = extraSeedHostPort.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').trim()
            val withPort = if (':' in norm) norm else "$norm:$DEFAULT_HTTP_PORT"
            savedSeeds.add(withPort)
            prefs.edit().putString(KEY_SEED_PEERS, savedSeeds.joinToString(",")).apply()
        }
        workerPool.execute {
            // Broadcast signed UDP discovery beacon on private LAN
            val self = localNodeInfo()
            runCatching {
                val payload = JSONObject()
                    .put("node_id", self.nodeId)
                    .put("host_port", self.hostPort)
                    .put("target", self.target)
                    .put("cores", self.cores)
                    .toString()
                val pktObj = JSONObject()
                    .put("type", "SENVIA_CLUSTER_BEACON")
                    .put("payload", payload)
                    .put("sig", computeEdgeV1Sig(SenviaRpiControlEngine.edgeSharedSecretToken, "UDP:$payload"))
                    .toString()
                    .toByteArray(StandardCharsets.UTF_8)
                DatagramSocket().use { s ->
                    s.broadcast = true
                    s.send(DatagramPacket(pktObj, pktObj.size, InetAddress.getByName("255.255.255.255"), DEFAULT_UDP_PORT))
                }
            }
            val nbnsFound = SenviaClusterNetworkAndNas.sendNbnsDiscoveryProbes(timeoutMs = 380)
            val subnetCands = SenviaClusterNetworkAndNas.deterministicSubnetCandidates(self.hostPort.substringBefore(':'))
            val sweepFound = java.util.Collections.synchronizedList(ArrayList<String>())
            val sweepPool = Executors.newFixedThreadPool(16)
            try {
                for (cand in subnetCands) {
                    sweepPool.execute {
                        val ip = cand.substringBefore(':')
                        val alive = runCatching {
                            java.net.Socket().use { sk ->
                                sk.connect(java.net.InetSocketAddress(ip, DEFAULT_HTTP_PORT), 220)
                                true
                            }
                        }.getOrDefault(false)
                        if (alive) sweepFound.add(cand)
                    }
                }
                sweepPool.shutdown()
                sweepPool.awaitTermination(2500L, java.util.concurrent.TimeUnit.MILLISECONDS)
            } finally {
                sweepPool.shutdownNow()
            }
            val seeds = (savedSeeds + peers.keys + nbnsFound + sweepFound + listOf("127.0.0.1:$DEFAULT_HTTP_PORT")).distinct()
            var found = 0
            for (hp in seeds) {
                if (hp == self.hostPort) continue
                if (probePeerBlocking(hp) != null) found++
            }
            val roster = activeRoster()
            val role = SenviaClusterNetworkAndNas.interpretDeterministicIp(self.hostPort)
            val msg = "Cluster roster: ${roster.size} node(s) ($found remote online, ${nbnsFound.size} NBNS, ${roster.sumOf { it.cores }} cores) • Self=${role.roleCode}"
            lastStatusSummary = msg
            mainHandler.post { onUpdate(roster, msg) }
        }
    }

    fun submitDistributedJobAsync(
        context: Context,
        taskKind: String,
        onReport: (ClusterJobReport) -> Unit,
    ) {
        val totalShards = if (taskKind == "quadrivium_world_sweep") 9 else 16
        val nodes = activeRoster()
        val assignments = planWeightedShards(nodes, totalShards)
        workerPool.execute {
            val t0 = System.nanoTime()
            val summaryLines = ArrayList<String>()
            val digestInput = StringBuilder()
            val participants = HashSet<String>()
            for (asg in assignments) {
                val res = if (asg.node.isSelf) {
                    executeLocalShard(taskKind, asg.shardIndices, asg.node.nodeId)
                } else {
                    val body = JSONObject()
                        .put("task", taskKind)
                        .put("shards", JSONArray(asg.shardIndices))
                    runCatching {
                        httpJsonBlocking("http://${asg.node.hostPort}/api/cluster/exec_shard", "POST", body, timeoutMs = 5500)
                    }.getOrElse {
                        executeLocalShard(taskKind, asg.shardIndices, localNodeInfo().nodeId).put("stolen", true)
                    }
                }
                val execOn = res.optString("node_id", asg.node.nodeId)
                participants.add(execOn)
                val tag = if (res.optBoolean("stolen", false)) " [WORK-STOLEN]" else ""
                summaryLines.add("• $execOn (${asg.node.target}): ${asg.shardIndices.size} shards in ${"%.1f".format(Locale.US, res.optDouble("elapsed_ms", 0.0))}ms$tag")
                digestInput.append(execOn).append(':').append(res.optJSONArray("results")?.toString().orEmpty()).append('|')
            }
            val elapsedMs = ((System.nanoTime() - t0) / 1_000_000.0).toFloat()
            val report = ClusterJobReport(
                task = taskKind,
                totalShards = totalShards,
                nodesParticipating = participants.size,
                pooledCores = nodes.sumOf { it.cores },
                pooledRamMb = nodes.sumOf { it.freeRamMb },
                elapsedMs = elapsedMs,
                quorumSha256 = sha256Short(digestInput.toString()),
                summaryLines = summaryLines,
            )
            lastJobReport = report
            mainHandler.post { onReport(report) }
        }
    }

    fun autoBindBestClusterLlmAsync(context: Context, onDone: (Boolean, String) -> Unit) {
        val appCtx = context.applicationContext
        workerPool.execute {
            val best = activeRoster()
                .filter { it.hasLlm && it.llmUrl.isNotBlank() }
                .maxByOrNull { nodeComputeScore(it) + (it.freeRamMb / 1024.0) * 1.5 }
            if (best == null) {
                mainHandler.post { onDone(false, "No live :8080 llama-server or :11434 Ollama found in cluster roster") }
                return@execute
            }
            val hp = best.llmUrl.removePrefix("http://").removePrefix("https://").substringBefore('/')
            val rules = runCatching { SenviaWorkspaceRoot.get(appCtx).firewallRules }.getOrNull()
            val allowed = rules?.allowEdgeEndpoint(hp) ?: isStrictLanOrLoopback(hp)
            if (!allowed) {
                mainHandler.post { onDone(false, "Blocked by Guard RFC-1918 policy: $hp") }
                return@execute
            }
            SenviaPhase0Router.updatePhase0Policy(
                context = appCtx,
                allowLanVal = true,
                lanUrlVal = best.llmUrl,
                allowRemoteVal = SenviaPhase0Router.allowRemote(appCtx),
                remoteConsentVal = SenviaPhase0Router.remoteConsentGranted(appCtx),
            )
            val msg = "Bound Sentia LAN LLM → ${best.nodeId} (${best.llmUrl})"
            mainHandler.post { onDone(true, msg) }
        }
    }
}

/** Full-screen SenviaOS Canopy UI for Sovereign Compute Cluster Mesh (:8105). */
object SenviaClusterMeshOverlay {
    private const val OVERLAY_TAG = "senvia_cluster_mesh_overlay"

    fun isOpen(activity: Activity): Boolean =
        activity.findViewById<ViewGroup>(android.R.id.content)?.findViewWithTag<View>(OVERLAY_TAG) != null

    fun closeIfOpen(activity: Activity): Boolean {
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return false
        val existing = root.findViewWithTag<View>(OVERLAY_TAG) ?: return false
        root.removeView(existing)
        return true
    }

    fun open(activity: Activity) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        closeIfOpen(activity)
        val d = activity.resources.displayMetrics.density
        val tf = SenviaPreferences.activeTypeface(activity)

        val overlay = LinearLayout(activity).apply {
            tag = OVERLAY_TAG
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            isClickable = true
            isFocusable = true
            setPadding((12 * d).toInt(), (18 * d).toInt(), (12 * d).toInt(), (12 * d).toInt())
            setOnApplyWindowInsetsListener { v, insets ->
                val top = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.statusBars()).top else insets.systemWindowInsetTop
                val bot = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.navigationBars()).bottom else insets.systemWindowInsetBottom
                v.setPadding((12 * d).toInt(), top + (8 * d).toInt(), (12 * d).toInt(), bot + (8 * d).toInt())
                insets
            }
        }

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(activity).apply {
                text = "🖧 SENVIAOS COMPUTE CLUSTER MESH (:8105)"
                typeface = tf
                textSize = 12.2f
                setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(Button(activity).apply {
                text = "Close"
                typeface = tf
                textSize = 10f
                isAllCaps = false
                setOnClickListener { closeIfOpen(activity) }
            })
        }
        overlay.addView(header)

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val statusTv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 10.2f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 12f * d, 1)
        }
        val rosterTv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 9.8f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 12f * d, 1)
        }

        fun renderRoster(roster: List<ClusterNodeInfo>, msg: String) {
            statusTv.text = msg
            val sb = StringBuilder()
            sb.appendLine("POOLED CAPACITY: ${roster.size} node(s) • ${roster.sumOf { it.cores }} cores • ${roster.sumOf { it.freeRamMb }} MB free RAM")
            sb.appendLine("------------------------------------------------------------")
            for (n in roster) {
                val flags = buildString {
                    if (n.isSelf) append("SELF ")
                    if (n.hasLlm) append("LLM ")
                    if (n.hasGpioPid) append("GPIO ")
                }.trim().ifEmpty { "WORKER" }
                sb.appendLine("${n.nodeId} | ${n.target} | ${n.cores}c/${n.freeRamMb}MB | ${n.hostPort} [$flags]")
            }
            rosterTv.text = sb.toString().trimEnd()
        }

        val seedInput = EditText(activity).apply {
            hint = "Peer IP:8105 (e.g. 192.168.1.50:8105)"
            typeface = Typeface.MONOSPACE
            textSize = 10.5f
            setSingleLine(true)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(0x8894A3B8.toInt())
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setPadding((8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
        }

        fun makeBtn(label: String, color: Int, onClick: () -> Unit): Button =
            Button(activity).apply {
                text = label; typeface = tf; textSize = 9.8f; isAllCaps = false
                setTextColor(color)
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, color, 10f * d, 1)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins((3 * d).toInt(), (4 * d).toInt(), (3 * d).toInt(), (4 * d).toInt())
                }
                setOnClickListener { onClick() }
            }

        val row1 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(makeBtn("🔍 Discover LAN", SenviaUiChrome.PRIMARY_CYAN) {
                SenviaClusterMeshEngine.discoverAndProbePeersAsync(activity, "") { r, m -> renderRoster(r, m) }
            })
            addView(makeBtn("➕ Join Peer", SenviaUiChrome.ACCENT_GOLD) {
                SenviaClusterMeshEngine.discoverAndProbePeersAsync(activity, seedInput.text?.toString().orEmpty()) { r, m ->
                    renderRoster(r, m)
                }
            })
        }
        val row2 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(makeBtn("🌿 9-Biome Sweep", SenviaUiChrome.PRIMARY_CYAN) {
                SenviaClusterMeshEngine.submitDistributedJobAsync(activity, "quadrivium_world_sweep") { rep ->
                    val txt = "9-BIOME SWEEP OK • ${rep.nodesParticipating} node(s) • ${"%.1f".format(Locale.US, rep.elapsedMs)}ms • quorum=${rep.quorumSha256}\n" +
                        rep.summaryLines.joinToString("\n")
                    statusTv.text = txt
                }
            })
            addView(makeBtn("⚡ Benchmark", SenviaUiChrome.ACCENT_GOLD) {
                SenviaClusterMeshEngine.submitDistributedJobAsync(activity, "compute_bench") { rep ->
                    val txt = "BENCHMARK OK • ${rep.totalShards} shards • ${rep.nodesParticipating} node(s) • ${"%.1f".format(Locale.US, rep.elapsedMs)}ms • quorum=${rep.quorumSha256}\n" +
                        rep.summaryLines.joinToString("\n")
                    statusTv.text = txt
                }
            })
        }
        val row3 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            val workerBtn = makeBtn(
                if (SenviaClusterMeshEngine.workerRunning) "⏹ Stop Worker" else "▶ Start Worker",
                SenviaUiChrome.PRIMARY_CYAN,
            ) {}
            workerBtn.setOnClickListener {
                val next = !SenviaClusterMeshEngine.workerRunning
                SenviaClusterMeshEngine.setWorkerEnabled(activity, next) { msg ->
                    workerBtn.text = if (SenviaClusterMeshEngine.workerRunning) "⏹ Stop Worker" else "▶ Start Worker"
                    renderRoster(SenviaClusterMeshEngine.activeRoster(), msg)
                }
            }
            addView(workerBtn)
            addView(makeBtn("🧠 Bind LLM", SenviaUiChrome.ACCENT_GOLD) {
                SenviaClusterMeshEngine.autoBindBestClusterLlmAsync(activity) { ok, msg ->
                    statusTv.text = msg
                    Toast.makeText(activity, msg, if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
                }
            })
        }
        val row4 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(makeBtn("⚙ Config & NetBIOS", SenviaUiChrome.PRIMARY_CYAN) {
                SenviaClusterNetworkAndNas.showClusterConfigAndNetbiosDialog(activity, tf) { msg ->
                    statusTv.text = msg
                    SenviaClusterMeshEngine.discoverAndProbePeersAsync(activity, "") { r, m -> renderRoster(r, m) }
                }
            })
            addView(makeBtn("🗄 Sync NAS Vault", SenviaUiChrome.ACCENT_GOLD) {
                SenviaClusterNetworkAndNas.syncNasVaultAsync(activity, SenviaClusterMeshEngine.activeRoster()) { msg ->
                    statusTv.text = msg
                    Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                }
            })
        }

        body.addView(statusTv)
        body.addView(seedInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = (6 * d).toInt()
        })
        body.addView(row1)
        body.addView(row2)
        body.addView(row3)
        body.addView(row4)
        body.addView(rosterTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = (6 * d).toInt()
        })
        scroll.addView(body)
        overlay.addView(scroll)
        renderRoster(SenviaClusterMeshEngine.activeRoster(), SenviaClusterMeshEngine.lastStatusSummary)
        content.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }
}
