package com.senvia.workspace

import com.senvia.workspace.audio.EngineEarMidiEngine
import com.senvia.workspace.audio.MidiPatternSnapshot
import com.senvia.workspace.audio.SenviaMidiCodec
import com.senvia.workspace.config.SenviaAppVersion
import com.senvia.workspace.grove.DeterministicQuadriviumEngine
import com.senvia.workspace.grove.GroveKnowledgeIngestor
import com.senvia.workspace.grove.QuadriviumPhase
import com.senvia.workspace.grove.QuadriviumSpec
import com.senvia.workspace.grove.SenviaQuadriviumService
import com.senvia.workspace.grove.SenviaWorldObjectRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Fast, deterministic JVM unit tests verifying core SenviaOS pure-Kotlin engines:
 *  1. Shunya-Eka-Phi-Pi 3D/2D Quadrivium Growth Engine (determinism, SHA-256 identity, bounds, ASCII/Braille/OBJ)
 *  2. Grove RAG Keyword Tokenization & Domain Tag Filtering (cross-domain bleed suppression)
 *  3. Physical Object Definition Schema ("Is the Tea hot?" thermodynamics & steam physics)
 *  4. Pure-Kotlin Standard MIDI File Codec (encode/decode round-trip, zero WAV/RIFF)
 *  5. Application Version metadata constants
 */
class SenviaCoreEnginesUnitTest {

    @Test
    fun quadriviumEngine_isDeterministicAndHonorsBounds() {
        val spec = QuadriviumSpec(
            seed = 16180339L,
            maxDepth = 5,
            maxNodes = 256,
            scaleRatio = 0.61803398875,
            angleRad = Math.toRadians(32.0),
            spatial3D = true,
        )
        val e1 = DeterministicQuadriviumEngine()
        val e2 = DeterministicQuadriviumEngine()
        e1.initialize(spec)
        e2.initialize(spec)

        // Advance through SHUNYA -> EKA (1) -> PHI (2) -> PI (3)
        val eka = e1.advance()
        val phi = e1.advance()
        val s1 = e1.advance()

        e2.advance()
        e2.advance()
        val s2 = e2.advance()

        assertEquals(QuadriviumPhase.EKA, eka.phase)
        assertEquals(QuadriviumPhase.PHI, phi.phase)
        assertEquals(QuadriviumPhase.PI, s1.phase)

        assertTrue("Integrity gate should pass", s1.integrityPassed)
        assertTrue("Generated nodes must respect maxNodes bound", s1.nodes.size in 2..256)
        assertEquals("Identical seeds must produce identical node counts", s1.nodes.size, s2.nodes.size)
        assertEquals(
            "Identical seeds must produce identical SHA-256 snapshot digest",
            s1.integrity.sha256Digest,
            s2.integrity.sha256Digest,
        )
        assertTrue("3D mode should generate non-zero Z coordinates", s1.nodes.any { kotlin.math.abs(it.z) > 1e-4 })

        val ascii = SenviaQuadriviumService.renderSnapshotToAscii(s1).joinToString("\n")
        assertTrue("ASCII projection must be non-blank", ascii.isNotBlank())

        val braille = SenviaQuadriviumService.renderSnapshotToBraille(s1).joinToString("\n")
        assertTrue("Braille projection must contain Unicode Braille cells", braille.any { it.code in 0x2800..0x28FF })

        val tmpObj = File.createTempFile("senvia_quadrivium_test_", ".obj")
        try {
            val exported = SenviaQuadriviumService.exportSnapshotToWavefrontObj(s1, tmpObj, "unit_test_tree")
            assertNotNull("OBJ export should succeed for valid snapshot", exported)
            val objText = exported!!.readText()
            assertTrue("OBJ export must contain vertices", objText.contains("\nv "))
            assertTrue("OBJ export must contain faces", objText.contains("\nf "))
        } finally {
            tmpObj.delete()
        }
    }

