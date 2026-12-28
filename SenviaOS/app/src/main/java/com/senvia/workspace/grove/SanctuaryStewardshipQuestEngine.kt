package com.senvia.workspace.grove

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Classic 90s Sierra-Style Educational Stewardship & Persistent Progression Engine for Sanctuary Grove.
 *
 * Inspired by classic educational adventure games (EcoQuest, King's Quest, Quest for Glory):
 *  - Real tools discovered across distinct Sanctuary sectors (`Crosscut Saw`, `Stone Chisel & Mallet`,
 *    `Cast-Iron Kettle`, `Kyoto Glazed Teacup`, `Pruning Shears & Hemp Rope`).
 *  - Real physical problems & incrementally harder craft solutions retained permanently across returns:
 *      Tier 1 (Sector 0,0): Clear fallen cedar trunk blocking East Trail -> saw rounds -> store wood in Timber Woodshed.
 *      Tier 2 (Sector 1,0 -> 0,0): Find Chisel & Mallet at Basalt Quarry Ridge -> cleave 3 basalt paving slabs -> replace broken path tiles.
 *      Tier 3 (Sector 0,-1 & -1,0 -> 0,0): Retrieve Cast-Iron Kettle (North Spring) -> fill at stream -> boil water to 100C on Hearth ->
 *             retrieve Ceramic Teacup (West Grove) -> pour boiled water to steep steaming hot 88C Uji Matcha tea!
 *      Tier 4 (Outer Sectors |sx|+|sz| >= 1, South/Coastal): Find Pruning Shears & Rope -> clear thorny brambles ->
 *             rebuild weathered creek footbridge using stored wood + cut stone + rope!
 */
object SanctuaryStewardshipQuestEngine {
    private const val PREFS = "senvia_sanctuary_stewardship_v1"
    private const val KEY_JSON = "stewardship_state_json"

    // Persistent Tool & Item Inventory
    @Volatile var hasBrassLantern: Boolean = false
    @Volatile var hasCrosscutSaw: Boolean = false
    @Volatile var hasStoneChisel: Boolean = false
    @Volatile var hasIronKettle: Boolean = false
    @Volatile var kettleWaterFilled: Boolean = false
    @Volatile var kettleWaterBoiled: Boolean = false
    @Volatile var hasCeramicTeacup: Boolean = false
    @Volatile var teacupPlacedAtTable: Boolean = false
    @Volatile var teaBrewedSteaming: Boolean = false
    @Volatile var hasPruningRope: Boolean = false

    // Persistent Materials & World Restoration Progress
    @Volatile var carriedWoodLogs: Int = 0
    @Volatile var shedStoredWoodLogs: Int = 0
    @Volatile var carriedCutStones: Int = 0
    @Volatile var repairedPathTilesCount: Int = 0
    @Volatile var fallenCedarCleared: Boolean = false
    @Volatile var brokenFlagstonesRepaired: Boolean = false
    @Volatile var outerBramblesCleared: Boolean = false
    @Volatile var creekBridgeRepaired: Boolean = false

    @Volatile private var loaded: Boolean = false
    private val unlockedLessons = LinkedHashSet<String>()
    private val observedWildlifeNotes = LinkedHashSet<String>()

    /**
     * Records a quiet Sierra-style naturalist field observation when the Steward calmly watches
     * wildlife in their natural habitat without startling them (zero floating balloons!).
     */
    fun recordCalmWildlifeObservation(speciesId: String, displayName: String, biomeTitle: String, isPlaying: Boolean) {
        val low = speciesId.lowercase(Locale.US)
        val note = when {
            isPlaying && low.contains("tamiasciurus") -> "$displayName ($biomeTitle): Play-chasing partner in spiral conifer sprints — honing agility & territorial caching."
            isPlaying && low.contains("lontra") -> "$displayName ($biomeTitle): Figure-8 shoreline play-tumbling — social bonding & hydro-foraging skill."
            isPlaying && (low.contains("vulpes") || low.contains("lycalopex")) -> "$displayName ($biomeTitle): Play-bowing & pounce-bounding — practicing silent mousing arcs."
            isPlaying && (low.contains("odocoileus") || low.contains("cervus") || low.contains("lama")) -> "$displayName ($biomeTitle): Gentle social nuzzling & calm herd trot — reinforcing family safety."
            isPlaying && (low.contains("sylvilagus") || low.contains("lepus")) -> "$displayName ($biomeTitle): Joyful binky play-hops in clover — sign of a low-stress sanctuary clearing."
            isPlaying && low.contains("puma") -> "$displayName ($biomeTitle): Puma cub play-stalking beside its mother — developing silent ambush balance."
            low.contains("tamiasciurus") -> "$displayName ($biomeTitle): Douglas Squirrel upright cone-nibbling with tufted ears & curled plumed tail."
            low.contains("lontra") -> "$displayName ($biomeTitle): Coastal River Otter basking calmly on the bank between clean-water dives."
            low.contains("gopherus") -> "$displayName ($biomeTitle): Sonoran Desert Tortoise thermoregulating steadily in arid canyon sun."
            low.contains("cervus_nippon") -> "$displayName ($biomeTitle): Kyoto Sika Deer grazing peacefully beneath swaying moso bamboo."
            low.contains("lama_guanicoe") -> "$displayName ($biomeTitle): Patagonian Guanaco standing serene watch over the glacial fjord valley."
            low.contains("ardea_alba") -> "$displayName ($biomeTitle): Bayou Great Egret poised motionless along shallow cypress waters."
            low.contains("nasua") -> "$displayName ($biomeTitle): White-Nosed Coati foraging leaf litter with its banded tail raised."
            low.contains("lepus") -> "$displayName ($biomeTitle): Alpine Snowshoe Hare loafing quietly in mountain meadow cover."
            else -> "$displayName ($biomeTitle): Observed calmly in natural habitat without alarm."
        }
        synchronized(observedWildlifeNotes) {
            if (observedWildlifeNotes.size < 40) observedWildlifeNotes.add(note)
        }
    }

    /**
     * Logs a notable interspecies behavioral interaction (alarm cascades, symbiotic scouting, shoreline yielding).
     */
    fun recordInterspeciesObservation(summary: String) {
        val clean = summary.trim()
        if (clean.isEmpty()) return
        synchronized(observedWildlifeNotes) {
            if (observedWildlifeNotes.size < 40) observedWildlifeNotes.add("Interspecies: $clean")
        }
    }

    data class StewardshipPrompt(
        val id: String,
        val buttonLabel: String,
        val worldX: Float,
        val worldZ: Float,
        val distM: Float,
        val accentArgb: Int,
    )

    data class StewardshipActionResult(
        val title: String,
        val storyText: String,
        val scienceFact: String,
        val shortToast: String,
    )

    private fun stateDiskFile(context: Context): File {
        val dir = File(AndroidWorkspaceStorage(context.applicationContext).sharedRoot(), "Sanctuary")
        runCatching { dir.mkdirs() }
        return File(dir, "stewardship_progress_v1.json")
    }

    fun ensureLoaded(context: Context) {
        if (loaded) return
        val appCtx = context.applicationContext
        val diskRaw = runCatching {
            val f = stateDiskFile(appCtx)
            if (f.isFile && f.length() in 2L..65_536L) f.readText(Charsets.UTF_8) else ""
        }.getOrDefault("")
        val prefRaw = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_JSON, "").orEmpty()
        val raw = if (diskRaw.length >= prefRaw.length) diskRaw else prefRaw
        if (raw.isNotBlank()) {
            runCatching {
                val o = JSONObject(raw)
                hasBrassLantern = o.optBoolean("hasBrassLantern", false)
                hasCrosscutSaw = o.optBoolean("hasCrosscutSaw", false)
                hasStoneChisel = o.optBoolean("hasStoneChisel", false)
                hasIronKettle = o.optBoolean("hasIronKettle", false)
                kettleWaterFilled = o.optBoolean("kettleWaterFilled", false)
                kettleWaterBoiled = o.optBoolean("kettleWaterBoiled", false)
                hasCeramicTeacup = o.optBoolean("hasCeramicTeacup", false)
                teacupPlacedAtTable = o.optBoolean("teacupPlacedAtTable", false)
                teaBrewedSteaming = o.optBoolean("teaBrewedSteaming", false)
                hasPruningRope = o.optBoolean("hasPruningRope", false)
                carriedWoodLogs = o.optInt("carriedWoodLogs", 0).coerceIn(0, 12)
                shedStoredWoodLogs = o.optInt("shedStoredWoodLogs", 0).coerceIn(0, 24)
                carriedCutStones = o.optInt("carriedCutStones", 0).coerceIn(0, 12)
                repairedPathTilesCount = o.optInt("repairedPathTilesCount", 0).coerceIn(0, 3)
                fallenCedarCleared = o.optBoolean("fallenCedarCleared", false)
                brokenFlagstonesRepaired = o.optBoolean("brokenFlagstonesRepaired", false)
                outerBramblesCleared = o.optBoolean("outerBramblesCleared", false)
                creekBridgeRepaired = o.optBoolean("creekBridgeRepaired", false)
                val arr = o.optJSONArray("lessons")
                unlockedLessons.clear()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "").trim()
                        if (s.isNotEmpty()) unlockedLessons.add(s)
                    }
                }
                val wArr = o.optJSONArray("wildlifeNotes")
                synchronized(observedWildlifeNotes) {
                    observedWildlifeNotes.clear()
                    if (wArr != null) {
                        for (i in 0 until wArr.length()) {
                            val s = wArr.optString(i, "").trim()
                            if (s.isNotEmpty()) observedWildlifeNotes.add(s)
                        }
                    }
                }
                SenviaStewardshipCraftAndScriptorium.loadFromJsonObject(o.optJSONObject("craftLineage"))
            }
        }
        loaded = true
    }

    fun saveState(context: Context) {
        val appCtx = context.applicationContext
        val o = JSONObject()
            .put("hasBrassLantern", hasBrassLantern)
            .put("hasCrosscutSaw", hasCrosscutSaw)
            .put("hasStoneChisel", hasStoneChisel)
            .put("hasIronKettle", hasIronKettle)
            .put("kettleWaterFilled", kettleWaterFilled)
            .put("kettleWaterBoiled", kettleWaterBoiled)
            .put("hasCeramicTeacup", hasCeramicTeacup)
            .put("teacupPlacedAtTable", teacupPlacedAtTable)
            .put("teaBrewedSteaming", teaBrewedSteaming)
            .put("hasPruningRope", hasPruningRope)
            .put("carriedWoodLogs", carriedWoodLogs)
            .put("shedStoredWoodLogs", shedStoredWoodLogs)
            .put("carriedCutStones", carriedCutStones)
            .put("repairedPathTilesCount", repairedPathTilesCount)
            .put("fallenCedarCleared", fallenCedarCleared)
            .put("brokenFlagstonesRepaired", brokenFlagstonesRepaired)
            .put("outerBramblesCleared", outerBramblesCleared)
            .put("creekBridgeRepaired", creekBridgeRepaired)
            .put("lessons", JSONArray(unlockedLessons.toList()))
            .put("wildlifeNotes", JSONArray(synchronized(observedWildlifeNotes) { observedWildlifeNotes.toList() }))
            .put("craftLineage", SenviaStewardshipCraftAndScriptorium.toJsonObject())
        val text = o.toString()
        appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_JSON, text).apply()
        runCatching {
            val f = stateDiskFile(appCtx)
            f.parentFile?.mkdirs()
            f.writeText(text, Charsets.UTF_8)
        }
    }

    fun completedQuestCount(): Int {
        var c = 0
        if (fallenCedarCleared && shedStoredWoodLogs >= 3) c++
        if (brokenFlagstonesRepaired) c++
        if (teaBrewedSteaming) c++
        if (creekBridgeRepaired) c++
        return c
    }

    // World coordinates normalized to the active Sanctuary sector extent (extX, extZ)
    fun woodshedXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.30f) to (extZ * 0.74f)
    fun lanternPickupXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.27f) to (extZ * 0.66f)
    fun sawXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.35f) to (extZ * 0.70f)
    fun fallenLogXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.74f) to (extZ * 0.50f)
    fun brokenTilesXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.45f) to (extZ * 0.36f)
    fun hearthTeaTableXZ(sim: SanctuaryGroveSimulation, extX: Float, extZ: Float): Pair<Float, Float> =
        if (sim.kyotoTeahouse.presentInSector) {
            sim.kyotoTeahouse.centerX to (sim.kyotoTeahouse.centerZ + 0.55f)
        } else {
            (extX * 0.25f) to (extZ * 0.75f)
        }
    fun chiselXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.62f) to (extZ * 0.44f)
    fun quarryXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.76f) to (extZ * 0.36f)
    fun kettleXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.52f) to (extZ * 0.42f)
    fun teacupXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.46f) to (extZ * 0.54f)
    fun pruningRopeXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.38f) to (extZ * 0.62f)
    fun bramblesXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.54f) to (extZ * 0.46f)
    fun bridgeXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.50f) to (extZ * 0.32f)

    /**
     * Gentle physical path obstruction: while the fallen cedar blocks the East Trail in Sector (0,0),
     * pushes the Steward cleanly back from the log trunk so clearing it feels genuinely meaningful!
     */
    fun applyPathObstacleCollision(sim: SanctuaryGroveSimulation, sx: Int, sz: Int) {
        val reg = sim.fieldRegistry
        val st = sim.steward
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        if (sx == 0 && sz == 0 && !fallenCedarCleared) {
            val (lx, lz) = fallenLogXZ(extX, extZ)
            val dx = st.x - lx
            val dz = st.z - lz
            val d = hypot(dx, dz)
            if (d < 0.95f && d > 1e-4f) {
                st.x = (lx + (dx / d) * 0.96f).coerceIn(0.4f, extX - 0.4f)
                st.z = (lz + (dz / d) * 0.96f).coerceIn(0.4f, extZ - 0.4f)
            }
        }
        if (sz > 0 && !outerBramblesCleared) {
            val (bx, bz) = bramblesXZ(extX, extZ)
            val dx = st.x - bx
            val dz = st.z - bz
            val d = hypot(dx, dz)
            if (d < 1.05f && d > 1e-4f) {
                st.x = (bx + (dx / d) * 1.06f).coerceIn(0.4f, extX - 0.4f)
                st.z = (bz + (dz / d) * 1.06f).coerceIn(0.4f, extZ - 0.4f)
            }
        }
    }

    /**
     * Evaluates the nearest Sierra-style interactive tool, obstacle, or restoration station within reach (2.75m).
     */
    fun findNearestAction(sim: SanctuaryGroveSimulation, sx: Int, sz: Int): StewardshipPrompt? {
        val reg = sim.fieldRegistry
        val st = sim.steward
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val cands = ArrayList<StewardshipPrompt>()
        fun offer(id: String, lbl: String, wx: Float, wz: Float, accent: Int, reach: Float = 2.75f) {
            val dist = hypot(st.x - wx, st.z - wz)
            if (dist <= reach) cands.add(StewardshipPrompt(id, lbl, wx, wz, dist, accent))
        }

        // --- GLOBAL BRASS LANTERN DISCOVERY (Any sector: Shrine Pedestal in 0,0 OR any sanctuary candle/lit lantern!) ---
        if (!hasBrassLantern) {
            if (sx == 0 && sz == 0) {
                val (wx, wz) = lanternPickupXZ(extX, extZ)
                offer("PICK_LANTERN", "🏮 Take Steward's Brass Lantern", wx, wz, 0xFFFDE047.toInt(), reach = 3.8f)
            }
            for (art in sim.sanctuaryArtifacts) {
                if (art.id == "sanctuary_candle_lantern" || art.isLit) {
                    offer("PICK_LANTERN", "🏮 Take Steward's Brass Lantern", art.x, art.z, 0xFFFDE047.toInt(), reach = 3.8f)
                }
            }
        }

        // --- SECTOR (0, 0): Central Sanctuary Clearing ---
        if (sx == 0 && sz == 0) {
            if (!hasCrosscutSaw) {
                val (wx, wz) = sawXZ(extX, extZ)
                offer("PICK_SAW", "🪚 Take Crosscut Saw", wx, wz, 0xFFF59E0B.toInt())
            }
            if (!fallenCedarCleared) {
                val (wx, wz) = fallenLogXZ(extX, extZ)
                val lbl = if (hasCrosscutSaw) "🪚 Saw Fallen Cedar Log" else "🪵 Inspect Fallen Cedar (Needs Saw)"
                offer("CLEAR_LOG", lbl, wx, wz, 0xFFF97316.toInt())
            }
            if (carriedWoodLogs > 0) {
                val (wx, wz) = woodshedXZ(extX, extZ)
                offer("STORE_WOOD", "🏠 Store Wood in Shed ($carriedWoodLogs carried)", wx, wz, 0xFF34D399.toInt(), reach = 3.1f)
            }
            if (!brokenFlagstonesRepaired) {
                val (wx, wz) = brokenTilesXZ(extX, extZ)
                val lbl = if (carriedCutStones > 0) "🧱 Lay Cut Stone Tile ($repairedPathTilesCount/3)" else "🪨 Inspect Broken Path Tiles (Need Cut Stone)"
                offer("REPAIR_TILES", lbl, wx, wz, 0xFF38BDF8.toInt())
            }
            // Hearth + Boiled Water + Steaming Teacup Chain
            val (hx, hz) = hearthTeaTableXZ(sim, extX, extZ)
            if (hasIronKettle && kettleWaterFilled && !kettleWaterBoiled) {
                offer("BOIL_KETTLE", "🔥 Boil Kettle Water on Hearth (100°C)", hx, hz, 0xFFFB7185.toInt(), reach = 3.2f)
            } else if (hasCeramicTeacup && !teacupPlacedAtTable) {
                offer("PLACE_TEACUP", "🍵 Place Kyoto Teacup on Table", hx, hz, 0xFF2DD4BF.toInt(), reach = 3.2f)
            } else if (kettleWaterBoiled && teacupPlacedAtTable && !teaBrewedSteaming) {
                offer("BREW_STEAM_TEA", "♨ Pour Boiled Water -> Steep Steaming Tea", hx, hz, 0xFFFDE047.toInt(), reach = 3.2f)
            } else if (teaBrewedSteaming && SenviaWorldObjectRegistry.teaSteamFactor01() < 0.25f) {
                offer("REBOIL_TEA", "🔥 Reboil Kettle & Steep Fresh Hot Tea", hx, hz, 0xFFFDE047.toInt(), reach = 3.2f)
            }
        }

        // Fill Cast-Iron Kettle with fresh water near ANY pond/stream water cell (in any sector!)
        if (hasIronKettle && !kettleWaterFilled) {
            val nearWater = reg.waterDepthAt(st.x, st.z) > 0.02f ||
                reg.waterDepthAt(st.x + 0.9f, st.z) > 0.03f ||
                reg.waterDepthAt(st.x - 0.9f, st.z) > 0.03f ||
                reg.waterDepthAt(st.x, st.z + 0.9f) > 0.03f ||
                reg.waterDepthAt(st.x, st.z - 0.9f) > 0.03f ||
                hypot(st.x - extX * 0.28f, st.z - extZ * 0.28f) < 3.2f
            if (nearWater) {
                offer("FILL_KETTLE", "💧 Fill Cast-Iron Kettle at Spring/Pond", st.x, st.z, 0xFF38BDF8.toInt(), reach = 4.0f)
            }
        }

        // --- EAST SECTOR (sx > 0): Basalt Quarry Ridge ---
        if (sx > 0) {
            if (!hasStoneChisel) {
                val (wx, wz) = chiselXZ(extX, extZ)
                offer("PICK_CHISEL", "⛏ Take Stone Chisel & Mallet", wx, wz, 0xFF38BDF8.toInt())
            }
            if (carriedCutStones < 4 && (!brokenFlagstonesRepaired || !creekBridgeRepaired)) {
                val (wx, wz) = quarryXZ(extX, extZ)
                val lbl = if (hasStoneChisel) "⛏ Cleave & Dress Basalt Slab ($carriedCutStones/4)" else "🪨 Inspect Basalt Seam (Needs Chisel)"
                offer("QUARRY_STONE", lbl, wx, wz, 0xFF60A5FA.toInt(), reach = 3.2f)
            }
        }

        // --- NORTH SECTOR (sz < 0): Mountain Spring & Kettle ---
        if (sz < 0 && !hasIronKettle) {
            val (wx, wz) = kettleXZ(extX, extZ)
            offer("PICK_KETTLE", "🫖 Take Cast-Iron Kama Kettle", wx, wz, 0xFFFB7185.toInt())
        }

        // --- WEST SECTOR (sx < 0): Stone Library & Glazed Teacup ---
        if (sx < 0 && !hasCeramicTeacup) {
            val (wx, wz) = teacupXZ(extX, extZ)
            offer("PICK_TEACUP", "🍵 Take Kyoto Ceramic Teacup", wx, wz, 0xFF2DD4BF.toInt())
        }

        // --- SOUTH SECTOR (sz > 0): Higher-Difficulty Bramble Clearing & Creek Footbridge ---
        if (sz > 0) {
            if (!hasPruningRope) {
                val (wx, wz) = pruningRopeXZ(extX, extZ)
                offer("PICK_SHEARS", "✂ Take Pruning Shears & Hemp Rope", wx, wz, 0xFF34D399.toInt())
            }
            if (!outerBramblesCleared) {
                val (wx, wz) = bramblesXZ(extX, extZ)
                val lbl = if (hasPruningRope) "✂ Clear Thorny Path Brambles" else "🌿 Inspect Dense Brambles (Needs Shears)"
                offer("CLEAR_BRAMBLES", lbl, wx, wz, 0xFF22C55E.toInt())
            }
            if (outerBramblesCleared && !creekBridgeRepaired) {
                val (wx, wz) = bridgeXZ(extX, extZ)
                val hasMat = (shedStoredWoodLogs + carriedWoodLogs >= 2) && (carriedCutStones >= 1 || brokenFlagstonesRepaired) && hasPruningRope
                val lbl = if (hasMat) "🌉 Rebuild Creek Footbridge (Timber+Stone+Rope)" else "🌉 Inspect Broken Footbridge (Need Wood+Stone+Rope)"
                offer("REBUILD_BRIDGE", lbl, wx, wz, 0xFFFACC15.toInt(), reach = 3.2f)
            }
        }

        // --- TIME & MATERIALS CRAFT LINEAGE (Ch. 5–8: Flax, Quill/Reed Pen, Paper/Ink, Woodblock/Typesetting) ---
        SenviaStewardshipCraftAndScriptorium.appendCraftPrompts(sim, ::offer)

        return cands.minByOrNull { it.distM }
    }

    fun executeAction(
        context: Context,
        sim: SanctuaryGroveSimulation,
        sx: Int,
        sz: Int,
        prompt: StewardshipPrompt,
    ): StewardshipActionResult {
        ensureLoaded(context)
        val res = when (prompt.id) {
            "PICK_LANTERN" -> {
                hasBrassLantern = true
                StewardLanternLighting.refillFuel(1.0f)
                sim.steward.lanternLit = true
                StewardLanternLighting.stepFuelAndSyncState(sim.steward, hasEquippedLantern = true, dtSec = 0f, simTimeSec = sim.solver.simTimeSec)
                unlockedLessons.add("Lantern Optics: A wide hexagonal brass lantern diffuses warm candle light softly across 15m without blinding night-adapted vision.")
                GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.58f)
                StewardshipActionResult(
                    "Steward's Brass Lantern Found!",
                    "You lift the hexagonal brass sanctuary lantern from its mossy granite shrine. Its wide, gentle warm beam illuminates the trail ahead without disturbing nocturnal wildlife.",
                    "Optics & Night Vision: Rod photoreceptors recover slowly after bright glare. A broad, half-intensity amber lantern preserves peripheral night vision while revealing roots and flagstones across 15 meters.",
                    "🏮 Found & lit Steward's Brass Lantern!",
                )
            }
            "PICK_SAW" -> {
                hasCrosscutSaw = true
                unlockedLessons.add("Woodcraft: Crosscut saw teeth bevel outward (kerf) to sever wood fibers cleanly across the grain.")
                GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.55f)
                StewardshipActionResult(
                    "Crosscut Saw Acquired",
                    "You lift the oiled two-handle crosscut saw leaning beside the Timber Woodshed. Its raker teeth gleam cleanly — ready for the fallen cedar blocking the East Trail.",
                    "Woodcraft Fact: Unlike a rip saw (which cuts parallel to grain), a crosscut saw uses alternating beveled knife-teeth to sever cellulose fibers across the trunk without binding.",
                    "🪚 Picked up Crosscut Saw!",
                )
            }
            "CLEAR_LOG" -> {
                if (!hasCrosscutSaw) {
                    StewardshipActionResult(
                        "Fallen Western Red Cedar",
                        "A storm-felled cedar trunk lies right across the East Trail. Pushing won't budge it — look near the Timber Woodshed in the southwest clearing for a Crosscut Saw.",
                        "Forest Ecology: Windthrow opens sunlit canopy gaps for saplings while creating nurse logs, though keeping human footpaths clear preserves meadow drainage.",
                        "Need the Crosscut Saw from the Woodshed first!",
                    )
                } else {
                    fallenCedarCleared = true
                    carriedWoodLogs += 3
                    unlockedLessons.add("Seasoned Cedar: Stacking split rounds under a dry roof drops wood moisture from ~50% to <20%, doubling usable heating energy.")
                    GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.75f)
                    StewardshipActionResult(
                        "East Trail Cleared — 3 Cedar Rounds Collected!",
                        "With rhythmic strokes of the crosscut saw, you buck the fallen cedar into three clean firewood rounds and hoist them. The East Trail toward the Basalt Quarry Ridge is now open! Carry the logs back to the Timber Woodshed to season.",
                        "Thermal Efficiency: Wet green wood wastes up to half its combustion heat evaporating internal water. Sheltering split rounds in a ventilated woodshed seasons them for clean, low-smoke hearth fires.",
                        "🪵 Cleared East Trail & collected 3 Cedar Logs!",
                    )
                }
            }
            "STORE_WOOD" -> {
                val n = carriedWoodLogs
                shedStoredWoodLogs += n
                carriedWoodLogs = 0
                unlockedLessons.add("Cordwood Stewardship: Cross-stacking firewood off damp soil prevents fungal rot and sustains winter hearth fuel.")
                GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.65f)
                StewardshipActionResult(
                    "Timber Woodshed Stocked ($shedStoredWoodLogs Logs Stored)",
                    "You stack $n freshly cut cedar rounds neatly inside the dry Timber Woodshed! Your woodpile now holds $shedStoredWoodLogs seasoned logs — ready for hearth warmth and bridge carpentry.",
                    "Carpentry & Conservation: Keeping stacked timber elevated on rails promotes airflow around every log face, preventing sapwood decay while keeping the grove floor tidy.",
                    "🏠 Stored $n logs in Woodshed (Total: $shedStoredWoodLogs)!",
                )
            }
            "PICK_CHISEL" -> {
                hasStoneChisel = true
                unlockedLessons.add("Basalt Masonry: Columnar basalt fractures cleanly along natural hexagonal cooling joints when tapped with a mason's chisel.")
                GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.60f)
                StewardshipActionResult(
                    "Stone Chisel & Wooden Mallet Found",
                    "Resting on a mossy ledge of the East Basalt Ridge is a forged stone-mason's chisel and beechwood mallet. Approach the fractured Basalt Quarry Seam nearby to dress fresh paving slabs!",
                    "Geology Fact: Basalt cools from volcanic lava into dense, fine-grained igneous rock. Because thermal contraction forms natural vertical cleavage planes, masons can split flat flagstones cleanly.",
                    "⛏ Acquired Stone Chisel & Mallet!",
                )
            }
            "QUARRY_STONE" -> {
                if (!hasStoneChisel) {
                    StewardshipActionResult(
                        "Columnar Basalt Seam",
                        "Dense dark basalt strata jut out of the ridge. You'll need the Stone Chisel & Mallet resting just west of this seam to cleave flat paving slabs.",
                        "Geology Fact: Basalt has a compressive strength above 150 MPa — strong enough for enduring garden paths and bridge abutments.",
                        "Find the Stone Chisel & Mallet nearby first!",
                    )
                } else {
                    val add = (3 - carriedCutStones).coerceAtLeast(1)
                    carriedCutStones = (carriedCutStones + add).coerceAtMost(4)
                    unlockedLessons.add("Dry-Laid Flagstones: Dressing stones to uniform 5cm thickness lets rainwater drain through mossy joints without frost heaving.")
                    GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.70f)
                    StewardshipActionResult(
                        "Dressed Basalt Paving Slabs ($carriedCutStones Carried)",
                        "Tap-tap-crack! Following the basalt's natural cleavage plane, you split and dress flat, sturdy paving slabs. Carry them back West to Sector (0,0) to repair the broken walkway tiles!",
                        "Civil Craft: Scoring a line across igneous rock concentrates tensile stress along the groove (the stress-concentration principle), allowing a modest mallet blow to cleave heavy stone straight.",
                        "🪨 Quarried & dressed basalt slabs ($carriedCutStones carried)!",
                    )
                }
            }
            "REPAIR_TILES" -> {
                if (carriedCutStones <= 0) {
                    StewardshipActionResult(
                        "Cracked & Sunken Path Tiles ($repairedPathTilesCount/3 Fixed)",
                        "Frost heave has shattered three stone tiles along the central sanctuary trail. Walk East past the cleared trail to Sector (1,0), find the Stone Chisel & Mallet, and cleave fresh basalt slabs!",
                        "Frost Heave Physics: Water expands by ~9% when freezing inside hairline cracks, exerting over 200 MPa of wedging pressure that fractures porous stone over winter cycles.",
                        "Walk East to Sector (1,0) to quarry cut basalt tiles!",
                    )
                } else {
                    val needed = (3 - repairedPathTilesCount).coerceAtLeast(1)
                    val placed = min(carriedCutStones, needed)
                    carriedCutStones -= placed
                    repairedPathTilesCount = (repairedPathTilesCount + placed).coerceAtMost(3)
                    if (repairedPathTilesCount >= 3) brokenFlagstonesRepaired = true
                    unlockedLessons.add("Path Restoration: Seating flagstones on level sandy-gravel bedding distributes footstep loads evenly across wet Pacific Northwest soil.")
                    GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.78f)
                    StewardshipActionResult(
                        if (brokenFlagstonesRepaired) "Sanctuary Flagstone Path Fully Restored!" else "Laid $placed Cut Basalt Tile(s) ($repairedPathTilesCount/3)",
                        if (brokenFlagstonesRepaired) {
                            "You tamp the final dressed basalt slab cleanly into the soil bed. The sanctuary walkway is level, dry, and restored permanently!"
                        } else {
                            "You lift out the broken shards and seat $placed cut basalt slab(s) flush with the path ($repairedPathTilesCount/3 complete)."
                        },
                        "Masonry Principle: Bedding stone tiles on fine grit prevents rocking under weight and lets rainwater percolate cleanly into the root zone.",
                        if (brokenFlagstonesRepaired) "🧱 All 3 path tiles permanently restored!" else "🧱 Laid tile ($repairedPathTilesCount/3)!",
                    )
                }
            }
            "PICK_KETTLE" -> {
                hasIronKettle = true
                unlockedLessons.add("Cast-Iron Kettle (Tetsubin): High thermal mass retains heat evenly while trace iron ions soften mineral spring water for tea.")
                GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.60f)
                StewardshipActionResult(
                    "Cast-Iron Kama Kettle Found!",
                    "Beside the cool North Spring cairn sits a seasoned cast-iron tea kettle. Fill it with clean spring or pond water, then return South to Sector (0,0) to boil it over the Hearth!",
                    "Thermodynamics: Cast iron has high volumetric heat capacity and radiates steady infrared warmth, keeping boiled water near steeping temperature long after leaving the hearth.",
                    "🫖 Found the Cast-Iron Kettle!",
                )
            }
            "FILL_KETTLE" -> {
                kettleWaterFilled = true
                GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.50f)
                StewardshipActionResult(
                    "Kettle Filled with Clear Spring Water",
                    "Cold, oxygen-rich sanctuary water brims inside the cast-iron kettle. Bring it to the Hearth in Sector (0,0) to boil it to 100°C before pouring!",
                    "Water Chemistry: Fresh aerated spring water holds dissolved oxygen that lifts the aromatic catechins and L-theanine of green tea — whereas stale re-boiled water tastes flat.",
                    "💧 Filled Kettle with fresh water!",
                )
            }
            "BOIL_KETTLE" -> {
                kettleWaterBoiled = true
                sim.sanctuaryCandleLit = true
                sim.pulseHearthNow(12f)
                unlockedLessons.add("Phase Change (100°C): Boiling water absorbs 2,260 kJ/kg of latent heat of vaporization at 1 atm, purifying water and driving rising convective steam.")
                GroveSoundSynthesizer.triggerKyotoTeaCeremonySound(false)
                StewardshipActionResult(
                    "Water Boiled to Rolling 100°C Steam!",
                    "Embers crackle beneath the cast-iron kettle as silver plumes of steam whistle from its spout! Now make sure you've brought the Kyoto Ceramic Teacup from the West Grove (Sector -1,0) to steep steaming hot tea.",
                    "Thermal Physics: At sea-level atmospheric pressure (101.3 kPa), water boils at 100°C. Every gram turning to steam absorbs 2,260 joules of latent heat while buoyant warm vapor rises through cooler room air.",
                    "🔥 Boiled Kettle water to 100°C!",
                )
            }
            "PICK_TEACUP" -> {
                hasCeramicTeacup = true
                unlockedLessons.add("Glazed Stoneware (Chawan): Thick kiln-fired ceramic walls have low thermal conductivity (~1.4 W/m·K), keeping tea hot without burning your palms.")
                GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.58f)
                StewardshipActionResult(
                    "Kyoto Glazed Ceramic Teacup Found!",
                    "Resting safely in the West Grove reading alcove is a hand-thrown jade-glazed matcha chawan teacup. Carry it back East to Sector (0,0) and set it on the tea table!",
                    "Materials Science: Stoneware fired above 1,200°C vitrifies into a non-porous vessel with low thermal conductivity — insulating hot tea while remaining comfortable to cradle in both hands.",
                    "🍵 Found the Kyoto Ceramic Teacup!",
                )
            }
            "PLACE_TEACUP" -> {
                teacupPlacedAtTable = true
                GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.48f)
                StewardshipActionResult(
                    "Teacup Set on the Sanctuary Tea Table",
                    if (kettleWaterBoiled) {
                        "You place the jade ceramic chawan onto the lacquer table. Your boiled 100°C kettle is ready — tap again to pour and steep steaming tea!"
                    } else {
                        "You set the jade ceramic chawan on the table. Now retrieve the Cast-Iron Kettle from the North Spring (Sector 0,-1), fill it with water, and boil it on the hearth!"
                    },
                    "Tea Ceremony Craft: Pre-warming the ceramic bowl before pouring prevents thermal shock and keeps the brew at its ideal 80–88°C steeping window.",
                    "🍵 Placed Teacup on Tea Table!",
                )
            }
            "BREW_STEAM_TEA", "REBOIL_TEA" -> {
                teaBrewedSteaming = true
                kettleWaterBoiled = true
                teacupPlacedAtTable = true
                sim.steward.teaCupTempC = 88.0f
                SenviaWorldObjectRegistry.reheatTea(88.0)
                unlockedLessons.add("Newton's Law of Cooling: Freshly steeped 88°C tea releases fragrant convective steam as dT/dt = -k(T - T_ambient), warming the senses.")
                GroveSoundSynthesizer.triggerKyotoTeaCeremonySound(true)
                StewardshipActionResult(
                    "♨ Fresh Steaming Matcha Tea Steeped (88.0°C)!",
                    "You pour steaming water from the cast-iron kettle into the jade ceramic teacup and whisk gently. Fragrant wisps of volumetric steam curl upward into the sanctuary air — and Sentia's Physical Object Schema now registers the tea as HOT & STEAMING!",
                    "Evaporative Plume Physics: Warm water vapor (lower density than surrounding 14°C air) rises by buoyancy and condenses into tiny visible micro-droplets, forming the graceful steam curl above the rim.",
                    "♨ Steeped hot 88°C steaming tea!",
                )
            }
            "PICK_SHEARS" -> {
                hasPruningRope = true
                unlockedLessons.add("Selective Pruning & Lashing: Cutting invasive brambles at root crowns lets native ferns recover while square-lashing binds timber joints tightly.")
                GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.55f)
                StewardshipActionResult(
                    "Pruning Shears & Hemp Lash Rope Found!",
                    "You gather sharp garden pruning shears and a coil of woven hemp rope from the South trail cache. Now you can clear the thorny brambles and lash the creek footbridge!",
                    "Ecological Restoration: Selective pruning clears choked wildlife and trail corridors without disturbing soil mycorrhizal networks.",
                    "✂ Acquired Pruning Shears & Hemp Rope!",
                )
            }
            "CLEAR_BRAMBLES" -> {
                if (!hasPruningRope) {
                    StewardshipActionResult(
                        "Dense Thorny Brambles",
                        "Tangled wild brambles choke the South creek trail. Look just southwest in this sector for the Pruning Shears & Hemp Rope!",
                        "Botany Fact: Thorny canes arch and root at their tips (tip-layering), rapidly colonizing trail edges unless pruned cleanly near the crown.",
                        "Find the Pruning Shears & Rope nearby first!",
                    )
                } else {
                    outerBramblesCleared = true
                    GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.72f)
                    StewardshipActionResult(
                        "Thorny Brambles Cleared!",
                        "Snip by snip, you open a clean mossy walkway through the bramble thicket, revealing the weathered Creek Footbridge just ahead!",
                        "Trail Craft: Mulching pruned brush off-trail returns organic carbon to forest soil while keeping the trail sightline clear.",
                        "✂ Cleared the South trail brambles!",
                    )
                }
            }
            "REBUILD_BRIDGE" -> {
                val hasMat = (shedStoredWoodLogs + carriedWoodLogs >= 2) && (carriedCutStones >= 1 || brokenFlagstonesRepaired) && hasPruningRope
                if (!hasMat) {
                    StewardshipActionResult(
                        "Weathered Creek Footbridge (Master Craft)",
                        "Two rotted planks and a washed-out bank stone make this crossing unsafe. Gather at least 2 Cedar Logs (from Sector 0,0), 1 Cut Basalt Slab (from Sector 1,0), and Hemp Rope to rebuild it!",
                        "Structural Engineering: A timber footbridge transfers pedestrian bending loads through stringer beams onto incompressible stone abutments seated above high water.",
                        "Need Timber (Woodshed) + Cut Stone (East Quarry) + Rope!",
                    )
                } else {
                    creekBridgeRepaired = true
                    if (carriedWoodLogs >= 2) carriedWoodLogs -= 2 else shedStoredWoodLogs = (shedStoredWoodLogs - 2).coerceAtLeast(0)
                    if (carriedCutStones >= 1) carriedCutStones -= 1
                    unlockedLessons.add("Bridge Carpentry: Square-lashing cedar deck planks over level basalt abutments creates a resilient zero-nail forest crossing.")
                    GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.88f)
                    StewardshipActionResult(
                        "🌉 Creek Footbridge Permanently Rebuilt!",
                        "You seat basalt bank abutments, lay seasoned cedar stringers, and square-lash the deck planks tight with hemp rope. The crossing stands firm — a lasting mark of true stewardship!",
                        "Civil Engineering: Timber carries tension along the underside of a beam while stone abutments resist shear and bank erosion — a classic natural composite structure.",
                        "🌉 Rebuilt the Creek Footbridge!",
                    )
                }
            }
            else -> {
                if (SenviaStewardshipCraftAndScriptorium.isCraftActionId(prompt.id)) {
                    GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.56f)
                    SenviaStewardshipCraftAndScriptorium.executeCraftAction(context, prompt.id) { lesson ->
                        unlockedLessons.add(lesson)
                    }
                } else {
                    StewardshipActionResult("Sanctuary Field Note", "You pause and observe the grove.", "Observation is the first tool of stewardship.", "Observed")
                }
            }
        }
        saveState(context)
        return res
    }

    /**
     * Software 3D renderer for Woodshed, Fallen Cedar Log, Broken/Repaired Flagstone Tiles,
     * Glowing Collectible Tools (Saw, Chisel, Kettle, Teacup, Shears), Brambles & Bridge!
     */
    fun drawStewardshipObjectsSw(
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        sx: Int,
        sz: Int,
        d: Float,
        projector: (Float, Float, Float, FloatArray) -> Unit,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
    ) {
        val reg = sim.fieldRegistry
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val p0 = FloatArray(4)
        val p1 = FloatArray(4)
        val tSec = sim.solver.simTimeSec

        fun drawGlowingItem(wx: Float, wz: Float, col: Int, label: String) {
            val wy = reg.terrainHeightAt(wx, wz) + 0.22f + sin(tSec * 3.0f) * 0.05f
            projector(wx, wy, wz, p0)
            if (p0[3] <= 0.25f) return
            val r = (0.24f * 32f * d * p0[2].coerceIn(0.06f, 10f)).coerceIn(4f * d, 26f * d)
            fillPaint.shader = null
            fillPaint.color = (col and 0x00FFFFFF) or 0x55000000
            canvas.drawCircle(p0[0], p0[1], r * 1.65f, fillPaint)
            fillPaint.color = col
            canvas.drawCircle(p0[0], p0[1], r, fillPaint)
            badgePaint.color = 0xFFFFF8E1.toInt()
            canvas.drawText(label, p0[0] - badgePaint.measureText(label) * 0.5f, p0[1] - r * 1.4f, badgePaint)
        }

        if (sx == 0 && sz == 0) {
            // 1) Timber Woodshed + visually growing stacked firewood rows!
            val (shX, shZ) = woodshedXZ(extX, extZ)
            val shY = reg.terrainHeightAt(shX, shZ)
            projector(shX, shY + 0.65f, shZ, p0)
            if (p0[3] > 0.25f) {
                val sc = p0[2].coerceIn(0.05f, 10f)
                val sw = (0.95f * 32f * d * sc).coerceIn(10f * d, 68f * d)
                val sh = (0.75f * 32f * d * sc).coerceIn(8f * d, 52f * d)
                fillPaint.color = 0xFF4A3222.toInt()
                canvas.drawRect(p0[0] - sw, p0[1] - sh * 0.35f, p0[0] + sw, p0[1] + sh * 0.65f, fillPaint)
                fillPaint.color = 0xFF2F4035.toInt()
                canvas.drawRect(p0[0] - sw * 1.12f, p0[1] - sh * 0.68f, p0[0] + sw * 1.12f, p0[1] - sh * 0.32f, fillPaint)
                // Stacked firewood log ends inside the shed
                val logDots = shedStoredWoodLogs.coerceIn(0, 9)
                fillPaint.color = 0xFFD99B58.toInt()
                for (li in 0 until logDots) {
                    val lx = p0[0] - sw * 0.65f + (li % 3) * (sw * 0.65f)
                    val ly = p0[1] + sh * 0.48f - (li / 3) * (sh * 0.24f)
                    canvas.drawCircle(lx, ly, max(2f * d, sw * 0.14f), fillPaint)
                }
                badgePaint.color = 0xFF86EFAC.toInt()
                val lbl = "🏠 WOODSHED ($shedStoredWoodLogs logs)"
                canvas.drawText(lbl, p0[0] - badgePaint.measureText(lbl) * 0.5f, p0[1] - sh * 0.80f, badgePaint)
            }

            if (!hasCrosscutSaw) {
                val (wx, wz) = sawXZ(extX, extZ)
                drawGlowingItem(wx, wz, 0xFFF59E0B.toInt(), "🪚 Crosscut Saw")
            }
            if (!hasBrassLantern) {
                val (wx, wz) = lanternPickupXZ(extX, extZ)
                drawGlowingItem(wx, wz, 0xFFFDE047.toInt(), "🏮 Brass Lantern")
            }

            // 2) Fallen Cedar Trunk blocking East Trail until cleared!
            if (!fallenCedarCleared) {
                val (lx, lz) = fallenLogXZ(extX, extZ)
                val ly = reg.terrainHeightAt(lx, lz) + 0.22f
                projector(lx - 0.15f, ly, lz - 1.15f, p0)
                projector(lx + 0.15f, ly, lz + 1.15f, p1)
                if (p0[3] > 0.2f && p1[3] > 0.2f) {
                    val sc = p0[2].coerceIn(0.06f, 10f)
                    linePaint.color = 0xFF5D3A24.toInt()
                    linePaint.strokeWidth = (0.42f * 32f * d * sc).coerceIn(6f * d, 32f * d)
                    canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                    badgePaint.color = 0xFFFDBA74.toInt()
                    val lbl = "🪵 FALLEN CEDAR (BLOCKS PATH)"
                    canvas.drawText(lbl, (p0[0] + p1[0]) * 0.5f - badgePaint.measureText(lbl) * 0.5f, min(p0[1], p1[1]) - 10f * d, badgePaint)
                }
            }

            // 3) Broken vs Restored Basalt Flagstone Walkway Tiles
            val (tx, tz) = brokenTilesXZ(extX, extZ)
            val ty = reg.terrainHeightAt(tx, tz) + 0.04f
            for (ti in 0 until 3) {
                val wx = tx + (ti - 1) * 0.62f
                val wz = tz + (ti - 1) * 0.32f
                projector(wx, ty, wz, p0)
                if (p0[3] <= 0.25f) continue
                val r = (0.28f * 32f * d * p0[2].coerceIn(0.06f, 10f)).coerceIn(4f * d, 24f * d)
                val fixed = ti < repairedPathTilesCount
                fillPaint.color = if (fixed) 0xFF64748B.toInt() else 0xFF3F2E26.toInt()
                canvas.drawRoundRect(p0[0] - r, p0[1] - r * 0.55f, p0[0] + r, p0[1] + r * 0.55f, 3f * d, 3f * d, fillPaint)
                if (!fixed) {
                    linePaint.color = 0xFF1E293B.toInt(); linePaint.strokeWidth = 1.4f * d
                    canvas.drawLine(p0[0] - r * 0.7f, p0[1] - r * 0.3f, p0[0] + r * 0.6f, p0[1] + r * 0.3f, linePaint)
                }
            }
            if (!brokenFlagstonesRepaired) {
                projector(tx, ty + 0.38f, tz, p0)
                if (p0[3] > 0.25f) {
                    badgePaint.color = 0xFF7DD3FC.toInt()
                    val lbl = "🪨 BROKEN PATH TILES ($repairedPathTilesCount/3)"
                    canvas.drawText(lbl, p0[0] - badgePaint.measureText(lbl) * 0.5f, p0[1], badgePaint)
                }
            }

            // 4) Sanctuary Tea Table + Steaming Teacup (when not in Kyoto biome, still visible at Hearth Alcove!)
            if (teacupPlacedAtTable && !sim.kyotoTeahouse.presentInSector) {
                val (hx, hz) = hearthTeaTableXZ(sim, extX, extZ)
                val hy = reg.terrainHeightAt(hx, hz) + 0.34f
                projector(hx, hy, hz, p0)
                if (p0[3] > 0.25f) {
                    val r = (0.14f * 32f * d * p0[2].coerceIn(0.06f, 10f)).coerceIn(3f * d, 16f * d)
                    fillPaint.color = 0xFF2D7A5C.toInt()
                    canvas.drawCircle(p0[0], p0[1], r, fillPaint)
                    if (teaBrewedSteaming) {
                        for (ws in 0..2) {
                            val wf = ((tSec * 0.85f + ws * 0.33f) % 1.0f)
                            linePaint.color = Color.argb(((1f - wf) * 190f).toInt().coerceIn(20, 200), 236, 248, 255)
                            linePaint.strokeWidth = 1.4f * d
                            val sxW = p0[0] + sin(tSec * 2.4f + ws) * r * 0.8f
                            val syW = p0[1] - r * (0.8f + wf * 3.8f)
                            canvas.drawLine(sxW, syW + r * 0.7f, sxW + r * 0.3f, syW, linePaint)
                        }
                    }
                }
            }
        }

        if (sx > 0) {
            if (!hasStoneChisel) {
                val (wx, wz) = chiselXZ(extX, extZ)
                drawGlowingItem(wx, wz, 0xFF38BDF8.toInt(), "⛏ Stone Chisel & Mallet")
            }
            val (qx, qz) = quarryXZ(extX, extZ)
            drawGlowingItem(qx, qz, 0xFF60A5FA.toInt(), "🪨 Basalt Quarry Seam")
        }
        if (sz < 0 && !hasIronKettle) {
            val (wx, wz) = kettleXZ(extX, extZ)
            drawGlowingItem(wx, wz, 0xFFFB7185.toInt(), "🫖 Cast-Iron Kettle")
        }
        if (sx < 0 && !hasCeramicTeacup) {
            val (wx, wz) = teacupXZ(extX, extZ)
            drawGlowingItem(wx, wz, 0xFF2DD4BF.toInt(), "🍵 Kyoto Ceramic Teacup")
        }
        if (sz > 0) {
            if (!hasPruningRope) {
                val (wx, wz) = pruningRopeXZ(extX, extZ)
                drawGlowingItem(wx, wz, 0xFF34D399.toInt(), "✂ Shears & Rope")
            }
            if (!outerBramblesCleared) {
                val (wx, wz) = bramblesXZ(extX, extZ)
                drawGlowingItem(wx, wz, 0xFF166534.toInt(), "🌿 Thorny Brambles")
            }
            val (bx, bz) = bridgeXZ(extX, extZ)
            drawGlowingItem(bx, bz, if (creekBridgeRepaired) 0xFF34D399.toInt() else 0xFFFACC15.toInt(), if (creekBridgeRepaired) "🌉 Creek Bridge ✓" else "🌉 Broken Footbridge")
        }
        SenviaStewardshipCraftAndScriptorium.drawCraftStationsSw(canvas, sim, d, projector, fillPaint, badgePaint)
    }

    /**
     * Sierra-style Educational Field Note Popup + Steward's Field Journal Dialog!
     */
    fun showActionResultDialog(activity: Activity, res: StewardshipActionResult) {
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF07161E.toInt())
            val p = (14 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 12.6f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "📜 ${res.title}"
            setPadding(0, 0, 0, (6 * d).roundToInt())
        })
        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 10.6f; setTextColor(SenviaUiChrome.TEXT_ICE)
            text = res.storyText
            setPadding(0, 0, 0, (10 * d).roundToInt())
        })
        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 9.8f; setTextColor(0xFF69F0AE.toInt())
            text = "🔬 FIELD SCIENCE & CRAFT:\n${res.scienceFact}"
            background = SenviaUiChrome.roundedPanel(0xFF0A2422.toInt(), 0xFF34D399.toInt(), 9f * d, 1)
            val p = (10 * d).roundToInt()
            setPadding(p, p, p, p)
        })
        AlertDialog.Builder(activity)
            .setView(col)
            .setPositiveButton("Continue Stewardship", null)
            .show()
    }

    fun showStewardFieldJournalDialog(activity: Activity, sx: Int, sz: Int) {
        ensureLoaded(activity)
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val root = ScrollView(activity).apply { setBackgroundColor(0xFF06151C.toInt()) }
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = (14 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        root.addView(col)

        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 12.6f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "🎒 STEWARD'S FIELD JOURNAL (${completedQuestCount()}/4 RESTORED • Sector $sx,$sz)"
            setPadding(0, 0, 0, (6 * d).roundToInt())
        })

        val inv = buildString {
            appendLine("TOOLS & ITEMS CARRIED:")
            appendLine("• Steward's Brass Lantern: ${if (hasBrassLantern) "✓ Equipped (Wide Soft Beam)" else "Resting on Stone Pedestal near Woodshed in Sector (0,0)"}")
            appendLine("• Crosscut Saw: ${if (hasCrosscutSaw) "✓ Equipped" else "Locate by Woodshed in Sector (0,0)"}")
            appendLine("• Stone Chisel & Mallet: ${if (hasStoneChisel) "✓ Equipped" else "Explore East Ridge -> Sector (1,0)"}")
            appendLine("• Cast-Iron Kettle: ${when { kettleWaterBoiled -> "✓ Boiled (100°C)"; kettleWaterFilled -> "✓ Filled (Boil on Hearth in 0,0)"; hasIronKettle -> "✓ Empty (Fill at Pond/Stream)"; else -> "Explore North Spring -> Sector (0,-1)" }}")
            appendLine("• Kyoto Ceramic Teacup: ${when { teaBrewedSteaming -> "✓ Steaming Hot 88°C!"; teacupPlacedAtTable -> "✓ On Tea Table (Pour Boiled Water)"; hasCeramicTeacup -> "✓ Carried (Place at 0,0 Table)"; else -> "Explore West Grove -> Sector (-1,0)" }}")
            appendLine("• Pruning Shears & Rope: ${if (hasPruningRope) "✓ Equipped" else "Explore South Trail -> Sector (0,1)"}")
            appendLine("MATERIALS: Wood Carried=$carriedWoodLogs | Shed Stock=$shedStoredWoodLogs | Cut Basalt Slabs=$carriedCutStones")
        }
        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE)
            text = inv.trim()
            background = SenviaUiChrome.roundedPanel(0xFF0A2029.toInt(), SenviaUiChrome.PRIMARY_CYAN, 9f * d, 1)
            val p = (10 * d).roundToInt(); setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            }
        })

        val tasks = buildString {
            appendLine("SANCTUARY RESTORATION CHAPTERS:")
            appendLine("${if (fallenCedarCleared && shedStoredWoodLogs >= 3) "✓" else "○"} Ch.1 Clear East Trail Fallen Cedar & Store 3 Logs in Woodshed (${if (fallenCedarCleared) "Trail Clear" else "Blocked"}, Shed $shedStoredWoodLogs/3)")
            appendLine("${if (brokenFlagstonesRepaired) "✓" else "○"} Ch.2 Quarry Basalt Slabs East (1,0) & Replace 3 Broken Path Tiles ($repairedPathTilesCount/3)")
            appendLine("${if (teaBrewedSteaming) "✓" else "○"} Ch.3 Boil North Spring Water (0,-1) & Steep Steaming Matcha in West Teacup (-1,0)")
            appendLine("${if (creekBridgeRepaired) "✓" else "○"} Ch.4 Clear South Trail Brambles (0,1) & Rebuild Creek Footbridge")
        }
        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 9.8f; setTextColor(0xFF86EFAC.toInt())
            text = tasks.trim()
            background = SenviaUiChrome.roundedPanel(0xFF0A231E.toInt(), 0xFF34D399.toInt(), 9f * d, 1)
            val p = (10 * d).roundToInt(); setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            }
        })

        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 9.8f; setTextColor(0xFFFDE68A.toInt())
            text = SenviaStewardshipCraftAndScriptorium.statusSummaryText()
            background = SenviaUiChrome.roundedPanel(0xFF1F170B.toInt(), SenviaUiChrome.ACCENT_GOLD, 9f * d, 1)
            val p = (10 * d).roundToInt(); setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            }
        })

        if (unlockedLessons.isNotEmpty()) {
            col.addView(TextView(activity).apply {
                typeface = tf; textSize = 9.4f; setTextColor(0xFFFDE68A.toInt())
                text = "🔬 UNLOCKED CRAFT & SCIENCE NOTES (${unlockedLessons.size}):\n" + unlockedLessons.joinToString("\n• ", prefix = "• ")
                setPadding(0, 0, 0, (8 * d).roundToInt())
            })
        }

        val wildSnap = synchronized(observedWildlifeNotes) { observedWildlifeNotes.toList() }
        if (wildSnap.isNotEmpty()) {
            col.addView(TextView(activity).apply {
                typeface = tf; textSize = 9.2f; setTextColor(0xFF93C5FD.toInt())
                text = "🦊 NATURALIST WILDLIFE FIELD LOG (${wildSnap.size} Calm Encounters):\n" + wildSnap.joinToString("\n• ", prefix = "• ")
                background = SenviaUiChrome.roundedPanel(0xFF0A1D2B.toInt(), 0xFF38BDF8.toInt(), 9f * d, 1)
                val p = (10 * d).roundToInt(); setPadding(p, p, p, p)
            })
        }

        AlertDialog.Builder(activity)
            .setView(root)
            .setNeutralButton("✒ Stylus Studio") { _, _ ->
                com.senvia.workspace.stylus.SenviaStylusStudioOverlay.open(activity)
            }
            .setPositiveButton("Close Journal", null)
            .show()
    }
}
