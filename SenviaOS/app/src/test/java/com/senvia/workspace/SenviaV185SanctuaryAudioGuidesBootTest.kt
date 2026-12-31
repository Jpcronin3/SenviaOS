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
        assertTrue("Expected to audit at least 14 Kotlin files, checked $checked", checked >= 14)
    }
}
