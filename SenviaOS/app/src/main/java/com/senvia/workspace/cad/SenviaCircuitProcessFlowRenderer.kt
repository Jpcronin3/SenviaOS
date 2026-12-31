package com.senvia.workspace.cad

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Process-engineering circuit visualizer & MST orthogonal/45-degree router for
 * [SenviaCircuitDesignAndCalloutLab]. Replaces overlapping O(N^2) lines with clean
 * color-coded domain traces, solder-mask halos, directional current chevrons, GND via
 * bars, real IEEE schematic symbols, physical PCB footprints, process-stage columns,
 * and interactive tap-to-inspect selection.
 */
object SenviaCircuitProcessFlowRenderer {

    enum class CircuitViewMode(val id: String, val label: String) {
        PCB_TRACES("pcb", "PCB Traces"),
        SCHEMATIC_FLOW("schematic", "Schematic"),
        PROCESS_FLOW("process", "Process Flow");

        fun next(): CircuitViewMode = values()[(ordinal + 1) % values().size]

        companion object {
            fun fromId(raw: String?): CircuitViewMode = when (raw?.trim()?.lowercase(Locale.US)) {
                "schematic", "schem", "sch" -> SCHEMATIC_FLOW
                "process", "flow", "proc" -> PROCESS_FLOW
                else -> PCB_TRACES
            }
        }
    }

    enum class CircuitNetDomain(val label: String, val colorArgb: Int) {
        POWER_IN("PWR", 0xFFF97316.toInt()),
        REGULATED("3V3", 0xFFFACC15.toInt()),
        SIGNAL_LOAD("SIG", 0xFF22D3EE.toInt()),
        DIGITAL_BUS("BUS", 0xFF34D399.toInt()),
        GROUND("GND", 0xFF94A3B8.toInt()),
    }

    data class PinAnchorMm(
        val refDes: String,
        val netName: String,
        val pinLabel: String,
        val xMm: Float,
        val yMm: Float,
    )

    data class RoutedTraceSegment(
        val netName: String,
        val domain: CircuitNetDomain,
        val x0Mm: Float,
        val y0Mm: Float,
        val x1Mm: Float,
        val y1Mm: Float,
        val viaXMm: Float?,
        val viaYMm: Float?,
        val widthMm: Float,
        val highToLowForward: Boolean,
        val currentMa: Float,
        val laneOffsetMm: Float,
    )

    fun classifyNet(netName: String): CircuitNetDomain = when {
        netName.equals("GND", ignoreCase = true) -> CircuitNetDomain.GROUND
        netName.equals("V3V3", ignoreCase = true) || netName.contains("3V3", ignoreCase = true) -> CircuitNetDomain.REGULATED
        netName in setOf("VBUS", "VBAT", "VPROT", "V5") -> CircuitNetDomain.POWER_IN
        netName.startsWith("I2C", ignoreCase = true) || netName.startsWith("CAN", ignoreCase = true) -> CircuitNetDomain.DIGITAL_BUS
        else -> CircuitNetDomain.SIGNAL_LOAD
    }

    fun processStageOf(c: SenviaCircuitDesignAndCalloutLab.CircuitComponent): Pair<Int, String> = when (c.kind) {
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.VDC_SOURCE,
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.DIODE_SCHOTTKY,
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.GND_REF -> 1 to "1. POWER IN & PROTECT"
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.LDO_REGULATOR,
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.CAPACITOR,
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.INDUCTOR -> 2 to "2. REGULATE & FILTER"
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.RESISTOR,
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.LED_INDICATOR,
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.NMOS_SWITCH,
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.OPAMP_GAIN,
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.MCU_HEADER,
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.MOTOR_INDUCTIVE -> 3 to "3. DRIVE & BUS LOGIC"
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.TEST_POINT,
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.MOUNTING_HOLE_M3 -> 4 to "4. TEST & MOUNT"
    }

    private fun stageOrderWeight(kind: SenviaCircuitDesignAndCalloutLab.CircuitPartKind): Int = when (kind) {
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.VDC_SOURCE -> 0
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.DIODE_SCHOTTKY -> 1
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.LDO_REGULATOR -> 2
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.CAPACITOR,
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.INDUCTOR -> 3
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.RESISTOR -> 4
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.OPAMP_GAIN,
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.NMOS_SWITCH -> 5
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.LED_INDICATOR,
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.MOTOR_INDUCTIVE,
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.MCU_HEADER -> 6
        SenviaCircuitDesignAndCalloutLab.CircuitPartKind.TEST_POINT -> 7
        else -> 8
    }

