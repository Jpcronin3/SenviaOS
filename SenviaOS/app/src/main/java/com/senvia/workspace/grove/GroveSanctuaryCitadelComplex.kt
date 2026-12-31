package com.senvia.workspace.grove

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Grand Sanctuary Citadel & Cloister Complex (v1.8.6).
 * Elevates the Stone Grove Library into one wing of a larger 3-wing architectural sanctuary:
 *   - Central Wing: Stone Library & Scriptorium (`sim.stoneGroveLibrary`, existing interior preserved)
 *   - West Wing: Octagonal Observatory Rotunda with 8 stone columns & oxidized-copper astrolabe dome
 *   - East Wing: Botanical Cloister & Conservatory Arcade with skylight roof & herb planter runnel
 *   - Links & Approach: Covered stone colonnade galleries + stepped south forecourt terrace
 */
object GroveSanctuaryCitadelComplex {

    const val WEST_ROTUNDA_OFFSET_X = -5.3f
    const val EAST_CLOISTER_OFFSET_X = 5.3f
    const val WING_OFFSET_Z = -0.35f
    const val ROTUNDA_RADIUS_M = 2.25f

    private val p0 = FloatArray(4)
    private val p1 = FloatArray(4)
    private val p2 = FloatArray(4)
    private val p3 = FloatArray(4)

    fun wingAnchorXZ(sim: SanctuaryGroveSimulation, wingId: String): Pair<Float, Float> {
        val lib = sim.stoneGroveLibrary
        val lx = lib.centerX; val lz = lib.centerZ
        return when (wingId.lowercase()) {
            "rotunda", "west" -> (lx + WEST_ROTUNDA_OFFSET_X) to (lz + WING_OFFSET_Z)
            "cloister", "conservatory", "east" -> (lx + EAST_CLOISTER_OFFSET_X) to (lz + WING_OFFSET_Z)
            "forecourt", "citadel" -> lx to (lz + 3.4f)
            else -> lx to lz
        }
    }

