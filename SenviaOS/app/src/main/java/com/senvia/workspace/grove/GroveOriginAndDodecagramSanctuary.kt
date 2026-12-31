package com.senvia.workspace.grove

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.widget.Toast
import com.senvia.workspace.ui.SenviaUiChrome
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Restores and elevates Sanctuary Grove's canonical Origin locus, winding cyan moss-rune trail,
 * Pavilion floor {12/5} + {12/4} Dodecagram medallion, 3D floating Cyan Dodecagram Resonance
 * Lattice, and Oct 30 damped droplet crown splash rings across both Software 3D+ and OpenGL ES 2.0.
 */
object GroveOriginAndDodecagramSanctuary {

    const val VERTEX_COUNT: Int = 12
    const val STAR_STEP_DODECAGRAM: Int = 5
    const val STAR_STEP_INNER_HEX: Int = 4
    const val TRAIL_NODE_COUNT: Int = 24
    const val PAVILION_MEDALLION_RADIUS_M: Float = 1.56f
    const val LATTICE_RADIUS_M: Float = 0.72f
    /** Lattice floats above Steward head height (~1.62 m) so it reads clearly over the shoulder. */
    const val LATTICE_CENTER_HEIGHT_M: Float = 1.72f
    const val ICO_OUTER_EDGE_COUNT: Int = 30
    const val ICO_STAR_CHORD_COUNT: Int = 30
    private const val TWO_PI_F: Float = (2.0 * PI).toFloat()

    // Exact 12 unit icosahedron vertices on S^2 using golden ratio phi = (1 + sqrt(5)) / 2
    private val ICO_BASE_X: FloatArray
    private val ICO_BASE_Y: FloatArray
    private val ICO_BASE_Z: FloatArray
    // 30 nearest-neighbor icosahedral hull edges (dot ~= +1/sqrt(5))
    private val ICO_OUTER_EDGES: IntArray
    // 30 internal golden-star diagonals (dot ~= -1/sqrt(5)) forming the 3D Dodecagram star solid
    private val ICO_STAR_CHORDS: IntArray

    init {
        val phi = ((1.0 + kotlin.math.sqrt(5.0)) * 0.5).toFloat()
        val invN = 1.0f / kotlin.math.sqrt(1.0 + phi * phi).toFloat()
        val raw = arrayOf(
            floatArrayOf(0f, 1f, phi), floatArrayOf(0f, 1f, -phi),
            floatArrayOf(0f, -1f, phi), floatArrayOf(0f, -1f, -phi),
            floatArrayOf(1f, phi, 0f), floatArrayOf(1f, -phi, 0f),
            floatArrayOf(-1f, phi, 0f), floatArrayOf(-1f, -phi, 0f),
            floatArrayOf(phi, 0f, 1f), floatArrayOf(phi, 0f, -1f),
            floatArrayOf(-phi, 0f, 1f), floatArrayOf(-phi, 0f, -1f),
        )
        ICO_BASE_X = FloatArray(12) { raw[it][0] * invN }
        ICO_BASE_Y = FloatArray(12) { raw[it][1] * invN }
        ICO_BASE_Z = FloatArray(12) { raw[it][2] * invN }
        val outer = ArrayList<Int>(60)
        val star = ArrayList<Int>(60)
        for (i in 0 until 12) {
            for (j in i + 1 until 12) {
                val dot = ICO_BASE_X[i] * ICO_BASE_X[j] + ICO_BASE_Y[i] * ICO_BASE_Y[j] + ICO_BASE_Z[i] * ICO_BASE_Z[j]
                if (dot > 0.25f) {
                    outer.add(i); outer.add(j)
                } else if (dot < -0.25f && dot > -0.85f) {
                    star.add(i); star.add(j)
                }
            }
        }
        ICO_OUTER_EDGES = outer.toIntArray()
        ICO_STAR_CHORDS = star.toIntArray()
    }

    val VIRTUE_TITLES: Array<String> = arrayOf(
        "Trust",
        "Curiosity",
        "Scent & Dew",
        "Reverence",
        "Canopy Breath",
        "Memory Anchoring",
        "Sanctuary Boundary",
        "Seasonal Cadence",
        "Sound Propagation",
        "Harmonic Web",
        "Descent Clearance",
        "Forgiveness & Stillness",
    )

    val VIRTUE_SUBTITLES: Array<String> = arrayOf(
        "Sitka Doe • 261.6 Hz C4",
        "Cascade Fox • 277.2 Hz C#4",
        "Chorus Frog • 293.7 Hz D4",
        "Great Blue Heron • 311.1 Hz D#4",
        "Cairn Raven • 329.6 Hz E4",
        "Pond Turtle • 349.2 Hz F4",
        "Mountain Puma • 370.0 Hz F#4",
        "Barn Owl • 392.0 Hz G4",
        "Roadrunner • 415.3 Hz G#4",
        "Wolf Spider • 440.0 Hz A4",
        "Riparian Serpent • 466.2 Hz A#4",
        "Meadow Rabbit • 493.9 Hz B4",
    )

    val VERTEX_HZ: FloatArray = floatArrayOf(
        261.63f, 277.18f, 293.66f, 311.13f, 329.63f, 349.23f,
        369.99f, 392.00f, 415.30f, 440.00f, 466.16f, 493.88f,
    )

    private val QUADRIVIUM_SYMBOLS: Array<String> = arrayOf("0", "1", "φ", "π")

    @Volatile var originPulseWave01: Float = 0.0f
    @Volatile var originPulseActive: Boolean = false
    @Volatile var originResonance01: Float = 0.35f
    @Volatile var latticeResonance01: Float = 0.35f
    @Volatile var lastTriggeredVertex: Int = 5
    @Volatile private var originChimeCooldownSec: Float = 0f
    @Volatile private var vertexChimeCooldownSec: Float = 0f
    @Volatile var lastLabelRevealUntilSimSec: Float = -10f
    @Volatile var lastTapAuraX: Float = 0f
    @Volatile var lastTapAuraY: Float = 0f
    @Volatile var lastTapAuraZ: Float = 0f
    @Volatile var lastTapAuraLabel: String = ""
    @Volatile var lastTapAuraColorArgb: Int = 0xFF38F8FF.toInt()

    // Software 3D+ zero-GC scratch buffers
    private val swP0 = FloatArray(4)
    private val swP1 = FloatArray(4)
    private val swP2 = FloatArray(4)
    private val swP3 = FloatArray(4)
    private val swXZ = FloatArray(2)
    private val swXZ2 = FloatArray(2)
    private val swTrailX = FloatArray(TRAIL_NODE_COUNT)
    private val swTrailZ = FloatArray(TRAIL_NODE_COUNT)
    private val swVertX = FloatArray(VERTEX_COUNT)
    private val swVertY = FloatArray(VERTEX_COUNT)
    private val swVertZ = FloatArray(VERTEX_COUNT)
    private val swScrX = FloatArray(VERTEX_COUNT)
    private val swScrY = FloatArray(VERTEX_COUNT)
    private val swScrVis = BooleanArray(VERTEX_COUNT)
    private val swMedX = FloatArray(VERTEX_COUNT)
    private val swMedY = FloatArray(VERTEX_COUNT)
    private val swMedVis = BooleanArray(VERTEX_COUNT)

    // OpenGL ES 2.0 zero-GC scratch buffers (separate from SW thread)
    private val glXZ = FloatArray(2)
    private val glXZ2 = FloatArray(2)
    private val glTrailX = FloatArray(TRAIL_NODE_COUNT)
    private val glTrailZ = FloatArray(TRAIL_NODE_COUNT)
    private val glVertX = FloatArray(VERTEX_COUNT)
    private val glVertY = FloatArray(VERTEX_COUNT)
    private val glVertZ = FloatArray(VERTEX_COUNT)

