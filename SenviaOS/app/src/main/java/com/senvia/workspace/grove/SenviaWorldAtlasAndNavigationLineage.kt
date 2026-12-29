package com.senvia.workspace.grove

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.docs.SenviaDocsAndRegistry
import com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Interactive World Atlas, History of Maps / Global Navigation / Global Communications,
 * and Simple-Machines-to-Expressive-Systems Prerequisite Predicate Timeline DAG
 * with explicit Lexical Grounding (`associatedWord` + `lexicalWhyNeeded` + `whatWasLearned`).
 *
 * Pure Kotlin core models & projections (zero `org.json.*` imports) so all geodetic math
 * and DAG integrity checks run cleanly in host JVM unit tests.
 */
object SenviaWorldAtlasAndNavigationLineage {

    enum class AtlasProjection(val id: String, val label: String) {
        ROBINSON("robinson", "Robinson Map"),
        ORTHOGRAPHIC("orthographic", "3D Globe"),
    }

    enum class LineageTrack(val code: String, val label: String, val accentArgb: Int) {
        SIMPLE_MACHINES_TO_EXPRESSIVE("MACHINES", "Simple Machines → Expressive", 0xFFF59E0B.toInt()),
        MAPS_NAVIGATION_AND_COMMS("ATLAS_NAV", "Maps, Nav & Comms", 0xFF38BDF8.toInt()),
        ONE_WORLD_CONVERGENCE("ONE_WORLD", "One World Society", 0xFF34D399.toInt()),
    }

    data class GeoPoint(val latDeg: Float, val lonDeg: Float)
    data class PolyRoute(
        val id: String,
        val label: String,
        val era: String,
        val colorArgb: Int,
        val points: List<GeoPoint>,
        val note: String,
    )

    data class AtlasLocalePin(
        val biome: GroveBiomeEnvironment,
        val isHeritageMonument: Boolean,
        val sectorX: Int,
        val sectorZ: Int,
        val categoryColorArgb: Int,
        val shortName: String,
        val culturalNote: String,
    )

    data class PrerequisiteLexicalNode(
        val id: String,
        val track: LineageTrack,
        val yearApprox: Int,
        val eraLabel: String,
        val title: String,
        val associatedWord: String,
        val lexicalWhyNeeded: String,
        val whatWasLearned: String,
        val prerequisiteIds: List<String>,
        val primaryContext: GrovePredicateTimelinesAndFoundations.ContextFrameDomain,
        val compositeContexts: List<GrovePredicateTimelinesAndFoundations.ContextFrameDomain>,
        val witnesses: List<GrovePredicateTimelinesAndFoundations.SourceWitnessRef>,
    ) {
        fun isProperlyCrossReferenced(): Boolean =
            witnesses.size >= 2 && witnesses.any { it.kind != "OPENLIBRE_OER" }

        fun toJsonString(): String = buildString {
            append("{")
            append("\"id\":${q(id)},\"track\":${q(track.code)},\"year\":$yearApprox,")
            append("\"era\":${q(eraLabel)},\"title\":${q(title)},")
            append("\"word\":${q(associatedWord)},\"learned\":${q(whatWasLearned)},")
            append("\"prereqs\":[${prerequisiteIds.joinToString(",") { q(it) }}],")
            append("\"xref\":${isProperlyCrossReferenced()}")
            append("}")
        }
    }

