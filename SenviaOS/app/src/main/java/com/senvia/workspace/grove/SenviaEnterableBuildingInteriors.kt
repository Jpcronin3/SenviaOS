package com.senvia.workspace.grove

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.senvia.workspace.cad.CadTexGenPreset
import com.senvia.workspace.render.SenviaProceduralSurfaceTextures
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

data class EnterableBuildingFootprint(
    val id: String,
    val title: String,
    val interiorNote: String,
    val centerX: Float,
    val centerZ: Float,
    val halfW: Float,
    val halfD: Float,
    val baseGroundY: Float,
    val plinthRiseM: Float,
    val wallHeightM: Float,
    val roofTopM: Float,
    val wallThickM: Float = 0.28f,
    val doorHalfWidthM: Float = 1.02f,
    val hasEnclosedWalls: Boolean = true,
    val openFrontMouth: Boolean = false,
)

/**
 * Authoritative solid-wall collision, doorway routing, floor-elevation ramp, roof-cutaway
 * camera zone, and furnished interior renderer (Software 3D+ and OpenGL ES 2.0) for all
 * 9 biome vernacular structures and 4 World Heritage monuments.
 *
 * Ensures Steward and terrestrial fauna can NEVER traverse through solid walls or megaliths,
 * while wide open +Z doorways invite walking inside to explore authentic interiors.
 */
object SenviaEnterableBuildingInteriors {
    private val wallOut = FloatArray(4)
    private val pA = FloatArray(4)
    private val pB = FloatArray(4)
    private val pC = FloatArray(4)
    private val pD = FloatArray(4)
    private val qPath = Path()

