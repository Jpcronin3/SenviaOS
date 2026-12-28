package com.senvia.workspace.grove

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import com.senvia.workspace.android.AndroidWorkspaceStorage
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Historical "Time & Materials" Stewardship Craft Lineage (Chapters 5–8) for Sanctuary Grove:
 *   Ch. 5  Flax Gathering -> Retting -> Drop-Spindle Spinning -> Warp-Loom Linen Weaving
 *   Ch. 6  Molted Eagle Feather -> Tempered Quill Pen  &  River Reed -> Beveled Qalam Pen
 *   Ch. 7  Deckle Flax/Mulberry Paper -> Pine-Soot/Oak-Gall Ink -> Manuscript Folio (.senvia-ink.json/.svg/.md)
 *   Ch. 8  Pearwood Relief Woodblock Carving -> Movable Type Forme -> Printed Broadsheet (.svg/.txt)
 *
 * Every great voyage begins with a single step — gathering humble botanical fibers, waiting for
 * water and sun to transform them, and recording living knowledge on paper made by hand.
 */
object SenviaStewardshipCraftAndScriptorium {

    // Ch. 5 — Flax, Spinning & Weaving
    @Volatile var rawFlaxBundles: Int = 0
    @Volatile var flaxRettingStarted: Boolean = false
    @Volatile var flaxRettingProgress01: Float = 0f
    @Volatile var spunLinenThread: Int = 0
    @Volatile var flaxRagPulpFiber: Int = 0
    @Volatile var wovenLinenCloth: Int = 0
    @Volatile var linenWeavingCompleted: Boolean = false

    // Ch. 6 — Molted Eagle-Feather Quill & River-Reed Qalam
    @Volatile var moltedEagleFeathers: Int = 0
    @Volatile var hasQuillPen: Boolean = false
    @Volatile var riverReeds: Int = 0
    @Volatile var reedCuringStarted: Boolean = false
    @Volatile var reedCuringProgress01: Float = 0f
    @Volatile var hasReedPen: Boolean = false

    // Ch. 7 — Handmade Paper, Archival Ink & Manuscript Writing
    @Volatile var paperDryingStarted: Boolean = false
    @Volatile var paperPulpProgress01: Float = 0f
    @Volatile var handmadePaperSheets: Int = 0
    @Volatile var inkVials: Int = 0
    @Volatile var manuscriptFoliosWritten: Int = 0

    // Ch. 8 — Pearwood Block Carving & Movable Typesetting
    @Volatile var carvedWoodblocks: Int = 0
    @Volatile var typesetFormeLocked: Boolean = false
    @Volatile var printedBroadsheets: Int = 0

    private const val RETTING_DURATION_SEC = 6.0f
    private const val REED_CURE_DURATION_SEC = 5.0f
    private const val PAPER_DRY_DURATION_SEC = 5.0f

    fun completedCraftChapterCount(): Int {
        var c = 0
        if (linenWeavingCompleted) c++
        if (hasQuillPen || hasReedPen) c++
        if (manuscriptFoliosWritten >= 1) c++
        if (printedBroadsheets >= 1) c++
        return c
    }

