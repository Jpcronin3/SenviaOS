package com.senvia.workspace.obd

import java.util.Locale

/**
 * On-Device SAE J2012 / ISO 15031-6 Diagnostic Trouble Code (DTC) Decoder,
 * Mode 01 PID 01 MIL / Readiness Monitor Unpacker, Mode 09 VIN Assembler,
 * and Check Engine Light Knowledge Base.
 */
object ObdDtcCatalog {

    const val STATUS_STORED = "STORED (Mode 03)"
    const val STATUS_PENDING = "PENDING (Mode 07)"
    const val STATUS_PERMANENT = "PERMANENT (Mode 0A)"

    const val SEV_CRITICAL = "CRITICAL"
    const val SEV_MODERATE = "MODERATE"
    const val SEV_ADVISORY = "ADVISORY"

    data class DtcEntry(
        val code: String,
        val statusKind: String,
        val severity: String,
        val subsystem: String,
        val title: String,
        val likelyCauses: String,
        val recommendedCheck: String,
    )

    data class MilMonitorStatus(
        val milIlluminated: Boolean,
        val storedDtcCount: Int,
        val compressionIgnition: Boolean,
        val monitors: List<Pair<String, String>>,
    )

    private data class DtcKnowledgeSpec(
        val severity: String,
        val subsystem: String,
        val title: String,
        val causes: String,
        val check: String,
    )

