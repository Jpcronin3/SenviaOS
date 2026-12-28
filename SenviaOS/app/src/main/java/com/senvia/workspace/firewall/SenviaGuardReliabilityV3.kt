package com.senvia.workspace.firewall

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.senvia.workspace.core.SenviaWorkspaceRoot
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject

/** G3: single authoritative, validated JSON snapshot with tamper-evident SHA-256 seal. */
class SenviaGuardRuleRepositoryV3(context: Context) {
    private val appCtx = context.applicationContext
    private val file = File(appCtx.createDeviceProtectedStorageContext().filesDir, "guard_rules_v3.json")
    private val backup = File(file.parentFile, "guard_rules_v3.previous.json")
    data class SaveResult(val success: Boolean, val message: String)
    @Volatile var lastSealVerified: Boolean = true
        private set

    @Synchronized fun save(rules: Map<String, Boolean>): SaveResult {
        val normalized = sortedMapOf<String, Boolean>()
        for ((key, allow) in rules) {
            val parts = key.split('|')
            if (parts.size != 3 || parts[0].isBlank() || parts[0].contains('\n') ||
                parts[1] !in setOf("TCP", "UDP", "TCP6", "UDP6") ||
                (parts[2].toIntOrNull() ?: 0) !in 1..65535) return SaveResult(false, "Invalid rule key")
            normalized[key] = allow
        }
        val entries = JSONObject()
        for ((key, value) in normalized) entries.put(key, value)
        val canonicalPayload = "v3|" + normalized.entries.joinToString(";") { "${it.key}=${it.value}" }
        val seal = SenviaAppIntegrityHardener.computeSealedIntegrityDigest("guard_rules_v3", canonicalPayload, appCtx)
        val obj = JSONObject()
            .put("schemaVersion", 3)
            .put("integritySha256", seal)
            .put("rules", entries)
        val tmp = File(file.parentFile, file.name + ".tmp")
        return try {
            FileOutputStream(tmp).use { out ->
                out.write(obj.toString().toByteArray(Charsets.UTF_8)); out.fd.sync()
            }
            if (file.exists() && !file.copyTo(backup, overwrite = true).isFile)
                return SaveResult(false, "Backup failed")
            if (!tmp.renameTo(file)) return SaveResult(false, "Atomic replacement failed")
            lastSealVerified = true
            SaveResult(true, "Committed")
        } catch (e: Exception) {
            SaveResult(false, e.javaClass.simpleName)
        } finally { tmp.delete() }
    }

    @Synchronized fun load(): Map<String, Boolean>? {
        fun read(f: File): Map<String, Boolean>? {
            return try {
                val obj = JSONObject(f.readText(Charsets.UTF_8))
                if (obj.getInt("schemaVersion") != 3) return null
                val rules = obj.getJSONObject("rules")
                val result = linkedMapOf<String, Boolean>()
                val keys = rules.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val parts = key.split('|')
                    if (parts.size != 3 || parts[0].isBlank() ||
                        parts[1] !in setOf("TCP", "UDP", "TCP6", "UDP6") ||
                        (parts[2].toIntOrNull() ?: 0) !in 1..65535 ||
                        rules.opt(key) !is Boolean) return null
                    result[key] = rules.getBoolean(key)
                }
                val savedSeal = obj.optString("integritySha256", "")
                if (savedSeal.isNotEmpty()) {
                    val sorted = result.toSortedMap()
                    val canonicalPayload = "v3|" + sorted.entries.joinToString(";") { "${it.key}=${it.value}" }
                    val expected = SenviaAppIntegrityHardener.computeSealedIntegrityDigest("guard_rules_v3", canonicalPayload, appCtx)
                    if (!SenviaAppIntegrityHardener.constantTimeEquals(savedSeal, expected)) {
                        lastSealVerified = false
                        SenviaGuardEnforcementEvidenceV3.record(
                            "integrity|guard_rules_v3|0",
                            SenviaGuardEnforcementEvidenceV3.State.FAILED,
                            "Tamper-evident seal mismatch on ${f.name}",
                        )
                        return null
                    }
                }
                lastSealVerified = true
                result
            } catch (_: Exception) { null }
        }
        return if (file.exists()) read(file) ?: if (backup.exists()) read(backup) else null
        else if (backup.exists()) read(backup) else emptyMap()
    }
}