    fun flaxMeadowXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.20f) to (extZ * 0.56f)
    fun reedBankXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.36f) to (extZ * 0.26f)
    fun eagleFeatherPerchXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.80f) to (extZ * 0.26f)
    fun loomAndSpindleXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.22f) to (extZ * 0.72f)
    fun scriptoriumAndPressXZ(extX: Float, extZ: Float): Pair<Float, Float> = (extX * 0.42f) to (extZ * 0.72f)

    fun stepTimers(dtSec: Float) {
        if (dtSec <= 0f) return
        if (flaxRettingStarted && flaxRettingProgress01 < 1f) {
            flaxRettingProgress01 = (flaxRettingProgress01 + dtSec / RETTING_DURATION_SEC).coerceAtMost(1f)
        }
        if (reedCuringStarted && reedCuringProgress01 < 1f) {
            reedCuringProgress01 = (reedCuringProgress01 + dtSec / REED_CURE_DURATION_SEC).coerceAtMost(1f)
        }
        if (paperDryingStarted && paperPulpProgress01 < 1f) {
            paperPulpProgress01 = (paperPulpProgress01 + dtSec / PAPER_DRY_DURATION_SEC).coerceAtMost(1f)
        }
    }

    fun toJsonObject(): JSONObject = JSONObject()
        .put("rawFlaxBundles", rawFlaxBundles)
        .put("flaxRettingStarted", flaxRettingStarted)
        .put("flaxRettingProgress01", flaxRettingProgress01.toDouble())
        .put("spunLinenThread", spunLinenThread)
        .put("flaxRagPulpFiber", flaxRagPulpFiber)
        .put("wovenLinenCloth", wovenLinenCloth)
        .put("linenWeavingCompleted", linenWeavingCompleted)
        .put("moltedEagleFeathers", moltedEagleFeathers)
        .put("hasQuillPen", hasQuillPen)
        .put("riverReeds", riverReeds)
        .put("reedCuringStarted", reedCuringStarted)
        .put("reedCuringProgress01", reedCuringProgress01.toDouble())
        .put("hasReedPen", hasReedPen)
        .put("paperDryingStarted", paperDryingStarted)
        .put("paperPulpProgress01", paperPulpProgress01.toDouble())
        .put("handmadePaperSheets", handmadePaperSheets)
        .put("inkVials", inkVials)
        .put("manuscriptFoliosWritten", manuscriptFoliosWritten)
        .put("carvedWoodblocks", carvedWoodblocks)
        .put("typesetFormeLocked", typesetFormeLocked)
        .put("printedBroadsheets", printedBroadsheets)

    fun loadFromJsonObject(o: JSONObject?) {
        if (o == null) return
        rawFlaxBundles = o.optInt("rawFlaxBundles", 0).coerceIn(0, 32)
        flaxRettingStarted = o.optBoolean("flaxRettingStarted", false)
        flaxRettingProgress01 = o.optDouble("flaxRettingProgress01", 0.0).toFloat().coerceIn(0f, 1f)
        spunLinenThread = o.optInt("spunLinenThread", 0).coerceIn(0, 32)
        flaxRagPulpFiber = o.optInt("flaxRagPulpFiber", 0).coerceIn(0, 32)
        wovenLinenCloth = o.optInt("wovenLinenCloth", 0).coerceIn(0, 32)
        linenWeavingCompleted = o.optBoolean("linenWeavingCompleted", false)
        moltedEagleFeathers = o.optInt("moltedEagleFeathers", 0).coerceIn(0, 12)
        hasQuillPen = o.optBoolean("hasQuillPen", false)
        riverReeds = o.optInt("riverReeds", 0).coerceIn(0, 32)
        reedCuringStarted = o.optBoolean("reedCuringStarted", false)
        reedCuringProgress01 = o.optDouble("reedCuringProgress01", 0.0).toFloat().coerceIn(0f, 1f)
        hasReedPen = o.optBoolean("hasReedPen", false)
        paperDryingStarted = o.optBoolean("paperDryingStarted", false)
        paperPulpProgress01 = o.optDouble("paperPulpProgress01", 0.0).toFloat().coerceIn(0f, 1f)
        handmadePaperSheets = o.optInt("handmadePaperSheets", 0).coerceIn(0, 64)
        inkVials = o.optInt("inkVials", 0).coerceIn(0, 32)
        manuscriptFoliosWritten = o.optInt("manuscriptFoliosWritten", 0).coerceIn(0, 64)
        carvedWoodblocks = o.optInt("carvedWoodblocks", 0).coerceIn(0, 16)
        typesetFormeLocked = o.optBoolean("typesetFormeLocked", false)
        printedBroadsheets = o.optInt("printedBroadsheets", 0).coerceIn(0, 64)
    }

    fun resetAllForTests() {
        rawFlaxBundles = 0
        flaxRettingStarted = false
        flaxRettingProgress01 = 0f
        spunLinenThread = 0
        flaxRagPulpFiber = 0
        wovenLinenCloth = 0
        linenWeavingCompleted = false
        moltedEagleFeathers = 0
        hasQuillPen = false
        riverReeds = 0
        reedCuringStarted = false
        reedCuringProgress01 = 0f
        hasReedPen = false
        paperDryingStarted = false
        paperPulpProgress01 = 0f
        handmadePaperSheets = 0
        inkVials = 0
        manuscriptFoliosWritten = 0
        carvedWoodblocks = 0
        typesetFormeLocked = false
        printedBroadsheets = 0
    }

    fun statusSummaryText(): String = buildString {
        appendLine("TIME & MATERIALS CRAFT LINEAGE (${completedCraftChapterCount()}/4 Chapters Complete):")
        val retPct = (flaxRettingProgress01 * 100f).roundToInt()
        val reedPct = (reedCuringProgress01 * 100f).roundToInt()
        val papPct = (paperPulpProgress01 * 100f).roundToInt()
        appendLine("${if (linenWeavingCompleted) "✓" else "○"} Ch.5 Flax→Linen: Raw=$rawFlaxBundles | Retting=$retPct% | Thread=$spunLinenThread | Cloth=$wovenLinenCloth | RagFiber=$flaxRagPulpFiber")
        appendLine("${if (hasQuillPen || hasReedPen) "✓" else "○"} Ch.6 Traditional Pens: MoltedFeathers=$moltedEagleFeathers (Quill=${if (hasQuillPen) "YES" else "no"}) | Reeds=$riverReeds (Cure=$reedPct%, Qalam=${if (hasReedPen) "YES" else "no"})")
        appendLine("${if (manuscriptFoliosWritten >= 1) "✓" else "○"} Ch.7 Paper, Ink & Writing: Dry=$papPct% | PaperSheets=$handmadePaperSheets | InkVials=$inkVials | Folios=$manuscriptFoliosWritten")
        appendLine("${if (printedBroadsheets >= 1) "✓" else "○"} Ch.8 Woodblocks & Typesetting: Blocks=$carvedWoodblocks | Forme=${if (typesetFormeLocked) "LOCKED" else "open"} | Broadsheets=$printedBroadsheets")
    }.trim()

    fun appendCraftPrompts(
        sim: SanctuaryGroveSimulation,
        offer: (String, String, Float, Float, Int, Float) -> Unit,
    ) {
        val extX = sim.fieldRegistry.worldExtentX()
        val extZ = sim.fieldRegistry.worldExtentZ()
        val (fx, fz) = flaxMeadowXZ(extX, extZ)
        offer("GATHER_FLAX", "🌾 Gather Flax Stalks ($rawFlaxBundles)", fx, fz, 0xFF60A5FA.toInt(), 3.2f)

        val (rx, rz) = reedBankXZ(extX, extZ)
        offer("GATHER_RIVER_REED", "🎋 Cut Hollow River Reeds ($riverReeds)", rx, rz, 0xFF34D399.toInt(), 3.4f)

        val (ex, ez) = eagleFeatherPerchXZ(extX, extZ)
        if (!hasQuillPen || moltedEagleFeathers < 2) {
            offer("COLLECT_EAGLE_FEATHER", "🪶 Collect Molted Eagle Feather ($moltedEagleFeathers)", ex, ez, 0xFFFDE047.toInt(), 3.2f)
        }

        val (lx, lz) = loomAndSpindleXZ(extX, extZ)
        if (rawFlaxBundles > 0) {
            val pct = (flaxRettingProgress01 * 100f).roundToInt()
            val lbl = if (flaxRettingProgress01 >= 0.99f) "🧵 Spin Retted Flax into Linen Thread" else "🧵 Ret & Spin Flax (${pct}%)"
            offer("SPIN_FLAX_LINEN", lbl, lx, lz, 0xFF93C5FD.toInt(), 3.2f)
        }
        if (spunLinenThread > 0) {
            offer("WEAVE_LINEN_CLOTH", "🧶 Weave Linen Cloth on Warp Loom", lx, lz, 0xFFA78BFA.toInt(), 3.2f)
        }

        val (sx, sz) = scriptoriumAndPressXZ(extX, extZ)
        if (moltedEagleFeathers > 0 && !hasQuillPen) {
            offer("CRAFT_QUILL_PEN", "✒ Cut & Temper Eagle-Feather Quill", sx, sz, 0xFFFDE047.toInt(), 3.6f)
        }
        if (riverReeds > 0 && !hasReedPen) {
            val pct = (reedCuringProgress01 * 100f).roundToInt()
            offer("CRAFT_REED_PEN", if (reedCuringProgress01 >= 0.99f) "✒ Bevel Traditional Reed Qalam" else "✒ Cure & Cut Reed Qalam (${pct}%)", sx, sz, 0xFF4ADE80.toInt(), 3.6f)
        }
        if (flaxRagPulpFiber > 0 || riverReeds > 0) {
            offer("MAKE_PAPER_SHEETS", "📜 Pull & Dry Deckle Paper Sheets", sx, sz, 0xFFFCE7F3.toInt(), 3.6f)
        }
        offer("BREW_CARBON_GALL_INK", "🫙 Grind Pine-Soot & Oak-Gall Ink", sx, sz, 0xFF94A3B8.toInt(), 3.6f)
        if ((hasQuillPen || hasReedPen) && handmadePaperSheets >= 1 && inkVials >= 1) {
            offer("WRITE_MANUSCRIPT_FOLIO", "📖 Inscribe Manuscript Folio", sx, sz, 0xFFFBBF24.toInt(), 3.6f)
        }
        if (SanctuaryStewardshipQuestEngine.carriedWoodLogs >= 1 || SanctuaryStewardshipQuestEngine.shedStoredWoodLogs >= 1) {
            offer("CARVE_WOODBLOCK_MATRIX", "🪵 Carve Pearwood Relief Woodblock", sx, sz, 0xFFD97706.toInt(), 3.6f)
        }
        if (carvedWoodblocks >= 1 && !typesetFormeLocked) {
            offer("COMPOSE_TYPESET_FORME", "🔠 Lock Movable-Type Composing Chase", sx, sz, 0xFF38BDF8.toInt(), 3.6f)
        }
        if (typesetFormeLocked && handmadePaperSheets >= 1 && inkVials >= 1) {
            offer("PULL_PRINTED_BROADSHEET", "📰 Pull Typeset Broadsheet Print", sx, sz, 0xFF2DD4BF.toInt(), 3.6f)
        }
    }

    fun isCraftActionId(id: String): Boolean = id in CRAFT_ACTION_IDS

    private val CRAFT_ACTION_IDS = setOf(
        "GATHER_FLAX", "SPIN_FLAX_LINEN", "WEAVE_LINEN_CLOTH",
        "COLLECT_EAGLE_FEATHER", "CRAFT_QUILL_PEN",
        "GATHER_RIVER_REED", "CRAFT_REED_PEN",
        "MAKE_PAPER_SHEETS", "BREW_CARBON_GALL_INK", "WRITE_MANUSCRIPT_FOLIO",
        "CARVE_WOODBLOCK_MATRIX", "COMPOSE_TYPESET_FORME", "PULL_PRINTED_BROADSHEET",
    )

    fun executeCraftAction(
        context: Context?,
        actionId: String,
        addLesson: (String) -> Unit,
    ): SanctuaryStewardshipQuestEngine.StewardshipActionResult {
        return when (actionId) {
            "GATHER_FLAX" -> {
                rawFlaxBundles += 2
                flaxRettingStarted = true
                addLesson("Flax Botany (Linum usitatissimum): Retting breaks down pectin glue between woody shives and long cellulose bast fibers.")
                SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                    "Golden-Blue Flax Harvested ($rawFlaxBundles Bundles)",
                    "You pull ripe flax stalks from root to crown to preserve full fiber length and steep them in morning dew to begin pectin retting.",
                    "Materials Science: Bast cellulose fibers inside flax are 2–3× stronger wet than dry — ideal for both linen cloth and archival rag paper.",
                    "🌾 Gathered 2 flax bundles (retting begun)",
                )
            }
            "SPIN_FLAX_LINEN" -> {
                if (rawFlaxBundles <= 0) {
                    return SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                        "Drop-Spindle Needs Flax",
                        "Gather flax stalks from the meadow patch first.",
                        "Time & Materials: Fiber preparation precedes spinning and weaving.",
                        "Gather flax first!",
                    )
                }
                flaxRettingStarted = true
                if (flaxRettingProgress01 < 0.99f) {
                    flaxRettingProgress01 = (flaxRettingProgress01 + 0.50f).coerceAtMost(1f)
                    if (flaxRettingProgress01 < 0.99f) {
                        return SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                            "Flax Retting in Progress (${(flaxRettingProgress01 * 100f).roundToInt()}%)",
                            "Dew enzymes continue loosening the woody core. Wait a few moments or step the retting cycle once more, then scutch and spin.",
                            "Chemistry of Retting: Microbial enzymes hydrolyze pectin without weakening crystalline cellulose fibrils.",
                            "🧵 Retting flax (${(flaxRettingProgress01 * 100f).roundToInt()}%)",
                        )
                    }
                }
                rawFlaxBundles--
                spunLinenThread += 2
                flaxRagPulpFiber += 1
                flaxRettingProgress01 = if (rawFlaxBundles > 0) 0.35f else 0f
                addLesson("Drop-Spindle Spinning: Twisting flax fibers in Z-direction locks overlapping bast cells into continuous tensile linen yarn.")
                SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                    "Spun Linen Thread & Bast Rag Fiber",
                    "You break, scutch, and hackle the retted stalks, drafting smooth linen thread onto the spindle while reserving short tow fibers for papermaking.",
                    "Mechanics: Rotational twist creates radial normal force between fibers, turning friction into yarn tensile strength.",
                    "🧵 Spun +2 Linen Thread, +1 Rag Fiber",
                )
            }
            "WEAVE_LINEN_CLOTH" -> {
                if (spunLinenThread <= 0) {
                    return SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                        "Warp-Weighted Loom Idle",
                        "Spin flax into linen thread before passing the weft shuttle.",
                        "Weaving Geometry: Orthogonal warp and weft interlacing creates balanced biaxial fabric stability.",
                        "Spin linen thread first!",
                    )
                }
                spunLinenThread--
                wovenLinenCloth++
                flaxRagPulpFiber += 2
                linenWeavingCompleted = true
                addLesson("Warp-Weighted Loom: Plain tabby weaving alternates over-under sheds, producing durable linen cloth and rag pulp trimmings.")
                SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                    "Woven Fine Linen Cloth (#$wovenLinenCloth)",
                    "You lift the heddle bar, throw the shuttle through the shed, and beat down even picks of linen tabby. Clean linen trimmings join the paper vat!",
                    "History: Linen textiles predate pottery in parts of the Levant and Anatolia — and worn linen rags powered Renaissance rag papermaking.",
                    "🧶 Wove linen cloth (#$wovenLinenCloth)!",
                )
            }
            "COLLECT_EAGLE_FEATHER" -> {
                moltedEagleFeathers++
                addLesson("Ethical Raptor Naturalism: Always collect only naturally molted fallen feathers; hollow keratin calamus shafts split cleanly into quills.")
                SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                    "Molted Eagle Flight Feather Found ($moltedEagleFeathers)",
                    "Resting on clean pine needles beneath the cliff perch lies a naturally shed primary flight feather — zero disturbance to living birds.",
                    "Biomechanics: A primary remex calamus is a lightweight, high-stiffness keratin tube optimized for flight loads and capillary ink flow.",
                    "🪶 Collected molted eagle feather",
                )
            }
            "CRAFT_QUILL_PEN" -> {
                if (moltedEagleFeathers <= 0) {
                    return SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                        "Quill Knife Ready",
                        "Collect a naturally molted feather beneath the perch first.",
                        "Tool Preparation: Only seasoned outer primary feathers carry strong quill barrels.",
                        "Collect a molted feather first!",
                    )
                }
                moltedEagleFeathers--
                hasQuillPen = true
                addLesson("Quill Tempering & Nib Cutting: Warm sand hardens keratin before making a shouldered bevel and fine central ink slit.")
                SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                    "Traditional Eagle-Feather Quill Crafted",
                    "You cure the calamus barrel, carve a slender oblique scoop, pierce the breather hole, and split a flexible center slit that responds to every nuance of pressure.",
                    "Fluid Physics: The narrow capillary slit draws ink downward by surface tension and opens smoothly under writing force for thick-and-thin shading.",
                    "✒ Crafted Eagle-Feather Quill Pen!",
                )
            }
            "GATHER_RIVER_REED" -> {
                riverReeds += 2
                reedCuringStarted = true
                addLesson("Reed Qalam Harvest: Hollow riparian Phragmites reeds cure straight and brittle-hard for crisp calligraphic strokes.")
                SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                    "River Reeds Harvested ($riverReeds Stalks)",
                    "You trim mature hollow reeds along the gravelly stream margin and lay them in dry sunlight to season.",
                    "Botany: Silica-rich outer epidermis makes river reed stems remarkably abrasion-resistant as both qalam nibs and early reed matting.",
                    "🎋 Gathered 2 river reeds",
                )
            }
            "CRAFT_REED_PEN" -> {
                if (riverReeds <= 0) {
                    return SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                        "Reed Qalam Bench Ready",
                        "Cut hollow river reeds from the bank first.",
                        "History of Writing: Reed pens served scribes across Mesopotamia, Egypt, Greece, and the classical Mediterranean for over 4,000 years.",
                        "Gather river reeds first!",
                    )
                }
                reedCuringStarted = true
                if (reedCuringProgress01 < 0.99f) {
                    reedCuringProgress01 = (reedCuringProgress01 + 0.50f).coerceAtMost(1f)
                    if (reedCuringProgress01 < 0.99f) {
                        return SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                            "Reeds Seasoning (${(reedCuringProgress01 * 100f).roundToInt()}%)",
                            "The stalks continue drying in warm air so the nib holds a crisp 38° bevel without crushing.",
                            "Wood Drying: Reducing bound water below ~12% increases stem hardness and shear crispness.",
                            "🎋 Curing reeds (${(reedCuringProgress01 * 100f).roundToInt()}%)",
                        )
                    }
                }
                riverReeds--
                hasReedPen = true
                reedCuringProgress01 = if (riverReeds > 0) 0.4f else 0f
                addLesson("Traditional Reed Qalam: A 35–40° oblique nib cut produces distinct thick downstrokes and hairline diagonals.")
                SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                    "Traditional Reed Qalam Pen Carved",
                    "You slice the seasoned reed internode diagonally, shave back the shoulders, split a precise ink channel, and square the broad chiselled edge at 38°.",
                    "Calligraphic Geometry: Broad-edge width follows w = w_nib · |sin(θ_stroke − θ_nib)| — live inside Senvia Stylus Studio!",
                    "✒ Crafted Traditional Reed Qalam Pen!",
                )
            }
            "MAKE_PAPER_SHEETS" -> {
                if (flaxRagPulpFiber <= 0 && riverReeds <= 0) {
                    return SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                        "Papermaking Deckle Vat Empty",
                        "Gather/spin flax fiber or river reeds first to beat cellulose pulp.",
                        "Papermaking: Suspended cellulose fibers hydrogen-bond into a strong interlaced mat as water drains through the mesh mould.",
                        "Need flax rag fiber or reeds!",
                    )
                }
                paperDryingStarted = true
                if (paperPulpProgress01 < 0.99f) {
                    paperPulpProgress01 = (paperPulpProgress01 + 0.55f).coerceAtMost(1f)
                }
                if (flaxRagPulpFiber > 0) flaxRagPulpFiber-- else riverReeds--
                handmadePaperSheets += 3
                addLesson("Deckle Mould Papermaking: Pulling a screen horizontally through beaten bast pulp aligns fibers in two axes before pressing and drying.")
                SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                    "Pulled & Dried 3 Deckle Paper Sheets ($handmadePaperSheets Total)",
                    "You dip the deckle frame cleanly, shake gently to cross-felt the fibers, couch the wet sheets onto felt, press out water, and dry them crisp.",
                    "Surface Chemistry: Inter-fiber hydrogen bonds form directly between hydroxyl (−OH) groups on cellulose chains — zero synthetic glue required.",
                    "📜 Made +3 handmade paper sheets!",
                )
            }
            "BREW_CARBON_GALL_INK" -> {
                inkVials += 2
                addLesson("Archival Lampblack & Iron-Gall Ink: Carbon soot particles stay lightfast for millennia; gum arabic suspends them cleanly for quill flow.")
                SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                    "Archival Carbon & Gall Ink Ground ($inkVials Vials)",
                    "You grind pine-soot lampblack with water and binder on the slate inkstone, decanting rich matte black ink into ceramic wells.",
                    "Optical Chemistry: Unlike fugitive organic dyes, elemental graphitic carbon absorbs photons across the entire visible spectrum without photobleaching.",
                    "🫙 Brewed +2 vials of archival ink!",
                )
            }
            "WRITE_MANUSCRIPT_FOLIO" -> {
                if ((!hasQuillPen && !hasReedPen) || handmadePaperSheets <= 0 || inkVials <= 0) {
                    return SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                        "Scriptorium Desk Needs Materials",
                        "Craft an Eagle-Feather Quill or Reed Qalam, pull Paper Sheets, and grind Ink before inscribing a folio.",
                        "Lineage: Every written record rests upon harvested plant fibers, cured tools, mineral pigments, and patient time.",
                        "Need pen + paper + ink!",
                    )
                }
                handmadePaperSheets--
                inkVials--
                manuscriptFoliosWritten++
                val penLabel = if (hasQuillPen) "Eagle-Feather Quill" else "River-Reed Qalam"
                val savedPath = writeManuscriptArtifacts(context, manuscriptFoliosWritten, penLabel)
                addLesson("Manuscript Preservation: Writing your first folio links Grove field gathering directly to Senvia Stylus Studio vector ink.")
                SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                    "Manuscript Folio #$manuscriptFoliosWritten Inscribed!",
                    "With $penLabel dipped in archival soot ink, you inscribe folio #$manuscriptFoliosWritten onto handmade deckle paper.$savedPath",
                    "Continuity: Every great voyage begins with a single step — now saved as real .senvia-ink.json, .svg, and .md files!",
                    "📖 Wrote Manuscript Folio #$manuscriptFoliosWritten!",
                )
            }
            "CARVE_WOODBLOCK_MATRIX" -> {
                if (SanctuaryStewardshipQuestEngine.carriedWoodLogs > 0) {
                    SanctuaryStewardshipQuestEngine.carriedWoodLogs--
                } else if (SanctuaryStewardshipQuestEngine.shedStoredWoodLogs > 0) {
                    SanctuaryStewardshipQuestEngine.shedStoredWoodLogs--
                } else {
                    return SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                        "Block-Carving Bench Needs Wood",
                        "Collect a cedar/pearwood log (saw the fallen log in Sector 0,0) before carving a relief woodblock.",
                        "Woodcraft: Close-grained hardwoods (pear, cherry, boxwood) hold razor-thin raised relief lines under press pressure.",
                        "Need at least 1 wood log!",
                    )
                }
                carvedWoodblocks++
                addLesson("Relief Woodblock Carving: Carve away negative space so raised ink lines transfer a sharp mirrored image onto dampened paper.")
                SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                    "Carved Relief Woodblock Matrix (#$carvedWoodblocks)",
                    "Using fine gouges, you clear the non-printing background and leave mirrored botanical borders and title glyphs standing crisp in relief.",
                    "Topography of Print: Every raised plateau receives uniform roller ink while recessed valleys stay spotless white.",
                    "🪵 Carved woodblock matrix (#$carvedWoodblocks)!",
                )
            }
            "COMPOSE_TYPESET_FORME" -> {
                if (carvedWoodblocks <= 0) {
                    return SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                        "Composing Chase Empty",
                        "Carve at least one woodblock matrix before locking the movable-type forme.",
                        "Movable Type: From Bi Sheng's ceramic sorts (1040 CE) to wooden & lead punches, uniform type height creates clean impression.",
                        "Carve a woodblock first!",
                    )
                }
                typesetFormeLocked = true
                addLesson("Movable Typesetting: Aligning sorts flush inside a wedged chase enables repeatable mass publication of knowledge.")
                SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                    "Movable-Type Forme Locked in Chase",
                    "You set reversed character sorts row by row into the composing stick, pair your carved woodblock centerpiece, and wedge the quoins tight.",
                    "Information Scaling: Reusable sorts turn one patient engraving session into hundreds of legible, consistent broadsheets.",
                    "🔠 Locked movable-type forme!",
                )
            }
            "PULL_PRINTED_BROADSHEET" -> {
                if (!typesetFormeLocked || handmadePaperSheets <= 0 || inkVials <= 0) {
                    return SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                        "Print Press Not Ready",
                        "Lock the movable-type forme and stock at least 1 Paper Sheet and 1 Ink Vial.",
                        "Relief Printing: Ink transfers cleanly when dampened cellulose fibers press smoothly into inked raised sorts.",
                        "Need locked forme + paper + ink!",
                    )
                }
                handmadePaperSheets--
                inkVials--
                printedBroadsheets++
                val savedPath = writeBroadsheetArtifacts(context, printedBroadsheets)
                addLesson("Broadsheet Publication: Hand-pulled prints democratize science, ethics, and craft manuals across communities.")
                SanctuaryStewardshipQuestEngine.StewardshipActionResult(
                    "Printed Broadsheet #$printedBroadsheets Pulled!",
                    "You brayer ink across the locked chase, lay damp rag paper gently atop the sorts, rub evenly with the baren, and lift a crisp broadsheet.$savedPath",
                    "Printing Legacy: One step at a time — gathering flax to movable type — knowledge endures beyond any single lifetime.",
                    "📰 Pulled Broadsheet #$printedBroadsheets!",
                )
            }
            else -> SanctuaryStewardshipQuestEngine.StewardshipActionResult("Craft Bench", "Ready.", "Time and materials.", "Ready")
        }
    }

    private fun writeManuscriptArtifacts(context: Context?, folioNum: Int, penLabel: String): String {
        if (context == null) return ""
        return runCatching {
            val dir = File(AndroidWorkspaceStorage(context.applicationContext).sharedRoot(), "Grove/Manuscripts").apply { mkdirs() }
            val stem = "folio_%03d".format(Locale.US, folioNum)
            val md = File(dir, "$stem.md")
            md.writeText(
                "# Sanctuary Folio #$folioNum\n\n- Instrument: $penLabel\n- Paper: Handmade Flax/Reed Deckle Sheet\n- Ink: Pine-Soot & Oak-Gall\n\n> Every great voyage begins with a single step.\n",
                StandardCharsets.UTF_8,
            )
            val svg = File(dir, "$stem.svg")
            svg.writeText(
                """<svg xmlns="http://www.w3.org/2000/svg" width="420" height="240" viewBox="0 0 210 120"><rect width="210" height="120" fill="#F4ECDA"/><text x="16" y="28" font-family="serif" font-size="11" fill="#1F1915">Sanctuary Folio #$folioNum ($penLabel)</text><line x1="16" y1="36" x2="194" y2="36" stroke="#7A5B36" stroke-width="0.6"/><text x="16" y="60" font-family="serif" font-size="9" fill="#2A211B">Every great voyage begins with a single step.</text><text x="16" y="80" font-family="serif" font-size="7.5" fill="#5A4632">Handmade flax-rag paper • Archival carbon ink</text></svg>""",
                StandardCharsets.UTF_8,
            )
            "\nSaved: ${md.name}, ${svg.name}"
        }.getOrDefault("")
    }

    private fun writeBroadsheetArtifacts(context: Context?, printNum: Int): String {
        if (context == null) return ""
        return runCatching {
            val dir = File(AndroidWorkspaceStorage(context.applicationContext).sharedRoot(), "Grove/Broadsheets").apply { mkdirs() }
            val stem = "broadsheet_%03d".format(Locale.US, printNum)
            val txt = File(dir, "$stem.txt")
            txt.writeText(
                "=== SENVIA SANCTUARY BROADSHEET #$printNum ===\nWOODBLOCKS: $carvedWoodblocks | LINEN CLOTH: $wovenLinenCloth\n\nEvery great voyage begins with a single step.\nTime, materials, patience, and shared craft.\n",
                StandardCharsets.UTF_8,
            )
            val svg = File(dir, "$stem.svg")
            svg.writeText(
                """<svg xmlns="http://www.w3.org/2000/svg" width="420" height="260" viewBox="0 0 210 130"><rect width="210" height="130" fill="#EFE4CC"/><rect x="8" y="8" width="194" height="114" fill="none" stroke="#1E1B18" stroke-width="2"/><text x="105" y="34" text-anchor="middle" font-family="serif" font-weight="bold" font-size="11" fill="#1E1B18">SANCTUARY BROADSHEET #$printNum</text><line x1="20" y1="42" x2="190" y2="42" stroke="#1E1B18" stroke-width="0.9"/><text x="105" y="72" text-anchor="middle" font-family="serif" font-size="9" fill="#29231D">Every great voyage begins with a single step.</text><text x="105" y="96" text-anchor="middle" font-family="serif" font-size="7" fill="#5A4632">Woodblocks: $carvedWoodblocks • Movable-Type Chase Locked</text></svg>""",
                StandardCharsets.UTF_8,
            )
            "\nSaved: ${txt.name}, ${svg.name}"
        }.getOrDefault("")
    }

    fun drawCraftStationsSw(
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        d: Float,
        projector: (Float, Float, Float, FloatArray) -> Unit,
        fillPaint: Paint,
        badgePaint: Paint,
    ) {
        val reg = sim.fieldRegistry
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val p0 = FloatArray(4)
        val tSec = sim.solver.simTimeSec
        fun marker(wx: Float, wz: Float, col: Int, label: String) {
            val wy = reg.terrainHeightAt(wx, wz) + 0.25f + sin(tSec * 2.2f) * 0.04f
            projector(wx, wy, wz, p0)
            if (p0[3] <= 0.25f) return
            val r = (0.20f * 32f * d * p0[2].coerceIn(0.06f, 10f)).coerceIn(4f * d, 20f * d)
            fillPaint.shader = null
            fillPaint.color = (col and 0x00FFFFFF) or 0x55000000
            canvas.drawCircle(p0[0], p0[1], r * 1.55f, fillPaint)
            fillPaint.color = col
            canvas.drawCircle(p0[0], p0[1], r, fillPaint)
            badgePaint.color = 0xFFFEF3C7.toInt()
            canvas.drawText(label, p0[0] - badgePaint.measureText(label) * 0.5f, p0[1] - r * 1.4f, badgePaint)
        }
        val (fx, fz) = flaxMeadowXZ(extX, extZ)
        val (rx, rz) = reedBankXZ(extX, extZ)
        val (ex, ez) = eagleFeatherPerchXZ(extX, extZ)
        val (lx, lz) = loomAndSpindleXZ(extX, extZ)
        val (sx, sz) = scriptoriumAndPressXZ(extX, extZ)
        marker(fx, fz, 0xFF60A5FA.toInt(), "🌾 Flax Meadow")
        marker(rx, rz, 0xFF34D399.toInt(), "🎋 River Reeds")
        marker(ex, ez, 0xFFFDE047.toInt(), "🪶 Molted Feather")
        marker(lx, lz, 0xFFA78BFA.toInt(), "🧶 Spindle & Loom")
        marker(sx, sz, 0xFFF59E0B.toInt(), "📜 Scriptorium & Press")
    }

    fun emitCraftStationsGl(
        reg: GroveFieldRegistry,
        pushBox: (Float, Float, Float, Float, Float, Float, Int) -> Unit,
        pushEllipsoid: (Float, Float, Float, Float, Float, Float, Int) -> Unit,
    ) {
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        // Flax patch: blue-flowered stalks on western meadow
        val (fx, fz) = flaxMeadowXZ(extX, extZ)
        val fy = reg.terrainHeightAt(fx, fz)
        for (i in 0..4) {
            val ox = ((i % 3) - 1) * 0.42f; val oz = ((i / 3) - 0.5f) * 0.45f
            pushBox(fx + ox, fy + 0.24f, fz + oz, 0.04f, 0.28f, 0.04f, 0xFF7CA45A.toInt())
            pushEllipsoid(fx + ox, fy + 0.56f, fz + oz, 0.11f, 0.08f, 0.11f, 0xFF60A5FA.toInt())
        }
        // River reed bank
        val (rx, rz) = reedBankXZ(extX, extZ)
        val ry = reg.terrainHeightAt(rx, rz)
        for (i in 0..4) {
            val ox = (i - 2) * 0.22f; val oz = (i % 2) * 0.24f
            pushBox(rx + ox, ry + 0.48f, rz + oz, 0.035f, 0.52f, 0.035f, 0xFF5D9E4A.toInt())
            pushBox(rx + ox, ry + 0.96f, rz + oz, 0.055f, 0.12f, 0.055f, 0xFF6D4C41.toInt())
        }
        // Molted eagle feather perch marker
        val (ex, ez) = eagleFeatherPerchXZ(extX, extZ)
        val ey = reg.terrainHeightAt(ex, ez)
        pushBox(ex, ey + 0.10f, ez, 0.28f, 0.12f, 0.24f, 0xFF64748B.toInt())
        pushBox(ex + 0.04f, ey + 0.25f, ez, 0.18f, 0.03f, 0.05f, 0xFFF8FAFC.toInt())
        // Warp-weighted linen loom + drop-spindle stand
        val (lx, lz) = loomAndSpindleXZ(extX, extZ)
        val ly = reg.terrainHeightAt(lx, lz)
        pushBox(lx - 0.48f, ly + 0.65f, lz, 0.07f, 0.68f, 0.07f, 0xFF6D4C41.toInt())
        pushBox(lx + 0.48f, ly + 0.65f, lz, 0.07f, 0.68f, 0.07f, 0xFF6D4C41.toInt())
        pushBox(lx, ly + 1.24f, lz, 0.58f, 0.06f, 0.08f, 0xFF5D4037.toInt())
        pushBox(lx, ly + 0.66f, lz, 0.38f, 0.44f, 0.03f, 0xFFEADCC2.toInt())
        // Scriptorium writing desk + woodblock relief press
        val (sx, sz) = scriptoriumAndPressXZ(extX, extZ)
        val sy = reg.terrainHeightAt(sx, sz)
        pushBox(sx, sy + 0.40f, sz, 0.64f, 0.40f, 0.38f, 0xFF5D4037.toInt())
        pushBox(sx - 0.18f, sy + 0.82f, sz, 0.22f, 0.03f, 0.28f, 0xFFF5ECD7.toInt())
        pushBox(sx + 0.28f, sy + 0.88f, sz, 0.18f, 0.10f, 0.24f, 0xFF334155.toInt())
    }
}