    private val KNOWN_DTCS: Map<String, DtcKnowledgeSpec> = linkedMapOf(
        "P0100" to DtcKnowledgeSpec(SEV_MODERATE, "Air Metering", "Mass or Volume Air Flow (MAF) Circuit Malfunction", "Unplugged or contaminated MAF hot-wire element, damaged harness, intake air leak.", "Inspect MAF connector pins, check live PID 0110 g/s at warm idle (~2-6 g/s), clean sensor with MAF cleaner."),
        "P0101" to DtcKnowledgeSpec(SEV_MODERATE, "Air Metering", "Mass Air Flow (MAF) Circuit Range / Performance", "Dirty MAF element, torn intake boot downstream of MAF, restricted air filter, clogged catalytic converter.", "Compare MAF g/s against calculated load & RPM; smoke-test intake ducting for unmetered air."),
        "P0102" to DtcKnowledgeSpec(SEV_MODERATE, "Air Metering", "Mass Air Flow (MAF) Circuit Low Input", "Open MAF power/signal wire, sensor ground fault, failed MAF sensor.", "Verify 12V/5V reference and ground at MAF plug; inspect PID 0110 for 0.0 g/s reading."),
        "P0106" to DtcKnowledgeSpec(SEV_MODERATE, "Manifold Pressure", "Manifold Absolute Pressure (MAP) Barometric Range / Performance", "Cracked MAP vacuum hose, carbon-clogged MAP port, faulty MAP sensor.", "Confirm PID 010B reads ~98-102 kPa KOEO (matching baro PID 0133) and drops to ~30-45 kPa at warm idle."),
        "P0113" to DtcKnowledgeSpec(SEV_ADVISORY, "Air Temperature", "Intake Air Temperature (IAT) Sensor 1 Circuit High", "Disconnected IAT/MAF plug, open signal wire (-40°C reading).", "Check PID 010F: -40°C indicates an open circuit in the IAT thermistor loop."),
        "P0118" to DtcKnowledgeSpec(SEV_MODERATE, "Cooling System", "Engine Coolant Temperature (ECT) Sensor 1 Circuit High", "Unplugged ECT sensor, corroded 2-pin connector, failed thermistor.", "Check PID 0105: -40°C confirms open ECT circuit; inspect coolant sensor harness."),
        "P0121" to DtcKnowledgeSpec(SEV_MODERATE, "Throttle Control", "Throttle / Pedal Position Sensor 'A' Range / Performance", "Carbon buildup on electronic throttle plate, worn TPS track, throttle body calibration drift.", "Monitor PID 0111 smooth sweep 0-100% KOEO; clean throttle bore carefully."),
        "P0128" to DtcKnowledgeSpec(SEV_ADVISORY, "Cooling System", "Coolant Thermostat (Coolant Temp Below Regulating Temperature)", "Stuck-open thermostat, low coolant level, faulty ECT sensor.", "Log PID 0105 warmup curve: coolant should reach 82-95°C (180-203°F) within 8-12 minutes of driving."),
        "P0130" to DtcKnowledgeSpec(SEV_MODERATE, "O2 & AFR", "O2 Sensor Circuit (Bank 1 Sensor 1 — Upstream)", "Aged upstream oxygen/AFR sensor, exhaust leak ahead of B1S1, oil/coolant contamination.", "Check upstream O2 switching or wideband lambda response and inspect exhaust manifold gasket."),
        "P0135" to DtcKnowledgeSpec(SEV_ADVISORY, "O2 Heater", "O2 Sensor Heater Circuit (Bank 1 Sensor 1)", "Blown O2 heater fuse, open internal heater element in B1S1, damaged underbody wiring.", "Measure B1S1 heater resistance (typically 3-15 ohms) and verify 12V heater supply."),
        "P0171" to DtcKnowledgeSpec(SEV_MODERATE, "Fuel Trim", "System Too Lean (Bank 1 — LTFT High Positive)", "Intake vacuum leak, dirty MAF sensor, weak fuel pump / clogged filter, exhaust leak upstream of O2.", "Compare STFT/LTFT (PIDs 0106/0107) at idle vs 2500 RPM: if trim improves at 2500 RPM, suspect vacuum leak; if worse under load, check fuel pressure/MAF."),
        "P0172" to DtcKnowledgeSpec(SEV_MODERATE, "Fuel Trim", "System Too Rich (Bank 1 — LTFT High Negative)", "Leaking fuel injector, stuck-open EVAP purge valve, high fuel rail pressure, skewed MAF.", "Watch LTFT (PID 0107 < -15%): clamp EVAP purge line temporarily to test for stuck purge solenoid."),
        "P0174" to DtcKnowledgeSpec(SEV_MODERATE, "Fuel Trim", "System Too Lean (Bank 2)", "Shared intake plenum vacuum leak, PCV hose split, dirty MAF, low fuel delivery pressure.", "If paired with P0171, inspect common intake tract, MAF sensor, PCV valve, and fuel rail pressure."),
        "P0175" to DtcKnowledgeSpec(SEV_MODERATE, "Fuel Trim", "System Too Rich (Bank 2)", "Stuck EVAP purge valve, over-reporting MAF sensor, leaking Bank 2 injector.", "Inspect PIDs 0106-0109 fuel trims and EVAP purge command."),
        "P0217" to DtcKnowledgeSpec(SEV_CRITICAL, "Engine Thermal", "Engine Coolant Overtemperature Condition", "Coolant loss/leak, failed water pump, seized thermostat, inoperative radiator fan, head gasket breach.", "STOP SAFELY if PID 0105 > 115°C (239°F). Let cool completely before checking coolant reservoir and fan operation."),
        "P0299" to DtcKnowledgeSpec(SEV_MODERATE, "Forced Induction", "Turbocharger / Supercharger 'A' Underboost", "Charge-pipe boost leak, torn diverter/bypass valve, stuck wastegate, faulty boost solenoid.", "Log MAP (PID 010B) under load against target boost; pressure-test intercooler piping."),
        "P0300" to DtcKnowledgeSpec(SEV_CRITICAL, "Ignition & Misfire", "Random / Multiple Cylinder Misfire Detected", "Vacuum leak, low fuel pressure, worn spark plugs, stretched timing chain, clogged EGR/catalyst.", "If Check Engine Light is FLASHING, reduce throttle immediately to prevent catalyst meltdown. Cross-check Fuel Trims & Engine Ear acoustic cadence."),
        "P0301" to DtcKnowledgeSpec(SEV_CRITICAL, "Ignition & Misfire", "Cylinder 1 Misfire Detected", "Faulty Cylinder 1 ignition coil, fouled spark plug, clogged/leaking #1 injector, low compression.", "Swap Cylinder 1 coil with Cylinder 2 and re-scan to see if fault moves to P0302."),
        "P0302" to DtcKnowledgeSpec(SEV_CRITICAL, "Ignition & Misfire", "Cylinder 2 Misfire Detected", "Faulty Cylinder 2 ignition coil, worn spark plug, #2 fuel injector fault, valve/compression loss.", "Swap Cylinder 2 ignition coil to adjacent cylinder, inspect plug gap/insulator for carbon tracking."),
        "P0303" to DtcKnowledgeSpec(SEV_CRITICAL, "Ignition & Misfire", "Cylinder 3 Misfire Detected", "Faulty Cylinder 3 ignition coil, worn spark plug, #3 injector imbalance, mechanical compression.", "Swap #3 coil pack and inspect spark plug electrode & boot for oil intrusion."),
        "P0304" to DtcKnowledgeSpec(SEV_CRITICAL, "Ignition & Misfire", "Cylinder 4 Misfire Detected", "Faulty Cylinder 4 ignition coil, fouled plug, #4 injector fault, intake runner gasket leak.", "Test #4 coil/plug via swap test and inspect cylinder 4 injector pulse."),
        "P0305" to DtcKnowledgeSpec(SEV_CRITICAL, "Ignition & Misfire", "Cylinder 5 Misfire Detected", "Cylinder 5 coil/plug breakdown, #5 injector clog, valve seating wear.", "Perform coil swap test and inspect #5 spark plug."),
        "P0306" to DtcKnowledgeSpec(SEV_CRITICAL, "Ignition & Misfire", "Cylinder 6 Misfire Detected", "Cylinder 6 coil/plug breakdown, #6 injector clog, intake leak.", "Perform coil swap test and inspect #6 spark plug."),
        "P0325" to DtcKnowledgeSpec(SEV_MODERATE, "Ignition Timing", "Knock Sensor 1 Circuit (Bank 1)", "Loose/corroded knock sensor, broken shielded wire, ECU pulling timing as failsafe.", "Monitor Timing Advance (PID 010E) for excessive retard and check knock sensor torque/harness."),
        "P0335" to DtcKnowledgeSpec(SEV_CRITICAL, "Crank/Cam Sync", "Crankshaft Position Sensor 'A' Circuit", "Failed CKP Hall/VR sensor, damaged reluctor ring, oil-soaked crank connector.", "Check if PID 010C reads 0 RPM while cranking; inspect CKP air-gap and wiring."),
        "P0340" to DtcKnowledgeSpec(SEV_CRITICAL, "Crank/Cam Sync", "Camshaft Position Sensor 'A' Circuit (Bank 1)", "Failed CMP sensor, stretched timing chain/belt, VVT phaser oil starvation.", "Verify engine oil level/viscosity and inspect CMP connector & timing alignment."),
        "P0401" to DtcKnowledgeSpec(SEV_ADVISORY, "Emissions / EGR", "Exhaust Gas Recirculation (EGR) Flow Insufficient", "Carbon-plugged EGR passages, stuck EGR pintle, faulty DPFE pressure sensor.", "Clean carbon deposits from EGR valve and intake ports."),
        "P0420" to DtcKnowledgeSpec(SEV_ADVISORY, "Catalyst Efficiency", "Catalyst System Efficiency Below Threshold (Bank 1)", "Degraded three-way catalytic converter oxygen storage, exhaust leak near downstream O2, lazy B1S2 sensor.", "Verify upstream misfires/fuel-trim faults are fixed first; check if downstream B1S2 mirrors upstream B1S1 oscillation."),
        "P0430" to DtcKnowledgeSpec(SEV_ADVISORY, "Catalyst Efficiency", "Catalyst System Efficiency Below Threshold (Bank 2)", "Aged Bank 2 catalytic converter substrate, exhaust flange leak, faulty B2S2 sensor.", "Inspect Bank 2 exhaust joints for soot/leaks and compare B2S2 voltage stability."),
        "P0440" to DtcKnowledgeSpec(SEV_ADVISORY, "EVAP System", "Evaporative Emission System Malfunction", "Loose/cracked gas cap seal, stuck purge or vent valve, cracked charcoal canister hose.", "Inspect fuel filler cap O-ring first; clear and re-test EVAP monitor."),
        "P0442" to DtcKnowledgeSpec(SEV_ADVISORY, "EVAP System", "EVAP System Leak Detected (Small Leak ~0.040 in)", "Worn fuel cap gasket, pinhole in EVAP vapor line, seeping purge/vent solenoid.", "Replace or lubricate gas cap seal; smoke-test EVAP service port if code returns."),
        "P0455" to DtcKnowledgeSpec(SEV_ADVISORY, "EVAP System", "EVAP System Leak Detected (Large / Gross Leak)", "Missing or unlatched gas cap, disconnected EVAP hose, stuck-open vent valve.", "Confirm fuel cap clicks tight and inspect under-hood purge hoses."),
        "P0456" to DtcKnowledgeSpec(SEV_ADVISORY, "EVAP System", "EVAP System Leak Detected (Very Small Leak ~0.020 in)", "Hairline crack in EVAP hose/canister or aging fuel cap seal.", "Inspect fuel neck lip rust and gas cap gasket."),
        "P0500" to DtcKnowledgeSpec(SEV_MODERATE, "Vehicle Speed", "Vehicle Speed Sensor (VSS) 'A' Malfunction", "Faulty transmission output speed sensor, ABS wheel-speed CAN dropout, damaged tone ring.", "Compare OBD Speed (PID 010D) while rolling; inspect ABS/VSS wheel sensors."),
        "P0505" to DtcKnowledgeSpec(SEV_MODERATE, "Idle Control", "Idle Air Control (IAC) System", "Carbon-fouled IAC valve or electronic throttle bore, post-throttle vacuum leak.", "Inspect warm idle RPM stability (PID 010C) and clean throttle/IAC passages."),
        "P0507" to DtcKnowledgeSpec(SEV_ADVISORY, "Idle Control", "Idle Control System RPM Higher Than Expected", "Unmetered intake vacuum leak, PCV hose disconnected, uncalibrated throttle body after cleaning.", "Check warm idle RPM > 200 rpm above spec and perform throttle idle relearn / vacuum check."),
        "P0562" to DtcKnowledgeSpec(SEV_CRITICAL, "Electrical / Charging", "System Voltage Low", "Failing alternator regulator, slipping serpentine belt, sulfated 12V battery, corroded ground strap.", "Check Control Module Voltage (PID 0142): running alternator should hold 13.6-14.7V."),
        "P0563" to DtcKnowledgeSpec(SEV_CRITICAL, "Electrical / Charging", "System Voltage High", "Failed alternator voltage regulator overcharging (>15.5V).", "Verify PID 0142 immediately; overvoltage can damage ECU and battery."),
        "P0606" to DtcKnowledgeSpec(SEV_CRITICAL, "ECU Internal", "ECM / PCM Processor Fault", "Severe battery voltage sag during cranking, corrupted ECU ground, internal PCM fault.", "Load-test 12V battery and clean main chassis/engine block grounds before condemning PCM."),
        "P0700" to DtcKnowledgeSpec(SEV_MODERATE, "Transmission", "Transmission Control System (MIL Request)", "TCM stored a transmission-specific fault (solenoid, slip, range sensor).", "Scan TCM codes and check transmission fluid level, color, and temperature."),
        "P0741" to DtcKnowledgeSpec(SEV_MODERATE, "Transmission", "Torque Converter Clutch (TCC) Circuit Performance / Stuck Off", "Worn torque converter lockup clutch, low/degraded ATF, sticking TCC PWM solenoid.", "Compare highway cruise RPM vs speed for converter slip."),
        "P2096" to DtcKnowledgeSpec(SEV_ADVISORY, "Post-Catalyst Trim", "Post Catalyst Fuel Trim System Too Lean (Bank 1)", "Small exhaust leak between upstream and downstream O2 sensors, aging B1S2 sensor.", "Inspect exhaust flex-pipe and catalyst flanges for pinholes."),
        "P2138" to DtcKnowledgeSpec(SEV_CRITICAL, "Drive-by-Wire", "Throttle / Pedal Position Sensor D/E Voltage Correlation", "Water intrusion in accelerator pedal connector, worn dual-track APP sensor.", "Avoid driving in limp-home mode on highways; inspect accelerator pedal harness."),
        "C0035" to DtcKnowledgeSpec(SEV_MODERATE, "ABS / Chassis", "Left Front Wheel Speed Sensor Circuit", "Damaged ABS wheel sensor wire, metallic debris on magnetic tone ring, wheel bearing play.", "Inspect LF wheel hub harness and ABS tone ring."),
        "B1000" to DtcKnowledgeSpec(SEV_ADVISORY, "Body / Cabin", "Body Control Module / Airbag ECU Fault", "Low battery voltage event or loose under-seat SRS connector.", "Verify battery health and inspect body module connectors."),
        "U0100" to DtcKnowledgeSpec(SEV_CRITICAL, "CAN Network", "Lost Communication With ECM / PCM 'A'", "Blown ECM power fuse, damaged CAN-High/CAN-Low twisted pair (60-ohm bus), poor battery ground.", "Check ECM main relay/fuses and measure 60 ohms across OBD pins 6 & 14 (battery disconnected)."),
        "U0101" to DtcKnowledgeSpec(SEV_CRITICAL, "CAN Network", "Lost Communication With TCM (Transmission Control Module)", "TCM power/ground loss, corroded transmission harness plug, CAN bus fault.", "Inspect TCM fuse and under-hood CAN splice packs."),
        "U0121" to DtcKnowledgeSpec(SEV_MODERATE, "CAN Network", "Lost Communication With Anti-Lock Brake System (ABS) Module", "Blown ABS fuse, corroded ABS pump multi-plug, CAN bus interruption.", "Verify ABS fuses and module ground lug."),
    )