/** G4: explicit evidence tracking; requests are never presented as confirmed blocks. */
object SenviaGuardEnforcementEvidenceV3 {
    enum class State { OBSERVED, APPLY_REQUESTED, APPLIED_CONFIRMED, FAILED, UNAVAILABLE }
    data class Record(val ruleKey: String, val state: State, val timestampMs: Long, val detail: String)
    private val records = java.util.concurrent.ConcurrentHashMap<String, Record>()
    fun record(ruleKey: String, state: State, detail: String = "") {
        require(ruleKey.isNotBlank())
        records[ruleKey] = Record(ruleKey, state, System.currentTimeMillis(), detail.take(160))
    }
    fun get(ruleKey: String): Record? = records[ruleKey]
    fun snapshot(): List<Record> = records.values.sortedByDescending { it.timestampMs }.take(200)
    fun clear() = records.clear()
}

/** G5: bounded serial background operations with cancellation, reattach safety, and main-thread results. */
class SenviaGuardWorkCoordinatorV3 {
    private var executor: ExecutorService = newWorker()
    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicLong()
    @Volatile private var task: Future<*>? = null

    private fun newWorker(): ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "senvia-guard-v3-worker").apply { isDaemon = true }
    }

    @Synchronized fun submit(work: () -> String, completed: (String) -> Unit) {
        if (executor.isShutdown || executor.isTerminated) {
            executor = newWorker()
        }
        task?.cancel(true)
        val id = generation.incrementAndGet()
        task = executor.submit {
            val result = try { work() } catch (e: Exception) { "FAILED: ${e.javaClass.simpleName}" }
            main.post { if (generation.get() == id) completed(result) }
        }
    }
    @Synchronized fun cancel() { generation.incrementAndGet(); task?.cancel(true); task = null }
    @Synchronized fun close() { cancel(); executor.shutdownNow() }
}

/** G6: distinguish observation, policy and verified enforcement. */
object SenviaGuardAuditV3 {
    enum class Verification { VERIFIED, OBSERVED, INCOMPLETE, UNAVAILABLE }
    data class Finding(
        val id: String,
        val severity: String,
        val verification: Verification,
        val summary: String,
        val timestampMs: Long = System.currentTimeMillis(),
    )
    fun assess(tunnelConfirmed: Boolean, socketScanAvailable: Boolean, restrictedPortObserved: Boolean): List<Finding> {
        val out = mutableListOf<Finding>()
        if (!tunnelConfirmed) out += Finding(
            "TUNNEL_UNVERIFIED", "WARN", Verification.UNAVAILABLE,
            "VPN enforcement has not been independently confirmed",
        )
        if (!socketScanAvailable) out += Finding(
            "SOCKET_SCAN_UNAVAILABLE", "INFO", Verification.INCOMPLETE,
            "Socket visibility is incomplete",
        )
        if (restrictedPortObserved) out += Finding(
            "RESTRICTED_PORT_OBSERVED", "WARN", Verification.OBSERVED,
            "Restricted destination port observed; blocking not confirmed",
        )
        if (out.isEmpty()) out += Finding(
            "NO_FINDINGS", "INFO", Verification.OBSERVED,
            "No matching risks in the supplied observations; not proof of complete protection",
        )
        return out
    }
}

/**
 * Runtime App Component & Rule-Store Integrity Hardener (`SenviaAppIntegrityHardener`).
 * Protects internal SenviaOS app components, service commands, and Guard rule files from
 * unauthorized modification, forged external intents, or accidental editor overwrites.
 */
object SenviaAppIntegrityHardener {
    const val EXTRA_GUARD_CONTROL_TOKEN = "com.senvia.workspace.guard.CONTROL_TOKEN"

    private val processToken: String by lazy {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        bytes.joinToString("") { "%02x".format(it) }
    }

    @Volatile private var cachedSigningDigest: String? = null
    @Volatile private var tamperRejectCount: Long = 0L

    data class ComponentIntegrityReport(
        val verified: Boolean,
        val signingCertSha256Short: String,
        val allowBackupDisabled: Boolean,
        val componentsIntactCount: Int,
        val totalCriticalComponents: Int,
        val firewallRulesSealed: Boolean,
        val v3RepoSealed: Boolean,
        val selfProtectionLocked: Boolean,
        val forgedIntentBlocks: Long,
        val warnings: List<String>,
        val summary: String,
    )

    fun sessionControlToken(): String = processToken

    fun attachControlToken(intent: Intent): Intent =
        intent.putExtra(EXTRA_GUARD_CONTROL_TOKEN, processToken)

