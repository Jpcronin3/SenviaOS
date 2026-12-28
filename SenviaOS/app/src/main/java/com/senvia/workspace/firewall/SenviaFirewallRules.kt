package com.senvia.workspace.firewall

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.CopyOnWriteArraySet
import org.json.JSONArray
import org.json.JSONObject

class SenviaFirewallRules(context: Context) {

    data class AccessRequest(
        val packageName: String,
        val destination: String,
        val protocol: String,
        val attemptCount: Int,
        val lastTimestampMs: Long,
    )

    data class NewAppInstallPrompt(
        val packageName: String,
        val appLabel: String,
        val radioSummary: String,
        val installedAtMs: Long,
    )

    data class ConnectionLogEntry(
        val packageName: String,
        val appLabel: String,
        val protocol: String,
        val destination: String,
        val transport: String,
        val verdict: String,
        val timestampMs: Long,
    )

    private val appContext = context.applicationContext
    private val deContext = appContext.createDeviceProtectedStorageContext()
    private val rulesFile = File(deContext.filesDir, "senvia_firewall_rules.json")
    private val blocked = CopyOnWriteArraySet<String>()
    private val blockedWifi = CopyOnWriteArraySet<String>()
    private val blockedMobile = CopyOnWriteArraySet<String>()
    private val explicitlyApproved = CopyOnWriteArraySet<String>()
    private val knownInstalledPackages = CopyOnWriteArraySet<String>()
    private val trustedEdgeEndpoints = CopyOnWriteArraySet<String>()
    private val pendingRequests = ConcurrentHashMap<String, AccessRequest>()
    private val newAppPrompts = ConcurrentHashMap<String, NewAppInstallPrompt>()
    private val connectionHistory = ConcurrentLinkedDeque<ConnectionLogEntry>()

    @Volatile var enabled: Boolean = false
        private set
    @Volatile var defaultDenyThirdParty: Boolean = false
        private set
    @Volatile var promptOnNewAppInstall: Boolean = true
        private set
    @Volatile var useRootIptables: Boolean = false
        private set
    @Volatile private var integritySealValid: Boolean = true
    @Volatile private var integritySealDetail: String = "SEALED"

    init { load() }

    fun blockedPackages(): Set<String> {
        val out = HashSet<String>(blocked)
        out.addAll(blockedWifi)
        out.addAll(blockedMobile)
        return out
    }

    fun blockedWifiPackages(): Set<String> {
        val out = HashSet<String>(blocked)
        out.addAll(blockedWifi)
        return out
    }

    fun blockedMobilePackages(): Set<String> {
        val out = HashSet<String>(blocked)
        out.addAll(blockedMobile)
        return out
    }

    fun approvedPackages(): Set<String> = HashSet(explicitlyApproved)

    fun isIntegritySealValid(): Boolean = integritySealValid
    fun integrityStatusSummary(): String = integritySealDetail

    fun isPackageWifiBlocked(pkg: String, isSystemApp: Boolean): Boolean {
        if (SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) return false
        if (blocked.contains(pkg) || blockedWifi.contains(pkg)) return true
        if (explicitlyApproved.contains(pkg)) return false
        return defaultDenyThirdParty && !isSystemApp
    }

    fun isPackageMobileBlocked(pkg: String, isSystemApp: Boolean): Boolean {
        if (SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) return false
        if (blocked.contains(pkg) || blockedMobile.contains(pkg)) return true
        if (explicitlyApproved.contains(pkg)) return false
        return defaultDenyThirdParty && !isSystemApp
    }

    fun isPackageBlockedOnTransport(
        pkg: String,
        isSystemApp: Boolean,
        isWifi: Boolean,
        isMobile: Boolean,
    ): Boolean {
        if (SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) return false
        if (blocked.contains(pkg)) return true
        if (isWifi && blockedWifi.contains(pkg)) return true
        if (isMobile && blockedMobile.contains(pkg)) return true
        if (!isWifi && !isMobile && (blockedWifi.contains(pkg) || blockedMobile.contains(pkg))) return true
        if (explicitlyApproved.contains(pkg)) return false
        return defaultDenyThirdParty && !isSystemApp
    }

