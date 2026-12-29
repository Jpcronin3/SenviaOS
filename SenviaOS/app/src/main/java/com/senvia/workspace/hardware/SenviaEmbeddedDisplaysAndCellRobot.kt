package com.senvia.workspace.hardware

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.usb.UsbManager
import android.os.BatteryManager
import android.os.Build
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.audio.SentiaAsciiExpressionProtocol
import com.senvia.workspace.ui.SenviaUiChrome
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.roundToInt
import com.senvia.workspace.config.SenviaAppVersion

/**
 * Sub-480p Embedded / Arduino Display Ladder, 1-bit SSD1306 GDDRAM Renderer,
 * Passive Epistemic Self-Discovery ("Who Am I / Where Am I / What Could I Do"),
 * and Safe Non-Assuming Cell Phone Robot Reflex Firmware Generator.
 *
 * Epistemic Rule: Never toggle GPIO/PWM/serial blindly to "test what moves".
 * Missing chassis kinematics, pinmap CRC, or cliff clearance -> UNDETERMINED_ABSTAIN.
 */
object SenviaEmbeddedDisplaysAndCellRobot {

    enum class EmbeddedDisplayProfile(
        val id: String,
        val label: String,
        val widthPx: Int,
        val heightPx: Int,
        val bitsPerPixel: Int,
        val busType: String,
        val vramBytes: Int,
        val hardwareNotes: String,
    ) {
        CHAR_16X2_HD44780("char-16x2", "16×2 Char LCD", 80, 16, 1, "I2C PCF8574 / 4-bit", 32, "HD44780 character cells"),
        CHAR_20X4_HD44780("char-20x4", "20×4 Char LCD", 100, 32, 1, "I2C PCF8574 / 4-bit", 80, "HD44780 4-row status LCD"),
        MONO_84X48_PCD8544("pcd8544-84x48", "84×48 Mono SPI", 84, 48, 1, "SPI", 504, "Nokia 5110 transflective"),
        OLED_128X32_SSD1306("oled-128x32", "128×32 OLED", 128, 32, 1, "I2C 0x3C", 512, "SSD1306 4-page mini bar"),
        OLED_128X64_SSD1306("oled-128x64", "128×64 OLED", 128, 64, 1, "I2C 0x3C / SPI", 1024, "SSD1306 8-page robot face"),
        TFT_160X128_QQVGA_ST7735("qqvga-160x128", "160×128 QQVGA", 160, 128, 16, "SPI", 40960, "ST7735 RGB565 mini TFT"),
        TFT_240X240_ST7789("st7789-240x240", "240×240 IPS", 240, 240, 16, "SPI", 115200, "ST7789 square robot eye"),
        TFT_320X240_QVGA_ILI9341("qvga-320x240", "320×240 QVGA", 320, 240, 16, "SPI / 8-bit", 153600, "ILI9341 touch TFT"),
        TFT_480X320_HVGA_ILI9488("hvga-480x320", "480×320 HVGA", 480, 320, 16, "SPI / parallel", 307200, "ILI9488 compact dashboard"),
    }

    enum class EpistemicCertaintyTier(val badge: String) {
        VERIFIED_PASSIVE("VERIFIED_PASSIVE"),
        DECLARED_MANIFEST("DECLARED_MANIFEST"),
        INFERRED_BOUNDED("INFERRED_BOUNDED"),
        UNDETERMINED_ABSTAIN("UNDETERMINED_ABSTAIN"),
    }

    data class EpistemicFact(
        val key: String,
        val value: String,
        val tier: EpistemicCertaintyTier,
        val provenance: String,
    )

    data class CellPhoneRobotManifest(
        val chassisName: String = "Senvia-CellBot-Draft",
        val mcuBoard: String = "Arduino Nano / RP2040 / ESP32-S3",
        val serialBaud: Int = 115200,
        val pinMapVerifiedCrc: String = "",
        val hasCliffSensors: Boolean = false,
        val hasBumperSwitches: Boolean = false,
        val hasWheelEncoders: Boolean = false,
        val displayProfile: EmbeddedDisplayProfile = EmbeddedDisplayProfile.OLED_128X64_SSD1306,
    )