    /**
     * Decodes a 2-byte SAE J2012 DTC pair into canonical 5-character format (`P0171`, `C0035`, `B1000`, `U0100`).
     */
    fun decodeDtcPair(b1: Int, b2: Int): String? {
        val hi = b1 and 0xFF
        val lo = b2 and 0xFF
        if (hi == 0 && lo == 0) return null
        val familyChar = when ((hi ushr 6) and 0x03) {
            0 -> 'P'
            1 -> 'C'
            2 -> 'B'
            else -> 'U'
        }
        val d1 = (hi ushr 4) and 0x03
        val d2 = hi and 0x0F
        val d3 = (lo ushr 4) and 0x0F
        val d4 = lo and 0x0F
        return String.format(Locale.US, "%c%d%X%X%X", familyChar, d1, d2, d3, d4)
    }

    /**
     * Looks up or synthesizes a rich diagnostic record for any SAE J2012 DTC code.
     */
    fun lookupDtc(codeRaw: String, statusKind: String = STATUS_STORED): DtcEntry {
        val code = codeRaw.trim().uppercase(Locale.US)
        val known = KNOWN_DTCS[code]
        if (known != null) {
            return DtcEntry(
                code = code,
                statusKind = statusKind,
                severity = known.severity,
                subsystem = known.subsystem,
                title = known.title,
                likelyCauses = known.causes,
                recommendedCheck = known.check,
            )
        }

        val prefix = code.firstOrNull() ?: 'P'
        val subDigit = code.getOrNull(2) ?: '0'
        val (fallbackSub, fallbackSev) = when (prefix) {
            'P' -> when (subDigit) {
                '0', '1', '2' -> "Fuel & Air Metering" to SEV_MODERATE
                '3' -> "Ignition System & Misfire" to SEV_CRITICAL
                '4' -> "Auxiliary Emissions Controls" to SEV_ADVISORY
                '5' -> "Vehicle Speed, Idle & Electrical" to SEV_MODERATE
                '6' -> "ECU & Output Circuit" to SEV_CRITICAL
                '7', '8', '9' -> "Transmission & Drivetrain" to SEV_MODERATE
                else -> "Powertrain Subsystem" to SEV_MODERATE
            }
            'C' -> "Chassis / ABS / Stability" to SEV_MODERATE
            'B' -> "Body / Restraints / Climate" to SEV_ADVISORY
            'U' -> "CAN / LIN Network Communication" to SEV_MODERATE
            else -> "OBD-II Diagnostic" to SEV_MODERATE
        }
        val mfgNote = if (code.getOrNull(1) == '1') "Manufacturer-Specific" else "SAE Standard"
        return DtcEntry(
            code = code,
            statusKind = statusKind,
            severity = fallbackSev,
            subsystem = fallbackSub,
            title = "$mfgNote $fallbackSub Fault ($code)",
            likelyCauses = "Sensor out-of-range signal, connector corrosion, wiring harness fault, or actuator wear in $fallbackSub.",
            recommendedCheck = "Capture freeze-frame & live PID log around the fault condition; ask Sentia AI with vehicle year/make/engine for OEM pinout guidance.",
        )
    }

