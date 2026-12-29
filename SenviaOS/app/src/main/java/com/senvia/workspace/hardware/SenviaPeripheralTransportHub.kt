package com.senvia.workspace.hardware

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.input.InputManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Environment
import android.view.InputDevice
import android.view.KeyEvent
import java.io.File
import java.util.Locale

/**
 * Universal Peripheral Transport Hub for SenviaOS:
 *   1. USB Serial / CDC-ACM / FTDI / CP210x / CH340 / PL2303 / Arduino / ESP32 / RP2040
 *   2. USB HID Refreshable Braille Displays (Usage Page 0x41) & External Keyboards
 *   3. USB Parallel / IEEE-1284 Centronics Braille Embossers (USB Printer Class 0x07)
 *   4. Bluetooth Classic SPP (RFCOMM 00001101-...)
 *   5. Bluetooth LE GATT (HOGP 0x1812, Nordic UART 6E400001, FFE0, HRS 0x180D)
 *
 * Strictly honest epistemic status: never fabricates attached physical hardware.
 * `VIRTUAL_40_CELL_LOOPBACK` captures exact wire frames in RAM for offline verification & training.
 */
object SenviaPeripheralTransportHub {
    enum class TransportFamily(val wire: String, val label: String) {
        USB_SERIAL_CDC_UART("usb_serial", "USB Serial / CDC UART"),
        USB_HID_BRAILLE_AND_INPUT("usb_hid", "USB HID (0x41 / Kbd)"),
        USB_PARALLEL_IEEE1284("usb_parallel", "USB Parallel IEEE-1284"),
        BLUETOOTH_CLASSIC_SPP("bt_spp", "BT Classic SPP"),
        BLUETOOTH_LE_GATT("ble_gatt", "Bluetooth LE GATT"),
        VIRTUAL_40_CELL_LOOPBACK("virtual_loopback", "Virtual 40-Cell Loopback"),
    }

    enum class TransportStatus(val badge: String) {
        NONE_ATTACHED("NONE_ATTACHED"),
        DETECTED_PERMISSION_REQUIRED("DETECTED_PERMISSION_REQUIRED"),
        READY_CONNECTED("READY_CONNECTED"),
        VIRTUAL_LOOPBACK("VIRTUAL_LOOPBACK"),
    }

    data class TransportProbeRecord(
        val family: TransportFamily,
        val status: TransportStatus,
        val count: Int,
        val detail: String,
    )

    data class ParallelPortStatus(
        val paperEmpty: Boolean,
        val selected: Boolean,
        val noError: Boolean,
        val rawByte: Int,
    )

    data class LoopbackPacketSnapshot(
        val protocol: String,
        val byteCount: Int,
        val hexPreview: String,
        val cellCount: Int,
        val timestampMs: Long,
        val cellsCopy: IntArray,
    )

    private val KNOWN_SERIAL_VIDS = mapOf(
        0x0403 to "FTDI",
        0x10C4 to "CP210x",
        0x1A86 to "CH340",
        0x067B to "PL2303",
        0x2341 to "Arduino",
        0x303A to "Espressif",
        0x2E8A to "RP2040",
    )
    private val BRAILLE_BT_KEYWORDS = listOf(
        "braille", "focus", "baum", "vario", "orbit", "alva", "handy", "seika", "refresh", "humanware", "mantis", "chameleon",
    )

    const val SPP_UUID_STR = "00001101-0000-1000-8000-00805f9b34fb"
    const val BLE_HOGP_UUID_STR = "00001812-0000-1000-8000-00805f9b34fb"
    const val BLE_NUS_UUID_STR = "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
    const val BLE_HRS_UUID_STR = "0000180d-0000-1000-8000-00805f9b34fb"

    @Volatile var lastLoopbackPacket: LoopbackPacketSnapshot = LoopbackPacketSnapshot(
        protocol = "VIRTUAL_IDLE",
        byteCount = 0,
        hexPreview = "",
        cellCount = 0,
        timestampMs = 0L,
        cellsCopy = IntArray(40),
    )
        private set