    /** Hardware OpenGL ES 2.0 emission of the Rotunda, Conservatory, Connecting Galleries & Forecourt. */
    fun emitCitadelComplexWingsGl(
        sim: SanctuaryGroveSimulation,
        reg: GroveFieldRegistry,
        isDay: Boolean,
        tSec: Float,
        emitBox: (Boolean, Float, Float, Float, Float, Float, Float, Int) -> Unit,
        emitPrism: (Boolean, Float, Float, Float, Float, Float, Float, Float, Float, Int) -> Unit,
        emitQuad: (Boolean, Float, Float, Float, Int, Float, Float, Float, Int, Float, Float, Float, Int, Float, Float, Float, Int) -> Unit,
        emitPoint: (Float, Float, Float, Int, Float) -> Unit,
    ) {
        val lib = sim.stoneGroveLibrary
        if (!lib.presentInSector) return
        val lx = lib.centerX; val lz = lib.centerZ
        val lgy = reg.terrainHeightAt(lx, lz)
        val floorY = lgy + 0.24f

        val stoneBase = if (isDay) 0xFF7D8896.toInt() else 0xFF475569.toInt()
        val stoneTrim = if (isDay) 0xFF94A3B8.toInt() else 0xFF64748B.toInt()
        val copperDome = if (isDay) 0xFF2F857A.toInt() else 0xFF1F5D57.toInt()
        val goldCol = 0xFFD9AE52.toInt()
        val glassCol = if (isDay) 0x77A5F3FC else 0x6643C6DB

        // Shared South Forecourt Stepped Terrace + twin bronze braziers
        emitBox(true, lx, floorY - 0.14f, lz + 3.15f, 7.65f, 0.16f, 1.35f, stoneBase)
        emitBox(true, lx, floorY - 0.30f, lz + 4.45f, 4.10f, 0.12f, 0.55f, stoneBase)
        for (sx in floatArrayOf(-3.4f, 3.4f)) {
            emitPrism(true, lx + sx, floorY + 0.02f, lz + 4.10f, lx + sx, floorY + 0.95f, lz + 4.10f, 0.13f, 0.10f, stoneTrim)
            emitPoint(lx + sx, floorY + 1.05f, lz + 4.10f, 0xFFFFCA62.toInt(), 6.5f)
        }

        // West Wing — Octagonal Observatory Rotunda + Oxidized-Copper Ribbed Dome & Astrolabe Spire
        val rx = lx + WEST_ROTUNDA_OFFSET_X
        val rz = lz + WING_OFFSET_Z
        val ry = reg.terrainHeightAt(rx, rz) + 0.24f
        emitPrism(true, rx, ry - 0.52f, rz, rx, ry + 0.18f, rz, ROTUNDA_RADIUS_M + 0.35f, ROTUNDA_RADIUS_M + 0.25f, stoneBase)
        val eaveY = ry + 2.95f
        for (i in 0 until 8) {
            val a0 = i * (PI.toFloat() / 4f)
            val a1 = (i + 1) * (PI.toFloat() / 4f)
            val cx = rx + cos(a0) * ROTUNDA_RADIUS_M
            val cz = rz + sin(a0) * ROTUNDA_RADIUS_M
            emitPrism(true, cx, ry + 0.16f, cz, cx, eaveY, cz, 0.19f, 0.16f, stoneTrim)
            // Copper dome triangular ribs converging toward the oculus ring
            val nx = rx + cos(a1) * ROTUNDA_RADIUS_M
            val nz = rz + sin(a1) * ROTUNDA_RADIUS_M
            val ox = rx + cos(a0) * 0.45f; val oz = rz + sin(a0) * 0.45f
            val onx = rx + cos(a1) * 0.45f; val onz = rz + sin(a1) * 0.45f
            emitQuad(true, cx, eaveY, cz, copperDome, nx, eaveY, nz, copperDome, onx, eaveY + 1.85f, onz, copperDome, ox, eaveY + 1.85f, oz, copperDome)
            emitPrism(true, cx, eaveY, cz, ox, eaveY + 1.88f, oz, 0.045f, 0.03f, goldCol)
        }
        // Golden astrolabe finial ring + meridian spire above the Rotunda oculus
        val spin = tSec * 0.35f
        emitPrism(true, rx, eaveY + 1.85f, rz, rx, eaveY + 2.95f, rz, 0.055f, 0.015f, goldCol)
        emitPrism(false, rx + cos(spin) * 0.58f, eaveY + 2.35f, rz + sin(spin) * 0.58f, rx - cos(spin) * 0.58f, eaveY + 2.35f, rz - sin(spin) * 0.58f, 0.032f, 0.032f, 0xFFFDE047.toInt())
        emitPoint(rx, eaveY + 2.95f, rz, 0xFF38F8FF.toInt(), 7.0f)

        // West Connecting Covered Cloister Gallery (Rotunda -> Library)
        val wlX = (rx + lx) * 0.5f
        emitBox(true, wlX, floorY + 0.02f, rz, 1.38f, 0.14f, 1.05f, stoneBase)
        emitBox(true, wlX, floorY + 2.45f, rz, 1.38f, 0.12f, 1.12f, stoneTrim)
        for (ox in floatArrayOf(-0.75f, 0.75f)) {
            emitPrism(true, wlX + ox, floorY + 0.16f, rz + 0.88f, wlX + ox, floorY + 2.35f, rz + 0.88f, 0.12f, 0.11f, stoneTrim)
            emitPrism(true, wlX + ox, floorY + 0.16f, rz - 0.88f, wlX + ox, floorY + 2.35f, rz - 0.88f, 0.12f, 0.11f, stoneTrim)
        }

        // East Wing — Botanical Cloister & Conservatory Arcade
        val ex = lx + EAST_CLOISTER_OFFSET_X
        val ez = lz + WING_OFFSET_Z
        val ey = reg.terrainHeightAt(ex, ez) + 0.24f
        val hwE = 2.15f; val hdE = 1.75f; val hE = 2.65f
        emitBox(true, ex, ey - 0.34f, ez, hwE + 0.25f, 0.50f, hdE + 0.25f, stoneBase)
        // Corner & mid stone arcade piers
        for (px in floatArrayOf(ex - hwE + 0.18f, ex, ex + hwE - 0.18f)) {
            emitBox(true, px, ey + hE * 0.5f, ez + hdE - 0.18f, 0.18f, hE * 0.5f, 0.18f, stoneTrim)
            emitBox(true, px, ey + hE * 0.5f, ez - hdE + 0.18f, 0.18f, hE * 0.5f, 0.18f, stoneTrim)
        }
        // Central stone water runnel + lush herbarium planter strip
        emitBox(true, ex, ey + 0.26f, ez, 1.45f, 0.20f, 0.65f, 0xFF3E6B48.toInt())
        emitBox(false, ex, ey + 0.48f, ez, 1.25f, 0.03f, 0.22f, 0xAA38BDF8.toInt())
        // Glazed pitched skylight bay over Conservatory
        emitQuad(false, ex - hwE, ey + hE, ez - hdE, glassCol, ex - hwE, ey + hE, ez + hdE, glassCol, ex, ey + hE + 1.05f, ez + hdE, glassCol, ex, ey + hE + 1.05f, ez - hdE, glassCol)
        emitQuad(false, ex, ey + hE + 1.05f, ez - hdE, glassCol, ex, ey + hE + 1.05f, ez + hdE, glassCol, ex + hwE, ey + hE, ez + hdE, glassCol, ex + hwE, ey + hE, ez - hdE, glassCol)
        emitPrism(true, ex - hwE, ey + hE + 1.05f, ez, ex + hwE, ey + hE + 1.05f, ez, 0.055f, 0.055f, goldCol)

        // East Connecting Cloister Gallery (Library -> Conservatory)
        val elX = (lx + ex) * 0.5f
        emitBox(true, elX, floorY + 0.02f, ez, 1.38f, 0.14f, 1.05f, stoneBase)
        emitBox(true, elX, floorY + 2.45f, ez, 1.38f, 0.12f, 1.12f, stoneTrim)
        for (ox in floatArrayOf(-0.75f, 0.75f)) {
            emitPrism(true, elX + ox, floorY + 0.16f, ez + 0.88f, elX + ox, floorY + 2.35f, ez + 0.88f, 0.12f, 0.11f, stoneTrim)
            emitPrism(true, elX + ox, floorY + 0.16f, ez - 0.88f, elX + ox, floorY + 2.35f, ez - 0.88f, 0.12f, 0.11f, stoneTrim)
        }
    }