    fun computePlacement(
        reg: GroveFieldRegistry,
        biome: GroveBiomeEnvironment,
        heritageId: String? = SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId,
    ): EnterableBuildingFootprint {
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val baseX = (extX * 0.68f).coerceIn(9.5f, extX - 9.5f)
        val baseZ = (extZ * 0.70f).coerceIn(9.5f, extZ - 10.5f)
        var cx = baseX
        var cz = baseZ
        if (reg.waterDepthAt(cx, cz) > 0.03f) {
            for (step in 1..12) {
                val ang = step * 0.78f
                val r = 0.9f + step * 0.45f
                val tx = (baseX + cos(ang) * r).coerceIn(9.5f, extX - 9.5f)
                val tz = (baseZ + sin(ang) * r).coerceIn(9.5f, extZ - 10.5f)
                if (reg.waterDepthAt(tx, tz) <= 0.03f) {
                    cx = tx; cz = tz; break
                }
            }
        }
        val gy = reg.terrainHeightAt(cx, cz)
        val heritage = SenviaBiomeStructuresAndWorldHeritage.findHeritageLocale(heritageId)
        if (heritage != null) {
            return when (heritage.id) {
                "giza_pyramid_complex" -> EnterableBuildingFootprint(
                    id = "giza_pyramid_complex",
                    title = "Great Pyramid — King's Chamber",
                    interiorNote = "Stepped limestone tiers, Sphinx, causeway, Queen's pyramid & rose-granite sarcophagus",
                    centerX = cx, centerZ = cz, halfW = 5.80f, halfD = 5.40f,
                    baseGroundY = gy, plinthRiseM = 0.24f, wallHeightM = 3.35f, roofTopM = 8.20f,
                    wallThickM = 0.40f, doorHalfWidthM = 1.25f, hasEnclosedWalls = true,
                )
                "stonehenge_sarsen_trilithon" -> EnterableBuildingFootprint(
                    id = "stonehenge_sarsen_trilithon",
                    title = "Stonehenge Inner Solstice Ring",
                    interiorNote = "12-upright sarsen circle, 3 inner trilithons, bluestone arc, Altar & Heel Stone",
                    centerX = cx, centerZ = cz, halfW = 6.80f, halfD = 6.80f,
                    baseGroundY = gy, plinthRiseM = 0.12f, wallHeightM = 3.45f, roofTopM = 4.95f,
                    wallThickM = 0.36f, doorHalfWidthM = 1.65f, hasEnclosedWalls = false,
                )
                "gobekli_tepe_enclosure" -> EnterableBuildingFootprint(
                    id = "gobekli_tepe_enclosure",
                    title = "Göbekli Tepe T-Pillar Enclosure D",
                    interiorNote = "Dry-stone bench wall, South portal, 10 radial & twin 4.5 m central T-pillars",
                    centerX = cx, centerZ = cz, halfW = 6.20f, halfD = 6.20f,
                    baseGroundY = gy, plinthRiseM = 0.14f, wallHeightM = 2.25f, roofTopM = 4.65f,
                    wallThickM = 0.36f, doorHalfWidthM = 1.50f, hasEnclosedWalls = false,
                )
                "maya_solstice_pyramid" -> EnterableBuildingFootprint(
                    id = "maya_solstice_pyramid",
                    title = "Maya Solstice Temple-Pyramid",
                    interiorNote = "4-tiered serpent balustrade, corbelled chamber & jade equinox brazier",
                    centerX = cx, centerZ = cz, halfW = 5.60f, halfD = 5.20f,
                    baseGroundY = gy, plinthRiseM = 0.28f, wallHeightM = 3.40f, roofTopM = 7.40f,
                    wallThickM = 0.38f, doorHalfWidthM = 1.25f, hasEnclosedWalls = true,
                )
                "classical_doric_sanctuary" -> EnterableBuildingFootprint(
                    id = "classical_doric_sanctuary",
                    title = "Classical Doric Sanctuary",
                    interiorNote = "14-column peripteral colonnade, marble stylobate, naos & bronze tripod brazier",
                    centerX = cx, centerZ = cz, halfW = 5.40f, halfD = 4.40f,
                    baseGroundY = gy, plinthRiseM = 0.28f, wallHeightM = 3.55f, roofTopM = 4.95f,
                    wallThickM = 0.34f, doorHalfWidthM = 1.28f, hasEnclosedWalls = true,
                )
                "ellora_kailasa_rock_temple" -> EnterableBuildingFootprint(
                    id = "ellora_kailasa_rock_temple",
                    title = "Ellora Kailasa Rock-Cut Stone Temple",
                    interiorNote = "Monolithic basalt courtyard, dhvajastambha pillars, composite relief friezes & shikhara",
                    centerX = cx, centerZ = cz, halfW = 5.35f, halfD = 4.55f,
                    baseGroundY = gy, plinthRiseM = 0.34f, wallHeightM = 3.55f, roofTopM = 7.80f,
                    wallThickM = 0.40f, doorHalfWidthM = 1.32f, hasEnclosedWalls = true,
                )
                "meghalaya_living_root_sanctuary" -> EnterableBuildingFootprint(
                    id = "meghalaya_living_root_sanctuary",
                    title = "Meghalaya Living Root Sanctuary",
                    interiorNote = "Four Ficus elastica root anchors, woven root roof & double-decker gorge bridge",
                    centerX = cx, centerZ = cz, halfW = 5.10f, halfD = 4.10f,
                    baseGroundY = gy, plinthRiseM = 0.20f, wallHeightM = 3.25f, roofTopM = 4.40f,
                    wallThickM = 0.34f, doorHalfWidthM = 1.65f, hasEnclosedWalls = false,
                )
                "jiangnan_woodblock_scriptorium" -> EnterableBuildingFootprint(
                    id = "jiangnan_woodblock_scriptorium",
                    title = "Jiangnan Woodblock & Paper Scriptorium",
                    interiorNote = "Huizhou whitewashed gables, mulberry paper drying rack, pearwood carving bench & movable-type press",
                    centerX = cx, centerZ = cz, halfW = 5.10f, halfD = 4.10f,
                    baseGroundY = gy, plinthRiseM = 0.26f, wallHeightM = 3.40f, roofTopM = 4.85f,
                    wallThickM = 0.34f, doorHalfWidthM = 1.28f, hasEnclosedWalls = true,
                )
                else -> EnterableBuildingFootprint(
                    id = "paleolithic_cave_fresco",
                    title = "Paleolithic Painted Cave Alcove",
                    interiorNote = "Karst cliff massif, stalagmites, ochre aurochs, steppe horse & stag frescoes",
                    centerX = cx, centerZ = cz, halfW = 5.20f, halfD = 4.10f,
                    baseGroundY = gy, plinthRiseM = 0.10f, wallHeightM = 3.30f, roofTopM = 5.35f,
                    wallThickM = 0.42f, doorHalfWidthM = 1.65f, hasEnclosedWalls = true, openFrontMouth = false,
                )
            }
        }
        return when (biome) {
            GroveBiomeEnvironment.SONORAN_ARID_DESERT, GroveBiomeEnvironment.RED_ROCK_CANYON_MESA -> EnterableBuildingFootprint(
                id = biome.id.lowercase(),
                title = SenviaBiomeStructuresAndWorldHeritage.profileForBiome(biome).structureName,
                interiorNote = "Thermal-mass adobe walls, vigas, shaded portal porch, horno, rug & corner fogón",
                centerX = cx, centerZ = cz, halfW = 4.10f, halfD = 3.35f,
                baseGroundY = gy, plinthRiseM = 0.22f, wallHeightM = 3.15f, roofTopM = 3.75f,
                wallThickM = 0.38f, doorHalfWidthM = 1.20f, hasEnclosedWalls = true,
            )
            GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW,
            GroveBiomeEnvironment.PNW_SANCTUARY_FOREST,
            -> EnterableBuildingFootprint(
                id = biome.id.lowercase(),
                title = SenviaBiomeStructuresAndWorldHeritage.profileForBiome(biome).structureName,
                interiorNote = "Communal split-cedar planks, carved portal posts, twin hearths & sleeping platforms",
                centerX = cx, centerZ = cz, halfW = 5.20f, halfD = 3.75f,
                baseGroundY = gy, plinthRiseM = 0.22f, wallHeightM = 3.45f, roofTopM = 4.25f,
                wallThickM = 0.32f, doorHalfWidthM = 1.35f, hasEnclosedWalls = true,
            )
            GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU -> EnterableBuildingFootprint(
                id = biome.id.lowercase(),
                title = SenviaBiomeStructuresAndWorldHeritage.profileForBiome(biome).structureName,
                interiorNote = "Raised cypress pier pilings, front porch stairs, hearth & cedar rafters",
                centerX = cx, centerZ = cz, halfW = 4.25f, halfD = 3.40f,
                baseGroundY = gy, plinthRiseM = 0.56f, wallHeightM = 3.15f, roofTopM = 3.90f,
                wallThickM = 0.30f, doorHalfWidthM = 1.22f, hasEnclosedWalls = true,
            )
            GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID -> EnterableBuildingFootprint(
                id = biome.id.lowercase(),
                title = "Peten Corbel-Vaulted Limestone Shrine",
                interiorNote = "Dressed limestone courses, equinox altar brazier & inner sanctum",
                centerX = cx, centerZ = cz, halfW = 4.35f, halfD = 3.50f,
                baseGroundY = gy, plinthRiseM = 0.36f, wallHeightM = 3.45f, roofTopM = 4.75f,
                wallThickM = 0.36f, doorHalfWidthM = 1.22f, hasEnclosedWalls = true,
            )
            GroveBiomeEnvironment.AFRICAN_ACACIA_SAVANNA -> EnterableBuildingFootprint(
                id = biome.id.lowercase(),
                title = SenviaBiomeStructuresAndWorldHeritage.profileForBiome(biome).structureName,
                interiorNote = "Packed earth-ash cylinder, acacia-wattle door posts, woven mat & central hearth",
                centerX = cx, centerZ = cz, halfW = 4.25f, halfD = 3.85f,
                baseGroundY = gy, plinthRiseM = 0.22f, wallHeightM = 3.10f, roofTopM = 4.65f,
                wallThickM = 0.34f, doorHalfWidthM = 1.22f, hasEnclosedWalls = true,
            )
            GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE -> EnterableBuildingFootprint(
                id = biome.id.lowercase(),
                title = SenviaBiomeStructuresAndWorldHeritage.profileForBiome(biome).structureName,
                interiorNote = "Carved basalt mandapa, stepped shikhara, embossed lotus friezes & brass diya lamp",
                centerX = cx, centerZ = cz, halfW = 4.95f, halfD = 4.25f,
                baseGroundY = gy, plinthRiseM = 0.32f, wallHeightM = 3.45f, roofTopM = 7.15f,
                wallThickM = 0.38f, doorHalfWidthM = 1.28f, hasEnclosedWalls = true,
            )
            else -> EnterableBuildingFootprint(
                id = biome.id.lowercase(),
                title = SenviaBiomeStructuresAndWorldHeritage.profileForBiome(biome).structureName,
                interiorNote = "Stone wainscot, warm brazier hearth, timber table, bench & exposed rafters",
                centerX = cx, centerZ = cz, halfW = 4.15f, halfD = 3.35f,
                baseGroundY = gy, plinthRiseM = 0.22f, wallHeightM = 3.20f, roofTopM = 3.95f,
                wallThickM = 0.30f, doorHalfWidthM = 1.20f, hasEnclosedWalls = true,
            )
        }
    }

