package com.senvia.workspace.hardware

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Guided orientation walkthrough for `UNDETERMINED_ABSTAIN` cases:
 * turns unknown hardware/pin/voltage assumptions into explicit, falsifiable engineering
 * propositions, displays hardware-accurate reference board pinouts & forbidden pins,
 * enforces a 4-point bench safety attestation checklist before issuing a CRC-16-CCITT
 * verified pinmap manifest, and exports a tailored safe Arduino/MCU reflex sketch.
 */
object SenviaEpistemicAbstainWalkthrough {

    enum class AbstainDomain(val label: String, val whyItAbstains: String, val requiredProof: String) {
        PINMAP_TOPOLOGY(
            "Pinmap & Bus Topology",
            "Unknown GPIO wiring risks H-bridge shoot-through, bus contention, or back-powering an unpowered MCU.",
            "Declare board profile + I²C/SPI/PWM/E-Stop pins and verify continuity power-off.",
        ),
        POWER_AND_LOGIC_LEVEL(
            "Power & Logic Level",
            "Connecting 5.0 V UART/I²C outputs directly to a 3.3 V non-tolerant MCU (ESP32/RP2040/RPi) destroys pins.",
            "Confirm VCC rail voltage, common GND reference, and level shifters with a multimeter.",
        ),
        ACTUATOR_DRIVER_AND_ESTOP(
            "Actuator Driver & E-Stop",
            "Open-loop motor commands without confirmed driver polarity, STBY/OE pull-down, and physical E-stop can cause runaway motion.",
            "Mount chassis off-ground, verify E-stop/cliff INPUT_PULLUP switches, and keep 250 ms deadman watchdog.",
        ),
        DISPLAY_BUS_AND_ADDRESS(
            "Display Bus & Address",
            "SSD1306/ST7789/HD44780 modules share I²C/SPI pins and vary between 0x3C/0x3D or 3.3 V/5 V VCC.",
            "Verify display controller ID, pull-up resistors, and exact I²C address or SPI CS/DC/RST pins.",
        ),
        SPATIAL_POSE_AND_CLEARANCE(
            "Spatial Pose & Clearance",
            "Passive Android sensor lists do not prove floor height, stair edges, tether slack, or obstacle clearance.",
            "Confirm physical test envelope, tether clearance, and active cliff/bumper telemetry before moving.",
        ),
    }

    enum class PropositionStage(val badge: String) {
        UNDETERMINED_ABSTAIN("UNDETERMINED_ABSTAIN"),
        PROPOSED_HYPOTHESIS_LOCKED("PROPOSED_HYPOTHESIS_LOCKED"),
        BENCH_CHECKLIST_IN_PROGRESS("BENCH_CHECKLIST_IN_PROGRESS"),
        USER_ATTESTED_MANIFEST("USER_ATTESTED_MANIFEST"),
    }

    data class PinAssignmentEntry(
        val logicalRole: String,
        val mcuPin: String,
        val directionAndMode: String,
        val electricalLimit: String,
        val cautionNote: String,
    )

    data class BoardPinoutProfile(
        val id: String,
        val title: String,
        val mcuSummary: String,
        val logicVolts: Float,
        val fiveVoltTolerant: Boolean,
        val i2cPins: String,
        val spiPins: String,
        val uartPins: String,
        val forbiddenOrCautionPins: List<String>,
        val assignments: List<PinAssignmentEntry>,
    )