    /**
     * Parses raw ELM327 Mode 03 (`43 ...`), Mode 07 (`47 ...`), or Mode 0A (`4A ...`) responses,
     * supporting both ISO 15765-4 CAN (with count byte or multi-frame `0: ... 1: ...`) and
     * legacy ISO 9141-2 / KWP2000 / J1850 responses.
     */
    fun parseDtcResponse(rawResponse: String, expectedServiceByte: Int, statusKind: String): List<DtcEntry> {
        val bytes = extractPayloadBytesForService(rawResponse, expectedServiceByte)
        if (bytes.isEmpty()) return emptyList()

        val codes = LinkedHashSet<String>()
        // Note: On ISO 15765-4 CAN, byte[0] after 0x43/0x47/0x4A is the DTC count when (bytes.size - 1) is even
        // and bytes[0] <= 32, whereas on legacy 6-byte ISO 9141 frames (43 C1 C2 C3 C4 C5 C6), bytes.size is even.
        val startOffset = if (bytes.size % 2 == 1 && bytes[0] in 0..32) 1 else 0
        var idx = startOffset
        while (idx + 1 < bytes.size) {
            decodeDtcPair(bytes[idx], bytes[idx + 1])?.let { codes.add(it) }
            idx += 2
        }
        return codes.map { lookupDtc(it, statusKind) }
    }

