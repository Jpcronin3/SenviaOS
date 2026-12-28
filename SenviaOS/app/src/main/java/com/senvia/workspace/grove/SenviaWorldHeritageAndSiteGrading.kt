package com.senvia.workspace.grove

import com.senvia.workspace.cad.CadTexGenPreset
import com.senvia.workspace.render.SenviaProceduralSurfaceTextures
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Authoritative World Heritage monumental architecture complexes, host-biome & real-sky
 * ephemeris activation, dry level site grading (eliminating walk-under floating plinths),
 * and ground-level realignment for all Sanctuary Grove structures, artifacts & props.
 */
object SenviaWorldHeritageAndSiteGrading {
    @Volatile var terrainGenerationCounter: Long = 1L
    @Volatile private var savedBiomeBeforeHeritage: GroveBiomeEnvironment? = null

    fun defaultHeritageLocaleForBiome(biome: GroveBiomeEnvironment): String? = when (biome) {
        GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID -> "maya_solstice_pyramid"
        GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST -> "meghalaya_living_root_sanctuary"
        GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE -> "ellora_kailasa_rock_temple"
        GroveBiomeEnvironment.NILE_GIZA_LIMESTONE_PLATEAU -> "giza_pyramid_complex"
        GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE -> "gobekli_tepe_enclosure"
        GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND -> "classical_doric_sanctuary"
        GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS -> "stonehenge_sarsen_trilithon"
        GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY -> "paleolithic_cave_fresco"
        GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY -> "jiangnan_woodblock_scriptorium"
        else -> null
    }

    fun hostBiomeForHeritage(id: String): GroveBiomeEnvironment = when (id.lowercase()) {
        "giza_pyramid_complex" -> GroveBiomeEnvironment.NILE_GIZA_LIMESTONE_PLATEAU
        "stonehenge_sarsen_trilithon" -> GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS
        "paleolithic_cave_fresco" -> GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY
        "gobekli_tepe_enclosure" -> GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE
        "maya_solstice_pyramid" -> GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID
        "classical_doric_sanctuary" -> GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND
        "ellora_kailasa_rock_temple" -> GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE
        "meghalaya_living_root_sanctuary" -> GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST
        "jiangnan_woodblock_scriptorium" -> GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY
        else -> GroveBiomeEnvironment.PNW_SANCTUARY_FOREST
    }

    fun activateHeritageOrBiomeSite(
        sim: SanctuaryGroveSimulation,
        heritageId: String?,
        explicitBiome: GroveBiomeEnvironment? = null,
    ) {
        val heritage = SenviaBiomeStructuresAndWorldHeritage.findHeritageLocale(heritageId)
        val mgr = SenviaNoaaBiomeAndWorldManager
        val chrono = sim.solarTracker.chronometer
        if (heritage != null) {
            if (SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId == null) {
                savedBiomeBeforeHeritage = mgr.activeBiome
            }
            SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId = heritage.id
            mgr.activeBiome = hostBiomeForHeritage(heritage.id)
            chrono.latitudeDeg = heritage.latDeg
            chrono.longitudeDeg = heritage.lonDeg
            chrono.gatewayBlend01 = 0.0
        } else {
            SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId = null
            mgr.activeBiome = explicitBiome ?: savedBiomeBeforeHeritage ?: mgr.activeBiome
            savedBiomeBeforeHeritage = null
            chrono.latitudeDeg = mgr.activeBiome.latitudeDeg
            chrono.longitudeDeg = mgr.activeBiome.longitudeDeg
        }
        val b = mgr.activeBiome
        mgr.noaaStationCode = b.noaaStationId
        mgr.noaaTempC = b.defaultTempC
        mgr.noaaHumidity01 = b.defaultHumidity01
        mgr.noaaWindSpeedMps = b.defaultWindMps
        mgr.applyProceduralSectorToSimulation(sim, mgr.sectorX, mgr.sectorZ)
        SenviaEnterableBuildingInteriors.evictAnimalsOutside(sim)
        sim.thirdPersonRig.syncStructureZones(sim)
    }

    fun gradePadRect(
        reg: GroveFieldRegistry,
        cx: Float,
        cz: Float,
        halfW: Float,
        halfD: Float,
        apronM: Float,
        clearWater: Boolean = true,
    ): Float {
        var sum = 0f; var cnt = 0
        val gx0 = ((cx - halfW - apronM) / reg.cellSizeX).toInt().coerceIn(0, reg.sizeX - 1)
        val gx1 = ((cx + halfW + apronM) / reg.cellSizeX).toInt().coerceIn(0, reg.sizeX - 1)
        val gz0 = ((cz - halfD - apronM) / reg.cellSizeZ).toInt().coerceIn(0, reg.sizeZ - 1)
        val gz1 = ((cz + halfD + apronM) / reg.cellSizeZ).toInt().coerceIn(0, reg.sizeZ - 1)
        for (gz in gz0..gz1) {
            for (gx in gx0..gx1) {
                val i2 = reg.idx2D(gx, gz)
                if (reg.waterDepthM[i2] <= 0.02f) { sum += reg.terrainElevationM[i2]; cnt++ }
            }
        }
        val targetY = (if (cnt > 0) sum / cnt else reg.terrainHeightAt(cx, cz)).coerceIn(0.42f, 2.15f)
        for (gz in gz0..gz1) {
            val wz = (gz + 0.5f) * reg.cellSizeZ
            val dz = (abs(wz - cz) - halfD).coerceAtLeast(0f)
            for (gx in gx0..gx1) {
                val wx = (gx + 0.5f) * reg.cellSizeX
                val dx = (abs(wx - cx) - halfW).coerceAtLeast(0f)
                val dist = sqrt(dx * dx + dz * dz)
                if (dist > apronM) continue
                val i2 = reg.idx2D(gx, gz)
                if (dist <= 0.001f) {
                    reg.terrainElevationM[i2] = targetY
                } else {
                    val u = (1f - dist / apronM).coerceIn(0f, 1f)
                    val w = u * u * (3f - 2f * u)
                    reg.terrainElevationM[i2] = reg.terrainElevationM[i2] * (1f - w) + targetY * w
                }
                if (clearWater && dist <= apronM * 0.75f) reg.waterDepthM[i2] = 0f
            }
        }
        return targetY
    }

