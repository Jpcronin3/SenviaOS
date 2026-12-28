package com.senvia.workspace

import com.senvia.workspace.audio.EngineEarMastersWalkthrough
import com.senvia.workspace.audio.EngineEarMidiEngine
import com.senvia.workspace.audio.SenviaMidiCodec
import com.senvia.workspace.audio.SynthVoiceDspState
import com.senvia.workspace.audio.primeVoiceWaveguide
import com.senvia.workspace.audio.renderSynthPresetSample
import com.senvia.workspace.grove.GroveCanonicalLibraryExpansion
import com.senvia.workspace.grove.GroveFirstPrinciplesEncyclopedia
import com.senvia.workspace.cad.CadSketchProcessMode
import com.senvia.workspace.cad.SenviaCadSketchAndLatheStudio
import com.senvia.workspace.grove.GroveDewAndTopographicRainEngine
import com.senvia.workspace.grove.SanctuaryStewardshipQuestEngine
import com.senvia.workspace.grove.StewardLanternLighting
import com.senvia.workspace.grove.StewardTraversalState
import com.senvia.workspace.render.SenviaAtmospherePalette
import com.senvia.workspace.render.SenviaFrustum3D
import com.senvia.workspace.sims.IssDockingMissionPhase
import com.senvia.workspace.sims.OrbitalIssSpaceEngine
import com.senvia.workspace.sims.SenviaFlightSimulatorEngine
import com.senvia.workspace.sims.ShuttleReentryPhase
import com.senvia.workspace.sims.SimLodPreset
import com.senvia.workspace.sims.SimPredictorMode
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
        assertEquals("r7_ethics_psych_aesop_talos_vanloon_glass_chem_backyard", GroveCanonicalLibraryExpansion.EXPANSION_META_REV)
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
        assertTrue("Manifest must target version 1.8.2", manifest.contains("\"version\": \"1.8.2\""))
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

    @Test
    fun midiDspCleanHeadroomWalkthroughAndMultiTrackRegisterSplit() {
        // 1) Masters of Music & 6-stage basic song walkthrough invariants
        assertEquals(5, EngineEarMastersWalkthrough.MASTERS_OF_MUSIC_STUDY.size)
        assertEquals(6, EngineEarMastersWalkthrough.WALKTHROUGH_STEPS.size)
        for (st in 0..5) {
            val msg = EngineEarMastersWalkthrough.applyWalkthroughStage(st, context = null, startPlayback = false)
            assertTrue("Walkthrough stage $st message should be non-blank", msg.isNotBlank())
        }
        assertEquals(0.0f, EngineEarMidiEngine.driveAmount, 1e-4f)
        assertEquals(0.0f, EngineEarMidiEngine.phaserAmount, 1e-4f)
        assertEquals(0.0f, EngineEarMidiEngine.flangerAmount, 1e-4f)
        assertEquals(EngineEarMidiEngine.SynthChordVoicing.OPEN_FIFTH, EngineEarMidiEngine.synthLayerVoicing[1])
        val bassNotes = EngineEarMidiEngine.synthLayerNotes[0].filter { it >= 12 }
        val keyNotes = EngineEarMidiEngine.synthLayerNotes[1].filter { it >= 12 }
        val leadNotes = EngineEarMidiEngine.synthLayerNotes[2].filter { it >= 12 }
        assertTrue("Bass register must stay <= 48 (got $bassNotes)", bassNotes.isNotEmpty() && bassNotes.all { it <= 48 })
        assertTrue("Keys register must stay in 50..67 (got $keyNotes)", keyNotes.isNotEmpty() && keyNotes.all { it in 50..67 })
        assertTrue("Lead register must stay >= 69 (got $leadNotes)", leadNotes.isNotEmpty() && leadNotes.all { it >= 69 })
        // Verify no intra-track overlapping step gates on Stage 5
        for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
            for (p in 0 until EngineEarMidiEngine.NUM_PAGES) {
                val pOff = p * EngineEarMidiEngine.STEPS_PER_PAGE
                var busyUntil = -1
                for (s in 0 until EngineEarMidiEngine.STEPS_PER_PAGE) {
                    val g = pOff + s
                    if (EngineEarMidiEngine.synthLayerNotes[l][g] >= 12) {
                        assertTrue("Layer $l page $p step $s overlaps prior note ending at $busyUntil", s >= busyUntil)
                        busyUntil = s + EngineEarMidiEngine.synthLayerStepGates[l][g]
                    }
                }
            }
        }
        // Verify step-edit tie trimming prevents future overlaps
        EngineEarMidiEngine.activeSynthLayer = 0
        EngineEarMidiEngine.setSynthStepNote(0, 36, 4)
        EngineEarMidiEngine.setSynthStepNote(2, 43, 2)
        assertEquals("Upstream gate must trim to 2 when note placed at step 2", 2, EngineEarMidiEngine.synthLayerStepGates[0][0])
        assertEquals("Step 3 covered by step 2 hold must stay cleared", -1, EngineEarMidiEngine.synthLayerNotes[0][3])
        // Reset back to clean quiet slate
        EngineEarMastersWalkthrough.applyWalkthroughStage(0, context = null, startPlayback = false)

        // 2) Render continuous-phase presets with zero NaN/Inf and bounded amplitude
        val presetsToAudit = listOf(
            EngineEarMidiEngine.InstrumentPreset.KOSHI_BELL,
            EngineEarMidiEngine.InstrumentPreset.CRYSTAL_BELL,
            EngineEarMidiEngine.InstrumentPreset.DRAWBAR_ORGAN,
            EngineEarMidiEngine.InstrumentPreset.PLUCK_HARP,
            EngineEarMidiEngine.InstrumentPreset.GRAND_PIANO,
            EngineEarMidiEngine.InstrumentPreset.TINE_EPIANO,
            EngineEarMidiEngine.InstrumentPreset.DEEP_SUB_BASS,
        )
        with(EngineEarMidiEngine) {
            for (preset in presetsToAudit) {
                val st = SynthVoiceDspState()
                primeVoiceWaveguide(st, 261.63, 0.5f, preset)
                var maxAbs = 0f
                for (i in 0 until 2048) {
                    val s = renderSynthPresetSample(
                        st = st,
                        inst = preset,
                        voicing = EngineEarMidiEngine.SynthChordVoicing.MONO,
                        midiNote = 60,
                        gateOn = i < 1200,
                        fx = 0.5f,
                        fy = 0.5f,
                        bypassFormant = false,
                        noise = 0f,
                        svf1 = 0.08f,
                        svf2 = 0.22f,
                        svf3 = 0.36f,
                        qDamp = 0.095f,
                    )
                    assertTrue("Preset ${preset.name} produced non-finite sample", s.isFinite())
                    val a = kotlin.math.abs(s)
                    if (a > maxAbs) maxAbs = a
                }
                assertTrue("Preset ${preset.name} exceeded safe peak bound ($maxAbs)", maxAbs < 2.0f)
            }
        }

        // 3) Synthetic 3-MTrk SMF Type-1 file where all 3 tracks share channel 0 -> must register-split to L0/L1/L2!
        fun makeSingleCh0Track(midiNote: Int, program: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            out.write(byteArrayOf(0x00, 0xC0.toByte(), program.toByte())) // Program change ch 0
            out.write(byteArrayOf(0x00, 0x90.toByte(), midiNote.toByte(), 96)) // Note On @ tick 0
            out.write(byteArrayOf(0x83.toByte(), 0x60, 0x80.toByte(), midiNote.toByte(), 0)) // Note Off @ tick 480 (1 beat)
            out.write(byteArrayOf(0x00, 0xFF.toByte(), 0x2F, 0x00)) // End of track
            val body = out.toByteArray()
            val len = body.size
            val trk = java.io.ByteArrayOutputStream(8 + len)
            trk.write("MTrk".toByteArray(Charsets.US_ASCII))
            trk.write(byteArrayOf(((len ushr 24) and 0xFF).toByte(), ((len ushr 16) and 0xFF).toByte(), ((len ushr 8) and 0xFF).toByte(), (len and 0xFF).toByte()))
            trk.write(body)
            return trk.toByteArray()
        }
        val smfOut = java.io.ByteArrayOutputStream()
        smfOut.write("MThd".toByteArray(Charsets.US_ASCII))
        smfOut.write(byteArrayOf(0, 0, 0, 6, 0, 1, 0, 3, 0x01, 0xE0.toByte())) // Type 1, 3 tracks, 480 PPQ
        smfOut.write(makeSingleCh0Track(76, 0))  // High melody placed FIRST in file
        smfOut.write(makeSingleCh0Track(36, 38)) // Bass placed SECOND
        smfOut.write(makeSingleCh0Track(60, 4))  // Mid chords placed THIRD
        val decoded = SenviaMidiCodec.decode(smfOut.toByteArray())
        assertTrue("SMF Type-1 3-track file must decode", decoded != null)
        assertEquals("Lowest pitch stream must route to V1 BASS (Layer 0)", 36, decoded!!.synthLayerNotes[0][0])
        assertEquals("Middle pitch stream must route to V2 KEYS (Layer 1)", 60, decoded.synthLayerNotes[1][0])
        assertEquals("Highest pitch stream must route to V3 LEAD (Layer 2)", 76, decoded.synthLayerNotes[2][0])
    }

    @Test
    fun flightSimDeIcerCoolsInBlizzardAccumulatesAndShedsWingIce() {
        val eng = SenviaFlightSimulatorEngine()
        eng.resetFlightScenario("CLIMB_THROUGH_CLOUDS")
        eng.weatherPreset = SenviaFlightSimulatorEngine.FlightWeatherPreset.BLIZZARD_STORM
        assertFalse("Wing de-icer must default OFF", eng.wingDeIceEnabled)

        repeat(45) {
            Thread.sleep(22L)
            eng.stepFrame(SimLodPreset.LOD_MEDIUM, SimPredictorMode.LOCKED_EVERY_FRAME)
        }
        assertTrue("Blizzard air mass must drop OAT below freezing (got ${eng.outsideAirTempC})", eng.outsideAirTempC < 0f)
        val peakIce = eng.wingIceAccum01
        assertTrue("Freezing blizzard must accumulate wing ice (got $peakIce)", peakIce > 0.003f)
        assertTrue("Freezing blizzard must accumulate canopy frost (got ${eng.canopyFrost01})", eng.canopyFrost01 > 0f)

        val enabled = eng.toggleWingDeIce()
        assertTrue("toggleWingDeIce must enable de-icer", enabled && eng.wingDeIceEnabled)
        repeat(25) {
            Thread.sleep(22L)
            eng.stepFrame(SimLodPreset.LOD_MEDIUM, SimPredictorMode.LOCKED_EVERY_FRAME)
        }
        assertTrue("Active de-icer must reduce wing ice (before=$peakIce after=${eng.wingIceAccum01})", eng.wingIceAccum01 < peakIce)
        assertTrue("Active de-icer boot pulse must remain in [0, 1]", eng.deIceBootPulse01 in 0f..1f)
    }

    @Test
    fun lanternFuelStateMachineAndDewAspectAxesStayConsistent() {
        val st = StewardTraversalState()
        val prevEquipped = SanctuaryStewardshipQuestEngine.hasBrassLantern
        try {
            // 1) Turning on without alcove pickup must NOT disagree with state (stepFuelAndSyncState keeps UNLIT_STANDBY)
            SanctuaryStewardshipQuestEngine.hasBrassLantern = false
            st.lanternLit = true
            StewardLanternLighting.refillFuel(0.85f)
            StewardLanternLighting.stepFuelAndSyncState(st, hasEquippedLantern = false, dtSec = 0f, simTimeSec = 1f)
            assertFalse("Un-equipped lantern must stay off", StewardLanternLighting.lanternEnabled)
            assertEquals(StewardLanternLighting.LanternState.UNLIT_STANDBY, StewardLanternLighting.state)
            assertTrue("Chip label must match unlit state", StewardLanternLighting.chipLabel().startsWith("🏮 Off"))

            // 2) Equipped lit lantern burns fuel -> enters LOW_FUEL_FLICKER -> extinguishes cleanly at EMPTY_NEEDS_FUEL
            SanctuaryStewardshipQuestEngine.hasBrassLantern = true
            st.lanternLit = true
            StewardLanternLighting.fuelLevel01 = 0.50f
            StewardLanternLighting.stepFuelAndSyncState(st, hasEquippedLantern = true, dtSec = 10f, simTimeSec = 2f)
            assertTrue("Lit lantern with fuel must be enabled", StewardLanternLighting.lanternEnabled)
            assertEquals(StewardLanternLighting.LanternState.LIT_STEADY, StewardLanternLighting.state)
            assertTrue("Fuel must decrease while lit", StewardLanternLighting.fuelLevel01 < 0.50f)

            StewardLanternLighting.fuelLevel01 = 0.10f
            StewardLanternLighting.stepFuelAndSyncState(st, hasEquippedLantern = true, dtSec = 0.1f, simTimeSec = 3f)
            assertEquals(StewardLanternLighting.LanternState.LOW_FUEL_FLICKER, StewardLanternLighting.state)
            assertTrue("Low fuel label must say Low", StewardLanternLighting.chipLabel().startsWith("🏮 Low"))

            StewardLanternLighting.stepFuelAndSyncState(st, hasEquippedLantern = true, dtSec = 60f, simTimeSec = 4f)
            assertFalse("Empty lantern must extinguish", StewardLanternLighting.lanternEnabled)
            assertFalse("Steward flag must sync off when fuel empty", st.lanternLit)
            assertEquals(StewardLanternLighting.LanternState.EMPTY_NEEDS_FUEL, StewardLanternLighting.state)
            assertTrue("Empty chip must invite refill", StewardLanternLighting.chipLabel().contains("Refill"))

            StewardLanternLighting.refillFuel(1.0f)
            assertEquals(1.0f, StewardLanternLighting.fuelLevel01, 1e-4f)
            assertEquals(StewardLanternLighting.LanternState.UNLIT_STANDBY, StewardLanternLighting.state)
        } finally {
            SanctuaryStewardshipQuestEngine.hasBrassLantern = prevEquipped
            StewardLanternLighting.fuelLevel01 = 0.85f
            StewardLanternLighting.lanternEnabled = false
            StewardLanternLighting.state = StewardLanternLighting.LanternState.UNLIT_STANDBY
        }

        // 3) Small dew drops are circular; larger dew drops elongate smoothly into vertical ovals
        val smallAxes = FloatArray(2)
        val largeAxes = FloatArray(2)
        GroveDewAndTopographicRainEngine.dewAspectAxes(0.25f, 10f, smallAxes)
        GroveDewAndTopographicRainEngine.dewAspectAxes(1.15f, 10f, largeAxes)
        assertEquals("Small droplet must be circular rx==ry", smallAxes[0], smallAxes[1], 1e-4f)
        assertTrue("Larger droplet must elongate into an oval (ry > rx)", largeAxes[1] > largeAxes[0] * 1.2f)
    }

    @Test
    fun cadSketchStudioBuildsLatheExtrudeAndSweptTubeMeshes() {
        val vesselProfile = listOf(
            0.0f to -0.8f,
            0.28f to -0.78f,
            0.18f to -0.5f,
            0.46f to 0.0f,
            0.24f to 0.55f,
            0.34f to 0.78f,
            0.0f to 0.78f,
        )
        val lathe = SenviaCadSketchAndLatheStudio.buildLatheMesh("Test_Vessel", vesselProfile, radialSegments = 24, smoothIterations = 1)
        assertTrue("Lathe mesh must have >100 tris (got ${lathe.triangleCount})", lathe.triangleCount > 100)
        assertTrue("Lathe vertices must be finite", lathe.verticesXYZ.all { it.isFinite() })

        // Concave L-shape contour checks ear-clipping triangulation
        val lShape = listOf(
            -0.6f to -0.6f,
            0.6f to -0.6f,
            0.6f to -0.1f,
            -0.1f to -0.1f,
            -0.1f to 0.6f,
            -0.6f to 0.6f,
        )
        val extruded = SenviaCadSketchAndLatheStudio.buildExtrudedContourMesh("Test_L_Bracket", lShape, depthNorm = 0.25f, bevelNorm = 0.03f)
        assertTrue("Extruded contour must have >=40 tris (got ${extruded.triangleCount})", extruded.triangleCount >= 40)

        val arch = listOf(
            -0.5f to 0.0f,
            -0.35f to 0.5f,
            0.0f to 0.7f,
            0.35f to 0.5f,
            0.5f to 0.0f,
        )
        val tube = SenviaCadSketchAndLatheStudio.buildSweptTubeMesh("Test_Handle", arch, tubeRadiusNorm = 0.05f, ringSides = 12, smoothIterations = 1)
        assertTrue("Swept tube must have >=120 tris (got ${tube.triangleCount})", tube.triangleCount >= 120)
        val viaDispatch = SenviaCadSketchAndLatheStudio.buildSketchLayerMesh(
            "Dispatch_Test",
            CadSketchProcessMode.TUBE_PATH_SWEEP,
            arch,
            smoothIterations = 1,
            normalize = true,
        )
        assertEquals(tube.triangleCount, viaDispatch.triangleCount)
    }

    @Test
    fun multibandFrequencyLimiterLimitsHeavyBassWhilePreservingMid() {
        val bassState = com.senvia.workspace.audio.MultibandFrequencyLimiterState()
        var bassMaxAbs = 0f
        for (i in 0 until 8820) { // 200ms @ 44.1kHz
            val x = (1.2 * kotlin.math.sin(2.0 * kotlin.math.PI * 65.0 * i / 44100.0)).toFloat()
            val y = com.senvia.workspace.audio.stepMultibandFrequencyLimiter(bassState, x, 0.52f, 44100)
            if (i > 4410) {
                val ay = kotlin.math.abs(y)
                if (ay > bassMaxAbs) bassMaxAbs = ay
            }
        }
        assertTrue("Heavy 65 Hz bass must be limited below 0.31f (got $bassMaxAbs)", bassMaxAbs < 0.31f)
        assertTrue("Low-band GR dB must engage > 2 dB (got ${bassState.lowGrDb})", bassState.lowGrDb > 2.0f)

        val midState = com.senvia.workspace.audio.MultibandFrequencyLimiterState()
        var midMaxAbs = 0f
        for (i in 0 until 4410) {
            val x = (0.25 * kotlin.math.sin(2.0 * kotlin.math.PI * 1200.0 * i / 44100.0)).toFloat()
            val y = com.senvia.workspace.audio.stepMultibandFrequencyLimiter(midState, x, 0.52f, 44100)
            if (i > 1000) {
                val ay = kotlin.math.abs(y)
                if (ay > midMaxAbs) midMaxAbs = ay
            }
        }
        assertTrue("Clean 1.2 kHz mid must stay uncrushed (midGrDb=${midState.midGrDb}, peak=$midMaxAbs)", midState.midGrDb < 0.2f && midMaxAbs > 0.18f)
    }

    @Test
    fun cadMastersDigitizerAndTextureSuiteWorkPureKotlin() {
        // 1) CAD Masters 6-stage walkthrough builds valid meshes
        assertEquals(6, com.senvia.workspace.cad.SenviaCadMastersAndViewpoints.STAGES.size)
        for (st in com.senvia.workspace.cad.SenviaCadMastersAndViewpoints.STAGES) {
            val m = st.buildMesh()
            assertTrue("${st.masterTitle} must have triangles", m.triangleCount >= 12)
            assertTrue("${st.masterTitle} verts must be finite", m.verticesXYZ.all { it.isFinite() })
        }

        // 2) Geometric digitizer: RDP simplification, circle recognition, contour trace & bas-relief
        val linePts = (0..10).map { it * 0.1f to 0.2f }
        val rdpLine = com.senvia.workspace.cad.CadGeometricDigitizer.simplifyRdp(linePts, 0.01f)
        assertEquals(2, rdpLine.size)

        val circlePts = (0..24).map { k ->
            val a = (k * 2.0 * kotlin.math.PI / 24.0).toFloat()
            (0.5f + kotlin.math.cos(a) * 0.3f) to (0.5f + kotlin.math.sin(a) * 0.3f)
        }
        val rec = com.senvia.workspace.cad.CadGeometricDigitizer.recognizeAndRegularizePrimitive(circlePts)
        assertEquals("CIRCLE", rec.primitiveKind)

        val doc = com.senvia.workspace.cad.CadArtStudioDocument(size = 64)
        doc.generateProceduralTexture(com.senvia.workspace.cad.CadTexGenPreset.CEDAR_WOOD)
        doc.applyFilter(com.senvia.workspace.cad.CadImageFilterKind.EMBOSS_NORMAL)
        val relief = com.senvia.workspace.cad.CadGeometricDigitizer.buildBasReliefMesh("Test_Relief", doc.compositePixels(), 64, 64, grid = 16)
        assertTrue("Bas-relief mesh must have >400 tris (got ${relief.triangleCount})", relief.triangleCount > 400)

        val mask = IntArray(32 * 32)
        for (y in 8..24) for (x in 10..22) mask[y * 32 + x] = 0xFFFFFFFF.toInt()
        val contour = com.senvia.workspace.cad.CadGeometricDigitizer.traceBitmapSilhouetteContour(mask, 32, 32, maxPts = 24)
        assertEquals(24, contour.size)
    }

    @Test
    fun clusterDeterministicIpAndRfc1002NetbiosRoundTrip() {
        val net = com.senvia.workspace.net.SenviaClusterNetworkAndNas
        assertEquals("MASTER_NAS_COORDINATOR", net.interpretDeterministicIp("192.168.1.12").roleCode)
        assertEquals("DESKTOP_CAD_WORKSTATION", net.interpretDeterministicIp("192.168.1.24").roleCode)
        assertEquals("EDGE_GPIO_ROBOTICS", net.interpretDeterministicIp("192.168.1.33").roleCode)
        assertEquals("LEGACY_COMPANION", net.interpretDeterministicIp("192.168.1.44").roleCode)
        assertEquals("MOBILE_SENTIA_STYLUS", net.interpretDeterministicIp("192.168.1.55").roleCode)
        assertEquals("192.168.1.50", net.recommendDeterministicIp("android-arm64"))
        assertEquals(49, net.deterministicSubnetCandidates("192.168.1.50").size)

        val enc = net.encodeRfc1002Name("SENVIA-CLUSTER", 0x20)
        assertEquals(32, enc.size)
        assertEquals("SENVIA-CLUSTER" to 0x20, net.decodeRfc1002Name(enc))

        val q = net.buildNbnsQuery("SENVIA-CLUSTER", 0x5E7A)
        assertEquals(50, q.size)
    }

    @Test
    fun fastLutDspMeetsRealTimeBudgetAndRimshotHasNoAliasing() {
        val sr = 44100
        val vst = com.senvia.workspace.audio.SynthVoiceDspState()
        val dst = com.senvia.workspace.audio.DrumSynthState()
        val rev = com.senvia.workspace.audio.SchroederReverbState()
        val lim = com.senvia.workspace.audio.MultibandFrequencyLimiterState()
        val dEnv = FloatArray(8)
        val dPitch = FloatArray(8)
        val dVel = FloatArray(8) { 0.85f }
        dEnv[0] = 1f; dPitch[0] = 1f; dEnv[4] = 1f; dEnv[5] = 1f

        val t0 = System.nanoTime()
        var rimMaxDelta = 0f
        var prevRim = 0f
        var rimPeak = 0f
        for (i in 0 until sr) {
            if (i % 11025 == 0) { dEnv[0] = 1f; dPitch[0] = 1f }
            if (i == 0) dEnv[5] = 1f
            val synth = with(EngineEarMidiEngine) {
                renderSynthPresetSample(
                    st = vst,
                    inst = EngineEarMidiEngine.InstrumentPreset.TINE_EPIANO,
                    voicing = EngineEarMidiEngine.SynthChordVoicing.OPEN_FIFTH,
                    midiNote = 60,
                    gateOn = (i % 22050) < 12000,
                    fx = 0.35f,
                    fy = 0.50f,
                    bypassFormant = false,
                    noise = 0f,
                    svf1 = 0.08f,
                    svf2 = 0.22f,
                    svf3 = 0.36f,
                    qDamp = 0.095f,
                )
            }
            val drums = com.senvia.workspace.audio.renderDrumKitSample(
                st = dst,
                kit = EngineEarMidiEngine.DrumKitPreset.KIT_STUDIO,
                drumEnv = dEnv,
                drumPitchEnv = dPitch,
                drumVel = dVel,
                noise = ((i * 1103515245 + 12345) ushr 16 and 0x7FFF) / 16384f - 1f,
                sampleRate = sr,
            )
            val limS = com.senvia.workspace.audio.stepMultibandFrequencyLimiter(lim, synth * 0.5f + drums * 0.5f, 0.52f, sr)
            com.senvia.workspace.audio.stepSchroederStereoReverb(rev, limS, limS, 0.06f)
            assertTrue("Non-finite DSP sample @ $i", rev.outL.isFinite() && rev.outR.isFinite())
        }
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        assertTrue("1s Fast-LUT DSP render must complete in < 250ms on JVM (took ${elapsedMs}ms)", elapsedMs < 250.0)

        // Isolate KIT_STUDIO Rimshot voice to verify continuous phase (no 413 kHz Nyquist toggle!)
        val rimSt = com.senvia.workspace.audio.DrumSynthState()
        val rEnv = FloatArray(8); val rPitch = FloatArray(8); val rVel = FloatArray(8) { 1f }
        rEnv[5] = 1f
        for (i in 0 until 2000) {
            val s = com.senvia.workspace.audio.renderDrumKitSample(
                rimSt, EngineEarMidiEngine.DrumKitPreset.KIT_STUDIO, rEnv, rPitch, rVel, 0f, sr,
            )
            assertTrue("Rimshot must be finite", s.isFinite())
            if (i > 0) {
                val d = kotlin.math.abs(s - prevRim)
                if (d > rimMaxDelta) rimMaxDelta = d
            }
            val a = kotlin.math.abs(s)
            if (a > rimPeak) rimPeak = a
            prevRim = s
        }
        assertTrue("Rimshot must be audible (peak=$rimPeak)", rimPeak > 0.1f)
        assertTrue("Rimshot adjacent sample delta must stay smooth (< 0.25f, got $rimMaxDelta)", rimMaxDelta < 0.25f)
    }

    @Test
    fun instrumentPackManagerBakesParsesAndRendersSampledSf2() {
        val mgr = com.senvia.workspace.audio.SenviaInstrumentPackManager
        try {
            val bank = mgr.bakeOfflineStudioPack(null)
            assertTrue("Offline SF2 pack must contain >= 6 presets (got ${bank.presetCount})", bank.presetCount >= 6)
            assertTrue("Offline SF2 pack must contain >= 8 samples (got ${bank.sampleCount})", bank.sampleCount >= 8)
            assertTrue("Offline SF2 PCM must be non-empty", bank.pcm16.size > 10000)

            mgr.activateBank(bank, null)
            assertTrue("Active sample pack flag must be true", mgr.hasActiveSamplePack())

            val vst = com.senvia.workspace.audio.SynthVoiceDspState()
            val pianoPeak = with(EngineEarMidiEngine) {
                var pk = 0f
                for (i in 0 until 2000) {
                    val s = renderSynthPresetSample(
                        st = vst,
                        inst = EngineEarMidiEngine.InstrumentPreset.GRAND_PIANO,
                        voicing = EngineEarMidiEngine.SynthChordVoicing.MONO,
                        midiNote = 60,
                        gateOn = true,
                        fx = 0.35f,
                        fy = 0.50f,
                        bypassFormant = false,
                        noise = 0f,
                        svf1 = 0.08f,
                        svf2 = 0.22f,
                        svf3 = 0.36f,
                        qDamp = 0.095f,
                    )
                    assertTrue("Sampled piano sample must be finite", s.isFinite())
                    val a = kotlin.math.abs(s)
                    if (a > pk) pk = a
                }
                pk
            }
            assertTrue("Sampled SF2 piano must produce audible output (peak=$pianoPeak)", pianoPeak > 0.05f)

            val padSt = com.senvia.workspace.audio.SynthVoiceDspState()
            var padPeak = 0f
            for (i in 0 until 26000) { // Cross loop boundary on 1s pad sample
                val s = mgr.renderSampledInstrumentVoice(
                    padSt, EngineEarMidiEngine.InstrumentPreset.WARM_PAD, EngineEarMidiEngine.SynthChordVoicing.MONO, 60,
                    ampEnv = 1.0f, declickGain = 1.0f, outSampleRate = 44100,
                ) ?: error("Expected active SF2 WARM_PAD sample")
                assertTrue("Sampled pad sample must be finite", s.isFinite())
                val a = kotlin.math.abs(s)
                if (a > padPeak) padPeak = a
            }
            assertTrue("Looped SF2 pad must remain audible past loop end (peak=$padPeak)", padPeak > 0.05f)

            mgr.triggerSampledDrumVoice(0, 1.0f, EngineEarMidiEngine.DrumKitPreset.KIT_STUDIO)
            mgr.triggerSampledDrumVoice(5, 1.0f, EngineEarMidiEngine.DrumKitPreset.KIT_STUDIO)
            var drumPeak = 0f
            for (i in 0 until 1000) {
                val ds = mgr.renderSampledDrumsMix() ?: error("Expected active SF2 drum mix")
                assertTrue("Sampled drum mix must be finite", ds.isFinite())
                val a = kotlin.math.abs(ds)
                if (a > drumPeak) drumPeak = a
            }
            assertTrue("Sampled SF2 drums must produce audible output (peak=$drumPeak)", drumPeak > 0.05f)
        } finally {
            mgr.activateBuiltinSynth(null)
        }
    }

    @Test
    fun sub480pDisplaysAndNonAssumingCellRobotSelfDiscovery() {
        val robot = com.senvia.workspace.hardware.SenviaEmbeddedDisplaysAndCellRobot
        val profiles = com.senvia.workspace.hardware.SenviaEmbeddedDisplaysAndCellRobot.EmbeddedDisplayProfile.values()
        assertEquals("Must expose 9 sub-480p embedded/Arduino display profiles", 9, profiles.size)
        assertTrue(profiles.all { it.widthPx <= 480 && it.heightPx <= 320 })

        val pages = robot.renderExpressiveOled128x64Pages(
            com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.AsciiExpressionState.CURIOUS,
            "SENVIA CELLBOT",
            "SAFE:NO-ASSUME",
        )
        assertEquals("SSD1306 128x64 GDDRAM must be exactly 1024 bytes", 1024, pages.size)
        assertTrue("SSD1306 frame must contain lit pixels", pages.any { it != 0.toByte() })

        val header = robot.exportSsd1306ProgmemHeader("test_face", pages)
        assertTrue("PROGMEM header must declare uint8_t test_face[1024]", header.contains("test_face[1024]"))

        val ino = robot.generateSafeArduinoReflexFirmwareIno(
            com.senvia.workspace.hardware.SenviaEmbeddedDisplaysAndCellRobot.CellPhoneRobotManifest(),
        )
        assertTrue("Arduino reflex sketch must boot pins high-Z INPUT", ino.contains("pinMode(reservedPins[i], INPUT)"))
        assertTrue("Arduino reflex sketch must enforce 250ms deadman watchdog", ino.contains("DEADMAN_MS = 250UL"))
        assertTrue("Arduino reflex sketch must guard bumper & cliff E-stop", ino.contains("PIN_CLIFF_SENSE"))

        val triad = robot.evaluateEpistemicSelfDiscovery(null, null)
        assertEquals(
            "Unverified robot actuation must abstain",
            com.senvia.workspace.hardware.SenviaEmbeddedDisplaysAndCellRobot.EpistemicCertaintyTier.UNDETERMINED_ABSTAIN,
            triad.actuationStatusTier,
        )
        assertTrue("Must explicitly list refused assumptions", triad.refusedAssumptions.size >= 2)
        assertTrue("Who Am I must contain verified host facts", triad.whoAmI.isNotEmpty())
        assertTrue("Where Am I must abstain on unverified physical pose", triad.whereAmI.any { it.tier == com.senvia.workspace.hardware.SenviaEmbeddedDisplaysAndCellRobot.EpistemicCertaintyTier.UNDETERMINED_ABSTAIN })
    }

    @Test
    fun foundationalLibraryPredicateTimelinesAndCompositeContexts() {
        val lib = com.senvia.workspace.grove.GroveCanonicalLibraryExpansion
        val requiredIds = listOf(
            "fable.aesop_canon",
            "oral.talos_and_world_traditions",
            "phil.ethics_fundamentals",
            "psych.principles_cognition",
            "hist.story_of_mankind_vanloon",
            "mat.five_thousand_years_glass",
            "chem.short_history_chemistry",
            "eco.in_your_own_backyard",
        )
        val present = lib.EXPANDED_WORKS.map { it.workId }.toSet()
        for (id in requiredIds) {
            assertTrue("Missing foundational work seed: $id", id in present)
        }
        assertEquals(72, com.senvia.workspace.grove.GroveFirstPrinciplesEncyclopedia.FOUNDATIONAL_AXIOMS.size)
        val pgSlugs = com.senvia.workspace.grove.GrovePublicDomainFullWorkCatalog.WORKS.map { it.slug }.toSet()
        assertTrue("aesop_fables_pg21" in pgSlugs && "van_loon_story_of_mankind_pg754" in pgSlugs && "boyle_sceptical_chymist_pg22914" in pgSlugs)

        val tl = com.senvia.workspace.grove.GrovePredicateTimelinesAndFoundations
        assertTrue("Must have >= 24 predicate timeline entries", tl.PREDICATE_TIMELINES.size >= 24)
        for (e in tl.PREDICATE_TIMELINES) {
            assertTrue("Timeline entry ${e.id} must be cross-referenced with >=2 witnesses and an independent non-OER source", e.isProperlyCrossReferenced())
        }
        val talos = tl.COMPOSITE_CONCEPTS.firstOrNull { it.conceptId == "talos_talus" }
        assertTrue("talos_talus composite concept must exist", talos != null)
        assertTrue("talos_talus must span >= 3 contexts", talos!!.frames.size >= 3)
        assertTrue("Timeline query for 'glass' must return hits", tl.queryPredicateTimelines("glass").size >= 4)
        assertTrue("Timeline query for 'aesop' must return hits", tl.queryPredicateTimelines("aesop").isNotEmpty())
    }

    @Test
    fun cab01AuditsUpdatedCadDrawingsLatheAndDigitizerPipeline() {
        val vesselProfile = listOf(
            0f to -0.78f,
            0.28f to -0.76f,
            0.42f to -0.45f,
            0.40f to -0.08f,
            0.18f to 0.25f,
            0.14f to 0.55f,
            0.22f to 0.72f,
            0f to 0.72f,
        )
        val mesh = SenviaCadSketchAndLatheStudio.buildLatheMesh("Glass_Alembic", vesselProfile, radialSegments = 24, smoothIterations = 1)
        val bridge = com.senvia.workspace.cad.SenviaCadCab01PipelineBridge
        val latheAudit = bridge.auditMeshAndDrawings(
            context = null,
            mesh = mesh,
            scaleMeters = 0.28f,
            shellFill01 = 0.24f,
            origin = com.senvia.workspace.cad.SenviaCadCab01PipelineBridge.CadDrawingOrigin.SKETCH_LATHE_EXTRUDE_SWEEP,
        )
        assertTrue("CAB-01 SI gates must pass for lathed alembic", latheAudit.cab01Passed)
        assertTrue("Lathed alembic must report positive 4-view mm dimensions", latheAudit.frontMmXY.first > 50 && latheAudit.frontMmXY.second > 100)
        assertTrue("Lathe blueprint title block must contain CAB-01 header", latheAudit.formatBlueprintTitleBlock().contains("CAB-01 ISO DRAWING"))

        val digitAudit = bridge.auditMeshAndDrawings(
            context = null,
            mesh = mesh,
            scaleMeters = 0.28f,
            shellFill01 = 0.24f,
            origin = com.senvia.workspace.cad.SenviaCadCab01PipelineBridge.CadDrawingOrigin.RASTER_DIGITIZED_CONTOUR,
        )
        assertTrue(
            "Raster digitized contour must carry higher measurement uncertainty than analytic lathe",
            digitAudit.uncertainty.uMeasurement > latheAudit.uncertainty.uMeasurement,
        )
        assertTrue("Raster digitized contour must emit scale-confirmation warning", digitAudit.warnings.any { it.contains("unverified", ignoreCase = true) })
    }

    @Test
    fun sentiaInstructableBackendAndCreativeSynthesisTools() {
        val pipe = com.senvia.workspace.webui.SentiaEngineeringToolPipeline
        val directive = pipe.toolCallingSystemPromptDirective()
        val requiredTools = listOf(
            "system_navigate_or_command",
            "epistemic_self_discover",
            "library_query_predicate_timeline",
            "cad_sketch_profile_to_3d",
            "cad_audit_active_drawing",
            "creative_compose_expression",
        )
        for (t in requiredTools) {
            assertTrue("System directive must instruct Sentia on tool '$t'", directive.contains(t))
        }
        val promptBlock = com.senvia.workspace.webui.SentiaNavigableBackendAndCreativity.buildInstructableBackendPromptBlock(
            object : android.content.ContextWrapper(null) { override fun getApplicationContext() = this },
        )
        assertTrue("Prompt block must include CREATIVE_SYNTHESIS label rule", promptBlock.contains("CREATIVE_SYNTHESIS"))
        assertTrue("Prompt block must include UNDETERMINED_ABSTAIN rule", promptBlock.contains("UNDETERMINED_ABSTAIN"))

        val routes = com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.CANONICAL_ROUTES.map { it.first }.toSet()
        assertTrue("QuickNav must expose 'timelines' and 'robot'", "timelines" in routes && "robot" in routes)

        assertTrue("shouldInjectEngineeringTools must trigger on 'Who am I'", pipe.shouldInjectEngineeringTools("Who am I and what could I do safely?"))
        assertTrue("shouldInjectEngineeringTools must trigger on 'Talos'", pipe.shouldInjectEngineeringTools("Tell me the Talos predicate timeline"))

        // Verify source-level registration in SentiaEngineeringToolsAndDispatch.kt & SentiaNavigableBackendAndCreativity.kt
        // (org.json.JSONObject is stubbed on host JVM tests; live JSON execution is verified on device via ADB.)
        val dispatchSrc = java.io.File("src/main/java/com/senvia/workspace/webui/SentiaEngineeringToolsAndDispatch.kt").readText()
        val creativeSrc = java.io.File("src/main/java/com/senvia/workspace/webui/SentiaNavigableBackendAndCreativity.kt").readText()
        for (t in requiredTools) {
            assertTrue("executeToolCall must dispatch '$t'", dispatchSrc.contains("\"$t\" ->"))
            assertTrue("appendNewToolSchemas must declare '$t'", creativeSrc.contains(".put(\"name\", \"$t\")"))
        }
        val digest = com.senvia.workspace.grove.GrovePredicateTimelinesAndFoundations.formatCompactDigest("talos")
        assertTrue("Talos digest must include predicate timeline & composite frame", digest.contains("Talos") && digest.contains("COMPOSITE CONTEXT FRAMES"))
    }

    @Test
    fun vdjMediaFormatCatalogProbesAllMajorAudioAndVideoContainers() {
        val cat = com.senvia.workspace.audio.VdjMediaFormatCatalog
        val cases = listOf(
            Triple("ID3\u0003\u0000\u0000\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1), "mp3", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.MP3_ID3_OR_SYNC),
            Triple(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00), "mp3", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.MP3_ID3_OR_SYNC),
            Triple(("OggS\u0000\u0002" + "\u0000".repeat(22) + "\u0001vorbis").toByteArray(Charsets.ISO_8859_1), "ogg", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.OGG_CONTAINER),
            Triple(("OggS\u0000\u0002" + "\u0000".repeat(22) + "OpusHead").toByteArray(Charsets.ISO_8859_1), "opus", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.OGG_CONTAINER),
            Triple("fLaC\u0000\u0000\u0000\"".toByteArray(Charsets.ISO_8859_1), "flac", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.FLAC_NATIVE),
            Triple("RIFF\u0024\u0000\u0000\u0000WAVEfmt ".toByteArray(Charsets.ISO_8859_1), "wav", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.RIFF_WAV),
            Triple("RIFF\u0024\u0000\u0000\u0000AVI LIST".toByteArray(Charsets.ISO_8859_1), "avi", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.RIFF_AVI),
            Triple(byteArrayOf(0x00, 0x00, 0x01, 0xBA.toByte(), 0x44, 0x00, 0x04, 0x00), "mpg", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.MPEG_PS_OR_ES),
            Triple("FORM\u0000\u0000\u0000 AIFFCOMM".toByteArray(Charsets.ISO_8859_1), "aiff", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.FORM_AIFF),
            Triple(".snd\u0000\u0000\u0000\u0018\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1), "au", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.SUN_AU),
            Triple("FLV\u0001\u0005\u0000\u0000\u0000\u0009".toByteArray(Charsets.ISO_8859_1), "flv", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.FLV_CONTAINER),
            Triple(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()) + "webm".toByteArray(Charsets.ISO_8859_1), "webm", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.EBML_MKV_WEBM),
            Triple(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()) + "matroska".toByteArray(Charsets.ISO_8859_1), "mkv", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.EBML_MKV_WEBM),
            Triple("\u0000\u0000\u0000\u0018ftypisom\u0000\u0000\u0002\u0000".toByteArray(Charsets.ISO_8859_1), "mp4", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.ISOBMFF_MP4_M4A_MOV),
            Triple("\u0000\u0000\u0000\u0018ftypM4A \u0000\u0000\u0002\u0000".toByteArray(Charsets.ISO_8859_1), "m4a", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.ISOBMFF_MP4_M4A_MOV),
            Triple("MThd\u0000\u0000\u0000\u0006\u0000\u0001\u0000\u0001".toByteArray(Charsets.ISO_8859_1), "mid", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.MIDI_SMF),
            Triple(ByteArray(192).also { it[0] = 0x47; it[188] = 0x47 }, "ts", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.MPEG_TS),
            Triple(byteArrayOf(0x30, 0x26, 0xB2.toByte(), 0x75, 0x8E.toByte(), 0x66), "wmv", com.senvia.workspace.audio.VdjMediaFormatCatalog.ContainerKind.ASF_WMV),
        )
        for ((hdr, ext, expected) in cases) {
            val probed = cat.probeBytes(hdr, hdr.size, ext)
            assertEquals("Failed magic probe for .$ext", expected, probed.kind)
        }
        assertTrue(cat.extensionForMime("audio/mpeg") == "mp3")
        assertTrue(cat.extensionForMime("audio/flac") == "flac")
        assertTrue(cat.extensionForMime("audio/ogg") == "ogg")
        assertTrue(cat.extensionForMime("video/mpeg") == "mpg")
        assertTrue(cat.extensionForMime("video/x-msvideo") == "avi")
    }

    @Test
    fun vdjAviRiffAndUniversalPcmDemuxersParseSyntheticMedia() {
        val tmpDir = java.io.File(System.getProperty("java.io.tmpdir"), "vdj_test_${System.nanoTime()}").apply { mkdirs() }
        try {
            fun le32(v: Int): ByteArray = java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(v).array()
            fun le16(v: Int): ByteArray = java.nio.ByteBuffer.allocate(2).order(java.nio.ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array()
            fun be32(v: Int): ByteArray = java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.BIG_ENDIAN).putInt(v).array()
            fun be16(v: Int): ByteArray = java.nio.ByteBuffer.allocate(2).order(java.nio.ByteOrder.BIG_ENDIAN).putShort(v.toShort()).array()
            fun chunk(id: String, body: ByteArray): ByteArray {
                val pad = if ((body.size and 1) == 1) byteArrayOf(0) else ByteArray(0)
                return id.toByteArray(Charsets.ISO_8859_1) + le32(body.size) + body + pad
            }
            fun listChunk(tag: String, body: ByteArray): ByteArray =
                chunk("LIST", tag.toByteArray(Charsets.ISO_8859_1) + body)

            // 1) Synthetic RIFF AVI with 1 RGB 2x2 video frame + 4 stereo PCM16 frames
            val vStrh = ByteArray(56).also { b ->
                "vids".toByteArray(Charsets.ISO_8859_1).copyInto(b, 0)
                "RGB ".toByteArray(Charsets.ISO_8859_1).copyInto(b, 4)
                le32(1).copyInto(b, 20) // dwScale
                le32(25).copyInto(b, 24) // dwRate
                le32(1).copyInto(b, 32) // dwLength
            }
            val bmi = ByteArray(40).also { b ->
                le32(40).copyInto(b, 0)
                le32(2).copyInto(b, 4)
                le32(2).copyInto(b, 8)
                le16(1).copyInto(b, 12)
                le16(24).copyInto(b, 14)
            }
            val aStrh = ByteArray(56).also { b ->
                "auds".toByteArray(Charsets.ISO_8859_1).copyInto(b, 0)
                le32(4).copyInto(b, 20)
                le32(176400).copyInto(b, 24)
            }
            val wf = ByteArray(18).also { b ->
                le16(1).copyInto(b, 0) // PCM
                le16(2).copyInto(b, 2) // stereo
                le32(44100).copyInto(b, 4)
                le32(176400).copyInto(b, 8)
                le16(4).copyInto(b, 12)
                le16(16).copyInto(b, 14)
            }
            val hdrl = listChunk("hdrl", listChunk("strl", chunk("strh", vStrh) + chunk("strf", bmi)) + listChunk("strl", chunk("strh", aStrh) + chunk("strf", wf)))
            val rgbFrame = ByteArray(16) { 0x40 } // 2 rows * stride 8 (2*3 aligned to 4)
            val pcmFrame = ByteArray(16) { 0x10 }
            val movi = listChunk("movi", chunk("00dc", rgbFrame) + chunk("01wb", pcmFrame))
            val aviFile = java.io.File(tmpDir, "synth.avi")
            val aviBody = "AVI ".toByteArray(Charsets.ISO_8859_1) + hdrl + movi
            aviFile.writeBytes("RIFF".toByteArray(Charsets.ISO_8859_1) + le32(aviBody.size) + aviBody)
            com.senvia.workspace.audio.AviRiffDemuxer(aviFile).use { demux ->
                assertTrue("AVI should detect video", demux.hasVideo)
                assertTrue("AVI should detect audio", demux.hasAudio)
                assertEquals(2, demux.width)
                assertEquals(2, demux.height)
                assertEquals("RGB ", demux.videoFourCc)
                assertEquals(1, demux.videoPacketCount())
                assertEquals(1, demux.audioPacketCount())
                val vp = demux.readNextVideoPacket()!!
                val rgba = java.nio.ByteBuffer.allocate(16)
                assertTrue("Raw RGB decode should succeed", demux.decodeRawVideoToRgba(vp.second, rgba))
                assertEquals(0x40.toByte(), rgba.get(0))
                assertEquals(0xFF.toByte(), rgba.get(3))
                val ap = demux.readNextAudioPacket()!!
                assertEquals(8, demux.decodeAudioChunkToPcm16(ap.second).size)
            }

            // 2) Synthetic Float32 WAV
            val floatData = java.nio.ByteBuffer.allocate(16).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putFloat(0.5f).putFloat(-0.5f).putFloat(0.25f).putFloat(-0.25f).array()
            val wavFmt = le16(3) + le16(2) + le32(48000) + le32(384000) + le16(8) + le16(32)
            val wavBody = "WAVE".toByteArray(Charsets.ISO_8859_1) + chunk("fmt ", wavFmt) + chunk("data", floatData)
            val wavFile = java.io.File(tmpDir, "f32.wav")
            wavFile.writeBytes("RIFF".toByteArray(Charsets.ISO_8859_1) + le32(wavBody.size) + wavBody)
            com.senvia.workspace.audio.UniversalPcmAudioDemuxer(wavFile).use { d ->
                assertEquals(48000, d.sampleRate)
                assertEquals(2, d.channels)
                val pcm = d.readNextPcm16(128)!!
                assertEquals(4, pcm.size)
                assertTrue("0.5f -> ~16383", pcm[0] in 16300..16400)
                assertTrue("-0.5f -> ~-16383", pcm[1] in -16400..-16300)
            }

            // 3) Synthetic big-endian AIFF (44100 Hz IEEE-80: 0x400E 0xAC44 00 00 00 00 00 00)
            val ieee44100 = byteArrayOf(0x40, 0x0E, 0xAC.toByte(), 0x44, 0, 0, 0, 0, 0, 0)
            val comm = be16(1) + be32(2) + be16(16) + ieee44100
            val ssnd = be32(0) + be32(0) + be16(12000) + be16(-12000)
            val aiffChunks = "AIFF".toByteArray(Charsets.ISO_8859_1) +
                "COMM".toByteArray(Charsets.ISO_8859_1) + be32(comm.size) + comm +
                "SSND".toByteArray(Charsets.ISO_8859_1) + be32(ssnd.size) + ssnd
            val aiffFile = java.io.File(tmpDir, "test.aiff")
            aiffFile.writeBytes("FORM".toByteArray(Charsets.ISO_8859_1) + be32(aiffChunks.size) + aiffChunks)
            com.senvia.workspace.audio.UniversalPcmAudioDemuxer(aiffFile).use { d ->
                assertEquals(44100, d.sampleRate)
                assertEquals(1, d.channels)
                val pcm = d.readNextPcm16(128)!!
                assertEquals(12000.toShort(), pcm[0])
                assertEquals((-12000).toShort(), pcm[1])
            }

            // 4) Synthetic Sun AU u-law
            val auFile = java.io.File(tmpDir, "test.au")
            val auHdr = ".snd".toByteArray(Charsets.ISO_8859_1) + be32(24) + be32(4) + be32(1) + be32(8000) + be32(1)
            auFile.writeBytes(auHdr + byteArrayOf(0xFF.toByte(), 0x7F, 0x80.toByte(), 0x00))
            com.senvia.workspace.audio.UniversalPcmAudioDemuxer(auFile).use { d ->
                assertEquals(8000, d.sampleRate)
                val pcm = d.readNextPcm16(64)!!
                assertEquals(4, pcm.size)
                assertTrue("u-law silence bytes should decode near zero", kotlin.math.abs(pcm[0].toInt()) < 200)
                assertTrue("u-law peak bytes should decode loud", kotlin.math.abs(pcm[2].toInt()) > 20000)
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun vdj3BandIsolatorDspProcessesLevelsKillsAndSpectrum() {
        val dsp = com.senvia.workspace.audio.Vdj3BandIsolatorDsp(44100)
        val strip = com.senvia.workspace.audio.VdjChannelStripState("A")
        val buf = ShortArray(1024) { i ->
            val phase = (i / 2).toDouble() * 2.0 * Math.PI * 100.0 / 44100.0
            (sin(phase) * 14000.0).toInt().toShort()
        }
        dsp.processInterleavedPcm16InPlace(buf, buf.size, 2, strip, 1.0f)
        assertTrue("Neutral isolator should produce positive RMS", dsp.latestRms01 > 0.1f)
        assertTrue("Spectrum bands should populate", dsp.latestBands16.any { it > 0 })

        strip.cutoffSwitchActive = true
        val killed = ShortArray(256) { 10000 }
        dsp.processInterleavedPcm16InPlace(killed, killed.size, 2, strip, 1.0f)
        assertTrue("CUT switch must mute output samples to zero", killed.all { it == 0.toShort() })
        assertEquals(0f, dsp.latestRms01, 0.0001f)
    }

    @Test
    fun quickNavWiredInNavbarAndHomeAndExposesAllModuleRoutes() {
        val routes = com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.CANONICAL_ROUTES.map { it.first }.toSet()
        for (req in listOf(
            "home", "grove", "cad", "cad_sketch", "cad_paint", "cad_masters",
            "cab_designer", "circuit_lab", "masters", "audio", "vdj",
            "abstain_walkthrough", "obd", "obd_dtc", "guard", "apps", "term", "phone", "cfg",
        )) {
            assertTrue("Missing QuickNav route: $req", req in routes)
        }
        val projectRoot = java.io.File(System.getProperty("user.dir") ?: ".")
        val srcRoot = listOf(
            java.io.File(projectRoot, "src/main/java/com/senvia/workspace"),
            java.io.File(projectRoot, "app/src/main/java/com/senvia/workspace"),
            java.io.File(projectRoot, "SenviaOS/app/src/main/java/com/senvia/workspace"),
        ).first { it.isDirectory }
        val navBar = java.io.File(srcRoot, "ui/WorkspaceNavBar.kt").readText()
        val docsReg = java.io.File(srcRoot, "docs/SenviaDocsAndRegistry.kt").readText()
        val homePatch = java.io.File(srcRoot, "shell/SenviaHomeLayoutPatch.kt").readText()
        val adbInsp = java.io.File(srcRoot, "shell/SenviaAllModulesAdbInspector.kt").readText()
        assertTrue("WorkspaceNavBar must wire showQuickNavDialog", "showQuickNavDialog" in navBar)
        assertTrue("Home top header must show QuickNav pill", "QuickNav" in docsReg && "showQuickNavDialog" in docsReg)
        assertTrue("SimpleShellHomeView dock must wire showQuickNavDialog", "showQuickNavDialog" in homePatch)
        for (tok in listOf("guard_status", "guard_diagnose:", "obd_status", "obd_sim_cel", "obd_dtc_clear", "all_modules_status")) {
            assertTrue("AllModulesAdbInspector missing $tok", tok in adbInsp)
        }
    }

    @Test
    fun epistemicAbstainWalkthroughPropositionsAndBoardPinouts() {
        val w = com.senvia.workspace.hardware.SenviaEpistemicAbstainWalkthrough
        assertEquals(5, com.senvia.workspace.hardware.SenviaEpistemicAbstainWalkthrough.AbstainDomain.values().size)
        assertEquals(6, w.BOARD_PROFILES.size)
        val esp = w.findBoardProfile("esp32_devkitc_3v3")
        assertEquals("esp32_devkitc_3v3", esp.id)
        val unattested = w.buildProposition(
            boardId = esp.id,
            driverTopology = w.DRIVER_TOPOLOGIES.first(),
            checks = listOf(false, false, false, false),
        )
        assertEquals(com.senvia.workspace.hardware.SenviaEpistemicAbstainWalkthrough.PropositionStage.PROPOSED_HYPOTHESIS_LOCKED, unattested.stage)
        assertEquals("", unattested.verifiedPinMapCrc16)

        val partial = w.buildProposition(
            boardId = esp.id,
            driverTopology = w.DRIVER_TOPOLOGIES.first(),
            checks = listOf(true, false, false, false),
        )
        assertEquals(com.senvia.workspace.hardware.SenviaEpistemicAbstainWalkthrough.PropositionStage.BENCH_CHECKLIST_IN_PROGRESS, partial.stage)
        assertEquals("", partial.verifiedPinMapCrc16)

        val attested = w.buildProposition(
            boardId = esp.id,
            driverTopology = w.DRIVER_TOPOLOGIES.first(),
            checks = listOf(true, true, true, true),
        )
        assertEquals(com.senvia.workspace.hardware.SenviaEpistemicAbstainWalkthrough.PropositionStage.USER_ATTESTED_MANIFEST, attested.stage)
        assertTrue("CRC-16 should match CRC16-XXXX", attested.verifiedPinMapCrc16.matches(Regex("CRC16-[0-9A-F]{4}")))
        val crcAgain = w.computePinMapCrc16(
            esp,
            com.senvia.workspace.hardware.SenviaEmbeddedDisplaysAndCellRobot.EmbeddedDisplayProfile.OLED_128X64_SSD1306,
            w.DRIVER_TOPOLOGIES.first(),
        )
        assertEquals(attested.verifiedPinMapCrc16, crcAgain)
    }

    @Test
    fun cabGenerativeAssemblyDesignerChoosesHierarchyLevelsAndRefines() {
        val d = com.senvia.workspace.cad.SenviaCabGenerativeAssemblyDesigner
        val monoBrief = d.defaultBriefForArchetype("monolithic_gusset_bracket")
        val monoAsm = d.synthesizeAssembly(monoBrief)
        assertEquals(com.senvia.workspace.cad.SenviaCabGenerativeAssemblyDesigner.GenerativeHierarchyLevel.L0_MONOLITHIC_PART, monoAsm.hierarchyLevel)
        assertEquals(1, monoAsm.components.size)

        val roverBrief = d.defaultBriefForArchetype("cell_phone_robot_rover")
        val roverAsm = d.synthesizeAssembly(roverBrief, explode01 = 0.15f)
        assertEquals(com.senvia.workspace.cad.SenviaCabGenerativeAssemblyDesigner.GenerativeHierarchyLevel.L3_MULTISUBSYSTEM_MACHINE, roverAsm.hierarchyLevel)
        assertTrue("Rover should have >= 6 discrete parts", roverAsm.components.size >= 6)
        val discovered = com.senvia.workspace.cad.SenviaWavefrontObjIo.discoverConnectedSubcomponents(roverAsm.combinedMesh, emptyList())
        assertTrue(
            "Disjoint islands must survive subcomponent discovery (got ${discovered.size}, expected >= ${roverAsm.components.size})",
            discovered.size >= roverAsm.components.size,
        )
        assertTrue("BOM CSV must list header", roverAsm.bomCsv.startsWith("Level,PartNumber,Name,"))
        assertTrue("Manufacture plan must include Op 10", "Op 10" in roverAsm.manufacturePlanMd)
        assertTrue("CAB-01 audit must pass on rover assembly", roverAsm.cab01Audit.cab01Passed)

        val revB = d.refineAssembly(roverAsm, "lightweight")
        assertTrue("Revision tag should advance to Rev B", revB.revisionTag.startsWith("Rev B"))
        assertTrue("Lightweight revision should reduce mass", revB.estimatedTotalMassKg < roverAsm.estimatedTotalMassKg)
    }

    @Test
    fun circuitDesignLabSolvesMnaChecksErcAndExportsCallouts() {
        val lab = com.senvia.workspace.cad.SenviaCircuitDesignAndCalloutLab
        assertEquals(4, lab.TEMPLATE_OPTIONS.size)
        val clean = lab.loadTemplate("cellbot_power_and_estop")
        val rep = lab.solveCircuitAndAuditErc(clean)
        assertTrue("Clean CellBot circuit should pass ERC: ${rep.ercViolations}", rep.ercPassed)
        val v33 = rep.nodeVoltages["V3V3"] ?: 0f
        assertTrue("Regulated V3V3 should be near 3.3V (got $v33)", v33 in 3.1f..3.5f)
        val iLed = rep.branchCurrentsMa["LED1"] ?: 0f
        assertTrue("PWR LED current should be safe 2..20 mA (got $iLed)", iLed in 2.0f..20.0f)
        assertTrue("Callouts ①..⑧ must be generated", rep.callouts.any { "①" in it } && rep.callouts.any { "⑧" in it })

        val faulty = lab.injectDemoFault(clean)
        val faultRep = lab.solveCircuitAndAuditErc(faulty)
        assertFalse("Injected fault must trigger ERC failure", faultRep.ercPassed)
        assertTrue("ERC violations should be non-empty", faultRep.ercViolations.isNotEmpty())

        val pcbAsm = lab.build3dPcbAssembly(clean)
        assertTrue("3D PCB assembly should include FR-4 + mounted parts", pcbAsm.components.size >= 4)
    }

    @Test
    fun mastersOfArtsSciencesAcademyAndSentiaToolsRegistered() {
        val ac = com.senvia.workspace.docs.SenviaMastersOfArtsSciencesAcademy
        assertEquals(7, ac.PILLARS.size)
        val routes = com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.CANONICAL_ROUTES.map { it.first }.toSet()
        for (p in ac.PILLARS) {
            assertTrue("Pillar ${p.pillarNum} route '${p.targetRoute}' missing", p.targetRoute in routes)
        }
        val projectRoot = java.io.File(System.getProperty("user.dir") ?: ".")
        val srcRoot = listOf(
            java.io.File(projectRoot, "src/main"),
            java.io.File(projectRoot, "app/src/main"),
            java.io.File(projectRoot, "SenviaOS/app/src/main"),
        ).first { it.isDirectory }
        val manual = java.io.File(srcRoot, "assets/docs/man/masters_arts_sciences.7.txt")
        assertTrue("masters_arts_sciences.7.txt missing", manual.isFile && manual.length() > 1000L)
        val docsReg = java.io.File(srcRoot, "java/com/senvia/workspace/docs/SenviaDocsAndRegistry.kt").readText()
        assertTrue("DOC_TABS missing masters_arts_sciences.7.txt", "masters_arts_sciences.7.txt" in docsReg)
        val sentiaNav = java.io.File(srcRoot, "java/com/senvia/workspace/webui/SentiaNavigableBackendAndCreativity.kt").readText()
        val sentiaDisp = java.io.File(srcRoot, "java/com/senvia/workspace/webui/SentiaEngineeringToolsAndDispatch.kt").readText()
        for (tool in listOf(
            "epistemic_propose_and_orient",
            "cab_generative_assembly_walkthrough",
            "circuit_design_and_callout",
            "masters_academy_guide",
        )) {
            assertTrue("Tool $tool missing in backend", tool in sentiaNav)
            assertTrue("Tool $tool missing in dispatcher", tool in sentiaDisp)
        }
        for (slash in listOf("/abstain", "/pinout", "/cab", "/circuit", "/masters", "/guard", "/obd")) {
            assertTrue("Slash command $slash missing", slash in sentiaDisp)
        }
    }

    @Test
    fun materialTintsSubcomponentFaceMappingAndObdInstantClear() {
        val gfrp = com.senvia.workspace.grove.GroveEngineeringAndMaterialsTables.findMaterialSpec("mat:gfrp").previewArgb
        val gR = (gfrp shr 16) and 0xFF
        val gG = (gfrp shr 8) and 0xFF
        val gB = gfrp and 0xFF
        assertTrue("mat:gfrp must be emerald green (G > R && G > B), got rgb($gR,$gG,$gB)", gG > gR && gG > gB)

        val ids = listOf("mat:gfrp", "mat:boroglass", "mat:6061", "mat:c360", "mat:cfqi", "mat:si")
        val tints = ids.map { com.senvia.workspace.grove.GroveEngineeringAndMaterialsTables.findMaterialSpec(it).previewArgb }.toSet()
        assertEquals("Key engineering materials must have distinct GLES3 preview colors", ids.size, tints.size)

        val d = com.senvia.workspace.cad.SenviaCabGenerativeAssemblyDesigner
        val roverAsm = d.synthesizeAssembly(d.defaultBriefForArchetype("cell_phone_robot_rover"), explode01 = 0.2f)
        val triCount = roverAsm.combinedMesh.triangleCount
        val seenFaces = HashSet<Int>()
        for (range in roverAsm.componentRanges) {
            for (f in range) {
                assertTrue("Face index $f out of bounds (0..${triCount - 1})", f in 0 until triCount)
                assertTrue("Component triangle range overlap at face $f", seenFaces.add(f))
            }
        }
        assertEquals("All triangles must be covered by componentRanges", triCount, seenFaces.size)

        val lab = com.senvia.workspace.cad.SenviaCircuitDesignAndCalloutLab
        val clean = lab.loadTemplate("cellbot_power_and_estop")
        val pcbAsm = lab.build3dPcbAssembly(clean)
        assertEquals("3D PCB assembly must contain FR-4 board plus all components", 1 + clean.components.size, pcbAsm.components.size)

        val obd = com.senvia.workspace.obd.SenviaObdEngine
        obd.setSimulatorFaults(true)
        assertTrue("Fault injection should illuminate MIL", obd.snapshot.milIlluminated)
        assertEquals(2, obd.snapshot.storedDtcCount)
        obd.setSimulatorFaults(false)
        assertFalse("Clearing simulated DTCs must turn MIL off immediately", obd.snapshot.milIlluminated)
        assertEquals(0, obd.snapshot.storedDtcCount)

        for (prim in com.senvia.workspace.cad.CadStandardPrimitive.values()) {
            val mesh = com.senvia.workspace.cad.SenviaWavefrontObjIo.buildStandardPrimitive(prim)
            val v = mesh.verticesXYZ
            val t = mesh.triIndices
            var signedVol = 0.0
            for (f in 0 until mesh.triangleCount) {
                val i0 = t[f * 3] * 3
                val i1 = t[f * 3 + 1] * 3
                val i2 = t[f * 3 + 2] * 3
                val x0 = v[i0].toDouble(); val y0 = v[i0 + 1].toDouble(); val z0 = v[i0 + 2].toDouble()
                val x1 = v[i1].toDouble(); val y1 = v[i1 + 1].toDouble(); val z1 = v[i1 + 2].toDouble()
                val x2 = v[i2].toDouble(); val y2 = v[i2 + 1].toDouble(); val z2 = v[i2 + 2].toDouble()
                signedVol += (x0 * (y1 * z2 - z1 * y2) + y0 * (z1 * x2 - x1 * z2) + z0 * (x1 * y2 - y1 * x2)) / 6.0
            }
            assertTrue("${prim.name} must have positive outward signed volume (got $signedVol)", signedVol > 0.05)
        }
    }

    @Test
    fun nuuX7TtsSelinuxAndPowerVrHardwareGuards() {
        assertFalse(
            "Nonexistent/unreadable path must fail PureArchiveExtractor probe without opening stream",
            com.senvia.workspace.net.PureArchiveExtractor.isValidExecutablePayload(
                java.io.File("/nonexistent/unreadable/senvia_bin"),
            ),
        )
        val mtk = com.senvia.workspace.config.ManufacturerHardwareProfile.MEDIATEK_MALI_COMPAT
        assertFalse("MediaTek/PowerVR profile must prefer 16-bit non-MSAA EGL by default", mtk.prefer24BitDepth)
        assertEquals(10, mtk.audioBufferBlocks)

        val cwd = java.io.File(System.getProperty("user.dir") ?: ".")
        val srcRoot = listOf(
            java.io.File(cwd, "src/main/java"),
            java.io.File(cwd, "app/src/main/java"),
            java.io.File(cwd, "SenviaOS/app/src/main/java"),
        ).firstOrNull { it.isDirectory }
            ?: throw AssertionError("Could not locate src/main/java from $cwd")

        val ttsText = java.io.File(srcRoot, "com/senvia/workspace/audio/SenviaSystemTts.kt").readText()
        assertTrue("SenviaSystemTts must offload work to ttsWorker", ttsText.contains("ttsWorker"))
        val engineVoicesHits = Regex("""engine\.voices""").findAll(ttsText).count()
        assertEquals("engine.voices must only be queried inside getVoicesCached", 1, engineVoicesHits)

        val telText = java.io.File(srcRoot, "com/senvia/workspace/shell/SenviaTelemetry.kt").readText()
        assertTrue(
            "SenviaTelemetry must guard readProcNetDevCounters() with Build.VERSION_CODES.Q",
            telText.contains("Build.VERSION.SDK_INT < Build.VERSION_CODES.Q") &&
                telText.contains("readProcNetDevCounters()"),
        )
    }

    @Test
    fun firstPrinciplesRasterVectorMathAndZeroBrandNamesGuard() {
        val dig = com.senvia.workspace.cad.CadGeometricDigitizer
        val ctrl = listOf(0.1f to 0.8f, 0.35f to 0.1f, 0.65f to 0.9f, 0.9f to 0.2f)
        val bez = dig.evaluateDeCasteljauBezier(ctrl, samples = 32)
        assertEquals(33, bez.size)
        assertEquals(0.1f, bez.first().first, 1e-4f)
        assertEquals(0.8f, bez.first().second, 1e-4f)
        assertEquals(0.9f, bez.last().first, 1e-4f)
        assertEquals(0.2f, bez.last().second, 1e-4f)
        assertTrue("De Casteljau interior point must lie inside control hull", bez[16].first in 0.2f..0.8f && bez[16].second in 0.2f..0.8f)

        val cr = dig.evaluateCatmullRomSpline(ctrl, samplesPerSpan = 6)
        assertEquals(19, cr.size)
        assertEquals(0.1f, cr.first().first, 1e-4f)
        assertEquals(0.9f, cr.last().first, 1e-4f)

        val doc = com.senvia.workspace.cad.CadArtStudioDocument(size = 64)
        doc.generateProceduralTexture(com.senvia.workspace.cad.CadTexGenPreset.PERLIN_FBM_CLOUD)
        val fbmDistinct = doc.compositePixels().toSet().size
        assertTrue("Toroidal fBm texture must contain diverse tones (got $fbmDistinct)", fbmDistinct > 32)

        doc.generateProceduralTexture(com.senvia.workspace.cad.CadTexGenPreset.VORONOI_CELLULAR)
        val vorDistinct = doc.compositePixels().toSet().size
        assertTrue("Toroidal Voronoi cellular texture must contain diverse tones (got $vorDistinct)", vorDistinct > 32)

        val cwd = java.io.File(System.getProperty("user.dir") ?: ".")
        val mainRoot = listOf(
            java.io.File(cwd, "src/main"),
            java.io.File(cwd, "app/src/main"),
            java.io.File(cwd, "SenviaOS/app/src/main"),
        ).firstOrNull { it.isDirectory }
            ?: throw AssertionError("Could not locate src/main from $cwd")
        val brandRe = Regex(
            """\bcorel\b|\badobe\s+(?:suite|photoshop|illustrator|creative|acrobat|systems|inc|premiere|indesign|after\s*effects|lightroom)\b""",
            RegexOption.IGNORE_CASE,
        )
        val hits = mutableListOf<String>()
        mainRoot.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || (it.extension == "txt" && it.path.contains("docs/man"))) }
            .forEach { f ->
                val txt = f.readText()
                if (brandRe.containsMatchIn(txt)) hits += f.name
            }
        assertTrue("Found legacy Corel/Adobe brand references in: $hits", hits.isEmpty())
    }

    @Test
    fun v183ProceduralHeritageFieldGuidesHebrewYiddishAndEcoGuards() {
        // 1) New earthen, timber, limestone, sarsen, ochre & bamboo procedural textures
        val newPresets = listOf(
            com.senvia.workspace.cad.CadTexGenPreset.EARTHEN_ADOBE_MUDBRICK,
            com.senvia.workspace.cad.CadTexGenPreset.SALISH_RED_CEDAR_PLANK,
            com.senvia.workspace.cad.CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR,
            com.senvia.workspace.cad.CadTexGenPreset.SARSEN_MEGALITH_LICHEN,
            com.senvia.workspace.cad.CadTexGenPreset.CAVE_OCHRE_CHARCOAL_WALL,
            com.senvia.workspace.cad.CadTexGenPreset.BAMBOO_CULM_WATTLE,
        )
        for (p in newPresets) {
            val doc = com.senvia.workspace.render.SenviaProceduralSurfaceTextures.documentFor(p, 32)
            assertTrue("${p.name} should have varied procedural tones", doc.compositePixels().toSet().size > 12)
            assertTrue("${p.name} UV wrap sample must be opaque", (doc.sampleUvArgb(-0.25f, 1.35f) ushr 24) == 0xFF)
        }

        // 2) All 9 biomes have vernacular structures & native fauna + 4 World Heritage locales
        val allBiomes = com.senvia.workspace.grove.GroveBiomeEnvironment.values().toSet()
        val mappedBiomes = com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.BIOME_PROFILES.map { it.biome }.toSet()
        assertEquals("All 9 biomes must have vernacular/fauna profiles", allBiomes, mappedBiomes)
        assertTrue(com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.WORLD_HERITAGE_LOCALES.size >= 4)

        // 3) New architectural & heritage CAB archetypes pass CAB-01 with disjoint subcomponents
        val cab = com.senvia.workspace.cad.SenviaCabGenerativeAssemblyDesigner
        for (arch in listOf("sonoran_desert_adobe_hut", "salish_cedar_longhouse", "stonehenge_sarsen_trilithon", "giza_pyramid_complex", "paleolithic_cave_fresco")) {
            val asm = cab.synthesizeAssembly(cab.defaultBriefForArchetype(arch))
            assertTrue("$arch should pass CAB-01 audit", asm.cab01Audit.cab01Passed)
            assertTrue("$arch should have >= 4 parts", asm.components.size >= 4)
        }

        // 4) Field Guides & Handbooks (6 volumes + manpage + QuickNav routes)
        assertEquals(6, com.senvia.workspace.docs.SenviaFieldGuidesAndHandbooks.VOLUMES.size)
        val routes = com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.CANONICAL_ROUTES.map { it.first }.toSet()
        assertTrue("field_guides" in routes && "world_heritage" in routes && "foldable_mode" in routes && "watch_mode" in routes)
        val cwd = java.io.File(System.getProperty("user.dir") ?: ".")
        val srcMain = listOf(java.io.File(cwd, "src/main"), java.io.File(cwd, "app/src/main"), java.io.File(cwd, "SenviaOS/app/src/main")).first { it.isDirectory }
        assertTrue("field_guides.7.txt missing", java.io.File(srcMain, "assets/docs/man/field_guides.7.txt").isFile)

        // 5) Hebrew (he-IL) & Yiddish (yi-001) RTL locales + iw/ji normalization + Yiddish->Hebrew phonetic bridge
        val loc = com.senvia.workspace.config.SenviaLocaleManager
        assertEquals(23, loc.ALL_LANGUAGES.size)
        assertEquals("he", loc.byCode("iw")?.code)
        assertEquals("yi", loc.byCode("ji")?.code)
        assertTrue(loc.byCode("he")!!.isRtl && loc.byCode("yi")!!.isRtl)
        val bridged = com.senvia.workspace.audio.SenviaSystemTts.transliterateYiddishForHebrewBridge("ייִדיש אָדאָבע װאָס ײַ")
        assertFalse("Bridged Yiddish must strip YIVO diacritics", bridged.contains("ײַ") || bridged.contains("װ"))

        // 6) Foldable Dual-Pane, Watch Compact & Adaptive Environment Governor
        val gov = com.senvia.workspace.shell.SenviaAdaptiveFormFactorAndEcoGovernor
        assertEquals(
            com.senvia.workspace.shell.HomeFormFactorMode.WATCH_COMPACT,
            gov.classifyDimensions(220f, 220f, 220f, isWatchUiMode = false),
        )
        assertEquals(
            com.senvia.workspace.shell.HomeFormFactorMode.FOLDABLE_DUAL_PANE,
            gov.classifyDimensions(720f, 680f, 680f, isWatchUiMode = false),
        )
        assertEquals(
            com.senvia.workspace.shell.EcoPerformanceTier.COMPACT_LOW_RAM,
            gov.evaluateEcoTier(2800L, 8, powerSaveMode = false, sentiaCoreConnected = true),
        )
        assertEquals(
            com.senvia.workspace.shell.EcoPerformanceTier.COMPACT_LOW_RAM,
            gov.evaluateEcoTier(12000L, 8, powerSaveMode = false, sentiaCoreConnected = false),
        )
        val telSrc = java.io.File(srcMain, "java/com/senvia/workspace/shell/SenviaTelemetry.kt").readText()
        assertTrue("SenviaTelemetry tick must halt completely when ai != AI_READY", telSrc.contains("if (ai != AI_READY)"))
    }

    @Test
    fun enterableBuildingsBlockWallsAllowDoorwaysAndExposeInteriors() {
        val prevBiome = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome
        val prevHeritage = com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId
        try {
            val sim = com.senvia.workspace.grove.SanctuaryGroveSimulation()
            val ent = com.senvia.workspace.grove.SenviaEnterableBuildingInteriors
            for (biome in com.senvia.workspace.grove.GroveBiomeEnvironment.values()) {
                com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome = biome
                com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId = null
                val fp = ent.computePlacement(sim.fieldRegistry, biome)
                // Attempt to walk through solid rear (-Z) wall -> must be blocked
                sim.steward.x = fp.centerX
                sim.steward.z = fp.centerZ - fp.halfD + 0.08f
                sim.steward.vx = 0f; sim.steward.vz = 1.0f
                val rearHit = ent.resolveStewardCollisions(sim.floraAndCollisions, sim, fp.centerX, fp.centerZ - fp.halfD - 0.6f, 0.28f)
                assertTrue("${biome.id} rear wall must block Steward traversal", rearHit)

                // Walk cleanly through wide open +Z doorway into center interior
                sim.steward.x = fp.centerX
                sim.steward.z = fp.centerZ + 0.35f
                sim.steward.vx = 0f; sim.steward.vz = -1.0f
                ent.resolveStewardCollisions(sim.floraAndCollisions, sim, fp.centerX, fp.centerZ + fp.halfD + 0.5f, 0.28f)
                assertTrue("${biome.id} Steward should stand inside building", ent.isStewardInside(sim))
                val flY = ent.computeFloorElevation(sim, sim.steward.x, sim.steward.z)
                assertTrue("${biome.id} plinth floor must elevate above base ground", flY >= fp.baseGroundY + fp.plinthRiseM - 0.05f)
                assertTrue(
                    "${biome.id} roof cutaway must trigger when Steward is inside",
                    sim.thirdPersonRig.shouldCutawayStructureRoof(fp.centerX, fp.centerZ, fp.halfW, fp.halfD, fp.baseGroundY, fp.baseGroundY + fp.roofTopM, sim.steward),
                )
            }
            // Heritage: Giza King's Chamber & Cave Alcove + Stonehenge ring
            for (hid in listOf("giza_pyramid_complex", "paleolithic_cave_fresco")) {
                com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId = hid
                val fp = ent.computePlacement(sim.fieldRegistry, com.senvia.workspace.grove.GroveBiomeEnvironment.SONORAN_ARID_DESERT, hid)
                sim.steward.x = fp.centerX; sim.steward.z = fp.centerZ - fp.halfD + 0.08f
                assertTrue("$hid rear wall must block", ent.resolveStewardCollisions(sim.floraAndCollisions, sim, fp.centerX, fp.centerZ - fp.halfD - 0.6f, 0.28f))
            }
            com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId = "stonehenge_sarsen_trilithon"
            val sh = ent.computePlacement(sim.fieldRegistry, com.senvia.workspace.grove.GroveBiomeEnvironment.PNW_SANCTUARY_FOREST, "stonehenge_sarsen_trilithon")
            val rRing = sh.halfW - 0.42f
            sim.steward.x = sh.centerX + rRing; sim.steward.z = sh.centerZ
            assertTrue("Stonehenge upright must block Steward", ent.resolveStewardCollisions(sim.floraAndCollisions, sim, sh.centerX + rRing + 0.7f, sh.centerZ, 0.28f))
        } finally {
            com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome = prevBiome
            com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId = prevHeritage
        }
    }

    @Test
    fun twentyThreeLanguagesAsianAndAfricanLocalesAndTtsAliases() {
        val loc = com.senvia.workspace.config.SenviaLocaleManager
        assertEquals(23, loc.ALL_LANGUAGES.size)
        val required = listOf("ko", "th", "vi", "fil", "sw", "am", "yo", "zu", "ha", "he", "yi")
        for (code in required) {
            val spec = loc.byCode(code)
            assertTrue("Missing language spec for $code", spec != null)
            assertTrue("$code missing greeting", spec!!.ttsReadyGreeting.isNotBlank())
            assertTrue("$code missing tesseractCode", spec.tesseractCode.isNotBlank())
        }
        assertEquals("fil", loc.byCode("tl")?.code)
        assertEquals("fil", loc.byCode("tl-PH")?.code)
        assertEquals("sw", loc.byCode("swa")?.code)
        assertEquals("fil", com.senvia.workspace.audio.SenviaSystemTts.normalizeLanguageCode("tl"))
        val amRoman = com.senvia.workspace.audio.SenviaSystemTts.transliterateEthiopicAmharicForFallback("አማርኛ")
        assertTrue("Amharic Ge'ez fallback must produce Latin phonetics (got $amRoman)", amRoman.any { it in 'a'..'z' })
    }

    @Test
    fun readmeToSourceIntegrityAuditPasses() {
        val cwd = java.io.File(System.getProperty("user.dir") ?: ".")
        val repoRoot = listOf(cwd, cwd.parentFile, cwd.parentFile?.parentFile).firstOrNull {
            it != null && java.io.File(it, "README.md").isFile && java.io.File(it, "SenviaOS/app/build.gradle.kts").isFile
        } ?: throw AssertionError("Could not locate repo root from $cwd")

        val readme = java.io.File(repoRoot, "README.md").readText()
        val gradle = java.io.File(repoRoot, "SenviaOS/app/build.gradle.kts").readText()
        val verName = Regex("""versionName\s*=\s*"([^"]+)"""").find(gradle)?.groupValues?.get(1) ?: ""
        val verCode = Regex("""versionCode\s*=\s*(\d+)""").find(gradle)?.groupValues?.get(1) ?: ""
        assertTrue("README must match build.gradle.kts versionName $verName", readme.contains("`v$verName`"))
        assertTrue("README must match build.gradle.kts versionCode $verCode", readme.contains("versionCode = $verCode"))
        assertFalse("README must not retain stale Verify, Build & Install (v1.7.8) header", readme.contains("## Verify, Build & Install (`v1.7.8`)"))
        assertTrue("README must document ./build_senviaos_debug.sh testDebugUnitTest", readme.contains("./build_senviaos_debug.sh testDebugUnitTest"))

        for (relPath in listOf(
            "SenviaOS/app/src/main/java/com/senvia/workspace/grove/SenviaEnterableBuildingInteriors.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/grove/SenviaBiomeStructuresAndWorldHeritage.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/cad/SenviaCabLiveBuildAnimator.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/docs/SenviaFieldGuidesAndHandbooks.kt",
            "SenviaOS/app/src/main/assets/docs/man/field_guides.7.txt",
            "SenviaOS/app/src/main/assets/docs/man/languages_reference.txt",
            "SenviaOS/app/src/main/assets/docs/man/senvia.1.txt",
            "SenviaOS/app/src/main/assets/docs/man/user_guide.7.txt",
            "SenviaOS/app/src/main/assets/docs/man/masters_arts_sciences.7.txt",
            "SenviaOS/app/src/main/assets/docs/man/cad_masters.7.txt",
            "SenviaOS/app/src/main/assets/docs/man/music_masters.7.txt",
            "linux/build_linux_distros.sh",
            "linux/senvia_cluster_mesh.py",
            "linux/os_builder/verify_os_builder.py",
        )) {
            assertTrue("Documented file missing on disk: $relPath", java.io.File(repoRoot, relPath).isFile)
        }
    }
}
