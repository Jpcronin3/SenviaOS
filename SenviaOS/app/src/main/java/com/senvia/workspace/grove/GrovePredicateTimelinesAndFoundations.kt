package com.senvia.workspace.grove

import android.app.Activity
import android.graphics.Typeface
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Cross-Referenced Predicate Timelines & Composite Context Framing Engine.
 *
 * Every OpenLibre / LibreTexts OER reference MUST be paired with at least one independent
 * primary public-domain, historical monograph, or field-observation witness.
 * Single concepts (such as Talos / talus, silica glass lenses, or Aesop's Crow & Pitcher)
 * can be inspected simultaneously across Ethics, Psychology, History, Oral Traditions,
 * Materials/Glass/Chemistry, Backyard Ecology, and Automata Engineering.
 */
object GrovePredicateTimelinesAndFoundations {

    enum class ContextFrameDomain(val code: String, val label: String, val accentArgb: Int) {
        ETHICS_STEWARDSHIP("ETHICS", "Ethics & Stewardship", 0xFFFACC15.toInt()),
        PSYCHOLOGY_COGNITION("PSYCH", "Psychology & Cognition", 0xFFA78BFA.toInt()),
        HISTORY_CIVILIZATION("HISTORY", "History & Civilization", 0xFFFB923C.toInt()),
        ORAL_TRADITION_FABLE("ORAL", "Oral Tradition & Fables", 0xFF34D399.toInt()),
        MATERIALS_GLASS_CHEMISTRY("GLASS_CHEM", "Glass & Chemistry", 0xFF38BDF8.toInt()),
        BACKYARD_ECOLOGY_FIELD("BACKYARD", "Backyard & Ecology", 0xFF4ADE80.toInt()),
        AUTOMATA_EPISTEMIC_ENGINEERING("AUTOMATA", "Automata & Epistemics", 0xFF63D5D8.toInt()),
    }

    data class SourceWitnessRef(
        val sourceId: String,
        val title: String,
        val kind: String, // PRIMARY_PD | HISTORICAL_MONOGRAPH | OPENLIBRE_OER | FIELD_OBSERVATION
        val locusOrUrl: String,
    )

    data class PredicateTimelineEntry(
        val id: String,
        val yearStart: Int,
        val yearEnd: Int,
        val eraLabel: String,
        val subject: String,
        val predicate: String,
        val objectEntity: String,
        val primaryContext: ContextFrameDomain,
        val compositeContexts: List<ContextFrameDomain>,
        val witnesses: List<SourceWitnessRef>,
        val epistemicNote: String,
    ) {
        fun hasIndependentNonOerWitness(): Boolean =
            witnesses.any { it.kind != "OPENLIBRE_OER" }

        fun isProperlyCrossReferenced(): Boolean =
            witnesses.size >= 2 && hasIndependentNonOerWitness()

        fun formatPredicateLine(): String =
            "[$eraLabel] $subject —($predicate)→ $objectEntity"

        fun toJson(): JSONObject = JSONObject().apply {
            put("id", id)
            put("yearStart", yearStart)
            put("yearEnd", yearEnd)
            put("eraLabel", eraLabel)
            put("subject", subject)
            put("predicate", predicate)
            put("object", objectEntity)
            put("primaryContext", primaryContext.code)
            put("compositeContexts", JSONArray(compositeContexts.map { it.code }))
            put("crossReferenced", isProperlyCrossReferenced())
            put("epistemicNote", epistemicNote)
            put("witnesses", JSONArray().apply {
                for (w in witnesses) put(JSONObject().put("id", w.sourceId).put("title", w.title).put("kind", w.kind).put("ref", w.locusOrUrl))
            })
        }
    }

    data class CompositeContextConcept(
        val conceptId: String,
        val title: String,
        val frames: Map<ContextFrameDomain, String>,
        val linkedTimelineIds: List<String>,
        val crossRefSummary: String,
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("conceptId", conceptId)
            put("title", title)
            put("crossRefSummary", crossRefSummary)
            put("linkedTimelineIds", JSONArray(linkedTimelineIds))
            val fm = JSONObject()
            for ((k, v) in frames) fm.put(k.code, v)
            put("frames", fm)
        }
    }

    val PREDICATE_TIMELINES: List<PredicateTimelineEntry> = listOf(
        // --- Glass & Optics (5000 Years of Glass lineage) ---
        PredicateTimelineEntry(
            "tl:glass_mesopotamia_vitrification", -3000, -1500, "c. 3000–1500 BCE",
            "Mesopotamian & Egyptian kiln-workers", "vitrified", "soda-lime-silica glaze & core-formed glass vessels",
            ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY,
            listOf(ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY, ContextFrameDomain.HISTORY_CIVILIZATION),
            listOf(
                SourceWitnessRef("work:mat.five_thousand_years_glass", "Five Millennia of Glass (Grove)", "HISTORICAL_MONOGRAPH", "mat.five_thousand_years_glass#core_forming"),
                SourceWitnessRef("oer:chem_libre_silicates", "LibreTexts Chemistry: Silicates & Glass", "OPENLIBRE_OER", "https://chem.libretexts.org/Bookshelves/Inorganic_Chemistry"),
            ),
            "Inspired by Rogers & Beard (1937); verified against archaeological core-formed bead/vessel record.",
        ),
        PredicateTimelineEntry(
            "tl:glass_roman_blowpipe", -50, 100, "c. 50 BCE–100 CE",
            "Levantine & Roman glassmakers", "invented", "free-blowing glass pipe transforming luxury into everyday vessels",
            ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY,
            listOf(ContextFrameDomain.HISTORY_CIVILIZATION, ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY),
            listOf(
                SourceWitnessRef("work:mat.five_thousand_years_glass", "Five Millennia of Glass (Grove)", "HISTORICAL_MONOGRAPH", "mat.five_thousand_years_glass#blowpipe"),
                SourceWitnessRef("work:hist.story_of_mankind_vanloon", "van Loon — Story of Mankind (1921 PD)", "PRIMARY_PD", "hist.story_of_mankind_vanloon#trade_craft"),
            ),
            "Material abundance changed urban hygiene, food storage, and window daylighting.",
        ),
        PredicateTimelineEntry(
            "tl:optics_alhazen", 1011, 1021, "1011–1021 CE",
            "Ibn al-Haytham (Alhazen)", "proved_experimentally", "light travels in straight rays & enters the eye (camera obscura)",
            ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY,
            listOf(ContextFrameDomain.PSYCHOLOGY_COGNITION, ContextFrameDomain.HISTORY_CIVILIZATION, ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY),
            listOf(
                SourceWitnessRef("work:alhazen.optics", "Kitab al-Manazir (Book of Optics)", "PRIMARY_PD", "alhazen.optics"),
                SourceWitnessRef("oer:phys_libre_optics", "LibreTexts Physics: Geometric Optics", "OPENLIBRE_OER", "https://phys.libretexts.org/Bookshelves/University_Physics"),
            ),
            "Bridges glass refraction with visual perception psychology and controlled experiment.",
        ),
        PredicateTimelineEntry(
            "tl:glass_murano_cristallo", 1450, 1500, "c. 1450 CE",
            "Angelo Barovier (Murano)", "refined", "clear decolorized cristallo glass via manganese dioxide balance",
            ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY,
            listOf(ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY, ContextFrameDomain.HISTORY_CIVILIZATION),
            listOf(
                SourceWitnessRef("work:mat.five_thousand_years_glass", "Five Millennia of Glass (Grove)", "HISTORICAL_MONOGRAPH", "mat.five_thousand_years_glass#cristallo"),
                SourceWitnessRef("work:chem.short_history_chemistry", "Short History of Chemistry (Grove)", "HISTORICAL_MONOGRAPH", "chem.short_history_chemistry#kiln_salts"),
            ),
            "Enabling clarity for Renaissance mirrors, spectacle lenses, and laboratory flasks.",
        ),
        PredicateTimelineEntry(
            "tl:glass_galileo_hooke_lenses", 1609, 1665, "1609–1665 CE",
            "Lippershey, Galileo, Hooke & Leeuwenhoek", "coupled_lenses_to", "reveal moons, cells, and microbes invisible to unaided sight",
            ContextFrameDomain.HISTORY_CIVILIZATION,
            listOf(ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY, ContextFrameDomain.BACKYARD_ECOLOGY_FIELD, ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING),
            listOf(
                SourceWitnessRef("work:mat.five_thousand_years_glass", "Five Millennia of Glass (Grove)", "HISTORICAL_MONOGRAPH", "mat.five_thousand_years_glass#lenses"),
                SourceWitnessRef("work:eco.in_your_own_backyard", "Backyard & Field Naturalist Craft", "FIELD_OBSERVATION", "eco.in_your_own_backyard#micro_pond"),
            ),
            "Shows how better instruments expand epistemic reach without replacing honest observation.",
        ),
        PredicateTimelineEntry(
            "tl:glass_abbe_schott_borosilicate", 1884, 1893, "1884–1893 CE",
            "Otto Schott & Ernst Abbe", "formulated", "low-expansion borosilicate & crown/flint achromatic optical glass",
            ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY,
            listOf(ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY, ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING),
            listOf(
                SourceWitnessRef("work:mat.five_thousand_years_glass", "Five Millennia of Glass (Grove)", "HISTORICAL_MONOGRAPH", "mat.five_thousand_years_glass#borosilicate"),
                SourceWitnessRef("oer:eng_libre_thermal", "LibreTexts Materials: Thermal Shock", "OPENLIBRE_OER", "https://eng.libretexts.org/Bookshelves/Materials_Science"),
            ),
            "Eliminated thermal-shock shattering in chemistry flasks and chromatic blur in optics.",
        ),
        PredicateTimelineEntry(
            "tl:glass_optical_fiber", 1966, 1970, "1966–1970 CE",
            "Charles Kao & Corning researchers", "purified", "fused silica below 20 dB/km enabling global fiber-optic lightguides",
            ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY,
            listOf(ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY, ContextFrameDomain.HISTORY_CIVILIZATION),
            listOf(
                SourceWitnessRef("work:mat.five_thousand_years_glass", "Five Millennia of Glass (Grove)", "HISTORICAL_MONOGRAPH", "mat.five_thousand_years_glass#fiber"),
                SourceWitnessRef("oer:phys_libre_tir", "LibreTexts Physics: Total Internal Reflection", "OPENLIBRE_OER", "https://phys.libretexts.org"),
            ),
            "Five millennia after beadmaking, silica glass carries light across oceans.",
        ),

        // --- Chemistry (A Short History of Chemistry lineage) ---
        PredicateTimelineEntry(
            "tl:chem_bronze_smelting", -3200, -1200, "c. 3200–1200 BCE",
            "Early Bronze Age metallurgists", "reduced", "malachite/cassiterite ores using charcoal kilns into bronze alloys",
            ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY,
            listOf(ContextFrameDomain.HISTORY_CIVILIZATION, ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY),
            listOf(
                SourceWitnessRef("work:chem.short_history_chemistry", "Short History of Chemistry (Grove)", "HISTORICAL_MONOGRAPH", "chem.short_history_chemistry#kiln_salts"),
                SourceWitnessRef("work:hist.story_of_mankind_vanloon", "van Loon — Story of Mankind (1921 PD)", "PRIMARY_PD", "hist.story_of_mankind_vanloon#tools"),
            ),
            "Empirical craft preceded formal chemical theory by millennia.",
        ),
        PredicateTimelineEntry(
            "tl:chem_jabir_alrazi", 750, 925, "c. 750–925 CE",
            "Jabir ibn Hayyan & al-Razi", "systematized", "alembic distillation, crystallization, and repeatable lab apparatus",
            ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY,
            listOf(ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY, ContextFrameDomain.HISTORY_CIVILIZATION),
            listOf(
                SourceWitnessRef("work:chem.short_history_chemistry", "Short History of Chemistry (Grove)", "HISTORICAL_MONOGRAPH", "chem.short_history_chemistry#alembic"),
                SourceWitnessRef("oer:chem_libre_history", "LibreTexts Chemistry: History of Chemistry", "OPENLIBRE_OER", "https://chem.libretexts.org"),
            ),
            "Glass alembic apparatus bridged vessel craft directly into quantitative chemistry.",
        ),
        PredicateTimelineEntry(
            "tl:chem_boyle_sceptical", 1661, 1661, "1661 CE",
            "Robert Boyle", "questioned", "four-element dogma in The Sceptical Chymist demanding repeatable proof",
            ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY,
            listOf(ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING, ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY),
            listOf(
                SourceWitnessRef("pg:22914", "Boyle — The Sceptical Chymist (1661 PD)", "PRIMARY_PD", "https://www.gutenberg.org/ebooks/22914"),
                SourceWitnessRef("work:chem.short_history_chemistry", "Short History of Chemistry (Grove)", "HISTORICAL_MONOGRAPH", "chem.short_history_chemistry#boyle"),
            ),
            "Epistemic hinge: do not assume received labels when experiment can test them.",
        ),
        PredicateTimelineEntry(
            "tl:chem_lavoisier_mass", 1774, 1789, "1774–1789 CE",
            "Antoine & Marie-Anne Lavoisier", "established", "conservation of mass (m_in = m_out) & combustion via oxygen",
            ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY,
            listOf(ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY, ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING),
            listOf(
                SourceWitnessRef("work:chem.short_history_chemistry", "Short History of Chemistry (Grove)", "HISTORICAL_MONOGRAPH", "chem.short_history_chemistry#lavoisier"),
                SourceWitnessRef("oer:chem_libre_conservation", "LibreTexts Chemistry: Conservation of Mass", "OPENLIBRE_OER", "https://chem.libretexts.org"),
            ),
            "Direct precursor to CAB-01 balance & dimensional integrity checks.",
        ),
        PredicateTimelineEntry(
            "tl:chem_dalton_atoms", 1803, 1808, "1803–1808 CE",
            "John Dalton", "modeled", "definite whole-number atomic mass ratios explaining chemical compounds",
            ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY,
            listOf(ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY, ContextFrameDomain.HISTORY_CIVILIZATION),
            listOf(
                SourceWitnessRef("work:chem.short_history_chemistry", "Short History of Chemistry (Grove)", "HISTORICAL_MONOGRAPH", "chem.short_history_chemistry#dalton_mendeleev"),
                SourceWitnessRef("oer:chem_libre_dalton", "LibreTexts Chemistry: Atomic Theory", "OPENLIBRE_OER", "https://chem.libretexts.org"),
            ),
            "Explained why glass and metal recipes succeed only within stoichiometric bounds.",
        ),
        PredicateTimelineEntry(
            "tl:chem_mendeleev_periodic", 1869, 1871, "1869–1871 CE",
            "Dmitri Mendeleev", "predicted", "undiscovered elements (Ga, Sc, Ge) by leaving honest gaps in periodic table",
            ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY,
            listOf(ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING, ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY),
            listOf(
                SourceWitnessRef("work:chem.short_history_chemistry", "Short History of Chemistry (Grove)", "HISTORICAL_MONOGRAPH", "chem.short_history_chemistry#dalton_mendeleev"),
                SourceWitnessRef("oer:chem_libre_periodic", "LibreTexts Chemistry: Periodic Law", "OPENLIBRE_OER", "https://chem.libretexts.org"),
            ),
            "Model of epistemic honesty: mark missing knowledge as an open gap, never fabricate filler.",
        ),

        // --- History & Oral Traditions (Story of Mankind, Aesop, Talos) ---
        PredicateTimelineEntry(
            "tl:oral_memory_traditions", -2500, -800, "Antiquity",
            "Griot, Indigenous & bardic storytellers", "preserved", "ecological calendars, kinship ethics & law via structured oral memory",
            ContextFrameDomain.ORAL_TRADITION_FABLE,
            listOf(ContextFrameDomain.ORAL_TRADITION_FABLE, ContextFrameDomain.ETHICS_STEWARDSHIP, ContextFrameDomain.HISTORY_CIVILIZATION),
            listOf(
                SourceWitnessRef("work:oral.talos_and_world_traditions", "Talos & World Oral Traditions (Grove)", "HISTORICAL_MONOGRAPH", "oral.talos_and_world_traditions#griot_memory"),
                SourceWitnessRef("covenant:care", "CARE Principles for Indigenous Data Governance", "HISTORICAL_MONOGRAPH", "https://www.gida-global.org/careprinciples"),
            ),
            "Oral testimony is structured memory carrying responsibility — preserve, attribute, ask, return.",
        ),
        PredicateTimelineEntry(
            "tl:oral_talos_crete", -700, -240, "c. 700–240 BCE",
            "Apollonius & Greek myth (Argonautica IV)", "depicted", "Talos, Hephaestus's bronze automaton guarding Crete with single ichor ankle-pin",
            ContextFrameDomain.ORAL_TRADITION_FABLE,
            listOf(ContextFrameDomain.ORAL_TRADITION_FABLE, ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING, ContextFrameDomain.ETHICS_STEWARDSHIP),
            listOf(
                SourceWitnessRef("work:oral.talos_and_world_traditions", "Talos & World Oral Traditions (Grove)", "PRIMARY_PD", "oral.talos_and_world_traditions#talos_crete"),
                SourceWitnessRef("work:hist.story_of_mankind_vanloon", "van Loon — Story of Mankind (1921 PD)", "PRIMARY_PD", "hist.story_of_mankind_vanloon#greece"),
            ),
            "First enduring cautionary story of embodied automation lacking empathy or restraint.",
        ),
        PredicateTimelineEntry(
            "tl:fable_aesop_canon", -620, -564, "c. 620–564 BCE",
            "Aesop's Fables tradition", "distilled", "practical ethics, patience, signal trust & proportionality into vivid animal stories",
            ContextFrameDomain.ORAL_TRADITION_FABLE,
            listOf(ContextFrameDomain.ORAL_TRADITION_FABLE, ContextFrameDomain.ETHICS_STEWARDSHIP, ContextFrameDomain.PSYCHOLOGY_COGNITION),
            listOf(
                SourceWitnessRef("pg:21", "Aesop's Fables — Townsend/Gutenberg #21 (PD)", "PRIMARY_PD", "https://www.gutenberg.org/ebooks/21"),
                SourceWitnessRef("work:fable.aesop_canon", "Aesop's Fables Canon (Grove)", "PRIMARY_PD", "fable.aesop_canon#crow_pitcher"),
            ),
            "Short memorable stories outperform abstract rules for everyday ethical judgment.",
        ),
        PredicateTimelineEntry(
            "tl:hist_printing_verification", 1450, 1543, "1450–1543 CE",
            "Movable-type print networks", "enabled", "cross-checked errata, shared tables & reproducible natural history",
            ContextFrameDomain.HISTORY_CIVILIZATION,
            listOf(ContextFrameDomain.HISTORY_CIVILIZATION, ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING),
            listOf(
                SourceWitnessRef("pg:754", "van Loon — The Story of Mankind (1921 PD)", "PRIMARY_PD", "https://www.gutenberg.org/ebooks/754"),
                SourceWitnessRef("work:hist.story_of_mankind_vanloon", "Story of Mankind (Grove)", "PRIMARY_PD", "hist.story_of_mankind_vanloon#print_conscience"),
            ),
            "Cross-referencing independent witnesses is the civilizational immune system against rumor.",
        ),
        PredicateTimelineEntry(
            "tl:hist_vanloon_conscience", 1921, 1921, "1921 CE",
            "Hendrik Willem van Loon", "framed", "human history as shared stewardship rather than isolated empires",
            ContextFrameDomain.HISTORY_CIVILIZATION,
            listOf(ContextFrameDomain.HISTORY_CIVILIZATION, ContextFrameDomain.ETHICS_STEWARDSHIP),
            listOf(
                SourceWitnessRef("pg:754", "van Loon — The Story of Mankind (1921 PD)", "PRIMARY_PD", "https://www.gutenberg.org/ebooks/754"),
                SourceWitnessRef("work:hist.story_of_mankind_vanloon", "Story of Mankind (Grove)", "PRIMARY_PD", "hist.story_of_mankind_vanloon#shared_future"),
            ),
            "Public domain classic uniting empathy, curiosity, and historical perspective.",
        ),

        // --- Ethics & Psychology ---
        PredicateTimelineEntry(
            "tl:ethics_aristotle_phronesis", -340, -330, "c. 340 BCE",
            "Aristotle (Nicomachean Ethics)", "defined", "phronesis (practical wisdom) balancing courage, restraint & context",
            ContextFrameDomain.ETHICS_STEWARDSHIP,
            listOf(ContextFrameDomain.ETHICS_STEWARDSHIP, ContextFrameDomain.PSYCHOLOGY_COGNITION),
            listOf(
                SourceWitnessRef("pg:8438", "Aristotle — Nicomachean Ethics (PD)", "PRIMARY_PD", "https://www.gutenberg.org/ebooks/8438"),
                SourceWitnessRef("work:phil.ethics_fundamentals", "Foundations of Ethics (Grove)", "HISTORICAL_MONOGRAPH", "phil.ethics_fundamentals#phronesis"),
            ),
            "Right action depends on context and proportion, never rigid blind dogma.",
        ),
        PredicateTimelineEntry(
            "tl:ethics_stoic_restraint", 121, 180, "c. 121–180 CE",
            "Marcus Aurelius & Epictetus", "practiced", "distinguishing what is under one's control from unverified externals",
            ContextFrameDomain.ETHICS_STEWARDSHIP,
            listOf(ContextFrameDomain.ETHICS_STEWARDSHIP, ContextFrameDomain.PSYCHOLOGY_COGNITION, ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING),
            listOf(
                SourceWitnessRef("work:phil.ethics_fundamentals", "Foundations of Ethics (Grove)", "PRIMARY_PD", "phil.ethics_fundamentals#stoic_control"),
                SourceWitnessRef("oer:hum_libre_ethics", "LibreTexts Humanities: Virtue Ethics", "OPENLIBRE_OER", "https://human.libretexts.org"),
            ),
            "Maps directly onto non-assuming robotics: refuse action outside verified bounds.",
        ),
        PredicateTimelineEntry(
            "tl:psych_william_james", 1890, 1890, "1890 CE",
            "William James", "analyzed", "selective attention, habit loops & felt agency in Principles of Psychology",
            ContextFrameDomain.PSYCHOLOGY_COGNITION,
            listOf(ContextFrameDomain.PSYCHOLOGY_COGNITION, ContextFrameDomain.ETHICS_STEWARDSHIP),
            listOf(
                SourceWitnessRef("pg:57628", "William James — Principles of Psychology (1890 PD)", "PRIMARY_PD", "https://www.gutenberg.org/ebooks/57628"),
                SourceWitnessRef("work:psych.principles_cognition", "Foundations of Psychology (Grove)", "HISTORICAL_MONOGRAPH", "psych.principles_cognition#james_attention"),
            ),
            "What we attend to repeatedly sculpts habit and character.",
        ),
        PredicateTimelineEntry(
            "tl:psych_gibson_affordances", 1979, 1979, "1979 CE",
            "James J. Gibson", "formulated", "ecological affordances — perception invites action relative to body capabilities",
            ContextFrameDomain.PSYCHOLOGY_COGNITION,
            listOf(ContextFrameDomain.PSYCHOLOGY_COGNITION, ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING, ContextFrameDomain.BACKYARD_ECOLOGY_FIELD),
            listOf(
                SourceWitnessRef("work:psych.principles_cognition", "Foundations of Psychology (Grove)", "HISTORICAL_MONOGRAPH", "psych.principles_cognition#affordances"),
                SourceWitnessRef("oer:soc_libre_psych", "LibreTexts Social Sci: Perception & Attention", "OPENLIBRE_OER", "https://socialsci.libretexts.org"),
            ),
            "Directly underpins SenviaOS 'What Could I Do Safely?' robot affordance checking.",
        ),
        PredicateTimelineEntry(
            "tl:psych_epistemic_calibration", 1974, 2011, "1974–2011 CE",
            "Tversky, Kahneman & calibration studies", "quantified", "overconfidence bias & necessity of base rates and honest abstention",
            ContextFrameDomain.PSYCHOLOGY_COGNITION,
            listOf(ContextFrameDomain.PSYCHOLOGY_COGNITION, ContextFrameDomain.ETHICS_STEWARDSHIP, ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING),
            listOf(
                SourceWitnessRef("work:psych.principles_cognition", "Foundations of Psychology (Grove)", "HISTORICAL_MONOGRAPH", "psych.principles_cognition#calibration"),
                SourceWitnessRef("oer:soc_libre_biases", "LibreTexts Social Sci: Cognitive Heuristics", "OPENLIBRE_OER", "https://socialsci.libretexts.org"),
            ),
            "If confidence is not grounded in evidence, abstain honestly instead of guessing.",
        ),

        // --- Backyard Ecology & Field Naturalism (In Your Own Backyard / Ranger Rick) ---
        PredicateTimelineEntry(
            "tl:eco_gilbert_white_selborne", 1789, 1789, "1789 CE",
            "Gilbert White", "recorded", "decades of parish birds, weather & seasonal phenology in one backyard",
            ContextFrameDomain.BACKYARD_ECOLOGY_FIELD,
            listOf(ContextFrameDomain.BACKYARD_ECOLOGY_FIELD, ContextFrameDomain.HISTORY_CIVILIZATION),
            listOf(
                SourceWitnessRef("work:eco.in_your_own_backyard", "Backyard & Field Naturalist Craft", "PRIMARY_PD", "eco.in_your_own_backyard#close_observation"),
                SourceWitnessRef("oer:bio_libre_phenology", "LibreTexts Biology: Ecology & Seasons", "OPENLIBRE_OER", "https://bio.libretexts.org"),
            ),
            "Deep wonder begins at your own doorstep, not only in distant expeditions.",
        ),
        PredicateTimelineEntry(
            "tl:eco_comstock_nature_study", 1911, 1911, "1911 CE",
            "Anna Botsford Comstock", "published", "Handbook of Nature-Study teaching hands-on outdoor curiosity to youth",
            ContextFrameDomain.BACKYARD_ECOLOGY_FIELD,
            listOf(ContextFrameDomain.BACKYARD_ECOLOGY_FIELD, ContextFrameDomain.ETHICS_STEWARDSHIP),
            listOf(
                SourceWitnessRef("work:eco.in_your_own_backyard", "Backyard & Field Naturalist Craft", "PRIMARY_PD", "eco.in_your_own_backyard#comstock"),
                SourceWitnessRef("work:fable.aesop_canon", "Aesop's Fables (Ecological Parables)", "PRIMARY_PD", "fable.aesop_canon#oak_reed"),
            ),
            "Public domain pillar echoing the curiosity behind In Your Own Backyard & Ranger Rick.",
        ),
        PredicateTimelineEntry(
            "tl:eco_ranger_rick_ethos", 1967, 2026, "1967–present",
            "Field naturalist magazines (inspired by Ranger Rick)", "cultivated", "watershed empathy, amphibian protection, night-sky & backyard stewardship",
            ContextFrameDomain.BACKYARD_ECOLOGY_FIELD,
            listOf(ContextFrameDomain.BACKYARD_ECOLOGY_FIELD, ContextFrameDomain.ETHICS_STEWARDSHIP, ContextFrameDomain.ORAL_TRADITION_FABLE),
            listOf(
                SourceWitnessRef("work:eco.in_your_own_backyard", "Backyard & Field Naturalist Craft", "FIELD_OBSERVATION", "eco.in_your_own_backyard#watershed_talus"),
                SourceWitnessRef("work:oral.talos_and_world_traditions", "Talos & World Oral Traditions (Grove)", "HISTORICAL_MONOGRAPH", "oral.talos_and_world_traditions#interdependence"),
            ),
            "SenviaOS honors this spirit through Sanctuary Grove observation rather than extraction.",
        ),
        PredicateTimelineEntry(
            "tl:auto_senvia_non_assuming", 2025, 2026, "2025–2026 CE",
            "SenviaOS CAB-01 & Cell-Phone Robot", "enforces", "passive Who/Where/What self-discovery & CRC-gated reflex spine before actuation",
            ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING,
            listOf(ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING, ContextFrameDomain.ETHICS_STEWARDSHIP, ContextFrameDomain.PSYCHOLOGY_COGNITION),
            listOf(
                SourceWitnessRef("code:SenviaEmbeddedDisplaysAndCellRobot", "SenviaOS Cell-Robot Epistemic Engine", "FIELD_OBSERVATION", "hardware/SenviaEmbeddedDisplaysAndCellRobot.kt"),
                SourceWitnessRef("work:phil.ethics_fundamentals", "Foundations of Ethics (Grove)", "HISTORICAL_MONOGRAPH", "phil.ethics_fundamentals#non_assuming"),
            ),
            "If we are not certain, we do not make assumptions or toggle unverified hardware.",
        ),
    )

    val COMPOSITE_CONCEPTS: List<CompositeContextConcept> = listOf(
        CompositeContextConcept(
            conceptId = "talos_talus",
            title = "Talos / Talus — Bronze Automaton, Scree Slope & Ankle Joint",
            frames = linkedMapOf(
                ContextFrameDomain.ORAL_TRADITION_FABLE to "Talos of Crete (Argonautica IV): bronze guardian built by Hephaestus — mighty yet fragile (single ichor vein) and cautionary emblem of power without empathy.",
                ContextFrameDomain.BACKYARD_ECOLOGY_FIELD to "Talus slope (geology): angular rock scree accumulating below cliffs near the angle of repose (~33–38°), sheltering cool air, moss, lichen, pikas & salamanders.",
                ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING to "Biomechanics & Robotics: the talus (astragalus) ankle bone transfers full body weight between tibia and foot — mirrored by safe, deadman-gated mobile robot joints.",
                ContextFrameDomain.ETHICS_STEWARDSHIP to "Ethical lesson: strength requires epistemic humility, clear stop conditions (E-stop), and restraint so a guardian never becomes a hazard.",
            ),
            linkedTimelineIds = listOf("tl:oral_talos_crete", "tl:auto_senvia_non_assuming", "tl:eco_ranger_rick_ethos"),
            crossRefSummary = "One word bridges myth, geology, anatomy, and safe robotics under distinct non-colliding contexts.",
        ),
        CompositeContextConcept(
            conceptId = "silica_glass_lens",
            title = "Silica Glass & Lens — Matter, Light & Honest Sight",
            frames = linkedMapOf(
                ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY to "Amorphous SiO2 network fluxed with Na2CO3 and stabilized by CaO; borosilicate adds B2O3 to survive thermal shock.",
                ContextFrameDomain.HISTORY_CIVILIZATION to "5,000 years from Mesopotamian beads -> Roman blowpipe -> Murano cristallo -> Galileo/Hooke optics -> submarine fiber.",
                ContextFrameDomain.PSYCHOLOGY_COGNITION to "Ibn al-Haytham proved vision receives light rather than projecting rays — teaching humility about optical illusions.",
                ContextFrameDomain.ETHICS_STEWARDSHIP to "Transparent vessels and lenses invite verification: show what is inside, report distortions, never hide flaws.",
            ),
            linkedTimelineIds = listOf("tl:glass_mesopotamia_vitrification", "tl:glass_roman_blowpipe", "tl:optics_alhazen", "tl:glass_galileo_hooke_lenses", "tl:glass_abbe_schott_borosilicate", "tl:glass_optical_fiber"),
            crossRefSummary = "Cross-references craft history, silicate chemistry, physiological optics, and transparent science.",
        ),
        CompositeContextConcept(
            conceptId = "epistemic_trust_cry_wolf",
            title = "The Boy Who Cried Wolf — Signal Trust & False Alarms",
            frames = linkedMapOf(
                ContextFrameDomain.ORAL_TRADITION_FABLE to "Aesop: repeated false cries destroy credibility so the village ignores the real danger when it arrives.",
                ContextFrameDomain.PSYCHOLOGY_COGNITION to "Signal-detection theory & habituation: high false-positive rates depress listener sensitivity (beta shift).",
                ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING to "Engine Ear & CAB-01: HVAC habituation decay + sensor fault quarantine prevent alarm fatigue.",
                ContextFrameDomain.ETHICS_STEWARDSHIP to "Honesty in warnings protects the whole community; report UNCERTAIN when data is noisy rather than crying wolf.",
            ),
            linkedTimelineIds = listOf("tl:fable_aesop_canon", "tl:psych_epistemic_calibration", "tl:auto_senvia_non_assuming"),
            crossRefSummary = "Links Aesop directly to Bayesian signal detection and SenviaOS audio/sensor honesty.",
        ),
        CompositeContextConcept(
            conceptId = "crow_pitcher_displacement",
            title = "The Crow & the Pitcher — Displacement, Patience & Affordance",
            frames = linkedMapOf(
                ContextFrameDomain.ORAL_TRADITION_FABLE to "Aesop: dropping pebbles one by one raises unreachable water until the thirsty crow can drink.",
                ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY to "Archimedean principle: V_displaced = V_pebble raises fluid column height h = V / A_cross.",
                ContextFrameDomain.PSYCHOLOGY_COGNITION to "Comparative cognition (corvid tool use) & Gibsonian affordance discovery from local objects.",
                ContextFrameDomain.BACKYARD_ECOLOGY_FIELD to "Backyard ravens and crows solve multi-step physical problems observable in daily nature journals.",
            ),
            linkedTimelineIds = listOf("tl:fable_aesop_canon", "tl:psych_gibson_affordances", "tl:eco_comstock_nature_study"),
            crossRefSummary = "Connects fable, hydrostatics, animal intelligence, and backyard field observation.",
        ),
        CompositeContextConcept(
            conceptId = "oak_and_reed_compliance",
            title = "The Oak & the Reed — Structural & Emotional Compliance",
            frames = linkedMapOf(
                ContextFrameDomain.ORAL_TRADITION_FABLE to "Aesop: the rigid oak snaps in the gale while the yielding reed bends and survives.",
                ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING to "Compliant actuators & tuned damping prevent brittle shock failure in mobile robots.",
                ContextFrameDomain.PSYCHOLOGY_COGNITION to "Psychological flexibility: adapting plans under updated evidence beats brittle stubbornness.",
                ContextFrameDomain.BACKYARD_ECOLOGY_FIELD to "Riparian willows and sedges dissipate flood energy and anchor stream banks.",
            ),
            linkedTimelineIds = listOf("tl:fable_aesop_canon", "tl:ethics_stoic_restraint", "tl:eco_ranger_rick_ethos"),
            crossRefSummary = "Pairs classic wisdom with damped mechanics, emotional resilience, and wetland ecology.",
        ),
        CompositeContextConcept(
            conceptId = "conservation_of_mass_lavoisier",
            title = "Nothing Created Out of Thin Air — Conservation & Balance",
            frames = linkedMapOf(
                ContextFrameDomain.MATERIALS_GLASS_CHEMISTRY to "Lavoisier proved closed-system combustion preserves mass (m_in = m_out); Mendeleev left honest gaps.",
                ContextFrameDomain.AUTOMATA_EPISTEMIC_ENGINEERING to "CAB-01 7-D SI homogeneity catches missing factors before simulations or fabrication run.",
                ContextFrameDomain.BACKYARD_ECOLOGY_FIELD to "Leaf litter, dew, fungi, and soil recycle nutrients continuously across every backyard square meter.",
            ),
            linkedTimelineIds = listOf("tl:chem_boyle_sceptical", "tl:chem_lavoisier_mass", "tl:chem_mendeleev_periodic"),
            crossRefSummary = "Unifies chemical stoichiometry, dimensional auditing, and ecological nutrient cycles.",
        ),
        CompositeContextConcept(
            conceptId = "backyard_stone_microhabitat",
            title = "A Single Backyard Stone — Living Micro-Ecosystem",
            frames = linkedMapOf(
                ContextFrameDomain.BACKYARD_ECOLOGY_FIELD to "Under a damp stone live springtails, sowbugs, beetles, moss protonema, and moisture-buffering fungi.",
                ContextFrameDomain.PSYCHOLOGY_COGNITION to "Close attention (William James) transforms ordinary terrain into an endless classroom of wonder.",
                ContextFrameDomain.ETHICS_STEWARDSHIP to "Leave-no-trace rule: replace the turned stone gently as found — stewardship scales from inches to biomes.",
            ),
            linkedTimelineIds = listOf("tl:eco_gilbert_white_selborne", "tl:eco_comstock_nature_study", "tl:psych_william_james"),
            crossRefSummary = "Honors In Your Own Backyard and Ranger Rick by anchoring science in gentle local observation.",
        ),
        CompositeContextConcept(
            conceptId = "oral_memory_to_open_verification",
            title = "Oral Memory to Cross-Referenced Verification",
            frames = linkedMapOf(
                ContextFrameDomain.ORAL_TRADITION_FABLE to "Oral lineages preserve deep ecological and moral continuity without claiming ownership of every detail.",
                ContextFrameDomain.HISTORY_CIVILIZATION to "From clay tablets to print errata to open digital references (OpenLibre), records gain reliability when cross-checked.",
                ContextFrameDomain.ETHICS_STEWARDSHIP to "Preserve. Attribute. Ask. Return. — credit independent witnesses and keep OER paired with primary sources.",
            ),
            linkedTimelineIds = listOf("tl:oral_memory_traditions", "tl:hist_printing_verification", "tl:hist_vanloon_conscience"),
            crossRefSummary = "Why SenviaOS uses predicate timelines and multi-witness cross-referencing over blind single-source summaries.",
        ),
    )

    fun queryPredicateTimelines(
        query: String = "",
        domain: ContextFrameDomain? = null,
    ): List<PredicateTimelineEntry> {
        val q = query.trim().lowercase(Locale.US)
        return PREDICATE_TIMELINES.filter { entry ->
            val domainOk = domain == null || entry.primaryContext == domain || domain in entry.compositeContexts
            val textOk = q.isEmpty() ||
                entry.subject.lowercase(Locale.US).contains(q) ||
                entry.predicate.lowercase(Locale.US).contains(q) ||
                entry.objectEntity.lowercase(Locale.US).contains(q) ||
                entry.epistemicNote.lowercase(Locale.US).contains(q) ||
                entry.eraLabel.lowercase(Locale.US).contains(q) ||
                entry.witnesses.any { it.title.lowercase(Locale.US).contains(q) }
            domainOk && textOk
        }.sortedBy { it.yearStart }
    }

    fun queryCompositeConcepts(query: String = ""): List<CompositeContextConcept> {
        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty()) return COMPOSITE_CONCEPTS
        return COMPOSITE_CONCEPTS.filter { c ->
            c.title.lowercase(Locale.US).contains(q) ||
                c.conceptId.lowercase(Locale.US).contains(q) ||
                c.crossRefSummary.lowercase(Locale.US).contains(q) ||
                c.frames.values.any { it.lowercase(Locale.US).contains(q) }
        }
    }

    fun formatCompactDigest(query: String = "", domain: ContextFrameDomain? = null): String = buildString {
        val tls = queryPredicateTimelines(query, domain)
        val comps = queryCompositeConcepts(query)
        appendLine("PREDICATE TIMELINES (${tls.size} cross-referenced entries):")
        for (e in tls.take(8)) {
            appendLine("  • ${e.formatPredicateLine()} [Witnesses: ${e.witnesses.size}, OER-xref=${e.isProperlyCrossReferenced()}]")
        }
        appendLine("COMPOSITE CONTEXT FRAMES (${comps.size}):")
        for (c in comps.take(4)) {
            appendLine("  ◆ ${c.title} (${c.frames.keys.joinToString("/") { it.code }})")
        }
    }.trim()

    fun renderTimelinesAndCompositeSection(
        activity: Activity,
        container: LinearLayout,
        query: String,
        selectedDomain: ContextFrameDomain?,
        onSelectDomain: (ContextFrameDomain?) -> Unit,
    ) {
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)

        container.addView(Button(activity).apply {
            text = "🗺 Open Interactive World Atlas (18 Biomes, Nav Routes & Comms)"
            typeface = tf; textSize = 10.0f; isAllCaps = false
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            background = SenviaUiChrome.roundedPanel(0xFF0C2A36.toInt(), SenviaUiChrome.PRIMARY_CYAN, 11f * d, 2)
            setPadding((10 * d).roundToInt(), (9 * d).roundToInt(), (10 * d).roundToInt(), (9 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            }
            setOnClickListener { SenviaWorldAtlasAndNavigationLineage.showWorldAtlasDialog(activity) }
        })

        val chipScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        fun addChip(lbl: String, active: Boolean, col: Int, dom: ContextFrameDomain?) {
            chipRow.addView(Button(activity).apply {
                text = lbl; typeface = tf; textSize = 9.2f; isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((10 * d).roundToInt(), (6 * d).roundToInt(), (10 * d).roundToInt(), (6 * d).roundToInt())
                background = SenviaUiChrome.roundedPanel(if (active) 0xFF1A4D55.toInt() else 0xFF0A1B1F.toInt(), col, 10f * d, if (active) 2 else 1)
                setTextColor(if (active) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = (4 * d).roundToInt()
                }
                setOnClickListener { onSelectDomain(dom) }
            })
        }
        addChip("ALL CONTEXTS", selectedDomain == null, SenviaUiChrome.ACCENT_GOLD, null)
        for (dom in ContextFrameDomain.values()) addChip(dom.code, selectedDomain == dom, dom.accentArgb, dom)
        chipScroll.addView(chipRow)
        container.addView(chipScroll)

        // Composite Concepts First
        val comps = queryCompositeConcepts(query)
        container.addView(TextView(activity).apply {
            typeface = tf; textSize = 11.5f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(0, (10 * d).roundToInt(), 0, (4 * d).roundToInt())
            text = "◆ COMPOSITE CONTEXT FRAMES (${comps.size})"
        })
        for (c in comps) {
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 12f * d, 1)
                val p = (10 * d).roundToInt(); setPadding(p, p, p, p)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (6 * d).roundToInt()
                }
            }
            card.addView(TextView(activity).apply { typeface = tf; textSize = 11.2f; setTextColor(SenviaUiChrome.PRIMARY_CYAN); text = c.title })
            for ((dom, body) in c.frames) {
                card.addView(TextView(activity).apply {
                    typeface = tf; textSize = 9.8f; setTextColor(dom.accentArgb); setPadding(0, (3 * d).roundToInt(), 0, 0)
                    text = "[${dom.label}] $body"
                })
            }
            card.addView(TextView(activity).apply {
                typeface = tf; textSize = 9.2f; setTextColor(SenviaUiChrome.MUTED_SLATE); setPadding(0, (4 * d).roundToInt(), 0, 0)
                text = "Cross-ref: ${c.crossRefSummary}"
            })
            container.addView(card)
        }

        // Cross-Referenced Predicate Timelines
        val tls = queryPredicateTimelines(query, selectedDomain)
        container.addView(TextView(activity).apply {
            typeface = tf; textSize = 11.5f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(0, (10 * d).roundToInt(), 0, (4 * d).roundToInt())
            text = "⏳ PREDICATE TIMELINES (${tls.size} Cross-Referenced)"
        })
        for (e in tls) {
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_BOTTOM, e.primaryContext.accentArgb, 11f * d, 1)
                val p = (9 * d).roundToInt(); setPadding(p, p, p, p)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (5 * d).roundToInt()
                }
            }
            card.addView(TextView(activity).apply {
                typeface = tf; textSize = 10.6f; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = e.formatPredicateLine()
            })
            val ctxTags = e.compositeContexts.joinToString(" • ") { it.code }
            val xrefBadge = if (e.isProperlyCrossReferenced()) "XREF ✓ (${e.witnesses.size} witnesses)" else "SINGLE-SRC ⚠"
            card.addView(TextView(activity).apply {
                typeface = Typeface.MONOSPACE; textSize = 8.6f; setTextColor(e.primaryContext.accentArgb)
                text = "$xrefBadge | $ctxTags"
            })
            card.addView(TextView(activity).apply {
                typeface = tf; textSize = 9.4f; setTextColor(SenviaUiChrome.MUTED_SLATE)
                text = "${e.epistemicNote}\nWitnesses: ${e.witnesses.joinToString("; ") { "${it.title} [${it.kind}]" }}"
            })
            container.addView(card)
        }
        SenviaWorldAtlasAndNavigationLineage.renderLineageCardsInto(activity, container, query = query)
    }
}
