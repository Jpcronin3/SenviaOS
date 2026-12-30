package com.senvia.workspace.core

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.senvia.workspace.config.SenviaAppVersion
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Live Android Project Treble / A-B slot / Bootloader / Root compatibility inspector
 * backing `rom_builder/build_senvia_rom.py`. Zero `org.json.*` dependencies.
 */
object SenviaCustomRomForge {

    data class DeviceRomTopology(
        val model: String,
        val abi: String,
        val androidRelease: String,
        val trebleEnabled: Boolean,
        val vndkVersion: String,
        val dynamicPartitions: Boolean,
        val slotSuffix: String,
        val bootloaderLocked: Boolean,
        val verifiedBootState: String,
        val hasRootSu: Boolean,
        val recommendedPath: String,
        val guidanceNote: String,
        val deviceCodename: String = "",
        val socPlatform: String = "",
        val activeRomVersion: String = "",
        val activeRomTarget: String = "",
        val activeRomCodename: String = "",
        val activeRomProfile: String = "",
    )

    fun classifyTopology(
        model: String,
        abi: String,
        androidRelease: String,
        trebleEnabled: Boolean,
        vndkVersion: String,
        dynamicPartitions: Boolean,
        slotSuffix: String,
        bootloaderLocked: Boolean,
        verifiedBootState: String,
        hasRootSu: Boolean,
        deviceCodename: String = "",
        socPlatform: String = "",
        activeRomVersion: String = "",
        activeRomTarget: String = "",
        activeRomCodename: String = "",
        activeRomProfile: String = "",
    ): DeviceRomTopology {
        val (path, note) = when {
            hasRootSu && !bootloaderLocked && trebleEnabled -> "UNLOCKED_TREBLE_FULL_ROM_AND_MAGISK" to
                "Unlocked Treble + Root detected: eligible for baked ext4 system.img Fastbootd ROM, Recovery OTA, and Magisk Systemless ROM."
            hasRootSu -> "MAGISK_SYSTEMLESS_ROM" to
                "Root detected: SenviaOS-Magisk-Systemless-ROM.zip can mount /system/priv-app without touching dm-verity."
            !bootloaderLocked && trebleEnabled -> "TREBLE_ARM64_GSI_OR_RECOVERY_OTA" to
                "Unlocked Treble device: eligible for Recovery Sideload OTA zip or arm64_${if (slotSuffix.isNotEmpty()) "ab" else "a"} GSI overlay."
            bootloaderLocked && trebleEnabled -> "LOCKED_BOOTLOADER_DEBUG_APK_OR_UNLOCK_GSI" to
                "Stock locked bootloader preserves Verified Boot. Install signed APK normally; unlocking is required for custom GSI/OTA."
            else -> "DEBUG_APK_ONLY" to
                "Use standard APK install or check bootloader unlock support before attempting ROM overlays."
        }
        return DeviceRomTopology(
            model = model.ifBlank { "unknown" },
            abi = abi.ifBlank { "arm64-v8a" },
            androidRelease = androidRelease.ifBlank { "unknown" },
            trebleEnabled = trebleEnabled,
            vndkVersion = vndkVersion.ifBlank { "default" },
            dynamicPartitions = dynamicPartitions,
            slotSuffix = slotSuffix.ifBlank { "none" },
            bootloaderLocked = bootloaderLocked,
            verifiedBootState = verifiedBootState.ifBlank { "unknown" },
            hasRootSu = hasRootSu,
            recommendedPath = path,
            guidanceNote = note,
            deviceCodename = deviceCodename.ifBlank { "" },
            socPlatform = socPlatform.ifBlank { "" },
            activeRomVersion = activeRomVersion.ifBlank { "" },
            activeRomTarget = activeRomTarget.ifBlank { "" },
            activeRomCodename = activeRomCodename.ifBlank { "" },
            activeRomProfile = activeRomProfile.ifBlank { "" },
        )
    }

    private fun readProp(name: String): String = runCatching {
        val p = ProcessBuilder("/system/bin/getprop", name).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().use { it.readText() }.trim()
        p.waitFor()
        out
    }.getOrDefault("")

