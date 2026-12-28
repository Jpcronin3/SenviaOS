package com.senvia.workspace.firewall

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.audio.SenviaSystemTts
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.grove.GroveCab01Gate
import com.senvia.workspace.log.SenviaActivityLog
import com.senvia.workspace.net.SenviaCliNet
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.ui.SenviaSafeUi
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ln
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

object SenviaGuardEngine {
    const val COGNITIVE_CORE_COLLAPSE_LIMIT = 3
    const val GUARD_RULE_SCHEMA_VERSION = 2

    enum class GuardSecurityPosture(
        val id: String,
        val badge: String,
        val subtitle: String,
        val accentArgb: Int,
    ) {
        SOVEREIGN_STRICT(
            "sovereign_strict",
            "🛡 Sovereign Strict",
            "Default-deny all 3rd-party apps; keep core OS & approved sockets only",
            0xFF22D3EE.toInt(),
        ),
        BALANCED_SHIELD(
            "balanced_shield",
            "⚖ Balanced Shield",
            "Block dangerous ports (21/23/445/3389/5555/31337) + SSRF shield; prompt unknown",
            0xFF34D399.toInt(),
        ),
        LAN_DEV_STUDIO(
            "lan_dev",
            "🖧 LAN Dev Studio",
            "Allow local Senvia :8080/:8088/ADB development while restricting telemetry apps",
            0xFFFACC15.toInt(),
        ),
        AIRGAP_LOCKDOWN(
            "airgap_lockdown",
            "🔒 Airgap Lockdown",
            "Maximum zero-egress containment across all non-essential packages",
            0xFFEF4444.toInt(),
        ),
    }

    @Volatile var activePosture: GuardSecurityPosture = GuardSecurityPosture.BALANCED_SHIELD

    fun diagnoseEndpointAndPortRule(
        context: Context,
        rawEndpointOrHost: String,
        packageName: String = "com.senvia.workspace",
        protocol: String = "TCP",
    ): String {
        ensureLoaded(context)
        val parsed = parseEndpointHostPort(rawEndpointOrHost.trim())
            ?: return "INVALID ENDPOINT: Could not parse '$rawEndpointOrHost' (expected host:port, [ipv6]:port, or https://host:port)"
        val ipBytes = tryParseNumericIpBytes(parsed.host)
        val ssrfDenied = if (ipBytes != null) {
            isDeniedIpAddressBytes(ipBytes)
        } else {
            val low = parsed.host.lowercase(Locale.US)
            low == "localhost" || low.endsWith(".local") || low.endsWith(".localhost")
        }
        val port = if (parsed.port > 0) parsed.port else (if (parsed.scheme == "http") 80 else 443)
        val dangerousPort = restrictedPorts.contains(port)
        val watchedPort = watchPorts.contains(port)
        val canonKey = canonicalRuleKey(packageName, protocol, port)
        val explicitRule = synchronized(this) { rememberedRules[canonKey] }
        val ipKind = when (ipBytes?.size) {
            4 -> "Numeric IPv4 Literal (Offline Zero-DNS Validated)"
            16 -> "Numeric RFC-4291 IPv6 Literal (Offline Zero-DNS Validated)"
            else -> "DNS Hostname ('${parsed.host}')"
        }
        val verdict = when {
            explicitRule == false -> "BLOCKED (Explicit App:Port DENY rule $canonKey)"
            dangerousPort && explicitRule != true -> "RESTRICTED PORT ($port in high-risk lateral-movement blocklist)"
            ssrfDenied -> "SSRF / PRIVATE-CIDR SHIELDED (COMP_091 loopback/RFC1918/link-local/ULA match)"
            explicitRule == true -> "APPROVED (Explicit App:Port ALLOW rule $canonKey)"
            watchedPort -> "WATCHED SERVICE PORT ($port audited in Guard Ledger)"
            else -> "PERMITTED EGRESS (Public routable target under ${activePosture.badge})"
        }
        return "Target   : ${parsed.host}:$port (${protocol.uppercase(Locale.US)})\n" +
            "Address  : $ipKind\n" +
            "Rule Key : $canonKey\n" +
            "Verdict  : $verdict"
    }

    fun evaluatePolicyV3(
        context: Context,
        packageName: String,
        protocol: String,
        port: Int,
        endpoint: String,
        isSystemPackage: Boolean,
        approvedLocalDev: Boolean = (activePosture == GuardSecurityPosture.LAN_DEV_STUDIO),
    ): SenviaGuardPolicyV3.Result {
        ensureLoaded(context)
        val normPkg = packageName.trim().ifEmpty { "unknown.package" }
        val normProto = protocol.trim().uppercase(Locale.US).ifEmpty { "TCP" }
        val clampedPort = port.coerceIn(0, 65535)
        val globalRule = if (clampedPort in 1..65535) {
            synchronized(this) { rememberedRules[canonicalRuleKey("*", normProto, clampedPort)] }
        } else null
        val appRule = if (clampedPort in 1..65535) {
            synchronized(this) { rememberedRules[canonicalRuleKey(normPkg, normProto, clampedPort)] }
        } else null
        val postureV3 = when (activePosture) {
            GuardSecurityPosture.SOVEREIGN_STRICT -> SenviaGuardPolicyV3.Posture.SOVEREIGN_STRICT
            GuardSecurityPosture.BALANCED_SHIELD -> SenviaGuardPolicyV3.Posture.BALANCED_SHIELD
            GuardSecurityPosture.LAN_DEV_STUDIO -> SenviaGuardPolicyV3.Posture.LAN_DEV_STUDIO
            GuardSecurityPosture.AIRGAP_LOCKDOWN -> SenviaGuardPolicyV3.Posture.AIRGAP_LOCKDOWN
        }
        val dstDenied = isSsrfDeniedIp(endpoint) || clampedPort in restrictedPorts
        val evidenceRec = if (clampedPort in 1..65535) {
            SenviaGuardEnforcementEvidenceV3.get(canonicalRuleKey(normPkg, normProto, clampedPort))
        } else null
        val evidenceV3 = when (evidenceRec?.state) {
            SenviaGuardEnforcementEvidenceV3.State.APPLIED_CONFIRMED -> SenviaGuardPolicyV3.Evidence.APPLIED_CONFIRMED
            SenviaGuardEnforcementEvidenceV3.State.APPLY_REQUESTED -> SenviaGuardPolicyV3.Evidence.APPLY_REQUESTED
            SenviaGuardEnforcementEvidenceV3.State.UNAVAILABLE,
            SenviaGuardEnforcementEvidenceV3.State.FAILED -> SenviaGuardPolicyV3.Evidence.UNAVAILABLE
            else -> SenviaGuardPolicyV3.Evidence.POLICY_ONLY
        }
        val res = SenviaGuardPolicyV3.evaluate(
            SenviaGuardPolicyV3.Input(
                packageName = normPkg,
                protocol = normProto,
                port = clampedPort,
                isSystemPackage = isSystemPackage,
                destinationDenied = dstDenied,
                destinationVerified = endpoint.isNotBlank() && !endpoint.startsWith("0.0.0.0"),
                globalRule = globalRule,
                appRule = appRule,
                posture = postureV3,
                approvedLocalDevelopment = approvedLocalDev,
            ),
        )
        return res.copy(evidence = evidenceV3)
    }

    @Synchronized
    fun setExplicitCanonicalPortRule(context: Context, packageName: String, protocol: String, port: Int, approve: Boolean): String {
        ensureLoaded(context)
        val key = canonicalRuleKey(packageName, protocol, port)
        rememberedRules[key] = approve
        saveRules(context)
        SenviaGuardEnforcementEvidenceV3.record(
            key,
            SenviaGuardEnforcementEvidenceV3.State.APPLY_REQUESTED,
            "${if (approve) "ALLOW" else "DENY"} saved; awaiting backend apply",
        )
        appendGuardActivity("RULE", "${if (approve) "APPROVED" else "BLOCKED"} canonical rule $key", context)
        return key
    }

    sealed class GuardOpResult(open val summary: String) {
        data class Success(override val summary: String, val checkedCount: Int = 0) : GuardOpResult(summary)
        data class Partial(override val summary: String, val unreadablePaths: Int = 0) : GuardOpResult(summary)
        data class Failure(override val summary: String) : GuardOpResult(summary)
        data class Cancelled(override val summary: String) : GuardOpResult(summary)
        data class DuplicateSuppressed(override val summary: String) : GuardOpResult(summary)
    }

    data class ParsedEndpoint(
        val scheme: String?,
        val host: String,
        val port: Int,
    )

    data class PendingPortAlert(
        val key: String,
        val packageName: String,
        val shortAppName: String,
        val port: Int,
        val protocol: String,
        val destination: String,
        val reason: String,
    )

