package com.senvia.workspace

import com.senvia.workspace.cad.SenviaCabGenerativeAssemblyDesigner
import com.senvia.workspace.cad.SenviaCircuitDesignAndCalloutLab
import com.senvia.workspace.cad.SenviaCircuitProcessFlowRenderer
import com.senvia.workspace.grove.ForestArthropodKind
import com.senvia.workspace.grove.GroveSanctuaryCitadelComplex
import com.senvia.workspace.grove.GroveWorldInspectorAndMicroEcology
import com.senvia.workspace.grove.SanctuaryGroveSimulation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SenviaV186ProcessEngineeringAndMicroEcologyTest {

    private fun resolveRepoRoot(): File {
        val candidates = listOf(File("."), File(".."), File("../.."))
        return candidates.firstOrNull { File(it, "SenviaOS/app/src/main/java").isDirectory }
            ?: error("Cannot resolve repo root from ${File(".").absolutePath}")
    }

    @Test
    fun circuitProcessFlowRouterProducesCleanMstTracesAnd3dCopper() {
        for ((tplId, _) in SenviaCircuitDesignAndCalloutLab.TEMPLATE_OPTIONS) {
            val design = SenviaCircuitDesignAndCalloutLab.loadTemplate(tplId)
            val solve = SenviaCircuitDesignAndCalloutLab.solveCircuitAndAuditErc(design)
            val segs = SenviaCircuitProcessFlowRenderer.routeNetTraces(design, solve)
            assertTrue("Template $tplId should route non-empty MST traces", segs.isNotEmpty())
            val seenPairs = HashSet<String>()
            for (s in segs) {
                assertTrue("Trace width invalid on ${s.netName}", s.widthMm >= 0.25f)
                val key = "${s.netName}:${s.x0Mm},${s.y0Mm}->${s.x1Mm},${s.y1Mm}"
                assertTrue("Duplicate hairball trace detected: $key", seenPairs.add(key))
            }
            val pcbAsm = SenviaCircuitDesignAndCalloutLab.build3dPcbAssembly(design)
            val hasCopper = pcbAsm.components.any { it.partNumber.startsWith("TRC-") && it.materialId == "mat:cu110" }
            assertTrue("3D PCB assembly for $tplId must include routed mat:cu110 copper traces", hasCopper)
        }
    }

    @Test
    fun cabCitadelAndDetailedAssembliesPassIntegrity() {
        val brief = SenviaCabGenerativeAssemblyDesigner.defaultBriefForArchetype("sanctuary_citadel_complex")
        val asm = SenviaCabGenerativeAssemblyDesigner.synthesizeAssembly(brief, explode01 = 0.25f)
        assertTrue("Citadel should contain >= 9 discrete architectural subcomponents, got ${asm.components.size}", asm.components.size >= 9)
        assertEquals(
            "Sanctuary Citadel complex must classify as L3_MULTISUBSYSTEM_MACHINE",
            SenviaCabGenerativeAssemblyDesigner.GenerativeHierarchyLevel.L3_MULTISUBSYSTEM_MACHINE,
            asm.hierarchyLevel,
        )
        val terraceMat = com.senvia.workspace.grove.GroveEngineeringAndMaterialsTables.findMaterialSpec(asm.components.first().materialId)
        assertEquals("CIT-01 terrace must resolve registered basalt material", "mat:basalt", terraceMat.id)
        val names = asm.components.map { it.name }.toSet()
        assertTrue("Missing Stone Library wing", "Stone_Library_Scriptorium_Wing" in names)
        assertTrue("Missing Observatory Rotunda wing", "Central_Observatory_Rotunda" in names)
        assertTrue("Missing Botanical Conservatory wing", "East_Botanical_Conservatory_Wing" in names)
        assertTrue("Citadel combined mesh must be populated", asm.combinedMesh.vertexCount > 40 && asm.combinedMesh.triIndices.size > 60)

        val rover = SenviaCabGenerativeAssemblyDesigner.synthesizeAssembly(
            SenviaCabGenerativeAssemblyDesigner.defaultBriefForArchetype("cell_phone_robot_rover"),
        )
        assertTrue("Detailed rover mesh must be non-empty", rover.combinedMesh.vertexCount > 60)
    }

    @Test
    fun millipedeTinySpiderCitadelAndInspectorWorkOnDryGround() {
        val sim = SanctuaryGroveSimulation()
        val bugs = sim.volumetricCycle.forestBugs
        val millipede = bugs.firstOrNull { it.kind == ForestArthropodKind.LITTER_MILLIPEDE }
        val spider = bugs.firstOrNull { it.kind == ForestArthropodKind.TINY_WOODLAND_SPIDER }
        assertTrue("Simulation must seed LITTER_MILLIPEDE", millipede != null)
        assertTrue("Simulation must seed TINY_WOODLAND_SPIDER", spider != null)
        assertTrue("Millipede must be on dry ground", sim.fieldRegistry.waterDepthAt(millipede!!.x, millipede.z) <= 0.02f)
        assertTrue("Tiny spider must be on dry ground", sim.fieldRegistry.waterDepthAt(spider!!.x, spider.z) <= 0.02f)

        val (rx, _) = GroveSanctuaryCitadelComplex.wingAnchorXZ(sim, "rotunda")
        val (ex, _) = GroveSanctuaryCitadelComplex.wingAnchorXZ(sim, "cloister")
        assertTrue("Rotunda and Cloister wings must sit opposite sides of Library", rx < sim.stoneGroveLibrary.centerX && ex > sim.stoneGroveLibrary.centerX)

        for (key in listOf("millipede", "spider", "citadel", "library", "rotunda", "cloister", "origin", "dodecagram")) {
            val rec = GroveWorldInspectorAndMicroEcology.inspectTargetByKind(sim, key)
            assertTrue("inspectTargetByKind($key) returned null", rec != null)
            assertTrue("Blank liveReadings for $key", rec!!.liveReadings.isNotBlank())
            assertTrue("Blank firstPrinciplesNote for $key", rec.firstPrinciplesNote.isNotBlank())
        }
    }

    @Test
    fun allTouchedKotlinFilesRemainBelow100Declarations() {
        val root = resolveRepoRoot()
        val declRegex = Regex("\\b(class|interface|object|fun)\\s+")
        val paths = listOf(
            "SenviaOS/app/src/main/java/com/senvia/workspace/cad/SenviaCircuitProcessFlowRenderer.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/cad/SenviaCircuitDesignAndCalloutLab.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/cad/SenviaCabArchitecturalComponents.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/cad/SenviaCabGenerativeAssemblyDesigner.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/grove/GroveSanctuaryCitadelComplex.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/grove/GroveWorldInspectorAndMicroEcology.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/grove/GroveVolumetricEcology4D.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/grove/GroveStoneLibraryAndWorldEngine.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/grove/GroveOpenGlSurfaceRenderer.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/grove/GroveSimulationView.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/shell/SenviaQuickNavAndAdbStream.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/shell/SenviaHomeInstrumentBezel.kt",
            "SenviaOS/app/src/main/java/com/senvia/workspace/shell/SenviaWatchFaceAndHomeLayouts.kt",
        )
        for (rel in paths) {
            val f = File(root, rel)
            assertTrue("Missing file $rel", f.isFile)
            val count = declRegex.findAll(f.readText(Charsets.UTF_8)).count()
            assertTrue("$rel has $count declarations (must be < 100)", count < 100)
        }
    }
}
