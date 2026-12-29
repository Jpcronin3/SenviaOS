package com.senvia.workspace.grove

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class WalkableStairFlight(
    val id: String,
    val centerX: Float,
    val centerZ: Float,
    val axisIsZ: Boolean,
    val startCoord: Float,
    val endCoord: Float,
    val startY: Float,
    val endY: Float,
    val halfWidthM: Float,
    val stepCount: Int,
    val hasRailings: Boolean = true,
    val treadArgb: Int = 0xFF8D7B68.toInt(),
    val riserArgb: Int = 0xFF6B5B4B.toInt(),
    val railArgb: Int = 0xFF5A402A.toInt(),
)

data class WalkableTerraceDeck(
    val id: String,
    val minX: Float,
    val maxX: Float,
    val minZ: Float,
    val maxZ: Float,
    val deckY: Float,
    val hasNorthRail: Boolean = false,
    val hasSouthRail: Boolean = false,
    val hasEastRail: Boolean = false,
    val hasWestRail: Boolean = false,
    val deckArgb: Int = 0xFF7B5E42.toInt(),
    val railArgb: Int = 0xFF5A402A.toInt(),
)

/**
 * Modeled 3D Walkable Stairs & Elevated Terraces, Multi-Layered OpenGL Conifer Sub-Branches
 * & Needle Fascicles, and Visible Perched / Gliding Barred Owl (`Strix varia`) & Barn Owl (`Tyto alba`).
 */
object GroveWalkableStairsAndPerchedOwl {
    const val MAX_STEP_UP_M = 0.48f

    @Volatile var lastOwlCallTreeX: Float = 0f
    @Volatile var lastOwlCallTreeY: Float = 0f
    @Volatile var lastOwlCallTreeZ: Float = 0f
    @Volatile var lastOwlHootAtMs: Long = 0L
    @Volatile var lastStairClimbedId: String = ""

    private val swProjA = FloatArray(4)
    private val swProjB = FloatArray(4)
    private val swProjC = FloatArray(4)
    private val swProjD = FloatArray(4)
    private val swPath = Path()

