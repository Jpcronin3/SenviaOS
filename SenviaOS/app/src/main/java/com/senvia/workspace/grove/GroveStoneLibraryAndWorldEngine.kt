package com.senvia.workspace.grove

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Zero-allocation 2D Screen-Space Coarse Z-Buffer (`160 x 120` cells) for Sanctuary Grove.
 * Solid structures (Stone Grove Library walls, Sanctuary pillars/altar, basalt boulders,
 * tree trunks, and Steward torso) write their camera-space depth `depthM` here so sprites
 * (falling leaves, pollen/dragonflies), pond fish, and background props NEVER x-ray through
 * solid foreground objects!
 */
object GroveSceneDepthBuffer {
    private const val GRID_W = 160
    private const val GRID_H = 120
    private val depthCells = FloatArray(GRID_W * GRID_H)
    private var screenW: Float = 1f
    private var screenH: Float = 1f
    private var active: Boolean = false

    fun beginFrame(w: Float, h: Float, enabled: Boolean) {
        screenW = w.coerceAtLeast(1f)
        screenH = h.coerceAtLeast(1f)
        active = enabled
        if (enabled) {
            depthCells.fill(99999f)
        }
    }

    fun writeSolidScreenRect(leftPx: Float, topPx: Float, rightPx: Float, bottomPx: Float, depthM: Float) {
        if (!active || depthM <= 0.15f) return
        val gx0 = ((min(leftPx, rightPx) / screenW) * GRID_W).toInt().coerceIn(0, GRID_W - 1)
        val gx1 = ((max(leftPx, rightPx) / screenW) * GRID_W).toInt().coerceIn(0, GRID_W - 1)
        val gy0 = ((min(topPx, bottomPx) / screenH) * GRID_H).toInt().coerceIn(0, GRID_H - 1)
        val gy1 = ((max(topPx, bottomPx) / screenH) * GRID_H).toInt().coerceIn(0, GRID_H - 1)
        for (gy in gy0..gy1) {
            val rowOff = gy * GRID_W
            for (gx in gx0..gx1) {
                if (depthM < depthCells[rowOff + gx]) {
                    depthCells[rowOff + gx] = depthM
                }
            }
        }
    }

    fun writeSolidScreenCircle(cxPx: Float, cyPx: Float, radPx: Float, depthM: Float) {
        if (!active || depthM <= 0.15f || radPx <= 1.2f) return
        writeSolidScreenRect(cxPx - radPx * 0.82f, cyPx - radPx * 0.82f, cxPx + radPx * 0.82f, cyPx + radPx * 0.82f, depthM)
    }

    fun writeSolidCapsule(x0: Float, y0: Float, x1: Float, y1: Float, halfWidthPx: Float, depthM: Float) {
        if (!active || depthM <= 0.15f || halfWidthPx <= 1.0f) return
        val steps = 5
        for (s in 0..steps) {
            val t = s.toFloat() / steps.toFloat()
            val px = x0 + (x1 - x0) * t
            val py = y0 + (y1 - y0) * t
            writeSolidScreenRect(px - halfWidthPx, py - halfWidthPx, px + halfWidthPx, py + halfWidthPx, depthM)
        }
    }

    fun isOccluded(sx: Float, sy: Float, candidateDepthM: Float, marginM: Float = 0.24f): Boolean {
        if (!active || candidateDepthM <= 0.15f) return false
        val gx = ((sx / screenW) * GRID_W).toInt()
        val gy = ((sy / screenH) * GRID_H).toInt()
        if (gx !in 0 until GRID_W || gy !in 0 until GRID_H) return false
        val solidDepth = depthCells[gy * GRID_W + gx]
        return candidateDepthM > (solidDepth + marginM)
    }
}

/**
 * Dynamic Warm 2200K Brass Lantern Point-Light carried in the Steward's right hand.
 * Illuminates the Steward's cloak/hood/staff, ground & rock tiles, mushrooms, tree trunks,
 * stone masonry, and nearby animals with smooth inverse-square warm amber radiance!
 */
object StewardLanternLighting {
    enum class LanternState {
        UNLIT_STANDBY,
        LIT_STEADY,
        LOW_FUEL_FLICKER,
        EMPTY_NEEDS_FUEL,
    }

    const val FUEL_BURN_PER_SEC: Float = 1.0f / 360.0f // ~6 minutes continuous botanical oil burn
    const val LOW_FUEL_THRESHOLD01: Float = 0.18f

    @Volatile var lanternEnabled: Boolean = false
    @Volatile var state: LanternState = LanternState.UNLIT_STANDBY
    @Volatile var fuelLevel01: Float = 0.85f
    @Volatile var worldX: Float = 18.0f
    @Volatile var worldY: Float = 1.15f
    @Volatile var worldZ: Float = 18.0f
    @Volatile var flickerGain: Float = 1.0f
    private const val RANGE_SQ_M2 = 210.0f // ~14.5 m wide warm illumination radius (2x wider beam!)
    private const val RANGE_WISP_SQ_M2 = 22.0f // ~4.7 m wisp glow radius

    @Volatile var wispCount: Int = 0
    val wispX = FloatArray(5)
    val wispY = FloatArray(5)
    val wispZ = FloatArray(5)
    val wispR = FloatArray(5)
    val wispG = FloatArray(5)
    val wispB = FloatArray(5)
    val wispGain = FloatArray(5)

    fun refillFuel(target01: Float = 1.0f) {
        fuelLevel01 = max(fuelLevel01, target01.coerceIn(0f, 1f))
        if (!lanternEnabled && state == LanternState.EMPTY_NEEDS_FUEL && fuelLevel01 > 0.001f) {
            state = LanternState.UNLIT_STANDBY
        }
    }

    fun stepFuelAndSyncState(
        steward: StewardTraversalState,
        hasEquippedLantern: Boolean,
        dtSec: Float,
        simTimeSec: Float,
    ) {
        if (!hasEquippedLantern || !steward.lanternLit) {
            lanternEnabled = false
            state = if (fuelLevel01 <= 0.001f) LanternState.EMPTY_NEEDS_FUEL else LanternState.UNLIT_STANDBY
            flickerGain = 0f
            updateFromSteward(steward, simTimeSec)
            return
        }
        if (dtSec > 0f) {
            fuelLevel01 = (fuelLevel01 - dtSec * FUEL_BURN_PER_SEC).coerceAtLeast(0f)
        }
        if (fuelLevel01 <= 0.001f) {
            fuelLevel01 = 0f
            steward.lanternLit = false
            lanternEnabled = false
            state = LanternState.EMPTY_NEEDS_FUEL
            flickerGain = 0f
        } else if (fuelLevel01 <= LOW_FUEL_THRESHOLD01) {
            lanternEnabled = true
            state = LanternState.LOW_FUEL_FLICKER
        } else {
            lanternEnabled = true
            state = LanternState.LIT_STEADY
        }
        updateFromSteward(steward, simTimeSec)
    }

    fun chipLabel(): String {
        val pct = (fuelLevel01 * 100f).roundToInt().coerceIn(0, 100)
        return when (state) {
            LanternState.LIT_STEADY -> "🏮 Lit ${pct}%"
            LanternState.LOW_FUEL_FLICKER -> "🏮 Low ${pct}%"
            LanternState.EMPTY_NEEDS_FUEL -> "🏮 Empty (Refill)"
            LanternState.UNLIT_STANDBY -> "🏮 Off ${pct}%"
        }
    }

    fun toggleOrRefillFromUi(sim: SanctuaryGroveSimulation): String {
        // Explicit user toggle equips the Steward's traveling brass lantern so UI & 3D state NEVER diverge.
        SanctuaryStewardshipQuestEngine.hasBrassLantern = true
        if (fuelLevel01 <= 0.005f || state == LanternState.EMPTY_NEEDS_FUEL) {
            refillFuel(1.0f)
            sim.steward.lanternLit = true
            stepFuelAndSyncState(sim.steward, hasEquippedLantern = true, dtSec = 0f, simTimeSec = sim.solver.simTimeSec)
            return "🏮 Refilled lantern oil (100%) & lit"
        }
        val nextLit = !lanternEnabled
        sim.steward.lanternLit = nextLit
        stepFuelAndSyncState(sim.steward, hasEquippedLantern = true, dtSec = 0f, simTimeSec = sim.solver.simTimeSec)
        return chipLabel()
    }

    fun updateFromSteward(steward: StewardTraversalState, simTimeSec: Float) {
        val fwdX = cos(steward.headingRad)
        val fwdZ = sin(steward.headingRad)
        val rightX = -fwdZ
        val rightZ = fwdX
        worldX = steward.x + rightX * 0.25f + fwdX * 0.22f
        worldY = steward.y + 1.06f
        worldZ = steward.z + rightZ * 0.25f + fwdZ * 0.22f
        flickerGain = when {
            !lanternEnabled -> 0f
            state == LanternState.LOW_FUEL_FLICKER -> {
                val lowFrac = (fuelLevel01 / LOW_FUEL_THRESHOLD01).coerceIn(0f, 1f)
                (0.52f + 0.48f * lowFrac) * (0.76f + 0.24f * sin(simTimeSec * 17.5f) * cos(simTimeSec * 23.1f))
            }
            else -> 0.94f + 0.06f * sin(simTimeSec * 8.4f) + 0.03f * cos(simTimeSec * 13.7f)
        }
    }

    fun updateWispLights(entities: List<KeystoneEntityState>, simTimeSec: Float) {
        val n = min(5, entities.size)
        for (i in 0 until n) {
            val e = entities[i]
            wispX[i] = e.x
            wispY[i] = e.renderY
            wispZ[i] = e.z
            val rgb = e.accentArgb and 0x00FFFFFF
            wispR[i] = ((rgb ushr 16) and 0xFF) / 255.0f
            wispG[i] = ((rgb ushr 8) and 0xFF) / 255.0f
            wispB[i] = (rgb and 0xFF) / 255.0f
            val pulse = 0.86f + 0.14f * sin(simTimeSec * 3.8f + i * 1.4f)
            wispGain[i] = (e.alpha * (0.85f + 0.35f * e.stewardBond01) * pulse).coerceIn(0.25f, 1.35f)
        }
        wispCount = n
    }

    fun evaluateWarmth01(wx: Float, wy: Float, wz: Float, nightBoost: Float = 1.0f): Float {
        if (!lanternEnabled) return 0f
        val dx = wx - worldX
        val dy = (wy - worldY) * 0.85f
        val dz = wz - worldZ
        val d2 = dx * dx + dy * dy + dz * dz
        if (d2 >= RANGE_SQ_M2) return 0f
        val edge = (1.0f - d2 / RANGE_SQ_M2).coerceIn(0f, 1f)
        val atten = (0.64f * edge * edge) / (1.0f + 0.10f * d2)
        return (atten * flickerGain * nightBoost).coerceIn(0f, 0.72f)
    }

    fun illuminateArgb(baseArgb: Int, wx: Float, wy: Float, wz: Float, sunAboveHorizon: Boolean): Int {
        val hasLantern = lanternEnabled
        val nW = wispCount
        if (!hasLantern && nW <= 0) return baseArgb
        var addR = 0f
        var addG = 0f
        var addB = 0f
        if (hasLantern) {
            val nightBoost = if (sunAboveHorizon) 0.52f else 1.15f
            val w = evaluateWarmth01(wx, wy, wz, nightBoost)
            if (w > 0.012f) {
                addR += 74f * w
                addG += 50f * w
                addB += 16f * w
            }
        }
        if (nW > 0) {
            val wispScale = if (sunAboveHorizon) 0.55f else 1.22f
            for (i in 0 until nW) {
                val dx = wx - wispX[i]
                val dy = (wy - wispY[i]) * 0.80f
                val dz = wz - wispZ[i]
                val d2 = dx * dx + dy * dy + dz * dz
                if (d2 < RANGE_WISP_SQ_M2) {
                    val edge = (1.0f - d2 / RANGE_WISP_SQ_M2).coerceIn(0f, 1f)
                    val atten = ((0.96f * edge * edge) / (1.0f + 0.42f * d2)) * wispGain[i] * wispScale
                    addR += (95f + 135f * wispR[i]) * atten
                    addG += (95f + 135f * wispG[i]) * atten
                    addB += (95f + 135f * wispB[i]) * atten
                }
            }
        }
        if (addR <= 1f && addG <= 1f && addB <= 1f) return baseArgb
        val a = (baseArgb ushr 24) and 0xFF
        val r = (((baseArgb ushr 16) and 0xFF) + addR.toInt()).coerceIn(0, 255)
        val g = (((baseArgb ushr 8) and 0xFF) + addG.toInt()).coerceIn(0, 255)
        val b = ((baseArgb and 0xFF) + addB.toInt()).coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun drawGroundLanternPool(
        canvas: Canvas,
        steward: StewardTraversalState,
        sunAboveHorizon: Boolean,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
    ) {
        if (!lanternEnabled) return
        val p = FloatArray(4)
        projector(worldX, steward.y + 0.03f, worldZ, p)
        if (p[3] <= 0f) return
        val sc = p[2].coerceIn(0.15f, 6.0f)
        val radPx = (3.4f * 32f * d * sc).coerceIn(14f * d, 210f * d)
        val peakAlpha = (if (sunAboveHorizon) 68f else 142f * flickerGain).toInt().coerceIn(32, 168)
        fillPaint.shader = RadialGradient(
            p[0],
            p[1],
            radPx,
            intArrayOf(
                Color.argb(peakAlpha, 255, 224, 130),
                Color.argb((peakAlpha * 0.62f).toInt(), 255, 174, 68),
                Color.argb((peakAlpha * 0.22f).toInt(), 238, 128, 36),
                0x00000000,
            ),
            floatArrayOf(0f, 0.28f, 0.62f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawOval(p[0] - radPx, p[1] - radPx * 0.56f, p[0] + radPx, p[1] + radPx * 0.56f, fillPaint)
        fillPaint.shader = null
        // 6 subtle brass-mullion radial light spokes projecting warm rays from the hexagonal lantern cage
        val spokeAlpha = (peakAlpha * 0.34f).toInt().coerceIn(12, 64)
        fillPaint.color = Color.argb(spokeAlpha, 255, 218, 124)
        val rayPath = Path()
        for (k in 0 until 6) {
            val a0 = k * (PI.toFloat() / 3.0f) - 0.16f
            val a1 = a0 + 0.32f
            rayPath.reset()
            rayPath.moveTo(p[0], p[1])
            rayPath.lineTo(p[0] + cos(a0) * radPx * 0.88f, p[1] + sin(a0) * radPx * 0.88f * 0.56f)
            rayPath.lineTo(p[0] + cos(a1) * radPx * 0.88f, p[1] + sin(a1) * radPx * 0.88f * 0.56f)
            rayPath.close()
            canvas.drawPath(rayPath, fillPaint)
        }
        // Crisp inner golden contact halo right beneath the lantern
        fillPaint.color = Color.argb((peakAlpha * 0.72f).toInt().coerceIn(28, 130), 255, 238, 173)
        canvas.drawOval(p[0] - radPx * 0.22f, p[1] - radPx * 0.12f, p[0] + radPx * 0.22f, p[1] + radPx * 0.12f, fillPaint)
    }

    private val wispPoolProj = FloatArray(4)
    private val wispPoolColors = IntArray(4)
    private val wispPoolStops = floatArrayOf(0f, 0.30f, 0.68f, 1f)

    fun drawWispGroundLightPoolsSw(
        canvas: Canvas,
        entities: List<KeystoneEntityState>,
        reg: GroveFieldRegistry,
        sunAboveHorizon: Boolean,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
    ) {
        val p = wispPoolProj
        val cols = wispPoolColors
        val stops = wispPoolStops
        for (i in entities.indices) {
            val e = entities[i]
            val gy = reg.terrainHeightAt(e.x, e.z) + 0.024f
            projector(e.x, gy, e.z, p)
            if (p[3] <= 0.15f || p[3] > 38f) continue
            val hAbove = (e.renderY - gy).coerceAtLeast(0.25f)
            val hAtten = (1.15f / (0.65f + hAbove * 0.65f)).coerceIn(0.32f, 1.15f)
            val sc = p[2].coerceIn(0.12f, 6.0f)
            val radPx = ((1.9f + 0.5f * e.stewardBond01) * 32f * d * sc).coerceIn(12f * d, 132f * d)
            val baseRgb = e.accentArgb and 0x00FFFFFF
            val peakAlpha = ((if (sunAboveHorizon) 58f else 128f) * hAtten * e.alpha).toInt().coerceIn(18, 148)
            val rCore = min(255, ((baseRgb ushr 16) and 0xFF) + 90)
            val gCore = min(255, ((baseRgb ushr 8) and 0xFF) + 90)
            val bCore = min(255, (baseRgb and 0xFF) + 90)
            cols[0] = Color.argb(peakAlpha, rCore, gCore, bCore)
            cols[1] = baseRgb or ((peakAlpha * 0.55f).toInt().coerceIn(8, 90) shl 24)
            cols[2] = baseRgb or ((peakAlpha * 0.18f).toInt().coerceIn(4, 34) shl 24)
            cols[3] = 0x00000000
            fillPaint.shader = RadialGradient(p[0], p[1], radPx, cols, stops, Shader.TileMode.CLAMP)
            canvas.drawOval(p[0] - radPx, p[1] - radPx * 0.56f, p[0] + radPx, p[1] + radPx * 0.56f, fillPaint)
            fillPaint.shader = null
        }
    }
}

/**
 * Detailed Walkable 3D Cut-Stone Architecture: **The Grove Library** (`GroveStoneLibraryStructure`).
 * Features a 3-tier ashlar granite plinth, mortared stone walls with buttresses, 4 fluted Doric columns,
 * arched keystone portal, carved pediment with golden compass-and-scroll relief, pitched slate-and-copper
 * roof, glowing amber clerestory windows, and interior scroll alcoves!
 */
class GroveStoneLibraryStructure {
    var centerX: Float = 27.2f
    var centerZ: Float = 9.4f
    var baseGroundY: Float = 0.4f
    var presentInSector: Boolean = true

    private val p0 = FloatArray(4)
    private val p1 = FloatArray(4)
    private val p2 = FloatArray(4)
    private val p3 = FloatArray(4)
    private val stonePath = Path()

    fun syncForWorld(reg: GroveFieldRegistry, sectorHasLibrary: Boolean = true) {
        presentInSector = sectorHasLibrary
        centerX = reg.worldExtentX() * 0.76f
        centerZ = reg.worldExtentZ() * 0.26f
        baseGroundY = reg.terrainHeightAt(centerX, centerZ)
    }

    fun isStewardAtEntrance(steward: StewardTraversalState): Boolean {
        if (!presentInSector) return false
        return hypot(steward.x - centerX, steward.z - centerZ) <= 5.2f
    }

    fun cameraDepthFrom(camDepthFnCenterX: Float, camDepthFnCenterZ: Float): Float =
        hypot(centerX - camDepthFnCenterX, centerZ - camDepthFnCenterZ)

    fun drawStoneGroveLibrary3D(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        solar: SolarTraversalTracker,
        simTimeSec: Float,
        cameraMode: GroveCameraMode,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
        cleanViewMode: Boolean = false,
        rig: ThirdPersonCameraRig? = null,
        steward: StewardTraversalState? = null,
    ) {
        if (!presentInSector) return
        baseGroundY = reg.terrainHeightAt(centerX, centerZ)
        val sunL = if (solar.sunAboveHorizon) (0.55f + 0.45f * sin(solar.solarElevationRad)).coerceIn(0.45f, 1.05f) else 0.30f
        val halfW = 3.1f
        val halfD = 2.4f
        val wallH = 2.85f
        val roofPeakH = 4.15f

        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
            projector(centerX - halfW, baseGroundY + 0.1f, centerZ - halfD, p0)
            projector(centerX + halfW, baseGroundY + 0.1f, centerZ + halfD, p2)
            if (p0[3] <= 0f || p2[3] <= 0f) return
            val l = min(p0[0], p2[0]); val r = max(p0[0], p2[0])
            val t = min(p0[1], p2[1]); val b = max(p0[1], p2[1])
            fillPaint.shader = null
            fillPaint.color = 0xEE525E66.toInt()
            canvas.drawRoundRect(l - 4f * d, t - 4f * d, r + 4f * d, b + 4f * d, 4f * d, 4f * d, fillPaint)
            fillPaint.color = 0xEE37474F.toInt()
            canvas.drawRect(l, t, r, b, fillPaint)
            linePaint.color = SenviaUiChrome.ACCENT_GOLD
            linePaint.strokeWidth = 1.6f * d
            canvas.drawRect(l, t, r, b, linePaint)
            if (!cleanViewMode) {
                badgePaint.color = SenviaUiChrome.ACCENT_GOLD
                canvas.drawText("🏛 GROVE LIBRARY", l + 4f * d, (t + b) * 0.5f + 3f * d, badgePaint)
            }
            return
        }

        // 1) 3-Tier Cut-Granite Stepped Plinth Foundation
        GrovePiTessellationMath.beginTriangleBatch()
        for (tier in 0..2) {
            val expand = (2 - tier) * 0.36f
            val yBot = baseGroundY + tier * 0.14f
            val yTop = yBot + 0.14f
            val xL = centerX - halfW - expand
            val xR = centerX + halfW + expand
            val zF = centerZ + halfD + expand
            val zB = centerZ - halfD - expand
            val baseStone = if (tier % 2 == 0) 0xFF7B878E.toInt() else 0xFF69757C.toInt()
            val litTop = StewardLanternLighting.illuminateArgb(
                GrovePiTessellationMath.scaleColorRgb(baseStone, sunL * 1.06f, 255),
                centerX, yTop, zF, solar.sunAboveHorizon,
            )
            val litFront = StewardLanternLighting.illuminateArgb(
                GrovePiTessellationMath.scaleColorRgb(baseStone, sunL * 0.84f, 255),
                centerX, yBot, zF, solar.sunAboveHorizon,
            )
            // Top step terrace
            projector(xL, yTop, zB, p0); projector(xR, yTop, zB, p1)
            projector(xR, yTop, zF, p2); projector(xL, yTop, zF, p3)
            if (p0[3] > 0.25f && p1[3] > 0.25f && p2[3] > 0.25f && p3[3] > 0.25f) {
                GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], litTop, p1[0], p1[1], litTop, p2[0], p2[1], litTop, p3[0], p3[1], litTop)
            }
            // Front step riser
            projector(xL, yBot, zF, p0); projector(xR, yBot, zF, p1)
            projector(xR, yTop, zF, p2); projector(xL, yTop, zF, p3)
            if (p0[3] > 0.25f && p1[3] > 0.25f && p2[3] > 0.25f && p3[3] > 0.25f) {
                GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], litFront, p1[0], p1[1], litFront, p2[0], p2[1], litFront, p3[0], p3[1], litFront)
            }
        }

        val plinthTopY = baseGroundY + 0.42f
        val eaveY = plinthTopY + wallH
        val ridgeY = plinthTopY + roofPeakH
        val xL = centerX - halfW
        val xR = centerX + halfW
        val zB = centerZ - halfD
        val zF = centerZ + halfD

        // 2) Solid Cut-Ashlar Rear, Left, Right & Front Flanking Masonry Walls (writing depths to GroveSceneDepthBuffer!)
        val wallBaseCol = 0xFF8D99A0.toInt()
        val walls = arrayOf(
            // Rear wall
            floatArrayOf(xL, zB, xR, zB, 0.76f),
            // Left buttressed wall
            floatArrayOf(xL, zB, xL, zF, 0.86f),
            // Right buttressed wall
            floatArrayOf(xR, zF, xR, zB, 0.92f),
            // Front-left masonry pier (leaves arched center portal open!)
            floatArrayOf(xL, zF, centerX - 1.05f, zF, 1.00f),
            // Front-right masonry pier
            floatArrayOf(centerX + 1.05f, zF, xR, zF, 1.00f),
        )
        for (wSpec in walls) {
            projector(wSpec[0], plinthTopY, wSpec[1], p0)
            projector(wSpec[2], plinthTopY, wSpec[3], p1)
            projector(wSpec[2], eaveY, wSpec[3], p2)
            projector(wSpec[0], eaveY, wSpec[1], p3)
            if (p0[3] > 0.25f && p1[3] > 0.25f && p2[3] > 0.25f && p3[3] > 0.25f) {
                val mx = 0.5f * (wSpec[0] + wSpec[2])
                val mz = 0.5f * (wSpec[1] + wSpec[3])
                val wCol = StewardLanternLighting.illuminateArgb(
                    GrovePiTessellationMath.scaleColorRgb(wallBaseCol, sunL * wSpec[4], 255),
                    mx, plinthTopY + 1.2f, mz, solar.sunAboveHorizon,
                )
                GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], wCol, p1[0], p1[1], wCol, p2[0], p2[1], wCol, p3[0], p3[1], wCol)
                val minDepth = min(min(p0[3], p1[3]), min(p2[3], p3[3]))
                GroveSceneDepthBuffer.writeSolidScreenRect(
                    min(min(p0[0], p1[0]), min(p2[0], p3[0])),
                    min(min(p0[1], p1[1]), min(p2[1], p3[1])),
                    max(max(p0[0], p1[0]), max(p2[0], p3[0])),
                    max(max(p0[1], p1[1]), max(p2[1], p3[1])),
                    minDepth,
                )
            }
        }

        // Front Lintel above arched portal + Carved Triangular Stone Pediment + Pitched Slate-Copper Roof!
        val portalTopY = plinthTopY + 2.05f
        projector(centerX - 1.08f, portalTopY, zF, p0)
        projector(centerX + 1.08f, portalTopY, zF, p1)
        projector(centerX + 1.08f, eaveY, zF, p2)
        projector(centerX - 1.08f, eaveY, zF, p3)
        if (p0[3] > 0.25f && p1[3] > 0.25f && p2[3] > 0.25f && p3[3] > 0.25f) {
            val lCol = StewardLanternLighting.illuminateArgb(
                GrovePiTessellationMath.scaleColorRgb(0xFF9AA5AC.toInt(), sunL, 255),
                centerX, portalTopY, zF, solar.sunAboveHorizon,
            )
            GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], lCol, p1[0], p1[1], lCol, p2[0], p2[1], lCol, p3[0], p3[1], lCol)
        }

        // Walk-In & Sightline Architectural Cutaway Mode: keep roof translucent when Steward enters OR roof blocks camera ray!
        val stDxLib = abs(SanctuaryInteractiveWorldDirector.lastStewardX - centerX)
        val stDzLib = abs(SanctuaryInteractiveWorldDirector.lastStewardZ - centerZ)
        val cutawayActive = if (rig != null && steward != null) {
            rig.shouldCutawayStructureRoof(centerX, centerZ, halfW, halfD, baseGroundY, ridgeY, steward)
        } else {
            (stDxLib < halfW - 0.15f && stDzLib < halfD + 0.10f)
        }
        val roofAlpha = if (cutawayActive) 72 else 255

        // Coffered Ivory & Slate Reading-Room Floor + Warm Mahogany Rear Sanctuary Alcove Wall
        val inXL = xL + 0.28f
        val inXR = xR - 0.28f
        val inZB = zB + 0.28f
        val inZF = zF - 0.16f
        val glowFlicker = 0.90f + 0.10f * sin(simTimeSec * 4.6f)
        val floorIvory = Color.rgb((188 * glowFlicker).toInt(), (168 * glowFlicker).toInt(), 136)
        val floorSlate = Color.rgb((92 * glowFlicker).toInt(), (84 * glowFlicker).toInt(), 76)
        for (gx in 0 until 4) {
            val fx0 = inXL + (inXR - inXL) * (gx / 4f)
            val fx1 = inXL + (inXR - inXL) * ((gx + 1) / 4f)
            for (gz in 0 until 3) {
                val fz0 = inZB + (inZF - inZB) * (gz / 3f)
                val fz1 = inZB + (inZF - inZB) * ((gz + 1) / 3f)
                projector(fx0, plinthTopY + 0.03f, fz0, p0)
                projector(fx1, plinthTopY + 0.03f, fz0, p1)
                projector(fx1, plinthTopY + 0.03f, fz1, p2)
                projector(fx0, plinthTopY + 0.03f, fz1, p3)
                if (p0[3] > 0.25f && p1[3] > 0.25f && p2[3] > 0.25f && p3[3] > 0.25f) {
                    val tileCol = if ((gx + gz) % 2 == 0) floorIvory else floorSlate
                    GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], tileCol, p1[0], p1[1], tileCol, p2[0], p2[1], tileCol, p3[0], p3[1], tileCol)
                }
            }
        }
        // Warm illuminated rear mahogany library wall visible through portal & cutaway
        projector(inXL, plinthTopY + 0.04f, inZB + 0.08f, p0)
        projector(inXR, plinthTopY + 0.04f, inZB + 0.08f, p1)
        projector(inXR, eaveY - 0.12f, inZB + 0.08f, p2)
        projector(inXL, eaveY - 0.12f, inZB + 0.08f, p3)
        if (p0[3] > 0.25f && p1[3] > 0.25f && p2[3] > 0.25f && p3[3] > 0.25f) {
            val hallBot = Color.rgb((94 * glowFlicker).toInt(), (62 * glowFlicker).toInt(), 36)
            val hallTop = Color.rgb((168 * glowFlicker).toInt(), (118 * glowFlicker).toInt(), 58)
            GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], hallBot, p1[0], p1[1], hallBot, p2[0], p2[1], hallTop, p3[0], p3[1], hallTop)
        }

        // Front & Rear Pediment Gables + Left & Right Pitched Slate Roof Slopes (auto-cutaway translucent when Steward enters!)
        val roofColL = GrovePiTessellationMath.scaleColorRgb(0xFF344955.toInt(), sunL * 1.05f, roofAlpha)
        val roofColR = GrovePiTessellationMath.scaleColorRgb(0xFF283842.toInt(), sunL * 0.86f, roofAlpha)
        val pedCol = StewardLanternLighting.illuminateArgb(
            GrovePiTessellationMath.scaleColorRgb(0xFFA6B1B7.toInt(), sunL * 1.04f, roofAlpha),
            centerX, eaveY + 0.5f, zF, solar.sunAboveHorizon,
        )
        // Front pediment triangle
        projector(xL - 0.24f, eaveY, zF + 0.22f, p0)
        projector(xR + 0.24f, eaveY, zF + 0.22f, p1)
        projector(centerX, ridgeY, zF + 0.22f, p2)
        if (p0[3] > 0.25f && p1[3] > 0.25f && p2[3] > 0.25f) {
            GrovePiTessellationMath.pushTriangle(p0[0], p0[1], pedCol, p1[0], p1[1], pedCol, p2[0], p2[1], pedCol)
        }
        // Rear pediment gable so rear view never exposes open rafters
        projector(xR + 0.24f, eaveY, zB - 0.20f, p0)
        projector(xL - 0.24f, eaveY, zB - 0.20f, p1)
        projector(centerX, ridgeY, zB - 0.20f, p2)
        if (p0[3] > 0.25f && p1[3] > 0.25f && p2[3] > 0.25f) {
            val dRearPed = (p0[3] + p1[3] + p2[3]) / 3.0f
            GrovePiTessellationMath.pushDepthSortedTriangle(p0[0], p0[1], pedCol, p1[0], p1[1], pedCol, p2[0], p2[1], pedCol, dRearPed)
        }
        // Left & Right Pitched Slate Roof Slopes with true camera-depth sorting + solid depth-buffer occlusion!
        // Draw farther roof slope BEFORE nearer roof slope so back slope geometry never bleeds over front slope!
        projector(centerX - halfW * 0.5f, 0.5f * (eaveY + ridgeY), centerZ, p0)
        val leftRoofDepth = p0[3]
        projector(centerX + halfW * 0.5f, 0.5f * (eaveY + ridgeY), centerZ, p1)
        val rightRoofDepth = p1[3]

        fun emitRoofSlope(isLeft: Boolean) {
            if (isLeft) {
                projector(xL - 0.26f, eaveY, zB - 0.22f, p0)
                projector(xL - 0.26f, eaveY, zF + 0.24f, p1)
                projector(centerX, ridgeY, zF + 0.24f, p2)
                projector(centerX, ridgeY, zB - 0.22f, p3)
            } else {
                projector(xR + 0.26f, eaveY, zF + 0.24f, p0)
                projector(xR + 0.26f, eaveY, zB - 0.22f, p1)
                projector(centerX, ridgeY, zB - 0.22f, p2)
                projector(centerX, ridgeY, zF + 0.24f, p3)
            }
            val rCol = if (isLeft) roofColL else roofColR
            if (p0[3] > 0.25f && p1[3] > 0.25f && p2[3] > 0.25f && p3[3] > 0.25f) {
                GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], rCol, p1[0], p1[1], rCol, p2[0], p2[1], rCol, p3[0], p3[1], rCol)
                if (!cutawayActive) {
                    val minD = min(min(p0[3], p1[3]), min(p2[3], p3[3]))
                    GroveSceneDepthBuffer.writeSolidScreenRect(
                        min(min(p0[0], p1[0]), min(p2[0], p3[0])),
                        min(min(p0[1], p1[1]), min(p2[1], p3[1])),
                        max(max(p0[0], p1[0]), max(p2[0], p3[0])),
                        max(max(p0[1], p1[1]), max(p2[1], p3[1])),
                        minD,
                    )
                }
            }
        }
        if (leftRoofDepth >= rightRoofDepth) {
            emitRoofSlope(true)
            emitRoofSlope(false)
        } else {
            emitRoofSlope(false)
            emitRoofSlope(true)
        }

        GrovePiTessellationMath.flushTriangleBatch(
            canvas = canvas,
            fillPaint = fillPaint,
            drawWireEdges = false,
            wireColor = 0,
            wireWidthPx = 0f,
            linePaint = linePaint,
        )

        // 3) Ashlar Stone Mortar Courses, 4 Fluted Stone Columns, Carved Keystone Arch & Glowing Clerestory Windows!
        linePaint.style = Paint.Style.STROKE
        for (course in 1..5) {
            val cy = plinthTopY + course * (wallH / 6f)
            projector(xL, cy, zF, p0); projector(centerX - 1.06f, cy, zF, p1)
            if (p0[3] > 0.3f && p1[3] > 0.3f) {
                linePaint.color = 0x6637474F
                linePaint.strokeWidth = 0.85f * d
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
            }
            projector(centerX + 1.06f, cy, zF, p0); projector(xR, cy, zF, p1)
            if (p0[3] > 0.3f && p1[3] > 0.3f) {
                linePaint.color = 0x6637474F
                linePaint.strokeWidth = 0.85f * d
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
            }
        }

        // 4 Fluted Porch Columns along zF + 0.34m
        for (colXOff in floatArrayOf(-2.45f, -1.25f, 1.25f, 2.45f)) {
            val cx = centerX + colXOff
            val cz = zF + 0.34f
            projector(cx, plinthTopY, cz, p0)
            projector(cx, eaveY - 0.04f, cz, p1)
            if (p0[3] > 0.3f && p1[3] > 0.3f) {
                val sc = p0[2].coerceIn(0.15f, 8.0f)
                val colW = max(2.2f * d, 0.24f * 32f * d * sc)
                val cCol = StewardLanternLighting.illuminateArgb(
                    GrovePiTessellationMath.scaleColorRgb(0xFFCFD8DC.toInt(), sunL * 1.05f, 255),
                    cx, plinthTopY + 1.2f, cz, solar.sunAboveHorizon,
                )
                linePaint.strokeCap = Paint.Cap.BUTT
                linePaint.color = cCol
                linePaint.strokeWidth = colW
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                // Fluting shadow groove
                linePaint.color = 0x5537474F
                linePaint.strokeWidth = max(0.8f, colW * 0.22f)
                canvas.drawLine(p0[0] + colW * 0.18f, p0[1], p1[0] + colW * 0.18f, p1[1], linePaint)
                GroveSceneDepthBuffer.writeSolidCapsule(p0[0], p0[1], p1[0], p1[1], colW * 0.52f, p0[3])
            }
        }

        // Glowing Amber Leaded Clerestory Windows on Left & Right Front Piers + Pediment Medallion
        for (winOff in floatArrayOf(-2.05f, 2.05f)) {
            projector(centerX + winOff, plinthTopY + 1.45f, zF + 0.03f, p0)
            if (p0[3] > 0.3f) {
                val sc = p0[2].coerceIn(0.15f, 6.0f)
                val ww = (0.30f * 32f * d * sc).coerceIn(2.2f * d, 18f * d)
                val wh = ww * 1.55f
                fillPaint.shader = null
                fillPaint.color = if (solar.sunAboveHorizon) 0xCC90CAF9.toInt() else 0xEEFFB74D.toInt()
                canvas.drawRoundRect(p0[0] - ww, p0[1] - wh, p0[0] + ww, p0[1] + wh * 0.4f, ww, ww, fillPaint)
                linePaint.color = 0xDD37474F.toInt()
                linePaint.strokeWidth = 1.0f * d
                canvas.drawRoundRect(p0[0] - ww, p0[1] - wh, p0[0] + ww, p0[1] + wh * 0.4f, ww, ww, linePaint)
            }
        }

        // 4) Defined 3D Sanctuary Library Interior: 3-Tier Mahogany Bookshelves, 42 Bound Codices,
        //    Central Walnut Scholar Lectern + Illuminated Golden Scroll, Reading Table + Armillary Globe,
        //    and Suspended 6-Candle Wrought-Brass Chandelier!
        fillPaint.shader = null
        val shelfWoodCol = 0xFF4E342E.toInt()
        val codexPalette = intArrayOf(
            0xFFB71C1C.toInt(), // Crimson leather Vol.I-II
            0xFF1B5E20.toInt(), // Emerald vellum Vol.III-IV
            0xFF0D47A1.toInt(), // Sapphire cloth Vol.V-VI
            0xFFE65100.toInt(), // Amber morocco Vol.VII
            0xFF4A148C.toInt(), // Imperial plum Vol.VIII
            0xFFD4AF37.toInt(), // Gold-leaf Sovereign Vol.IX
        )
        // Rear & Side 3-tier bookcases with individual colored encyclopedia codex spines
        for (tier in 0..2) {
            val shelfY = plinthTopY + 0.42f + tier * 0.62f
            val shelfZ = zB + 0.42f
            projector(centerX - 2.35f, shelfY, shelfZ, p0)
            projector(centerX + 2.35f, shelfY, shelfZ, p1)
            if (p0[3] > 0.25f && p1[3] > 0.25f) {
                val scS = p0[2].coerceIn(0.2f, 4.5f)
                linePaint.color = shelfWoodCol
                linePaint.strokeWidth = max(1.6f, 2.8f * d * scS)
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                for (bk in 0 until 14) {
                    val bx = centerX - 2.18f + bk * 0.33f
                    projector(bx, shelfY + 0.04f, shelfZ + 0.04f, p2)
                    projector(bx, shelfY + 0.40f - (bk % 3) * 0.04f, shelfZ + 0.04f, p3)
                    if (p2[3] > 0.25f && p3[3] > 0.25f) {
                        linePaint.color = codexPalette[(bk + tier * 2) % codexPalette.size]
                        linePaint.strokeWidth = max(1.4f, 3.2f * d * scS)
                        canvas.drawLine(p2[0], p2[1], p3[0], p3[1], linePaint)
                    }
                }
            }
        }

        // Central Carved Walnut Scholar's Lectern & Open Illuminated Golden First-Principles Scroll (visible right through the portal!)
        val lectZ = centerZ + 0.15f
        projector(centerX, plinthTopY + 0.05f, lectZ, p0)
        projector(centerX, plinthTopY + 1.08f, lectZ, p1)
        if (p0[3] > 0.25f && p1[3] > 0.25f) {
            val scL = p1[2].coerceIn(0.25f, 5.0f)
            linePaint.color = 0xFF5D4037.toInt()
            linePaint.strokeWidth = max(2.2f, 4.6f * d * scL)
            canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
            // Open golden vellum double-page codex resting on angled lectern desk
            val pageW = (7.2f * d * scL).coerceIn(3.0f * d, 22f * d)
            val pageH = pageW * 0.58f
            fillPaint.color = 0xFFFFF3C4.toInt()
            canvas.drawRoundRect(p1[0] - pageW, p1[1] - pageH, p1[0] + pageW, p1[1] + pageH * 0.35f, 2f * d, 2f * d, fillPaint)
            linePaint.color = SenviaUiChrome.ACCENT_GOLD
            linePaint.strokeWidth = max(0.9f, 1.3f * d)
            canvas.drawLine(p1[0], p1[1] - pageH, p1[0], p1[1] + pageH * 0.35f, linePaint)
        }

        // East Reading Table with Brass Celestial Armillary Sphere & Scholar Candle (highlighted in cutaway & side view)
        val tabX = centerX + 1.45f
        val tabZ = centerZ - 0.15f
        projector(tabX, plinthTopY + 0.78f, tabZ, p0)
        if (p0[3] > 0.25f) {
            val scT = p0[2].coerceIn(0.25f, 4.5f)
            val tw = (9.5f * d * scT).coerceIn(3.5f * d, 26f * d)
            fillPaint.color = 0xFF6D4C41.toInt()
            canvas.drawRoundRect(p0[0] - tw, p0[1] - tw * 0.24f, p0[0] + tw, p0[1] + tw * 0.24f, 2f * d, 2f * d, fillPaint)
            val armR = (3.8f * d * scT).coerceIn(1.8f * d, 11f * d)
            linePaint.color = SenviaUiChrome.ACCENT_GOLD
            linePaint.strokeWidth = max(1.0f, 1.4f * d)
            canvas.drawCircle(p0[0], p0[1] - armR * 1.15f, armR, linePaint)
            canvas.drawOval(p0[0] - armR, p0[1] - armR * 1.55f, p0[0] + armR, p0[1] - armR * 0.75f, linePaint)
        }

        // Suspended Wrought-Brass 6-Candle Sanctuary Chandelier hanging from the Ridge Beam
        projector(centerX, ridgeY - 0.25f, centerZ + 0.10f, p0)
        projector(centerX, plinthTopY + 2.15f, centerZ + 0.10f, p1)
        if (p0[3] > 0.25f && p1[3] > 0.25f) {
            val scC = p1[2].coerceIn(0.25f, 4.5f)
            linePaint.color = 0xFFD4AF37.toInt()
            linePaint.strokeWidth = max(1.0f, 1.5f * d * scC)
            canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
            val ringW = (9.0f * d * scC).coerceIn(3.5f * d, 24f * d)
            canvas.drawOval(p1[0] - ringW, p1[1] - ringW * 0.30f, p1[0] + ringW, p1[1] + ringW * 0.30f, linePaint)
            fillPaint.color = 0xFFFFE082.toInt()
            for (c in 0 until 6) {
                val ca = c * (PI.toFloat() / 3f) + simTimeSec * 0.25f
                val cx = p1[0] + cos(ca) * ringW
                val cy = p1[1] + sin(ca) * ringW * 0.30f - 2.2f * d * scC
                canvas.drawCircle(cx, cy, max(1.3f, 2.0f * d * scC), fillPaint)
            }
        }

        // Carved Golden Pediment Medallion & Engraved "GROVE LIBRARY" Architrave
        projector(centerX, eaveY + 0.46f, zF + 0.25f, p0)
        if (p0[3] > 0.35f) {
            val sc = p0[2].coerceIn(0.15f, 5.0f)
            val mr = (0.22f * 32f * d * sc).coerceIn(2.5f * d, 16f * d)
            fillPaint.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawCircle(p0[0], p0[1], mr, fillPaint)
            if (!cleanViewMode && sc >= 0.42f) {
                badgePaint.color = 0xFFF5E6C4.toInt()
                val title = if (cutawayActive) "GROVE LIBRARY • READING HALL" else "GROVE LIBRARY"
                canvas.drawText(title, p0[0] - 36f * d, p0[1] + mr + 10f * d, badgePaint)
            }
        }
    }
}