    fun componentPinsMm(c: SenviaCircuitDesignAndCalloutLab.CircuitComponent): List<PinAnchorMm> {
        val kind = SenviaCircuitDesignAndCalloutLab.CircuitPartKind::class
        return when (c.kind) {
            SenviaCircuitDesignAndCalloutLab.CircuitPartKind.MOUNTING_HOLE_M3 -> emptyList()
            SenviaCircuitDesignAndCalloutLab.CircuitPartKind.TEST_POINT -> listOf(
                PinAnchorMm(c.refDes, c.nodeA, "TP", c.xMm, c.yMm),
            )
            SenviaCircuitDesignAndCalloutLab.CircuitPartKind.LDO_REGULATOR -> listOf(
                PinAnchorMm(c.refDes, c.nodeA, "IN", c.xMm - 3.0f, c.yMm - 1.4f),
                PinAnchorMm(c.refDes, c.nodeB, "GND", c.xMm, c.yMm + 2.6f),
                PinAnchorMm(c.refDes, c.nodeC, "OUT", c.xMm + 3.0f, c.yMm - 1.4f),
            )
            SenviaCircuitDesignAndCalloutLab.CircuitPartKind.OPAMP_GAIN -> listOf(
                PinAnchorMm(c.refDes, c.nodeA, "V+", c.xMm - 3.0f, c.yMm - 1.5f),
                PinAnchorMm(c.refDes, c.nodeB, "GND", c.xMm, c.yMm + 2.5f),
                PinAnchorMm(c.refDes, c.nodeC, "IN", c.xMm + 3.0f, c.yMm - 1.5f),
            )
            SenviaCircuitDesignAndCalloutLab.CircuitPartKind.MCU_HEADER -> listOf(
                PinAnchorMm(c.refDes, c.nodeA, "3V3", c.xMm - 3.0f, c.yMm - 1.6f),
                PinAnchorMm(c.refDes, c.nodeB, "SDA", c.xMm, c.yMm + 2.5f),
                PinAnchorMm(c.refDes, c.nodeC, "SCL", c.xMm + 3.0f, c.yMm - 1.6f),
            )
            SenviaCircuitDesignAndCalloutLab.CircuitPartKind.VDC_SOURCE -> listOf(
                PinAnchorMm(c.refDes, c.nodeA, "+", c.xMm + 2.8f, c.yMm - 1.0f),
                PinAnchorMm(c.refDes, c.nodeB, "-", c.xMm - 2.8f, c.yMm + 1.0f),
            )
            else -> {
                val out = ArrayList<PinAnchorMm>(3)
                if (c.nodeA.isNotBlank() && c.nodeA != "NC") out.add(PinAnchorMm(c.refDes, c.nodeA, "1", c.xMm - 2.8f, c.yMm))
                if (c.nodeB.isNotBlank() && c.nodeB != "NC") out.add(PinAnchorMm(c.refDes, c.nodeB, "2", c.xMm + 2.8f, c.yMm))
                if (c.nodeC.isNotBlank() && c.nodeC != "NC") out.add(PinAnchorMm(c.refDes, c.nodeC, "3", c.xMm, c.yMm + 2.4f))
                out
            }
        }.also { @Suppress("UNUSED_EXPRESSION") kind }
    }

    /**
     * Routes every non-GND, non-NC net as a clean Prim Minimum Spanning Tree over Manhattan
     * distance so `k` connected pads produce exactly `k - 1` non-redundant copper trace runs.
     */
    fun routeNetTraces(
        design: SenviaCircuitDesignAndCalloutLab.CircuitBoardDesign,
        solve: SenviaCircuitDesignAndCalloutLab.CircuitSolveReport?,
    ): List<RoutedTraceSegment> {
        val byNet = LinkedHashMap<String, MutableList<PinAnchorMm>>()
        val compByRef = design.components.associateBy { it.refDes }
        for (c in design.components) {
            for (pin in componentPinsMm(c)) {
                val net = pin.netName.trim()
                if (net.isEmpty() || net == "NC" || net == "GND") continue
                byNet.getOrPut(net) { ArrayList() }.add(pin)
            }
        }
        val segments = ArrayList<RoutedTraceSegment>()
        var netIdx = 0
        for ((netName, anchors) in byNet) {
            if (anchors.size < 2) {
                netIdx++
                continue
            }
            val domain = classifyNet(netName)
            val laneOffsetMm = ((netIdx % 5) - 2) * 1.15f
            val baseIpc = solve?.ipc2221TraceWidthMm ?: 0.35f
            val widthMm = when (domain) {
                CircuitNetDomain.POWER_IN -> max(0.55f, baseIpc)
                CircuitNetDomain.REGULATED -> max(0.45f, baseIpc * 0.85f)
                else -> 0.28f
            }
            // Prim's MST seeded from the highest-priority source pin
            val sorted = anchors.sortedWith(
                compareBy<PinAnchorMm> { stageOrderWeight(compByRef[it.refDes]?.kind ?: SenviaCircuitDesignAndCalloutLab.CircuitPartKind.TEST_POINT) }
                    .thenBy { it.xMm }
                    .thenBy { it.yMm },
            )
            val visited = BooleanArray(sorted.size)
            visited[0] = true
            repeat(sorted.size - 1) {
                var bestU = -1
                var bestV = -1
                var bestDist = Float.MAX_VALUE
                for (u in sorted.indices) {
                    if (!visited[u]) continue
                    for (v in sorted.indices) {
                        if (visited[v]) continue
                        val d = abs(sorted[u].xMm - sorted[v].xMm) + abs(sorted[u].yMm - sorted[v].yMm)
                        if (d < bestDist) {
                            bestDist = d
                            bestU = u
                            bestV = v
                        }
                    }
                }
                if (bestU >= 0 && bestV >= 0) {
                    visited[bestV] = true
                    val a = sorted[bestU]
                    val b = sorted[bestV]
                    val aRank = stageOrderWeight(compByRef[a.refDes]?.kind ?: SenviaCircuitDesignAndCalloutLab.CircuitPartKind.TEST_POINT)
                    val bRank = stageOrderWeight(compByRef[b.refDes]?.kind ?: SenviaCircuitDesignAndCalloutLab.CircuitPartKind.TEST_POINT)
                    val curMa = max(
                        abs(solve?.branchCurrentsMa?.get(a.refDes) ?: 0f),
                        abs(solve?.branchCurrentsMa?.get(b.refDes) ?: 0f),
                    )
                    val viaNeeded = abs(a.yMm - b.yMm) > 10f && domain == CircuitNetDomain.SIGNAL_LOAD
                    segments.add(
                        RoutedTraceSegment(
                            netName = netName,
                            domain = domain,
                            x0Mm = a.xMm,
                            y0Mm = a.yMm,
                            x1Mm = b.xMm,
                            y1Mm = b.yMm,
                            viaXMm = if (viaNeeded) (a.xMm + b.xMm) * 0.5f else null,
                            viaYMm = if (viaNeeded) (a.yMm + b.yMm) * 0.5f else null,
                            widthMm = widthMm,
                            highToLowForward = aRank <= bRank,
                            currentMa = curMa,
                            laneOffsetMm = laneOffsetMm,
                        ),
                    )
                }
            }
            netIdx++
        }
        return segments
    }