    @Test
    fun groveKnowledgeIngestor_filtersDomainsWithoutCrossDomainBleed() {
        val tokens = GroveKnowledgeIngestor.tokenizeQueryKeywords("@grove explain axiom:nsb-18800 and thermodynamics")
        assertTrue(tokens.contains("axiom:nsb-18800"))
        assertTrue(tokens.contains("thermodynamics"))
        assertFalse("Stopwords must be stripped", tokens.contains("and"))

        val audioDomains = GroveKnowledgeIngestor.inferActiveDomains("Adjust the MIDI synth drum pads and BPM arpeggiator")
        assertTrue(GroveKnowledgeIngestor.RagTopicDomain.AUDIO_MIDI in audioDomains)
        assertFalse(
            "Audio query must not bleed into Hebrew/Greek classical lexicon",
            GroveKnowledgeIngestor.RagTopicDomain.CLASSICAL_LEXICON in audioDomains,
        )

        val lexDomains = GroveKnowledgeIngestor.inferActiveDomains("Translate the Greek lemma and Hebrew etymology")
        assertTrue(GroveKnowledgeIngestor.RagTopicDomain.CLASSICAL_LEXICON in lexDomains)

        val groveDomains = GroveKnowledgeIngestor.inferActiveDomains("Are the Douglas squirrels climbing trees away from the fox?")
        assertTrue(GroveKnowledgeIngestor.RagTopicDomain.GROVE_ECOLOGY in groveDomains)
    }

    @Test
    fun physicalObjectSchema_teaThermodynamicsRespondsToReheatAndCool() {
        SenviaWorldObjectRegistry.reheatTea(88.0)
        val teaHot = SenviaWorldObjectRegistry.findObjectByQuery("tea")
        assertNotNull("Sanctuary tea object must be registered", teaHot)
        assertTrue("Reheated tea must report hot", teaHot!!.physical.isHot())
        assertTrue("Hot 88C tea must emit steam", SenviaWorldObjectRegistry.teaSteamFactor01() > 0.35f)
        assertTrue(SenviaWorldObjectRegistry.teaHotStatusSummary().contains("HOT", ignoreCase = true))

        SenviaWorldObjectRegistry.coolTea(24.0)
        assertFalse("Cooled 24C tea must not report hot", teaHot.physical.isHot())
        assertTrue("Cooled tea must have minimal steam", SenviaWorldObjectRegistry.teaSteamFactor01() < 0.05f)
    }

    @Test
    fun midiCodec_roundTripsPureStandardMidiFileWithoutWavHeaders() {
        val pageInsts = Array(EngineEarMidiEngine.NUM_PAGES) { EngineEarMidiEngine.InstrumentPreset.TINE_EPIANO }
        val snap = MidiPatternSnapshot(
            activeInstrument = EngineEarMidiEngine.InstrumentPreset.TINE_EPIANO,
            activeDrumKit = EngineEarMidiEngine.DrumKitPreset.KIT_909,
            pageInstrumentsIn = pageInsts,
            bpm = 122,
            arpMode = EngineEarMidiEngine.ArpMode.OFF,
            cutoffLaneEnabled = false,
            drumGridIn = Array(8) { r ->
                BooleanArray(EngineEarMidiEngine.TOTAL_STEPS) { st -> (r == 0 && st % 4 == 0) || (r == 2 && st % 2 == 1) }
            },
            synthNotesIn = IntArray(EngineEarMidiEngine.TOTAL_STEPS) { st -> if (st % 8 == 0) 60 else -1 },
            stepCutoffNormIn = FloatArray(EngineEarMidiEngine.TOTAL_STEPS) { 0.72f },
        )
        val bytes = SenviaMidiCodec.encode(snap)
        assertTrue("Encoded SMF must start with MThd", bytes.size > 24 && String(bytes, 0, 4) == "MThd")
        assertFalse("Pure MIDI codec must never contain RIFF header", String(bytes, 0, 4) == "RIFF")

        val decoded = SenviaMidiCodec.decode(bytes)
        assertNotNull("Encoded SMF must decode cleanly", decoded)
        assertEquals("BPM must survive SMF round-trip", 122, decoded!!.bpm)
        assertEquals("Synth note at step 0 must survive round-trip", 60, decoded.synthNotes[0])
        assertTrue("Kick drum at step 0 must survive round-trip", decoded.drumGrid[0][0])
    }

    @Test
    fun appVersion_exposesValidFallbackChannel() {
        assertEquals("universal", SenviaAppVersion.FALLBACK_CHANNEL)
    }