    fun virtueTitle(index: Int): String = VIRTUE_TITLES[((index % VERTEX_COUNT) + VERTEX_COUNT) % VERTEX_COUNT]

    fun virtueSubtitle(index: Int): String = VIRTUE_SUBTITLES[((index % VERTEX_COUNT) + VERTEX_COUNT) % VERTEX_COUNT]

    fun starChordTarget(index: Int, step: Int = STAR_STEP_DODECAGRAM): Int =
        (((index + step) % VERTEX_COUNT) + VERTEX_COUNT) % VERTEX_COUNT

    @Volatile private var cachedOriginKey: Long = Long.MIN_VALUE
    @Volatile private var cachedOriginX: Float = 0f
    @Volatile private var cachedOriginZ: Float = 0f

    /**
     * Computes The Origin's world (X, Z) in the dry western mossy glade overlooking the Reflecting Pond
     * and facing east toward the Sanctuary Pavilion.
     * The orb must stand in open glade: it steps outward (rings of 0.75 m up to 15.0 m) until it is on
     * dry ground, clear of tree trunks, basalt boulders, the Pavilion plinth, the Library, and the Teahouse.
     * The result is cached per sector / world size / tree count, so it costs nothing per frame.
     */
    fun originWorldXZ(reg: GroveFieldRegistry, outXZ: FloatArray, explicitSim: SanctuaryGroveSimulation? = null) {
        val wx = reg.worldExtentX()
        val wz = reg.worldExtentZ()
        val sim = explicitSim
        val trees = sim?.treeEntities
        val boulders = sim?.volumetricCycle?.basaltBoulders
        val key = (wx * 1000f).toLong() * 31L + (wz * 1000f).toLong() * 17L +
            (trees?.size ?: -1) * 7L + (boulders?.size ?: -1) * 3L +
            SenviaNoaaBiomeAndWorldManager.sectorX * 131L + SenviaNoaaBiomeAndWorldManager.sectorZ * 197L
        if (key == cachedOriginKey) {
            outXZ[0] = cachedOriginX
            outXZ[1] = cachedOriginZ
            return
        }
        val rawX = wx * 0.28f
        val rawZ = wz * 0.54f
        var ox = rawX
        var oz = rawZ
        var found = isOpenGladeSpot(reg, sim, rawX, rawZ, minTreeClearM = 2.6f)
        if (!found) {
            for (ring in 1..20) {
                val r = ring * 0.75f
                for (k in 0 until 16) {
                    val a = k * (TWO_PI_F / 16.0f)
                    val cx = (rawX + cos(a) * r).coerceIn(1.2f, wx - 1.2f)
                    val cz = (rawZ + sin(a) * r).coerceIn(1.2f, wz - 1.2f)
                    if (isOpenGladeSpot(reg, sim, cx, cz, minTreeClearM = 2.6f)) {
                        ox = cx
                        oz = cz
                        found = true
                        break
                    }
                }
                if (found) break
            }
        }
        if (!found) {
            for (ring in 1..20) {
                val r = ring * 0.75f
                for (k in 0 until 16) {
                    val a = k * (TWO_PI_F / 16.0f)
                    val cx = (rawX + cos(a) * r).coerceIn(1.2f, wx - 1.2f)
                    val cz = (rawZ + sin(a) * r).coerceIn(1.2f, wz - 1.2f)
                    if (isOpenGladeSpot(reg, sim, cx, cz, minTreeClearM = 1.8f)) {
                        ox = cx
                        oz = cz
                        found = true
                        break
                    }
                }
                if (found) break
            }
        }
        if (sim != null) {
            cachedOriginX = ox
            cachedOriginZ = oz
            cachedOriginKey = key
        }
        outXZ[0] = ox
        outXZ[1] = oz
    }

    private fun isOpenGladeSpot(
        reg: GroveFieldRegistry,
        sim: SanctuaryGroveSimulation?,
        x: Float,
        z: Float,
        minTreeClearM: Float = 2.6f,
    ): Boolean {
        if (reg.waterDepthAt(x, z) > 0.02f) return false
        if (sim == null) return true
        val trees = sim.treeEntities
        for (i in 0 until trees.size) {
            val tr = trees.getOrNull(i) ?: continue
            if (hypot(tr.baseX - x, tr.baseZ - z) < minTreeClearM) return false
        }
        val boulders = sim.volumetricCycle.basaltBoulders
        for (i in 0 until boulders.size) {
            val rk = boulders.getOrNull(i) ?: continue
            if (hypot(rk.x - x, rk.z - z) < rk.radiusX + 0.9f) return false
        }
        val sanct = sim.sanctuaryArchitecture
        if (hypot(sanct.centerX - x, sanct.centerZ - z) < GroveSanctuaryArchitecture.OUTER_PLINTH_RADIUS_M + 1.2f) return false
        val lib = sim.stoneGroveLibrary
        if (lib.presentInSector && hypot(lib.centerX - x, lib.centerZ - z) < 3.6f) return false
        val tea = sim.kyotoTeahouse
        if (tea.presentInSector && hypot(tea.centerX - x, tea.centerZ - z) < 3.6f) return false
        return true
    }

    /**
     * Computes the 3D floating Cyan Dodecagram Resonance Lattice (X, Z) in the southern-central clearing.
     */
    fun dodecagramShrineWorldXZ(reg: GroveFieldRegistry, outXZ: FloatArray) {
        val wx = reg.worldExtentX()
        val wz = reg.worldExtentZ()
        var sx = wx * 0.50f
        var sz = wz * 0.73f
        if (reg.waterDepthAt(sx, sz) > 0.04f) {
            sz = (wz * 0.79f).coerceAtMost(wz - 1.8f)
        }
        outXZ[0] = sx
        outXZ[1] = sz
    }

    /**
     * Generates the 24-node curved cyan moss-rune trail linking The Origin glade to the Sanctuary Pavilion.
     */
    fun sampleOriginToPavilionTrail(
        originX: Float,
        originZ: Float,
        pavilionX: Float,
        pavilionZ: Float,
        outX: FloatArray,
        outZ: FloatArray,
    ) {
        val dx = pavilionX - originX
        val dz = pavilionZ - originZ
        val len = hypot(dx, dz).coerceAtLeast(0.01f)
        val perpX = -dz / len
        val perpZ = dx / len
        val n = min(outX.size, outZ.size)
        for (i in 0 until n) {
            val u = if (n > 1) i.toFloat() / (n - 1).toFloat() else 0f
            val bend = sin(u * TWO_PI_F) * (0.92f * sin(u * PI.toFloat()))
            val startOff = 0.35f
            val endStop = (len - 1.62f).coerceAtLeast(startOff + 0.5f)
            val distAlong = startOff + u * (endStop - startOff)
            outX[i] = originX + (dx / len) * distAlong + perpX * bend
            outZ[i] = originZ + (dz / len) * distAlong + perpZ * bend
        }
    }