    private fun computeViewportTransform(
        w: Float,
        h: Float,
        design: SenviaCircuitDesignAndCalloutLab.CircuitBoardDesign,
        zoom: Float,
    ): FloatArray {
        val topHud = 30f
        val botLegend = 30f
        val pad = 28f
        val availW = (w - pad * 2f).coerceAtLeast(40f)
        val availH = (h - topHud - botLegend - 12f).coerceAtLeast(40f)
        val baseScale = min(availW / design.widthMm, availH / design.heightMm)
        val scale = baseScale * zoom.coerceIn(1.0f, 2.6f)
        val ox = (w - design.widthMm * scale) * 0.5f
        val oy = topHud + (availH - design.heightMm * scale) * 0.5f + 4f
        return floatArrayOf(scale, ox, oy, topHud, botLegend)
    }

    private fun buildChamferedPath(
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        lanePx: Float,
        outMid: FloatArray,
    ): Path {
        val p = Path()
        val dy = y1 - y0
        val midX = (x0 + x1) * 0.5f + lanePx
        val ch = min(min(abs(dy) * 0.35f, abs(midX - x0) * 0.45f), abs(x1 - midX) * 0.45f).coerceAtMost(14f)
        p.moveTo(x0, y0)
        if (abs(dy) < 2f || ch < 1.5f) {
            p.lineTo(midX, y0)
            p.lineTo(midX, y1)
            p.lineTo(x1, y1)
        } else {
            val sgnX1 = if (midX >= x0) 1f else -1f
            val sgnX2 = if (x1 >= midX) 1f else -1f
            val sgnY = if (dy >= 0f) 1f else -1f
            p.lineTo(midX - sgnX1 * ch, y0)
            p.lineTo(midX, y0 + sgnY * ch)
            p.lineTo(midX, y1 - sgnY * ch)
            p.lineTo(midX + sgnX2 * ch, y1)
            p.lineTo(x1, y1)
        }
        outMid[0] = midX
        outMid[1] = (y0 + y1) * 0.5f
        return p
    }

    private fun drawFlowChevron(canvas: Canvas, cx: Float, cy: Float, angleRad: Float, size: Float, paint: Paint) {
        val ca = cos(angleRad)
        val sa = sin(angleRad)
        val p = Path().apply {
            moveTo(cx + ca * size, cy + sa * size)
            lineTo(cx - ca * size * 0.8f - sa * size * 0.72f, cy - sa * size * 0.8f + ca * size * 0.72f)
            lineTo(cx - ca * size * 0.3f, cy - sa * size * 0.3f)
            lineTo(cx - ca * size * 0.8f + sa * size * 0.72f, cy - sa * size * 0.8f - ca * size * 0.72f)
            close()
        }
        canvas.drawPath(p, paint)
    }

    private fun withAlpha(argb: Int, alpha01: Float): Int {
        val a = (alpha01.coerceIn(0f, 1f) * 255f).roundToInt()
        return (argb and 0x00FFFFFF) or (a shl 24)
    }