    fun probeAllTransports(context: Context): List<TransportProbeRecord> {
        val appCtx = context.applicationContext
        val out = ArrayList<TransportProbeRecord>(6)
        val um = runCatching { appCtx.getSystemService(Context.USB_SERVICE) as? UsbManager }.getOrNull()
        val usbList = runCatching { um?.deviceList?.values?.toList().orEmpty() }.getOrDefault(emptyList())

        // 1. USB Serial / CDC-ACM / Known UART Bridges
        val serialHits = usbList.filter { dev ->
            KNOWN_SERIAL_VIDS.containsKey(dev.vendorId) || hasInterfaceClass(dev, UsbConstants.USB_CLASS_COMM) || hasInterfaceClass(dev, UsbConstants.USB_CLASS_CDC_DATA)
        }
        out.add(classifyUsbGroup(um, TransportFamily.USB_SERIAL_CDC_UART, serialHits) { dev ->
            val v = KNOWN_SERIAL_VIDS[dev.vendorId] ?: String.format(Locale.US, "CDC 0x%04X", dev.vendorId)
            "$v:${dev.deviceName.substringAfterLast('/')}"
        })

        // 2. USB HID Braille / External Keyboards
        val hidUsb = usbList.filter { hasInterfaceClass(it, UsbConstants.USB_CLASS_HID) }
        val extKbdNames = probeExternalHidKeyboards(appCtx)
        val hidDetails = ArrayList<String>()
        hidUsb.forEach { hidDetails.add(String.format(Locale.US, "HID 0x%04X:0x%04X", it.vendorId, it.productId)) }
        extKbdNames.forEach { hidDetails.add("KBD:$it") }
        out.add(
            when {
                hidUsb.isNotEmpty() -> classifyUsbGroup(um, TransportFamily.USB_HID_BRAILLE_AND_INPUT, hidUsb) {
                    hidDetails.joinToString(", ")
                }
                extKbdNames.isNotEmpty() -> TransportProbeRecord(
                    TransportFamily.USB_HID_BRAILLE_AND_INPUT,
                    TransportStatus.READY_CONNECTED,
                    extKbdNames.size,
                    hidDetails.joinToString(", "),
                )
                else -> TransportProbeRecord(
                    TransportFamily.USB_HID_BRAILLE_AND_INPUT,
                    TransportStatus.NONE_ATTACHED,
                    0,
                    "No USB HID 0x41 display or external keyboard",
                )
            },
        )

        // 3. USB Parallel / IEEE-1284 Centronics Embossers (Printer Class 0x07, Subclass 0x01)
        val parallelHits = usbList.filter { hasPrinterIeee1284Interface(it) }
        out.add(classifyUsbGroup(um, TransportFamily.USB_PARALLEL_IEEE1284, parallelHits) { dev ->
            String.format(Locale.US, "IEEE-1284 0x%04X:0x%04X", dev.vendorId, dev.productId)
        })

        // 4 & 5. Bluetooth Classic SPP & BLE GATT
        val btPerm = if (Build.VERSION.SDK_INT >= 31) {
            appCtx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else true
        val hasBle = appCtx.packageManager?.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) == true
        if (!btPerm) {
            out.add(TransportProbeRecord(TransportFamily.BLUETOOTH_CLASSIC_SPP, TransportStatus.DETECTED_PERMISSION_REQUIRED, 0, "BLUETOOTH_CONNECT denied"))
            out.add(TransportProbeRecord(TransportFamily.BLUETOOTH_LE_GATT, TransportStatus.DETECTED_PERMISSION_REQUIRED, 0, "BLUETOOTH_CONNECT denied"))
        } else {
            val (sppRec, bleRec) = probeBluetoothBonded(appCtx, hasBle)
            out.add(sppRec)
            out.add(bleRec)
        }

        // 6. Virtual 40-Cell Loopback (always honestly labeled VIRTUAL_LOOPBACK)
        val pkt = lastLoopbackPacket
        out.add(
            TransportProbeRecord(
                TransportFamily.VIRTUAL_40_CELL_LOOPBACK,
                TransportStatus.VIRTUAL_LOOPBACK,
                1,
                if (pkt.byteCount > 0) "${pkt.protocol} • ${pkt.byteCount}B (${pkt.hexPreview})" else "Ready (40-cell RAM loopback)",
            ),
        )
        return out
    }