/**
 * Arashiyama Kyoto Bamboo Teahouse (`Chashitsu` / `GroveKyotoTeahouse`):
 * Traditional 4.5-mat (`yojohan`) Japanese tea pavilion with roji stepping stones, stone tsukubai basin,
 * raised hinoki engawa veranda, tatami rush floor with indigo heri borders, translucent shoji screens,
 * tokonoma scroll alcove with red camellia, sunken ro hearth + steaming cast-iron kama kettle,
 * dark-lacquer chabudai table, jade chawan matcha bowls, bamboo chasen whisk, and two zabuton cushions!
 */
class GroveKyotoTeahouse {
    var presentInSector: Boolean = false
    var centerX: Float = 10.8f
    var centerZ: Float = 23.0f
    var baseGroundY: Float = 0.48f
    val halfW: Float = 2.45f
    val halfD: Float = 2.05f
    val engawaFloorRiseM: Float = 0.28f
    val eaveHeightM: Float = 2.38f
    val ridgeHeightM: Float = 3.28f

    private val p0 = FloatArray(4)
    private val p1 = FloatArray(4)
    private val p2 = FloatArray(4)
    private val p3 = FloatArray(4)

    fun seatX(): Float = centerX - 0.52f
    fun seatY(): Float = baseGroundY + engawaFloorRiseM
    fun seatZ(): Float = centerZ - 0.18f

    fun isInsideCourtyard(wx: Float, wz: Float, marginM: Float = 0.5f): Boolean {
        if (!presentInSector) return false
        return abs(wx - centerX) <= (halfW + marginM) && abs(wz - centerZ) <= (halfD + marginM)
    }

    fun isStewardNear(steward: StewardTraversalState, radiusM: Float = 4.8f): Boolean {
        return presentInSector && hypot(steward.x - centerX, steward.z - centerZ) <= radiusM
    }

    fun configureInSector(reg: GroveFieldRegistry, activeBiome: GroveBiomeEnvironment) {
        presentInSector = (activeBiome == GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE)
        if (!presentInSector) return
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val baseX = extX * 0.30f
        val baseZ = extZ * 0.64f
        var bestX = baseX
        var bestZ = baseZ
        var found = false
        for (step in 0 until 24) {
            val ang = step * 0.78f
            val r = step * 0.65f
            val cx = (baseX + cos(ang) * r).coerceIn(4.2f, extX - 4.2f)
            val cz = (baseZ + sin(ang) * r).coerceIn(4.2f, extZ - 4.2f)
            if (reg.waterDepthAt(cx, cz) <= 0.002f && hypot(cx - extX * 0.5f, cz - extZ * 0.54f) > 6.8f) {
                bestX = cx; bestZ = cz; found = true; break
            }
        }
        centerX = if (found) bestX else baseX.coerceIn(4.2f, extX - 4.2f)
        centerZ = if (found) bestZ else baseZ.coerceIn(4.2f, extZ - 4.2f)
        baseGroundY = reg.terrainHeightAt(centerX, centerZ)
        // Level a dry mossy garden pad across the teahouse footprint
        for (z in 0 until reg.sizeZ) {
            val wz = (z + 0.5f) * reg.cellSizeZ
            if (abs(wz - centerZ) > halfD + 0.9f) continue
            for (x in 0 until reg.sizeX) {
                val wx = (x + 0.5f) * reg.cellSizeX
                if (abs(wx - centerX) > halfW + 0.9f) continue
                val i2 = reg.idx2D(x, z)
                reg.waterDepthM[i2] = 0f
                reg.terrainElevationM[i2] = 0.72f * reg.terrainElevationM[i2] + 0.28f * baseGroundY
            }
        }
        baseGroundY = reg.terrainHeightAt(centerX, centerZ)
    }

    fun toggleStewardTeaSession(sim: SanctuaryGroveSimulation): String {
        if (!presentInSector) {
            return "Kyoto Bamboo Teahouse is located in the Arashiyama Kyoto Bamboo Grove biome."
        }
        val st = sim.steward
        if (st.isSittingForTea) {
            st.isSittingForTea = false
            st.z = centerZ + 0.95f
            st.y = sim.fieldRegistry.terrainHeightAt(st.x, st.z)
            GroveSoundSynthesizer.triggerKyotoTeaCeremonySound(false)
            return "🍵 Stood up refreshed from the Kyoto Bamboo Teahouse."
        }
        st.x = seatX()
        st.z = seatZ()
        st.y = seatY()
        st.vx = 0f
        st.vz = 0f
        st.hasTapTarget = false
        st.headingRad = 0.35f
        st.isSittingForTea = true
        st.teaSessionSec = 0f
        st.teaCupTempC = 78.5f
        st.teaSipsTaken += 1
        GroveSoundSynthesizer.triggerKyotoTeaCeremonySound(true)
        return "🍵 Seated on tatami in the Arashiyama Bamboo Teahouse — whisking warm Uji matcha (78.5°C). Move stick or tap Stand Up to rise."
    }

    fun drawKyotoTeahouse3D(
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        cameraMode: GroveCameraMode,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
        cleanViewMode: Boolean = false,
    ) {
        if (!presentInSector) return
        val reg = sim.fieldRegistry
        baseGroundY = reg.terrainHeightAt(centerX, centerZ)
        val tSec = sim.solver.simTimeSec
        val isDay = sim.solarTracker.sunAboveHorizon
        val yFloor = baseGroundY + engawaFloorRiseM
        val yEave = baseGroundY + eaveHeightM
        val yRidge = baseGroundY + ridgeHeightM
        val cutaway = sim.thirdPersonRig.shouldCutawayStructureRoof(centerX, centerZ, halfW, halfD, baseGroundY, yRidge, sim.steward)
        val roofAlpha = if (cutaway) 64 else 255
        fillPaint.shader = null

        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
            projector(centerX - halfW, yFloor, centerZ - halfD, p0)
            projector(centerX + halfW, yFloor, centerZ + halfD, p2)
            if (p0[3] <= 0f || p2[3] <= 0f) return
            val l = min(p0[0], p2[0]); val r = max(p0[0], p2[0])
            val t = min(p0[1], p2[1]); val b = max(p0[1], p2[1])
            fillPaint.color = 0xEE8B6542.toInt()
            canvas.drawRect(l, t, r, b, fillPaint)
            fillPaint.color = 0xEEC8C28A.toInt()
            canvas.drawRect(l + 4f * d, t + 4f * d, r - 4f * d, b - 4f * d, fillPaint)
            linePaint.color = 0xFF1E3A5F.toInt()
            linePaint.strokeWidth = 1.4f * d
            canvas.drawRect(l, t, r, b, linePaint)
            if (!cleanViewMode) {
                badgePaint.color = SenviaUiChrome.ACCENT_GOLD
                canvas.drawText("🍵 TEAHOUSE", l + 4f * d, (t + b) * 0.5f + 3f * d, badgePaint)
            }
            return
        }

        // 1) 5 roji garden stepping stones + tsukubai stone water basin
        for (i in 0 until 5) {
            val sx = centerX + sin(i * 0.9f) * 0.24f
            val sz = centerZ + halfD + 0.45f + i * 0.56f
            projector(sx, reg.terrainHeightAt(sx, sz) + 0.03f, sz, p0)
            if (p0[3] > 0.18f) {
                val sr = max(2.2f, 0.24f * 32f * d * p0[2].coerceIn(0.03f, 18.0f))
                fillPaint.color = 0xFF6B7280.toInt()
                canvas.drawOval(p0[0] - sr, p0[1] - sr * 0.48f, p0[0] + sr, p0[1] + sr * 0.48f, fillPaint)
            }
        }
        projector(centerX - 1.75f, baseGroundY + 0.24f, centerZ + halfD + 0.65f, p0)
        if (p0[3] > 0.18f) {
            val br = max(3.0f, 0.30f * 32f * d * p0[2].coerceIn(0.03f, 18.0f))
            fillPaint.color = 0xFF64748B.toInt()
            canvas.drawOval(p0[0] - br, p0[1] - br * 0.62f, p0[0] + br, p0[1] + br * 0.62f, fillPaint)
            fillPaint.color = 0xFF38BDF8.toInt()
            canvas.drawOval(p0[0] - br * 0.68f, p0[1] - br * 0.40f, p0[0] + br * 0.68f, p0[1] + br * 0.20f, fillPaint)
        }

