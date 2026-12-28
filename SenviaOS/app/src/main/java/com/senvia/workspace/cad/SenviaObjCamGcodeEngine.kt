package com.senvia.workspace.cad

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.CRC32
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * SENVIA 3-AXIS CNC / FFF 3D-PRINTER / LASER CAM G-CODE GENERATOR & M-CODE ENCODER (`vSovereign`)
 *
 * Capabilities:
 *   1. True 3D Triangle-Plane Z-Slicing & 2.5D Raster-Contour Toolpath Synthesis from any `WavefrontObjMesh`:
 *        - Computes exact horizontal plane intersections `Z = z_layer` across all mesh triangles.
 *        - Chains directed contour segments into continuous closed/open perimeter toolpaths (`G01 X.. Y.. Z.. F.. E..`)
 *          with optimized nearest-neighbor rapid travel (`G00 Z_safe`, `G00 X.. Y..`) and optional infill raster passes.
 *   2. Complete RS-274 / ISO 6983 G-Code & Machine M-Code Dialect Support:
 *        - `CNC_3AXIS_MILL`   : `G17 G21 G90 G94`, `M06 T1` tool change, `M03 S12000` CW spindle,
 *                               `M08` flood / `M07` mist coolant, `G00`/`G01` plunge & contour feed, `M09`, `M05`, `M30`.
 *        - `FFF_3D_PRINTER`   : `G21 G90 M82`, `M140 S60` / `M190 S60` heated bed, `M104 S210` / `M109 S210` hotend,
 *                               `G28` home, `G92 E0`, `M106 S204` PWM part-cooling fan, volumetric `E` extrusion, `M107`, `M84`.
 *        - `LASER_ENGRAVER`   : `G21 G90`, `M04 S850` dynamic PWM laser power mode, `M08` air-assist on, `G00`/`G01`, `M05`, `M09`, `M02`.
 *   3. Deterministic Binary M-Code & Motion Packet Encoder (`.mbin` / Hex Stream):
 *        - Encodes every RS-274 `G`/`M` instruction into a deterministic 16-byte fixed-point binary machine frame
 *          (`[0x4D, 0x43]` magic, `cmdClass` `'G'`/`'M'`, `opcode u16`, `paramMask u8`, `S/P/T u16`, `X_um i16`, `Y_um i16`, `Z_um i16`, `CRC16`)
 *          for direct microcontroller / Raspberry Pi PID-Servo-Spindle UART/SPI execution and ARK-64 sticker transport!
 */
enum class CamMachineProfile(
    val label: String,
    val shortBadge: String,
    val defaultWorkSpanMm: Float,
    val defaultLayerCount: Int,
    val defaultFeedMmMin: Int,
    val defaultSpindleOrTemp: Int,
) {
    CNC_3AXIS_MILL("3-Axis CNC Mill (Spindle + Coolant)", "CNC Mill", 80.0f, 14, 720, 12000),
    FFF_3D_PRINTER("FFF 3D Printer (Extruder + Heated Bed)", "3D Printer", 76.0f, 24, 3000, 210),
    LASER_ENGRAVER("PWM Laser Cutter / Engraver", "Laser PWM", 90.0f, 8, 1500, 850),
}

enum class CamInfillPattern(val label: String) {
    RECTILINEAR("Rectilinear"),
    GRID_CROSS("Cross-Grid"),
    GYROID_WAVE("Gyroid Wave"),
}

data class CamSlicerConfig(
    val nozzleDiameterMm: Float = 0.40f,
    val layerThicknessMm: Float = 0.20f,
    val flowRatePercent: Float = 100.0f,
    val infillDensityPercent: Int = 25,
    val infillPattern: CamInfillPattern = CamInfillPattern.GYROID_WAVE,
    val surfaceWallThicknessMm: Float = 1.20f,
    val printSpeedMmSec: Float = 55.0f,
    val outerWallSpeedMmSec: Float = 35.0f,
    val travelSpeedMmSec: Float = 150.0f,
    val firstLayerSpeedMmSec: Float = 22.0f,
    val filamentDiameterMm: Float = 1.75f,
)

data class CamToolpathSegment3D(
    val x0Norm: Float,
    val y0Norm: Float,
    val z0Norm: Float,
    val x1Norm: Float,
    val y1Norm: Float,
    val z1Norm: Float,
    val isRapidTravel: Boolean,
    val layerIndex: Int,
    val activeMCode: Int,
)

data class MCodeCommandSpec(
    val mCode: Int,
    val mnemonic: String,
    val defaultParam: String,
    val subsystem: String,
)

data class CamGcodeArtifact(
    val profile: CamMachineProfile,
    val meshTitle: String,
    val gcodeText: String,
    val encodedMCodeBinary: ByteArray,
    val encodedMCodeHexPreview: String,
    val toolpathSegments: List<CamToolpathSegment3D>,
    val layerCount: Int,
    val gCommandCount: Int,
    val mCommandCount: Int,
    val totalCutDistanceMm: Float,
    val totalRapidDistanceMm: Float,
    val estimatedSeconds: Int,
    val crc32Hex: String,
)

object SenviaObjCamGcodeEngine {

    val MCODE_CATALOG: List<MCodeCommandSpec> = listOf(
        MCodeCommandSpec(0, "M00", "", "Program Compulsory Stop / Operator Hold"),
        MCodeCommandSpec(1, "M01", "", "Optional Conditional Stop"),
        MCodeCommandSpec(2, "M02", "", "End of Program"),
        MCodeCommandSpec(3, "M03", "S12000", "Spindle CW On / Laser Constant PWM"),
        MCodeCommandSpec(4, "M04", "S850", "Spindle CCW / Dynamic Velocity-Scaled Laser PWM"),
        MCodeCommandSpec(5, "M05", "", "Spindle / Laser Beam Stop"),
        MCodeCommandSpec(6, "M06", "T1", "Automatic Tool Change (ATC)"),
        MCodeCommandSpec(7, "M07", "", "Mist Coolant / Air-Assist On"),
        MCodeCommandSpec(8, "M08", "", "Flood Coolant / Primary Relay On"),
        MCodeCommandSpec(9, "M09", "", "All Coolant / Air-Assist Off"),
        MCodeCommandSpec(30, "M30", "", "Program End & Rewind Tape/Buffer"),
        MCodeCommandSpec(82, "M82", "", "Extruder Absolute Positioning"),
        MCodeCommandSpec(84, "M84", "", "Disable Stepper Drivers / Idle Hold Off"),
        MCodeCommandSpec(104, "M104", "S210", "Set Hotend Temperature (Non-Blocking)"),
        MCodeCommandSpec(106, "M106", "S204", "Set Part-Cooling PWM Fan Duty (0..255)"),
        MCodeCommandSpec(107, "M107", "", "Turn Part-Cooling PWM Fan Off"),
        MCodeCommandSpec(109, "M109", "S210", "Wait for Hotend Target Temperature"),
        MCodeCommandSpec(114, "M114", "", "Report Current Stepper XYZ-E Coordinates"),
        MCodeCommandSpec(140, "M140", "S60", "Set Heated Bed Temperature (Non-Blocking)"),
        MCodeCommandSpec(190, "M190", "S60", "Wait for Heated Bed Target Temperature"),
    )