    fun gradeAllSanctuaryStructurePadsAndSyncObjects(sim: SanctuaryGroveSimulation) {
        val reg = sim.fieldRegistry
        val extX = reg.worldExtentX(); val extZ = reg.worldExtentZ()
        val biome = SenviaNoaaBiomeAndWorldManager.activeBiome
        gradePadRect(reg, extX * 0.48f, extZ * 0.52f, 4.55f, 4.55f, 2.4f, clearWater = true)
        if (sim.stoneGroveLibrary.presentInSector) {
            gradePadRect(reg, sim.stoneGroveLibrary.centerX, sim.stoneGroveLibrary.centerZ, 3.65f, 2.95f, 2.2f, true)
        }
        if (sim.kyotoTeahouse.presentInSector) {
            gradePadRect(reg, sim.kyotoTeahouse.centerX, sim.kyotoTeahouse.centerZ, sim.kyotoTeahouse.halfW + 0.65f, sim.kyotoTeahouse.halfD + 0.75f, 1.8f, true)
        }
        if (SenviaNoaaBiomeAndWorldManager.sectorX == 0 && SenviaNoaaBiomeAndWorldManager.sectorZ == 0) {
            val (shX, shZ) = SanctuaryStewardshipQuestEngine.woodshedXZ(extX, extZ)
            gradePadRect(reg, shX, shZ, 1.35f, 1.05f, 1.2f, true)
        }
        if (biome == GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID) {
            gradePadRect(reg, extX * 0.68f, extZ * 0.34f, 4.65f, 4.85f, 2.2f, true)
        }
        val fp = SenviaEnterableBuildingInteriors.computePlacement(reg, biome)
        gradePadRect(reg, fp.centerX, fp.centerZ, fp.halfW + 1.25f, fp.halfD + 1.65f, 2.6f, true)
        if (fp.id == "giza_pyramid_complex") {
            gradePadRect(reg, fp.centerX + 2.65f, fp.centerZ + fp.halfD + 2.2f, 2.2f, 2.5f, 1.6f, true)
            gradePadRect(reg, fp.centerX - fp.halfW - 3.4f, fp.centerZ - 1.8f, 2.6f, 2.6f, 1.8f, true)
        }

        sim.sanctuaryArchitecture.configureInClearing(reg)
        if (sim.stoneGroveLibrary.presentInSector) {
            sim.stoneGroveLibrary.syncForWorld(reg, true)
        }
        if (sim.kyotoTeahouse.presentInSector) {
            sim.kyotoTeahouse.baseGroundY = reg.terrainHeightAt(sim.kyotoTeahouse.centerX, sim.kyotoTeahouse.centerZ)
        }

        // Re-clamp all ground-bound objects, artifacts, lights, glyphs, logs, flora & placed CAD props
        for (idx in sim.sanctuaryArtifacts.indices) {
            val art = sim.sanctuaryArtifacts[idx]
            var ax = art.x; var az = art.z
            if (art.id != "reflecting_pond_basin" && (reg.waterDepthAt(ax, az) > 0.02f ||
                    SenviaEnterableBuildingInteriors.isInsideCourtyard(reg, biome, ax, az, 1.6f))
            ) {
                ax = (ax - 5.2f).coerceIn(3.0f, extX - 3.0f)
                az = (az - 3.4f).coerceIn(3.0f, extZ - 3.0f)
                sim.sanctuaryArtifacts[idx] = art.copy(x = ax, y = reg.terrainHeightAt(ax, az), z = az)
            } else {
                art.y = reg.terrainHeightAt(ax, az)
            }
        }
        for (em in sim.lightRegistry.emitters) {
            em.y = reg.terrainHeightAt(em.x, em.z)
        }
        for (g in sim.glyphs) {
            g.y = reg.terrainHeightAt(g.x, g.z) + (if (g.isHeatSource) 0.92f else 0.35f)
        }
        sim.microEcology.fallenBranches.removeAll { br ->
            val mx = 0.5f * (br.x0 + br.x1); val mz = 0.5f * (br.z0 + br.z1)
            SenviaEnterableBuildingInteriors.isInsideCourtyard(reg, biome, mx, mz, 1.6f) ||
                sim.sanctuaryArchitecture.isInsideWalkwayOrPlinth(mx, mz, 0.55f)
        }
        for (idx in sim.microEcology.fallenBranches.indices) {
            val br = sim.microEcology.fallenBranches[idx]
            sim.microEcology.fallenBranches[idx] = br.copy(
                y0 = reg.terrainHeightAt(br.x0, br.z0),
                y1 = reg.terrainHeightAt(br.x1, br.z1),
            )
        }
        sim.floraAndCollisions.faunaShelters.removeAll { sh ->
            SenviaEnterableBuildingInteriors.isInsideCourtyard(reg, biome, sh.x, sh.z, 1.8f) ||
                sim.sanctuaryArchitecture.isInsideWalkwayOrPlinth(sh.x, sh.z, 0.65f)
        }
        sim.floraAndCollisions.woodlandBushes.removeAll { b ->
            SenviaEnterableBuildingInteriors.isInsideCourtyard(reg, biome, b.x, b.z, 1.8f) ||
                sim.sanctuaryArchitecture.isInsideWalkwayOrPlinth(b.x, b.z, 0.65f)
        }
        sim.floraAndCollisions.cloverPatches.removeAll { cp ->
            SenviaEnterableBuildingInteriors.isInsideCourtyard(reg, biome, cp.x, cp.z, 1.8f) ||
                sim.sanctuaryArchitecture.isInsideWalkwayOrPlinth(cp.x, cp.z, 0.65f)
        }
        for (prop in com.senvia.workspace.cad.SenviaGroveObjStudioBridge.interactiveProps) {
            prop.worldY = reg.terrainHeightAt(prop.worldX, prop.worldZ)
        }
        sim.steward.y = max(
            sim.sanctuaryArchitecture.walkableFloorElevationAt(reg, sim.steward.x, sim.steward.z),
            SenviaEnterableBuildingInteriors.computeFloorElevation(sim, sim.steward.x, sim.steward.z),
        )
        terrainGenerationCounter++
    }