        // 2) Engawa hinoki veranda deck + 4.5-mat tatami rush floor with indigo heri borders
        GrovePiTessellationMath.beginTriangleBatch()
        val engawaCol = StewardLanternLighting.illuminateArgb(0xFF8B6542.toInt(), centerX, yFloor, centerZ, isDay)
        val tatamiCol = StewardLanternLighting.illuminateArgb(0xFFC8C28A.toInt(), centerX, yFloor + 0.03f, centerZ, isDay)
        projector(centerX - halfW - 0.35f, yFloor, centerZ - halfD - 0.35f, p0)
        projector(centerX + halfW + 0.35f, yFloor, centerZ - halfD - 0.35f, p1)
        projector(centerX + halfW + 0.35f, yFloor, centerZ + halfD + 0.45f, p2)
        projector(centerX - halfW - 0.35f, yFloor, centerZ + halfD + 0.45f, p3)
        if (p0[3] > 0.18f && p1[3] > 0.18f && p2[3] > 0.18f && p3[3] > 0.18f) {
            GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], engawaCol, p1[0], p1[1], engawaCol, p2[0], p2[1], engawaCol, p3[0], p3[1], engawaCol)
        }
        projector(centerX - halfW + 0.32f, yFloor + 0.04f, centerZ - halfD + 0.32f, p0)
        projector(centerX + halfW - 0.32f, yFloor + 0.04f, centerZ - halfD + 0.32f, p1)
        projector(centerX + halfW - 0.32f, yFloor + 0.04f, centerZ + halfD - 0.25f, p2)
        projector(centerX - halfW + 0.32f, yFloor + 0.04f, centerZ + halfD - 0.25f, p3)
        if (p0[3] > 0.18f && p1[3] > 0.18f && p2[3] > 0.18f && p3[3] > 0.18f) {
            GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], tatamiCol, p1[0], p1[1], tatamiCol, p2[0], p2[1], tatamiCol, p3[0], p3[1], tatamiCol)
        }

        // Translucent shoji rear & side paper screens (front stays open to welcome the Steward!)
        val shojiCol = if (isDay) 0xCCF8F5EA.toInt() else 0xB8EED8A8.toInt()
        val shojiWalls = arrayOf(
            floatArrayOf(centerX - halfW + 0.18f, centerZ - halfD + 0.18f, centerX + halfW - 0.18f, centerZ - halfD + 0.18f),
            floatArrayOf(centerX - halfW + 0.18f, centerZ - halfD + 0.18f, centerX - halfW + 0.18f, centerZ + halfD - 0.22f),
            floatArrayOf(centerX + halfW - 0.18f, centerZ - halfD + 0.18f, centerX + halfW - 0.18f, centerZ + halfD - 0.22f),
        )
        for (ws in shojiWalls) {
            projector(ws[0], yFloor, ws[1], p0); projector(ws[2], yFloor, ws[3], p1)
            projector(ws[2], yEave - 0.10f, ws[3], p2); projector(ws[0], yEave - 0.10f, ws[1], p3)
            if (p0[3] > 0.18f && p1[3] > 0.18f && p2[3] > 0.18f && p3[3] > 0.18f) {
                GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], shojiCol, p1[0], p1[1], shojiCol, p2[0], p2[1], shojiCol, p3[0], p3[1], shojiCol)
            }
        }
        GrovePiTessellationMath.flushDepthSortedTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)

        // Indigo heri mat seams & tokonoma scroll alcove + camellia blossom
        linePaint.style = Paint.Style.STROKE
        linePaint.color = 0xCC1E3A5F.toInt()
        linePaint.strokeWidth = max(1.0f, 1.5f * d)
        projector(centerX, yFloor + 0.05f, centerZ - halfD + 0.32f, p0)
        projector(centerX, yFloor + 0.05f, centerZ + halfD - 0.25f, p1)
        if (p0[3] > 0.18f && p1[3] > 0.18f) canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
        projector(centerX - halfW + 0.32f, yFloor + 0.05f, centerZ - 0.05f, p0)
        projector(centerX + halfW - 0.32f, yFloor + 0.05f, centerZ - 0.05f, p1)
        if (p0[3] > 0.18f && p1[3] > 0.18f) canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)

        // 6 cedar/bamboo structural corner & rear posts
        for (px in floatArrayOf(centerX - halfW + 0.18f, centerX, centerX + halfW - 0.18f)) {
            for (pz in floatArrayOf(centerZ - halfD + 0.18f, centerZ + halfD - 0.18f)) {
                if (px == centerX && pz > centerZ) continue
                projector(px, yFloor, pz, p0); projector(px, yEave, pz, p1)
                if (p0[3] > 0.18f && p1[3] > 0.18f) {
                    val pw = max(2.0f, 0.14f * 32f * d * p0[2].coerceIn(0.03f, 18.0f))
                    linePaint.color = 0xFF5D4037.toInt()
                    linePaint.strokeWidth = pw
                    canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                    GroveSceneDepthBuffer.writeSolidCapsule(p0[0], p0[1], p1[0], p1[1], pw * 0.5f, p0[3])
                }
            }
        }

        // Tokonoma hanging scroll + red camellia
        projector(centerX, yFloor + 1.05f, centerZ - halfD + 0.30f, p0)
        if (p0[3] > 0.18f) {
            val scS = p0[2].coerceIn(0.03f, 18.0f)
            val sw = (0.34f * 32f * d * scS).coerceIn(2.5f * d, 40f * d)
            fillPaint.color = 0xFFEDE4CE.toInt()
            canvas.drawRect(p0[0] - sw, p0[1] - sw * 1.4f, p0[0] + sw, p0[1] + sw * 1.2f, fillPaint)
            fillPaint.color = 0xFFDC2626.toInt()
            canvas.drawCircle(p0[0] + sw * 1.35f, p0[1] + sw * 0.7f, max(1.6f, sw * 0.35f), fillPaint)
        }

        // Two indigo zabuton cushions, low dark-lacquer chabudai table, two jade chawan bowls, chasen whisk & steaming kama kettle
        for (zc in arrayOf(floatArrayOf(centerX - 0.52f, centerZ - 0.18f), floatArrayOf(centerX + 0.52f, centerZ + 0.44f))) {
            projector(zc[0], yFloor + 0.08f, zc[1], p0)
            if (p0[3] > 0.18f) {
                val zr = max(2.2f, 0.30f * 32f * d * p0[2].coerceIn(0.03f, 18.0f))
                fillPaint.color = 0xFF1E3A5F.toInt()
                canvas.drawRoundRect(p0[0] - zr, p0[1] - zr * 0.48f, p0[0] + zr, p0[1] + zr * 0.48f, 3f * d, 3f * d, fillPaint)
            }
        }
        projector(centerX, yFloor + 0.25f, centerZ + 0.08f, p0)
        if (p0[3] > 0.18f) {
            val scT = p0[2].coerceIn(0.03f, 18.0f)
            val tw = max(4.0f, 0.58f * 32f * d * scT)
            fillPaint.color = 0xFF3E2318.toInt()
            canvas.drawRoundRect(p0[0] - tw, p0[1] - tw * 0.42f, p0[0] + tw, p0[1] + tw * 0.42f, 3f * d, 3f * d, fillPaint)
            val br = max(1.6f, 0.075f * 32f * d * scT)
            fillPaint.color = 0xFF2D7A5C.toInt()
            canvas.drawCircle(p0[0] - tw * 0.36f, p0[1] - br * 0.4f, br, fillPaint)
            canvas.drawCircle(p0[0] + tw * 0.36f, p0[1] + br * 0.2f, br, fillPaint)
            fillPaint.color = 0xFFD9C182.toInt()
            canvas.drawCircle(p0[0], p0[1], br * 0.55f, fillPaint)
            // Rising teacup steam wisps directly above both teacups when hot/boiled!
            val cupSteam = max(SenviaWorldObjectRegistry.teaSteamFactor01(), if (SanctuaryStewardshipQuestEngine.teaBrewedSteaming) 0.85f else 0f)
            if (cupSteam > 0.05f) {
                linePaint.strokeWidth = max(0.9f, 1.25f * d)
                for (cupI in 0..1) {
                    val cupSx = if (cupI == 0) p0[0] - tw * 0.36f else p0[0] + tw * 0.36f
                    val cupSy = if (cupI == 0) p0[1] - br * 0.4f else p0[1] + br * 0.2f
                    for (ws in 0..2) {
                        val wf = ((tSec * 0.82f + ws * 0.33f + cupI * 0.19f) % 1.0f)
                        val wa = ((1f - wf) * 185f * cupSteam).toInt().coerceIn(18, 200)
                        linePaint.color = Color.argb(wa, 236, 248, 255)
                        val wx = cupSx + sin(tSec * 2.5f + ws * 1.4f + cupI) * br * (0.6f + wf * 0.8f)
                        val wy = cupSy - br * (0.8f + wf * 4.2f * cupSteam)
                        canvas.drawLine(wx, wy + br * 0.85f, wx + sin(tSec * 3.1f + ws) * br * 0.45f, wy, linePaint)
                    }
                }
            }
        }
        // Sunken ro hearth + cast-iron kama kettle + sine-wave steam wisps
        projector(centerX + 0.52f, yFloor + 0.22f, centerZ - 0.12f, p0)
        if (p0[3] > 0.18f) {
            val scK = p0[2].coerceIn(0.03f, 18.0f)
            val kr = max(2.2f, 0.14f * 32f * d * scK)
            fillPaint.color = 0xFF1F2937.toInt()
            canvas.drawCircle(p0[0], p0[1], kr, fillPaint)
            linePaint.color = 0x99F1F5F9.toInt()
            linePaint.strokeWidth = max(0.8f, 1.2f * d)
            for (s in 0..2) {
                val ph = (tSec * 0.9f + s * 0.33f) % 1.0f
                val sx = p0[0] + sin(tSec * 2.1f + s) * kr * 0.65f
                val sy = p0[1] - kr * (0.9f + ph * 3.8f)
                canvas.drawLine(sx, sy + kr * 0.7f, sx + sin(tSec * 3.2f + s) * kr * 0.4f, sy, linePaint)
            }
        }

        // 3) Hipped kawara / bark roof slopes (auto-cutaway translucent along camera sightline!)
        GrovePiTessellationMath.beginTriangleBatch()
        val ow = halfW + 0.52f
        val od = halfD + 0.52f
        val rHalf = 1.05f
        val rCol = (0x002B3D32 or (roofAlpha shl 24))
        val ridgeCol = (0x0052463A or (roofAlpha shl 24))
        projector(centerX - ow, yEave, centerZ + od, p0); projector(centerX + ow, yEave, centerZ + od, p1)
        projector(centerX + rHalf, yRidge, centerZ, p2); projector(centerX - rHalf, yRidge, centerZ, p3)
        if (p0[3] > 0.18f && p1[3] > 0.18f && p2[3] > 0.18f && p3[3] > 0.18f) {
            GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], rCol, p1[0], p1[1], rCol, p2[0], p2[1], ridgeCol, p3[0], p3[1], ridgeCol)
        }
        projector(centerX + ow, yEave, centerZ - od, p0); projector(centerX - ow, yEave, centerZ - od, p1)
        projector(centerX - rHalf, yRidge, centerZ, p2); projector(centerX + rHalf, yRidge, centerZ, p3)
        if (p0[3] > 0.18f && p1[3] > 0.18f && p2[3] > 0.18f && p3[3] > 0.18f) {
            GrovePiTessellationMath.pushTriangulatedQuad(p0[0], p0[1], rCol, p1[0], p1[1], rCol, p2[0], p2[1], ridgeCol, p3[0], p3[1], ridgeCol)
        }
        GrovePiTessellationMath.flushDepthSortedTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)

        if (!cleanViewMode) {
            projector(centerX, yEave + 0.35f, centerZ + halfD + 0.25f, p0)
            if (p0[3] > 0.25f) {
                badgePaint.color = 0xFFFDE68A.toInt()
                val lbl = if (sim.steward.isSittingForTea) "🍵 MATCHA TEAHOUSE • ${String.format(Locale.US, "%.1f°C", sim.steward.teaCupTempC)}" else "🍵 ARASHIYAMA TEAHOUSE"
                canvas.drawText(lbl, p0[0] - badgePaint.measureText(lbl) * 0.5f, p0[1], badgePaint)
            }
        }
    }
}

/**
 * 3D Swimming Pond & River Fish System (`SanctuaryPondFishSystem`):
 * 14 articulated Koi, Rainbow Trout & Cutthroat Trout swimming beneath the Reflecting Pond
 * (and meandering Alpine River channel!) with caudal-fin S-wave propulsion, occasional surface
 * feeding ripple rings, lantern lighting, and 3D depth-buffer solid bank occlusion!
 */
class SanctuaryPondFishSystem {
    companion object {
        const val MAX_FISH = 14
    }

    internal val fx = FloatArray(MAX_FISH)
    internal val fz = FloatArray(MAX_FISH)
    internal val fHeading = FloatArray(MAX_FISH)
    internal val fSpeed = FloatArray(MAX_FISH)
    internal val fPhase = FloatArray(MAX_FISH)
    internal val fPalette = IntArray(MAX_FISH)
    private var seeded = false

    private val pHead = FloatArray(4)
    private val pMid = FloatArray(4)
    private val pTail = FloatArray(4)
    private val fishPath = Path()

    fun seedAroundWater(reg: GroveFieldRegistry) {
        val cx = reg.worldExtentX() * 0.26f
        val cz = reg.worldExtentZ() * 0.27f
        val cols = intArrayOf(
            0xFFF48C2A.toInt(), // Golden-orange Koi
            0xFFE6E8EA.toInt(), // Platinum-calico Koi
            0xFF68A691.toInt(), // Olive-rose Rainbow Trout
            0xFFD95D39.toInt(), // Vermilion Kohaku Koi
        )
        for (i in 0 until MAX_FISH) {
            val ang = (i.toFloat() / MAX_FISH) * 2.0f * PI.toFloat()
            val rad = 1.0f + (i % 4) * 0.65f
            fx[i] = (cx + cos(ang) * rad).coerceIn(1.5f, reg.worldExtentX() - 1.5f)
            fz[i] = (cz + sin(ang) * rad).coerceIn(1.5f, reg.worldExtentZ() - 1.5f)
            fHeading[i] = ang + 1.57f
            fSpeed[i] = 0.42f + (i % 4) * 0.12f
            fPhase[i] = i * 0.9f
            fPalette[i] = cols[i % cols.size]
        }
        seeded = true
    }

    private val velTmp = FloatArray(2)

    fun stepPondFish(reg: GroveFieldRegistry, pondWaves: GrovePondWaveformEngine, dt: Float, simTimeSec: Float) {
        if (!seeded) seedAroundWater(reg)
        val pondCx = reg.worldExtentX() * 0.26f
        val pondCz = reg.worldExtentZ() * 0.27f

        for (i in 0 until MAX_FISH) {
            fPhase[i] += dt * (7.5f + (i % 3) * 1.4f)
            reg.waterVelocityAt(fx[i], fz[i], velTmp)
            val vxW = velTmp[0]
            val vzW = velTmp[1]
            val flowMag = sqrt(vxW * vxW + vzW * vzW)
            // Positive rheotaxis: fish bias gently upstream against brisk currents while cruising
            if (flowMag > 0.08f) {
                val upAng = atan2(-vzW, -vxW)
                var diff = upAng - fHeading[i]
                while (diff > PI.toFloat()) diff -= (2.0 * PI).toFloat()
                while (diff < -PI.toFloat()) diff += (2.0 * PI).toFloat()
                fHeading[i] += diff.coerceIn(-0.9f * dt, 0.9f * dt)
            }
            val stepDist = fSpeed[i] * dt
            val nx = fx[i] + cos(fHeading[i]) * stepDist + vxW * 0.35f * dt
            val nz = fz[i] + sin(fHeading[i]) * stepDist + vzW * 0.35f * dt
            val depthNext = reg.waterDepthAt(nx, nz)

            if (depthNext >= 0.08f) {
                fx[i] = nx
                fz[i] = nz
                fHeading[i] += sin(simTimeSec * 1.3f + i * 1.7f) * 0.55f * dt
            } else {
                // Steer smoothly back toward deepest water basin center!
                val toCenter = atan2(pondCz - fz[i], pondCx - fx[i])
                fHeading[i] = toCenter + ((i % 3) - 1) * 0.28f
                val curDepth = reg.waterDepthAt(fx[i], fz[i])
                if (curDepth < 0.06f) {
                    fx[i] = fx[i] * 0.85f + pondCx * 0.15f
                    fz[i] = fz[i] * 0.85f + pondCz * 0.15f
                }
            }

            // Occasional surface feeding dimple ripple!
            if (((simTimeSec * 10f).toInt() + i * 17) % 190 == 0 && reg.waterDepthAt(fx[i], fz[i]) > 0.10f) {
                pondWaves.emitWaveImpulse(reg, fx[i], fz[i], 0.018f, ringCount = 2)
            }
        }
    }

    fun drawPondFish3D(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        solar: SolarTraversalTracker,
        cameraMode: GroveCameraMode,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (!seeded) return
        fillPaint.shader = null
        for (i in 0 until MAX_FISH) {
            val hw = reg.waterDepthAt(fx[i], fz[i])
            if (hw < 0.06f) continue
            val bedY = reg.terrainHeightAt(fx[i], fz[i])
            val swimY = bedY + min(hw * 0.58f, 0.24f)

            val hdg = fHeading[i]
            val wag = sin(fPhase[i]) * 0.11f
            val bodyLen = 0.24f + (i % 3) * 0.04f
            val fwdX = cos(hdg)
            val fwdZ = sin(hdg)
            val latX = -fwdZ
            val latZ = fwdX

            projector(fx[i] + fwdX * bodyLen * 0.52f, swimY, fz[i] + fwdZ * bodyLen * 0.52f, pHead)
            projector(fx[i], swimY, fz[i], pMid)
            projector(
                fx[i] - fwdX * bodyLen * 0.55f + latX * wag,
                swimY,
                fz[i] - fwdZ * bodyLen * 0.55f + latZ * wag,
                pTail,
            )
            if (pMid[3] <= 0.2f || pHead[3] <= 0.2f || pTail[3] <= 0.2f) continue
            if (cameraMode != GroveCameraMode.TOP_DOWN_ORTHO && GroveSceneDepthBuffer.isOccluded(pMid[0], pMid[1], pMid[3], 0.18f)) {
                continue
            }

            val sc = pMid[2].coerceIn(0.15f, 8.0f)
            val halfW = (0.046f * 32f * d * sc).coerceIn(1.3f * d, 9.5f * d)
            val dx = pHead[0] - pTail[0]
            val dy = pHead[1] - pTail[1]
            val lPx = hypot(dx, dy).coerceAtLeast(1f)
            val nx = -dy / lPx
            val ny = dx / lPx

            val litFish = StewardLanternLighting.illuminateArgb(fPalette[i], fx[i], swimY, fz[i], solar.sunAboveHorizon)
            // Water-attenuated sub-surface tint (blended slightly with pond teal)
            val rF = ((Color.red(litFish) * 72 + 24 * 28) / 100).coerceIn(0, 255)
            val gF = ((Color.green(litFish) * 76 + 128 * 24) / 100).coerceIn(0, 255)
            val bF = ((Color.blue(litFish) * 74 + 158 * 26) / 100).coerceIn(0, 255)

            fishPath.reset()
            fishPath.moveTo(pHead[0], pHead[1])
            fishPath.quadTo(pMid[0] + nx * halfW, pMid[1] + ny * halfW, pTail[0], pTail[1])
            fishPath.quadTo(pMid[0] - nx * halfW, pMid[1] - ny * halfW, pHead[0], pHead[1])
            fishPath.close()
            fillPaint.color = Color.argb(212, rF, gF, bF)
            canvas.drawPath(fishPath, fillPaint)

            // Forked caudal tail fin
            val tx = pTail[0] - (dx / lPx) * halfW * 1.35f
            val ty = pTail[1] - (dy / lPx) * halfW * 1.35f
            linePaint.color = Color.argb(195, rF, gF, bF)
            linePaint.strokeWidth = max(0.9f, halfW * 0.55f)
            canvas.drawLine(pTail[0], pTail[1], tx + nx * halfW * 0.85f, ty + ny * halfW * 0.85f, linePaint)
            canvas.drawLine(pTail[0], pTail[1], tx - nx * halfW * 0.85f, ty - ny * halfW * 0.85f, linePaint)
        }
    }
}

/**
 * Physical Presence Engine (`MushroomFootfallAndBirdPerchSystem`):
 *  1) Stepping on mushrooms (by the Steward or any terrestrial animal) squishes the cap flat,
 *     emits a golden spore puff, and decomposes the fruiting body into rich dark forest humus
 *     (`soilNutrientsN` boost) before eventual mycelial regeneration!
 *  2) Birds (`Raven` / `Heron`) landing or perching in a tree crown impart a physical downward
 *     cantilever impulse (`treeBendOffsetM`, damped spring oscillation) to that tree's branches
 *     and trigger a localized burst of rustled, falling leaves!
 */
object MushroomFootfallAndBirdPerchSystem {
    private const val MAX_COLONIES = 32
    private const val MAX_CAPS_PER_COLONY = 12
    // 0f = intact, > 0f..1f = squished & decomposing progress (`1f` = decomposed into humus, regrows at `1.35f -> 0f`)
    private val capSquishDecay = FloatArray(MAX_COLONIES * MAX_CAPS_PER_COLONY)
    private val sporePuffAge = FloatArray(MAX_COLONIES * MAX_CAPS_PER_COLONY) { 99f }

    private const val MAX_TREES = 64
    private val treeBranchBendM = FloatArray(MAX_TREES)
    private val treeBranchVelMps = FloatArray(MAX_TREES)
    private val lastBirdPerchedTree = IntArray(16) { -1 }

    fun resetAll() {
        capSquishDecay.fill(0f)
        sporePuffAge.fill(99f)
        treeBranchBendM.fill(0f)
        treeBranchVelMps.fill(0f)
        lastBirdPerchedTree.fill(-1)
    }

    fun capState(colonyIdx: Int, capIdx: Int): Float {
        if (colonyIdx !in 0 until MAX_COLONIES || capIdx !in 0 until MAX_CAPS_PER_COLONY) return 0f
        return capSquishDecay[colonyIdx * MAX_CAPS_PER_COLONY + capIdx]
    }

    fun capSporeAge(colonyIdx: Int, capIdx: Int): Float {
        if (colonyIdx !in 0 until MAX_COLONIES || capIdx !in 0 until MAX_CAPS_PER_COLONY) return 99f
        return sporePuffAge[colonyIdx * MAX_CAPS_PER_COLONY + capIdx]
    }

    fun branchBendMetersForTree(treeEntityIndex: Int): Float {
        if (treeEntityIndex !in 0 until MAX_TREES) return 0f
        return treeBranchBendM[treeEntityIndex]
    }

    fun stepPresenceInteractions(
        reg: GroveFieldRegistry,
        micro: GroveMicroEcologySystem,
        steward: StewardTraversalState,
        animals: List<AnimalStructuralGraph>,
        trees: List<TreeEntity>,
        sprites: ActiveGroveSpriteSystem,
        dt: Float,
    ) {
        // 1) Footfall Mushroom Squish & Decomposition into Soil Nutrients!
        val colonies = micro.mushroomColonies
        for (cSlot in 0 until min(colonies.size, MAX_COLONIES)) {
            val mc = colonies[cSlot]
            val capLim = min(mc.fruitingCapCount, MAX_CAPS_PER_COLONY)
            for (cIdx in 0 until capLim) {
                val flatIdx = cSlot * MAX_CAPS_PER_COLONY + cIdx
                if (sporePuffAge[flatIdx] < 10f) {
                    sporePuffAge[flatIdx] += dt
                }
                val cur = capSquishDecay[flatIdx]
                if (cur > 0f) {
                    val next = cur + dt * 0.032f // ~31 sec full humus decomposition + 11 sec mycelial regrowth
                    if (next >= 1.35f) {
                        capSquishDecay[flatIdx] = 0f
                    } else {
                        capSquishDecay[flatIdx] = next
                    }
                    continue
                }

                val ang = cIdx * 2.3999632f + mc.id * 0.7f
                val rr = mc.colonyRadiusM * sqrt((cIdx + 0.4f) / mc.fruitingCapCount.toFloat().coerceAtLeast(1f))
                val mx = mc.centerX + cos(ang) * rr
                val mz = mc.centerZ + sin(ang) * rr

                var steppedOn = hypot(steward.x - mx, steward.z - mz) <= 0.46f
                if (!steppedOn) {
                    for (aIdx in animals.indices) {
                        val ag = animals[aIdx]
                        if (ag.airborneAltitudeM > 0.25f) continue
                        if (hypot(ag.rootX - mx, ag.rootZ - mz) <= 0.44f) {
                            steppedOn = true
                            break
                        }
                    }
                }
                if (steppedOn) {
                    capSquishDecay[flatIdx] = 0.04f
                    sporePuffAge[flatIdx] = 0f
                    // Return decomposed organic nitrogen back into the surface soil layer!
                    val gx = (mx / reg.cellSizeX).toInt().coerceIn(0, reg.sizeX - 1)
                    val gz = (mz / reg.cellSizeZ).toInt().coerceIn(0, reg.sizeZ - 1)
                    val sIdx = reg.idxSoil(gx, 0, gz)
                    reg.soilNutrientsN[sIdx] = (reg.soilNutrientsN[sIdx] + 0.045f).coerceAtMost(1.0f)
                }
            }
        }

        // 2) Bird Landing / Perching Tree-Branch Elastic Deflection & Leaf-Burst Shedding!
        for (aIdx in 0 until min(animals.size, lastBirdPerchedTree.size)) {
            val ag = animals[aIdx]
            if (!ag.species.hasAerodynamicWings) continue
            val isLandingOrPerched = (ag.avianFlightState == AvianFlightActivityState.LANDING ||
                ag.avianFlightState == AvianFlightActivityState.PERCHED)
            if (isLandingOrPerched) {
                var nearestTree = -1
                var bestD = 3.2f
                for (tIdx in trees.indices) {
                    val te = trees[tIdx]
                    val dist = hypot(ag.rootX - te.baseX, ag.rootZ - te.baseZ)
                    if (dist < bestD) {
                        bestD = dist
                        nearestTree = te.entityIndex
                    }
                }
                if (nearestTree in 0 until MAX_TREES && lastBirdPerchedTree[aIdx] != nearestTree) {
                    lastBirdPerchedTree[aIdx] = nearestTree
                    // Impulse proportional to bird body mass (Raven ~1.2 kg, Heron ~2.4 kg)
                    val impulse = (0.14f + ag.species.adultBodyMassKg * 0.065f).coerceAtMost(0.36f)
                    treeBranchVelMps[nearestTree] -= impulse * 4.2f
                    treeBranchBendM[nearestTree] = (treeBranchBendM[nearestTree] - impulse * 0.45f).coerceIn(-0.42f, 0.25f)

                    // Dislodge 3 fluttering leaves from the perched tree crown!
                    val hostTree = trees.firstOrNull { it.entityIndex == nearestTree }
                    if (hostTree != null) {
                        val crownY = reg.terrainHeightAt(hostTree.baseX, hostTree.baseZ) + 2.4f * hostTree.maturityScale
                        var spawned = 0
                        for (sp in sprites.worldSprites) {
                            if (sp.kind == ActiveWorldSpriteKind.FALLING_MAPLE_LEAF && spawned < 3) {
                                sp.x = hostTree.baseX + (spawned - 1) * 0.42f
                                sp.y = crownY + spawned * 0.18f
                                sp.z = hostTree.baseZ + (1 - spawned) * 0.35f
                                sp.vy = -0.55f
                                sp.vx = (spawned - 1) * 0.45f
                                sp.groundRestSec = 0f
                                spawned++
                            }
                        }
                    }
                } else if (nearestTree in 0 until MAX_TREES) {
                    // Sustained static perch gravity sag
                    treeBranchVelMps[nearestTree] -= 0.32f * dt
                }
            } else {
                if (lastBirdPerchedTree[aIdx] in 0 until MAX_TREES) {
                    // Elastic rebound kick on takeoff!
                    treeBranchVelMps[lastBirdPerchedTree[aIdx]] += 0.55f
                }
                lastBirdPerchedTree[aIdx] = -1
            }
        }

        // Step under-damped Euler-Bernoulli branch spring-mass-damper (omega_n ~ 6.2 rad/s, zeta ~ 0.28)
        val kSpring = 38.0f
        val cDamp = 3.5f
        for (t in 0 until MAX_TREES) {
            val x = treeBranchBendM[t]
            val v = treeBranchVelMps[t]
            if (abs(x) > 1e-4f || abs(v) > 1e-4f) {
                val acc = -kSpring * x - cDamp * v
                treeBranchVelMps[t] = v + acc * dt
                treeBranchBendM[t] = (x + treeBranchVelMps[t] * dt).coerceIn(-0.45f, 0.32f)
            }
        }
    }
}

/**
 * Environmental Biome Presets coupled to real NOAA National Weather Service (`api.weather.gov`) stations!
 */