    fun isInsideCourtyard(
        reg: GroveFieldRegistry,
        biome: GroveBiomeEnvironment,
        wx: Float,
        wz: Float,
        marginM: Float = 0.85f,
    ): Boolean {
        val fp = computePlacement(reg, biome)
        return abs(wx - fp.centerX) <= fp.halfW + marginM && abs(wz - fp.centerZ) <= fp.halfD + marginM
    }

    fun isStewardInside(sim: SanctuaryGroveSimulation): Boolean {
        val fp = computePlacement(sim.fieldRegistry, SenviaNoaaBiomeAndWorldManager.activeBiome)
        val margin = if (fp.hasEnclosedWalls) 0.12f else 0.0f
        return abs(sim.steward.x - fp.centerX) < (fp.halfW - margin) &&
            abs(sim.steward.z - fp.centerZ) < (fp.halfD - margin)
    }

    fun buildCameraZone(sim: SanctuaryGroveSimulation): GroveStructureCameraZone {
        val fp = computePlacement(sim.fieldRegistry, SenviaNoaaBiomeAndWorldManager.activeBiome)
        return GroveStructureCameraZone(
            id = "vernacular_enterable",
            centerX = fp.centerX,
            centerZ = fp.centerZ,
            halfW = fp.halfW,
            halfD = fp.halfD,
            floorY = fp.baseGroundY + fp.plinthRiseM,
            eaveCeilingY = fp.baseGroundY + fp.plinthRiseM + fp.wallHeightM,
            isOpenPillared = !fp.hasEnclosedWalls,
        )
    }

    fun computeFloorElevation(sim: SanctuaryGroveSimulation, wx: Float, wz: Float): Float {
        val reg = sim.fieldRegistry
        val fp = computePlacement(reg, SenviaNoaaBiomeAndWorldManager.activeBiome)
        val dxOut = (abs(wx - fp.centerX) - fp.halfW).coerceAtLeast(0f)
        val dzOut = (abs(wz - fp.centerZ) - fp.halfD).coerceAtLeast(0f)
        val distOut = sqrt(dxOut * dxOut + dzOut * dzOut)
        if (distOut > 0.44f) return reg.terrainHeightAt(wx, wz)
        val targetY = fp.baseGroundY + fp.plinthRiseM
        val ramp = (1.0f - distOut / 0.44f).coerceIn(0f, 1f)
        val baseY = reg.terrainHeightAt(wx, wz)
        return max(baseY, baseY * (1f - ramp) + targetY * ramp)
    }

    fun resolveStewardCollisions(
        collisions: GroveCollisionAndEffectsEngine,
        sim: SanctuaryGroveSimulation,
        prevX: Float,
        prevZ: Float,
        radiusM: Float,
    ): Boolean {
        val reg = sim.fieldRegistry
        val st = sim.steward
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val fp = computePlacement(reg, SenviaNoaaBiomeAndWorldManager.activeBiome)
        var hit = false
        var refX = prevX
        var refZ = prevZ

        fun aabb(minX: Float, maxX: Float, minZ: Float, maxZ: Float) {
            if (collisions.resolveSolidAabb2D(refX, refZ, st.x, st.z, st.vx, st.vz, radiusM, minX, maxX, minZ, maxZ, wallOut)) {
                st.x = wallOut[0].coerceIn(0.10f, extX - 0.10f)
                st.z = wallOut[1].coerceIn(0.10f, extZ - 0.10f)
                st.vx = wallOut[2]
                st.vz = wallOut[3]
                hit = true
            }
        }
        fun cyl(cx: Float, cz: Float, r: Float) {
            if (collisions.resolveSolidCylinder2D(st.x, st.z, st.vx, st.vz, radiusM, cx, cz, r, wallOut)) {
                st.x = wallOut[0].coerceIn(0.10f, extX - 0.10f)
                st.z = wallOut[1].coerceIn(0.10f, extZ - 0.10f)
                st.vx = wallOut[2]
                st.vz = wallOut[3]
                hit = true
            }
        }

        val cx = fp.centerX; val cz = fp.centerZ
        val hw = fp.halfW; val hd = fp.halfD
        val wt = fp.wallThickM

        if (SenviaBiomeStructuresAndWorldHeritage.findHeritageLocale(SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId) != null) {
            return SenviaWorldHeritageAndSiteGrading.resolveHeritageComplexCollisions(collisions, sim, fp, prevX, prevZ, radiusM, wallOut)
        }

        for (pass in 0 until 3) {
            if (pass > 0) { refX = st.x; refZ = st.z }
            // Rear (-Z) solid wall
            aabb(cx - hw - 0.04f, cx + hw + 0.04f, cz - hd - 0.04f, cz - hd + wt)
            // Left (-X) and Right (+X) solid walls
            aabb(cx - hw - 0.04f, cx - hw + wt, cz - hd - 0.04f, cz + hd + 0.04f)
            aabb(cx + hw - wt, cx + hw + 0.04f, cz - hd - 0.04f, cz + hd + 0.04f)
            // Front (+Z) flanking piers leaving open central doorway [cx - doorHalfW, cx + doorHalfW]
            if (!fp.openFrontMouth) {
                aabb(cx - hw - 0.04f, cx - fp.doorHalfWidthM, cz + hd - wt, cz + hd + 0.04f)
                aabb(cx + fp.doorHalfWidthM, cx + hw + 0.04f, cz + hd - wt, cz + hd + 0.04f)
            }
            // Interior & exterior furniture/prop colliders with wide >= 1.2m clear walk aisles
            when (fp.id) {
                "giza_pyramid_complex" -> aabb(cx - 0.72f, cx + 0.72f, cz - 1.45f, cz - 0.72f)
                "paleolithic_cave_fresco" -> cyl(cx + 0.75f, cz + 0.15f, 0.24f)
                "sonoran_desert", "red_rock_mesa" -> {
                    cyl(cx + hw + 0.72f, cz + 0.65f, 0.56f) // exterior horno oven
                    cyl(cx - hw + 0.72f, cz - hd + 0.76f, 0.34f) // corner fogon hearth
                }
                else -> {
                    cyl(cx, cz - 0.15f, 0.38f) // central stone hearth fire
                    aabb(cx - hw + wt + 0.04f, cx - hw + wt + 0.58f, cz - 1.15f, cz + 0.75f) // west bench
                }
            }
        }
        // Anti-trap safety: gently release toward interior floor if ever wedged inside a wall core
        if (st.x in (cx - hw - 0.08f)..(cx - hw + wt + 0.06f) && st.z in (cz - hd)..(cz + hd)) st.x = cx - hw + wt + 0.22f
        if (st.x in (cx + hw - wt - 0.06f)..(cx + hw + 0.08f) && st.z in (cz - hd)..(cz + hd)) st.x = cx + hw - wt - 0.22f
        if (st.z in (cz - hd - 0.08f)..(cz - hd + wt + 0.06f) && st.x in (cx - hw)..(cx + hw)) st.z = cz - hd + wt + 0.24f
        return hit
    }

