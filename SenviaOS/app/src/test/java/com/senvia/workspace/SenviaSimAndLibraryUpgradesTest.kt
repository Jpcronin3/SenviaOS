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

    @Test
    fun cadWavefrontObjAndArk64ReedSolomonRoundTrip() {
        val rawObj = "v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n"
        val mesh = com.senvia.workspace.cad.SenviaWavefrontObjIo.parseObjText("TestTri", rawObj)
        val objText = com.senvia.workspace.cad.SenviaWavefrontObjIo.exportToWavefrontObjString(mesh)
        val parsed = com.senvia.workspace.cad.SenviaWavefrontObjIo.parseObjText("TestTri", objText)
        assertEquals(3, parsed.vertexCount)
        assertEquals(1, parsed.triangleCount)
        assertEquals(
            com.senvia.workspace.crypto.Ark64PayloadCategory.IMAGE,
            com.senvia.workspace.crypto.Ark64PayloadCategory.classifyFileName("test_tri.obj"),
        )
        val payload = objText.toByteArray(Charsets.UTF_8)
        val ecc = com.senvia.workspace.crypto.SenviaArk64Gf256ReedSolomon.encodeAndInterleave(payload)
        val (recovered, _, _) = com.senvia.workspace.crypto.SenviaArk64Gf256ReedSolomon.deinterleaveAndDecode(ecc, payload.size)
        assertTrue("ARK-64 RS(20,16) must recover exact Wavefront OBJ bytes", payload.contentEquals(recovered))
    }

    @Test
    fun salishDockContinuityAndGatewayReservationMatch() {
        val homeBiome = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.deterministicSectorBiome(0, 0)
        val southBiome = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.deterministicSectorBiome(0, 1)
        assertEquals(com.senvia.workspace.grove.GroveBiomeEnvironment.PNW_SANCTUARY_FOREST, homeBiome)
        assertEquals(com.senvia.workspace.grove.GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW, southBiome)
        assertTrue(
            "Home Grove must have an active South overgrowth gateway leading to Salish Estuary",
            com.senvia.workspace.grove.GroveOpenWorldGatewaysAndBorders.isGatewayActive(homeBiome, 2),
        )
        assertFalse(
            "Salish Estuary must reserve its South edge for the boat pier instead of a tunnel arch",
            com.senvia.workspace.grove.GroveOpenWorldGatewaysAndBorders.isGatewayActive(southBiome, 2),
        )
    }

    @Test
    fun orbitalSpaceSnapshotAlignsSunAndPreservesGalacticEclipticInclination() {
        val sx = 0.6f; val sy = 0.5f; val sz = 0.6245f
        val snap = com.senvia.workspace.sky.SenviaSkyEphemeris.orbitalSpaceSnapshot(1_766_892_000_000L, sx, sy, sz)
        val m = snap.worldFromJ2000
        // Orthonormality & proper rotation det = +1
        val det = m[0] * (m[4] * m[8] - m[5] * m[7]) -
            m[1] * (m[3] * m[8] - m[5] * m[6]) +
            m[2] * (m[3] * m[7] - m[4] * m[6])
        assertEquals("worldFromJ2000 must be a proper SO(3) rotation", 1.0, det, 1e-6)
        // Sun unit vector aligns with requested world vector
        val sl = kotlin.math.sqrt((sx * sx + sy * sy + sz * sz).toDouble())
        val dotSun = snap.sun.worldX * (sx / sl) + snap.sun.worldY * (sy / sl) + snap.sun.worldZ * (sz / sl)
        assertTrue("Sun vector must align with orbital world sun direction (dot=$dotSun)", dotSun > 0.9999)
        // Angle between J2000 North Galactic Pole and J2000 North Ecliptic Pole = ~60.2 deg
        val ngpEq = DoubleArray(3)
        val nepEq = DoubleArray(3)
        com.senvia.workspace.sky.SenviaSkyEphemeris.unitVector(192.85948, 27.12825, ngpEq)
        com.senvia.workspace.sky.SenviaSkyEphemeris.unitVector(270.0, 66.5607, nepEq)
        val ngpW = DoubleArray(3)
        val nepW = DoubleArray(3)
        com.senvia.workspace.sky.SenviaSkyEphemeris.mul(m, ngpEq[0], ngpEq[1], ngpEq[2], ngpW)
        com.senvia.workspace.sky.SenviaSkyEphemeris.mul(m, nepEq[0], nepEq[1], nepEq[2], nepW)
        val dotPoles = (ngpW[0] * nepW[0] + ngpW[1] * nepW[1] + ngpW[2] * nepW[2]).coerceIn(-1.0, 1.0)
        val inclDeg = Math.toDegrees(kotlin.math.acos(dotPoles))
        assertEquals("Galactic plane vs Ecliptic inclination must be ~60.2 deg", 60.2, inclDeg, 0.5)
    }

    @Test
    fun sunTrackingSolarWingBasisFacesSunAndIsOrthonormal() {
        val out9 = FloatArray(9)
        val samples = arrayOf(
            floatArrayOf(1.0f, 0.0f, 0.0f),
            floatArrayOf(0.5f, 0.4f, 0.77f),
            floatArrayOf(-0.8f, -0.35f, 0.48f),
            floatArrayOf(0.0f, 1.0f, 0.0f),
            floatArrayOf(0.0f, 0.0f, -1.0f),
        )
        for (s in samples) {
            com.senvia.workspace.render.computeSunTrackingSolarWingBasis(s[0], s[1], s[2], out9)
            val mx = out9[0]; val my = out9[1]; val mz = out9[2]
            val cx = out9[3]; val cy = out9[4]; val cz = out9[5]
            val sx = out9[6]; val sy = out9[7]; val sz = out9[8]
            val mLen = sqrt(mx * mx + my * my + mz * mz)
            val cLen = sqrt(cx * cx + cy * cy + cz * cz)
            val sLen = sqrt(sx * sx + sy * sy + sz * sz)
            assertEquals("Mast must be unit length", 1.0f, mLen, 1e-4f)
            assertEquals("Chord must be unit length", 1.0f, cLen, 1e-4f)
            assertEquals("Sun must be unit length", 1.0f, sLen, 1e-4f)
            assertEquals("Alpha-SARJ mast lies in X-Z plane", 0.0f, my, 1e-4f)
            val dotMC = mx * cx + my * cy + mz * cz
            assertEquals("Mast and chord must be orthogonal", 0.0f, dotMC, 1e-4f)
            val nx = my * cz - mz * cy
            val ny = mz * cx - mx * cz
            val nz = mx * cy - my * cx
            val dotNS = nx * sx + ny * sy + nz * sz
            assertTrue("Panel normal (M x C) must align directly with Sun vector (dot=$dotNS)", dotNS > 0.999f)
        }
    }

    @Test
    fun sentiaCoreSuspendTogglesGroveAndGlyphstreamPause() {
        val prevGrove = com.senvia.workspace.grove.GroveSimulationHub.backgroundSimPausedByCore
        val prevGs = com.senvia.workspace.glyphstream.GlyphstreamBus.livePaused
        try {
            com.senvia.workspace.grove.GroveSimulationHub.setSentiaCoreActive(false)
            assertTrue(com.senvia.workspace.grove.GroveSimulationHub.backgroundSimPausedByCore)
            assertTrue(com.senvia.workspace.glyphstream.GlyphstreamBus.livePaused)
            com.senvia.workspace.grove.GroveSimulationHub.setSentiaCoreActive(true)
            assertFalse(com.senvia.workspace.grove.GroveSimulationHub.backgroundSimPausedByCore)
            assertFalse(com.senvia.workspace.glyphstream.GlyphstreamBus.livePaused)
        } finally {
            com.senvia.workspace.grove.GroveSimulationHub.backgroundSimPausedByCore = prevGrove
            com.senvia.workspace.glyphstream.GlyphstreamBus.livePaused = prevGs
        }
    }

    @Test
    fun linuxMultiDistroReorgAndUnifiedIsoBuilderPresent() {
        val cwd = java.io.File(System.getProperty("user.dir") ?: ".")
        val repoRoot = listOf(cwd, cwd.parentFile, cwd.parentFile?.parentFile)
            .filterNotNull()
            .firstOrNull { java.io.File(it, "linux/os_builder/senvia_os_manifest.json").isFile }
            ?: throw AssertionError("Could not locate linux/os_builder/senvia_os_manifest.json from $cwd")
        assertFalse("Legacy rpi_edition directory must stay removed after rename to linux/", java.io.File(repoRoot, "rpi_edition").exists())
        assertTrue("Unified launcher script must exist", java.io.File(repoRoot, "linux/build_linux_distros.sh").isFile)
        assertTrue("Unified ISO/ZIP builder must exist", java.io.File(repoRoot, "linux/os_builder/build_all_isos_and_zip.py").isFile)
        val manifest = java.io.File(repoRoot, "linux/os_builder/senvia_os_manifest.json").readText(Charsets.UTF_8)
        assertTrue("Manifest must target version 1.8.1", manifest.contains("\"version\": \"1.8.1\""))
        for (tid in listOf("rpi-arm64", "macmini-lts-x64", "x86_64-l64-601", "x86-lhpup-503")) {
            assertTrue("Manifest missing Linux distro target: $tid", manifest.contains("\"$tid\""))
        }
    }

    @Test
    fun clusterMeshCidrGuardSignatureAndWeightedShardPlan() {
        assertTrue(com.senvia.workspace.net.SenviaClusterMeshEngine.isStrictLanOrLoopback("127.0.0.1:8105"))
        assertTrue(com.senvia.workspace.net.SenviaClusterMeshEngine.isStrictLanOrLoopback("192.168.1.42:8105"))
        assertTrue(com.senvia.workspace.net.SenviaClusterMeshEngine.isStrictLanOrLoopback("10.0.0.8:8105"))
        assertTrue(com.senvia.workspace.net.SenviaClusterMeshEngine.isStrictLanOrLoopback("172.16.4.9:8105"))
        assertFalse(com.senvia.workspace.net.SenviaClusterMeshEngine.isStrictLanOrLoopback("8.8.8.8:8105"))
        assertFalse(com.senvia.workspace.net.SenviaClusterMeshEngine.isStrictLanOrLoopback("172.32.0.1:8105"))

        val sig = com.senvia.workspace.net.SenviaClusterMeshEngine.computeEdgeV1Sig("senvia-edge-lan-v175", "GET:/api/cluster/node")
        assertEquals(64, sig.length)

        val mix = listOf(
            com.senvia.workspace.net.ClusterNodeInfo("macmini", "192.168.1.10:8105", "macmini-lts-x64", "x86_64", 4, 6144, 0.2f, 2f, true, "http://192.168.1.10:8080/v1", false),
            com.senvia.workspace.net.ClusterNodeInfo("rpi5", "192.168.1.11:8105", "rpi-arm64", "aarch64", 4, 3072, 0.4f, 4f, false, "", true),
            com.senvia.workspace.net.ClusterNodeInfo("l64", "192.168.1.12:8105", "x86_64-l64-601", "x86_64", 8, 8192, 0.3f, 3f, true, "http://192.168.1.12:8080/v1", false),
            com.senvia.workspace.net.ClusterNodeInfo("lhp503", "192.168.1.13:8105", "x86-lhpup-503", "i686", 2, 1024, 0.7f, 8f, false, "", false),
        )
        val plan9 = com.senvia.workspace.net.SenviaClusterMeshEngine.planWeightedShards(mix, 9)
        assertEquals(9, plan9.sumOf { it.shardIndices.size })
        val plan32 = com.senvia.workspace.net.SenviaClusterMeshEngine.planWeightedShards(mix, 32)
        assertEquals(32, plan32.sumOf { it.shardIndices.size })
        val l64Count = plan32.first { it.node.nodeId == "l64" }.shardIndices.size
        val legacyCount = plan32.first { it.node.nodeId == "lhp503" }.shardIndices.size
        assertTrue("Stronger x86_64 node must receive more shards than legacy i686 ($l64Count vs $legacyCount)", l64Count > legacyCount)
    }
}