    data class EpistemicPropositionBundle(
        val propositionId: String,
        val boardProfile: BoardPinoutProfile,
        val displayProfile: SenviaEmbeddedDisplaysAndCellRobot.EmbeddedDisplayProfile,
        val driverTopology: String,
        val stage: PropositionStage,
        val operatorInstructions: List<String>,
        val safetyChecklist: List<Pair<String, Boolean>>,
        val verifiedPinMapCrc16: String,
        val generatedManifest: SenviaEmbeddedDisplaysAndCellRobot.CellPhoneRobotManifest,
    ) {
        fun formatMarkdownSummary(): String = buildString {
            appendLine("# SenviaOS Epistemic Proposition & Pinout Orientation")
            appendLine("- **Proposition ID:** `$propositionId`")
            appendLine("- **Stage:** `${stage.badge}`")
            appendLine("- **Board:** ${boardProfile.title} (${boardProfile.mcuSummary})")
            appendLine("- **Logic Level:** ${boardProfile.logicVolts} V | 5V-Tolerant: ${boardProfile.fiveVoltTolerant}")
            appendLine("- **Driver Topology:** $driverTopology")
            appendLine("- **Display:** ${displayProfile.label} (${displayProfile.widthPx}×${displayProfile.heightPx}, ${displayProfile.busType})")
            appendLine("- **Verified Pinmap CRC-16:** ${if (verifiedPinMapCrc16.isNotEmpty()) "`$verifiedPinMapCrc16`" else "`UNATTESTED — ACTUATION REMAINS UNDETERMINED_ABSTAIN`"}")
            appendLine()
            appendLine("## Pin Assignments")
            for (p in boardProfile.assignments) {
                appendLine("- **${p.logicalRole}** → `${p.mcuPin}` (${p.directionAndMode}, ${p.electricalLimit}) — ${p.cautionNote}")
            }
            appendLine()
            appendLine("## Forbidden / Caution Pins")
            for (w in boardProfile.forbiddenOrCautionPins) appendLine("- ⚠ $w")
            appendLine()
            appendLine("## Explicit Operator Instructions")
            for ((idx, inst) in operatorInstructions.withIndex()) appendLine("${idx + 1}. $inst")
            appendLine()
            appendLine("## Bench Safety Checklist")
            for ((label, ok) in safetyChecklist) appendLine("- [${if (ok) "x" else " "}] $label")
        }.trim()
    }

    val DRIVER_TOPOLOGIES: List<String> = listOf(
        "TB6612FNG Dual H-Bridge (STBY pull-down)",
        "L298N Dual H-Bridge (2V drop, logic jumper check)",
        "PCA9685 I2C 16-ch Servo Bus (0x40, OE pull-up)",
        "Display-Only Passive Node (Zero Actuation)",
    )

    val DEFAULT_CHECKLIST_ITEMS: List<String> = listOf(
        "Power-off multimeter check: logic voltage (3.3V vs 5.0V), common GND, and no VCC-GND short verified.",
        "Forbidden / strapping / bootloader pins (D0/D1/D13, GPIO6..11/12) verified clear of motor enables.",
        "Chassis raised on bench stand (wheels/props clear) and physical E-Stop / Cliff INPUT_PULLUP switches wired.",
        "250 ms MCU deadman watchdog & high-Z boot (INPUT) preserved before HELLO_CAPS CRC handshake.",
    )