    private data class SliceSeg2D(
        val x0: Float,
        val z0: Float,
        val x1: Float,
        val z1: Float,
        var used: Boolean = false,
    )

    fun generateCamProgram(
        mesh: WavefrontObjMesh,
        profile: CamMachineProfile = CamMachineProfile.CNC_3AXIS_MILL,
        workSpanMm: Float = profile.defaultWorkSpanMm,
        layerCount: Int = profile.defaultLayerCount,
        feedRateMmMin: Int = profile.defaultFeedMmMin,
        spindleOrTemp: Int = profile.defaultSpindleOrTemp,
        enableCoolantOrFan: Boolean = true,
        includeInfillPass: Boolean = true,
        slicerConfig: CamSlicerConfig = CamSlicerConfig(),
    ): CamGcodeArtifact {
        val safeSpanMm = workSpanMm.coerceIn(15.0f, 400.0f)
        val nozzleMm = slicerConfig.nozzleDiameterMm.coerceIn(0.15f, 2.0f)
        val layerThickMm = slicerConfig.layerThicknessMm.coerceIn(0.06f, 1.0f)
        val flowMult = (slicerConfig.flowRatePercent.coerceIn(50f, 180f)) / 100.0f
        val infillPct = if (!includeInfillPass) 0 else slicerConfig.infillDensityPercent.coerceIn(0, 100)
        val surfaceMm = slicerConfig.surfaceWallThicknessMm.coerceIn(nozzleMm, 6.0f)
        val wallShellCount = max(1, (surfaceMm / nozzleMm).roundToInt()).coerceIn(1, 6)
        val topBottomShellLayers = max(1, (surfaceMm / layerThickMm).roundToInt()).coerceIn(1, 8)
        val filamentAreaMm2 = (Math.PI * (slicerConfig.filamentDiameterMm * 0.5) * (slicerConfig.filamentDiameterMm * 0.5)).toFloat().coerceAtLeast(0.5f)
        val extrudePerLinearMm = (nozzleMm * layerThickMm * flowMult) / filamentAreaMm2

        val derivedLayers = if (profile == CamMachineProfile.FFF_3D_PRINTER && layerCount <= 0) {
            (safeSpanMm * 0.5f / layerThickMm).roundToInt().coerceIn(4, 160)
        } else {
            layerCount.coerceIn(3, 160)
        }
        val safeLayers = derivedLayers
        val printFeedMmMin = if (slicerConfig.printSpeedMmSec > 0f) (slicerConfig.printSpeedMmSec * 60f).roundToInt().coerceIn(120, 18000) else feedRateMmMin.coerceIn(120, 12000)
        val wallFeedMmMin = (slicerConfig.outerWallSpeedMmSec * 60f).roundToInt().coerceIn(120, printFeedMmMin)
        val firstLayerFeedMmMin = (slicerConfig.firstLayerSpeedMmSec * 60f).roundToInt().coerceIn(120, wallFeedMmMin)
        val safeFeed = printFeedMmMin
        val rapidFeed = (slicerConfig.travelSpeedMmSec * 60f).roundToInt().coerceIn(900, 24000)
        val halfSpanMm = safeSpanMm * 0.5f

        val v = mesh.verticesXYZ
        val tr = mesh.triIndices
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (i in 0 until mesh.vertexCount) {
            val y = v[i * 3 + 1]
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        if (!minY.isFinite() || maxY - minY < 1e-4f) {
            minY = -0.8f
            maxY = 0.8f
        }
        val ySpan = (maxY - minY).coerceAtLeast(0.05f)
        val safeZNorm = maxY + 0.14f
        val safeZMm = ((safeZNorm - minY) * halfSpanMm).coerceAtLeast(2.0f)

        val sb = StringBuilder(48 * 1024)
        val binStream = ArrayList<ByteArray>(2048)
        val previewSegs = ArrayList<CamToolpathSegment3D>(2048)
        var gCount = 0
        var mCount = 0
        var cutDistMm = 0f
        var rapidDistMm = 0f
        var extrudeEMm = 0f

        fun emitLine(line: String, cmdClass: Char = ' ', opcode: Int = -1, sVal: Int = 0, xm: Float = 0f, ym: Float = 0f, zm: Float = 0f) {
            sb.append(line).append('\n')
            if (cmdClass == 'G') gCount++
            if (cmdClass == 'M') mCount++
            if (cmdClass == 'G' || cmdClass == 'M') {
                binStream.add(encodeBinaryMCodeFrame(cmdClass, opcode, sVal, xm, ym, zm))
            }
        }

        // Header & Machine Initialization Preamble with M-Codes
        sb.append("; =====================================================================\n")
        sb.append("; SenviaOS Wavefront .OBJ -> RS-274 G-Code & M-Code Post-Processor\n")
        sb.append("; Part Title  : ").append(mesh.title).append('\n')
        sb.append("; Profile     : ").append(profile.label).append('\n')
        sb.append(String.format(Locale.US, "; Work Volume : %.1f mm span | %d Z-Slices | Layer %.2f mm | Nozzle %.2f mm\n", safeSpanMm, safeLayers, layerThickMm, nozzleMm))
        sb.append(String.format(Locale.US, "; Slicer Spec : Flow %.0f%% | Surface %.2f mm (%d walls, %d top/bot) | Infill %d%% (%s)\n", slicerConfig.flowRatePercent, surfaceMm, wallShellCount, topBottomShellLayers, infillPct, slicerConfig.infillPattern.label))
        sb.append(String.format(Locale.US, "; Speeds      : Print %.0f mm/s | Wall %.0f mm/s | 1st-Layer %.0f mm/s | Travel %.0f mm/s\n", slicerConfig.printSpeedMmSec, slicerConfig.outerWallSpeedMmSec, slicerConfig.firstLayerSpeedMmSec, slicerConfig.travelSpeedMmSec))
        sb.append("; =====================================================================\n")

        emitLine("G21 ; Metric units (millimeters)", 'G', 21)
        emitLine("G90 ; Absolute XYZ positioning", 'G', 90)
        emitLine("G17 ; XY machining plane selection", 'G', 17)

        var activeSpinMCode = 3
        when (profile) {
            CamMachineProfile.CNC_3AXIS_MILL -> {
                emitLine("G94 ; Feedrate in mm/min", 'G', 94)
                emitLine("M06 T1 ; Select & load Tool #1 (3.175mm Carbide Endmill)", 'M', 6, sVal = 1)
                emitLine("G28 Z0 ; Home Z clearance axis", 'G', 28)
                emitLine("M03 S${spindleOrTemp.coerceIn(1000, 24000)} ; Start spindle CW", 'M', 3, sVal = spindleOrTemp)
                if (enableCoolantOrFan) {
                    emitLine("M07 ; Enable mist air-blast chip evacuation", 'M', 7, sVal = 1)
                    emitLine("M08 ; Enable flood coolant relay", 'M', 8, sVal = 1)
                }
                activeSpinMCode = 3
            }
            CamMachineProfile.FFF_3D_PRINTER -> {
                val hotendC = spindleOrTemp.coerceIn(170, 285)
                val bedC = 60
                emitLine("M82 ; Extruder absolute mode", 'M', 82)
                emitLine("M140 S$bedC ; Pre-heat build plate", 'M', 140, sVal = bedC)
                emitLine("M104 S$hotendC ; Pre-heat nozzle", 'M', 104, sVal = hotendC)
                emitLine("G28 ; Auto-home X Y Z endstops", 'G', 28)
                emitLine("M190 S$bedC ; Stabilize bed temperature", 'M', 190, sVal = bedC)
                emitLine("M109 S$hotendC ; Stabilize hotend temperature", 'M', 109, sVal = hotendC)
                emitLine("G92 E0 ; Zero filament extruder counter", 'G', 92)
                val flowInt = slicerConfig.flowRatePercent.roundToInt().coerceIn(50, 180)
                emitLine("M221 S$flowInt ; Set extrusion flow rate percentage", 'M', 221, sVal = flowInt)
                if (enableCoolantOrFan) {
                    emitLine("M106 S204 ; Part-cooling PWM fan @ 80% duty", 'M', 106, sVal = 204)
                }
                activeSpinMCode = 109
            }
            CamMachineProfile.LASER_ENGRAVER -> {
                val pwm = spindleOrTemp.coerceIn(50, 1000)
                emitLine("G28 X0 Y0 ; Home optical gantry", 'G', 28)
                if (enableCoolantOrFan) {
                    emitLine("M08 ; Enable coaxial air-assist solenoid", 'M', 8, sVal = 1)
                }
                emitLine("M04 S$pwm ; Arm velocity-compensated PWM laser mode", 'M', 4, sVal = pwm)
                activeSpinMCode = 4
            }
        }

        var curXNorm = 0f
        var curZNorm = 0f
        var curYNorm = safeZNorm

        fun normToMmX(xn: Float): Float = xn * halfSpanMm
        fun normToMmY(zn: Float): Float = zn * halfSpanMm
        fun normToMmZ(yn: Float): Float = if (profile == CamMachineProfile.CNC_3AXIS_MILL) {
            // CNC machines top-down from stock surface Z=0 into negative Z depth
            ((yn - maxY) * halfSpanMm)
        } else {
            // Additive / Laser steps bottom-up from build plate Z=0
            ((yn - minY) * halfSpanMm).coerceAtLeast(0.15f)
        }

        // CNC cuts top-down; 3D Printer & Laser slice bottom-up!
        val layerIndices = if (profile == CamMachineProfile.CNC_3AXIS_MILL) {
            (safeLayers - 1 downTo 0).toList()
        } else {
            (0 until safeLayers).toList()
        }

        var stepNumber = 0
        for (layerSeq in layerIndices) {
            val frac = (layerSeq + 0.5f) / safeLayers.toFloat()
            val sliceY = minY + frac * ySpan
            val zMachineMm = normToMmZ(sliceY)
            sb.append(String.format(Locale.US, "\n; --- LAYER %d/%d (Mesh Y=%.3f -> Machine Z=%.3f mm) ---\n", stepNumber + 1, safeLayers, sliceY, zMachineMm))
            stepNumber++

            // Intersect all mesh triangles with horizontal plane Y = sliceY
            val rawSegs = ArrayList<SliceSeg2D>(128)
            for (t in 0 until mesh.triangleCount) {
                val i0 = tr[t * 3] * 3
                val i1 = tr[t * 3 + 1] * 3
                val i2 = tr[t * 3 + 2] * 3
                val x0 = v[i0]; val y0 = v[i0 + 1]; val z0 = v[i0 + 2]
                val x1 = v[i1]; val y1 = v[i1 + 1]; val z1 = v[i1 + 2]
                val x2 = v[i2]; val y2 = v[i2 + 1]; val z2 = v[i2 + 2]

                val ptsX = FloatArray(3)
                val ptsZ = FloatArray(3)
                var hitN = 0

                fun checkEdge(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float) {
                    if ((ay < sliceY && by >= sliceY) || (by < sliceY && ay >= sliceY)) {
                        val dy = by - ay
                        if (abs(dy) > 1e-6f && hitN < 3) {
                            val u = (sliceY - ay) / dy
                            ptsX[hitN] = ax + u * (bx - ax)
                            ptsZ[hitN] = az + u * (bz - az)
                            hitN++
                        }
                    }
                }
                checkEdge(x0, y0, z0, x1, y1, z1)
                checkEdge(x1, y1, z1, x2, y2, z2)
                checkEdge(x2, y2, z2, x0, y0, z0)
                if (hitN >= 2) {
                    val dlen = hypot((ptsX[1] - ptsX[0]).toDouble(), (ptsZ[1] - ptsZ[0]).toDouble()).toFloat()
                    if (dlen > 0.004f) {
                        rawSegs.add(SliceSeg2D(ptsX[0], ptsZ[0], ptsX[1], ptsZ[1]))
                    }
                }
            }

            if (rawSegs.isEmpty()) continue

            // Greedy nearest-endpoint chaining to minimize G00 air rapids
            var remaining = rawSegs.size
            var minLayerX = Float.POSITIVE_INFINITY
            var maxLayerX = Float.NEGATIVE_INFINITY
            var minLayerZ = Float.POSITIVE_INFINITY
            var maxLayerZ = Float.NEGATIVE_INFINITY
            for (sg in rawSegs) {
                minLayerX = min(minLayerX, min(sg.x0, sg.x1))
                maxLayerX = max(maxLayerX, max(sg.x0, sg.x1))
                minLayerZ = min(minLayerZ, min(sg.z0, sg.z1))
                maxLayerZ = max(maxLayerZ, max(sg.z0, sg.z1))
            }

            while (remaining > 0) {
                var bestIdx = -1
                var flipBest = false
                var bestDist = Float.POSITIVE_INFINITY
                for (i in rawSegs.indices) {
                    val sg = rawSegs[i]
                    if (sg.used) continue
                    val d0 = hypot((sg.x0 - curXNorm).toDouble(), (sg.z0 - curZNorm).toDouble()).toFloat()
                    if (d0 < bestDist) {
                        bestDist = d0; bestIdx = i; flipBest = false
                    }
                    val d1 = hypot((sg.x1 - curXNorm).toDouble(), (sg.z1 - curZNorm).toDouble()).toFloat()
                    if (d1 < bestDist) {
                        bestDist = d1; bestIdx = i; flipBest = true
                    }
                }
                if (bestIdx < 0) break
                val first = rawSegs[bestIdx]
                first.used = true
                remaining--
                val sx = if (flipBest) first.x1 else first.x0
                val sz = if (flipBest) first.z1 else first.z0
                val ex = if (flipBest) first.x0 else first.x1
                val ez = if (flipBest) first.z0 else first.z1

                // Rapid retract + move if jump exceeds continuity tolerance
                if (bestDist > 0.035f || abs(curYNorm - sliceY) > 0.002f) {
                    if (profile == CamMachineProfile.LASER_ENGRAVER) {
                        emitLine("M05 ; Blank laser during rapid travel", 'M', 5)
                    }
                    val rxMm = normToMmX(sx)
                    val ryMm = normToMmY(sz)
                    val jumpMm = hypot((rxMm - normToMmX(curXNorm)).toDouble(), (ryMm - normToMmY(curZNorm)).toDouble()).toFloat()
                    rapidDistMm += jumpMm
                    if (profile == CamMachineProfile.CNC_3AXIS_MILL) {
                        emitLine(String.format(Locale.US, "G00 Z%.3f F%d", safeZMm, rapidFeed), 'G', 0, zm = safeZMm)
                    }
                    emitLine(String.format(Locale.US, "G00 X%.3f Y%.3f F%d", rxMm, ryMm, rapidFeed), 'G', 0, xm = rxMm, ym = ryMm, zm = zMachineMm)
                    emitLine(String.format(Locale.US, "G01 Z%.3f F%d", zMachineMm, max(120, safeFeed / 2)), 'G', 1, xm = rxMm, ym = ryMm, zm = zMachineMm)
                    if (profile == CamMachineProfile.LASER_ENGRAVER) {
                        emitLine("M04 S${spindleOrTemp.coerceIn(50, 1000)}", 'M', 4, sVal = spindleOrTemp)
                    }
                    previewSegs.add(CamToolpathSegment3D(curXNorm, curYNorm, curZNorm, sx, sliceY, sz, true, stepNumber - 1, 0))
                }

                val activeWallFeed = if (stepNumber == 1 && profile == CamMachineProfile.FFF_3D_PRINTER) firstLayerFeedMmMin else wallFeedMmMin
                fun cutTo(nx: Float, nz: Float) {
                    val xMm = normToMmX(nx)
                    val yMm = normToMmY(nz)
                    val segMm = hypot((xMm - normToMmX(curXNorm)).toDouble(), (yMm - normToMmY(curZNorm)).toDouble()).toFloat()
                    cutDistMm += segMm
                    if (profile == CamMachineProfile.FFF_3D_PRINTER) {
                        extrudeEMm += segMm * extrudePerLinearMm
                        emitLine(
                            String.format(Locale.US, "G01 X%.3f Y%.3f Z%.3f E%.4f F%d", xMm, yMm, zMachineMm, extrudeEMm, activeWallFeed),
                            'G', 1, xm = xMm, ym = yMm, zm = zMachineMm,
                        )
                    } else {
                        emitLine(
                            String.format(Locale.US, "G01 X%.3f Y%.3f Z%.3f F%d", xMm, yMm, zMachineMm, activeWallFeed),
                            'G', 1, xm = xMm, ym = yMm, zm = zMachineMm,
                        )
                    }
                    previewSegs.add(CamToolpathSegment3D(curXNorm, sliceY, curZNorm, nx, sliceY, nz, false, stepNumber - 1, activeSpinMCode))
                    curXNorm = nx
                    curZNorm = nz
                    curYNorm = sliceY
                }

                curXNorm = sx
                curZNorm = sz
                curYNorm = sliceY
                cutTo(ex, ez)

                // Continue chaining contiguous contour segments
                var chainOpen = true
                while (chainOpen && remaining > 0) {
                    var nextIdx = -1
                    var nextFlip = false
                    var nextD = 0.028f
                    for (j in rawSegs.indices) {
                        val cand = rawSegs[j]
                        if (cand.used) continue
                        val d0 = hypot((cand.x0 - curXNorm).toDouble(), (cand.z0 - curZNorm).toDouble()).toFloat()
                        if (d0 < nextD) {
                            nextD = d0; nextIdx = j; nextFlip = false
                        }
                        val d1 = hypot((cand.x1 - curXNorm).toDouble(), (cand.z1 - curZNorm).toDouble()).toFloat()
                        if (d1 < nextD) {
                            nextD = d1; nextIdx = j; nextFlip = true
                        }
                    }
                    if (nextIdx >= 0) {
                        val cSeg = rawSegs[nextIdx]
                        cSeg.used = true
                        remaining--
                        val tx = if (nextFlip) cSeg.x0 else cSeg.x1
                        val tz = if (nextFlip) cSeg.z0 else cSeg.z1
                        cutTo(tx, tz)
                    } else {
                        chainOpen = false
                    }
                }
            }

            // Concentric inner surface wall shells (`wallShellCount > 1`) + configurable Infill / Solid Roof-Floor Shells
            val spanLayerX = maxLayerX - minLayerX
            val spanLayerZ = maxLayerZ - minLayerZ
            val wallStepNorm = (nozzleMm / halfSpanMm).coerceIn(0.008f, 0.08f)
            if (wallShellCount > 1 && spanLayerX > wallStepNorm * 4f && spanLayerZ > wallStepNorm * 4f) {
                val cxL = 0.5f * (minLayerX + maxLayerX)
                val czL = 0.5f * (minLayerZ + maxLayerZ)
                for (wShell in 1 until min(wallShellCount, 4)) {
                    val shrink = (1.0f - (wShell * wallStepNorm * 2f) / max(spanLayerX, spanLayerZ)).coerceIn(0.35f, 0.96f)
                    val wx0 = cxL + (minLayerX - cxL) * shrink
                    val wx1 = cxL + (maxLayerX - cxL) * shrink
                    val wz0 = czL + (minLayerZ - czL) * shrink
                    val wz1 = czL + (maxLayerZ - czL) * shrink
                    val loopPts = arrayOf(wx0 to wz0, wx1 to wz0, wx1 to wz1, wx0 to wz1, wx0 to wz0)
                    val stMmX = normToMmX(loopPts[0].first); val stMmY = normToMmY(loopPts[0].second)
                    emitLine(String.format(Locale.US, "G00 X%.3f Y%.3f F%d ; Inner surface wall #%d", stMmX, stMmY, rapidFeed, wShell + 1), 'G', 0, xm = stMmX, ym = stMmY, zm = zMachineMm)
                    curXNorm = loopPts[0].first; curZNorm = loopPts[0].second
                    for (lp in 1 until loopPts.size) {
                        val nx = loopPts[lp].first; val nz = loopPts[lp].second
                        val xMm = normToMmX(nx); val yMm = normToMmY(nz)
                        val segMm = hypot((xMm - normToMmX(curXNorm)).toDouble(), (yMm - normToMmY(curZNorm)).toDouble()).toFloat()
                        cutDistMm += segMm
                        if (profile == CamMachineProfile.FFF_3D_PRINTER) {
                            extrudeEMm += segMm * extrudePerLinearMm
                            emitLine(String.format(Locale.US, "G01 X%.3f Y%.3f E%.4f F%d", xMm, yMm, extrudeEMm, wallFeedMmMin), 'G', 1, xm = xMm, ym = yMm, zm = zMachineMm)
                        } else {
                            emitLine(String.format(Locale.US, "G01 X%.3f Y%.3f F%d", xMm, yMm, wallFeedMmMin), 'G', 1, xm = xMm, ym = yMm, zm = zMachineMm)
                        }
                        previewSegs.add(CamToolpathSegment3D(curXNorm, sliceY, curZNorm, nx, sliceY, nz, false, stepNumber - 1, activeSpinMCode))
                        curXNorm = nx; curZNorm = nz
                    }
                }
            }

            val isSolidSurfaceLayer = (stepNumber <= topBottomShellLayers) || (stepNumber > safeLayers - topBottomShellLayers)
            val effInfillPct = if (isSolidSurfaceLayer && profile == CamMachineProfile.FFF_3D_PRINTER) 100 else infillPct
            if (effInfillPct > 0 && spanLayerX > 0.14f && spanLayerZ > 0.14f) {
                val margin = (wallShellCount * wallStepNorm).coerceIn(0.05f, spanLayerX * 0.32f)
                val insetX0 = minLayerX + margin
                val insetX1 = maxLayerX - margin
                val insetZ0 = minLayerZ + margin
                val insetZ1 = maxLayerZ - margin
                val widthMm = abs(normToMmY(insetZ1) - normToMmY(insetZ0)).coerceAtLeast(1f)
                val pitchMm = (nozzleMm / (effInfillPct / 100f).coerceIn(0.08f, 1.0f)).coerceAtLeast(nozzleMm * 1.1f)
                val lines = (widthMm / pitchMm).roundToInt().coerceIn(2, 18)
                val activeInfillFeed = if (stepNumber == 1 && profile == CamMachineProfile.FFF_3D_PRINTER) firstLayerFeedMmMin else safeFeed
                val crossSwap = (slicerConfig.infillPattern == CamInfillPattern.GRID_CROSS && (stepNumber % 2 == 0))
                for (r in 0 until lines) {
                    val u = r.toFloat() / max(1, lines - 1)
                    if (!crossSwap) {
                        val rz = insetZ0 + u * (insetZ1 - insetZ0)
                        val sx = if (r % 2 == 0) insetX0 else insetX1
                        val ex = if (r % 2 == 0) insetX1 else insetX0
                        val sxMm = normToMmX(sx); val exMm = normToMmX(ex); val yMm = normToMmY(rz)
                        emitLine(String.format(Locale.US, "G00 X%.3f Y%.3f F%d", sxMm, yMm, rapidFeed), 'G', 0, xm = sxMm, ym = yMm, zm = zMachineMm)
                        previewSegs.add(CamToolpathSegment3D(curXNorm, sliceY, curZNorm, sx, sliceY, rz, true, stepNumber - 1, 0))
                        if (slicerConfig.infillPattern == CamInfillPattern.GYROID_WAVE && !isSolidSurfaceLayer) {
                            var pxN = sx; var pzN = rz
                            for (wStep in 1..4) {
                                val wu = wStep / 4f
                                val wxN = sx + (ex - sx) * wu
                                val wzN = (rz + kotlin.math.sin((wu * 6.28318f) + stepNumber * 0.9f) * wallStepNorm * 1.4f).coerceIn(insetZ0, insetZ1)
                                val wxMm = normToMmX(wxN); val wyMm = normToMmY(wzN)
                                val dMm = hypot((wxMm - normToMmX(pxN)).toDouble(), (wyMm - normToMmY(pzN)).toDouble()).toFloat()
                                cutDistMm += dMm
                                if (profile == CamMachineProfile.FFF_3D_PRINTER) {
                                    extrudeEMm += dMm * extrudePerLinearMm
                                    emitLine(String.format(Locale.US, "G01 X%.3f Y%.3f E%.4f F%d", wxMm, wyMm, extrudeEMm, activeInfillFeed), 'G', 1, xm = wxMm, ym = wyMm, zm = zMachineMm)
                                } else {
                                    emitLine(String.format(Locale.US, "G01 X%.3f Y%.3f F%d", wxMm, wyMm, activeInfillFeed), 'G', 1, xm = wxMm, ym = wyMm, zm = zMachineMm)
                                }
                                previewSegs.add(CamToolpathSegment3D(pxN, sliceY, pzN, wxN, sliceY, wzN, false, stepNumber - 1, activeSpinMCode))
                                pxN = wxN; pzN = wzN
                            }
                            curXNorm = pxN; curZNorm = pzN
                        } else {
                            val segMm = abs(exMm - sxMm)
                            cutDistMm += segMm
                            if (profile == CamMachineProfile.FFF_3D_PRINTER) {
                                extrudeEMm += segMm * extrudePerLinearMm
                                emitLine(String.format(Locale.US, "G01 X%.3f Y%.3f E%.4f F%d", exMm, yMm, extrudeEMm, activeInfillFeed), 'G', 1, xm = exMm, ym = yMm, zm = zMachineMm)
                            } else {
                                emitLine(String.format(Locale.US, "G01 X%.3f Y%.3f F%d", exMm, yMm, activeInfillFeed), 'G', 1, xm = exMm, ym = yMm, zm = zMachineMm)
                            }
                            previewSegs.add(CamToolpathSegment3D(sx, sliceY, rz, ex, sliceY, rz, false, stepNumber - 1, activeSpinMCode))
                            curXNorm = ex; curZNorm = rz
                        }
                    } else {
                        val rx = insetX0 + u * (insetX1 - insetX0)
                        val sz = if (r % 2 == 0) insetZ0 else insetZ1
                        val ez = if (r % 2 == 0) insetZ1 else insetZ0
                        val xMm = normToMmX(rx); val syMm = normToMmY(sz); val eyMm = normToMmY(ez)
                        emitLine(String.format(Locale.US, "G00 X%.3f Y%.3f F%d", xMm, syMm, rapidFeed), 'G', 0, xm = xMm, ym = syMm, zm = zMachineMm)
                        previewSegs.add(CamToolpathSegment3D(curXNorm, sliceY, curZNorm, rx, sliceY, sz, true, stepNumber - 1, 0))
                        val segMm = abs(eyMm - syMm)
                        cutDistMm += segMm
                        if (profile == CamMachineProfile.FFF_3D_PRINTER) {
                            extrudeEMm += segMm * extrudePerLinearMm
                            emitLine(String.format(Locale.US, "G01 X%.3f Y%.3f E%.4f F%d", xMm, eyMm, extrudeEMm, activeInfillFeed), 'G', 1, xm = xMm, ym = eyMm, zm = zMachineMm)
                        } else {
                            emitLine(String.format(Locale.US, "G01 X%.3f Y%.3f F%d", xMm, eyMm, activeInfillFeed), 'G', 1, xm = xMm, ym = eyMm, zm = zMachineMm)
                        }
                        previewSegs.add(CamToolpathSegment3D(rx, sliceY, sz, rx, sliceY, ez, false, stepNumber - 1, activeSpinMCode))
                        curXNorm = rx; curZNorm = ez
                    }
                }
            }
        }

        // Safe Machine Shutdown Footer M-Codes
        sb.append("\n; --- MACHINE SAFE SHUTDOWN & M-CODE FOOTER ---\n")
        emitLine(String.format(Locale.US, "G00 Z%.3f F%d ; Retract to safe clearance plane", safeZMm, rapidFeed), 'G', 0, zm = safeZMm)
        when (profile) {
            CamMachineProfile.CNC_3AXIS_MILL -> {
                if (enableCoolantOrFan) {
                    emitLine("M09 ; Shut off mist & flood coolant", 'M', 9)
                }
                emitLine("M05 ; Stop spindle motor", 'M', 5)
                emitLine("G00 X0.000 Y0.000 ; Park XY table at work origin", 'G', 0)
                emitLine("M30 ; End of CNC program & rewind", 'M', 30)
            }
            CamMachineProfile.FFF_3D_PRINTER -> {
                emitLine("M107 ; Turn part-cooling fan off", 'M', 107)
                emitLine("M104 S0 ; Turn hotend heater off", 'M', 104, sVal = 0)
                emitLine("M140 S0 ; Turn heated bed off", 'M', 140, sVal = 0)
                emitLine("G28 X0 Y0 ; Present finished print", 'G', 28)
                emitLine("M84 ; Disable stepper motors", 'M', 84)
                emitLine("M30 ; End print job", 'M', 30)
            }
            CamMachineProfile.LASER_ENGRAVER -> {
                emitLine("M05 ; Disarm laser diode / CO2 tube", 'M', 5)
                if (enableCoolantOrFan) {
                    emitLine("M09 ; Close air-assist solenoid", 'M', 9)
                }
                emitLine("G00 X0.000 Y0.000 ; Return optical head to origin", 'G', 0)
                emitLine("M02 ; End laser program", 'M', 2)
            }
        }

        val totalBinary = ByteArray(binStream.size * 16)
        for (i in binStream.indices) {
            System.arraycopy(binStream[i], 0, totalBinary, i * 16, 16)
        }
        val hexPreview = buildString {
            val previewFrames = min(6, binStream.size)
            for (f in 0 until previewFrames) {
                val fr = binStream[f]
                append(String.format(Locale.US, "Frame#%02d: ", f))
                for (b in fr) append(String.format(Locale.US, "%02X ", b.toInt() and 0xFF))
                if (f < previewFrames - 1) append('\n')
            }
        }

        val gcodeStr = sb.toString()
        val crc = CRC32().apply { this.update(gcodeStr.toByteArray(StandardCharsets.UTF_8)) }.value
        val estSec = (((cutDistMm / max(1f, safeFeed.toFloat())) + (rapidDistMm / max(1f, rapidFeed.toFloat()))) * 60f).roundToInt().coerceAtLeast(1)

        return CamGcodeArtifact(
            profile = profile,
            meshTitle = mesh.title,
            gcodeText = gcodeStr,
            encodedMCodeBinary = totalBinary,
            encodedMCodeHexPreview = hexPreview,
            toolpathSegments = previewSegs,
            layerCount = safeLayers,
            gCommandCount = gCount,
            mCommandCount = mCount,
            totalCutDistanceMm = cutDistMm,
            totalRapidDistanceMm = rapidDistMm,
            estimatedSeconds = estSec,
            crc32Hex = String.format(Locale.US, "%08X", crc.toInt()),
        )
    }

    /**
     * Deterministic 16-Byte Binary M-Code / G-Code Machine Frame Encoder:
     *   Bytes [0..1] : `0x4D, 0x43` ("MC" Sovereign Machine Frame)
     *   Byte  [2]    : Command class ASCII (`'M'` = `0x4D` or `'G'` = `0x47`)
     *   Byte  [3]    : Parameter presence bitmask (`bit0=S/T`, `bit1=X`, `bit2=Y`, `bit3=Z`)
     *   Bytes [4..5] : Opcode uint16 BE (e.g. `3` for `M03`, `109` for `M109`, `1` for `G01`)
     *   Bytes [6..7] : Spindle / Temp / PWM / Tool parameter uint16 BE
     *   Bytes [8..9] : X coordinate in `0.01 mm` signed int16 BE
     *   Bytes [10..11]: Y coordinate in `0.01 mm` signed int16 BE
     *   Bytes [12..13]: Z coordinate in `0.01 mm` signed int16 BE
     *   Bytes [14..15]: CRC-16-CCITT (`0x1021`) over bytes `[0..13]`
     */
    fun encodeBinaryMCodeFrame(
        cmdClass: Char,
        opcode: Int,
        sParam: Int,
        xMm: Float,
        yMm: Float,
        zMm: Float,
    ): ByteArray {
        val bb = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
        bb.put(0x4D.toByte())
        bb.put(0x43.toByte())
        bb.put(cmdClass.code.toByte())
        val mask = (if (sParam != 0) 1 else 0) or
            (if (abs(xMm) > 1e-4f) 2 else 0) or
            (if (abs(yMm) > 1e-4f) 4 else 0) or
            (if (abs(zMm) > 1e-4f) 8 else 0)
        bb.put(mask.toByte())
        bb.putShort(opcode.coerceIn(0, 65535).toShort())
        bb.putShort(sParam.coerceIn(0, 65535).toShort())
        bb.putShort((xMm * 100f).roundToInt().coerceIn(-32767, 32767).toShort())
        bb.putShort((yMm * 100f).roundToInt().coerceIn(-32767, 32767).toShort())
        bb.putShort((zMm * 100f).roundToInt().coerceIn(-32767, 32767).toShort())
        val raw = bb.array()
        var crc = 0xFFFF
        for (i in 0 until 14) {
            crc = crc xor ((raw[i].toInt() and 0xFF) shl 8)
            for (b in 0 until 8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x1021) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
        }
        raw[14] = ((crc ushr 8) and 0xFF).toByte()
        raw[15] = (crc and 0xFF).toByte()
        return raw
    }

    fun decodeBinaryMCodeFrame(frame16: ByteArray): String? {
        if (frame16.size < 16 || frame16[0] != 0x4D.toByte() || frame16[1] != 0x43.toByte()) return null
        var crc = 0xFFFF
        for (i in 0 until 14) {
            crc = crc xor ((frame16[i].toInt() and 0xFF) shl 8)
            for (b in 0 until 8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x1021) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
        }
        val expected = ((frame16[14].toInt() and 0xFF) shl 8) or (frame16[15].toInt() and 0xFF)
        if (crc != expected) return null
        val bb = ByteBuffer.wrap(frame16).order(ByteOrder.BIG_ENDIAN)
        val cls = bb.get(2).toInt().toChar()
        val mask = bb.get(3).toInt() and 0xFF
        val op = bb.getShort(4).toInt() and 0xFFFF
        val sVal = bb.getShort(6).toInt() and 0xFFFF
        val xm = bb.getShort(8).toFloat() / 100f
        val ym = bb.getShort(10).toFloat() / 100f
        val zm = bb.getShort(12).toFloat() / 100f
        return buildString {
            append(String.format(Locale.US, "%c%02d", cls, op))
            if ((mask and 1) != 0) append(" S$sVal")
            if ((mask and 2) != 0) append(String.format(Locale.US, " X%.2f", xm))
            if ((mask and 4) != 0) append(String.format(Locale.US, " Y%.2f", ym))
            if ((mask and 8) != 0) append(String.format(Locale.US, " Z%.2f", zm))
        }
    }

    fun showCamGcodePostProcessorDialog(
        activity: Activity,
        mesh: WavefrontObjMesh,
        onToolpathGenerated: (CamGcodeArtifact) -> Unit,
    ) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(activity)
        var selectedProfile = CamMachineProfile.FFF_3D_PRINTER
        var coolantOrFan = true
        var infillOn = true
        var selectedNozzleMm = 0.40f
        var selectedLayerMm = 0.20f
        var selectedInfillPct = 25
        var selectedPattern = CamInfillPattern.GYROID_WAVE

        val scroll = ScrollView(activity)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * d).roundToInt()
            setPadding(p, p, p, p)
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
        }
        scroll.addView(col)

        val profScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val profRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }

        val spanEt = EditText(activity).apply {
            typeface = tf; textSize = 11f
            setSingleLine(true)
            setText("80.0")
            hint = "Work Span (mm)"
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            background = SenviaUiChrome.roundedPanel(0xFF06161C.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (7 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (4 * d).roundToInt() }
        }
        val layersEt = EditText(activity).apply {
            typeface = tf; textSize = 11f
            setSingleLine(true)
            setText("14")
            hint = "Z-Slices"
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            background = SenviaUiChrome.roundedPanel(0xFF06161C.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (7 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (4 * d).roundToInt() }
        }
        val feedEt = EditText(activity).apply {
            typeface = tf; textSize = 11f
            setSingleLine(true)
            setText("720")
            hint = "Feed mm/m"
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            background = SenviaUiChrome.roundedPanel(0xFF06161C.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (7 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val sParamEt = EditText(activity).apply {
            typeface = tf; textSize = 11f
            setSingleLine(true)
            setText("12000")
            hint = "M-Code S-Param (Spindle RPM / Hotend °C / Laser PWM 0..1000)"
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            background = SenviaUiChrome.roundedPanel(0xFF06161C.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (7 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (6 * d).roundToInt()
            }
        }

        val summaryTv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 9.8f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(0xFF051318.toInt(), SenviaUiChrome.BORDER_TEAL, 11f * d, 1)
            setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (8 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (8 * d).roundToInt()
            }
        }

        fun makeField(initVal: String, hintStr: String, weight: Float = 1f, rightM: Int = (4 * d).roundToInt()): EditText = EditText(activity).apply {
            typeface = tf; textSize = 10.5f
            setSingleLine(true)
            setText(initVal)
            hint = hintStr
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            background = SenviaUiChrome.roundedPanel(0xFF06161C.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setPadding((8 * d).roundToInt(), (6 * d).roundToInt(), (8 * d).roundToInt(), (6 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply { rightMargin = rightM }
        }
        val flowEt = makeField("100", "Flow %")
        val surfWallEt = makeField("1.2", "Wall/Surf mm")
        val layerThickEt = makeField("0.20", "Layer mm", rightM = 0)
        val printSpdEt = makeField("55", "Print mm/s")
        val wallSpdEt = makeField("35", "Wall mm/s")
        val travelSpdEt = makeField("150", "Travel mm/s")
        val firstSpdEt = makeField("22", "1st-Lyr mm/s", rightM = 0)

        var latestArtifact: CamGcodeArtifact = generateCamProgram(mesh, selectedProfile)

        fun recomputePreview() {
            val sp = spanEt.text?.toString()?.toFloatOrNull() ?: selectedProfile.defaultWorkSpanMm
            val ly = layersEt.text?.toString()?.toIntOrNull() ?: selectedProfile.defaultLayerCount
            val fd = feedEt.text?.toString()?.toIntOrNull() ?: selectedProfile.defaultFeedMmMin
            val sv = sParamEt.text?.toString()?.toIntOrNull() ?: selectedProfile.defaultSpindleOrTemp
            val lThick = layerThickEt.text?.toString()?.toFloatOrNull() ?: selectedLayerMm
            val cfg = CamSlicerConfig(
                nozzleDiameterMm = selectedNozzleMm,
                layerThicknessMm = lThick,
                flowRatePercent = flowEt.text?.toString()?.toFloatOrNull() ?: 100f,
                infillDensityPercent = selectedInfillPct,
                infillPattern = selectedPattern,
                surfaceWallThicknessMm = surfWallEt.text?.toString()?.toFloatOrNull() ?: 1.2f,
                printSpeedMmSec = printSpdEt.text?.toString()?.toFloatOrNull() ?: 55f,
                outerWallSpeedMmSec = wallSpdEt.text?.toString()?.toFloatOrNull() ?: 35f,
                travelSpeedMmSec = travelSpdEt.text?.toString()?.toFloatOrNull() ?: 150f,
                firstLayerSpeedMmSec = firstSpdEt.text?.toString()?.toFloatOrNull() ?: 22f,
            )
            latestArtifact = generateCamProgram(mesh, selectedProfile, sp, ly, fd, sv, coolantOrFan, infillOn, cfg)
            val a = latestArtifact
            val sampleLines = a.gcodeText.lineSequence().filter { it.isNotBlank() && !it.startsWith("; ===") }.take(14).joinToString("\n")
            summaryTv.text = String.format(
                Locale.US,
                "CAM SUMMARY: %s • %d slices • G-Cmds=%d • M-Cmds=%d\n" +
                    "Cut=%.1f mm • Rapid=%.1f mm • Est=%ds • CRC32=%s • Binary M-Code=%d B\n\n" +
                    "--- RS-274 G-CODE / M-CODE HEAD ---\n%s\n\n" +
                    "--- ENCODED 16-BYTE M-CODE PACKETS (CRC-16-CCITT) ---\n%s",
                a.profile.shortBadge, a.layerCount, a.gCommandCount, a.mCommandCount,
                a.totalCutDistanceMm, a.totalRapidDistanceMm, a.estimatedSeconds, a.crc32Hex, a.encodedMCodeBinary.size,
                sampleLines,
                a.encodedMCodeHexPreview,
            )
        }

        lateinit var rebuildProfileButtons: () -> Unit
        rebuildProfileButtons = {
            profRow.removeAllViews()
            for (pr in CamMachineProfile.values()) {
                val sel = (pr == selectedProfile)
                profRow.addView(Button(activity).apply {
                    text = pr.shortBadge
                    typeface = tf; textSize = 10f; isAllCaps = false
                    minHeight = 0; minimumHeight = 0
                    setPadding((11 * d).roundToInt(), (8 * d).roundToInt(), (11 * d).roundToInt(), (8 * d).roundToInt())
                    background = SenviaUiChrome.roundedPanel(
                        if (sel) 0xFF194852.toInt() else 0xFF0A1D24.toInt(),
                        if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                        11f * d,
                        if (sel) 2 else 1,
                    )
                    setTextColor(if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        rightMargin = (6 * d).roundToInt()
                    }
                    setOnClickListener {
                        selectedProfile = pr
                        spanEt.setText(String.format(Locale.US, "%.1f", pr.defaultWorkSpanMm))
                        layersEt.setText("${pr.defaultLayerCount}")
                        feedEt.setText("${pr.defaultFeedMmMin}")
                        sParamEt.setText("${pr.defaultSpindleOrTemp}")
                        rebuildProfileButtons()
                        recomputePreview()
                    }
                })
            }
        }
        rebuildProfileButtons()
        profScroll.addView(profRow)
        col.addView(profScroll)

        val paramRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (8 * d).roundToInt(), 0, 0)
        }
        paramRow.addView(spanEt)
        paramRow.addView(layersEt)
        paramRow.addView(feedEt)
        col.addView(paramRow)
        col.addView(sParamEt)

        // Nozzle Size + Layer Thickness + Infill Density & Pattern Preset Rows
        fun addLabel(txt: String) {
            col.addView(TextView(activity).apply {
                typeface = tf; textSize = 9.6f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                setPadding(0, (7 * d).roundToInt(), 0, (2 * d).roundToInt())
                text = txt
            })
        }
        fun smallChip(lbl: String, sel: Boolean, onClick: () -> Unit): Button = Button(activity).apply {
            text = lbl; typeface = tf; textSize = 9.4f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((9 * d).roundToInt(), (6 * d).roundToInt(), (9 * d).roundToInt(), (6 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(
                if (sel) 0xFF194852.toInt() else 0xFF091B22.toInt(),
                if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                9f * d, if (sel) 2 else 1,
            )
            setTextColor(if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = (5 * d).roundToInt()
            }
            setOnClickListener { onClick() }
        }

        addLabel("Nozzle Size (mm) & Layer Thickness (mm):")
        val nozScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val nozRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var rebuildNozRow: () -> Unit
        rebuildNozRow = {
            nozRow.removeAllViews()
            for (nz in listOf(0.20f, 0.40f, 0.60f, 0.80f, 1.00f)) {
                val s = abs(selectedNozzleMm - nz) < 0.01f
                nozRow.addView(smallChip(String.format(Locale.US, "⌀%.2fmm", nz), s) {
                    selectedNozzleMm = nz
                    surfWallEt.setText(String.format(Locale.US, "%.2f", nz * 3f))
                    rebuildNozRow(); recomputePreview()
                })
            }
            for (lh in listOf(0.10f, 0.16f, 0.20f, 0.28f, 0.36f)) {
                val s = abs(selectedLayerMm - lh) < 0.01f
                nozRow.addView(smallChip(String.format(Locale.US, "L:%.2fmm", lh), s) {
                    selectedLayerMm = lh
                    layerThickEt.setText(String.format(Locale.US, "%.2f", lh))
                    val sp = spanEt.text?.toString()?.toFloatOrNull() ?: 76f
                    layersEt.setText("${(sp * 0.35f / lh).roundToInt().coerceIn(6, 120)}")
                    rebuildNozRow(); recomputePreview()
                })
            }
        }
        rebuildNozRow()
        nozScroll.addView(nozRow)
        col.addView(nozScroll)

        addLabel("Flow Rate (%), Surface/Wall Thickness (mm) & Exact Layer Height (mm):")
        val surfRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        surfRow.addView(flowEt); surfRow.addView(surfWallEt); surfRow.addView(layerThickEt)
        col.addView(surfRow)

        addLabel("Infill Density & Pattern:")
        val infScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val infRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var rebuildInfRow: () -> Unit
        rebuildInfRow = {
            infRow.removeAllViews()
            for (pct in listOf(0, 15, 25, 40, 60, 100)) {
                infRow.addView(smallChip("$pct%", selectedInfillPct == pct) {
                    selectedInfillPct = pct
                    infillOn = pct > 0
                    rebuildInfRow(); recomputePreview()
                })
            }
            for (pat in CamInfillPattern.values()) {
                infRow.addView(smallChip(pat.label, selectedPattern == pat) {
                    selectedPattern = pat
                    rebuildInfRow(); recomputePreview()
                })
            }
        }
        rebuildInfRow()
        infScroll.addView(infRow)
        col.addView(infScroll)

        addLabel("Movement Speeds (mm/s): Print / Outer Wall / Travel Rapid / 1st Layer:")
        val spdRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        spdRow.addView(printSpdEt); spdRow.addView(wallSpdEt); spdRow.addView(travelSpdEt); spdRow.addView(firstSpdEt)
        col.addView(spdRow)

        col.addView(Switch(activity).apply {
            typeface = tf; textSize = 10.4f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            text = "Emit Coolant / Air-Assist / PWM Fan M-Codes (M07/M08/M09/M106) "
            isChecked = coolantOrFan
            setOnCheckedChangeListener { _, chk ->
                coolantOrFan = chk
                recomputePreview()
            }
        })
        col.addView(Switch(activity).apply {
            typeface = tf; textSize = 10.4f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            text = "Include Interior Pocket / Infill Raster Passes "
            isChecked = infillOn
            setOnCheckedChangeListener { _, chk ->
                infillOn = chk
                recomputePreview()
            }
        })

        val mRefTv = TextView(activity).apply {
            typeface = tf; textSize = 9.4f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(0, (6 * d).roundToInt(), 0, 0)
            text = "Encoded M-Codes: " + MCODE_CATALOG.joinToString(" • ") { "${it.mnemonic}${if (it.defaultParam.isNotEmpty()) " ${it.defaultParam}" else ""}" }
        }
        col.addView(mRefTv)
        col.addView(summaryTv)
        recomputePreview()

        val dlg = AlertDialog.Builder(activity)
            .setTitle("⚙ 3D .OBJ -> G-Code & Binary M-Code CAM Post-Processor")
            .setView(scroll)
            .setPositiveButton("💾 Export .gcode + .mbin & Preview 3D Path") { _, _ ->
                recomputePreview()
                val art = latestArtifact
                onToolpathGenerated(art)
                runCatching {
                    val outDir = File(AndroidWorkspaceStorage(activity).sharedRoot(), "CAD/GCode").apply { this.mkdirs() }
                    val safeStem = mesh.title.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "senvia_part" }
                    val gFile = File(outDir, "${safeStem}_${art.profile.name.lowercase(Locale.US)}.gcode")
                    val mFile = File(outDir, "${safeStem}_${art.profile.name.lowercase(Locale.US)}.mbin")
                    gFile.writeText(art.gcodeText, StandardCharsets.UTF_8)
                    mFile.writeBytes(art.encodedMCodeBinary)
                    Toast.makeText(
                        activity,
                        "Exported ${gFile.name} (${art.gCommandCount} G / ${art.mCommandCount} M cmds) & ${mFile.name} -> ${outDir.absolutePath}",
                        Toast.LENGTH_LONG,
                    ).show()
                }.onFailure { err ->
                    Toast.makeText(activity, "G-Code export failed: ${err.message}", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("🔄 Refresh Slice") { _, _ -> }
            .setNegativeButton("Close", null)
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            recomputePreview()
            onToolpathGenerated(latestArtifact)
        }
    }
}