    /**
     * Parses Mode 01 PID 01 (`41 01 AA BB CC DD`) Check Engine Light (MIL) & Emissions Readiness Monitors.
     */
    fun parseMilAndMonitors(rawResponse: String): MilMonitorStatus? {
        val hexBytes = tokenizeHexBytes(rawResponse)
        var i = 0
        while (i + 5 < hexBytes.size) {
            if (hexBytes[i] == 0x41 && hexBytes[i + 1] == 0x01) {
                val a = hexBytes[i + 2]
                val b = hexBytes[i + 3]
                val c = hexBytes[i + 4]
                val d = hexBytes[i + 5]
                val milOn = (a and 0x80) != 0
                val dtcCnt = a and 0x7F
                val isDiesel = (b and 0x08) != 0

                val mons = ArrayList<Pair<String, String>>()
                fun addContMon(name: String, availBit: Int, incBit: Int) {
                    val avail = (b and (1 shl availBit)) != 0
                    val inc = (b and (1 shl incBit)) != 0
                    val st = if (!avail) "N/A" else if (inc) "INCOMPLETE" else "READY"
                    mons.add(name to st)
                }
                addContMon("Misfire", 0, 4)
                addContMon("Fuel System", 1, 5)
                addContMon("Components", 2, 6)

                if (!isDiesel) {
                    fun addSparkMon(name: String, bit: Int) {
                        val avail = (c and (1 shl bit)) != 0
                        val inc = (d and (1 shl bit)) != 0
                        mons.add(name to (if (!avail) "N/A" else if (inc) "INCOMPLETE" else "READY"))
                    }
                    addSparkMon("Catalyst", 0)
                    addSparkMon("EVAP System", 2)
                    addSparkMon("O2 Sensor", 5)
                    addSparkMon("O2 Heater", 6)
                    addSparkMon("EGR / VVT", 7)
                } else {
                    fun addDieselMon(name: String, bit: Int) {
                        val avail = (c and (1 shl bit)) != 0
                        val inc = (d and (1 shl bit)) != 0
                        mons.add(name to (if (!avail) "N/A" else if (inc) "INCOMPLETE" else "READY"))
                    }
                    addDieselMon("NMHC Catalyst", 0)
                    addDieselMon("NOx / SCR", 1)
                    addDieselMon("Boost Pressure", 3)
                    addDieselMon("PM Filter (DPF)", 6)
                    addDieselMon("EGR / VVT", 7)
                }
                return MilMonitorStatus(
                    milIlluminated = milOn,
                    storedDtcCount = dtcCnt,
                    compressionIgnition = isDiesel,
                    monitors = mons,
                )
            }
            i++
        }
        return null
    }