    @Test
    fun calendarPhenology_matchesWinterInDecemberAndSpringInThreeMonths() {
        val dec24 = com.senvia.workspace.grove.GroveCalendarPhenology.evaluate(358)
        assertEquals(com.senvia.workspace.grove.GroveSeason.WINTER_DORMANCY, dec24.season)
        assertTrue("December must be in winter hibernation", dec24.winterHibernation01 > 0.8f)
        assertTrue("Deciduous trees must be bare in late December", dec24.leafExpansion01 < 0.05f)
        assertTrue("Dormant winter buds should be present", dec24.budSwelling01 >= 0.20f)

        val springBudbreak = com.senvia.workspace.grove.GroveCalendarPhenology.evaluate(102)
        assertEquals(com.senvia.workspace.grove.GroveSeason.SPRING_BUDBREAK, springBudbreak.season)
        assertTrue("Spring must show active bud swelling", springBudbreak.budSwelling01 > 0.65f)
        assertTrue("Spring leaves should be partially unfurled", springBudbreak.leafExpansion01 in 0.15f..0.85f)

        val summer = com.senvia.workspace.grove.GroveCalendarPhenology.evaluate(196)
        assertEquals(com.senvia.workspace.grove.GroveSeason.SUMMER_CANOPY, summer.season)
        assertTrue("Summer must have full canopy", summer.leafExpansion01 > 0.95f)

        val autumn = com.senvia.workspace.grove.GroveCalendarPhenology.evaluate(295)
        assertEquals(com.senvia.workspace.grove.GroveSeason.AUTUMN_ABSCISSION, autumn.season)
        assertTrue("Autumn must shift foliage color", autumn.autumnHueProgress01 > 0.40f)
        assertTrue("Autumn must elevate leaf shedding rate", autumn.leafDropRateMult > 1.50f)
    }

    @Test
    fun quadriviumEngine_supportsFull12LevelsAndClampsHigherDepthsWithLod() {
        assertEquals("Quadrivium max depth ceiling must be capped at 12", 12, QuadriviumSpec.MAX_DEPTH_LEVELS)
        val specRequested21 = QuadriviumSpec(
            seed = 0x5E17A12L,
            maxDepth = 21,
            maxNodes = 2048,
            scaleRatio = 0.61803398875,
            angleRad = Math.toRadians(31.0),
            spatial3D = true,
        )
        assertEquals("Depths above 12 must clamp cleanly to 12", 12, specRequested21.normalized().maxDepth)

        val e1 = DeterministicQuadriviumEngine()
        val e2 = DeterministicQuadriviumEngine()
        val s1 = e1.generateFullStructure(specRequested21)
        val s2 = e2.generateFullStructure(specRequested21)

        assertTrue("12-level integrity gate must pass", s1.integrityPassed)
        assertTrue("Node budget must be respected", s1.nodes.size in 13..2048)
        assertEquals("12-level apical leader must reach full depth 12", 12, s1.nodes.maxOf { it.depth })
        assertEquals("12-level snapshot must be deterministic", s1.integrity.sha256Digest, s2.integrity.sha256Digest)

        val lod6 = SenviaQuadriviumService.extractLodView(s1, 6)
        assertTrue("LOD view must cap depth at 6", (lod6.nodes.maxOfOrNull { it.depth } ?: 0) <= 6)
        assertTrue("LOD view must be smaller than full 12-level mesh", lod6.nodes.size < s1.nodes.size)
    }

