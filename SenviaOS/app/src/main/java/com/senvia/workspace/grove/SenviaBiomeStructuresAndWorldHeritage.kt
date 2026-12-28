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
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.AFRICAN_ACACIA_SAVANNA,
            structureName = "Savanna Acacia-Wattle & Thatch Rondavel Kraal",
            architecturalTradition = "Ringed acacia-thorn boma walls, packed clay-ash cylinder, conical grass thatch roof",
            cabArchetypeId = "sonoran_desert_adobe_hut",
            wallTexture = CadTexGenPreset.EARTHEN_ADOBE_MUDBRICK,
            roofOrTrimTexture = CadTexGenPreset.CEDAR_WOOD,
            plinthTexture = CadTexGenPreset.SARSEN_MEGALITH_LICHEN,
            constructionNotes = "Low thermal-conductivity thatch crown overhangs shaded verandas while earthen walls buffer sharp savanna diurnal swings.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Savanna Impala", "Aepyceros melampus", "52×36 mm cloven", "Graceful bounding herbivore around acacias", 0xFFC87A3B.toInt()),
                NativeFaunaFieldEntry("Black-Backed Jackal", "Lupulella mesomelas", "55×42 mm oval", "Trotting omnivore with ebony-silver saddle", 0xFFC58B4E.toInt()),
                NativeFaunaFieldEntry("Grey Crowned Crane", "Balearica regulorum", "110×95 mm wading", "Wetland-edge dancer with golden crest", 0xFF64748B.toInt()),
                NativeFaunaFieldEntry("Leopard Tortoise", "Stigmochelys pardalis", "82×74 mm broad", "Sun-basking high-domed grazer", 0xFFD4A857.toInt()),
                NativeFaunaFieldEntry("African Savanna Hare", "Lepus victoriae", "48×30 mm hind", "Fast twilight sprint across grass", 0xFFB68C5A.toInt()),
            ),
        ),
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST,
            structureName = "Khasi Living-Root & Stone Sanctuary",
            architecturalTradition = "Interwoven Ficus elastica aerial root bridges, river-slate paving, pitched bamboo sanctuary",
            cabArchetypeId = "salish_cedar_longhouse",
            wallTexture = CadTexGenPreset.BAMBOO_CULM_WATTLE,
            roofOrTrimTexture = CadTexGenPreset.FICUS_LIVING_ROOT_WEAVE,
            plinthTexture = CadTexGenPreset.BASALT_MARBLE,
            constructionNotes = "Khasi elders guide living rubber-fig aerial roots through hollow betel-nut trunks across monsoon gorges, growing stronger every decade.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Indian Chital Deer", "Axis axis", "54×40 mm cloven", "White-spotted forest-edge grazer", 0xFFB86B35.toInt()),
                NativeFaunaFieldEntry("Indian Peafowl", "Pavo cristatus", "88×72 mm anisodactyl", "Iridescent cobalt display & roost bird", 0xFF1D4ED8.toInt()),
                NativeFaunaFieldEntry("Indian Bengal Fox", "Vulpes bengalensis", "44×36 mm oval", "Agile dusk forager along gorge ledges", 0xFFA98B67.toInt()),
                NativeFaunaFieldEntry("Indian Star Tortoise", "Geochelone elegans", "56×48 mm rounded", "Radiated star-carapace understory browser", 0xFFC8963E.toInt()),
            ),
        ),
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE,
            structureName = "Deccan Carved Basalt Mandapa & Shikhara Temple",
            architecturalTradition = "Monolithic rock-cut Deccan basalt mandapa, stepped shikhara spire & composite bas-relief friezes",
            cabArchetypeId = "giza_pyramid_complex",
            wallTexture = CadTexGenPreset.CARVED_DECCAN_BASALT_RELIEF,
            roofOrTrimTexture = CadTexGenPreset.CARVED_DECCAN_BASALT_RELIEF,
            plinthTexture = CadTexGenPreset.BASALT_MARBLE,
            constructionNotes = "Carved top-down from single basalt escarpment blocks; lotus medallions and pilaster friezes synthesized via Senvia composite relief mapping.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Indian Peafowl", "Pavo cristatus", "88×72 mm anisodactyl", "Temple-courtyard & banyan canopy sentinel", 0xFF1D4ED8.toInt()),
                NativeFaunaFieldEntry("Indian Chital Deer", "Axis axis", "54×40 mm cloven", "Spotted herd near sacred water tank", 0xFFB86B35.toInt()),
                NativeFaunaFieldEntry("Indian Bengal Fox", "Vulpes bengalensis", "44×36 mm oval", "Plateau rock-shelter forager", 0xFFA98B67.toInt()),
                NativeFaunaFieldEntry("Indian Star Tortoise", "Geochelone elegans", "56×48 mm rounded", "Slow basalt-terrace herbivore", 0xFFC8963E.toInt()),
            ),
        ),
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.NILE_GIZA_LIMESTONE_PLATEAU,
            structureName = "Nile Mudbrick Reed-Loom & Limestone Store",
            architecturalTradition = "Alluvial mudbrick vault, woven papyrus mats, limestone threshold & linen drying terrace",
            cabArchetypeId = "giza_pyramid_complex",
            wallTexture = CadTexGenPreset.EARTHEN_ADOBE_MUDBRICK,
            roofOrTrimTexture = CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR,
            plinthTexture = CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR,
            constructionNotes = "Along the Nile floodplain, flax and papyrus yield linen cloth and reed writing sheets while limestone plateaus preserve enduring solar monuments.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Grey Crowned Crane", "Balearica regulorum", "110×95 mm wading", "Floodplain reed-bed stalker", 0xFF64748B.toInt()),
                NativeFaunaFieldEntry("Desert Kit Fox", "Vulpes macrotis", "42×35 mm oval", "Nocturnal limestone-edge forager", 0xFFC7A87D.toInt()),
                NativeFaunaFieldEntry("Black-Backed Jackal", "Lupulella mesomelas", "55×42 mm oval", "Desert-margin trotter", 0xFFC58B4E.toInt()),
            ),
        ),
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE,
            structureName = "Anatolian Dry-Stone Courtyard & Flax House",
            architecturalTradition = "Limestone orthostats, clay-plastered flat roof, seed-flax threshing court",
            cabArchetypeId = "stonehenge_sarsen_trilithon",
            wallTexture = CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR,
            roofOrTrimTexture = CadTexGenPreset.EARTHEN_ADOBE_MUDBRICK,
            plinthTexture = CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR,
            constructionNotes = "One of the earliest cradles of wild flax gathering and monolithic limestone relief carving across the Upper Mesopotamian ridge.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Desert Kit Fox", "Vulpes macrotis", "42×35 mm oval", "Limestone-ridge burrow hunter", 0xFFC7A87D.toInt()),
                NativeFaunaFieldEntry("Black-Tailed Jackrabbit", "Lepus californicus", "54×30 mm hind", "Steppe grass runner", 0xFFB39B7D.toInt()),
            ),
        ),
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND,
            structureName = "Aegean Limewash Courtyard & Scriptorium",
            architecturalTradition = "Pentelic marble thresholds, olive-beam pergola, limewashed masonry & bronze brazier",
            cabArchetypeId = "stonehenge_sarsen_trilithon",
            wallTexture = CadTexGenPreset.BASALT_MARBLE,
            roofOrTrimTexture = CadTexGenPreset.CEDAR_WOOD,
            plinthTexture = CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR,
            constructionNotes = "Sunlit limestone and marble geometry pairs reed-pen manuscripts with olive-wood carpentry overlooking the Aegean wind corridor.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Cascade Red Fox", "Vulpes vulpes", "52×40 mm oval", "Olive-terrace dusk hunter", 0xFFB85B2E.toInt()),
                NativeFaunaFieldEntry("Cottontail Rabbit", "Sylvilagus audubonii", "38×25 mm hind", "Maquis shrub browser", 0xFFA89680.toInt()),
            ),
        ),
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS,
            structureName = "Wiltshire Chalk-Wattle Roundhouse & Linen Shed",
            architecturalTradition = "Chalk-flint footing, woven hazel wattle, reed-thatch eaves & vertical warp-weighted loom",
            cabArchetypeId = "stonehenge_sarsen_trilithon",
            wallTexture = CadTexGenPreset.SARSEN_MEGALITH_LICHEN,
            roofOrTrimTexture = CadTexGenPreset.CEDAR_WOOD,
            plinthTexture = CadTexGenPreset.BASALT_MARBLE,
            constructionNotes = "Temperate rain-fed flax downs feed warp-weighted linen looms near the solstice-aligned sarsen circle.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Columbian Black-Tailed Deer", "Odocoileus hemionus", "68×50 mm cloven", "Downland grass grazer", 0xFF8E6E4F.toInt()),
                NativeFaunaFieldEntry("Cascade Red Fox", "Vulpes vulpes", "52×40 mm oval", "Hedgerow dusk trotter", 0xFFB85B2E.toInt()),
                NativeFaunaFieldEntry("Douglas Squirrel", "Tamiasciurus douglasii", "26×18 mm paired", "Oak woodland nut cacher", 0xFF7D5D3C.toInt()),
            ),
        ),
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY,
            structureName = "Karst Gorge Ochre & Limestone Shelter",
            architecturalTradition = "Dry-laid limestone overhang, hearth tallow lamps, mineral ochre grinding slab",
            cabArchetypeId = "paleolithic_cave_fresco",
            wallTexture = CadTexGenPreset.CAVE_OCHRE_CHARCOAL_WALL,
            roofOrTrimTexture = CadTexGenPreset.BASALT_MARBLE,
            plinthTexture = CadTexGenPreset.SARSEN_MEGALITH_LICHEN,
            constructionNotes = "Iron-oxide hematite and pine charcoal mixed with binder form the oldest enduring pigment-and-surface writing tradition.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Columbian Black-Tailed Deer", "Odocoileus hemionus", "68×50 mm cloven", "Limestone-valley stag", 0xFF8E6E4F.toInt()),
                NativeFaunaFieldEntry("Cascade Red Fox", "Vulpes vulpes", "52×40 mm oval", "Riverbank den forager", 0xFFB85B2E.toInt()),
            ),
        ),
        BiomeVernacularAndFaunaProfile(
            biome = GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY,
            structureName = "Huizhou Mulberry-Paper & Block-Print Hall",
            architecturalTradition = "Whitewashed masonry, dark cedar columns, stepped horse-head gables & mulberry drying racks",
            cabArchetypeId = "salish_cedar_longhouse",
            wallTexture = CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR,
            roofOrTrimTexture = CadTexGenPreset.CEDAR_WOOD,
            plinthTexture = CadTexGenPreset.BASALT_MARBLE,
            constructionNotes = "Beaten white-mulberry bast fiber yields deckle xuan paper while seasoned pearwood blocks and movable sorts print enduring folios.",
            nativeFauna = listOf(
                NativeFaunaFieldEntry("Indian Peafowl", "Pavo cristatus", "88×72 mm anisodactyl", "Garden & bamboo-edge sentinel", 0xFF1D4ED8.toInt()),
                NativeFaunaFieldEntry("Indian Chital Deer", "Axis axis", "54×40 mm cloven", "Stream-side spotted grazer", 0xFFB86B35.toInt()),
                NativeFaunaFieldEntry("Douglas Squirrel", "Tamiasciurus douglasii", "26×18 mm paired", "Mulberry & bamboo canopy climber", 0xFF7D5D3C.toInt()),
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
        WorldHeritageLocaleSpec(
            id = "maya_solstice_pyramid",
            title = "Maya Solstice Temple-Pyramid (Chichén Itzá / Tikal)",
            eraLabel = "c. 600 – 1,100 CE",
            latDeg = 20.683f,
            lonDeg = -88.568f,
            primaryTexture = CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR,
            accentTexture = CadTexGenPreset.BASALT_MARBLE,
            cabArchetypeId = "giza_limestone_pyramid",
            astronomicalAlignment = "Equinox sun casts seven undulating shadow triangles down the serpent balustrade",
            fieldNotes = "Four-tiered corbel-vaulted limestone temple housing an inner jade-inlaid equinox sanctum and ceremonial brazier.",
        ),
        WorldHeritageLocaleSpec(
            id = "classical_doric_sanctuary",
            title = "Classical Doric Peripteral Sanctuary (Parthenon / Paestum)",
            eraLabel = "c. 450 BCE",
            latDeg = 37.971f,
            lonDeg = 23.726f,
            primaryTexture = CadTexGenPreset.BASALT_MARBLE,
            accentTexture = CadTexGenPreset.BRUSHED_BRASS,
            cabArchetypeId = "stonehenge_sarsen_trilithon",
            astronomicalAlignment = "East-facing naos portal receives dawn light across the Pentelic marble stylobate",
            fieldNotes = "Peripteral 14-column Doric colonnade with subtle entasis framing an enclosed marble naos and sacred bronze tripod brazier.",
        ),
        WorldHeritageLocaleSpec(
            id = "ellora_kailasa_rock_temple",
            title = "Ellora Kailasa Rock-Cut Stone Temple",
            eraLabel = "c. 757 – 783 CE",
            latDeg = 20.024f,
            lonDeg = 75.179f,
            primaryTexture = CadTexGenPreset.CARVED_DECCAN_BASALT_RELIEF,
            accentTexture = CadTexGenPreset.BRUSHED_BRASS,
            cabArchetypeId = "giza_pyramid_complex",
            astronomicalAlignment = "West-oriented monolithic courtyard carved top-down from volcanic Deccan basalt",
            fieldNotes = "Twin dhvajastambha victory pillars, stepped Dravidian shikhara, amalaka crown, and composite-image embossed lotus & elephant friezes.",
        ),
        WorldHeritageLocaleSpec(
            id = "meghalaya_living_root_sanctuary",
            title = "Meghalaya Double-Decker Living Root Bridge Sanctuary",
            eraLabel = "Living Tradition (180+ yrs)",
            latDeg = 25.252f,
            lonDeg = 91.716f,
            primaryTexture = CadTexGenPreset.FICUS_LIVING_ROOT_WEAVE,
            accentTexture = CadTexGenPreset.BAMBOO_CULM_WATTLE,
            cabArchetypeId = "salish_cedar_longhouse",
            astronomicalAlignment = "Spans monsoon limestone gorge aligned with seasonal water-flow equilibrium",
            fieldNotes = "Trained aerial roots of Ficus elastica weave living suspension cables, handrails, and river-slate decks across twin stacked tiers.",
        ),
        WorldHeritageLocaleSpec(
            id = "jiangnan_woodblock_scriptorium",
            title = "Jiangnan Mulberry Paper & Movable-Type Scriptorium (Bi Sheng / Huizhou)",
            eraLabel = "c. 1040 – 1450 CE",
            latDeg = 30.2741f,
            lonDeg = 120.1551f,
            primaryTexture = CadTexGenPreset.CEDAR_WOOD,
            accentTexture = CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR,
            cabArchetypeId = "salish_cedar_longhouse",
            astronomicalAlignment = "Courtyard axis frames seasonal north-south drying light for deckle mulberry sheets",
            fieldNotes = "Combines white-mulberry bast papermaking, pearwood relief woodblock carving, lampblack inkstones, and Bi Sheng movable-type composing chases.",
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
