package com.senvia.workspace.cad

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Interactive Circuit Design Lab & Manufacturing Callout Workflow:
 *   - 4 real engineering templates (CellBot Power & E-Stop, Solar Lantern LED, Engine Ear Preamp, OBD-II CAN/K-Line).
 *   - Piecewise-linear DC Modified Nodal Analysis (MNA) solver (partial-pivoting Gaussian elimination).
 *   - ERC/DFM checks (rail short, LED overcurrent, missing motor flyback diode, resistor derating, 5V->3.3V tie, I2C pull-up).
 *   - Numbered gold Manufacturing Callout Balloons (1..8), IPC-2221 trace width calculator, BOM/CPL/Netlist/Markdown/PNG export,
 *     and direct 3D multi-part PCB assembly handoff into Wavefront OBJ CAD Studio.
 */
object SenviaCircuitDesignAndCalloutLab {

    enum class CircuitPartKind(val code: String) {
        VDC_SOURCE("V"),
        GND_REF("GND"),
        RESISTOR("R"),
        CAPACITOR("C"),
        INDUCTOR("L"),
        DIODE_SCHOTTKY("D"),
        LED_INDICATOR("LED"),
        NMOS_SWITCH("Q"),
        LDO_REGULATOR("U"),
        OPAMP_GAIN("U"),
        MCU_HEADER("J"),
        MOTOR_INDUCTIVE("M"),
        TEST_POINT("TP"),
        MOUNTING_HOLE_M3("H"),
    }

    data class CircuitComponent(
        val refDes: String,
        val kind: CircuitPartKind,
        val valueNumeric: Float,
        val valueLabel: String,
        val footprint: String,
        val powerOrVoltRating: Float,
        val nodeA: String,
        val nodeB: String,
        val nodeC: String = "",
        val xMm: Float,
        val yMm: Float,
        val rotDeg: Float = 0f,
        val calloutNumber: Int = 0,
    )

    data class CircuitBoardDesign(
        val id: String,
        val title: String,
        val widthMm: Float,
        val heightMm: Float,
        val layerCount: Int = 2,
        val copperOz: Float = 1.0f,
        val components: List<CircuitComponent>,
    )

    data class CircuitSolveReport(
        val boardId: String,
        val nodeVoltages: Map<String, Float>,
        val branchCurrentsMa: Map<String, Float>,
        val componentPowerMw: Map<String, Float>,
        val totalRailCurrentMa: Float,
        val ipc2221TraceWidthMm: Float,
        val rcFilterCornerHz: Float?,
        val ercPassed: Boolean,
        val ercViolations: List<String>,
        val callouts: List<String>,
    ) {
        fun formatReportText(): String = buildString {
            appendLine("=== CIRCUIT MNA SOLVE & ERC — $boardId ===")
            appendLine(String.format(Locale.US, "Rail I_total: %.1f mA | IPC-2221 (1oz, +10°C): %.2f mm trace | ERC: %s", totalRailCurrentMa, ipc2221TraceWidthMm, if (ercPassed) "PASS ✓" else "FAIL (${ercViolations.size}) ⚠"))
            rcFilterCornerHz?.let { appendLine(String.format(Locale.US, "RC Corner fc: %.1f Hz", it)) }
            appendLine("\nNode Voltages:")
            nodeVoltages.toSortedMap().forEach { (k, v) -> appendLine(String.format(Locale.US, "  • %-10s = %.3f V", k, v)) }
            appendLine("\nBranch Currents / Power:")
            branchCurrentsMa.toSortedMap().forEach { (k, i) ->
                val p = componentPowerMw[k] ?: 0f
                appendLine(String.format(Locale.US, "  • %-6s : %7.2f mA | %7.2f mW", k, i, p))
            }
            if (ercViolations.isNotEmpty()) {
                appendLine("\nERC / DFM Violations:")
                for (e in ercViolations) appendLine("  ⚠ $e")
            }
            appendLine("\nManufacturing Callouts (①..⑧):")
            for (c in callouts) appendLine("  $c")
        }.trim()
    }

    val TEMPLATE_OPTIONS: List<Pair<String, String>> = listOf(
        "cellbot_power_and_estop" to "CellBot Power, 3.3V LDO & E-Stop",
        "solar_lantern_charge_led" to "Solar Lantern Charge & LED Driver",
        "engine_ear_preamp_filter" to "Engine Ear Low-Noise Preamp & LPF",
        "obd_can_kline_interface" to "OBD-II CAN/K-Line Protected Interface",
    )

    @Volatile var activeDesign: CircuitBoardDesign = loadTemplate("cellbot_power_and_estop")
        private set
    @Volatile var lastSolveReport: CircuitSolveReport? = null
        private set

