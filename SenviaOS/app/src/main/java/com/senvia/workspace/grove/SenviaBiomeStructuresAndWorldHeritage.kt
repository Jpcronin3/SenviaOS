package com.senvia.workspace.grove

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.senvia.workspace.cad.CadTexGenPreset
import com.senvia.workspace.render.SenviaProceduralSurfaceTextures
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class NativeFaunaFieldEntry(
    val commonName: String,
    val scientificName: String,
    val trackMm: String,
    val nicheAndGait: String,
    val coatArgb: Int,
)

data class BiomeVernacularAndFaunaProfile(
    val biome: GroveBiomeEnvironment,
    val structureName: String,
    val architecturalTradition: String,
    val cabArchetypeId: String?,
    val wallTexture: CadTexGenPreset,
    val roofOrTrimTexture: CadTexGenPreset,
    val plinthTexture: CadTexGenPreset,
    val constructionNotes: String,
    val nativeFauna: List<NativeFaunaFieldEntry>,
)

data class WorldHeritageLocaleSpec(
    val id: String,
    val title: String,
    val eraLabel: String,
    val latDeg: Float,
    val lonDeg: Float,
    val primaryTexture: CadTexGenPreset,
    val accentTexture: CadTexGenPreset,
    val cabArchetypeId: String,
    val astronomicalAlignment: String,
    val fieldNotes: String,
)

/**
 * Vernacular architectural structures (texturing components via first-principles procedural
 * maps from SenviaRasterVectorTextureStudio), authentic native fauna rosters across all 9
 * open-world biomes, and collective World Heritage historic locales (Paleolithic Cave
 * Paintings, Stonehenge Sarsen Trilithon, Pyramids at Giza, Gobekli Tepe).
 */
object SenviaBiomeStructuresAndWorldHeritage {

    @Volatile var activeHeritageLocaleId: String? = null