    data class NetworkConnectionEntry(
        val idKey: String,
        val packageName: String,
        val appLabel: String,
        val isSystemPackage: Boolean,
        val protocol: String,
        val localEndpoint: String,
        val remoteEndpoint: String,
        val remotePort: Int,
        val socketState: String,
        val status: String, // LIVE_ACTIVE | RESTRICTED | PENDING | APPROVED
        val lastSeenMs: Long,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    // Authoritative map keyed strictly by canonical `packageName|PROTOCOL|port`
    private val rememberedRules = LinkedHashMap<String, Boolean>()
    private val pendingAlerts = LinkedHashMap<String, PendingPortAlert>()
    private val retainedConnections = LinkedHashMap<String, NetworkConnectionEntry>()
    private val bannerListeners = CopyOnWriteArrayList<() -> Unit>()
    private val logListeners = CopyOnWriteArrayList<(String) -> Unit>()
    private val restrictedPorts = setOf(21, 23, 135, 137, 139, 445, 1433, 3389, 4444, 5555, 6667, 31337)
    private val watchPorts = setOf(22, 8088, 9001, 9050)
    private val networkTestRunning = AtomicBoolean(false)
    private val integrityScanRunning = AtomicBoolean(false)
    private val coreCurlRunning = AtomicBoolean(false)
    @Volatile private var loaded = false

    fun canonicalRuleKey(packageName: String, protocol: String, port: Int): String {
        val normPkg = packageName.trim().ifEmpty { "unknown.package" }
        val normProto = protocol.trim().uppercase(Locale.US).ifEmpty { "TCP" }
        require(port in 0..65535) { "Invalid guard port: $port" }
        val normPort = port
        return "$normPkg|$normProto|$normPort"
    }

    /**
     * Step 1 of Section 17 SSRF Pipeline: Pure URI / `host:port` / `[ipv6]:port` parser.
     */
    fun parseEndpointHostPort(rawEndpoint: String): ParsedEndpoint? {
        val trimmed = rawEndpoint.trim()
        if (trimmed.isEmpty()) return null
        if ("://" in trimmed) {
            val parsedUri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            val rawHost = parsedUri.host?.trim().orEmpty()
            if (rawHost.isEmpty()) return null
            val cleanHost = rawHost.removeSurrounding("[", "]").substringBefore('%')
            if (cleanHost.isEmpty()) return null
            return ParsedEndpoint(
                scheme = parsedUri.scheme?.lowercase(Locale.US),
                host = cleanHost,
                port = if (parsedUri.port >= 0) parsedUri.port else 0,
            )
        }
        val authority = trimmed.substringBefore('/').trim()
        if (authority.isEmpty()) return null
        if (authority.startsWith("[")) {
            val closeIdx = authority.indexOf(']')
            if (closeIdx <= 1) return null
            val ipv6Host = authority.substring(1, closeIdx).substringBefore('%').trim()
            if (ipv6Host.isEmpty()) return null
            val afterBracket = authority.substring(closeIdx + 1)
            val port = if (afterBracket.startsWith(":")) {
                afterBracket.removePrefix(":").toIntOrNull() ?: return null
            } else {
                0
            }
            return ParsedEndpoint(null, ipv6Host, port.coerceIn(0, 65535))
        }
        val colonCount = authority.count { it == ':' }
        if (colonCount == 1) {
            val hostPart = authority.substringBefore(':').trim()
            val portPart = authority.substringAfter(':').trim()
            val portNum = portPart.toIntOrNull() ?: return null
            if (hostPart.isEmpty() || portNum !in 0..65535) return null
            return ParsedEndpoint(null, hostPart, portNum)
        }
        // Bare IPv4, bare IPv6 (2+ colons, optional %zone), or bare hostname
        val cleanBare = authority.substringBefore('%').trim()
        return if (cleanBare.isNotEmpty()) ParsedEndpoint(null, cleanBare, 0) else null
    }

    private fun tryParseIpv4DottedQuad(literal: String): ByteArray? {
        val parts = literal.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for (i in 0 until 4) {
            val seg = parts[i]
            if (seg.isEmpty() || seg.length > 3 || !seg.all { it in '0'..'9' }) return null
            if (seg.length > 1 && seg[0] == '0') return null // Reject ambiguous octal-style leading zeros!
            val v = seg.toIntOrNull() ?: return null
            if (v !in 0..255) return null
            out[i] = v.toByte()
        }
        return out
    }

    /**
     * Step 2 of Section 17 SSRF Pipeline: Pure numeric IPv4 / RFC-4291 IPv6 literal parser.
     * Never performs DNS resolution. Returns 4-byte IPv4 or 16-byte IPv6 array, or null if hostname.
     */
    fun tryParseNumericIpBytes(hostLiteral: String): ByteArray? {
        val clean = hostLiteral.trim().removeSurrounding("[", "]").substringBefore('%')
        if (clean.isEmpty()) return null
        if (':' !in clean) {
            return tryParseIpv4DottedQuad(clean)
        }
        // RFC 4291 IPv6 literal (including `::` compression and `::ffff:127.0.0.1` IPv4 tail)
        var working = clean.lowercase(Locale.US)
        var embeddedIpv4: ByteArray? = null
        if ('.' in working) {
            val lastColon = working.lastIndexOf(':')
            if (lastColon < 0) return null
            embeddedIpv4 = tryParseIpv4DottedQuad(working.substring(lastColon + 1)) ?: return null
            val hi = ((embeddedIpv4[0].toInt() and 0xFF) shl 8) or (embeddedIpv4[1].toInt() and 0xFF)
            val lo = ((embeddedIpv4[2].toInt() and 0xFF) shl 8) or (embeddedIpv4[3].toInt() and 0xFF)
            working = working.substring(0, lastColon + 1) +
                String.format(Locale.US, "%x:%x", hi, lo)
        }
        val doubleColonCount = Regex("::").findAll(working).count()
        if (doubleColonCount > 1) return null
        val groups: List<String> = if (doubleColonCount == 1) {
            val leftRaw = working.substringBefore("::")
            val rightRaw = working.substringAfter("::")
            if (leftRaw.endsWith(":") || rightRaw.startsWith(":")) return null
            val leftList = if (leftRaw.isEmpty()) emptyList() else leftRaw.split(':')
            val rightList = if (rightRaw.isEmpty()) emptyList() else rightRaw.split(':')
            val missing = 8 - (leftList.size + rightList.size)
            if (missing < 1) return null
            leftList + List(missing) { "0" } + rightList
        } else {
            val split = working.split(':')
            if (split.size != 8) return null
            split
        }
        if (groups.size != 8) return null
        val out = ByteArray(16)
        for (i in 0 until 8) {
            val g = groups[i]
            if (g.isEmpty() || g.length > 4) return null
            val value = g.toIntOrNull(16) ?: return null
            out[i * 2] = ((value ushr 8) and 0xFF).toByte()
            out[i * 2 + 1] = (value and 0xFF).toByte()
        }
        return out
    }

    /**
     * Step 3 of Section 17 SSRF Pipeline: Pure byte-level IPv4/IPv6 denied-range classifier.
     * Covers unspecified, loopback, RFC1918 private, RFC6598 CGNAT (100.64/10), link-local (169.254/16 & fe80::/10),
     * IPv4-mapped/compatible/NAT64 IPv6 (`::ffff:0:0/96`, `64:ff9b::/96`), ULA (`fc00::/7`), site-local (`fec0::/10`),
     * multicast (`224.0.0.0/4` & `ff00::/8`), and reserved/broadcast (`240.0.0.0/4`, `255.255.255.255`).
     */
    fun isDeniedIpAddressBytes(bytes: ByteArray): Boolean {
        if (bytes.size == 4) {
            val o0 = bytes[0].toInt() and 0xFF
            val o1 = bytes[1].toInt() and 0xFF
            val o2 = bytes[2].toInt() and 0xFF
            if (o0 == 0) return true // 0.0.0.0/8 unspecified / this-host
            if (o0 == 10) return true // 10.0.0.0/8 private
            if (o0 == 100 && (o1 and 0xC0) == 64) return true // 100.64.0.0/10 CGNAT
            if (o0 == 127) return true // 127.0.0.0/8 loopback
            if (o0 == 169 && o1 == 254) return true // 169.254.0.0/16 link-local / metadata
            if (o0 == 172 && o1 in 16..31) return true // 172.16.0.0/12 private
            if (o0 == 192 && o1 == 0 && o2 == 0) return true // 192.0.0.0/24 IETF protocol assignments
            if (o0 == 192 && o1 == 168) return true // 192.168.0.0/16 private
            if (o0 == 198 && (o1 == 18 || o1 == 19)) return true // 198.18.0.0/15 benchmark
            if ((o0 and 0xF0) == 0xE0) return true // 224.0.0.0/4 multicast
            if ((o0 and 0xF0) == 0xF0) return true // 240.0.0.0/4 reserved & 255.255.255.255 broadcast
            return false
        }
        if (bytes.size == 16) {
            val allZero16 = (0 until 16).all { bytes[it].toInt() == 0 }
            if (allZero16) return true // ::/128 unspecified
            val allZeroPrefix15 = (0 until 15).all { bytes[it].toInt() == 0 }
            if (allZeroPrefix15 && (bytes[15].toInt() and 0xFF) == 1) return true // ::1/128 loopback

            val ipv4Mapped = (0 until 10).all { bytes[it].toInt() == 0 } &&
                (bytes[10].toInt() and 0xFF) == 0xFF &&
                (bytes[11].toInt() and 0xFF) == 0xFF
            if (ipv4Mapped) {
                return isDeniedIpAddressBytes(byteArrayOf(bytes[12], bytes[13], bytes[14], bytes[15]))
            }

            val ipv4Compatible = (0 until 12).all { bytes[it].toInt() == 0 }
            if (ipv4Compatible) {
                return isDeniedIpAddressBytes(byteArrayOf(bytes[12], bytes[13], bytes[14], bytes[15]))
            }

            val nat64WellKnown = (bytes[0].toInt() and 0xFF) == 0x00 &&
                (bytes[1].toInt() and 0xFF) == 0x64 &&
                (bytes[2].toInt() and 0xFF) == 0xFF &&
                (bytes[3].toInt() and 0xFF) == 0x9B &&
                (4 until 12).all { bytes[it].toInt() == 0 }
            if (nat64WellKnown) {
                return isDeniedIpAddressBytes(byteArrayOf(bytes[12], bytes[13], bytes[14], bytes[15]))
            }

            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if ((b0 and 0xFE) == 0xFC) return true // fc00::/7 unique local
            if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true // fe80::/10 link-local
            if (b0 == 0xFE && (b1 and 0xC0) == 0xC0) return true // fec0::/10 site-local
            if (b0 == 0xFF) return true // ff00::/8 multicast
            return false
        }
        return true
    }

    /**
     * COMP_091 — SSRF-safe CIDR, IPv4-mapped IPv6 (`::ffff:`), multicast & DNS hostname validator.
     * - Numeric IPv4/IPv6 literals are classified strictly offline without triggering DNS.
     * - Non-numeric hostnames fail closed on malformed syntax, `.localhost`/`.local` domains,
     *   DNS failure, or if ANY resolved A/AAAA record falls into a denied CIDR range.
     */
    fun isSsrfDeniedIp(rawHostOrEndpoint: String): Boolean {
        val parsed = parseEndpointHostPort(rawHostOrEndpoint) ?: return true
        val host = parsed.host.trim()
        if (host.isEmpty()) return true
        val low = host.lowercase(Locale.US).trimEnd('.')
        if (low == "localhost" || low.endsWith(".localhost") || low.endsWith(".local") || low == "ip6-localhost" || low == "ip6-loopback") {
            return true
        }
        val numericBytes = tryParseNumericIpBytes(host)
        if (numericBytes != null) {
            return isDeniedIpAddressBytes(numericBytes)
        }
        // Reject disguised numeric IPv4 (octal/hex/integer forms like 0177.0.0.1 or 2130706433) before DNS
        if (host.all { it.isDigit() || it == '.' || it == 'x' || it == 'X' }) {
            return true
        }
        val resolved = runCatching { InetAddress.getAllByName(host) }.getOrNull()
        if (resolved.isNullOrEmpty()) return true
        return resolved.any { addr -> isDeniedIpAddressBytes(addr.address) }
    }

    /**
     * Human-readable short badge for compact UI surfaces ONLY (never used as a storage/rule key).
     */
    fun shortAppName(pkgOrBin: String): String {
        val tail = pkgOrBin.trim().substringAfterLast('/').substringBefore('|').substringBefore(':')
        val leaf = if ('.' in tail) tail.substringAfterLast('.') else tail
        return leaf.ifEmpty { "app" }.take(14).lowercase(Locale.US)
    }

    private fun rulesFile(context: Context): File {
        val de = context.applicationContext.createDeviceProtectedStorageContext()
        return File(de.filesDir, "senvia_guard_app_port_rules.tsv")
    }

    private fun sharedAutoRulesJsonFile(context: Context): File {
        val magiskGuard = File("/data/adb/senvia/guard/auto_rules.json")
        if (magiskGuard.parentFile?.canWrite() == true) return magiskGuard
        val de = context.applicationContext.createDeviceProtectedStorageContext()
        return File(File(de.filesDir, "guard").apply { mkdirs() }, "auto_rules.json")
    }

    fun exportedJsonFile(context: Context): File {
        val hasShared = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
        val dir = File(Environment.getExternalStorageDirectory(), "Senvia/Config")
        if (hasShared && (dir.isDirectory || runCatching { dir.mkdirs() }.getOrDefault(false))) {
            if (dir.canWrite()) return File(dir, "guard_network_rules_export.json")
        }
        return File(context.applicationContext.filesDir, "guard_network_rules_export.json")
    }

    fun exportedCsvFile(context: Context): File {
        val hasShared = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
        val dir = File(Environment.getExternalStorageDirectory(), "Senvia/Config")
        if (hasShared && (dir.isDirectory || runCatching { dir.mkdirs() }.getOrDefault(false))) {
            if (dir.canWrite()) return File(dir, "guard_network_connections.csv")
        }
        return File(context.applicationContext.filesDir, "guard_network_connections.csv")
    }

    private fun writeTextAtomicallyChecked(target: File, content: String): Boolean {
        val parent = target.parentFile ?: return false
        if (!parent.isDirectory && !parent.mkdirs()) return false
        val tmp = File(parent, "${target.name}.tmp")
        return runCatching {
            val bytes = content.toByteArray(StandardCharsets.UTF_8)
            FileOutputStream(tmp).use { fos ->
                fos.write(bytes)
                fos.fd.sync()
            }
            val ok = if (tmp.renameTo(target)) {
                target.isFile && target.length() == bytes.size.toLong()
            } else {
                FileOutputStream(target).use { fos ->
                    fos.write(bytes)
                    fos.fd.sync()
                }
                tmp.delete()
                target.isFile && target.length() == bytes.size.toLong()
            }
            ok
        }.getOrElse {
            runCatching { tmp.delete() }
            false
        }
    }

    private fun migrateRuleKeyOrNull(rawKey: String): List<String> {
        val trimmed = rawKey.trim()
        if ('|' in trimmed) {
            val parts = trimmed.split('|')
            if (parts.size >= 3) {
                val pkg = parts[0].trim()
                val proto = parts[1].trim().uppercase(Locale.US).ifEmpty { "TCP" }
                val port = parts[2].trim().toIntOrNull()
                if (pkg.isNotEmpty() && port != null && port in 0..65535) {
                    return listOf(canonicalRuleKey(pkg, proto, port))
                }
            }
            return emptyList()
        }
        if (':' in trimmed) {
            val pkgCandidate = trimmed.substringBefore(':').trim()
            val port = trimmed.substringAfter(':').trim().toIntOrNull() ?: return emptyList()
            // Only migrate legacy `pkg:port` entries when `pkgCandidate` is an unambiguous full package name (`.` present).
            if ('.' in pkgCandidate && port in 0..65535) {
                return listOf(
                    canonicalRuleKey(pkgCandidate, "TCP", port),
                    canonicalRuleKey(pkgCandidate, "UDP", port),
                )
            }
        }
        return emptyList()
    }

    @Synchronized
    fun ensureLoaded(context: Context): Boolean {
        GuardLogRepository.bindContext(context)
        if (loaded) return true
        val stagedRules = LinkedHashMap<String, Boolean>()
        val stagedPending = LinkedHashMap<String, PendingPortAlert>()

        val rf = rulesFile(context)
        if (rf.isFile) {
            val rfAttempt = runCatching {
                rf.forEachLine { line ->
                    val parts = line.trim().split('\t')
                    if (parts.size >= 4) {
                        val pkg = parts[0].trim()
                        val proto = parts[1].trim().uppercase(Locale.US).ifEmpty { "TCP" }
                        val port = parts[2].toIntOrNull() ?: return@forEachLine
                        val allow = parts[3].equals("APPROVE", ignoreCase = true)
                        if (pkg.isNotEmpty()) {
                            stagedRules[canonicalRuleKey(pkg, proto, port)] = allow
                        }
                    } else if (parts.size == 3) {
                        val pkgCandidate = parts[0].trim()
                        val port = parts[1].toIntOrNull() ?: return@forEachLine
                        val allow = parts[2].equals("APPROVE", ignoreCase = true)
                        if ('.' in pkgCandidate) {
                            stagedRules[canonicalRuleKey(pkgCandidate, "TCP", port)] = allow
                        }
                    }
                }
            }
            if (rfAttempt.isFailure) return false
        }

        val jf = sharedAutoRulesJsonFile(context)
        if (jf.isFile) {
            val jfAttempt = runCatching {
                val root = JSONObject(jf.readText(StandardCharsets.UTF_8))
                val rulesObj = root.optJSONObject("rules")
                if (rulesObj != null) {
                    val keys = rulesObj.keys()
                    while (keys.hasNext()) {
                        val rawKey = keys.next()
                        val decision = rulesObj.optBoolean(rawKey, false)
                        for (canon in migrateRuleKeyOrNull(rawKey)) {
                            if (!stagedRules.containsKey(canon)) {
                                stagedRules[canon] = decision
                            }
                        }
                    }
                }
                val pendArr = root.optJSONArray("pendingAlerts")
                if (pendArr != null) {
                    for (i in 0 until pendArr.length()) {
                        val o = pendArr.getJSONObject(i)
                        val pkg = o.optString("packageName", "").trim()
                        val proto = o.optString("protocol", "TCP").trim().uppercase(Locale.US).ifEmpty { "TCP" }
                        val port = o.optInt("port", 0)
                        val k = if (pkg.isNotEmpty()) {
                            canonicalRuleKey(pkg, proto, port)
                        } else {
                            o.optString("key", "").trim()
                        }
                        if (k.isNotEmpty()) {
                            stagedPending[k] = PendingPortAlert(
                                key = k,
                                packageName = pkg,
                                shortAppName = o.optString("shortAppName", shortAppName(pkg.ifEmpty { k })),
                                port = port,
                                protocol = proto,
                                destination = o.optString("destination", "0.0.0.0:0"),
                                reason = o.optString("reason", "RESTRICTED_TRAFFIC"),
                            )
                        }
                    }
                }
            }
            if (jfAttempt.isFailure) return false
        }

        rememberedRules.clear()
        rememberedRules.putAll(stagedRules)
        pendingAlerts.clear()
        pendingAlerts.putAll(stagedPending)
        loaded = true
        return true
    }

    @Synchronized
    fun saveRules(context: Context): Boolean {
        val sb = StringBuilder()
        val jsonRules = JSONObject()
        for ((k, allow) in rememberedRules) {
            val parts = k.split('|')
            if (parts.size >= 3) {
                sb.append(parts[0]).append('\t')
                    .append(parts[1]).append('\t')
                    .append(parts[2]).append('\t')
                    .append(if (allow) "APPROVE" else "DENY").append('\n')
            }
            jsonRules.put(k, allow)
        }
        val tsvOk = writeTextAtomicallyChecked(rulesFile(context), sb.toString())

        val pendArr = JSONArray()
        for (p in pendingAlerts.values) {
            pendArr.put(
                JSONObject().apply {
                    put("key", p.key)
                    put("packageName", p.packageName)
                    put("shortAppName", p.shortAppName)
                    put("port", p.port)
                    put("protocol", p.protocol)
                    put("destination", p.destination)
                    put("reason", p.reason)
                }
            )
        }
        val payload = JSONObject().apply {
            put("schemaVersion", GUARD_RULE_SCHEMA_VERSION)
            put("updatedAtMs", System.currentTimeMillis())
            put("rules", jsonRules)
            put("pendingAlerts", pendArr)
        }
        val jsonOk = writeTextAtomicallyChecked(sharedAutoRulesJsonFile(context), payload.toString(2) + "\n")
        // Mirror valid canonical 1..65535 rules into V3 atomic backup repository (non-fatal companion store)
        runCatching {
            val validV3 = LinkedHashMap<String, Boolean>(rememberedRules.size)
            for ((rk, rAllow) in rememberedRules) {
                val pts = rk.split('|')
                val pNum = pts.getOrNull(2)?.toIntOrNull() ?: 0
                if (pts.size == 3 && pts[0].isNotBlank() && pts[1] in setOf("TCP", "UDP", "TCP6", "UDP6") && pNum in 1..65535) {
                    validV3[rk] = rAllow
                }
            }
            SenviaGuardRuleRepositoryV3(context).save(validV3)
        }
        return tsvOk && jsonOk
    }

    fun addBannerListener(l: () -> Unit) {
        bannerListeners.addIfAbsent(l)
    }

    fun removeBannerListener(l: () -> Unit) {
        bannerListeners.remove(l)
    }

    fun addLogListener(l: (String) -> Unit) {
        logListeners.addIfAbsent(l)
    }

    fun removeLogListener(l: (String) -> Unit) {
        logListeners.remove(l)
    }

    @Synchronized
    fun listPendingAlerts(context: Context): List<PendingPortAlert> {
        ensureLoaded(context)
        runCatching {
            val fwRules = SenviaWorkspaceRoot.get(context.applicationContext).firewallRules
            for (req in fwRules.listAccessRequests()) {
                val parsed = parseEndpointHostPort(req.destination)
                val port = parsed?.port?.takeIf { it > 0 } ?: 443
                val shortApp = shortAppName(req.packageName)
                val k = canonicalRuleKey(req.packageName, req.protocol, port)
                if (!pendingAlerts.containsKey(k)) {
                    pendingAlerts[k] = PendingPortAlert(
                        key = k,
                        packageName = req.packageName,
                        shortAppName = shortApp,
                        port = port,
                        protocol = req.protocol.trim().uppercase(Locale.US).ifEmpty { "TCP" },
                        destination = req.destination,
                        reason = "RESTRICTED_TRAFFIC (${req.attemptCount}x)",
                    )
                }
            }
        }
        return ArrayList(pendingAlerts.values)
    }

    @Synchronized
    fun rememberedRuleCount(context: Context): Int {
        ensureLoaded(context)
        return rememberedRules.size
    }

    fun appendGuardActivity(tag: String, message: String, context: Context? = null) {
        SenviaActivityLog.emit(SenviaActivityLog.Tag.GUARD, "[$tag] $message")
        val line = GuardLogRepository.append(context, tag, message)
        mainHandler.post {
            for (l in logListeners) runCatching { l(line) }
        }
    }

    fun readGuardActivityTail(maxLines: Int = 220, context: Context? = null): String =
        GuardLogRepository.readTail(context, maxLines)

    fun clearGuardActivityLog(context: Context): Boolean =
        GuardLogRepository.clear(context)

    fun onPacketIntercepted(context: Context, pkg: String, dstEndpoint: String, proto: String) {
        ensureLoaded(context)
        val normPkg = pkg.trim().ifEmpty { "unknown.package" }
        val normProto = proto.trim().uppercase(Locale.US).ifEmpty { "TCP" }
        val shortApp = shortAppName(normPkg)
        val parsed = parseEndpointHostPort(dstEndpoint)
        val port = parsed?.port ?: 0
        val key = canonicalRuleKey(normPkg, normProto, port)

        val saved = synchronized(this) { rememberedRules[key] }
        if (saved == false || (saved == true && !isSsrfDeniedIp(dstEndpoint))) {
            SenviaGuardEnforcementEvidenceV3.record(
                key,
                SenviaGuardEnforcementEvidenceV3.State.OBSERVED,
                "Retained rule ${if (saved == true) "ALLOW" else "DENY"} -> $dstEndpoint",
            )
            appendGuardActivity(
                if (saved) "ALLOW_RULE" else "REJECT_RULE",
                "$normPkg [$normProto:$port -> $dstEndpoint] handled by retained rule",
                context,
            )
            if (saved) {
                runCatching { SenviaWorkspaceRoot.get(context).firewallRules.approveAccessRequest(normPkg) }
            }
            return
        }

        val cidrHit = isSsrfDeniedIp(dstEndpoint)
        val reason = when {
            port in restrictedPorts && cidrHit -> "SIG.CIDR_RESTRICTED_PORT_$port"
            port in restrictedPorts -> "SIG.RESTRICTED_PORT_$port"
            cidrHit -> "SIG.SSRF_CIDR_DENY_$normProto"
            else -> "RESTRICTED_TRAFFIC_$normProto"
        }
        var added = false
        synchronized(this) {
            if (!pendingAlerts.containsKey(key)) {
                pendingAlerts[key] = PendingPortAlert(
                    key = key,
                    packageName = normPkg,
                    shortAppName = shortApp,
                    port = port,
                    protocol = normProto,
                    destination = dstEndpoint,
                    reason = reason,
                )
                saveRules(context)
                added = true
            }
        }
        SenviaGuardEnforcementEvidenceV3.record(
            key,
            SenviaGuardEnforcementEvidenceV3.State.OBSERVED,
            "$reason -> $dstEndpoint",
        )
        appendGuardActivity("RESTRICTED", "$normPkg [$normProto:$port] -> $dstEndpoint ($reason) awaiting Approve/Reject", context)
        if (port in restrictedPorts || cidrHit) {
            GroveCab01Gate.appendLedgerAndProvenanceGlyph("guard_breach_contained", "pkg=$normPkg;proto=$normProto;port=$port;reason=$reason", transmuteBreachGlyph = true)
        }
        if (added) {
            SenviaSystemTts.speak(context, "Network prompt: $shortApp port $port.", urgentFlush = port in restrictedPorts)
            notifyBanners()
        }
    }

    fun resolveAppPortAlert(context: Context, key: String, approve: Boolean, sourceScreen: String): Boolean {
        ensureLoaded(context)
        var removed: PendingPortAlert? = null
        var resolvedCanonical = key
        val rulesPersisted: Boolean = synchronized(this) {
            val popped = pendingAlerts.remove(key)
            removed = popped
            val canonical = if (popped != null && popped.packageName.isNotBlank()) {
                canonicalRuleKey(popped.packageName, popped.protocol, popped.port)
            } else {
                migrateRuleKeyOrNull(key).firstOrNull() ?: key
            }
            resolvedCanonical = canonical
            rememberedRules[canonical] = approve
            saveRules(context)
        }

        val pkg = removed?.packageName?.takeIf { it.isNotBlank() }
            ?: key.substringBefore('|').substringBefore(':').takeIf { '.' in it }.orEmpty()
        val fwRules = runCatching { SenviaWorkspaceRoot.get(context).firewallRules }.getOrNull()
        val fwPersisted = if (pkg.isNotEmpty() && fwRules != null) {
            if (approve) fwRules.approveAccessRequest(pkg) else fwRules.rejectAccessRequest(pkg)
        } else {
            true
        }

        val allPersisted = rulesPersisted && fwPersisted
        val label = removed?.let { "${it.packageName}|${it.protocol}|${it.port}" } ?: key
        SenviaGuardEnforcementEvidenceV3.record(
            resolvedCanonical,
            SenviaGuardEnforcementEvidenceV3.State.APPLY_REQUESTED,
            "${if (approve) "APPROVED" else "REJECTED"} via $sourceScreen (saved=$allPersisted)",
        )
        appendGuardActivity(
            if (approve) "APPROVED" else "REJECTED",
            if (allPersisted) {
                "[$label] via $sourceScreen — Rule saved"
            } else {
                "[$label] via $sourceScreen — Applied in memory, WARNING: disk persistence failed"
            },
            context,
        )
        GroveCab01Gate.appendLedgerAndProvenanceGlyph(
            eventKind = if (approve) "consentgranted" else "consentrevoked",
            scopeOrDetail = "scope=guard_rule;rule=$label;persisted=$allPersisted;surface=$sourceScreen",
            transmuteBreachGlyph = !approve,
        )
        notifyBanners()
        return allPersisted
    }

    fun resolveAllPendingAlerts(context: Context, approveAll: Boolean, sourceScreen: String): Int {
        ensureLoaded(context)
        val snapshot = listPendingAlerts(context)
        for (a in snapshot) {
            resolveAppPortAlert(context, a.key, approve = approveAll, sourceScreen = sourceScreen)
        }
        runCatching {
            val fw = SenviaWorkspaceRoot.get(context.applicationContext).firewallRules
            if (approveAll) fw.approveAllPendingRequests() else fw.rejectAllPendingRequests()
        }
        notifyBanners()
        return snapshot.size
    }

    private fun decodeProcHexIpPort(hexIpPort: String): Pair<String, Int> {
        val ipHex = hexIpPort.substringBefore(':')
        val port = hexIpPort.substringAfter(':', "0").toIntOrNull(16) ?: 0
        if (ipHex.length == 8) {
            val b0 = ipHex.substring(6, 8).toIntOrNull(16) ?: 0
            val b1 = ipHex.substring(4, 6).toIntOrNull(16) ?: 0
            val b2 = ipHex.substring(2, 4).toIntOrNull(16) ?: 0
            val b3 = ipHex.substring(0, 2).toIntOrNull(16) ?: 0
            return "$b0.$b1.$b2.$b3" to port
        }
        if (ipHex.startsWith("0000000000000000FFFF0000", ignoreCase = true) && ipHex.length == 32) {
            val v4 = ipHex.substring(24, 32)
            val b0 = v4.substring(6, 8).toIntOrNull(16) ?: 0
            val b1 = v4.substring(4, 6).toIntOrNull(16) ?: 0
            val b2 = v4.substring(2, 4).toIntOrNull(16) ?: 0
            val b3 = v4.substring(0, 2).toIntOrNull(16) ?: 0
            return "$b0.$b1.$b2.$b3" to port
        }
        return (if (ipHex.all { it == '0' }) "::" else "ipv6:${ipHex.takeLast(8).lowercase(Locale.US)}") to port
    }

    private fun tcpStateName(hexSt: String): String = when (hexSt.uppercase(Locale.US)) {
        "01" -> "ESTABLISHED"
        "02" -> "SYN_SENT"
        "03" -> "SYN_RECV"
        "06" -> "TIME_WAIT"
        "08" -> "CLOSE_WAIT"
        "0A" -> "LISTEN"
        else -> "ACTIVE"
    }

    /**
     * Enumerates live/active sockets from `/proc/net/tcp*` & `udp*` merged with currently
     * restricted requests and retained package rules across both apps and `com.android.*` system packages.
     *
     * Verified `/proc/net/tcp*` column indices:
     *   0=sl, 1=local_address, 2=rem_address, 3=st, 4=tx_queue:rx_queue, 5=tr:tm->when, 6=retrnsmt, 7=uid
     * Listening/unconnected sockets (`st == 0A` or `remPort == 0`) keep `remotePort = 0` so local bind ports
     * are never misclassified as outbound remote restricted ports.
     */
    @Synchronized
    fun scanLiveAndRetainedConnections(context: Context): List<NetworkConnectionEntry> {
        ensureLoaded(context)
        val appCtx = context.applicationContext
        val pm = appCtx.packageManager
        val fwRules = runCatching { SenviaWorkspaceRoot.get(appCtx).firewallRules }.getOrNull()
        val now = System.currentTimeMillis()

        val procSources = listOf(
            "/proc/net/tcp" to "TCP",
            "/proc/net/tcp6" to "TCP6",
            "/proc/net/udp" to "UDP",
            "/proc/net/udp6" to "UDP6",
        )

        for ((path, proto) in procSources) {
            val pf = File(path)
            if (!pf.canRead()) continue
            runCatching {
                pf.readLines().drop(1).take(160).forEach { ln ->
                    val cols = ln.trim().split(Regex("\\s+"))
                    if (cols.size >= 8) {
                        val (locIp, locPort) = decodeProcHexIpPort(cols[1])
                        val (remIp, remPort) = decodeProcHexIpPort(cols[2])
                        val rawStateHex = cols[3].uppercase(Locale.US)
                        val isListenOrUnconnected = rawStateHex == "0A" || (remPort == 0 && (remIp == "0.0.0.0" || remIp == "::"))
                        val stateLbl = if (isListenOrUnconnected && proto.startsWith("UDP")) "UNCONNECTED_BIND" else tcpStateName(rawStateHex)
                        val uid = cols[7].toIntOrNull() ?: -1
                        val pkg = when {
                            uid == 0 -> "android"
                            uid == 1000 -> "android"
                            uid == 2000 -> "com.android.shell"
                            uid > 0 -> pm.getPackagesForUid(uid)?.firstOrNull() ?: "uid.$uid"
                            else -> "android"
                        }
                        val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
                        val isSys = appInfo == null || (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 || pkg.startsWith("com.android.") || pkg == "android"
                        val appLabel = appInfo?.let { pm.getApplicationLabel(it).toString() }
                            ?: SystemPackageGuide.explainPackage(pkg, isSystemApp = isSys).friendlyTitle
                        val blockedNow = fwRules?.isPackageBlocked(pkg, isSys) == true
                        val status = if (blockedNow) "RESTRICTED" else "LIVE_ACTIVE"
                        val remoteEpDisplay = if (isListenOrUnconnected) "LISTEN@$locIp:$locPort" else "$remIp:$remPort"
                        val key = "$pkg|$proto|$remIp:$remPort|$locPort"
                        retainedConnections[key] = NetworkConnectionEntry(
                            idKey = key,
                            packageName = pkg,
                            appLabel = appLabel,
                            isSystemPackage = isSys,
                            protocol = proto,
                            localEndpoint = "$locIp:$locPort",
                            remoteEndpoint = remoteEpDisplay,
                            remotePort = if (isListenOrUnconnected) 0 else remPort,
                            socketState = stateLbl,
                            status = status,
                            lastSeenMs = now,
                        )
                    }
                }
            }
        }

        for (alert in listPendingAlerts(appCtx)) {
            val pkg = alert.packageName.ifBlank { alert.shortAppName }
            val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
            val isSys = (appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0) || pkg.startsWith("com.android.")
            val appLabel = appInfo?.let { pm.getApplicationLabel(it).toString() }
                ?: SystemPackageGuide.explainPackage(pkg, isSystemApp = isSys).friendlyTitle
            val key = "ALERT|${alert.key}"
            retainedConnections[key] = NetworkConnectionEntry(
                idKey = key,
                packageName = pkg,
                appLabel = appLabel,
                isSystemPackage = isSys,
                protocol = alert.protocol,
                localEndpoint = "device",
                remoteEndpoint = alert.destination,
                remotePort = alert.port,
                socketState = alert.reason,
                status = "RESTRICTED",
                lastSeenMs = now,
            )
        }

        if (fwRules != null) {
            for (pkg in fwRules.blockedPackages()) {
                val hasRow = retainedConnections.values.any { it.packageName == pkg }
                if (!hasRow) {
                    val ai = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
                    val isSys = (ai != null && (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0) || pkg.startsWith("com.android.")
                    val lbl = ai?.let { pm.getApplicationLabel(it).toString() } ?: pkg
                    retainedConnections["RULE_BLK|$pkg"] = NetworkConnectionEntry(
                        idKey = "RULE_BLK|$pkg",
                        packageName = pkg,
                        appLabel = lbl,
                        isSystemPackage = isSys,
                        protocol = "ANY",
                        localEndpoint = "device",
                        remoteEndpoint = "*:*",
                        remotePort = 0,
                        socketState = "RULE_RESTRICTED",
                        status = "RESTRICTED",
                        lastSeenMs = now - 1000L,
                    )
                }
            }
            for (pkg in fwRules.approvedPackages()) {
                val hasRow = retainedConnections.values.any { it.packageName == pkg }
                if (!hasRow) {
                    val ai = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
                    val isSys = (ai != null && (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0) || pkg.startsWith("com.android.")
                    val lbl = ai?.let { pm.getApplicationLabel(it).toString() } ?: pkg
                    retainedConnections["RULE_APP|$pkg"] = NetworkConnectionEntry(
                        idKey = "RULE_APP|$pkg",
                        packageName = pkg,
                        appLabel = lbl,
                        isSystemPackage = isSys,
                        protocol = "ANY",
                        localEndpoint = "device",
                        remoteEndpoint = "*:*",
                        remotePort = 0,
                        socketState = "RULE_APPROVED",
                        status = "APPROVED",
                        lastSeenMs = now - 2000L,
                    )
                }
            }
        }

        // SENVIA_GUARD_G1_G7: expire old observations and cap memory growth.
        val cutoff = now - 120_000L
        val iter = retainedConnections.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.value.lastSeenMs < cutoff) iter.remove()
        }
        if (retainedConnections.size > 2000) {
            val oldest = retainedConnections.entries.sortedBy { it.value.lastSeenMs }
            for (entry in oldest.take(retainedConnections.size - 2000)) retainedConnections.remove(entry.key)
        }
        return retainedConnections.values.sortedWith(
            compareBy<NetworkConnectionEntry>(
                {
                    when (it.status) {
                        "RESTRICTED" -> 0
                        "LIVE_ACTIVE" -> 1
                        "APPROVED" -> 2
                        else -> 3
                    }
                },
                { it.appLabel.lowercase(Locale.US) },
            )
        )
    }

    fun showConnectionDecisionDialog(
        activity: Activity,
        packageName: String,
        appLabel: String,
        isSystemPackage: Boolean,
        endpointSummary: String,
        alertKey: String? = null,
        onDecisionApplied: () -> Unit,
    ) {
        if (!SenviaSafeUi.canShowDialog(activity)) return
        val insight = SystemPackageGuide.explainPackage(packageName, appLabel, isSystemPackage)
        val fwRules = SenviaWorkspaceRoot.get(activity).firewallRules
        val currentlyRestricted = fwRules.isPackageBlocked(packageName, isSystemPackage)

        val msg = buildString {
            appendLine("Package:  $packageName")
            appendLine("Type:     ${if (isSystemPackage) "Android / System Package" else "Installed App"}  •  [${insight.tier.badge}]")
            appendLine("Current:  ${if (currentlyRestricted) "RESTRICTED (Blocked)" else "APPROVED / ALLOWED"}")
            if (endpointSummary.isNotBlank()) {
                appendLine("Traffic:  $endpointSummary")
            }
            appendLine()
            appendLine("What this package does:")
            appendLine("• ${insight.plainSummary}")
            appendLine()
            appendLine("Other apps/features that depend on it:")
            appendLine("• ${insight.appDependencies}")
            appendLine()
            append("Recommendation: ${insight.safeAdvice}")
        }

        AlertDialog.Builder(activity)
            .setTitle("${insight.friendlyTitle} — Approve or Reject?")
            .setMessage(msg)
            .setPositiveButton("Approve Access") { _, _ ->
                val fwSaved = fwRules.approveAccessRequest(packageName)
                val ruleSaved = if (alertKey != null) {
                    resolveAppPortAlert(activity, alertKey, approve = true, sourceScreen = "DIALOG")
                } else {
                    appendGuardActivity("APPROVED", "Approved package $packageName via Network Dialogue (persisted=$fwSaved)", activity)
                    notifyBanners()
                    fwSaved
                }
                if (fwRules.enabled) {
                    activity.startService(SenviaFirewallService.buildAuthorizedIntent(activity, SenviaFirewallService.ACTION_APPLY))
                }
                val toastTxt = if (fwSaved && ruleSaved) {
                    "Rule saved: approved network access for ${insight.friendlyTitle}"
                } else {
                    "Applied in memory for ${insight.friendlyTitle}, but rule persistence failed"
                }
                Toast.makeText(activity, toastTxt, Toast.LENGTH_SHORT).show()
                onDecisionApplied()
            }
            .setNegativeButton("Reject (Restrict)") { _, _ ->
                val fwSaved = fwRules.rejectAccessRequest(packageName)
                val ruleSaved = if (alertKey != null) {
                    resolveAppPortAlert(activity, alertKey, approve = false, sourceScreen = "DIALOG")
                } else {
                    appendGuardActivity("REJECTED", "Restricted package $packageName via Network Dialogue (persisted=$fwSaved)", activity)
                    notifyBanners()
                    fwSaved
                }
                if (fwRules.enabled) {
                    activity.startService(SenviaFirewallService.buildAuthorizedIntent(activity, SenviaFirewallService.ACTION_APPLY))
                }
                val toastTxt = if (fwSaved && ruleSaved) {
                    "Rule saved: restricted network access for ${insight.friendlyTitle}"
                } else {
                    "Restricted in memory for ${insight.friendlyTitle}, but rule persistence failed"
                }
                Toast.makeText(activity, toastTxt, Toast.LENGTH_SHORT).show()
                onDecisionApplied()
            }
            .setNeutralButton("Close", null)
            .show()
    }

    @Synchronized
    fun exportNetworkRulesAndList(context: Context): Pair<File, File> {
        ensureLoaded(context)
        val fwRules = SenviaWorkspaceRoot.get(context.applicationContext).firewallRules
        val conns = scanLiveAndRetainedConnections(context)

        val jsonOut = exportedJsonFile(context)
        val csvOut = exportedCsvFile(context)
        jsonOut.parentFile?.mkdirs()

        val portRulesObj = JSONObject()
        for ((k, v) in rememberedRules) portRulesObj.put(k, v)

        val connArr = JSONArray()
        val csvSb = StringBuilder("status,package_name,friendly_name,is_system,tier,protocol,local_endpoint,remote_endpoint,dependencies\n")
        for (c in conns) {
            val ins = SystemPackageGuide.explainPackage(c.packageName, c.appLabel, c.isSystemPackage)
            connArr.put(
                JSONObject().apply {
                    put("status", c.status)
                    put("packageName", c.packageName)
                    put("appLabel", c.appLabel)
                    put("isSystemPackage", c.isSystemPackage)
                    put("tier", ins.tier.badge)
                    put("protocol", c.protocol)
                    put("localEndpoint", c.localEndpoint)
                    put("remoteEndpoint", c.remoteEndpoint)
                    put("socketState", c.socketState)
                }
            )
            fun esc(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
            csvSb.append(esc(c.status)).append(',')
                .append(esc(c.packageName)).append(',')
                .append(esc(ins.friendlyTitle)).append(',')
                .append(c.isSystemPackage).append(',')
                .append(esc(ins.tier.badge)).append(',')
                .append(esc(c.protocol)).append(',')
                .append(esc(c.localEndpoint)).append(',')
                .append(esc(c.remoteEndpoint)).append(',')
                .append(esc(ins.appDependencies)).append('\n')
        }

        val root = JSONObject().apply {
            put("schemaVersion", GUARD_RULE_SCHEMA_VERSION)
            put("exportedAtMs", System.currentTimeMillis())
            put("blockedPackages", JSONArray(fwRules.blockedPackages().sorted()))
            put("approvedPackages", JSONArray(fwRules.approvedPackages().sorted()))
            put("portRules", portRulesObj)
            put("connectionsSnapshot", connArr)
        }
        val jOk = writeTextAtomicallyChecked(jsonOut, root.toString(2) + "\n")
        val cOk = writeTextAtomicallyChecked(csvOut, csvSb.toString())
        appendGuardActivity(
            "EXPORT",
            if (jOk && cOk) {
                "Saved ${conns.size} connections & rules to ${jsonOut.name} + ${csvOut.name}"
            } else {
                "Export failed writing ${jsonOut.name} / ${csvOut.name}"
            },
            context,
        )
        return jsonOut to csvOut
    }

    @Synchronized
    fun importNetworkRulesList(context: Context): Int {
        ensureLoaded(context)
        val jf = exportedJsonFile(context)
        if (!jf.isFile) return -1
        return runCatching {
            val root = JSONObject(jf.readText(StandardCharsets.UTF_8))
            val blk = ArrayList<String>()
            val bArr = root.optJSONArray("blockedPackages") ?: JSONArray()
            for (i in 0 until bArr.length()) blk.add(bArr.optString(i, ""))

            val app = ArrayList<String>()
            val aArr = root.optJSONArray("approvedPackages") ?: JSONArray()
            for (i in 0 until aArr.length()) app.add(aArr.optString(i, ""))

            val fwSaved = SenviaWorkspaceRoot.get(context.applicationContext).firewallRules.importBlockedAndApproved(blk, app)

            val pr = root.optJSONObject("portRules")
            var importedPortRules = 0
            var rulesSaved = true
            if (pr != null) {
                val keys = pr.keys()
                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    val decision = pr.optBoolean(rawKey, false)
                    for (canon in migrateRuleKeyOrNull(rawKey)) {
                        rememberedRules[canon] = decision
                        importedPortRules++
                    }
                }
                rulesSaved = saveRules(context)
            }
            if (!fwSaved || !rulesSaved) return@runCatching -1
            notifyBanners()
            blk.size + app.size + importedPortRules
        }.getOrDefault(-1)
    }

    fun routeDigestViaCurlAsync(context: Context, onReply: (String) -> Unit) {
        val appCtx = context.applicationContext
        if (!coreCurlRunning.compareAndSet(false, true)) {
            val msg = "Core curl digest already in progress."
            mainHandler.post { onReply(msg) }
            return
        }
        worker.execute {
            var tmpBody: File? = null
            val result: GuardOpResult = try {
                runCatching { SenviaWorkspaceRoot.get(appCtx).webUiServer.ensureStarted() }
                val tail = readGuardActivityTail(18, appCtx)
                val prompt = "Guard /activity network test digest:\n$tail\nSummarize active/restricted sockets and recommend Approve or Reject in 2 concise lines."
                val reqJson = JSONObject().apply {
                    put("ephemeral", true)
                    put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                }.toString()

                val outBuf = ByteArrayOutputStream()
                val errBuf = ByteArrayOutputStream()
                val createdTmp = File.createTempFile("guard_core_req_", ".json", appCtx.cacheDir)
                tmpBody = createdTmp
                createdTmp.writeText(reqJson, StandardCharsets.UTF_8)
                val rc = SenviaCliNet.executeInProcess(
                    tool = "curl",
                    args = listOf(
                        "-sS",
                        "--connect-timeout", "4",
                        "-X", "POST",
                        "-H", "Content-Type: application/json",
                        "--data-binary", "@${createdTmp.absolutePath}",
                        "http://127.0.0.1:8088/api/chat",
                    ),
                    cwd = appCtx.cacheDir,
                    stdout = outBuf,
                    stderr = errBuf,
                )
                val raw = outBuf.toString("UTF-8").trim()
                if (rc == 0 && raw.startsWith("{")) {
                    val j = runCatching { JSONObject(raw) }.getOrNull()
                    val text = j?.optString("reply", "")?.takeIf { it.isNotBlank() }
                        ?: j?.optString("diagnostic", "")?.takeIf { it.isNotBlank() }
                        ?: "Senvia Core received /activity network digest via curl (:8088)."
                    GuardOpResult.Success(text)
                } else {
                    GuardOpResult.Failure("Senvia Core curl standby (rc=$rc) — local Guard CIDR & package|proto|port rules active.")
                }
            } catch (err: Throwable) {
                GuardOpResult.Failure("Senvia Core curl request failed: ${err.message}")
            } finally {
                val cleanTarget = tmpBody
                if (cleanTarget != null) {
                    runCatching { cleanTarget.delete() }
                }
                coreCurlRunning.set(false)
            }

            appendGuardActivity("CORE_CURL", result.summary.replace('\n', ' ').take(220), appCtx)
            SenviaSystemTts.speak(appCtx, result.summary.take(140), urgentFlush = false)
            mainHandler.post { onReply(result.summary) }
        }
    }

    fun runNetworkSocketTestAsync(context: Context, onDone: (String) -> Unit) {
        val appCtx = context.applicationContext
        if (!networkTestRunning.compareAndSet(false, true)) {
            val msg = "Network socket test already running."
            mainHandler.post { onDone(msg) }
            return
        }
        worker.execute {
            try {
                val t0 = System.currentTimeMillis()
                var socketsChecked = 0
                var activeEstablished = 0
                var listenSockets = 0
                var flagged = 0
                var restrictedOutbound = 0
                appendGuardActivity("NET_TEST", "=== Running live TCP/UDP socket, CIDR & restricted-port network test ===", appCtx)

                val conns = scanLiveAndRetainedConnections(appCtx)
                for (c in conns) {
                    if (c.status == "LIVE_ACTIVE" || c.socketState == "ESTABLISHED") {
                        socketsChecked++
                        if (c.socketState == "ESTABLISHED") activeEstablished++
                        if (c.socketState == "LISTEN" || c.socketState == "UNCONNECTED_BIND") listenSockets++
                    }
                    // Scanner observations are logged strictly as passive observations (never conflated with packet interception)
                    if (c.remotePort > 0 && c.remotePort in restrictedPorts) {
                        restrictedOutbound++
                        appendGuardActivity(
                            "SCAN_OBS",
                            "Observed outbound socket on restricted port ${c.remotePort} (${c.packageName} [${c.protocol}] -> ${c.remoteEndpoint})",
                            appCtx,
                        )
                    } else if (c.remotePort > 0 && c.remotePort in watchPorts) {
                        flagged++
                        appendGuardActivity("WATCH_PORT", "Observed watchlist port ${c.remotePort} (${c.packageName} -> ${c.remoteEndpoint})", appCtx)
                    }
                }

                val dt = (System.currentTimeMillis() - t0) / 1000.0
                val report = String.format(
                    Locale.US,
                    "NETWORK TEST COMPLETE: liveSockets=%d established=%d listen=%d retainedRules=%d watch=%d restrictedObs=%d (%.2fs)",
                    socketsChecked,
                    activeEstablished,
                    listenSockets,
                    rememberedRuleCount(appCtx),
                    flagged,
                    restrictedOutbound,
                    dt,
                )
                appendGuardActivity("SUMMARY", report, appCtx)
                notifyBanners()
                mainHandler.post { onDone(report) }
            } finally {
                networkTestRunning.set(false)
            }
        }
    }

    private fun compute4KbPrefixEntropyBits(file: File): Pair<Boolean, Double>? {
        if (!file.isFile || !file.canRead()) return null
        return runCatching {
            val buf = ByteArray(4096)
            val n = FileInputStream(file).use { it.read(buf) }
            if (n <= 0) return@runCatching false to 0.0
            val isElf = n >= 4 &&
                (buf[0].toInt() and 0xFF) == 0x7F &&
                buf[1] == 'E'.code.toByte() &&
                buf[2] == 'L'.code.toByte() &&
                buf[3] == 'F'.code.toByte()
            val hist = IntArray(256)
            for (i in 0 until n) {
                hist[buf[i].toInt() and 0xFF]++
            }
            val invN = 1.0 / n.toDouble()
            val invLn2 = 1.0 / ln(2.0)
            var ent = 0.0
            for (cnt in hist) {
                if (cnt > 0) {
                    val p = cnt * invN
                    ent -= p * (ln(p) * invLn2)
                }
            }
            isElf to ent
        }.getOrNull()
    }

    /**
     * Section 20 — Guard Integrity Scan (Socket + ELF + 4KB Prefix Entropy Audit).
     * Reports 4KB prefix Shannon entropy accurately as a compression/encryption/packing signal
     * rather than a standalone malware verdict, distinguishes Partial vs Complete scans when
     * directories are unreadable, and suppresses duplicate concurrent jobs.
     */
    fun runGuardIntegrityScanAsync(context: Context, onDone: (GuardOpResult) -> Unit) {
        val appCtx = context.applicationContext
        if (!integrityScanRunning.compareAndSet(false, true)) {
            val dup = GuardOpResult.DuplicateSuppressed("Guard Integrity Scan is already running.")
            mainHandler.post { onDone(dup) }
            return
        }
        worker.execute {
            val result: GuardOpResult = try {
                val t0 = System.currentTimeMillis()
                appendGuardActivity("INTEGRITY_SCAN", "=== Running Guard Integrity Scan (Socket + ELF + 4KB Prefix Entropy Audit) ===", appCtx)
                val targetDirs = listOf(
                    appCtx.filesDir,
                    appCtx.cacheDir,
                    File(Environment.getExternalStorageDirectory(), "Senvia/Config"),
                )
                var filesAudited = 0
                var elfBinaries = 0
                var highEntropySignals = 0
                var unreadablePaths = 0

                for (dir in targetDirs) {
                    if (!dir.exists()) continue
                    if (!dir.canRead()) {
                        unreadablePaths++
                        continue
                    }
                    val children = runCatching { dir.listFiles() }.getOrNull()
                    if (children == null) {
                        unreadablePaths++
                        continue
                    }
                    for (item in children.take(80)) {
                        if (item.isDirectory) {
                            if (!item.canRead()) unreadablePaths++
                            continue
                        }
                        val probe = compute4KbPrefixEntropyBits(item)
                        if (probe == null) {
                            unreadablePaths++
                            continue
                        }
                        filesAudited++
                        val (isElf, entropyBits) = probe
                        if (isElf) {
                            elfBinaries++
                            appendGuardActivity(
                                "ELF_AUDIT",
                                "ELF binary in ${dir.name}/${item.name} (4KB prefix entropy signal=${"%.2f".format(Locale.US, entropyBits)} bits/B)",
                                appCtx,
                            )
                        } else if (entropyBits >= 7.65) {
                            highEntropySignals++
                            appendGuardActivity(
                                "ENTROPY_SIGNAL",
                                "${dir.name}/${item.name}: 4KB prefix entropy signal=${"%.2f".format(Locale.US, entropyBits)} bits/B (compressed/encrypted/packed data indicator)",
                                appCtx,
                            )
                        }
                    }
                }
                val liveOutbound = scanLiveAndRetainedConnections(appCtx).count { it.remotePort > 0 && it.status == "LIVE_ACTIVE" }
                val dt = (System.currentTimeMillis() - t0) / 1000.0
                if (unreadablePaths > 0) {
                    val msg = String.format(
                        Locale.US,
                        "GUARD INTEGRITY SCAN PARTIAL: files=%d elf=%d highEntropy4KbSignals=%d outboundSockets=%d unreadable=%d (%.2fs)",
                        filesAudited,
                        elfBinaries,
                        highEntropySignals,
                        liveOutbound,
                        unreadablePaths,
                        dt,
                    )
                    GuardOpResult.Partial(msg, unreadablePaths)
                } else {
                    val msg = String.format(
                        Locale.US,
                        "GUARD INTEGRITY SCAN COMPLETE: files=%d elf=%d highEntropy4KbSignals=%d outboundSockets=%d (%.2fs)",
                        filesAudited,
                        elfBinaries,
                        highEntropySignals,
                        liveOutbound,
                        dt,
                    )
                    GuardOpResult.Success(msg, filesAudited)
                }
            } catch (err: Throwable) {
                GuardOpResult.Failure("Guard Integrity Scan failed: ${err.message}")
            } finally {
                integrityScanRunning.set(false)
            }
            appendGuardActivity("INTEGRITY_SUMMARY", result.summary, appCtx)
            mainHandler.post { onDone(result) }
        }
    }

    private fun notifyBanners() {
        mainHandler.post {
            for (l in bannerListeners) runCatching { l() }
        }
    }

    data class GuardSecurityAuditFinding(
        val severity: String,
        val title: String,
        val detail: String,
        val recommendedAction: String,
    )

    fun runZeroTrustSecurityAudit(
        context: Context,
        rules: SenviaFirewallRules,
        liveConns: List<NetworkConnectionEntry>,
    ): List<GuardSecurityAuditFinding> {
        ensureLoaded(context)
        val findings = ArrayList<GuardSecurityAuditFinding>()
        if (!rules.enabled) {
            findings.add(
                GuardSecurityAuditFinding(
                    severity = "HIGH",
                    title = "Local VPN Zero-Trust Tunnel Paused",
                    detail = "Passive monitoring is running, but active socket interception requires enabling Network Guard.",
                    recommendedAction = "Enable Network Guard switch or apply Strict Zero-Trust.",
                )
            )
        }
        val cleartextConns = liveConns.filter { it.remotePort == 80 || it.remotePort == 8080 }
        if (cleartextConns.isNotEmpty()) {
            findings.add(
                GuardSecurityAuditFinding(
                    severity = "WARN",
                    title = "Cleartext HTTP (:80/:8080) Egress Detected (${cleartextConns.size})",
                    detail = cleartextConns.take(4).joinToString(", ") { "${it.appLabel} -> ${it.remoteEndpoint}" },
                    recommendedAction = "Restrict cleartext port 80 and migrate endpoints to TLS (:443).",
                )
            )
        }
        val riskyPortHits = liveConns.filter { it.remotePort in restrictedPorts }
        if (riskyPortHits.isNotEmpty()) {
            findings.add(
                GuardSecurityAuditFinding(
                    severity = "CRITICAL",
                    title = "High-Risk Service Port Exposure (${riskyPortHits.size})",
                    detail = riskyPortHits.take(4).joinToString(", ") { "${it.appLabel}:${it.remotePort}" },
                    recommendedAction = "Block restricted service ports and revoke unverified app egress.",
                )
            )
        }
        val ssrfHits = liveConns.filter { isSsrfDeniedIp(it.remoteEndpoint) && it.remotePort !in setOf(8081, 8088, 11434) }
        if (ssrfHits.isNotEmpty()) {
            findings.add(
                GuardSecurityAuditFinding(
                    severity = "WARN",
                    title = "Private RFC1918 / Link-Local LAN Egress (${ssrfHits.size})",
                    detail = ssrfHits.take(4).joinToString(", ") { "${it.appLabel} -> ${it.remoteEndpoint}" },
                    recommendedAction = "Verify COMP_091 SSRF rules for non-local inference sockets.",
                )
            )
        }
        if (!rules.defaultDenyThirdParty) {
            findings.add(
                GuardSecurityAuditFinding(
                    severity = "INFO",
                    title = "New Third-Party Apps Allowed by Default",
                    detail = "Newly installed apps can open sockets before explicit Guard review.",
                    recommendedAction = "Toggle 'Auto-restrict newly installed third-party apps' for strict mode.",
                )
            )
        }
        val evidenceSnap = SenviaGuardEnforcementEvidenceV3.snapshot()
        val tunnelConfirmed = evidenceSnap.any { it.state == SenviaGuardEnforcementEvidenceV3.State.APPLIED_CONFIRMED }
        val v3Findings = SenviaGuardAuditV3.assess(
            tunnelConfirmed = tunnelConfirmed,
            socketScanAvailable = liveConns.isNotEmpty(),
            restrictedPortObserved = riskyPortHits.isNotEmpty(),
        )
        for (vf in v3Findings) {
            if (vf.id == "TUNNEL_UNVERIFIED" && rules.enabled) {
                findings.add(
                    GuardSecurityAuditFinding(
                        severity = "WARN",
                        title = "Backend Enforcement Confirmation Pending",
                        detail = vf.summary,
                        recommendedAction = "Verify VPN consent or root iptables apply acknowledgement in backend logs.",
                    ),
                )
            }
        }
        val integrity = SenviaAppIntegrityHardener.auditComponentIntegrity(context)
        if (!integrity.verified) {
            findings.add(
                GuardSecurityAuditFinding(
                    severity = "HIGH",
                    title = "App Component / Rule Integrity Alert (${integrity.warnings.size})",
                    detail = integrity.warnings.joinToString("; "),
                    recommendedAction = "Inspect Component Hardening in Diagnostics and re-save rules to verify seals.",
                ),
            )
        } else {
            findings.add(
                GuardSecurityAuditFinding(
                    severity = "PASS",
                    title = "App Component & Rule Integrity Verified (${integrity.componentsIntactCount}/${integrity.totalCriticalComponents})",
                    detail = "Signing cert ${integrity.signingCertSha256Short} • Rule seals verified • Self-protection locked • Forged cmds blocked: ${integrity.forgedIntentBlocks}",
                    recommendedAction = "Hardening active.",
                ),
            )
        }
        if (findings.isEmpty()) {
            findings.add(
                GuardSecurityAuditFinding(
                    severity = "INFO",
                    title = "No Risks Found in Available Observations",
                    detail = "No matching risks in the available snapshot (${rememberedRuleCount(context)} rules loaded); VPN enforcement and inaccessible sockets are not independently verified.",
                    recommendedAction = "No remediation needed.",
                )
            )
        }
        return findings
    }

    @Synchronized
    fun isGlobalPortBlocked(context: Context, port: Int, proto: String = "TCP"): Boolean {
        ensureLoaded(context)
        return rememberedRules[canonicalRuleKey("*", proto, port)] == false
    }

    @Synchronized
    fun toggleGlobalPortBlockRule(context: Context, port: Int, proto: String = "TCP"): Boolean {
        ensureLoaded(context)
        val key = canonicalRuleKey("*", proto, port)
        val currentlyBlocked = (rememberedRules[key] == false)
        if (currentlyBlocked) {
            rememberedRules.remove(key)
            SenviaGuardEnforcementEvidenceV3.record(
                key,
                SenviaGuardEnforcementEvidenceV3.State.APPLY_REQUESTED,
                "Cleared global $proto:$port block rule",
            )
            appendGuardActivity("PORT_RULE", "Cleared global $proto:$port block rule", context)
        } else {
            rememberedRules[key] = false
            SenviaGuardEnforcementEvidenceV3.record(
                key,
                SenviaGuardEnforcementEvidenceV3.State.APPLY_REQUESTED,
                "Blocked global $proto:$port; awaiting backend apply",
            )
            appendGuardActivity("PORT_RULE", "Blocked global $proto:$port across non-loopback apps", context)
        }
        saveRules(context)
        return !currentlyBlocked
    }

    data class RadioCapabilityStatus(
        val radioId: String,
        val label: String,
        val active: Boolean,
        val detail: String,
        val riskNote: String,
    )

    data class AppRadioAuditEntry(
        val packageName: String,
        val appLabel: String,
        val isSystemPackage: Boolean,
        val hasInternet: Boolean,
        val hasBluetooth: Boolean,
        val hasLocationRadio: Boolean,
        val hasNfcOrNearby: Boolean,
        val summary: String,
    )

    fun inspectDeviceRadios(context: Context): List<RadioCapabilityStatus> {
        val appCtx = context.applicationContext
        val pm = appCtx.packageManager
        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        val caps = runCatching { cm?.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
        val wifiActive = caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
        val cellActive = caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val btMgr = appCtx.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
        val btAdapter = runCatching { btMgr?.adapter }.getOrNull()
        val btPresent = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) || pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        val btOn = runCatching { btAdapter?.isEnabled == true }.getOrDefault(false)
        val nfcPresent = pm.hasSystemFeature(PackageManager.FEATURE_NFC)
        val nfcAdapter = runCatching { android.nfc.NfcAdapter.getDefaultAdapter(appCtx) }.getOrNull()
        val nfcOn = runCatching { nfcAdapter?.isEnabled == true }.getOrDefault(false)
        val locMgr = appCtx.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager
        val gpsOn = runCatching {
            locMgr?.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) == true ||
                locMgr?.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER) == true
        }.getOrDefault(false)
        val uwbPresent = Build.VERSION.SDK_INT >= 31 && pm.hasSystemFeature("android.hardware.uwb")

        return listOf(
            RadioCapabilityStatus(
                radioId = "WIFI",
                label = "Wi-Fi Radio (802.11)",
                active = wifiActive,
                detail = if (wifiActive) "Connected • Per-app VPN filtering active" else "Not active transport",
                riskNote = "Controlled directly per-app via Guard Wi-Fi toggles.",
            ),
            RadioCapabilityStatus(
                radioId = "CELL",
                label = "Mobile Cellular Radio (4G/5G)",
                active = cellActive,
                detail = if (cellActive) "Connected • Per-app VPN filtering active" else "Standby / Wi-Fi preferred",
                riskNote = "Controlled directly per-app via Guard Cell toggles.",
            ),
            RadioCapabilityStatus(
                radioId = "BLUETOOTH",
                label = "Bluetooth / BLE Radio",
                active = btOn,
                detail = when {
                    !btPresent -> "Hardware absent"
                    btOn -> "ENABLED — BLE/RFCOMM discovery & paired devices active"
                    else -> "Disabled (Low RF exposure)"
                },
                riskNote = "Bluetooth bypasses IP/VPN tunnels; audit per-app Nearby Devices permissions below.",
            ),
            RadioCapabilityStatus(
                radioId = "NFC",
                label = "NFC / Short-Range Contactless Radio",
                active = nfcOn,
                detail = if (!nfcPresent) "Hardware absent" else if (nfcOn) "ENABLED — Tap-to-read active" else "Disabled",
                riskNote = "Disable when unused to prevent passive tag/reader probing.",
            ),
            RadioCapabilityStatus(
                radioId = "GPS_LOC",
                label = "GNSS / Wi-Fi & Cell Location Radio",
                active = gpsOn,
                detail = if (gpsOn) "ENABLED — Positioning & beacon scanning available" else "Disabled",
                riskNote = "Apps with Location + Internet can correlate Wi-Fi/BT beacons.",
            ),
            RadioCapabilityStatus(
                radioId = "UWB_NEARBY",
                label = "Ultra-Wideband / Nearby Discovery",
                active = uwbPresent,
                detail = if (uwbPresent) "UWB hardware present • Audit NEARBY_WIFI_DEVICES apps" else "Standard Wi-Fi Direct / Nearby only",
                riskNote = "Review apps holding NEARBY_WIFI_DEVICES or CHANGE_WIFI_STATE.",
            ),
        )
    }