    /**
     * Collects all active walkable staircases and elevated terrace decks for the current biome & sector.
     */
    fun collectActiveStairsAndTerraces(sim: SanctuaryGroveSimulation): Pair<List<WalkableStairFlight>, List<WalkableTerraceDeck>> {
        val reg = sim.fieldRegistry
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val activeBiome = SenviaNoaaBiomeAndWorldManager.activeBiome
        val stairs = ArrayList<WalkableStairFlight>(12)
        val decks = ArrayList<WalkableTerraceDeck>(6)

        // 1) Sanctuary Pavilion — 4 cardinal stone stair flights rising cleanly onto the +0.36m octagonal plinth
        val arch = sim.sanctuaryArchitecture
        val pavBaseY = arch.baseGroundY
        val pavTopY = pavBaseY + GroveSanctuaryArchitecture.FLOOR_RISE_M
        val pOuter = GroveSanctuaryArchitecture.OUTER_PLINTH_RADIUS_M
        stairs.add(WalkableStairFlight("pavilion_south", arch.centerX, arch.centerZ, true, arch.centerZ + pOuter + 1.05f, arch.centerZ + pOuter - 0.15f, reg.terrainHeightAt(arch.centerX, arch.centerZ + pOuter + 1.05f), pavTopY, 0.95f, 3, hasRailings = false, treadArgb = 0xFF9AA3B0.toInt(), riserArgb = 0xFF707A88.toInt()))
        stairs.add(WalkableStairFlight("pavilion_north", arch.centerX, arch.centerZ, true, arch.centerZ - pOuter - 1.05f, arch.centerZ - pOuter + 0.15f, reg.terrainHeightAt(arch.centerX, arch.centerZ - pOuter - 1.05f), pavTopY, 0.95f, 3, hasRailings = false, treadArgb = 0xFF9AA3B0.toInt(), riserArgb = 0xFF707A88.toInt()))
        stairs.add(WalkableStairFlight("pavilion_east", arch.centerX, arch.centerZ, false, arch.centerX + pOuter + 1.05f, arch.centerX + pOuter - 0.15f, reg.terrainHeightAt(arch.centerX + pOuter + 1.05f, arch.centerZ), pavTopY, 0.95f, 3, hasRailings = false, treadArgb = 0xFF9AA3B0.toInt(), riserArgb = 0xFF707A88.toInt()))
        stairs.add(WalkableStairFlight("pavilion_west", arch.centerX, arch.centerZ, false, arch.centerX - pOuter - 1.05f, arch.centerX - pOuter + 0.15f, reg.terrainHeightAt(arch.centerX - pOuter - 1.05f, arch.centerZ), pavTopY, 0.95f, 3, hasRailings = false, treadArgb = 0xFF9AA3B0.toInt(), riserArgb = 0xFF707A88.toInt()))

        // 2) Stone Grove Library — 3-step wide granite entrance staircase (+0.24m)
        val lib = sim.stoneGroveLibrary
        if (lib.presentInSector) {
            val zBottom = lib.centerZ + 2.40f + 0.92f
            val zTop = lib.centerZ + 2.40f - 0.08f
            stairs.add(WalkableStairFlight("stone_library_entry", lib.centerX, zBottom, true, zBottom, zTop, reg.terrainHeightAt(lib.centerX, zBottom), lib.baseGroundY + 0.24f, 1.24f, 3, hasRailings = true, treadArgb = 0xFF98A2B0.toInt(), riserArgb = 0xFF647080.toInt(), railArgb = 0xFF475569.toInt()))
        }

        // 3) Kyoto Bamboo Teahouse — 2-step hinoki wood engawa steps (+0.28m)
        val tea = sim.kyotoTeahouse
        if (tea.presentInSector) {
            val zBot = tea.centerZ + tea.halfD + 0.88f
            val zTop = tea.centerZ + tea.halfD + 0.16f
            stairs.add(WalkableStairFlight("kyoto_teahouse_engawa", tea.centerX, zBot, true, zBot, zTop, reg.terrainHeightAt(tea.centerX, zBot), tea.baseGroundY + tea.engawaFloorRiseM, 1.05f, 2, hasRailings = false, treadArgb = 0xFFAA8658.toInt(), riserArgb = 0xFF7D5D38.toInt()))
        }

        // 4) Enterable Biome Structures & World Heritage Monument porch steps (+0.22..0.56m)
        val fp = SenviaEnterableBuildingInteriors.computePlacement(reg, activeBiome)
        val porchTopZ = fp.centerZ + fp.halfD
        val porchBotZ = porchTopZ + 1.05f
        val fpSteps = ((fp.plinthRiseM / 0.14f).toInt()).coerceIn(2, 5)
        stairs.add(WalkableStairFlight("building_${fp.id}_porch", fp.centerX, porchBotZ, true, porchBotZ, porchTopZ - 0.04f, reg.terrainHeightAt(fp.centerX, porchBotZ), fp.baseGroundY + fp.plinthRiseM, fp.doorHalfWidthM.coerceIn(0.85f, 1.65f), fpSteps, hasRailings = false, treadArgb = 0xFFA29785.toInt(), riserArgb = 0xFF756B5B.toInt()))

        // 5) Canopy Overlook Timber Stairway & Elevated Balcony (+1.65m above clearing grade) — present on forested/meadow biomes
        val overlookAllowed = activeBiome != GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID &&
            activeBiome != GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW &&
            SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId == null
        if (overlookAllowed) {
            val ovX = (extX * 0.24f).coerceIn(5.0f, extX - 6.0f)
            val ovDeckMinZ = (extZ * 0.56f).coerceIn(5.0f, extZ - 11.0f)
            val ovDeckMaxZ = ovDeckMinZ + 2.35f
            val ovBaseY = reg.terrainHeightAt(ovX, ovDeckMaxZ + 2.90f)
            val ovDeckY = ovBaseY + 1.65f
            if (reg.waterDepthAt(ovX, ovDeckMinZ + 1.2f) <= 0.12f) {
                decks.add(WalkableTerraceDeck("canopy_overlook_balcony", ovX - 1.55f, ovX + 1.55f, ovDeckMinZ, ovDeckMaxZ, ovDeckY, hasNorthRail = true, hasSouthRail = false, hasEastRail = true, hasWestRail = true, deckArgb = 0xFF8C663F.toInt(), railArgb = 0xFF533920.toInt()))
                stairs.add(WalkableStairFlight("canopy_overlook_stairs", ovX, ovDeckMaxZ, true, ovDeckMaxZ + 3.00f, ovDeckMaxZ - 0.02f, ovBaseY, ovDeckY, 0.88f, 10, hasRailings = true, treadArgb = 0xFF9C764C.toInt(), riserArgb = 0xFF6B4C2D.toInt(), railArgb = 0xFF4F341B.toInt()))
            }
        }

        // 6) Tropical Jungle Pyramid — 12-step monumental climbable staircase (+2.24m) & summit terrace!
        if (activeBiome == GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID) {
            val pyrCx = extX * 0.68f
            val pyrCz = extZ * 0.34f
            val baseY = reg.terrainHeightAt(pyrCx, pyrCz)
            val topY = baseY + 4 * 0.56f
            stairs.add(WalkableStairFlight("jungle_pyramid_stairs", pyrCx, pyrCz + 4.90f, true, pyrCz + 4.90f, pyrCz + 1.05f, baseY, topY, 0.92f, 12, hasRailings = true, treadArgb = 0xFFB0A895.toInt(), riserArgb = 0xFF7D7868.toInt(), railArgb = 0xFF5E5A4C.toInt()))
            decks.add(WalkableTerraceDeck("jungle_pyramid_summit", pyrCx - 1.25f, pyrCx + 1.25f, pyrCz - 1.25f, pyrCz + 1.25f, topY, hasNorthRail = true, hasSouthRail = false, hasEastRail = true, hasWestRail = true, deckArgb = 0xFFAFA996.toInt(), railArgb = 0xFF6B6556.toInt()))
        }

        return stairs to decks
    }

    /** Sample elevation along a single flight if `(wx, wz)` lies inside its footprint. */
    fun stairElevationAt(flight: WalkableStairFlight, wx: Float, wz: Float): Float? {
        val cMin = min(flight.startCoord, flight.endCoord)
        val cMax = max(flight.startCoord, flight.endCoord)
        val span = (cMax - cMin).coerceAtLeast(0.05f)
        val coord: Float
        val crossOff: Float
        if (flight.axisIsZ) {
            coord = wz
            crossOff = abs(wx - flight.centerX)
        } else {
            coord = wx
            crossOff = abs(wz - flight.centerZ)
        }
        if (crossOff > flight.halfWidthM + 0.14f || coord < cMin - 0.12f || coord > cMax + 0.12f) return null
        val t = ((coord - flight.startCoord) / (flight.endCoord - flight.startCoord)).coerceIn(0f, 1f)
        val quantized = (t * flight.stepCount.toFloat()).coerceIn(0f, flight.stepCount.toFloat()) / flight.stepCount.toFloat()
        // Blend 65% continuous ramp + 35% discrete tread height so feet visibly climb treads without jitter
        val blended = t * 0.65f + quantized * 0.35f
        return flight.startY + (flight.endY - flight.startY) * blended
    }