    fun drawCircuitProcessCanvas(
        canvas: Canvas,
        w: Float,
        h: Float,
        design: SenviaCircuitDesignAndCalloutLab.CircuitBoardDesign,
        solve: SenviaCircuitDesignAndCalloutLab.CircuitSolveReport?,
        viewMode: CircuitViewMode,
        zoom: Float,
        selectedRefDes: String?,
        selectedNet: String?,
    ) {
        val tf = computeViewportTransform(w, h, design, zoom)
        val scale = tf[0]; val ox = tf[1]; val oy = tf[2]
        val bw = design.widthMm * scale
        val bh = design.heightMm * scale

        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
        val darkTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER; color = Color.BLACK }

        // Background
        canvas.drawColor(if (viewMode == CircuitViewMode.PCB_TRACES) 0xFF040D0B.toInt() else 0xFF06151E.toInt())

        // 1) Substrate / Process-Stage Columns / Blueprint Grid
        if (viewMode == CircuitViewMode.PCB_TRACES) {
            fill.color = 0xFF0A2E22.toInt()
            canvas.drawRoundRect(ox, oy, ox + bw, oy + bh, 12f, 12f, fill)
            // Subtle bottom GND copper pour hatch
            stroke.color = 0x1634D399; stroke.strokeWidth = 1f
            var hx = -bh; while (hx < bw) {
                canvas.drawLine(ox + max(0f, hx), oy + max(0f, -hx), ox + min(bw, hx + bh), oy + min(bh, bw - hx), stroke)
                hx += 18f
            }
            stroke.color = 0xFF34D399.toInt(); stroke.strokeWidth = 2.6f
            canvas.drawRoundRect(ox, oy, ox + bw, oy + bh, 12f, 12f, stroke)
            // Silkscreen mm ruler ticks along top & left edges
            stroke.color = 0x55E2E8F0; stroke.strokeWidth = 1f
            var mm = 0f; while (mm <= design.widthMm) {
                val tx = ox + mm * scale
                canvas.drawLine(tx, oy, tx, oy + if (mm.toInt() % 10 == 0) 9f else 5f, stroke)
                mm += 5f
            }
            var mmY = 0f; while (mmY <= design.heightMm) {
                val ty = oy + mmY * scale
                canvas.drawLine(ox, ty, ox + if (mmY.toInt() % 10 == 0) 9f else 5f, ty, stroke)
                mmY += 5f
            }
        } else if (viewMode == CircuitViewMode.PROCESS_FLOW) {
            val stageColors = intArrayOf(0x18F97316, 0x18FACC15, 0x1822D3EE, 0x1834D399)
            val stageTitles = arrayOf("1. IN / PROTECT", "2. REG / FILTER", "3. DRIVE / BUS", "4. TEST / MOUNT")
            val stageW = bw / 4f
            for (s in 0..3) {
                val sx = ox + s * stageW
                fill.color = stageColors[s]
                canvas.drawRoundRect(sx + 3f, oy, sx + stageW - 3f, oy + bh, 8f, 8f, fill)
                stroke.color = withAlpha(stageColors[s] or 0xFF000000.toInt(), 0.35f)
                stroke.strokeWidth = 1.2f
                canvas.drawRoundRect(sx + 3f, oy, sx + stageW - 3f, oy + bh, 8f, 8f, stroke)
                txt.textSize = 9.5f; txt.textAlign = Paint.Align.CENTER
                txt.color = withAlpha(stageColors[s] or 0xFF000000.toInt(), 0.92f)
                canvas.drawText(stageTitles[s], sx + stageW * 0.5f, oy + 13f, txt)
                if (s < 3) {
                    fill.color = 0x99FACC15.toInt()
                    drawFlowChevron(canvas, sx + stageW, oy + 9f, 0f, 6f, fill)
                }
            }
            txt.textAlign = Paint.Align.LEFT
        } else {
            stroke.color = 0x1E38BDF8; stroke.strokeWidth = 1f
            var gx = ox; while (gx <= ox + bw) { canvas.drawLine(gx, oy, gx, oy + bh, stroke); gx += 22f }
            var gy = oy; while (gy <= oy + bh) { canvas.drawLine(ox, gy, ox + bw, gy, stroke); gy += 22f }
            stroke.color = 0x4438BDF8; stroke.strokeWidth = 1.5f
            canvas.drawRect(ox, oy, ox + bw, oy + bh, stroke)
        }

        // 2) Routed MST Copper Traces + Solder-Mask Halos + Flow Chevrons + Voltage Pill Badges
        val traces = routeNetTraces(design, solve)
        val selComp = selectedRefDes?.let { r -> design.components.firstOrNull { it.refDes == r } }
        val activeNets: Set<String> = when {
            selectedNet != null -> setOf(selectedNet)
            selComp != null -> setOf(selComp.nodeA, selComp.nodeB, selComp.nodeC).filter { it.isNotBlank() && it != "NC" && it != "GND" }.toSet()
            else -> emptySet()
        }
        val midScratch = FloatArray(2)
        val badgedNets = HashSet<String>()