    fun resolveHeritageComplexCollisions(
        collisions: GroveCollisionAndEffectsEngine,
        sim: SanctuaryGroveSimulation,
        fp: EnterableBuildingFootprint,
        prevX: Float,
        prevZ: Float,
        radiusM: Float,
        out: FloatArray,
    ): Boolean {
        val st = sim.steward; val reg = sim.fieldRegistry
        val extX = reg.worldExtentX(); val extZ = reg.worldExtentZ()
        val cx = fp.centerX; val cz = fp.centerZ
        val hw = fp.halfW; val hd = fp.halfD; val wt = fp.wallThickM
        var hit = false
        fun aabb(x0: Float, x1: Float, z0: Float, z1: Float) {
            if (collisions.resolveSolidAabb2D(prevX, prevZ, st.x, st.z, st.vx, st.vz, radiusM, x0, x1, z0, z1, out)) {
                st.x = out[0].coerceIn(0.10f, extX - 0.10f); st.z = out[1].coerceIn(0.10f, extZ - 0.10f)
                st.vx = out[2]; st.vz = out[3]; hit = true
            }
        }
        fun cyl(px: Float, pz: Float, r: Float) {
            if (collisions.resolveSolidCylinder2D(st.x, st.z, st.vx, st.vz, radiusM, px, pz, r, out)) {
                st.x = out[0].coerceIn(0.10f, extX - 0.10f); st.z = out[1].coerceIn(0.10f, extZ - 0.10f)
                st.vx = out[2]; st.vz = out[3]; hit = true
            }
        }
        when (fp.id) {
            "stonehenge_sarsen_trilithon" -> {
                for (k in 0 until 12) {
                    val a = k * (2.0 * PI / 12.0).toFloat()
                    cyl(cx + cos(a) * 5.40f, cz + sin(a) * 5.40f, 0.42f)
                }
                for (tIdx in intArrayOf(-1, 0, 1)) {
                    val baseA = (-PI * 0.5 + tIdx * 0.92).toFloat()
                    cyl(cx + cos(baseA - 0.24f) * 3.15f, cz + sin(baseA - 0.24f) * 3.15f, 0.40f)
                    cyl(cx + cos(baseA + 0.24f) * 3.15f, cz + sin(baseA + 0.24f) * 3.15f, 0.40f)
                }
                aabb(cx - 0.95f, cx + 0.95f, cz - 0.45f, cz + 0.45f)
                val neA = (-51.2 * PI / 180.0).toFloat()
                cyl(cx + cos(neA) * 8.1f, cz + sin(neA) * 8.1f, 0.65f)
            }
            "gobekli_tepe_enclosure" -> {
                val rWall = 5.60f
                for (seg in 0 until 12) {
                    if (seg == 3) continue // wide South (+Z) portal opening
                    val a = seg * (2.0 * PI / 12.0).toFloat()
                    val wx = cx + cos(a) * rWall; val wz = cz + sin(a) * rWall
                    cyl(wx, wz, 1.05f)
                }
                aabb(cx - 1.55f, cx - 0.85f, cz - 0.45f, cz + 0.45f)
                aabb(cx + 0.85f, cx + 1.55f, cz - 0.45f, cz + 0.45f)
                cyl(cx, cz - 1.35f, 0.48f)
            }
            "giza_pyramid_complex" -> {
                aabb(cx - hw, cx + hw, cz - hd, cz - hd + wt)
                aabb(cx - hw, cx - hw + wt, cz - hd, cz + hd)
                aabb(cx + hw - wt, cx + hw, cz - hd, cz + hd)
                aabb(cx - hw, cx - fp.doorHalfWidthM, cz + hd - wt, cz + hd)
                aabb(cx + fp.doorHalfWidthM, cx + hw, cz + hd - wt, cz + hd)
                aabb(cx - 1.15f, cx + 1.15f, cz - 2.35f, cz - 1.35f) // sarcophagus
                aabb(cx + 1.65f, cx + 3.65f, cz + hd + 1.05f, cz + hd + 3.45f) // Sphinx
                aabb(cx - hw - 5.60f, cx - hw - 1.20f, cz - 4.00f, cz + 0.40f) // Queen's pyramid
            }
            "maya_solstice_pyramid" -> {
                aabb(cx - hw, cx + hw, cz - hd, cz - hd + wt)
                aabb(cx - hw, cx - hw + wt, cz - hd, cz + hd)
                aabb(cx + hw - wt, cx + hw, cz - hd, cz + hd)
                aabb(cx - hw, cx - fp.doorHalfWidthM, cz + hd - wt, cz + hd)
                aabb(cx + fp.doorHalfWidthM, cx + hw, cz + hd - wt, cz + hd)
                aabb(cx - 0.90f, cx + 0.90f, cz - 1.25f, cz - 0.35f)
            }
            "classical_doric_sanctuary" -> {
                val nW = 3.45f; val nD = 2.75f
                aabb(cx - nW, cx + nW, cz - nD, cz - nD + wt)
                aabb(cx - nW, cx - nW + wt, cz - nD, cz + nD)
                aabb(cx + nW - wt, cx + nW, cz - nD, cz + nD)
                aabb(cx - nW, cx - fp.doorHalfWidthM, cz + nD - wt, cz + nD)
                aabb(cx + fp.doorHalfWidthM, cx + nW, cz + nD - wt, cz + nD)
                for (kx in -2..2) {
                    cyl(cx + kx * 2.45f, cz - 4.05f, 0.36f)
                    cyl(cx + kx * 2.45f, cz + 4.05f, 0.36f)
                }
                for (kz in intArrayOf(-1, 1)) {
                    cyl(cx - 5.05f, cz + kz * 1.45f, 0.36f)
                    cyl(cx + 5.05f, cz + kz * 1.45f, 0.36f)
                }
            }
            "ellora_kailasa_rock_temple" -> {
                aabb(cx - hw, cx + hw, cz - hd, cz - hd + wt)
                aabb(cx - hw, cx - hw + wt, cz - hd, cz + hd)
                aabb(cx + hw - wt, cx + hw, cz - hd, cz + hd)
                aabb(cx - hw, cx - fp.doorHalfWidthM, cz + hd - wt, cz + hd)
                aabb(cx + fp.doorHalfWidthM, cx + hw, cz + hd - wt, cz + hd)
                aabb(cx - 0.96f, cx + 0.96f, cz - 1.78f, cz - 0.52f) // garbhagriha altar
                for (s in intArrayOf(-1, 1)) {
                    cyl(cx + s * 2.55f, cz + hd + 1.45f, 0.48f) // dhvajastambha pillars
                }
            }
            "meghalaya_living_root_sanctuary" -> {
                for (s in intArrayOf(-1, 1)) {
                    cyl(cx + s * 4.1f, cz - 3.2f, 0.48f)
                    cyl(cx + s * 4.1f, cz + 3.2f, 0.48f)
                }
            }
            "jiangnan_woodblock_scriptorium" -> {
                aabb(cx - hw, cx + hw, cz - hd, cz - hd + wt)
                aabb(cx - hw, cx - hw + wt, cz - hd, cz + hd)
                aabb(cx + hw - wt, cx + hw, cz - hd, cz + hd)
                aabb(cx - hw, cx - fp.doorHalfWidthM, cz + hd - wt, cz + hd)
                aabb(cx + fp.doorHalfWidthM, cx + hw, cz + hd - wt, cz + hd)
                aabb(cx - 2.65f, cx - 1.35f, cz - 1.45f, cz - 0.55f) // block-carving bench
                aabb(cx + 1.35f, cx + 2.65f, cz - 1.45f, cz - 0.55f) // movable-type press
            }
            else -> { // paleolithic_cave_fresco
                aabb(cx - hw, cx + hw, cz - hd, cz - hd + wt)
                aabb(cx - hw, cx - hw + wt, cz - hd, cz + hd)
                aabb(cx + hw - wt, cx + hw, cz - hd, cz + hd)
                aabb(cx - hw, cx - fp.doorHalfWidthM, cz + hd - wt, cz + hd)
                aabb(cx + fp.doorHalfWidthM, cx + hw, cz + hd - wt, cz + hd)
                cyl(cx - 2.65f, cz - 0.85f, 0.38f)
                cyl(cx + 2.65f, cz - 0.65f, 0.38f)
            }
        }
        return hit
    }