    fun isPackageBlocked(pkg: String, isSystemApp: Boolean): Boolean {
        if (SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) return false
        if (blocked.contains(pkg) || (blockedWifi.contains(pkg) && blockedMobile.contains(pkg))) return true
        if (explicitlyApproved.contains(pkg)) return false
        return defaultDenyThirdParty && !isSystemApp
    }

    fun setPackageWifiBlocked(pkg: String, shouldBlock: Boolean): Boolean {
        if (SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) return false
        if (shouldBlock) {
            blockedWifi.add(pkg)
            if (blockedMobile.contains(pkg)) blocked.add(pkg)
        } else {
            blocked.remove(pkg)
            blockedWifi.remove(pkg)
            if (!blockedMobile.contains(pkg)) {
                explicitlyApproved.add(pkg)
                pendingRequests.remove(pkg)
            }
        }
        newAppPrompts.remove(pkg)
        return saveAtomic()
    }

    fun setPackageMobileBlocked(pkg: String, shouldBlock: Boolean): Boolean {
        if (SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) return false
        if (shouldBlock) {
            blockedMobile.add(pkg)
            if (blockedWifi.contains(pkg)) blocked.add(pkg)
        } else {
            blocked.remove(pkg)
            blockedMobile.remove(pkg)
            if (!blockedWifi.contains(pkg)) {
                explicitlyApproved.add(pkg)
                pendingRequests.remove(pkg)
            }
        }
        newAppPrompts.remove(pkg)
        return saveAtomic()
    }

    fun allowWifiOnly(pkg: String): Boolean {
        if (SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) return false
        blocked.remove(pkg)
        blockedWifi.remove(pkg)
        blockedMobile.add(pkg)
        explicitlyApproved.remove(pkg)
        pendingRequests.remove(pkg)
        newAppPrompts.remove(pkg)
        appendConnectionLog(pkg, SenviaGuardEngine.shortAppName(pkg), "POLICY", "Wi-Fi Allowed / Mobile Blocked", "WI-FI", "ALLOW_WIFI_ONLY")
        return saveAtomic()
    }

    fun allowMobileOnly(pkg: String): Boolean {
        if (SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) return false
        blocked.remove(pkg)
        blockedMobile.remove(pkg)
        blockedWifi.add(pkg)
        explicitlyApproved.remove(pkg)
        pendingRequests.remove(pkg)
        newAppPrompts.remove(pkg)
        appendConnectionLog(pkg, SenviaGuardEngine.shortAppName(pkg), "POLICY", "Mobile Allowed / Wi-Fi Blocked", "MOBILE", "ALLOW_CELL_ONLY")
        return saveAtomic()
    }

    fun togglePackageWifiBlocked(pkg: String, isSystemApp: Boolean): Boolean {
        if (SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) return false
        val currentlyWifiBlocked = isPackageWifiBlocked(pkg, isSystemApp)
        val currentlyMobileBlocked = isPackageMobileBlocked(pkg, isSystemApp)
        if (blocked.contains(pkg)) {
            blocked.remove(pkg)
            if (currentlyMobileBlocked) blockedMobile.add(pkg)
        }
        if (currentlyWifiBlocked) {
            blockedWifi.remove(pkg)
            if (!currentlyMobileBlocked) {
                explicitlyApproved.add(pkg)
                pendingRequests.remove(pkg)
            }
        } else {
            blockedWifi.add(pkg)
            if (currentlyMobileBlocked) {
                blockedMobile.add(pkg)
                blocked.add(pkg)
            }
        }
        newAppPrompts.remove(pkg)
        return saveAtomic()
    }

    fun togglePackageMobileBlocked(pkg: String, isSystemApp: Boolean): Boolean {
        if (SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) return false
        val currentlyWifiBlocked = isPackageWifiBlocked(pkg, isSystemApp)
        val currentlyMobileBlocked = isPackageMobileBlocked(pkg, isSystemApp)
        if (blocked.contains(pkg)) {
            blocked.remove(pkg)
            if (currentlyWifiBlocked) blockedWifi.add(pkg)
        }
        if (currentlyMobileBlocked) {
            blockedMobile.remove(pkg)
            if (!currentlyWifiBlocked) {
                explicitlyApproved.add(pkg)
                pendingRequests.remove(pkg)
            }
        } else {
            blockedMobile.add(pkg)
            if (currentlyWifiBlocked) {
                blockedWifi.add(pkg)
                blocked.add(pkg)
            }
        }
        newAppPrompts.remove(pkg)
        return saveAtomic()
    }