    fun probeDevice(): DeviceRomTopology {
        val hasSu = listOf(
            "/system/bin/su",
            "/system_ext/bin/su",
            "/product/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/debug_ramdisk/su",
            "/data/adb/magisk/magisk",
        ).any { runCatching { File(it).exists() }.getOrDefault(false) }
        val lockedRaw = readProp("ro.boot.flash.locked")
        return classifyTopology(
            model = readProp("ro.product.model").ifBlank { Build.MODEL ?: "Android" },
            abi = readProp("ro.product.cpu.abi").ifBlank { Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a" },
            androidRelease = readProp("ro.build.version.release").ifBlank { Build.VERSION.RELEASE ?: "?" },
            trebleEnabled = readProp("ro.treble.enabled").equals("true", ignoreCase = true),
            vndkVersion = readProp("ro.vndk.version"),
            dynamicPartitions = readProp("ro.boot.dynamic_partitions").equals("true", ignoreCase = true),
            slotSuffix = readProp("ro.boot.slot_suffix"),
            bootloaderLocked = lockedRaw != "0",
            verifiedBootState = readProp("ro.boot.verifiedbootstate"),
            hasRootSu = hasSu,
            deviceCodename = readProp("ro.product.device"),
            socPlatform = readProp("ro.board.platform").ifBlank { readProp("ro.hardware") },
            activeRomVersion = readProp("ro.senvia.rom.version"),
            activeRomTarget = readProp("ro.senvia.rom.target"),
            activeRomCodename = readProp("ro.senvia.rom.codename"),
            activeRomProfile = readProp("ro.senvia.rom.profile"),
        )
    }

    private fun jsonEsc(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")

    fun statusJson(topo: DeviceRomTopology = probeDevice(), version: String = "1.8.5"): String = buildString {
        append("{\"ok\":true,\"module\":\"rom_forge\"")
        append(",\"version\":\"").append(version).append('"')
        append(",\"model\":\"").append(jsonEsc(topo.model)).append('"')
        append(",\"device\":\"").append(jsonEsc(topo.deviceCodename)).append('"')
        append(",\"soc\":\"").append(jsonEsc(topo.socPlatform)).append('"')
        append(",\"abi\":\"").append(jsonEsc(topo.abi)).append('"')
        append(",\"android\":\"").append(jsonEsc(topo.androidRelease)).append('"')
        append(",\"treble\":").append(topo.trebleEnabled)
        append(",\"vndk\":\"").append(jsonEsc(topo.vndkVersion)).append('"')
        append(",\"dynamicPartitions\":").append(topo.dynamicPartitions)
        append(",\"slotSuffix\":\"").append(jsonEsc(topo.slotSuffix)).append('"')
        append(",\"bootloaderLocked\":").append(topo.bootloaderLocked)
        append(",\"verifiedBoot\":\"").append(jsonEsc(topo.verifiedBootState)).append('"')
        append(",\"hasRootSu\":").append(topo.hasRootSu)
        append(",\"activeRomVersion\":\"").append(jsonEsc(topo.activeRomVersion)).append('"')
        append(",\"activeRomTarget\":\"").append(jsonEsc(topo.activeRomTarget)).append('"')
        append(",\"activeRomCodename\":\"").append(jsonEsc(topo.activeRomCodename)).append('"')
        append(",\"activeRomProfile\":\"").append(jsonEsc(topo.activeRomProfile)).append('"')
        append(",\"recommendedPath\":\"").append(topo.recommendedPath).append('"')
        append(",\"guidance\":\"").append(jsonEsc(topo.guidanceNote)).append('"')
        append(",\"hostCommand\":\"python3 rom_builder/build_senvia_rom.py --stage-all\"")
        append(",\"nuuHostCommand\":\"python3 rom_builder/build_nuu_x7_rom.py --build-all\"}")
    }

    fun exportDeviceProfile(context: Context): File {
        val dir = File(context.filesDir, "rom_forge").apply { mkdirs() }
        val out = File(dir, "device_rom_profile.json")
        out.writeText(statusJson(probeDevice(), SenviaAppVersion.shortVersion(context)) + "\n", Charsets.UTF_8)
        return out
    }
}

object SenviaCustomRomForgeOverlay {
    private val openDialogs = WeakHashMap<Activity, WeakReference<Dialog>>()

    fun closeIfOpen(activity: Activity): Boolean {
        val dlg = openDialogs[activity]?.get() ?: return false
        openDialogs.remove(activity)
        return runCatching { if (dlg.isShowing) { dlg.dismiss(); true } else false }.getOrDefault(false)
    }

    fun open(activity: Activity) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        closeIfOpen(activity)
        val dlg = RomForgeDialog(activity)
        openDialogs[activity] = WeakReference(dlg)
        dlg.setOnDismissListener { if (openDialogs[activity]?.get() === dlg) openDialogs.remove(activity) }
        runCatching { dlg.show() }
    }

    private class RomForgeDialog(private val activity: Activity) :
        Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar) {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
            val tf = SenviaPreferences.activeTypeface(activity)
            val fallbackTop = (42 * d).roundToInt()

            val root = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(0xFF041016.toInt())
                setPadding((12 * d).roundToInt(), fallbackTop, (12 * d).roundToInt(), (16 * d).roundToInt())
                setOnApplyWindowInsetsListener { v, insets ->
                    if (Build.VERSION.SDK_INT >= 30) {
                        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                        v.setPadding(bars.left + (12 * d).roundToInt(), max(bars.top, fallbackTop), bars.right + (12 * d).roundToInt(), bars.bottom + (16 * d).roundToInt())
                    }
                    insets
                }
            }