    /**
     * Updates resonance decay, travelling moss-rune wave pulse, and Steward proximity chimes.
     */
    fun stepOriginAndDodecagramResonance(sim: SanctuaryGroveSimulation, dtSec: Float) {
        val dt = dtSec.coerceIn(0f, 0.10f)
        originChimeCooldownSec = (originChimeCooldownSec - dt).coerceAtLeast(0f)
        vertexChimeCooldownSec = (vertexChimeCooldownSec - dt).coerceAtLeast(0f)

        val decay = exp(-dt * 0.48f)
        originResonance01 = (0.30f + (originResonance01 - 0.30f) * decay).coerceIn(0.30f, 1.0f)
        latticeResonance01 = (0.30f + (latticeResonance01 - 0.30f) * decay).coerceIn(0.30f, 1.0f)

        if (originPulseActive) {
            originPulseWave01 += dt * 0.42f
            if (originPulseWave01 >= 1.0f) {
                originPulseWave01 = 0f
                originPulseActive = false
                latticeResonance01 = 1.0f
            }
        } else {
            // Subtle ambient breathing wave every ~9 seconds keeps the trail alive
            originPulseWave01 = (originPulseWave01 + dt * 0.11f) % 1.0f
        }

        val reg = sim.fieldRegistry
        val st = sim.steward
        originWorldXZ(reg, swXZ, sim)
        val distOrigin = hypot(st.x - swXZ[0], st.z - swXZ[1])
        if (distOrigin <= 2.15f && originChimeCooldownSec <= 0f) {
            originChimeCooldownSec = 8.0f
            originPulseWave01 = 0f
            originPulseActive = true
            originResonance01 = 1.0f
            GroveSoundSynthesizer.triggerDodecagramTone(0, 0.76f)
            GroveSoundSynthesizer.triggerDodecagramTone(7, 0.54f)
        }

        // Pavilion floor medallion stepping sector chime (0.55m .. 1.62m ring around Pavilion center)
        val sanct = sim.sanctuaryArchitecture
        val pavDx = st.x - sanct.centerX
        val pavDz = st.z - sanct.centerZ
        val pavR = hypot(pavDx, pavDz)
        if (pavR in 0.55f..1.62f) {
            val seg = sectorFromDelta(pavDx, pavDz)
            if (seg != lastTriggeredVertex && vertexChimeCooldownSec <= 0f) {
                vertexChimeCooldownSec = 0.65f
                lastTriggeredVertex = seg
                sim.activeDodecagramSegment = seg
                latticeResonance01 = 1.0f
                GroveSoundSynthesizer.triggerDodecagramTone(seg, 0.64f)
            }
        } else {
            dodecagramShrineWorldXZ(reg, swXZ2)
            val shrDx = st.x - swXZ2[0]
            val shrDz = st.z - swXZ2[1]
            if (hypot(shrDx, shrDz) <= 2.15f) {
                val seg = sectorFromDelta(shrDx, shrDz)
                if (seg != lastTriggeredVertex && vertexChimeCooldownSec <= 0f) {
                    vertexChimeCooldownSec = 0.65f
                    lastTriggeredVertex = seg
                    sim.activeDodecagramSegment = seg
                    latticeResonance01 = 1.0f
                    GroveSoundSynthesizer.triggerDodecagramTone(seg, 0.64f)
                }
            }
        }
    }

    private fun sectorFromDelta(dx: Float, dz: Float): Int {
        var ang = atan2(dz, dx)
        if (ang < 0f) ang += TWO_PI_F
        return (((ang / TWO_PI_F) * VERTEX_COUNT.toFloat()).toInt()) % VERTEX_COUNT
    }

    fun triggerOriginPulse(sim: SanctuaryGroveSimulation) {
        originPulseWave01 = 0f
        originPulseActive = true
        originResonance01 = 1.0f
        lastLabelRevealUntilSimSec = sim.solver.simTimeSec + 4.2f
        GroveSoundSynthesizer.triggerDodecagramTone(0, 0.80f)
        GroveSoundSynthesizer.triggerDodecagramTone(7, 0.56f)
        originWorldXZ(sim.fieldRegistry, swXZ, sim)
        GroveSoundSynthesizer.triggerBarredOwlHoot(
            distM = 8.5f,
            treeX = swXZ[0],
            treeY = sim.fieldRegistry.terrainHeightAt(swXZ[0], swXZ[1]) + 2.8f,
            treeZ = swXZ[1],
            isBarnOwl = true,
        )
    }

    fun handleWorldTapInteraction(
        context: Context,
        sim: SanctuaryGroveSimulation,
        tapWx: Float,
        tapWz: Float,
    ): String? {
        val reg = sim.fieldRegistry
        originWorldXZ(reg, swXZ, sim)
        if (hypot(tapWx - swXZ[0], tapWz - swXZ[1]) <= 1.65f) {
            val stewD = hypot(sim.steward.x - swXZ[0], sim.steward.z - swXZ[1])
            originPulseWave01 = 0f
            originPulseActive = true
            originResonance01 = 1.0f
            lastLabelRevealUntilSimSec = sim.solver.simTimeSec + 4.0f
            lastTapAuraX = swXZ[0]
            lastTapAuraY = reg.terrainHeightAt(swXZ[0], swXZ[1]) + 0.14f
            lastTapAuraZ = swXZ[1]
            lastTapAuraLabel = "✦ The Origin (0 • 1 • φ • π)"
            lastTapAuraColorArgb = 0xFF38F8FF.toInt()
            if (stewD > 3.2f) {
                sim.steward.targetX = swXZ[0] + 1.15f
                sim.steward.targetZ = swXZ[1] + 1.05f
                sim.steward.hasTapTarget = true
                val msg = "✦ Walking to The Origin (0 • 1 • φ • π) — preview pulse sent toward Pavilion Dodecagram!"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                return msg
            }
            triggerOriginPulse(sim)
            val msg = "✦ The Origin (0 • 1 • φ • π) — Sanctuary source pulse propagated to the 12-point Dodecagram!"
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            return msg
        }

        dodecagramShrineWorldXZ(reg, swXZ2)
        if (hypot(tapWx - swXZ2[0], tapWz - swXZ2[1]) <= 1.75f) {
            val seg = (sim.activeDodecagramSegment + 1) % VERTEX_COUNT
            sim.activeDodecagramSegment = seg
            lastTriggeredVertex = seg
            latticeResonance01 = 1.0f
            lastLabelRevealUntilSimSec = sim.solver.simTimeSec + 4.0f
            GroveSoundSynthesizer.triggerDodecagramTone(seg, 0.85f)
            val title = virtueTitle(seg)
            val sub = virtueSubtitle(seg)
            lastTapAuraX = swXZ2[0]
            lastTapAuraY = reg.terrainHeightAt(swXZ2[0], swXZ2[1]) + 0.18f
            lastTapAuraZ = swXZ2[1]
            lastTapAuraLabel = "✡ $title [${seg + 1}/12]"
            lastTapAuraColorArgb = 0xFFFACC15.toInt()
            val msg = "✡ Dodecagram {12/5} [${seg + 1}/12 • $title] — $sub"
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            return msg
        }
        return null
    }

    /**
     * Software 3D+: Pavilion Floor {12/5} + {12/4} Dodecagram Sanctuary Medallion with Quadrivium 0·1·φ·π inner ring.
     */
    fun drawPavilionDodecagramMedallionSw(
        canvas: Canvas,
        centerX: Float,
        floorY: Float,
        centerZ: Float,
        shade: Float,
        activeSegment: Int,
        simTimeSec: Float,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val activeIdx = ((activeSegment % VERTEX_COUNT) + VERTEX_COUNT) % VERTEX_COUNT
        val pulse = 0.82f + 0.18f * sin(simTimeSec * 2.8f)

        GrovePiTessellationMath.beginTriangleBatch()
        projector(centerX, floorY, centerZ, swP0)
        if (swP0[3] <= 0.12f) return
        val obsidian = GrovePiTessellationMath.scaleColorRgb(0xFF0A1E26.toInt(), shade.coerceAtLeast(0.75f), 238)
        val deepTeal = GrovePiTessellationMath.scaleColorRgb(0xFF134852.toInt(), shade.coerceAtLeast(0.75f), 238)
        for (m in 0 until VERTEX_COUNT) {
            val a0 = m * (TWO_PI_F / VERTEX_COUNT.toFloat())
            val a1 = (m + 1) * (TWO_PI_F / VERTEX_COUNT.toFloat())
            projector(centerX + cos(a0) * PAVILION_MEDALLION_RADIUS_M, floorY, centerZ + sin(a0) * PAVILION_MEDALLION_RADIUS_M, swP1)
            projector(centerX + cos(a1) * PAVILION_MEDALLION_RADIUS_M, floorY, centerZ + sin(a1) * PAVILION_MEDALLION_RADIUS_M, swP2)
            if (swP1[3] > 0.12f && swP2[3] > 0.12f) {
                val segCol = if (m % 2 == 0) obsidian else deepTeal
                GrovePiTessellationMath.pushTriangle(swP0[0], swP0[1], obsidian, swP1[0], swP1[1], segCol, swP2[0], swP2[1], segCol)
            }
        }
        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)

