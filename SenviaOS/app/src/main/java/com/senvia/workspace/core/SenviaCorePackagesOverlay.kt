package com.senvia.workspace.core

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * SenviaOS v1.8.5 Core VM, Shinbashira Kernel, TLA+/SNV_SFS & Google Keep Applicability Overlay.
 *
 * Uses a full-screen Dialog (keeping `AndroidManifest.xml` at exactly 11 Activities) with
 * hardened Android 15/16 status-bar inset clearance.
 */
object SenviaCorePackagesOverlay {
    private val openDialogs = WeakHashMap<Activity, WeakReference<Dialog>>()

    fun isOpen(activity: Activity): Boolean = openDialogs[activity]?.get()?.isShowing == true

    fun closeIfOpen(activity: Activity): Boolean {
        val dlg = openDialogs[activity]?.get() ?: return false
        openDialogs.remove(activity)
        return runCatching {
            if (dlg.isShowing) { dlg.dismiss(); true } else false
        }.getOrDefault(false)
    }

    fun open(activity: Activity, initialMode: String? = null) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        closeIfOpen(activity)
        val dlg = CorePackagesDialog(activity, initialMode)
        openDialogs[activity] = WeakReference(dlg)
        dlg.setOnDismissListener { openDialogs.remove(activity) }
        runCatching { dlg.show() }
    }

    private class CorePackagesDialog(
        private val activity: Activity,
        private val initialMode: String? = null,
    ) : Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar) {
        private lateinit var statusTv: TextView
        private lateinit var reportTv: TextView

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
            val tf = SenviaPreferences.activeTypeface(activity)
            val fallbackTop = (42 * d).roundToInt()

            val root = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(0xFF041118.toInt())
                setPadding(0, fallbackTop, 0, (16 * d).roundToInt())
                setOnApplyWindowInsetsListener { v, insets ->
                    if (android.os.Build.VERSION.SDK_INT >= 30) {
                        val bars = insets.getInsets(
                            android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout(),
                        )
                        v.setPadding(bars.left, max(bars.top, fallbackTop), bars.right, bars.bottom)
                    } else {
                        @Suppress("DEPRECATION")
                        v.setPadding(
                            insets.systemWindowInsetLeft,
                            max(insets.systemWindowInsetTop, fallbackTop),
                            insets.systemWindowInsetRight,
                            insets.systemWindowInsetBottom,
                        )
                    }
                    insets
                }
            }

            val hdr = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((12 * d).roundToInt(), (8 * d).roundToInt(), (12 * d).roundToInt(), (6 * d).roundToInt())
            }
            hdr.addView(TextView(activity).apply {
                typeface = tf
                textSize = 12.6f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "⚙ Core VM, Shinbashira & Keep Applicability · v1.8.5"
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            hdr.addView(Button(activity).apply {
                typeface = tf
                textSize = 10f
                isAllCaps = false
                text = "Close"
                setTextColor(SenviaUiChrome.TEXT_ICE)
                background = SenviaUiChrome.roundedPanel(0xFF0A2027.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
                setPadding((12 * d).roundToInt(), (6 * d).roundToInt(), (12 * d).roundToInt(), (6 * d).roundToInt())
                setOnClickListener { dismiss() }
            })
            root.addView(hdr)

            statusTv = TextView(activity).apply {
                typeface = tf
                textSize = 10.6f
                setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                setPadding((12 * d).roundToInt(), (2 * d).roundToInt(), (12 * d).roundToInt(), (6 * d).roundToInt())
                text = "Ready · TVM/VISA · Shinbashira · TLA+ · SNV_SFS · SpectralALU · Keep Classifier"
            }
            root.addView(statusTv)

            val chipScroll = HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                setPadding((10 * d).roundToInt(), 0, (10 * d).roundToInt(), (8 * d).roundToInt())
            }
            val chipRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            fun addChip(label: String, border: Int, onClick: () -> Unit) {
                chipRow.addView(Button(activity).apply {
                    typeface = tf
                    textSize = 10.1f
                    isAllCaps = false
                    minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                    text = label
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    background = SenviaUiChrome.roundedPanel(0xFF0A2027.toInt(), border, 14f, 1)
                    setPadding((12 * d).roundToInt(), (7 * d).roundToInt(), (12 * d).roundToInt(), (7 * d).roundToInt())
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { rightMargin = (8 * d).roundToInt() }
                    setOnClickListener { onClick() }
                })
            }

            addChip("▶ Run All Core Audits", Color.parseColor("#4ADE80")) { renderAllAudits() }
            addChip("⚡ RAM SFS & DB Packs", 0xFF2DD4BF.toInt()) { renderRamSfsPacks() }
            addChip("Mount All 5 Packs", SenviaUiChrome.PRIMARY_CYAN) {
                val pDir = SenviaRamSfsWorkspaceEngine.persistDir(activity)
                SenviaRamSfsWorkspaceEngine.ModularSfsPackId.values().forEach { SenviaRamSfsWorkspaceEngine.mountPack(it, pDir) }
                renderRamSfsPacks()
            }
            addChip("Flush & Trim Cold RAM", SenviaUiChrome.ACCENT_GOLD) {
                val freed = SenviaRamSfsWorkspaceEngine.trimForMemoryPressure(SenviaRamSfsWorkspaceEngine.persistDir(activity), emptySet())
                statusTv.text = "Flushed dirty extents & unmounted $freed pack(s)"
                renderRamSfsPacks()
            }
            addChip("TVM Sandbox & Faults", SenviaUiChrome.PRIMARY_CYAN) { renderTvm() }
            addChip("Shinbashira & Spectral ALU", SenviaUiChrome.ACCENT_GOLD) { renderShinbashiraAndSpectral() }
            addChip("TLA+ & SNV_SFS", SenviaUiChrome.BORDER_TEAL) { renderTlaAndSfs() }
            addChip("Scan Keep/Downloads", SenviaUiChrome.ACCENT_GOLD) { renderKeepScan(ingest = true) }
            addChip("Applicability Audit", SenviaUiChrome.PRIMARY_CYAN) { renderApplicabilityMatrix() }
            addChip("Mind & RAM Treemap", 0xFF2DD4BF.toInt()) {
                com.senvia.workspace.files.SenviaDiskIoAndTreemapStudioOverlay.open(activity, "RAM_MIND")
            }
            addChip("Custom ROM Forge", SenviaUiChrome.ACCENT_GOLD) {
                SenviaCustomRomForgeOverlay.open(activity)
            }
            chipScroll.addView(chipRow)
            root.addView(chipScroll)

            val bodyScroll = ScrollView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            }
            reportTv = TextView(activity).apply {
                typeface = tf
                textSize = 11.2f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setLineSpacing(0f, 1.24f)
                setPadding((14 * d).roundToInt(), (8 * d).roundToInt(), (14 * d).roundToInt(), (24 * d).roundToInt())
                background = SenviaUiChrome.roundedPanel(0xFF071A21.toInt(), SenviaUiChrome.BORDER_TEAL, 16f, 1)
            }
            bodyScroll.addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((10 * d).roundToInt(), 0, (10 * d).roundToInt(), (12 * d).roundToInt())
                addView(reportTv)
            })
            root.addView(bodyScroll)

            setContentView(root)
            window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            root.requestApplyInsets()
            if (initialMode == "ram_sfs") renderRamSfsPacks() else renderAllAudits()
        }

        private fun renderRamSfsPacks() {
            val statusJson = SenviaRamSfsWorkspaceEngine.statusJson(includeNativeBench = true)
            val allocKb = SenviaRamSfsWorkspaceEngine.totalAllocatedBytes() / 1024L
            val benchJson = SenviaIntegratedCorePackages.runNativeRamSfsBenchJson(512)
            statusTv.text = "RAM SNV_SFS Arena: ${allocKb} KB off-heap · JNI mmap=${if (benchJson != null) "ACTIVE" else "JVM"}"
            reportTv.text = buildString {
                appendLine("=== Android RAM-Backed Modular SNV_SFS Workspace ===")
                appendLine("Container Magic : 0x534E56AA (512 B blocks, seed 0xA3F1C9B7)")
                appendLine("Off-Heap Total  : ${allocKb} KB (DirectByteBuffer, zero GC heap)")
                appendLine("SQLite PRAGMAs  : ${SenviaRamSfsWorkspaceEngine.lastSqlPragmaSummary}")
                appendLine("RAM/tmpfs Probe : ${SenviaRamSfsWorkspaceEngine.probeTmpfsStatus()}")
                appendLine()
                appendLine("Modular Packs:")
                for (pack in SenviaRamSfsWorkspaceEngine.ModularSfsPackId.values()) {
                    val v = SenviaRamSfsWorkspaceEngine.getMounted(pack)
                    if (v != null) {
                        appendLine("• [MOUNTED] ${pack.title} (${pack.fileName})")
                        appendLine("    ${v.usedBlocks()}/${v.totalBlocks} blks | entries=${v.entryCount()} | hits=${v.ramHits} misses=${v.ramMisses} tamper=${v.tamperRejections} dirty=${v.hasDirtyEntries()}")
                    } else {
                        appendLine("• [COLD 0B] ${pack.title} (${pack.fileName})")
                    }
                }
                appendLine()
                if (benchJson != null) {
                    appendLine("Native C11 POSIX mmap Benchmark:")
                    appendLine("  $benchJson")
                } else {
                    appendLine("Native C11 POSIX mmap Benchmark: unavailable (JVM mode)")
                }
                appendLine()
                appendLine("Snapshot JSON:")
                appendLine(statusJson)
            }
        }

        private fun renderAllAudits() {
            val bundle = SenviaIntegratedCorePackages.runAllAudits(includeJni = true)
            statusTv.text = if (bundle.ok) {
                "ALL CORE AUDITS PASS · JNI=${if (bundle.jniReportJson != null) "ACTIVE(C11)" else "JVM_FALLBACK"}"
            } else {
                "CORE AUDIT REPORTED AN ISSUE — inspect details below"
            }
            reportTv.text = buildString {
                appendLine("=== SenviaOS v${bundle.versionLabel()} Integrated Core Verification ===")
                appendLine("Overall Status : ${if (bundle.ok) "PASS" else "FAIL"}")
                appendLine("Native C11 JNI : ${if (bundle.jniReportJson != null) "CONNECTED (libsenviapty.so)" else "UNAVAILABLE (Kotlin core active)"}")
                if (bundle.jniReportJson != null) appendLine("  ${bundle.jniReportJson}")
                appendLine()
                appendLine("1. TVM / VISA Sandbox : ${if (bundle.tvm.ok) "PASS" else "FAIL"} (acc=${bundle.tvm.snvaAcc}, timeout=${bundle.tvm.timeoutSteps}, prov=${bundle.tvm.sha256Provenance.take(16)})")
                appendLine(String.format(Locale.US, "2. Shinbashira Core   : %s (jitter=%.2fx, SWSR=%d jobs, bloom=%d kept/%d pruned)",
                    if (bundle.shinbashira.ok) "PASS" else "FAIL", bundle.shinbashira.jitterReductionRatio,
                    bundle.shinbashira.npuJobsCompleted, bundle.shinbashira.bloomKept, bundle.shinbashira.bloomPruned))
                appendLine("3. TLA+ Allocator     : ${if (bundle.tla.ok) "PASS" else "FAIL"} (journal=${bundle.tla.journalEntries}, tornDetected=${bundle.tla.tornWriteDetectedPreRecovery}, active=${bundle.tla.allocatedBlocksAfterRecovery})")
                appendLine("4. SNV_SFS Extents    : ${if (bundle.snvSfs.ok) "PASS" else "FAIL"} (${bundle.snvSfs.magicHex}, blk=[${bundle.snvSfs.block0},${bundle.snvSfs.block1}], tamper=${bundle.snvSfs.tamperDetected})")
                appendLine(String.format(Locale.US, "5. SpectralALU + KN   : %s (%d lanes, replay=%s, peak=%.2f dB, KN=%.4f)",
                    if (bundle.spectral.ok) "PASS" else "FAIL", bundle.spectral.laneCount,
                    bundle.spectral.replayParityOk, bundle.spectral.peakLaneSnrDb, bundle.spectral.kneserNeyCoherence))
                appendLine()
                appendLine("Note: SNV_SFS (0x534E56AA) is the deterministic extent filesystem model, distinct from Linux Mariner SquashFS .sfs packs.")
            }
        }

        private fun SenviaIntegratedCorePackages.CoreAuditBundle.versionLabel(): String = SenviaIntegratedCorePackages.VERSION

        private fun renderTvm() {
            val r = SenviaIntegratedCorePackages.runTvmAndVisaAudit()
            statusTv.text = "TVM/VISA Sandbox: ${if (r.ok) "PASS" else "FAIL"}"
            reportTv.text = buildString {
                appendLine("=== TVM / VISA Sandbox & Fault-Trap Suite ===")
                appendLine("SNVA LD/ST Roundtrip     : A=${r.snvaAcc}, mem[7]=${r.snvaMem7}")
                appendLine("Infinite Loop Timeout    : ${r.timeoutSteps} / 1000 cycles")
                appendLine("success_flow.sasm        : ${if (r.successOk) "PASS" else "FAIL"}")
                appendLine("protection_fault.sasm    : ${if (r.protectionFaultCaught) "TRAPPED (PROT_FAULT)" else "MISS"}")
                appendLine("privilege_reduction      : ${if (r.privilegeDropFaultCaught) "TRAPPED (PRIV_DROP_FAULT)" else "MISS"}")
                appendLine("direct_unprivileged      : ${if (r.directUnprivFaultCaught) "TRAPPED (UNPRIV_FAULT)" else "MISS"}")
                appendLine("Provenance SHA-256       : ${r.sha256Provenance}")
            }
        }

        private fun renderShinbashiraAndSpectral() {
            val sh = SenviaIntegratedCorePackages.runShinbashiraAudit()
            val sp = SenviaIntegratedCorePackages.runSpectralAluAudit()
            statusTv.text = "Shinbashira=${if (sh.ok) "PASS" else "FAIL"} · SpectralALU=${if (sp.ok) "PASS" else "FAIL"}"
            reportTv.text = buildString {
                appendLine("=== Shinbashira Kuramoto Damper & NPU SWSR Ring ===")
                appendLine(String.format(Locale.US, "Jitter Reduction Ratio : %.3fx (threshold > 2.5x)", sh.jitterReductionRatio))
                appendLine("64B-Aligned SWSR Jobs  : ${sh.npuJobsCompleted} / 4 completed")
                appendLine("BloomEngram Pruning    : ${sh.bloomKept} kept, ${sh.bloomPruned} pruned (< 0.40f)")
                appendLine("Pruned Signatures      : ${sh.prunedNames.joinToString(", ")}")
                appendLine()
                appendLine("=== SpectralALU & Trigram Kneser-Ney (D=0.75) ===")
                appendLine("Center Frequency       : ${sp.centerFreqHz} Hz (8 x 5 MHz lanes)")
                appendLine("Pilot SNR Threshold    : ${sp.pilotSnrThresholdDb} dB")
                appendLine(String.format(Locale.US, "Peak Lane SNR          : %.2f dB", sp.peakLaneSnrDb))
                appendLine("Deterministic Replay   : ${if (sp.replayParityOk) "PASS" else "FAIL"}")
                appendLine("Estimated Throughput   : ${sp.estimatedOpsPerSec} ops/s")
                appendLine(String.format(Locale.US, "KN Coherence Score     : %.4f", sp.kneserNeyCoherence))
            }
        }

        private fun renderTlaAndSfs() {
            val tla = SenviaIntegratedCorePackages.runTlaAllocatorAudit()
            val sfs = SenviaIntegratedCorePackages.runSnvSfsAudit()
            statusTv.text = "TLA+=${if (tla.ok) "PASS" else "FAIL"} · SNV_SFS=${if (sfs.ok) "PASS" else "FAIL"}"
            reportTv.text = buildString {
                appendLine("=== TLA+ SenviaAllocator Crash & Recovery ===")
                appendLine("Journal Length         : ${tla.journalEntries} records")
                appendLine("Torn Write Detected    : ${tla.tornWriteDetectedPreRecovery}")
                appendLine("NoContradiction        : ${tla.noContradictionOk}")
                appendLine("NoDoubleAlloc          : ${tla.noDoubleAllocOk}")
                appendLine("DurableInvariant       : ${tla.durableInvariantOk}")
                appendLine("Blocks After Recovery  : ${tla.allocatedBlocksAfterRecovery}")
                appendLine()
                appendLine("=== SNV_SFS Deterministic Extent Allocator ===")
                appendLine("Magic / Seed           : ${sfs.magicHex} / ${sfs.seedHex}")
                appendLine("Allocated Extents      : ${sfs.block0} (4 blks), ${sfs.block1} (8 blks)")
                appendLine("Xorshift64 Hash        : ${sfs.livenessHashHex}")
                appendLine("Tamper Detected        : ${sfs.tamperDetected}")
                appendLine("Shorthand Classes      : ${sfs.shorthandClasses.entries.joinToString { "0x0${it.key}=${it.value}" }}")
            }
        }

        private fun renderKeepScan(ingest: Boolean) {
            val dirs = SenviaIntegratedCorePackages.defaultKeepScanDirs(activity)
            val found = dirs.flatMap { SenviaIntegratedCorePackages.SenviaKeepAndDrivePackageIngestor.scanDirectory(it) }
            val ingested = mutableListOf<String>()
            if (ingest) {
                found.filter { it.ingestible }.take(8).forEach { item ->
                    val (ok, info) = SenviaIntegratedCorePackages.SenviaKeepAndDrivePackageIngestor.ingestKeepNoteToGrove(
                        activity, item, item.previewText,
                    )
                    if (ok) ingested.add("${item.name} -> ${info.substringAfterLast('/')}")
                }
            }
            statusTv.text = "Scanned ${dirs.size} dirs · ${found.size} item(s) · ${ingested.size} ingested"
            reportTv.text = buildString {
                appendLine("=== Google Keep Takeout & Drive Package Scanner ===")
                dirs.forEach { appendLine("Dir: ${it.absolutePath} (${if (it.isDirectory) "exists" else "absent"})") }
                appendLine()
                if (found.isEmpty()) {
                    appendLine("No Keep/Drive export files detected on local storage yet.")
                    appendLine("Export Google Keep Takeout (.json/.html/.md/.txt) into:")
                    appendLine("  /sdcard/Senvia/Keep/")
                    appendLine("Superseded APKs, Unity .cs scripts, and ambiguous notes are strictly abstained.")
                } else {
                    found.take(30).forEach {
                        appendLine("• [${it.verdict.name}] ${it.name} (${it.sizeBytes} B) — ${it.reason}")
                    }
                }
                if (ingested.isNotEmpty()) {
                    appendLine()
                    appendLine("Ingested into grove_keep_notes/:")
                    ingested.forEach { appendLine("  + $it") }
                }
            }
        }

        private fun renderApplicabilityMatrix() {
            statusTv.text = "Source Mirror Applicability Audit (v2.5.0 -> v1.8.5)"
            reportTv.text = buildString {
                appendLine("=== Integrated Core Packages Applicability Matrix ===")
                appendLine("Source mirror: ~/Desktop/senviaos_integrated_project_v2.5.0 (2)")
                appendLine("Version synced: 1.5.0 -> 1.8.5 (versionCode 215)")
                appendLine()
                appendLine("[INTEGRATED]")
                appendLine("• TVM / VISA visual compiler (.sasm, SNVA, 0xA1..0xFF)")
                appendLine("• Shinbashira Kuramoto damper, SWSR NPU ring, BloomEngram")
                appendLine("• TLA+ SenviaAllocator formal spec & crash-recovery verifier")
                appendLine("• SNV_SFS (0x534E56AA, seed 0xA3F1C9B7) extent allocator")
                appendLine("• SpectralALU (2.45 GHz, 8x5 MHz lanes, 20 dB SNR)")
                appendLine("• SAT SQLite lineage schema & models seed")
                appendLine("• senvia_rpc.proto & routing SVG spec")
                appendLine("• Bare-metal x86 linux/proto/ (v0.0.1) reference kernel")
                appendLine("• Trigram Kneser-Ney (D=0.75) coherence scorer")
                appendLine()
                appendLine("[EXCLUDED — SUPERSEDED / FOREIGN]")
                appendLine("• 10 legacy SenviaShell-v1.7.2..1.7.5 APKs (>100 MB each)")
                appendLine("• Precompiled Mach-O binaries in bin/ & nested .tar.gz")
                appendLine("• Unity MonoBehaviour .cs scripts (replaced by AirThermoSolver)")
                appendLine("• .DS_Store, __pycache__, *.backup.*, standalone Dec 17 Braille")
            }
        }
    }
}
