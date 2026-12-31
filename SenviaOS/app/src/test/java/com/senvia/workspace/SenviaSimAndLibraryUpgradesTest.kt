package com.senvia.workspace

import com.senvia.workspace.audio.EngineEarMastersWalkthrough
import com.senvia.workspace.audio.captureBankSnapshot
import com.senvia.workspace.audio.triggerCircleOfFifthsStep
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
        assertEquals("r9_ordered_18k_proofs_open_source_lotus_canon", GroveCanonicalLibraryExpansion.EXPANSION_META_REV)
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
        for (sx in -1..4) {
            for (sz in -1..1) {
                seen += com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.deterministicSectorBiome(sx, sz)
            }
        }
        assertEquals(
            "6x3 open-world grid around (0,0) must contain all 18 unique biomes",
            com.senvia.workspace.grove.GroveBiomeEnvironment.values().size,
            seen.size,
        )
        assertEquals(18, seen.size)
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
        assertTrue("Manifest must target version 1.8.6", manifest.contains("\"version\": \"1.8.6\""))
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
        // 1) Masters of Music & 7-stage song walkthrough invariants (incl. Stage 6 Working With Others)
        assertEquals(6, EngineEarMastersWalkthrough.MASTERS_OF_MUSIC_STUDY.size)
        assertEquals(7, EngineEarMastersWalkthrough.WALKTHROUGH_STEPS.size)
        for (st in 0..6) {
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
        val traceCount = com.senvia.workspace.cad.SenviaCircuitProcessFlowRenderer.routeNetTraces(clean, lab.lastSolveReport).size
        assertEquals(
            "3D PCB assembly must contain FR-4 board, all components, and H/V routed copper trace ribbons",
            1 + clean.components.size + traceCount * 2,
            pcbAsm.components.size,
        )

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

        // 5) Hebrew (he-IL) & Yiddish (yi-001) RTL locales + European expansion (33 total)
        val loc = com.senvia.workspace.config.SenviaLocaleManager
        assertEquals(33, loc.ALL_LANGUAGES.size)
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
        assertTrue(
            "Inner Peace mode: SenviaTelemetry must slow homepage stats to calm 2500ms (0.4 Hz) and unregister pose sensors when Core is OFF",
            telSrc.contains("else 2500L") && telSrc.contains("unregisterPoseSensors()"),
        )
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
            // Heritage: all 6 monumental complexes (Giza, Cave, Maya, Doric, Stonehenge, Göbekli Tepe)
            for (hid in listOf("giza_pyramid_complex", "paleolithic_cave_fresco", "maya_solstice_pyramid")) {
                com.senvia.workspace.grove.SenviaWorldHeritageAndSiteGrading.activateHeritageOrBiomeSite(sim, hid)
                val fp = ent.computePlacement(sim.fieldRegistry, com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome, hid)
                sim.steward.x = fp.centerX; sim.steward.z = fp.centerZ - fp.halfD + 0.08f
                assertTrue("$hid rear wall must block", ent.resolveStewardCollisions(sim.floraAndCollisions, sim, fp.centerX, fp.centerZ - fp.halfD - 0.6f, 0.28f))
            }
            com.senvia.workspace.grove.SenviaWorldHeritageAndSiteGrading.activateHeritageOrBiomeSite(sim, "classical_doric_sanctuary")
            val dor = ent.computePlacement(sim.fieldRegistry, com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome, "classical_doric_sanctuary")
            sim.steward.x = dor.centerX; sim.steward.z = dor.centerZ - 2.75f + 0.08f
            assertTrue("Doric naos rear wall must block", ent.resolveStewardCollisions(sim.floraAndCollisions, sim, dor.centerX, dor.centerZ - 3.3f, 0.28f))

            com.senvia.workspace.grove.SenviaWorldHeritageAndSiteGrading.activateHeritageOrBiomeSite(sim, "stonehenge_sarsen_trilithon")
            val sh = ent.computePlacement(sim.fieldRegistry, com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome, "stonehenge_sarsen_trilithon")
            val rRing = 5.40f
            sim.steward.x = sh.centerX + rRing; sim.steward.z = sh.centerZ
            assertTrue("Stonehenge upright must block Steward", ent.resolveStewardCollisions(sim.floraAndCollisions, sim, sh.centerX + rRing + 0.7f, sh.centerZ, 0.28f))

            com.senvia.workspace.grove.SenviaWorldHeritageAndSiteGrading.activateHeritageOrBiomeSite(sim, "gobekli_tepe_enclosure")
            val gt = ent.computePlacement(sim.fieldRegistry, com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome, "gobekli_tepe_enclosure")
            sim.steward.x = gt.centerX + 5.60f; sim.steward.z = gt.centerZ
            assertTrue("Gobekli Tepe ring wall must block Steward", ent.resolveStewardCollisions(sim.floraAndCollisions, sim, gt.centerX + 6.4f, gt.centerZ, 0.28f))
        } finally {
            com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome = prevBiome
            com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId = prevHeritage
        }
    }

    @Test
    fun worldHeritageGradingAndVersionContinuityAuditPasses() {
        val prevBiome = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome
        val prevHeritage = com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId
        try {
            val sim = com.senvia.workspace.grove.SanctuaryGroveSimulation()
            val reg = sim.fieldRegistry
            val chrono = sim.solarTracker.chronometer
            val grading = com.senvia.workspace.grove.SenviaWorldHeritageAndSiteGrading
            val ent = com.senvia.workspace.grove.SenviaEnterableBuildingInteriors

            // 1. Verify all 9 heritage locales switch host biome, sync ephemeris lat/lon, grade dry level pad, and restore biome on clear
            val locales = com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.WORLD_HERITAGE_LOCALES
            assertEquals("Expected 9 structured World Heritage locales", 9, locales.size)
            com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome = com.senvia.workspace.grove.GroveBiomeEnvironment.PNW_SANCTUARY_FOREST
            for (loc in locales) {
                grading.activateHeritageOrBiomeSite(sim, loc.id)
                assertEquals("${loc.id} host biome mismatch", grading.hostBiomeForHeritage(loc.id), com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome)
                assertEquals("${loc.id} ephemeris latitude mismatch", loc.latDeg.toDouble(), chrono.latitudeDeg.toDouble(), 0.05)
                assertEquals("${loc.id} ephemeris longitude mismatch", loc.lonDeg.toDouble(), chrono.longitudeDeg.toDouble(), 0.05)
                chrono.evaluateForDiurnalAndSeason(0.5f, com.senvia.workspace.grove.GroveSeason.SUMMER_CANOPY)
                assertEquals("${loc.id} ephemeris latitude must persist after solar tick", loc.latDeg.toDouble(), chrono.latitudeDeg.toDouble(), 0.05)
                assertEquals("${loc.id} ephemeris longitude must persist after solar tick", loc.lonDeg.toDouble(), chrono.longitudeDeg.toDouble(), 0.05)
                val fp = ent.computePlacement(reg, com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome, loc.id)
                var minH = Float.MAX_VALUE; var maxH = -Float.MAX_VALUE
                for (dx in floatArrayOf(-fp.halfW * 0.7f, 0f, fp.halfW * 0.7f)) {
                    for (dz in floatArrayOf(-fp.halfD * 0.7f, 0f, fp.halfD * 0.7f)) {
                        val wx = fp.centerX + dx; val wz = fp.centerZ + dz
                        assertEquals("${loc.id} pad must be dry at ($wx,$wz)", 0f, reg.waterDepthAt(wx, wz), 0.001f)
                        val h = reg.terrainHeightAt(wx, wz)
                        if (h < minH) minH = h; if (h > maxH) maxH = h
                    }
                }
                assertTrue("${loc.id} pad height spread too steep: ${maxH - minH}", (maxH - minH) < 0.12f)
            }
            grading.activateHeritageOrBiomeSite(sim, null)
            assertEquals("Clearing heritage must restore prior biome", com.senvia.workspace.grove.GroveBiomeEnvironment.PNW_SANCTUARY_FOREST, com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome)

            // 2. Verify all 9 biomes have dry, flat graded pads under Pavilion, Library/Teahouse, and scaled vernacular building
            for (biome in com.senvia.workspace.grove.GroveBiomeEnvironment.values()) {
                grading.activateHeritageOrBiomeSite(sim, null, explicitBiome = biome)
                val fp = ent.computePlacement(reg, biome, null)
                val checks = mutableListOf(
                    Triple("vernacular_${biome.id}", fp.centerX, fp.centerZ),
                    Triple("pavilion_${biome.id}", reg.worldExtentX() * 0.5f, reg.worldExtentZ() * 0.5f),
                )
                for ((label, cx, cz) in checks) {
                    var minH = Float.MAX_VALUE; var maxH = -Float.MAX_VALUE
                    for (dx in floatArrayOf(-1.6f, 0f, 1.6f)) {
                        for (dz in floatArrayOf(-1.6f, 0f, 1.6f)) {
                            val wd = reg.waterDepthAt(cx + dx, cz + dz)
                            assertEquals("$label must be dry at ($dx,$dz)", 0f, wd, 0.001f)
                            val h = reg.terrainHeightAt(cx + dx, cz + dz)
                            if (h < minH) minH = h; if (h > maxH) maxH = h
                        }
                    }
                    assertTrue("$label pad spread too steep: ${maxH - minH}", (maxH - minH) < 0.12f)
                }
            }

            // 3. Version continuity sweep: zero stale 1.2.2/1.2.9/1.7.8/1.8.2/1.8.3 tags in active v1.8.4 files + manifest SHA-256 parity
            val cwd = java.io.File(System.getProperty("user.dir") ?: ".")
            val repoRoot = listOf(cwd, cwd.parentFile, cwd.parentFile?.parentFile).firstOrNull {
                it != null && java.io.File(it, "SenviaOS/app/build.gradle.kts").isFile
            } ?: throw AssertionError("Could not locate repo root from $cwd")
            val staleTargets = listOf(
                "SenviaOS/app/src/main/assets/webui/index.html" to listOf("1.2.2", "1.2.9", "1.7.8", "1.8.2", "1.8.3", "1.8.4"),
                "SenviaOS/app/src/main/assets/config/sentia_intro_script.md" to listOf("1.2.2", "1.2.9", "1.7.8", "1.8.2", "1.8.3", "1.8.4"),
                "SenviaOS/app/src/main/assets/bin/engine-ear-ctl" to listOf("1.2.2", "1.2.9", "1.7.8", "1.8.2", "1.8.3", "1.8.4"),
                "SenviaOS/app/src/main/assets/bin/senvia-ctl" to listOf("1.1.4", "1.7.8-universal", "1.8.2", "1.8.3", "1.8.4"),
                "SenviaOS/app/src/main/assets/docs/man/user_guide.7.txt" to listOf("1.2.2", "1.2.9", "1.7.8", "1.8.2", "1.8.3", "1.8.4"),
                "SenviaOS/app/src/main/java/com/senvia/workspace/webui/SentiaNavigableBackendAndCreativity.kt" to listOf("1.2.2", "1.2.9", "1.7.8", "1.8.2", "1.8.3", "1.8.4"),
                "SenviaOS/app/src/main/java/com/senvia/workspace/hardware/SenviaEmbeddedDisplaysAndCellRobot.kt" to listOf("1.2.2", "1.2.9", "1.7.8", "1.8.2", "1.8.3", "1.8.4"),
                "SenviaOS/app/src/main/java/com/senvia/workspace/audio/SenviaInstrumentPackManager.kt" to listOf("1.2.2", "1.2.9", "1.7.8", "1.8.2", "1.8.3", "1.8.4"),
                "SenviaOS/app/src/main/java/com/senvia/workspace/log/SenviaActivityLog.kt" to listOf("1.0.8", "1.2.2", "1.2.9", "1.7.8", "1.8.2", "1.8.3", "1.8.4"),
            )
            for ((rel, badList) in staleTargets) {
                val content = java.io.File(repoRoot, rel).readText(Charsets.UTF_8)
                for (bad in badList) {
                    assertFalse("Stale version '$bad' found in $rel", content.contains(bad))
                }
            }
            val manifestTxt = java.io.File(repoRoot, "SenviaOS/app/src/main/assets/grove/manifest.json").readText(Charsets.UTF_8)
            val scrollBytes = java.io.File(repoRoot, "SenviaOS/app/src/main/assets/grove/scrolls/SCROLL_CONSOLE_BARITONE_VOCALIZER.md").readBytes()
            val scrollSha = java.security.MessageDigest.getInstance("SHA-256").digest(scrollBytes).joinToString("") { "%02x".format(it) }
            assertTrue("grove/manifest.json SHA-256 mismatch for SCROLL_CONSOLE_BARITONE_VOCALIZER.md (expected $scrollSha)", manifestTxt.contains(scrollSha))
        } finally {
            com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome = prevBiome
            com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId = prevHeritage
        }
    }

    @Test
    fun twentyThreeLanguagesAsianAndAfricanLocalesAndTtsAliases() {
        val loc = com.senvia.workspace.config.SenviaLocaleManager
        assertEquals(33, loc.ALL_LANGUAGES.size)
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
            "SenviaOS/app/src/main/assets/docs/man/world_atlas_navigation.7.txt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/audio/SentiaMindTriadStatespaceAndLegend.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/grove/SenviaWorldAtlasAndNavigationLineage.kt",
            "SenviaOS/app/src/main/assets/docs/man/languages_reference.txt",
            "SenviaOS/app/src/main/assets/docs/man/senvia.1.txt",
            "SenviaOS/app/src/main/assets/docs/man/user_guide.7.txt",
            "SenviaOS/app/src/main/assets/docs/man/masters_arts_sciences.7.txt",
            "SenviaOS/app/src/main/assets/docs/man/cad_masters.7.txt",
            "SenviaOS/app/src/main/assets/docs/man/music_masters.7.txt",
            "linux/build_linux_distros.sh",
            "linux/senvia_cluster_mesh.py",
            "linux/os_builder/verify_os_builder.py",
            "SenviaOS/app/src/main/java/com/senvia/workspace/cad/SenviaCompositeImageModelingWorkflow.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/grove/SenviaSavannaIndiaAndCompositeRelief.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/grove/SenviaStewardshipCraftAndScriptorium.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/stylus/SenviaStylusCoreModelsAndEngine.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/stylus/SenviaStylusAdaptersAndBridges.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/stylus/SenviaStylusStudioOverlay.kt",
            "linux/senvia_stylus_studio.py",
            "docs/architecture/STYLUS_STUDIO_PLAN.md",
            "docs/architecture/INTEGRATED_CORE_PACKAGES_AUDIT.md",
            "docs/architecture/SHINBASHIRA_KERNEL_SPEC.md",
            "docs/architecture/tla_spec/SenviaAllocator.tla",
            "docs/architecture/proto/senvia_rpc.proto",
            "linux/src/senvia_tvm_shinbashira.c",
            "linux/proto/boot/boot_stage1.asm",
            "linux/proto/kernel/kernel.c",
            "linux/core_packages/visual_compiler/senvia_compile.py",
            "linux/core_packages/physical_compute/spectrum_manager.py",
            "linux/core_packages/senvia_config.json",
            "SenviaOS/app/src/main/java/com/senvia/workspace/core/SenviaIntegratedCorePackages.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/core/SenviaCorePackagesOverlay.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/core/SenviaRamSfsWorkspaceEngine.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/core/SenviaCustomRomForge.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/files/SenviaDiskIoAndTreemapStudio.kt",
            "rom_builder/build_senvia_rom.py",
            "rom_builder/README.md",
            "SenviaOS/app/src/main/java/com/senvia/workspace/grove/SanctuaryTraversalDropdownMenu.kt",
            "SenviaOS/app/src/main/assets/docs/man/shinbashira_core.7.txt",
        )) {
            assertTrue("Documented file missing on disk: $relPath", java.io.File(repoRoot, relPath).isFile)
        }
    }

    @Test
    fun europeanLanguagesSavannaIndiaAndCompositeImageWorkflowAudit() {
        // 1. 10 new European languages + ISO aliases + Greek & Ukrainian phonetic TTS fallbacks
        val loc = com.senvia.workspace.config.SenviaLocaleManager
        assertEquals(33, loc.ALL_LANGUAGES.size)
        for (code in listOf("nl", "pl", "el", "sv", "uk", "cs", "ro", "hu", "nb", "fi")) {
            val sp = loc.byCode(code)
            assertTrue("Missing European language $code", sp != null)
            assertTrue("$code greeting blank", sp!!.ttsReadyGreeting.isNotBlank())
        }
        assertEquals("nb", loc.byCode("no")?.code)
        assertEquals("el", loc.byCode("gre")?.code)
        assertEquals("nl", loc.byCode("dut")?.code)
        val grLat = com.senvia.workspace.audio.SenviaSystemTts.transliterateGreekForFallback("Ελληνικά Καλημέρα")
        val ukLat = com.senvia.workspace.audio.SenviaSystemTts.transliterateUkrainianCyrillicForFallback("Українська Доброго")
        assertTrue("Greek romanizer must yield Latin text ($grLat)", grLat.any { it in 'a'..'z' || it in 'A'..'Z' })
        assertTrue("Ukrainian romanizer must yield Latin text ($ukLat)", ukLat.any { it in 'a'..'z' || it in 'A'..'Z' })

        // 2. Savanna, Meghalaya Living Root & Deccan Temple biomes + Ellora/Meghalaya heritage grading + adapted fauna gating
        val prevBiome = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome
        val prevHeritage = com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId
        try {
            val sim = com.senvia.workspace.grove.SanctuaryGroveSimulation()
            val grading = com.senvia.workspace.grove.SenviaWorldHeritageAndSiteGrading
            val gate = com.senvia.workspace.grove.GroveSanctuaryFaunaUpgrades

            val coyote = sim.animalGraphs.firstOrNull { it.species.speciesId == "vulpes_canis_latrans" }
            val impala = sim.animalGraphs.firstOrNull { it.species.speciesId == "odocoileus_aepyceros_impala" }
            val chital = sim.animalGraphs.firstOrNull { it.species.speciesId == "odocoileus_axis_chital" }
            val peafowl = sim.animalGraphs.firstOrNull { it.species.speciesId == "ardea_pavo_cristatus" }
            assertTrue("Desert Coyote missing from simulation", coyote != null)
            assertTrue("Savanna Impala missing from simulation", impala != null)
            assertTrue("Indian Chital missing from simulation", chital != null)
            assertTrue("Indian Peafowl missing from simulation", peafowl != null)

            assertTrue(gate.isAnimalActiveInBiome(coyote!!, com.senvia.workspace.grove.GroveBiomeEnvironment.SONORAN_ARID_DESERT))
            assertFalse(gate.isAnimalActiveInBiome(coyote, com.senvia.workspace.grove.GroveBiomeEnvironment.PNW_SANCTUARY_FOREST))
            assertFalse(gate.isAnimalActiveInBiome(coyote, com.senvia.workspace.grove.GroveBiomeEnvironment.AFRICAN_ACACIA_SAVANNA))
            assertTrue(gate.isAnimalActiveInBiome(impala!!, com.senvia.workspace.grove.GroveBiomeEnvironment.AFRICAN_ACACIA_SAVANNA))
            assertTrue(gate.isAnimalActiveInBiome(chital!!, com.senvia.workspace.grove.GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE))
            assertTrue(gate.isAnimalActiveInBiome(peafowl!!, com.senvia.workspace.grove.GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST))

            for (hid in listOf("ellora_kailasa_rock_temple", "meghalaya_living_root_sanctuary")) {
                grading.activateHeritageOrBiomeSite(sim, hid)
                val fp = com.senvia.workspace.grove.SenviaEnterableBuildingInteriors.computePlacement(
                    sim.fieldRegistry,
                    com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome,
                    hid,
                )
                assertEquals("$hid center must be dry", 0f, sim.fieldRegistry.waterDepthAt(fp.centerX, fp.centerZ), 0.001f)
            }
        } finally {
            com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome = prevBiome
            com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId = prevHeritage
        }

        // 3. Composite Image Modeling workflow across all 3 watertight layouts + CAB-01 multi-part assembly
        val wf = com.senvia.workspace.cad.SenviaCompositeImageModelingWorkflow
        for (mode in com.senvia.workspace.cad.SenviaCompositeImageModelingWorkflow.CompositeEmbossLayoutMode.values()) {
            val res = wf.processCompositeImageWorkflow(
                sourcePathOrPreset = if (mode == com.senvia.workspace.cad.SenviaCompositeImageModelingWorkflow.CompositeEmbossLayoutMode.SOLID_DIFFUSION_BILATERAL_SHELL) "solid_diffusion_gear_housing" else "indian_temple_lotus_frieze",
                layoutMode = mode,
                materialId = "mat:basalt",
                envelopeMm = 480f,
                embossMm = 44f,
            )
            assertTrue("${mode.id} must have >= 4 CAB parts", res.cabAssembly.components.size >= 4)
            assertTrue("${mode.id} embossed mesh must be watertight (open=${res.cabAssembly.cab01Audit.openBoundaryEdges})", res.cabAssembly.cab01Audit.watertight)
            assertTrue("${mode.id} must pass CAB-01 audit", res.cabAssembly.cab01Audit.cab01Passed)
            assertTrue("${mode.id} paint layer 0 must be populated", res.paintDoc.layers[0].any { (it ushr 24) > 0 })
        }
        val creativeSrc = java.io.File(
            "src/main/java/com/senvia/workspace/webui/SentiaNavigableBackendAndCreativity.kt",
        ).readText()
        assertTrue(
            "Sentia tool schema must expose composite_image_to_cab_cad_workflow",
            creativeSrc.contains(".put(\"name\", \"composite_image_to_cab_cad_workflow\")"),
        )
    }

    @Test
    fun openWorldEighteenAreasCraftLineageAndStylusStudioSsd001Audit() {
        val prevBiome = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome
        val prevHeritage = com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId
        val prevSx = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.sectorX
        val prevSz = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.sectorZ
        val prevWood = com.senvia.workspace.grove.SanctuaryStewardshipQuestEngine.carriedWoodLogs
        try {
            // 1. Auto-heritage gateway sync across all 9 heritage sectors inside the 6x3 world
            val sim = com.senvia.workspace.grove.SanctuaryGroveSimulation()
            val mgr = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
            val grading = com.senvia.workspace.grove.SenviaWorldHeritageAndSiteGrading
            val hostBiomes = com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.WORLD_HERITAGE_LOCALES
                .map { grading.hostBiomeForHeritage(it.id) }.toSet()
            assertEquals("Each of 9 heritage sites must have a unique dedicated host biome", 9, hostBiomes.size)

            mgr.loadOrGenerateSectorEntity(null, sim, 3, 0) // Giza
            assertEquals("giza_pyramid_complex", com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId)
            mgr.loadOrGenerateSectorEntity(null, sim, 4, 0) // Stonehenge
            assertEquals("stonehenge_sarsen_trilithon", com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId)
            mgr.loadOrGenerateSectorEntity(null, sim, 4, 1) // Jiangnan Woodblock Scriptorium
            assertEquals("jiangnan_woodblock_scriptorium", com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId)
            mgr.loadOrGenerateSectorEntity(null, sim, 0, 0) // PNW Forest clears heritage
            assertEquals(null, com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId)

            // 2. Complete Time & Materials Craft Lineage (Ch. 5-8)
            val craft = com.senvia.workspace.grove.SenviaStewardshipCraftAndScriptorium
            craft.resetAllForTests()
            com.senvia.workspace.grove.SanctuaryStewardshipQuestEngine.carriedWoodLogs = 2
            craft.executeCraftAction(null, "GATHER_FLAX") {}
            craft.stepTimers(7.0f) // Retting timer reaches 100%
            craft.executeCraftAction(null, "SPIN_FLAX_LINEN") {}
            craft.executeCraftAction(null, "WEAVE_LINEN_CLOTH") {}
            assertTrue("Flax -> linen weaving must complete", craft.linenWeavingCompleted && craft.wovenLinenCloth >= 1)

            craft.executeCraftAction(null, "COLLECT_EAGLE_FEATHER") {}
            craft.executeCraftAction(null, "CRAFT_QUILL_PEN") {}
            craft.executeCraftAction(null, "GATHER_RIVER_REED") {}
            craft.stepTimers(6.0f) // Reed curing timer reaches 100%
            craft.executeCraftAction(null, "CRAFT_REED_PEN") {}
            assertTrue("Both quill and reed qalam pens crafted", craft.hasQuillPen && craft.hasReedPen)

            craft.executeCraftAction(null, "MAKE_PAPER_SHEETS") {}
            craft.executeCraftAction(null, "BREW_CARBON_GALL_INK") {}
            craft.executeCraftAction(null, "WRITE_MANUSCRIPT_FOLIO") {}
            assertTrue("Manuscript folio written from crafted paper/ink/pen", craft.manuscriptFoliosWritten >= 1)

            craft.executeCraftAction(null, "CARVE_WOODBLOCK_MATRIX") {}
            craft.executeCraftAction(null, "COMPOSE_TYPESET_FORME") {}
            craft.executeCraftAction(null, "PULL_PRINTED_BROADSHEET") {}
            assertEquals("All 4 craft chapters complete", 4, craft.completedCraftChapterCount())

            // 3. Pure-Kotlin Senvia Stylus Studio (SSD-001) coordinate, palm rejection, nib, undo/redo, codec, SVG, CAD & consent checks
            val tfm = com.senvia.workspace.stylus.StylusViewportTransform(panXMm = 12f, panYMm = -8f, zoom = 1.5f, pxPerMm = 6f, worldMetersPerMm = 0.001f)
            val (cmX, cmY) = tfm.rawPxToCanvasMm(180f, 90f)
            val (pxBackX, pxBackY) = tfm.canvasMmToRawPx(cmX, cmY)
            assertEquals(180f, pxBackX, 0.01f); assertEquals(90f, pxBackY, 0.01f)
            val (wmX, wmY) = tfm.canvasMmToWorldM(cmX, cmY)
            val (mmBackX, mmBackY) = tfm.worldMToCanvasMm(wmX, wmY)
            assertEquals(cmX, mmBackX, 0.01f); assertEquals(cmY, mmBackY, 0.01f)

            val inp = com.senvia.workspace.stylus.StylusInputEngine()
            // Touch fallback works before any active stylus is seen
            assertTrue(inp.shouldAcceptSample(com.senvia.workspace.stylus.StylusRawSample(10f, 10f, 0.6f, 0f, 0f, 16f, 1000L, com.senvia.workspace.stylus.StylusInputSource.TOUCH_FINGER)))
            // Active stylus triggers palm holdoff rejecting finger ink inside 950ms window
            assertTrue(inp.shouldAcceptSample(com.senvia.workspace.stylus.StylusRawSample(20f, 20f, 0.7f, 0.3f, 0f, 4f, 2000L, com.senvia.workspace.stylus.StylusInputSource.ACTIVE_STYLUS)))
            assertFalse(inp.shouldAcceptSample(com.senvia.workspace.stylus.StylusRawSample(30f, 30f, 0.6f, 0f, 0f, 16f, 2200L, com.senvia.workspace.stylus.StylusInputSource.TOUCH_FINGER)))
            // Large palm rejected even without stylus
            val inp2 = com.senvia.workspace.stylus.StylusInputEngine()
            assertFalse(inp2.shouldAcceptSample(com.senvia.workspace.stylus.StylusRawSample(30f, 30f, 0.6f, 0f, 0f, 95f, 500L, com.senvia.workspace.stylus.StylusInputSource.TOUCH_FINGER)))

            val wThin = com.senvia.workspace.stylus.StylusInputEngine.computeNibStrokeWidthMm(com.senvia.workspace.stylus.StylusToolKind.RIVER_REED_QALAM, 0.25f, 0f, 0f, 0.66f)
            val wThick = com.senvia.workspace.stylus.StylusInputEngine.computeNibStrokeWidthMm(com.senvia.workspace.stylus.StylusToolKind.RIVER_REED_QALAM, 0.95f, 0.5f, 0f, 2.23f)
            assertTrue("Reed qalam broad edge must vary width ($wThin vs $wThick)", wThick > wThin * 2.0f)

            val sess = com.senvia.workspace.stylus.StylusDocumentSession("unit_ssd001", "SSD-001 Test Sheet")
            com.senvia.workspace.stylus.DefaultStylusGroveAdapter.loadCurriculumExercise(sess, "reed_qalam_flax_manuscript")
            val crcBefore = sess.stateDigestCrc32()
            sess.addGeometryEntity("dimension", 20f, 100f, 120f, 100f, 0.35f, 0xFF38BDF8.toInt())
            val crcAfter = sess.stateDigestCrc32()
            assertTrue(crcBefore != crcAfter)
            assertTrue(sess.undo()); assertEquals(crcBefore, sess.stateDigestCrc32())
            assertTrue(sess.redo()); assertEquals(crcAfter, sess.stateDigestCrc32())

            val encoded = com.senvia.workspace.stylus.StylusDocumentCodec.encodePortableJson(sess.snapshotNow())
            val decoded = com.senvia.workspace.stylus.StylusDocumentCodec.decodePortableJson(encoded)
            assertEquals(com.senvia.workspace.stylus.StylusDocumentCodec.SCHEMA_VERSION, decoded.schemaVersion)
            assertEquals(sess.totalStrokeCount(), decoded.layers.sumOf { it.strokes.size })
            assertEquals(sess.totalEntityCount(), decoded.layers.sumOf { it.entities.size })
            val svg = com.senvia.workspace.stylus.StylusDocumentCodec.exportSvg11(decoded)
            assertTrue("SVG must be valid XML 1.1", svg.startsWith("<?xml") && svg.contains("<svg") && svg.contains("100.0 mm"))

            // CAD adapter produces watertight 3D mesh passing CAB-01
            val cadRes = com.senvia.workspace.stylus.DefaultStylusCadSpatialAdapter.buildCadMeshFromLayer(null, sess, "lathe")
            assertTrue("Stylus -> CAD lathe must be watertight", cadRes.audit.watertight)

            // Consent gate blocks Alpheu-Vision until user explicitly opts in
            val vis = com.senvia.workspace.stylus.LocalConsentStylusVisionAdapter
            vis.userConsentGranted = false
            assertEquals("CONSENT_REQUIRED", vis.inspectDocument(sess).status)
            vis.userConsentGranted = true
            assertEquals("OK", vis.inspectDocument(sess).status)
            vis.userConsentGranted = false

            // Zero Android/org.json imports inside pure-Kotlin core
            val coreSrc = java.io.File("src/main/java/com/senvia/workspace/stylus/SenviaStylusCoreModelsAndEngine.kt").readText()
            assertFalse("Pure-Kotlin Stylus core must not import android.*", coreSrc.contains("import android."))
            assertFalse("Pure-Kotlin Stylus core must not import org.json.*", coreSrc.contains("import org.json."))

            // Sentia tool schema & QuickNav route check
            val routes = com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.CANONICAL_ROUTES.map { it.first }.toSet()
            assertTrue("QuickNav must include 'stylus'", "stylus" in routes)
            val creativeSrc = java.io.File("src/main/java/com/senvia/workspace/webui/SentiaNavigableBackendAndCreativity.kt").readText()
            assertTrue("Sentia must expose stylus_studio_compose_document", creativeSrc.contains(".put(\"name\", \"stylus_studio_compose_document\")"))
        } finally {
            com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome = prevBiome
            com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId = prevHeritage
            com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.sectorX = prevSx
            com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.sectorZ = prevSz
            com.senvia.workspace.grove.SanctuaryStewardshipQuestEngine.carriedWoodLogs = prevWood
            com.senvia.workspace.grove.SenviaStewardshipCraftAndScriptorium.resetAllForTests()
        }
    }

    @Test
    fun integratedCorePackagesTvmShinbashiraTlaSpectralAndKeepAudit() {
        val core = com.senvia.workspace.core.SenviaIntegratedCorePackages
        val bundle = core.runAllAudits(includeJni = false)
        assertTrue("TVM/VISA sandbox failed: ${bundle.tvm}", bundle.tvm.ok)
        assertEquals(1, bundle.tvm.snvaAcc)
        assertEquals(1, bundle.tvm.snvaMem7)
        assertEquals(1000, bundle.tvm.timeoutSteps)
        assertTrue(bundle.tvm.protectionFaultCaught)
        assertTrue(bundle.tvm.privilegeDropFaultCaught)
        assertTrue(bundle.tvm.directUnprivFaultCaught)

        assertTrue("Shinbashira failed: ${bundle.shinbashira}", bundle.shinbashira.ok)
        assertTrue("Jitter reduction must exceed 2.5x (${bundle.shinbashira.jitterReductionRatio})", bundle.shinbashira.jitterReductionRatio > 2.5)
        assertEquals(4, bundle.shinbashira.npuJobsCompleted)
        assertEquals(3, bundle.shinbashira.bloomKept)
        assertEquals(3, bundle.shinbashira.bloomPruned)

        assertTrue("TLA+ allocator failed: ${bundle.tla}", bundle.tla.ok)
        assertTrue(bundle.tla.tornWriteDetectedPreRecovery)
        assertTrue(bundle.tla.durableInvariantOk)

        assertTrue("SNV_SFS failed: ${bundle.snvSfs}", bundle.snvSfs.ok)
        assertEquals("0x534E56AA", bundle.snvSfs.magicHex)
        assertEquals("0xA3F1C9B7", bundle.snvSfs.seedHex)
        assertTrue(bundle.snvSfs.tamperDetected)

        assertTrue("SpectralALU failed: ${bundle.spectral}", bundle.spectral.ok)
        assertEquals(8, bundle.spectral.laneCount)
        assertTrue(bundle.spectral.replayParityOk)
        assertTrue("Kneser-Ney coherence must be positive", bundle.spectral.kneserNeyCoherence > 0.01)

        // Pure-Kotlin core invariant (no org.json / android imports)
        val coreSrc = java.io.File("src/main/java/com/senvia/workspace/core/SenviaIntegratedCorePackages.kt").readText()
        assertFalse("Pure-Kotlin core must not import org.json", coreSrc.contains("import org.json."))

        // Keep & Drive applicability classifier
        val ing = com.senvia.workspace.core.SenviaIntegratedCorePackages.SenviaKeepAndDrivePackageIngestor
        assertEquals(
            com.senvia.workspace.core.SenviaIntegratedCorePackages.PackageApplicabilityVerdict.SUPERSEDED_LEGACY_BINARY,
            ing.classifyItem("SenviaShell-v1.7.4-universal.apk", sizeBytes = 121_000_000L).verdict,
        )
        assertFalse(
            "Binary .zip PatchKit archives must never be marked ingestible as Keep notes",
            ing.classifyItem("SenviaOS-Android16-PatchKit.zip", sizeBytes = 4_200_000L).ingestible,
        )
        assertEquals(
            com.senvia.workspace.core.SenviaIntegratedCorePackages.PackageApplicabilityVerdict.NON_APPLICABLE_FOREIGN_ENGINE,
            ing.classifyItem("JitterCollector.cs", textSnippet = "class JitterCollector : MonoBehaviour").verdict,
        )
        assertEquals(
            com.senvia.workspace.core.SenviaIntegratedCorePackages.PackageApplicabilityVerdict.APPLICABLE_CORE_MODULE,
            ing.classifyItem("shinbashira_notes.md", textSnippet = "Shinbashira Kuramoto SWSR ring and SNV_SFS").verdict,
        )
        assertEquals(
            com.senvia.workspace.core.SenviaIntegratedCorePackages.PackageApplicabilityVerdict.KEEP_STYLUS_OR_GROVE_SCROLL,
            ing.classifyItem("keep_export.json", textSnippet = "Senvia Stylus Studio SSD-001 flax parchment").verdict,
        )
        assertEquals(
            com.senvia.workspace.core.SenviaIntegratedCorePackages.PackageApplicabilityVerdict.UNDETERMINED_ABSTAIN,
            ing.classifyItem("grocery_list.txt", textSnippet = "milk eggs carrots").verdict,
        )

        val (kTitle, kBody) = ing.extractKeepNoteText(
            """{"title":"Stylus Spec","textContent":"SSD-001 pressure curve\\nline 2"}""",
            "Stylus_Spec.json",
        )
        assertEquals("Stylus Spec", kTitle)
        assertTrue(kBody.contains("SSD-001 pressure curve"))

        // QuickNav route + Sentia tool + linux/core_packages version sync
        val routes = com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.CANONICAL_ROUTES.map { it.first }.toSet()
        assertTrue("QuickNav must include core_packages", "core_packages" in routes)
        val sentiaSrc = java.io.File("src/main/java/com/senvia/workspace/webui/SentiaNavigableBackendAndCreativity.kt").readText()
        assertTrue("Sentia must expose integrated_core_verify_or_ingest", sentiaSrc.contains(".put(\"name\", \"integrated_core_verify_or_ingest\")"))
        val cfgJson = java.io.File("../linux/core_packages/senvia_config.json").let { if (it.isFile) it else java.io.File("../../linux/core_packages/senvia_config.json") }.readText()
        assertTrue("linux/core_packages/senvia_config.json must be synced to 1.8.6", cfgJson.contains("\"version\": \"1.8.6\""))
    }

    @Test
    fun ramSfsModularWorkspaceVolumesAndSanctuaryTraversalDropdownAudit() {
        val ram = com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine
        val tmpDir = java.nio.file.Files.createTempDirectory("senvia_ramsfs_test_").toFile()
        try {
            ram.trimForMemoryPressure(null, emptySet())
            assertEquals(0L, ram.totalAllocatedBytes())

            val dbVol = ram.mountPack(com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.ModularSfsPackId.GROVE_DB_HOTCACHE, tmpDir)
            val simVol = ram.mountPack(com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.ModularSfsPackId.SANCTUARY_SECTOR_SIM, tmpDir)
            val sampleA = "works_v1:ALL\tEuclid\tFORMAL\n".toByteArray(Charsets.UTF_8)
            val sampleB = "{\"sectorX\":4,\"sectorZ\":1,\"biomeId\":\"JIANGNAN_MULBERRY\"}".toByteArray(Charsets.UTF_8)

            assertTrue(dbVol.putEntry("works_v1:ALL", sampleA, 0x04))
            assertTrue(simVol.putEntry("sec_sanctuary_prime_4_1", sampleB, 0x03))
            assertTrue(sampleA.contentEquals(dbVol.getEntry("works_v1:ALL")))
            assertTrue(sampleB.contentEquals(simVol.getEntry("sec_sanctuary_prime_4_1")))
            assertEquals(1L, dbVol.ramHits)

            // Flush & unmount -> allocated bytes drops to 0; re-mount hydrates cleanly
            val flushedFile = simVol.flushToDisk(tmpDir)
            assertTrue("Flushed .snvsfs file must exist", flushedFile.isFile && flushedFile.length() > 32L)
            assertEquals(2, ram.trimForMemoryPressure(tmpDir, emptySet()))
            assertEquals(0L, ram.totalAllocatedBytes())

            val reSim = ram.mountPack(com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.ModularSfsPackId.SANCTUARY_SECTOR_SIM, tmpDir)
            assertTrue("Hydrated .snvsfs entry must match verbatim", sampleB.contentEquals(reSim.getEntry("sec_sanctuary_prime_4_1")))

            // Tamper detection inside off-heap DirectByteBuffer
            assertTrue(reSim.flipFirstPayloadByteForTest("sec_sanctuary_prime_4_1"))
            assertTrue("Corrupted extent must be rejected & quarantined", reSim.getEntry("sec_sanctuary_prime_4_1") == null)
            assertEquals(1L, reSim.tamperRejections)

            // Pure-Kotlin invariant (zero org.json imports)
            val engineSrc = java.io.File("src/main/java/com/senvia/workspace/core/SenviaRamSfsWorkspaceEngine.kt").readText()
            assertFalse("SenviaRamSfsWorkspaceEngine must not import org.json", engineSrc.contains("import org.json."))

            // QuickNav route check
            val routes = com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.CANONICAL_ROUTES.map { it.first }.toSet()
            assertTrue("QuickNav must include ram_sfs", "ram_sfs" in routes)

            // Sanctuary Traversal Dropdown: all 18 biomes map to unique (sx, sz) with deterministic round-trip
            val allBiomes = com.senvia.workspace.grove.GroveBiomeEnvironment.values()
            assertEquals(18, allBiomes.size)
            val coordsSet = mutableSetOf<Pair<Int, Int>>()
            for (b in allBiomes) {
                val c = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.canonicalSectorCoordsForBiome(b)
                coordsSet.add(c)
                assertEquals(
                    "canonicalSectorCoordsForBiome($b) -> $c must round-trip",
                    b,
                    com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.deterministicSectorBiome(c.first, c.second),
                )
            }
            assertEquals("All 18 biomes must map to 18 distinct sectors", 18, coordsSet.size)

            // GroveSimulationView must use SanctuaryTraversalDropdownMenu.showDropdown instead of activeBiome.next()
            val gsvSrc = java.io.File("src/main/java/com/senvia/workspace/grove/GroveSimulationView.kt").readText()
            assertFalse("GroveSimulationView must not cycle biomes incrementally", gsvSrc.contains("activeBiome.next()"))
            assertTrue("GroveSimulationView must invoke SanctuaryTraversalDropdownMenu.showDropdown", gsvSrc.contains("SanctuaryTraversalDropdownMenu.showDropdown"))
        } finally {
            ram.trimForMemoryPressure(null, emptySet())
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun sentiaTriadStateSpaceVectorsScenariosAndLegendAudit() {
        val eng = com.senvia.workspace.audio.SentiaTriadStateSpaceEngine
        try {
            // 1. All 6 deterministic scenarios transition ENV[6D], USER[10D], SYS[6D] coherently
            for (sc in com.senvia.workspace.audio.SentiaTriadStateSpaceEngine.TriadTestScenario.values()) {
                val snap = eng.applyScenario(sc.id)
                assertEquals(sc.id, snap.activeScenarioId)
                assertEquals(6, snap.env.toFloatArray6().size)
                assertEquals(10, snap.user.attention10.size)
                assertEquals(6, snap.sys.toFloatArray6().size)
                for (v in snap.env.toFloatArray6()) assertTrue("ENV axis out of [0,1]: $v", v in 0f..1f)
                for (v in snap.user.attention10) assertTrue("USER axis out of [0,1]: $v", v in 0f..1f)
                for (v in snap.sys.toFloatArray6()) assertTrue("SYS axis out of [0,1]: $v", v in 0f..1f)
                assertTrue("Coherence out of [0,1]: ${snap.triadCoherence01}", snap.triadCoherence01 in 0f..1f)
                assertTrue("Entropy bits out of [0,3.33]: ${snap.user.attentionEntropyBits}", snap.user.attentionEntropyBits in 0f..3.33f)
                val j = snap.toJson()
                assertTrue(j.contains("\"env\":{") && j.contains("\"user\":{") && j.contains("\"sys\":{"))
            }
            val rainSnap = eng.applyScenario("outdoor_rain_walking")
            assertEquals("RAINING", rainSnap.env.skyWeather)
            assertEquals("OUTSIDE", rainSnap.env.enclosure)
            assertTrue("Walking outdoors must enable hands-free TTS", rainSnap.user.handsFreeTts)

            val lowBattSnap = eng.applyScenario("low_battery_mem_pressure")
            assertEquals("LOW_BATTERY", lowBattSnap.sys.healthState)
            assertEquals("COMPACT_LOW_RAM", lowBattSnap.sys.ecoTier)

            // 2. Legend covers ENV, USER, and SYS
            val panes = eng.LEGEND_SECTIONS.map { it.paneCode }.toSet()
            assertEquals(setOf("ENV", "USER", "SYS"), panes)
            assertTrue(eng.LEGEND_SECTIONS.all { it.items.size >= 4 })

            // 3. Pure-Kotlin invariant (zero org.json imports) & QuickNav route
            val src = java.io.File("src/main/java/com/senvia/workspace/audio/SentiaMindTriadStatespaceAndLegend.kt").readText()
            assertFalse("SentiaMindTriadStatespaceAndLegend must not import org.json", src.contains("import org.json."))
            val routes = com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.CANONICAL_ROUTES.map { it.first }.toSet()
            assertTrue("QuickNav must include sentia_mind", "sentia_mind" in routes)
        } finally {
            eng.applyScenario("live_auto")
        }
    }

    @Test
    fun worldAtlasGeodeticProjectionAndPrerequisiteLexicalDagAudit() {
        val atlas = com.senvia.workspace.grove.SenviaWorldAtlasAndNavigationLineage
        // 1. All 18 biomes project cleanly inside normalized canvas bounds for both Robinson and Orthographic projections
        assertEquals(18, atlas.LOCALE_PINS.size)
        for (pin in atlas.LOCALE_PINS) {
            val rob = atlas.projectPoint(pin.biome.latitudeDeg, pin.biome.longitudeDeg, com.senvia.workspace.grove.SenviaWorldAtlasAndNavigationLineage.AtlasProjection.ROBINSON, 0f, 0f, 100f, 50f)
            assertTrue("Robinson X out of bounds for ${pin.biome}: ${rob[0]}", rob[0] in -105f..105f)
            assertTrue("Robinson Y out of bounds for ${pin.biome}: ${rob[1]}", rob[1] in -55f..55f)
            val ort = atlas.projectPoint(pin.biome.latitudeDeg, pin.biome.longitudeDeg, com.senvia.workspace.grove.SenviaWorldAtlasAndNavigationLineage.AtlasProjection.ORTHOGRAPHIC, 0f, 0f, 100f, 100f, pin.biome.latitudeDeg, pin.biome.longitudeDeg)
            assertEquals("Centered orthographic pin must be visible", 1f, ort[2], 0.01f)
        }
        assertTrue("Historic nav routes must be populated", atlas.HISTORIC_NAVIGATION_ROUTES.size >= 4)
        assertTrue("Global comm links must be populated", atlas.GLOBAL_COMMUNICATIONS_LINKS.size >= 5)

        // 2. Prerequisite Lexical DAG integrity (acyclic, valid prereqIds, non-blank word & learned, paired OER witnesses)
        assertTrue("Prerequisite Lexical DAG failed integrity check", atlas.verifyPrerequisiteDagIntegrity())
        assertTrue(atlas.PREREQUISITE_LINEAGE_NODES.any { it.associatedWord.contains("mochlos") })
        assertTrue(atlas.PREREQUISITE_LINEAGE_NODES.any { it.associatedWord.contains("oikoumen") })

        // 3. Pure-Kotlin invariant, QuickNav route, new canonical library works, and Grove zero-ellipsis labels
        val src = java.io.File("src/main/java/com/senvia/workspace/grove/SenviaWorldAtlasAndNavigationLineage.kt").readText()
        assertFalse("SenviaWorldAtlasAndNavigationLineage must not import org.json", src.contains("import org.json."))
        val routes = com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.CANONICAL_ROUTES.map { it.first }.toSet()
        assertTrue("QuickNav must include atlas", "atlas" in routes)
        val libIds = com.senvia.workspace.grove.GroveCanonicalLibraryExpansion.EXPANDED_WORKS.map { it.workId }.toSet()
        for (req in listOf(
            "cartography.history_of_maps",
            "navigation.global_wayfinding_chronometer",
            "communications.telegraph_to_one_world",
            "mechanics.simple_machines_to_expressive_systems",
        )) {
            assertTrue("Missing canonical work $req", req in libIds)
        }
        val gsvSrc = java.io.File("src/main/java/com/senvia/workspace/grove/GroveSimulationView.kt").readText()
        assertTrue("Bottom chip must use compact Area label", gsvSrc.contains("flexChip(\"🧭 Area ▾\""))
        assertTrue("Bottom chip must use compact Tools label", gsvSrc.contains("flexChip(\"⚙ Tools ▾\""))
    }

    @Test
    fun avBeatSyncVdjAutoBpmAndLiveEqSampleRateInvarianceAudit() {
        // 1. Sample-accurate beat-locked AV Synth period alignment across BPMs & divisions
        val bpms = listOf(96, 122, 140)
        for (bpm in bpms) {
            val base16th = (44100.0 * 60.0) / (bpm.toDouble() * 4.0)
            for (div in com.senvia.workspace.audio.AvBeatDivision.values()) {
                val expected = base16th * div.sixteenthsPerTrigger
                assertEquals(
                    "AV period mismatch for $div @ $bpm BPM",
                    expected,
                    div.periodSamples(44100, bpm),
                    0.05,
                )
            }
        }
        assertTrue("AV beat-sync must default ON", com.senvia.workspace.audio.SenviaMasterBeatClock.avBeatSyncEnabled)

        // 2. VDJ onset-flux autocorrelation BPM detector accuracy (+-1.5 BPM across 4 tempos)
        val tmpDir = java.nio.file.Files.createTempDirectory("senvia_bpm_test").toFile()
        try {
            for (targetBpm in listOf(96f, 120f, 128f, 140f)) {
                val sr = 11025
                val frames = sr * 16
                val pcm = ShortArray(frames)
                val beatSamples = (sr.toDouble() * 60.0 / targetBpm.toDouble())
                var lfsr = 0xACE1u
                for (i in 0 until frames) {
                    val bp = i / beatSamples
                    val bi = bp.toInt()
                    val tSec = (bp - bi) * 60.0 / targetBpm.toDouble()
                    var s = kotlin.math.sin(2.0 * Math.PI * (52.0 * tSec + 2.8 * (1.0 - kotlin.math.exp(-tSec * 28.0)))) * kotlin.math.exp(-tSec * 22.0) * 0.80
                    if ((bi and 1) == 1 && tSec < 0.12) {
                        val lsb = lfsr and 1u; lfsr = lfsr shr 1; if (lsb != 0u) lfsr = lfsr xor 0xB400u
                        val noise = ((lfsr.toInt() and 0xFFFF) / 32768.0) - 1.0
                        s += noise * kotlin.math.exp(-tSec * 30.0) * 0.38
                    }
                    pcm[i] = (s.coerceIn(-0.98, 0.98) * 30000.0).toInt().toShort()
                }
                val det = com.senvia.workspace.audio.VdjAudioBpmDetector.detectFromMonoPcm16(pcm, pcm.size, sr)
                assertTrue("Expected BPM detection for $targetBpm BPM", det != null)
                assertTrue(
                    "Detected ${det!!.bpm} BPM too far from $targetBpm BPM (conf=${det.confidence01})",
                    kotlin.math.abs(det.bpm - targetBpm) <= 1.5f,
                )
                assertTrue("Expected confidence > 0.45 for $targetBpm BPM, got ${det.confidence01}", det.confidence01 > 0.45f)
            }
            assertEquals(128f, com.senvia.workspace.audio.VdjAudioBpmDetector.parseBpmHintFromText("sunset_groove_128bpm_master") ?: 0f, 0.01f)
            assertEquals(124f, com.senvia.workspace.audio.VdjAudioBpmDetector.parseBpmHintFromText("124.0") ?: 0f, 0.01f)
        } finally {
            tmpDir.deleteRecursively()
        }

        // 3. Live Audio EQ sample-rate invariance (16 kHz vs 48 kHz) & asymmetric millibel unity
        val eqProc = com.senvia.workspace.audio.SenviaLiveAudioEqProcessor
        for ((freqHz, expectedBand) in listOf(260.0 to 3, 3000.0 to 10)) {
            for (sr in listOf(16000, 48000)) {
                val pcm = ShortArray(1024) { i ->
                    (kotlin.math.sin(2.0 * Math.PI * freqHz * i / sr.toDouble()) * 16000.0).toInt().toShort()
                }
                val bands = eqProc.computeExactBands16(pcm, pcm.size, sr)
                var peakIdx = 0
                for (b in 1 until 16) if (bands[b] > bands[peakIdx]) peakIdx = b
                assertEquals("Freq $freqHz Hz at $sr Hz must peak on band $expectedBand (got $peakIdx)", expectedBand, peakIdx)
            }
        }
        val unityBuf = ShortArray(512) { i -> (kotlin.math.sin(2.0 * Math.PI * 120.0 * i / 48000.0) * 8000.0).toInt().toShort() }
        val unityRef = unityBuf.copyOf()
        eqProc.resetFlat()
        eqProc.processLivePcm16InPlace(unityBuf, unityBuf.size, 48000)
        assertTrue("0 dB Live EQ must be bit-exact unity bypass", unityRef.contentEquals(unityBuf))

        val boostBuf = unityRef.copyOf()
        val cutBuf = unityRef.copyOf()
        eqProc.liveLowGainDb = 12f
        eqProc.resetFilterState()
        eqProc.processLivePcm16InPlace(boostBuf, boostBuf.size, 48000)
        eqProc.liveLowGainDb = -12f
        eqProc.resetFilterState()
        eqProc.processLivePcm16InPlace(cutBuf, cutBuf.size, 48000)
        eqProc.resetFlat()
        val boostRms = kotlin.math.sqrt(boostBuf.drop(128).map { (it.toDouble() * it.toDouble()) }.average())
        val cutRms = kotlin.math.sqrt(cutBuf.drop(128).map { (it.toDouble() * it.toDouble()) }.average())
        assertTrue("Expected +12dB low boost ($boostRms) >> -12dB cut ($cutRms)", boostRms > cutRms * 3.0)

        assertEquals(0.toShort(), eqProc.mapNormalizedSliderToMillibels(0.50f, -10000, 1500, false))
        assertEquals((-10000).toShort(), eqProc.mapNormalizedSliderToMillibels(0.50f, -10000, 1500, true))

        // 4. Hard <100 declaration limit & pure-Kotlin check & dual-deck loop grid placement
        val helperSrc = java.io.File("src/main/java/com/senvia/workspace/audio/SenviaAudioBeatSyncAndBpmEngine.kt").readText()
        assertFalse("SenviaAudioBeatSyncAndBpmEngine must not import org.json", helperSrc.contains("import org.json."))
        val declRx = Regex("""\b(class|interface|object|fun)\s+""")
        val midiStudioDecls = declRx.findAll(java.io.File("src/main/java/com/senvia/workspace/audio/EngineEarMidiStudio.kt").readText()).count()
        assertTrue("EngineEarMidiStudio.kt exceeded 99 declarations: $midiStudioDecls", midiStudioDecls < 100)
        val vdjViewSrc = java.io.File("src/main/java/com/senvia/workspace/audio/EngineEarVdjViewsAndRenderer.kt").readText()
        val decksIdx = vdjViewSrc.indexOf("addView(decksRow)")
        val gridIdx = vdjViewSrc.indexOf("dualDeckLoopBeatgridView = VdjDualDeckLoopBeatgridView")
        assertTrue("Dual-deck loop beatgrid must be placed directly BELOW decksRow", decksIdx > 0 && gridIdx > decksIdx)
    }

    @Test
    fun potosKuramotoHeartEntrainmentAndConsentGovernanceTest() {
        val engine = com.senvia.workspace.audio.PotosBiometricEngine
        val osc = com.senvia.workspace.audio.PotosBiometricEngine.PotosKuramotoHeartEntrainer(
            initialSystemBpm = 72f,
            initialTargetUserBpm = 62f,
            couplingK = 2.4f,
        )
        // Step 6 seconds at 50 Hz -> system heart must converge & phase-lock onto user target BPM
        repeat(300) { osc.step(0.02f) }
        assertTrue("Expected phaseCoherence01 > 0.90 after 6s Kuramoto coupling (got ${osc.phaseCoherence01})", osc.phaseCoherence01 > 0.90f)
        assertTrue("Expected systemBpm close to 62 BPM (got ${osc.systemBpm})", kotlin.math.abs(osc.systemBpm - 62f) < 1.5f)
        assertTrue("Expected realistic dicrotic systole pulse range", osc.systolePulse01 in 0f..1.16f)

        // Tactile tap BPM estimation (4 taps spaced 800ms -> 75 BPM)
        val oscTap = com.senvia.workspace.audio.PotosBiometricEngine.PotosKuramotoHeartEntrainer()
        org.junit.Assert.assertNull(oscTap.recordTactilePulseTap(1000L))
        org.junit.Assert.assertNull(oscTap.recordTactilePulseTap(1800L))
        val bpm3 = oscTap.recordTactilePulseTap(2600L)
        org.junit.Assert.assertNotNull("3 taps should estimate BPM", bpm3)
        assertTrue("800ms interval should estimate ~75 BPM (got $bpm3)", kotlin.math.abs((bpm3 ?: 0f) - 75f) < 0.5f)

        // Verify abstain baseline never reports as live biometric
        assertFalse(com.senvia.workspace.audio.PotosBiometricEngine.PotosSignalSource.RESTING_COHERENCE_CADENCE.isLiveBiometric)
        assertTrue(com.senvia.workspace.audio.PotosBiometricEngine.PotosSignalSource.HARDWARE_HEART_SENSOR.isLiveBiometric)
        assertEquals(6, engine.VISOR_GLYPHS.size)
        assertEquals(com.senvia.workspace.audio.PotosBiometricEngine.PotosBootStage.SEED_IGNITION, engine.stageForProgress(0.05f))
        assertEquals(com.senvia.workspace.audio.PotosBiometricEngine.PotosBootStage.BIOMETRIC_ACQUISITION, engine.stageForProgress(0.30f))
        assertEquals(com.senvia.workspace.audio.PotosBiometricEngine.PotosBootStage.HEARTBEAT_PHASE_SYNC, engine.stageForProgress(0.55f))
        assertEquals(com.senvia.workspace.audio.PotosBiometricEngine.PotosBootStage.SHIMMERING_GLYPH_INVOCATION, engine.stageForProgress(0.80f))
        assertEquals(com.senvia.workspace.audio.PotosBiometricEngine.PotosBootStage.VISOR_COHERENT_LOCK, engine.stageForProgress(0.96f))

        val calmLight = engine.evaluatePsychologicalLight(bpm = 104f, coherence01 = 0.6f, isNightHour = false, isDeepFocus = false, isSleeping = false)
        assertTrue(calmLight.kelvinLabel.contains("2900K"))
        val duskLight = engine.evaluatePsychologicalLight(bpm = 64f, coherence01 = 0.9f, isNightHour = true, isDeepFocus = false, isSleeping = false)
        assertTrue(duskLight.kelvinLabel.contains("2200K"))
        val focusLight = engine.evaluatePsychologicalLight(bpm = 68f, coherence01 = 0.85f, isNightHour = false, isDeepFocus = true, isSleeping = false)
        assertTrue(focusLight.kelvinLabel.contains("5400K"))
        val potosSrc = java.io.File("src/main/java/com/senvia/workspace/audio/PotosBiometricBootAndVisor.kt").readText()
        assertFalse("PotosBiometricBootAndVisor must not import org.json", potosSrc.contains("import org.json."))
    }

    @Test
    fun multilanguageHomePagesBrandPhonemesAndConfigSpelledOutTest() {
        val i18n = com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes
        val allCodes = com.senvia.workspace.config.SenviaLocaleManager.ALL_LANGUAGES.map { it.code }
        assertEquals("Expected all 33 languages in SenviaLocaleManager", 33, allCodes.size)

        // All 33 languages must have full nav translations and brand phoneme entries
        for (code in allCodes) {
            val lex = i18n.BRAND_LEXICON[code]
            org.junit.Assert.assertNotNull("Missing brand phoneme lexicon for $code", lex)
            assertTrue("Empty senviaTtsPhoneme for $code", lex!!.senviaTtsPhoneme.isNotBlank())
            assertTrue("Empty sentiaTtsPhoneme for $code", lex.sentiaTtsPhoneme.isNotBlank())
            val nav = i18n.EXTRA_NAV_TRANSLATIONS[code]
            org.junit.Assert.assertNotNull("Missing nav translation map for $code", nav)
            for (k in listOf("shell", "keypad", "apps", "files", "grove", "terminal", "webui", "audio", "firewall", "config", "sims", "obd", "nav")) {
                assertTrue("Missing nav key '$k' for lang '$code'", !nav!![k].isNullOrBlank())
            }
        }

        // English must spell out "Config" / "CONFIG" (never "Cfg" / "CFG")
        assertEquals("Config", i18n.localizeNavTab("en", "config", "Cfg"))
        assertEquals("CONFIG", i18n.localizeHomeCanvasLabelForCode("en", "CFG"))
        assertEquals("CONFIG", i18n.localizeHomeCanvasLabelForCode("en", "CONFIG"))

        val navBarSrc = java.io.File("src/main/java/com/senvia/workspace/ui/WorkspaceNavBar.kt").readText()
        val rootJsonSrc = java.io.File("src/main/res/raw/senvia_root.json").readText()
        val homePatchSrc = java.io.File("src/main/java/com/senvia/workspace/shell/SenviaHomeLayoutPatch.kt").readText()
        assertFalse("WorkspaceNavBar must not contain \"Cfg\"", navBarSrc.contains("\"Cfg\""))
        assertTrue("WorkspaceNavBar must spell \"Config\"", navBarSrc.contains("\"Config\""))
        assertFalse("senvia_root.json must not contain \"CFG\"", rootJsonSrc.contains("\"CFG\""))
        assertTrue("senvia_root.json must spell \"CONFIG\"", rootJsonSrc.contains("\"CONFIG\""))
        assertFalse("SimpleShellHomeView must not contain \"⚙ Cfg\"", homePatchSrc.contains("⚙ Cfg"))

        // Within-page & emoji-prefixed translation checks across LTR and RTL
        assertEquals("הגדרות", i18n.localizeNavTab("he", "config", "Config"))
        assertEquals("⚙ הגדרות", i18n.translateUiText("he", "⚙ Config"))
        assertEquals("Config", i18n.localizeNavTab("es", "config", "Config"))
        assertEquals("▸ Expandir todo", i18n.translateUiText("es", "▸ Expand All"))
        assertEquals("Ρυθμ", i18n.localizeNavTab("el", "config", "Config"))
        assertEquals("Налаш", i18n.localizeNavTab("uk", "config", "Config"))

        // Contextual brand phoneme replacements must preserve dotted package IDs & file paths!
        val enPh = i18n.applyContextualBrandPhonemesForTts("Welcome to Senvia and Sentia inside com.senvia.workspace at /sdcard/Senvia/Config", "en")
        assertTrue("Standalone Senvia must become Sen-vee-ah: $enPh", enPh.contains("Sen-vee-ah"))
        assertTrue("Standalone Sentia must become Sen-tee-ah: $enPh", enPh.contains("Sen-tee-ah"))
        assertTrue("Package ID must stay untouched: $enPh", enPh.contains("com.senvia.workspace"))
        assertTrue("File path must stay untouched: $enPh", enPh.contains("/sdcard/Senvia/Config"))

        val hePh = i18n.applyContextualBrandPhonemesForTts("Senvia and Sentia", "he")
        assertTrue("Hebrew phoneme replacement failed: $hePh", hePh.contains("סֶנְוִיה") && hePh.contains("סֶנְטִיָה"))
        assertEquals("סנביה", i18n.adaptUiBrandTokens("Senvia", "he"))
        assertEquals("סנטיה", i18n.adaptUiBrandTokens("Sentia", "he"))
    }

    @Test
    fun potosPpgValidatorBleHrsParserAndZeroRetentionPrivacyTest() {
        val ppg = com.senvia.workspace.audio.PotosPpgSignalValidator
        ppg.resetBuffers()
        // 1. Ambient / non-finger frame rejected honestly as MEASURED_LOW_SQI_ABSTAIN
        val noFinger = ppg.ingestRgbMeanSample(80f, 75f, 72f, 1000L)
        assertFalse(noFinger.accepted)
        assertFalse(noFinger.fingerDetected)
        assertEquals(com.senvia.workspace.audio.PotosDataProvenance.MEASURED_LOW_SQI_ABSTAIN, noFinger.provenance)
        org.junit.Assert.assertNull(noFinger.bpm)

        // 2. Clean 1.15 Hz (69 BPM) red-dominant PPG series over 6s @ 20 Hz -> accepted with SQI >= 0.65 & HRV RMSSD
        ppg.resetBuffers()
        var lastEval: com.senvia.workspace.audio.PpgEvaluation? = null
        for (i in 0 until 120) {
            val tMs = 1000L + i * 50L
            val tSec = i * 0.05
            val red = (178.0 + 9.5 * kotlin.math.sin(2.0 * Math.PI * 1.15 * tSec) + 2.0 * kotlin.math.sin(4.0 * Math.PI * 1.15 * tSec - 0.6)).toFloat()
            lastEval = ppg.ingestRgbMeanSample(red, 36f, 22f, tMs)
        }
        org.junit.Assert.assertNotNull(lastEval)
        assertTrue("Clean 69 BPM PPG should be accepted: $lastEval", lastEval!!.accepted)
        assertEquals(com.senvia.workspace.audio.PotosDataProvenance.MEASURED_VALIDATED, lastEval.provenance)
        assertTrue("Expected SQI >= 0.65 (got ${lastEval.sqi01})", lastEval.sqi01 >= 0.65f)
        assertTrue("Expected BPM near 69 (got ${lastEval.bpm})", kotlin.math.abs((lastEval.bpm ?: 0f) - 69f) < 6f)
        org.junit.Assert.assertNotNull("Expected HRV RMSSD", lastEval.hrvRmssdMs)

        // 3. Noisy erratic red series -> rejected honestly (LOW SQI ABSTAIN, bpm = null)
        ppg.resetBuffers()
        var noisyEval: com.senvia.workspace.audio.PpgEvaluation? = null
        for (i in 0 until 120) {
            val tMs = 1000L + i * 50L
            val spike = if (i in setOf(10, 19, 44, 52, 79, 88, 108)) 38f else -4f
            noisyEval = ppg.ingestRgbMeanSample(170f + spike, 32f, 20f, tMs)
        }
        assertFalse("Erratic noisy PPG must abstain: $noisyEval", noisyEval!!.accepted)
        assertEquals(com.senvia.workspace.audio.PotosDataProvenance.MEASURED_LOW_SQI_ABSTAIN, noisyEval.provenance)
        org.junit.Assert.assertNull(noisyEval.bpm)
        ppg.resetBuffers()

        // 4. BLE GATT 0x2A37 parser: UINT8 HR + contact detected + energy expended + 2 RR intervals (1/1024s)
        val rr1 = 870 // ~849.6 ms
        val rr2 = 890 // ~869.1 ms
        val pktValid = byteArrayOf(
            0x1E.toByte(), // bit1-2=11 contact ok, bit3=1 energy, bit4=1 RR
            70.toByte(),
            0x34.toByte(), 0x01.toByte(), // energy skipped (308 kJ)
            (rr1 and 0xFF).toByte(), ((rr1 shr 8) and 0xFF).toByte(),
            (rr2 and 0xFF).toByte(), ((rr2 shr 8) and 0xFF).toByte(),
        )
        val bleOk = com.senvia.workspace.audio.PotosBleHrsParser.parseBleHrmPacket(pktValid)
        org.junit.Assert.assertNotNull(bleOk)
        assertEquals(70, bleOk!!.heartRateBpm)
        assertTrue(bleOk.sensorContactSupported && bleOk.sensorContactDetected)
        assertEquals(308, bleOk.energyExpendedKj)
        assertEquals(2, bleOk.rrIntervalsMs.size)
        org.junit.Assert.assertNotNull(bleOk.hrvRmssdMs)
        assertEquals(com.senvia.workspace.audio.PotosDataProvenance.MEASURED_VALIDATED, bleOk.provenance)

        // Contact supported but NOT detected -> must abstain
        val pktNoContact = byteArrayOf(0x04.toByte(), 72.toByte())
        val bleBad = com.senvia.workspace.audio.PotosBleHrsParser.parseBleHrmPacket(pktNoContact)
        org.junit.Assert.assertNotNull(bleBad)
        assertEquals(com.senvia.workspace.audio.PotosDataProvenance.MEASURED_LOW_SQI_ABSTAIN, bleBad!!.provenance)

        // 5. Zero-retention privacy guard catches legacy key & biometric dump files
        val priv = com.senvia.workspace.audio.PotosPrivacyAndRetentionGuard
        val badAudit = priv.auditZeroRetentionKeysAndFiles(
            prefKeys = setOf("potos_consent_mode", "potos_manual_target_bpm"),
            fileNames = listOf("ok.json", "ppg_session_01.csv"),
        )
        assertFalse(badAudit.compliant)
        assertTrue(badAudit.legacyKeyPresent)
        assertTrue("ppg_session_01.csv" in badAudit.persistedBiometricFiles)
        val cleanAudit = priv.auditZeroRetentionKeysAndFiles(
            prefKeys = setOf("potos_consent_mode", "potos_comm_style", "potos_adaptive_light_enabled"),
            fileNames = listOf("senvia_custom_pages.json"),
        )
        assertTrue("Clean prefs/files must pass zero-retention audit: $cleanAudit", cleanAudit.compliant)

        // Verify source no longer writes KEY_MANUAL_TARGET_BPM
        val visorSrc = java.io.File("src/main/java/com/senvia/workspace/audio/PotosBiometricBootAndVisor.kt").readText()
        assertFalse("PotosBiometricBootAndVisor must not contain KEY_MANUAL_TARGET_BPM", visorSrc.contains("KEY_MANUAL_TARGET_BPM"))
        val sensorSrc = java.io.File("src/main/java/com/senvia/workspace/audio/PotosSensorValidationAndPrivacy.kt").readText()
        assertFalse("PotosSensorValidationAndPrivacy must not import org.json", sensorSrc.contains("import org.json."))
    }

    @Test
    fun potosFourSpokeCoordinationHubAndGapRegistryTest() {
        val hub = com.senvia.workspace.audio.PotosHumanCoordinationHub
        try {
            // 1. Lux normalization & staleness guard
            hub.injectLuxForTest(-1f)
            org.junit.Assert.assertNull(hub.measuredLux01OrNull())
            hub.injectLuxForTest(250f, System.currentTimeMillis())
            val lNorm = hub.measuredLux01OrNull()
            org.junit.Assert.assertNotNull(lNorm)
            assertTrue("250 lux should normalize inside (0.4, 0.9): $lNorm", lNorm!! in 0.4f..0.9f)
            hub.injectLuxForTest(250f, System.currentTimeMillis() - 60_000L)
            org.junit.Assert.assertNull("Stale lux > 30s must return null", hub.measuredLux01OrNull())

            // 2. TTS rate multiplier clamped strictly to [0.90, 1.04] and calms on validated elevated HR
            assertEquals(1.00f, hub.computeTtsRateMultiplier(com.senvia.workspace.audio.PotosHumanCoordinationHub.PotosCommunicationStyle.NEUTRAL_BALANCED, com.senvia.workspace.audio.PotosDataProvenance.SIMULATED_OR_PREDEFINED, 64f), 0.001f)
            assertEquals(0.90f, hub.computeTtsRateMultiplier(com.senvia.workspace.audio.PotosHumanCoordinationHub.PotosCommunicationStyle.CALM_LOW_STIMULATION, com.senvia.workspace.audio.PotosDataProvenance.SIMULATED_OR_PREDEFINED, 64f), 0.001f)
            assertEquals(0.94f, hub.computeTtsRateMultiplier(com.senvia.workspace.audio.PotosHumanCoordinationHub.PotosCommunicationStyle.CONCISE_ANALYTICAL, com.senvia.workspace.audio.PotosDataProvenance.MEASURED_VALIDATED, 108f), 0.001f)
            assertEquals(1.04f, hub.computeTtsRateMultiplier(com.senvia.workspace.audio.PotosHumanCoordinationHub.PotosCommunicationStyle.CONCISE_ANALYTICAL, com.senvia.workspace.audio.PotosDataProvenance.SIMULATED_OR_PREDEFINED, 108f), 0.001f)

            // 3. Audio BPM lock refuses low-SQI signals
            org.junit.Assert.assertNull(com.senvia.workspace.audio.SenviaMasterBeatClock.syncMasterBpmToValidatedPotosHeart(82f, 0.45f))
            val prevBpm = com.senvia.workspace.audio.EngineEarMidiEngine.bpm
            try {
                val synced = com.senvia.workspace.audio.SenviaMasterBeatClock.syncMasterBpmToValidatedPotosHeart(78f, 0.88f)
                assertEquals(78f, synced ?: 0f, 0.1f)
            } finally {
                com.senvia.workspace.audio.SenviaMasterBeatClock.syncMidiAndAvToBpm(prevBpm.toFloat())
            }

            // 4. Triad JSON carries provenance fields
            val snapJson = com.senvia.workspace.audio.SentiaTriadStateSpaceEngine.captureSnapshot(null, 0.2f).toJson()
            assertTrue("Triad env JSON must emit luxProvenance", snapJson.contains("\"luxProvenance\":"))
            assertTrue("Triad sys JSON must emit heartProvenance", snapJson.contains("\"heartProvenance\":"))

            // 5. Pure Kotlin & Gap Registry docs registered
            val hubSrc = java.io.File("src/main/java/com/senvia/workspace/audio/PotosHumanCoordinationHub.kt").readText()
            assertFalse("PotosHumanCoordinationHub must not import org.json", hubSrc.contains("import org.json."))
            val docsSrc = java.io.File("src/main/java/com/senvia/workspace/docs/SenviaDocsAndRegistry.kt").readText()
            assertTrue("SenviaDocsAndRegistry must list potos_gap_registry.7.txt", docsSrc.contains("docs/man/potos_gap_registry.7.txt"))
            assertTrue("potos_gap_registry.7.txt must exist", java.io.File("src/main/assets/docs/man/potos_gap_registry.7.txt").isFile)
            val rootDir = java.io.File("..").let { if (java.io.File(it, "docs").isDirectory) it else java.io.File("../..") }
            assertTrue("docs/POTOS_TO_SENVIAOS_GAP_REGISTRY.md must exist", java.io.File(rootDir, "docs/POTOS_TO_SENVIAOS_GAP_REGISTRY.md").isFile)
        } finally {
            hub.injectLuxForTest(-1f)
        }
    }

    @Test
    fun potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest() {
        val repoRoot = java.io.File("..").let { if (java.io.File(it, "docs").isDirectory) it else java.io.File("../..") }
        val reg = com.senvia.workspace.audio.PotosConceptTraceabilityRegistry
        assertEquals(18, reg.DOMAINS_18.size)
        val errors = reg.verifyRegistryAgainstWorkspace(repoRoot)
        assertTrue("18-domain traceability registry errors: $errors", errors.isEmpty())

        // P0.1: Synthetic system-health pulse strictly separated from tactile and validated biological readings
        val pe = com.senvia.workspace.audio.PotosBiometricEngine
        assertEquals(
            com.senvia.workspace.audio.PotosBiometricEngine.HeartDisplayMode.SYNTHETIC_SYSTEM_HEALTH,
            pe.resolveHeartDisplayMode(com.senvia.workspace.audio.PotosDataProvenance.SIMULATED_OR_PREDEFINED),
        )
        assertEquals(
            com.senvia.workspace.audio.PotosBiometricEngine.HeartDisplayMode.SYNTHETIC_SYSTEM_HEALTH,
            pe.resolveHeartDisplayMode(com.senvia.workspace.audio.PotosDataProvenance.MEASURED_LOW_SQI_ABSTAIN),
        )
        assertEquals(
            com.senvia.workspace.audio.PotosBiometricEngine.HeartDisplayMode.TACTILE_USER_CADENCE,
            pe.resolveHeartDisplayMode(com.senvia.workspace.audio.PotosDataProvenance.USER_TACTILE_OR_DECLARED),
        )
        assertEquals(
            com.senvia.workspace.audio.PotosBiometricEngine.HeartDisplayMode.VALIDATED_BIOMETRIC_SENSOR,
            pe.resolveHeartDisplayMode(com.senvia.workspace.audio.PotosDataProvenance.MEASURED_VALIDATED),
        )
        assertEquals("SYS•SYN", com.senvia.workspace.audio.PotosBiometricEngine.HeartDisplayMode.SYNTHETIC_SYSTEM_HEALTH.paneHeader)

        // P0.2: Memory privacy guard blocks biometrics always, blocks passive wellbeing cues, uses app-private storage
        val mem = com.senvia.workspace.audio.SentiaUserMemoryAndCareEngine
        org.junit.Assert.assertNull(mem.sanitizeOrRejectSensitiveMemory("Heart rate 74 BPM resting", isExplicitUserCommand = true))
        org.junit.Assert.assertNull(mem.sanitizeOrRejectSensitiveMemory("HRV 42ms RMSSD today", isExplicitUserCommand = true))
        org.junit.Assert.assertNull(mem.sanitizeOrRejectSensitiveMemory("Recent wellbeing/activity note: I am exhausted", isExplicitUserCommand = false))
        org.junit.Assert.assertNull(mem.sanitizeOrRejectSensitiveMemory("I feel stressed today", isExplicitUserCommand = false))
        org.junit.Assert.assertNotNull(mem.sanitizeOrRejectSensitiveMemory("Prefers dark cyan theme", isExplicitUserCommand = true))
        org.junit.Assert.assertNotNull(mem.sanitizeOrRejectSensitiveMemory("Working on Salish canoe CAD", isExplicitUserCommand = false))
        val userHeartSrc = java.io.File("src/main/java/com/senvia/workspace/audio/SentiaUserStateAndSystemHeart.kt").readText()
        assertTrue("Memory must store in app-private filesDir/sentia_memory", userHeartSrc.contains("File(context.applicationContext.filesDir, \"sentia_memory\")"))
        assertTrue("Passive memory consent must default false", userHeartSrc.contains("getBoolean(KEY_PASSIVE_CONSENT, false)"))

        // Domain 3 & 15: User-state manual override precedence & indoor driving clearance
        val u = com.senvia.workspace.audio.SentiaUserStateModel()
        val m = com.senvia.workspace.audio.SentiaSituationalMind()
        try {
            u.setManualStateOverride(com.senvia.workspace.audio.SentiaUserStateModel.OccupationState.SLEEPING)
            u.evaluateAndRender(m, false)
            assertTrue(u.shouldMuteAudibleChimes())
            u.setManualStateOverride(com.senvia.workspace.audio.SentiaUserStateModel.OccupationState.DRIVING)
            u.evaluateAndRender(m, false)
            assertTrue(u.prefersHandsFreeTts())
            assertTrue(u.shouldDeferNonCriticalPrompts())
        } finally {
            u.setManualStateOverride(null)
        }

        // Domain 12 & 14: Watertight composite 3D relief & Heritage UNKNOWN != OPEN
        val reliefRes = com.senvia.workspace.cad.SenviaCompositeImageModelingWorkflow.processCompositeImageWorkflow(
            sourcePathOrPreset = "indian_temple_lotus_frieze",
            layoutMode = com.senvia.workspace.cad.SenviaCompositeImageModelingWorkflow.CompositeEmbossLayoutMode.PLANAR_ARCHITECTURAL_FRIEZE,
            materialId = "mat:basalt",
            envelopeMm = 480f,
            embossMm = 44f,
        )
        assertEquals("Composite 3D relief must be watertight", 0, reliefRes.cabAssembly.cab01Audit.openBoundaryEdges)
        assertTrue(com.senvia.workspace.grove.PotosHeritageGovernance.ConsentState.UNKNOWN != com.senvia.workspace.grove.PotosHeritageGovernance.ConsentState.OPEN)

        // UI Quirk Regression Guard: all 3 reader overlays apply status_bar_height + WindowInsets padding
        for (rel in listOf(
            "src/main/java/com/senvia/workspace/docs/SenviaDocsAndRegistry.kt",
            "src/main/java/com/senvia/workspace/grove/PotosHeritageDocumentReader.kt",
            "src/main/java/com/senvia/workspace/grove/GroveLocusReaderOverlay.kt",
        )) {
            val txt = java.io.File(rel).readText()
            assertTrue("$rel must apply status_bar_height padding", txt.contains("status_bar_height"))
            assertTrue("$rel must install setOnApplyWindowInsetsListener", txt.contains("setOnApplyWindowInsetsListener"))
        }
    }

    @Test
    fun brailleTranslationPerkinsHidParallelAndSalienceAdvisementGateTest() {
        val br = com.senvia.workspace.hardware.SenviaBrailleTranslationCore
        val wire = com.senvia.workspace.hardware.SenviaBrailleTranslationCore.BrailleWireProtocol
        val pk = com.senvia.workspace.hardware.SenviaBrailleTranslationCore.PerkinsChordEngine
        val gate = com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate
        val g1 = com.senvia.workspace.hardware.SenviaBrailleTranslationCore.BrailleGradeMode.UEB_GRADE_1
        val g2 = com.senvia.workspace.hardware.SenviaBrailleTranslationCore.BrailleGradeMode.UEB_GRADE_2
        val brf8 = com.senvia.workspace.hardware.SenviaBrailleTranslationCore.BrailleGradeMode.COMPUTER_8DOT_BRF
        val intl = com.senvia.workspace.hardware.SenviaBrailleTranslationCore.BrailleGradeMode.INTERNATIONAL_MULTISCRIPT

        // 1. UEB Grade 1 round-trip with capitals, numbers, and literary punctuation
        val g1Sample = "Hello World! 2026 (test/ok)."
        val g1Cells = br.translateToBrailleCells(g1Sample, g1)
        assertEquals(g1Sample, br.translateFromBrailleCells(g1Cells, g1))

        // 2. UEB Grade 2 contractions round-trip & shrink cell count
        val g2Sample = "The Sanctuary Grove welcomes blind stewards with Braille and voice."
        val g2Cells = br.translateToBrailleCells(g2Sample, g2)
        assertTrue("Grade 2 must contract ($g2Sample): ${g2Cells.size} vs ${g2Sample.length}", g2Cells.size < g2Sample.length)
        assertEquals(g2Sample, br.translateFromBrailleCells(g2Cells, g2))

        val wsSample = "can you go with the dog and for people"
        val wsCells = br.translateToBrailleCells(wsSample, g2)
        assertEquals(wsSample, br.translateFromBrailleCells(wsCells, g2))

        // 3. 8-dot Computer / .BRF lossless round-trip on paths/code/mixed case/digits
        val codeSample = "/sdcard/Senvia/Config/a_b.kt:42"
        val codeCells = br.translateToBrailleCells(codeSample, brf8)
        assertEquals(codeSample, br.translateFromBrailleCells(codeCells, brf8))

        // 4. International multi-script mapping (Hebrew, Arabic, Greek, Cyrillic) produces non-empty raised dots
        for (sample in listOf("שלום", "مرحبا", "λογος", "привіт")) {
            val cells = br.translateToBrailleCells(sample, intl)
            assertTrue("Multi-script cells must be non-empty for $sample", cells.isNotEmpty() && cells.all { (it and 0x3F) != 0 })
        }

        // 5. Perkins chord + QWERTY home-row (F D S | J K L) + Dot 7 backspace
        assertEquals(br.DOT1 or br.DOT2 or br.DOT5, pk.qwertyKeysToDotMask(setOf('f', 'd', 'k'))) // 'h'
        val c1 = pk.applyChord(emptyList(), br.DOT1 or br.DOT2 or br.DOT5, g2)
        val c2 = pk.applyChord(c1.cells, br.DOT2 or br.DOT4, g2)
        assertEquals("hi", c2.translatedText)
        val cBksp = pk.applyChord(c2.cells, br.DOT7, g2)
        assertEquals("h", cBksp.translatedText)
        val cSp = pk.applyChord(c2.cells, 0, g2)
        assertEquals("hi", cSp.ttsEcho)

        // 6. Wire framing: OpenBraille 0x1B byte-doubling, USB-HID 0x41, routing key report & IEEE-1284 .BRF FF
        val baum = wire.frameOpenBrailleBaumSerial(intArrayOf(0x1B, 0x2E, 0x00))
        assertEquals(0x1B.toByte(), baum[0]); assertEquals(0x01.toByte(), baum[1]); assertEquals(0x03.toByte(), baum[2])
        assertEquals("0x1B payload byte must be doubled", 3, baum.count { it == 0x1B.toByte() })

        val hid = wire.frameUsbHidBrailleReport0x41(g2Cells.copyOf(40))
        assertEquals(0x01.toByte(), hid[0]); assertEquals(40.toByte(), hid[1]); assertEquals(42, hid.size)
        assertEquals(10, wire.parseUsbHidRoutingKeyReport(byteArrayOf(0x02, 0x00, 0x04)))

        val brfDoc = wire.formatParallelIeee1284BrfDocument(g2Sample.repeat(4), cols = 40, rowsPerPage = 10)
        assertTrue("BRF document must end with Form Feed 0x0C", brfDoc.last() == 0x0C.toByte())
        assertTrue("BRF document must contain CRLF", brfDoc.toString(Charsets.US_ASCII).contains("\r\n"))

        // 7. "Worth Saying" Salience & Advisement Gate laws
        gate.resetHistoryForTests()
        val now = 1_000_000L
        val quietCtx = com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UserReceptivityContext(
            com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.AdvisementPosture.MINIMAL_STEWARD,
            "SLEEP", true, true, 120f, 0, true, now,
        )
        val safetyDec = gate.evaluateWorthSaying(
            com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceCandidate(
                "batt_crit", com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceTier.SAFETY_CRITICAL,
                "Battery critical now", "Battery critical", 1f, 1f, 1f,
            ),
            quietCtx,
        )
        assertEquals(com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.AdvisementVerdict.SPEAK_AND_BRAILLE_NOW, safetyDec.verdict)

        val openCtx = com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UserReceptivityContext(
            com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.AdvisementPosture.BLIND_EYES_FREE_NAVIGATOR,
            "OPEN", false, false, 10f, 3, true, now,
        )
        assertEquals(
            com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.AdvisementVerdict.SUPPRESS_LOW_VALUE,
            gate.evaluateWorthSaying(
                com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceCandidate(
                    "t1", com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceTier.AMBIENT_TRIVIA,
                    "Fact", "Fact", 0.2f, 0.9f, 0f,
                ),
                openCtx,
            ).verdict,
        )
        assertEquals(
            com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.AdvisementVerdict.SUPPRESS_LOW_CERTAINTY,
            gate.evaluateWorthSaying(
                com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceCandidate(
                    "t2", com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceTier.PROACTIVE_ADVICE_OFFER,
                    "Guess", "Guess", 0.8f, 0.50f, 0.5f, "HEURISTIC_UNVERIFIED",
                ),
                openCtx,
            ).verdict,
        )
        val typingCtx = openCtx.copy(
            userIdleSec = 0.5f, repeatFrictionCount = 0,
            posture = com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.AdvisementPosture.MINIMAL_STEWARD,
        )
        assertTrue(
            gate.evaluateWorthSaying(
                com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceCandidate(
                    "t3", com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceTier.PROACTIVE_ADVICE_OFFER,
                    "Tip", "Tip", 0.65f, 0.85f, 0.4f,
                ),
                typingCtx, false,
            ).verdict != com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.AdvisementVerdict.SPEAK_AND_BRAILLE_NOW,
        )
        // High-confidence friction help emits during natural pause
        val offerDec = gate.evaluateWorthSaying(
            com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceCandidate(
                "pin_help", com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceTier.PROACTIVE_ADVICE_OFFER,
                "Would you like the ESP32 pinout checklist for safe wiring?", "ESP32 pinout checklist?", 0.90f, 0.92f, 0.72f,
            ),
            openCtx,
        )
        assertEquals(com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.AdvisementVerdict.SPEAK_AND_BRAILLE_NOW, offerDec.verdict)
        assertTrue("Braille summary must fit <= 40 cells", offerDec.braillePayload40.length <= 40)

        // Quiet music state routes tactile cue silently to Braille
        val musicCtx = com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UserReceptivityContext(
            com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.AdvisementPosture.BLIND_EYES_FREE_NAVIGATOR,
            "MUSIC", false, true, 12f, 3, true, now + 200_000L,
        )
        assertEquals(
            com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.AdvisementVerdict.BRAILLE_SILENT_CELLS_ONLY,
            gate.evaluateWorthSaying(
                com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceCandidate(
                    "pin_help_quiet", com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceTier.PROACTIVE_ADVICE_OFFER,
                    "ESP32 checklist", "ESP32 checklist", 0.92f, 0.95f, 0.80f,
                ),
                musicCtx,
            ).verdict,
        )

        // Immediate cooldown + 3-dismissal session mute
        assertEquals(
            com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.AdvisementVerdict.SUPPRESS_COOLDOWN_OR_BACKOFF,
            gate.evaluateWorthSaying(
                com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceCandidate(
                    "pin_help", com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceTier.PROACTIVE_ADVICE_OFFER,
                    "Tip", "Tip", 0.9f, 0.92f, 0.8f,
                ),
                openCtx.copy(nowMs = now + 5_000L),
            ).verdict,
        )
        repeat(3) { gate.recordUserDismissed("pin_help", now + 10_000L) }
        assertEquals(
            com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.AdvisementVerdict.SUPPRESS_COOLDOWN_OR_BACKOFF,
            gate.evaluateWorthSaying(
                com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceCandidate(
                    "pin_help", com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceTier.PROACTIVE_ADVICE_OFFER,
                    "Tip", "Tip", 0.9f, 0.92f, 0.8f,
                ),
                openCtx.copy(nowMs = now + 99_000_000L),
            ).verdict,
        )
        gate.resetHistoryForTests()

        // 8. Pure-Kotlin invariants & QuickNav / Sentia / Docs registration
        for (purePath in listOf(
            "src/main/java/com/senvia/workspace/hardware/SenviaBrailleTranslationAndProtocolCore.kt",
            "src/main/java/com/senvia/workspace/audio/SentiaSalienceAndAdvisementGate.kt",
        )) {
            val txt = java.io.File(purePath).readText()
            assertFalse("$purePath must not import android.*", txt.contains("import android."))
            assertFalse("$purePath must not import org.json.*", txt.contains("import org.json."))
        }
        val routes = com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.CANONICAL_ROUTES.map { it.first }.toSet()
        assertTrue("QuickNav must include 'braille'", "braille" in routes)
        val sentiaSrc = java.io.File("src/main/java/com/senvia/workspace/webui/SentiaNavigableBackendAndCreativity.kt").readText()
        assertTrue("Sentia must expose braille_and_advisement_bridge", sentiaSrc.contains("braille_and_advisement_bridge"))
        val docsSrc = java.io.File("src/main/java/com/senvia/workspace/docs/SenviaDocsAndRegistry.kt").readText()
        assertTrue("Docs must register braille_comms.7.txt", docsSrc.contains("docs/man/braille_comms.7.txt"))
        assertTrue("braille_comms.7.txt must exist", java.io.File("src/main/assets/docs/man/braille_comms.7.txt").isFile)
    }

    @Test
    fun watchThemesWalkableStairsPineLayersPerchedOwlAndLosEthologyTest() {
        // 1. Themes: 11 presets including 4 recovered reference themes + JSON files
        val presets = com.senvia.workspace.ui.SenviaThemePreset.values()
        assertTrue("Expected >= 11 theme presets, got ${presets.size}", presets.size >= 11)
        val repoRoot = java.io.File("..").let { if (java.io.File(it, "config").isDirectory) it else java.io.File("../..") }
        for (id in listOf("cognitive_hex_gold", "biolum_emerald", "parchment_amber", "alpheu_indigo")) {
            val found = com.senvia.workspace.ui.SenviaThemePreset.fromId(id)
            assertEquals("Theme lookup mismatch for $id", id, found.id)
            assertTrue("Missing theme JSON for $id", java.io.File(repoRoot, "config/themes/$id.json").isFile)
        }

        // 2. Watch faces: somatic 4-4-6 breath, ephemeris angles, Unicode Braille time
        assertEquals("INHALE", com.senvia.workspace.shell.SenviaWatchFaceAndHomeLayouts.somaticBreathState(2_000L).first)
        assertEquals("HOLD", com.senvia.workspace.shell.SenviaWatchFaceAndHomeLayouts.somaticBreathState(6_000L).first)
        assertEquals("EXHALE", com.senvia.workspace.shell.SenviaWatchFaceAndHomeLayouts.somaticBreathState(10_500L).first)
        val skyAngles = com.senvia.workspace.shell.SenviaWatchFaceAndHomeLayouts.celestialDialAngles(1_767_225_600_000L)
        assertEquals(5, skyAngles.size)
        assertTrue("Sun az must be finite", skyAngles[0].isFinite() && skyAngles[4] in 0.0..1.0)
        val brTime = com.senvia.workspace.shell.SenviaWatchFaceAndHomeLayouts.formatBrailleTime(14, 30)
        assertTrue("Braille time should contain U+2800..28FF cells: $brTime", brTime.any { it.code in 0x2800..0x28FF })

        // 3. Walkable modeled 3D stairs elevation monotonicity
        val fl = com.senvia.workspace.grove.WalkableStairFlight(
            id = "test_overlook", centerX = 10f, centerZ = 15f, axisIsZ = true,
            startCoord = 18f, endCoord = 15f, startY = 0f, endY = 1.65f, halfWidthM = 0.88f, stepCount = 10,
        )
        val yStart = com.senvia.workspace.grove.GroveWalkableStairsAndPerchedOwl.stairElevationAt(fl, 10f, 18f)!!
        val yMid = com.senvia.workspace.grove.GroveWalkableStairsAndPerchedOwl.stairElevationAt(fl, 10f, 16.5f)!!
        val yTop = com.senvia.workspace.grove.GroveWalkableStairsAndPerchedOwl.stairElevationAt(fl, 10f, 15f)!!
        assertTrue("Stair elevation must climb monotonically: $yStart -> $yMid -> $yTop", yStart < yMid && yMid < yTop && yTop >= 1.60f)
        assertEquals(null, com.senvia.workspace.grove.GroveWalkableStairsAndPerchedOwl.stairElevationAt(fl, 14f, 16.5f))

        // 4. Pine multi-layer retention & Owl anatomy/habitats
        assertTrue(com.senvia.workspace.grove.GroveWalkableStairsAndPerchedOwl.shouldKeepTreeSegmentGl(1, 300, true, 0.0f, 0.0f))
        assertTrue(com.senvia.workspace.grove.GroveWalkableStairsAndPerchedOwl.shouldKeepTreeSegmentGl(2, 420, true, 0.0f, 0.0f))
        val barredOwl = com.senvia.workspace.grove.GroveWalkableStairsAndPerchedOwl.buildSanctuaryOwl(
            "owl_barred_test", "Barred Owl", "strix_varia", 0xFF6B5B4A.toInt(), 0xFFD8CEBC.toInt(), 12f, 12f,
        )
        assertEquals(com.senvia.workspace.grove.AvianFlightActivityState.PERCHED, barredOwl.avianFlightState)
        assertEquals(9, barredOwl.bones.size)
        assertTrue(com.senvia.workspace.grove.GroveWalkableStairsAndPerchedOwl.isOwlActiveInBiome("strix_varia", com.senvia.workspace.grove.GroveBiomeEnvironment.PNW_SANCTUARY_FOREST))
        assertFalse(com.senvia.workspace.grove.GroveWalkableStairsAndPerchedOwl.isOwlActiveInBiome("strix_varia", com.senvia.workspace.grove.GroveBiomeEnvironment.SONORAN_ARID_DESERT))
        assertTrue(com.senvia.workspace.grove.GroveWalkableStairsAndPerchedOwl.isOwlActiveInBiome("tyto_alba", com.senvia.workspace.grove.GroveBiomeEnvironment.SONORAN_ARID_DESERT))

        // 5. 3D Line-of-Sight ray occlusion & species FOV cones
        val reg = com.senvia.workspace.grove.GroveFieldRegistry()
        val clearLos = com.senvia.workspace.grove.GroveFaunaLineOfSightAndEthology.hasClearLineOfSight(
            reg, null, 4f, 0.8f, 4f, 9f, 0.8f, 4f, libPresent = true, libCx = 20f, libCz = 20f,
        )
        assertTrue("Open clearing ray must be clear", clearLos.first)
        val wallLos = com.senvia.workspace.grove.GroveFaunaLineOfSightAndEthology.hasClearLineOfSight(
            reg, null, 15f, 0.8f, 20f, 25f, 0.8f, 20f, libPresent = true, libCx = 20f, libCz = 20f,
        )
        assertFalse("Ray passing through Stone Library must be blocked", wallLos.first)
        assertEquals("stone_library_wall", wallLos.second)
        assertTrue(
            com.senvia.workspace.grove.GroveFaunaLineOfSightAndEthology.speciesFovHalfAngleRad("sylvilagus_bachmani") >
                com.senvia.workspace.grove.GroveFaunaLineOfSightAndEthology.speciesFovHalfAngleRad("strix_varia"),
        )
    }

    @Test
    fun sentiaPtySshPsNetstatActiveTilesHomeAndAppLauncherTest() {
        val bridge = com.senvia.workspace.terminal.SentiaTerminalPtyAndSshBridge
        // 1. Command safety gate
        assertFalse(bridge.auditCommandSafety("rm -rf /").allowed)
        assertFalse(bridge.auditCommandSafety("mkfs.ext4 /dev/sda1").allowed)
        assertFalse(bridge.auditCommandSafety("dd if=/dev/zero of=/dev/block/sda").allowed)
        assertFalse(bridge.auditCommandSafety("reboot").allowed)
        assertFalse(bridge.auditCommandSafety("chmod -R 777 /").allowed)
        val okLow = bridge.auditCommandSafety("ps -a && uname -a")
        assertTrue(okLow.allowed && okLow.risk == "LOW")
        val okMed = bridge.auditCommandSafety("curl https://example.com")
        assertTrue(okMed.allowed && okMed.risk == "MEDIUM")

        // 2. SSH target parser
        val s1 = bridge.parseSshTarget("alice@192.168.1.10:2222")!!
        assertEquals("alice", s1.user); assertEquals("192.168.1.10", s1.host); assertEquals(2222, s1.port)
        val s2 = bridge.parseSshTarget("ssh://pi@senvia-pi.local:2200")!!
        assertEquals("pi", s2.user); assertEquals("senvia-pi.local", s2.host); assertEquals(2200, s2.port)
        val s3 = bridge.parseSshTarget("[::1]:2022 uname -a")!!
        assertEquals("::1", s3.host); assertEquals(2022, s3.port); assertEquals("uname -a", s3.remoteCommand)
        val s4 = bridge.parseSshTarget("127.0.0.1")!!
        assertEquals("root", s4.user); assertEquals("127.0.0.1", s4.host); assertEquals(22, s4.port)
        assertTrue(bridge.parseSshTarget("root@bad;host") == null)
        assertTrue(bridge.parseSshTarget("root@host:99999") == null)
        assertTrue(bridge.parseSshTarget("") == null)

        // 3. ANSI stripping
        assertEquals("hello\nworld", bridge.stripAnsiCodes("\u001B[32mhello\u001B[0m\r\nworld"))

        // 4. Canopy tile action & app/studio resolvers
        val ctrl = com.senvia.workspace.shell.SentiaSystemTilesHomeAndAppsController
        assertEquals(com.senvia.workspace.shell.SenviaActionId.TOGGLE_AI, ctrl.resolveCanopyTileAction("ai"))
        assertEquals(com.senvia.workspace.shell.SenviaActionId.OPEN_TERMINAL, ctrl.resolveCanopyTileAction("terminal"))
        assertEquals(com.senvia.workspace.shell.SenviaActionId.OPEN_FIREWALL, ctrl.resolveCanopyTileAction("open_firewall"))
        assertEquals(com.senvia.workspace.shell.SenviaActionId.OPEN_CONFIG, ctrl.resolveCanopyTileAction("cfg"))
        assertTrue(ctrl.resolveCanopyTileAction("nonexistent_xyz_tile") == null)

        val cands = listOf(
            com.senvia.workspace.shell.AppOrStudioCandidate("studio:grove", "Sanctuary Grove", "studio", "grove"),
            com.senvia.workspace.shell.AppOrStudioCandidate("studio:term", "Terminal", "studio", "term"),
            com.senvia.workspace.shell.AppOrStudioCandidate("app:com.example.calc", "Calculator", "app", "com.example.calc"),
            com.senvia.workspace.shell.AppOrStudioCandidate("app:com.example.grovehelper", "Grove Helper", "app", "com.example.grovehelper"),
        )
        assertEquals("studio:grove", ctrl.resolveBestAppOrStudio("grove", cands)?.id)
        assertEquals("app:com.example.calc", ctrl.resolveBestAppOrStudio("calculator", cands)?.id)
        assertEquals("studio:term", ctrl.resolveBestAppOrStudio("term", cands)?.id)
        assertTrue(ctrl.resolveBestAppOrStudio("zzzz_missing", cands) == null)

        // 5. Pre-dispatch intent classification
        val parser = com.senvia.workspace.webui.SentiaPreDispatchParser
        assertEquals(com.senvia.workspace.webui.SentiaPreDispatchParser.RequestIntent.DIRECT_SLASH_COMMAND, parser.classifyIntent("/ps -t"))
        assertEquals(com.senvia.workspace.webui.SentiaPreDispatchParser.RequestIntent.DIRECT_SLASH_COMMAND, parser.classifyIntent("/netstat"))
        assertEquals(com.senvia.workspace.webui.SentiaPreDispatchParser.RequestIntent.DIRECT_SLASH_COMMAND, parser.classifyIntent("/pty uname -a"))
        assertEquals(com.senvia.workspace.webui.SentiaPreDispatchParser.RequestIntent.DIRECT_SLASH_COMMAND, parser.classifyIntent("/ssh probe 127.0.0.1:22"))
        assertEquals(com.senvia.workspace.webui.SentiaPreDispatchParser.RequestIntent.DIRECT_SLASH_COMMAND, parser.classifyIntent("/tiles list"))
        assertEquals(com.senvia.workspace.webui.SentiaPreDispatchParser.RequestIntent.DIRECT_SLASH_COMMAND, parser.classifyIntent("/home status"))
        assertEquals(com.senvia.workspace.webui.SentiaPreDispatchParser.RequestIntent.DIRECT_SLASH_COMMAND, parser.classifyIntent("/apps"))
        assertEquals(com.senvia.workspace.webui.SentiaPreDispatchParser.RequestIntent.DIRECT_SLASH_COMMAND, parser.classifyIntent("/open term"))
        assertEquals(com.senvia.workspace.webui.SentiaPreDispatchParser.RequestIntent.SYSTEM_DIAGNOSTICS_OR_SHELL, parser.classifyIntent("show running processes"))
        assertEquals(com.senvia.workspace.webui.SentiaPreDispatchParser.RequestIntent.SYSTEM_DIAGNOSTICS_OR_SHELL, parser.classifyIntent("check netstat open sockets"))
        assertEquals(com.senvia.workspace.webui.SentiaPreDispatchParser.RequestIntent.HOMESCREEN_OR_TILES_CONTROL, parser.classifyIntent("switch theme to canopy"))
        assertEquals(com.senvia.workspace.webui.SentiaPreDispatchParser.RequestIntent.HOMESCREEN_OR_TILES_CONTROL, parser.classifyIntent("zero the imu"))
        assertEquals(com.senvia.workspace.webui.SentiaPreDispatchParser.RequestIntent.APP_DISCOVERY_OR_LAUNCH, parser.classifyIntent("open calculator"))
        assertEquals(com.senvia.workspace.webui.SentiaPreDispatchParser.RequestIntent.APP_DISCOVERY_OR_LAUNCH, parser.classifyIntent("list installed apps"))
        assertTrue(com.senvia.workspace.webui.SentiaPreDispatchParser.RequestIntent.APP_DISCOVERY_OR_LAUNCH != parser.classifyIntent("open world architecture notes"))

        // 6. Source-level wiring verification
        val newTools = listOf(
            "terminal_pty_and_ssh",
            "system_process_and_netstat_inspect",
            "homescreen_and_tiles_control",
            "apps_discover_and_launch",
        )
        val dispatchSrc = java.io.File("src/main/java/com/senvia/workspace/webui/SentiaEngineeringToolsAndDispatch.kt").readText()
        val creativeSrc = java.io.File("src/main/java/com/senvia/workspace/webui/SentiaNavigableBackendAndCreativity.kt").readText()
        val shellSrc = java.io.File("src/main/java/com/senvia/workspace/terminal/SenviaLocalShell.kt").readText()
        val adbSrc = java.io.File("src/main/java/com/senvia/workspace/shell/SenviaAllModulesAdbInspector.kt").readText()
        val autoSrc = java.io.File("src/main/java/com/senvia/workspace/terminal/TerminalAutocomplete.kt").readText()
        val ctlSrc = java.io.File("../tools/senvia_adb_ctl.sh").let { if (it.isFile) it else java.io.File("../../tools/senvia_adb_ctl.sh") }.readText()
        for (t in newTools) {
            assertTrue("dispatch missing $t", dispatchSrc.contains("\"$t\" ->"))
            assertTrue("schema missing $t", creativeSrc.contains(".put(\"name\", \"$t\")"))
        }
        assertTrue(shellSrc.contains("trimmed == \"pty\"") && shellSrc.contains("trimmed == \"home-ctl\"") && shellSrc.contains("trimmed == \"sentia\""))
        assertTrue(adbSrc.contains("ps_list") && adbSrc.contains("netstat_list") && adbSrc.contains("pty_exec") && adbSrc.contains("sentia_cmd:"))
        assertTrue(autoSrc.contains("\"home-ctl\"") && autoSrc.contains("\"netstat\"") && autoSrc.contains("\"sentia\""))
        assertTrue(ctlSrc.contains("ps_list") && ctlSrc.contains("netstat_list") && ctlSrc.contains("sentia_cmd:"))
    }

    @Test
    fun sqlNetworkClassifierWhoisPacketInspectDHashSimPauseAndPeaceTest() {
        val net = com.senvia.workspace.firewall.SenviaNetworkSqlAndWhoisEngine
        // 1. Deterministic type sorting & LLM-independent purpose rationale
        val haz = net.classifyTrafficAndInquirePurpose("com.bad.app", false, "TCP", "10.0.0.2:44000", "1.2.3.4", 4444, "ESTABLISHED", "LIVE_ACTIVE")
        val loop = net.classifyTrafficAndInquirePurpose("com.senvia.workspace", true, "TCP", "127.0.0.1:8022", "127.0.0.1", 8022, "LISTEN", "APPROVED")
        val lan = net.classifyTrafficAndInquirePurpose("com.senvia.workspace", true, "TCP", "192.168.1.5:8105", "192.168.1.20", 8105, "ESTABLISHED", "APPROVED")
        val dns = net.classifyTrafficAndInquirePurpose("com.example.dns", false, "UDP", "10.0.0.2:50000", "1.1.1.1", 53, "ACTIVE", "APPROVED", "Cloudflare Inc.")
        val tls = net.classifyTrafficAndInquirePurpose("com.example.web", false, "TCP", "10.0.0.2:50001", "140.82.114.4", 443, "ESTABLISHED", "APPROVED", "GitHub Inc.")
        val quic = net.classifyTrafficAndInquirePurpose("com.example.media", false, "UDP", "10.0.0.2:50002", "142.250.190.4", 443, "ACTIVE", "APPROVED", "Google LLC")
        val http = net.classifyTrafficAndInquirePurpose("com.example.old", false, "TCP", "10.0.0.2:50003", "93.184.216.34", 80, "ESTABLISHED", "PENDING")

        assertTrue(haz.trafficType.sortRank < loop.trafficType.sortRank)
        assertTrue(loop.trafficType.sortRank < lan.trafficType.sortRank)
        assertTrue(lan.trafficType.sortRank < dns.trafficType.sortRank)
        assertTrue(dns.trafficType.sortRank < tls.trafficType.sortRank)
        assertTrue(tls.trafficType.sortRank < quic.trafficType.sortRank)
        assertTrue(quic.trafficType.sortRank < http.trafficType.sortRank)
        for (inq in listOf(haz, loop, lan, dns, tls, quic, http)) {
            assertTrue(inq.inferredPurpose.isNotBlank() && inq.softwareRationale.isNotBlank())
        }
        assertTrue(haz.riskScore0to100 >= 80 && loop.riskScore0to100 <= 10)
        assertTrue(dns.inferredPurpose.contains("Cloudflare"))

        // 2. Packet header & occasional payload inspector (IPv4+TCP SYN, TLS ClientHello SNI, HTTP, DNS :53)
        fun ipv4Tcp(flags: Int, payload: ByteArray): ByteArray {
            val pkt = ByteArray(40 + payload.size)
            pkt[0] = 0x45
            pkt[9] = 6
            pkt[20] = 0xC0.toByte(); pkt[21] = 0x00 // src 49152
            pkt[22] = 0x01; pkt[23] = 0xBB.toByte() // dst 443
            pkt[32] = 0x50 // data offset 20
            pkt[33] = flags.toByte()
            payload.copyInto(pkt, 40)
            return pkt
        }
        val synHint = net.inspectPacketHeaderAndOccasionalPayload(ipv4Tcp(0x02, ByteArray(0)), 40)!!
        assertEquals("TCP", synHint.protocol); assertEquals(443, synHint.dstPort); assertTrue(synHint.tcpFlags.contains("SYN"))

        val sniHost = "senvia.local".toByteArray(Charsets.US_ASCII)
        val sniExt = byteArrayOf(0x00, 0x00, ((sniHost.size + 5) ushr 8).toByte(), (sniHost.size + 5).toByte(), ((sniHost.size + 3) ushr 8).toByte(), (sniHost.size + 3).toByte(), 0x00, (sniHost.size ushr 8).toByte(), sniHost.size.toByte()) + sniHost
        val chBody = byteArrayOf(0x03, 0x03) + ByteArray(32) + byteArrayOf(0x00, 0x00, 0x02, 0x13, 0x01, 0x01, 0x00, (sniExt.size ushr 8).toByte(), sniExt.size.toByte()) + sniExt
        val tlsRec = byteArrayOf(0x16, 0x03, 0x01, ((chBody.size + 4) ushr 8).toByte(), (chBody.size + 4).toByte(), 0x01, 0x00, (chBody.size ushr 8).toByte(), chBody.size.toByte()) + chBody
        val tlsHint = net.inspectPacketHeaderAndOccasionalPayload(ipv4Tcp(0x18, tlsRec), 40 + tlsRec.size)!!
        assertTrue("Expected SNI in '${tlsHint.payloadHint}'", tlsHint.payloadHint.contains("senvia.local"))

        val httpPayload = "GET /status HTTP/1.1\r\nHost: example.org\r\n\r\n".toByteArray(Charsets.US_ASCII)
        val httpHint = net.inspectPacketHeaderAndOccasionalPayload(ipv4Tcp(0x18, httpPayload), 40 + httpPayload.size)!!
        assertTrue(httpHint.payloadHint.contains("GET /status") && httpHint.payloadHint.contains("example.org"))

        val dnsPayload = ByteArray(12) + byteArrayOf(6) + "senvia".toByteArray(Charsets.US_ASCII) + byteArrayOf(3) + "org".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 0, 1, 0, 1)
        val dnsPkt = ByteArray(28 + dnsPayload.size).also { b ->
            b[0] = 0x45; b[9] = 17
            b[20] = 0xD0.toByte(); b[21] = 0x00
            b[22] = 0x00; b[23] = 53
            val uLen = 8 + dnsPayload.size
            b[24] = (uLen ushr 8).toByte(); b[25] = uLen.toByte()
            dnsPayload.copyInto(b, 28)
        }
        val dnsHint = net.inspectPacketHeaderAndOccasionalPayload(dnsPkt, dnsPkt.size)!!
        assertEquals("UDP", dnsHint.protocol); assertTrue("Expected QNAME in '${dnsHint.payloadHint}'", dnsHint.payloadHint.contains("senvia.org"))

        // 3. Offline CIDR seed + WHOIS text parser
        assertEquals("Loopback / Host IPC", net.lookupOfflineWhoisSeed("127.0.0.1")?.orgName)
        assertEquals("Private LAN RFC-1918", net.lookupOfflineWhoisSeed("192.168.1.10")?.orgName)
        assertEquals("AS13335", net.lookupOfflineWhoisSeed("1.1.1.1")?.asn)
        assertEquals("AS15169", net.lookupOfflineWhoisSeed("8.8.8.8")?.asn)
        assertEquals("AS36459", net.lookupOfflineWhoisSeed("140.82.114.4")?.asn)
        val parsed = net.parseWhoisResponseText(
            "CIDR: 198.51.100.0/24\nNetName: TEST-NET-2\nOrgName: Sanctuary Research Org\nOriginAS: AS64512\nCountry: US\n",
            "198.51.100.5",
            "whois.arin.net",
        )
        assertEquals("Sanctuary Research Org", parsed.orgName)
        assertEquals("AS64512", parsed.asn)
        assertEquals("198.51.100.0/24", parsed.cidr)
        assertEquals("US", parsed.country)

        // 4. Perceptual dHash64 & Hamming distance
        val pol = com.senvia.workspace.vision.SenviaCameraAndScreenshotPoller
        val w = 36; val h = 24
        val gradA = IntArray(w * h) { idx ->
            val x = idx % w
            val v = (x * 255) / (w - 1)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val gradB = IntArray(w * h) { idx ->
            val x = idx % w
            val v = ((w - 1 - x) * 255) / (w - 1)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val hA = pol.computePerceptualDHash64(gradA, w, h)
        val hB = pol.computePerceptualDHash64(gradB, w, h)
        assertEquals(0, pol.hammingDistance64(hA, hA))
        assertTrue("Distinct images should differ strongly (dist=${pol.hammingDistance64(hA, hB)})", pol.hammingDistance64(hA, hB) > 16)

        // 5. Global 0-Hz simulation pause toggle & listener notification
        val cfg = com.senvia.workspace.sims.SenviaSimulatorConfig
        var seenState: Boolean? = null
        val listener: (Boolean) -> Unit = { p -> seenState = p }
        cfg.registerSimPauseListener(listener)
        try {
            cfg.setSimulationsPaused(true)
            assertTrue(cfg.simulationsPaused && seenState == true)
            cfg.toggleSimulationsPaused()
            assertFalse(cfg.simulationsPaused)
            assertTrue(seenState == false)
        } finally {
            cfg.unregisterSimPauseListener(listener)
            cfg.setSimulationsPaused(false)
        }

        // 6. Calm homepage stats & CLI/ADB wiring source audit
        val telSrc = java.io.File("src/main/java/com/senvia/workspace/shell/SenviaTelemetry.kt").readText()
        val shellSrc = java.io.File("src/main/java/com/senvia/workspace/terminal/SenviaLocalShell.kt").readText()
        val adbSrc = java.io.File("src/main/java/com/senvia/workspace/shell/SenviaAllModulesAdbInspector.kt").readText()
        val ctlSrc = java.io.File("../tools/senvia_adb_ctl.sh").let { if (it.isFile) it else java.io.File("../../tools/senvia_adb_ctl.sh") }.readText()
        assertTrue("SenviaTelemetry must poll homepage stats at 2500L when Core is OFF", telSrc.contains("else 2500L"))
        assertTrue(shellSrc.contains("trimmed == \"netdb\"") && shellSrc.contains("trimmed == \"peace\"") && shellSrc.contains("trimmed == \"cam-poll\""))
        assertTrue(adbSrc.contains("netdb_poll") && adbSrc.contains("sim_pause") && adbSrc.contains("screen_poll") && adbSrc.contains("cam_poll") && adbSrc.contains("peace_status"))
        assertTrue(ctlSrc.contains("netdb_poll") && ctlSrc.contains("cam_poll") && ctlSrc.contains("peace_status"))
    }

    @Test
    fun v185CpuHeartbeatDiskIoSquarifiedCushionTreemapAndRomForgeTest() {
        // 1. CPU cluster frequency formatting (dual-cluster + uniform)
        val dualCluster = intArrayOf(1804, 1804, 1804, 1804, 691, 691, 691, 691)
        val tagDual = com.senvia.workspace.shell.SenviaTelemetry.formatCpuFreqHeartbeatTag(dualCluster, 8)
        assertEquals("1.80/0.69GHz", tagDual)
        val detailDual = com.senvia.workspace.shell.SenviaTelemetry.formatCpuFreqDetailedLine(dualCluster, 8)
        assertTrue("Unexpected detail: $detailDual", detailDual.contains("C0-3") && detailDual.contains("C4-7") && detailDual.contains("1.80 GHz"))

        val uniform = intArrayOf(2200, 2200, 2200, 2200)
        assertEquals("2.20GHz", com.senvia.workspace.shell.SenviaTelemetry.formatCpuFreqHeartbeatTag(uniform, 4))

        // 2. Squarified cushion treemap conservation of area & non-overlap
        val nodes = listOf(
            com.senvia.workspace.files.SenviaSquarifiedTreemapEngine.TreemapNode("a", "GPU", "Visual", 600, 0xFF0284C7.toInt(), "Framebuffers"),
            com.senvia.workspace.files.SenviaSquarifiedTreemapEngine.TreemapNode("b", "Code", "Code", 300, 0xFF4F46E5.toInt(), "DEX"),
            com.senvia.workspace.files.SenviaSquarifiedTreemapEngine.TreemapNode("c", "Grove", "Mind", 200, 0xFF15803D.toInt(), "Biomes"),
            com.senvia.workspace.files.SenviaSquarifiedTreemapEngine.TreemapNode("d", "SQL", "Guard", 100, 0xFFEA580C.toInt(), "Flows"),
            com.senvia.workspace.files.SenviaSquarifiedTreemapEngine.TreemapNode("e", "SFS", "SFS", 50, 0xFF0891B2.toInt(), "Arenas"),
        )
        val tiles = com.senvia.workspace.files.SenviaSquarifiedTreemapEngine.layoutSquarified(nodes, 0f, 0f, 400f, 300f)
        assertEquals(nodes.size, tiles.size)
        val sumArea = tiles.sumOf { it.area().toDouble() }
        assertTrue("Area mismatch: $sumArea", kotlin.math.abs(sumArea - 120000.0) < 1.0)
        for (i in tiles.indices) {
            assertTrue("Inverted tile $i", tiles[i].right > tiles[i].left && tiles[i].bottom > tiles[i].top)
            for (j in i + 1 until tiles.size) {
                val overlapX = kotlin.math.min(tiles[i].right, tiles[j].right) - kotlin.math.max(tiles[i].left, tiles[j].left)
                val overlapY = kotlin.math.min(tiles[i].bottom, tiles[j].bottom) - kotlin.math.max(tiles[i].top, tiles[j].top)
                assertTrue("Overlapping tiles $i and $j", overlapX <= 1e-2f || overlapY <= 1e-2f)
            }
        }

        // 3. Mind/RAM descriptions & nested filespace scan
        val mindNodes = com.senvia.workspace.files.SenviaSquarifiedTreemapEngine.sampleMindAndRamNodes(null, deviceWideMode = false)
        assertTrue("Mind nodes should be populated", mindNodes.size >= 8)
        assertTrue(mindNodes.all { it.bytes > 0L && it.mindValueNote.isNotBlank() })

        val tmp = java.nio.file.Files.createTempDirectory("senvia_tm_test").toFile()
        try {
            val sub = java.io.File(tmp, "cad").apply { mkdirs() }
            java.io.File(sub, "lamp.obj").writeBytes(ByteArray(2048))
            java.io.File(tmp, "notes.md").writeBytes(ByteArray(512))
            val fNodes = com.senvia.workspace.files.SenviaSquarifiedTreemapEngine.sampleFilespaceNodes(tmp)
            assertEquals(2560L, fNodes.sumOf { it.bytes })
            assertTrue(fNodes.any { it.isDir && it.label == "cad/" && it.bytes == 2048L })
        } finally {
            tmp.deleteRecursively()
        }

        // 4. Custom ROM Forge classification (locked Treble vs rooted Magisk)
        val locked = com.senvia.workspace.core.SenviaCustomRomForge.classifyTopology(
            model = "moto g stylus - 2025", abi = "arm64-v8a", androidRelease = "15",
            trebleEnabled = true, vndkVersion = "", dynamicPartitions = true, slotSuffix = "_b",
            bootloaderLocked = true, verifiedBootState = "green", hasRootSu = false,
        )
        assertEquals("LOCKED_BOOTLOADER_DEBUG_APK_OR_UNLOCK_GSI", locked.recommendedPath)
        val rooted = com.senvia.workspace.core.SenviaCustomRomForge.classifyTopology(
            model = "NUU X7", abi = "arm64-v8a", androidRelease = "13",
            trebleEnabled = true, vndkVersion = "33", dynamicPartitions = true, slotSuffix = "_a",
            bootloaderLocked = true, verifiedBootState = "green", hasRootSu = true,
        )
        assertEquals("MAGISK_SYSTEMLESS_ROM", rooted.recommendedPath)

        // 5. rom_builder script presence
        val romScript = java.io.File("../rom_builder/build_senvia_rom.py").let { if (it.isFile) it else java.io.File("../../rom_builder/build_senvia_rom.py") }
        assertTrue("Missing rom_builder/build_senvia_rom.py", romScript.isFile)
    }

    @Test
    fun midiDefaultCMajArpSixthMastersEnsembleAndTrackEditorTest() {
        val eng = EngineEarMidiEngine
        // 1. Default arp is C Maj & key-anchored modes do not walk Circle of Fifths
        assertEquals(EngineEarMidiEngine.ArpMode.CMAJ_ARP, eng.DEFAULT_ARP_MODE)
        assertEquals("C Maj", eng.DEFAULT_ARP_MODE.shortLabel)
        assertTrue(intArrayOf(0, 4, 7, 12).contentEquals(eng.DEFAULT_ARP_MODE.intervals))
        assertFalse(EngineEarMidiEngine.ArpMode.CMAJ_ARP.walksCircleOfFifths)
        assertFalse(EngineEarMidiEngine.ArpMode.MAJ_PENT_ARP.walksCircleOfFifths)
        assertTrue(EngineEarMidiEngine.ArpMode.FIFTHS_MIN7.walksCircleOfFifths)

        // Check C Maj triad stays strictly in {C, E, G} = {0, 4, 7} across all 64 steps
        eng.arpMode = EngineEarMidiEngine.ArpMode.CMAJ_ARP
        eng.avRootKeySemitone = 0
        eng.avScaleIntervals = intArrayOf(0, 2, 4, 5, 7, 9, 11)
        eng.avScaleLockEnabled = true
        eng.arpDirection = EngineEarMidiEngine.ArpDirection.UP
        eng.arpChordCursor = 0
        eng.arpStepCounter = 0
        eng.keyboardOctave = 4
        eng.publishPatternSnapshot()
        for (st in 0 until EngineEarMidiEngine.TOTAL_STEPS) {
            val n = eng.triggerCircleOfFifthsStep(st)
            assertTrue("Step $st note $n must be C/E/G (got pc=${n % 12})", (n % 12) in setOf(0, 4, 7))
        }

        // 2. True 4-bars-per-bank mapping across all song lengths
        val expectedBanks = listOf(4 to 1, 16 to 4, 32 to 8, 64 to 16, 96 to 24, 128 to 32)
        for ((bars, wantBanks) in expectedBanks) {
            eng.songLengthBars = bars
            assertEquals("songLengthBars=$bars should map to $wantBanks banks", wantBanks, eng.activeBankCountForSong())
        }

        // 3. Stage 6 — 128-Bar (32-Bank) 8-Movement Hendrix & Prince Ensemble
        val msg = EngineEarMastersWalkthrough.applyWalkthroughStage(6, context = null, startPlayback = false)
        assertTrue(msg.contains("128-Bar") && msg.contains("Hendrix") && msg.contains("Prince"))
        assertEquals(EngineEarMidiEngine.ArpMode.MAJ_PENT_ARP, eng.arpMode)
        assertEquals(128, eng.songLengthBars)
        assertEquals(32, eng.activeBankCountForSong())
        assertTrue(eng.cutoffLaneEnabled)

        // Verify movement titles, register bounds & zero intra-track overlaps across ALL 32 banks
        assertTrue(EngineEarMastersWalkthrough.sectionTitleForBank(8).contains("Prince Stop-Time"))
        assertTrue(EngineEarMastersWalkthrough.sectionTitleForBank(10).contains("Hendrix"))
        assertTrue(EngineEarMastersWalkthrough.sectionTitleForBank(20).contains("Prince Soaring"))
        assertTrue(EngineEarMastersWalkthrough.sectionTitleForBank(31).contains("Resolution"))

        val allVoices = mutableSetOf<EngineEarMidiEngine.InstrumentPreset>()
        var hendrixPeak = 0
        var hendrixMinCut = 1f
        var hendrixMaxCut = 0f
        var princePeak = 0
        var princeMinCut = 1f
        var princeMaxCut = 0f
        val princeVoices = mutableSetOf<EngineEarMidiEngine.InstrumentPreset>()
        for (b in 0 until 32) {
            for (l in 0 until 3) {
                for (p in 0 until 4) {
                    val off = p * 16
                    allVoices.add(eng.bankPageLayerInstruments[b][l][p])
                    if (b in 10..15 && l == 2) {
                        assertEquals("Bank $b bar $p Hendrix lead must be ELECTRIC_GUITAR",
                            EngineEarMidiEngine.InstrumentPreset.ELECTRIC_GUITAR, eng.bankPageLayerInstruments[b][l][p])
                    }
                    if (b in 18..23 && l == 2) {
                        princeVoices.add(eng.bankPageLayerInstruments[b][l][p])
                    }
                    var prevEnd = 0
                    for (s in 0 until 16) {
                        val n = eng.bankSynthLayerNotes[b][l][off + s]
                        if (n >= 12) {
                            val gate = eng.bankSynthLayerStepGates[b][l][off + s]
                            assertTrue("Overlap at bank=$b layer=$l bar=$p step=$s (prevEnd=$prevEnd)", s >= prevEnd)
                            assertTrue("Gate overrun at bank=$b layer=$l bar=$p step=$s gate=$gate", s + gate <= 16)
                            prevEnd = s + gate
                            when (l) {
                                0 -> assertTrue("Bass out of bounds b=$b n=$n", n in 29..48)
                                1 -> assertTrue("Keys out of bounds b=$b n=$n", n in 53..60)
                                2 -> {
                                    assertTrue("Lead out of bounds b=$b n=$n", n in 72..91)
                                    if (b in 10..15 && n > hendrixPeak) hendrixPeak = n
                                    if (b in 18..23 && n > princePeak) princePeak = n
                                }
                            }
                        }
                    }
                    if (b in 10..15) {
                        for (s in 0 until 16) {
                            val c = eng.bankStepCutoffs[b][off + s]
                            if (c < hendrixMinCut) hendrixMinCut = c
                            if (c > hendrixMaxCut) hendrixMaxCut = c
                        }
                    }
                    if (b in 18..23) {
                        for (s in 0 until 16) {
                            val c = eng.bankStepCutoffs[b][off + s]
                            if (c < princeMinCut) princeMinCut = c
                            if (c > princeMaxCut) princeMaxCut = c
                        }
                    }
                }
            }
        }
        assertEquals("Stage 6 across 32 banks must showcase all 18 instruments", 18, allVoices.size)
        assertTrue("Hendrix solo must peak >= 84 (got $hendrixPeak)", hendrixPeak >= 84)
        assertTrue("Hendrix wah range must sweep wide ($hendrixMinCut..$hendrixMaxCut)", hendrixMinCut <= 0.35f && hendrixMaxCut >= 0.85f)
        assertTrue("Prince solo must peak >= 84 (got $princePeak)", princePeak >= 84)
        assertTrue("Prince wah range must sweep wide ($princeMinCut..$princeMaxCut)", princeMinCut <= 0.35f && princeMaxCut >= 0.85f)
        assertTrue(princeVoices.contains(EngineEarMidiEngine.InstrumentPreset.ELECTRIC_GUITAR))
        assertTrue(princeVoices.contains(EngineEarMidiEngine.InstrumentPreset.BRASS_LEAD))
        assertTrue(princeVoices.contains(EngineEarMidiEngine.InstrumentPreset.DRAWBAR_ORGAN))

        // Break bar assertions (Bank 9 naked drum break, Bank 24 bass/clap break, Bank 25 keys cadenza)
        for (p in 0 until 3) {
            assertTrue("Bank 9 page $p bass must be silent", (0 until 16).all { eng.bankSynthLayerNotes[9][0][p * 16 + it] < 12 })
        }
        assertTrue("Bank 9 keys & lead must be silent", (0 until 64).all {
            eng.bankSynthLayerNotes[9][1][it] < 12 && eng.bankSynthLayerNotes[9][2][it] < 12
        })
        assertTrue("Bank 9 drums must have hits", (0 until 8).any { dr -> eng.bankPatterns[9][dr].any { it } })
        assertTrue("Bank 24 keys & lead must be silent", (0 until 64).all {
            eng.bankSynthLayerNotes[24][1][it] < 12 && eng.bankSynthLayerNotes[24][2][it] < 12
        })
        assertTrue("Bank 24 bass must play", eng.bankSynthLayerNotes[24][0].any { it >= 12 })
        assertTrue("Bank 25 pages 0-1 bass must be silent", (0 until 32).all { eng.bankSynthLayerNotes[25][0][it] < 12 })
        assertTrue("Bank 25 pages 0-1 keys cadenza must play", (0 until 32).any { eng.bankSynthLayerNotes[25][1][it] >= 12 })

        // Final Bar 128 C Major tonic resolution
        assertEquals(36, eng.bankSynthLayerNotes[31][0][48])
        assertEquals(60, eng.bankSynthLayerNotes[31][1][48])
        assertEquals(84, eng.bankSynthLayerNotes[31][2][52])

        // Multi-bank SMF export
        val smf = SenviaMidiCodec.encodeMultiBank((0 until 32).map { eng.captureBankSnapshot(it) })
        val hdr = String(smf, 0, 4, Charsets.US_ASCII)
        assertEquals("MThd", hdr)
        assertTrue("128-bar SMF must contain MTrk", String(smf, Charsets.ISO_8859_1).contains("MTrk"))
        assertTrue("128-bar SMF must be > 8000 bytes (got ${smf.size})", smf.size > 8000)

        // 4. Track Editor pure helpers (Maj Pent arp, voice rotation, transpose, overlap-safe toggle, solo & break chips)
        com.senvia.workspace.audio.EngineEarMidiTrackEditorEngine.seedMajorPentatonicArpOnPage(2, 0, rootMidi = 72, patternVariant = 0)
        assertEquals(8, (0 until 16).count { eng.synthLayerNotes[2][it] >= 12 })
        val rotated = com.senvia.workspace.audio.EngineEarMidiTrackEditorEngine.rotateEnsembleVoicesAcrossPages(2)
        assertEquals(4, rotated.toSet().size)
        com.senvia.workspace.audio.EngineEarMidiTrackEditorEngine.transposeTrackPage(2, 0, -12)
        assertTrue((0 until 16).map { eng.synthLayerNotes[2][it] }.filter { it >= 12 }.all { it in 60..72 })
        com.senvia.workspace.audio.EngineEarMidiTrackEditorEngine.toggleStepNoteNoOverlap(2, 0, 1, 64, hold = 2)
        assertEquals("Step 0 hold must trim to 1 when inserting note at step 1", 1, eng.synthLayerStepGates[2][0])
        com.senvia.workspace.audio.EngineEarMidiTrackEditorEngine.seedGuitarSoloBar(0, "hendrix")
        assertEquals(EngineEarMidiEngine.InstrumentPreset.ELECTRIC_GUITAR, eng.pageLayerInstruments[2][0])
        assertTrue((0 until 16).maxOf { eng.synthLayerNotes[2][it] } >= 84)
        com.senvia.workspace.audio.EngineEarMidiTrackEditorEngine.seedPocketBreakBar(1)
        assertTrue((0 until 3).all { l -> (16 until 32).all { eng.synthLayerNotes[l][it] < 12 } })
        assertTrue((0 until 8).any { dr -> (16 until 32).any { eng.pattern[dr][it] } })
        val summary = com.senvia.workspace.audio.EngineEarMidiTrackEditorEngine.trackSummaryJson()
        assertTrue(summary.contains("\"defaultArpMode\":\"C Maj\""))
        assertTrue(summary.contains("\"activeBankCount\":32"))
        assertTrue(summary.contains("\"sectionTitle\":"))

        // Clean quiet slate
        EngineEarMastersWalkthrough.applyWalkthroughStage(0, context = null, startPlayback = false)
    }

    @Test
    fun midiGmWavetableAnd18VoiceStudioSf2UpgradeTest() {
        val eng = EngineEarMidiEngine
        val mgr = com.senvia.workspace.audio.SenviaInstrumentPackManager
        val gmSeq = com.senvia.workspace.audio.SenviaGmWavetableSequencer
        try {
            // 1. All 18 presets have 18 distinct GM program IDs
            val presets = EngineEarMidiEngine.InstrumentPreset.values()
            assertEquals(18, presets.size)
            val gmIds = presets.map { it.gmProgram }.toSet()
            assertEquals("All 18 presets must have distinct GM programs", 18, gmIds.size)
            for (pr in presets) {
                assertEquals(pr, EngineEarMidiEngine.InstrumentPreset.fromGmProgram(pr.gmProgram))
            }

            // 2. Senvia GM Studio v2 offline SF2 baker covers all 18 multi-zone voices + 9 Bank 128 drums
            val bank = mgr.bakeOfflineStudioPack(null)
            assertTrue("Expected >= 18 presets in SF2 v2 (got ${bank.presetCount})", bank.presetCount >= 18)
            assertTrue("Expected >= 45 multi-zone samples in SF2 v2 (got ${bank.sampleCount})", bank.sampleCount >= 45)
            mgr.activateBank(bank, null)
            for (pr in presets) {
                val st = com.senvia.workspace.audio.SynthVoiceDspState()
                val note = if (pr.isBassPreset) 36 else 60
                val voicing = if (pr == EngineEarMidiEngine.InstrumentPreset.TINE_EPIANO || pr == EngineEarMidiEngine.InstrumentPreset.BRASS_LEAD) {
                    EngineEarMidiEngine.SynthChordVoicing.OPEN_FIFTH
                } else {
                    EngineEarMidiEngine.SynthChordVoicing.MONO
                }
                var peak = 0f
                for (i in 0 until 2000) {
                    val s = mgr.renderSampledInstrumentVoice(st, pr, voicing, note, 1.0f, 1.0f, 44100)
                        ?: error("Missing SF2 v2 sample for $pr (gm=${pr.gmProgram})")
                    assertTrue("Non-finite sample for $pr", s.isFinite())
                    val a = kotlin.math.abs(s)
                    if (a > peak) peak = a
                }
                assertTrue("SF2 v2 voice $pr must be audible (peak=$peak)", peak > 0.03f)
            }

            // 3. Expressive multi-bank SMF: muted layer suppression, shaded drum velocity & CC74 on Lead Ch 3 (0xB2)
            val drums = Array(8) { BooleanArray(EngineEarMidiEngine.TOTAL_STEPS) }
            val dVel = Array(8) { FloatArray(EngineEarMidiEngine.TOTAL_STEPS) { 0.85f } }
            drums[0][0] = true; dVel[0][0] = 0.42f // soft shaded kick -> vel ~51 (vs hard 110)
            val notes = Array(3) { IntArray(EngineEarMidiEngine.TOTAL_STEPS) { -1 } }
            notes[0][0] = 36
            notes[1][0] = 60 // muted layer 1 -> must NOT emit 0x91
            notes[2][0] = 76 // lead layer 2 -> must emit 0x92 and 0xB2 CC74
            val gates = Array(3) { IntArray(EngineEarMidiEngine.TOTAL_STEPS) { 4 } }
            val pInsts = Array(3) { l -> Array(4) { when (l) { 0 -> EngineEarMidiEngine.InstrumentPreset.DEEP_SUB_BASS; 1 -> EngineEarMidiEngine.InstrumentPreset.TINE_EPIANO; else -> EngineEarMidiEngine.InstrumentPreset.ELECTRIC_GUITAR } } }
            val snap = com.senvia.workspace.audio.MidiPatternSnapshot(
                activeInstrument = EngineEarMidiEngine.InstrumentPreset.ELECTRIC_GUITAR,
                activeDrumKit = EngineEarMidiEngine.DrumKitPreset.KIT_STUDIO,
                pageInstrumentsIn = pInsts[0],
                bpm = 104,
                arpMode = EngineEarMidiEngine.ArpMode.MAJ_PENT_ARP,
                cutoffLaneEnabled = true,
                drumGridIn = drums,
                synthNotesIn = notes[0],
                stepCutoffNormIn = FloatArray(EngineEarMidiEngine.TOTAL_STEPS) { 0.40f + (it % 16) * 0.03f },
                synthLayerNotesIn = notes,
                pageLayerInstrumentsIn = pInsts,
                synthLayerVoicingIn = arrayOf(EngineEarMidiEngine.SynthChordVoicing.MONO, EngineEarMidiEngine.SynthChordVoicing.OPEN_FIFTH, EngineEarMidiEngine.SynthChordVoicing.MONO),
                synthLayerMutedIn = booleanArrayOf(false, true, false),
                synthLayerVolumeIn = floatArrayOf(0.8f, 0.7f, 0.9f),
                sidechainAmountIn = 0.2f,
                synthLayerStepGatesIn = gates,
                drumVelocitiesIn = dVel,
                swingPercentIn = 58,
            )
            val smf = SenviaMidiCodec.encodeMultiBank(listOf(snap))
            var sawCh1NoteOn = false
            var sawLeadCc74 = false
            var kickVel = -1
            for (i in 0 until (smf.size - 2)) {
                val b0 = smf[i].toInt() and 0xFF
                val b1 = smf[i + 1].toInt() and 0xFF
                val b2 = smf[i + 2].toInt() and 0xFF
                if (b0 == 0x91 && b1 == 60 && b2 > 0) sawCh1NoteOn = true
                if (b0 == 0xB2 && b1 == 74) sawLeadCc74 = true
                if (b0 == 0x99 && b1 == 36 && kickVel < 0) kickVel = b2
            }
            assertFalse("Muted layer 1 must not emit Ch 2 Note-On (0x91)", sawCh1NoteOn)
            assertTrue("Cutoff lane must emit CC74 on Lead Ch 3 (0xB2, 74)", sawLeadCc74)
            assertTrue("Shaded drum velocity must be < 70 (got $kickVel)", kickVel in 30..69)

            // 4. Headless JVM graceful degradation for GM Wavetable Sequencer
            eng.cachedAppContext = null
            eng.seqPlaying = false
            assertFalse(gmSeq.syncSequencerPlayback(seekToActiveBank = true))
            val summary = com.senvia.workspace.audio.EngineEarMidiTrackEditorEngine.trackSummaryJson()
            assertTrue(summary.contains("\"gmWavetableEnabled\":"))
            assertTrue(summary.contains("\"activeSf2Pack\":\"senvia_studio_gm_v2.sf2\""))
        } finally {
            mgr.activateBuiltinSynth(null)
            EngineEarMastersWalkthrough.applyWalkthroughStage(0, context = null, startPlayback = false)
        }
    }

    @Test
    fun pinchZoomTrackExplorerAndAvCymaticInstrumentTest() {
        val eng = EngineEarMidiEngine
        val editor = com.senvia.workspace.audio.EngineEarMidiTrackEditorEngine
        val av = com.senvia.workspace.audio.SenviaAvCymaticInstrumentEngine
        try {
            // 1. Pinch-to-zoom Track Explorer (4..128 bars + anchor clamping)
            eng.songLengthBars = 128
            editor.setOverviewZoomPreset(4, centerOnGlobalBar = 0, totalBars = 128)
            assertEquals(4f, editor.visibleBarsSpan, 0.01f)
            assertEquals(0f, editor.scrollStartBar, 0.01f)

            val (z16, _) = editor.applyOverviewPinchZoom(scaleFactor = 0.25f, focusRatio01 = 0.5f, totalBars = 128)
            assertTrue("Pinch-out from 4B should zoom wider (got $z16)", z16 >= 10f)

            // Repeated pinch-out steps respect per-frame stability clamp (0.4x..2.5x) and reach full 128 bars
            var z128 = z16
            var s128 = editor.scrollStartBar
            repeat(5) {
                val res = editor.applyOverviewPinchZoom(scaleFactor = 0.4f, focusRatio01 = 0.5f, totalBars = 128)
                z128 = res.first
                s128 = res.second
            }
            assertEquals(128f, z128, 0.01f)
            assertEquals(0f, s128, 0.01f)

            val (zIn, sIn) = editor.applyOverviewPinchZoom(scaleFactor = 2.0f, focusRatio01 = 0.5f, totalBars = 128)
            assertTrue("Pinch-in from 128B should narrow span (got $zIn)", zIn < 100f)
            assertTrue("Pan start must remain within [0, 128-span]", sIn >= 0f && sIn + zIn <= 128.01f)

            val summary = editor.trackSummaryJson()
            assertTrue(summary.contains("\"overviewVisibleBars\":"))
            assertTrue(summary.contains("\"rollOctaves\":"))

            // 2. AV Cymatic Instrument: 4 modes, 6 patches, Ribbon Glide DSP & Y-axis resonant filter
            assertEquals(4, com.senvia.workspace.audio.SenviaAvCymaticInstrumentEngine.AvPlayMode.values().size)
            assertEquals(6, av.AV_PATCHES.size)
            for (i in 0 until av.AV_PATCHES.size) {
                val p = av.applyPatch(i)
                assertEquals(p.mode, av.playMode)
                assertEquals(p.voice, av.voicePreset)
            }

            // Ribbon Glide synthesis
            av.applyPatch(1) // Solar Chladni Theremin (RIBBON_GLIDE)
            av.droneLatchEnabled = true
            av.droneLatched = true
            av.ribbonTargetHz = 440f
            av.ribbonSmoothHz = 440f
            var ribPeak = 0f
            for (i in 0 until 2000) {
                val s = av.renderRibbonSample(44100, 0.5f, 0.5f)
                assertTrue("Ribbon sample must be finite", s.isFinite())
                val a = kotlin.math.abs(s)
                if (a > ribPeak) ribPeak = a
            }
            assertTrue("Ribbon Glide must produce audible tone (peak=$ribPeak)", ribPeak > 0.05f)

            // Y-axis resonant SVF attenuation at 4 kHz when sweeping filter from open (0.95) to dark (0.08)
            av.resetAvFilterState()
            av.avFilterNormY = 0.95f
            var hiOpenPeak = 0f
            for (i in 0 until 800) {
                val x = kotlin.math.sin(2.0 * kotlin.math.PI * 4000.0 * i / 44100.0).toFloat()
                val y = av.applyAvResonantFilter(x, 44100)
                if (i > 400) hiOpenPeak = maxOf(hiOpenPeak, kotlin.math.abs(y))
            }
            av.resetAvFilterState()
            av.avFilterNormY = 0.08f
            var hiDarkPeak = 0f
            for (i in 0 until 800) {
                val x = kotlin.math.sin(2.0 * kotlin.math.PI * 4000.0 * i / 44100.0).toFloat()
                val y = av.applyAvResonantFilter(x, 44100)
                if (i > 400) hiDarkPeak = maxOf(hiDarkPeak, kotlin.math.abs(y))
            }
            assertTrue("Dark filter ($hiDarkPeak) must attenuate 4 kHz well below open ($hiOpenPeak)", hiDarkPeak < hiOpenPeak * 0.35f)

            val json = av.statusJson()
            assertTrue(json.contains("\"module\":\"av_synth\""))
            assertTrue(json.contains("\"playMode\":\"ribbon\""))
            assertTrue(json.contains("\"patchName\":\"Solar Chladni Theremin\""))
        } finally {
            av.releaseAllPolesAndDrone(clearLatch = true)
            av.applyPatch(0)
            editor.setOverviewZoomPreset(4, 0, 128)
            EngineEarMastersWalkthrough.applyWalkthroughStage(0, context = null, startPlayback = false)
        }
    }

    @Test
    fun nuuX7CustomRomForgeAndAvbTopologyTest() {
        val forge = com.senvia.workspace.core.SenviaCustomRomForge
        val nuu = forge.classifyTopology(
            model = "S6601L",
            abi = "arm64-v8a",
            androidRelease = "14",
            trebleEnabled = true,
            vndkVersion = "31",
            dynamicPartitions = true,
            slotSuffix = "_a",
            bootloaderLocked = false,
            verifiedBootState = "orange",
            hasRootSu = true,
            deviceCodename = "S6601LA",
            socPlatform = "mt6765",
            activeRomVersion = "1.8.6",
            activeRomTarget = "nuu_x7_s6601la",
            activeRomCodename = "LivingCanopy",
        )
        assertEquals("UNLOCKED_TREBLE_FULL_ROM_AND_MAGISK", nuu.recommendedPath)
        assertEquals("S6601LA", nuu.deviceCodename)
        assertEquals("mt6765", nuu.socPlatform)
        val json = forge.statusJson(nuu, version = "1.8.6")
        assertTrue(json.contains("\"device\":\"S6601LA\""))
        assertTrue(json.contains("\"soc\":\"mt6765\""))
        assertTrue(json.contains("\"activeRomVersion\":\"1.8.6\""))
        assertTrue(json.contains("\"activeRomTarget\":\"nuu_x7_s6601la\""))
        assertTrue(json.contains("\"activeRomCodename\":\"LivingCanopy\""))
        assertTrue(json.contains("\"recommendedPath\":\"UNLOCKED_TREBLE_FULL_ROM_AND_MAGISK\""))
        assertTrue(json.contains("\"nuuHostCommand\":\"python3 rom_builder/build_nuu_x7_rom.py --build-all\""))
    }

    @Test
    fun nuuX7AllSixRomOptimizationsUnitTest() {
        val forge = com.senvia.workspace.core.SenviaCustomRomForge
        val nuu = forge.classifyTopology(
            model = "S6601L",
            abi = "arm64-v8a",
            androidRelease = "14",
            trebleEnabled = true,
            vndkVersion = "31",
            dynamicPartitions = true,
            slotSuffix = "_a",
            bootloaderLocked = false,
            verifiedBootState = "orange",
            hasRootSu = true,
            deviceCodename = "S6601LA",
            socPlatform = "mt6765",
            activeRomVersion = "1.8.6",
            activeRomTarget = "nuu_x7_s6601la",
            activeRomCodename = "LivingCanopy",
            activeRomProfile = "sovereign-lean",
        )
        assertEquals("sovereign-lean", nuu.activeRomProfile)
        val json = forge.statusJson(nuu, version = "1.8.6")
        assertTrue(json.contains("\"activeRomProfile\":\"sovereign-lean\""))

        val tier = com.senvia.workspace.shell.SenviaAdaptiveFormFactorAndEcoGovernor.evaluateEcoTier(
            totalRamMb = 2800L,
            cpuCores = 8,
            powerSaveMode = false,
            sentiaCoreConnected = true,
        )
        assertEquals(com.senvia.workspace.shell.EcoPerformanceTier.COMPACT_LOW_RAM, tier)
        assertEquals(0, tier.idleFps)
    }

    @Test
    fun nuuX7OrientationCubeGravityYawAndDeadRotationVecTest() {
        val m = FloatArray(9)
        val poses = listOf(
            Triple(0f, 0f, 9.81f),       // flat face-up
            Triple(0f, 6.94f, 6.94f),    // tilted 45 deg
            Triple(0f, 9.81f, 0f),       // upright portrait 90 deg
            Triple(9.81f, 0f, 0f),       // sideways roll right
            Triple(-9.81f, 0f, 0f),      // sideways roll left
            Triple(0f, 0f, -9.81f),      // flat face-down
        )
        for ((ux, uy, uz) in poses) {
            for (yaw in listOf(0f, 45f, 90f, 135f, 180f, 270f, 359f)) {
                com.senvia.workspace.shell.SenviaTelemetry.buildGravityYawRotationMatrix(ux, uy, uz, yaw, m)
                for (v in m) {
                    assertTrue("Non-finite matrix entry for pose=($ux,$uy,$uz) yaw=$yaw", v.isFinite())
                }
                // Check R * R^T == I
                for (r in 0..2) {
                    for (c in 0..2) {
                        val dot = m[r * 3] * m[c * 3] + m[r * 3 + 1] * m[c * 3 + 1] + m[r * 3 + 2] * m[c * 3 + 2]
                        val expected = if (r == c) 1f else 0f
                        assertEquals("Orthonormality ($r,$c) pose=($ux,$uy,$uz) yaw=$yaw", expected, dot, 1e-4f)
                    }
                }
                // Check det(R) == +1 (proper SO(3))
                val det =
                    m[0] * (m[4] * m[8] - m[5] * m[7]) -
                    m[1] * (m[3] * m[8] - m[5] * m[6]) +
                    m[2] * (m[3] * m[7] - m[4] * m[6])
                assertEquals("det(R) must be +1 for pose=($ux,$uy,$uz) yaw=$yaw", 1f, det, 1e-4f)
                // Check World Up row matches normalized gravity input
                val n = kotlin.math.sqrt((ux * ux + uy * uy + uz * uz).toDouble()).toFloat()
                assertEquals(ux / n, m[6], 1e-4f)
                assertEquals(uy / n, m[7], 1e-4f)
                assertEquals(uz / n, m[8], 1e-4f)
            }
        }
        // Check exact yaw heading round-trip for flat (0,0,1) and upright (0,1,0) including 90 & 270 deg
        for (pose in listOf(Triple(0f, 0f, 1f), Triple(0f, 1f, 0f))) {
            for (yaw in listOf(0f, 30f, 90f, 150f, 180f, 270f, 330f)) {
                com.senvia.workspace.shell.SenviaTelemetry.buildGravityYawRotationMatrix(pose.first, pose.second, pose.third, yaw, m)
                val uY = kotlin.math.abs(m[7])
                val flatW = 1f - uY * 0.85f
                val fwdE = m[1] * flatW - m[2] * uY
                val fwdN = m[4] * flatW - m[5] * uY
                val recovered = (Math.toDegrees(kotlin.math.atan2(fwdE.toDouble(), fwdN.toDouble())).toFloat() + 360f) % 360f
                val err = kotlin.math.abs(((recovered - yaw + 540f) % 360f) - 180f)
                assertTrue("Yaw round-trip failed pose=$pose yaw=$yaw got=$recovered (err=$err)", err < 0.25f)
            }
        }
        // Check exact user pose on Nuu X7: near-level (0.88, 1.03, 9.95) aligned East (090 deg E)
        com.senvia.workspace.shell.SenviaTelemetry.buildGravityYawRotationMatrix(0.88f, 1.03f, 9.95f, 90f, m)
        val uX = m[6].toDouble(); val uY = m[7].toDouble(); val uZ = m[8].toDouble()
        val lvlPitchDeg = Math.toDegrees(kotlin.math.atan2(uY, kotlin.math.hypot(uX, uZ))).toFloat()
        val lvlRollDeg = Math.toDegrees(kotlin.math.atan2(-uX, kotlin.math.hypot(uY, uZ))).toFloat()
        assertTrue("Near-level pitch must stay < 10 deg (got $lvlPitchDeg)", kotlin.math.abs(lvlPitchDeg) < 10f)
        assertTrue("Near-level roll must stay < 10 deg (never +/-173 deg flip; got $lvlRollDeg)", kotlin.math.abs(lvlRollDeg) < 10f)
        // At 090 deg East, World East row (m[0..2]) aligns with portrait top (+Y) and North row (m[3..5]) points left (-X)
        assertTrue("East vector must align with device +Y (m[1]=${m[1]})", m[1] > 0.98f)
        assertTrue("North vector must point left toward device -X (m[3]=${m[3]})", m[3] < -0.98f)
    }
}
