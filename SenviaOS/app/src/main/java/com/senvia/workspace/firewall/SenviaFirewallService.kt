package com.senvia.workspace.firewall

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import com.senvia.workspace.R
import com.senvia.workspace.core.SenviaWorkspaceRoot
import java.io.FileInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class SenviaFirewallService : VpnService() {
    private var tunInterface: ParcelFileDescriptor? = null
    private val running = AtomicBoolean(false)
    private val lastNotifiedMs = ConcurrentHashMap<String, Long>()
    private var transportCallback: ConnectivityManager.NetworkCallback? = null
    private var packageInstallReceiver: BroadcastReceiver? = null

    override fun onCreate() {
        super.onCreate()
        registerPackageInstallWatcher()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val rules = SenviaWorkspaceRoot.get(this).firewallRules
        val action = intent?.action
        val isControlAction = action == ACTION_STOP ||
            action == ACTION_APPLY ||
            action == ACTION_APPROVE_PKG ||
            action == ACTION_ALLOW_WIFI_ONLY_PKG ||
            action == ACTION_DENY_PKG

        if (isControlAction && !SenviaAppIntegrityHardener.verifyControlToken(intent)) {
            SenviaGuardEngine.appendGuardActivity(
                "TAMPER",
                "Blocked unauthorized external Guard service intent ($action)",
                this,
            )
            return if (rules.enabled) START_STICKY else START_NOT_STICKY
        }

        when (action) {
            ACTION_STOP -> {
                rules.setEnabled(false)
                unregisterTransportWatcher()
                teardownTun()
                flushRootIptablesChain()
                SenviaGuardEnforcementEvidenceV3.record(
                    "backend|tunnel|0",
                    SenviaGuardEnforcementEvidenceV3.State.UNAVAILABLE,
                    "Guard service stopped",
                )
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_APPROVE_PKG -> {
                val pkg = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
                if (pkg.isNotEmpty()) {
                    rules.approveAccessRequest(pkg)
                }
            }
            ACTION_ALLOW_WIFI_ONLY_PKG -> {
                val pkg = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
                if (pkg.isNotEmpty()) {
                    rules.allowWifiOnly(pkg)
                }
            }
            ACTION_DENY_PKG -> {
                val pkg = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
                if (pkg.isNotEmpty()) {
                    rules.rejectAccessRequest(pkg)
                }
            }
        }
        rules.setEnabled(true)
        registerTransportWatcher()
        applyActiveRules(rules)
        return START_STICKY
    }

    private fun registerPackageInstallWatcher() {
        if (packageInstallReceiver != null) return
        val rx = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != Intent.ACTION_PACKAGE_ADDED) return
                if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                val pkg = intent.data?.schemeSpecificPart?.trim().orEmpty()
                if (pkg.isEmpty() || SenviaAppIntegrityHardener.isProtectedSelfPackage(pkg)) return
                val rules = SenviaWorkspaceRoot.get(this@SenviaFirewallService).firewallRules
                if (!rules.promptOnNewAppInstall) return
                val appLabel = runCatching {
                    val ai = packageManager.getApplicationInfo(pkg, 0)
                    packageManager.getApplicationLabel(ai).toString()
                }.getOrDefault(pkg)
                val radioSummary = SenviaGuardEngine.summarizePackageRadioCapabilities(this@SenviaFirewallService, pkg)
                rules.recordNewAppInstalled(pkg, appLabel, radioSummary)
                SenviaGuardEngine.appendGuardActivity(
                    "NEW_APP",
                    "New app installed: $appLabel ($pkg) • Radios: $radioSummary",
                    this@SenviaFirewallService,
                )
                if (rules.enabled) {
                    applyActiveRules(rules)
                }
                postNewAppInstallPromptNotification(pkg, appLabel, radioSummary)
            }
        }
        val filter = IntentFilter(Intent.ACTION_PACKAGE_ADDED)
        filter.addDataScheme("package")
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                applicationContext.registerReceiver(rx, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                applicationContext.registerReceiver(rx, filter)
            }
            packageInstallReceiver = rx
        }
    }

    private fun unregisterPackageInstallWatcher() {
        val rx = packageInstallReceiver ?: return
        packageInstallReceiver = null
        runCatching { applicationContext.unregisterReceiver(rx) }
    }

    @Synchronized
    private fun applyActiveRules(rules: SenviaFirewallRules) {
        if (!rules.enabled) return
        val (isWifi, isMobile) = detectActiveTransport()
        activeTransportLabel = when {
            isWifi -> "WI-FI"
            isMobile -> "MOBILE"
            else -> "NET"
        }
        if (rules.useRootIptables && applyRootIptablesRules(rules, isWifi, isMobile)) {
            teardownTun()
        } else {
            flushRootIptablesChain()
            rebuildTunSinkhole(rules, isWifi, isMobile)
        }
    }

    private fun detectActiveTransport(): Pair<Boolean, Boolean> {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return (true to false)
        return runCatching {
            val activeNet = cm.activeNetwork
            val caps = if (activeNet != null) cm.getNetworkCapabilities(activeNet) else null
            if (caps != null) {
                val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                val cell = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                wifi to cell
            } else {
                true to false
            }
        }.getOrDefault(true to false)
    }

    @Synchronized
    private fun registerTransportWatcher() {
        if (transportCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                if (networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return
                val rules = SenviaWorkspaceRoot.get(this@SenviaFirewallService).firewallRules
                if (rules.enabled) {
                    applyActiveRules(rules)
                }
            }

            override fun onAvailable(network: Network) {
                val rules = SenviaWorkspaceRoot.get(this@SenviaFirewallService).firewallRules
                if (rules.enabled) {
                    applyActiveRules(rules)
                }
            }
        }
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching {
            cm.registerNetworkCallback(req, cb)
            transportCallback = cb
        }
    }

    @Synchronized
    private fun unregisterTransportWatcher() {
        val cb = transportCallback ?: return
        transportCallback = null
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    override fun onRevoke() {
        SenviaWorkspaceRoot.get(this).firewallRules.setEnabled(false)
        unregisterTransportWatcher()
        teardownTun()
        flushRootIptablesChain()
        SenviaGuardEnforcementEvidenceV3.record(
            "backend|vpn|0",
            SenviaGuardEnforcementEvidenceV3.State.UNAVAILABLE,
            "VPN permission revoked by system",
        )
        super.onRevoke()
    }

    override fun onDestroy() {
        unregisterPackageInstallWatcher()
        unregisterTransportWatcher()
        teardownTun()
        super.onDestroy()
    }

    private fun applyRootIptablesRules(rules: SenviaFirewallRules, isWifi: Boolean, isMobile: Boolean): Boolean {
        val blockedUids = LinkedHashSet<Int>()
        for (app in packageManager.getInstalledApplications(0)) {
            val isSys = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (rules.isPackageBlockedOnTransport(app.packageName, isSys, isWifi, isMobile) &&
                !SenviaAppIntegrityHardener.isProtectedSelfPackage(app.packageName) &&
                app.uid >= 10_000
            ) {
                blockedUids.add(app.uid)
            }
        }
        val script = buildString {
            for (bin in listOf("iptables", "ip6tables")) {
                append("$bin -N SENVIA_GUARD 2>/dev/null || true; ")
                append("$bin -F SENVIA_GUARD 2>/dev/null || true; ")
                append("$bin -C OUTPUT -j SENVIA_GUARD 2>/dev/null || $bin -I OUTPUT 1 -j SENVIA_GUARD; ")
                append("$bin -A SENVIA_GUARD -o lo -j ACCEPT 2>/dev/null || true; ")
                for (uid in blockedUids) {
                    append("$bin -A SENVIA_GUARD -m owner --uid-owner $uid -j REJECT 2>/dev/null || true; ")
                }
            }
        }
        val applied = runCatching {
            val p = ProcessBuilder("su", "-c", script).start()
            p.waitFor() == 0
        }.getOrDefault(false)
        SenviaGuardEnforcementEvidenceV3.record(
            "backend|iptables|0",
            if (applied) SenviaGuardEnforcementEvidenceV3.State.APPLIED_CONFIRMED else SenviaGuardEnforcementEvidenceV3.State.FAILED,
            if (applied) "iptables chain active on $activeTransportLabel (${blockedUids.size} uids)" else "su iptables apply failed",
        )
        return applied
    }

    private fun flushRootIptablesChain() {
        val cleanup = buildString {
            for (bin in listOf("iptables", "ip6tables")) {
                append("$bin -D OUTPUT -j SENVIA_GUARD 2>/dev/null || true; ")
                append("$bin -F SENVIA_GUARD 2>/dev/null || true; ")
                append("$bin -X SENVIA_GUARD 2>/dev/null || true; ")
            }
        }
        runCatching { ProcessBuilder("su", "-c", cleanup).start().waitFor() }
    }

    @Synchronized
    private fun rebuildTunSinkhole(rules: SenviaFirewallRules, isWifi: Boolean, isMobile: Boolean) {
        teardownTun()
        val builder = Builder()
            .setSession("Senvia Guard ($activeTransportLabel)")
            .setMtu(1500)
            .addAddress("10.254.254.1", 32).addRoute("0.0.0.0", 0)
            .addAddress("fd00:534e:5641::1", 128).addRoute("::", 0)

        var blockedCount = 0
        for (app in packageManager.getInstalledApplications(0)) {
            val isSys = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (rules.isPackageBlockedOnTransport(app.packageName, isSys, isWifi, isMobile) &&
                !SenviaAppIntegrityHardener.isProtectedSelfPackage(app.packageName) &&
                app.packageName != packageName
            ) {
                if (runCatching { builder.addAllowedApplication(app.packageName); true }.getOrDefault(false)) {
                    blockedCount++
                }
            }
        }
        activeBlockedAppCount = blockedCount

        if (blockedCount == 0) {
            SenviaGuardEnforcementEvidenceV3.record(
                "backend|vpn|0",
                SenviaGuardEnforcementEvidenceV3.State.UNAVAILABLE,
                "No blocked packages queued for VPN TUN on $activeTransportLabel",
            )
            return
        }

        val pfd = builder.establish()
        if (pfd == null) {
            SenviaGuardEnforcementEvidenceV3.record(
                "backend|vpn|0",
                SenviaGuardEnforcementEvidenceV3.State.FAILED,
                "VpnService.Builder.establish() returned null",
            )
            return
        }
        SenviaGuardEnforcementEvidenceV3.record(
            "backend|vpn|0",
            SenviaGuardEnforcementEvidenceV3.State.APPLIED_CONFIRMED,
            "VPN TUN active on $activeTransportLabel for $blockedCount blocked pkgs",
        )
        tunInterface = pfd
        running.set(true)

        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

        Thread({
            val buf = ByteArray(2048)
            FileInputStream(pfd.fileDescriptor).use { fis ->
                while (running.get()) {
                    val n = runCatching { fis.read(buf) }.getOrDefault(-1)
                    if (n <= 0) break
                    droppedPackets.incrementAndGet()
                    droppedBytes.addAndGet(n.toLong())
                    inspectBlockedPacket(buf, n, cm, rules)
                }
            }
        }, "senvia-fw-sink").apply { isDaemon = true; start() }
    }

    private fun inspectBlockedPacket(
        pkt: ByteArray,
        len: Int,
        cm: ConnectivityManager?,
        rules: SenviaFirewallRules,
    ) {
        if (len < 20 || cm == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val version = (pkt[0].toInt() ushr 4) and 0x0F
            val parsedHdr: Pair<Pair<Int, Int>, Pair<InetAddress, InetAddress>> = if (version == 4 && len >= 28) {
                val ihl = (pkt[0].toInt() and 0x0F) * 4
                if (ihl < 20 || len < ihl + 4) return
                val p4 = pkt[9].toInt() and 0xFF
                val s4 = InetAddress.getByAddress(pkt.copyOfRange(12, 16))
                val d4 = InetAddress.getByAddress(pkt.copyOfRange(16, 20))
                (p4 to ihl) to (s4 to d4)
            } else if (version == 6 && len >= 48) {
                val p6 = pkt[6].toInt() and 0xFF
                val s6 = InetAddress.getByAddress(pkt.copyOfRange(8, 24))
                val d6 = InetAddress.getByAddress(pkt.copyOfRange(24, 40))
                (p6 to 40) to (s6 to d6)
            } else {
                return
            }
            val proto: Int = parsedHdr.first.first
            val l4Offset: Int = parsedHdr.first.second
            val srcAddr: InetAddress = parsedHdr.second.first
            val dstAddr: InetAddress = parsedHdr.second.second

            val osProto = when (proto) {
                6 -> OsConstants.IPPROTO_TCP
                17 -> OsConstants.IPPROTO_UDP
                else -> return
            }
            val protoName = if (proto == 6) "TCP" else "UDP"
            val srcPort = ((pkt[l4Offset].toInt() and 0xFF) shl 8) or (pkt[l4Offset + 1].toInt() and 0xFF)
            val dstPort = ((pkt[l4Offset + 2].toInt() and 0xFF) shl 8) or (pkt[l4Offset + 3].toInt() and 0xFF)

            val ownerUid = cm.getConnectionOwnerUid(
                osProto,
                InetSocketAddress(srcAddr, srcPort),
                InetSocketAddress(dstAddr, dstPort),
            )
            if (ownerUid > 0) {
                val pkg = packageManager.getPackagesForUid(ownerUid)?.firstOrNull() ?: return
                val dstStr = "${dstAddr.hostAddress}:$dstPort"
                rules.recordBlockedAttempt(pkg, dstStr, protoName)
                SenviaNetworkSqlAndWhoisEngine.recordBlockedPacketSample(
                    applicationContext,
                    pkg,
                    dstAddr.hostAddress.orEmpty(),
                    dstPort,
                    protoName,
                    pkt,
                    len,
                )
                maybePostAccessRequestNotification(pkg, dstStr, protoName)
            }
        }
    }

    private fun postNewAppInstallPromptNotification(pkg: String, appLabel: String, radioSummary: String) {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Senvia Guard Network Requests",
                    NotificationManager.IMPORTANCE_HIGH,
                )
                nm.createNotificationChannel(ch)
            }
            val openGuardIntent = PendingIntent.getActivity(
                this,
                pkg.hashCode() xor 0x1122,
                Intent(this, SenviaFirewallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val allowBothIntent = PendingIntent.getService(
                this,
                pkg.hashCode() xor 0x5A5A,
                buildAuthorizedIntent(this, ACTION_APPROVE_PKG).putExtra(EXTRA_PACKAGE, pkg),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val wifiOnlyIntent = PendingIntent.getService(
                this,
                pkg.hashCode() xor 0x7711,
                buildAuthorizedIntent(this, ACTION_ALLOW_WIFI_ONLY_PKG).putExtra(EXTRA_PACKAGE, pkg),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val denyIntent = PendingIntent.getService(
                this,
                pkg.hashCode() xor 0x3C3C,
                buildAuthorizedIntent(this, ACTION_DENY_PKG).putExtra(EXTRA_PACKAGE, pkg),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }
            val notif = builder
                .setSmallIcon(R.drawable.ic_qs_senvia_ai)
                .setContentTitle("New App Installed: $appLabel")
                .setContentText("Allow network access? Radios: $radioSummary")
                .setContentIntent(openGuardIntent)
                .setAutoCancel(true)
                .addAction(Notification.Action.Builder(null, "✓ Allow", allowBothIntent).build())
                .addAction(Notification.Action.Builder(null, "Wi-Fi Only", wifiOnlyIntent).build())
                .addAction(Notification.Action.Builder(null, "✕ Block", denyIntent).build())
                .build()
            nm.notify((pkg.hashCode() xor 0x2244) and 0x7FFFFFFF, notif)
        }
    }

    private fun maybePostAccessRequestNotification(pkg: String, dst: String, proto: String) {
        val now = System.currentTimeMillis()
        val prev = lastNotifiedMs[pkg] ?: 0L
        if (now - prev < 45_000L) return
        lastNotifiedMs[pkg] = now

        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Senvia Guard Network Requests",
                    NotificationManager.IMPORTANCE_HIGH,
                )
                nm.createNotificationChannel(ch)
            }

            val appLabel = runCatching {
                val ai = packageManager.getApplicationInfo(pkg, 0)
                packageManager.getApplicationLabel(ai).toString()
            }.getOrDefault(pkg)

            val openGuardIntent = PendingIntent.getActivity(
                this,
                pkg.hashCode(),
                Intent(this, SenviaFirewallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val allowIntent = PendingIntent.getService(
                this,
                pkg.hashCode() xor 0x5A5A,
                buildAuthorizedIntent(this, ACTION_APPROVE_PKG).putExtra(EXTRA_PACKAGE, pkg),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val denyIntent = PendingIntent.getService(
                this,
                pkg.hashCode() xor 0x3C3C,
                buildAuthorizedIntent(this, ACTION_DENY_PKG).putExtra(EXTRA_PACKAGE, pkg),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }

            val notif = builder
                .setSmallIcon(R.drawable.ic_qs_senvia_ai)
                .setContentTitle("Access Request [$activeTransportLabel]: $appLabel")
                .setContentText("Blocked $proto -> $dst. Tap Allow or Keep Denied.")
                .setContentIntent(openGuardIntent)
                .setAutoCancel(true)
                .addAction(Notification.Action.Builder(null, "✓ Allow", allowIntent).build())
                .addAction(Notification.Action.Builder(null, "✕ Deny", denyIntent).build())
                .build()

            nm.notify(pkg.hashCode() and 0x7FFFFFFF, notif)
        }
    }

    @Synchronized
    private fun teardownTun() {
        running.set(false)
        runCatching { tunInterface?.close() }
        tunInterface = null
    }

    companion object {
        const val ACTION_APPLY = "com.senvia.workspace.firewall.APPLY"
        const val ACTION_STOP = "com.senvia.workspace.firewall.STOP"
        const val ACTION_APPROVE_PKG = "com.senvia.workspace.firewall.APPROVE_PKG"
        const val ACTION_ALLOW_WIFI_ONLY_PKG = "com.senvia.workspace.firewall.ALLOW_WIFI_ONLY_PKG"
        const val ACTION_DENY_PKG = "com.senvia.workspace.firewall.DENY_PKG"
        const val EXTRA_PACKAGE = "senvia.fw.pkg"
        private const val CHANNEL_ID = "senvia_guard_requests"
        val droppedPackets = AtomicLong(0L)
        val droppedBytes = AtomicLong(0L)
        @Volatile var activeTransportLabel: String = "WI-FI"
        @Volatile var activeBlockedAppCount: Int = 0

        fun buildAuthorizedIntent(context: Context, action: String): Intent =
            SenviaAppIntegrityHardener.attachControlToken(
                Intent(context, SenviaFirewallService::class.java).setAction(action),
            )
    }
}