    fun summarizePackageRadioCapabilities(context: Context, packageName: String): String {
        val pm = context.applicationContext.packageManager
        val perms = runCatching {
            val pi = pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            pi.requestedPermissions?.toSet().orEmpty()
        }.getOrDefault(emptySet())
        val tags = ArrayList<String>()
        if ("android.permission.INTERNET" in perms) tags.add("Net")
        if ("android.permission.BLUETOOTH" in perms ||
            "android.permission.BLUETOOTH_CONNECT" in perms ||
            "android.permission.BLUETOOTH_SCAN" in perms ||
            "android.permission.BLUETOOTH_ADVERTISE" in perms
        ) {
            tags.add("Bluetooth/BLE")
        }
        if ("android.permission.ACCESS_FINE_LOCATION" in perms ||
            "android.permission.ACCESS_COARSE_LOCATION" in perms
        ) {
            tags.add("Location/RF")
        }
        if ("android.permission.NFC" in perms) tags.add("NFC")
        if ("android.permission.NEARBY_WIFI_DEVICES" in perms ||
            "android.permission.CHANGE_WIFI_STATE" in perms
        ) {
            tags.add("Nearby/Wi-Fi")
        }
        return if (tags.isEmpty()) "No wireless permissions" else tags.joinToString(" • ")
    }