    fun resolveAnimalCollisions(
        collisions: GroveCollisionAndEffectsEngine,
        reg: GroveFieldRegistry,
        biome: GroveBiomeEnvironment,
        animalX: Float,
        animalZ: Float,
        vx: Float,
        vz: Float,
        radiusM: Float,
        outScratch: FloatArray,
    ): Boolean {
        val fp = computePlacement(reg, biome)
        val cx = fp.centerX; val cz = fp.centerZ
        val hw = fp.halfW; val hd = fp.halfD
        if (!fp.hasEnclosedWalls) return false
        val wt = fp.wallThickM
        if (collisions.resolveSolidAabb2D(animalX, animalZ, animalX, animalZ, vx, vz, radiusM, cx - hw, cx + hw, cz - hd, cz - hd + wt, outScratch)) return true
        if (collisions.resolveSolidAabb2D(animalX, animalZ, animalX, animalZ, vx, vz, radiusM, cx - hw, cx - hw + wt, cz - hd, cz + hd, outScratch)) return true
        if (collisions.resolveSolidAabb2D(animalX, animalZ, animalX, animalZ, vx, vz, radiusM, cx + hw - wt, cx + hw, cz - hd, cz + hd, outScratch)) return true
        if (!fp.openFrontMouth) {
            if (collisions.resolveSolidAabb2D(animalX, animalZ, animalX, animalZ, vx, vz, radiusM, cx - hw, cx - fp.doorHalfWidthM, cz + hd - wt, cz + hd, outScratch)) return true
            if (collisions.resolveSolidAabb2D(animalX, animalZ, animalX, animalZ, vx, vz, radiusM, cx + fp.doorHalfWidthM, cx + hw, cz + hd - wt, cz + hd, outScratch)) return true
        }
        return false
    }

    fun evictAnimalsOutside(sim: SanctuaryGroveSimulation) {
        val fp = computePlacement(sim.fieldRegistry, SenviaNoaaBiomeAndWorldManager.activeBiome)
        if (!fp.hasEnclosedWalls) return
        val extX = sim.solver.worldExtentX()
        val extZ = sim.solver.worldExtentZ()
        val margin = 1.25f
        for (animal in sim.animalGraphs) {
            val dx = animal.rootX - fp.centerX
            val dz = animal.rootZ - fp.centerZ
            if (abs(dx) < fp.halfW + margin && abs(dz) < fp.halfD + margin) {
                val targetX = if (dx >= 0f) fp.centerX + fp.halfW + margin + 0.9f else fp.centerX - fp.halfW - margin - 0.9f
                val targetZ = (fp.centerZ + fp.halfD + margin + 1.4f).coerceIn(1.0f, extZ - 1.0f)
                val shiftX = if (targetX in 1.0f..(extX - 1.0f)) targetX - animal.rootX else 0f
                val shiftZ = if (targetX in 1.0f..(extX - 1.0f)) 0f else targetZ - animal.rootZ
                sim.floraAndCollisions.translateAnimalAndSkeletonXZ(animal, shiftX, shiftZ, extX - 0.8f, extZ - 0.8f)
                animal.rootY = sim.fieldRegistry.terrainHeightAt(animal.rootX, animal.rootZ)
            }
        }
    }

    fun routeTapTargetAroundWalls(
        sim: SanctuaryGroveSimulation,
        tx: Float,
        tz: Float,
    ): Pair<Float, Float> {
        val fp = computePlacement(sim.fieldRegistry, SenviaNoaaBiomeAndWorldManager.activeBiome)
        if (!fp.hasEnclosedWalls || fp.openFrontMouth) return tx to tz
        val tapIn = abs(tx - fp.centerX) <= fp.halfW + 0.08f && abs(tz - fp.centerZ) <= fp.halfD + 0.08f
        val stOut = abs(sim.steward.x - fp.centerX) > fp.halfW + 0.15f || abs(sim.steward.z - fp.centerZ) > fp.halfD + 0.15f
        val nearDoor = abs(tx - fp.centerX) <= fp.doorHalfWidthM && tz >= fp.centerZ + fp.halfD - 0.65f
        return if (tapIn && stOut && !nearDoor) {
            fp.centerX to (fp.centerZ + fp.halfD + 0.58f).coerceAtMost(sim.solver.worldExtentZ() - 0.25f)
        } else {
            tx to tz
        }
    }