    fun emitWorldHeritageComplex(
        sim: SanctuaryGroveSimulation,
        fp: EnterableBuildingFootprint,
        roofAlpha: Int,
        flicker: Float,
        box: (Float, Float, Float, Float, Float, Float, Int) -> Unit,
        emitFlame: (Float, Float, Float, Float, Float) -> Unit,
        tex: (CadTexGenPreset, Float, Int) -> Int,
        emitCourses: (CadTexGenPreset, Int, Float, Float, Float, Float) -> Unit,
    ) {
        val cx = fp.centerX; val cz = fp.centerZ
        val hw = fp.halfW; val hd = fp.halfD; val wt = fp.wallThickM
        val gy = fp.baseGroundY; val fy = gy + fp.plinthRiseM; val wh = fp.wallHeightM
        val innerRearZ = cz - hd + wt + 0.03f
        val foundH = fp.plinthRiseM + 0.95f

        when (fp.id) {
            "giza_pyramid_complex" -> {
                val lime = CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR
                box(cx, gy - 0.95f, cz, hw + 0.65f, foundH, hd + 0.65f, tex(lime, 0.98f, 255))
                // Walk-in hollow King's Chamber perimeter walls + Grand Gallery portal + granite beams
                box(cx, fy, cz - hd + wt * 0.5f, hw, wh, wt * 0.5f, tex(lime, 0.95f, 255))
                box(cx - hw + wt * 0.5f, fy, cz, wt * 0.5f, wh, hd, tex(lime, 1.04f, 255))
                box(cx + hw - wt * 0.5f, fy, cz, wt * 0.5f, wh, hd, tex(lime, 1.04f, 255))
                val pierW = (hw - fp.doorHalfWidthM) * 0.5f
                box(cx - fp.doorHalfWidthM - pierW, fy, cz + hd - wt * 0.5f, pierW, wh, wt * 0.5f, tex(lime, 1.06f, 255))
                box(cx + fp.doorHalfWidthM + pierW, fy, cz + hd - wt * 0.5f, pierW, wh, wt * 0.5f, tex(lime, 1.06f, 255))
                box(cx, fy + wh - 0.55f, cz + hd - wt * 0.5f, fp.doorHalfWidthM + 0.25f, 0.55f, wt * 0.55f, tex(lime, 1.10f, 255))
                emitCourses(lime, 7, innerRearZ, hw - wt, wh, 1.14f)
                box(cx, fy, cz, hw - wt, 0.05f, hd - wt, 0xFFCDB58A.toInt())
                // Rose-granite sarcophagus + lid + twin bronze oil lamps
                box(cx, fy + 0.05f, cz - 1.85f, 1.12f, 0.88f, 0.52f, 0xFFA25A4E.toInt())
                box(cx, fy + 0.93f, cz - 1.85f, 1.16f, 0.14f, 0.56f, 0xFFBC6F5F.toInt())
                for (side in intArrayOf(-1, 1)) {
                    box(cx + side * 2.15f, fy + 0.05f, cz - 1.15f, 0.20f, 0.95f, 0.20f, 0xFFD9B254.toInt())
                    emitFlame(cx + side * 2.15f, fy + 1.00f, cz - 1.15f, 1.10f, flicker)
                }
                // 5 cutaway stepped battered pyramid tiers + electrum benben cap
                for (t in 0 until 5) {
                    val f = 1f - t * 0.165f
                    box(cx, fy + wh + t * 0.78f, cz, hw * f, 0.78f, hd * f, tex(lime, 1.02f + t * 0.03f, roofAlpha))
                }
                box(cx, fy + wh + 3.90f, cz, 0.65f, 0.78f, 0.65f, tex(CadTexGenPreset.BRUSHED_BRASS, 1.18f, roofAlpha))
                // Paved eastern limestone causeway
                box(cx, gy - 0.95f, cz + hd + 2.15f, 1.65f, 1.04f, 2.25f, tex(lime, 1.08f, 255))
                // Guardian Limestone Sphinx (paws, lion torso, chest, head & Nemes headdress)
                val sx = cx + 2.65f; val sz = cz + hd + 2.25f
                box(sx, gy - 0.95f, sz, 1.10f, 1.08f, 1.38f, tex(lime, 1.00f, 255))
                box(sx, gy + 0.13f, sz - 0.12f, 0.62f, 0.82f, 0.88f, tex(lime, 1.08f, 255))
                box(sx - 0.36f, gy + 0.13f, sz + 0.88f, 0.18f, 0.24f, 0.45f, tex(lime, 1.10f, 255))
                box(sx + 0.36f, gy + 0.13f, sz + 0.88f, 0.18f, 0.24f, 0.45f, tex(lime, 1.10f, 255))
                box(sx, gy + 0.95f, sz + 0.46f, 0.42f, 0.68f, 0.40f, tex(lime, 1.12f, 255))
                box(sx, gy + 1.48f, sz + 0.42f, 0.56f, 0.22f, 0.44f, 0xFFD9B254.toInt())
                // Companion stepped Queen's pyramid
                val qx = cx - hw - 3.40f; val qz = cz - 1.80f
                for (qt in 0 until 4) {
                    val qf = 1f - qt * 0.22f
                    box(qx, (if (qt == 0) gy - 0.95f else gy + qt * 0.62f), qz, 2.20f * qf, (if (qt == 0) 1.57f else 0.62f), 2.20f * qf, tex(lime, 0.98f + qt * 0.04f, 255))
                }
            }
            "stonehenge_sarsen_trilithon" -> {
                val sar = CadTexGenPreset.SARSEN_MEGALITH_LICHEN
                box(cx, gy - 0.95f, cz, hw + 0.45f, foundH, hd + 0.45f, 0xFF9EA693.toInt())
                for (k in 0 until 12) {
                    val a = k * (2.0 * PI / 12.0).toFloat()
                    val ux = cx + cos(a) * 5.40f; val uz = cz + sin(a) * 5.40f
                    box(ux, fy - 0.45f, uz, 0.36f, 3.80f, 0.28f, tex(sar, 0.98f + (k % 2) * 0.07f, 255))
                    val aMid = a + (PI / 12.0).toFloat()
                    box(cx + cos(aMid) * 5.40f, fy + 3.35f, cz + sin(aMid) * 5.40f, 0.88f, 0.42f, 0.36f, tex(sar, 1.06f, 255))
                }
                for (tIdx in intArrayOf(-1, 0, 1)) {
                    val ba = (-PI * 0.5 + tIdx * 0.92).toFloat()
                    val th = if (tIdx == 0) 4.95f else 4.35f
                    val u1x = cx + cos(ba - 0.24f) * 3.15f; val u1z = cz + sin(ba - 0.24f) * 3.15f
                    val u2x = cx + cos(ba + 0.24f) * 3.15f; val u2z = cz + sin(ba + 0.24f) * 3.15f
                    box(u1x, fy - 0.45f, u1z, 0.38f, th + 0.45f, 0.32f, tex(sar, 1.02f, 255))
                    box(u2x, fy - 0.45f, u2z, 0.38f, th + 0.45f, 0.32f, tex(sar, 1.02f, 255))
                    box(0.5f * (u1x + u2x), fy + th, 0.5f * (u1z + u2z), 0.96f, 0.46f, 0.40f, tex(sar, 1.12f, 255))
                }
                for (b in 0 until 8) {
                    val ba = (PI * 0.2 + b * 0.68).toFloat()
                    box(cx + cos(ba) * 2.15f, fy - 0.2f, cz + sin(ba) * 2.15f, 0.20f, 1.95f, 0.16f, tex(CadTexGenPreset.BASALT_MARBLE, 0.95f, 255))
                }
                box(cx, fy, cz, 0.95f, 0.42f, 0.45f, tex(CadTexGenPreset.BASALT_MARBLE, 0.88f, 255)) // Altar Stone
                val neA = (-51.2 * PI / 180.0).toFloat()
                box(cx + cos(neA) * 8.1f, fy - 0.45f, cz + sin(neA) * 8.1f, 0.58f, 3.30f, 0.48f, tex(sar, 1.04f, 255)) // Heel Stone
            }
            "gobekli_tepe_enclosure" -> {
                val lime = CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR
                box(cx, gy - 0.95f, cz, hw + 0.55f, foundH, hd + 0.55f, tex(lime, 0.92f, 255))
                for (seg in 0 until 12) {
                    if (seg == 3) continue
                    val a = seg * (2.0 * PI / 12.0).toFloat()
                    val wx = cx + cos(a) * 5.60f; val wz = cz + sin(a) * 5.60f
                    box(wx, fy - 0.45f, wz, 0.92f, 2.40f, 0.72f, tex(lime, 0.88f + (seg % 2) * 0.08f, 255))
                    if (seg != 2 && seg != 4) {
                        val px = cx + cos(a) * 4.85f; val pz = cz + sin(a) * 4.85f
                        box(px, fy, pz, 0.24f, 2.75f, 0.18f, tex(lime, 1.06f, 255))
                        box(px, fy + 2.75f, pz, 0.58f, 0.42f, 0.22f, tex(lime, 1.12f, 255))
                    }
                }
                for (side in intArrayOf(-1, 1)) {
                    val px = cx + side * 1.20f
                    box(px, fy, cz, 0.36f, 3.85f, 0.26f, tex(lime, 1.08f, 255))
                    box(px, fy + 3.85f, cz, 0.88f, 0.68f, 0.30f, tex(lime, 1.15f, 255))
                    box(px, fy + 1.55f, cz + 0.27f, 0.34f, 0.22f, 0.03f, 0xFF9A3412.toInt()) // bas-relief band
                }
                box(cx, fy, cz - 1.35f, 0.48f, 0.48f, 0.48f, tex(CadTexGenPreset.BASALT_MARBLE, 0.94f, 255))
                emitFlame(cx, fy + 0.48f, cz - 1.35f, 0.95f, flicker)
            }
            "maya_solstice_pyramid" -> {
                val lime = CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR
                box(cx, gy - 0.95f, cz, hw + 0.45f, foundH, hd + 0.45f, tex(lime, 0.92f, 255))
                box(cx, fy, cz - hd + wt * 0.5f, hw, wh, wt * 0.5f, tex(lime, 0.90f, 255))
                box(cx - hw + wt * 0.5f, fy, cz, wt * 0.5f, wh, hd, tex(lime, 0.98f, 255))
                box(cx + hw - wt * 0.5f, fy, cz, wt * 0.5f, wh, hd, tex(lime, 0.98f, 255))
                val pierW = (hw - fp.doorHalfWidthM) * 0.5f
                box(cx - fp.doorHalfWidthM - pierW, fy, cz + hd - wt * 0.5f, pierW, wh, wt * 0.5f, tex(lime, 1.02f, 255))
                box(cx + fp.doorHalfWidthM + pierW, fy, cz + hd - wt * 0.5f, pierW, wh, wt * 0.5f, tex(lime, 1.02f, 255))
                box(cx, fy + wh - 0.50f, cz + hd - wt * 0.5f, fp.doorHalfWidthM + 0.28f, 0.50f, wt * 0.55f, 0xFF065F46.toInt())
                emitCourses(lime, 7, innerRearZ, hw - wt, wh, 1.08f)
                box(cx, fy, cz - 0.80f, 0.88f, 0.62f, 0.42f, 0xFF0F766E.toInt()) // jade-inlaid equinox altar
                emitFlame(cx, fy + 0.62f, cz - 0.80f, 1.25f, flicker)
                for (t in 0 until 4) {
                    val f = 1f - t * 0.20f
                    box(cx, fy + wh + t * 0.92f, cz, hw * f, 0.92f, hd * f, tex(lime, 0.96f + t * 0.04f, roofAlpha))
                }
                for (s in -1..1 step 2) {
                    box(cx + s * 1.48f, fy - 0.1f, cz + hd + 0.85f, 0.34f, 0.52f, 0.56f, 0xFF475569.toInt()) // serpent plinths
                }
            }
            "classical_doric_sanctuary" -> {
                val mar = CadTexGenPreset.BASALT_MARBLE
                box(cx, gy - 0.95f, cz, hw + 0.55f, foundH, hd + 0.55f, 0xFFE2E8F0.toInt())
                box(cx, fy, cz, hw + 0.15f, 0.18f, hd + 0.15f, 0xFFF1F5F9.toInt())
                for (kx in -2..2) {
                    box(cx + kx * 2.45f, fy + 0.18f, cz - 4.05f, 0.26f, wh, 0.26f, 0xFFE5E7EB.toInt())
                    box(cx + kx * 2.45f, fy + 0.18f, cz + 4.05f, 0.26f, wh, 0.26f, 0xFFE5E7EB.toInt())
                }
                for (kz in intArrayOf(-1, 1)) {
                    box(cx - 5.05f, fy + 0.18f, cz + kz * 1.45f, 0.26f, wh, 0.26f, 0xFFE5E7EB.toInt())
                    box(cx + 5.05f, fy + 0.18f, cz + kz * 1.45f, 0.26f, wh, 0.26f, 0xFFE5E7EB.toInt())
                }
                val nW = 3.45f; val nD = 2.75f
                box(cx, fy + 0.18f, cz - nD + wt * 0.5f, nW, wh, wt * 0.5f, 0xFFCBD5E1.toInt())
                box(cx - nW + wt * 0.5f, fy + 0.18f, cz, wt * 0.5f, wh, nD, 0xFFD6DAE0.toInt())
                box(cx + nW - wt * 0.5f, fy + 0.18f, cz, wt * 0.5f, wh, nD, 0xFFD6DAE0.toInt())
                val pW = (nW - fp.doorHalfWidthM) * 0.5f
                box(cx - fp.doorHalfWidthM - pW, fy + 0.18f, cz + nD - wt * 0.5f, pW, wh, wt * 0.5f, 0xFFD6DAE0.toInt())
                box(cx + fp.doorHalfWidthM + pW, fy + 0.18f, cz + nD - wt * 0.5f, pW, wh, wt * 0.5f, 0xFFD6DAE0.toInt())
                box(cx, fy + 0.20f, cz - 0.85f, 0.48f, 0.65f, 0.48f, tex(CadTexGenPreset.BRUSHED_BRASS, 1.05f, 255))
                emitFlame(cx, fy + 0.85f, cz - 0.85f, 1.15f, flicker)
                box(cx, fy + wh + 0.18f, cz, hw + 0.22f, 0.52f, hd + 0.22f, tex(mar, 1.18f, roofAlpha))
            }
            "ellora_kailasa_rock_temple" -> {
                SenviaSavannaIndiaAndCompositeRelief.emitCarvedTempleAndEmbossedFriezes3D(
                    fp = fp,
                    isElloraHeritage = true,
                    roofAlpha = roofAlpha,
                    flicker = flicker,
                    box = box,
                    emitFlame = emitFlame,
                    tex = tex,
                )
            }
            "meghalaya_living_root_sanctuary" -> {
                val bam = CadTexGenPreset.BAMBOO_CULM_WATTLE
                val rt = CadTexGenPreset.FICUS_LIVING_ROOT_WEAVE
                box(cx, gy - 0.95f, cz, hw + 0.55f, foundH, hd + 0.55f, tex(CadTexGenPreset.BASALT_MARBLE, 0.92f, 255))
                for (s in intArrayOf(-1, 1)) {
                    box(cx + s * 4.1f, fy - 0.45f, cz - 3.2f, 0.42f, 3.85f, 0.42f, tex(rt, 0.96f, 255))
                    box(cx + s * 4.1f, fy - 0.45f, cz + 3.2f, 0.42f, 3.85f, 0.42f, tex(rt, 0.96f, 255))
                }
                box(cx, fy, cz - 0.9f, 1.2f, 0.42f, 0.9f, tex(bam, 1.05f, 255))
                emitFlame(cx, fy + 0.42f, cz - 0.9f, 1.1f, flicker)
                box(cx, fy + wh, cz, hw, 0.28f, hd, tex(rt, 1.08f, roofAlpha))
            }
            "jiangnan_woodblock_scriptorium" -> {
                // Huizhou whitewashed masonry walls, dark cedar pillars, horse-head matouqiang gable trim,
                // mulberry paper-drying racks, pearwood block-carving bench & movable-type press!
                val plaster = CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR
                val wood = CadTexGenPreset.CEDAR_WOOD
                box(cx, gy - 0.95f, cz, hw + 0.55f, foundH, hd + 0.55f, tex(CadTexGenPreset.BASALT_MARBLE, 0.94f, 255))
                box(cx, fy, cz, hw - wt, 0.04f, hd - wt, tex(CadTexGenPreset.BASALT_MARBLE, 1.10f, 255))
                box(cx, fy, cz - hd + wt * 0.5f, hw, wh, wt * 0.5f, tex(plaster, 1.18f, 255))
                box(cx - hw + wt * 0.5f, fy, cz, wt * 0.5f, wh, hd, tex(plaster, 1.14f, 255))
                box(cx + hw - wt * 0.5f, fy, cz, wt * 0.5f, wh, hd, tex(plaster, 1.14f, 255))
                val pierW = (hw - fp.doorHalfWidthM) * 0.5f
                box(cx - fp.doorHalfWidthM - pierW, fy, cz + hd - wt * 0.5f, pierW, wh, wt * 0.5f, tex(plaster, 1.16f, 255))
                box(cx + fp.doorHalfWidthM + pierW, fy, cz + hd - wt * 0.5f, pierW, wh, wt * 0.5f, tex(plaster, 1.16f, 255))
                // Dark timber corner columns & lintel
                for (sxP in intArrayOf(-1, 1)) {
                    for (szP in intArrayOf(-1, 1)) {
                        box(cx + sxP * (hw - 0.14f), fy, cz + szP * (hd - 0.14f), 0.14f, wh + 0.05f, 0.14f, tex(wood, 0.72f, 255))
                    }
                }
                // Stepped Huizhou horse-head gable caps (matouqiang)
                for (sxP in intArrayOf(-1, 1)) {
                    box(cx + sxP * (hw + 0.05f), fy + wh, cz, 0.18f, 0.72f, hd + 0.25f, tex(CadTexGenPreset.BASALT_MARBLE, 0.65f, roofAlpha))
                    box(cx + sxP * (hw + 0.05f), fy + wh + 0.72f, cz, 0.22f, 0.36f, hd * 0.55f, tex(CadTexGenPreset.BASALT_MARBLE, 0.58f, roofAlpha))
                }
                // Paper-drying xuan-paper rack along rear wall
                box(cx, fy + 1.18f, innerRearZ + 0.06f, 2.25f, 0.92f, 0.04f, 0xFFF3EAD8.toInt())
                for (rx in floatArrayOf(-1.5f, 0f, 1.5f)) {
                    box(cx + rx, fy, innerRearZ + 0.06f, 0.06f, 2.15f, 0.06f, tex(wood, 0.78f, 255))
                }
                // West pearwood block-carving bench + East movable-type screw/baren press
                box(cx - 2.0f, fy, cz - 1.0f, 0.72f, 0.80f, 0.48f, tex(wood, 1.08f, 255))
                box(cx - 2.0f, fy + 0.80f, cz - 1.0f, 0.46f, 0.06f, 0.30f, 0xFFC89B62.toInt())
                box(cx + 2.0f, fy, cz - 1.0f, 0.72f, 0.82f, 0.48f, tex(wood, 0.92f, 255))
                box(cx + 2.0f, fy + 0.82f, cz - 1.0f, 0.52f, 0.14f, 0.36f, 0xFF2B2D30.toInt())
                box(cx, fy + 0.04f, cz + 0.35f, 0.26f, 0.34f, 0.26f, tex(CadTexGenPreset.BRUSHED_BRASS, 1.02f, 255))
                emitFlame(cx, fy + 0.38f, cz + 0.35f, 1.15f, flicker)
                // Dark tiled sloped roof canopy (cutaway alpha when Steward enters)
                box(cx, fy + wh, cz, hw + 0.35f, 0.22f, hd + 0.32f, tex(CadTexGenPreset.BASALT_MARBLE, 0.52f, roofAlpha))
                box(cx, fy + wh + 0.22f, cz, hw * 0.68f, 0.52f, hd * 0.68f, tex(CadTexGenPreset.BASALT_MARBLE, 0.46f, roofAlpha))
            }
            else -> { // paleolithic_cave_fresco — terraced karst hillside massif + multi-wall frescoes
                val rock = CadTexGenPreset.BASALT_MARBLE
                box(cx, gy - 0.95f, cz, hw + 0.85f, foundH, hd + 0.85f, 0xFF786B5D.toInt())
                box(cx, fy, cz - hd + wt * 0.5f, hw, wh, wt * 0.5f, tex(rock, 0.95f, 255))
                box(cx - hw + wt * 0.5f, fy, cz, wt * 0.5f, wh, hd, tex(rock, 0.90f, 255))
                box(cx + hw - wt * 0.5f, fy, cz, wt * 0.5f, wh, hd, tex(rock, 0.90f, 255))
                val pierW = (hw - fp.doorHalfWidthM) * 0.5f
                box(cx - fp.doorHalfWidthM - pierW, fy, cz + hd - wt * 0.5f, pierW, wh, wt * 0.5f, tex(rock, 0.86f, 255))
                box(cx + fp.doorHalfWidthM + pierW, fy, cz + hd - wt * 0.5f, pierW, wh, wt * 0.5f, tex(rock, 0.86f, 255))
                emitCourses(rock, 6, innerRearZ, hw - wt, wh, 1.24f)
                box(cx, fy + 0.65f, innerRearZ + 0.02f, hw - wt - 0.25f, 2.05f, 0.02f, 0xFFD9C5A0.toInt())
                val fz = innerRearZ + 0.05f
                // Red-ochre charging aurochs, yellow steppe horse, charcoal stag & hand stencils
                box(cx, fy + 1.38f, fz, 0.78f, 0.34f, 0.02f, 0xFFC2410C.toInt())
                box(cx - 0.32f, fy + 1.72f, fz, 0.28f, 0.20f, 0.02f, 0xFF9A3412.toInt())
                box(cx - 0.88f, fy + 1.54f, fz, 0.24f, 0.18f, 0.02f, 0xFF9A3412.toInt())
                for (hx in floatArrayOf(-0.98f, -0.78f)) box(cx + hx, fy + 1.76f, fz, 0.05f, 0.26f, 0.02f, 0xFF3E2723.toInt())
                for (lx in floatArrayOf(-0.58f, -0.34f, 0.34f, 0.58f)) box(cx + lx, fy + 0.92f, fz, 0.06f, 0.46f, 0.02f, 0xFF7C2D12.toInt())
                box(cx - 2.35f, fy + 1.32f, fz, 0.56f, 0.24f, 0.02f, 0xFFD97706.toInt())
                box(cx - 1.85f, fy + 1.54f, fz, 0.16f, 0.28f, 0.02f, 0xFFB45309.toInt())
                for (lx in floatArrayOf(-2.72f, -2.54f, -2.10f, -1.94f)) box(cx + lx, fy + 0.92f, fz, 0.05f, 0.40f, 0.02f, 0xFF78350F.toInt())
                box(cx + 2.25f, fy + 1.34f, fz, 0.52f, 0.22f, 0.02f, 0xFF292524.toInt())
                box(cx + 2.66f, fy + 1.56f, fz, 0.14f, 0.30f, 0.02f, 0xFF292524.toInt())
                box(cx + 2.58f, fy + 1.90f, fz, 0.26f, 0.05f, 0.02f, 0xFF1C1917.toInt())
                for (ax in floatArrayOf(2.40f, 2.74f)) box(cx + ax, fy + 1.95f, fz, 0.04f, 0.26f, 0.02f, 0xFF1C1917.toInt())
                for (lx in floatArrayOf(1.88f, 2.08f, 2.44f, 2.62f)) box(cx + lx, fy + 0.92f, fz, 0.05f, 0.42f, 0.02f, 0xFF1C1917.toInt())
                // Stalagmites & twin carved stone tallow lamps
                box(cx - 2.65f, fy, cz - 0.85f, 0.26f, 1.35f, 0.26f, 0xFFA8A29E.toInt())
                box(cx + 2.65f, fy, cz - 0.65f, 0.24f, 1.15f, 0.24f, 0xFFA8A29E.toInt())
                for (s in intArrayOf(-1, 1)) {
                    box(cx + s * 1.15f, fy + 0.04f, cz + 0.35f, 0.26f, 0.32f, 0.26f, 0xFFB8AD9A.toInt())
                    emitFlame(cx + s * 1.15f, fy + 0.36f, cz + 0.35f, 1.15f, flicker)
                }
                // Stepped karst cliff massif burying roof
                box(cx, fy + wh, cz + 0.15f, hw + 0.95f, 0.85f, hd + 0.75f, tex(rock, 0.90f, roofAlpha))
                box(cx, fy + wh + 0.85f, cz - 0.35f, hw * 0.78f, 1.15f, hd * 0.75f, tex(rock, 0.84f, roofAlpha))
            }
        }
    }
}