    fun auditAppRadioCapabilities(
        context: Context,
        packages: List<com.senvia.workspace.android.SenviaPackageCache.InstalledPackageEntry>,
    ): List<AppRadioAuditEntry> {
        val pm = context.applicationContext.packageManager
        val out = ArrayList<AppRadioAuditEntry>()
        for (app in packages) {
            val perms = runCatching {
                val pi = pm.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
                pi.requestedPermissions?.toSet().orEmpty()
            }.getOrDefault(emptySet())
            val hasNet = "android.permission.INTERNET" in perms
            val hasBt = "android.permission.BLUETOOTH" in perms ||
                "android.permission.BLUETOOTH_CONNECT" in perms ||
                "android.permission.BLUETOOTH_SCAN" in perms ||
                "android.permission.BLUETOOTH_ADVERTISE" in perms
            val hasLoc = "android.permission.ACCESS_FINE_LOCATION" in perms ||
                "android.permission.ACCESS_COARSE_LOCATION" in perms
            val hasNfcNearby = "android.permission.NFC" in perms ||
                "android.permission.NEARBY_WIFI_DEVICES" in perms ||
                "android.permission.CHANGE_WIFI_STATE" in perms
            if (!hasBt && !hasLoc && !hasNfcNearby) continue
            val tags = ArrayList<String>()
            if (hasNet) tags.add("Net")
            if (hasBt) tags.add("BT/BLE")
            if (hasLoc) tags.add("Loc")
            if (hasNfcNearby) tags.add("NFC/Nearby")
            out.add(
                AppRadioAuditEntry(
                    packageName = app.packageName,
                    appLabel = app.label,
                    isSystemPackage = app.isSystemPackage,
                    hasInternet = hasNet,
                    hasBluetooth = hasBt,
                    hasLocationRadio = hasLoc,
                    hasNfcOrNearby = hasNfcNearby,
                    summary = tags.joinToString(" • "),
                ),
            )
        }
        return out
    }
}