    /** Software 3D+ wing silhouettes for parity when OpenGL hardware mode is toggled off. */
    fun drawCitadelComplexWingsSw(
        canvas: Canvas,
        lib: GroveStoneLibraryStructure,
        reg: GroveFieldRegistry,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
        cleanViewMode: Boolean,
    ) {
        if (!lib.presentInSector) return
        val lx = lib.centerX; val lz = lib.centerZ
        val rx = lx + WEST_ROTUNDA_OFFSET_X; val rz = lz + WING_OFFSET_Z
        val ex = lx + EAST_CLOISTER_OFFSET_X; val ez = lz + WING_OFFSET_Z
        val ry = reg.terrainHeightAt(rx, rz) + 0.24f
        val ey = reg.terrainHeightAt(ex, ez) + 0.24f

        // West Rotunda dome ribs
        projector(rx, ry + 4.80f, rz, p2)
        if (p2[3] > 0.2f) {
            linePaint.strokeWidth = max(1.0f, 1.6f * d)
            for (i in 0 until 8) {
                val a = i * (PI.toFloat() / 4f)
                projector(rx + cos(a) * ROTUNDA_RADIUS_M, ry + 0.16f, rz + sin(a) * ROTUNDA_RADIUS_M, p0)
                projector(rx + cos(a) * ROTUNDA_RADIUS_M, ry + 2.95f, rz + sin(a) * ROTUNDA_RADIUS_M, p1)
                if (p0[3] > 0.2f && p1[3] > 0.2f) {
                    linePaint.color = 0xFF94A3B8.toInt()
                    canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                    linePaint.color = 0xFF2F857A.toInt()
                    canvas.drawLine(p1[0], p1[1], p2[0], p2[1], linePaint)
                }
            }
            fillPaint.color = 0xFFD9AE52.toInt()
            canvas.drawCircle(p2[0], p2[1], 3.2f * d, fillPaint)
            if (!cleanViewMode) {
                badgePaint.color = 0xFF67E8F9.toInt()
                canvas.drawText("ROTUNDA", p2[0] - 18f * d, p2[1] - 8f * d, badgePaint)
            }
        }
        // East Botanical Conservatory skylight outline
        projector(ex - 2.1f, ey + 2.6f, ez + 1.7f, p0)
        projector(ex + 2.1f, ey + 2.6f, ez + 1.7f, p1)
        projector(ex, ey + 3.65f, ez, p3)
        if (p0[3] > 0.2f && p1[3] > 0.2f && p3[3] > 0.2f) {
            linePaint.color = 0xAA67E8F9.toInt()
            linePaint.strokeWidth = 1.6f * d
            canvas.drawLine(p0[0], p0[1], p3[0], p3[1], linePaint)
            canvas.drawLine(p1[0], p1[1], p3[0], p3[1], linePaint)
            if (!cleanViewMode) {
                badgePaint.color = 0xFF6EE7B7.toInt()
                canvas.drawText("CLOISTER", p3[0] - 18f * d, p3[1] - 8f * d, badgePaint)
            }
        }
    }