    @Test
    fun vdjBeatChopSequencer_quantizesSlicesAndAdvances2x16RemixGrid() {
        val seq = com.senvia.workspace.audio.VdjBeatChopSequencer()
        // Default: Single-line 16-Bar Sample Loop (120 BPM -> 1 bar = 2000ms per pad, pad 4 = 8000ms)
        assertEquals(16, seq.loopBars)
        assertTrue(seq.singleLineMode)
        assertTrue(seq.liveTapPlayMode)
        assertEquals(2000L, seq.stepDurationMs(120f))
        assertEquals(8000L, seq.sliceOffsetMs(4, 120f))

        // Split Left Deck A / Right Deck B independent buffer capture & live tap target calculation
        seq.captureDeckBuffer(isDeckA = true, posMs = 4120L, bpm = 120f)
        assertTrue(seq.bufferedA)
        assertEquals(4000L, seq.loopStartMsA)
        assertEquals(12000L, seq.computeLivePadTargetMs(deckRow = 0, stepIdx = 4, bpm = 120f))

        // 1-Bar 1/16th Beat Chop mode: 120 BPM -> 1 beat = 500ms, 1 bar = 2000ms, 1/16th step = 125ms
        seq.loopBars = 1
        assertEquals(125L, seq.stepDurationMs(120f))
        assertEquals(500L, seq.sliceOffsetMs(4, 120f))
        assertEquals(500L, seq.quantizeAnchorMs(530L, 120f))

        seq.applyPreset(1) // Alternating 2-step A/B chop
        assertTrue(seq.isStepActive(0, 0))
        assertFalse(seq.isStepActive(1, 0))
        assertFalse(seq.isStepActive(0, 2))
        assertTrue(seq.isStepActive(1, 2))

        seq.toggleStep(0, 0)
        assertFalse("Toggling active cell must deactivate it", seq.isStepActive(0, 0))

        seq.applyPreset(1)
        seq.remixLoopActive = true
        seq.resetClock(1000L)
        val ev0 = seq.evaluateStep(1000L, 120f, 120f)
        assertNotNull(ev0)
        assertEquals(0, ev0!!.stepIndex)
        assertTrue(ev0.deckAActive && ev0.seekDeckA)
        assertFalse(ev0.deckBActive)

        val ev2 = seq.evaluateStep(1255L, 120f, 120f) // step 2 -> Deck B rises
        assertNotNull(ev2)
        assertEquals(2, ev2!!.stepIndex)
        assertFalse(ev2.deckAActive)
        assertTrue(ev2.deckBActive && ev2.seekDeckB)

        // Scrolling dual-deck waveform ring buffer records energy cleanly
        com.senvia.workspace.audio.EngineEarVdjController.pushWaveformEnergySample(0.82f, 0.44f)
        assertTrue(com.senvia.workspace.audio.EngineEarVdjController.waveformA.any { it > 0.75f })
        assertTrue(com.senvia.workspace.audio.EngineEarVdjController.waveformB.any { it > 0.35f })
    }

    @Test
    fun treeBranchSelfSpacing_preventsSameDirectionClumping() {
        val solver = com.senvia.workspace.grove.FractalGrowthSolver()
        // Intentionally clump all 8 branches in the exact same +X direction!
        val clumped = List(8) {
            com.senvia.workspace.grove.FractalEndpointRecord(
                addressCode = it,
                dirX = 0.85f,
                dirY = 0.52f,
                dirZ = 0.02f * it,
                vigor = 1.0f,
            )
        }
        solver.enforceRadialSelfSpacing(clumped, canopySeed = 42L, iterations = 6)

        // Verify resulting branches spread cleanly across multiple quadrants (not stuck on +X!)
        val hasPosX = clumped.any { it.dirX > 0.25f }
        val hasNegX = clumped.any { it.dirX < -0.25f }
        val hasPosZ = clumped.any { it.dirZ > 0.25f }
        val hasNegZ = clumped.any { it.dirZ < -0.25f }
        assertTrue("Self-spaced branches must span +X and -X", hasPosX && hasNegX)
        assertTrue("Self-spaced branches must span +Z and -Z", hasPosZ && hasNegZ)
    }