    private fun drawSwQuad(
        canvas: Canvas,
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        x3: Float, y3: Float, z3: Float,
        colorArgb: Int,
        strokeArgb: Int,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        projectFn(x0, y0, z0, pA); projectFn(x1, y1, z1, pB)
        projectFn(x2, y2, z2, pC); projectFn(x3, y3, z3, pD)
        if (pA[3] <= 0f || pB[3] <= 0f || pC[3] <= 0f || pD[3] <= 0f) return
        qPath.reset(); qPath.moveTo(pA[0], pA[1]); qPath.lineTo(pB[0], pB[1]); qPath.lineTo(pC[0], pC[1]); qPath.lineTo(pD[0], pD[1]); qPath.close()
        fillPaint.shader = null; fillPaint.color = colorArgb; canvas.drawPath(qPath, fillPaint)
        linePaint.color = strokeArgb; linePaint.strokeWidth = 1.1f; canvas.drawPath(qPath, linePaint)
    }

    private fun drawSwBox(
        canvas: Canvas, cx: Float, by: Float, cz: Float, hx: Float, h: Float, hz: Float,
        colorTop: Int, colorFront: Int, colorSide: Int,
        projectFn: (Float, Float, Float, FloatArray) -> Unit, fillPaint: Paint, linePaint: Paint,
    ) {
        val x0 = cx - hx; val x1 = cx + hx; val z0 = cz - hz; val z1 = cz + hz; val y0 = by; val y1 = by + h
        val edge = Color.argb(95, 22, 16, 12)
        drawSwQuad(canvas, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, colorSide, edge, projectFn, fillPaint, linePaint)
        drawSwQuad(canvas, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, colorSide, edge, projectFn, fillPaint, linePaint)
        drawSwQuad(canvas, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, colorSide, edge, projectFn, fillPaint, linePaint)
        drawSwQuad(canvas, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, colorFront, edge, projectFn, fillPaint, linePaint)
        drawSwQuad(canvas, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, colorTop, edge, projectFn, fillPaint, linePaint)
    }