            val hdr = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            hdr.addView(TextView(activity).apply {
                text = "Custom ROM & Treble GSI Forge"
                typeface = tf; textSize = 13.0f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            hdr.addView(Button(activity).apply {
                text = "Close"; typeface = tf; textSize = 10f; isAllCaps = false
                setTextColor(SenviaUiChrome.TEXT_ICE)
                background = SenviaUiChrome.roundedPanel(0xFF0B222A.toInt(), SenviaUiChrome.BORDER_TEAL, 10f, 1)
                setPadding((12 * d).roundToInt(), (5 * d).roundToInt(), (12 * d).roundToInt(), (5 * d).roundToInt())
                setOnClickListener { dismiss() }
            })
            root.addView(hdr)

            val topo = SenviaCustomRomForge.probeDevice()
            val bodyTv = TextView(activity).apply {
                typeface = Typeface.MONOSPACE; textSize = 10.6f; setTextColor(SenviaUiChrome.TEXT_ICE)
                setLineSpacing(0f, 1.32f)
                background = SenviaUiChrome.roundedPanel(0xFF071A21.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
                setPadding((12 * d).roundToInt(), (12 * d).roundToInt(), (12 * d).roundToInt(), (12 * d).roundToInt())
                text = buildString {
                    val devTag = if (topo.deviceCodename.isNotBlank()) " [${topo.deviceCodename}]" else ""
                    appendLine("Device              : ${topo.model}$devTag (${topo.abi})")
                    if (topo.socPlatform.isNotBlank()) {
                        appendLine("SoC / Platform      : ${topo.socPlatform}")
                    }
                    appendLine("Android Release     : ${topo.androidRelease}")
                    appendLine("Project Treble      : ${if (topo.trebleEnabled) "YES" else "NO"} (VNDK ${topo.vndkVersion})")
                    appendLine("Dynamic Partitions  : ${if (topo.dynamicPartitions) "YES" else "NO"}")
                    appendLine("A/B Slot Suffix     : ${topo.slotSuffix}")
                    appendLine("Bootloader Locked   : ${if (topo.bootloaderLocked) "YES" else "NO"} (${topo.verifiedBootState})")
                    appendLine("Root / Magisk su    : ${if (topo.hasRootSu) "PRESENT" else "NOT PRESENT"}")
                    if (topo.activeRomVersion.isNotBlank()) {
                        val codePart = topo.activeRomCodename.ifBlank { "SenviaOS" }
                        val tgtPart = topo.activeRomTarget.ifBlank { "custom" }
                        appendLine("Active SenviaOS ROM : v${topo.activeRomVersion} ($codePart • $tgtPart)")
                    }
                    if (topo.activeRomProfile.isNotBlank()) {
                        appendLine("ROM Profile         : ${topo.activeRomProfile}")
                    }
                    appendLine()
                    appendLine("Recommended Path    : ${topo.recommendedPath}")
                    appendLine(topo.guidanceNote)
                    appendLine()
                    appendLine("Host Staging Builder (macOS/Linux, < 250 MiB):")
                    appendLine("  python3 rom_builder/build_senvia_rom.py --stage-all")
                    appendLine("  -> SenviaOS-Magisk-Systemless-ROM.zip")
                    appendLine("  -> SenviaOS-Recovery-OTA-arm64.zip")
                    appendLine("  -> SenviaOS-Treble-GSI-Overlay.tar.gz")
                    appendLine()
                    appendLine("Nuu X7 (S6601LA) Baked ext4 ROM + Fastbootd:")
                    appendLine("  python3 rom_builder/build_nuu_x7_rom.py --build-all")
                    appendLine("  -> SenviaOS-v1.8.5-NuuX7-S6601LA-system.img")
                    appendLine("  -> flash_nuu_x7_fastbootd.sh")
                    appendLine()
                    appendLine("Full AOSP From-Source Note:")
                    appendLine("  Requires ~380-450 GiB on a case-sensitive volume.")
                    appendLine("  Use rom_builder/bootstrap_aosp_apfs.sh on an external SSD.")
                }
            }
            val scroll = ScrollView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                    topMargin = (8 * d).roundToInt(); bottomMargin = (8 * d).roundToInt()
                }
                addView(bodyTv)
            }
            root.addView(scroll)

            val noteTv = TextView(activity).apply {
                typeface = Typeface.MONOSPACE; textSize = 9.5f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            }
            if (topo.hasRootSu) {
                root.addView(Button(activity).apply {
                    text = "Toggle Sovereign-Lean RAM Profile (su)"
                    typeface = tf; textSize = 10.0f; isAllCaps = false
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    background = SenviaUiChrome.roundedPanel(0xFF0B222A.toInt(), SenviaUiChrome.PRIMARY_CYAN, 12f, 1)
                    setPadding((12 * d).roundToInt(), (7 * d).roundToInt(), (12 * d).roundToInt(), (7 * d).roundToInt())
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = (6 * d).roundToInt()
                    }
                    setOnClickListener {
                        noteTv.text = "Running senvia-ctl lean-profile toggle..."
                        Thread({
                            val msg = runCatching {
                                val p = ProcessBuilder("su", "-c", "/system/bin/sh /system/bin/senvia-ctl lean-profile toggle")
                                    .redirectErrorStream(true).start()
                                val out = p.inputStream.bufferedReader().use { it.readText() }.trim()
                                p.waitFor()
                                out.ifBlank { "Exit ${p.exitValue()}" }
                            }.getOrElse { "Error: ${it.message}" }
                            activity.runOnUiThread { noteTv.text = msg }
                        }, "senvia-lean-toggle").start()
                    }
                })
            }
            root.addView(Button(activity).apply {
                text = "Export device_rom_profile.json"
                typeface = tf; textSize = 10.4f; isAllCaps = false
                setTextColor(SenviaUiChrome.TEXT_ICE)
                background = SenviaUiChrome.roundedPanel(0xFF0A2229.toInt(), SenviaUiChrome.ACCENT_GOLD, 12f, 1)
                setPadding((12 * d).roundToInt(), (8 * d).roundToInt(), (12 * d).roundToInt(), (8 * d).roundToInt())
                setOnClickListener {
                    val out = runCatching { SenviaCustomRomForge.exportDeviceProfile(activity) }.getOrNull()
                    noteTv.text = if (out != null) "Saved: ${out.absolutePath}" else "Export failed"
                }
            })
            root.addView(noteTv)

            setContentView(root)
            window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            root.requestApplyInsets()
        }
    }
}