class GuardInlineBannerView(
    context: Context,
    private val screenTag: String,
) : LinearLayout(context) {
    private val refreshFn: () -> Unit = { rebuild() }

    init {
        orientation = VERTICAL
        val pad = (6 * resources.displayMetrics.density).roundToInt()
        setPadding(pad, pad, pad, pad)
        visibility = View.GONE
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        SenviaGuardEngine.addBannerListener(refreshFn)
        rebuild()
    }

    override fun onDetachedFromWindow() {
        SenviaGuardEngine.removeBannerListener(refreshFn)
        super.onDetachedFromWindow()
    }

    fun rebuild() {
        removeAllViews()
        if (screenTag == "HOME") {
            visibility = View.GONE
            return
        }
        val alerts = SenviaGuardEngine.listPendingAlerts(context)
        if (alerts.isEmpty()) {
            visibility = View.GONE
            return
        }
        visibility = View.VISIBLE
        val tf = SenviaPreferences.activeTypeface(context)
        for (a in alerts.take(6)) {
            val ins = SystemPackageGuide.explainPackage(a.packageName.ifBlank { a.shortAppName })
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = SenviaUiChrome.roundedPanel(0xF2261216.toInt(), Color.parseColor("#F59E0B"), 14f, 2)
                setPadding(12, 8, 12, 8)
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 6
                }
                setOnClickListener {
                    val act = context as? Activity ?: return@setOnClickListener
                    SenviaGuardEngine.showConnectionDecisionDialog(
                        activity = act,
                        packageName = a.packageName.ifBlank { a.shortAppName },
                        appLabel = ins.friendlyTitle,
                        isSystemPackage = a.packageName.startsWith("com.android.") || a.packageName.startsWith("com.google."),
                        endpointSummary = "${a.protocol} -> ${a.destination} (${a.reason})",
                        alertKey = a.key,
                    ) { rebuild() }
                }
            }
            row.addView(
                TextView(context).apply {
                    typeface = tf
                    textSize = 10.8f
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = "${ins.friendlyTitle} [${a.protocol}:${a.port}]\n${a.packageName} • ${ins.tier.badge}"
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
            row.addView(
                Button(context).apply {
                    text = "Approve"
                    typeface = tf; textSize = 9.8f; isAllCaps = false
                    minHeight = 0; minimumHeight = 0; setPadding(14, 7, 14, 7)
                    background = SenviaUiChrome.roundedPanel(0xFF14532D.toInt(), Color.parseColor("#22C55E"), 12f, 1)
                    setTextColor(Color.parseColor("#BBF7D0"))
                    layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = 5 }
                    setOnClickListener {
                        val ok = SenviaGuardEngine.resolveAppPortAlert(context, a.key, approve = true, sourceScreen = screenTag)
                        if (!ok) Toast.makeText(context, "Warning: rule persistence failed", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            row.addView(
                Button(context).apply {
                    text = "Reject"
                    typeface = tf; textSize = 9.8f; isAllCaps = false
                    minHeight = 0; minimumHeight = 0; setPadding(14, 7, 14, 7)
                    background = SenviaUiChrome.roundedPanel(0xFF7F1D1D.toInt(), Color.parseColor("#EF4444"), 12f, 1)
                    setTextColor(Color.parseColor("#FECACA"))
                    setOnClickListener {
                        val ok = SenviaGuardEngine.resolveAppPortAlert(context, a.key, approve = false, sourceScreen = screenTag)
                        if (!ok) Toast.makeText(context, "Warning: rule persistence failed", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            addView(row)
        }
    }
}

class GuardTerminalLogPanel(context: Context) : LinearLayout(context) {
    private var fontSp = 11f
    private var activeFilterNeedle: String = ""
    private val scrollView: ScrollView = ScrollView(context).apply {
        isFillViewport = true
        layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (145 * resources.displayMetrics.density).roundToInt()).apply {
            topMargin = 6
        }
    }
    private val logTv: TextView = TextView(context).apply {
        typeface = SenviaPreferences.activeTypeface(context)
        textSize = fontSp
        setTextColor(0xFFB8E6EA.toInt())
        setTextIsSelectable(true)
        text = SenviaGuardEngine.readGuardActivityTail(220, context)
    }
    private val logListener: (String) -> Unit = { line ->
        if (activeFilterNeedle.isEmpty() || line.lowercase(Locale.US).contains(activeFilterNeedle)) {
            logTv.append("$line\n")
            scrollView.post { scrollView.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    fun applyCommsSearchFilter(rawQuery: String) {
        val needle = rawQuery.trim().lowercase(Locale.US)
        activeFilterNeedle = needle
        val fullTail = SenviaGuardEngine.readGuardActivityTail(320, context)
        if (needle.isEmpty()) {
            logTv.text = fullTail
        } else {
            val matchedLines = fullTail.lineSequence().filter { it.lowercase(Locale.US).contains(needle) }.toList()
            logTv.text = if (matchedLines.isEmpty()) {
                "[GUARD COMMS SEARCH] No terminal comms log entries matched \"$rawQuery\".\n"
            } else {
                "[GUARD COMMS SEARCH] ${matchedLines.size} log entry match(es) for \"$rawQuery\":\n" +
                    matchedLines.joinToString("\n") + "\n"
            }
        }
    }

    init {
        orientation = VERTICAL
        background = SenviaUiChrome.roundedPanel(0xF4040D10.toInt(), SenviaUiChrome.PRIMARY_CYAN, 18f, 2)
        setPadding(12, 10, 12, 10)
        val tf = SenviaPreferences.activeTypeface(context)

        val barScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val bar = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

        fun chip(lbl: String, stroke: Int, fn: () -> Unit): Button = Button(context).apply {
            text = lbl
            typeface = tf
            textSize = 10f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0
            setPadding(14, 8, 14, 8)
            background = SenviaUiChrome.roundedPanel(0xFF0E252B.toInt(), stroke, 12f, 1)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = 6
            }
            setOnClickListener { fn() }
        }

        bar.addView(chip("Run Network Test", SenviaUiChrome.PRIMARY_CYAN) {
            SenviaGuardEngine.runNetworkSocketTestAsync(context) { summary ->
                val ignored = summary.length
            }
        })
        bar.addView(chip("Guard Integrity Scan", SenviaUiChrome.PRIMARY_CYAN) {
            SenviaGuardEngine.runGuardIntegrityScanAsync(context) { res ->
                Toast.makeText(context, res.summary, Toast.LENGTH_SHORT).show()
            }
        })
        bar.addView(chip("Route -> Core (curl)", SenviaUiChrome.ACCENT_GOLD) {
            SenviaGuardEngine.routeDigestViaCurlAsync(context) { reply ->
                val ignored = reply.length
            }
        })
        bar.addView(chip("Simulate Traffic Prompt", Color.parseColor("#F59E0B")) {
            SenviaGuardEngine.onPacketIntercepted(context, "com.senvia.syncd", "192.168.1.42:4444", "TCP")
        })
        bar.addView(chip("Export Redacted Log", SenviaUiChrome.BORDER_TEAL) {
            val res = GuardLogRepository.exportRedactedLog(context)
            Toast.makeText(context, res.summary, Toast.LENGTH_SHORT).show()
        })
        bar.addView(chip("A+", SenviaUiChrome.BORDER_TEAL) {
            fontSp = (fontSp + 1.5f).coerceAtMost(19f)
            logTv.textSize = fontSp
        })
        bar.addView(chip("A-", SenviaUiChrome.BORDER_TEAL) {
            fontSp = (fontSp - 1.5f).coerceAtLeast(8.5f)
            logTv.textSize = fontSp
        })
        bar.addView(chip("Clear Log", Color.parseColor("#EF4444")) {
            val cleared = SenviaGuardEngine.clearGuardActivityLog(context)
            logTv.text = if (cleared) {
                "[GUARD /activity] Internal Guard log cleared.\n"
            } else {
                "[GUARD /activity] Warning: unable to clear Guard log.\n"
            }
        })
        barScroll.addView(bar)
        addView(barScroll)

        scrollView.addView(logTv)
        addView(scrollView)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        SenviaGuardEngine.addLogListener(logListener)
    }

    override fun onDetachedFromWindow() {
        SenviaGuardEngine.removeLogListener(logListener)
        super.onDetachedFromWindow()
    }
}
