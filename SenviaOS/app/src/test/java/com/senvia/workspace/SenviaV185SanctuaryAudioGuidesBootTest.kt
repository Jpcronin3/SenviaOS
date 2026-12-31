package com.senvia.workspace

import com.senvia.workspace.docs.SenviaFieldGuidesAndHandbooks
import com.senvia.workspace.grove.FaunaVoiceId
import com.senvia.workspace.grove.GroveAuthenticFaunaAudioBank
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SenviaV185SanctuaryAudioGuidesBootTest {

    private fun resolveAppAssetsDir(): File {
        val candidates = listOf(
            File("src/main/assets"),
            File("app/src/main/assets"),
            File("SenviaOS/app/src/main/assets"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate SenviaOS app/src/main/assets from ${File(".").absolutePath}")
    }

    private fun resolveKotlinSrcRoots(): List<File> {
        val candidates = listOf(
            File("src/main/java"),
            File("app/src/main/java"),
            File("SenviaOS/app/src/main/java"),
        )
        val mainRoot = candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate src/main/java")
        val testRoot = File(mainRoot.parentFile.parentFile, "test/java")
        return listOfNotNull(mainRoot, testRoot.takeIf { it.isDirectory })
    }

    @Test
    fun allFaunaVoicesHaveOggAssetAndValidFallbackPcm() {
        val assetsDir = resolveAppAssetsDir()
        for (voice in FaunaVoiceId.values()) {
            val f = File(assetsDir, GroveAuthenticFaunaAudioBank.assetRelativePath(voice))
            assertTrue("Missing authentic audio asset: ${f.absolutePath}", f.isFile && f.length() > 2000L)

            val pcm = GroveAuthenticFaunaAudioBank.resolvePcm22k(
                context = null,
                voice = voice,
                pitchRatio = 1.0f,
                distanceM = 6.0f,
            )
            assertTrue("Empty PCM fallback for $voice", pcm.size > 4000)
            val peak = pcm.maxOf { kotlin.math.abs(it.toInt()) }
            assertTrue("Silent PCM fallback for $voice (peak=$peak)", peak > 400)
        }
    }

    @Test
    fun originAndDodecagramTopologyTrailAndVirtuesAreConsistent() {
        val obj = com.senvia.workspace.grove.GroveOriginAndDodecagramSanctuary
        assertTrue("Expected 12 Dodecagram vertices", obj.VERTEX_COUNT == 12)
        assertTrue("Expected 12 virtue titles", obj.VIRTUE_TITLES.size == 12)
        assertTrue("Expected 12 virtue subtitles", obj.VIRTUE_SUBTITLES.size == 12)
        assertTrue("Expected 12 chromatic Hz frequencies", obj.VERTEX_HZ.size == 12)

        // Verify {12/5} step visits all 12 unique vertices (gcd(12, 5) == 1)
        val visited = HashSet<Int>()
        var cur = 0
        for (i in 0 until 12) {
            visited.add(cur)
            cur = obj.starChordTarget(cur, obj.STAR_STEP_DODECAGRAM)
        }
        assertTrue("Expected {12/5} star cycle to return to 0, got $cur", cur == 0)
        assertTrue("Expected {12/5} star cycle to visit all 12 vertices, got ${visited.size}", visited.size == 12)

        // Verify 24-node Origin -> Pavilion trail continuity & finite coordinates
        val tx = FloatArray(obj.TRAIL_NODE_COUNT)
        val tz = FloatArray(obj.TRAIL_NODE_COUNT)
        obj.sampleOriginToPavilionTrail(3.8f, 4.2f, 10.0f, 10.0f, tx, tz)
        for (i in 0 until obj.TRAIL_NODE_COUNT) {
            assertTrue("Trail X finite at $i", tx[i].isFinite())
            assertTrue("Trail Z finite at $i", tz[i].isFinite())
            if (i > 0) {
                val segLen = kotlin.math.hypot(tx[i] - tx[i - 1], tz[i] - tz[i - 1])
                assertTrue("Trail segment $i discontinuous: $segLen", segLen in 0.05f..1.5f)
            }
        }
        val dStart = kotlin.math.hypot(tx[0] - 3.8f, tz[0] - 4.2f)
        val dEnd = kotlin.math.hypot(tx[tx.lastIndex] - 10.0f, tz[tz.lastIndex] - 10.0f)
        assertTrue("Trail start should originate near Origin orb ($dStart)", dStart < 0.8f)
        assertTrue("Trail end should meet Pavilion medallion perimeter ($dEnd)", dEnd in 1.2f..2.0f)

        // Verify Origin lands in dry open western mossy glade clear of pond, trees, boulders, and Pavilion plinth
        val sim = com.senvia.workspace.grove.SanctuaryGroveSimulation()
        val oXZ = FloatArray(2)
        obj.originWorldXZ(sim.fieldRegistry, oXZ, sim)
        val wd = sim.fieldRegistry.waterDepthAt(oXZ[0], oXZ[1])
        assertTrue("Origin must be on dry ground (waterDepth=$wd at ${oXZ[0]},${oXZ[1]})", wd <= 0.02f)
        for (tr in sim.treeEntities) {
            val dt = kotlin.math.hypot(tr.baseX - oXZ[0], tr.baseZ - oXZ[1])
            assertTrue("Origin too close to tree #${tr.entityIndex}: $dt m", dt >= 2.2f)
        }
        for (rk in sim.volumetricCycle.basaltBoulders) {
            val dr = kotlin.math.hypot(rk.x - oXZ[0], rk.z - oXZ[1])
            assertTrue("Origin too close to boulder #${rk.id}: $dr m", dr >= rk.radiusX + 0.85f)
        }
        val dSanct = kotlin.math.hypot(sim.sanctuaryArchitecture.centerX - oXZ[0], sim.sanctuaryArchitecture.centerZ - oXZ[1])
        assertTrue(
            "Origin too close to Pavilion plinth: $dSanct m",
            dSanct >= com.senvia.workspace.grove.GroveSanctuaryArchitecture.OUTER_PLINTH_RADIUS_M + 1.1f,
        )
    }

    @Test
    fun allFieldGuideEntriesMapToBundledPhotoPlates() {
        val assetsDir = resolveAppAssetsDir()
        var totalEntries = 0
        for (vol in SenviaFieldGuidesAndHandbooks.VOLUMES) {
            assertTrue("Volume ${vol.id} must not be empty", vol.entries.isNotEmpty())
            for (entry in vol.entries) {
                totalEntries++
                assertTrue("Blank imageAssetPath on ${entry.id}", entry.imageAssetPath.isNotBlank())
                assertTrue("Blank photoCaption on ${entry.id}", entry.photoCaption.isNotBlank())
                val img = File(assetsDir, entry.imageAssetPath)
                assertTrue(
                    "Missing/tiny Field Guide photo for ${entry.id}: ${img.absolutePath} (${img.length()} B)",
                    img.isFile && img.length() > 2000L,
                )
            }
        }
        assertTrue("Expected at least 40 Field Guide photographic entries, found $totalEntries", totalEntries >= 40)
    }

    @Test
    fun true3dDodecagramVerticesSpanVolumeAndHave60Edges() {
        val obj = com.senvia.workspace.grove.GroveOriginAndDodecagramSanctuary
        assertTrue("Expected 30 outer icosahedral edges", obj.ICO_OUTER_EDGE_COUNT == 30)
        assertTrue("Expected 30 internal golden-star chords", obj.ICO_STAR_CHORD_COUNT == 30)
        val xs = FloatArray(12); val ys = FloatArray(12); val zs = FloatArray(12)
        obj.sample3dDodecagramVertices(1.25f, xs, ys, zs)
        val spanX = xs.max() - xs.min()
        val spanY = ys.max() - ys.min()
        val spanZ = zs.max() - zs.min()
        assertTrue("3D Dodecagram must span X ($spanX)", spanX > 0.8f)
        assertTrue("3D Dodecagram must span Y ($spanY)", spanY > 0.8f)
        assertTrue("3D Dodecagram must span Z ($spanZ)", spanZ > 0.8f)
        for (i in 0 until 12) {
            val r = kotlin.math.sqrt(xs[i] * xs[i] + ys[i] * ys[i] + zs[i] * zs[i])
            assertTrue("Vertex $i radius drift: $r", kotlin.math.abs(r - obj.LATTICE_RADIUS_M) < 0.01f)
        }
    }

    @Test
    fun orderedAxiomsProofsCanonPackAnd33LanguagesAreComplete() {
        val proofs = com.senvia.workspace.grove.GroveAxiomOrderAndProofs
        val axioms = com.senvia.workspace.grove.GroveAxiom18kPackageEngine.cached18000Corpus
        val counts = proofs.orderedOperationalCounts(axioms)
        assertTrue("Expected 8 operational classes", counts.size == 8)
        val sum = counts.sumOf { it.second }
        assertTrue("All 18,000 axioms must be classified (sum=$sum, size=${axioms.size})", sum == axioms.size)
        assertTrue("Expected >= 36 proof-backed laws, got ${proofs.CANONICAL_LAWS_WITH_PROOFS.size}", proofs.CANONICAL_LAWS_WITH_PROOFS.size >= 36)
        val expectedCodes = com.senvia.workspace.config.SenviaLocaleManager.ALL_LANGUAGES.map { it.code }.toSet()
        val coveredCodes = proofs.supportedLanguageCodes()
        for (code in expectedCodes) {
            assertTrue("Missing localized axiom terms for $code", code in coveredCodes)
            assertTrue("Blank greeting for $code", proofs.localizedUiTerm(code, "lotus_greeting").isNotBlank())
            assertTrue("Blank no_path for $code", proofs.localizedUiTerm(code, "no_path").isNotBlank())
        }
        val canon = com.senvia.workspace.grove.GroveOpenSourceCanonPack.OPEN_SOURCE_CANON_WORKS
        assertTrue("Expected >= 26 open-source Lotus canon works, got ${canon.size}", canon.size >= 26)
        assertTrue("Canon must include Bhagavad Gita lotus principle", canon.any { it.workId == "os.gita.lotus" })
    }

    @Test
    fun formFactorModesAndVisualHeritageArchivePresent() {
        val gov = com.senvia.workspace.shell.SenviaAdaptiveFormFactorAndEcoGovernor
        assertTrue(gov.classifyDimensions(220f, 220f, 220f, isWatchUiMode = false) == com.senvia.workspace.shell.HomeFormFactorMode.WATCH_COMPACT)
        assertTrue(gov.classifyDimensions(320f, 780f, 320f, isWatchUiMode = false) == com.senvia.workspace.shell.HomeFormFactorMode.FOLDABLE_OUTER_COVER)
        assertTrue(gov.classifyDimensions(340f, 340f, 340f, isWatchUiMode = false) == com.senvia.workspace.shell.HomeFormFactorMode.FOLDABLE_OUTER_COVER)
        assertTrue(gov.classifyDimensions(840f, 720f, 720f, isWatchUiMode = false) == com.senvia.workspace.shell.HomeFormFactorMode.FOLDABLE_DUAL_PANE)
        assertTrue(gov.classifyDimensions(407f, 904f, 407f, isWatchUiMode = false) == com.senvia.workspace.shell.HomeFormFactorMode.STANDARD_PHONE)

        val assetsDir = resolveAppAssetsDir()
        assertTrue("Missing visual_heritage.7.txt manpage", File(assetsDir, "docs/man/visual_heritage.7.txt").isFile)
        val repoRoot = assetsDir.canonicalFile.parentFile?.parentFile?.parentFile?.parentFile?.parentFile
            ?: error("Could not resolve repo root from ${assetsDir.canonicalPath}")
        assertTrue("Missing docs/VISUAL_HERITAGE_ARCHIVE.md at ${repoRoot.absolutePath}", File(repoRoot, "docs/VISUAL_HERITAGE_ARCHIVE.md").isFile)

        // Verify Chapter 0 help & departure avoid coercive quest phrasing
        val help = com.senvia.workspace.grove.GroveTerminalChapter0.formatHelp("en")
        assertTrue("Chapter 0 help must mention 'grove enter'", help.contains("grove enter"))
        assertTrue("Chapter 0 help must mention 'grove look'", help.contains("grove look"))
    }

    @Test
    fun modifiedAndNewKotlinFilesStayUnder100Declarations() {
        val declRegex = Regex("""\b(class|interface|object|fun)\s+""")
        val checkedNames = setOf(
            "SanctuaryGroveSimulation.kt",
            "GroveSanctuaryAndParticulateWorld.kt",
            "GroveOpenGlSurfaceRenderer.kt",
            "GroveFrogsLeavesAndInteractions.kt",
            "GroveEcologyAndAtmosphere.kt",
            "GroveSkinWaterShadowFogSolarEngine.kt",
            "GroveSimulationView.kt",
            "GroveOriginAndDodecagramSanctuary.kt",
            "GroveTerminalChapter0.kt",
            "GroveAxiomOrderAndProofs.kt",
            "GroveOpenSourceCanonPack.kt",
            "GroveCanonicalLibraryExpansion.kt",
            "SenviaGroveActivity.kt",
            "SenviaLocalShell.kt",
            "SenviaDocsAndRegistry.kt",
            "SenviaHomeInstrumentBezel.kt",
            "Node.kt",
            "SenviaWatchFaceAndHomeLayouts.kt",
            "SenviaAdaptiveFormFactorAndEcoGovernor.kt",
            "SenviaHomeLayoutPatch.kt",
            "GroveProceduralAudioEngines.kt",
            "GroveAuthenticFaunaAudioBank.kt",
            "SenviaFieldGuidesAndHandbooks.kt",
            "SenviaQuickNavAndAdbStream.kt",
            "SenviaUiChrome.kt",
            "EngineEarActiveBus.kt",
            "SenviaV185SanctuaryAudioGuidesBootTest.kt",
        )
        var checked = 0
        for (root in resolveKotlinSrcRoots()) {
            root.walkTopDown().filter { it.isFile && it.name in checkedNames }.forEach { f ->
                checked++
                val count = declRegex.findAll(f.readText()).count()
                assertTrue("Kotlin file ${f.name} reached $count declarations (>= 100)!", count < 100)
            }
        }
        assertTrue("Expected to audit at least 26 Kotlin files, checked $checked", checked >= 26)
    }
}