    /**
     * Unified hollow-architecture & furnished-interior builder driving BOTH Software 3D+ and
     * OpenGL ES 2.0 via the same exact coordinates as the solid wall collision solver!
     */
    fun emitHollowStructureAndInterior(
        sim: SanctuaryGroveSimulation,
        biome: GroveBiomeEnvironment,
        pushBoxCenter: (Float, Float, Float, Float, Float, Float, Int) -> Unit,
        pushEmissivePoint: ((Float, Float, Float, Int, Float) -> Unit)? = null,
    ) {
        val reg = sim.fieldRegistry
        val fp = computePlacement(reg, biome)
        val profile = SenviaBiomeStructuresAndWorldHeritage.profileForBiome(biome)
        val heritage = SenviaBiomeStructuresAndWorldHeritage.findHeritageLocale(SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId)
        val cx = fp.centerX; val cz = fp.centerZ
        val hw = fp.halfW; val hd = fp.halfD
        val wt = fp.wallThickM
        val gy = fp.baseGroundY
        val fy = gy + fp.plinthRiseM
        val wh = fp.wallHeightM
        val roofCut = sim.thirdPersonRig.shouldCutawayStructureRoof(cx, cz, hw, hd, gy, gy + fp.roofTopM, sim.steward)
        val roofAlpha = if (roofCut) 46 else 255

        fun box(x: Float, by: Float, z: Float, hx: Float, h: Float, hz: Float, col: Int) {
            pushBoxCenter(x, by + h * 0.5f, z, hx, h * 0.5f, hz, col)
        }
        fun tex(p: CadTexGenPreset, shade: Float = 1f, alpha: Int = 255): Int {
            val c = SenviaProceduralSurfaceTextures.sampleFaceColor(p, 0.42f, 0.54f, shade)
            return (alpha shl 24) or (c and 0x00FFFFFF)
        }
        fun emitWallCourses(preset: CadTexGenPreset, courses: Int, zFace: Float, brighten: Float) {
            val innerW = hw - wt
            val ch = wh / courses.toFloat()
            for (r in 0 until courses) {
                val mod = if (r % 2 == 0) 1.07f else 0.90f
                val band = SenviaProceduralSurfaceTextures.sampleFaceColor(preset, 0.25f + r * 0.11f, 0.18f + (r % 3) * 0.27f, brighten * mod)
                box(cx, fy + r * ch + 0.015f, zFace, innerW - 0.02f, ch - 0.03f, 0.022f, band)
            }
        }
        fun emitFlameCluster(fx: Float, fyBase: Float, fz: Float, scale: Float, flicker: Float) {
            box(fx, fyBase, fz, 0.14f * scale, 0.07f * scale, 0.14f * scale, 0xFF9A3412.toInt()) // glowing ember bed
            box(fx, fyBase + 0.06f * scale, fz, 0.09f * scale, (0.20f + 0.05f * flicker) * scale, 0.09f * scale, 0xFFFB923C.toInt()) // outer flame
            box(fx, fyBase + 0.09f * scale, fz, 0.048f * scale, (0.14f + 0.04f * flicker) * scale, 0.048f * scale, 0xFFFDE047.toInt()) // hot yellow core
            pushEmissivePoint?.invoke(fx, fyBase + 0.28f * scale, fz, 0xFFFFD54F.toInt(), (9.5f + 2.5f * flicker) * scale)
        }

        val plinthCol = tex(profile.plinthTexture, 1.04f)
        val t = sim.solver.simTimeSec
        val flicker = 0.85f + 0.15f * sin(t * 7.2f)
        if (heritage != null) {
            SenviaWorldHeritageAndSiteGrading.emitWorldHeritageComplex(
                sim = sim,
                fp = fp,
                roofAlpha = roofAlpha,
                flicker = flicker,
                box = { x, by, z, hx, h, hz, col -> box(x, by, z, hx, h, hz, col) },
                emitFlame = { fx, fyB, fz, sc, fl -> emitFlameCluster(fx, fyB, fz, sc, fl) },
                tex = { p, sh, al -> tex(p, sh, al) },
                emitCourses = { p, c, zf, iW, cH, br ->
                    val stepH = cH / c.toFloat()
                    for (r in 0 until c) {
                        val mod = if (r % 2 == 0) 1.07f else 0.90f
                        val band = SenviaProceduralSurfaceTextures.sampleFaceColor(p, 0.25f + r * 0.11f, 0.18f + (r % 3) * 0.27f, br * mod)
                        box(cx, fy + r * stepH + 0.015f, zf, iW - 0.02f, stepH - 0.03f, 0.022f, band)
                    }
                },
            )
            return
        }

        val wallPreset = profile.wallTexture
        val trimPreset = profile.roofOrTrimTexture
        val wallCol = tex(wallPreset, 1.06f)
        val wallDark = tex(wallPreset, 0.92f)
        val trimCol = tex(trimPreset, 1.05f)
        val roofCol = tex(trimPreset, 1.02f, roofAlpha)

        // Sub-terrain plinth foundation deck (-0.95m skirt so nothing ever floats on slopes)
        box(cx, gy - 0.95f, cz, hw + 0.26f, fp.plinthRiseM + 0.95f, hd + 0.26f, plinthCol)
        if (fp.id == "cypress_swamp_bayou") {
            for (px in intArrayOf(-1, 0, 1)) {
                for (pz in intArrayOf(-1, 0, 1)) {
                    box(cx + px * (hw - 0.35f), gy - 0.95f, cz + pz * (hd - 0.35f), 0.16f, fp.plinthRiseM + 0.95f, 0.16f, 0xFF4A321E.toInt())
                }
            }
            box(cx, gy - 0.15f, cz + hd + 0.65f, fp.doorHalfWidthM + 0.25f, 0.42f, 0.48f, tex(CadTexGenPreset.CEDAR_WOOD, 0.94f))
        }
        // Rear (-Z), Left (-X), Right (+X) hollow perimeter walls
        box(cx, fy, cz - hd + wt * 0.5f, hw, wh, wt * 0.5f, wallDark)
        box(cx - hw + wt * 0.5f, fy, cz, wt * 0.5f, wh, hd, wallCol)
        box(cx + hw - wt * 0.5f, fy, cz, wt * 0.5f, wh, hd, wallCol)

        // Front (+Z) flanking piers & lintel above open doorway
        if (!fp.openFrontMouth) {
            val pierHalfW = (hw - fp.doorHalfWidthM) * 0.5f
            val pierXOff = fp.doorHalfWidthM + pierHalfW
            box(cx - pierXOff, fy, cz + hd - wt * 0.5f, pierHalfW, wh, wt * 0.5f, wallCol)
            box(cx + pierXOff, fy, cz + hd - wt * 0.5f, pierHalfW, wh, wt * 0.5f, wallCol)
            val lintelH = 0.44f
            box(cx, fy + wh - lintelH, cz + hd - wt * 0.5f, fp.doorHalfWidthM + 0.18f, lintelH, wt * 0.55f, trimCol)
        }
        val innerRearZ = cz - hd + wt + 0.024f
        when (fp.id) {
            "giza_pyramid_complex" -> {
                // Dressed limestone courses + warm granite floor + rose-granite sarcophagus + twin oil lamps with live flames
                emitWallCourses(CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR, 6, innerRearZ, 1.15f)
                box(cx, fy, cz, hw - wt, 0.04f, hd - wt, 0xFFCDB58A.toInt())
                box(cx, fy + 0.04f, cz - 1.05f, 0.86f, 0.68f, 0.42f, 0xFFA25A4E.toInt()) // rose-granite sarcophagus
                box(cx, fy + 0.72f, cz - 1.05f, 0.90f, 0.12f, 0.45f, 0xFFBC6F5F.toInt()) // lid
                for (side in intArrayOf(-1, 1)) {
                    val lx = cx + side * 1.65f
                    box(lx, fy + 0.04f, cz - 0.75f, 0.18f, 0.76f, 0.18f, 0xFFD9B254.toInt())
                    emitFlameCluster(lx, fy + 0.80f, cz - 0.75f, 0.95f, flicker)
                }
                box(cx, fy + wh, cz, hw + 0.05f, 0.42f, hd + 0.05f, tex(CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR, 1.04f, roofAlpha))
                box(cx, fy + wh + 0.42f, cz, hw * 0.66f, 0.55f, hd * 0.66f, tex(CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR, 1.08f, roofAlpha))
                box(cx, fy + wh + 0.97f, cz, hw * 0.36f, 0.45f, hd * 0.36f, tex(CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR, 1.12f, roofAlpha))
                box(cx, fy + wh + 1.42f, cz, 0.38f, 0.42f, 0.38f, tex(CadTexGenPreset.BRUSHED_BRASS, 1.16f, roofAlpha))
            }
            "paleolithic_cave_fresco" -> {
                // Karst limestone wall bands + vivid geometric aurochs, steppe horse & stag frescoes + glowing carved tallow lamp
                emitWallCourses(CadTexGenPreset.BASALT_MARBLE, 5, innerRearZ, 1.25f)
                box(cx, fy, cz, hw - wt, 0.04f, hd - wt, 0xFF8C7B68.toInt())
                // Warm lighter limestone fresco canvas panel
                box(cx, fy + 0.58f, innerRearZ + 0.015f, hw - wt - 0.18f, 1.45f, 0.018f, 0xFFD9C5A0.toInt())
                val fz = innerRearZ + 0.04f
                // Center: Red-ochre aurochs (torso, hump, head, horns, 4 legs)
                box(cx, fy + 1.12f, fz, 0.56f, 0.24f, 0.02f, 0xFFC2410C.toInt())
                box(cx - 0.22f, fy + 1.36f, fz, 0.22f, 0.14f, 0.02f, 0xFF9A3412.toInt())
                box(cx - 0.62f, fy + 1.24f, fz, 0.18f, 0.14f, 0.02f, 0xFF9A3412.toInt())
                box(cx - 0.72f, fy + 1.42f, fz, 0.04f, 0.18f, 0.02f, 0xFF3E2723.toInt())
                box(cx - 0.56f, fy + 1.44f, fz, 0.04f, 0.18f, 0.02f, 0xFF3E2723.toInt())
                for (lx in floatArrayOf(-0.42f, -0.24f, 0.26f, 0.44f)) {
                    box(cx + lx, fy + 0.78f, fz, 0.05f, 0.34f, 0.02f, 0xFF7C2D12.toInt())
                }
                // Left: Golden steppe horse (body, arched neck, mane, legs)
                box(cx - 1.55f, fy + 1.06f, fz, 0.38f, 0.18f, 0.02f, 0xFFD97706.toInt())
                box(cx - 1.22f, fy + 1.22f, fz, 0.12f, 0.20f, 0.02f, 0xFFB45309.toInt())
                box(cx - 1.12f, fy + 1.34f, fz, 0.14f, 0.09f, 0.02f, 0xFF92400E.toInt())
                for (lx in floatArrayOf(-1.82f, -1.68f, -1.36f, -1.24f)) {
                    box(cx + lx, fy + 0.78f, fz, 0.04f, 0.28f, 0.02f, 0xFF78350F.toInt())
                }
                // Right: Charcoal stag with branching antlers
                box(cx + 1.45f, fy + 1.08f, fz, 0.34f, 0.16f, 0.02f, 0xFF292524.toInt())
                box(cx + 1.72f, fy + 1.24f, fz, 0.10f, 0.22f, 0.02f, 0xFF292524.toInt())
                box(cx + 1.66f, fy + 1.48f, fz, 0.18f, 0.04f, 0.02f, 0xFF1C1917.toInt())
                box(cx + 1.54f, fy + 1.52f, fz, 0.03f, 0.16f, 0.02f, 0xFF1C1917.toInt())
                box(cx + 1.76f, fy + 1.52f, fz, 0.03f, 0.18f, 0.02f, 0xFF1C1917.toInt())
                for (lx in floatArrayOf(1.18f, 1.32f, 1.58f, 1.70f)) {
                    box(cx + lx, fy + 0.78f, fz, 0.035f, 0.30f, 0.02f, 0xFF1C1917.toInt())
                }
                // Carved stone tallow lamp with glowing flame illuminating frescoes
                box(cx + 0.45f, fy + 0.04f, cz + 0.10f, 0.24f, 0.26f, 0.24f, 0xFFB8AD9A.toInt())
                emitFlameCluster(cx + 0.45f, fy + 0.30f, cz + 0.10f, 1.15f, flicker)
                box(cx, fy + wh, cz + 0.25f, hw + 0.35f, 0.48f, hd + 0.55f, tex(CadTexGenPreset.BASALT_MARBLE, 0.90f, roofAlpha))
            }
            "sonoran_desert", "red_rock_mesa" -> {
                // Bricked adobe courses, terracotta floor, woven Southwest rug, corner fogon hearth w/ live flames, bench, ollas & pine vigas
                emitWallCourses(CadTexGenPreset.EARTHEN_ADOBE_MUDBRICK, 7, innerRearZ, 1.16f)
                box(cx, fy, cz, hw - wt, 0.03f, hd - wt, 0xFFC28258.toInt())
                box(cx + 0.18f, fy + 0.03f, cz + 0.10f, 1.12f, 0.02f, 0.74f, 0xFFB91C1C.toInt()) // woven rug
                box(cx + 0.18f, fy + 0.05f, cz + 0.10f, 0.72f, 0.02f, 0.42f, 0xFFF59E0B.toInt()) // rug gold inlay
                box(cx + 0.18f, fy + 0.07f, cz + 0.10f, 0.32f, 0.02f, 0.18f, 0xFFFDE68A.toInt()) // center diamond
                // Corner fogon beehive hearth with arched firebox recess & flickering fire
                val hx = cx - hw + wt + 0.52f
                val hz = cz - hd + wt + 0.52f
                box(hx, fy + 0.03f, hz, 0.44f, 0.68f, 0.44f, 0xFFD29166.toInt())
                box(hx, fy + 0.71f, hz, 0.28f, 0.36f, 0.28f, 0xFFC8865C.toInt())
                box(hx + 0.22f, fy + 0.10f, hz + 0.24f, 0.20f, 0.32f, 0.12f, 0xFF291A12.toInt())
                emitFlameCluster(hx + 0.22f, fy + 0.12f, hz + 0.28f, 1.10f, flicker)
                box(cx + hw - wt - 0.38f, fy + 0.03f, cz - 0.52f, 0.34f, 0.42f, 0.98f, 0xFFA46B47.toInt()) // earthen sleeping bench
                box(cx + 0.95f, fy + 0.03f, cz - hd + wt + 0.42f, 0.22f, 0.42f, 0.22f, 0xFFD46A3C.toInt()) // painted olla jar
                box(cx + 0.95f, fy + 0.45f, cz - hd + wt + 0.42f, 0.13f, 0.12f, 0.13f, 0xFFB8552E.toInt()) // olla neck
                // Projecting peeled pine vigas ceiling beams
                for (vx in -2..2) {
                    box(cx + vx * 0.98f, fy + wh - 0.18f, cz, 0.09f, 0.12f, hd + 0.42f, tex(CadTexGenPreset.CEDAR_WOOD, 1.02f))
                }
                box(cx, fy + wh, cz, hw + 0.15f, 0.22f, hd + 0.15f, tex(CadTexGenPreset.EARTHEN_ADOBE_MUDBRICK, 1.08f, roofAlpha))
                box(cx, fy + wh + 0.22f, cz - hd + 0.08f, hw + 0.16f, 0.28f, 0.14f, tex(CadTexGenPreset.EARTHEN_ADOBE_MUDBRICK, 1.12f, roofAlpha))
                // Exterior beehive horno oven
                box(cx + hw + 0.72f, gy, cz + 0.65f, 0.54f, 0.78f, 0.54f, tex(CadTexGenPreset.EARTHEN_ADOBE_MUDBRICK, 1.06f))
            }
            "india_carved_temple" -> {
                SenviaSavannaIndiaAndCompositeRelief.emitCarvedTempleAndEmbossedFriezes3D(
                    fp = fp,
                    isElloraHeritage = false,
                    roofAlpha = roofAlpha,
                    flicker = flicker,
                    box = { x, by, z, hx, h, hz, col -> box(x, by, z, hx, h, hz, col) },
                    emitFlame = { fx, fyB, fz, sc, fl -> emitFlameCluster(fx, fyB, fz, sc, fl) },
                    tex = { p, sh, al -> tex(p, sh, al) },
                )
            }
            "african_savanna" -> {
                emitWallCourses(CadTexGenPreset.EARTHEN_ADOBE_MUDBRICK, 6, innerRearZ, 1.20f)
                box(cx, fy, cz, hw - wt, 0.03f, hd - wt, 0xFFB8925A.toInt())
                box(cx, fy + 0.03f, cz - 0.15f, 0.55f, 0.22f, 0.55f, 0xFF786858.toInt())
                emitFlameCluster(cx, fy + 0.25f, cz - 0.15f, 1.25f, flicker)
                // Conical grass-thatch tiered crown
                for (t in 0..3) {
                    val f = (1.10f - t * 0.24f).coerceAtLeast(0.24f)
                    box(cx, fy + wh + t * 0.36f, cz, hw * f, 0.38f, hd * f, tex(CadTexGenPreset.CEDAR_WOOD, 1.18f + t * 0.04f, roofAlpha))
                }
                // Acacia boma thorn-rail flanking entrance
                for (s in intArrayOf(-1, 1)) {
                    box(cx + s * (hw + 0.95f), gy - 0.35f, cz + hd - 0.35f, 0.85f, 1.20f, 0.16f, 0xFF6B5335.toInt())
                }
            }
            else -> {
                // Salish Cedar Longhouse / Cascadia / Bayou / Kyoto / Alpine / Patagonia / Peten Shrine
                emitWallCourses(wallPreset, 7, innerRearZ, 1.38f)
                box(cx, fy, cz, hw - wt, 0.03f, hd - wt, tex(profile.roofOrTrimTexture, 1.28f))
                // Central stone-curbed hearth fire directly under smoke vent with bright glowing flames
                box(cx, fy + 0.03f, cz - 0.18f, 0.52f, 0.24f, 0.52f, 0xFF787E88.toInt())
                emitFlameCluster(cx, fy + 0.27f, cz - 0.18f, 1.35f, flicker)
                // Cedar sleeping/storage benches along west & east interior walls
                box(cx - hw + wt + 0.34f, fy + 0.03f, cz - 0.22f, 0.32f, 0.44f, 1.25f, tex(CadTexGenPreset.CEDAR_WOOD, 1.32f))
                box(cx + hw - wt - 0.34f, fy + 0.03f, cz - 0.22f, 0.32f, 0.44f, 1.25f, tex(CadTexGenPreset.CEDAR_WOOD, 1.32f))
                // Painted Salish cedar crest plank banner on rear wall
                box(cx, fy + 1.12f, innerRearZ + 0.03f, 0.92f, 0.48f, 0.025f, 0xFFDC2626.toInt())
                box(cx, fy + 1.20f, innerRearZ + 0.05f, 0.42f, 0.28f, 0.025f, 0xFF1F2937.toInt())
                // Carved front house posts framing portal
                box(cx - fp.doorHalfWidthM - 0.08f, fy, cz + hd + 0.04f, 0.14f, wh + 0.08f, 0.14f, tex(CadTexGenPreset.CEDAR_WOOD, 1.22f))
                box(cx + fp.doorHalfWidthM + 0.08f, fy, cz + hd + 0.04f, 0.14f, wh + 0.08f, 0.14f, tex(CadTexGenPreset.CEDAR_WOOD, 1.22f))
                // Cutaway shed/gable roof + raised Bernoulli smoke vent
                box(cx, fy + wh, cz, hw + 0.32f, 0.24f, hd + 0.28f, roofCol)
                box(cx, fy + wh + 0.25f, cz, 0.72f, 0.22f, 0.56f, tex(CadTexGenPreset.CEDAR_WOOD, 1.18f, roofAlpha))
            }
        }
    }