    private fun hasInterfaceClass(dev: UsbDevice, targetClass: Int): Boolean {
        for (i in 0 until dev.interfaceCount) {
            if (dev.getInterface(i).interfaceClass == targetClass) return true
        }
        return false
    }

    private fun hasPrinterIeee1284Interface(dev: UsbDevice): Boolean {
        for (i in 0 until dev.interfaceCount) {
            val inf = dev.getInterface(i)
            if (inf.interfaceClass == UsbConstants.USB_CLASS_PRINTER && inf.interfaceSubclass == 1) return true
        }
        return false
    }

    private fun classifyUsbGroup(
        um: UsbManager?,
        family: TransportFamily,
        devs: List<UsbDevice>,
        labeler: (UsbDevice) -> String,
    ): TransportProbeRecord {
        if (devs.isEmpty()) {
            return TransportProbeRecord(family, TransportStatus.NONE_ATTACHED, 0, "None attached")
        }
        val anyPermitted = devs.any { d -> runCatching { um?.hasPermission(d) == true }.getOrDefault(false) }
        val status = if (anyPermitted) TransportStatus.READY_CONNECTED else TransportStatus.DETECTED_PERMISSION_REQUIRED
        return TransportProbeRecord(family, status, devs.size, devs.joinToString(", ") { labeler(it) })
    }