    fun loadTemplate(templateId: String): CircuitBoardDesign = when (templateId.trim().lowercase(Locale.US)) {
        "solar_lantern_charge_led" -> CircuitBoardDesign(
            id = "solar_lantern_charge_led",
            title = "Solar Lantern Charge & Warm LED Driver",
            widthMm = 48f, heightMm = 36f,
            components = listOf(
                CircuitComponent("V1", CircuitPartKind.VDC_SOURCE, 5.0f, "5.0V PV/USB", "JST-PH-2", 5.0f, "VBUS", "GND", xMm = 6f, yMm = 18f, calloutNumber = 1),
                CircuitComponent("D1", CircuitPartKind.DIODE_SCHOTTKY, 0.35f, "SS14 Schottky", "SMA", 40f, "VBUS", "VBAT", xMm = 14f, yMm = 14f, calloutNumber = 3),
                CircuitComponent("C1", CircuitPartKind.CAPACITOR, 10e-6f, "10µF 16V", "0805", 16f, "VBAT", "GND", xMm = 21f, yMm = 20f, calloutNumber = 2),
                CircuitComponent("R1", CircuitPartKind.RESISTOR, 180f, "180Ω 0.25W", "0805", 0.25f, "VBAT", "LED_A", xMm = 28f, yMm = 12f, calloutNumber = 2),
                CircuitComponent("LED1", CircuitPartKind.LED_INDICATOR, 2.2f, "Warm LED 2.2V", "0805", 0.06f, "LED_A", "GND", xMm = 36f, yMm = 12f, calloutNumber = 3),
                CircuitComponent("R2", CircuitPartKind.RESISTOR, 1000f, "1.0kΩ 0.125W", "0805", 0.125f, "VBAT", "STAT_A", xMm = 28f, yMm = 24f),
                CircuitComponent("LED2", CircuitPartKind.LED_INDICATOR, 2.0f, "Green STAT", "0805", 0.05f, "STAT_A", "GND", xMm = 36f, yMm = 24f),
                CircuitComponent("TP1", CircuitPartKind.TEST_POINT, 0f, "TP VBAT", "PAD_1.2MM", 10f, "VBAT", "GND", xMm = 42f, yMm = 18f, calloutNumber = 7),
                CircuitComponent("H1", CircuitPartKind.MOUNTING_HOLE_M3, 0f, "M3 NPTH", "M3_NPTH", 0f, "NC", "NC", xMm = 4f, yMm = 4f, calloutNumber = 6),
                CircuitComponent("H2", CircuitPartKind.MOUNTING_HOLE_M3, 0f, "M3 NPTH", "M3_NPTH", 0f, "NC", "NC", xMm = 44f, yMm = 32f, calloutNumber = 6),
            ),
        )
        "engine_ear_preamp_filter" -> CircuitBoardDesign(
            id = "engine_ear_preamp_filter",
            title = "Engine Ear Active LPF Preamp",
            widthMm = 52f, heightMm = 38f,
            components = listOf(
                CircuitComponent("V1", CircuitPartKind.VDC_SOURCE, 5.0f, "5.0V Clean", "JST-SH-3", 5.0f, "V5", "GND", xMm = 6f, yMm = 19f, calloutNumber = 1),
                CircuitComponent("U1", CircuitPartKind.LDO_REGULATOR, 3.3f, "3.3V LowNoise", "SOT-223", 12f, "V5", "GND", "V3V3", xMm = 16f, yMm = 11f, calloutNumber = 3),
                CircuitComponent("R1", CircuitPartKind.RESISTOR, 1000f, "1.0kΩ 1%", "0805", 0.125f, "V3V3", "FILT", xMm = 26f, yMm = 19f, calloutNumber = 2),
                CircuitComponent("C1", CircuitPartKind.CAPACITOR, 100e-9f, "100nF NP0", "0805", 16f, "FILT", "GND", xMm = 34f, yMm = 23f, calloutNumber = 2),
                CircuitComponent("U2", CircuitPartKind.OPAMP_GAIN, 1f, "MCP6002", "SOIC-8", 5.5f, "V3V3", "GND", "FILT", xMm = 38f, yMm = 12f, calloutNumber = 3),
                CircuitComponent("R2", CircuitPartKind.RESISTOR, 330f, "330Ω", "0805", 0.125f, "V3V3", "PWR_A", xMm = 20f, yMm = 29f),
                CircuitComponent("LED1", CircuitPartKind.LED_INDICATOR, 2.0f, "PWR Green", "0805", 0.05f, "PWR_A", "GND", xMm = 29f, yMm = 29f),
                CircuitComponent("TP1", CircuitPartKind.TEST_POINT, 0f, "TP V3V3", "PAD_1.2MM", 6f, "V3V3", "GND", xMm = 45f, yMm = 19f, calloutNumber = 7),
                CircuitComponent("H1", CircuitPartKind.MOUNTING_HOLE_M3, 0f, "M3 NPTH", "M3_NPTH", 0f, "NC", "NC", xMm = 4f, yMm = 4f, calloutNumber = 6),
                CircuitComponent("H2", CircuitPartKind.MOUNTING_HOLE_M3, 0f, "M3 NPTH", "M3_NPTH", 0f, "NC", "NC", xMm = 48f, yMm = 34f, calloutNumber = 6),
            ),
        )
        "obd_can_kline_interface" -> CircuitBoardDesign(
            id = "obd_can_kline_interface",
            title = "OBD-II CAN / K-Line Protected Bridge",
            widthMm = 60f, heightMm = 42f,
            components = listOf(
                CircuitComponent("V1", CircuitPartKind.VDC_SOURCE, 12.6f, "12.6V Batt", "OBD16_PIN16", 16f, "VBAT", "GND", xMm = 6f, yMm = 21f, calloutNumber = 1),
                CircuitComponent("D1", CircuitPartKind.DIODE_SCHOTTKY, 0.4f, "TVS/Schottky", "SMA", 36f, "VBAT", "VPROT", xMm = 14f, yMm = 16f, calloutNumber = 5),
                CircuitComponent("U1", CircuitPartKind.LDO_REGULATOR, 5.0f, "5.0V Buck/LDO", "SOT-223", 18f, "VPROT", "GND", "V5", xMm = 24f, yMm = 14f, calloutNumber = 4),
                CircuitComponent("R1", CircuitPartKind.RESISTOR, 120f, "120Ω CAN Term", "1206", 0.5f, "V5", "CAN_LOAD", xMm = 36f, yMm = 14f, calloutNumber = 2),
                CircuitComponent("R2", CircuitPartKind.RESISTOR, 1000f, "1.0kΩ 0.25W", "0805", 0.25f, "CAN_LOAD", "GND", xMm = 45f, yMm = 14f),
                CircuitComponent("R3", CircuitPartKind.RESISTOR, 470f, "470Ω", "0805", 0.125f, "V5", "LED_A", xMm = 30f, yMm = 28f),
                CircuitComponent("LED1", CircuitPartKind.LED_INDICATOR, 2.1f, "CAN OK", "0805", 0.05f, "LED_A", "GND", xMm = 40f, yMm = 28f, calloutNumber = 3),
                CircuitComponent("TP1", CircuitPartKind.TEST_POINT, 0f, "TP 5.0V", "PAD_1.2MM", 10f, "V5", "GND", xMm = 52f, yMm = 21f, calloutNumber = 7),
                CircuitComponent("H1", CircuitPartKind.MOUNTING_HOLE_M3, 0f, "M3 NPTH", "M3_NPTH", 0f, "NC", "NC", xMm = 4f, yMm = 4f, calloutNumber = 6),
                CircuitComponent("H2", CircuitPartKind.MOUNTING_HOLE_M3, 0f, "M3 NPTH", "M3_NPTH", 0f, "NC", "NC", xMm = 56f, yMm = 38f, calloutNumber = 6),
            ),
        )
        else -> CircuitBoardDesign(
            id = "cellbot_power_and_estop",
            title = "CellBot Power Rail, 3.3V LDO & E-Stop Spine",
            widthMm = 68f, heightMm = 48f,
            components = listOf(
                CircuitComponent("V1", CircuitPartKind.VDC_SOURCE, 5.0f, "5.0V USB-OTG", "JST-XH-2", 5.5f, "V5", "GND", xMm = 7f, yMm = 24f, calloutNumber = 1),
                CircuitComponent("U1", CircuitPartKind.LDO_REGULATOR, 3.3f, "3.3V LDO AMS1117", "SOT-223", 12f, "V5", "GND", "V3V3", xMm = 20f, yMm = 14f, calloutNumber = 4),
                CircuitComponent("C1", CircuitPartKind.CAPACITOR, 10e-6f, "10µF 16V", "0805", 16f, "V3V3", "GND", xMm = 31f, yMm = 14f, calloutNumber = 2),
                CircuitComponent("R1", CircuitPartKind.RESISTOR, 220f, "220Ω 0.125W", "0805", 0.125f, "V3V3", "LED_A", xMm = 38f, yMm = 14f, calloutNumber = 2),
                CircuitComponent("LED1", CircuitPartKind.LED_INDICATOR, 2.0f, "3V3 PWR LED", "0805", 0.05f, "LED_A", "GND", xMm = 48f, yMm = 14f, calloutNumber = 3),
                CircuitComponent("R2", CircuitPartKind.RESISTOR, 4700f, "4.7kΩ I2C PU", "0805", 0.125f, "V3V3", "I2C_SDA", xMm = 24f, yMm = 30f),
                CircuitComponent("R3", CircuitPartKind.RESISTOR, 4700f, "4.7kΩ I2C PU", "0805", 0.125f, "V3V3", "I2C_SCL", xMm = 32f, yMm = 30f),
                CircuitComponent("J1", CircuitPartKind.MCU_HEADER, 3.3f, "I2C 3V3 HDR", "JST-SH-4", 3.6f, "V3V3", "I2C_SDA", "I2C_SCL", xMm = 44f, yMm = 30f, calloutNumber = 8),
                CircuitComponent("M1", CircuitPartKind.MOTOR_INDUCTIVE, 120f, "Micro Servo/Motor", "HDR-2P", 6f, "V5", "GND", xMm = 22f, yMm = 40f, calloutNumber = 5),
                CircuitComponent("D1", CircuitPartKind.DIODE_SCHOTTKY, 0.35f, "SS14 Flyback", "SMA", 40f, "GND", "V5", xMm = 34f, yMm = 40f, calloutNumber = 5),
                CircuitComponent("TP1", CircuitPartKind.TEST_POINT, 0f, "TP V3V3", "PAD_1.2MM", 6f, "V3V3", "GND", xMm = 56f, yMm = 14f, calloutNumber = 7),
                CircuitComponent("H1", CircuitPartKind.MOUNTING_HOLE_M3, 0f, "M3 NPTH", "M3_NPTH", 0f, "NC", "NC", xMm = 4f, yMm = 4f, calloutNumber = 6),
                CircuitComponent("H2", CircuitPartKind.MOUNTING_HOLE_M3, 0f, "M3 NPTH", "M3_NPTH", 0f, "NC", "NC", xMm = 64f, yMm = 4f, calloutNumber = 6),
                CircuitComponent("H3", CircuitPartKind.MOUNTING_HOLE_M3, 0f, "M3 NPTH", "M3_NPTH", 0f, "NC", "NC", xMm = 4f, yMm = 44f, calloutNumber = 6),
                CircuitComponent("H4", CircuitPartKind.MOUNTING_HOLE_M3, 0f, "M3 NPTH", "M3_NPTH", 0f, "NC", "NC", xMm = 64f, yMm = 44f, calloutNumber = 6),
            ),
        )
    }.also { activeDesign = it }