    fun drawSoftwareStructureAndInterior(
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        biome: GroveBiomeEnvironment,
        cleanViewMode: Boolean,
        d: Float,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
    ) {
        emitHollowStructureAndInterior(
            sim = sim,
            biome = biome,
            pushBoxCenter = { cx, cy, cz, hx, hy, hz, col ->
                val a = (col ushr 24) and 0xFF
                val r = (col ushr 16) and 0xFF
                val g = (col ushr 8) and 0xFF
                val b = col and 0xFF
                val top = Color.argb(a, (r * 1.08f).toInt().coerceAtMost(255), (g * 1.08f).toInt().coerceAtMost(255), (b * 1.08f).toInt().coerceAtMost(255))
                val side = Color.argb(a, (r * 0.78f).toInt(), (g * 0.78f).toInt(), (b * 0.78f).toInt())
                drawSwBox(canvas, cx, cy - hy, cz, hx, hy * 2f, hz, top, col, side, projectFn, fillPaint, linePaint)
            },
            pushEmissivePoint = { ex, ey, ez, col, _ ->
                projectFn(ex, ey, ez, pA)
                if (pA[3] > 0f) {
                    fillPaint.color = col
                    canvas.drawCircle(pA[0], pA[1], (9f * d * pA[2]).coerceIn(3f, 18f), fillPaint)
                }
            },
        )
        if (!cleanViewMode) {
            val fp = computePlacement(sim.fieldRegistry, biome)
            projectFn(fp.centerX, fp.baseGroundY + fp.roofTopM + 0.35f, fp.centerZ, pA)
            if (pA[3] > 0f) {
                badgePaint.color = 0xFFE2E8F0.toInt()
                badgePaint.textSize = 9.0f * d
                canvas.drawText(fp.title, pA[0] - 54f * d, pA[1], badgePaint)
            }
        }
    }
}