    /**
     * Parses Mode 09 PID 02 (`49 02 ...`) multi-frame ISO-TP or J1850 17-character ASCII VIN.
     */
    fun parseVinMode09(rawResponse: String): String? {
        val bytes = extractPayloadBytesForService(rawResponse, 0x49, expectedSubPid = 0x02)
        if (bytes.isEmpty()) return null
        val sb = StringBuilder()
        for (b in bytes) {
            val ch = b.toChar()
            if ((ch in 'A'..'Z' || ch in '0'..'9') && ch != 'I' && ch != 'O' && ch != 'Q') {
                sb.append(ch)
            }
        }
        val candidate = sb.toString()
        return if (candidate.length >= 17) candidate.takeLast(17) else candidate.takeIf { it.length >= 11 }
    }

    fun tokenizeHexBytes(raw: String): List<Int> {
        val out = ArrayList<Int>()
        for (rawLine in raw.replace('\r', '\n').lineSequence()) {
            var line = rawLine.trim()
            if (line.isEmpty()) continue
            val upper = line.uppercase(Locale.US)
            if (upper.startsWith("SEARCHING") || upper.startsWith("NO DATA") ||
                upper.startsWith("STOPPED") || upper.startsWith("UNABLE") ||
                upper.startsWith("AT") || upper == "OK" || upper == "?"
            ) {
                continue
            }
            // Strip ISO-TP multi-frame sequence prefix like "0:" or "1:"
            val colonIdx = line.indexOf(':')
            if (colonIdx in 1..2 && line.substring(0, colonIdx).all { it.isDigit() || it in 'A'..'F' || it in 'a'..'f' }) {
                line = line.substring(colonIdx + 1).trim()
            }
            // Skip pure 3-hex-digit ISO-TP byte-count header line like "014" or "00A"
            if (line.length == 3 && line.all { it.isDigit() || it in 'A'..'F' || it in 'a'..'f' }) {
                continue
            }
            val cleanHex = line.replace(" ", "").replace(">", "")
            var j = 0
            while (j + 1 < cleanHex.length) {
                val pair = cleanHex.substring(j, j + 2)
                val parsed = pair.toIntOrNull(16)
                if (parsed != null) {
                    out.add(parsed)
                }
                j += 2
            }
        }
        return out
    }