    /** Crisp architectural plan floorplan drawn in `TOP_DOWN_ORTHO` showing all 3 Citadel wings. */
    fun drawCitadelOrthoFloorplanSw(
        canvas: Canvas,
        lib: GroveStoneLibraryStructure,
        reg: GroveFieldRegistry,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
        cleanViewMode: Boolean,
    ) {
        val lx = lib.centerX; val lz = lib.centerZ
        val lgy = reg.terrainHeightAt(lx, lz) + 0.1f

        // Forecourt terrace outline
        projector(lx - 7.65f, lgy, lz - 2.75f, p0)
        projector(lx + 7.65f, lgy, lz + 4.5f, p2)
        if (p0[3] <= 0f || p2[3] <= 0f) return
        val tl = min(p0[0], p2[0]); val tr = max(p0[0], p2[0])
        val tt = min(p0[1], p2[1]); val tb = max(p0[1], p2[1])
        fillPaint.shader = null
        fillPaint.color = 0x88334155.toInt()
        canvas.drawRoundRect(tl, tt, tr, tb, 6f * d, 6f * d, fillPaint)
        linePaint.color = 0x9994A3B8.toInt(); linePaint.strokeWidth = 1.2f * d
        canvas.drawRoundRect(tl, tt, tr, tb, 6f * d, 6f * d, linePaint)

        // West Rotunda octagon + dome ribs
        val rx = lx + WEST_ROTUNDA_OFFSET_X; val rz = lz + WING_OFFSET_Z
        projector(rx, lgy, rz, p0)
        val octPath = Path()
        for (i in 0 until 8) {
            val a = i * (PI.toFloat() / 4f)
            projector(rx + cos(a) * ROTUNDA_RADIUS_M, lgy, rz + sin(a) * ROTUNDA_RADIUS_M, p1)
            if (i == 0) octPath.moveTo(p1[0], p1[1]) else octPath.lineTo(p1[0], p1[1])
        }
        octPath.close()
        fillPaint.color = 0xCC1F5D57.toInt(); canvas.drawPath(octPath, fillPaint)
        linePaint.color = 0xFFD9AE52.toInt(); linePaint.strokeWidth = 1.5f * d; canvas.drawPath(octPath, linePaint)
        for (i in 0 until 8) {
            val a = i * (PI.toFloat() / 4f)
            projector(rx + cos(a) * ROTUNDA_RADIUS_M, lgy, rz + sin(a) * ROTUNDA_RADIUS_M, p1)
            linePaint.strokeWidth = 0.8f * d
            canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
        }

        // East Botanical Cloister & water runnel
        val ex = lx + EAST_CLOISTER_OFFSET_X; val ez = lz + WING_OFFSET_Z
        projector(ex - 2.15f, lgy, ez - 1.75f, p0)
        projector(ex + 2.15f, lgy, ez + 1.75f, p2)
        fillPaint.color = 0xAA1E3A3F.toInt()
        canvas.drawRect(min(p0[0], p2[0]), min(p0[1], p2[1]), max(p0[0], p2[0]), max(p0[1], p2[1]), fillPaint)
        linePaint.color = 0xFF67E8F9.toInt(); linePaint.strokeWidth = 1.4f * d
        canvas.drawRect(min(p0[0], p2[0]), min(p0[1], p2[1]), max(p0[0], p2[0]), max(p0[1], p2[1]), linePaint)
        projector(ex - 1.25f, lgy, ez - 0.22f, p0)
        projector(ex + 1.25f, lgy, ez + 0.22f, p2)
        fillPaint.color = 0xCC38BDF8.toInt()
        canvas.drawRect(min(p0[0], p2[0]), min(p0[1], p2[1]), max(p0[0], p2[0]), max(p0[1], p2[1]), fillPaint)

        // Central Library Wing
        projector(lx - 3.1f, lgy, lz - 2.4f, p0)
        projector(lx + 3.1f, lgy, lz + 2.4f, p2)
        fillPaint.color = 0xEE37474F.toInt()
        canvas.drawRect(min(p0[0], p2[0]), min(p0[1], p2[1]), max(p0[0], p2[0]), max(p0[1], p2[1]), fillPaint)
        linePaint.color = 0xFFFACC15.toInt(); linePaint.strokeWidth = 1.6f * d
        canvas.drawRect(min(p0[0], p2[0]), min(p0[1], p2[1]), max(p0[0], p2[0]), max(p0[1], p2[1]), linePaint)
        if (!cleanViewMode) {
            badgePaint.color = Color.parseColor("#FACC15")
            canvas.drawText("CITADEL • LIBRARY WING", min(p0[0], p2[0]) + 3f * d, (p0[1] + p2[1]) * 0.5f, badgePaint)
        }
    }
}