    val BOARD_PROFILES: List<BoardPinoutProfile> = listOf(
        BoardPinoutProfile(
            id = "arduino_uno_nano_5v",
            title = "Arduino Uno / Nano (ATmega328P 5V)",
            mcuSummary = "ATmega328P 16 MHz, 2 KB SRAM, 32 KB Flash",
            logicVolts = 5.0f,
            fiveVoltTolerant = true,
            i2cPins = "SDA=A4, SCL=A5 (100/400 kHz)",
            spiPins = "MOSI=D11, MISO=D12, SCK=D13, SS=D10",
            uartPins = "RX=D0, TX=D1 (USB-Serial bridge)",
            forbiddenOrCautionPins = listOf(
                "D0 / D1 carry USB-OTG bootloader & serial console — never attach motor drivers here.",
                "D13 blinks during Optiboot reset; do not use it to enable H-bridges or lasers.",
                "A6 / A7 on Nano are analog-input-only (no digitalRead / pull-up).",
            ),
            assignments = listOf(
                PinAssignmentEntry("E-Stop Bumper", "D2 (INT0)", "INPUT_PULLUP, active LOW", "5V / 20mA max", "Hardware interrupt overrides phone commands <2 ms"),
                PinAssignmentEntry("Cliff Sensor", "D3 (INT1)", "INPUT_PULLUP, active LOW", "5V / 20mA max", "NC switch recommended for fail-safe open-wire stop"),
                PinAssignmentEntry("Left Motor DIR", "D4", "INPUT at boot → OUTPUT", "20mA rec", "External 10kΩ pull-down to driver STBY/IN"),
                PinAssignmentEntry("Left Motor PWM", "D5 (OC0B)", "INPUT at boot → PWM 976Hz", "20mA rec", "Verify H-bridge logic supply matches 5V"),
                PinAssignmentEntry("Right Motor PWM", "D6 (OC0A)", "INPUT at boot → PWM 976Hz", "20mA rec", "Keep dead-band & soft ramp under bench test"),
                PinAssignmentEntry("Right Motor DIR", "D7", "INPUT at boot → OUTPUT", "20mA rec", "Confirm forward sign before floor release"),
                PinAssignmentEntry("Servo Pan/Tilt", "D9 (OC1A)", "INPUT at boot → Timer1 PWM", "5V logic", "Power servo from separate regulated 5V/2A rail"),
                PinAssignmentEntry("Battery Divider", "A0 (ADC0)", "Analog INPUT", "0..5.0V max", "Use 100k/33k divider for 2S-3S LiPo sensing"),
                PinAssignmentEntry("I²C Display/Bus", "A4 / A5", "Open-drain I²C", "4.7kΩ pull-up", "SSD1306 @ 0x3C/0x3D or PCA9685 @ 0x40"),
            ),
        ),
        BoardPinoutProfile(
            id = "arduino_mega2560_5v",
            title = "Arduino Mega 2560 (ATmega2560 5V)",
            mcuSummary = "ATmega2560 16 MHz, 8 KB SRAM, 256 KB Flash",
            logicVolts = 5.0f,
            fiveVoltTolerant = true,
            i2cPins = "SDA=D20, SCL=D21 (onboard 10kΩ pull-ups)",
            spiPins = "MISO=D50, MOSI=D51, SCK=D52, SS=D53",
            uartPins = "Serial0=D0/D1, Serial1=D19/D18, Serial2=D17/D16, Serial3=D15/D14",
            forbiddenOrCautionPins = listOf(
                "D0 / D1 reserved for USB-Serial upload & console; use Serial1 (D18/D19) for auxiliary MCUs.",
                "D20 / D21 include onboard 10kΩ pull-ups to 5V — insert bidirectional level shifter for 3.3V-only sensors.",
            ),
            assignments = listOf(
                PinAssignmentEntry("E-Stop Bumper", "D2 (INT4)", "INPUT_PULLUP, active LOW", "5V", "Primary chassis hardware cutoff"),
                PinAssignmentEntry("Cliff Sensor", "D3 (INT5)", "INPUT_PULLUP, active LOW", "5V", "Drop-off IR/microswitch input"),
                PinAssignmentEntry("Drive PWM 1..4", "D5..D8", "INPUT at boot → PWM", "20mA/pin", "4-wheel skid or omni rover allocation"),
                PinAssignmentEntry("Arm / Gimbal PWM", "D9, D10", "INPUT at boot → PWM", "5V logic", "Separate 5-6V UBEC for servo current"),
                PinAssignmentEntry("I²C Bus", "D20 / D21", "I²C Master", "5V pull-up", "Use level shifter for 3.3V IMUs"),
                PinAssignmentEntry("SPI TFT Display", "D50..D53", "SPI + CS/DC", "5V logic", "Check ST7789/ILI9341 3.3V logic tolerance"),
            ),
        ),
        BoardPinoutProfile(
            id = "esp32_devkitc_3v3",
            title = "ESP32 DevKitC (WROOM 3.3V — NOT 5V Tolerant)",
            mcuSummary = "Dual-core Xtensa 240 MHz, 520 KB SRAM, Wi-Fi/BLE",
            logicVolts = 3.3f,
            fiveVoltTolerant = false,
            i2cPins = "SDA=GPIO21, SCL=GPIO22",
            spiPins = "MOSI=GPIO23, MISO=GPIO19, SCK=GPIO18, CS=GPIO5 (VSPI)",
            uartPins = "UART0=GPIO3/1 (USB), UART2=GPIO16/17",
            forbiddenOrCautionPins = listOf(
                "GPIO6..GPIO11 connect to internal SPI flash — touching them crashes/bricks boot!",
                "Boot strapping pins: GPIO0, GPIO2, GPIO12 (MTDI flash voltage!), GPIO15 — never tie HIGH/LOW with heavy loads.",
                "GPIO34, GPIO35, GPIO36, GPIO39 are INPUT-ONLY with NO internal pull-up resistors (use external 10kΩ).",
                "Pins are strictly 3.3V max — 5V signals destroy GPIOs.",
            ),
            assignments = listOf(
                PinAssignmentEntry("E-Stop Bumper", "GPIO4", "INPUT_PULLUP, active LOW", "3.3V / 12mA", "Safe RTC-capable input"),
                PinAssignmentEntry("Cliff Sensor", "GPIO34", "INPUT (ext 10kΩ pull-up!)", "3.3V max", "Input-only ADC1 pin"),
                PinAssignmentEntry("Left Motor DIR/PWM", "GPIO25 / GPIO26", "INPUT at boot → LEDC PWM", "3.3V / 12mA", "External 10kΩ pull-down on TB6612 STBY"),
                PinAssignmentEntry("Right Motor DIR/PWM", "GPIO27 / GPIO32", "INPUT at boot → LEDC PWM", "3.3V / 12mA", "Keep clear of flash/strapping pins"),
                PinAssignmentEntry("Servo / Aux PWM", "GPIO33", "INPUT at boot → LEDC 50Hz", "3.3V logic", "Confirm servo accepts 3.3V signal pulse"),
                PinAssignmentEntry("Battery Divider", "GPIO35 (ADC1_CH7)", "Analog INPUT", "0..3.1V", "Use 100k/22k divider for 3S LiPo"),
                PinAssignmentEntry("I²C Display/Bus", "GPIO21 / GPIO22", "Open-drain 3.3V I²C", "4.7kΩ to 3.3V", "SSD1306 @ 0x3C/0x3D"),
            ),
        ),
        BoardPinoutProfile(
            id = "rp2040_pico_3v3",
            title = "Raspberry Pi Pico (RP2040 3.3V)",
            mcuSummary = "Dual ARM Cortex-M0+ 133 MHz, 264 KB SRAM, PIO",
            logicVolts = 3.3f,
            fiveVoltTolerant = false,
            i2cPins = "I2C0 SDA=GP4, SCL=GP5",
            spiPins = "SPI0 MISO=GP16, CS=GP17, SCK=GP18, MOSI=GP19",
            uartPins = "UART0 TX=GP0, RX=GP1",
            forbiddenOrCautionPins = listOf(
                "Strictly 3.3V GPIO — do NOT feed 5V signals into RP2040 pins.",
                "GP23/GP24/GP25/GP29 are reserved internally for SMPS/VBUS/LED/VSYS sense on Pico.",
                "Total GPIO sink/source package budget is 50 mA across all pins combined.",
            ),
            assignments = listOf(
                PinAssignmentEntry("E-Stop Bumper", "GP2", "INPUT_PULLUP, active LOW", "3.3V", "Hardware interrupt ready"),
                PinAssignmentEntry("Cliff Sensor", "GP3", "INPUT_PULLUP, active LOW", "3.3V", "Fail-safe NC switch preferred"),
                PinAssignmentEntry("Left Motor DIR/PWM", "GP6 / GP7", "INPUT at boot → PWM", "3.3V / 4mA", "Hardware PWM slice 3"),
                PinAssignmentEntry("Right Motor DIR/PWM", "GP8 / GP9", "INPUT at boot → PWM", "3.3V / 4mA", "Hardware PWM slice 4"),
                PinAssignmentEntry("I²C Display/Bus", "GP4 / GP5", "I2C0 3.3V", "4.7kΩ to 3.3V", "SSD1306 / PCA9685 compatible"),
                PinAssignmentEntry("Battery Divider", "GP26 (ADC0)", "Analog INPUT", "0..3.3V", "Scale pack voltage safely <3.0V"),
            ),
        ),
        BoardPinoutProfile(
            id = "rpi_40pin_3v3",
            title = "Raspberry Pi 3/4/5 / Zero 2 W (40-Pin 3.3V)",
            mcuSummary = "Linux SBC GPIO header (use MCU reflex spine for real-time E-stop)",
            logicVolts = 3.3f,
            fiveVoltTolerant = false,
            i2cPins = "I2C1 SDA=GPIO2 (Pin 3), SCL=GPIO3 (Pin 5) [1.8kΩ onboard]",
            spiPins = "SPI0 MOSI=GPIO10, MISO=GPIO9, SCK=GPIO11, CE0=GPIO8",
            uartPins = "UART0 TX=GPIO14 (Pin 8), RX=GPIO15 (Pin 10)",
            forbiddenOrCautionPins = listOf(
                "3.3V GPIO only — ZERO 5V tolerance; 5V on a pin damages the SoC.",
                "Never rely on non-RT Linux userspace alone for <2 ms bumper/cliff E-stop; pair with MCU reflex spine.",
                "ID_SD/ID_SC (GPIO0/GPIO1, Pins 27/28) are reserved for HAT EEPROM.",
            ),
            assignments = listOf(
                PinAssignmentEntry("E-Stop Sense", "GPIO17 (Pin 11)", "INPUT_PULLUP, active LOW", "3.3V / 16mA", "Mirrors MCU hardware E-stop latch"),
                PinAssignmentEntry("Cliff Sense", "GPIO27 (Pin 13)", "INPUT_PULLUP, active LOW", "3.3V / 16mA", "Advisory state mirror"),
                PinAssignmentEntry("HW PWM Ch0/Ch1", "GPIO12/13 or 18/19", "Alt PWM (disabled at boot)", "3.3V / 16mA", "Prefer external PCA9685 for jitter-free servos"),
                PinAssignmentEntry("I²C1 Bus", "GPIO2 / GPIO3", "3.3V w/ 1.8kΩ pull-ups", "3.3V", "Keep bus capacitance low (<400 pF)"),
                PinAssignmentEntry("MCU Reflex UART", "GPIO14 / GPIO15", "3.3V 115200 baud", "3.3V", "Level-shift if connected to 5V Arduino"),
            ),
        ),
        BoardPinoutProfile(
            id = "peripheral_bus_reference",
            title = "Common Peripheral Bus Reference Sheet",
            mcuSummary = "Display, H-Bridge & Servo Driver Safe Wiring Conventions",
            logicVolts = 3.3f,
            fiveVoltTolerant = false,
            i2cPins = "SSD1306: 0x3C/0x3D | PCA9685: 0x40 | INA219: 0x40/0x41 | PCF8574 LCD: 0x27/0x3F",
            spiPins = "ST7789 / ILI9341 / ST7735: SCK, MOSI, CS, DC, RST, BL (3.3V logic!)",
            uartPins = "USB-OTG CDC Serial: 115200 8N1 (newline terminated)",
            forbiddenOrCautionPins = listOf(
                "Avoid I²C address collision: PCA9685 default 0x40 collides with INA219 default 0x40 (re-solder A0 jumper to 0x41).",
                "Most 2.4\"/2.8\" ILI9341 & 1.3\" ST7789 breakout pins are 3.3V logic even when VCC accepts 5V.",
                "TB6612FNG STBY must have a 10kΩ pull-down so motors remain Hi-Z during MCU reset; PCA9685 OE should have 10kΩ pull-up.",
            ),
            assignments = listOf(
                PinAssignmentEntry("SSD1306 OLED", "VCC/GND/SCL/SDA", "I²C 0x3C (or 0x3D)", "3.3-5V module", "1,024 B GDDRAM 8×128 pages"),
                PinAssignmentEntry("ST7789 / ILI9341", "CS/DC/RST/MOSI/SCK/BL", "SPI Mode 0 (or 3)", "3.3V logic", "Gate BL via NPN/MOSFET for PWM dimming"),
                PinAssignmentEntry("TB6612FNG Driver", "VM/VCC/GND/STBY/PWMA/AIN", "Dual MOSFET H-bridge", "≤15V / 1.2A cont", "Put 100µF + 100nF bulk cap across VM-GND"),
                PinAssignmentEntry("L298N Driver", "VS/VSS/ENA/IN1..IN4", "Dual BJT H-bridge", "≤35V / ~2V drop", "Remove 5V-EN jumper if VS > 12V"),
                PinAssignmentEntry("PCA9685 Servo", "V+/VCC/GND/SDA/SCL/OE", "I²C 0x40, 12-bit PWM", "V+ ext 5-6V", "Tie OE HIGH through 10kΩ for safe boot"),
            ),
        ),
    )