        for (seg in traces) {
            val isActive = activeNets.isEmpty() || seg.netName in activeNets
            val alpha = if (isActive) 0.95f else 0.24f
            val x0 = ox + seg.x0Mm * scale; val y0 = oy + seg.y0Mm * scale
            val x1 = ox + seg.x1Mm * scale; val y1 = oy + seg.y1Mm * scale
            val lanePx = seg.laneOffsetMm * scale * 0.55f
            val path = buildChamferedPath(x0, y0, x1, y1, lanePx, midScratch)
            val tracePx = (seg.widthMm * scale * 0.62f).coerceIn(2.6f, 8.0f)

            if (viewMode == CircuitViewMode.PCB_TRACES) {
                stroke.color = if (isActive) 0xCC041410.toInt() else 0x44041410
                stroke.strokeWidth = tracePx + 3.2f
                canvas.drawPath(path, stroke)
            }
            if (isActive && activeNets.isNotEmpty()) {
                stroke.color = withAlpha(seg.domain.colorArgb, 0.35f)
                stroke.strokeWidth = tracePx + 6.0f
                canvas.drawPath(path, stroke)
            }
            stroke.color = withAlpha(seg.domain.colorArgb, alpha)
            stroke.strokeWidth = tracePx
            canvas.drawPath(path, stroke)

            // Directional flow chevron along the vertical trunk or horizontal exit
            val flowAng = if (abs(y1 - y0) > 6f) {
                val vy = if (seg.highToLowForward) (y1 - y0) else (y0 - y1)
                if (vy >= 0f) Math.PI.toFloat() * 0.5f else -Math.PI.toFloat() * 0.5f
            } else {
                val vx = if (seg.highToLowForward) (x1 - x0) else (x0 - x1)
                if (vx >= 0f) 0f else Math.PI.toFloat()
            }
            fill.color = withAlpha(if (isActive) 0xFFFFFFFF.toInt() else seg.domain.colorArgb, if (isActive) 0.92f else 0.35f)
            drawFlowChevron(canvas, midScratch[0], midScratch[1], flowAng, max(5.2f, tracePx * 1.15f), fill)

            if (seg.viaXMm != null && seg.viaYMm != null) {
                val vx = ox + seg.viaXMm * scale; val vy = oy + seg.viaYMm * scale
                fill.color = withAlpha(0xFFD97706.toInt(), alpha)
                canvas.drawCircle(vx, vy, 5.2f, fill)
                fill.color = 0xFF040D0B.toInt()
                canvas.drawCircle(vx, vy, 2.3f, fill)
            }

            if (isActive && seg.netName !in badgedNets) {
                badgedNets.add(seg.netName)
                val vStr = solve?.nodeVoltages?.get(seg.netName)?.let { String.format(Locale.US, " %.2fV", it) }.orEmpty()
                val lbl = "${seg.netName}$vStr"
                txt.textSize = 9.0f
                val tw = txt.measureText(lbl) + 8f
                val bx = (midScratch[0] - tw * 0.5f).coerceIn(ox + 2f, ox + bw - tw - 2f)
                val by = (midScratch[1] - 18f).coerceIn(oy + 16f, oy + bh - 16f)
                fill.color = 0xDD061318.toInt()
                canvas.drawRoundRect(bx, by, bx + tw, by + 13f, 4f, 4f, fill)
                stroke.color = seg.domain.colorArgb; stroke.strokeWidth = 1f
                canvas.drawRoundRect(bx, by, bx + tw, by + 13f, 4f, 4f, stroke)
                txt.color = seg.domain.colorArgb
                canvas.drawText(lbl, bx + 4f, by + 10f, txt)
            }
        }

        // 3) GND stitched vias / return bars + Real Footprints or IEEE Schematic Symbols
        for (c in design.components) {
            val cx = ox + c.xMm * scale
            val cy = oy + c.yMm * scale
            val isSel = c.refDes == selectedRefDes
            val pins = componentPinsMm(c)
            for (pin in pins) {
                if (pin.netName == "GND") {
                    val px = ox + pin.xMm * scale
                    val py = oy + pin.yMm * scale
                    if (viewMode == CircuitViewMode.PCB_TRACES) {
                        fill.color = 0xFF64748B.toInt(); canvas.drawCircle(px, py + 7f, 4.2f, fill)
                        fill.color = 0xFF040D0B.toInt(); canvas.drawCircle(px, py + 7f, 1.9f, fill)
                    } else {
                        stroke.color = 0xFF94A3B8.toInt(); stroke.strokeWidth = 1.6f
                        canvas.drawLine(px, py, px, py + 7f, stroke)
                        canvas.drawLine(px - 6f, py + 7f, px + 6f, py + 7f, stroke)
                        canvas.drawLine(px - 4f, py + 10f, px + 4f, py + 10f, stroke)
                        canvas.drawLine(px - 2f, py + 13f, px + 2f, py + 13f, stroke)
                    }
                }
            }
            drawComponentShape(canvas, c, cx, cy, scale, viewMode, isSel, solve, fill, stroke, txt)
            if (c.calloutNumber in 1..8) {
                val bx = cx + 22f; val by = cy - 20f
                stroke.color = 0xBBF59E0B.toInt(); stroke.strokeWidth = 1.4f
                canvas.drawLine(cx + 8f, cy - 8f, bx, by, stroke)
                fill.color = 0xFFF59E0B.toInt()
                canvas.drawCircle(bx, by, 8.8f, fill)
                darkTxt.textSize = 9.5f
                canvas.drawText(c.calloutNumber.toString(), bx, by + 3.4f, darkTxt)
            }
        }