enum class GroveBiomeEnvironment(
    val id: String,
    val title: String,
    val noaaStationId: String,
    val defaultTempC: Float,
    val defaultHumidity01: Float,
    val defaultWindMps: Float,
    val hasActiveRiverChannel: Boolean,
    val isAridDesert: Boolean,
    val localeName: String,
    val latitudeDeg: Float,
    val longitudeDeg: Float,
    val elevationM: Int,
    val utcOffsetHours: Int,
) {
    PNW_SANCTUARY_FOREST(
        id = "PNW_FOREST",
        title = "🌲 PNW Sanctuary Forest (Bellingham KBLI)",
        noaaStationId = "KBLI",
        defaultTempC = 13.8f,
        defaultHumidity01 = 0.78f,
        defaultWindMps = 2.4f,
        hasActiveRiverChannel = false,
        isAridDesert = false,
        localeName = "Whatcom Falls, Bellingham, WA",
        latitudeDeg = 48.7519f,
        longitudeDeg = -122.4787f,
        elevationM = 44,
        utcOffsetHours = -8,
    ),
    SONORAN_ARID_DESERT(
        id = "SONORAN_DESERT",
        title = "🌵 Desert Valley Oasis & Joshua Trees (KPHX)",
        noaaStationId = "KPHX",
        defaultTempC = 30.8f,
        defaultHumidity01 = 0.24f,
        defaultWindMps = 3.2f,
        hasActiveRiverChannel = true,
        isAridDesert = true,
        localeName = "Mojave-Sonoran Oasis, AZ/CA",
        latitudeDeg = 33.8734f,
        longitudeDeg = -115.9010f,
        elevationM = 820,
        utcOffsetHours = -7,
    ),
    TROPICAL_JUNGLE_PYRAMID(
        id = "TROPICAL_JUNGLE",
        title = "🌴 Mesoamerican Jungle & Stepped Pyramid (TJSJ)",
        noaaStationId = "TJSJ",
        defaultTempC = 29.4f,
        defaultHumidity01 = 0.90f,
        defaultWindMps = 2.1f,
        hasActiveRiverChannel = true,
        isAridDesert = false,
        localeName = "El Yunque / Peten Canopy, PR",
        latitudeDeg = 18.2951f,
        longitudeDeg = -65.7862f,
        elevationM = 340,
        utcOffsetHours = -4,
    ),
    CYPRESS_SWAMP_BAYOU(
        id = "CYPRESS_SWAMP",
        title = "🐊 Cypress Swamp & Spanish Moss Bayou (KMSY)",
        noaaStationId = "KMSY",
        defaultTempC = 24.8f,
        defaultHumidity01 = 0.94f,
        defaultWindMps = 1.6f,
        hasActiveRiverChannel = true,
        isAridDesert = false,
        localeName = "Atchafalaya Basin Bayou, LA",
        latitudeDeg = 30.2241f,
        longitudeDeg = -91.5820f,
        elevationM = 4,
        utcOffsetHours = -6,
    ),
    ALPINE_MOUNTAIN_RIVER(
        id = "ALPINE_RIVER",
        title = "🏔 Cascade Alpine Gorge & River (Mt. Baker / KSEA)",
        noaaStationId = "KSEA",
        defaultTempC = 7.2f,
        defaultHumidity01 = 0.68f,
        defaultWindMps = 4.5f,
        hasActiveRiverChannel = true,
        isAridDesert = false,
        localeName = "North Cascades Gorge, WA",
        latitudeDeg = 48.7768f,
        longitudeDeg = -121.8145f,
        elevationM = 1480,
        utcOffsetHours = -8,
    ),
    COASTAL_ESTUARY_MEADOW(
        id = "COASTAL_ESTUARY",
        title = "🌊 Salish Coastal Meadow & Estuary (KCLM)",
        noaaStationId = "KCLM",
        defaultTempC = 11.9f,
        defaultHumidity01 = 0.84f,
        defaultWindMps = 3.9f,
        hasActiveRiverChannel = true,
        isAridDesert = false,
        localeName = "Dungeness Spit Estuary, WA",
        latitudeDeg = 48.1492f,
        longitudeDeg = -123.1226f,
        elevationM = 8,
        utcOffsetHours = -8,
    ),
    RED_ROCK_CANYON_MESA(
        id = "RED_ROCK_MESA",
        title = "🏜 Red Rock Canyon & Oak Creek Mesa (Sedona KSEZ)",
        noaaStationId = "KSEZ",
        defaultTempC = 22.6f,
        defaultHumidity01 = 0.28f,
        defaultWindMps = 3.4f,
        hasActiveRiverChannel = true,
        isAridDesert = true,
        localeName = "Oak Creek Canyon, Sedona, AZ",
        latitudeDeg = 34.8697f,
        longitudeDeg = -111.7610f,
        elevationM = 1326,
        utcOffsetHours = -7,
    ),
    KYOTO_BAMBOO_GROVE(
        id = "KYOTO_BAMBOO",
        title = "🎋 Arashiyama Bamboo Grove & Stream (Kyoto RJOO)",
        noaaStationId = "RJOO",
        defaultTempC = 17.4f,
        defaultHumidity01 = 0.74f,
        defaultWindMps = 1.9f,
        hasActiveRiverChannel = true,
        isAridDesert = false,
        localeName = "Arashiyama, Kyoto, Japan",
        latitudeDeg = 35.0168f,
        longitudeDeg = 135.6713f,
        elevationM = 52,
        utcOffsetHours = 9,
    ),
    PATAGONIA_GLACIAL_FJORD(
        id = "PATAGONIA_FJORD",
        title = "❄️ Patagonia Glacial Fjord & Spires (Torres SCNT)",
        noaaStationId = "SCNT",
        defaultTempC = 5.6f,
        defaultHumidity01 = 0.71f,
        defaultWindMps = 6.2f,
        hasActiveRiverChannel = true,
        isAridDesert = false,
        localeName = "Torres del Paine, Patagonia, Chile",
        latitudeDeg = -50.9423f,
        longitudeDeg = -73.4068f,
        elevationM = 248,
        utcOffsetHours = -3,
    ),
    AFRICAN_ACACIA_SAVANNA(
        id = "AFRICAN_SAVANNA",
        title = "🦁 Serengeti Acacia & Baobab Savanna (HTKJ)",
        noaaStationId = "HTKJ",
        defaultTempC = 27.6f,
        defaultHumidity01 = 0.42f,
        defaultWindMps = 3.8f,
        hasActiveRiverChannel = true,
        isAridDesert = false,
        localeName = "Serengeti Plains, Tanzania",
        latitudeDeg = -2.3333f,
        longitudeDeg = 34.8333f,
        elevationM = 1520,
        utcOffsetHours = 3,
    ),
    MEGHALAYA_LIVING_ROOT_FOREST(
        id = "INDIA_ROOT_BRIDGE",
        title = "🌿 Khasi Hills Living Root Bridge Gorge (VEBI)",
        noaaStationId = "VEBI",
        defaultTempC = 21.8f,
        defaultHumidity01 = 0.92f,
        defaultWindMps = 2.2f,
        hasActiveRiverChannel = true,
        isAridDesert = false,
        localeName = "Nongriat / Cherrapunji, Meghalaya, India",
        latitudeDeg = 25.2522f,
        longitudeDeg = 91.7161f,
        elevationM = 920,
        utcOffsetHours = 5,
    ),
    DECCAN_CARVED_STONE_TEMPLE(
        id = "INDIA_CARVED_TEMPLE",
        title = "🛕 Deccan Carved Stone Temple & Banyan Plateau (VAAU)",
        noaaStationId = "VAAU",
        defaultTempC = 26.4f,
        defaultHumidity01 = 0.54f,
        defaultWindMps = 2.7f,
        hasActiveRiverChannel = true,
        isAridDesert = false,
        localeName = "Ellora Escarpment, Maharashtra, India",
        latitudeDeg = 20.0238f,
        longitudeDeg = 75.1792f,
        elevationM = 610,
        utcOffsetHours = 5,
    ),
    NILE_GIZA_LIMESTONE_PLATEAU(
        id = "NILE_GIZA_PLATEAU",
        title = "🏺 Nile Flax-Papyrus Bank & Giza Plateau (HECA)",
        noaaStationId = "HECA",
        defaultTempC = 27.6f,
        defaultHumidity01 = 0.34f,
        defaultWindMps = 3.6f,
        hasActiveRiverChannel = true,
        isAridDesert = true,
        localeName = "Giza Plateau & Nile Bank, Egypt",
        latitudeDeg = 29.9792f,
        longitudeDeg = 31.1342f,
        elevationM = 64,
        utcOffsetHours = 2,
    ),
    ANATOLIAN_LIMESTONE_STEPPE(
        id = "ANATOLIAN_STEPPE",
        title = "🏛 Upper Mesopotamian Flax Steppe & Göbekli Ridge (LTCS)",
        noaaStationId = "LTCS",
        defaultTempC = 21.4f,
        defaultHumidity01 = 0.36f,
        defaultWindMps = 3.5f,
        hasActiveRiverChannel = false,
        isAridDesert = true,
        localeName = "Şanlıurfa Limestone Ridge, Türkiye",
        latitudeDeg = 37.2233f,
        longitudeDeg = 38.9225f,
        elevationM = 760,
        utcOffsetHours = 3,
    ),
    AEGEAN_OLIVE_MARBLE_HEADLAND(
        id = "AEGEAN_HEADLAND",
        title = "🫒 Aegean Olive Grove & Marble Sanctuary (LGAV)",
        noaaStationId = "LGAV",
        defaultTempC = 20.8f,
        defaultHumidity01 = 0.56f,
        defaultWindMps = 4.1f,
        hasActiveRiverChannel = true,
        isAridDesert = false,
        localeName = "Delphi / Sunion Headland, Greece",
        latitudeDeg = 38.4824f,
        longitudeDeg = 22.5010f,
        elevationM = 570,
        utcOffsetHours = 2,
    ),
    SALISBURY_CHALK_MEGALITH_DOWNS(
        id = "SALISBURY_DOWNS",
        title = "🪨 Salisbury Chalk Downs & Solstice Avenue (EGDM)",
        noaaStationId = "EGDM",
        defaultTempC = 12.6f,
        defaultHumidity01 = 0.79f,
        defaultWindMps = 4.4f,
        hasActiveRiverChannel = true,
        isAridDesert = false,
        localeName = "Salisbury Plain, Wiltshire, UK",
        latitudeDeg = 51.1789f,
        longitudeDeg = -1.8262f,
        elevationM = 102,
        utcOffsetHours = 0,
    ),
    DORDOGNE_KARST_CAVE_VALLEY(
        id = "DORDOGNE_KARST",
        title = "🦌 Dordogne Limestone Gorge & Painted Karst (LFBE)",
        noaaStationId = "LFBE",
        defaultTempC = 14.4f,
        defaultHumidity01 = 0.76f,
        defaultWindMps = 2.5f,
        hasActiveRiverChannel = true,
        isAridDesert = false,
        localeName = "Vézère / Ardèche Gorge, France",
        latitudeDeg = 44.3880f,
        longitudeDeg = 4.4160f,
        elevationM = 185,
        utcOffsetHours = 1,
    ),
    JIANGNAN_MULBERRY_PRINT_VALLEY(
        id = "JIANGNAN_MULBERRY",
        title = "📜 Jiangnan Mulberry Stream & Woodblock Valley (ZSHC)",
        noaaStationId = "ZSHC",
        defaultTempC = 18.6f,
        defaultHumidity01 = 0.78f,
        defaultWindMps = 2.2f,
        hasActiveRiverChannel = true,
        isAridDesert = false,
        localeName = "Hangzhou / Huizhou Valley, China",
        latitudeDeg = 30.2741f,
        longitudeDeg = 120.1551f,
        elevationM = 48,
        utcOffsetHours = 8,
    );

    fun localeSummary(): String {
        val ns = if (latitudeDeg >= 0f) "N" else "S"
        val ew = if (longitudeDeg >= 0f) "E" else "W"
        val tz = if (utcOffsetHours >= 0) "UTC+$utcOffsetHours" else "UTC$utcOffsetHours"
        return "$localeName (${"%.2f".format(Locale.US, abs(latitudeDeg))}°$ns, ${"%.2f".format(Locale.US, abs(longitudeDeg))}°$ew • ${elevationM}m • $tz)"
    }

    fun next(): GroveBiomeEnvironment = values()[(ordinal + 1) % values().size]

    companion object {
        fun fromId(id: String): GroveBiomeEnvironment =
            values().firstOrNull { it.id.equals(id, ignoreCase = true) } ?: PNW_SANCTUARY_FOREST
    }
}

/**
 * Live NOAA Weather Client, Multi-Biome Terrain/River Dynamics Solver, Out-of-Bounds Procedural
 * Sector Generator, Persistent Sector Entity Ledger, and Multi-Sector World Exporter!
 */
object SenviaNoaaBiomeAndWorldManager {
    private const val GOOGLE_AGENT_UA =
        "Mozilla/5.0 (compatible; Google-Agent; +https://developers.google.com/crawling/docs/crawlers-fetchers/google-agent)"
    private val ioPool = Executors.newSingleThreadExecutor { r ->
        Thread(r, "senvia-noaa-world-io").apply { isDaemon = true }
    }

    @Volatile var activeWorldId: String = "sanctuary_prime"
    @Volatile var sectorX: Int = 0
    @Volatile var sectorZ: Int = 0
    @Volatile var activeBiome: GroveBiomeEnvironment = GroveBiomeEnvironment.PNW_SANCTUARY_FOREST
    @Volatile var dynamicSnowAccumulation01: Float = 0.0f

    // Editable procedural sector parameters (saved per unique `(sectorX, sectorZ)` entity!)
    @Volatile var reliefAmplitudeScale: Float = 1.0f
    @Volatile var riverDischargeM3ps: Float = 4.8f
    @Volatile var rockOutcropDensity: Float = 1.0f
    @Volatile var floraCompositionScale: Float = 1.0f
    @Volatile var sectorSeed: Int = 0x5E17A0

    // Live NOAA telemetry state
    @Volatile var noaaStationCode: String = "KBLI"
    @Volatile var noaaTempC: Float = 13.8f
    @Volatile var noaaHumidity01: Float = 0.78f
    @Volatile var noaaWindSpeedMps: Float = 2.4f
    @Volatile var noaaWindDirDeg: Float = 215f
    @Volatile var noaaPressureHpa: Float = 1015.2f
    @Volatile var noaaSkySummary: String = "Partly Cloudy (Offline Climatology Baseline)"
    @Volatile var noaaLiveSynced: Boolean = false
    @Volatile var lastTransitionBanner: String = "Sector (0, 0) • PNW Sanctuary Forest"
    @Volatile var lastTransitionBannerAgeSec: Float = 0f

    data class NoaaSynopticFrame(
        val label: String,
        val offsetHours: Float,
        val tempC: Float,
        val humidity01: Float,
        val windSpeedMps: Float,
        val windDirDeg: Float,
        val cloudCover01: Float,
        val precipRateMmHr: Float,
        val isSnow: Boolean,
        val isStormGale: Boolean,
        val description: String,
    )

    @Volatile var noaaTimelineFrames: List<NoaaSynopticFrame> = emptyList()
    @Volatile var noaaTimelinePlaybackActive: Boolean = false
    @Volatile var noaaTimelinePlayheadHours: Float = 0.0f
    @Volatile var noaaTimelineSpeedHoursPerSec: Float = 0.16f
    @Volatile var synopticCloudFrontCoverage01: Float = 0.34f
    @Volatile var synopticFrontRollProgress01: Float = 0.35f
    @Volatile var activeSynopticSummary: String = "NOAA Synoptic Ready (History → Forecast)"
    @Volatile var sectorTransitionFade01: Float = 0f
        private set
    @Volatile var previousTransitionBiome: GroveBiomeEnvironment = GroveBiomeEnvironment.PNW_SANCTUARY_FOREST
        private set
    @Volatile private var sectorTransitionCooldownSec: Float = 0f

    private val pRiv0 = FloatArray(4)
    private val pRiv1 = FloatArray(4)

    fun deterministicSectorBiome(sx: Int, sz: Int): GroveBiomeEnvironment {
        val rx = ((sx + 1) % 6 + 6) % 6 - 1
        val rz = ((sz + 1) % 3 + 3) % 3 - 1
        return when {
            rx == 0 && rz == 0 -> GroveBiomeEnvironment.PNW_SANCTUARY_FOREST
            rx == 0 && rz == -1 -> GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER
            rx == 0 && rz == 1 -> GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW
            rx == 1 && rz == 0 -> GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE
            rx == -1 && rz == 0 -> GroveBiomeEnvironment.SONORAN_ARID_DESERT
            rx == 1 && rz == -1 -> GroveBiomeEnvironment.RED_ROCK_CANYON_MESA
            rx == -1 && rz == -1 -> GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD
            rx == 1 && rz == 1 -> GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID
            rx == 2 && rz == 0 -> GroveBiomeEnvironment.AFRICAN_ACACIA_SAVANNA
            rx == 2 && rz == 1 -> GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST
            rx == 2 && rz == -1 -> GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE
            rx == 3 && rz == 0 -> GroveBiomeEnvironment.NILE_GIZA_LIMESTONE_PLATEAU
            rx == 3 && rz == -1 -> GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE
            rx == 3 && rz == 1 -> GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND
            rx == 4 && rz == 0 -> GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS
            rx == 4 && rz == -1 -> GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY
            rx == 4 && rz == 1 -> GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY
            else -> GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU
        }
    }

    fun neighborBiomeForEdge(dx: Int, dz: Int): GroveBiomeEnvironment =
        deterministicSectorBiome(sectorX + dx, sectorZ + dz)

    internal fun biomeFloorTintRgb(b: GroveBiomeEnvironment): Int = when (b) {
        GroveBiomeEnvironment.SONORAN_ARID_DESERT -> 0xD9B37C
        GroveBiomeEnvironment.RED_ROCK_CANYON_MESA -> 0xB85D3B
        GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID -> 0x2F7E44
        GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU -> 0x3D6A46
        GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER -> 0x607B68
        GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW -> 0x4E8068
        GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE -> 0x4E7C44
        GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD -> 0x7A8D9A
        GroveBiomeEnvironment.AFRICAN_ACACIA_SAVANNA -> 0xC6A254
        GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST -> 0x295F38
        GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE -> 0x9B846B
        GroveBiomeEnvironment.NILE_GIZA_LIMESTONE_PLATEAU -> 0xDFBF84
        GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE -> 0xC8B088
        GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND -> 0x949C68
        GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS -> 0x638850
        GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY -> 0x5B7B54
        GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY -> 0x497A50
        GroveBiomeEnvironment.PNW_SANCTUARY_FOREST -> 0x3B6E3E
    }

    fun ecotoneEdgeBlendFactor(wx: Float, wz: Float, extX: Float, extZ: Float): Pair<Float, GroveBiomeEnvironment> {
        val beltM = (min(extX, extZ) * 0.22f).coerceIn(8.0f, 14.5f)
        val dW = wx
        val dE = extX - wx
        val dN = wz
        val dS = extZ - wz
        var minDist = dW
        var dx = -1
        var dz = 0
        if (dE < minDist) { minDist = dE; dx = 1; dz = 0 }
        if (dN < minDist) { minDist = dN; dx = 0; dz = -1 }
        if (dS < minDist) { minDist = dS; dx = 0; dz = 1 }
        if (minDist >= beltM) return 0f to activeBiome
        val u = (1.0f - (minDist / beltM)).coerceIn(0f, 1f)
        val smoothU = u * u * (3.0f - 2.0f * u)
        return (smoothU * 0.78f) to neighborBiomeForEdge(dx, dz)
    }

    /** Continuous open-world global coordinates `(globalX, globalZ)` in meters across all linked sectors. */
    fun globalWorldCoordinatesM(localX: Float, localZ: Float, extX: Float, extZ: Float): Pair<Float, Float> =
        (sectorX * extX + localX) to (sectorZ * extZ + localZ)

    /** Live 4-direction Open-World Horizon Compass summarizing approaching neighboring biomes. */
    fun nearbyBiomesCompassSummary(): String {
        val n = neighborBiomeForEdge(0, -1).title.substringBefore(" ")
        val e = neighborBiomeForEdge(1, 0).title.substringBefore(" ")
        val s = neighborBiomeForEdge(0, 1).title.substringBefore(" ")
        val w = neighborBiomeForEdge(-1, 0).title.substringBefore(" ")
        return "N:$n • E:$e • S:$s • W:$w"
    }