        linePaint.style = Paint.Style.STROKE
        fillPaint.shader = null
        val ringGold = GrovePiTessellationMath.scaleColorRgb(0xFFD9AE52.toInt(), shade.coerceAtLeast(0.78f), 240)
        drawWorldHorizontalRingSw(canvas, centerX, floorY + 0.002f, centerZ, PAVILION_MEDALLION_RADIUS_M, 24, ringGold, 1.8f * d, projector, linePaint)
        drawWorldHorizontalRingSw(canvas, centerX, floorY + 0.002f, centerZ, 1.42f, 24, ringGold, 1.25f * d, projector, linePaint)
        // Inner Quadrivium (0 · 1 · φ · π) Origin ring
        drawWorldHorizontalRingSw(canvas, centerX, floorY + 0.003f, centerZ, 0.64f, 20, Color.argb(225, 56, 248, 255), 1.55f * d, projector, linePaint)

        // Pre-project 12 vertices of the {12/5} star polygon
        for (m in 0 until VERTEX_COUNT) {
            val a = m * (TWO_PI_F / VERTEX_COUNT.toFloat()) - (PI.toFloat() * 0.5f)
            projector(centerX + cos(a) * 1.38f, floorY + 0.004f, centerZ + sin(a) * 1.38f, swP1)
            swMedVis[m] = swP1[3] > 0.12f
            swMedX[m] = swP1[0]
            swMedY[m] = swP1[1]
        }

        // {12/4} inner harmonic compound star (burnished gold)
        linePaint.color = Color.argb(185, 224, 184, 92)
        linePaint.strokeWidth = 1.2f * d
        for (m in 0 until VERTEX_COUNT) {
            val tgt = starChordTarget(m, STAR_STEP_INNER_HEX)
            val a0 = m * (TWO_PI_F / VERTEX_COUNT.toFloat()) - (PI.toFloat() * 0.5f)
            val a1 = tgt * (TWO_PI_F / VERTEX_COUNT.toFloat()) - (PI.toFloat() * 0.5f)
            projector(centerX + cos(a0) * 1.04f, floorY + 0.0035f, centerZ + sin(a0) * 1.04f, swP1)
            projector(centerX + cos(a1) * 1.04f, floorY + 0.0035f, centerZ + sin(a1) * 1.04f, swP2)
            if (swP1[3] > 0.12f && swP2[3] > 0.12f) {
                canvas.drawLine(swP1[0], swP1[1], swP2[0], swP2[1], linePaint)
            }
        }

        // {12/5} primary Sanctuary Dodecagram star-polygon chords
        for (m in 0 until VERTEX_COUNT) {
            val tgt = starChordTarget(m, STAR_STEP_DODECAGRAM)
            if (!swMedVis[m] || !swMedVis[tgt]) continue
            val isHot = (m == activeIdx || tgt == activeIdx)
            linePaint.color = if (isHot) {
                Color.argb((215 + 38 * pulse).toInt().coerceIn(0, 255), 56, 248, 255)
            } else {
                Color.argb(228, 240, 200, 102)
            }
            linePaint.strokeWidth = (if (isHot) 2.25f else 1.55f) * d
            canvas.drawLine(swMedX[m], swMedY[m], swMedX[tgt], swMedY[tgt], linePaint)
        }

