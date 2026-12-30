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
        assertTrue("Expected at least 35 Field Guide photographic entries, found $totalEntries", totalEntries >= 35)
    }

    @Test
    fun modifiedAndNewKotlinFilesStayUnder100Declarations() {
        val declRegex = Regex("""\b(class|interface|object|fun)\s+""")
        val checkedNames = setOf(
            "GroveSanctuaryAndParticulateWorld.kt",
            "GroveEcologyAndAtmosphere.kt",
            "GroveSkinWaterShadowFogSolarEngine.kt",
            "GroveSimulationView.kt",
            "GroveProceduralAudioEngines.kt",
            "GroveAuthenticFaunaAudioBank.kt",
            "SenviaFieldGuidesAndHandbooks.kt",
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
        assertTrue("Expected to audit at least 9 Kotlin files, checked $checked", checked >= 9)
    }
}
