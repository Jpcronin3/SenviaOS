package com.senvia.workspace

import com.senvia.workspace.grove.GroveCanonicalLibraryExpansion
import com.senvia.workspace.grove.GroveFirstPrinciplesEncyclopedia
import com.senvia.workspace.render.SenviaAtmospherePalette
import com.senvia.workspace.render.SenviaFrustum3D
import com.senvia.workspace.sims.IssDockingMissionPhase
import com.senvia.workspace.sims.OrbitalIssSpaceEngine
import com.senvia.workspace.sims.ShuttleReentryPhase
import com.senvia.workspace.sims.SpaceSimMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class SenviaSimAndLibraryUpgradesTest {

    @Test
    fun shuttleReturnToShuttleAutoDockTogglesCleanly() {
        val engine = OrbitalIssSpaceEngine()
        engine.selectScenario("SHUTTLE_REENTRY")
        engine.dockedLatched = false
        engine.dockingMissionPhase = IssDockingMissionPhase.RETURN_TO_SHUTTLE
        engine.autoDockAutopilot = false

        engine.commandIssDockCaptureOrGuidance()
        assertTrue("Auto-dock should engage during RETURN_TO_SHUTTLE", engine.autoDockAutopilot)
        engine.commandIssDockCaptureOrGuidance()
        assertFalse("Second tap should disengage auto-dock", engine.autoDockAutopilot)
    }

    @Test
    fun shuttlePlasmaReentryStartsHighAndRampsSmoothly() {
        val engine = OrbitalIssSpaceEngine()
        engine.selectScenario("SHUTTLE_REENTRY")
        engine.startShuttlePlasmaReentryInterface()
        assertEquals(SpaceSimMode.SHUTTLE_REDOCK_REENTRY, engine.simMode)
        assertEquals(ShuttleReentryPhase.PLASMA_REENTRY, engine.shuttlePhase)
        assertTrue("Start altitude should be >= 125 km", engine.shuttleAltitudeKm >= 125f)
        assertTrue("Initial TPS heat should be gentle (<= 160 C)", engine.shuttleHeatC <= 160f)
        assertTrue("Initial plasma intensity should be faint (<= 0.08)", engine.shuttlePlasmaIntensity01 <= 0.08f)

        val starOrbit = SenviaAtmospherePalette.reentryStarAlpha(126f)
        val starLow = SenviaAtmospherePalette.reentryStarAlpha(14f)
        assertTrue("Stars should be bright at 126 km", starOrbit > 0.7f)
        assertTrue("Stars should fade out in sunlit lower atmosphere", starLow < 0.05f)
    }

    @Test
    fun plasmaReentryEarthStaysAheadAndGrowsMonotonically() {
        val alts = floatArrayOf(126f, 100f, 70f, 40f, 15f)
        var prevAngularRadius = 0f
        for (alt in alts) {
            val u = ((126f - alt) / (126f - 12f)).coerceIn(0f, 1f)
            val globeR = 2350f + 4100f * u
            val altGap = 560f * (1f - u) * (1f - u) + 82f
            val leadAhead = 1050f * (1f - 0.55f * u)
            val shuttleZ = 220f + (1f - u) * 520f
            val ecz = shuttleZ - globeR - altGap
            val dz = ecz - shuttleZ
            assertTrue("Earth center must remain below Shuttle at alt=$alt", dz < 0f)
            assertTrue("Earth center must remain ahead of Shuttle at alt=$alt", leadAhead > 0f)
            val dist = sqrt(leadAhead * leadAhead + dz * dz)
            val angR = asin((globeR / dist).coerceIn(0.01f, 0.999f))
            assertTrue("Earth angular radius should grow monotonically as alt drops ($alt km: $angR vs $prevAngularRadius)", angR > prevAngularRadius)
            prevAngularRadius = angR
        }
    }

    @Test
    fun frustumCullerAcceptsFrontAndRejectsFarBehind() {
        SenviaFrustum3D.configure(
            0f, 2f, 0f,
            0f, 0f, -1f,
            1f, 0f, 0f,
            0f, 1f, 0f,
            1.1f, 1.3f,
        )
        assertTrue(SenviaFrustum3D.isSphereVisible(0f, 2f, -15f, 1.5f))
        assertFalse(SenviaFrustum3D.isSphereVisible(0f, 2f, 18f, 1.5f))
        assertFalse(SenviaFrustum3D.isSphereVisible(40f, 2f, -10f, 1.5f))
        SenviaFrustum3D.disable()
        assertTrue(SenviaFrustum3D.isSphereVisible(0f, 2f, 18f, 1.5f))
    }

    @Test
    fun encyclopediaHasTenVolumesSeventyTwoAxiomsAndVolXDiagrams() {
        assertEquals(72, GroveFirstPrinciplesEncyclopedia.FOUNDATIONAL_AXIOMS.size)
        assertEquals(10, GroveFirstPrinciplesEncyclopedia.ENCYCLOPEDIA_VOLUMES.size)
        val volX = GroveFirstPrinciplesEncyclopedia.ENCYCLOPEDIA_VOLUMES.last()
        assertEquals("grove.encyc.10.astronomy_reentry_graphics", volX.workId)
        assertEquals(8, volX.loci.size)
        assertTrue(volX.loci.all { it.figureSvg?.contains("<svg") == true })
    }

    @Test
    fun canonicalLibraryExpansionContainsNewFiveMasterworks() {
        val ids = setOf(
            "kepler.astronomia_nova",
            "alkhwarizmi.aljabr",
            "ibnalhaytham.manazir",
            "euler.introductio_mechanica",
            "fourier.chaleur1822",
        )
        val byId = GroveCanonicalLibraryExpansion.EXPANDED_WORKS.associateBy { it.workId }
        for (id in ids) {
            val w = byId[id] ?: throw AssertionError("Missing canonical work: $id")
            assertTrue("Work $id has no loci", w.loci.isNotEmpty())
            for (loc in w.loci) {
                assertTrue("Work $id primaryBody blank", loc.primaryBody.isNotBlank())
                assertTrue("Work $id englishBody blank", loc.englishBody.isNotBlank())
            }
        }
        assertEquals("r6_kepler_alkhwarizmi_alhazen_euler_fourier", GroveCanonicalLibraryExpansion.EXPANSION_META_REV)
    }

    @Test
    fun atmospherePaletteBlendsSmoothlyFromOrbitToLowerAir() {
        val hi = FloatArray(9)
        val lo = FloatArray(9)
        SenviaAtmospherePalette.evaluateSkyColors(126f, 14f, 0f, hi)
        SenviaAtmospherePalette.evaluateSkyColors(12f, 14f, 0f, lo)
        assertTrue("Lower atmosphere zenith blue (${lo[2]}) should exceed orbit vacuum (${hi[2]})", lo[2] > hi[2])
        assertTrue("Orbit zenith stays dark navy", hi[0] < 0.05f && hi[1] < 0.05f)
        // Check trig import sanity (unused-free)
        assertTrue(cos(0f) + sin(0f) > 0.99f)
    }

    @Test
    fun glomeS3RoundTripAndShortestArcSlerp() {
        val epochMs = 1_767_225_600_000L // 2026-01-01T00:00:00Z
        val sites = listOf(
            48.7519 to -122.4787, // Bellingham, WA
            35.0168 to 135.6713,  // Kyoto, Japan
            -50.9423 to -73.4068, // Patagonia, Chile
        )
        val q = DoubleArray(4)
        val mOut = DoubleArray(9)
        for ((lat, lon) in sites) {
            val snap = com.senvia.workspace.sky.SenviaSkyEphemeris.snapshot(epochMs, lat, lon)
            com.senvia.workspace.sky.SenviaCelestialGlomeS3.matrix3x3ToQuat(snap.worldFromJ2000, q)
            val norm = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3])
            assertEquals("Quaternion norm must be 1.0", 1.0, norm, 1e-9)
            com.senvia.workspace.sky.SenviaCelestialGlomeS3.quatToMatrix3x3(q, mOut)
            for (i in 0 until 9) {
                assertEquals("Matrix element $i mismatch at ($lat, $lon)", snap.worldFromJ2000[i], mOut[i], 1e-6)
            }
        }

        // Verify antipodal shortest-arc slerp stays unit-length and near identity
        val qA = doubleArrayOf(1.0, 0.0, 0.0, 0.0)
        val qNeg = doubleArrayOf(-0.999, 0.0447, 0.0, 0.0)
        val qMid = DoubleArray(4)
        com.senvia.workspace.sky.SenviaCelestialGlomeS3.slerpS3(qA, qNeg, 0.5, qMid)
        val midNorm = sqrt(qMid[0] * qMid[0] + qMid[1] * qMid[1] + qMid[2] * qMid[2] + qMid[3] * qMid[3])
        assertEquals("Slerp midpoint norm must be 1.0", 1.0, midNorm, 1e-9)
        assertTrue("Shortest-arc slerp across antipodal sign flip keeps |w| > 0.99", kotlin.math.abs(qMid[0]) > 0.99)
    }

    @Test
    fun openWorldThreeByThreeCoversAllNineBiomes() {
        val seen = mutableSetOf<com.senvia.workspace.grove.GroveBiomeEnvironment>()
        for (sx in -1..1) {
            for (sz in -1..1) {
                seen += com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.deterministicSectorBiome(sx, sz)
            }
        }
        assertEquals(
            "3x3 open-world grid around (0,0) must contain all 9 unique biomes",
            com.senvia.workspace.grove.GroveBiomeEnvironment.values().size,
            seen.size,
        )
    }

    @Test
    fun everyKotlinSourceFileStaysUnderHundredDeclarations() {
        val cwd = java.io.File(System.getProperty("user.dir") ?: ".")
        val srcRoot = listOf(
            java.io.File(cwd, "src/main/java"),
            java.io.File(cwd, "app/src/main/java"),
            java.io.File(cwd, "SenviaOS/app/src/main/java"),
        ).firstOrNull { it.isDirectory }
            ?: throw AssertionError("Could not locate src/main/java from $cwd")
        val secRe = Regex(
            """^\s*(?:@[A-Za-z0-9_]+(?:\([^)]*\))?\s+)*(?:(?:public|internal|private|protected|open|abstract|sealed|data|enum|inline|override|suspend|operator|infix|tailrec|companion)\s+)*(?:class|interface|object|fun)\s+""",
        )
        val offenders = mutableListOf<String>()
        srcRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            val cnt = f.readLines().count { secRe.containsMatchIn(it) }
            if (cnt >= 100) {
                offenders += "${f.name} ($cnt)"
            }
        }
        assertTrue("Files with >= 100 declarations: $offenders", offenders.isEmpty())
    }
}