    @Volatile var lastProposition: EpistemicPropositionBundle? = null
        private set

    fun findBoardProfile(idRaw: String): BoardPinoutProfile {
        val key = idRaw.trim().lowercase(Locale.US)
        return BOARD_PROFILES.firstOrNull { it.id == key || it.id.startsWith(key) || it.title.lowercase(Locale.US).contains(key) }
            ?: BOARD_PROFILES.first()
    }

    /** Deterministic CRC-16-CCITT (poly 0x1021, init 0xFFFF) over the attested board+driver+display pinmap. */
    fun computePinMapCrc16(
        boardProfile: BoardPinoutProfile,
        displayProfile: SenviaEmbeddedDisplaysAndCellRobot.EmbeddedDisplayProfile,
        driverTopology: String,
    ): String {
        val payload = buildString {
            append(boardProfile.id).append('|')
            append(boardProfile.logicVolts).append('|')
            append(displayProfile.id).append('|')
            append(driverTopology).append('|')
            for (p in boardProfile.assignments) append(p.logicalRole).append('=').append(p.mcuPin).append(';')
        }
        var crc = 0xFFFF
        for (b in payload.toByteArray(StandardCharsets.UTF_8)) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x1021) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
        }
        return String.format(Locale.US, "CRC16-%04X", crc)
    }

    fun buildProposition(
        boardId: String = "arduino_uno_nano_5v",
        displayProfile: SenviaEmbeddedDisplaysAndCellRobot.EmbeddedDisplayProfile = SenviaEmbeddedDisplaysAndCellRobot.EmbeddedDisplayProfile.OLED_128X64_SSD1306,
        driverTopology: String = DRIVER_TOPOLOGIES.first(),
        checks: List<Boolean> = listOf(false, false, false, false),
    ): EpistemicPropositionBundle {
        val board = findBoardProfile(boardId)
        val padded = List(DEFAULT_CHECKLIST_ITEMS.size) { i -> checks.getOrElse(i) { false } }
        val checkedCount = padded.count { it }
        val allAttested = (checkedCount == DEFAULT_CHECKLIST_ITEMS.size)
        val crc = if (allAttested) computePinMapCrc16(board, displayProfile, driverTopology) else ""
        val stage = when {
            allAttested -> PropositionStage.USER_ATTESTED_MANIFEST
            checkedCount > 0 -> PropositionStage.BENCH_CHECKLIST_IN_PROGRESS
            else -> PropositionStage.PROPOSED_HYPOTHESIS_LOCKED
        }
        val manifest = SenviaEmbeddedDisplaysAndCellRobot.CellPhoneRobotManifest(
            chassisName = "CellBot-${board.id.take(16)}",
            mcuBoard = board.title,
            serialBaud = 115200,
            pinMapVerifiedCrc = crc,
            hasCliffSensors = allAttested,
            hasBumperSwitches = allAttested,
            hasWheelEncoders = false,
            displayProfile = displayProfile,
        )
        val instructions = listOf(
            "Keep actuators unpowered until Step 4 bench checks pass (no blind GPIO probing).",
            "Confirm MCU logic level (${board.logicVolts} V, 5V-tolerant=${board.fiveVoltTolerant}) and wire common GND before signal wires.",
            "Wire I²C (${board.i2cPins}) and E-Stop/Cliff pull-up inputs; avoid forbidden pins listed for ${board.title}.",
            "Flash senvia_cellbot_reflex_spine.ino (all motor pins boot high-Z INPUT) and confirm BOOT_SAFE_DISARMED over 115200 baud.",
            if (allAttested) "Send HELLO_CAPS $crc to unlock supervised low-speed bench test (chassis raised, 250 ms deadman active)."
            else "Complete all 4 bench checkboxes to generate your CRC-16-CCITT attestation token and unlock supervised motion.",
        )
        val propId = "PROP-${board.id.uppercase(Locale.US).take(10)}-${if (allAttested) crc.takeLast(4) else "LOCKED"}"
        return EpistemicPropositionBundle(
            propositionId = propId,
            boardProfile = board,
            displayProfile = displayProfile,
            driverTopology = driverTopology,
            stage = stage,
            operatorInstructions = instructions,
            safetyChecklist = DEFAULT_CHECKLIST_ITEMS.mapIndexed { i, lbl -> lbl to padded[i] },
            verifiedPinMapCrc16 = crc,
            generatedManifest = manifest,
        ).also { lastProposition = it }
    }

    fun exportPropositionBundle(context: Context, bundle: EpistemicPropositionBundle): File {
        val dir = runCatching {
            File(AndroidWorkspaceStorage(context).sharedRoot(), "Hardware/CellPhoneRobot").apply { mkdirs() }
        }.getOrElse {
            File(context.applicationContext.filesDir, "cell_phone_robot").apply { mkdirs() }
        }
        val mdFile = File(dir, "proposition_walkthrough_${bundle.boardProfile.id}.md")
        mdFile.writeText(bundle.formatMarkdownSummary(), StandardCharsets.UTF_8)
        val inoFile = File(dir, "senvia_cellbot_reflex_spine_${bundle.boardProfile.id}.ino")
        inoFile.writeText(
            SenviaEmbeddedDisplaysAndCellRobot.generateSafeArduinoReflexFirmwareIno(bundle.generatedManifest),
            StandardCharsets.UTF_8,
        )
        return mdFile
    }

    fun showWalkthroughDialog(activity: Activity, tf: Typeface) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        var stepIdx = 0
        var boardIdx = 0
        var driverIdx = 0
        var dispProfile = SenviaEmbeddedDisplaysAndCellRobot.EmbeddedDisplayProfile.OLED_128X64_SSD1306
        val checks = BooleanArray(DEFAULT_CHECKLIST_ITEMS.size) { false }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF061318.toInt())
            val p = (10 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        val stepScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val stepRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val stepBody = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val bodyScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (360 * d).roundToInt())
            addView(stepBody)
        }
        val stepTitles = listOf("1. Why Abstain", "2. Proposition", "3. Pinouts", "4. Checklist", "5. Attest & Export")
        val stepBtns = ArrayList<Button>()

        fun styleStepBtns() {
            stepBtns.forEachIndexed { i, b ->
                val act = (i == stepIdx)
                b.background = SenviaUiChrome.roundedPanel(
                    if (act) 0xFF174A54.toInt() else 0xFF0A1D24.toInt(),
                    if (act) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                    8f * d,
                    if (act) 2 else 1,
                )
                b.setTextColor(if (act) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            }
        }

        fun monoText(txt: String, col: Int = SenviaUiChrome.TEXT_ICE): TextView = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 9.0f
            setTextColor(col)
            setTextIsSelectable(true)
            setPadding(0, (4 * d).roundToInt(), 0, (4 * d).roundToInt())
            text = txt
        }

        fun renderStep() {
            styleStepBtns()
            stepBody.removeAllViews()
            val board = BOARD_PROFILES[boardIdx]
            val bundle = buildProposition(board.id, dispProfile, DRIVER_TOPOLOGIES[driverIdx], checks.toList())
            when (stepIdx) {
                0 -> {
                    stepBody.addView(monoText("=== WHY SENVIA ABSTAINS (UNDETERMINED_ABSTAIN) ===\n", SenviaUiChrome.ACCENT_GOLD))
                    for (dom in AbstainDomain.values()) {
                        stepBody.addView(monoText("• ${dom.label}\n  Why: ${dom.whyItAbstains}\n  Proof needed: ${dom.requiredProof}\n"))
                    }
                    stepBody.addView(monoText("Rule: Missing proof NEVER triggers guessing. Use Steps 2–5 to turn unknowns into a verifiable bench proposition.", SenviaUiChrome.PRIMARY_CYAN))
                }
                1 -> {
                    stepBody.addView(monoText("Select Board, Driver Topology & Display Profile:", SenviaUiChrome.ACCENT_GOLD))
                    stepBody.addView(Button(activity).apply {
                        text = "Board: ${board.title}"
                        typeface = tf; textSize = 9.4f; isAllCaps = false
                        setOnClickListener { boardIdx = (boardIdx + 1) % BOARD_PROFILES.size; renderStep() }
                    })
                    stepBody.addView(Button(activity).apply {
                        text = "Driver: ${DRIVER_TOPOLOGIES[driverIdx]}"
                        typeface = tf; textSize = 9.4f; isAllCaps = false
                        setOnClickListener { driverIdx = (driverIdx + 1) % DRIVER_TOPOLOGIES.size; renderStep() }
                    })
                    stepBody.addView(Button(activity).apply {
                        val allD = SenviaEmbeddedDisplaysAndCellRobot.EmbeddedDisplayProfile.values()
                        text = "Display: ${dispProfile.label} (${dispProfile.widthPx}×${dispProfile.heightPx})"
                        typeface = tf; textSize = 9.4f; isAllCaps = false
                        setOnClickListener { dispProfile = allD[(dispProfile.ordinal + 1) % allD.size]; renderStep() }
                    })
                    stepBody.addView(monoText("Stage: ${bundle.stage.badge}\nProposition ID: ${bundle.propositionId}\nI²C: ${board.i2cPins}\nSPI: ${board.spiPins}\nUART: ${board.uartPins}", SenviaUiChrome.PRIMARY_CYAN))
                }
                2 -> {
                    stepBody.addView(monoText("=== ${board.title} (${board.logicVolts}V, 5V-Tol=${board.fiveVoltTolerant}) ===", SenviaUiChrome.ACCENT_GOLD))
                    val tbl = buildString {
                        for (p in board.assignments) {
                            appendLine("• ${p.logicalRole}: ${p.mcuPin}")
                            appendLine("  [${p.directionAndMode} | ${p.electricalLimit}] ${p.cautionNote}")
                        }
                        appendLine("\n⚠ FORBIDDEN / CAUTION PINS:")
                        for (w in board.forbiddenOrCautionPins) appendLine("  - $w")
                    }
                    stepBody.addView(monoText(tbl))
                }
                3 -> {
                    stepBody.addView(monoText("Attest every physical bench verification before CRC-16 token generation:", SenviaUiChrome.ACCENT_GOLD))
                    DEFAULT_CHECKLIST_ITEMS.forEachIndexed { idx, label ->
                        stepBody.addView(CheckBox(activity).apply {
                            text = label
                            isChecked = checks[idx]
                            textSize = 9.4f
                            setTextColor(SenviaUiChrome.TEXT_ICE)
                            setOnCheckedChangeListener { _, isChecked -> checks[idx] = isChecked }
                        })
                    }
                    stepBody.addView(monoText("\nIf any box stays unchecked, actuation status intentionally remains UNDETERMINED_ABSTAIN.", Color.parseColor("#FCD34D")))
                }
                4 -> {
                    stepBody.addView(monoText(bundle.formatMarkdownSummary(), if (bundle.verifiedPinMapCrc16.isNotEmpty()) 0xFF34D399.toInt() else SenviaUiChrome.TEXT_ICE))
                }
            }
        }

        stepTitles.forEachIndexed { idx, title ->
            val btn = Button(activity).apply {
                text = title; typeface = tf; textSize = 8.4f; isAllCaps = false; minHeight = 0; minimumHeight = 0
                setPadding((8 * d).roundToInt(), (5 * d).roundToInt(), (8 * d).roundToInt(), (5 * d).roundToInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = (4 * d).roundToInt()
                }
                setOnClickListener { stepIdx = idx; renderStep() }
            }
            stepBtns.add(btn)
            stepRow.addView(btn)
        }
        stepScroll.addView(stepRow)
        root.addView(stepScroll)
        root.addView(bodyScroll)
        renderStep()

        AlertDialog.Builder(activity)
            .setTitle("🧭 UNDETERMINED_ABSTAIN Walkthrough & Pinouts")
            .setView(root)
            .setPositiveButton("Export .MD + .INO") { _, _ ->
                val board = BOARD_PROFILES[boardIdx]
                val bundle = buildProposition(board.id, dispProfile, DRIVER_TOPOLOGIES[driverIdx], checks.toList())
                val md = exportPropositionBundle(activity, bundle)
                Toast.makeText(activity, "Exported ${md.name} [${bundle.stage.badge}]", Toast.LENGTH_LONG).show()
            }
            .setNeutralButton("Next Step") { _, _ -> }
            .setNegativeButton("Close", null)
            .show()
            .also { dlg ->
                dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                    stepIdx = (stepIdx + 1) % stepTitles.size
                    renderStep()
                }
            }
    }
}