    fun injectDemoFault(design: CircuitBoardDesign): CircuitBoardDesign =
        design.copy(
            title = "${design.title} [FAULT INJECTED]",
            components = design.components
                .filterNot { it.refDes == "D1" && it.kind == CircuitPartKind.DIODE_SCHOTTKY }
                .map { if (it.refDes == "R1" && it.kind == CircuitPartKind.RESISTOR) it.copy(valueNumeric = 10f, valueLabel = "10Ω (SHORT!)") else it },
        )

    private fun gaussianSolve(aIn: Array<DoubleArray>, bIn: DoubleArray): DoubleArray {
        val n = bIn.size
        val a = Array(n) { r -> aIn[r].clone() }
        val b = bIn.clone()
        for (i in 0 until n) {
            var piv = i
            for (r in i + 1 until n) if (abs(a[r][i]) > abs(a[piv][i])) piv = r
            if (piv != i) {
                val tr = a[i]; a[i] = a[piv]; a[piv] = tr
                val tb = b[i]; b[i] = b[piv]; b[piv] = tb
            }
            val diag = a[i][i]
            if (abs(diag) < 1e-12) continue
            for (r in i + 1 until n) {
                val f = a[r][i] / diag
                for (c in i until n) a[r][c] -= f * a[i][c]
                b[r] -= f * b[i]
            }
        }
        val x = DoubleArray(n)
        for (i in n - 1 downTo 0) {
            var sum = b[i]
            for (c in i + 1 until n) sum -= a[i][c] * x[c]
            x[i] = if (abs(a[i][i]) > 1e-12) sum / a[i][i] else 0.0
        }
        return x
    }