    /**
     * Unified elevation resolver combining base terrain, Sanctuary/Library/Teahouse plinths,
     * enterable building floors, modeled stair flights, and elevated balcony/pyramid decks.
     */
    fun resolveUnifiedWalkableElevationAt(
        sim: SanctuaryGroveSimulation,
        wx: Float,
        wz: Float,
        currentY: Float,
        baseStructY: Float,
    ): Float {
        var bestY = baseStructY
        val (stairs, decks) = collectActiveStairsAndTerraces(sim)
        for (deck in decks) {
            if (wx in (deck.minX - 0.10f)..(deck.maxX + 0.10f) && wz in (deck.minZ - 0.10f)..(deck.maxZ + 0.10f)) {
                if (deck.deckY <= currentY + MAX_STEP_UP_M + 0.30f || abs(deck.deckY - currentY) < 0.90f) {
                    if (deck.deckY > bestY) {
                        bestY = deck.deckY
                        lastStairClimbedId = deck.id
                    }
                }
            }
        }
        for (fl in stairs) {
            val sy = stairElevationAt(fl, wx, wz) ?: continue
            if (sy <= currentY + MAX_STEP_UP_M + 0.25f) {
                if (sy > bestY) {
                    bestY = sy
                    lastStairClimbedId = fl.id
                }
            }
        }
        return bestY
    }

    /**
     * Prevents Steward from walking sideways off elevated stair flights/balconies (`drop > 0.55m`)
     * while preserving clean front/bottom entry and exit.
     */
    fun resolveStairAndBalconyParapets(sim: SanctuaryGroveSimulation, stR: Float): Boolean {
        val st = sim.steward
        val (stairs, decks) = collectActiveStairsAndTerraces(sim)
        var hit = false
        for (deck in decks) {
            if (st.y >= deck.deckY - 0.45f) {
                val insideX = st.x in (deck.minX - 0.15f)..(deck.maxX + 0.15f)
                val insideZ = st.z in (deck.minZ - 0.15f)..(deck.maxZ + 0.15f)
                if (insideX && insideZ) {
                    if (deck.hasNorthRail && st.z < deck.minZ + stR) { st.z = deck.minZ + stR; if (st.vz < 0f) st.vz = 0f; hit = true }
                    if (deck.hasSouthRail && st.z > deck.maxZ - stR) { st.z = deck.maxZ - stR; if (st.vz > 0f) st.vz = 0f; hit = true }
                    if (deck.hasWestRail && st.x < deck.minX + stR) { st.x = deck.minX + stR; if (st.vx < 0f) st.vx = 0f; hit = true }
                    if (deck.hasEastRail && st.x > deck.maxX - stR) { st.x = deck.maxX - stR; if (st.vx > 0f) st.vx = 0f; hit = true }
                }
            }
        }
        for (fl in stairs) {
            if (!fl.hasRailings) continue
            val cMin = min(fl.startCoord, fl.endCoord)
            val cMax = max(fl.startCoord, fl.endCoord)
            val coord = if (fl.axisIsZ) st.z else st.x
            if (coord !in (cMin + 0.08f)..(cMax - 0.08f)) continue
            val signedOff = if (fl.axisIsZ) (st.x - fl.centerX) else (st.z - fl.centerZ)
            val crossOff = abs(signedOff)
            val t = ((coord - fl.startCoord) / (fl.endCoord - fl.startCoord)).coerceIn(0f, 1f)
            val stairY = fl.startY + (fl.endY - fl.startY) * t
            val sideSign = if (signedOff >= 0f) 1f else -1f
            if (stairY - fl.startY > 0.35f && abs(st.y - stairY) <= MAX_STEP_UP_M + 0.35f) {
                val maxIn = (fl.halfWidthM - stR * 0.5f).coerceAtLeast(0.25f)
                if (crossOff > maxIn) {
                    if (fl.axisIsZ) {
                        st.x = fl.centerX + sideSign * maxIn
                        if (sideSign * st.vx > 0f) st.vx = 0f
                    } else {
                        st.z = fl.centerZ + sideSign * maxIn
                        if (sideSign * st.vz > 0f) st.vz = 0f
                    }
                    hit = true
                }
            } else if (stairY > st.y + MAX_STEP_UP_M + 0.25f && crossOff < fl.halfWidthM + stR) {
                val pushOut = fl.halfWidthM + stR
                if (fl.axisIsZ) {
                    st.x = fl.centerX + sideSign * pushOut
                    if (sideSign * st.vx < 0f) st.vx = 0f
                } else {
                    st.z = fl.centerZ + sideSign * pushOut
                    if (sideSign * st.vz < 0f) st.vz = 0f
                }
                hit = true
            }
        }
        return hit
    }