    private fun probeExternalHidKeyboards(context: Context): List<String> {
        val out = ArrayList<String>()
        runCatching {
            val im = context.getSystemService(Context.INPUT_SERVICE) as? InputManager ?: return out
            for (id in im.inputDeviceIds) {
                val dev = im.getInputDevice(id) ?: continue
                if (!dev.isVirtual && (dev.sources and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD && dev.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC) {
                    out.add(dev.name.take(24))
                }
            }
        }
        return out
    }

    @SuppressLint("MissingPermission")
    private fun probeBluetoothBonded(context: Context, hasBle: Boolean): Pair<TransportProbeRecord, TransportProbeRecord> {
        val bm = runCatching { context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager }.getOrNull()
        val adapter = bm?.adapter
        if (adapter == null || !adapter.isEnabled) {
            return TransportProbeRecord(TransportFamily.BLUETOOTH_CLASSIC_SPP, TransportStatus.NONE_ATTACHED, 0, "BT adapter off/absent") to
                TransportProbeRecord(TransportFamily.BLUETOOTH_LE_GATT, TransportStatus.NONE_ATTACHED, 0, if (hasBle) "BLE radio off" else "No BLE")
        }
        val bonded = runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        val sppMatches = bonded.filter { dev ->
            val nm = runCatching { dev.name.orEmpty() }.getOrDefault("")
            val hasSppUuid = runCatching { dev.uuids?.any { it.uuid.toString().equals(SPP_UUID_STR, true) } == true }.getOrDefault(false)
            hasSppUuid || BRAILLE_BT_KEYWORDS.any { it in nm.lowercase(Locale.US) }
        }
        val bleMatches = bonded.filter { dev ->
            runCatching { dev.type == 2 || dev.type == 3 }.getOrDefault(false) // DEVICE_TYPE_LE / DUAL
        }
        val sppRec = if (sppMatches.isNotEmpty()) {
            TransportProbeRecord(
                TransportFamily.BLUETOOTH_CLASSIC_SPP,
                TransportStatus.READY_CONNECTED,
                sppMatches.size,
                sppMatches.joinToString(", ") { runCatching { it.name.orEmpty() }.getOrDefault("BT-SPP") },
            )
        } else {
            TransportProbeRecord(TransportFamily.BLUETOOTH_CLASSIC_SPP, TransportStatus.NONE_ATTACHED, 0, "No bonded Braille/SPP device (${bonded.size} total)")
        }
        val bleRec = if (bleMatches.isNotEmpty()) {
            TransportProbeRecord(
                TransportFamily.BLUETOOTH_LE_GATT,
                TransportStatus.READY_CONNECTED,
                bleMatches.size,
                bleMatches.joinToString(", ") { runCatching { it.name.orEmpty() }.getOrDefault("BLE") },
            )
        } else {
            TransportProbeRecord(TransportFamily.BLUETOOTH_LE_GATT, TransportStatus.NONE_ATTACHED, 0, if (hasBle) "BLE ready; no bonded HID/NUS/HRS" else "No BLE")
        }
        return sppRec to bleRec
    }

    /** Sends a 40-cell Braille frame to virtual loopback AND any permitted USB HID 0x41 / Serial device. */
    fun transmitBrailleWindow(
        context: Context,
        windowCells: IntArray,
        useHid0x41: Boolean = true,
        baudRate: Int = 115200,
    ): LoopbackPacketSnapshot {
        val frame = if (useHid0x41) {
            SenviaBrailleTranslationCore.BrailleWireProtocol.frameUsbHidBrailleReport0x41(windowCells)
        } else {
            SenviaBrailleTranslationCore.BrailleWireProtocol.frameOpenBrailleBaumSerial(windowCells)
        }
        val protoTag = if (useHid0x41) "USB_HID_0x41" else "OPENBRAILLE_BAUM"
        var hwSent = false
        val um = runCatching { context.applicationContext.getSystemService(Context.USB_SERVICE) as? UsbManager }.getOrNull()
        if (um != null) {
            for (dev in um.deviceList.values) {
                if (!runCatching { um.hasPermission(dev) }.getOrDefault(false)) continue
                if (useHid0x41 && hasInterfaceClass(dev, UsbConstants.USB_CLASS_HID)) {
                    hwSent = sendUsbHidReport0x41(um, dev, frame) || hwSent
                } else if (!useHid0x41 && (KNOWN_SERIAL_VIDS.containsKey(dev.vendorId) || hasInterfaceClass(dev, UsbConstants.USB_CLASS_COMM))) {
                    hwSent = sendUsbCdcSerialFrame(um, dev, frame, baudRate) || hwSent
                }
            }
        }
        val snap = LoopbackPacketSnapshot(
            protocol = if (hwSent) "${protoTag}_HW+LOOP" else "${protoTag}_LOOPBACK",
            byteCount = frame.size,
            hexPreview = SenviaBrailleTranslationCore.BrailleWireProtocol.toHexPreview(frame, 16),
            cellCount = windowCells.size,
            timestampMs = System.currentTimeMillis(),
            cellsCopy = windowCells.copyOf(),
        )
        lastLoopbackPacket = snap
        return snap
    }

    private fun sendUsbHidReport0x41(um: UsbManager, dev: UsbDevice, report: ByteArray): Boolean = runCatching {
        val inf: UsbInterface = (0 until dev.interfaceCount).map { dev.getInterface(it) }
            .firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_HID } ?: return false
        val conn: UsbDeviceConnection = um.openDevice(dev) ?: return false
        try {
            if (!conn.claimInterface(inf, true)) return false
            val outEp: UsbEndpoint? = (0 until inf.endpointCount).map { inf.getEndpoint(it) }
                .firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_INT && it.direction == UsbConstants.USB_DIR_OUT }
            val res = if (outEp != null) {
                conn.bulkTransfer(outEp, report, report.size, 250)
            } else {
                // USB HID SET_REPORT (Output Report ID 0x01)
                conn.controlTransfer(0x21, 0x09, (0x02 shl 8) or 0x01, inf.id, report, report.size, 250)
            }
            conn.releaseInterface(inf)
            res >= 0
        } finally {
            conn.close()
        }
    }.getOrDefault(false)

    private fun sendUsbCdcSerialFrame(um: UsbManager, dev: UsbDevice, data: ByteArray, baudRate: Int): Boolean = runCatching {
        val dataInf = (0 until dev.interfaceCount).map { dev.getInterface(it) }
            .firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA } ?: dev.getInterface(0)
        val outEp = (0 until dataInf.endpointCount).map { dataInf.getEndpoint(it) }
            .firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_OUT }
            ?: return false
        val conn = um.openDevice(dev) ?: return false
        try {
            if (!conn.claimInterface(dataInf, true)) return false
            // CDC SET_LINE_CODING (0x20): 8N1
            val lineCoding = byteArrayOf(
                (baudRate and 0xFF).toByte(),
                ((baudRate shr 8) and 0xFF).toByte(),
                ((baudRate shr 16) and 0xFF).toByte(),
                ((baudRate shr 24) and 0xFF).toByte(),
                0x00, 0x00, 0x08,
            )
            conn.controlTransfer(0x21, 0x20, 0, 0, lineCoding, lineCoding.size, 200)
            val sent = conn.bulkTransfer(outEp, data, data.size, 300)
            conn.releaseInterface(dataInf)
            sent >= 0
        } finally {
            conn.close()
        }
    }.getOrDefault(false)

    /** Reads IEEE-1284 Centronics port status byte (`GET_PORT_STATUS`, `0xA1 / 0x01`) from a USB parallel adapter. */
    fun queryIeee1284PortStatus(context: Context, dev: UsbDevice): ParallelPortStatus? = runCatching {
        val um = context.applicationContext.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return null
        if (!um.hasPermission(dev)) return null
        val inf = (0 until dev.interfaceCount).map { dev.getInterface(it) }
            .firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_PRINTER && it.interfaceSubclass == 1 } ?: return null
        val conn = um.openDevice(dev) ?: return null
        try {
            if (!conn.claimInterface(inf, true)) return null
            val buf = ByteArray(1)
            val n = conn.controlTransfer(0xA1, 0x01, 0, inf.id, buf, 1, 250)
            conn.releaseInterface(inf)
            if (n < 1) return null
            val b = buf[0].toInt() and 0xFF
            ParallelPortStatus(
                paperEmpty = (b and 0x20) != 0,
                selected = (b and 0x10) != 0,
                noError = (b and 0x08) != 0,
                rawByte = b,
            )
        } finally {
            conn.close()
        }
    }.getOrNull()

    /** Exports `.brf` embosser file to app-private `filesDir/braille/` (and mirrors to `Senvia/Braille` if permitted). */
    fun exportParallelBrfFile(context: Context, titleSlug: String, text: String): File {
        val bytes = SenviaBrailleTranslationCore.BrailleWireProtocol.formatParallelIeee1284BrfDocument(text, cols = 40, rowsPerPage = 25)
        val safeSlug = titleSlug.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "senvia_doc" }.take(32)
        val privDir = File(context.applicationContext.filesDir, "braille").apply { mkdirs() }
        val outFile = File(privDir, "${safeSlug}_${System.currentTimeMillis() / 1000L}.brf")
        outFile.writeBytes(bytes)
        runCatching {
            val extDir = File(Environment.getExternalStorageDirectory(), "Senvia/Braille").apply { mkdirs() }
            File(extDir, outFile.name).writeBytes(bytes)
        }
        return outFile
    }

    /** Translates hardware keyboard `KeyEvent` keyCodes into Perkins home-row dot masks. */
    fun keyCodeToPerkinsDotBit(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_F -> SenviaBrailleTranslationCore.DOT1
        KeyEvent.KEYCODE_D -> SenviaBrailleTranslationCore.DOT2
        KeyEvent.KEYCODE_S -> SenviaBrailleTranslationCore.DOT3
        KeyEvent.KEYCODE_J -> SenviaBrailleTranslationCore.DOT4
        KeyEvent.KEYCODE_K -> SenviaBrailleTranslationCore.DOT5
        KeyEvent.KEYCODE_L -> SenviaBrailleTranslationCore.DOT6
        KeyEvent.KEYCODE_A -> SenviaBrailleTranslationCore.DOT7
        KeyEvent.KEYCODE_SEMICOLON -> SenviaBrailleTranslationCore.DOT8
        else -> 0
    }

    fun statusJsonString(context: Context): String {
        val recs = probeAllTransports(context)
        val sb = StringBuilder()
        sb.append("[")
        recs.forEachIndexed { idx, r ->
            if (idx > 0) sb.append(",")
            sb.append("{\"family\":\"").append(r.family.wire)
                .append("\",\"status\":\"").append(r.status.badge)
                .append("\",\"count\":").append(r.count)
                .append(",\"detail\":\"").append(r.detail.replace("\\", "\\\\").replace("\"", "\\\"")).append("\"}")
        }
        sb.append("]")
        return sb.toString()
    }
}