    private fun extractPayloadBytesForService(
        raw: String,
        serviceByte: Int,
        expectedSubPid: Int? = null,
    ): List<Int> {
        val payload = ArrayList<Int>()
        var multiFrameActive = false
        for (rawLine in raw.replace('\r', '\n').lineSequence()) {
            var line = rawLine.trim()
            if (line.isEmpty()) continue
            val upper = line.uppercase(Locale.US)
            if (upper.startsWith("SEARCHING") || upper.startsWith("NO DATA") || upper == "OK" || upper == "?") continue
            var isSeqFrame = false
            var seqNum = -1
            val colonIdx = line.indexOf(':')
            if (colonIdx in 1..2 && line.substring(0, colonIdx).all { it.isDigit() || it in 'A'..'F' || it in 'a'..'f' }) {
                isSeqFrame = true
                seqNum = line.substring(0, colonIdx).toIntOrNull(16) ?: -1
                line = line.substring(colonIdx + 1).trim()
            }
            if (!isSeqFrame && line.length == 3 && line.all { it.isDigit() || it in 'A'..'F' || it in 'a'..'f' }) {
                continue
            }
            val lineBytes = ArrayList<Int>()
            val clean = line.replace(" ", "").replace(">", "")
            var j = 0
            while (j + 1 < clean.length) {
                clean.substring(j, j + 2).toIntOrNull(16)?.let { lineBytes.add(it) }
                j += 2
            }
            if (lineBytes.isEmpty()) continue

            if (isSeqFrame) {
                if (seqNum == 0) {
                    val svcIdx = lineBytes.indexOf(serviceByte)
                    if (svcIdx >= 0) {
                        var skip = svcIdx + 1
                        if (expectedSubPid != null && skip < lineBytes.size && lineBytes[skip] == expectedSubPid) {
                            skip++
                            if (skip < lineBytes.size && lineBytes[skip] in 1..5) skip++
                        }
                        for (k in skip until lineBytes.size) payload.add(lineBytes[k])
                        multiFrameActive = true
                    }
                } else if (multiFrameActive) {
                    payload.addAll(lineBytes)
                }
            } else {
                val svcIdx = lineBytes.indexOf(serviceByte)
                if (svcIdx >= 0) {
                    var skip = svcIdx + 1
                    if (expectedSubPid != null && skip < lineBytes.size && lineBytes[skip] == expectedSubPid) {
                        skip++
                        if (skip < lineBytes.size && lineBytes[skip] in 1..5) skip++
                    }
                    for (k in skip until lineBytes.size) payload.add(lineBytes[k])
                }
            }
        }
        return payload
    }
}