    fun setBlocked(pkg: String, shouldBlock: Boolean) {
        if (SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) return
        if (shouldBlock) {
            blocked.add(pkg)
            blockedWifi.add(pkg)
            blockedMobile.add(pkg)
            explicitlyApproved.remove(pkg)
        } else {
            blocked.remove(pkg)
            blockedWifi.remove(pkg)
            blockedMobile.remove(pkg)
            explicitlyApproved.add(pkg)
            pendingRequests.remove(pkg)
        }
        newAppPrompts.remove(pkg)
        saveAtomic()
    }

    fun restrictAllPackages(packages: Collection<String>): Boolean {
        for (pkg in packages) {
            if (!SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) {
                blocked.add(pkg)
                blockedWifi.add(pkg)
                blockedMobile.add(pkg)
                explicitlyApproved.remove(pkg)
            }
        }
        return saveAtomic()
    }

    fun clearAllRestrictions(): Boolean {
        defaultDenyThirdParty = false
        blocked.clear()
        blockedWifi.clear()
        blockedMobile.clear()
        pendingRequests.clear()
        newAppPrompts.clear()
        return saveAtomic()
    }

    fun approveAccessRequest(pkg: String): Boolean {
        blocked.remove(pkg)
        blockedWifi.remove(pkg)
        blockedMobile.remove(pkg)
        explicitlyApproved.add(pkg)
        pendingRequests.remove(pkg)
        newAppPrompts.remove(pkg)
        appendConnectionLog(pkg, SenviaGuardEngine.shortAppName(pkg), "POLICY", "All Network Access Allowed", SenviaFirewallService.activeTransportLabel, "ALLOWED")
        return saveAtomic()
    }

    fun rejectAccessRequest(pkg: String): Boolean {
        if (!SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) {
            blocked.add(pkg)
            blockedWifi.add(pkg)
            blockedMobile.add(pkg)
            explicitlyApproved.remove(pkg)
        }
        pendingRequests.remove(pkg)
        newAppPrompts.remove(pkg)
        appendConnectionLog(pkg, SenviaGuardEngine.shortAppName(pkg), "POLICY", "Wi-Fi & Mobile Blocked", SenviaFirewallService.activeTransportLabel, "BLOCKED")
        return saveAtomic()
    }

    fun approveAllPendingRequests(): Int {
        val keys = ArrayList(pendingRequests.keys)
        keys.addAll(newAppPrompts.keys)
        val distinct = keys.distinct()
        for (pkg in distinct) {
            blocked.remove(pkg)
            blockedWifi.remove(pkg)
            blockedMobile.remove(pkg)
            explicitlyApproved.add(pkg)
            pendingRequests.remove(pkg)
            newAppPrompts.remove(pkg)
        }
        saveAtomic()
        return distinct.size
    }

    fun rejectAllPendingRequests(): Int {
        val keys = ArrayList(pendingRequests.keys)
        keys.addAll(newAppPrompts.keys)
        val distinct = keys.distinct()
        for (pkg in distinct) {
            if (!SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) {
                blocked.add(pkg)
                blockedWifi.add(pkg)
                blockedMobile.add(pkg)
                explicitlyApproved.remove(pkg)
            }
            pendingRequests.remove(pkg)
            newAppPrompts.remove(pkg)
        }
        saveAtomic()
        return distinct.size
    }

    fun dismissAccessRequest(pkg: String) {
        pendingRequests.remove(pkg)
        newAppPrompts.remove(pkg)
        saveAtomic()
    }