    /** Runs DC Modified Nodal Analysis (MNA) with piecewise-linear diode/LED/LDO iteration + ERC/DFM + IPC-2221. */
    fun solveCircuitAndAuditErc(design: CircuitBoardDesign): CircuitSolveReport {
        val nodes = LinkedHashSet<String>()
        for (c in design.components) {
            if (c.kind == CircuitPartKind.MOUNTING_HOLE_M3 || c.kind == CircuitPartKind.TEST_POINT) continue
            if (c.nodeA.isNotBlank() && c.nodeA != "GND" && c.nodeA != "NC") nodes.add(c.nodeA)
            if (c.nodeB.isNotBlank() && c.nodeB != "GND" && c.nodeB != "NC") nodes.add(c.nodeB)
            if (c.nodeC.isNotBlank() && c.nodeC != "GND" && c.nodeC != "NC" && (c.kind == CircuitPartKind.LDO_REGULATOR)) nodes.add(c.nodeC)
        }
        val nodeList = nodes.toList()
        val nodeIdx = nodeList.withIndex().associate { it.value to it.index }
        val vSrcs = design.components.filter { it.kind == CircuitPartKind.VDC_SOURCE }
        val ldos = design.components.filter { it.kind == CircuitPartKind.LDO_REGULATOR && it.nodeC in nodeIdx }
        val nN = nodeList.size
        val nDim = nN + vSrcs.size + ldos.size

        var vSol = DoubleArray(nDim)
        val diodeOn = BooleanArray(design.components.size) { false }
        repeat(6) {
            val gMat = Array(nDim) { DoubleArray(nDim) }
            val rhs = DoubleArray(nDim)
            for (i in 0 until nN) gMat[i][i] += 1e-7 // leakage to GND prevents singular matrix

            fun stampRes(na: String, nb: String, g: Double) {
                val ia = nodeIdx[na]; val ib = nodeIdx[nb]
                if (ia != null) gMat[ia][ia] += g
                if (ib != null) gMat[ib][ib] += g
                if (ia != null && ib != null) { gMat[ia][ib] -= g; gMat[ib][ia] -= g }
            }
            fun stampI(na: String, nb: String, iAmp: Double) {
                val ia = nodeIdx[na]; val ib = nodeIdx[nb]
                if (ia != null) rhs[ia] -= iAmp
                if (ib != null) rhs[ib] += iAmp
            }

            design.components.forEachIndexed { idx, c ->
                when (c.kind) {
                    CircuitPartKind.RESISTOR -> stampRes(c.nodeA, c.nodeB, 1.0 / max(0.1, c.valueNumeric.toDouble()))
                    CircuitPartKind.MOTOR_INDUCTIVE -> stampRes(c.nodeA, c.nodeB, 1.0 / max(1.0, c.valueNumeric.toDouble()))
                    CircuitPartKind.INDUCTOR -> stampRes(c.nodeA, c.nodeB, 1.0 / 0.25)
                    CircuitPartKind.CAPACITOR -> stampRes(c.nodeA, c.nodeB, 1e-7)
                    CircuitPartKind.LED_INDICATOR, CircuitPartKind.DIODE_SCHOTTKY -> {
                        val vf = max(0.2, c.valueNumeric.toDouble())
                        val va = nodeIdx[c.nodeA]?.let { vSol[it] } ?: 0.0
                        val vb = nodeIdx[c.nodeB]?.let { vSol[it] } ?: 0.0
                        if (va - vb > vf * 0.7 || diodeOn[idx]) {
                            diodeOn[idx] = (va - vb >= vf - 0.15) || !diodeOn[idx]
                        }
                        if (diodeOn[idx]) {
                            val rOn = if (c.kind == CircuitPartKind.LED_INDICATOR) 12.0 else 1.5
                            val g = 1.0 / rOn
                            stampRes(c.nodeA, c.nodeB, g)
                            stampI(c.nodeA, c.nodeB, -vf * g)
                        } else {
                            stampRes(c.nodeA, c.nodeB, 1e-7)
                        }
                    }
                    else -> Unit
                }
            }
            vSrcs.forEachIndexed { k, vs ->
                val row = nN + k
                val ia = nodeIdx[vs.nodeA]; val ib = nodeIdx[vs.nodeB]
                if (ia != null) { gMat[ia][row] += 1.0; gMat[row][ia] += 1.0 }
                if (ib != null) { gMat[ib][row] -= 1.0; gMat[row][ib] -= 1.0 }
                rhs[row] = vs.valueNumeric.toDouble()
            }
            ldos.forEachIndexed { k, u ->
                val row = nN + vSrcs.size + k
                val vin = nodeIdx[u.nodeA]?.let { vSol[it] } ?: u.valueNumeric.toDouble() + 1.0
                val targetV = if (vin >= u.valueNumeric + 0.25) u.valueNumeric.toDouble() else max(0.0, vin - 0.35)
                val io = nodeIdx[u.nodeC]
                if (io != null) { gMat[io][row] += 1.0; gMat[row][io] += 1.0 }
                rhs[row] = targetV
            }
            vSol = gaussianSolve(gMat, rhs)
        }

        val vMap = LinkedHashMap<String, Float>()
        vMap["GND"] = 0f
        nodeList.forEachIndexed { i, name -> vMap[name] = vSol[i].toFloat() }
        val iMap = LinkedHashMap<String, Float>()
        val pMap = LinkedHashMap<String, Float>()
        var totalRailMa = 0f

        design.components.forEachIndexed { idx, c ->
            val va = vMap[c.nodeA] ?: 0f
            val vb = vMap[c.nodeB] ?: 0f
            val vd = va - vb
            val iMa = when (c.kind) {
                CircuitPartKind.RESISTOR -> (vd / max(0.1f, c.valueNumeric)) * 1000f
                CircuitPartKind.MOTOR_INDUCTIVE -> (vd / max(1f, c.valueNumeric)) * 1000f
                CircuitPartKind.LED_INDICATOR -> if (diodeOn[idx] && vd > c.valueNumeric) ((vd - c.valueNumeric) / 12f) * 1000f else 0f
                CircuitPartKind.DIODE_SCHOTTKY -> if (diodeOn[idx] && vd > c.valueNumeric) ((vd - c.valueNumeric) / 1.5f) * 1000f else 0f
                else -> 0f
            }
            if (c.kind in setOf(CircuitPartKind.RESISTOR, CircuitPartKind.MOTOR_INDUCTIVE, CircuitPartKind.LED_INDICATOR, CircuitPartKind.DIODE_SCHOTTKY)) {
                iMap[c.refDes] = iMa
                pMap[c.refDes] = abs(vd * iMa)
            }
        }
        vSrcs.forEachIndexed { k, vs ->
            val iMa = abs(vSol[nN + k] * 1000.0).toFloat()
            iMap[vs.refDes] = iMa
            pMap[vs.refDes] = iMa * vs.valueNumeric
            totalRailMa += iMa
        }
        ldos.forEachIndexed { k, u ->
            val iMa = abs(vSol[nN + vSrcs.size + k] * 1000.0).toFloat()
            iMap[u.refDes] = iMa
            val drop = max(0f, (vMap[u.nodeA] ?: 0f) - (vMap[u.nodeC] ?: 0f))
            pMap[u.refDes] = iMa * drop
            totalRailMa += iMa
        }

        // IPC-2221 external layer trace width (1 oz Cu -> area = (I / (0.048 * dT^0.44))^(1/0.725) mils^2)
        val iEffA = max(0.25, totalRailMa / 1000.0)
        val areaMil2 = (iEffA / (0.048 * 10.0.pow(0.44))).pow(1.0 / 0.725)
        val traceWidthMm = ((areaMil2 / (design.copperOz * 1.378)) * 0.0254).toFloat().coerceAtLeast(0.25f)

        val rFirst = design.components.firstOrNull { it.kind == CircuitPartKind.RESISTOR }
        val cFirst = design.components.firstOrNull { it.kind == CircuitPartKind.CAPACITOR }
        val rcFc = if (rFirst != null && cFirst != null && rFirst.valueNumeric > 0f && cFirst.valueNumeric > 0f) {
            (1.0 / (2.0 * PI * rFirst.valueNumeric * cFirst.valueNumeric)).toFloat()
        } else null

        // ERC / DFM checks
        val violations = ArrayList<String>()
        if (totalRailMa > 3500f) violations.add("Rail short / excessive draw: ${totalRailMa.roundToInt()} mA > 3500 mA limit.")
        for (c in design.components) {
            if (c.kind == CircuitPartKind.LED_INDICATOR) {
                val iLed = abs(iMap[c.refDes] ?: 0f)
                if (iLed > 25f) violations.add("LED overcurrent on ${c.refDes}: ${"%.1f".format(Locale.US, iLed)} mA > 25 mA max (increase series resistor).")
            }
            if (c.kind == CircuitPartKind.RESISTOR) {
                val pMw = pMap[c.refDes] ?: 0f
                val maxMw = c.powerOrVoltRating * 1000f
                if (pMw > maxMw * 0.6f) violations.add("Resistor derating breach on ${c.refDes}: ${"%.1f".format(Locale.US, pMw)} mW > 60% of ${maxMw.roundToInt()} mW rating.")
            }
            if (c.kind == CircuitPartKind.MOTOR_INDUCTIVE) {
                val hasFlyback = design.components.any { d ->
                    d.kind == CircuitPartKind.DIODE_SCHOTTKY &&
                        setOf(d.nodeA, d.nodeB) == setOf(c.nodeA, c.nodeB)
                }
                if (!hasFlyback) violations.add("Inductive load ${c.refDes} (${c.nodeA}↔${c.nodeB}) missing parallel flyback Schottky diode!")
            }
            if (c.kind == CircuitPartKind.MCU_HEADER && c.valueNumeric <= 3.6f) {
                val vPin = vMap[c.nodeA] ?: 0f
                if (vPin > 3.9f) violations.add("5V→3.3V logic violation at ${c.refDes} (${c.nodeA}=${"%.2f".format(Locale.US, vPin)} V).")
                if (c.nodeB.contains("I2C") || c.nodeC.contains("I2C")) {
                    val hasPu = design.components.any { it.kind == CircuitPartKind.RESISTOR && (it.nodeB == c.nodeB || it.nodeA == c.nodeB) }
                    if (!hasPu) violations.add("I²C header ${c.refDes} missing pull-up resistor on ${c.nodeB}.")
                }
            }
        }

        val callouts = listOf(
            "① Laminate & Stackup: FR-4 1.6 mm ±10%, Tg150, ${design.layerCount}-Layer, ${design.copperOz} oz Cu, LPI mask, ENIG finish.",
            "② Soldering Spec: IPC-A-610 Class 2 RoHS reflow (peak 245°C) / lead-free hand-solder inspection.",
            "③ Polarity & Pin-1: Verify cathode bands & Pin-1 silkscreen dots on all D*, LED*, U*, and polarized C* parts.",
            "④ Power Trace Width: Minimum ${"%.2f".format(Locale.US, traceWidthMm)} mm outer-layer power copper per IPC-2221 (+10°C rise, ${"%.0f".format(Locale.US, totalRailMa)} mA).",
            "⑤ Transient Protection: Place flyback Schottky / TVS diode < 8 mm from inductive load or OBD/power inlet.",
            "⑥ Mounting Holes: Ø3.2 mm M3 NPTH, 6.5 mm keep-out annulus, torque ≤ 0.6 N·m with nylon/FR-4 isolation washer.",
            "⑦ Bench Bring-Up Test Points: Measure TP* rails with current-limited PSU before plugging in MCU/Android host.",
            "⑧ Field Protection: Apply silicone conformal coat & strain-relief zip-tie anchor on off-board harnesses.",
        )
        return CircuitSolveReport(
            boardId = design.id,
            nodeVoltages = vMap,
            branchCurrentsMa = iMap,
            componentPowerMw = pMap,
            totalRailCurrentMa = totalRailMa,
            ipc2221TraceWidthMm = traceWidthMm,
            rcFilterCornerHz = rcFc,
            ercPassed = violations.isEmpty(),
            ercViolations = violations,
            callouts = callouts,
        ).also { activeDesign = design; lastSolveReport = it }
    }