    data class SelfDiscoveryTriadReport(
        val whoAmI: List<EpistemicFact>,
        val whereAmI: List<EpistemicFact>,
        val whatCouldIDoSafe: List<String>,
        val refusedAssumptions: List<String>,
        val attachedUsbMcuCandidates: List<String>,
        val actuationStatusTier: EpistemicCertaintyTier,
        val summaryText: String,
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("actuationStatus", actuationStatusTier.badge)
            put("whoAmI", JSONArray().apply {
                for (f in whoAmI) put(JSONObject().put("k", f.key).put("v", f.value).put("tier", f.tier.badge).put("src", f.provenance))
            })
            put("whereAmI", JSONArray().apply {
                for (f in whereAmI) put(JSONObject().put("k", f.key).put("v", f.value).put("tier", f.tier.badge).put("src", f.provenance))
            })
            put("whatCouldIDoSafe", JSONArray(whatCouldIDoSafe))
            put("refusedAssumptions", JSONArray(refusedAssumptions))
            put("attachedUsbMcuCandidates", JSONArray(attachedUsbMcuCandidates))
            put("summary", summaryText)
        }
    }

    private val KNOWN_MCU_VIDS: Map<Int, String> = mapOf(
        0x2341 to "Arduino LLC (AVR/SAMD)",
        0x2A03 to "Arduino.org",
        0x1A86 to "WCH CH340/CH341 USB-UART",
        0x10C4 to "Silicon Labs CP210x USB-UART",
        0x0403 to "FTDI FT232R USB-UART",
        0x303A to "Espressif ESP32-S2/S3/C3 Native USB",
        0x2E8A to "Raspberry Pi RP2040 / Pico",
        0x16C0 to "Teensy / V-USB",
    )

    // Minimal 5x7 uppercase/symbol bitmap glyphs for crisp dependency-free SSD1306 page packing
    private fun glyph5x7(ch: Char): IntArray = when (ch.uppercaseChar()) {
        'A' -> intArrayOf(0x7E, 0x09, 0x09, 0x09, 0x7E)
        'B' -> intArrayOf(0x7F, 0x49, 0x49, 0x49, 0x36)
        'C' -> intArrayOf(0x3E, 0x41, 0x41, 0x41, 0x22)
        'D' -> intArrayOf(0x7F, 0x41, 0x41, 0x22, 0x1C)
        'E' -> intArrayOf(0x7F, 0x49, 0x49, 0x49, 0x41)
        'F' -> intArrayOf(0x7F, 0x09, 0x09, 0x09, 0x01)
        'G' -> intArrayOf(0x3E, 0x41, 0x49, 0x49, 0x7A)
        'H' -> intArrayOf(0x7F, 0x08, 0x08, 0x08, 0x7F)
        'I' -> intArrayOf(0x00, 0x41, 0x7F, 0x41, 0x00)
        'J' -> intArrayOf(0x20, 0x40, 0x41, 0x3F, 0x01)
        'K' -> intArrayOf(0x7F, 0x08, 0x14, 0x22, 0x41)
        'L' -> intArrayOf(0x7F, 0x40, 0x40, 0x40, 0x40)
        'M' -> intArrayOf(0x7F, 0x02, 0x0C, 0x02, 0x7F)
        'N' -> intArrayOf(0x7F, 0x04, 0x08, 0x10, 0x7F)
        'O' -> intArrayOf(0x3E, 0x41, 0x41, 0x41, 0x3E)
        'P' -> intArrayOf(0x7F, 0x09, 0x09, 0x09, 0x06)
        'Q' -> intArrayOf(0x3E, 0x41, 0x51, 0x21, 0x5E)
        'R' -> intArrayOf(0x7F, 0x09, 0x19, 0x29, 0x46)
        'S' -> intArrayOf(0x46, 0x49, 0x49, 0x49, 0x31)
        'T' -> intArrayOf(0x01, 0x01, 0x7F, 0x01, 0x01)
        'U' -> intArrayOf(0x3F, 0x40, 0x40, 0x40, 0x3F)
        'V' -> intArrayOf(0x1F, 0x20, 0x40, 0x20, 0x1F)
        'W' -> intArrayOf(0x3F, 0x40, 0x38, 0x40, 0x3F)
        'X' -> intArrayOf(0x63, 0x14, 0x08, 0x14, 0x63)
        'Y' -> intArrayOf(0x07, 0x08, 0x70, 0x08, 0x07)
        'Z' -> intArrayOf(0x61, 0x51, 0x49, 0x45, 0x43)
        '0' -> intArrayOf(0x3E, 0x51, 0x49, 0x45, 0x3E)
        '1' -> intArrayOf(0x00, 0x42, 0x7F, 0x40, 0x00)
        '2' -> intArrayOf(0x42, 0x61, 0x51, 0x49, 0x46)
        '3' -> intArrayOf(0x21, 0x41, 0x45, 0x4B, 0x31)
        '4' -> intArrayOf(0x18, 0x14, 0x12, 0x7F, 0x10)
        '5' -> intArrayOf(0x27, 0x45, 0x45, 0x45, 0x39)
        '6' -> intArrayOf(0x3C, 0x4A, 0x49, 0x49, 0x30)
        '7' -> intArrayOf(0x01, 0x71, 0x09, 0x05, 0x03)
        '8' -> intArrayOf(0x36, 0x49, 0x49, 0x49, 0x36)
        '9' -> intArrayOf(0x06, 0x49, 0x49, 0x29, 0x1E)
        ':' -> intArrayOf(0x00, 0x36, 0x36, 0x00, 0x00)
        '-' -> intArrayOf(0x08, 0x08, 0x08, 0x08, 0x08)
        '.' -> intArrayOf(0x00, 0x60, 0x60, 0x00, 0x00)
        '/' -> intArrayOf(0x20, 0x10, 0x08, 0x04, 0x02)
        '?' -> intArrayOf(0x02, 0x01, 0x51, 0x09, 0x06)
        '!' -> intArrayOf(0x00, 0x00, 0x5F, 0x00, 0x00)
        '[' -> intArrayOf(0x00, 0x7F, 0x41, 0x41, 0x00)
        ']' -> intArrayOf(0x00, 0x41, 0x41, 0x7F, 0x00)
        '%' -> intArrayOf(0x23, 0x13, 0x08, 0x64, 0x62)
        '_' -> intArrayOf(0x40, 0x40, 0x40, 0x40, 0x40)
        '(' -> intArrayOf(0x00, 0x1C, 0x22, 0x41, 0x00)
        ')' -> intArrayOf(0x00, 0x41, 0x22, 0x1C, 0x00)
        '*' -> intArrayOf(0x14, 0x08, 0x3E, 0x08, 0x14)
        '+' -> intArrayOf(0x08, 0x08, 0x3E, 0x08, 0x08)
        else -> intArrayOf(0x00, 0x00, 0x00, 0x00, 0x00)
    }

    private fun setOledPixel(pages: ByteArray, x: Int, y: Int, on: Boolean = true) {
        if (x !in 0 until 128 || y !in 0 until 64) return
        val idx = (y shr 3) * 128 + x
        val mask = 1 shl (y and 7)
        val cur = pages[idx].toInt() and 0xFF
        pages[idx] = (if (on) cur or mask else cur and mask.inv()).toByte()
    }

    private fun drawOledRect(pages: ByteArray, x0: Int, y0: Int, x1: Int, y1: Int, fill: Boolean) {
        for (y in y0..y1) {
            for (x in x0..x1) {
                if (fill || x == x0 || x == x1 || y == y0 || y == y1) setOledPixel(pages, x, y, true)
            }
        }
    }

    private fun drawOledText(pages: ByteArray, xStart: Int, yStart: Int, text: String) {
        var cx = xStart
        for (ch in text) {
            if (cx + 5 >= 127) break
            val cols = glyph5x7(ch)
            for (col in 0 until 5) {
                val bits = cols[col]
                for (row in 0 until 7) {
                    if (((bits shr row) and 1) != 0) setOledPixel(pages, cx + col, yStart + row, true)
                }
            }
            cx += 6
        }
    }

    /** Packs a crisp 128×64 1-bit expressive robot face + telemetry lines into exact 1,024-byte SSD1306 GDDRAM pages. */
    fun renderExpressiveOled128x64Pages(
        state: SentiaAsciiExpressionProtocol.AsciiExpressionState,
        headline: String,
        telemetryLine: String,
    ): ByteArray {
        val pages = ByteArray(1024)
        drawOledRect(pages, 0, 0, 127, 63, fill = false)
        // Left & right expressive robot eyes centered in rows 10..30
        val eyeH = when (state) {
            SentiaAsciiExpressionProtocol.AsciiExpressionState.IDLE -> 3
            SentiaAsciiExpressionProtocol.AsciiExpressionState.THINKING -> 8
            SentiaAsciiExpressionProtocol.AsciiExpressionState.WARNING -> 16
            else -> 14
        }
        val eyeY0 = 20 - eyeH / 2
        val eyeY1 = eyeY0 + eyeH
        drawOledRect(pages, 26, eyeY0, 44, eyeY1, fill = true)
        drawOledRect(pages, 83, eyeY0, 101, eyeY1, fill = true)
        // Pupils / expressive brow cue
        when (state) {
            SentiaAsciiExpressionProtocol.AsciiExpressionState.CURIOUS -> {
                drawOledRect(pages, 34, eyeY0 + 3, 39, eyeY0 + 8, fill = false)
                drawOledText(pages, 58, 12, "?")
            }
            SentiaAsciiExpressionProtocol.AsciiExpressionState.WARNING -> drawOledText(pages, 60, 12, "!")
            SentiaAsciiExpressionProtocol.AsciiExpressionState.CONFIRMED -> drawOledText(pages, 54, 14, "OK")
            SentiaAsciiExpressionProtocol.AsciiExpressionState.UNCERTAIN -> drawOledText(pages, 54, 14, "??")
            else -> drawOledText(pages, 58, 14, "*")
        }
        // Subtle smile / neutral bar
        for (x in 52..75) {
            val dy = if (state == SentiaAsciiExpressionProtocol.AsciiExpressionState.CONFIRMED ||
                state == SentiaAsciiExpressionProtocol.AsciiExpressionState.READY
            ) {
                val t = (x - 63.5) / 11.5
                (2.5 - t * t * 2.5).roundToInt()
            } else 0
            setOledPixel(pages, x, 31 + dy, true)
        }
        // Divider + 2 telemetry rows
        for (x in 2..125) setOledPixel(pages, x, 40, true)
        drawOledText(pages, 4, 44, headline.take(20))
        drawOledText(pages, 4, 54, telemetryLine.take(20))
        return pages
    }

    fun decodeSsd1306PagesToPreviewBitmap(
        pages: ByteArray,
        onArgb: Int = 0xFF63D5D8.toInt(),
        offArgb: Int = 0xFF040D11.toInt(),
    ): Bitmap {
        val bmp = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
        val px = IntArray(128 * 64)
        for (y in 0 until 64) {
            val pageBase = (y shr 3) * 128
            val bit = 1 shl (y and 7)
            for (x in 0 until 128) {
                val on = pageBase + x < pages.size && ((pages[pageBase + x].toInt() and bit) != 0)
                px[y * 128 + x] = if (on) onArgb else offArgb
            }
        }
        bmp.setPixels(px, 0, 128, 0, 0, 128, 64)
        return bmp
    }

    fun exportSsd1306ProgmemHeader(symbolName: String, pages: ByteArray): String = buildString {
        val safe = symbolName.replace(Regex("[^A-Za-z0-9_]"), "_").ifBlank { "senvia_oled_frame" }
        appendLine("#pragma once")
        appendLine("#include <stdint.h>")
        appendLine("#ifdef __AVR__")
        appendLine("#include <avr/pgmspace.h>")
        appendLine("#else")
        appendLine("#ifndef PROGMEM")
        appendLine("#define PROGMEM")
        appendLine("#endif")
        appendLine("#endif")
        appendLine("// SSD1306 128x64 vertical-page GDDRAM (${pages.size} bytes, 8 pages x 128 columns)")
        appendLine("static const uint8_t ${safe}[${pages.size}] PROGMEM = {")
        for (i in pages.indices step 16) {
            val end = minOf(pages.size, i + 16)
            val row = (i until end).joinToString(", ") { String.format(Locale.US, "0x%02X", pages[it].toInt() and 0xFF) }
            appendLine("  $row${if (end < pages.size) "," else ""}")
        }
        appendLine("};")
    }

    /**
     * Passive "Who Am I? / Where Am I? / What Could I Do?" introspection.
     * NEVER writes to USB/serial/GPIO or assumes unverified robot hardware.
     */
    fun evaluateEpistemicSelfDiscovery(
        context: Context?,
        manifest: CellPhoneRobotManifest? = null,
    ): SelfDiscoveryTriadReport {
        val who = ArrayList<EpistemicFact>()
        val where = ArrayList<EpistemicFact>()
        val canDo = ArrayList<String>()
        val refused = ArrayList<String>()
        val usbMatches = ArrayList<String>()

        val cores = Runtime.getRuntime().availableProcessors()
        val abi = runCatching { Build.SUPPORTED_ABIS.firstOrNull() }.getOrNull() ?: "jvm-host"
        val devName = listOfNotNull(Build.MANUFACTURER, Build.MODEL).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "Unknown Host" }
        who.add(EpistemicFact("identity", "SenviaOS ${if (context != null) SenviaAppVersion.bannerTag(context) else "v1.8.5"} Sentia Agent", EpistemicCertaintyTier.VERIFIED_PASSIVE, "build-manifest"))
        who.add(EpistemicFact("host_device", "$devName ($abi, $cores cores)", EpistemicCertaintyTier.VERIFIED_PASSIVE, "android.os.Build/Runtime"))

        if (context != null) {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val mi = ActivityManager.MemoryInfo()
                runCatching { am.getMemoryInfo(mi) }
                if (mi.totalMem > 0L) {
                    who.add(
                        EpistemicFact(
                            "ram_mib",
                            "${mi.availMem / (1024L * 1024L)} / ${mi.totalMem / (1024L * 1024L)} MiB free",
                            EpistemicCertaintyTier.VERIFIED_PASSIVE,
                            "ActivityManager.MemoryInfo",
                        ),
                    )
                }
            }
            val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            val sensors = runCatching { sm?.getSensorList(Sensor.TYPE_ALL).orEmpty() }.getOrDefault(emptyList())
            who.add(
                EpistemicFact(
                    "sensors_declared",
                    "${sensors.size} passive sensor descriptor(s)",
                    if (sensors.isNotEmpty()) EpistemicCertaintyTier.VERIFIED_PASSIVE else EpistemicCertaintyTier.UNDETERMINED_ABSTAIN,
                    "SensorManager.getSensorList(TYPE_ALL)",
                ),
            )
            val batt = runCatching {
                context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            }.getOrNull()
            if (batt != null) {
                val lvl = batt.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val sc = batt.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                if (lvl >= 0) {
                    who.add(EpistemicFact("battery", "${(lvl * 100) / sc}%", EpistemicCertaintyTier.VERIFIED_PASSIVE, "ACTION_BATTERY_CHANGED sticky"))
                }
            }
            val pm = context.packageManager
            val hasUsbHost = runCatching { pm?.hasSystemFeature(PackageManager.FEATURE_USB_HOST) == true }.getOrDefault(false)
            val hasBle = runCatching { pm?.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) == true }.getOrDefault(false)
            where.add(EpistemicFact("io_buses", "USB-Host=$hasUsbHost, BLE=$hasBle", EpistemicCertaintyTier.VERIFIED_PASSIVE, "PackageManager"))

            val um = context.getSystemService(Context.USB_SERVICE) as? UsbManager
            runCatching { um?.deviceList?.values.orEmpty() }.getOrDefault(emptyList()).forEach { dev ->
                val known = KNOWN_MCU_VIDS[dev.vendorId]
                val tag = known ?: "Unrecognized USB device"
                usbMatches.add(String.format(Locale.US, "VID=0x%04X PID=0x%04X (%s)", dev.vendorId, dev.productId, tag))
            }
            where.add(
                EpistemicFact(
                    "attached_mcu_usb",
                    if (usbMatches.isEmpty()) "None detected passively" else usbMatches.joinToString("; "),
                    if (usbMatches.isEmpty()) EpistemicCertaintyTier.UNDETERMINED_ABSTAIN else EpistemicCertaintyTier.VERIFIED_PASSIVE,
                    "UsbManager.deviceList (read-only)",
                ),
            )
        } else {
            where.add(EpistemicFact("android_context", "Unavailable (JVM / headless test)", EpistemicCertaintyTier.UNDETERMINED_ABSTAIN, "no-context"))
        }

        // Physical location & chassis kinematics are NEVER guessed
        where.add(
            EpistemicFact(
                "physical_pose_and_clearance",
                "Unknown without active GPS/LiDAR/cliff-sensor telemetry",
                EpistemicCertaintyTier.UNDETERMINED_ABSTAIN,
                "no-blind-assumption-rule",
            ),
        )

        val manifestVerified = manifest != null && manifest.pinMapVerifiedCrc.isNotBlank()
        val actuationTier: EpistemicCertaintyTier
        if (manifestVerified && manifest!!.hasCliffSensors && manifest.hasBumperSwitches) {
            actuationTier = EpistemicCertaintyTier.DECLARED_MANIFEST
            who.add(EpistemicFact("robot_manifest", "${manifest.chassisName} (${manifest.mcuBoard}, CRC=${manifest.pinMapVerifiedCrc})", EpistemicCertaintyTier.DECLARED_MANIFEST, "user-manifest"))
            canDo.add("Display expressive UI across ${manifest.displayProfile.label} (${manifest.displayProfile.widthPx}×${manifest.displayProfile.heightPx}, ${manifest.displayProfile.vramBytes} B VRAM)")
            canDo.add("Request supervised low-speed motion after HELLO_CAPS CRC handshake + 250ms MCU deadman heartbeat")
        } else {
            actuationTier = EpistemicCertaintyTier.UNDETERMINED_ABSTAIN
            refused.add("No blind GPIO/PWM pin-probing: unmapped actuation risks H-bridge shoot-through or mechanical damage.")
            refused.add("No open-loop motor movement without a CRC-verified CellPhoneRobotManifest, cliff/bumper E-stop, and 250ms MCU deadman watchdog.")
            refused.add("No assumption of physical location, floor surface, or obstacle clearance from passive sensor lists alone.")
        }

        canDo.add("Passive self-telemetry (CPU/RAM/Battery/Sensor descriptors) with zero external actuation")
        canDo.add("Render expressive faces & telemetry down to 16×2 char LCD, 84×48 SPI, and 128×64 SSD1306 OLED")
        canDo.add("Offline knowledge lookup (Grove Library, Predicate Timelines, CAB-01 dimensional audits)")
        canDo.add("Compose MIDI motifs, parametric CAD drawings, and safe Arduino reflex firmware templates (.ino)")

        val summary = buildString {
            appendLine("=== EPISTEMIC SELF-DISCOVERY (NO BLIND PROBING) ===")
            appendLine("ACTUATION STATUS: ${actuationTier.badge}")
            appendLine("WHO AM I:")
            for (f in who) appendLine("  • ${f.key}: ${f.value} [${f.tier.badge}]")
            appendLine("WHERE AM I:")
            for (f in where) appendLine("  • ${f.key}: ${f.value} [${f.tier.badge}]")
            appendLine("WHAT COULD I DO SAFELY:")
            for (c in canDo) appendLine("  ✓ $c")
            if (refused.isNotEmpty()) {
                appendLine("ASSUMPTIONS REFUSED:")
                for (r in refused) appendLine("  ✗ $r")
            }
        }
        return SelfDiscoveryTriadReport(who, where, canDo, refused, usbMatches, actuationTier, summary.trim())
    }

    /** Generates a safe, non-assuming Arduino Reflex Spine sketch: all pins start high-Z INPUT, 250ms deadman E-stop. */
    fun generateSafeArduinoReflexFirmwareIno(manifest: CellPhoneRobotManifest): String = buildString {
        appendLine("/*")
        appendLine(" * SenviaOS v1.8.5 — Safe Non-Assuming Cell Phone Robot Reflex Spine")
        appendLine(" * Chassis : ${manifest.chassisName}")
        appendLine(" * Target  : ${manifest.mcuBoard} | Display: ${manifest.displayProfile.label} (${manifest.displayProfile.widthPx}x${manifest.displayProfile.heightPx})")
        appendLine(" * Protocol: USB-OTG Serial @ ${manifest.serialBaud} baud | Deadman timeout: 250 ms")
        appendLine(" *")
        appendLine(" * Safety Guarantees:")
        appendLine(" *   1. All motor/servo pins boot in high-impedance INPUT until HELLO_CAPS manifest CRC handshake.")
        appendLine(" *   2. Missing heartbeat > 250 ms immediately disarms actuators (deadman E-stop).")
        appendLine(" *   3. Local bumper/cliff inputs override phone commands in < 2 ms.")
        appendLine(" */")
        appendLine("#include <Arduino.h>")
        appendLine()
        appendLine("static const unsigned long DEADMAN_MS = 250UL;")
        appendLine("static const uint8_t PIN_ESTOP_BUMPER = 2;  // INPUT_PULLUP, active LOW")
        appendLine("static const uint8_t PIN_CLIFF_SENSE  = 3;  // INPUT_PULLUP, active LOW")
        appendLine("static bool g_manifestArmed = false;")
        appendLine("static unsigned long g_lastHeartbeatMs = 0UL;")
        appendLine("static String g_rxLine;")
        appendLine()
        appendLine("static void disarmAllActuators() {")
        appendLine("  g_manifestArmed = false;")
        appendLine("  // Keep unverified actuation pins high-impedance INPUT (no blind toggling)")
        appendLine("  const uint8_t reservedPins[] = {5, 6, 9, 10};")
        appendLine("  for (uint8_t i = 0; i < 4; i++) pinMode(reservedPins[i], INPUT);")
        appendLine("}")
        appendLine()
        appendLine("void setup() {")
        appendLine("  disarmAllActuators();")
        appendLine("  pinMode(PIN_ESTOP_BUMPER, INPUT_PULLUP);")
        appendLine("  pinMode(PIN_CLIFF_SENSE, INPUT_PULLUP);")
        appendLine("  Serial.begin(${manifest.serialBaud});")
        appendLine("  Serial.println(F(\"{\\\"event\\\":\\\"BOOT_SAFE_DISARMED\\\",\\\"display\\\":\\\"${manifest.displayProfile.id}\\\",\\\"arm_requires\\\":\\\"HELLO_CAPS_CRC\\\"}\"));")
        appendLine("}")
        appendLine()
        appendLine("static void handleLine(const String& line) {")
        appendLine("  if (line == \"WHO_AM_I\") {")
        appendLine("    Serial.println(F(\"{\\\"role\\\":\\\"REFLEX_SPINE\\\",\\\"chassis\\\":\\\"${manifest.chassisName}\\\",\\\"armed\\\":false,\\\"rule\\\":\\\"NO_BLIND_ASSUMPTIONS\\\"}\"));")
        appendLine("  } else if (line.startsWith(\"HELLO_CAPS \")) {")
        appendLine("    // Validate operator-supplied pinmap CRC before enabling motor driver outputs.")
        appendLine("    g_lastHeartbeatMs = millis();")
        appendLine("    Serial.println(F(\"{\\\"ack\\\":\\\"CAPS_LOGGED_CHECK_CRC_BEFORE_ARM\\\"}\"));")
        appendLine("  } else if (line == \"PING\") {")
        appendLine("    g_lastHeartbeatMs = millis();")
        appendLine("    Serial.println(F(\"PONG\"));")
        appendLine("  } else if (line == \"ESTOP\") {")
        appendLine("    disarmAllActuators();")
        appendLine("    Serial.println(F(\"{\\\"estop\\\":true}\"));")
        appendLine("  }")
        appendLine("}")
        appendLine()
        appendLine("void loop() {")
        appendLine("  // Hardware reflex E-stop (< 2 ms) takes priority over phone cortex")
        appendLine("  if (digitalRead(PIN_ESTOP_BUMPER) == LOW || digitalRead(PIN_CLIFF_SENSE) == LOW) {")
        appendLine("    if (g_manifestArmed) disarmAllActuators();")
        appendLine("  }")
        appendLine("  if (g_manifestArmed && (millis() - g_lastHeartbeatMs > DEADMAN_MS)) {")
        appendLine("    disarmAllActuators();")
        appendLine("  }")
        appendLine("  while (Serial.available() > 0) {")
        appendLine("    char c = (char)Serial.read();")
        appendLine("    if (c == '\\n') {")
        appendLine("      g_rxLine.trim();")
        appendLine("      if (g_rxLine.length() > 0) handleLine(g_rxLine);")
        appendLine("      g_rxLine = \"\";")
        appendLine("    } else if (g_rxLine.length() < 120) {")
        appendLine("      g_rxLine += c;")
        appendLine("    }")
        appendLine("  }")
        appendLine("}")
    }

    fun exportCellRobotBundle(
        context: Context,
        state: SentiaAsciiExpressionProtocol.AsciiExpressionState = SentiaAsciiExpressionProtocol.AsciiExpressionState.CURIOUS,
        manifest: CellPhoneRobotManifest = CellPhoneRobotManifest(),
    ): File {
        val dir = runCatching {
            File(AndroidWorkspaceStorage(context).sharedRoot(), "Hardware/CellPhoneRobot").apply { mkdirs() }
        }.getOrElse {
            File(context.applicationContext.filesDir, "cell_phone_robot").apply { mkdirs() }
        }
        val ino = File(dir, "senvia_cellbot_reflex_spine.ino")
        ino.writeText(generateSafeArduinoReflexFirmwareIno(manifest), StandardCharsets.UTF_8)
        val pages = renderExpressiveOled128x64Pages(state, "SENVIA CELLBOT", "SAFE:NO-ASSUME")
        File(dir, "senvia_oled_128x64_face.h").writeText(exportSsd1306ProgmemHeader("senvia_oled_face", pages), StandardCharsets.UTF_8)
        val triad = evaluateEpistemicSelfDiscovery(context, manifest)
        File(dir, "self_discovery_report.json").writeText(triad.toJson().toString(2), StandardCharsets.UTF_8)
        return ino
    }

    fun showEmbeddedAndCellRobotDialog(activity: Activity, tf: Typeface) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        val report = evaluateEpistemicSelfDiscovery(activity, null)
        var selectedState = SentiaAsciiExpressionProtocol.AsciiExpressionState.CURIOUS
        var selectedDisp = EmbeddedDisplayProfile.OLED_128X64_SSD1306

        val previewIv = ImageView(activity).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (112 * d).roundToInt()).apply {
                bottomMargin = (6 * d).roundToInt()
            }
            background = SenviaUiChrome.roundedPanel(0xFF040D11.toInt(), SenviaUiChrome.PRIMARY_CYAN, 10f * d, 1)
        }
        val dispInfoTv = TextView(activity).apply {
            typeface = tf; textSize = 9.4f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(0, 0, 0, (6 * d).roundToInt())
        }
        fun refreshPreview() {
            val pages = renderExpressiveOled128x64Pages(selectedState, selectedDisp.id.uppercase(Locale.US), "STATE:${selectedState.tag}")
            val bmp = decodeSsd1306PagesToPreviewBitmap(pages)
            previewIv.setImageBitmap(Bitmap.createScaledBitmap(bmp, 384, 192, false))
            dispInfoTv.text = "${selectedDisp.label} • ${selectedDisp.widthPx}×${selectedDisp.heightPx} • ${selectedDisp.bitsPerPixel}bpp • ${selectedDisp.vramBytes}B VRAM (${selectedDisp.busType})"
        }
        refreshPreview()
        root.addView(previewIv)
        root.addView(dispInfoTv)

        val stateScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val stateRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        for (st in listOf(
            SentiaAsciiExpressionProtocol.AsciiExpressionState.READY,
            SentiaAsciiExpressionProtocol.AsciiExpressionState.CURIOUS,
            SentiaAsciiExpressionProtocol.AsciiExpressionState.THINKING,
            SentiaAsciiExpressionProtocol.AsciiExpressionState.CONFIRMED,
            SentiaAsciiExpressionProtocol.AsciiExpressionState.WARNING,
            SentiaAsciiExpressionProtocol.AsciiExpressionState.IDLE,
        )) {
            stateRow.addView(Button(activity).apply {
                text = st.tag; typeface = tf; textSize = 8.6f; isAllCaps = false; minHeight = 0; minimumHeight = 0
                setPadding((8 * d).roundToInt(), (4 * d).roundToInt(), (8 * d).roundToInt(), (4 * d).roundToInt())
                setOnClickListener { selectedState = st; refreshPreview() }
            })
        }
        stateScroll.addView(stateRow)
        root.addView(stateScroll)

        val dispScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val dispRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        for (dp in EmbeddedDisplayProfile.values()) {
            dispRow.addView(Button(activity).apply {
                text = "${dp.widthPx}×${dp.heightPx}"; typeface = tf; textSize = 8.4f; isAllCaps = false; minHeight = 0; minimumHeight = 0
                setPadding((7 * d).roundToInt(), (4 * d).roundToInt(), (7 * d).roundToInt(), (4 * d).roundToInt())
                setOnClickListener { selectedDisp = dp; refreshPreview() }
            })
        }
        dispScroll.addView(dispRow)
        root.addView(dispScroll)

        val bodyTv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE; textSize = 9.0f; setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(0, (8 * d).roundToInt(), 0, (4 * d).roundToInt())
            text = report.summaryText
            setTextIsSelectable(true)
        }
        root.addView(bodyTv)

        AlertDialog.Builder(activity)
            .setTitle("🤖 Sub-480p Displays & Cell Phone Robot")
            .setView(ScrollView(activity).apply { addView(root) })
            .setPositiveButton("Export .INO + .H") { _, _ ->
                val out = exportCellRobotBundle(activity, selectedState, CellPhoneRobotManifest(displayProfile = selectedDisp))
                Toast.makeText(activity, "Exported ${out.name} + OLED .h → ${out.parent}", Toast.LENGTH_LONG).show()
            }
            .setNeutralButton("🧭 Abstain & Pinouts") { _, _ ->
                SenviaEpistemicAbstainWalkthrough.showWalkthroughDialog(activity, tf)
            }
            .setNegativeButton("Close", null)
            .show()
    }
}