    fun verifyControlToken(intent: Intent?): Boolean {
        val supplied = intent?.getStringExtra(EXTRA_GUARD_CONTROL_TOKEN).orEmpty()
        val ok = supplied.isNotEmpty() && constantTimeEquals(supplied, processToken)
        if (!ok) {
            tamperRejectCount++
            SenviaGuardEnforcementEvidenceV3.record(
                "integrity|service_cmd|0",
                SenviaGuardEnforcementEvidenceV3.State.FAILED,
                "Rejected unauthenticated external Guard service command (total=$tamperRejectCount)",
            )
        }
        return ok
    }

    fun forgedCommandBlockCount(): Long = tamperRejectCount

    fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }

    fun computeSha256Hex(payload: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun signingCertSha256(context: Context): String {
        cachedSigningDigest?.let { return it }
        val appCtx = context.applicationContext
        val computed = runCatching {
            val pm = appCtx.packageManager
            val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val pi = pm.getPackageInfo(appCtx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val info = pi.signingInfo
                val sigs = if (info != null && info.hasMultipleSigners()) info.apkContentsSigners else info?.signingCertificateHistory
                sigs?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                val pi = pm.getPackageInfo(appCtx.packageName, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                pi.signatures?.firstOrNull()?.toByteArray()
            }
            if (certBytes != null && certBytes.isNotEmpty()) {
                val digest = MessageDigest.getInstance("SHA-256").digest(certBytes)
                digest.joinToString("") { "%02x".format(it) }
            } else {
                "unsigned-dev"
            }
        }.getOrDefault("unavailable")
        cachedSigningDigest = computed
        return computed
    }

    fun computeSealedIntegrityDigest(domain: String, canonicalPayload: String, context: Context): String {
        val certFp = signingCertSha256(context)
        val pkg = context.applicationContext.packageName
        return computeSha256Hex("SENVIA_SEAL_V1|$pkg|$certFp|$domain|$canonicalPayload")
    }

    fun isProtectedSelfPackage(pkg: String): Boolean =
        pkg == "com.senvia.workspace" || pkg == "com.android.systemui"

    /**
     * Returns true if [file] is an internal SenviaOS app component, manifest/rule store, or
     * Guard configuration file that must be protected from accidental modification or overwrite.
     */
    fun isProtectedInternalPath(context: Context, file: File): Boolean {
        val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        val appCtx = context.applicationContext
        val deFiles = runCatching { appCtx.createDeviceProtectedStorageContext().filesDir.canonicalPath }.getOrDefault("")
        val ceFiles = runCatching { appCtx.filesDir.canonicalPath }.getOrDefault("")
        val sharedPrefs = runCatching { File(appCtx.applicationInfo.dataDir, "shared_prefs").canonicalPath }.getOrDefault("")
        val protectedNames = setOf(
            "senvia_firewall_rules.json",
            "senvia_firewall_rules.json.tmp",
            "guard_rules_v3.json",
            "guard_rules_v3.previous.json",
            "senvia_guard_rules.json",
            "senvia_guard_activity.log",
            "senvia_guard_integrity.seal",
        )
        if (file.name in protectedNames) return true
        if (deFiles.isNotEmpty() && canonical.startsWith(deFiles)) return true
        if (sharedPrefs.isNotEmpty() && canonical.startsWith(sharedPrefs)) return true
        if (ceFiles.isNotEmpty() && canonical.startsWith(ceFiles) &&
            (canonical.contains("guard") || canonical.contains("firewall") || canonical.contains("security"))
        ) {
            return true
        }
        return false
    }

    fun auditComponentIntegrity(context: Context): ComponentIntegrityReport {
        val appCtx = context.applicationContext
        val pm = appCtx.packageManager
        val pkg = appCtx.packageName
        val warnings = mutableListOf<String>()

        val certSha = signingCertSha256(appCtx)
        val certShort = if (certSha.length >= 16) "${certSha.take(8)}…${certSha.takeLast(8)}" else certSha
        if (certSha == "unsigned-dev" || certSha == "unavailable") {
            warnings += "APK signing certificate digest unavailable ($certSha)"
        }

        val appInfo = runCatching { appCtx.applicationInfo }.getOrNull()
        val allowBackupDisabled = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) == 0
        if (!allowBackupDisabled) {
            warnings += "android:allowBackup is enabled (hardening recommends allowBackup=false)"
        }

        val criticalClasses = listOf(
            "com.senvia.workspace.shell.SenviaHomeActivity",
            "com.senvia.workspace.firewall.SenviaFirewallActivity",
            "com.senvia.workspace.firewall.SenviaFirewallService",
            "com.senvia.workspace.files.SenviaFilesActivity",
            "com.senvia.workspace.config.SenviaConfigActivity",
        )
        var intactCount = 0
        for (cls in criticalClasses) {
            val state = runCatching {
                pm.getComponentEnabledSetting(ComponentName(pkg, cls))
            }.getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
            if (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT ||
                state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            ) {
                intactCount++
            } else {
                warnings += "Critical component disabled or altered: ${cls.substringAfterLast('.')}"
            }
        }

        // Verify internal activities remain non-exported against external intent tampering
        val lockedInternalActivities = listOf(
            "com.senvia.workspace.firewall.SenviaFirewallActivity",
            "com.senvia.workspace.files.SenviaFilesActivity",
            "com.senvia.workspace.terminal.SenviaTerminalActivity",
            "com.senvia.workspace.config.SenviaConfigActivity",
        )
        for (cls in lockedInternalActivities) {
            runCatching {
                val ai = pm.getActivityInfo(ComponentName(pkg, cls), 0)
                if (ai.exported) {
                    warnings += "Internal activity ${cls.substringAfterLast('.')} unexpectedly exported"
                }
            }
        }

        // Verify VPN service permission lock
        runCatching {
            val si = pm.getServiceInfo(ComponentName(pkg, "com.senvia.workspace.firewall.SenviaFirewallService"), 0)
            if (si.permission != android.Manifest.permission.BIND_VPN_SERVICE) {
                warnings += "SenviaFirewallService missing BIND_VPN_SERVICE permission lock"
            }
        }.onFailure {
            warnings += "Unable to verify SenviaFirewallService manifest registration"
        }

        val fwRules = runCatching { SenviaWorkspaceRoot.get(appCtx).firewallRules }.getOrNull()
        val fwSealed = fwRules?.isIntegritySealValid() ?: false
        if (!fwSealed) {
            warnings += "Firewall rule store seal mismatch — possible external tampering detected"
        }
        val v3Repo = SenviaGuardRuleRepositoryV3(appCtx)
        val v3Loaded = v3Repo.load()
        val v3Sealed = v3Loaded != null && v3Repo.lastSealVerified
        if (!v3Sealed) {
            warnings += "V3 Guard rule repository integrity seal verification failed"
        }

        val selfProtected = fwRules == null || (!fwRules.isPackageBlocked(pkg, isSystemApp = false) &&
            !fwRules.isPackageWifiBlocked(pkg, isSystemApp = false) &&
            !fwRules.isPackageMobileBlocked(pkg, isSystemApp = false))
        if (!selfProtected) {
            warnings += "Self-protection invariant violated for $pkg"
        }

        val verified = warnings.isEmpty() && intactCount == criticalClasses.size && fwSealed && v3Sealed && selfProtected
        val summary = buildString {
            append(if (verified) "INTEGRITY SEALED" else "INTEGRITY ATTENTION (${warnings.size})")
            append(" • Cert: $certShort")
            append(" • Components: $intactCount/${criticalClasses.size}")
            append(" • BackupLock: ${if (allowBackupDisabled) "ON" else "OFF"}")
            append(" • RuleSeals: ${if (fwSealed && v3Sealed) "VERIFIED" else "CHECK"}")
            append(" • CmdBlocks: $tamperRejectCount")
            if (warnings.isNotEmpty()) {
                append("\n")
                append(warnings.joinToString("\n") { "• $it" })
            }
        }
        SenviaGuardEnforcementEvidenceV3.record(
            "integrity|app_hardening|0",
            if (verified) SenviaGuardEnforcementEvidenceV3.State.APPLIED_CONFIRMED else SenviaGuardEnforcementEvidenceV3.State.FAILED,
            "Cert=$certShort Components=$intactCount/${criticalClasses.size} Seals=${fwSealed && v3Sealed}",
        )
        return ComponentIntegrityReport(
            verified = verified,
            signingCertSha256Short = certShort,
            allowBackupDisabled = allowBackupDisabled,
            componentsIntactCount = intactCount,
            totalCriticalComponents = criticalClasses.size,
            firewallRulesSealed = fwSealed,
            v3RepoSealed = v3Sealed,
            selfProtectionLocked = selfProtected,
            forgedIntentBlocks = tamperRejectCount,
            warnings = warnings,
            summary = summary,
        )
    }
}