    fun build3dPcbAssembly(design: CircuitBoardDesign): SenviaCabGenerativeAssemblyDesigner.CabGeneratedAssembly {
        val brief = SenviaCabGenerativeAssemblyDesigner.CabDesignBrief(
            ideaTitle = "${design.id}_3D_PCB",
            archetypeId = "sealed_sensor_node",
            problemStatement = "3D mechanical enclosure envelope for ${design.title} (${design.widthMm.roundToInt()}×${design.heightMm.roundToInt()} mm PCB).",
            movingParts = false, hasElectronics = true, sealedOrOptical = false, includeAssemblyJig = false,
            envelopeMm = max(design.widthMm, design.heightMm),
        )
        val specs = ArrayList<SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec>()
        val halfW = design.widthMm * 0.5f
        val halfH = design.heightMm * 0.5f
        val norm = max(halfW, halfH).coerceAtLeast(10f)
        specs.add(
            SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
                "PCB-001", "FR4_Board", "PCB > Substrate", "1.6mm 2-layer FR-4", "mat:gfrp",
                "CNC Rout + ENIG", "1.6±0.16 mm", Triple(0f, 0f, 0f), Triple(0f, -0.1f, 0f),
                Triple(halfW / norm, 0.045f, halfH / norm),
            ) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CUBE) },
        )
        val traceSegs = SenviaCircuitProcessFlowRenderer.routeNetTraces(design, lastSolveReport)
        traceSegs.forEachIndexed { ti, seg ->
            val x0 = ((seg.x0Mm - halfW) / norm).coerceIn(-0.92f, 0.92f)
            val z0 = ((seg.y0Mm - halfH) / norm).coerceIn(-0.92f, 0.92f)
            val x1 = ((seg.x1Mm - halfW) / norm).coerceIn(-0.92f, 0.92f)
            val z1 = ((seg.y1Mm - halfH) / norm).coerceIn(-0.92f, 0.92f)
            val mx = (x0 + x1) * 0.5f
            val mz = (z0 + z1) * 0.5f
            val hw = (abs(x1 - x0) * 0.5f).coerceAtLeast(0.014f)
            val hd = (abs(z1 - z0) * 0.5f).coerceAtLeast(0.014f)
            val ribbonW = (seg.widthMm / norm).coerceAtLeast(0.014f)
            specs.add(
                SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
                    "TRC-${ti + 1}", "Trace_${seg.netName}_${ti + 1}", "PCB > Copper > ${seg.domain.label}",
                    "Routed ${seg.netName} copper ribbon (${"%.2f".format(Locale.US, seg.widthMm)} mm)", "mat:cu110",
                    "1oz Cu Etch + Mask", "IPC-2221 +10°C",
                    Triple(mx, 0.048f, z0), Triple(mx, 0.09f, z0), Triple(hw, 0.012f, ribbonW),
                ) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CUBE) },
            )
            specs.add(
                SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
                    "TRC-${ti + 1}V", "Trace_${seg.netName}_V${ti + 1}", "PCB > Copper > ${seg.domain.label}",
                    "Routed ${seg.netName} vertical run", "mat:cu110",
                    "1oz Cu Etch + Mask", "IPC-2221 +10°C",
                    Triple(x1, 0.048f, mz), Triple(x1, 0.09f, mz), Triple(ribbonW, 0.012f, hd),
                ) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CUBE) },
            )
        }
        design.components.forEachIndexed { i, c ->
            val nx = ((c.xMm - halfW) / norm).coerceIn(-0.92f, 0.92f)
            val nz = ((c.yMm - halfH) / norm).coerceIn(-0.92f, 0.92f)
            val mat: String
            val prim: CadStandardPrimitive
            val sc: Triple<Float, Float, Float>
            val py: Float
            when (c.kind) {
                CircuitPartKind.MOUNTING_HOLE_M3 -> {
                    mat = "mat:304"; prim = CadStandardPrimitive.HOLLOW_TUBE; sc = Triple(0.055f, 0.06f, 0.055f); py = 0.01f
                }
                CircuitPartKind.LDO_REGULATOR, CircuitPartKind.OPAMP_GAIN -> {
                    mat = "mat:si"; prim = CadStandardPrimitive.CUBE; sc = Triple(0.095f, 0.055f, 0.075f); py = 0.08f
                }
                CircuitPartKind.VDC_SOURCE, CircuitPartKind.MCU_HEADER -> {
                    mat = "mat:c360"; prim = CadStandardPrimitive.CUBE; sc = Triple(0.085f, 0.095f, 0.085f); py = 0.11f
                }
                CircuitPartKind.TEST_POINT -> {
                    mat = "mat:c360"; prim = CadStandardPrimitive.CYLINDER; sc = Triple(0.045f, 0.025f, 0.045f); py = 0.055f
                }
                CircuitPartKind.LED_INDICATOR -> {
                    mat = "mat:boroglass"; prim = CadStandardPrimitive.CYLINDER; sc = Triple(0.055f, 0.065f, 0.055f); py = 0.085f
                }
                CircuitPartKind.MOTOR_INDUCTIVE, CircuitPartKind.INDUCTOR -> {
                    mat = "mat:cu110"; prim = CadStandardPrimitive.CYLINDER; sc = Triple(0.09f, 0.10f, 0.09f); py = 0.11f
                }
                CircuitPartKind.CAPACITOR -> {
                    mat = "mat:al2o3"; prim = CadStandardPrimitive.CUBE; sc = Triple(0.065f, 0.05f, 0.045f); py = 0.075f
                }
                CircuitPartKind.DIODE_SCHOTTKY, CircuitPartKind.NMOS_SWITCH -> {
                    mat = "mat:cfqi"; prim = CadStandardPrimitive.CUBE; sc = Triple(0.07f, 0.048f, 0.05f); py = 0.075f
                }
                CircuitPartKind.RESISTOR, CircuitPartKind.GND_REF -> {
                    mat = "mat:cu110"; prim = CadStandardPrimitive.CUBE; sc = Triple(0.06f, 0.038f, 0.04f); py = 0.068f
                }
            }
            val isHole = c.kind == CircuitPartKind.MOUNTING_HOLE_M3
            specs.add(
                SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
                    "CMP-${i + 1}", c.refDes, "PCB > Parts > ${c.kind.code}", "${c.valueLabel} (${c.footprint})",
                    mat, "SMT Pick&Place", if (isHole) "M3 0.6 N·m" else "IPC-A-610 Cl.2",
                    Triple(nx, py, nz),
                    Triple(nx * 0.25f, 0.22f, nz * 0.25f),
                    sc,
                ) { SenviaWavefrontObjIo.buildStandardPrimitive(prim) },
            )
        }
        return SenviaCabGenerativeAssemblyDesigner.synthesizeAssembly(brief, explode01 = 0.02f, customSpecs = specs, revisionTag = "Rev A (PCB)")
    }

    fun exportManufacturingCalloutPackage(context: Context, design: CircuitBoardDesign): File {
        val solve = solveCircuitAndAuditErc(design)
        val dir = runCatching {
            File(AndroidWorkspaceStorage(context).sharedRoot(), "CAD/Circuits/${design.id}").apply { mkdirs() }
        }.getOrElse {
            File(context.applicationContext.filesDir, "cad_circuits/${design.id}").apply { mkdirs() }
        }
        val bomCsv = buildString {
            appendLine("RefDes,Kind,Value,Footprint,NodeA,NodeB,NodeC,Callout")
            for (c in design.components) appendLine("${c.refDes},${c.kind.name},\"${c.valueLabel}\",${c.footprint},${c.nodeA},${c.nodeB},${c.nodeC},${c.calloutNumber}")
        }
        val cplCsv = buildString {
            appendLine("Designator,MidX_mm,MidY_mm,Rotation_deg,Layer")
            for (c in design.components) appendLine(String.format(Locale.US, "%s,%.2f,%.2f,%.1f,Top", c.refDes, c.xMm, c.yMm, c.rotDeg))
        }
        val netlist = buildString {
            appendLine("* SenviaOS Netlist — ${design.title}")
            for (c in design.components) appendLine("${c.refDes} ${c.nodeA} ${c.nodeB}${if (c.nodeC.isNotBlank()) " ${c.nodeC}" else ""} ${c.valueLabel}")
        }
        val mdFile = File(dir, "${design.id}_manufacturing_callouts.md")
        mdFile.writeText(solve.formatReportText(), StandardCharsets.UTF_8)
        File(dir, "${design.id}_bom.csv").writeText(bomCsv, StandardCharsets.UTF_8)
        File(dir, "${design.id}_pick_and_place_cpl.csv").writeText(cplCsv, StandardCharsets.UTF_8)
        File(dir, "${design.id}_netlist.net").writeText(netlist, StandardCharsets.UTF_8)

        runCatching {
            val bmp = Bitmap.createBitmap(720, 480, Bitmap.Config.ARGB_8888)
            val cv = CircuitCalloutCanvasView(context).apply {
                board = design; solveReport = solve; pcbMode = true
                layout(0, 0, 720, 480)
                draw(Canvas(bmp))
            }
            val pngFile = File(dir, "${design.id}_callout_sheet.png")
            FileOutputStream(pngFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
            bmp.recycle()
            cv.board = design
        }
        return mdFile
    }

    @Volatile var pendingViewMode: SenviaCircuitProcessFlowRenderer.CircuitViewMode = SenviaCircuitProcessFlowRenderer.CircuitViewMode.PCB_TRACES
    @Volatile var pendingSelectedRefDes: String? = null
    @Volatile var pendingSelectedNet: String? = null

    class CircuitCalloutCanvasView(context: Context) : View(context) {
        var board: CircuitBoardDesign = activeDesign
        var solveReport: CircuitSolveReport? = null
        var viewMode: SenviaCircuitProcessFlowRenderer.CircuitViewMode = pendingViewMode
        var zoomLevel: Float = 1.0f
        var selectedRefDes: String? = pendingSelectedRefDes
        var selectedNet: String? = pendingSelectedNet
        var onSelectionChanged: ((String?, String?) -> Unit)? = null
        var pcbMode: Boolean
            get() = viewMode == SenviaCircuitProcessFlowRenderer.CircuitViewMode.PCB_TRACES
            set(value) {
                viewMode = if (value) SenviaCircuitProcessFlowRenderer.CircuitViewMode.PCB_TRACES
                else SenviaCircuitProcessFlowRenderer.CircuitViewMode.SCHEMATIC_FLOW
            }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat().coerceAtLeast(100f)
            val h = height.toFloat().coerceAtLeast(100f)
            SenviaCircuitProcessFlowRenderer.drawCircuitProcessCanvas(
                canvas = canvas, w = w, h = h, design = board, solve = solveReport,
                viewMode = viewMode, zoom = zoomLevel,
                selectedRefDes = selectedRefDes, selectedNet = selectedNet,
            )
        }

        override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
            if (event.actionMasked == android.view.MotionEvent.ACTION_UP) {
                val (ref, net) = SenviaCircuitProcessFlowRenderer.hitTestComponentOrNet(
                    board, solveReport, width.toFloat().coerceAtLeast(100f), height.toFloat().coerceAtLeast(100f),
                    event.x, event.y, zoomLevel,
                )
                selectedRefDes = ref
                selectedNet = net
                pendingSelectedRefDes = ref
                pendingSelectedNet = net
                onSelectionChanged?.invoke(ref, net)
                invalidate()
                return true
            }
            return true
        }
    }

    fun showCircuitLabDialog(
        activity: Activity,
        tf: Typeface,
        onBuild3dPcbInCad: (SenviaCabGenerativeAssemblyDesigner.CabGeneratedAssembly) -> Unit = {},
    ) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        var tplIdx = TEMPLATE_OPTIONS.indexOfFirst { it.first == activeDesign.id }.coerceAtLeast(0)
        var design = activeDesign
        val cv = CircuitCalloutCanvasView(activity).apply {
            viewMode = pendingViewMode
            selectedRefDes = pendingSelectedRefDes
            selectedNet = pendingSelectedNet
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (275 * d).roundToInt())
        }
        val inspectTv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE; textSize = 8.4f; setTextColor(0xFFFDE047.toInt())
            background = SenviaUiChrome.roundedPanel(0xFF0A1D24.toInt(), SenviaUiChrome.BORDER_TEAL, 8f * d, 1)
            setPadding((8 * d).roundToInt(), (5 * d).roundToInt(), (8 * d).roundToInt(), (5 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (5 * d).roundToInt()
            }
        }
        val reportTv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE; textSize = 8.4f; setTextColor(SenviaUiChrome.TEXT_ICE)
            setTextIsSelectable(true)
            setPadding(0, (6 * d).roundToInt(), 0, (4 * d).roundToInt())
        }

        fun refreshInspect() {
            inspectTv.text = SenviaCircuitProcessFlowRenderer.formatInspectionBanner(
                design, cv.solveReport, cv.selectedRefDes, cv.selectedNet,
            )
        }
        fun refresh() {
            val sr = solveCircuitAndAuditErc(design)
            activeDesign = design
            cv.board = design
            cv.solveReport = sr
            cv.invalidate()
            refreshInspect()
            reportTv.text = sr.formatReportText()
            reportTv.setTextColor(if (sr.ercPassed) SenviaUiChrome.TEXT_ICE else 0xFFFCD34D.toInt())
        }
        cv.onSelectionChanged = { _, _ -> refreshInspect() }

        val btnScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val modeButtons = ArrayList<Pair<SenviaCircuitProcessFlowRenderer.CircuitViewMode, Button>>()
        fun updateModeStyle() {
            for ((m, b) in modeButtons) {
                val act = cv.viewMode == m
                b.setTextColor(if (act) 0xFFFDE047.toInt() else SenviaUiChrome.TEXT_ICE)
            }
        }
        for (m in SenviaCircuitProcessFlowRenderer.CircuitViewMode.values()) {
            val b = Button(activity).apply {
                text = m.label; typeface = tf; textSize = 8.4f; isAllCaps = false
                setOnClickListener {
                    cv.viewMode = m
                    pendingViewMode = m
                    updateModeStyle()
                    cv.invalidate()
                }
            }
            modeButtons.add(m to b)
            btnRow.addView(b)
        }
        updateModeStyle()
        btnRow.addView(Button(activity).apply {
            text = "Zoom 1×"; typeface = tf; textSize = 8.4f; isAllCaps = false
            setOnClickListener {
                cv.zoomLevel = when {
                    cv.zoomLevel < 1.3f -> 1.6f
                    cv.zoomLevel < 2.0f -> 2.3f
                    else -> 1.0f
                }
                text = "Zoom ${"%.1f".format(Locale.US, cv.zoomLevel)}×"
                cv.invalidate()
            }
        })
        btnRow.addView(Button(activity).apply {
            text = "Template ↻"; typeface = tf; textSize = 8.4f; isAllCaps = false
            setOnClickListener {
                tplIdx = (tplIdx + 1) % TEMPLATE_OPTIONS.size
                design = loadTemplate(TEMPLATE_OPTIONS[tplIdx].first)
                cv.selectedRefDes = null; cv.selectedNet = null
                refresh()
            }
        })
        btnRow.addView(Button(activity).apply {
            text = "ERC Fault"; typeface = tf; textSize = 8.4f; isAllCaps = false
            setOnClickListener { design = injectDemoFault(design); refresh() }
        })
        btnRow.addView(Button(activity).apply {
            text = "Reset"; typeface = tf; textSize = 8.4f; isAllCaps = false
            setOnClickListener { design = loadTemplate(TEMPLATE_OPTIONS[tplIdx].first); refresh() }
        })
        btnScroll.addView(btnRow)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF061318.toInt())
            val p = (10 * d).roundToInt(); setPadding(p, p, p, p)
            addView(btnScroll)
            addView(cv)
            addView(inspectTv)
            addView(ScrollView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (200 * d).roundToInt())
                addView(reportTv)
            })
        }
        refresh()

        AlertDialog.Builder(activity)
            .setTitle("⚡ Circuit Process Flow & Manufacturing Callouts")
            .setView(root)
            .setPositiveButton("Export Callout Pkg") { _, _ ->
                val md = exportManufacturingCalloutPackage(activity, design)
                Toast.makeText(activity, "Exported BOM/CPL/Netlist/Callouts/PNG → ${md.parent}", Toast.LENGTH_LONG).show()
            }
            .setNeutralButton("Send 3D PCB → CAD") { _, _ ->
                val pcbAsm = build3dPcbAssembly(design)
                onBuild3dPcbInCad(pcbAsm)
                Toast.makeText(activity, "Staged 3D PCB (${pcbAsm.components.size} parts incl. Cu traces) in CAD Studio", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }
}