    fun recordNewAppInstalled(pkg: String, appLabel: String, radioSummary: String): Boolean {
        if (pkg.isBlank() || SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) return false
        knownInstalledPackages.add(pkg)
        if (!promptOnNewAppInstall) return saveAtomic()
        newAppPrompts[pkg] = NewAppInstallPrompt(
            packageName = pkg,
            appLabel = appLabel.ifBlank { pkg },
            radioSummary = radioSummary.ifBlank { "Standard network" },
            installedAtMs = System.currentTimeMillis(),
        )
        if (defaultDenyThirdParty) {
            blocked.add(pkg)
            blockedWifi.add(pkg)
            blockedMobile.add(pkg)
            explicitlyApproved.remove(pkg)
        }
        appendConnectionLog(pkg, appLabel.ifBlank { pkg }, "INSTALL", radioSummary, SenviaFirewallService.activeTransportLabel, "NEW_APP_PROMPT")
        return saveAtomic()
    }

    fun reconcileNewlyInstalledPackages(
        installedEntries: List<Pair<String, String>>,
        isSystemChecker: (String) -> Boolean,
        radioSummaryResolver: (String) -> String,
    ): List<NewAppInstallPrompt> {
        if (installedEntries.isEmpty()) return emptyList()
        if (knownInstalledPackages.isEmpty()) {
            for ((pkg, _) in installedEntries) {
                if (pkg.isNotBlank()) knownInstalledPackages.add(pkg)
            }
            saveAtomic()
            return emptyList()
        }
        val detected = ArrayList<NewAppInstallPrompt>()
        for ((pkg, label) in installedEntries) {
            if (pkg.isBlank() || SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) continue
            if (knownInstalledPackages.add(pkg) && !isSystemChecker(pkg) && promptOnNewAppInstall) {
                val summary = radioSummaryResolver(pkg)
                val prompt = NewAppInstallPrompt(
                    packageName = pkg,
                    appLabel = label.ifBlank { pkg },
                    radioSummary = summary,
                    installedAtMs = System.currentTimeMillis(),
                )
                newAppPrompts[pkg] = prompt
                if (defaultDenyThirdParty) {
                    blocked.add(pkg)
                    blockedWifi.add(pkg)
                    blockedMobile.add(pkg)
                    explicitlyApproved.remove(pkg)
                }
                appendConnectionLog(pkg, label.ifBlank { pkg }, "INSTALL", summary, SenviaFirewallService.activeTransportLabel, "NEW_APP_PROMPT")
                detected.add(prompt)
            }
        }
        if (detected.isNotEmpty()) saveAtomic()
        return detected
    }

    fun listNewAppPrompts(): List<NewAppInstallPrompt> =
        newAppPrompts.values.sortedByDescending { it.installedAtMs }

    fun setPromptOnNewAppInstall(enabledPrompt: Boolean) {
        promptOnNewAppInstall = enabledPrompt
        saveAtomic()
    }

    fun appendConnectionLog(
        pkg: String,
        appLabel: String,
        proto: String,
        destination: String,
        transport: String,
        verdict: String,
    ) {
        connectionHistory.addFirst(
            ConnectionLogEntry(
                packageName = pkg,
                appLabel = appLabel.ifBlank { pkg },
                protocol = proto,
                destination = destination,
                transport = transport,
                verdict = verdict,
                timestampMs = System.currentTimeMillis(),
            ),
        )
        while (connectionHistory.size > 160) {
            connectionHistory.pollLast()
        }
    }

    fun listConnectionHistory(limit: Int = 80): List<ConnectionLogEntry> =
        connectionHistory.take(limit)

    fun recordBlockedAttempt(pkg: String, dstEndpoint: String, proto: String) {
        if (pkg.isBlank() || pkg == "com.senvia.workspace") return

        val now = System.currentTimeMillis()

        pendingRequests.compute(pkg) { _, prev ->
            AccessRequest(
                packageName = pkg,
                destination = dstEndpoint,
                protocol = proto,
                attemptCount = (prev?.attemptCount ?: 0) + 1,
                lastTimestampMs = now,
            )
        }

        SenviaGuardEngine.onPacketIntercepted(
            deContext,
            pkg,
            dstEndpoint,
            proto
        )
    }

    fun listAccessRequests(): List<AccessRequest> =
        pendingRequests.values.sortedByDescending { it.lastTimestampMs }

    fun setEnabled(active: Boolean) {
        enabled = active
        saveAtomic()
    }

    fun setDefaultDenyThirdParty(strict: Boolean) {
        defaultDenyThirdParty = strict
        saveAtomic()
    }