    @Test
    fun rigidBodyPhysics_gravityStaticFrictionBuoyancyAndPairCollision() {
        val cedar = com.senvia.workspace.physics.SenviaBodyMaterialMechanics.CEDAR_WOOD
        val crate = com.senvia.workspace.physics.SenviaRigidBodyState(
            bodyId = "cedar_crate",
            widthM = 0.8f, heightM = 0.6f, depthM = 0.8f,
            massKg = 0.8f * 0.6f * 0.8f * cedar.densityKgM3,
            volumeM3 = 0.8f * 0.6f * 0.8f,
            staticFrictionMuS = cedar.staticFrictionMuS,
            kineticFrictionMuK = cedar.kineticFrictionMuK,
            restitution01 = cedar.restitution01,
        )
        val bench = com.senvia.workspace.physics.SenviaRigidBodyWorld.runEngineeringBench(crate)
        assertTrue("Cedar crate must pass statics checks", bench.passedAllStaticsChecks)
        assertTrue("Cedar crate (mu_s=0.55 > tan 15 deg) must hold statically on 15-deg incline", bench.holds15DegSlopeStatic)
        assertTrue("Cedar wood (420 kg/m3) must float in freshwater", bench.floatsInFreshWater)
        assertTrue("1.5m drop impact speed must reflect 1G gravity (~5.4 m/s)", bench.impactSpeedMps in 4.0f..6.2f)

        // Elastic/inelastic solid-body pair momentum conservation
        val a = com.senvia.workspace.physics.SenviaRigidBodyState("a", 1f, 1f, 1f, 10f, 1f, restitution01 = 0.5f).apply {
            x = 0f; vx = 4f
        }
        val b = com.senvia.workspace.physics.SenviaRigidBodyState("b", 1f, 1f, 1f, 10f, 1f, restitution01 = 0.5f).apply {
            x = 0.6f; vx = 0f
        }
        val pBefore = a.massKg * a.vx + b.massKg * b.vx
        assertTrue("Overlapping bodies must collide", com.senvia.workspace.physics.SenviaRigidBodyWorld.resolveBodyPairCollision(a, b))
        val pAfter = a.massKg * a.vx + b.massKg * b.vx
        assertEquals("Linear momentum must be conserved across solid collision", pBefore, pAfter, 1e-3f)
        assertTrue("Struck body b must gain forward velocity", b.vx > 1.0f)

        // 4-wheel vehicle rig derived from real CAD car dimensions
        val carRig = com.senvia.workspace.physics.SenviaVehicleDynamicsRig.fromDimensionsAndMass(
            title = "Senvia GT Coupe",
            widthM = 1.90f, heightM = 1.32f, lengthM = 4.48f, massKg = 1420f,
            dragCoeffCd = 0.29f, tireGripMu = 1.15f,
        )
        assertTrue("Wheelbase must scale realistically from car length", carRig.wheelbaseM in 2.4f..3.1f)
        assertTrue("Top speed must be realistic for 1420kg sports car", carRig.estimatedTopSpeedKmh in 190f..360f)
        assertTrue("Orbital gravity at 408km ISS altitude must be ~8.66 m/s^2", com.senvia.workspace.physics.SenviaRigidBodyWorld.earthOrbitalGravityMps2(408_000.0) in 8.5..8.8)
    }

    @Test
    fun openWorldAndPhysicalObjectSchema_exposeExpandedFootprintAndMechanics() {
        val reg = com.senvia.workspace.grove.GroveFieldRegistry()
        assertTrue("Open-world sector extent must exceed 55m x 55m", reg.worldExtentX() > 55f && reg.worldExtentZ() > 55f)
        val compass = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.nearbyBiomesCompassSummary()
        assertTrue("Horizon compass must list N/E/S/W neighboring biomes", compass.contains("N:") && compass.contains("E:") && compass.contains("S:") && compass.contains("W:"))

        val tea = com.senvia.workspace.grove.SenviaWorldObjectRegistry.findObjectByQuery("tea")
        assertNotNull(tea)
        val rb = tea!!.toRigidBodyState(1f, 0f, 1f)
        assertTrue("Rigid body converted from physical schema must preserve real mass & friction", rb.massKg > 0.01f && rb.staticFrictionMuS > 0.2f)
    }

