package com.senvia.workspace.grove

import android.content.Context
import android.view.View
import android.widget.Toast
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import kotlin.math.abs

/**
 * Categorized Sanctuary Traversal Dropdown Menu replacing incremental `activeBiome.next()` cycling.
 * Allows direct 1-tap travel to any of the 18 biome/World Heritage sectors, dry landmark approaches,
 * gateway crossings, camera modes, and seasons.
 */
object SanctuaryTraversalDropdownMenu {
    private val CORE_AMERICAS_BIOMES: List<GroveBiomeEnvironment> = listOf(
        GroveBiomeEnvironment.PNW_SANCTUARY_FOREST,
        GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER,
        GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW,
        GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE,
        GroveBiomeEnvironment.SONORAN_ARID_DESERT,
        GroveBiomeEnvironment.RED_ROCK_CANYON_MESA,
        GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD,
        GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID,
        GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU,
    )

    private val HERITAGE_WORLD_BIOMES: List<GroveBiomeEnvironment> = listOf(
        GroveBiomeEnvironment.AFRICAN_ACACIA_SAVANNA,
        GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST,
        GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE,
        GroveBiomeEnvironment.NILE_GIZA_LIMESTONE_PLATEAU,
        GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE,
        GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND,
        GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS,
        GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY,
        GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY,
    )

    fun traverseToBiomeOrSector(
        context: Context?,
        sim: SanctuaryGroveSimulation,
        targetBiome: GroveBiomeEnvironment? = null,
        targetCoords: Pair<Int, Int>? = null,
        onApplied: () -> Unit = {},
    ) {
        if (context != null) {
            runCatching { SenviaNoaaBiomeAndWorldManager.saveCurrentSectorEntity(context, sim) }
        }
        val coords = targetCoords
            ?: SenviaNoaaBiomeAndWorldManager.canonicalSectorCoordsForBiome(targetBiome ?: SenviaNoaaBiomeAndWorldManager.activeBiome)
        SenviaNoaaBiomeAndWorldManager.loadOrGenerateSectorEntity(context, sim, coords.first, coords.second)

        if (targetBiome != null && SenviaNoaaBiomeAndWorldManager.activeBiome != targetBiome) {
            SenviaNoaaBiomeAndWorldManager.activeBiome = targetBiome
            SenviaNoaaBiomeAndWorldManager.noaaStationCode = targetBiome.noaaStationId
            SenviaNoaaBiomeAndWorldManager.noaaTempC = targetBiome.defaultTempC
            SenviaNoaaBiomeAndWorldManager.noaaHumidity01 = targetBiome.defaultHumidity01
            SenviaNoaaBiomeAndWorldManager.noaaWindSpeedMps = targetBiome.defaultWindMps
            val autoHeritage = SenviaWorldHeritageAndSiteGrading.defaultHeritageLocaleForBiome(targetBiome)
            SenviaWorldHeritageAndSiteGrading.activateHeritageOrBiomeSite(sim, autoHeritage)
            val hSpec = SenviaBiomeStructuresAndWorldHeritage.findHeritageLocale(autoHeritage)
            sim.solarTracker.chronometer.latitudeDeg = hSpec?.latDeg ?: targetBiome.latitudeDeg
            sim.solarTracker.chronometer.longitudeDeg = hSpec?.lonDeg ?: targetBiome.longitudeDeg
            SenviaNoaaBiomeAndWorldManager.applyProceduralSectorToSimulation(sim, coords.first, coords.second)
            if (context != null) {
                runCatching { SenviaNoaaBiomeAndWorldManager.saveCurrentSectorEntity(context, sim) }
            }
        }

        val extX = sim.fieldRegistry.worldExtentX()
        val extZ = sim.fieldRegistry.worldExtentZ()
        var sx = extX * 0.50f
        var sz = extZ * 0.72f
        val fp = SenviaEnterableBuildingInteriors.computePlacement(sim.fieldRegistry, SenviaNoaaBiomeAndWorldManager.activeBiome)
        if (abs(sx - fp.centerX) < fp.halfW + 1.0f && abs(sz - fp.centerZ) < fp.halfD + 1.0f) {
            sz = (fp.centerZ + fp.halfD + 1.6f).coerceIn(2.0f, extZ - 2.0f)
        }
        sim.steward.x = sx.coerceIn(2.0f, extX - 2.0f)
        sim.steward.z = sz.coerceIn(2.0f, extZ - 2.0f)
        sim.steward.y = sim.fieldRegistry.terrainHeightAt(sim.steward.x, sim.steward.z)
        sim.thirdPersonRig.snapBehindSteward(
            sim.steward,
            sim.fieldRegistry,
            sim.volumetricCycle,
            sim.resolutionHierarchy.activeCameraZoom,
        )
        sim.stepSimulation()
        onApplied()
    }

    fun showDropdown(
        context: Context,
        anchor: View,
        viewportView: GroveViewportCanvasView,
        sim: SanctuaryGroveSimulation,
        initialCategoryIdx: Int = 0,
        onApplied: () -> Unit,
    ) {
        val reg = sim.fieldRegistry
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val curSx = SenviaNoaaBiomeAndWorldManager.sectorX
        val curSz = SenviaNoaaBiomeAndWorldManager.sectorZ

        fun biomeItems(biomes: List<GroveBiomeEnvironment>): List<SenviaTwoLayerToolboxPopup.ToolboxItem> =
            biomes.map { b ->
                val c = SenviaNoaaBiomeAndWorldManager.canonicalSectorCoordsForBiome(b)
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = {
                        val star = if (SenviaNoaaBiomeAndWorldManager.activeBiome == b) "★ " else ""
                        "$star(${c.first},${c.second}) ${b.title}"
                    },
                    activeProvider = { SenviaNoaaBiomeAndWorldManager.activeBiome == b },
                    accentArgb = if (SenviaNoaaBiomeAndWorldManager.activeBiome == b) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN,
                    closeOnSelect = true,
                ) {
                    traverseToBiomeOrSector(context, sim, targetBiome = b, targetCoords = c, onApplied = onApplied)
                    Toast.makeText(context, SenviaNoaaBiomeAndWorldManager.lastTransitionBanner, Toast.LENGTH_SHORT).show()
                }
            }