    fun setUseRootIptables(useRoot: Boolean) {
        useRootIptables = useRoot
        saveAtomic()
    }

    fun importBlockedAndApproved(newBlocked: Collection<String>, newApproved: Collection<String>): Boolean {
        blocked.clear()
        blockedWifi.clear()
        blockedMobile.clear()
        for (b in newBlocked) {
            if (b.isNotBlank() && !SenviaAppIntegrityHardener.isProtectedSelfPackage(b)) {
                blocked.add(b)
                blockedWifi.add(b)
                blockedMobile.add(b)
            }
        }
        explicitlyApproved.clear()
        for (a in newApproved) {
            if (a.isNotBlank() && !blocked.contains(a)) explicitlyApproved.add(a)
        }
        return saveAtomic()
    }

    /**
     * Phase 5 Guard RFC-1918 / Loopback Edge Co-Processing Allowlist:
     * Strictly permits loopback (`127.0.0.1` / `localhost`) or RFC-1918 private LAN hosts
     * (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`) while rejecting all public WAN destinations.
     */
    fun isStrictLoopbackOrRfc1918(hostPort: String): Boolean {
        val raw = hostPort.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').trim()
        val host = raw.substringBefore(':').lowercase()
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

    fun allowEdgeEndpoint(hostPort: String): Boolean {
        val norm = hostPort.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').trim()
        if (!isStrictLoopbackOrRfc1918(norm)) return false
        trustedEdgeEndpoints.add(norm)
        appendConnectionLog("com.senvia.workspace", "Senvia Edge Bridge", "EDGE-LAN", norm, "LAN", "EDGE_ALLOW")
        return saveAtomic()
    }

    fun revokeEdgeEndpoint(hostPort: String): Boolean {
        val norm = hostPort.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').trim()
        trustedEdgeEndpoints.remove(norm)
        return saveAtomic()
    }

    fun isAllowedEdgeEndpoint(hostPort: String): Boolean {
        val norm = hostPort.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').trim()
        if (!isStrictLoopbackOrRfc1918(norm)) return false
        val host = norm.substringBefore(':').lowercase()
        if (host == "127.0.0.1" || host == "localhost") return true
        return trustedEdgeEndpoints.contains(norm) || trustedEdgeEndpoints.contains(host)
    }

    fun trustedEdgeEndpointsSnapshot(): Set<String> = HashSet(trustedEdgeEndpoints)

    private fun canonicalIntegrityPayload(): String = buildString {
        append("en=").append(enabled)
        append("|dd=").append(defaultDenyThirdParty)
        append("|np=").append(promptOnNewAppInstall)
        append("|rt=").append(useRootIptables)
        append("|blk=").append(blocked.sorted().joinToString(","))
        append("|wifi=").append(blockedWifi.sorted().joinToString(","))
        append("|mob=").append(blockedMobile.sorted().joinToString(","))
        append("|app=").append(explicitlyApproved.sorted().joinToString(","))
        if (trustedEdgeEndpoints.isNotEmpty()) {
            append("|edge=").append(trustedEdgeEndpoints.sorted().joinToString(","))
        }
    }

    private fun load() {
        if (!rulesFile.isFile) {
            integritySealValid = true
            integritySealDetail = "SEALED (FRESH)"
            return
        }
        runCatching {
            val root = JSONObject(rulesFile.readText(Charsets.UTF_8))
            enabled = root.optBoolean("enabled", false)
            defaultDenyThirdParty = root.optBoolean("defaultDenyThirdParty", false)
            promptOnNewAppInstall = root.optBoolean("promptOnNewAppInstall", true)
            useRootIptables = root.optBoolean("useRootIptables", false)
            blocked.clear()
            val arr = root.optJSONArray("blockedPackages") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val p = arr.optString(i, "").trim()
                if (p.isNotEmpty() && !SenviaAppIntegrityHardener.isProtectedSelfPackage(p)) blocked.add(p)
            }
            blockedWifi.clear()
            val wifiArr = root.optJSONArray("blockedWifiPackages")
            if (wifiArr != null) {
                for (i in 0 until wifiArr.length()) {
                    val p = wifiArr.optString(i, "").trim()
                    if (p.isNotEmpty() && !SenviaAppIntegrityHardener.isProtectedSelfPackage(p)) blockedWifi.add(p)
                }
            } else {
                blockedWifi.addAll(blocked)
            }
            blockedMobile.clear()
            val mobArr = root.optJSONArray("blockedMobilePackages")
            if (mobArr != null) {
                for (i in 0 until mobArr.length()) {
                    val p = mobArr.optString(i, "").trim()
                    if (p.isNotEmpty() && !SenviaAppIntegrityHardener.isProtectedSelfPackage(p)) blockedMobile.add(p)
                }
            } else {
                blockedMobile.addAll(blocked)
            }
            explicitlyApproved.clear()
            val appArr = root.optJSONArray("approvedPackages") ?: JSONArray()
            for (i in 0 until appArr.length()) {
                val p = appArr.optString(i, "").trim()
                if (p.isNotEmpty()) explicitlyApproved.add(p)
            }
            knownInstalledPackages.clear()
            val knownArr = root.optJSONArray("knownInstalledPackages") ?: JSONArray()
            for (i in 0 until knownArr.length()) {
                val p = knownArr.optString(i, "").trim()
                if (p.isNotEmpty()) knownInstalledPackages.add(p)
            }
            trustedEdgeEndpoints.clear()
            val edgeArr = root.optJSONArray("trustedEdgeEndpoints") ?: JSONArray()
            for (i in 0 until edgeArr.length()) {
                val ep = edgeArr.optString(i, "").trim()
                if (ep.isNotEmpty() && isStrictLoopbackOrRfc1918(ep)) trustedEdgeEndpoints.add(ep)
            }
            pendingRequests.clear()
            val reqArr = root.optJSONArray("retainedRequests") ?: JSONArray()
            for (i in 0 until reqArr.length()) {
                val o = reqArr.getJSONObject(i)
                val pkg = o.optString("packageName", "").trim()
                if (pkg.isNotEmpty() && !SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) {
                    pendingRequests[pkg] = AccessRequest(
                        packageName = pkg,
                        destination = o.optString("destination", "0.0.0.0:443"),
                        protocol = o.optString("protocol", "TCP"),
                        attemptCount = o.optInt("attemptCount", 1),
                        lastTimestampMs = o.optLong("lastTimestampMs", 0L),
                    )
                }
            }
            newAppPrompts.clear()
            val newArr = root.optJSONArray("newAppPrompts") ?: JSONArray()
            for (i in 0 until newArr.length()) {
                val o = newArr.getJSONObject(i)
                val pkg = o.optString("packageName", "").trim()
                if (pkg.isNotEmpty() && !SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) {
                    newAppPrompts[pkg] = NewAppInstallPrompt(
                        packageName = pkg,
                        appLabel = o.optString("appLabel", pkg),
                        radioSummary = o.optString("radioSummary", "Network"),
                        installedAtMs = o.optLong("installedAtMs", 0L),
                    )
                }
            }
            connectionHistory.clear()
            val logArr = root.optJSONArray("connectionHistory") ?: JSONArray()
            for (i in 0 until logArr.length()) {
                val o = logArr.getJSONObject(i)
                val pkg = o.optString("packageName", "").trim()
                if (pkg.isNotEmpty()) {
                    connectionHistory.addLast(
                        ConnectionLogEntry(
                            packageName = pkg,
                            appLabel = o.optString("appLabel", pkg),
                            protocol = o.optString("protocol", "TCP"),
                            destination = o.optString("destination", ""),
                            transport = o.optString("transport", "WI-FI"),
                            verdict = o.optString("verdict", "LOGGED"),
                            timestampMs = o.optLong("timestampMs", 0L),
                        ),
                    )
                }
            }
            val savedSeal = root.optString("integritySha256", "")
            if (savedSeal.isNotEmpty()) {
                val expected = SenviaAppIntegrityHardener.computeSealedIntegrityDigest(
                    "senvia_firewall_rules",
                    canonicalIntegrityPayload(),
                    appContext,
                )
                if (SenviaAppIntegrityHardener.constantTimeEquals(savedSeal, expected)) {
                    integritySealValid = true
                    integritySealDetail = "SEALED (${savedSeal.take(8)})"
                } else {
                    integritySealValid = false
                    integritySealDetail = "TAMPER WARNING (SHA-256 mismatch)"
                    SenviaGuardEnforcementEvidenceV3.record(
                        "integrity|firewall_rules|0",
                        SenviaGuardEnforcementEvidenceV3.State.FAILED,
                        "senvia_firewall_rules.json seal mismatch detected on load",
                    )
                }
            } else {
                integritySealValid = true
                integritySealDetail = "SEALED (MIGRATED)"
            }
        }.onFailure {
            integritySealValid = false
            integritySealDetail = "CORRUPT STORE (${it.javaClass.simpleName})"
        }
    }