    @Test
    fun objectEditorMtlPainterAndDtrLabArchetypes_workDeterministically() {
        // 1) Companion .MTL export with custom color, procedural texture & SI physics comments
        val sub = com.senvia.workspace.cad.CadSubcomponentObject(
            id = 1,
            name = "Sports_Body",
            vertexIndices = setOf(0, 1, 2),
            faceIndices = setOf(0),
            materialId = "mat:cfqi",
            customColorArgb = 0xFFD9383A.toInt(),
            textureKind = com.senvia.workspace.grove.ProceduralTextureKind.CERAMIC_GLAZE,
        )
        val mtl = com.senvia.workspace.cad.SenviaWavefrontObjIo.exportCompanionMtlString("Senvia_GT", listOf(sub))
        assertTrue("MTL must declare newmtl", mtl.contains("newmtl senvia_mat_1_mat_cfqi"))
        assertTrue("MTL must encode Kd color", mtl.contains("Kd "))
        assertTrue("MTL must embed procedural texture tag", mtl.contains("# senvia_texture CERAMIC_GLAZE"))
        assertTrue("MTL must embed SI friction & density", mtl.contains("mu_s=") && mtl.contains("density="))

        // 2) Registering a real-world painted CAD object into SenviaWorldObjectRegistry
        val regBench = com.senvia.workspace.grove.SenviaWorldObjectRegistry.registerPhysicalCadObject(
            idSlug = "unit_test_bench",
            displayName = "Sanctuary Cedar Bench",
            category = "Sanctuary Solid Body",
            widthM = 1.65f, heightM = 0.86f, depthM = 0.62f,
            massKg = 38.0f, volumeM3 = 0.09f,
            materialId = "mat:oak",
            albedoArgb = 0xFFA1623B.toInt(),
            textureKind = com.senvia.workspace.grove.ProceduralTextureKind.CEDAR_WOOD,
        )
        assertEquals(1.65f, regBench.physical.widthM, 1e-3f)
        assertEquals(0xFFA1623B.toInt(), regBench.texture.albedoArgb)
        assertTrue("Bench rigid body must hold on 15 deg slope", com.senvia.workspace.physics.SenviaRigidBodyWorld.runEngineeringBench(regBench.toRigidBodyState()).holds15DegSlopeStatic)

        // 3) DTR Lab intent routing for cars & Sanctuary Grove items
        val carTgt = com.senvia.workspace.webui.SentiaEngineeringToolPipeline.inferTargetFromBrief("build a red sports car with carbon body")
        assertEquals(com.senvia.workspace.cad.CadSimHotSwapTarget.DRIVING_SIM, carTgt)
        assertEquals("track_chassis", com.senvia.workspace.webui.SentiaEngineeringToolPipeline.defaultArchetypeForTarget(carTgt, "red sports car"))

        val benchTgt = com.senvia.workspace.webui.SentiaEngineeringToolPipeline.inferTargetFromBrief("cedar garden bench for sanctuary grove")
        assertEquals(com.senvia.workspace.cad.CadSimHotSwapTarget.SANCTUARY_GROVE, benchTgt)
        assertEquals("grove_bench", com.senvia.workspace.webui.SentiaEngineeringToolPipeline.defaultArchetypeForTarget(benchTgt, "cedar garden bench"))

        val boatTgt = com.senvia.workspace.webui.SentiaEngineeringToolPipeline.inferTargetFromBrief("wooden rowboat for the sanctuary pond")
        assertEquals(com.senvia.workspace.cad.CadSimHotSwapTarget.SANCTUARY_GROVE, boatTgt)
        assertEquals("grove_boat", com.senvia.workspace.webui.SentiaEngineeringToolPipeline.defaultArchetypeForTarget(boatTgt, "wooden rowboat"))
    }

    @Test
    fun vdjStudio_aspectScalingBeatMatchEqCutoffAndYoutubePlaylists() {
        // 1) Portrait 1080x1920 phone video inside 16:9 stage must pillarbox X > 1.0 in FIT_CONTAIN (zero squash!)
        val (fitX, fitY) = com.senvia.workspace.audio.EngineEarVdjController.computeAspectUvScale(
            videoWidth = 1080, videoHeight = 1920,
            viewportWidth = 1280, viewportHeight = 720,
            scaleMode = com.senvia.workspace.audio.EngineEarVdjController.VideoScaleMode.FIT_CONTAIN,
        )
        assertTrue("Portrait video on 16:9 FIT stage must pillarbox X (~3.16)", fitX > 2.5f && kotlin.math.abs(fitY - 1.0f) < 1e-4f)

        // 2) Beat-matching playback rate calculation
        val rate = com.senvia.workspace.audio.EngineEarVdjController.computeBeatMatchRate(120f, 128f)
        assertEquals(128f / 120f, rate, 1e-3f)

        // 3) Unified Master Output + Per-Channel CUT switch & EQ Kills
        com.senvia.workspace.audio.EngineEarVdjController.masterOutputGain01 = 0.90f
        com.senvia.workspace.audio.EngineEarVdjController.crossfader01 = 0.50f
        com.senvia.workspace.audio.EngineEarVdjController.channelA.cutoffSwitchActive = true
        com.senvia.workspace.audio.EngineEarVdjController.channelB.cutoffSwitchActive = false
        val (gA, gB) = com.senvia.workspace.audio.EngineEarVdjController.unifiedMasterDeckGains()
        assertEquals("Channel A CUT switch must silence Deck A completely", 0f, gA, 1e-5f)
        assertTrue("Channel B must remain audible on unified master bus", gB > 0.35f)
        com.senvia.workspace.audio.EngineEarVdjController.channelA.cutoffSwitchActive = false

        // 4) YouTube Video & Playlist URL parsing
        val listId = com.senvia.workspace.audio.EngineEarVdjController.extractYouTubePlaylistId("https://www.youtube.com/playlist?list=PLFgquLnL59alCl_2TQvOiD5Vgm1hCaGSI")
        assertEquals("PLFgquLnL59alCl_2TQvOiD5Vgm1hCaGSI", listId)
        val vidId = com.senvia.workspace.audio.EngineEarVdjController.extractYouTubeVideoId("https://youtu.be/jfKfPfyJRdk?list=RDjfKfPfyJRdk")
        assertEquals("jfKfPfyJRdk", vidId)
    }