        val walkAndGateways = buildList {
            add(
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🏛 Walk → Active Structure Doorway" },
                    accentArgb = SenviaUiChrome.ACCENT_GOLD,
                    closeOnSelect = true,
                ) {
                    val fp = SenviaEnterableBuildingInteriors.computePlacement(reg, SenviaNoaaBiomeAndWorldManager.activeBiome)
                    sim.commandStewardWalkTo(fp.centerX, (fp.centerZ + fp.halfD + 1.15f).coerceIn(2f, extZ - 2f))
                }
            )
            add(SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌊 Walk → Pond Hollow" }, accentArgb = SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) {
                sim.commandStewardWalkTo(extX * 0.28f, extZ * 0.34f)
            })
            add(SenviaTwoLayerToolboxPopup.ToolboxItem({ "☀ Walk → Sunlit Clearing" }, accentArgb = SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) {
                sim.commandStewardWalkTo(extX * 0.56f, extZ * 0.64f)
            })
            add(SenviaTwoLayerToolboxPopup.ToolboxItem({ "🕯 Walk → Candle Hearth Alcove" }, accentArgb = SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) {
                sim.commandStewardWalkTo(extX * 0.28f, extZ * 0.80f)
            })
            add(SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌲 Walk → Wind Ridge" }, accentArgb = 0xFF34D399.toInt(), closeOnSelect = true) {
                sim.commandStewardWalkTo(extX * 0.74f, extZ * 0.32f)
            })
            add(SenviaTwoLayerToolboxPopup.ToolboxItem({ "📚 Walk → Stone Grove Library" }, accentArgb = SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) {
                sim.commandStewardWalkTo(sim.stoneGroveLibrary.centerX, sim.stoneGroveLibrary.centerZ + 3.2f)
            })
            for ((dirLabel, dx, dz) in listOf(
                Triple("⬆ North Gateway", 0, -1),
                Triple("⬇ South Gateway", 0, 1),
                Triple("⬅ West Gateway", -1, 0),
                Triple("➡ East Gateway", 1, 0),
            )) {
                val nBiome = SenviaNoaaBiomeAndWorldManager.neighborBiomeForEdge(dx, dz)
                val nsx = curSx + dx
                val nsz = curSz + dz
                add(
                    SenviaTwoLayerToolboxPopup.ToolboxItem(
                        labelProvider = { "$dirLabel ($nsx,$nsz) → ${nBiome.title}" },
                        accentArgb = 0xFF34D399.toInt(),
                        closeOnSelect = true,
                    ) {
                        traverseToBiomeOrSector(context, sim, targetBiome = null, targetCoords = nsx to nsz, onApplied = onApplied)
                        Toast.makeText(context, SenviaNoaaBiomeAndWorldManager.lastTransitionBanner, Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }

        val cameraAndSeason = buildList {
            for (cm in GroveCameraMode.values()) {
                add(
                    SenviaTwoLayerToolboxPopup.ToolboxItem(
                        labelProvider = { "📷 Camera: ${cm.label}" },
                        activeProvider = { viewportView.cameraMode == cm },
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                    ) {
                        viewportView.cameraMode = cm
                        if (cm == GroveCameraMode.THIRD_PERSON) {
                            sim.thirdPersonRig.updateRig(sim.steward, sim.fieldRegistry, sim.volumetricCycle, viewportView.cameraZoom, false)
                        }
                    }
                )
            }
            for (season in GroveSeason.values()) {
                add(
                    SenviaTwoLayerToolboxPopup.ToolboxItem(
                        labelProvider = { "🌦 Season: ${season.label}" },
                        activeProvider = { sim.microEcology.currentSeason == season },
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                    ) {
                        sim.microEcology.setManualSeason(season)
                        SenviaNoaaBiomeAndWorldManager.activeSeason = season
                        sim.fractalGrowthSolver.activeSeason = season
                        sim.fractalGrowthSolver.activePhenology = sim.microEcology.phenology
                        sim.solarTracker.updateFromDiurnalAndSeason(sim.diurnalPhase, season)
                        sim.stepSimulation()
                    }
                )
            }
        }

        val categories = listOf(
            SenviaTwoLayerToolboxPopup.ToolboxCategory("🌲 Core Biomes (9)", 0xFF34D399.toInt(), biomeItems(CORE_AMERICAS_BIOMES)),
            SenviaTwoLayerToolboxPopup.ToolboxCategory("🏛 Heritage & World (9)", SenviaUiChrome.ACCENT_GOLD, biomeItems(HERITAGE_WORLD_BIOMES)),
            SenviaTwoLayerToolboxPopup.ToolboxCategory("🚶 Walk & Gateways", SenviaUiChrome.PRIMARY_CYAN, walkAndGateways),
            SenviaTwoLayerToolboxPopup.ToolboxCategory("📷 Camera & Season", SenviaUiChrome.ACCENT_GOLD, cameraAndSeason),
        )

        SenviaTwoLayerToolboxPopup.show(
            context = context,
            anchor = anchor,
            title = "🧭 SANCTUARY TRAVERSAL // 18 AREAS & LANDMARKS",
            categories = categories,
            initialCategoryIdx = initialCategoryIdx.coerceIn(0, categories.lastIndex),
            onAnyActionApplied = onApplied,
        )
    }
}