    @Synchronized
    fun saveAtomic(): Boolean {
        val parent = rulesFile.parentFile ?: return false
        if (!parent.isDirectory && !parent.mkdirs()) return false
        val tmp = File(parent, "senvia_firewall_rules.json.tmp")
        return runCatching {
            val reqArr = JSONArray()
            for (r in pendingRequests.values) {
                reqArr.put(
                    JSONObject().apply {
                        put("packageName", r.packageName)
                        put("destination", r.destination)
                        put("protocol", r.protocol)
                        put("attemptCount", r.attemptCount)
                        put("lastTimestampMs", r.lastTimestampMs)
                    },
                )
            }
            val newArr = JSONArray()
            for (np in newAppPrompts.values) {
                newArr.put(
                    JSONObject().apply {
                        put("packageName", np.packageName)
                        put("appLabel", np.appLabel)
                        put("radioSummary", np.radioSummary)
                        put("installedAtMs", np.installedAtMs)
                    },
                )
            }
            val logArr = JSONArray()
            for (entry in connectionHistory.take(80)) {
                logArr.put(
                    JSONObject().apply {
                        put("packageName", entry.packageName)
                        put("appLabel", entry.appLabel)
                        put("protocol", entry.protocol)
                        put("destination", entry.destination)
                        put("transport", entry.transport)
                        put("verdict", entry.verdict)
                        put("timestampMs", entry.timestampMs)
                    },
                )
            }
            val seal = SenviaAppIntegrityHardener.computeSealedIntegrityDigest(
                "senvia_firewall_rules",
                canonicalIntegrityPayload(),
                appContext,
            )
            val root = JSONObject().apply {
                put("schemaVersion", SenviaGuardEngine.GUARD_RULE_SCHEMA_VERSION)
                put("integritySha256", seal)
                put("enabled", enabled)
                put("defaultDenyThirdParty", defaultDenyThirdParty)
                put("promptOnNewAppInstall", promptOnNewAppInstall)
                put("useRootIptables", useRootIptables)
                put("blockedPackages", JSONArray(blocked.sorted()))
                put("blockedWifiPackages", JSONArray(blockedWifi.sorted()))
                put("blockedMobilePackages", JSONArray(blockedMobile.sorted()))
                put("approvedPackages", JSONArray(explicitlyApproved.sorted()))
                put("knownInstalledPackages", JSONArray(knownInstalledPackages.sorted()))
                put("trustedEdgeEndpoints", JSONArray(trustedEdgeEndpoints.sorted()))
                put("retainedRequests", reqArr)
                put("newAppPrompts", newArr)
                put("connectionHistory", logArr)
            }
            val bytes = (root.toString(2) + "\n").toByteArray(Charsets.UTF_8)
            FileOutputStream(tmp).use { fos ->
                fos.write(bytes)
                fos.fd.sync()
            }
            val written = if (tmp.renameTo(rulesFile)) {
                rulesFile.isFile && rulesFile.length() == bytes.size.toLong()
            } else {
                FileOutputStream(rulesFile).use { fos ->
                    fos.write(bytes)
                    fos.fd.sync()
                }
                tmp.delete()
                rulesFile.isFile && rulesFile.length() == bytes.size.toLong()
            }
            if (written) {
                integritySealValid = true
                integritySealDetail = "SEALED (${seal.take(8)})"
            }
            written
        }.getOrElse {
            runCatching { tmp.delete() }
            false
        }
    }
}