    @Test
    fun mechWarriorEconomy_splitsSalvagedTonnageAndCreditsCleanly() {
        val eng = com.senvia.workspace.sims.SenviaMechWarriorEngine()
        eng.salvageCredits = 5000
        eng.salvageTons = 10

        // 55T Medium requires 20T salvage — high credits alone must NOT unlock it!
        val (failOk, failMsg) = eng.unlockChassisWithSalvage(com.senvia.workspace.sims.MechChassisClass.MEDIUM_STRIKER)
        assertFalse("Medium chassis must require salvaged tonnage, not credits", failOk)
        assertTrue(failMsg.contains("20T"))

        // With 35T salvage: unlock 55T Medium (-20T -> 15T left) and upgrade Reactive Armor (-10T -> 5T left)
        eng.salvageTons = 35
        val (unlockOk, _) = eng.unlockChassisWithSalvage(com.senvia.workspace.sims.MechChassisClass.MEDIUM_STRIKER)
        assertTrue(unlockOk)
        assertEquals(15, eng.salvageTons)
        assertEquals(5000, eng.salvageCredits)

        val (armorOk, _) = eng.upgradeModule(com.senvia.workspace.sims.MechUpgradeModule.REACTIVE_ARMOR)
        assertTrue("Reactive armor upgrade must spend salvaged tonnage", armorOk)
        assertEquals(5, eng.salvageTons)
        assertEquals(5000, eng.salvageCredits)

        // Weapons upgrade must spend Credits (CR) and NOT salvaged tonnage!
        val (wpnOk, _) = eng.upgradeModule(com.senvia.workspace.sims.MechUpgradeModule.PRIMARY_ENERGY)
        assertTrue("Energy weapon upgrade must spend credits", wpnOk)
        assertEquals(5, eng.salvageTons)
        assertEquals(4650, eng.salvageCredits)
    }

    @Test
    fun groveTrees_remainFullyShapedAtAllDistances() {
        val solver = com.senvia.workspace.grove.FractalGrowthSolver()
        assertEquals(4, solver.computeLodDepthForDistance(2.5f))
        assertEquals(4, solver.computeLodDepthForDistance(18.0f))
        assertEquals(4, solver.computeLodDepthForDistance(85.0f))
    }

    @Test
    fun vdjQuantizedLiveTap_snapsToNextBeatBoundaryCleanly() {
        val seq = com.senvia.workspace.audio.VdjBeatChopSequencer()
        seq.resetClock(1000L)
        // At 120 BPM (500ms/beat), tapping at 1120ms must wait 380ms and fire cleanly at 1500ms!
        val waitMs = seq.scheduleQuantizedPadTrigger(targetDeckMode = 0, stepIdx = 6, nowMs = 1120L, bpm = 120f)
        assertEquals(380L, waitMs)
        assertTrue("Pad must NOT fire before beat boundary", seq.pollDueQuantizedPadTrigger(1490L) == null)
        val due = seq.pollDueQuantizedPadTrigger(1505L)
        assertNotNull("Pad must fire once beat boundary is reached", due)
        assertEquals(0, due!!.first)
        assertEquals(6, due.second)
        assertTrue("Pad trigger must clear after firing once", seq.pollDueQuantizedPadTrigger(1520L) == null)
    }
}