    /** Emits 3D geometry for all active staircases, stringers, balcony decks, support posts & railings in OpenGL ES 2.0. */
    fun emitStairsAndTerracesGl(
        sim: SanctuaryGroveSimulation,
        emitBox: (Boolean, Float, Float, Float, Float, Float, Float, Int) -> Unit,
        emitPrism: (Boolean, Float, Float, Float, Float, Float, Float, Float, Float, Int) -> Unit,
    ) {
        val reg = sim.fieldRegistry
        val (stairs, decks) = collectActiveStairsAndTerraces(sim)
        for (deck in decks) {
            val cx = 0.5f * (deck.minX + deck.maxX)
            val cz = 0.5f * (deck.minZ + deck.maxZ)
            val hx = 0.5f * (deck.maxX - deck.minX)
            val hz = 0.5f * (deck.maxZ - deck.minZ)
            emitBox(true, cx, deck.deckY - 0.08f, cz, hx, 0.08f, hz, deck.deckArgb)
            if (deck.id == "canopy_overlook_balcony") {
                val corners = arrayOf(deck.minX + 0.14f to deck.minZ + 0.14f, deck.maxX - 0.14f to deck.minZ + 0.14f, deck.minX + 0.14f to deck.maxZ - 0.14f, deck.maxX - 0.14f to deck.maxZ - 0.14f)
                for ((px, pz) in corners) {
                    val gy = reg.terrainHeightAt(px, pz) - 0.25f
                    emitPrism(true, px, gy, pz, px, deck.deckY, pz, 0.09f, 0.08f, deck.railArgb)
                }
            }
            val railH = 0.92f
            if (deck.hasNorthRail) {
                emitPrism(true, deck.minX + 0.08f, deck.deckY + railH, deck.minZ + 0.08f, deck.maxX - 0.08f, deck.deckY + railH, deck.minZ + 0.08f, 0.04f, 0.04f, deck.railArgb)
                for (i in 0..3) {
                    val px = deck.minX + 0.08f + (deck.maxX - deck.minX - 0.16f) * (i / 3f)
                    emitPrism(true, px, deck.deckY, deck.minZ + 0.08f, px, deck.deckY + railH, deck.minZ + 0.08f, 0.032f, 0.028f, deck.railArgb)
                }
            }
            if (deck.hasWestRail) {
                emitPrism(true, deck.minX + 0.08f, deck.deckY + railH, deck.minZ + 0.08f, deck.minX + 0.08f, deck.deckY + railH, deck.maxZ - 0.08f, 0.04f, 0.04f, deck.railArgb)
                emitPrism(true, deck.minX + 0.08f, deck.deckY, deck.maxZ - 0.08f, deck.minX + 0.08f, deck.deckY + railH, deck.maxZ - 0.08f, 0.032f, 0.028f, deck.railArgb)
            }
            if (deck.hasEastRail) {
                emitPrism(true, deck.maxX - 0.08f, deck.deckY + railH, deck.minZ + 0.08f, deck.maxX - 0.08f, deck.deckY + railH, deck.maxZ - 0.08f, 0.04f, 0.04f, deck.railArgb)
                emitPrism(true, deck.maxX - 0.08f, deck.deckY, deck.maxZ - 0.08f, deck.maxX - 0.08f, deck.deckY + railH, deck.maxZ - 0.08f, 0.032f, 0.028f, deck.railArgb)
            }
        }
        for (fl in stairs) {
            val steps = fl.stepCount.coerceAtLeast(1)
            val span = (fl.endCoord - fl.startCoord)
            val dStep = abs(span) / steps.toFloat()
            val rise = (fl.endY - fl.startY) / steps.toFloat()
            for (s in 0 until steps) {
                val tMid = (s + 0.5f) / steps.toFloat()
                val coordMid = fl.startCoord + span * tMid
                val stepTopY = fl.startY + rise * (s + 1)
                val stepHalfH = (rise * 0.56f).coerceAtLeast(0.06f)
                val cx = if (fl.axisIsZ) fl.centerX else coordMid
                val cz = if (fl.axisIsZ) coordMid else fl.centerZ
                val hx = if (fl.axisIsZ) fl.halfWidthM else (dStep * 0.54f)
                val hz = if (fl.axisIsZ) (dStep * 0.54f) else fl.halfWidthM
                emitBox(true, cx, stepTopY - stepHalfH, cz, hx, stepHalfH, hz, if ((s and 1) == 0) fl.treadArgb else fl.riserArgb)
            }
            if (fl.hasRailings) {
                for (side in intArrayOf(-1, 1)) {
                    val x0 = if (fl.axisIsZ) fl.centerX + side * (fl.halfWidthM - 0.04f) else fl.startCoord
                    val z0 = if (fl.axisIsZ) fl.startCoord else fl.centerZ + side * (fl.halfWidthM - 0.04f)
                    val x1 = if (fl.axisIsZ) fl.centerX + side * (fl.halfWidthM - 0.04f) else fl.endCoord
                    val z1 = if (fl.axisIsZ) fl.endCoord else fl.centerZ + side * (fl.halfWidthM - 0.04f)
                    emitPrism(true, x0, fl.startY, z0, x0, fl.startY + 0.88f, z0, 0.036f, 0.032f, fl.railArgb)
                    emitPrism(true, x1, fl.endY, z1, x1, fl.endY + 0.88f, z1, 0.036f, 0.032f, fl.railArgb)
                    emitPrism(true, x0, fl.startY + 0.88f, z0, x1, fl.endY + 0.88f, z1, 0.036f, 0.036f, fl.railArgb)
                    emitPrism(true, x0, fl.startY + 0.04f, z0, x1, fl.endY + 0.04f, z1, 0.055f, 0.055f, fl.railArgb)
                }
            }
        }
    }