    val BIOME_PROFILES: List<BiomeVernacularAndFaunaProfile> = listOf(
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.SONORAN_ARID_DESERT,
            structureName = "Sonoran Desert Earthen Adobe Hut",
            architecturalTradition = "Sun-dried mudbrick running bond, vigas & latillas flat parapet roof, corner horno",
            cabArchetypeId = "sonoran_desert_adobe_hut",
            wallTexture = CadTexGenPreset.EARTHEN_ADOBE_MUDBRICK,
            roofOrTrimTexture = CadTexGenPreset.CEDAR_WOOD,
            plinthTexture = CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR,
            constructionNotes = "70% sand / 20% clay / 10% silt + chopped straw; 10-12 hr thermal flywheel keeps midday heat out and radiates warmth at night. Canales spouts clear monsoon rain.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Gambel's Quail", "Callipepla gambelii", "26×22 mm anisodactyl", "Covey ground runner under creosote", 0xFF8B735B.toInt()),
                NativeFaunaFieldEntry("Desert Cottontail", "Sylvilagus audubonii", "38×25 mm hind", "Dawn/dusk bounding browser near mesquite", 0xFFA89680.toInt()),
                NativeFaunaFieldEntry("Coyote", "Canis latrans", "62×50 mm oval", "Direct-register trot across arroyos", 0xFFB0936F.toInt()),
                NativeFaunaFieldEntry("Gila Woodpecker", "Melanerpes uropygialis", "22×16 mm zygodactyl", "Nests inside saguaro rib cavities", 0xFFB89E7E.toInt()),
                NativeFaunaFieldEntry("Sonoran Desert Toad", "Incilius alvarius", "34×30 mm webbed", "Emerges after monsoon rainfall", 0xFF6B7B54.toInt()),
            ),
        ),
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW,
            structureName = "Coast Salish Split-Cedar Plank Longhouse",
            architecturalTradition = "Mortised house-posts, horizontal overlapping Thuja plicata cedar planks, smoke vent",
            cabArchetypeId = "salish_cedar_longhouse",
            wallTexture = CadTexGenPreset.SALISH_RED_CEDAR_PLANK,
            roofOrTrimTexture = CadTexGenPreset.CEDAR_WOOD,
            plinthTexture = CadTexGenPreset.SARSEN_MEGALITH_LICHEN,
            constructionNotes = "Wedge-split Western Red Cedar resists rot via thujaplicin oils. Overlapping roof boards pivot open for Bernoulli hearth draft control.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Great Blue Heron", "Ardea herodias", "160×130 mm stalker", "Slow wade hunter in eelgrass tideflats", 0xFF6D7F8E.toInt()),
                NativeFaunaFieldEntry("North American River Otter", "Lontra canadensis", "78×65 mm 5-toe", "Slide-and-bound fisher along estuary banks", 0xFF5D4636.toInt()),
                NativeFaunaFieldEntry("Bald Eagle", "Haliaeetus leucocephalus", "130×115 mm talon", "Thermal soarer patrolling salmon shoals", 0xFF3E342C.toInt()),
                NativeFaunaFieldEntry("Columbian Black-Tailed Deer", "Odocoileus hemionus", "68×50 mm cloven", "Crepuscular edge grazer", 0xFF8E6E4F.toInt()),
                NativeFaunaFieldEntry("Pacific Chorus Frog", "Pseudacris regilla", "12×10 mm padded", "Evening riparian chorus", 0xFF5C8D4F.toInt()),
            ),
        ),
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.PNW_SANCTUARY_FOREST,
            structureName = "Cascadia Basalt & Timber Sanctuary Pavilion",
            architecturalTradition = "Dry-stack basalt plinth, mortised Douglas-fir bents, deep rain eaves",
            cabArchetypeId = "salish_cedar_longhouse",
            wallTexture = CadTexGenPreset.CEDAR_WOOD,
            roofOrTrimTexture = CadTexGenPreset.SALISH_RED_CEDAR_PLANK,
            plinthTexture = CadTexGenPreset.BASALT_MARBLE,
            constructionNotes = "Deep 1.1 m overhanging eaves shed 1,400 mm annual temperate rainforest precipitation away from sill timbers.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Douglas Squirrel", "Tamiasciurus douglasii", "32×20 mm claw", "Conifer cone cache sentinel", 0xFF7D5836.toInt()),
                NativeFaunaFieldEntry("Pacific Banana Slug", "Ariolimax columbianus", "Mucus ribbon", "Decomposer recycling needle litter", 0xFFCDB248.toInt()),
                NativeFaunaFieldEntry("Barred Owl", "Strix varia", "55×48 mm zygodactyl", "Silent nocturnal old-growth hunter", 0xFF7B6F60.toInt()),
                NativeFaunaFieldEntry("Roosevelt Elk", "Cervus canadensis", "115×95 mm cloven", "Meadow herd browser", 0xFF7E5F41.toInt()),
            ),
        ),
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.RED_ROCK_CANYON_MESA,
            structureName = "Ancestral Puebloan Sandstone Kiva & Granary",
            architecturalTradition = "Coursed red sandstone masonry, cribbed timber roof hatch, ladder entry",
            cabArchetypeId = "sonoran_desert_adobe_hut",
            wallTexture = CadTexGenPreset.EARTHEN_ADOBE_MUDBRICK,
            roofOrTrimTexture = CadTexGenPreset.CEDAR_WOOD,
            plinthTexture = CadTexGenPreset.CAVE_OCHRE_CHARCOAL_WALL,
            constructionNotes = "Subterranean masonry wall mass dampens diurnal canyon swings over 22°C; south-facing cliff alcoves capture low winter sun.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Desert Bighorn Sheep", "Ovis canadensis", "85×72 mm concave", "Sure-footed slickrock ledge climber", 0xFFA28A70.toInt()),
                NativeFaunaFieldEntry("Canyon Wren", "Catherpes mexicanus", "15×12 mm delicate", "Descending flute call off cliff walls", 0xFF8C5A3B.toInt()),
                NativeFaunaFieldEntry("Ringtail", "Bassariscus astutus", "30×28 mm semi-arboreal", "Nocturnal ledge balancer", 0xFF8D7B65.toInt()),
                NativeFaunaFieldEntry("Collared Lizard", "Crotaphytus collaris", "18×12 mm splayed", "Bipedal sprint between sandstone slabs", 0xFF6B8A68.toInt()),
            ),
        ),
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER,
            structureName = "North Cascades Alpine Granite Refuge & Cairn",
            architecturalTradition = "Dry-stone granite windbreak, steep snow-shedding larch A-frame roof",
            cabArchetypeId = "stonehenge_sarsen_trilithon",
            wallTexture = CadTexGenPreset.SARSEN_MEGALITH_LICHEN,
            roofOrTrimTexture = CadTexGenPreset.SALISH_RED_CEDAR_PLANK,
            plinthTexture = CadTexGenPreset.BASALT_MARBLE,
            constructionNotes = "60° roof pitch sheds heavy maritime alpine snow loads; leeward stone windbreak reduces convective heat loss.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Mountain Goat", "Oreamnos americanus", "72×60 mm sharp-rimmed", "Traction pads grip wet granite seams", 0xFFE3E0D8.toInt()),
                NativeFaunaFieldEntry("Hoary Marmot", "Marmota caligata", "48×38 mm 5-toe", "Whistling sentinel of boulder talus", 0xFF8E8D86.toInt()),
                NativeFaunaFieldEntry("American Pika", "Ochotona princeps", "16×14 mm furred", "Harvests alpine hay piles under scree", 0xFF9E8A74.toInt()),
                NativeFaunaFieldEntry("Golden Eagle", "Aquila chrysaetos", "135×118 mm talon", "Ridge-lift glider over subalpine basins", 0xFF5D462F.toInt()),
            ),
        ),
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD,
            structureName = "Patagonian Lenga-Timber & Slate Fjord Shelter",
            architecturalTradition = "Battered slate windward wall, Nothofagus lenga ribs, copper storm lantern",
            cabArchetypeId = "stonehenge_sarsen_trilithon",
            wallTexture = CadTexGenPreset.SARSEN_MEGALITH_LICHEN,
            roofOrTrimTexture = CadTexGenPreset.CEDAR_WOOD,
            plinthTexture = CadTexGenPreset.BASALT_MARBLE,
            constructionNotes = "Low aerodynamic ridge deflects katabatic glacial gusts exceeding 100 km/h off Torres del Paine spires.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Guanaco", "Lama guanicoe", "90×65 mm padded two-toe", "High-steppe herd grazer", 0xFFAD7A52.toInt()),
                NativeFaunaFieldEntry("Andean Condor", "Vultur gryphus", "150×125 mm flat-claw", "3.1 m wingspan thermal sovereign", 0xFF282B30.toInt()),
                NativeFaunaFieldEntry("Magellanic Penguin", "Spheniscus magellanicus", "95×80 mm webbed", "Coastal fjord swimmer", 0xFF2C3238.toInt()),
                NativeFaunaFieldEntry("Patagonian Fox", "Lycalopex culpaeus", "58×48 mm oval", "Stealthy tussock hunter", 0xFF9C724E.toInt()),
            ),
        ),
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE,
            structureName = "Sukiya Bamboo & Hinoki Tea Pavilion",
            architecturalTradition = "Phyllostachys culm lattice, charred yakisugi sill, elevated engawa deck",
            cabArchetypeId = "salish_cedar_longhouse",
            wallTexture = CadTexGenPreset.BAMBOO_CULM_WATTLE,
            roofOrTrimTexture = CadTexGenPreset.CEDAR_WOOD,
            plinthTexture = CadTexGenPreset.BASALT_MARBLE,
            constructionNotes = "Mortise-and-tenon hinoki frame floats on river-stone plinths for seismic resilience and underside airflow.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Sika Deer", "Cervus nippon", "54×40 mm cloven", "Quiet grazer along mossy stone paths", 0xFF9C7552.toInt()),
                NativeFaunaFieldEntry("Japanese Macaque", "Macaca fuscata", "82×56 mm dexterous", "Troop forager across canopy & rock", 0xFF8C7968.toInt()),
                NativeFaunaFieldEntry("Japanese Giant Salamander", "Andrias japonicus", "45×40 mm broad", "Cold-stream nocturnal ambush", 0xFF5D5042.toInt()),
                NativeFaunaFieldEntry("Azure-Winged Magpie", "Cyanopica cyanus", "28×20 mm percher", "Social canopy flock", 0xFF5D7EA4.toInt()),
            ),
        ),
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU,
            structureName = "Atchafalaya Bald-Cypress Stilt Cabin",
            architecturalTradition = "Rot-proof cypress pilings, wrap-around galerie porch, rainwater cistern",
            cabArchetypeId = "salish_cedar_longhouse",
            wallTexture = CadTexGenPreset.SALISH_RED_CEDAR_PLANK,
            roofOrTrimTexture = CadTexGenPreset.BAMBOO_CULM_WATTLE,
            plinthTexture = CadTexGenPreset.BASALT_MARBLE,
            constructionNotes = "Elevated 1.4 m above seasonal flood pulse; louvered batten shutters and deep porch promote passive stack cooling.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("American Alligator", "Alligator mississippiensis", "140×120 mm drag + web", "Apex bayou stealth cruiser", 0xFF3E4A3A.toInt()),
                NativeFaunaFieldEntry("Roseate Spoonbill", "Platalea ajaja", "95×82 mm splayed", "Sweeps bill through shallow silt", 0xFFD9879B.toInt()),
                NativeFaunaFieldEntry("Barred Owl", "Strix varia", "55×48 mm zygodactyl", "Perches in Spanish moss cypress crowns", 0xFF7B6F60.toInt()),
                NativeFaunaFieldEntry("Green Treefrog", "Hyla cinerea", "11×9 mm toe-pad", "Clings to cypress knees & cattails", 0xFF66A454.toInt()),
            ),
        ),
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID,
            structureName = "Peten Talud-Tablero Stepped Limestone Temple",
            architecturalTradition = "Nine-tiered battered limestone courses, axial stair, corbel-vaulted crest shrine",
            cabArchetypeId = "giza_pyramid_complex",
            wallTexture = CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR,
            roofOrTrimTexture = CadTexGenPreset.SARSEN_MEGALITH_LICHEN,
            plinthTexture = CadTexGenPreset.BASALT_MARBLE,
            constructionNotes = "Lime-stuccoed rubble core faced in dressed limestone blocks; axial stairway aligns with equinox zenith shadow.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Jaguar", "Panthera onca", "115×108 mm broad pad", "Solitary crepuscular apex walker", 0xFFC2914B.toInt()),
                NativeFaunaFieldEntry("Keel-Billed Toucan", "Ramphastos sulfuratus", "32×22 mm zygodactyl", "Canopy seed disperser", 0xFF282C30.toInt()),
                NativeFaunaFieldEntry("Coatimundi", "Nasua narica", "42×35 mm clawed", "Social leaf-litter forager", 0xFF7E5D44.toInt()),
                NativeFaunaFieldEntry("Red-Eyed Tree Frog", "Agalychnis callidryas", "12×11 mm suction", "Nocturnal leaf canopy hunter", 0xFF4CA84E.toInt()),
            ),
        ),
    )

    val WORLD_HERITAGE_LOCALES: List<WorldHeritageLocaleSpec> = listOf(
        WorldHeritageLocaleSpec(
            id = "paleolithic_cave_fresco",
            title = "Paleolithic Cave Paintings Alcove (Chauvet / Lascaux)",
            eraLabel = "c. 36,000 – 17,000 BCE",
            latDeg = 44.388f,
            lonDeg = 4.416f,
            primaryTexture = CadTexGenPreset.CAVE_OCHRE_CHARCOAL_WALL,
            accentTexture = CadTexGenPreset.BASALT_MARBLE,
            cabArchetypeId = "paleolithic_cave_fresco",
            astronomicalAlignment = "Oriented above limestone river gorge; fire-light animates curved karst wall relief",
            fieldNotes = "Mineral pigments: hematite (Fe2O3 red ochre), goethite (yellow ochre), manganese dioxide & pine charcoal; zero organic fade.",
        ),
        WorldHeritageLocaleSpec(
            id = "stonehenge_sarsen_trilithon",
            title = "Stonehenge Sarsen Circle & Solstice Trilithon",
            eraLabel = "c. 3,000 – 2,000 BCE",
            latDeg = 51.1789f,
            lonDeg = -1.8262f,
            primaryTexture = CadTexGenPreset.SARSEN_MEGALITH_LICHEN,
            accentTexture = CadTexGenPreset.BASALT_MARBLE,
            cabArchetypeId = "stonehenge_sarsen_trilithon",
            astronomicalAlignment = "NE Avenue azimuth ~51.2° aligns with Summer Solstice sunrise over Heel Stone",
            fieldNotes = "Woodworking-derived mortise-and-tenon joints lock 4-ton lintels atop 25-ton uprights; bluestones transported ~225 km from Preseli Hills.",
        ),
        WorldHeritageLocaleSpec(
            id = "giza_pyramid_complex",
            title = "Great Pyramids at Giza (Khufu / Khafre Plateau)",
            eraLabel = "c. 2,580 – 2,530 BCE",
            latDeg = 29.9792f,
            lonDeg = 31.1342f,
            primaryTexture = CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR,
            accentTexture = CadTexGenPreset.BRUSHED_BRASS,
            cabArchetypeId = "giza_pyramid_complex",
            astronomicalAlignment = "Cardinal alignment within ~3'36\" of true north; seked 5½ yields 51.84° slope (~π/2 ratio)",
            fieldNotes = "2.3 million nummulitic limestone core blocks originally clad in polished white Tura limestone capped by an electrum benben.",
        ),
        WorldHeritageLocaleSpec(
            id = "gobekli_tepe_enclosure",
            title = "Göbekli Tepe T-Pillar Megalithic Enclosure",
            eraLabel = "c. 9,500 – 8,000 BCE",
            latDeg = 37.2233f,
            lonDeg = 38.9225f,
            primaryTexture = CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR,
            accentTexture = CadTexGenPreset.CAVE_OCHRE_CHARCOAL_WALL,
            cabArchetypeId = "stonehenge_sarsen_trilithon",
            astronomicalAlignment = "South-oriented twin central T-pillars aligned with rising stars across Upper Mesopotamia",
            fieldNotes = "Quarried monolithic limestone T-pillars up to 5.5 m tall with bas-relief foxes, cranes, boars, and bucrania.",
        ),
    )

    fun profileForBiome(biome: GroveBiomeEnvironment): BiomeVernacularAndFaunaProfile =
        BIOME_PROFILES.firstOrNull { it.biome == biome } ?: BIOME_PROFILES.first()

    fun findHeritageLocale(id: String?): WorldHeritageLocaleSpec? =
        if (id.isNullOrBlank()) null else WORLD_HERITAGE_LOCALES.firstOrNull { it.id.equals(id, ignoreCase = true) }

    fun activeStructureSummary(biome: GroveBiomeEnvironment): String {
        val h = findHeritageLocale(activeHeritageLocaleId)
        return if (h != null) "Heritage: ${h.title}" else profileForBiome(biome).structureName
    }

    private val workPath = Path()
    private val pA = FloatArray(4)
    private val pB = FloatArray(4)
    private val pC = FloatArray(4)
    private val pD = FloatArray(4)

    private fun drawQuad(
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
        projectFn(x0, y0, z0, pA)
        projectFn(x1, y1, z1, pB)
        projectFn(x2, y2, z2, pC)
        projectFn(x3, y3, z3, pD)
        if (pA[3] <= 0f || pB[3] <= 0f || pC[3] <= 0f || pD[3] <= 0f) return
        workPath.reset()
        workPath.moveTo(pA[0], pA[1])
        workPath.lineTo(pB[0], pB[1])
        workPath.lineTo(pC[0], pC[1])
        workPath.lineTo(pD[0], pD[1])
        workPath.close()
        fillPaint.shader = null
        fillPaint.color = colorArgb
        canvas.drawPath(workPath, fillPaint)
        linePaint.color = strokeArgb
        linePaint.strokeWidth = 1.2f
        canvas.drawPath(workPath, linePaint)
    }

    private fun drawBox(
        canvas: Canvas,
        cx: Float, by: Float, cz: Float,
        hx: Float, h: Float, hz: Float,
        preset: CadTexGenPreset,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val x0 = cx - hx; val x1 = cx + hx
        val z0 = cz - hz; val z1 = cz + hz
        val y0 = by; val y1 = by + h
        val cTop = SenviaProceduralSurfaceTextures.sampleFaceColor(preset, 0.45f, 0.45f, 1.08f)
        val cFront = SenviaProceduralSurfaceTextures.sampleFaceColor(preset, 0.35f, 0.65f, 0.96f)
        val cSide = SenviaProceduralSurfaceTextures.sampleFaceColor(preset, 0.72f, 0.35f, 0.76f)
        val cBack = SenviaProceduralSurfaceTextures.sampleFaceColor(preset, 0.18f, 0.22f, 0.64f)
        val edge = Color.argb(120, 26, 18, 14)
        drawQuad(canvas, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, cBack, edge, projectFn, fillPaint, linePaint)
        drawQuad(canvas, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, cSide, edge, projectFn, fillPaint, linePaint)
        drawQuad(canvas, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, cSide, edge, projectFn, fillPaint, linePaint)
        drawQuad(canvas, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, cFront, edge, projectFn, fillPaint, linePaint)
        drawQuad(canvas, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, cTop, edge, projectFn, fillPaint, linePaint)
    }

    /**
     * Renders the active biome's procedurally textured vernacular structure (or selected World
     * Heritage monument) inside Sanctuary Grove's software 3D viewport!
     */
    fun drawActiveBiomeVernacularAndHeritage3D(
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
        SenviaEnterableBuildingInteriors.drawSoftwareStructureAndInterior(
            canvas, sim, biome, cleanViewMode, d, projectFn, fillPaint, linePaint, badgePaint,
        )
    }

    /**
     * Emits the active biome's hollow enterable vernacular structure or World Heritage monument
     * (plus interior furniture & glowing hearths/lamps) directly into OpenGL ES 2.0.
     */
    fun emitActiveBiomeVernacularAndHeritageGl(
        sim: SanctuaryGroveSimulation,
        biome: GroveBiomeEnvironment,
        pushBox: (Float, Float, Float, Float, Float, Float, Int) -> Unit,
        pushEmissive: ((Float, Float, Float, Int, Float) -> Unit)? = null,
    ) {
        SenviaEnterableBuildingInteriors.emitHollowStructureAndInterior(
            sim = sim,
            biome = biome,
            pushBoxCenter = pushBox,
            pushEmissivePoint = pushEmissive,
        )
    }
}