    private fun q(s: String): String = buildString {
        append('"')
        for (c in s) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                else -> append(c)
            }
        }
        append('"')
    }

    // Simplified vector continental outlines (latDeg, lonDeg) for offline world atlas rendering
    val CONTINENT_POLYGONS: List<List<GeoPoint>> = listOf(
        // North America
        listOf(
            GeoPoint(70f, -162f), GeoPoint(71f, -135f), GeoPoint(69f, -95f), GeoPoint(60f, -64f),
            GeoPoint(45f, -60f), GeoPoint(32f, -81f), GeoPoint(25f, -80f), GeoPoint(29f, -94f),
            GeoPoint(18f, -88f), GeoPoint(8f, -78f), GeoPoint(10f, -86f), GeoPoint(20f, -106f),
            GeoPoint(32f, -117f), GeoPoint(48f, -125f), GeoPoint(60f, -145f), GeoPoint(64f, -166f),
        ),
        // South America
        listOf(
            GeoPoint(11f, -75f), GeoPoint(10f, -62f), GeoPoint(0f, -50f), GeoPoint(-7f, -35f),
            GeoPoint(-23f, -43f), GeoPoint(-36f, -55f), GeoPoint(-54f, -68f), GeoPoint(-48f, -75f),
            GeoPoint(-18f, -71f), GeoPoint(-4f, -81f),
        ),
        // Eurasia (Europe + Asia)
        listOf(
            GeoPoint(36f, -9f), GeoPoint(43f, -9f), GeoPoint(51f, 2f), GeoPoint(60f, 5f),
            GeoPoint(70f, 24f), GeoPoint(71f, 68f), GeoPoint(73f, 118f), GeoPoint(68f, 172f),
            GeoPoint(55f, 162f), GeoPoint(52f, 140f), GeoPoint(39f, 122f), GeoPoint(31f, 122f),
            GeoPoint(22f, 114f), GeoPoint(11f, 109f), GeoPoint(1f, 104f), GeoPoint(16f, 97f),
            GeoPoint(22f, 88f), GeoPoint(8f, 77f), GeoPoint(24f, 68f), GeoPoint(26f, 56f),
            GeoPoint(12f, 44f), GeoPoint(30f, 32f), GeoPoint(36f, 28f), GeoPoint(40f, 22f),
            GeoPoint(45f, 13f), GeoPoint(40f, 18f), GeoPoint(38f, 12f), GeoPoint(43f, 3f),
        ),
        // Africa
        listOf(
            GeoPoint(35f, -6f), GeoPoint(37f, 10f), GeoPoint(32f, 15f), GeoPoint(31f, 32f),
            GeoPoint(12f, 43f), GeoPoint(11f, 51f), GeoPoint(-10f, 40f), GeoPoint(-26f, 33f),
            GeoPoint(-34f, 20f), GeoPoint(-22f, 14f), GeoPoint(4f, 9f), GeoPoint(5f, -8f),
            GeoPoint(15f, -17f), GeoPoint(27f, -13f),
        ),
        // Australia
        listOf(
            GeoPoint(-12f, 131f), GeoPoint(-12f, 143f), GeoPoint(-26f, 153f), GeoPoint(-38f, 149f),
            GeoPoint(-35f, 135f), GeoPoint(-34f, 115f), GeoPoint(-22f, 114f),
        ),
        // Greenland
        listOf(
            GeoPoint(60f, -44f), GeoPoint(72f, -22f), GeoPoint(82f, -30f), GeoPoint(78f, -68f),
            GeoPoint(66f, -54f),
        ),
        // Japan + UK
        listOf(GeoPoint(31f, 130f), GeoPoint(35f, 136f), GeoPoint(40f, 141f), GeoPoint(44f, 144f), GeoPoint(38f, 139f)),
        listOf(GeoPoint(50f, -5f), GeoPoint(52f, 2f), GeoPoint(58f, -2f), GeoPoint(57f, -6f)),
    )

    val HISTORIC_NAVIGATION_ROUTES: List<PolyRoute> = listOf(
        PolyRoute(
            "nav:polynesian_triangle", "Polynesian Star-Compass & Mattang Triangle", "c. 1000 BCE–1200 CE",
            0xFFFBBF24.toInt(),
            listOf(GeoPoint(21.3f, -157.8f), GeoPoint(-17.5f, -149.6f), GeoPoint(-27.1f, -109.3f), GeoPoint(-17.5f, -149.6f), GeoPoint(-36.8f, 174.8f)),
            "Wayfinding by ocean swell interference (mattang stick charts), zenith stars, and seabird flight arcs.",
        ),
        PolyRoute(
            "nav:kamal_monsoon", "Indian Ocean Kamal & Monsoon Silk-Sea Arc", "c. 200 BCE–1500 CE",
            0xFFF59E0B.toInt(),
            listOf(GeoPoint(11.2f, 75.8f), GeoPoint(23.6f, 58.4f), GeoPoint(-4.0f, 39.7f), GeoPoint(11.2f, 75.8f), GeoPoint(1.3f, 103.8f), GeoPoint(23.1f, 113.2f)),
            "Seasonal monsoon winds navigated with the wooden kamal latitude tablet and Arabic/Chinese magnetic needles.",
        ),
        PolyRoute(
            "nav:harrison_h4_atlantic", "Harrison H4 Chronometer Longitude Trial", "1761 CE",
            0xFFFDE047.toInt(),
            listOf(GeoPoint(50.8f, -1.1f), GeoPoint(32.6f, -16.9f), GeoPoint(18.0f, -76.8f)),
            "Solved longitude at sea by keeping Portsmouth reference time (15° = 1 hour difference from local solar noon).",
        ),
        PolyRoute(
            "nav:eratosthenes_meridian", "Eratosthenes Alexandria–Syene Meridian Arc", "c. 240 BCE",
            0xFFFB923C.toInt(),
            listOf(GeoPoint(31.2f, 29.9f), GeoPoint(24.1f, 32.9f)),
            "Measured Earth's circumference from the 7.2° midday shadow angle between Syene and Alexandria.",
        ),
    )

    val GLOBAL_COMMUNICATIONS_LINKS: List<PolyRoute> = listOf(
        PolyRoute(
            "comm:silk_postal", "Silk Road & Persian Postal Relay (Angarium)", "c. 500 BCE–1300 CE",
            0xFF2DD4BF.toInt(),
            listOf(GeoPoint(34.3f, 108.9f), GeoPoint(39.7f, 66.9f), GeoPoint(35.7f, 51.4f), GeoPoint(31.2f, 29.9f), GeoPoint(41.9f, 12.5f)),
            "Mounted relay stations carrying paper, silk, movable-type ideas, astronomy, and compass knowledge across Eurasia.",
        ),
        PolyRoute(
            "comm:chappe_semaphore", "Chappe Optical Semaphore (Paris–Lille)", "1794 CE",
            0xFF67E8F9.toInt(),
            listOf(GeoPoint(48.86f, 2.35f), GeoPoint(50.63f, 3.06f)),
            "Hilltop articulated timber arms sent encoded dispatches at sight speed—first modern telegraph network.",
        ),
        PolyRoute(
            "comm:atlantic_telegraph_1866", "Transatlantic Telegraph Cable (Valentia–Heart's Content)", "1866 CE",
            0xFF38BDF8.toInt(),
            listOf(GeoPoint(51.9f, -10.3f), GeoPoint(47.9f, -53.4f)),
            "Gutta-percha insulated copper reduced Europe–America letters from 10 days by ship to minutes.",
        ),
        PolyRoute(
            "comm:marconi_radio_1901", "Marconi Transatlantic Wireless Arc (Poldhu–St. John's)", "1901 CE",
            0xFF818CF8.toInt(),
            listOf(GeoPoint(50.0f, -5.3f), GeoPoint(47.6f, -52.7f)),
            "Electromagnetic waves bounced off the ionosphere (Kennelly–Heaviside layer), freeing communication from cables.",
        ),
        PolyRoute(
            "comm:fiber_pacific_ring", "Submarine Silica Optical Fiber & Packet Ring", "1988–2026 CE",
            0xFF22D3EE.toInt(),
            listOf(GeoPoint(48.7f, -122.5f), GeoPoint(35.7f, 139.7f), GeoPoint(30.3f, 120.2f), GeoPoint(1.3f, 103.8f), GeoPoint(19.1f, 72.9f), GeoPoint(30.0f, 31.1f), GeoPoint(51.5f, -0.1f), GeoPoint(40.7f, -74.0f), GeoPoint(48.7f, -122.5f)),
            "Total internal reflection inside ultra-pure fused-silica glass carries global internet traffic across oceans.",
        ),
    )

    val LOCALE_PINS: List<AtlasLocalePin> by lazy {
        val heritageSet = setOf(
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
        GroveBiomeEnvironment.values().map { b ->
            val (sx, sz) = SenviaNoaaBiomeAndWorldManager.canonicalSectorCoordsForBiome(b)
            val isHer = b in heritageSet
            val col = when {
                isHer -> 0xFFFDE047.toInt()
                b.isAridDesert -> 0xFFFB923C.toInt()
                b.hasActiveRiverChannel && (b.id.contains("COASTAL") || b.id.contains("SWAMP") || b.id.contains("PATAGONIA")) -> 0xFF38BDF8.toInt()
                else -> 0xFF4ADE80.toInt()
            }
            AtlasLocalePin(
                biome = b,
                isHeritageMonument = isHer,
                sectorX = sx,
                sectorZ = sz,
                categoryColorArgb = col,
                shortName = b.localeName.substringBefore(",").take(22),
                culturalNote = if (isHer) "World Heritage locale — graded masonry, vernacular structure & field guide." else "Ecological biome — NOAA baseline ${b.noaaStationId}, elev ${b.elevationM} m.",
            )
        }
    }

    private fun w(id: String, title: String, kind: String, ref: String) =
        GrovePredicateTimelinesAndFoundations.SourceWitnessRef(id, title, kind, ref)

    private val D_AUTO = GrovePredicateTimelinesAndFoundations.ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING
    private val D_HIST = GrovePredicateTimelinesAndFoundations.ContextFrameDomain.HISTORY_CIVILIZATION
    private val D_ETH = GrovePredicateTimelinesAndFoundations.ContextFrameDomain.ETHICS_STEWARDSHIP
    private val D_PSY = GrovePredicateTimelinesAndFoundations.ContextFrameDomain.PSYCHOLOGY_COGNITION
    private val D_ORAL = GrovePredicateTimelinesAndFoundations.ContextFrameDomain.ORAL_TRADITION_FABLE
    private val D_GLASS = GrovePredicateTimelinesAndFoundations.ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY
    private val D_ECO = GrovePredicateTimelinesAndFoundations.ContextFrameDomain.BACKYARD_ECOLOGY_FIELD

    val PREREQUISITE_LINEAGE_NODES: List<PrerequisiteLexicalNode> = listOf(
        // 1. Simple Machines Foundations
        PrerequisiteLexicalNode(
            "dag:lever_balance", LineageTrack.SIMPLE_MACHINES_TO_EXPRESSIVE, -250, "c. 250 BCE",
            "Lever, Fulcrum & Mechanical Advantage",
            "μοχλός (mochlos) / lever — 'lifting bar' & fulcrum ('prop')",
            "Until force, arm length, and pivot had distinct names, builders passed lift tricks only by imitation instead of multiplying strength predictably.",
            "Static torque equilibrium (F₁·d₁ = F₂·d₂) trades distance for force — power can be amplified honestly by geometry.",
            emptyList(), D_AUTO, listOf(D_AUTO, D_HIST),
            listOf(w("arch_plane", "Archimedes, On the Equilibrium of Planes I (PD)", "PRIMARY_PD", "Prop. 6–7"), w("ol_stat", "OpenLibre Engineering Statics — Moments (OER)", "OPENLIBRE_OER", "libretexts:statics_moments")),
        ),
        PrerequisiteLexicalNode(
            "dag:wheel_pulley_screw", LineageTrack.SIMPLE_MACHINES_TO_EXPRESSIVE, -150, "c. 300–50 BCE",
            "Wheel, Pulley, Wedge, Inclined Plane & Screw",
            "μηχανή (mēchanē) / machina — 'contrivance, engine' & ἕλιξ (helix) — 'spiral'",
            "Grouping five shapes under one family name ('simple machines') let engineers decompose cranes, presses, and water-screws into reusable parts.",
            "Every continuous rotary or linear press reduces to work conservation (W = F·d), letting muscle, wind, or water lift tons smoothly.",
            listOf("dag:lever_balance"), D_AUTO, listOf(D_AUTO, D_HIST),
            listOf(w("heron_mech", "Heron of Alexandria, Mechanics II (PD)", "PRIMARY_PD", "Six Simple Machines"), w("vitruv_x", "Vitruvius, De Architectura X (PD)", "PRIMARY_PD", "Book X.1–6")),
        ),
        PrerequisiteLexicalNode(
            "dag:gear_escapement", LineageTrack.SIMPLE_MACHINES_TO_EXPRESSIVE, 1280, "c. 120 BCE–1300 CE",
            "Toothed Gear Trains & Mechanical Escapement",
            "escapement / ratio (λόγος) — 'controlled release by counted tooth-ratio'",
            "Naming the 'escapement' separated stored weight energy from regular beat pulses, turning blind spinning wheels into instruments of shared time.",
            "Integer tooth ratios encode exact arithmetic physically (Antikythera calendar, Su Song & European tower clocks).",
            listOf("dag:wheel_pulley_screw"), D_AUTO, listOf(D_AUTO, D_HIST, D_PSY),
            listOf(w("su_song", "Su Song, Xin Yixiang Fayao (1092, PD)", "PRIMARY_PD", "Waterwheel Escapement"), w("van_loon", "van Loon, The Story of Mankind (PD)", "HISTORICAL_MONOGRAPH", "Gutenberg #754")),
        ),
        PrerequisiteLexicalNode(
            "dag:type_jacquard", LineageTrack.SIMPLE_MACHINES_TO_EXPRESSIVE, 1804, "1040–1804 CE",
            "Movable Type, Screw Press & Jacquard Punched Cards",
            "τύπος (typos) / press & pattern card — 'reusable impression / stored program'",
            "Treating a letterform or weave instruction as a discrete movable symbol unlocked mass literacy and interchangeable machine control.",
            "Information can be encoded independently of the ink or silk it produces — separating hardware loom from woven software.",
            listOf("dag:gear_escapement"), D_HIST, listOf(D_HIST, D_AUTO, D_ORAL),
            listOf(w("bi_sheng", "Shen Kuo, Dream Pool Essays (1088, PD)", "PRIMARY_PD", "Bi Sheng Movable Type"), w("gutenberg_press", "Vitruvian Screw Press Adaptation (Historical)", "HISTORICAL_MONOGRAPH", "Mainz 1450 / Jacquard 1804")),
        ),
        PrerequisiteLexicalNode(
            "dag:thermo_transducer", LineageTrack.SIMPLE_MACHINES_TO_EXPRESSIVE, 1876, "1712–1876 CE",
            "Heat Engines & Electro-Acoustic Transducers",
            "transducer (trans-ducere) — 'energy-across-leader' & entropy (ἐντροπή)",
            "Calling a microphone, speaker, or motor a 'transducer' unified heat, motion, electricity, and human voice under one energy language.",
            "Physical work and sound waves convert bidirectionally into electric current (conservation + Shannon-limited fidelity).",
            listOf("dag:wheel_pulley_screw", "dag:gear_escapement"), D_GLASS, listOf(D_GLASS, D_AUTO, D_HIST),
            listOf(w("maxwell_em", "Maxwell, Treatise on Electricity & Magnetism (PD)", "PRIMARY_PD", "Gutenberg #56907"), w("ol_thermo", "OpenLibre Thermodynamics — Entropy (OER)", "OPENLIBRE_OER", "libretexts:thermo_2nd_law")),
        ),
        PrerequisiteLexicalNode(
            "dag:logic_bit_automata", LineageTrack.SIMPLE_MACHINES_TO_EXPRESSIVE, 1948, "1854–1948 CE",
            "Boolean Logic Gates, Stored Program & the Bit",
            "bit (binary digit, Tukey/Shannon 1948) — 'smallest yes/no distinction'",
            "Before 'bit' and 'entropy' were named, noise, switches, telegrams, and logic had no common yardstick for measuring certainty.",
            "All text, maps, music, and 3D geometry can be faithfully compressed, checked for error, and computed using pure yes/no switches.",
            listOf("dag:type_jacquard", "dag:thermo_transducer"), D_AUTO, listOf(D_AUTO, D_PSY, D_ETH),
            listOf(w("boole_laws", "George Boole, Laws of Thought (1854, PD)", "PRIMARY_PD", "Ch. II–III"), w("shannon_48", "Claude Shannon, Mathematical Theory of Communication (1948)", "HISTORICAL_MONOGRAPH", "BSTJ 27:379–423")),
        ),
        PrerequisiteLexicalNode(
            "dag:expressive_systems", LineageTrack.SIMPLE_MACHINES_TO_EXPRESSIVE, 2026, "1971–2026 CE",
            "Microprocessors, Kinematics, Synthesis & Expressive Minds",
            "cybernetics / expression — 'steered feedback giving voice to human craft'",
            "Naming feedback, synthesis, and non-assuming reasoning keeps powerful tools intelligible, honest, and creative rather than opaque magic.",
            "Six simple machines plus counted ratios, energy transducers, and bits bloom into 3D worlds, music studios, and grounded companions.",
            listOf("dag:logic_bit_automata"), D_AUTO, listOf(D_AUTO, D_ETH, D_PSY),
            listOf(w("wiener_note", "James, Principles of Psychology (1890, PD — Habit & Attention)", "PRIMARY_PD", "Gutenberg #57628"), w("senvia_field", "SenviaOS Engine Ear, CAD & Grove Audits (Field Obs.)", "FIELD_OBSERVATION", "v1.8.5 Verified Suite")),
        ),
        // 2. Maps, Global Navigation & Communications Lineage
        PrerequisiteLexicalNode(
            "dag:oral_stick_chart", LineageTrack.MAPS_NAVIGATION_AND_COMMS, -1000, "Prehistoric–1200 CE",
            "Oral Wayfinding & Polynesian Mattang Swell Charts",
            "mattang / rebbelib — 'wave-node lattice' & memory-songline",
            "Without shared words for zenith star rising-points and refracted swells, open-ocean voyagers could not teach routes to the next generation.",
            "The ocean itself is a readable interference map — islands announce themselves by bent waves, clouds, and homing birds.",
            emptyList(), D_ORAL, listOf(D_ORAL, D_ECO, D_HIST),
            listOf(w("polynesian_oral", "Pacific Oral Wayfinding & Stick-Chart Tradition", "HISTORICAL_MONOGRAPH", "Bishop Museum Ethnog."), w("comstock_field", "Comstock, Handbook of Nature-Study (1911, PD)", "PRIMARY_PD", "Field Observation Ethos")),
        ),
        PrerequisiteLexicalNode(
            "dag:gnomon_graticule", LineageTrack.MAPS_NAVIGATION_AND_COMMS, -240, "c. 240 BCE–270 CE",
            "Eratosthenes' Meridian, Ptolemy's Graticule & Pei Xiu's Grid",
            "χάρτης (chartēs) / meridianus — 'measured midday arc & coordinate sheet'",
            "Naming latitude, longitude, and grid scale let distant observers merge local sketches onto one curved planetary surface.",
            "A curved Earth can be measured by shadows (7.2° → ~40,000 km) and indexed systematically by orthogonal coordinates.",
            listOf("dag:oral_stick_chart"), D_HIST, listOf(D_HIST, D_AUTO),
            listOf(w("ptolemy_geog", "Ptolemy, Geographia & Pei Xiu Six Principles (PD)", "PRIMARY_PD", "Alexandria / Jin Dynasty"), w("ol_geo", "OpenLibre World Regional Geography — Graticules (OER)", "OPENLIBRE_OER", "libretexts:geo_graticule")),
        ),
        PrerequisiteLexicalNode(
            "dag:compass_kamal_astrolabe", LineageTrack.MAPS_NAVIGATION_AND_COMMS, 1088, "c. 850–1450 CE",
            "Magnetic Compass, Kamal & Mariner's Astrolabe",
            "指南 (zhǐnán) 'south-pointer' / astrolabe — 'star-taker'",
            "Separating magnetic heading from star altitude gave sailors reliable vocabularies for dead reckoning through fog and monsoon nights.",
            "Earth behaves as a giant magnet aligned roughly N–S; angular star height gives latitude anywhere skies clear.",
            listOf("dag:gnomon_graticule", "dag:wheel_pulley_screw"), D_HIST, listOf(D_HIST, D_GLASS, D_AUTO),
            listOf(w("shen_kuo_mag", "Shen Kuo, Dream Pool Essays (1088, PD — Magnetic Declination)", "PRIMARY_PD", "Ch. 24"), w("al_idrisi", "Al-Idrisi, Tabula Rogeriana (1154, Historical)", "HISTORICAL_MONOGRAPH", "Palermo World Atlas")),
        ),
        PrerequisiteLexicalNode(
            "dag:mercator_atlas", LineageTrack.MAPS_NAVIGATION_AND_COMMS, 1569, "1569–1595 CE",
            "Conformal Projection & the First Bound 'Atlas'",
            "atlas (Mercator 1595) & rhumb line / loxodrome — 'constant-bearing curve'",
            "Naming the book an 'Atlas' framed Earth as one unified reference work rather than disconnected harbor scrolls.",
            "Every flat map trades off area, angle, or distance — conformal projection preserves compass bearings for ocean crossing.",
            listOf("dag:compass_kamal_astrolabe"), D_HIST, listOf(D_HIST, D_AUTO),
            listOf(w("mercator_1569", "Mercator, Nova et Aucta Orbis Terrae Descriptio (1569, PD)", "PRIMARY_PD", "Duisburg Wall Map"), w("bowditch_nav", "Bowditch, American Practical Navigator (PD)", "PRIMARY_PD", "Ch. 3 Projections")),
        ),
        PrerequisiteLexicalNode(
            "dag:marine_chronometer", LineageTrack.MAPS_NAVIGATION_AND_COMMS, 1761, "1735–1765 CE",
            "Harrison's H4 Marine Chronometer Solves Longitude",
            "chronometer (χρόνος + μέτρον) — 'time-measurer defeating drift at sea'",
            "Linking time explicitly to longitude (1 hour = 15°) turned horology from parlor luxury into a life-saving global navigation tool.",
            "Temperature-compensated escapements let ships know home-port time anywhere on Earth, closing the latitude–longitude pair.",
            listOf("dag:gear_escapement", "dag:mercator_atlas"), D_AUTO, listOf(D_AUTO, D_HIST, D_ETH),
            listOf(w("harrison_h4", "Board of Longitude Trials of H4 (1761–1764, PD)", "PRIMARY_PD", "Royal Observatory Greenwich"), w("bowditch_lon", "Bowditch, American Practical Navigator — Longitude (PD)", "PRIMARY_PD", "Celestial Sight Reduction")),
        ),
        PrerequisiteLexicalNode(
            "dag:semaphore_telegraph", LineageTrack.MAPS_NAVIGATION_AND_COMMS, 1866, "1794–1866 CE",
            "Chappe Optical Semaphore & Transatlantic Telegraph",
            "telegraph (τῆλε + γράφειν) — 'far-writing' faster than horse or ship",
            "Coining 'telegraph' freed human thought from the speed of footsteps and sails for the first time in recorded history.",
            "Encoded pulses (Morse code) cross oceans inside insulated copper conductors, shrinking continents to conversational delay.",
            listOf("dag:type_jacquard", "dag:thermo_transducer"), D_HIST, listOf(D_HIST, D_GLASS, D_AUTO),
            listOf(w("morse_1844", "U.S. Patent 1,647 / Baltimore–Washington Line (1844, PD)", "PRIMARY_PD", "Public Record"), w("cable_1866", "1866 Valentia–Heart's Content Cable Log (Historical)", "HISTORICAL_MONOGRAPH", "SS Great Eastern")),
        ),
        PrerequisiteLexicalNode(
            "dag:radio_and_fiber", LineageTrack.MAPS_NAVIGATION_AND_COMMS, 1988, "1901–1988 CE",
            "Ionospheric Radio & Fused-Silica Submarine Optical Fiber",
            "wavelength / photonics / packet — 'light-pulses carrying shared packets'",
            "Naming radio bands and packet routing let billions of independent devices share oceans and airwaves without colliding.",
            "5,000 years of silica glassmaking culminated in hair-thin optical fibers carrying terabits per second across every seabed.",
            listOf("dag:semaphore_telegraph", "dag:logic_bit_automata"), D_GLASS, listOf(D_GLASS, D_HIST, D_AUTO),
            listOf(w("marconi_1901", "Marconi Wireless Co. Transatlantic Signal Log (1901, PD)", "PRIMARY_PD", "Poldhu–St. John's"), w("tat8_fiber", "TAT-8 Transatlantic Optical Fiber Milestone (Historical)", "HISTORICAL_MONOGRAPH", "1988 Silica Trunk")),
        ),
        PrerequisiteLexicalNode(
            "dag:gps_atomic_trilateration", LineageTrack.MAPS_NAVIGATION_AND_COMMS, 1995, "1973–1995 CE",
            "Atomic-Clock Orbital GPS & Relativistic Navigation",
            "ephemeris / trilateration — 'finding one's place from light-travel time'",
            "Unifying clocks, orbits, and radio packets turned Harrison's single ship chronometer into a sky-full of synchronized lighthouses.",
            "General and special relativity are everyday engineering corrections: without them, GPS drifts >10 km every single day.",
            listOf("dag:marine_chronometer", "dag:radio_and_fiber"), D_AUTO, listOf(D_AUTO, D_HIST),
            listOf(w("nist_time", "NIST Special Pub. 330 — Atomic Second (PD)", "PRIMARY_PD", "Cs-133 Hyperfine Freq"), w("gps_icd", "NAVSTAR GPS Public Interface Spec (PD)", "PRIMARY_PD", "IS-GPS-200")),
        ),
        PrerequisiteLexicalNode(
            "dag:one_world_society", LineageTrack.ONE_WORLD_CONVERGENCE, 2026, "1968–2026 CE",
            "One World Society, Shared Heritage & Grounded Stewardship",
            "οἰκουμένη (oikoumenē) / cosmopolis — 'one shared inhabited home'",
            "Having a single name for our shared home reminds engineers, linguists, and stewards that every tool serves human dignity and living ecosystems.",
            "When maps, navigation, communications, and expressive machines converge responsibly, diverse cultures meet as neighbors rather than strangers.",
            listOf("dag:expressive_systems", "dag:gps_atomic_trilateration"), D_ETH, listOf(D_ETH, D_ORAL, D_ECO, D_PSY),
            listOf(w("aristotle_eth", "Aristotle, Nicomachean Ethics (PD — Civic Friendship)", "PRIMARY_PD", "Gutenberg #8438"), w("aesop_bundle", "Aesop's Fables — The Bundle of Sticks (PD)", "PRIMARY_PD", "Gutenberg #21")),
        ),
    )

    fun projectPoint(
        latDeg: Float,
        lonDeg: Float,
        projection: AtlasProjection,
        cx: Float,
        cy: Float,
        halfW: Float,
        halfH: Float,
        centerLatDeg: Float = 15f,
        centerLonDeg: Float = 0f,
    ): FloatArray {
        return when (projection) {
            AtlasProjection.ROBINSON -> {
                // Smooth pseudo-cylindrical Robinson-style approximation normalized to [-1..1]
                val latRad = latDeg.coerceIn(-89.9f, 89.9f) * PI.toFloat() / 180f
                val dLon = wrapLon180(lonDeg - centerLonDeg) / 180f
                val latFrac = latDeg.coerceIn(-90f, 90f) / 90f
                val xNorm = dLon * (0.8487f - 0.19f * latFrac * latFrac - 0.13f * latFrac * latFrac * latFrac * latFrac).coerceIn(0.45f, 1.0f)
                val yNorm = -(latRad / (PI.toFloat() * 0.5f)) * (0.94f + 0.06f * cos(latRad))
                floatArrayOf(cx + xNorm * halfW, cy + yNorm * halfH, 1f)
            }
            AtlasProjection.ORTHOGRAPHIC -> {
                val r = minOf(halfW, halfH) * 0.94f
                val phi = latDeg * PI.toFloat() / 180f
                val lam = lonDeg * PI.toFloat() / 180f
                val phi0 = centerLatDeg * PI.toFloat() / 180f
                val lam0 = centerLonDeg * PI.toFloat() / 180f
                val cosC = sin(phi0) * sin(phi) + cos(phi0) * cos(phi) * cos(lam - lam0)
                val xNorm = cos(phi) * sin(lam - lam0)
                val yNorm = cos(phi0) * sin(phi) - sin(phi0) * cos(phi) * cos(lam - lam0)
                floatArrayOf(cx + xNorm * r, cy - yNorm * r, if (cosC >= 0f) 1f else 0f)
            }
        }
    }

    private fun wrapLon180(d: Float): Float {
        var x = d
        while (x > 180f) x -= 360f
        while (x < -180f) x += 360f
        return x
    }

    fun verifyPrerequisiteDagIntegrity(): Boolean {
        if (PREREQUISITE_LINEAGE_NODES.size < 16) return false
        val byId = PREREQUISITE_LINEAGE_NODES.associateBy { it.id }
        if (byId.size != PREREQUISITE_LINEAGE_NODES.size) return false
        for (n in PREREQUISITE_LINEAGE_NODES) {
            if (n.associatedWord.isBlank() || n.whatWasLearned.isBlank() || n.lexicalWhyNeeded.isBlank()) return false
            if (!n.isProperlyCrossReferenced()) return false
            for (p in n.prerequisiteIds) {
                if (p !in byId) return false
            }
        }
        // DFS 3-color cycle check
        val color = HashMap<String, Int>()
        fun dfs(id: String): Boolean {
            val c = color[id] ?: 0
            if (c == 1) return false // cycle
            if (c == 2) return true
            color[id] = 1
            val node = byId[id] ?: return false
            for (p in node.prerequisiteIds) if (!dfs(p)) return false
            color[id] = 2
            return true
        }
        return PREREQUISITE_LINEAGE_NODES.all { dfs(it.id) }
    }

    fun formatCompactStatusJson(): String = buildString {
        append("{\"ok\":true,")
        append("\"locales\":${LOCALE_PINS.size},")
        append("\"navRoutes\":${HISTORIC_NAVIGATION_ROUTES.size},")
        append("\"commLinks\":${GLOBAL_COMMUNICATIONS_LINKS.size},")
        append("\"dagNodes\":${PREREQUISITE_LINEAGE_NODES.size},")
        append("\"dagValid\":${verifyPrerequisiteDagIntegrity()},")
        append("\"activeBiome\":${q(SenviaNoaaBiomeAndWorldManager.activeBiome.id)}}")
    }

    fun formatLineageDigestJson(trackFilter: String = ""): String {
        val k = trackFilter.trim().uppercase(Locale.US)
        val filtered = if (k.isEmpty()) PREREQUISITE_LINEAGE_NODES else PREREQUISITE_LINEAGE_NODES.filter { it.track.code == k }
        return buildString {
            append("{\"ok\":true,\"count\":${filtered.size},\"nodes\":[")
            filtered.forEachIndexed { i, n ->
                if (i > 0) append(",")
                append(n.toJsonString())
            }
            append("]}")
        }
    }

    fun renderLineageCardsInto(
        activity: Activity,
        container: LinearLayout,
        query: String = "",
        trackFilter: LineageTrack? = null,
    ) {
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val ql = query.trim().lowercase(Locale.US)
        val byTitle = PREREQUISITE_LINEAGE_NODES.associate { it.id to it.title }
        val nodes = PREREQUISITE_LINEAGE_NODES.filter { n ->
            (trackFilter == null || n.track == trackFilter) &&
                (ql.isEmpty() || n.title.lowercase(Locale.US).contains(ql) ||
                    n.associatedWord.lowercase(Locale.US).contains(ql) ||
                    n.whatWasLearned.lowercase(Locale.US).contains(ql) ||
                    n.lexicalWhyNeeded.lowercase(Locale.US).contains(ql))
        }
        container.addView(TextView(activity).apply {
            typeface = tf; textSize = 11.2f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(0, (10 * d).roundToInt(), 0, (4 * d).roundToInt())
            text = "🔗 PREREQUISITE LEXICAL TIMELINE (${nodes.size} DAG Nodes — DAG=${if (verifyPrerequisiteDagIntegrity()) "VALID ✓" else "ERR"})"
        })
        for (n in nodes) {
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(0xFF0A1D26.toInt(), n.track.accentArgb, 11f * d, 1)
                val p = (9 * d).roundToInt(); setPadding(p, p, p, p)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (5 * d).roundToInt()
                }
            }
            card.addView(TextView(activity).apply {
                typeface = tf; textSize = 10.4f; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "[${n.eraLabel}] ${n.title}"
            })
            card.addView(TextView(activity).apply {
                typeface = Typeface.MONOSPACE; textSize = 8.9f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "🔑 Word: ${n.associatedWord}"
                setPadding(0, (2 * d).roundToInt(), 0, 0)
            })
            val prereqLabels = if (n.prerequisiteIds.isEmpty()) "Foundation Root (First Principles)" else n.prerequisiteIds.joinToString(" + ") { byTitle[it]?.take(28) ?: it }
            card.addView(TextView(activity).apply {
                typeface = Typeface.MONOSPACE; textSize = 8.2f; setTextColor(n.track.accentArgb)
                text = "⬅ Prereqs: $prereqLabels  •  XREF ✓ (${n.witnesses.size})"
            })
            card.addView(TextView(activity).apply {
                typeface = tf; textSize = 9.0f; setTextColor(0xFFCBD5E1.toInt())
                text = "Why named: ${n.lexicalWhyNeeded}\n💡 Learned: ${n.whatWasLearned}"
                setPadding(0, (2 * d).roundToInt(), 0, 0)
            })
            container.addView(card)
        }
    }

    fun showWorldAtlasDialog(activity: Activity) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(activity)
        var projection = AtlasProjection.ROBINSON
        var centerLon = 10f
        var centerLat = 18f
        var showNav = true
        var showComms = true
        var showPins = true
        var selectedPin = LOCALE_PINS.firstOrNull { it.biome == SenviaNoaaBiomeAndWorldManager.activeBiome } ?: LOCALE_PINS.first()
        var activeTrack: LineageTrack? = null

        val scroll = ScrollView(activity).apply { setBackgroundColor(0xFF051118.toInt()) }
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = (11 * d).roundToInt(); setPadding(p, p, p, p)
        }
        scroll.addView(root)

        root.addView(TextView(activity).apply {
            typeface = tf; textSize = 12.2f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "🗺 WORLD ATLAS — MAPS, NAVIGATION, COMMS & ONE WORLD LINEAGE"
            setPadding(0, 0, 0, (4 * d).roundToInt())
        })

        lateinit var pinCardTv: TextView
        lateinit var mapView: View
        lateinit var lineageWrap: LinearLayout

        fun updatePinCard() {
            val b = selectedPin.biome
            val tag = if (selectedPin.isHeritageMonument) "WORLD HERITAGE" else "BIOME"
            pinCardTv.text =
                "[$tag] ${b.title}\n" +
                    "Coords: ${String.format(Locale.US, "%.3f°, %.3f°", b.latitudeDeg, b.longitudeDeg)}  •  Elev: ${b.elevationM} m  •  NOAA: ${b.noaaStationId}  •  Sector: (${selectedPin.sectorX}, ${selectedPin.sectorZ})\n" +
                    selectedPin.culturalNote
        }

        val ctrlScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val ctrlRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        fun chip(lbl: String, accent: Int, fn: (Button) -> Unit): Button = Button(activity).apply {
            text = lbl; typeface = tf; textSize = 8.9f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((9 * d).roundToInt(), (6 * d).roundToInt(), (9 * d).roundToInt(), (6 * d).roundToInt())
            setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(0xFF0C222D.toInt(), accent, 8f * d, 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = (4 * d).roundToInt()
            }
            setOnClickListener { fn(this) }
        }

        val projBtn = chip("🌐 Robinson Map", 0xFF38BDF8.toInt()) { b ->
            projection = if (projection == AtlasProjection.ROBINSON) AtlasProjection.ORTHOGRAPHIC else AtlasProjection.ROBINSON
            b.text = if (projection == AtlasProjection.ROBINSON) "🌐 Robinson Map" else "🪐 3D Globe"
            mapView.invalidate()
        }
        val navBtn = chip("⛵ Nav: ON", 0xFFFBBF24.toInt()) { b ->
            showNav = !showNav; b.text = if (showNav) "⛵ Nav: ON" else "⛵ Nav: OFF"; mapView.invalidate()
        }
        val commBtn = chip("📡 Comms: ON", 0xFF22D3EE.toInt()) { b ->
            showComms = !showComms; b.text = if (showComms) "📡 Comms: ON" else "📡 Comms: OFF"; mapView.invalidate()
        }
        val pinBtn = chip("📍 18 Sites: ON", 0xFF4ADE80.toInt()) { b ->
            showPins = !showPins; b.text = if (showPins) "📍 18 Sites: ON" else "📍 18 Sites: OFF"; mapView.invalidate()
        }
        ctrlRow.addView(projBtn); ctrlRow.addView(navBtn); ctrlRow.addView(commBtn); ctrlRow.addView(pinBtn)
        ctrlScroll.addView(ctrlRow)
        root.addView(ctrlScroll)

        mapView = object : View(activity) {
            private val bgP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF071923.toInt(); style = Paint.Style.FILL }
            private val oceanP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0B2A3B.toInt(); style = Paint.Style.FILL }
            private val landP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1F4D3F.toInt(); style = Paint.Style.FILL }
            private val landStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAA4ADE80.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.0f * d }
            private val gridP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x3364748B; style = Paint.Style.STROKE; strokeWidth = 0.8f * d }
            private val routeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f * d; strokeCap = Paint.Cap.ROUND }
            private val dashNav = DashPathEffect(floatArrayOf(6f * d, 4f * d), 0f)
            private val pinP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE; textSize = 7.4f * d }
            private val pathTmp = Path()
            private var lastX = 0f; private var lastY = 0f; private var moved = false

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val w = width.toFloat(); val h = height.toFloat()
                if (w < 40f || h < 40f) return
                val cx = w * 0.5f; val cy = h * 0.5f
                val hw = w * 0.48f; val hh = h * 0.45f
                canvas.drawRoundRect(RectF(0f, 0f, w, h), 10f * d, 10f * d, bgP)

                if (projection == AtlasProjection.ORTHOGRAPHIC) {
                    val r = minOf(hw, hh) * 0.94f
                    canvas.drawCircle(cx, cy, r, oceanP)
                    gridP.color = 0x5567E8F9; canvas.drawCircle(cx, cy, r, gridP); gridP.color = 0x3364748B
                } else {
                    canvas.drawRoundRect(RectF(cx - hw, cy - hh, cx + hw, cy + hh), 18f * d, 18f * d, oceanP)
                }

                // Graticule (every 30° lat & lon)
                for (lat in -60..60 step 30) {
                    pathTmp.reset(); var started = false
                    for (lon in -180..180 step 10) {
                        val pt = projectPoint(lat.toFloat(), lon.toFloat(), projection, cx, cy, hw, hh, centerLat, centerLon)
                        if (pt[2] > 0.5f) {
                            if (!started) { pathTmp.moveTo(pt[0], pt[1]); started = true } else pathTmp.lineTo(pt[0], pt[1])
                        } else started = false
                    }
                    canvas.drawPath(pathTmp, gridP)
                }
                for (lon in -180..150 step 30) {
                    pathTmp.reset(); var started = false
                    for (lat in -80..80 step 10) {
                        val pt = projectPoint(lat.toFloat(), lon.toFloat(), projection, cx, cy, hw, hh, centerLat, centerLon)
                        if (pt[2] > 0.5f) {
                            if (!started) { pathTmp.moveTo(pt[0], pt[1]); started = true } else pathTmp.lineTo(pt[0], pt[1])
                        } else started = false
                    }
                    canvas.drawPath(pathTmp, gridP)
                }

                // Continents
                for (poly in CONTINENT_POLYGONS) {
                    pathTmp.reset(); var visAny = false; var first = true
                    for (gp in poly) {
                        val pt = projectPoint(gp.latDeg, gp.lonDeg, projection, cx, cy, hw, hh, centerLat, centerLon)
                        if (projection == AtlasProjection.ROBINSON || pt[2] > 0.5f) {
                            visAny = true
                            if (first) { pathTmp.moveTo(pt[0], pt[1]); first = false } else pathTmp.lineTo(pt[0], pt[1])
                        }
                    }
                    if (visAny) {
                        pathTmp.close()
                        canvas.drawPath(pathTmp, landP)
                        canvas.drawPath(pathTmp, landStroke)
                    }
                }

                // Historic navigation routes (dashed gold/amber)
                if (showNav) {
                    routeP.pathEffect = dashNav
                    for (rt in HISTORIC_NAVIGATION_ROUTES) {
                        routeP.color = rt.colorArgb
                        drawRoute(canvas, rt.points, cx, cy, hw, hh)
                    }
                    routeP.pathEffect = null
                }

                // Global communication & fiber links (solid cyan/violet)
                if (showComms) {
                    for (rt in GLOBAL_COMMUNICATIONS_LINKS) {
                        routeP.color = rt.colorArgb
                        drawRoute(canvas, rt.points, cx, cy, hw, hh)
                    }
                }

                // 18 Biomes & 9 World Heritage pins
                if (showPins) {
                    for (pin in LOCALE_PINS) {
                        val pt = projectPoint(pin.biome.latitudeDeg, pin.biome.longitudeDeg, projection, cx, cy, hw, hh, centerLat, centerLon)
                        if (pt[2] < 0.5f) continue
                        val isSel = (pin.biome == selectedPin.biome)
                        if (isSel) {
                            pinP.color = 0x55FDE047; canvas.drawCircle(pt[0], pt[1], 10f * d, pinP)
                        }
                        pinP.color = pin.categoryColorArgb
                        canvas.drawCircle(pt[0], pt[1], if (isSel) 5.0f * d else if (pin.isHeritageMonument) 3.8f * d else 3.2f * d, pinP)
                        if (isSel || pin.isHeritageMonument) {
                            txtP.color = if (isSel) 0xFFFDE047.toInt() else 0xFFE2E8F0.toInt()
                            canvas.drawText(pin.shortName.take(10), pt[0] + 5f * d, pt[1] + 2.5f * d, txtP)
                        }
                    }
                }

                txtP.color = 0xFF94A3B8.toInt()
                canvas.drawText(
                    if (projection == AtlasProjection.ORTHOGRAPHIC) "DRAG TO ROTATE GLOBE (${centerLat.roundToInt()}°, ${centerLon.roundToInt()}°) • TAP PIN"
                    else "DRAG TO SHIFT MERIDIAN (${centerLon.roundToInt()}°) • TAP ANY OF 18 SITES",
                    8f * d, h - 6f * d, txtP,
                )
            }

            private fun drawRoute(canvas: Canvas, pts: List<GeoPoint>, cx: Float, cy: Float, hw: Float, hh: Float) {
                var prev: FloatArray? = null
                for (gp in pts) {
                    val cur = projectPoint(gp.latDeg, gp.lonDeg, projection, cx, cy, hw, hh, centerLat, centerLon)
                    if (prev != null && cur[2] > 0.5f && prev[2] > 0.5f && abs(cur[0] - prev[0]) < hw * 1.1f) {
                        canvas.drawLine(prev[0], prev[1], cur[0], cur[1], routeP)
                    }
                    prev = cur
                }
            }

            override fun onTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        lastX = event.x; lastY = event.y; moved = false; return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.x - lastX; val dy = event.y - lastY
                        if (hypot(dx, dy) > 4f * d) moved = true
                        centerLon = wrapLon180(centerLon - dx * 0.28f)
                        if (projection == AtlasProjection.ORTHOGRAPHIC) {
                            centerLat = (centerLat + dy * 0.24f).coerceIn(-75f, 75f)
                        }
                        lastX = event.x; lastY = event.y; invalidate(); return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) {
                            val w = width.toFloat(); val h = height.toFloat()
                            val cx = w * 0.5f; val cy = h * 0.5f
                            val hw = w * 0.48f; val hh = h * 0.45f
                            var best: AtlasLocalePin? = null; var bestDist = 28f * d
                            for (pin in LOCALE_PINS) {
                                val pt = projectPoint(pin.biome.latitudeDeg, pin.biome.longitudeDeg, projection, cx, cy, hw, hh, centerLat, centerLon)
                                if (pt[2] < 0.5f) continue
                                val dist = hypot(event.x - pt[0], event.y - pt[1])
                                if (dist < bestDist) { bestDist = dist; best = pin }
                            }
                            if (best != null) { selectedPin = best; updatePinCard(); invalidate() }
                        }
                        return true
                    }
                }
                return super.onTouchEvent(event)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (256 * d).roundToInt()).apply {
                topMargin = (6 * d).roundToInt(); bottomMargin = (4 * d).roundToInt()
            }
        }
        root.addView(mapView)

        // Atlas Legend Bar
        root.addView(TextView(activity).apply {
            typeface = Typeface.MONOSPACE; textSize = 7.9f
            setTextColor(0xFFCBD5E1.toInt())
            background = SenviaUiChrome.roundedPanel(0xFF0A1D26.toInt(), 0x5538BDF8, 7f * d, 1)
            setPadding((7 * d).roundToInt(), (5 * d).roundToInt(), (7 * d).roundToInt(), (5 * d).roundToInt())
            text = "KEY: ● Green=Forest/Mtn  ● Orange=Arid  ● Blue=Coastal/Water  ● Gold=Heritage(9)  --- Amber=Nav Routes  — Cyan=Comms/Fiber"
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (6 * d).roundToInt() }
        })

        pinCardTv = TextView(activity).apply {
            typeface = tf; textSize = 9.4f; setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(0xFF0C222D.toInt(), SenviaUiChrome.BORDER_TEAL, 9f * d, 1)
            val p = (8 * d).roundToInt(); setPadding(p, p, p, p)
        }
        updatePinCard()
        root.addView(pinCardTv)

        val actRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (6 * d).roundToInt(); bottomMargin = (6 * d).roundToInt()
            }
        }
        actRow.addView(chip("🧭 Traverse Sanctuary Here", 0xFF34D399.toInt()) {
            val sim = GroveSimulationHub.simulation
            SanctuaryTraversalDropdownMenu.traverseToBiomeOrSector(activity, sim, selectedPin.biome, selectedPin.sectorX to selectedPin.sectorZ)
            Toast.makeText(activity, "Traversed to ${selectedPin.biome.localeName} (${selectedPin.sectorX},${selectedPin.sectorZ})", Toast.LENGTH_SHORT).show()
            SenviaSimulatorsStudioOverlay.open(activity, SenviaSimulatorsStudioOverlay.TAB_SANCTUARY)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (5 * d).roundToInt() } })
        actRow.addView(chip("📖 Atlas & Nav Manual", SenviaUiChrome.ACCENT_GOLD) {
            SenviaDocsAndRegistry.openDocsOverlay(activity, SenviaDocsAndRegistry.DOC_MAN_WORLD_ATLAS)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        root.addView(actRow)

        val trScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val trRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        lineageWrap = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        fun rebuildLineage() {
            lineageWrap.removeAllViews()
            renderLineageCardsInto(activity, lineageWrap, trackFilter = activeTrack)
        }
        trRow.addView(chip("All Tracks (16)", SenviaUiChrome.ACCENT_GOLD) { activeTrack = null; rebuildLineage() })
        for (tr in LineageTrack.values()) {
            trRow.addView(chip(tr.label, tr.accentArgb) { activeTrack = tr; rebuildLineage() })
        }
        trScroll.addView(trRow)
        root.addView(trScroll)
        rebuildLineage()
        root.addView(lineageWrap)

        AlertDialog.Builder(activity)
            .setView(scroll)
            .setPositiveButton("Close", null)
            .show()
    }
}