    /** Software 3D+ fallback painter for the Canopy Overlook staircase/balcony & active porch steps. */
    fun drawStairsAndTerracesSw(
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        projector: (Float, Float, Float, FloatArray) -> Unit,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val (stairs, decks) = collectActiveStairsAndTerraces(sim)
        fun drawQuad(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, cx: Float, cy: Float, cz: Float, dx: Float, dy: Float, dz: Float, argb: Int) {
            projector(ax, ay, az, swProjA); projector(bx, by, bz, swProjB); projector(cx, cy, cz, swProjC); projector(dx, dy, dz, swProjD)
            if (swProjA[3] <= 0.1f || swProjB[3] <= 0.1f || swProjC[3] <= 0.1f || swProjD[3] <= 0.1f) return
            swPath.reset(); swPath.moveTo(swProjA[0], swProjA[1]); swPath.lineTo(swProjB[0], swProjB[1]); swPath.lineTo(swProjC[0], swProjC[1]); swPath.lineTo(swProjD[0], swProjD[1]); swPath.close()
            fillPaint.style = Paint.Style.FILL; fillPaint.color = argb; canvas.drawPath(swPath, fillPaint)
            linePaint.style = Paint.Style.STROKE; linePaint.strokeWidth = 1.0f; linePaint.color = 0x5522160C; canvas.drawPath(swPath, linePaint)
        }
        for (deck in decks) {
            drawQuad(deck.minX, deck.deckY, deck.minZ, deck.maxX, deck.deckY, deck.minZ, deck.maxX, deck.deckY, deck.maxZ, deck.minX, deck.deckY, deck.maxZ, deck.deckArgb)
        }
        for (fl in stairs) {
            val steps = fl.stepCount.coerceAtLeast(1)
            val span = fl.endCoord - fl.startCoord
            val rise = (fl.endY - fl.startY) / steps.toFloat()
            for (s in 0 until steps) {
                val c0 = fl.startCoord + span * (s.toFloat() / steps)
                val c1 = fl.startCoord + span * ((s + 1).toFloat() / steps)
                val yTop = fl.startY + rise * (s + 1)
                if (fl.axisIsZ) {
                    drawQuad(fl.centerX - fl.halfWidthM, yTop, c0, fl.centerX + fl.halfWidthM, yTop, c0, fl.centerX + fl.halfWidthM, yTop, c1, fl.centerX - fl.halfWidthM, yTop, c1, fl.treadArgb)
                } else {
                    drawQuad(c0, yTop, fl.centerZ - fl.halfWidthM, c1, yTop, fl.centerZ - fl.halfWidthM, c1, yTop, fl.centerZ + fl.halfWidthM, c0, yTop, fl.centerZ + fl.halfWidthM, fl.treadArgb)
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Step 3: Multi-Layered OpenGL Pine Sub-Branches & Conifer Needle Fascicle Sprays
    // ---------------------------------------------------------------------------------------------

    /**
     * Prevents OpenGL truncation of depth-first pine segments so upper whorls and apical spire stay intact.
     * Always keeps trunk & primary/secondary/tertiary scaffold (`depth <= 3`), thins higher twigs by LOD.
     */
    fun shouldKeepTreeSegmentGl(
        depth: Int,
        segIndex: Int,
        isPine: Boolean,
        nearHero01: Float,
        midDetail01: Float,
    ): Boolean {
        if (!isPine) return true
        if (depth <= 2) return true
        if (depth == 3) return (nearHero01 > 0.05f || midDetail01 > 0.08f || (segIndex and 1) == 0)
        return if (nearHero01 > 0.12f) true else (segIndex % 2 == 0)
    }

    /**
     * Emits lateral chevron secondary/tertiary sub-branchlets and layered slender conifer needle sprays
     * (upper sunlit whorl + shaded underside whorl) keeping triangle counts lean for mobile GPUs.
     */
    fun emitPineSubBranchesAndNeedlesGl(
        seg: RenderedTreeSegment,
        segIdx: Int,
        barkCol: Int,
        leafCol: Int,
        tSec: Float,
        treeBaseGy: Float,
        cloudFrac: Float,
        nearHero01: Float,
        emitPrism: (Boolean, Float, Float, Float, Float, Float, Float, Float, Float, Int) -> Unit,
        emitTri: (Boolean, Float, Float, Float, Int, Float, Float, Float, Int, Float, Float, Float, Int) -> Unit,
    ) {
        val dx = seg.x1 - seg.x0; val dy = seg.y1 - seg.y0; val dz = seg.z1 - seg.z0
        val segLen = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.08f)
        val dirX = dx / segLen; val dirY = dy / segLen; val dirZ = dz / segLen
        val hLen = sqrt(dirX * dirX + dirZ * dirZ).coerceAtLeast(1e-4f)
        val sideX = -dirZ / hLen; val sideZ = dirX / hLen
        val heightRel = (seg.y1 - treeBaseGy).coerceAtLeast(0f)
        val wAmp = 0.012f * heightRel.coerceIn(0f, 3.8f) * (0.55f + 0.45f * cloudFrac)
        val swayX = sin(tSec * 1.42f + seg.x1 * 0.65f) * wAmp
        val swayZ = cos(tSec * 1.15f + seg.z1 * 0.60f) * wAmp * 0.72f

        val colDark = Color.argb(255, max(0, (Color.red(leafCol) * 0.68f).toInt()), max(0, (Color.green(leafCol) * 0.72f).toInt()), max(0, (Color.blue(leafCol) * 0.66f).toInt()))
        val colTip = Color.argb(255, min(255, (Color.red(leafCol) * 1.18f).toInt()), min(255, (Color.green(leafCol) * 1.20f).toInt()), min(255, (Color.blue(leafCol) * 1.05f).toInt()))

        fun emitNeedleCluster(cx: Float, cy: Float, cz: Float, rad: Float, phase: Float, needles: Int, upBias: Float) {
            val rSafe = rad.coerceIn(0.09f, 0.42f)
            for (k in 0 until needles) {
                val az = phase + k * (2f * PI.toFloat() / needles.toFloat())
                val nx = cos(az); val nz = sin(az)
                val rx = -nz; val rz = nx
                val len = rSafe * (0.85f + 0.28f * ((k + segIdx) and 1))
                val hw = len * 0.068f // Slender conifer fascicle blade (NOT broad leaf diamond!)
                val tx = cx + nx * len
                val ty = cy + len * (upBias + 0.22f * ((k % 3) - 1))
                val tz = cz + nz * len
                val bx = cx + nx * (len * 0.06f); val bz = cz + nz * (len * 0.06f)
                val bladeCol = if (upBias >= 0f) leafCol else colDark
                emitTri(true, bx + rx * hw, cy, bz + rz * hw, bladeCol, bx - rx * hw, cy, bz - rz * hw, bladeCol, tx, ty, tz, colTip)
            }
        }

        // Lateral chevron sub-branches along primary & secondary pine boughs
        if (seg.depth in 1..2 && segLen > 0.24f) {
            val pairCount = if (nearHero01 > 0.15f) 2 else 1
            for (p in 0 until pairCount) {
                val f = if (pairCount == 1) 0.60f else (0.42f + p * 0.34f)
                val ox = seg.x0 + dx * f; val oy = seg.y0 + dy * f; val oz = seg.z0 + dz * f
                val subLen = (segLen * (0.56f - p * 0.12f)).coerceIn(0.18f, 0.72f)
                for (sgn in intArrayOf(-1, 1)) {
                    val sx = (dirX * 0.68f + sideX * sgn * 0.74f) * subLen
                    val sy = (dirY * 0.45f - 0.14f) * subLen
                    val sz = (dirZ * 0.68f + sideZ * sgn * 0.74f) * subLen
                    val tx = ox + sx + swayX * 0.55f; val ty = oy + sy; val tz = oz + sz + swayZ * 0.55f
                    emitPrism(true, ox, oy, oz, tx, ty, tz, max(0.011f, seg.r1 * 0.75f), 0.008f, barkCol)
                    emitNeedleCluster(tx, ty + 0.02f, tz, subLen * 0.62f, segIdx * 1.1f + p + sgn * 0.7f, if (nearHero01 > 0.12f) 6 else 4, 0.16f)
                    emitNeedleCluster(0.55f * (ox + tx), 0.55f * (oy + ty) - 0.04f, 0.55f * (oz + tz), subLen * 0.52f, segIdx * 2.1f + p, 4, -0.22f)
                }
            }
        }
        // Layered upper sunlit + lower shaded needle whorl around distal shoot tips (keep inner depth-2 crotches airy!)
        if (seg.depth >= 3 || seg.leafClusterRadius > 0.02f) {
            val tipR = (seg.leafClusterRadius.takeIf { it > 0.04f } ?: 0.24f).coerceIn(0.12f, 0.38f)
            val nCount = if (nearHero01 > 0.12f) 7 else 5
            emitNeedleCluster(seg.x1 + swayX, seg.y1 + 0.04f, seg.z1 + swayZ, tipR * 1.12f, segIdx * 2.39996f, nCount, 0.24f)
            emitNeedleCluster(seg.x1 + swayX * 0.8f, seg.y1 - 0.05f, seg.z1 + swayZ * 0.8f, tipR * 0.96f, segIdx * 2.39996f + 0.65f, max(4, nCount - 2), -0.18f)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Step 4: Visible Perched & Gliding Barred Owl (`Strix varia`) & Barn Owl (`Tyto alba`)
    // ---------------------------------------------------------------------------------------------

    fun isOwlActiveInBiome(speciesId: String, biome: GroveBiomeEnvironment): Boolean {
        val sp = speciesId.lowercase(java.util.Locale.US)
        return when {
            sp.contains("strix_varia") -> biome == GroveBiomeEnvironment.PNW_SANCTUARY_FOREST ||
                biome == GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER ||
                biome == GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW ||
                biome == GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE ||
                biome == GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU ||
                biome == GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS ||
                biome == GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY ||
                biome == GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY ||
                biome == GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST
            sp.contains("tyto_alba") -> biome == GroveBiomeEnvironment.SONORAN_ARID_DESERT ||
                biome == GroveBiomeEnvironment.RED_ROCK_CANYON_MESA ||
                biome == GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE ||
                biome == GroveBiomeEnvironment.NILE_GIZA_LIMESTONE_PLATEAU ||
                biome == GroveBiomeEnvironment.AFRICAN_ACACIA_SAVANNA ||
                biome == GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND ||
                biome == GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE
            else -> true
        }
    }

    fun buildSanctuaryOwl(
        animalId: String,
        displayName: String,
        speciesId: String,
        primaryCoatArgb: Int,
        accentCoatArgb: Int,
        startX: Float,
        startZ: Float,
    ): AnimalStructuralGraph {
        val spec = AnimalSpeciesParameters(
            speciesId = speciesId,
            commonName = displayName,
            coatType = CoatMorphologyType.FEATHER_PLUMAGE,
            adultShoulderHeightM = 0.28f,
            adultBodyMassKg = 0.72f,
            baseWalkSpeedMps = 0.35f,
            trotOrCruiseSpeedMps = 4.6f,
            maxSprintOrFlightSpeedMps = 8.4f,
            coatInsulationConductanceWPerM2K = 1.45f,
            adultSurfaceAreaM2 = 0.22f,
            hasLoadBearingLimbs = true,
            hasAerodynamicWings = true,
            canSwim = false,
            primaryCoatArgb = primaryCoatArgb,
            accentCoatArgb = accentCoatArgb,
        )
        val phys = PhysiologyState(isEndotherm = true, targetCoreTempC = 40.0f, maxEnergyJoules = 34000.0)
        val g = AnimalStructuralGraph(animalId, displayName, spec, phys, 0.96f, startX, startZ)
        g.avianFlightState = AvianFlightActivityState.PERCHED
        g.perchIsElevated = true
        g.airborneAltitudeM = 2.65f
        g.activeTaskStage = "OWL_PERCHED_WATCH"
        g.addBone(BoneNode(0, "keel_sternum_root", StructuralNodeType.SKELETON_ROOT, -1, 0f, 1f, 0f, 0.26f, 0.095f, densityKgPerM3 = 680f))
        g.addBone(BoneNode(1, "synsacrum_tail", StructuralNodeType.VERTEBRA, 0, -0.35f, -0.85f, 0f, 0.22f, 0.055f, densityKgPerM3 = 660f))
        g.addBone(BoneNode(2, "neck_facial_disc", StructuralNodeType.BONE, 0, 0.20f, 0.95f, 0f, 0.16f, 0.088f, densityKgPerM3 = 640f))
        g.addBone(BoneNode(3, "left_wing_humerus", StructuralNodeType.BONE, 0, -0.05f, 0.10f, -1f, 0.28f, 0.026f, densityKgPerM3 = 580f, limbGroupIndex = 4))
        g.addBone(BoneNode(4, "left_wing_primaries", StructuralNodeType.APPENDAGE_TIP, 3, -0.18f, 0.04f, -1f, 0.34f, 0.020f, densityKgPerM3 = 460f, limbGroupIndex = 4))
        g.addBone(BoneNode(5, "right_wing_humerus", StructuralNodeType.BONE, 0, -0.05f, 0.10f, 1f, 0.28f, 0.026f, densityKgPerM3 = 580f, limbGroupIndex = 5))
        g.addBone(BoneNode(6, "right_wing_primaries", StructuralNodeType.APPENDAGE_TIP, 5, -0.18f, 0.04f, 1f, 0.34f, 0.020f, densityKgPerM3 = 460f, limbGroupIndex = 5))
        g.addBone(BoneNode(7, "left_tarsus_talon", StructuralNodeType.APPENDAGE_TIP, 1, 0f, -1f, -0.07f, 0.16f, 0.018f, isGroundContactTip = true, limbGroupIndex = 0))
        g.addBone(BoneNode(8, "right_tarsus_talon", StructuralNodeType.APPENDAGE_TIP, 1, 0f, -1f, 0.07f, 0.16f, 0.018f, isGroundContactTip = true, limbGroupIndex = 1))
        g.addJoint(JointNode(0, "furcula_ring", 0, 1, JointType.ELASTIC, -0.1f, 0.1f, isClosedLoopConstraint = true))
        g.addJoint(JointNode(1, "cervical_swivel", 0, 2, JointType.PIVOT, -2.1f, 2.1f))
        g.addJoint(JointNode(2, "l_wing_shoulder", 0, 3, JointType.BALL_AND_SOCKET, -0.9f, 0.9f))
        g.addJoint(JointNode(3, "l_wing_wrist", 3, 4, JointType.HINGE, -0.8f, 0.4f))
        g.addJoint(JointNode(4, "r_wing_shoulder", 0, 5, JointType.BALL_AND_SOCKET, -0.9f, 0.9f))
        g.addJoint(JointNode(5, "r_wing_wrist", 5, 6, JointType.HINGE, -0.8f, 0.4f))
        g.addJoint(JointNode(6, "l_hip_perch", 1, 7, JointType.HINGE, -0.6f, 0.6f))
        g.addJoint(JointNode(7, "r_hip_perch", 1, 8, JointType.HINGE, -0.6f, 0.6f))
        g.addEdge(3, 5, EdgeType.SYMMETRY); g.addEdge(7, 8, EdgeType.SYMMETRY)
        g.addActuator(ActuatorNode(0, "owl_pectoralis_l", ActuatorType.BRANCHING_MUSCLE_TENDON, listOf(MuscleAttachmentPoint(0, 0.5f, 0.03f)), listOf(MuscleAttachmentPoint(3, 0.4f, 0.02f)), intArrayOf(2, 3), 108f, 0.19f, 1f))
        g.addActuator(ActuatorNode(1, "owl_pectoralis_r", ActuatorType.BRANCHING_MUSCLE_TENDON, listOf(MuscleAttachmentPoint(0, 0.5f, 0.03f)), listOf(MuscleAttachmentPoint(5, 0.4f, 0.02f)), intArrayOf(4, 5), 108f, 0.19f, 1f))
        return g
    }

    /** Snaps an owl or bird onto a genuine visible lower-mid tree limb (`depth in 1..2`, `2.0..3.6 m`). */
    fun snapBirdToRealTreeLimb(
        bird: AnimalStructuralGraph,
        reg: GroveFieldRegistry,
        trees: List<TreeEntity>,
        preferredNearCenter: Boolean = false,
    ): Boolean {
        if (trees.isEmpty()) return false
        val wx = reg.worldExtentX(); val wz = reg.worldExtentZ()
        val cx = wx * 0.52f; val cz = wz * 0.44f
        var bestSeg: RenderedTreeSegment? = null
        var bestScore = Float.MAX_VALUE
        for (tree in trees) {
            val gy = reg.terrainHeightAt(tree.baseX, tree.baseZ)
            val distCenter = hypot(tree.baseX - cx, tree.baseZ - cz)
            for (seg in tree.canopySegments) {
                if (seg.depth !in 1..2) continue
                val limbY = 0.5f * (seg.y0 + seg.y1)
                val relH = limbY - gy
                if (relH < 1.95f || relH > 3.75f) continue
                val score = if (preferredNearCenter) abs(distCenter - 6.5f) + abs(relH - 2.65f) * 2.0f else abs(relH - 2.95f) + (tree.entityIndex % 5) * 0.4f
                if (score < bestScore) {
                    bestScore = score
                    bestSeg = seg
                }
            }
        }
        val chosen = bestSeg ?: return false
        val px = 0.5f * (chosen.x0 + chosen.x1)
        val py = 0.5f * (chosen.y0 + chosen.y1) + chosen.r0.coerceAtLeast(0.04f)
        val pz = 0.5f * (chosen.z0 + chosen.z1)
        bird.perchTargetX = px.coerceIn(1.6f, wx - 1.6f)
        bird.perchTargetY = py
        bird.perchTargetZ = pz.coerceIn(1.6f, wz - 1.6f)
        bird.perchIsElevated = true
        if (bird.avianFlightState == AvianFlightActivityState.PERCHED) {
            bird.rootX = bird.perchTargetX
            bird.rootZ = bird.perchTargetZ
            bird.airborneAltitudeM = (py - reg.terrainHeightAt(px, pz)).coerceAtLeast(1.8f)
            bird.rootY = py + 0.14f
        }
        lastOwlCallTreeX = bird.perchTargetX
        lastOwlCallTreeY = bird.perchTargetY
        lastOwlCallTreeZ = bird.perchTargetZ
        return true
    }

    /** Renders sculpted 3D Owl (facial disc, amber eyes, barred breast, tucked/gliding wings, head swivel). */
    fun emitOwl3DGl(
        ag: AnimalStructuralGraph,
        simTimeSec: Float,
        stewardX: Float,
        stewardZ: Float,
        emitPrism: (Boolean, Float, Float, Float, Float, Float, Float, Float, Float, Int) -> Unit,
        emitEllipsoid: (Boolean, Float, Float, Float, Float, Float, Float, Int, Int, Int) -> Unit,
        emitTri: (Boolean, Float, Float, Float, Int, Float, Float, Float, Int, Float, Float, Float, Int) -> Unit,
    ) {
        val isBarn = ag.species.speciesId.contains("tyto_alba")
        val bodyCol = if (isBarn) 0xFFD9C3A3.toInt() else 0xFF6B5B4A.toInt()
        val breastCol = if (isBarn) 0xFFF7F2E8.toInt() else 0xFFD8CEBC.toInt()
        val barCol = if (isBarn) 0xFF9C7B5A.toInt() else 0xFF3E3024.toInt()
        val discCol = if (isBarn) 0xFFFDFBF6.toInt() else 0xFF8C7A66.toInt()
        val cx = ag.rootX; val cy = ag.rootY; val cz = ag.rootZ
        val perched = (ag.avianFlightState == AvianFlightActivityState.PERCHED || ag.avianFlightState == AvianFlightActivityState.STANDING)
        val lookYaw = kotlin.math.atan2(stewardX - cx, stewardZ - cz)
        val headFx = sin(lookYaw); val headFz = cos(lookYaw)
        val headRx = cos(lookYaw); val headRz = -sin(lookYaw)
        val hootPuff = if ((System.currentTimeMillis() - lastOwlHootAtMs) < 1600L) 1.18f else 1.0f

        // Perching torso (upright when perched, horizontal streamlined when gliding)
        if (perched) {
            emitEllipsoid(true, cx, cy + 0.04f, cz, 0.145f * hootPuff, 0.245f, 0.135f * hootPuff, bodyCol, 7, 4)
            emitEllipsoid(true, cx + headFx * 0.042f, cy + 0.03f, cz + headFz * 0.042f, 0.105f * hootPuff, 0.185f, 0.085f, breastCol, 6, 3)
            // Characteristic horizontal barring bands on chest
            for (k in 0..2) {
                val by = cy - 0.05f + k * 0.075f
                emitPrism(true, cx + headFx * 0.10f - headRx * 0.075f, by, cz + headFz * 0.10f - headRz * 0.075f, cx + headFx * 0.10f + headRx * 0.075f, by, cz + headFz * 0.10f + headRz * 0.075f, 0.011f, 0.011f, barCol)
            }
            // Folded wings hugging flanks
            for (s in intArrayOf(-1, 1)) {
                emitEllipsoid(true, cx + headRx * s * 0.12f, cy + 0.02f, cz + headRz * s * 0.12f, 0.055f, 0.205f, 0.095f, barCol, 5, 3)
            }
            // Tail & zygodactyl talons gripping limb
            emitPrism(true, cx - headFx * 0.05f, cy - 0.12f, cz - headFz * 0.05f, cx - headFx * 0.14f, cy - 0.34f, cz - headFz * 0.14f, 0.068f, 0.045f, barCol)
            for (s in intArrayOf(-1, 1)) {
                emitPrism(true, cx + headRx * s * 0.055f, cy - 0.15f, cz + headRz * s * 0.055f, cx + headRx * s * 0.055f, cy - 0.26f, cz + headRz * s * 0.055f, 0.020f, 0.018f, 0xFF3A2D20.toInt())
            }
        } else {
            val flap = sin(simTimeSec * 8.5f) * 0.20f
            val fwdX = sin(ag.headingRad); val fwdZ = cos(ag.headingRad)
            val rx = cos(ag.headingRad); val rz = -sin(ag.headingRad)
            emitEllipsoid(true, cx, cy, cz, 0.14f, 0.12f, 0.22f, bodyCol, 6, 3)
            for (s in intArrayOf(-1, 1)) {
                val wx1 = cx + rx * s * 0.56f; val wy1 = cy + flap; val wz1 = cz + rz * s * 0.56f
                emitTri(true, cx + fwdX * 0.12f, cy, cz + fwdZ * 0.12f, bodyCol, cx - fwdX * 0.14f, cy, cz - fwdZ * 0.14f, barCol, wx1, wy1, wz1, breastCol)
                emitTri(true, cx + fwdX * 0.12f, cy, cz + fwdZ * 0.12f, bodyCol, wx1, wy1, wz1, breastCol, cx - fwdX * 0.14f, cy, cz - fwdZ * 0.14f, barCol)
            }
        }
        // Swiveling round head, iconic facial disc, dark/amber eyes & hooked beak
        val hy = cy + (if (perched) 0.285f else 0.08f)
        emitEllipsoid(true, cx, hy, cz, 0.125f, 0.118f, 0.120f, bodyCol, 7, 4)
        emitEllipsoid(true, cx + headFx * 0.068f, hy, cz + headFz * 0.068f, 0.098f, 0.092f, 0.055f, discCol, 6, 3)
        val eyeCol = if (isBarn) 0xFF181410.toInt() else 0xFFD99A26.toInt()
        for (s in intArrayOf(-1, 1)) {
            emitEllipsoid(true, cx + headFx * 0.115f + headRx * s * 0.042f, hy + 0.015f, cz + headFz * 0.115f + headRz * s * 0.042f, 0.022f, 0.022f, 0.018f, eyeCol, 5, 2)
        }
        emitPrism(true, cx + headFx * 0.11f, hy - 0.015f, cz + headFz * 0.11f, cx + headFx * 0.175f, hy - 0.042f, cz + headFz * 0.175f, 0.024f, 0.006f, 0xFFE6C86E.toInt())
    }
}