        // 12 luminous vertex jewels
        for (m in 0 until VERTEX_COUNT) {
            if (!swMedVis[m]) continue
            val isHot = (m == activeIdx)
            val jr = (if (isHot) 4.6f * pulse else 2.8f) * d
            fillPaint.color = if (isHot) 0xFF38F8FF.toInt() else 0xFFFACC15.toInt()
            canvas.drawCircle(swMedX[m], swMedY[m], jr, fillPaint)
            if (isHot) {
                fillPaint.color = 0x5538F8FF
                canvas.drawCircle(swMedX[m], swMedY[m], jr * 2.15f, fillPaint)
            }
        }
    }

    /**
     * Software 3D+: Winding Cyan Moss-Rune Trail, The Origin Bioluminescent Orb, and
     * the 3D Floating Cyan Dodecagram Resonance Lattice (visible in Clean View without label clutter).
     */
    fun drawOriginOrbTrailAndDodecagramLatticeSw(
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        cleanViewMode: Boolean,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
    ) {
        if (SenviaNoaaBiomeAndWorldManager.sectorX != 0 || SenviaNoaaBiomeAndWorldManager.sectorZ != 0) return
        val reg = sim.fieldRegistry
        val tSec = sim.solver.simTimeSec
        val sanct = sim.sanctuaryArchitecture
        val activeIdx = ((sim.activeDodecagramSegment % VERTEX_COUNT) + VERTEX_COUNT) % VERTEX_COUNT
        val showLabels = !cleanViewMode || tSec <= lastLabelRevealUntilSimSec

        originWorldXZ(reg, swXZ, sim)
        val ox = swXZ[0]
        val oz = swXZ[1]
        val oGround = reg.terrainHeightAt(ox, oz)

        // A) Winding 24-node Cyan Moss-Rune Filament connecting Origin -> Pavilion
        sampleOriginToPavilionTrail(ox, oz, sanct.centerX, sanct.centerZ, swTrailX, swTrailZ)
        linePaint.style = Paint.Style.STROKE
        fillPaint.shader = null
        var prevVis = false
        var prevX = 0f
        var prevY = 0f
        for (i in 0 until TRAIL_NODE_COUNT) {
            val u = i.toFloat() / (TRAIL_NODE_COUNT - 1).toFloat()
            val ny = reg.terrainHeightAt(swTrailX[i], swTrailZ[i]) + 0.032f
            projector(swTrailX[i], ny, swTrailZ[i], swP0)
            val vis = swP0[3] > 0.22f && !GroveSceneDepthBuffer.isOccluded(swP0[0], swP0[1], swP0[3], 0.28f)
            if (vis) {
                val distPulse = kotlin.math.abs(u - originPulseWave01)
                val pulseBoost = exp(-(distPulse * distPulse) / 0.018f) * (if (originPulseActive) 1.0f else 0.55f)
                val glowA = (90 + (155 * pulseBoost)).toInt().coerceIn(60, 248)
                if (prevVis) {
                    linePaint.color = Color.argb((glowA * 0.65f).toInt(), 56, 232, 248)
                    linePaint.strokeWidth = (1.15f + 1.4f * pulseBoost) * d
                    canvas.drawLine(prevX, prevY, swP0[0], swP0[1], linePaint)
                }
                val rMote = (1.5f + 2.6f * pulseBoost) * d * swP0[2].coerceIn(0.18f, 3.2f)
                fillPaint.color = Color.argb(glowA, if (pulseBoost > 0.45f) 225 else 72, 248, 255)
                canvas.drawCircle(swP0[0], swP0[1], rMote, fillPaint)
            }
            prevVis = vis
            prevX = swP0[0]
            prevY = swP0[1]
        }

        // B) The Origin: Mossy Stone Threshold + Concentric Ripples + Golden Spiral + Cyan Orb + Quadrivium Motes
        val bobO = 0.065f * sin(tSec * 2.15f)
        val orbY = oGround + 0.64f + bobO
        projector(ox, orbY, oz, swP0)
        if (swP0[3] > 0.22f && !GroveSceneDepthBuffer.isOccluded(swP0[0], swP0[1], swP0[3], 0.24f)) {
            val scO = swP0[2].coerceIn(0.08f, 8.0f)
            // 3 concentric ground cyan ripple rings
            for (ring in 0..2) {
                val ph = ((tSec * 0.38f + ring * 0.33f) % 1.0f)
                val rRing = 0.34f + ph * 1.12f
                val alphaR = ((1.0f - ph * 0.78f) * (135f + 85f * originResonance01)).toInt().coerceIn(32, 232)
                drawWorldHorizontalRingSw(canvas, ox, oGround + 0.03f, oz, rRing, 22, Color.argb(alphaR, 56, 248, 255), 1.45f * d, projector, linePaint)
            }
            // Logarithmic golden spiral glyph on mossy threshold stone
            var spPrevVis = false
            var spPx = 0f
            var spPy = 0f
            linePaint.color = Color.argb(185, 250, 204, 21)
            linePaint.strokeWidth = 1.25f * d
            for (s in 0..20) {
                val th = s * 0.42f + tSec * 0.22f
                val rr = 0.06f * exp(0.115f * s)
                projector(ox + cos(th) * rr, oGround + 0.036f, oz + sin(th) * rr, swP1)
                if (swP1[3] > 0.20f && spPrevVis) {
                    canvas.drawLine(spPx, spPy, swP1[0], swP1[1], linePaint)
                }
                spPrevVis = swP1[3] > 0.20f
                spPx = swP1[0]
                spPy = swP1[1]
            }
            // Vertical cyan light axis
            projector(ox, oGround + 0.04f, oz, swP1)
            if (swP1[3] > 0.20f) {
                linePaint.color = Color.argb(165, 110, 248, 255)
                linePaint.strokeWidth = 2.0f * d
                canvas.drawLine(swP1[0], swP1[1], swP0[0], swP0[1], linePaint)
            }
            // Soft multi-stop cyan bloom + pearlescent white core sphere
            val haloR = max(14f * d, 24f * d * scO * (0.95f + 0.22f * originResonance01))
            fillPaint.shader = RadialGradient(
                swP0[0], swP0[1], haloR,
                intArrayOf(0xFFF2FFFF.toInt(), 0xCC38F8FF.toInt(), 0x4410B9C8.toInt(), 0x00000000),
                floatArrayOf(0f, 0.24f, 0.58f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(swP0[0], swP0[1], haloR, fillPaint)
            fillPaint.shader = null
            // 4 orbiting Quadrivium motes (0, 1, φ, π)
            for (q in 0..3) {
                val qa = tSec * 0.85f + q * (PI.toFloat() * 0.5f)
                val qx = ox + cos(qa) * 0.34f
                val qy = orbY + sin(qa * 2.0f) * 0.11f
                val qz = oz + sin(qa) * 0.34f
                projector(qx, qy, qz, swP2)
                if (swP2[3] > 0.20f) {
                    fillPaint.color = if ((q and 1) == 0) 0xFFFACC15.toInt() else 0xFFA5F3FC.toInt()
                    canvas.drawCircle(swP2[0], swP2[1], max(2.2f * d, 3.2f * d * swP2[2].coerceIn(0.25f, 3f)), fillPaint)
                    if (showLabels) {
                        badgePaint.color = 0xFFE6FBFF.toInt()
                        canvas.drawText(QUADRIVIUM_SYMBOLS[q], swP2[0] + 4f * d, swP2[1] - 3f * d, badgePaint)
                    }
                }
            }
            if (showLabels) {
                badgePaint.color = 0xFF38F8FF.toInt()
                canvas.drawText("✦ ORIGIN (0·1·φ·π)", swP0[0] - 48f * d, swP0[1] - haloR * 0.72f - 4f * d, badgePaint)
            }
        }

        // C) 3D Floating Cyan Dodecagram Resonance Lattice in the Southern Sanctuary Clearing
        dodecagramShrineWorldXZ(reg, swXZ2)
        val sx = swXZ2[0]
        val sz = swXZ2[1]
        val sGround = reg.terrainHeightAt(sx, sz)
        val latCy = sGround + LATTICE_CENTER_HEIGHT_M + 0.045f * sin(tSec * 1.45f)
        projector(sx, latCy, sz, swP0)
        if (swP0[3] > 0.22f && !GroveSceneDepthBuffer.isOccluded(swP0[0], swP0[1], swP0[3], 0.26f)) {
            // 3 concentric ground ripples
            for (ring in 0..2) {
                val ph = ((tSec * 0.34f + ring * 0.33f) % 1.0f)
                val rRing = 0.36f + ph * 1.18f
                val alphaR = ((1.0f - ph * 0.76f) * (120f + 95f * latticeResonance01)).toInt().coerceIn(30, 232)
                drawWorldHorizontalRingSw(canvas, sx, sGround + 0.03f, sz, rRing, 24, Color.argb(alphaR, 56, 248, 255), 1.4f * d, projector, linePaint)
            }
            // Vertical cyan light axis from mossy stone plinth up through lattice center
            projector(sx, sGround + 0.12f, sz, swP1)
            projector(sx, latCy + 0.62f, sz, swP2)
            if (swP1[3] > 0.20f && swP2[3] > 0.20f) {
                linePaint.color = Color.argb((125 + 85 * latticeResonance01).toInt().coerceIn(90, 225), 56, 248, 255)
                linePaint.strokeWidth = 2.0f * d
                canvas.drawLine(swP1[0], swP1[1], swP2[0], swP2[1], linePaint)
            }
            // Compute true 3D golden-ratio icosahedral-dodecagram star polyhedron vertices
            computeLatticeVertices3D(sx, latCy, sz, tSec, swVertX, swVertY, swVertZ)
            for (m in 0 until VERTEX_COUNT) {
                projector(swVertX[m], swVertY[m], swVertZ[m], swP3)
                swScrVis[m] = swP3[3] > 0.20f
                swScrX[m] = swP3[0]
                swScrY[m] = swP3[1]
            }
            // Subtle equatorial golden {12/5} halo ring framing the 3D volume
            drawWorldHorizontalRingSw(canvas, sx, latCy, sz, LATTICE_RADIUS_M * 1.06f, 24, Color.argb(95, 250, 204, 21), 0.95f * d, projector, linePaint)
            // 12 radial Origin-to-vertex rays meeting at the central nucleus
            linePaint.color = Color.argb(105, 165, 243, 252)
            linePaint.strokeWidth = 0.85f * d
            for (m in 0 until VERTEX_COUNT) {
                if (swScrVis[m]) {
                    canvas.drawLine(swP0[0], swP0[1], swScrX[m], swScrY[m], linePaint)
                }
            }
            // 30 outer icosahedral cage edges (teal-cyan framing the true 3D solid)
            linePaint.color = Color.argb(148, 56, 198, 224)
            linePaint.strokeWidth = 1.0f * d
            var ei = 0
            while (ei + 1 < ICO_OUTER_EDGES.size) {
                val a = ICO_OUTER_EDGES[ei]; val b = ICO_OUTER_EDGES[ei + 1]
                if (swScrVis[a] && swScrVis[b]) {
                    canvas.drawLine(swScrX[a], swScrY[a], swScrX[b], swScrY[b], linePaint)
                }
                ei += 2
            }
            // 30 internal golden-ratio 3D star chords (Great Dodecahedron / 3D Dodecagram)
            var si = 0
            while (si + 1 < ICO_STAR_CHORDS.size) {
                val a = ICO_STAR_CHORDS[si]; val b = ICO_STAR_CHORDS[si + 1]
                if (swScrVis[a] && swScrVis[b]) {
                    val isHot = (a == activeIdx || b == activeIdx)
                    linePaint.color = if (isHot) 0xFFFEF08A.toInt() else Color.argb((185 + 58 * latticeResonance01).toInt().coerceIn(155, 248), 56, 248, 255)
                    linePaint.strokeWidth = (if (isHot) 2.1f else 1.35f) * d
                    canvas.drawLine(swScrX[a], swScrY[a], swScrX[b], swScrY[b], linePaint)
                }
                si += 2
            }
            // 12 vertex spheres + central Origin nucleus
            for (m in 0 until VERTEX_COUNT) {
                if (!swScrVis[m]) continue
                val isHot = (m == activeIdx)
                val vr = (if (isHot) 4.4f else 2.6f) * d
                fillPaint.color = if (isHot) 0xFFFFF59D.toInt() else 0xFFA5F3FC.toInt()
                canvas.drawCircle(swScrX[m], swScrY[m], vr, fillPaint)
                if (isHot) {
                    fillPaint.color = 0x55FACC15
                    canvas.drawCircle(swScrX[m], swScrY[m], vr * 2.2f, fillPaint)
                }
            }
            val nRad = max(8f * d, 13f * d * swP0[2].coerceIn(0.25f, 4.0f))
            fillPaint.shader = RadialGradient(
                swP0[0], swP0[1], nRad,
                intArrayOf(0xFFFFFFFF.toInt(), 0xAA38F8FF.toInt(), 0x00000000),
                floatArrayOf(0f, 0.35f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(swP0[0], swP0[1], nRad, fillPaint)
            fillPaint.shader = null
            if (showLabels) {
                badgePaint.color = SenviaUiChrome.ACCENT_GOLD
                canvas.drawText("✡ DODECAGRAM • ${virtueTitle(activeIdx)}", swP0[0] - 58f * d, swP0[1] - 34f * d, badgePaint)
            }
        }
    }

    /**
     * OpenGL ES 2.0: Emits the Pavilion floor {12/5} + {12/4} Dodecagram Sanctuary Medallion directly onto yFloor.
     */
    fun emitPavilionDodecagramMedallionGl(
        centerX: Float,
        yFloor: Float,
        centerZ: Float,
        activeSegment: Int,
        simTimeSec: Float,
        setMaterial: (matId: Float, rough: Float, emissive: Float, normStr: Float) -> Unit,
        emitQuad: (Boolean, Float, Float, Float, Int, Float, Float, Float, Int, Float, Float, Float, Int, Float, Float, Float, Int) -> Unit,
        emitEllipsoid: (Boolean, Float, Float, Float, Float, Float, Float, Int, Int, Int) -> Unit,
        emitPoint: (Float, Float, Float, Int, Float) -> Unit,
    ) {
        val activeIdx = ((activeSegment % VERTEX_COUNT) + VERTEX_COUNT) % VERTEX_COUNT
        val pulse = 0.85f + 0.15f * sin(simTimeSec * 2.8f)

        // 1) Obsidian-slate & deep-teal inlaid seal disc sitting cleanly above yFloor (zero Z-fighting)
        val yDisc = yFloor + 0.012f
        val yInlay = yFloor + 0.017f
        val yNode = yFloor + 0.022f
        setMaterial(3.0f, 0.42f, 0.06f, 0.35f)
        for (m in 0 until VERTEX_COUNT) {
            val a0 = m * (TWO_PI_F / VERTEX_COUNT.toFloat())
            val a1 = (m + 1) * (TWO_PI_F / VERTEX_COUNT.toFloat())
            val c0 = cos(a0); val s0 = sin(a0)
            val c1 = cos(a1); val s1 = sin(a1)
            val segCol = if (m % 2 == 0) 0xFF0A1E26.toInt() else 0xFF134852.toInt()
            emitQuad(
                true,
                centerX + c0 * 0.56f, yDisc, centerZ + s0 * 0.56f, segCol,
                centerX + c1 * 0.56f, yDisc, centerZ + s1 * 0.56f, segCol,
                centerX + c1 * PAVILION_MEDALLION_RADIUS_M, yDisc, centerZ + s1 * PAVILION_MEDALLION_RADIUS_M, segCol,
                centerX + c0 * PAVILION_MEDALLION_RADIUS_M, yDisc, centerZ + s0 * PAVILION_MEDALLION_RADIUS_M, segCol,
            )
        }

        // 2) Double burnished-gold border rings & inner Quadrivium cyan ring
        setMaterial(5.0f, 0.24f, 0.85f, 0.10f)
        emitFlatRingGl(centerX, yInlay, centerZ, 1.53f, 1.57f, 24, 0xFFD9AE52.toInt(), true, emitQuad)
        emitFlatRingGl(centerX, yInlay, centerZ, 1.40f, 1.43f, 24, 0xFFE6C165.toInt(), true, emitQuad)
        emitFlatRingGl(centerX, yInlay + 0.002f, centerZ, 0.625f, 0.655f, 24, 0xFF38F8FF.toInt(), false, emitQuad)

        // 3) {12/4} inner harmonic compound chords & {12/5} star-polygon Dodecagram strips
        for (m in 0 until VERTEX_COUNT) {
            val a0 = m * (TWO_PI_F / VERTEX_COUNT.toFloat()) - (PI.toFloat() * 0.5f)
            val a4 = starChordTarget(m, STAR_STEP_INNER_HEX) * (TWO_PI_F / VERTEX_COUNT.toFloat()) - (PI.toFloat() * 0.5f)
            emitFlatChordStripGl(
                centerX + cos(a0) * 1.04f, centerZ + sin(a0) * 1.04f,
                centerX + cos(a4) * 1.04f, centerZ + sin(a4) * 1.04f,
                yInlay, 0.015f, 0xFFE0B85C.toInt(), true, emitQuad,
            )
            val tgt = starChordTarget(m, STAR_STEP_DODECAGRAM)
            val a5 = tgt * (TWO_PI_F / VERTEX_COUNT.toFloat()) - (PI.toFloat() * 0.5f)
            val isHot = (m == activeIdx || tgt == activeIdx)
            emitFlatChordStripGl(
                centerX + cos(a0) * 1.38f, centerZ + sin(a0) * 1.38f,
                centerX + cos(a5) * 1.38f, centerZ + sin(a5) * 1.38f,
                yInlay + if (isHot) 0.003f else 0.001f,
                if (isHot) 0.026f else 0.019f,
                if (isHot) 0xFF38F8FF.toInt() else 0xFFF4C95D.toInt(),
                true, emitQuad,
            )
        }

        // 4) 12 emissive vertex nodes
        setMaterial(5.0f, 0.22f, 1.45f, 0.0f)
        for (m in 0 until VERTEX_COUNT) {
            val a = m * (TWO_PI_F / VERTEX_COUNT.toFloat()) - (PI.toFloat() * 0.5f)
            val vx = centerX + cos(a) * 1.38f
            val vz = centerZ + sin(a) * 1.38f
            val isHot = (m == activeIdx)
            val nr = if (isHot) 0.056f * pulse else 0.036f
            val nc = if (isHot) 0xFF38F8FF.toInt() else 0xFFFACC15.toInt()
            emitEllipsoid(true, vx, yNode, vz, nr, 0.018f, nr, nc, 6, 3)
            if (isHot) {
                emitPoint(vx, yNode + 0.06f, vz, 0xEE38F8FF.toInt(), 9.0f)
            }
        }
    }

    /**
     * OpenGL ES 2.0: Emits the 24-node cyan moss-rune trail, The Origin orb, and the 3D Floating
     * Cyan Dodecagram Resonance Lattice with full visual parity to Software 3D+.
     */
    fun emitOriginOrbTrailAndDodecagramLatticeGl(
        sim: SanctuaryGroveSimulation,
        tSec: Float,
        setMaterial: (matId: Float, rough: Float, emissive: Float, normStr: Float) -> Unit,
        emitQuad: (Boolean, Float, Float, Float, Int, Float, Float, Float, Int, Float, Float, Float, Int, Float, Float, Float, Int) -> Unit,
        emitPrism: (Boolean, Float, Float, Float, Float, Float, Float, Float, Float, Int) -> Unit,
        emitEllipsoid: (Boolean, Float, Float, Float, Float, Float, Float, Int, Int, Int) -> Unit,
        emitPoint: (Float, Float, Float, Int, Float) -> Unit,
    ) {
        if (SenviaNoaaBiomeAndWorldManager.sectorX != 0 || SenviaNoaaBiomeAndWorldManager.sectorZ != 0) return
        val reg = sim.fieldRegistry
        val sanct = sim.sanctuaryArchitecture
        val activeIdx = ((sim.activeDodecagramSegment % VERTEX_COUNT) + VERTEX_COUNT) % VERTEX_COUNT

        originWorldXZ(reg, glXZ, sim)
        val ox = glXZ[0]
        val oz = glXZ[1]
        val oGround = reg.terrainHeightAt(ox, oz)

        // 1) Winding 24-node glowing cyan moss-rune filament
        setMaterial(5.0f, 0.20f, 1.55f, 0.0f)
        sampleOriginToPavilionTrail(ox, oz, sanct.centerX, sanct.centerZ, glTrailX, glTrailZ)
        for (i in 0 until TRAIL_NODE_COUNT) {
            val u = i.toFloat() / (TRAIL_NODE_COUNT - 1).toFloat()
            val ny = reg.terrainHeightAt(glTrailX[i], glTrailZ[i]) + 0.036f
            val distPulse = kotlin.math.abs(u - originPulseWave01)
            val pulseBoost = exp(-(distPulse * distPulse) / 0.018f) * (if (originPulseActive) 1.0f else 0.55f)
            val col = Color.argb((120 + 130 * pulseBoost).toInt().coerceIn(80, 250), (56 + 170 * pulseBoost).toInt().coerceAtMost(255), 248, 255)
            emitPoint(glTrailX[i], ny + 0.04f, glTrailZ[i], col, 4.2f + 4.8f * pulseBoost)
            if (i > 0) {
                val py = reg.terrainHeightAt(glTrailX[i - 1], glTrailZ[i - 1]) + 0.036f
                emitPrism(false, glTrailX[i - 1], py, glTrailZ[i - 1], glTrailX[i], ny, glTrailZ[i], 0.014f + 0.010f * pulseBoost, 0.014f + 0.010f * pulseBoost, col)
            }
        }

        // 2) The Origin: mossy stone base ring + 3 concentric cyan ripples + vertical axis + orb + 4 Quadrivium motes
        setMaterial(3.0f, 0.78f, 0.0f, 0.70f)
        emitEllipsoid(true, ox, oGround + 0.04f, oz, 0.48f, 0.08f, 0.48f, 0xFF3A4F4B.toInt(), 10, 3)
        setMaterial(5.0f, 0.20f, 1.65f, 0.0f)
        for (ring in 0..2) {
            val ph = ((tSec * 0.38f + ring * 0.33f) % 1.0f)
            val rIn = 0.34f + ph * 1.12f
            val al = ((1.0f - ph * 0.78f) * (135f + 85f * originResonance01)).toInt().coerceIn(32, 225)
            emitFlatRingGl(ox, oGround + 0.038f, oz, rIn, rIn + 0.032f, 20, Color.argb(al, 56, 248, 255), false, emitQuad)
        }
        val bobO = 0.065f * sin(tSec * 2.15f)
        val orbY = oGround + 0.64f + bobO
        emitPrism(false, ox, oGround + 0.05f, oz, ox, orbY, oz, 0.016f, 0.012f, 0xB85CEEFF.toInt())
        emitEllipsoid(true, ox, orbY, oz, 0.135f, 0.135f, 0.135f, 0xFFF2FFFF.toInt(), 10, 5)
        setMaterial(7.0f, 0.50f, 1.0f, 0.0f)
        emitEllipsoid(false, ox, orbY, oz, 0.30f, 0.30f, 0.30f, 0x6638F8FF, 10, 5)
        emitEllipsoid(false, ox, orbY, oz, 0.54f, 0.54f, 0.54f, 0x2622D3EE, 10, 4)
        setMaterial(5.0f, 0.20f, 1.70f, 0.0f)
        emitPoint(ox, orbY, oz, 0xFFE6FFFF.toInt(), 10.5f)
        for (q in 0..3) {
            val qa = tSec * 0.85f + q * (PI.toFloat() * 0.5f)
            val qc = if ((q and 1) == 0) 0xFFFACC15.toInt() else 0xFFA5F3FC.toInt()
            emitEllipsoid(true, ox + cos(qa) * 0.34f, orbY + sin(qa * 2.0f) * 0.11f, oz + sin(qa) * 0.34f, 0.028f, 0.028f, 0.028f, qc, 5, 3)
        }

        // 3) 3D Floating Cyan Dodecagram Resonance Lattice
        dodecagramShrineWorldXZ(reg, glXZ2)
        val sx = glXZ2[0]
        val sz = glXZ2[1]
        val sGround = reg.terrainHeightAt(sx, sz)
        val latCy = sGround + LATTICE_CENTER_HEIGHT_M + 0.045f * sin(tSec * 1.45f)

        setMaterial(3.0f, 0.80f, 0.0f, 0.72f)
        emitEllipsoid(true, sx, sGround + 0.08f, sz, 0.58f, 0.12f, 0.58f, 0xFF3E4C54.toInt(), 10, 3)
        setMaterial(5.0f, 0.20f, 1.60f, 0.0f)
        for (ring in 0..2) {
            val ph = ((tSec * 0.34f + ring * 0.33f) % 1.0f)
            val rIn = 0.36f + ph * 1.18f
            val al = ((1.0f - ph * 0.76f) * (120f + 95f * latticeResonance01)).toInt().coerceIn(30, 225)
            emitFlatRingGl(sx, sGround + 0.036f, sz, rIn, rIn + 0.030f, 22, Color.argb(al, 56, 248, 255), false, emitQuad)
        }
        emitPrism(false, sx, sGround + 0.12f, sz, sx, latCy + LATTICE_RADIUS_M * 0.92f, sz, 0.015f, 0.011f, 0xAA38F8FF.toInt())
        // Equatorial golden {12/5} halo ring framing the true 3D star polyhedron
        emitFlatRingGl(sx, latCy, sz, LATTICE_RADIUS_M * 1.04f, LATTICE_RADIUS_M * 1.07f, 24, 0x99FACC15.toInt(), false, emitQuad)
        computeLatticeVertices3D(sx, latCy, sz, tSec, glVertX, glVertY, glVertZ)
        // 30 outer icosahedral cage edges (teal-cyan polyhedral hull)
        var glOe = 0
        while (glOe + 1 < ICO_OUTER_EDGES.size) {
            val a = ICO_OUTER_EDGES[glOe]; val b = ICO_OUTER_EDGES[glOe + 1]
            emitPrism(false, glVertX[a], glVertY[a], glVertZ[a], glVertX[b], glVertY[b], glVertZ[b], 0.0075f, 0.0075f, 0x9938C8E0.toInt())
            glOe += 2
        }
        // 30 internal golden-ratio 3D star chords (Great Dodecahedron / 3D Dodecagram)
        var glSc = 0
        while (glSc + 1 < ICO_STAR_CHORDS.size) {
            val a = ICO_STAR_CHORDS[glSc]; val b = ICO_STAR_CHORDS[glSc + 1]
            val isHot = (a == activeIdx || b == activeIdx)
            emitPrism(
                false, glVertX[a], glVertY[a], glVertZ[a], glVertX[b], glVertY[b], glVertZ[b],
                if (isHot) 0.015f else 0.011f, if (isHot) 0.015f else 0.011f,
                if (isHot) 0xFFFEF08A.toInt() else 0xDD38F8FF.toInt(),
            )
            glSc += 2
        }
        // 12 radial Origin rays & 12 true 3D vertex spheres
        for (m in 0 until VERTEX_COUNT) {
            val isHot = (m == activeIdx)
            emitPrism(false, sx, latCy, sz, glVertX[m], glVertY[m], glVertZ[m], 0.0055f, 0.0045f, 0x77A5F3FC)
            emitEllipsoid(
                true, glVertX[m], glVertY[m], glVertZ[m],
                if (isHot) 0.048f else 0.030f, if (isHot) 0.048f else 0.030f, if (isHot) 0.048f else 0.030f,
                if (isHot) 0xFFFFF59D.toInt() else 0xFFA5F3FC.toInt(), 6, 3,
            )
        }
        emitEllipsoid(true, sx, latCy, sz, 0.082f, 0.082f, 0.082f, 0xFFFFFFFF.toInt(), 8, 4)
        emitPoint(sx, latCy, sz, 0xEE38F8FF.toInt(), 9.5f)
    }

    /**
     * Software 3D+: Oct 30 droplet_simulation damped 3-ring wave packet & 6-bead micro-splash crown.
     */
    fun drawDropletCrownImpactSw(
        canvas: Canvas,
        sx: Float,
        sy: Float,
        rippleAge: Float,
        projScale: Float,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val baseR = GroveObjectProcessPipeline.metricWorldToScreenPx(rippleAge * 0.25f, projScale, d).coerceIn(2.0f * d, 48f * d)
        val env = (1.0f - (rippleAge / 2.4f)).coerceIn(0f, 1f)
        for (ring in 0..2) {
            val rFactor = 1.0f - ring * 0.28f
            val rPx = baseR * rFactor
            val waveMod = 0.72f + 0.28f * sin(rippleAge * 14.0f - ring * 2.1f)
            val alpha = (env * exp(-ring * 0.38f) * waveMod * 172f).toInt().coerceIn(8, 195)
            linePaint.color = if (ring == 1) Color.argb(alpha, 240, 204, 118) else Color.argb(alpha, 128, 222, 234)
            linePaint.strokeWidth = max(0.75f, (1.35f - ring * 0.25f) * d)
            canvas.drawOval(sx - rPx, sy - rPx * 0.55f, sx + rPx, sy + rPx * 0.55f, linePaint)
        }
        if (rippleAge < 0.42f) {
            val crownT = rippleAge / 0.42f
            val crownLift = sin(crownT * PI.toFloat()) * 14f * d * projScale.coerceIn(0.35f, 1.8f)
            val beadA = ((1.0f - crownT) * 215f).toInt().coerceIn(18, 220)
            fillPaint.color = Color.argb(beadA, 224, 247, 250)
            for (b in 0 until 6) {
                val ang = b * (TWO_PI_F / 6.0f) + 0.25f
                val bx = sx + cos(ang) * baseR * 0.68f
                val by = sy - crownLift + sin(ang) * baseR * 0.24f
                canvas.drawCircle(bx, by, max(0.9f, 1.6f * d), fillPaint)
            }
        }
    }

    /** Public sampler exposing the true 3D icosahedral-dodecagram vertex cloud (for unit tests & tools). */
    fun sample3dDodecagramVertices(
        tSec: Float,
        outX: FloatArray,
        outY: FloatArray,
        outZ: FloatArray,
    ) = computeLatticeVertices3D(0f, 0f, 0f, tSec, outX, outY, outZ)

    private fun computeLatticeVertices3D(
        cx: Float,
        cy: Float,
        cz: Float,
        tSec: Float,
        outX: FloatArray,
        outY: FloatArray,
        outZ: FloatArray,
    ) {
        val yaw = tSec * 0.30f
        val pitch = 0.34f + 0.14f * sin(tSec * 0.42f)
        val cY = cos(yaw); val sY = sin(yaw)
        val cP = cos(pitch); val sP = sin(pitch)
        for (m in 0 until VERTEX_COUNT) {
            val bx = ICO_BASE_X[m] * LATTICE_RADIUS_M
            val by = ICO_BASE_Y[m] * LATTICE_RADIUS_M
            val bz = ICO_BASE_Z[m] * LATTICE_RADIUS_M
            val ry = by * cP - bz * sP
            val rz = by * sP + bz * cP
            outX[m] = cx + bx * cY + rz * sY
            outY[m] = cy + ry
            outZ[m] = cz - bx * sY + rz * cY
        }
    }

    private fun drawWorldHorizontalRingSw(
        canvas: Canvas,
        cx: Float,
        y: Float,
        cz: Float,
        radius: Float,
        segs: Int,
        colorArgb: Int,
        strokeWidthPx: Float,
        projector: GroveProjector,
        linePaint: Paint,
    ) {
        linePaint.color = colorArgb
        linePaint.strokeWidth = strokeWidthPx
        var prevVis = false
        var px = 0f
        var py = 0f
        for (i in 0..segs) {
            val a = (i.toFloat() / segs.toFloat()) * TWO_PI_F
            projector(cx + cos(a) * radius, y, cz + sin(a) * radius, swP3)
            val vis = swP3[3] > 0.12f
            if (i > 0 && vis && prevVis) {
                canvas.drawLine(px, py, swP3[0], swP3[1], linePaint)
            }
            prevVis = vis
            px = swP3[0]
            py = swP3[1]
        }
    }

    private fun emitFlatRingGl(
        cx: Float,
        y: Float,
        cz: Float,
        rIn: Float,
        rOut: Float,
        segs: Int,
        col: Int,
        opaque: Boolean,
        emitQuad: (Boolean, Float, Float, Float, Int, Float, Float, Float, Int, Float, Float, Float, Int, Float, Float, Float, Int) -> Unit,
    ) {
        for (i in 0 until segs) {
            val a0 = (i.toFloat() / segs.toFloat()) * TWO_PI_F
            val a1 = ((i + 1).toFloat() / segs.toFloat()) * TWO_PI_F
            val c0 = cos(a0); val s0 = sin(a0)
            val c1 = cos(a1); val s1 = sin(a1)
            emitQuad(
                opaque,
                cx + c0 * rIn, y, cz + s0 * rIn, col,
                cx + c1 * rIn, y, cz + s1 * rIn, col,
                cx + c1 * rOut, y, cz + s1 * rOut, col,
                cx + c0 * rOut, y, cz + s0 * rOut, col,
            )
        }
    }

    private fun emitFlatChordStripGl(
        x0: Float,
        z0: Float,
        x1: Float,
        z1: Float,
        y: Float,
        halfWidth: Float,
        col: Int,
        opaque: Boolean,
        emitQuad: (Boolean, Float, Float, Float, Int, Float, Float, Float, Int, Float, Float, Float, Int, Float, Float, Float, Int) -> Unit,
    ) {
        val dx = x1 - x0
        val dz = z1 - z0
        val len = hypot(dx, dz).coerceAtLeast(1.0e-4f)
        val px = (-dz / len) * halfWidth
        val pz = (dx / len) * halfWidth
        emitQuad(
            opaque,
            x0 - px, y, z0 - pz, col,
            x1 - px, y, z1 - pz, col,
            x1 + px, y, z1 + pz, col,
            x0 + px, y, z0 + pz, col,
        )
    }

    /**
     * Builds the proximity telemetry snapshot JSON for ADB zero-screenshot diagnostics.
     */
    fun statusSummaryJson(sim: SanctuaryGroveSimulation): String {
        val reg = sim.fieldRegistry
        originWorldXZ(reg, swXZ, sim)
        dodecagramShrineWorldXZ(reg, swXZ2)
        val activeIdx = ((sim.activeDodecagramSegment % VERTEX_COUNT) + VERTEX_COUNT) % VERTEX_COUNT
        return String.format(
            java.util.Locale.US,
            "{\"originXZ\":[%.2f,%.2f],\"dodecagramXZ\":[%.2f,%.2f],\"activeSegment\":%d,\"activeVirtue\":\"%s\",\"originPulse01\":%.3f,\"latticeResonance01\":%.3f}",
            swXZ[0], swXZ[1], swXZ2[0], swXZ2[1], activeIdx, virtueTitle(activeIdx), originPulseWave01, latticeResonance01,
        )
    }
}