    fun ecotoneBlendColorArgb(baseArgb: Int, wx: Float, wz: Float, extX: Float, extZ: Float): Int {
        val (blend, nbr) = ecotoneEdgeBlendFactor(wx, wz, extX, extZ)
        if (blend <= 0.01f) return baseArgb
        val nbrRgb = biomeFloorTintRgb(nbr)
        val a = (baseArgb ushr 24) and 0xFF
        val r0 = (baseArgb ushr 16) and 0xFF
        val g0 = (baseArgb ushr 8) and 0xFF
        val b0 = baseArgb and 0xFF
        val r1 = (nbrRgb ushr 16) and 0xFF
        val g1 = (nbrRgb ushr 8) and 0xFF
        val b1 = nbrRgb and 0xFF
        val r = (r0 + (r1 - r0) * blend).roundToInt().coerceIn(0, 255)
        val g = (g0 + (g1 - g0) * blend).roundToInt().coerceIn(0, 255)
        val b = (b0 + (b1 - b0) * blend).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun worldsBaseDir(context: Context): File =
        File(AndroidWorkspaceStorage(context).sharedRoot(), "Grove/Worlds/$activeWorldId").apply { mkdirs() }

    private fun sectorEntityFile(context: Context, sx: Int, sz: Int): File =
        File(worldsBaseDir(context), "sector_${sx}_${sz}.json")

    fun listSavedSectorEntities(context: Context): List<File> =
        worldsBaseDir(context).listFiles { f -> f.isFile && f.name.startsWith("sector_") && f.name.endsWith(".json") }
            ?.sortedBy { it.name } ?: emptyList()

    fun buildOfflineSynopticTimeline(biome: GroveBiomeEnvironment = activeBiome): List<NoaaSynopticFrame> {
        val canSnow = canExperienceWinterSnow(biome)
        val winter = (activeSeason == GroveSeason.WINTER_DORMANCY) && canSnow
        val frames = ArrayList<NoaaSynopticFrame>(13)
        for (h in -4..8) {
            // Smooth synoptic wave: clear/building (-4..0h) -> approaching front (+1..+4h) -> storm peak (+4..+5h) -> gradual clearing (+6..+8h)
            val u = (h + 4) / 12.0f
            val frontBell = sin(u * PI.toFloat()).coerceIn(0f, 1f)
            val stormPeak = ((frontBell - 0.68f) / 0.32f).coerceIn(0f, 1f)
            val cloud = if (biome.isAridDesert) {
                (0.08f + 0.30f * frontBell).coerceIn(0.05f, 0.45f)
            } else {
                (0.18f + 0.78f * frontBell).coerceIn(0.14f, 0.96f)
            }
            val wind = (biome.defaultWindMps * (0.65f + 1.55f * frontBell) + stormPeak * 6.5f).coerceIn(0.8f, 22f)
            val tempShift = -3.2f * frontBell + (if (winter) -12.0f else 0f)
            val tempC = (biome.defaultTempC + tempShift).coerceIn(-12f, 44f)
            val hum = (biome.defaultHumidity01 + 0.16f * frontBell).coerceIn(0.12f, 0.98f)
            val precip = if (biome.isAridDesert) {
                if (stormPeak > 0.65f) 1.5f else 0f
            } else {
                (max(0f, cloud - 0.54f) * 28f * (0.4f + 0.8f * stormPeak)).coerceIn(0f, 24f)
            }
            val isSnowNow = canSnow && (winter || tempC <= 1.2f) && precip > 0.25f
            val isStormNow = !biome.isAridDesert && stormPeak > 0.52f && !isSnowNow
            val lbl = when {
                h < 0 -> "History ${h}h"
                h == 0 -> "Now (0h)"
                else -> "Forecast +${h}h"
            }
            val desc = when {
                isSnowNow && stormPeak > 0.45f -> "Heavy Snow Squall"
                isSnowNow -> "Steady Winter Snowfall"
                isStormNow -> "Storm Gale Front + Lightning"
                precip > 2.0f -> "Advancing Rain Band"
                cloud > 0.65f -> "Thickening Overcast Stratus"
                cloud > 0.35f -> "Rolling Cumulus Front"
                else -> "Clearing Fair Skies"
            }
            frames.add(
                NoaaSynopticFrame(
                    label = lbl,
                    offsetHours = h.toFloat(),
                    tempC = tempC,
                    humidity01 = hum,
                    windSpeedMps = wind,
                    windDirDeg = (noaaWindDirDeg + h * 7f + 360f) % 360f,
                    cloudCover01 = cloud,
                    precipRateMmHr = precip,
                    isSnow = isSnowNow,
                    isStormGale = isStormNow,
                    description = desc,
                ),
            )
        }
        return frames
    }

    fun toggleNoaaTimelinePlayback(): Boolean {
        if (noaaTimelineFrames.isEmpty()) {
            noaaTimelineFrames = buildOfflineSynopticTimeline(activeBiome)
        }
        noaaTimelinePlaybackActive = !noaaTimelinePlaybackActive
        if (noaaTimelinePlaybackActive && noaaTimelinePlayheadHours >= 7.8f) {
            noaaTimelinePlayheadHours = -4.0f
        }
        return noaaTimelinePlaybackActive
    }

    fun currentSynopticSnapshot(): NoaaSynopticFrame {
        val frames = noaaTimelineFrames.ifEmpty {
            val built = buildOfflineSynopticTimeline(activeBiome)
            noaaTimelineFrames = built
            built
        }
        val h = noaaTimelinePlayheadHours.coerceIn(frames.first().offsetHours, frames.last().offsetHours)
        var lo = frames.first()
        var hi = frames.last()
        for (i in 0 until frames.size - 1) {
            if (h >= frames[i].offsetHours && h <= frames[i + 1].offsetHours) {
                lo = frames[i]
                hi = frames[i + 1]
                break
            }
        }
        val span = (hi.offsetHours - lo.offsetHours).coerceAtLeast(0.001f)
        val t = ((h - lo.offsetHours) / span).coerceIn(0f, 1f)
        return NoaaSynopticFrame(
            label = if (t < 0.5f) lo.label else hi.label,
            offsetHours = h,
            tempC = lo.tempC + (hi.tempC - lo.tempC) * t,
            humidity01 = lo.humidity01 + (hi.humidity01 - lo.humidity01) * t,
            windSpeedMps = lo.windSpeedMps + (hi.windSpeedMps - lo.windSpeedMps) * t,
            windDirDeg = lo.windDirDeg + (hi.windDirDeg - lo.windDirDeg) * t,
            cloudCover01 = lo.cloudCover01 + (hi.cloudCover01 - lo.cloudCover01) * t,
            precipRateMmHr = lo.precipRateMmHr + (hi.precipRateMmHr - lo.precipRateMmHr) * t,
            isSnow = if (t < 0.5f) lo.isSnow else hi.isSnow,
            isStormGale = if (t < 0.5f) lo.isStormGale else hi.isStormGale,
            description = if (t < 0.5f) lo.description else hi.description,
        )
    }

    /**
     * Advances the NOAA History -> Forecast synoptic timeline ("reverse meteorology played forward"),
     * smoothly rolling clouds in, building precipitation/storms/snowfall, and dissipating systems.
     */
    fun stepNoaaSynopticTimeline(dt: Float, sim: SanctuaryGroveSimulation? = null): NoaaSynopticFrame {
        val frames = noaaTimelineFrames.ifEmpty {
            val built = buildOfflineSynopticTimeline(activeBiome)
            noaaTimelineFrames = built
            built
        }
        if (noaaTimelinePlaybackActive) {
            val minH = frames.first().offsetHours
            val maxH = frames.last().offsetHours
            noaaTimelinePlayheadHours += noaaTimelineSpeedHoursPerSec * dt.coerceIn(0f, 0.1f)
            if (noaaTimelinePlayheadHours > maxH) {
                noaaTimelinePlayheadHours = minH
            }
        }
        val snap = currentSynopticSnapshot()
        synopticCloudFrontCoverage01 += (snap.cloudCover01 - synopticCloudFrontCoverage01) * min(1f, 0.85f * dt)
        synopticFrontRollProgress01 = ((snap.offsetHours + 4f) / 12f).coerceIn(0f, 1f)
        activeSynopticSummary = "${snap.label}: ${snap.description} • Cloud ${(snap.cloudCover01 * 100f).roundToInt()}% • Wind ${"%.1f".format(Locale.US, snap.windSpeedMps)}m/s"

        if (noaaTimelinePlaybackActive && sim != null) {
            noaaTempC = snap.tempC
            noaaHumidity01 = snap.humidity01
            noaaWindSpeedMps = snap.windSpeedMps
            noaaWindDirDeg = snap.windDirDeg
            sim.solver.ambientTemperature = snap.tempC
            sim.skyClouds.applyExternalCloudCoverage(synopticCloudFrontCoverage01)
            if (snap.isSnow && canExperienceWinterSnow()) {
                val targetSnow = when {
                    snap.precipRateMmHr > 12f -> GroveSnowfallIntensity.BLIZZARD_STORM
                    snap.precipRateMmHr > 6f -> GroveSnowfallIntensity.HEAVY_SNOWFALL
                    snap.precipRateMmHr > 2.2f -> GroveSnowfallIntensity.MODERATE_SNOW
                    else -> GroveSnowfallIntensity.LIGHT_FLURRIES
                }
                if (sim.skyClouds.snowfallIntensity != targetSnow) {
                    sim.skyClouds.seedSnowAccumulationForPreset(targetSnow)
                }
                sim.skyClouds.weatherMode = GroveWeatherMode.AUTO_HYDROLOGICAL
            } else {
                if (sim.skyClouds.snowfallIntensity != GroveSnowfallIntensity.NONE) {
                    sim.skyClouds.seedSnowAccumulationForPreset(GroveSnowfallIntensity.NONE)
                }
                sim.skyClouds.weatherMode = when {
                    snap.isStormGale -> GroveWeatherMode.TEMPEST_GALE
                    snap.precipRateMmHr > 7.5f -> GroveWeatherMode.HEAVY_SQUALL
                    snap.precipRateMmHr > 1.8f -> GroveWeatherMode.RAIN_SHOWER
                    else -> GroveWeatherMode.AUTO_HYDROLOGICAL
                }
            }
        }
        return snap
    }

    /**
     * Fetches live NOAA observation history (`/stations/{id}/observations?limit=6`) and hourly forecast
     * (`/points/{lat},{lon}` -> `forecastHourly`) for `biome`, falling back gracefully to offline
     * climatology synoptic curves when unreachable.
     */
    fun syncLiveNoaaWeatherAsync(
        context: Context,
        sim: SanctuaryGroveSimulation,
        biome: GroveBiomeEnvironment = activeBiome,
        onCompleteUi: ((String) -> Unit)? = null,
    ) {
        ioPool.execute {
            val station = biome.noaaStationId
            var summaryMsg = ""
            val liveFrames = ArrayList<NoaaSynopticFrame>()
            try {
                // 1) Recent observation history (-4h .. Now)
                val obsUrl = URL("https://api.weather.gov/stations/$station/observations?limit=6")
                val conn = (obsUrl.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6000
                    readTimeout = 6000
                    setRequestProperty("User-Agent", GOOGLE_AGENT_UA)
                    setRequestProperty("Accept", "application/geo+json")
                }
                val code = conn.responseCode
                if (code in 200..299) {
                    val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                    val root = JSONObject(body)
                    val features = root.optJSONArray("features")
                    if (features != null && features.length() > 0) {
                        val newestProps = features.getJSONObject(0).optJSONObject("properties") ?: JSONObject()
                        val tVal = newestProps.optJSONObject("temperature")?.optDouble("value", Double.NaN) ?: Double.NaN
                        val rhVal = newestProps.optJSONObject("relativeHumidity")?.optDouble("value", Double.NaN) ?: Double.NaN
                        val wKmh = newestProps.optJSONObject("windSpeed")?.optDouble("value", Double.NaN) ?: Double.NaN
                        val wDir = newestProps.optJSONObject("windDirection")?.optDouble("value", Double.NaN) ?: Double.NaN
                        val pPa = newestProps.optJSONObject("barometricPressure")?.optDouble("value", Double.NaN) ?: Double.NaN
                        val desc = newestProps.optString("textDescription", "").ifBlank { "NOAA Live Observation" }

                        noaaStationCode = station
                        noaaTempC = if (!tVal.isNaN()) tVal.toFloat() else biome.defaultTempC
                        noaaHumidity01 = if (!rhVal.isNaN()) (rhVal.toFloat() / 100f).coerceIn(0.05f, 1.0f) else biome.defaultHumidity01
                        noaaWindSpeedMps = if (!wKmh.isNaN()) (wKmh.toFloat() / 3.6f).coerceIn(0f, 28f) else biome.defaultWindMps
                        if (!wDir.isNaN()) noaaWindDirDeg = wDir.toFloat()
                        if (!pPa.isNaN()) noaaPressureHpa = (pPa.toFloat() / 100f).coerceIn(940f, 1055f)
                        noaaSkySummary = "$station Live: $desc"
                        noaaLiveSynced = true

                        val nHist = min(5, features.length())
                        for (idx in (nHist - 1) downTo 0) {
                            val props = features.getJSONObject(idx).optJSONObject("properties") ?: continue
                            val ft = props.optJSONObject("temperature")?.optDouble("value", noaaTempC.toDouble())?.toFloat() ?: noaaTempC
                            val frh = ((props.optJSONObject("relativeHumidity")?.optDouble("value", (noaaHumidity01 * 100f).toDouble())?.toFloat() ?: (noaaHumidity01 * 100f)) / 100f).coerceIn(0.05f, 1f)
                            val fw = ((props.optJSONObject("windSpeed")?.optDouble("value", (noaaWindSpeedMps * 3.6f).toDouble())?.toFloat() ?: (noaaWindSpeedMps * 3.6f)) / 3.6f).coerceIn(0f, 28f)
                            val fDesc = props.optString("textDescription", desc).ifBlank { desc }
                            val low = fDesc.lowercase(Locale.US)
                            val fCloud = when {
                                "overcast" in low || "storm" in low || "rain" in low || "snow" in low -> 0.88f
                                "mostly cloudy" in low || "broken" in low -> 0.70f
                                "partly" in low || "scattered" in low -> 0.42f
                                else -> 0.16f
                            }
                            val fSnow = ("snow" in low || "flurr" in low) && canExperienceWinterSnow(biome)
                            val fStorm = "thunder" in low || "gale" in low || "storm" in low
                            val fPrecip = when {
                                fStorm -> 14.0f
                                "heavy" in low -> 11.0f
                                "rain" in low || "shower" in low || fSnow -> 5.0f
                                else -> 0.0f
                            }
                            liveFrames.add(
                                NoaaSynopticFrame(
                                    label = if (idx == 0) "Now (0h)" else "History -${idx}h",
                                    offsetHours = -idx.toFloat(),
                                    tempC = ft,
                                    humidity01 = frh,
                                    windSpeedMps = fw,
                                    windDirDeg = noaaWindDirDeg,
                                    cloudCover01 = fCloud,
                                    precipRateMmHr = fPrecip,
                                    isSnow = fSnow,
                                    isStormGale = fStorm,
                                    description = fDesc,
                                ),
                            )
                        }

                        // 2) Live NOAA Hourly Forecast (+1h .. +8h) via /points/{lat},{lon}
                        runCatching {
                            val ptUrl = URL(
                                String.format(
                                    Locale.US,
                                    "https://api.weather.gov/points/%.4f,%.4f",
                                    biome.latitudeDeg,
                                    biome.longitudeDeg,
                                ),
                            )
                            val ptConn = (ptUrl.openConnection() as HttpURLConnection).apply {
                                requestMethod = "GET"
                                connectTimeout = 5000
                                readTimeout = 5000
                                setRequestProperty("User-Agent", GOOGLE_AGENT_UA)
                                setRequestProperty("Accept", "application/geo+json")
                            }
                            if (ptConn.responseCode in 200..299) {
                                val ptJson = JSONObject(BufferedReader(InputStreamReader(ptConn.inputStream, Charsets.UTF_8)).use { it.readText() })
                                val fhHref = ptJson.optJSONObject("properties")?.optString("forecastHourly", "").orEmpty()
                                if (fhHref.startsWith("https://")) {
                                    val fhConn = (URL(fhHref).openConnection() as HttpURLConnection).apply {
                                        requestMethod = "GET"
                                        connectTimeout = 5000
                                        readTimeout = 5000
                                        setRequestProperty("User-Agent", GOOGLE_AGENT_UA)
                                        setRequestProperty("Accept", "application/geo+json")
                                    }
                                    if (fhConn.responseCode in 200..299) {
                                        val fhJson = JSONObject(BufferedReader(InputStreamReader(fhConn.inputStream, Charsets.UTF_8)).use { it.readText() })
                                        val periods = fhJson.optJSONObject("properties")?.optJSONArray("periods")
                                        if (periods != null) {
                                            val nFc = min(8, periods.length())
                                            for (p in 0 until nFc) {
                                                val po = periods.getJSONObject(p)
                                                val tF = po.optDouble("temperature", 55.0).toFloat()
                                                val tC = (tF - 32f) * (5f / 9f)
                                                val shortFc = po.optString("shortForecast", "Partly Cloudy")
                                                val lowFc = shortFc.lowercase(Locale.US)
                                                val wStr = po.optString("windSpeed", "8 mph")
                                                val wMph = Regex("\\d+").find(wStr)?.value?.toFloatOrNull() ?: 8f
                                                val wMps = (wMph * 0.44704f).coerceIn(0.5f, 28f)
                                                val fcCloud = when {
                                                    "storm" in lowFc || "rain" in lowFc || "snow" in lowFc || "cloudy" in lowFc -> 0.86f
                                                    "partly" in lowFc -> 0.46f
                                                    else -> 0.18f
                                                }
                                                val fcSnow = ("snow" in lowFc || "flurr" in lowFc) && canExperienceWinterSnow(biome)
                                                val fcStorm = "thunder" in lowFc || "storm" in lowFc || "gale" in lowFc
                                                val fcPrecip = when {
                                                    fcStorm -> 14.5f
                                                    "rain" in lowFc || "shower" in lowFc || fcSnow -> 5.5f
                                                    else -> 0f
                                                }
                                                liveFrames.add(
                                                    NoaaSynopticFrame(
                                                        label = "Forecast +${p + 1}h",
                                                        offsetHours = (p + 1).toFloat(),
                                                        tempC = tC,
                                                        humidity01 = (noaaHumidity01 + (fcCloud - 0.5f) * 0.25f).coerceIn(0.15f, 0.98f),
                                                        windSpeedMps = wMps,
                                                        windDirDeg = noaaWindDirDeg,
                                                        cloudCover01 = fcCloud,
                                                        precipRateMmHr = fcPrecip,
                                                        isSnow = fcSnow,
                                                        isStormGale = fcStorm,
                                                        description = shortFc,
                                                    ),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (liveFrames.size >= 3) {
                            noaaTimelineFrames = liveFrames
                        } else {
                            noaaTimelineFrames = buildOfflineSynopticTimeline(biome)
                        }
                        summaryMsg = "NOAA $station synced (${noaaTimelineFrames.size} history+forecast frames): ${"%.1f".format(Locale.US, noaaTempC)}°C, RH ${(noaaHumidity01 * 100f).roundToInt()}%, Wind ${"%.1f".format(Locale.US, noaaWindSpeedMps)} m/s ($desc)"
                    } else {
                        throw IllegalStateException("Empty NOAA observations")
                    }
                } else {
                    throw IllegalStateException("HTTP $code")
                }
            } catch (_: Throwable) {
                noaaStationCode = station
                noaaTempC = biome.defaultTempC
                noaaHumidity01 = biome.defaultHumidity01
                noaaWindSpeedMps = biome.defaultWindMps
                noaaSkySummary = "$station Climatology (${biome.title.substringAfter(' ')})"
                noaaLiveSynced = false
                noaaTimelineFrames = buildOfflineSynopticTimeline(biome)
                summaryMsg = "Using $station NOAA climatology timeline (${noaaTimelineFrames.size} frames, ${"%.1f".format(Locale.US, noaaTempC)}°C)"
            }
            applyAtmosphericStateToSim(sim)
            if (context is Activity && onCompleteUi != null) {
                SenviaSafeUi.runOnUiIfAlive(context, "SenviaNoaaBiomeAndWorldManager#noaaSync") { onCompleteUi(summaryMsg) }
            }
        }
    }

    fun applyAtmosphericStateToSim(sim: SanctuaryGroveSimulation) {
        sim.solver.ambientTemperature = noaaTempC
        val reg = sim.fieldRegistry
        val rad = noaaWindDirDeg * (PI.toFloat() / 180f)
        val wx = cos(rad) * noaaWindSpeedMps * 0.35f
        val wz = sin(rad) * noaaWindSpeedMps * 0.35f
        for (i in 0 until reg.uAir.size) {
            reg.tempAirC[i] = noaaTempC
            reg.relHumidity[i] = noaaHumidity01
            reg.uAir[i] = wx
            reg.wAir[i] = wz
        }
        sim.skyClouds.applyExternalCloudCoverage(
            when {
                activeBiome.isAridDesert -> 0.10f
                noaaHumidity01 > 0.82f -> 0.72f
                else -> (noaaHumidity01 * 0.65f).coerceIn(0.14f, 0.82f)
            }
        )
    }

    /**
     * Evaluates meandering river centerline X(z) and shallow-water flow vector when `activeBiome.hasActiveRiverChannel`.
     */
    @Volatile var activeSeason: GroveSeason = GroveCalendarPhenology.currentRealSeason()

    fun riverCenterXAtZ(reg: GroveFieldRegistry, wz: Float): Float {
        val extX = reg.worldExtentX()
        val phase = (sectorSeed and 0xFF) * 0.04f
        return extX * 0.48f + sin(wz * 0.14f + phase) * (extX * 0.16f)
    }

    /** Deserts and Mesoamerican Tropical Jungle remain snow-free year-round. */
    fun canExperienceWinterSnow(biome: GroveBiomeEnvironment = activeBiome): Boolean =
        !biome.isAridDesert &&
            biome != GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID &&
            biome != GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU

    /**
     * Evaluates seasonal snow & Spring thaw accumulation `[0f .. 1f]` at `(wx, wz)`:
     * - Winter (`WINTER_DORMANCY`): continuous snow blanket in temperate/alpine biomes (0f over open water).
     * - Spring (`SPRING_BUDBREAK`): patchy upper-elevation thaw & cold north hollows feeding meltwater.
     * - Strictly 0f in Arid Desert, Canyon Mesa, Bayou, and Mesoamerican Jungle.
     */
    fun seasonalSnowCoverAt(
        reg: GroveFieldRegistry,
        wx: Float,
        wz: Float,
        season: GroveSeason = activeSeason,
        biome: GroveBiomeEnvironment = activeBiome,
    ): Float {
        if (!canExperienceWinterSnow(biome)) return 0f
        if (reg.waterDepthAt(wx, wz) > 0.02f) return 0f
        val elev = reg.terrainHeightAt(wx, wz)
        val patchNoise = 0.5f + 0.5f * (sin(wx * 0.55f + 0.4f) * cos(wz * 0.48f - 0.3f))
        val driftWave = 0.5f + 0.5f * sin(wx * 0.28f - wz * 0.31f + 0.7f)
        val dynAccum = dynamicSnowAccumulation01.coerceIn(0f, 1f)
        val baseCover = when (season) {
            GroveSeason.WINTER_DORMANCY -> {
                val glacialBonus = if (biome == GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD ||
                    biome == GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER
                ) 0.16f else 0f
                val floorCover = if (dynAccum > 0.02f) {
                    (dynAccum * 0.92f + glacialBonus * 0.5f + (patchNoise - 0.35f) * 0.24f + (elev * 0.10f).coerceIn(0f, 0.14f))
                } else {
                    (0.32f + glacialBonus + 0.22f * patchNoise + (elev * 0.12f).coerceIn(0f, 0.16f))
                }
                floorCover.coerceIn(0f, 0.98f)
            }
            GroveSeason.SPRING_BUDBREAK -> {
                val elevThaw = ((elev - 0.72f) / 0.85f).coerceIn(0f, 1f)
                val patchThaw = ((patchNoise - 0.56f) / 0.44f).coerceIn(0f, 1f)
                (elevThaw * 0.44f * (0.4f + 0.6f * patchThaw)).coerceIn(0f, 0.48f)
            }
            else -> 0f
        }
        val activeAccumCover = if (dynAccum > 0.01f) {
            val dustingThreshold = (0.35f * (1f - dynAccum)).coerceIn(0f, 0.35f)
            val shaped = ((dynAccum * (0.72f + 0.36f * driftWave) + (patchNoise - dustingThreshold) * 0.28f)
                .coerceIn(0f, 0.98f))
            shaped
        } else {
            0f
        }
        return max(baseCover, activeAccumCover).coerceIn(0f, 0.98f)
    }

    /**
     * Advances shallow-water velocity `(waterVelX, waterVelZ)` in every submerged cell from:
     * 1) Meandering river channel downstream tangent & Spring snowmelt discharge boost
     * 2) Reflecting Pond feeder-to-outflow gentle circulation + wind shear stress
     * 3) Hydrodynamic bow-wakes from swimming Anaconda / wading wildlife
     */
    fun updateShallowWaterVelocityField(sim: SanctuaryGroveSimulation, dt: Float) {
        val reg = sim.fieldRegistry
        val season = sim.microEcology.currentSeason
        activeSeason = season
        val biome = activeBiome
        val thawBoost = if (season == GroveSeason.SPRING_BUDBREAK && canExperienceWinterSnow(biome)) 1.38f else 1.0f
        val isRiverBiome = biome.hasActiveRiverChannel || biome == GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID ||
            biome == GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU
        val dischargeNorm = (riverDischargeM3ps / 4.2f).coerceIn(0.45f, 2.4f) * thawBoost
        val pondCx = reg.worldExtentX() * 0.26f
        val pondCz = reg.worldExtentZ() * 0.27f
        val phase = (sectorSeed and 0xFF) * 0.04f
        val extX = reg.worldExtentX()
        val liveAnaconda = sim.animalGraphs.firstOrNull {
            it.species.speciesId.contains("eunectes") && GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(it, biome)
        }
        val blend = (dt * 3.8f).coerceIn(0.05f, 0.35f)

        for (z in 0 until reg.sizeZ) {
            val wz = (z + 0.5f) * reg.cellSizeZ
            val dRivDxDz = cos(wz * 0.14f + phase) * 0.14f * (extX * 0.16f) +
                (if (biome == GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID) cos(wz * 0.24f) * 1.35f * 0.24f else 0f)
            val tanLen = sqrt(dRivDxDz * dRivDxDz + 1f).coerceAtLeast(1f)
            val rivTx = dRivDxDz / tanLen
            val rivTz = 1f / tanLen

            for (x in 0 until reg.sizeX) {
                val i2 = reg.idx2D(x, z)
                val hw = reg.waterDepthM[i2]
                if (hw <= 0.015f) {
                    reg.waterVelX[i2] = 0f
                    reg.waterVelZ[i2] = 0f
                    continue
                }
                val wx = (x + 0.5f) * reg.cellSizeX
                val windTop = reg.idx3D(x, (reg.sizeY / 2).coerceIn(1, reg.sizeY - 1), z)
                val windPushX = reg.uAir[windTop] * 0.06f
                val windPushZ = reg.wAir[windTop] * 0.06f

                var targetVx: Float
                var targetVz: Float
                if (isRiverBiome) {
                    val speedMps = (0.34f + 0.38f * hw.coerceIn(0f, 1.2f)) * dischargeNorm
                    targetVx = rivTx * speedMps + windPushX
                    targetVz = rivTz * speedMps + windPushZ
                } else {
                    val rx = wx - pondCx
                    val rz = wz - pondCz
                    val rDist = sqrt(rx * rx + rz * rz).coerceAtLeast(0.35f)
                    val swirl = (0.14f / (1f + 0.25f * rDist)) * thawBoost
                    targetVx = (-0.11f * thawBoost) + (-rz / rDist) * swirl + windPushX
                    targetVz = (0.09f * thawBoost) + (rx / rDist) * swirl + windPushZ
                }

                if (liveAnaconda != null && abs(liveAnaconda.rootVx) + abs(liveAnaconda.rootVz) > 0.05f) {
                    val adx = wx - liveAnaconda.rootX
                    val adz = wz - liveAnaconda.rootZ
                    val ad2 = adx * adx + adz * adz
                    if (ad2 < 1.8f) {
                        val fall = 1f - (ad2 / 1.8f)
                        targetVx += liveAnaconda.rootVx * 0.45f * fall
                        targetVz += liveAnaconda.rootVz * 0.45f * fall
                    }
                }

                reg.waterVelX[i2] = (reg.waterVelX[i2] + (targetVx - reg.waterVelX[i2]) * blend).coerceIn(-2.2f, 2.2f)
                reg.waterVelZ[i2] = (reg.waterVelZ[i2] + (targetVz - reg.waterVelZ[i2]) * blend).coerceIn(-2.2f, 2.2f)
            }
        }
    }

    /**
     * Applies biome topography, rounded hills, desert sandstone mesas, or meandering alpine river gorge
     * to `sim` for sector `(sx, sz)`!
     */
    fun applyProceduralSectorToSimulation(sim: SanctuaryGroveSimulation, sx: Int, sz: Int) = synchronized(sim.renderSyncLock) {
        val reg = sim.fieldRegistry
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val seedPhaseX = ((sectorSeed and 0x3FF) * 0.017f) + sx * 1.73f
        val seedPhaseZ = (((sectorSeed ushr 10) and 0x3FF) * 0.019f) + sz * 1.91f

        for (z in 0 until reg.sizeZ) {
            val wz = (z + 0.5f) * reg.cellSizeZ
            val rivCx = riverCenterXAtZ(reg, wz)
            for (x in 0 until reg.sizeX) {
                val wx = (x + 0.5f) * reg.cellSizeX
                val i2 = reg.idx2D(x, z)

                when (activeBiome) {
                    GroveBiomeEnvironment.SONORAN_ARID_DESERT -> {
                        // Stepped red-rock sandstone mesas, wind-rippled desert dunes & dry arroyo wash!
                        val dune = 0.34f * sin(wx * 0.22f + seedPhaseX) * cos(wz * 0.18f + seedPhaseZ)
                        val mesaRaw = sin(wx * 0.09f - seedPhaseZ) * sin(wz * 0.095f + seedPhaseX)
                        val mesa = if (mesaRaw > 0.35f) 0.85f + 0.45f * ((mesaRaw - 0.35f) / 0.65f) else max(0f, mesaRaw) * 0.5f
                        reg.terrainElevationM[i2] = (0.35f + (dune + mesa) * reliefAmplitudeScale).coerceIn(0.08f, 2.65f)
                        // Small desert oasis spring only in sector (0,0) if high flora scale; otherwise dry desert sand
                        reg.waterDepthM[i2] = 0f
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = 0.11f
                        }
                    }
                    GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER,
                    GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW -> {
                        // Steep granite valley walls + active carved meandering river channel with hydraulic slope!
                        val distRiv = abs(wx - rivCx)
                        val halfWidth = if (activeBiome == GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER) 2.35f else 3.25f
                        val valleyWall = ((distRiv - halfWidth).coerceAtLeast(0f) * (if (activeBiome == GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER) 0.16f else 0.06f))
                        val mountainWave = (0.42f * sin(wx * 0.16f + seedPhaseX) + 0.32f * cos(wz * 0.15f + seedPhaseZ)) * reliefAmplitudeScale
                        val downstreamDrop = (wz / extZ) * 0.28f
                        if (distRiv < halfWidth) {
                            val chanNorm = distRiv / halfWidth
                            val bedDepth = (1.0f - chanNorm * chanNorm) * (0.34f + 0.05f * riverDischargeM3ps).coerceIn(0.18f, 0.78f)
                            val waterSurf = 0.52f - downstreamDrop
                            reg.terrainElevationM[i2] = (waterSurf - bedDepth).coerceAtLeast(0.04f)
                            reg.waterDepthM[i2] = (waterSurf - reg.terrainElevationM[i2]).coerceAtLeast(0.08f)
                        } else {
                            reg.terrainElevationM[i2] = (0.56f - downstreamDrop + valleyWall + mountainWave).coerceIn(0.15f, 3.10f)
                            reg.waterDepthM[i2] = 0f
                        }
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = if (distRiv < halfWidth + 2.5f) 0.85f else 0.48f
                        }
                    }
                    GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID -> {
                        // Humid jungle basin with flat graded plaza prepared for stepped limestone temple-pyramid
                        val jungleRoll = (0.28f * sin(wx * 0.17f + seedPhaseX) * cos(wz * 0.16f + seedPhaseZ) +
                            0.14f * cos((wx - wz) * 0.22f)) * reliefAmplitudeScale
                        val jungleRivCx = rivCx * 0.85f + 1.35f * sin(wz * 0.24f)
                        val streamDist = abs(wx - jungleRivCx)
                        if (streamDist < 2.05f) {
                            val chanNorm = streamDist / 2.05f
                            val bed = (1f - chanNorm * chanNorm) * 0.38f
                            reg.terrainElevationM[i2] = (0.42f - bed).coerceAtLeast(0.05f)
                            reg.waterDepthM[i2] = (0.44f - reg.terrainElevationM[i2]).coerceAtLeast(0.08f)
                        } else {
                            reg.terrainElevationM[i2] = (0.46f + jungleRoll).coerceIn(0.14f, 2.25f)
                            reg.waterDepthM[i2] = 0f
                        }
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = 0.78f
                        }
                    }
                    GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU -> {
                        // Low swamp relief with shallow meandering bayou water channel & hummocks
                        val bayouDist = abs(wx - rivCx)
                        val hummock = (0.22f * sin(wx * 0.24f + seedPhaseX) * cos(wz * 0.22f + seedPhaseZ) +
                            0.12f * sin((wx + wz) * 0.31f)) * reliefAmplitudeScale
                        if (bayouDist < 3.8f || hummock < -0.05f) {
                            val depth = (0.24f + (1f - (bayouDist / 4.2f).coerceIn(0f, 1f)) * 0.28f).coerceIn(0.10f, 0.52f)
                            reg.terrainElevationM[i2] = (0.36f - depth).coerceAtLeast(0.04f)
                            reg.waterDepthM[i2] = (0.34f - reg.terrainElevationM[i2]).coerceAtLeast(0.08f)
                        } else {
                            reg.terrainElevationM[i2] = (0.38f + hummock.coerceAtLeast(0f)).coerceIn(0.22f, 1.15f)
                            reg.waterDepthM[i2] = 0f
                        }
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = 0.94f
                        }
                    }
                    GroveBiomeEnvironment.RED_ROCK_CANYON_MESA -> {
                        // Terraced red sandstone canyon walls & Oak Creek spring channel
                        val distCreek = abs(wx - rivCx)
                        val rawButte = sin(wx * 0.11f + seedPhaseX) * cos(wz * 0.10f - seedPhaseZ)
                        val terrace = (kotlin.math.floor((rawButte + 1.0f) * 3.0f) / 3.0f) * 1.15f * reliefAmplitudeScale
                        if (distCreek < 1.95f) {
                            val cn = distCreek / 1.95f
                            val bed = (1f - cn * cn) * 0.34f
                            reg.terrainElevationM[i2] = (0.42f - bed).coerceAtLeast(0.05f)
                            reg.waterDepthM[i2] = (0.40f - reg.terrainElevationM[i2]).coerceAtLeast(0.06f)
                        } else {
                            val canyonWall = ((distCreek - 1.95f).coerceAtLeast(0f) * 0.12f)
                            reg.terrainElevationM[i2] = (0.48f + terrace + canyonWall).coerceIn(0.14f, 3.15f)
                            reg.waterDepthM[i2] = 0f
                        }
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = if (distCreek < 3.4f) 0.72f else 0.18f
                        }
                    }
                    GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE -> {
                        // Tranquil Arashiyama terraced hillside with mossy Katsura stream
                        val streamDist = abs(wx - (rivCx * 0.92f))
                        val slope = (wz / extZ) * 0.62f * reliefAmplitudeScale
                        val knoll = 0.20f * sin(wx * 0.18f + seedPhaseX) * cos(wz * 0.17f + seedPhaseZ) * reliefAmplitudeScale
                        if (streamDist < 2.05f) {
                            val cn = streamDist / 2.05f
                            val bed = (1f - cn * cn) * 0.30f
                            reg.terrainElevationM[i2] = (0.40f - bed).coerceAtLeast(0.05f)
                            reg.waterDepthM[i2] = (0.39f - reg.terrainElevationM[i2]).coerceAtLeast(0.07f)
                        } else {
                            reg.terrainElevationM[i2] = (0.44f + slope + knoll).coerceIn(0.14f, 2.35f)
                            reg.waterDepthM[i2] = 0f
                        }
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = if (streamDist < 4.5f) 0.84f else 0.66f
                        }
                    }
                    GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD -> {
                        // Dramatic granite spires rising above a wide turquoise glacial meltwater fjord
                        val fjordDist = abs(wx - rivCx)
                        val spires = (0.68f * abs(sin(wx * 0.15f + seedPhaseX)) * abs(cos(wz * 0.14f + seedPhaseZ)) +
                            0.35f * sin((wx - wz) * 0.19f)) * reliefAmplitudeScale
                        if (fjordDist < 3.45f) {
                            val cn = fjordDist / 3.45f
                            val bed = (1f - cn * cn) * 0.62f
                            reg.terrainElevationM[i2] = (0.50f - bed).coerceAtLeast(0.04f)
                            reg.waterDepthM[i2] = (0.48f - reg.terrainElevationM[i2]).coerceAtLeast(0.10f)
                        } else {
                            val cliff = (fjordDist - 3.45f) * 0.21f
                            reg.terrainElevationM[i2] = (0.54f + cliff + spires).coerceIn(0.16f, 3.45f)
                            reg.waterDepthM[i2] = 0f
                        }
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = if (fjordDist < 5.0f) 0.88f else 0.54f
                        }
                    }
                    GroveBiomeEnvironment.AFRICAN_ACACIA_SAVANNA -> {
                        val savDist = abs(wx - rivCx)
                        val swell = (0.24f * sin(wx * 0.12f + seedPhaseX) * cos(wz * 0.11f + seedPhaseZ)) * reliefAmplitudeScale
                        if (savDist < 2.25f) {
                            val cn = savDist / 2.25f
                            val bed = (1f - cn * cn) * 0.36f
                            reg.terrainElevationM[i2] = (0.40f - bed).coerceAtLeast(0.05f)
                            reg.waterDepthM[i2] = (0.39f - reg.terrainElevationM[i2]).coerceAtLeast(0.07f)
                        } else {
                            reg.terrainElevationM[i2] = (0.46f + swell).coerceIn(0.18f, 1.95f)
                            reg.waterDepthM[i2] = 0f
                        }
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = if (savDist < 4.0f) 0.72f else 0.28f
                        }
                    }
                    GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST -> {
                        val gorgeDist = abs(wx - rivCx)
                        val bank = ((gorgeDist - 2.65f).coerceAtLeast(0f) * 0.14f)
                        val mossRoll = (0.30f * sin(wx * 0.18f + seedPhaseX) + 0.20f * cos(wz * 0.19f + seedPhaseZ)) * reliefAmplitudeScale
                        if (gorgeDist < 2.65f) {
                            val cn = gorgeDist / 2.65f
                            val bed = (1f - cn * cn) * 0.56f
                            reg.terrainElevationM[i2] = (0.52f - bed).coerceAtLeast(0.05f)
                            reg.waterDepthM[i2] = (0.50f - reg.terrainElevationM[i2]).coerceAtLeast(0.12f)
                        } else {
                            reg.terrainElevationM[i2] = (0.58f + bank + mossRoll).coerceIn(0.18f, 2.90f)
                            reg.waterDepthM[i2] = 0f
                        }
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = 0.88f
                        }
                    }
                    GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE -> {
                        val tankDist = abs(wx - rivCx)
                        val terrace = (0.28f * sin(wx * 0.13f + seedPhaseX) * cos(wz * 0.12f + seedPhaseZ)) * reliefAmplitudeScale
                        if (tankDist < 1.95f) {
                            val cn = tankDist / 1.95f
                            val bed = (1f - cn * cn) * 0.34f
                            reg.terrainElevationM[i2] = (0.42f - bed).coerceAtLeast(0.05f)
                            reg.waterDepthM[i2] = (0.40f - reg.terrainElevationM[i2]).coerceAtLeast(0.07f)
                        } else {
                            reg.terrainElevationM[i2] = (0.48f + terrace).coerceIn(0.16f, 2.35f)
                            reg.waterDepthM[i2] = 0f
                        }
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = if (tankDist < 3.6f) 0.74f else 0.38f
                        }
                    }
                    GroveBiomeEnvironment.NILE_GIZA_LIMESTONE_PLATEAU -> {
                        val nileDist = abs(wx - rivCx)
                        val drift = (0.24f * sin(wx * 0.11f + seedPhaseX) * cos(wz * 0.10f + seedPhaseZ)) * reliefAmplitudeScale
                        if (nileDist < 2.55f) {
                            val cn = nileDist / 2.55f
                            val bed = (1f - cn * cn) * 0.44f
                            reg.terrainElevationM[i2] = (0.38f - bed).coerceAtLeast(0.04f)
                            reg.waterDepthM[i2] = (0.37f - reg.terrainElevationM[i2]).coerceAtLeast(0.09f)
                        } else {
                            val shelf = if (nileDist > 5.5f) 0.34f else 0.0f
                            reg.terrainElevationM[i2] = (0.42f + shelf + drift).coerceIn(0.14f, 2.20f)
                            reg.waterDepthM[i2] = 0f
                        }
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = if (nileDist < 4.5f) 0.84f else 0.14f
                        }
                    }
                    GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE -> {
                        val ridge = (0.36f * sin(wx * 0.10f + seedPhaseX) * cos(wz * 0.11f + seedPhaseZ)) * reliefAmplitudeScale
                        val crown = if (hypot(wx - extX * 0.65f, wz - extZ * 0.65f) < 9.5f) 0.32f else 0.0f
                        reg.terrainElevationM[i2] = (0.48f + crown + ridge).coerceIn(0.16f, 2.40f)
                        reg.waterDepthM[i2] = 0f
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = 0.22f
                        }
                    }
                    GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND -> {
                        val stDist = abs(wx - rivCx)
                        val terrace = (0.32f * sin(wx * 0.14f + seedPhaseX) + 0.18f * cos(wz * 0.15f + seedPhaseZ)) * reliefAmplitudeScale
                        if (stDist < 1.85f) {
                            val cn = stDist / 1.85f
                            reg.terrainElevationM[i2] = (0.42f - (1f - cn * cn) * 0.32f).coerceAtLeast(0.06f)
                            reg.waterDepthM[i2] = (0.40f - reg.terrainElevationM[i2]).coerceAtLeast(0.08f)
                        } else {
                            reg.terrainElevationM[i2] = (0.50f + terrace).coerceIn(0.18f, 2.55f)
                            reg.waterDepthM[i2] = 0f
                        }
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = if (stDist < 3.4f) 0.72f else 0.40f
                        }
                    }
                    GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS -> {
                        val avDist = abs(wx - rivCx)
                        val roll = (0.26f * sin(wx * 0.10f + seedPhaseX) * cos(wz * 0.10f + seedPhaseZ)) * reliefAmplitudeScale
                        if (avDist < 2.05f) {
                            val cn = avDist / 2.05f
                            reg.terrainElevationM[i2] = (0.42f - (1f - cn * cn) * 0.34f).coerceAtLeast(0.05f)
                            reg.waterDepthM[i2] = (0.40f - reg.terrainElevationM[i2]).coerceAtLeast(0.08f)
                        } else {
                            reg.terrainElevationM[i2] = (0.48f + roll).coerceIn(0.16f, 2.10f)
                            reg.waterDepthM[i2] = 0f
                        }
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = 0.66f
                        }
                    }
                    GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY -> {
                        val gDist = abs(wx - rivCx)
                        val cliff = ((gDist - 2.35f).coerceAtLeast(0f) * 0.15f)
                        val karst = (0.34f * sin(wx * 0.16f + seedPhaseX) + 0.22f * cos(wz * 0.15f + seedPhaseZ)) * reliefAmplitudeScale
                        if (gDist < 2.35f) {
                            val cn = gDist / 2.35f
                            reg.terrainElevationM[i2] = (0.48f - (1f - cn * cn) * 0.44f).coerceAtLeast(0.05f)
                            reg.waterDepthM[i2] = (0.46f - reg.terrainElevationM[i2]).coerceAtLeast(0.09f)
                        } else {
                            reg.terrainElevationM[i2] = (0.52f + cliff + karst).coerceIn(0.16f, 2.85f)
                            reg.waterDepthM[i2] = 0f
                        }
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = if (gDist < 4.0f) 0.80f else 0.56f
                        }
                    }
                    GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY -> {
                        val mDist = abs(wx - rivCx)
                        val bank = (0.26f * sin(wx * 0.15f + seedPhaseX) * cos(wz * 0.14f + seedPhaseZ)) * reliefAmplitudeScale
                        if (mDist < 2.25f) {
                            val cn = mDist / 2.25f
                            reg.terrainElevationM[i2] = (0.44f - (1f - cn * cn) * 0.38f).coerceAtLeast(0.05f)
                            reg.waterDepthM[i2] = (0.42f - reg.terrainElevationM[i2]).coerceAtLeast(0.09f)
                        } else {
                            reg.terrainElevationM[i2] = (0.48f + bank).coerceIn(0.15f, 2.20f)
                            reg.waterDepthM[i2] = 0f
                        }
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = 0.78f
                        }
                    }
                    GroveBiomeEnvironment.PNW_SANCTUARY_FOREST -> {
                        val pondCx = extX * 0.26f
                        val pondCz = extZ * 0.27f
                        val dp = hypot(wx - pondCx, wz - pondCz)
                        val hill = (0.32f * sin(wx * 0.15f + seedPhaseX) * cos(wz * 0.14f + seedPhaseZ) +
                            0.18f * cos((wx + wz) * 0.21f + seedPhaseX)) * reliefAmplitudeScale
                        if (dp < 5.4f) {
                            val bowl = (1f - (dp / 5.4f) * (dp / 5.4f)) * 0.56f
                            reg.terrainElevationM[i2] = (0.44f - bowl).coerceAtLeast(0.04f)
                            reg.waterDepthM[i2] = (0.42f - reg.terrainElevationM[i2]).coerceAtLeast(0f)
                        } else {
                            reg.terrainElevationM[i2] = (0.48f + hill).coerceIn(0.12f, 2.25f)
                            reg.waterDepthM[i2] = 0f
                        }
                        for (sl in 0 until reg.soilLayers) {
                            reg.soilMoistureW[reg.idxSoil(x, sl, z)] = if (dp < 7.0f) 0.86f else 0.56f
                        }
                    }
                }
            }
        }

        // Rotated multi-octave organic domain-warped relief pass + 2 dry-ground smoothing passes (eliminates egg-carton grid waves!)
        val rawBase = reg.terrainElevationM.clone()
        for (z in 1 until reg.sizeZ - 1) {
            val wz = (z + 0.5f) * reg.cellSizeZ
            for (x in 1 until reg.sizeX - 1) {
                val c = reg.idx2D(x, z)
                if (reg.waterDepthM[c] > 0.02f) continue
                val wx = (x + 0.5f) * reg.cellSizeX
                val uRot = wx * 0.80f + wz * 0.60f
                val vRot = -wx * 0.60f + wz * 0.80f
                val orgHarm = (
                    0.095f * sin(uRot * 0.19f + seedPhaseX) * cos(vRot * 0.17f - seedPhaseZ) +
                        0.048f * sin(uRot * 0.43f - vRot * 0.29f + seedPhaseZ) +
                        0.022f * cos(uRot * 0.87f + vRot * 0.71f)
                    ) * reliefAmplitudeScale
                reg.terrainElevationM[c] = (rawBase[c] + orgHarm).coerceAtLeast(0.08f)
            }
        }
        for (pass in 0 until 2) {
            val copyElev = reg.terrainElevationM.clone()
            for (z in 1 until reg.sizeZ - 1) {
                for (x in 1 until reg.sizeX - 1) {
                    val c = reg.idx2D(x, z)
                    if (reg.waterDepthM[c] > 0.02f) continue
                    reg.terrainElevationM[c] = 0.52f * copyElev[c] + 0.12f * (
                        copyElev[reg.idx2D(x - 1, z)] +
                            copyElev[reg.idx2D(x + 1, z)] +
                            copyElev[reg.idx2D(x, z - 1)] +
                            copyElev[reg.idx2D(x, z + 1)]
                        )
                }
            }
        }

        // Regenerate biome-distinct tree species, spatial distribution, rock formations & sanctuary objects
        // so every environment is a genuinely independent world generation (never the same trees/objects)!
        val biomeSalt = ((activeBiome.ordinal + 1) * 26544357) xor sectorSeed xor (sx * 73856093) xor (sz * 19349663)
        val biomeGenomes = buildDistinctGenomesForBiome(activeBiome)
        val targetTreeCount = when (activeBiome) {
            GroveBiomeEnvironment.SONORAN_ARID_DESERT -> 16
            GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD -> 20
            GroveBiomeEnvironment.RED_ROCK_CANYON_MESA -> 22
            GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW -> 24
            GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER -> 26
            GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU -> 32
            GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID -> 34
            GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE -> 38
            GroveBiomeEnvironment.AFRICAN_ACACIA_SAVANNA -> 18
            GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST -> 34
            GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE -> 22
            GroveBiomeEnvironment.NILE_GIZA_LIMESTONE_PLATEAU -> 16
            GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE -> 14
            GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND -> 22
            GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS -> 18
            GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY -> 28
            GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY -> 32
            GroveBiomeEnvironment.PNW_SANCTUARY_FOREST -> 36
        }
        sim.treeEntities.clear()
        val showLibEarly = when (activeBiome) {
            GroveBiomeEnvironment.PNW_SANCTUARY_FOREST,
            GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE,
            GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID -> ((abs(sx) + abs(sz)) % 2 == 0)
            else -> (sx == 0 && sz == 0 && activeBiome == GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW)
        }
        sim.stoneGroveLibrary.syncForWorld(reg, sectorHasLibrary = showLibEarly)
        sim.kyotoTeahouse.configureInSector(reg, activeBiome)
        // Ensure shallow water never floods Sanctuary footpaths
        for (gzT in 0 until reg.sizeZ) {
            val wzT = (gzT + 0.5f) * reg.cellSizeZ
            for (gxT in 0 until reg.sizeX) {
                val wxT = (gxT + 0.5f) * reg.cellSizeX
                val distT = GroveSanctuaryTrailNetwork.distanceToTrailCenterM(
                    wxT, wzT, extX, extZ,
                    sim.stoneGroveLibrary.presentInSector, sim.stoneGroveLibrary.centerX, sim.stoneGroveLibrary.centerZ,
                    sim.kyotoTeahouse.presentInSector, sim.kyotoTeahouse.centerX, sim.kyotoTeahouse.centerZ,
                )
                val i2T = reg.idx2D(gxT, gzT)
                if (distT < 0.85f && reg.waterDepthM[i2T] < 0.14f) {
                    reg.waterDepthM[i2T] = 0f
                }
            }
        }
        for (idx in 0 until targetTreeCount) {
            val hSeed = ((biomeSalt + idx * 73856093) xor (idx * 19349663 + 0x1F3D5B)) and 0x7FFFFFFF
            var tx = 2.5f + ((hSeed % 1000) / 1000f) * (extX - 5.0f)
            var tz = 2.5f + (((hSeed / 1000) % 1000) / 1000f) * (extZ - 5.0f)
            val allowShallowWade = (activeBiome == GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU)
            val maxWater = if (allowShallowWade) 0.24f else 0.035f
            var tries = 0
            while ((reg.waterDepthAt(tx, tz) > maxWater ||
                    sim.sanctuaryArchitecture.isInsideWalkwayOrPlinth(tx, tz, 1.15f) ||
                    GroveSanctuaryTrailNetwork.distanceToTrailCenterM(
                        tx, tz, extX, extZ,
                        sim.stoneGroveLibrary.presentInSector, sim.stoneGroveLibrary.centerX, sim.stoneGroveLibrary.centerZ,
                        sim.kyotoTeahouse.presentInSector, sim.kyotoTeahouse.centerX, sim.kyotoTeahouse.centerZ,
                    ) < 1.15f) && tries < 10
            ) {
                tx = 2.4f + (((tx - 2.4f) + 5.7f + tries * 1.9f) % (extX - 4.8f))
                tz = 2.4f + (((tz - 2.4f) + 4.3f + tries * 2.3f) % (extZ - 4.8f))
                tries++
            }
            val genome = biomeGenomes[idx % biomeGenomes.size]
            val mat = (0.68f + ((hSeed % 52) / 100f) * floraCompositionScale).coerceIn(0.45f, 1.38f)
            sim.treeEntities.add(
                TreeEntity(
                    entityIndex = idx + 1,
                    genome = genome,
                    rootSeed = (biomeSalt.toLong() and 0xFFFFFFFFL) + idx * 977L + 101L,
                    canopySeed = (biomeSalt.toLong() and 0xFFFFFFFFL) + idx * 1301L + 307L,
                    baseX = tx,
                    baseZ = tz,
                    maturityScale = mat,
                )
            )
        }

        // Biome-distinct boulder shapes, sizes & coordinates (preserving immutable BasaltBoulder.copy contract)
        val boulderHeightMul = when (activeBiome) {
            GroveBiomeEnvironment.RED_ROCK_CANYON_MESA -> 1.55f
            GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD -> 1.65f
            GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER -> 1.35f
            GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU -> 0.52f
            GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE -> 0.78f
            else -> 1.0f
        }
        for (bIdx in sim.volumetricCycle.basaltBoulders.indices) {
            val b0 = sim.volumetricCycle.basaltBoulders[bIdx]
            val bh = ((biomeSalt xor (bIdx * 19349663 + 0x27D4EB)) and 0x7FFFFFFF)
            var bx = 2.3f + ((bh % 1000) / 1000f) * (extX - 4.6f)
            var bz = 2.3f + (((bh / 1000) % 1000) / 1000f) * (extZ - 4.6f)
            var bTries = 0
            while ((reg.waterDepthAt(bx, bz) > 0.12f ||
                    GroveSanctuaryTrailNetwork.distanceToTrailCenterM(
                        bx, bz, extX, extZ,
                        sim.stoneGroveLibrary.presentInSector, sim.stoneGroveLibrary.centerX, sim.stoneGroveLibrary.centerZ,
                        sim.kyotoTeahouse.presentInSector, sim.kyotoTeahouse.centerX, sim.kyotoTeahouse.centerZ,
                    ) < 1.15f) && bTries < 8
            ) {
                bx = (bx + 4.8f).let { if (it > extX - 2.2f) 2.2f + (it - (extX - 2.2f)) else it }.coerceIn(2.2f, extX - 2.2f)
                bz = (bz + 2.6f).let { if (it > extZ - 2.2f) 2.2f + (it - (extZ - 2.2f)) else it }.coerceIn(2.2f, extZ - 2.2f)
                bTries++
            }
            val rxBase = (0.36f + ((bh % 70) / 100f)).coerceIn(0.28f, 1.45f)
            val rzBase = (0.34f + (((bh / 70) % 70) / 100f)).coerceIn(0.28f, 1.45f)
            val ryNew = (0.28f + (((bh / 490) % 65) / 100f) * boulderHeightMul).coerceIn(0.18f, 1.95f)
            sim.volumetricCycle.basaltBoulders[bIdx] = b0.copy(
                x = bx,
                z = bz,
                radiusX = rxBase,
                radiusY = ryNew,
                radiusZ = rzBase,
            )
        }
        for (bIdx in sim.volumetricCycle.basaltBoulders.indices) {
            val b = sim.volumetricCycle.basaltBoulders[bIdx]
            val rScale = rockOutcropDensity.coerceIn(0.4f, 1.8f)
            sim.volumetricCycle.basaltBoulders[bIdx] = b.copy(
                radiusX = (b.radiusX * 0.7f + 0.28f * rScale).coerceIn(0.25f, 1.45f),
                radiusZ = (b.radiusZ * 0.7f + 0.26f * rScale).coerceIn(0.25f, 1.45f),
            )
        }

        // Biome-distinct Sanctuary Artifacts & Landmarks
        rebuildBiomeSanctuaryArtifacts(sim, activeBiome, biomeSalt, extX, extZ, reg)

        val showLibraryHere = showLibEarly
        sim.stoneGroveLibrary.syncForWorld(reg, sectorHasLibrary = showLibraryHere)
        sim.steward.isSittingForTea = false
        sim.kyotoTeahouse.configureInSector(reg, activeBiome)
        if (sim.kyotoTeahouse.presentInSector) {
            sim.treeEntities.removeAll { te -> sim.kyotoTeahouse.isInsideCourtyard(te.baseX, te.baseZ, 0.85f) }
            for (bIdx in sim.volumetricCycle.basaltBoulders.indices) {
                val b = sim.volumetricCycle.basaltBoulders[bIdx]
                if (sim.kyotoTeahouse.isInsideCourtyard(b.x, b.z, 0.85f)) {
                    sim.volumetricCycle.basaltBoulders[bIdx] = b.copy(x = (b.x + 5.2f).coerceIn(2.2f, extX - 2.2f))
                }
            }
        }
        // Keep enterable biome vernacular / World Heritage courtyard & doorway clear of trees and boulders
        SenviaWorldHeritageAndSiteGrading.gradeAllSanctuaryStructurePadsAndSyncObjects(sim)
        sim.treeEntities.removeAll { te ->
            SenviaEnterableBuildingInteriors.isInsideCourtyard(reg, activeBiome, te.baseX, te.baseZ, 4.50f)
        }
        for (bIdx in sim.volumetricCycle.basaltBoulders.indices) {
            val b = sim.volumetricCycle.basaltBoulders[bIdx]
            if (SenviaEnterableBuildingInteriors.isInsideCourtyard(reg, activeBiome, b.x, b.z, 2.20f)) {
                sim.volumetricCycle.basaltBoulders[bIdx] = b.copy(x = (b.x - 6.5f).coerceIn(2.2f, extX - 2.2f))
            }
        }
        // Subtle organic root-mound rises beneath seeded mature trees
        for (te in sim.treeEntities) {
            if (te.maturityScale < 0.72f) continue
            val moundAmp = (0.06f + 0.05f * (te.maturityScale - 0.72f)).coerceIn(0.06f, 0.11f)
            val gx0 = ((te.baseX - 2.2f) / reg.cellSizeX).toInt().coerceIn(1, reg.sizeX - 2)
            val gx1 = ((te.baseX + 2.2f) / reg.cellSizeX).toInt().coerceIn(1, reg.sizeX - 2)
            val gz0 = ((te.baseZ - 2.2f) / reg.cellSizeZ).toInt().coerceIn(1, reg.sizeZ - 2)
            val gz1 = ((te.baseZ + 2.2f) / reg.cellSizeZ).toInt().coerceIn(1, reg.sizeZ - 2)
            for (gz in gz0..gz1) {
                val wz = (gz + 0.5f) * reg.cellSizeZ
                for (gx in gx0..gx1) {
                    val i2 = reg.idx2D(gx, gz)
                    if (reg.waterDepthM[i2] > 0.01f) continue
                    val wx = (gx + 0.5f) * reg.cellSizeX
                    val r2 = (wx - te.baseX) * (wx - te.baseX) + (wz - te.baseZ) * (wz - te.baseZ)
                    reg.terrainElevationM[i2] += moundAmp * kotlin.math.exp(-r2 / 1.8f)
                }
            }
        }
        sim.pondFishSystem.seedAroundWater(reg)
        MushroomFootfallAndBirdPerchSystem.resetAll()
        sim.microEcology.seedForestFloorEcology(reg, sim.treeEntities)
        sim.floraAndCollisions.seedBushesAndCloverPatches(reg, sim.treeEntities, sim.volumetricCycle.basaltBoulders, sim.sanctuaryArtifacts)
        sim.floraAndCollisions.woodlandBushes.removeAll { b -> sim.sanctuaryArchitecture.isInsideWalkwayOrPlinth(b.x, b.z, marginM = 0.55f) }
        sim.dewAndRainEngine.seedFlowerDewAndTopographicBasins(
            reg = reg,
            cloverPatches = sim.floraAndCollisions.cloverPatches,
            bunchgrasses = sim.microEcology.bunchgrasses,
            woodlandBushes = sim.floraAndCollisions.woodlandBushes,
            boulders = sim.volumetricCycle.basaltBoulders,
            fallenBranches = sim.microEcology.fallenBranches,
        )
        sim.logarithmicFlora.seedLogarithmicFernsAndReeds(reg, sim.sanctuaryArchitecture, sim.treeEntities)
        sim.activeSprites.seedSprites(reg, sim.treeEntities)
        sim.resolutionHierarchy.evaluateWorld(reg, sim.steward, sim.treeEntities, sim.animalGraphs, dt = 0.05f)
        sim.fractalGrowthSolver.step(reg, sim.treeEntities, sim.steward, dt = 0.08f, forceFullRebuild = true, rhpManager = sim.resolutionHierarchy)
        for (ag in sim.animalGraphs) {
            if (ag.species.speciesId.contains("strix_varia") || ag.species.speciesId.contains("tyto_alba")) {
                ag.avianFlightState = AvianFlightActivityState.PERCHED
                ag.avianStateElapsedSec = 0f
                GroveWalkableStairsAndPerchedOwl.snapBirdToRealTreeLimb(ag, reg, sim.treeEntities, preferredNearCenter = true)
            }
        }
        SenviaWorldHeritageAndSiteGrading.gradeAllSanctuaryStructurePadsAndSyncObjects(sim)
        applyAtmosphericStateToSim(sim)
    }

    private fun buildDistinctGenomesForBiome(biome: GroveBiomeEnvironment): Array<TreeSpeciesGenome> = when (biome) {
        GroveBiomeEnvironment.SONORAN_ARID_DESERT -> arrayOf(
            TreeSpeciesGenome(
                "carnegiea_saguaro", "Giant Saguaro Cactus", false,
                0.24f, 3.85f, 0.56f, 0.54f, 0.48f, 0.62f, 0.34f,
                0xFF4D7C4E.toInt(), 0xFF4D7C4E.toInt(),
                TreeArchitectureType.MONOPODIAL_WHORLED, SpeciesLeafMorphology.SPIRAL_SINGLE_NEEDLES,
            ),
            TreeSpeciesGenome(
                "yucca_brevifolia", "Mojave Joshua Tree", false,
                0.22f, 2.95f, 0.68f, 0.60f, 0.52f, 0.68f, 0.72f,
                0xFF6B8E4E.toInt(), 0xFF7C9454.toInt(),
                TreeArchitectureType.UPRIGHT_OVAL_SYMPODIAL, SpeciesLeafMorphology.BUNDLED_NEEDLE_FASCICLES,
            ),
            TreeSpeciesGenome(
                "parkinsonia_florida", "Blue Palo Verde", true,
                0.18f, 2.40f, 0.64f, 0.68f, 0.58f, 0.76f, 0.84f,
                0xFF84A955.toInt(), 0xFFD4B44A.toInt(),
                TreeArchitectureType.MULTI_STEM_ARCHING, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
        )
        GroveBiomeEnvironment.RED_ROCK_CANYON_MESA -> arrayOf(
            TreeSpeciesGenome(
                "juniperus_osteosperma", "Twisted Red-Rock Juniper", false,
                0.29f, 2.65f, 0.68f, 0.64f, 0.66f, 0.84f, 0.78f,
                0xFF3F6E52.toInt(), 0xFF3F6E52.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS,
            ),
            TreeSpeciesGenome(
                "pinus_edulis", "Colorado Pinyon Pine", false,
                0.25f, 3.10f, 0.64f, 0.66f, 0.64f, 0.80f, 0.62f,
                0xFF356848.toInt(), 0xFF356848.toInt(),
                TreeArchitectureType.UPRIGHT_OVAL_SYMPODIAL, SpeciesLeafMorphology.BUNDLED_NEEDLE_FASCICLES,
            ),
        )
        GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID -> arrayOf(
            TreeSpeciesGenome(
                "ceiba_pentandra", "Emergent Jungle Kapok", false,
                0.46f, 5.10f, 0.72f, 0.76f, 0.74f, 0.72f, 0.88f,
                0xFF1E8E48.toInt(), 0xFF289650.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.PALMATE_FIVE_LOBE,
            ),
            TreeSpeciesGenome(
                "roystonea_regia", "Rainforest Crown Palm", false,
                0.22f, 4.75f, 0.58f, 0.62f, 0.54f, 0.66f, 0.96f,
                0xFF2EA856.toInt(), 0xFF2EA856.toInt(),
                TreeArchitectureType.MULTI_STEM_ARCHING, SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS,
            ),
            TreeSpeciesGenome(
                "ficus_aurea", "Banyan Strangler Fig", false,
                0.38f, 3.60f, 0.74f, 0.72f, 0.76f, 0.78f, 0.82f,
                0xFF257D44.toInt(), 0xFF257D44.toInt(),
                TreeArchitectureType.MULTI_STEM_ARCHING, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
        )
        GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU -> arrayOf(
            TreeSpeciesGenome(
                "taxodium_distichum", "Buttressed Bald Cypress", true,
                0.42f, 4.35f, 0.64f, 0.70f, 0.76f, 0.72f, 0.76f,
                0xFF4C8B58.toInt(), 0xFFB86B35.toInt(),
                TreeArchitectureType.FLUTED_CONICAL_SWOOP, SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS,
            ),
            TreeSpeciesGenome(
                "nyssa_aquatica", "Bayou Water Tupelo", true,
                0.34f, 3.55f, 0.68f, 0.70f, 0.72f, 0.70f, 0.72f,
                0xFF558B4A.toInt(), 0xFFC4512D.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
        )
        GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER -> arrayOf(
            TreeSpeciesGenome(
                "larix_lyallii", "Subalpine Golden Larch", true,
                0.24f, 3.70f, 0.56f, 0.62f, 0.68f, 0.82f, 0.48f,
                0xFF4E9A5E.toInt(), 0xFFF5B027.toInt(),
                TreeArchitectureType.CONICAL_EXCURRENT, SpeciesLeafMorphology.BUNDLED_NEEDLE_FASCICLES,
            ),
            TreeSpeciesGenome(
                "abies_lasiocarpa", "Subalpine Spire Fir", false,
                0.26f, 4.20f, 0.52f, 0.58f, 0.66f, 0.80f, 0.42f,
                0xFF1F5C4A.toInt(), 0xFF1F5C4A.toInt(),
                TreeArchitectureType.CONICAL_EXCURRENT, SpeciesLeafMorphology.SPIRAL_SINGLE_NEEDLES,
            ),
        )
        GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW -> arrayOf(
            TreeSpeciesGenome(
                "pinus_contorta", "Windswept Shore Pine", false,
                0.26f, 3.05f, 0.66f, 0.68f, 0.66f, 0.78f, 0.80f,
                0xFF2B6E4E.toInt(), 0xFF2B6E4E.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.BUNDLED_NEEDLE_FASCICLES,
            ),
            TreeSpeciesGenome(
                "quercus_garryana", "Salish Garry Oak", true,
                0.34f, 3.20f, 0.72f, 0.70f, 0.72f, 0.86f, 0.86f,
                0xFF4F8A46.toInt(), 0xFFC98A32.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.PALMATE_FIVE_LOBE,
            ),
        )
        GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE -> arrayOf(
            TreeSpeciesGenome(
                "phyllostachys_edulis", "Arashiyama Moso Bamboo", false,
                0.13f, 5.25f, 0.52f, 0.56f, 0.48f, 0.55f, 0.36f,
                0xFF4ADE80.toInt(), 0xFF4ADE80.toInt(),
                TreeArchitectureType.MONOPODIAL_WHORLED, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
            TreeSpeciesGenome(
                "phyllostachys_edulis", "Tall Jade Bamboo Culm", false,
                0.12f, 5.55f, 0.50f, 0.54f, 0.46f, 0.52f, 0.34f,
                0xFF34D399.toInt(), 0xFF34D399.toInt(),
                TreeArchitectureType.MONOPODIAL_WHORLED, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
            TreeSpeciesGenome(
                "acer_palmatum", "Kyoto Crimson Momiji Maple", true,
                0.21f, 2.75f, 0.66f, 0.70f, 0.60f, 0.72f, 0.78f,
                0xFFDC2626.toInt(), 0xFFEF4444.toInt(),
                TreeArchitectureType.MULTI_STEM_ARCHING, SpeciesLeafMorphology.CIRCULAR_NINE_LOBE,
            ),
        )
        GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD -> arrayOf(
            TreeSpeciesGenome(
                "nothofagus_pumilio", "Patagonian Lenga Beech", true,
                0.28f, 2.90f, 0.66f, 0.64f, 0.70f, 0.82f, 0.84f,
                0xFF3D7A5A.toInt(), 0xFFD9482B.toInt(),
                TreeArchitectureType.MULTI_STEM_ARCHING, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
            TreeSpeciesGenome(
                "pilgerodendron_uviferum", "Fjord Guaitecas Cypress", false,
                0.25f, 3.60f, 0.56f, 0.60f, 0.66f, 0.80f, 0.48f,
                0xFF235A4C.toInt(), 0xFF235A4C.toInt(),
                TreeArchitectureType.CONICAL_EXCURRENT, SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS,
            ),
        )
        GroveBiomeEnvironment.AFRICAN_ACACIA_SAVANNA -> arrayOf(
            TreeSpeciesGenome(
                "vachellia_tortilis", "Umbrella Thorn Acacia", false,
                0.28f, 3.65f, 0.72f, 0.74f, 0.62f, 0.88f, 0.90f,
                0xFF5D7A36.toInt(), 0xFF7B8E38.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS,
            ),
            TreeSpeciesGenome(
                "adansonia_digitata", "African Baobab", true,
                0.76f, 4.45f, 0.62f, 0.66f, 0.78f, 0.86f, 0.84f,
                0xFF4F7A42.toInt(), 0xFF9E9244.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.PALMATE_FIVE_LOBE,
            ),
            TreeSpeciesGenome(
                "vachellia_xanthophloea", "Fever-Tree Acacia", false,
                0.24f, 3.30f, 0.68f, 0.70f, 0.60f, 0.82f, 0.86f,
                0xFF7FA348.toInt(), 0xFF97AE4A.toInt(),
                TreeArchitectureType.MULTI_STEM_ARCHING, SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS,
            ),
        )
        GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST -> arrayOf(
            TreeSpeciesGenome(
                "ficus_elastica", "Indian Rubber Fig", false,
                0.48f, 4.60f, 0.74f, 0.76f, 0.78f, 0.84f, 0.88f,
                0xFF1F6F3D.toInt(), 0xFF287D44.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
            TreeSpeciesGenome(
                "ficus_benghalensis", "Khasi Sacred Banyan", false,
                0.56f, 4.30f, 0.76f, 0.78f, 0.80f, 0.88f, 0.90f,
                0xFF256D41.toInt(), 0xFF2E7D4A.toInt(),
                TreeArchitectureType.MULTI_STEM_ARCHING, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
            TreeSpeciesGenome(
                "areca_catechu", "Khasi Betel Areca Palm", false,
                0.15f, 4.85f, 0.56f, 0.60f, 0.50f, 0.58f, 0.94f,
                0xFF3A9D54.toInt(), 0xFF3A9D54.toInt(),
                TreeArchitectureType.MONOPODIAL_WHORLED, SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS,
            ),
        )
        GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE -> arrayOf(
            TreeSpeciesGenome(
                "ficus_religiosa", "Peepal Bodhi Fig", true,
                0.46f, 4.25f, 0.72f, 0.74f, 0.76f, 0.84f, 0.86f,
                0xFF3B7D44.toInt(), 0xFFD99A3A.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
            TreeSpeciesGenome(
                "ficus_benghalensis", "Temple Banyan", false,
                0.54f, 4.10f, 0.76f, 0.76f, 0.78f, 0.86f, 0.88f,
                0xFF2E7542.toInt(), 0xFF2E7542.toInt(),
                TreeArchitectureType.MULTI_STEM_ARCHING, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
            TreeSpeciesGenome(
                "azadirachta_indica", "Indian Neem", false,
                0.28f, 3.65f, 0.66f, 0.70f, 0.66f, 0.78f, 0.76f,
                0xFF4C8A4E.toInt(), 0xFF4C8A4E.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
        )
        GroveBiomeEnvironment.NILE_GIZA_LIMESTONE_PLATEAU -> arrayOf(
            TreeSpeciesGenome(
                "phoenix_dactylifera", "Nile Date Palm", false,
                0.26f, 4.65f, 0.62f, 0.64f, 0.56f, 0.68f, 0.90f,
                0xFF4E8242.toInt(), 0xFF6B8A3C.toInt(),
                TreeArchitectureType.MONOPODIAL_WHORLED, SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS,
            ),
            TreeSpeciesGenome(
                "cyperus_papyrus", "Nile Papyrus Clump", false,
                0.12f, 2.55f, 0.54f, 0.58f, 0.48f, 0.60f, 0.82f,
                0xFF5D964E.toInt(), 0xFF7CA648.toInt(),
                TreeArchitectureType.MULTI_STEM_ARCHING, SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS,
            ),
        )
        GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE -> arrayOf(
            TreeSpeciesGenome(
                "pistacia_terebinthus", "Anatolian Terebinth", true,
                0.28f, 3.15f, 0.62f, 0.64f, 0.58f, 0.74f, 0.76f,
                0xFF5A7342.toInt(), 0xFF9C7E3B.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
            TreeSpeciesGenome(
                "prunus_amygdalus", "Wild Steppe Almond", true,
                0.22f, 2.85f, 0.60f, 0.62f, 0.56f, 0.70f, 0.72f,
                0xFF6E8852.toInt(), 0xFFD9987A.toInt(),
                TreeArchitectureType.MULTI_STEM_ARCHING, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
        )
        GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND -> arrayOf(
            TreeSpeciesGenome(
                "olea_europaea", "Aegean Silver Olive", false,
                0.38f, 3.25f, 0.68f, 0.70f, 0.64f, 0.80f, 0.82f,
                0xFF6E8366.toInt(), 0xFF81927A.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
            TreeSpeciesGenome(
                "cupressus_sempervirens", "Mediterranean Cypress", false,
                0.24f, 5.10f, 0.58f, 0.62f, 0.68f, 0.84f, 0.44f,
                0xFF284F36.toInt(), 0xFF284F36.toInt(),
                TreeArchitectureType.CONICAL_EXCURRENT, SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS,
            ),
        )
        GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS -> arrayOf(
            TreeSpeciesGenome(
                "quercus_robur", "English Chalk-Down Oak", true,
                0.48f, 4.10f, 0.70f, 0.72f, 0.74f, 0.84f, 0.82f,
                0xFF3E703A.toInt(), 0xFFC28C32.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.PALMATE_FIVE_LOBE,
            ),
            TreeSpeciesGenome(
                "crataegus_monogyna", "Wiltshire Hawthorn", true,
                0.22f, 2.75f, 0.60f, 0.62f, 0.58f, 0.72f, 0.70f,
                0xFF4F7E42.toInt(), 0xFFB85C3A.toInt(),
                TreeArchitectureType.MULTI_STEM_ARCHING, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
        )
        GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY -> arrayOf(
            TreeSpeciesGenome(
                "fagus_sylvatica", "Karst Limestone Beech", true,
                0.44f, 4.45f, 0.68f, 0.70f, 0.72f, 0.82f, 0.74f,
                0xFF3C7A3D.toInt(), 0xFFD1862C.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
            TreeSpeciesGenome(
                "juniperus_communis", "Gorge Cliff Juniper", false,
                0.22f, 3.10f, 0.56f, 0.60f, 0.64f, 0.78f, 0.50f,
                0xFF2E5C45.toInt(), 0xFF2E5C45.toInt(),
                TreeArchitectureType.CONICAL_EXCURRENT, SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS,
            ),
        )
        GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY -> arrayOf(
            TreeSpeciesGenome(
                "morus_alba", "White Paper Mulberry", true,
                0.34f, 3.85f, 0.68f, 0.70f, 0.70f, 0.80f, 0.80f,
                0xFF3F8442.toInt(), 0xFFD9B23B.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
            TreeSpeciesGenome(
                "pyrus_calleryana", "Huizhou Carving Pearwood", true,
                0.28f, 3.60f, 0.64f, 0.66f, 0.68f, 0.78f, 0.72f,
                0xFF4B8E4E.toInt(), 0xFFD16A36.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
            TreeSpeciesGenome(
                "phyllostachys_edulis", "Jiangnan Moso Bamboo", false,
                0.14f, 4.95f, 0.56f, 0.60f, 0.52f, 0.64f, 0.90f,
                0xFF3D914E.toInt(), 0xFF3D914E.toInt(),
                TreeArchitectureType.MONOPODIAL_WHORLED, SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS,
            ),
        )
        GroveBiomeEnvironment.PNW_SANCTUARY_FOREST -> arrayOf(
            TreeSpeciesGenome(
                "pseudotsuga_menziesii", "Douglas-Fir", false,
                0.38f, 4.85f, 0.60f, 0.66f, 0.70f, 0.84f, 0.50f,
                0xFF256D4B.toInt(), 0xFF256D4B.toInt(),
                TreeArchitectureType.CONICAL_EXCURRENT, SpeciesLeafMorphology.SPIRAL_SINGLE_NEEDLES,
            ),
            TreeSpeciesGenome(
                "thuja_plicata", "Western Redcedar", false,
                0.36f, 4.55f, 0.62f, 0.68f, 0.68f, 0.82f, 0.54f,
                0xFF2E7D5B.toInt(), 0xFF2E7D5B.toInt(),
                TreeArchitectureType.FLUTED_CONICAL_SWOOP, SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS,
            ),
            TreeSpeciesGenome(
                "acer_macrophyllum", "Bigleaf Maple", true,
                0.28f, 3.65f, 0.66f, 0.72f, 0.64f, 0.78f, 0.64f,
                0xFF66BB6A.toInt(), 0xFFE59838.toInt(),
                TreeArchitectureType.DECURRENT_SYMPODIAL, SpeciesLeafMorphology.PALMATE_FIVE_LOBE,
            ),
            TreeSpeciesGenome(
                "acer_circinatum", "Vine Maple", true,
                0.19f, 2.65f, 0.68f, 0.74f, 0.58f, 0.72f, 0.74f,
                0xFF7CB342.toInt(), 0xFFD84315.toInt(),
                TreeArchitectureType.MULTI_STEM_ARCHING, SpeciesLeafMorphology.CIRCULAR_NINE_LOBE,
            ),
        )
    }

    private fun rebuildBiomeSanctuaryArtifacts(
        sim: SanctuaryGroveSimulation,
        biome: GroveBiomeEnvironment,
        biomeSalt: Int,
        extX: Float,
        extZ: Float,
        reg: GroveFieldRegistry,
    ) {
        val h1 = (biomeSalt and 0x7FFFFFFF)
        val h2 = ((biomeSalt xor 0x3C6EF35F) and 0x7FFFFFFF)
        var ax1 = (extX * (0.20f + 0.14f * ((h1 % 100) / 100f))).coerceIn(3f, extX - 3f)
        var az1 = (extZ * (0.68f + 0.14f * (((h1 / 100) % 100) / 100f))).coerceIn(3f, extZ - 3f)
        // Spiral-relocate biome candle/brazier lanterns onto dry bank ground outside water basins!
        if (reg.waterDepthAt(ax1, az1) > 0.002f) {
            for (step in 1..28) {
                val r = 0.65f * step
                val ang = step * 1.15f
                val cx = (ax1 + cos(ang) * r).coerceIn(2.6f, extX - 2.6f)
                val cz = (az1 + sin(ang) * r).coerceIn(2.6f, extZ - 2.6f)
                if (reg.waterDepthAt(cx, cz) <= 0.002f) {
                    ax1 = cx; az1 = cz
                    break
                }
            }
        }
        val lanternDry = reg.waterDepthAt(ax1, az1) <= 0.008f
        val ax2 = (extX * (0.64f + 0.18f * ((h2 % 100) / 100f))).coerceIn(3f, extX - 3f)
        val az2 = (extZ * (0.24f + 0.18f * (((h2 / 100) % 100) / 100f))).coerceIn(3f, extZ - 3f)

        val (lanternTitle, lanternCol, landmarkTitle, landmarkCat, landmarkCol) = when (biome) {
            GroveBiomeEnvironment.SONORAN_ARID_DESERT ->
                listOf("Oasis Travertine Fire-Bowl", 0xFFFF9800.toInt(), "Sun-Carved Sandstone Hoodoo", "desert_monolith", 0xFFD97706.toInt())
            GroveBiomeEnvironment.RED_ROCK_CANYON_MESA ->
                listOf("Sedona Red-Rock Brazier", 0xFFF97316.toInt(), "Oak Creek Sandstone Cairn", "mesa_cairn", 0xFFC2410C.toInt())
            GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID ->
                listOf("Mayan Jade Temple Torch", 0xFF34D399.toInt(), "Carved Obsidian Sun-Stela", "jungle_stela", 0xFF10B981.toInt())
            GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU ->
                listOf("Bayou Cypress Moon-Lantern", 0xFFFDE047.toInt(), "Mossy Driftwood Bog Shrine", "bayou_shrine", 0xFF84CC16.toInt())
            GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER ->
                listOf("Alpine Pass Beacon Hearth", 0xFF38BDF8.toInt(), "Glacial Granite Summit Cairn", "alpine_cairn", 0xFF94A3B8.toInt())
            GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW ->
                listOf("Salish Driftwood Tide-Lamp", 0xFF67E8F9.toInt(), "Barnacle Sea-Stack Marker", "coastal_marker", 0xFFCBD5E1.toInt())
            GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE ->
                listOf("Arashiyama Toro Stone Lantern", 0xFFFBBF24.toInt(), "Vermilion Torii Stream Pillar", "kyoto_torii", 0xFFEF4444.toInt())
            GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD ->
                listOf("Torres Fjord Wind-Brazier", 0xFF7DD3FC.toInt(), "Blue-Ice Moraine Monolith", "fjord_moraine", 0xFFBAE6FD.toInt())
            GroveBiomeEnvironment.AFRICAN_ACACIA_SAVANNA ->
                listOf("Serengeti Kraal Hearth", 0xFFF59E0B.toInt(), "Granite Kopje Cairn", "savanna_kopje", 0xFFD97706.toInt())
            GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST ->
                listOf("Khasi Bamboo Oil-Lamp", 0xFF34D399.toInt(), "Khasi Megalith Trail Stone", "khasi_monolith", 0xFF6EE7B7.toInt())
            GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE ->
                listOf("Garbhagriha Brass Diya", 0xFFFACC15.toInt(), "Carved Basalt Nandi Stele", "deccan_stele", 0xFFA8A29E.toInt())
            GroveBiomeEnvironment.NILE_GIZA_LIMESTONE_PLATEAU ->
                listOf("Giza Limestone Lamp", 0xFFFDE047.toInt(), "Carved Limestone Benben Marker", "nile_marker", 0xFFE2C38B.toInt())
            GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE ->
                listOf("Anatolian Stone Hearth", 0xFFF59E0B.toInt(), "Carved T-Pillar Fox Stele", "gobekli_stele", 0xFFD4B990.toInt())
            GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND ->
                listOf("Doric Bronze Tripod", 0xFFFBBF24.toInt(), "Pentelic Marble Horos Stone", "aegean_stele", 0xFFD6DAE0.toInt())
            GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS ->
                listOf("Solstice Chalk Brazier", 0xFF7DD3FC.toInt(), "Weathered Sarsen Waystone", "sarsen_marker", 0xFF94A3B8.toInt())
            GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY ->
                listOf("Karst Tallow Lamp", 0xFFFB923C.toInt(), "Ochre Handprint Limestone Cairn", "karst_cairn", 0xFFC2410C.toInt())
            GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY ->
                listOf("Scriptorium Ink Lantern", 0xFFFDE68A.toInt(), "Carved Pearwood Colophon Stele", "jiangnan_stele", 0xFFB47B46.toInt())
            GroveBiomeEnvironment.PNW_SANCTUARY_FOREST ->
                listOf("Sanctuary Cedar Candle Lantern", 0xFFFFB74D.toInt(), "Moss-Grown Basalt Stele", "forest_stele", 0xFF6EE7B7.toInt())
        }

        sim.sanctuaryArtifacts.clear()
        // Outdoor scattered lamps removed across biomes — preserve natural stone/biome landmarks only!
        sim.sanctuaryArtifacts.add(
            SanctuaryArtifactObject(
                id = "biome_landmark_${biome.id.lowercase(Locale.US)}",
                title = landmarkTitle as String,
                category = landmarkCat as String,
                x = ax2,
                y = reg.terrainHeightAt(ax2, az2),
                z = az2,
                collisionRadiusM = 0.62f,
                isLit = false,
                thermalPowerWatts = 0f,
                nutrientEnrichmentRate = 0.04f,
                primaryArgb = landmarkCol as Int,
            )
        )
    }

    fun saveCurrentSectorEntity(context: Context, sim: SanctuaryGroveSimulation): File {
        val out = sectorEntityFile(context, sectorX, sectorZ)
        val obj = JSONObject().apply {
            this.put("sectorSchemaVersion", 184)
            this.put("worldId", activeWorldId)
            this.put("sectorX", sectorX)
            this.put("sectorZ", sectorZ)
            this.put("entityUid", "${activeWorldId}_sec_${sectorX}_${sectorZ}")
            this.put("biomeId", activeBiome.id)
            this.put("biomeTitle", activeBiome.title)
            this.put("sectorSeed", sectorSeed)
            this.put("reliefAmplitudeScale", reliefAmplitudeScale.toDouble())
            this.put("riverDischargeM3ps", riverDischargeM3ps.toDouble())
            this.put("rockOutcropDensity", rockOutcropDensity.toDouble())
            this.put("floraCompositionScale", floraCompositionScale.toDouble())
            this.put("hasStoneLibrary", sim.stoneGroveLibrary.presentInSector)
            this.put("noaaStationCode", noaaStationCode)
            this.put("noaaTempC", noaaTempC.toDouble())
            this.put("noaaHumidity01", noaaHumidity01.toDouble())
            this.put("noaaWindSpeedMps", noaaWindSpeedMps.toDouble())
            this.put("savedTimestampIso", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(Date()))
            val treesArr = JSONArray()
            for (te in sim.treeEntities) {
                treesArr.put(
                    JSONObject().apply {
                        this.put("speciesId", te.genome.speciesId)
                        this.put("x", te.baseX.toDouble())
                        this.put("z", te.baseZ.toDouble())
                        this.put("maturity", te.maturityScale.toDouble())
                    }
                )
            }
            this.put("trees", treesArr)
            this.put("customObjProps", com.senvia.workspace.cad.SenviaGroveObjStudioBridge.serializePropsToJson())
        }
        runCatching {
            val bytes = obj.toString(2).toByteArray(Charsets.UTF_8)
            com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.mountPack(
                com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.ModularSfsPackId.SANCTUARY_SECTOR_SIM,
                com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.persistDir(context),
            ).putEntry("sec_${activeWorldId}_${sectorX}_${sectorZ}", bytes, 0x03)
            out.writeBytes(bytes)
        }
        return out
    }

    fun canonicalSectorCoordsForBiome(target: GroveBiomeEnvironment): Pair<Int, Int> {
        for (rz in -1..1) {
            for (rx in -1..4) {
                if (deterministicSectorBiome(rx, rz) == target) return rx to rz
            }
        }
        return 0 to 0
    }

    internal fun loadOrGenerateSectorEntity(context: Context?, sim: SanctuaryGroveSimulation, targetSx: Int, targetSz: Int) {
        sectorX = targetSx
        sectorZ = targetSz
        val ramKey = "sec_${activeWorldId}_${targetSx}_${targetSz}"
        val ramBytes = if (context != null) {
            runCatching {
                com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.mountPack(
                    com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.ModularSfsPackId.SANCTUARY_SECTOR_SIM,
                    com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.persistDir(context),
                ).getEntry(ramKey)
            }.getOrNull()
        } else null
        val fromRamSfs = (ramBytes != null)
        val existing = if (context != null) sectorEntityFile(context, targetSx, targetSz) else null
        val rawSectorText = if (ramBytes != null) {
            String(ramBytes, Charsets.UTF_8)
        } else if (existing != null && existing.isFile) {
            runCatching { existing.readText(Charsets.UTF_8) }.getOrNull()
        } else null
        if (rawSectorText != null) {
            var migrated = false
            runCatching {
                val o = JSONObject(rawSectorText)
                val schemaVer = o.optInt("sectorSchemaVersion", 0)
                if (schemaVer < 184) {
                    migrated = true
                    val hash = ((targetSx * 73856093) xor (targetSz * 19349663) xor 0x5E17A0) and 0x7FFFFFFF
                    activeBiome = deterministicSectorBiome(targetSx, targetSz)
                    sectorSeed = hash
                    reliefAmplitudeScale = 0.80f + ((hash % 65) / 100f)
                    riverDischargeM3ps = 3.2f + (((hash ushr 6) % 50) / 10f)
                    rockOutcropDensity = if (activeBiome.isAridDesert || activeBiome.hasActiveRiverChannel) 1.32f else 0.95f
                    floraCompositionScale = if (activeBiome.isAridDesert) 0.74f else 1.08f
                    noaaStationCode = activeBiome.noaaStationId
                    noaaTempC = activeBiome.defaultTempC
                    noaaHumidity01 = activeBiome.defaultHumidity01
                    noaaWindSpeedMps = activeBiome.defaultWindMps
                } else {
                    activeBiome = GroveBiomeEnvironment.fromId(o.optString("biomeId", activeBiome.id))
                    sectorSeed = o.optInt("sectorSeed", (targetSx * 73856093) xor (targetSz * 19349663) xor 0x5E17A0)
                    reliefAmplitudeScale = o.optDouble("reliefAmplitudeScale", 1.0).toFloat()
                    riverDischargeM3ps = o.optDouble("riverDischargeM3ps", 4.8).toFloat()
                    rockOutcropDensity = o.optDouble("rockOutcropDensity", 1.0).toFloat()
                    floraCompositionScale = o.optDouble("floraCompositionScale", 1.0).toFloat()
                    noaaTempC = o.optDouble("noaaTempC", activeBiome.defaultTempC.toDouble()).toFloat()
                    noaaHumidity01 = o.optDouble("noaaHumidity01", activeBiome.defaultHumidity01.toDouble()).toFloat()
                    noaaWindSpeedMps = o.optDouble("noaaWindSpeedMps", activeBiome.defaultWindMps.toDouble()).toFloat()
                }
                com.senvia.workspace.cad.SenviaGroveObjStudioBridge.restorePropsFromJson(context, o.optJSONArray("customObjProps"))
            }
            val autoHeritage = SenviaWorldHeritageAndSiteGrading.defaultHeritageLocaleForBiome(activeBiome)
            SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId = autoHeritage
            val hSpec = SenviaBiomeStructuresAndWorldHeritage.findHeritageLocale(autoHeritage)
            sim.solarTracker.chronometer.latitudeDeg = hSpec?.latDeg ?: activeBiome.latitudeDeg
            sim.solarTracker.chronometer.longitudeDeg = hSpec?.lonDeg ?: activeBiome.longitudeDeg
            applyProceduralSectorToSimulation(sim, targetSx, targetSz)
            if (migrated && context != null) {
                saveCurrentSectorEntity(context, sim)
            }
            lastTransitionBanner = if (migrated) {
                "Migrated Sector ($targetSx, $targetSz) → v1.8.5 (6×3) • ${activeBiome.title}"
            } else {
                "Loaded Saved Sector ($targetSx, $targetSz)${if (fromRamSfs) " [RAM-SFS]" else ""} • ${activeBiome.title}"
            }
            if (!fromRamSfs && context != null) {
                runCatching {
                    com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.mountPack(
                        com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.ModularSfsPackId.SANCTUARY_SECTOR_SIM,
                        com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.persistDir(context),
                    ).putEntry(ramKey, rawSectorText.toByteArray(Charsets.UTF_8), 0x03, markDirty = false)
                }
            }
        } else {
            // Automatic Procedural Generation Script for newly discovered out-of-bounds sector!
            val hash = ((targetSx * 73856093) xor (targetSz * 19349663) xor 0x5E17A0) and 0x7FFFFFFF
            sectorSeed = hash
            activeBiome = deterministicSectorBiome(targetSx, targetSz)
            reliefAmplitudeScale = 0.80f + ((hash % 65) / 100f)
            riverDischargeM3ps = 3.2f + (((hash ushr 6) % 50) / 10f)
            rockOutcropDensity = if (activeBiome.isAridDesert || activeBiome.hasActiveRiverChannel) 1.32f else 0.95f
            floraCompositionScale = if (activeBiome.isAridDesert) 0.74f else 1.08f
            noaaStationCode = activeBiome.noaaStationId
            noaaTempC = activeBiome.defaultTempC
            noaaHumidity01 = activeBiome.defaultHumidity01
            noaaWindSpeedMps = activeBiome.defaultWindMps
            val autoHeritage = SenviaWorldHeritageAndSiteGrading.defaultHeritageLocaleForBiome(activeBiome)
            SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId = autoHeritage
            val hSpec = SenviaBiomeStructuresAndWorldHeritage.findHeritageLocale(autoHeritage)
            sim.solarTracker.chronometer.latitudeDeg = hSpec?.latDeg ?: activeBiome.latitudeDeg
            sim.solarTracker.chronometer.longitudeDeg = hSpec?.lonDeg ?: activeBiome.longitudeDeg
            com.senvia.workspace.cad.SenviaGroveObjStudioBridge.interactiveProps.clear()
            applyProceduralSectorToSimulation(sim, targetSx, targetSz)
            if (context != null) {
                saveCurrentSectorEntity(context, sim)
                syncLiveNoaaWeatherAsync(context, sim, activeBiome, null)
            }
            lastTransitionBanner = "Generated New Sector ($targetSx, $targetSz) • ${activeBiome.title}"
        }
        lastTransitionBannerAgeSec = 0f
    }

    /**
     * Steps active river-channel hydrodynamic current push on wading Steward & checks out-of-bounds
     * sector transitions! When the Steward crosses a sector edge, saves the established sector entity
     * and initializes the new neighboring area automatically!
     */
    fun stepRiverDynamicsAndSectorBounds(context: Context?, sim: SanctuaryGroveSimulation, dt: Float) {
        if (lastTransitionBannerAgeSec < 12f) {
            lastTransitionBannerAgeSec += dt
        }
        if (sectorTransitionFade01 > 0f) {
            sectorTransitionFade01 = (sectorTransitionFade01 - dt * 0.62f).coerceAtLeast(0f)
        }
        val reg = sim.fieldRegistry
        val st = sim.steward
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()

        // 1) Active River Channel Hydrodynamic Downstream Flow Force
        if (activeBiome.hasActiveRiverChannel) {
            val hw = reg.waterDepthAt(st.x, st.z)
            if (hw > 0.05f) {
                val zAhead = (st.z + 1.0f).coerceAtMost(extZ - 0.5f)
                val dxChannel = riverCenterXAtZ(reg, zAhead) - riverCenterXAtZ(reg, st.z)
                val len = hypot(dxChannel, 1.0f).coerceAtLeast(0.1f)
                val flowSpeed = (0.38f + 0.08f * riverDischargeM3ps) * (hw / 0.45f).coerceIn(0.25f, 1.35f)
                st.x = (st.x + (dxChannel / len) * flowSpeed * dt * 0.45f).coerceIn(0.2f, extX - 0.2f)
                st.z = (st.z + (1.0f / len) * flowSpeed * dt * 0.45f).coerceIn(0.2f, extZ - 0.2f)
                st.y = reg.terrainHeightAt(st.x, st.z)
            }
        }

        // 1B) Feed nearest active gateway neighbor coords into the S^3 glome sky dome for smooth approach gliding
        run {
            val (edgeBlend, nbrBiome) = ecotoneEdgeBlendFactor(st.x, st.z, extX, extZ)
            val chrono = sim.solarTracker.chronometer
            if (edgeBlend > 0.01f && nbrBiome != activeBiome) {
                chrono.gatewayNeighborLatDeg = nbrBiome.latitudeDeg.toDouble()
                chrono.gatewayNeighborLonDeg = nbrBiome.longitudeDeg.toDouble()
                chrono.gatewayBlend01 = (edgeBlend * 0.38).coerceIn(0.0, 0.30)
            } else {
                chrono.gatewayBlend01 = 0.0
            }
        }

        // 2) Out-of-Bounds Procedural Sector Transition (works seamlessly for BOTH thumbstick AND tap-to-walk on N/S/E/W borders)!
        if (sectorTransitionCooldownSec > 0f) {
            sectorTransitionCooldownSec = (sectorTransitionCooldownSec - dt).coerceAtLeast(0f)
            return
        }
        val edgeMargin = 1.05f
        val fwdX = kotlin.math.cos(st.headingRad)
        val fwdZ = kotlin.math.sin(st.headingRad)
        val stickPushX = fwdX * sim.stickForwardInput - fwdZ * sim.stickStrafeInput
        val stickPushZ = fwdZ * sim.stickForwardInput + fwdX * sim.stickStrafeInput

        var dSx = 0
        var dSz = 0
        if (st.x <= edgeMargin && (st.vx < -0.01f || stickPushX < -0.05f || (st.hasTapTarget && st.targetX <= 1.15f))) {
            dSx = -1
        } else if (st.x >= extX - edgeMargin && (st.vx > 0.01f || stickPushX > 0.05f || (st.hasTapTarget && st.targetX >= extX - 1.15f))) {
            dSx = 1
        } else if (st.z <= edgeMargin && (st.vz < -0.01f || stickPushZ < -0.05f || (st.hasTapTarget && st.targetZ <= 1.15f))) {
            dSz = -1
        } else if (st.z >= extZ - edgeMargin && (st.vz > 0.01f || stickPushZ > 0.05f || (st.hasTapTarget && st.targetZ >= extZ - 1.15f))) {
            val onSalishDock = activeBiome == GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW && abs(st.x - extX * 0.50f) <= 2.20f
            if (onSalishDock) {
                sim.requestBoardSalishBoatFromDock()
                st.z = (extZ - 1.10f).coerceAtLeast(0.5f)
                return
            }
            dSz = 1
        }

        if (dSx != 0 || dSz != 0) {
            previousTransitionBiome = activeBiome
            sectorTransitionFade01 = 0.85f
            if (context != null) {
                saveCurrentSectorEntity(context, sim)
            }
            val nextSx = sectorX + dSx
            val nextSz = sectorZ + dSz
            // Seamless open-world traversal: preserve lateral alignment and walking momentum smoothly across the ecotone!
            if (dSx == -1) { st.x = extX - 2.15f; st.z = st.z.coerceIn(4.5f, extZ - 4.5f) }
            if (dSx == 1) { st.x = 2.15f; st.z = st.z.coerceIn(4.5f, extZ - 4.5f) }
            if (dSz == -1) { st.z = extZ - 2.15f; st.x = st.x.coerceIn(4.5f, extX - 4.5f) }
            if (dSz == 1) { st.z = 2.15f; st.x = st.x.coerceIn(4.5f, extX - 4.5f) }
            st.vx *= 0.82f
            st.vz *= 0.82f
            st.hasTapTarget = false
            sectorTransitionCooldownSec = 1.15f
            loadOrGenerateSectorEntity(context, sim, nextSx, nextSz)
            st.y = reg.terrainHeightAt(st.x, st.z)
            sim.thirdPersonRig.snapBehindSteward(st, reg, sim.volumetricCycle, sim.resolutionHierarchy.activeCameraZoom)
            GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.45f)
        }
    }

    /**
     * Frames the outer corners of each Open-World region with natural timber stands while keeping
     * wide open N/S/E/W landscape passes (`±11.5 m`) seamlessly clear for continuous open-world exploration!
     */
    fun perimeterTreeWorldCoords(idx: Int, extX: Float, extZ: Float, outXZ: FloatArray): Boolean {
        val edgeSide = idx and 3
        val ringIdx = (idx / 4) and 1
        val alongSlot = idx / 8
        val along = (alongSlot + (if (ringIdx == 1) 0.5f else 0.0f)) / 14.5f
        val jitter = ((idx * 37 + sectorSeed) % 100) / 100f
        val depthM = if (ringIdx == 0) (0.20f + jitter * 1.15f) else (1.35f + jitter * 2.05f)
        val wx = when (edgeSide) {
            0, 1 -> (0.35f + along * (extX - 0.70f)).coerceIn(0.25f, extX - 0.25f)
            2 -> depthM
            else -> extX - depthM
        }
        val wz = when (edgeSide) {
            0 -> depthM
            1 -> extZ - depthM
            else -> (0.35f + along * (extZ - 0.70f)).coerceIn(0.25f, extZ - 0.25f)
        }
        val midZ = extZ * 0.5f
        val midX = extX * 0.5f
        val passHalfW = (min(extX, extZ) * 0.22f).coerceIn(4.5f, 12.5f)
        val inNorthSouthTrail = abs(wx - midX) < passHalfW && (wz < 4.5f || wz > extZ - 4.5f)
        val inEastWestTrail = abs(wz - midZ) < passHalfW && (wx < 4.5f || wx > extX - 4.5f)
        if (inNorthSouthTrail || inEastWestTrail) {
            return false
        }
        outXZ[0] = wx
        outXZ[1] = wz
        return true
    }

    private val perimCoordScratch = FloatArray(2)

    fun drawSinglePerimeterTreeSw(
        idx: Int,
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        cameraMode: GroveCameraMode,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val reg = sim.fieldRegistry
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        if (!perimeterTreeWorldCoords(idx, extX, extZ, perimCoordScratch)) return
        val wx = perimCoordScratch[0]
        val wz = perimCoordScratch[1]
        val wd = reg.waterDepthAt(wx, wz)
        if (wd > 0.35f) return

        val ringIdx = (idx / 4) and 1
        val jitter = ((idx * 37 + sectorSeed) % 100) / 100f
        val tSec = sim.solver.simTimeSec
        val isDay = sim.solarTracker.sunAboveHorizon
        val snowFrac = if (canExperienceWinterSnow()) dynamicSnowAccumulation01 else 0f
        val gy = reg.terrainHeightAt(wx, wz)
        val isTallPerimeterTree = (ringIdx == 0 || (idx % 3 != 0))
        val treeH = if (isTallPerimeterTree) {
            if (activeBiome.isAridDesert) (1.1f + 1.7f * jitter) else (1.1f + 2.8f * jitter)
        } else {
            0.85f + 0.95f * jitter
        }

        projector(wx, gy, wz, pRiv0)
        if (pRiv0[3] <= 0.20f || pRiv0[0] < -160f * d || pRiv0[0] > canvas.width + 160f * d) return
        projector(wx, gy + treeH, wz, pRiv1)
        if (pRiv1[3] <= 0.20f) return

        // Strictly metric sizing so objects never rescale artificially during traversal!
        val sc = pRiv0[2].coerceIn(0.03f, 18.0f)
        val distLod = GroveObjectProcessPipeline.classifyDistanceLod(pRiv0[3], 1.0f)
        val rawCanopyCol = when {
            activeBiome.isAridDesert -> 0xEE5E7B48.toInt()
            activeBiome == GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE -> 0xEE3B7D34.toInt()
            activeBiome == GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID -> 0xEE1D5D2A.toInt()
            activeBiome == GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD -> 0xEE3C5D54.toInt()
            else -> if ((idx and 1) == 0) 0xEE1D4D28.toInt() else 0xEE285F31.toInt()
        }
        val blendedCol = StewardLanternLighting.illuminateArgb(
            ecotoneBlendColorArgb(rawCanopyCol, wx, wz, extX, extZ),
            wx, gy + treeH * 0.55f, wz, isDay,
        )
        fillPaint.shader = null
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND

        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
            fillPaint.color = (blendedCol and 0x00FFFFFF) or (198 shl 24)
            canvas.drawCircle(pRiv0[0], pRiv0[1], max(3.5f * d, 1.45f * 32f * d * sc), fillPaint)
            return
        }

        val sway = sin(tSec * 1.15f + idx * 0.7f) * (0.08f + 0.14f * GroveStormWindAndRainEngine.stormIntensity01) * 32f * d * sc
        if (isTallPerimeterTree) {
            when {
                activeBiome == GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE -> {
                    // Cluster of 2-3 gently curving segmented jade Moso bamboo culms + feathery sprays
                    val culms = if (distLod == GroveDistanceLodTier.NEAR_HERO || distLod == GroveDistanceLodTier.MID_DETAIL) 3 else 2
                    for (c in 0 until culms) {
                        val ox = (c - 1) * 0.28f * 32f * d * sc
                        val leanPx = sin(idx * 1.3f + c * 2.1f) * 0.42f * 32f * d * sc + sway
                        val topX = pRiv1[0] + ox + leanPx
                        val topY = pRiv1[1] + (c % 2) * 0.35f * 32f * d * sc
                        val midX = 0.5f * (pRiv0[0] + ox + topX) + leanPx * 0.18f
                        val midY = 0.5f * (pRiv0[1] + topY)
                        linePaint.color = if (c % 2 == 0) 0xEE5B8C3E.toInt() else 0xEE4A7A32.toInt()
                        linePaint.strokeWidth = max(1.4f, 0.14f * 32f * d * sc)
                        canvas.drawLine(pRiv0[0] + ox, pRiv0[1], midX, midY, linePaint)
                        canvas.drawLine(midX, midY, topX, topY, linePaint)
                        if (distLod == GroveDistanceLodTier.NEAR_HERO) {
                            linePaint.color = 0xAA2F4F1F.toInt()
                            linePaint.strokeWidth = max(1.0f, 1.4f * d)
                            for (n in 1..4) {
                                val nf = n * 0.2f
                                val nx = pRiv0[0] + ox + (topX - (pRiv0[0] + ox)) * nf
                                val ny = pRiv0[1] + (topY - pRiv0[1]) * nf
                                val nw = max(1.5f, 0.11f * 32f * d * sc)
                                canvas.drawLine(nx - nw, ny, nx + nw, ny, linePaint)
                            }
                        }
                        fillPaint.color = blendedCol
                        for (sp in 0..2) {
                            val sf = 0.62f + sp * 0.18f
                            val sx = pRiv0[0] + ox + (topX - (pRiv0[0] + ox)) * sf
                            val sy = pRiv0[1] + (topY - pRiv0[1]) * sf
                            val dir = if (((sp + c) and 1) == 0) 1f else -1f
                            val sprW = max(2.8f, 0.72f * 32f * d * sc)
                            canvas.drawOval(sx + dir * sprW * 0.15f - sprW * 0.6f, sy - sprW * 0.18f, sx + dir * sprW * 0.15f + sprW * 0.6f, sy + sprW * 0.20f, fillPaint)
                        }
                    }
                }
                activeBiome.isAridDesert -> {
                    // Ribbed desert saguaro with curved side arms
                    val trunkCol = 0xEE4D7843.toInt()
                    linePaint.color = StewardLanternLighting.illuminateArgb(trunkCol, wx, gy + treeH * 0.4f, wz, isDay)
                    linePaint.strokeWidth = max(2.2f, 0.46f * 32f * d * sc)
                    canvas.drawLine(pRiv0[0], pRiv0[1], pRiv1[0], pRiv1[1], linePaint)
                    if (distLod != GroveDistanceLodTier.HORIZON_SILHOUETTE) {
                        linePaint.strokeWidth = max(1.6f, 0.28f * 32f * d * sc)
                        val aY = pRiv0[1] + (pRiv1[1] - pRiv0[1]) * 0.48f
                        val armOff = 0.62f * 32f * d * sc
                        canvas.drawLine(pRiv0[0], aY, pRiv0[0] - armOff, aY - armOff * 0.3f, linePaint)
                        canvas.drawLine(pRiv0[0] - armOff, aY - armOff * 0.3f, pRiv0[0] - armOff, aY - armOff * 1.9f, linePaint)
                        canvas.drawLine(pRiv0[0], aY - armOff * 0.35f, pRiv0[0] + armOff, aY - armOff * 0.6f, linePaint)
                        canvas.drawLine(pRiv0[0] + armOff, aY - armOff * 0.6f, pRiv0[0] + armOff, aY - armOff * 2.1f, linePaint)
                    }
                }
                activeBiome == GroveBiomeEnvironment.PNW_SANCTUARY_FOREST ||
                    activeBiome == GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER ||
                    activeBiome == GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD -> {
                    // Irregular conifer: slightly curved flared trunk + pointed apical spire + scalloped asymmetric boughs
                    val leanX = sin(idx * 1.9f) * 0.28f * 32f * d * sc + sway * 0.5f
                    linePaint.color = StewardLanternLighting.illuminateArgb(0xEE422F22.toInt(), wx, gy + treeH * 0.35f, wz, isDay)
                    linePaint.strokeWidth = max(1.8f, 0.36f * 32f * d * sc)
                    canvas.drawLine(pRiv0[0], pRiv0[1], pRiv1[0] + leanX, pRiv1[1], linePaint)
                    val tiers = when (distLod) {
                        GroveDistanceLodTier.NEAR_HERO -> 5
                        GroveDistanceLodTier.MID_DETAIL -> 4
                        GroveDistanceLodTier.FAR_SIMPLIFIED -> 3
                        GroveDistanceLodTier.HORIZON_SILHOUETTE -> 2
                    }
                    val heightSpanPx = abs(pRiv0[1] - pRiv1[1])
                    for (tier in 0 until tiers) {
                        val tf = tier.toFloat() / max(1, tiers - 1).toFloat()
                        val ty = pRiv0[1] - heightSpanPx * (0.24f + tf * 0.68f)
                        val tx = pRiv0[0] + leanX * (0.24f + tf * 0.72f)
                        val bSpanPx = ((2.10f - tf * 1.48f).coerceAtLeast(0.42f)) * 32f * d * sc
                        val asym = 0.84f + 0.32f * sin(idx * 2.7f + tier * 1.9f)
                        val subCount = if (distLod == GroveDistanceLodTier.NEAR_HERO) 3 else 2
                        for (sl in 0 until subCount) {
                            val side = if (sl == 0) -1f else if (sl == 1) 1f else sin(idx + tier.toFloat())
                            val lx = tx + side * bSpanPx * (0.48f * asym)
                            val ly = ty + (0.08f - tf * 0.04f) * bSpanPx
                            val lobeW = bSpanPx * (0.58f - sl * 0.06f)
                            val lobeH = max(2.2f, lobeW * 0.38f)
                            fillPaint.color = blendedCol
                            canvas.drawOval(lx - lobeW, ly - lobeH, lx + lobeW, ly + lobeH, fillPaint)
                            if (snowFrac > 0.14f) {
                                fillPaint.color = Color.argb((snowFrac * 210f).roundToInt().coerceIn(28, 224), 236, 245, 255)
                                canvas.drawOval(lx - lobeW * 0.82f, ly - lobeH * 0.96f, lx + lobeW * 0.82f, ly - lobeH * 0.10f, fillPaint)
                            }
                        }
                    }
                }
                else -> {
                    // Broadleaf / Jungle / Swamp / Meadow: forked trunk + asymmetric dappled cloud-foliage clusters
                    val heightSpanPx = abs(pRiv0[1] - pRiv1[1])
                    val forkY = pRiv0[1] - heightSpanPx * 0.42f
                    val forkX = pRiv0[0] + sin(idx * 1.4f) * 0.18f * 32f * d * sc + sway * 0.25f
                    linePaint.color = StewardLanternLighting.illuminateArgb(0xEE4A3626.toInt(), wx, gy + treeH * 0.35f, wz, isDay)
                    linePaint.strokeWidth = max(2.0f, 0.38f * 32f * d * sc)
                    canvas.drawLine(pRiv0[0], pRiv0[1], forkX, forkY, linePaint)
                    val limbs = if (distLod == GroveDistanceLodTier.NEAR_HERO || distLod == GroveDistanceLodTier.MID_DETAIL) 3 else 2
                    for (lb in 0 until limbs) {
                        val az = idx * 1.7f + lb * 2.094f
                        val lTopX = forkX + cos(az) * 1.25f * 32f * d * sc + sway * 0.7f
                        val lTopY = forkY - heightSpanPx * (0.32f + 0.14f * ((lb + idx) % 2))
                        linePaint.strokeWidth = max(1.2f, 0.18f * 32f * d * sc)
                        canvas.drawLine(forkX, forkY, lTopX, lTopY, linePaint)
                        val rPx = (1.15f + 0.35f * sin(az + idx)) * 32f * d * sc
                        fillPaint.color = blendedCol
                        canvas.drawOval(lTopX - rPx, lTopY - rPx * 0.56f, lTopX + rPx, lTopY + rPx * 0.56f, fillPaint)
                        if (snowFrac > 0.14f) {
                            fillPaint.color = Color.argb((snowFrac * 208f).roundToInt().coerceIn(28, 224), 236, 245, 255)
                            canvas.drawOval(lTopX - rPx * 0.80f, lTopY - rPx * 0.56f, lTopX + rPx * 0.80f, lTopY - rPx * 0.06f, fillPaint)
                        }
                    }
                }
            }
        } else {
            // Natural asymmetric understory fern/shrub thicket
            val shrubPx = (0.78f + 0.42f * jitter) * 32f * d * sc
            linePaint.color = 0xCC4A3728.toInt()
            linePaint.strokeWidth = max(1.0f, 0.06f * 32f * d * sc)
            val canes = if (distLod == GroveDistanceLodTier.NEAR_HERO) 5 else 3
            for (c in 0 until canes) {
                val fan = (c - (canes - 1) * 0.5f)
                val topX = pRiv0[0] + fan * shrubPx * 0.55f + sway * 0.4f
                val topY = pRiv0[1] - shrubPx * (0.76f + 0.24f * (1f - abs(fan) * 0.3f))
                canvas.drawLine(pRiv0[0], pRiv0[1], topX, topY, linePaint)
                fillPaint.color = blendedCol
                val lw = shrubPx * 0.34f
                canvas.drawOval(topX - lw, topY - lw * 0.45f, topX + lw, topY + lw * 0.45f, fillPaint)
            }
        }
    }

    fun drawPerimeterDenseOvergrowthSw(
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        cameraMode: GroveCameraMode,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        for (idx in 0 until 116) {
            drawSinglePerimeterTreeSw(idx, canvas, sim, cameraMode, d, projector, fillPaint, linePaint)
        }
    }

    /**
     * Renders whitewater river riffles & downstream foam streaks when `activeBiome.hasActiveRiverChannel`,
     * or red-rock desert saguaro & wind-blown sand ripples when `activeBiome.isAridDesert`!
     */
    fun drawBiomeRiverAndDesertFeatures(
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        simTimeSec: Float,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val reg = sim.fieldRegistry
        if (activeBiome.hasActiveRiverChannel) {
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeCap = Paint.Cap.ROUND
            val extZ = reg.worldExtentZ()
            for (s in 0 until 26) {
                val zBase = ((s * 1.45f + simTimeSec * (0.85f + riverDischargeM3ps * 0.14f)) % (extZ - 1.2f)) + 0.6f
                val cx = riverCenterXAtZ(reg, zBase) + ((s % 5) - 2) * 0.48f
                val hw = reg.waterDepthAt(cx, zBase)
                if (hw < 0.06f) continue
                val surfY = reg.terrainHeightAt(cx, zBase) + hw + 0.015f
                val zTail = (zBase - 0.75f).coerceAtLeast(0.4f)
                val cxTail = riverCenterXAtZ(reg, zTail) + ((s % 5) - 2) * 0.48f
                projector(cxTail, surfY, zTail, pRiv0)
                projector(cx, surfY, zBase, pRiv1)
                if (pRiv0[3] > 0.25f && pRiv1[3] > 0.25f) {
                    linePaint.color = 0x99E0F7FA.toInt()
                    linePaint.strokeWidth = (1.5f * d * pRiv1[2].coerceIn(0.3f, 2.2f)).coerceIn(0.8f * d, 4.0f * d)
                    canvas.drawLine(pRiv0[0], pRiv0[1], pRiv1[0], pRiv1[1], linePaint)
                }
            }
            linePaint.strokeCap = Paint.Cap.BUTT
        } else if (activeBiome.isAridDesert) {
            // Render Sculpted Columnar Saguaro & Golden Barrel Cacti anchored on desert sandstone benches!
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeCap = Paint.Cap.ROUND
            for (c in 0 until 12) {
                val h = (sectorSeed xor (c * 0x45D9F3B)) and 0x7FFFFFFF
                val cx = 2.5f + ((h % 1000) / 1000f) * (reg.worldExtentX() - 5.0f)
                val cz = 2.5f + (((h / 1000) % 1000) / 1000f) * (reg.worldExtentZ() - 5.0f)
                val cy = reg.terrainHeightAt(cx, cz)
                val tall = 1.65f + (c % 4) * 0.45f
                projector(cx, cy, cz, pRiv0)
                projector(cx, cy + tall, cz, pRiv1)
                if (pRiv0[3] > 0.3f && pRiv1[3] > 0.3f) {
                    val sc = pRiv0[2].coerceIn(0.15f, 6.0f)
                    val ribW = (0.16f * 32f * d * sc).coerceIn(2.0f * d, 14f * d)
                    val saguaroCol = StewardLanternLighting.illuminateArgb(0xFF3D7A47.toInt(), cx, cy + 0.8f, cz, sim.solarTracker.sunAboveHorizon)
                    linePaint.color = saguaroCol
                    linePaint.strokeWidth = ribW
                    canvas.drawLine(pRiv0[0], pRiv0[1], pRiv1[0], pRiv1[1], linePaint)
                    // Twin classic upturned Saguaro arms
                    val armY = pRiv0[1] + (pRiv1[1] - pRiv0[1]) * 0.52f
                    val armSpan = ribW * 2.1f
                    linePaint.strokeWidth = ribW * 0.72f
                    canvas.drawLine(pRiv0[0], armY, pRiv0[0] - armSpan, armY - ribW * 0.4f, linePaint)
                    canvas.drawLine(pRiv0[0] - armSpan, armY - ribW * 0.4f, pRiv0[0] - armSpan, armY - ribW * 2.4f, linePaint)
                    canvas.drawLine(pRiv0[0], armY + ribW * 0.5f, pRiv0[0] + armSpan, armY, linePaint)
                    canvas.drawLine(pRiv0[0] + armSpan, armY, pRiv0[0] + armSpan, armY - ribW * 1.9f, linePaint)
                    GroveSceneDepthBuffer.writeSolidCapsule(pRiv0[0], pRiv0[1], pRiv1[0], pRiv1[1], ribW * 0.55f, pRiv0[3])
                }
            }
            linePaint.strokeCap = Paint.Cap.BUTT
        }
    }

    /**
     * Exports all established/saved world sectors into BOTH a multi-sector World Archive JSON AND
     * a 3D Wavefront `.obj` topographic mesh in `Senvia/Grove/Worlds/`!
     */
    fun exportSavedWorldBundle(context: Context, sim: SanctuaryGroveSimulation): Pair<File, File> {
        saveCurrentSectorEntity(context, sim)
        val dir = worldsBaseDir(context)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val jsonOut = File(dir, "world_${activeWorldId}_$stamp.json")
        val objOut = File(dir, "world_${activeWorldId}_sector_${sectorX}_${sectorZ}_$stamp.obj")

        val sectorsArr = JSONArray()
        for (sf in listSavedSectorEntities(context)) {
            runCatching { sectorsArr.put(JSONObject(sf.readText(Charsets.UTF_8))) }
        }
        val bundle = JSONObject().apply {
            this.put("worldId", activeWorldId)
            this.put("exportedAt", stamp)
            this.put("activeSectorX", sectorX)
            this.put("activeSectorZ", sectorZ)
            this.put("sectorCount", sectorsArr.length())
            this.put("sectors", sectorsArr)
        }
        jsonOut.writeText(bundle.toString(2), Charsets.UTF_8)

        // Also export active sector rounded terrain + Grove Library stone plinth as a standard Wavefront .obj!
        val reg = sim.fieldRegistry
        val sb = StringBuilder(16384)
        sb.appendLine("# SenviaOS Sanctuary World Export — $activeWorldId Sector ($sectorX, $sectorZ) [${activeBiome.id}]")
        for (z in 0 until reg.sizeZ) {
            val wz = (z + 0.5f) * reg.cellSizeZ
            for (x in 0 until reg.sizeX) {
                val wx = (x + 0.5f) * reg.cellSizeX
                val wy = reg.terrainHeightAt(wx, wz)
                sb.appendLine(String.format(Locale.US, "v %.4f %.4f %.4f", wx, wy, wz))
            }
        }
        val stride = reg.sizeX
        for (z in 0 until reg.sizeZ - 1) {
            for (x in 0 until reg.sizeX - 1) {
                val i00 = z * stride + x + 1
                val i10 = i00 + 1
                val i01 = (z + 1) * stride + x + 1
                val i11 = i01 + 1
                sb.appendLine("f $i00 $i01 $i11")
                sb.appendLine("f $i00 $i11 $i10")
            }
        }
        objOut.writeText(sb.toString(), Charsets.UTF_8)
        return jsonOut to objOut
    }

    fun showWorldAndBiomeEditorDialog(activity: Activity, sim: SanctuaryGroveSimulation, onUpdated: () -> Unit) {
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val sv = ScrollView(activity)
        val col = LinearLayout(activity).apply {
            this.orientation = LinearLayout.VERTICAL
            val p = (14 * d).roundToInt()
            this.setPadding(p, p, p, p)
            this.setBackgroundColor(0xFF06151B.toInt())
        }

        val infoTv = TextView(activity).apply {
            this.typeface = tf
            this.textSize = 11f
            this.setTextColor(SenviaUiChrome.ACCENT_GOLD)
            this.text = "Sector ($sectorX, $sectorZ) • ${activeBiome.title}\n" +
                "NOAA [$noaaStationCode]: ${"%.1f".format(Locale.US, noaaTempC)}°C • RH ${(noaaHumidity01 * 100f).roundToInt()}% • Wind ${"%.1f".format(Locale.US, noaaWindSpeedMps)} m/s\n" +
                "Saved World Entities: ${listSavedSectorEntities(activity).size} sector(s) in Senvia/Grove/Worlds/$activeWorldId"
        }
        col.addView(infoTv)

        fun actionBtn(lbl: String, stroke: Int, onClick: () -> Unit): Button = Button(activity).apply {
            this.typeface = tf
            this.textSize = 10.5f
            this.isAllCaps = false
            this.text = lbl
            this.setTextColor(SenviaUiChrome.TEXT_ICE)
            this.background = SenviaUiChrome.roundedPanel(0xFF0B232B.toInt(), stroke, 11f * d, 1)
            this.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { this.topMargin = (7 * d).roundToInt() }
            this.setOnClickListener { onClick() }
        }

        for (b in GroveBiomeEnvironment.values()) {
            val sel = (b == activeBiome)
            col.addView(actionBtn("${if (sel) "★ " else ""}${b.title}\n    ${b.localeSummary()}", if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL) {
                activeBiome = b
                noaaStationCode = b.noaaStationId
                noaaTempC = b.defaultTempC
                noaaHumidity01 = b.defaultHumidity01
                noaaWindSpeedMps = b.defaultWindMps
                applyProceduralSectorToSimulation(sim, sectorX, sectorZ)
                saveCurrentSectorEntity(activity, sim)
                syncLiveNoaaWeatherAsync(activity, sim, b) { msg ->
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                    onUpdated()
                }
                infoTv.text = "Switched Sector ($sectorX, $sectorZ) -> ${b.title} • ${b.localeSummary()}"
                onUpdated()
            })
        }

        fun addSlider(title: String, initVal: Float, minVal: Float, maxVal: Float, onVal: (Float) -> Unit) {
            val lbl = TextView(activity).apply {
                this.typeface = tf
                this.textSize = 10.2f
                this.setTextColor(SenviaUiChrome.TEXT_ICE)
                this.setPadding(0, (8 * d).roundToInt(), 0, 2)
                this.text = "$title: ${"%.2f".format(Locale.US, initVal)}"
            }
            col.addView(lbl)
            val sb = SeekBar(activity).apply {
                this.max = 100
                this.progress = (((initVal - minVal) / (maxVal - minVal)) * 100f).roundToInt().coerceIn(0, 100)
                this.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        val v = minVal + (p / 100f) * (maxVal - minVal)
                        lbl.text = "$title: ${"%.2f".format(Locale.US, v)}"
                        if (fromUser) onVal(v)
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) = Unit
                    override fun onStopTrackingTouch(s: SeekBar?) {
                        applyProceduralSectorToSimulation(sim, sectorX, sectorZ)
                        saveCurrentSectorEntity(activity, sim)
                        onUpdated()
                    }
                })
            }
            col.addView(sb)
        }

        addSlider("Terrain Relief & Mountain Scale", reliefAmplitudeScale, 0.35f, 2.10f) { reliefAmplitudeScale = it }
        addSlider("River Channel Discharge (m³/s)", riverDischargeM3ps, 1.0f, 12.0f) { riverDischargeM3ps = it }
        addSlider("Rock Outcrop & Boulder Density", rockOutcropDensity, 0.40f, 1.85f) { rockOutcropDensity = it }
        addSlider("Tree & Flora Maturity / Density", floraCompositionScale, 0.50f, 1.45f) { floraCompositionScale = it }

        col.addView(actionBtn("☁ Sync Live NOAA Weather (${activeBiome.noaaStationId}) Now", SenviaUiChrome.PRIMARY_CYAN) {
            syncLiveNoaaWeatherAsync(activity, sim, activeBiome) { msg ->
                infoTv.text = msg
                Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                onUpdated()
            }
        })

        val navRow = LinearLayout(activity).apply {
            this.orientation = LinearLayout.HORIZONTAL
            this.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                this.topMargin = (7 * d).roundToInt()
            }
        }
        val dirs = arrayOf(
            Triple("⬆ North", 0, -1),
            Triple("⬇ South", 0, 1),
            Triple("⬅ West", -1, 0),
            Triple("➡ East", 1, 0),
        )
        for ((lblDir, dxS, dzS) in dirs) {
            navRow.addView(Button(activity).apply {
                this.typeface = tf
                this.textSize = 9.8f
                this.isAllCaps = false
                this.text = lblDir
                this.setTextColor(SenviaUiChrome.ACCENT_GOLD)
                this.background = SenviaUiChrome.roundedPanel(0xFF0E2B35.toInt(), SenviaUiChrome.ACCENT_GOLD, 9f * d, 1)
                this.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    this.rightMargin = (4 * d).roundToInt()
                }
                this.setOnClickListener {
                    saveCurrentSectorEntity(activity, sim)
                    loadOrGenerateSectorEntity(activity, sim, sectorX + dxS, sectorZ + dzS)
                    sim.steward.x = sim.fieldRegistry.worldExtentX() * 0.5f
                    sim.steward.z = sim.fieldRegistry.worldExtentZ() * 0.5f
                    sim.steward.y = sim.fieldRegistry.terrainHeightAt(sim.steward.x, sim.steward.z)
                    sim.thirdPersonRig.snapBehindSteward(sim.steward, sim.fieldRegistry, sim.volumetricCycle, sim.resolutionHierarchy.activeCameraZoom)
                    infoTv.text = lastTransitionBanner
                    Toast.makeText(activity, lastTransitionBanner, Toast.LENGTH_SHORT).show()
                    onUpdated()
                }
            })
        }
        col.addView(navRow)

        col.addView(actionBtn("💾 Save Entity & Export Full World (.JSON + 3D .OBJ)", SenviaUiChrome.PRIMARY_CYAN) {
            val (jf, of) = exportSavedWorldBundle(activity, sim)
            val msg = "Exported ${jf.name} & ${of.name} to Senvia/Grove/Worlds/$activeWorldId"
            infoTv.text = msg
            Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
        })

        sv.addView(col)
        AlertDialog.Builder(activity)
            .setTitle("Biome, NOAA Weather & Procedural World Editor")
            .setView(sv)
            .setPositiveButton("Done") { _, _ ->
                saveCurrentSectorEntity(activity, sim)
                onUpdated()
            }
            .show()
    }
}