        // 4) Top Mode Title + Bottom Color Legend Strip
        fill.color = 0xEE040F15.toInt()
        canvas.drawRect(0f, 0f, w, 26f, fill)
        txt.textSize = 11f; txt.color = 0xFF67E8F9.toInt()
        val ercTag = if (solve == null) "" else if (solve.ercPassed) " • ERC PASS" else " • ERC ${solve.ercViolations.size} WARN"
        canvas.drawText("${viewMode.label.uppercase(Locale.US)} • ${design.widthMm.roundToInt()}×${design.heightMm.roundToInt()}mm • ${traces.size} MST nets$ercTag", 10f, 18f, txt)

        fill.color = 0xEE040F15.toInt()
        canvas.drawRect(0f, h - 26f, w, h, fill)
        var lx = 10f
        txt.textSize = 9.6f
        for (dom in listOf(CircuitNetDomain.POWER_IN, CircuitNetDomain.REGULATED, CircuitNetDomain.SIGNAL_LOAD, CircuitNetDomain.DIGITAL_BUS, CircuitNetDomain.GROUND)) {
            fill.color = dom.colorArgb
            canvas.drawRect(lx, h - 17f, lx + 9f, h - 8f, fill)
            txt.color = dom.colorArgb
            canvas.drawText(dom.label, lx + 12f, h - 8.5f, txt)
            lx += txt.measureText(dom.label) + 22f
        }
        txt.color = 0xFFE2E8F0.toInt()
        canvas.drawText("▸ FLOW  •  TAP PART/TRACE", lx, h - 8.5f, txt)
    }

    private fun drawComponentShape(
        canvas: Canvas,
        c: SenviaCircuitDesignAndCalloutLab.CircuitComponent,
        cx: Float,
        cy: Float,
        scale: Float,
        mode: CircuitViewMode,
        selected: Boolean,
        solve: SenviaCircuitDesignAndCalloutLab.CircuitSolveReport?,
        fill: Paint,
        stroke: Paint,
        txt: Paint,
    ) {
        val hiCol = if (selected) 0xFFFDE047.toInt() else 0xFF34D399.toInt()
        if (c.kind == SenviaCircuitDesignAndCalloutLab.CircuitPartKind.MOUNTING_HOLE_M3) {
            fill.color = 0xFFD97706.toInt(); canvas.drawCircle(cx, cy, 9.5f, fill)
            fill.color = 0xFF040D0B.toInt(); canvas.drawCircle(cx, cy, 4.8f, fill)
            return
        }
        if (mode == CircuitViewMode.PCB_TRACES) {
            val (hw, hh) = when (c.kind) {
                SenviaCircuitDesignAndCalloutLab.CircuitPartKind.LDO_REGULATOR,
                SenviaCircuitDesignAndCalloutLab.CircuitPartKind.MCU_HEADER -> 22f to 14f
                SenviaCircuitDesignAndCalloutLab.CircuitPartKind.OPAMP_GAIN -> 20f to 13f
                SenviaCircuitDesignAndCalloutLab.CircuitPartKind.TEST_POINT -> 7f to 7f
                else -> 18f to 10f
            }
            if (c.kind == SenviaCircuitDesignAndCalloutLab.CircuitPartKind.TEST_POINT) {
                fill.color = 0xFFFACC15.toInt(); canvas.drawCircle(cx, cy, 7f, fill)
                fill.color = 0xFF0A2E22.toInt(); canvas.drawCircle(cx, cy, 2.5f, fill)
            } else {
                fill.color = 0xFF141D26.toInt()
                canvas.drawRoundRect(cx - hw, cy - hh, cx + hw, cy + hh, 4f, 4f, fill)
                stroke.color = hiCol; stroke.strokeWidth = if (selected) 2.6f else 1.6f
                canvas.drawRoundRect(cx - hw, cy - hh, cx + hw, cy + hh, 4f, 4f, stroke)
                if (c.kind == SenviaCircuitDesignAndCalloutLab.CircuitPartKind.LDO_REGULATOR) {
                    fill.color = 0xFFD99A3B.toInt()
                    canvas.drawRect(cx - 10f, cy - hh - 4f, cx + 10f, cy - hh + 2f, fill)
                }
                if (c.kind == SenviaCircuitDesignAndCalloutLab.CircuitPartKind.DIODE_SCHOTTKY ||
                    c.kind == SenviaCircuitDesignAndCalloutLab.CircuitPartKind.LED_INDICATOR
                ) {
                    fill.color = 0xFFE2E8F0.toInt()
                    canvas.drawRect(cx + hw - 7f, cy - hh + 1f, cx + hw - 3f, cy + hh - 1f, fill)
                }
                // ENIG pads + Pin-1 dot
                fill.color = 0xFFFACC15.toInt()
                for (p in componentPinsMm(c)) {
                    val px = cx + (p.xMm - c.xMm) * scale
                    val py = cy + (p.yMm - c.yMm) * scale
                    canvas.drawRect(px - 3.6f, py - 3.6f, px + 3.6f, py + 3.6f, fill)
                }
                canvas.drawCircle(cx - hw + 4.5f, cy - hh + 4.5f, 2.3f, fill)
            }
        } else {
            // Schematic & Process-Flow authentic IEEE/IEC symbols
            stroke.color = hiCol; stroke.strokeWidth = if (selected) 2.6f else 2.0f
            fill.color = 0xFF0A202B.toInt()
            when (c.kind) {
                SenviaCircuitDesignAndCalloutLab.CircuitPartKind.RESISTOR -> {
                    val p = Path().apply {
                        moveTo(cx - 18f, cy); lineTo(cx - 12f, cy); lineTo(cx - 9f, cy - 6f); lineTo(cx - 3f, cy + 6f)
                        lineTo(cx + 3f, cy - 6f); lineTo(cx + 9f, cy + 6f); lineTo(cx + 12f, cy); lineTo(cx + 18f, cy)
                    }
                    canvas.drawPath(p, stroke)
                }
                SenviaCircuitDesignAndCalloutLab.CircuitPartKind.CAPACITOR -> {
                    canvas.drawLine(cx - 18f, cy, cx - 4f, cy, stroke)
                    canvas.drawLine(cx + 4f, cy, cx + 18f, cy, stroke)
                    canvas.drawLine(cx - 4f, cy - 10f, cx - 4f, cy + 10f, stroke)
                    canvas.drawLine(cx + 4f, cy - 10f, cx + 4f, cy + 10f, stroke)
                }
                SenviaCircuitDesignAndCalloutLab.CircuitPartKind.DIODE_SCHOTTKY,
                SenviaCircuitDesignAndCalloutLab.CircuitPartKind.LED_INDICATOR -> {
                    val tri = Path().apply { moveTo(cx - 9f, cy - 8f); lineTo(cx - 9f, cy + 8f); lineTo(cx + 6f, cy); close() }
                    canvas.drawPath(tri, stroke)
                    canvas.drawLine(cx + 6f, cy - 8f, cx + 6f, cy + 8f, stroke)
                    if (c.kind == SenviaCircuitDesignAndCalloutLab.CircuitPartKind.LED_INDICATOR) {
                        stroke.color = 0xFFFACC15.toInt()
                        canvas.drawLine(cx + 2f, cy - 10f, cx + 8f, cy - 16f, stroke)
                        canvas.drawLine(cx + 7f, cy - 8f, cx + 13f, cy - 14f, stroke)
                    }
                }
                SenviaCircuitDesignAndCalloutLab.CircuitPartKind.VDC_SOURCE -> {
                    canvas.drawCircle(cx, cy, 13f, fill); canvas.drawCircle(cx, cy, 13f, stroke)
                    txt.textSize = 11f; txt.color = 0xFFF97316.toInt()
                    canvas.drawText("+", cx + 3f, cy + 3f, txt)
                    canvas.drawText("-", cx - 9f, cy + 3f, txt)
                }
                SenviaCircuitDesignAndCalloutLab.CircuitPartKind.MOTOR_INDUCTIVE -> {
                    canvas.drawCircle(cx, cy, 13f, fill); canvas.drawCircle(cx, cy, 13f, stroke)
                    txt.textSize = 11f; txt.color = 0xFF67E8F9.toInt()
                    canvas.drawText("M", cx - 4f, cy + 4f, txt)
                }
                SenviaCircuitDesignAndCalloutLab.CircuitPartKind.LDO_REGULATOR,
                SenviaCircuitDesignAndCalloutLab.CircuitPartKind.MCU_HEADER -> {
                    canvas.drawRoundRect(cx - 21f, cy - 13f, cx + 21f, cy + 13f, 4f, 4f, fill)
                    canvas.drawRoundRect(cx - 21f, cy - 13f, cx + 21f, cy + 13f, 4f, 4f, stroke)
                    txt.textSize = 7.6f; txt.color = 0xFFCBD5E1.toInt()
                    canvas.drawText(if (c.kind == SenviaCircuitDesignAndCalloutLab.CircuitPartKind.LDO_REGULATOR) "IN OUT" else "3V SD SC", cx - 18f, cy + 3f, txt)
                }
                SenviaCircuitDesignAndCalloutLab.CircuitPartKind.OPAMP_GAIN -> {
                    val tri = Path().apply { moveTo(cx - 15f, cy - 13f); lineTo(cx - 15f, cy + 13f); lineTo(cx + 16f, cy); close() }
                    canvas.drawPath(tri, fill); canvas.drawPath(tri, stroke)
                }
                else -> {
                    canvas.drawCircle(cx, cy, 7f, fill); canvas.drawCircle(cx, cy, 7f, stroke)
                }
            }
        }
        txt.textSize = 9.5f; txt.color = if (selected) 0xFFFDE047.toInt() else Color.WHITE
        canvas.drawText(c.refDes, cx - 12f, cy - 15f, txt)
        if (c.kind == SenviaCircuitDesignAndCalloutLab.CircuitPartKind.TEST_POINT && solve != null) {
            val v = solve.nodeVoltages[c.nodeA] ?: 0f
            txt.color = 0xFF34D399.toInt()
            canvas.drawText(String.format(Locale.US, "%.2fV", v), cx - 15f, cy + 20f, txt)
        }
    }

    fun hitTestComponentOrNet(
        design: SenviaCircuitDesignAndCalloutLab.CircuitBoardDesign,
        solve: SenviaCircuitDesignAndCalloutLab.CircuitSolveReport?,
        w: Float,
        h: Float,
        tapX: Float,
        tapY: Float,
        zoom: Float,
    ): Pair<String?, String?> {
        val tf = computeViewportTransform(w, h, design, zoom)
        val scale = tf[0]; val ox = tf[1]; val oy = tf[2]
        var bestRef: String? = null
        var bestCompDist = 28f
        for (c in design.components) {
            val d = hypot(tapX - (ox + c.xMm * scale), tapY - (oy + c.yMm * scale))
            if (d < bestCompDist) {
                bestCompDist = d
                bestRef = c.refDes
            }
        }
        if (bestRef != null) return bestRef to null
        var bestNet: String? = null
        var bestTraceDist = 18f
        for (seg in routeNetTraces(design, solve)) {
            val x0 = ox + seg.x0Mm * scale; val y0 = oy + seg.y0Mm * scale
            val x1 = ox + seg.x1Mm * scale; val y1 = oy + seg.y1Mm * scale
            val midX = (x0 + x1) * 0.5f + seg.laneOffsetMm * scale * 0.55f
            val d = min(
                min(distToSeg(tapX, tapY, x0, y0, midX, y0), distToSeg(tapX, tapY, midX, y0, midX, y1)),
                distToSeg(tapX, tapY, midX, y1, x1, y1),
            )
            if (d < bestTraceDist) {
                bestTraceDist = d
                bestNet = seg.netName
            }
        }
        return null to bestNet
    }

    private fun distToSeg(px: Float, py: Float, x0: Float, y0: Float, x1: Float, y1: Float): Float {
        val dx = x1 - x0; val dy = y1 - y0
        val l2 = dx * dx + dy * dy
        if (l2 < 1e-4f) return hypot(px - x0, py - y0)
        val t = (((px - x0) * dx + (py - y0) * dy) / l2).coerceIn(0f, 1f)
        return hypot(px - (x0 + t * dx), py - (y0 + t * dy))
    }

    fun formatInspectionBanner(
        design: SenviaCircuitDesignAndCalloutLab.CircuitBoardDesign,
        solve: SenviaCircuitDesignAndCalloutLab.CircuitSolveReport?,
        refDes: String?,
        netName: String?,
    ): String {
        if (refDes != null) {
            val c = design.components.firstOrNull { it.refDes == refDes } ?: return "Tap a component or trace to inspect flow."
            val st = processStageOf(c).second
            val iMa = solve?.branchCurrentsMa?.get(c.refDes) ?: 0f
            val pMw = solve?.componentPowerMw?.get(c.refDes) ?: 0f
            val nets = listOf(c.nodeA, c.nodeB, c.nodeC).filter { it.isNotBlank() && it != "NC" }.joinToString(" → ")
            return String.format(
                Locale.US,
                "PART %s (%s) • %s | Nets: %s | I=%.1f mA, P=%.1f mW | Stage: %s",
                c.refDes, c.valueLabel, c.footprint, nets, iMa, pMw, st,
            )
        }
        if (netName != null) {
            val dom = classifyNet(netName)
            val v = solve?.nodeVoltages?.get(netName)
            val members = design.components.filter { netName == it.nodeA || netName == it.nodeB || netName == it.nodeC }.joinToString(", ") { it.refDes }
            val wMm = if (dom == CircuitNetDomain.POWER_IN) max(0.55f, solve?.ipc2221TraceWidthMm ?: 0.35f) else 0.28f
            return String.format(
                Locale.US,
                "NET %s [%s] • %.3f V • IPC %.2f mm • Connected: %s",
                netName, dom.label, v ?: 0f, wMm, members,
            )
        }
        return "Flow: POWER IN → PROTECT → REGULATE → DRIVE/BUS → TEST  •  Tap any part or copper trace to isolate its path."
    }

    /** Suppress unused import warning on atan2. */
    internal fun traceAngleRad(dx: Float, dy: Float): Float = atan2(dy, dx)
}
