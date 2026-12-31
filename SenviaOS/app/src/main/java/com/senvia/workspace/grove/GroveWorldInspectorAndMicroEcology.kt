package com.senvia.workspace.grove

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.lang.ref.WeakReference
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * Universal "Look Closer" World Inspector, articulated Millipede & Tiny Woodland Spider renderers
 * (Software 3D+ and OpenGL ES 2.0 parity), and Orthographic macro->micro scale-bar HUD (v1.8.6).
 */
object GroveWorldInspectorAndMicroEcology {

    data class GroveInspectionRecord(
        val id: String,
        val category: String,
        val title: String,
        val subtitle: String,
        val worldX: Float,
        val worldZ: Float,
        val lookCloserZoom: Float,
        val liveReadings: String,
        val firstPrinciplesNote: String,
    )

    @Volatile var inspectModeEnabled: Boolean = false
    @Volatile var activeInspection: GroveInspectionRecord? = null
    @Volatile var activePanelRef: WeakReference<GroveSimulationPanel>? = null

    val cardCloserBtnRect = RectF()
    val cardWalkBtnRect = RectF()
    val cardCloseBtnRect = RectF()

    /** Finds and builds a rich inspection record for the nearest entity at `(tapWx, tapWz)`. */
    fun inspectNearestAtWorldXZ(
        sim: SanctuaryGroveSimulation,
        tapWx: Float,
        tapWz: Float,
        cameraZoom: Float,
    ): GroveInspectionRecord? {
        val reg = sim.fieldRegistry
        // 1) Micro-fauna priority when tapped closely or zoomed in
        val bugPickR = if (cameraZoom >= 3.5f) 1.6f else 0.75f
        val bug = sim.volumetricCycle.forestBugs.minByOrNull { hypot(it.x - tapWx, it.z - tapWz) }
        if (bug != null && hypot(bug.x - tapWx, bug.z - tapWz) <= bugPickR) {
            return buildBugRecord(sim, bug).also { activeInspection = it }
        }
        // 2) Macro-fauna
        val animal = sim.animalGraphs.minByOrNull { hypot(it.rootX - tapWx, it.rootZ - tapWz) }
        if (animal != null && hypot(animal.rootX - tapWx, animal.rootZ - tapWz) <= 2.1f) {
            return buildAnimalRecord(animal).also { activeInspection = it }
        }
        // 3) Citadel Wings
        if (sim.stoneGroveLibrary.presentInSector) {
            val (rx, rz) = GroveSanctuaryCitadelComplex.wingAnchorXZ(sim, "rotunda")
            if (hypot(rx - tapWx, rz - tapWz) <= 2.6f) return buildWingRecord(sim, "rotunda").also { activeInspection = it }
            val (ex, ez) = GroveSanctuaryCitadelComplex.wingAnchorXZ(sim, "cloister")
            if (hypot(ex - tapWx, ez - tapWz) <= 2.6f) return buildWingRecord(sim, "cloister").also { activeInspection = it }
            if (hypot(sim.stoneGroveLibrary.centerX - tapWx, sim.stoneGroveLibrary.centerZ - tapWz) <= 3.1f) {
                return buildWingRecord(sim, "library").also { activeInspection = it }
            }
        }
        // 4) Origin & Dodecagram & Pavilion
        val oXZ = FloatArray(2)
        GroveOriginAndDodecagramSanctuary.originWorldXZ(reg, oXZ, sim)
        if (hypot(oXZ[0] - tapWx, oXZ[1] - tapWz) <= 2.0f) return inspectTargetByKind(sim, "origin")
        val dXZ = FloatArray(2)
        GroveOriginAndDodecagramSanctuary.dodecagramShrineWorldXZ(reg, dXZ)
        if (hypot(dXZ[0] - tapWx, dXZ[1] - tapWz) <= 2.0f) return inspectTargetByKind(sim, "dodecagram")
        if (hypot(sim.sanctuaryArchitecture.centerX - tapWx, sim.sanctuaryArchitecture.centerZ - tapWz) <= 3.5f) {
            return inspectTargetByKind(sim, "pavilion")
        }
        // 5) Moss cushions, mushrooms & trees
        val moss = sim.volumetricCycle.mossPatches.minByOrNull { hypot(it.x - tapWx, it.z - tapWz) }
        if (moss != null && hypot(moss.x - tapWx, moss.z - tapWz) <= 1.2f) return buildMossRecord(moss).also { activeInspection = it }
        val tr = sim.treeEntities.minByOrNull { hypot(it.baseX - tapWx, it.baseZ - tapWz) }
        if (tr != null && hypot(tr.baseX - tapWx, tr.baseZ - tapWz) <= 2.2f) {
            return GroveInspectionRecord(
                id = "tree:${tr.entityIndex}",
                category = "FLORA • ARBOREAL",
                title = "${tr.genome.displayName} (#${tr.entityIndex})",
                subtitle = tr.genome.speciesId,
                worldX = tr.baseX, worldZ = tr.baseZ, lookCloserZoom = 5.5f,
                liveReadings = String.format(Locale.US, "Maturity %.2f • Trunk R %.2fm • Wood ρ=%.0f kg/m³", tr.maturityScale, tr.genome.baseTrunkRadiusM * tr.maturityScale, BotanicalFractalConstants.woodDensityKgPerM3(tr.genome.speciesId)),
                firstPrinciplesNote = "Murray's Law r_p³ = Σr_i³ governs sap conductance while golden-angle phyllotaxis (137.5°) minimizes self-shading.",
            ).also { activeInspection = it }
        }
        return null
    }

    fun inspectTargetByKind(sim: SanctuaryGroveSimulation, kindKey: String): GroveInspectionRecord? {
        val reg = sim.fieldRegistry
        val rec = when (kindKey.trim().lowercase(Locale.US)) {
            "millipede" -> sim.volumetricCycle.forestBugs.firstOrNull { it.kind == ForestArthropodKind.LITTER_MILLIPEDE }?.let { buildBugRecord(sim, it) }
            "spider" -> sim.volumetricCycle.forestBugs.firstOrNull { it.kind == ForestArthropodKind.TINY_WOODLAND_SPIDER }?.let { buildBugRecord(sim, it) }
            "citadel" -> {
                val (fx, fz) = GroveSanctuaryCitadelComplex.wingAnchorXZ(sim, "forecourt")
                GroveInspectionRecord(
                    id = "citadel:complex", category = "ARCHITECTURE • 3-WING COMPLEX",
                    title = "Sanctuary Citadel & Cloister Complex",
                    subtitle = "Rotunda • Library Scriptorium • Botanical Cloister",
                    worldX = fx, worldZ = fz, lookCloserZoom = 3.2f,
                    liveReadings = "3 Connected Wings • Forecourt terrace • Covered stone galleries",
                    firstPrinciplesNote = "The Stone Library is only one wing: observation (West Rotunda), archive (Center Library), and living ecology (East Conservatory) share one masonry datum.",
                )
            }
            "rotunda", "west" -> buildWingRecord(sim, "rotunda")
            "cloister", "conservatory", "east" -> buildWingRecord(sim, "cloister")
            "library" -> buildWingRecord(sim, "library")
            "origin" -> {
                val xz = FloatArray(2); GroveOriginAndDodecagramSanctuary.originWorldXZ(reg, xz, sim)
                GroveInspectionRecord(
                    id = "landmark:origin", category = "LOCUS • 0·1·φ·π",
                    title = "The Origin Moss Glade",
                    subtitle = "Chapter 0 Sanctuary Departure Locus",
                    worldX = xz[0], worldZ = xz[1], lookCloserZoom = 6.0f,
                    liveReadings = String.format(Locale.US, "Pos (%.2f, %.2f) • Pulse %.0f%% • Resonance %.0f%%", xz[0], xz[1], GroveOriginAndDodecagramSanctuary.originPulseWave01 * 100f, GroveOriginAndDodecagramSanctuary.originResonance01 * 100f),
                    firstPrinciplesNote = "Dry western mossy glade facing east toward the Pavilion via a 24-node logarithmic cyan moss-rune trail.",
                )
            }
            "dodecagram" -> {
                val xz = FloatArray(2); GroveOriginAndDodecagramSanctuary.dodecagramShrineWorldXZ(reg, xz)
                val seg = ((sim.activeDodecagramSegment % 12) + 12) % 12
                GroveInspectionRecord(
                    id = "landmark:dodecagram", category = "TOPOLOGY • {12/5} POLYHEDRON",
                    title = "3D Golden-Ratio Dodecagram",
                    subtitle = "Virtue ${seg + 1}/12: ${GroveOriginAndDodecagramSanctuary.virtueTitle(seg)}",
                    worldX = xz[0], worldZ = xz[1], lookCloserZoom = 7.0f,
                    liveReadings = "12 vertices on S² • 30 hull edges + 30 star chords • 12 Origin rays",
                    firstPrinciplesNote = "Exact golden-ratio icosahedron coordinates unify celestial timekeeping (2h diurnal steps) and harmonic scale pitches.",
                )
            }
            "pavilion" -> GroveInspectionRecord(
                id = "landmark:pavilion", category = "ARCHITECTURE • PAVILION",
                title = "Sanctuary Octagonal Pavilion & Medallion",
                subtitle = "{12/5} + {12/4} Hearth Floor Inlay",
                worldX = sim.sanctuaryArchitecture.centerX, worldZ = sim.sanctuaryArchitecture.centerZ, lookCloserZoom = 5.0f,
                liveReadings = String.format(Locale.US, "8 columns • Plinth R=%.2fm • Hearth %s", GroveSanctuaryArchitecture.OUTER_PLINTH_RADIUS_M, if (sim.sanctuaryCandleLit) "LIT" else "OFF"),
                firstPrinciplesNote = "Axial compressive load σ = F/A and solar oculus ray projection align architectural symmetry with daily altitude.",
            )
            "moss" -> sim.volumetricCycle.mossPatches.firstOrNull()?.let { buildMossRecord(it) }
            "animal" -> sim.animalGraphs.firstOrNull()?.let { buildAnimalRecord(it) }
            else -> null
        }
        activeInspection = rec
        return rec
    }

    private fun buildBugRecord(sim: SanctuaryGroveSimulation, bug: ForestArthropodBug): GroveInspectionRecord {
        val elev = sim.fieldRegistry.terrainHeightAt(bug.x, bug.z)
        val note = when (bug.kind) {
            ForestArthropodKind.LITTER_MILLIPEDE ->
                "Diplopod detritivore: paired metachronal leg waves propel ~9 body segments to shred lignin/leaf litter into mineralized humus for fungi."
            ForestArthropodKind.TINY_WOODLAND_SPIDER ->
                "Micro-predator (0.14 g): 8 hydraulically extended legs patrol a silk dragline & dew-beaded orb anchor, balancing forest-floor insect density."
            ForestArthropodKind.CARABUS_GROUND_BEETLE ->
                "Iridescent nocturnal carabid hunter turning fallen wood into micro-habitats while cycling organic nitrogen."
            ForestArthropodKind.WOODLAND_PILLBUG_ISOPOD ->
                "Terrestrial crustacean breathing via moisture-dependent pleopods; concentrates leaf-litter calcium back into topsoil."
        }
        return GroveInspectionRecord(
            id = "bug:${bug.id}",
            category = "MICRO-FAUNA • ${bug.kind.name}",
            title = "${bug.kind.label} (#${bug.id})",
            subtitle = String.format(Locale.US, "Length %.1f mm • Mass %.2f g", bug.kind.bodyLengthM * 1000f, bug.kind.bodyMassGrams),
            worldX = bug.x, worldZ = bug.z, lookCloserZoom = 14.0f,
            liveReadings = String.format(Locale.US, "Pos (%.2f, %.2f) • Elev %.2fm • Shredded %.2fg • v=%.2fm/s", bug.x, bug.z, elev, bug.shreddedDetritusGrams, bug.speedMps),
            firstPrinciplesNote = note,
        )
    }

    private fun buildWingRecord(sim: SanctuaryGroveSimulation, wingId: String): GroveInspectionRecord {
        val (wx, wz) = GroveSanctuaryCitadelComplex.wingAnchorXZ(sim, wingId)
        return when (wingId) {
            "rotunda" -> GroveInspectionRecord(
                "wing:rotunda", "ARCHITECTURE • WEST WING", "Observatory Rotunda & Astrolabe Dome", "Oxidized Copper Dome • 8 Columns",
                wx, wz, 5.5f, "Radius 2.25 m • Oculus height 4.8 m • Rotating meridian ring",
                "Tracks celestial altitude & azimuth aligned to the real-time S³ sky dome.",
            )
            "cloister" -> GroveInspectionRecord(
                "wing:cloister", "ARCHITECTURE • EAST WING", "Botanical Cloister & Conservatory", "Stone Arcade • Glazed Skylight • Water Runnel",
                wx, wz, 5.5f, "Span 4.3×3.5 m • Central herbarium trough & gravity water channel",
                "Connects living field botany directly to the archival Library wing.",
            )
            else -> GroveInspectionRecord(
                "wing:library", "ARCHITECTURE • CENTRAL WING", "Stone Library & Scriptorium", "Central Wing of Sanctuary Citadel",
                wx, wz, 5.5f, "105 Canonical Works • 852 Loci • 18,000 Ordered Axioms • Walkable Portal",
                "One wing of the larger 3-wing Citadel — walk up to the south portico to enter the archive.",
            )
        }
    }

    private fun buildAnimalRecord(ag: AnimalStructuralGraph): GroveInspectionRecord = GroveInspectionRecord(
        id = "animal:${ag.animalId}",
        category = "FAUNA • ${ag.species.speciesId.uppercase(Locale.US)}",
        title = ag.displayName,
        subtitle = "Neuromechanical Structural Graph (${ag.bones.size} bones)",
        worldX = ag.rootX, worldZ = ag.rootZ, lookCloserZoom = 6.5f,
        liveReadings = String.format(Locale.US, "Pos (%.2f, %.2f) • v=%.2f m/s • Gait φ=%.1f rad", ag.rootX, ag.rootZ, hypot(ag.rootVx, ag.rootVz), ag.gaitPhaseRad),
        firstPrinciplesNote = "Articulated skeleton, Hill-type muscle bellies & line-of-sight ethology drive real-time locomotion.",
    )

    private fun buildMossRecord(mp: BryophyteMossPatch): GroveInspectionRecord = GroveInspectionRecord(
        id = "moss:${mp.id}",
        category = "BRYOPHYTE • ${mp.substrateKind.name}",
        title = "Velvet Moss Cushion (#${mp.id})",
        subtitle = "Microclimate Moisture Sponge",
        worldX = mp.x, worldZ = mp.z, lookCloserZoom = 12.0f,
        liveReadings = String.format(Locale.US, "Radius %.2fm • Thickness %.1fmm • Hydration %.0f%%", mp.radiusM, mp.thicknessM * 1000f, mp.hydration01 * 100f),
        firstPrinciplesNote = "Non-vascular bryophytes absorb dew directly through leaf lamellae on shaded north-facing stone and deadwood.",
    )

    /** Articulated Software 3D+ drawing for Millipede, Tiny Woodland Spider (+ silk strand), Beetle & Isopod. */
    fun drawArticulatedArthropodSw(
        canvas: Canvas,
        bug: ForestArthropodBug,
        sx: Float,
        sy: Float,
        halfPx: Float,
        d: Float,
        cameraZoom: Float,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
        includeLabels: Boolean,
    ) {
        val ca = cos(bug.headingRad); val sa = sin(bug.headingRad)
        val px = -sa; val py = ca
        when (bug.kind) {
            ForestArthropodKind.LITTER_MILLIPEDE -> {
                val segCount = 9
                val segStep = (halfPx * 0.28f).coerceAtLeast(1.1f * d)
                val segR = (halfPx * 0.20f).coerceAtLeast(1.0f * d)
                linePaint.color = 0xCC3E2723.toInt()
                linePaint.strokeWidth = max(0.8f, segR * 0.34f)
                for (i in 0 until segCount) {
                    val t = i - segCount * 0.5f
                    val sway = sin(bug.legPhase * 1.4f - i * 0.65f) * segR * 0.42f
                    val cx = sx + ca * (t * segStep) + px * sway
                    val cy = sy + sa * (t * segStep) + py * sway
                    val legWave = sin(bug.legPhase * 3.0f - i * 0.85f) * segR * 0.65f
                    if (halfPx >= 3.0f * d) {
                        canvas.drawLine(cx - px * segR * 1.85f + ca * legWave * 0.4f, cy - py * segR * 1.85f + sa * legWave * 0.4f, cx + px * segR * 1.85f - ca * legWave * 0.4f, cy + py * segR * 1.85f - sa * legWave * 0.4f, linePaint)
                    }
                    fillPaint.color = if (i % 2 == 0) 0xFF6D3B1A.toInt() else 0xFFA15826.toInt()
                    canvas.drawCircle(cx, cy, segR * (if (i == segCount - 1) 1.12f else 0.96f), fillPaint)
                }
                // Twin sensory antennae
                val hx = sx + ca * (segCount * 0.5f * segStep)
                val hy = sy + sa * (segCount * 0.5f * segStep)
                linePaint.color = 0xFFD97706.toInt()
                canvas.drawLine(hx, hy, hx + (ca + px * 0.6f) * segR * 2.2f, hy + (sa + py * 0.6f) * segR * 2.2f, linePaint)
                canvas.drawLine(hx, hy, hx + (ca - px * 0.6f) * segR * 2.2f, hy + (sa - py * 0.6f) * segR * 2.2f, linePaint)
            }
            ForestArthropodKind.TINY_WOODLAND_SPIDER -> {
                val bodyR = (halfPx * 0.30f).coerceAtLeast(1.4f * d)
                // Delicate glistening silk dragline & miniature anchor web at high zoom
                if (halfPx >= 3.5f * d) {
                    linePaint.color = 0x88E0F7FA.toInt(); linePaint.strokeWidth = max(0.6f, 0.7f * d)
                    val wr = bodyR * 4.8f
                    for (sp in 0 until 6) {
                        val a = sp * (PI.toFloat() / 3f)
                        canvas.drawLine(sx, sy, sx + cos(a) * wr, sy + sin(a) * wr, linePaint)
                    }
                    canvas.drawCircle(sx, sy, wr * 0.48f, linePaint)
                    canvas.drawCircle(sx, sy, wr * 0.82f, linePaint)
                }
                // 8 articulated stepping legs (two joint bends)
                linePaint.color = 0xFF1F2937.toInt(); linePaint.strokeWidth = max(0.9f, bodyR * 0.28f)
                for (side in intArrayOf(-1, 1)) {
                    for (leg in 0 until 4) {
                        val baseAng = bug.headingRad + side * (0.48f + leg * 0.52f)
                        val wave = sin(bug.legPhase * 2.6f + leg * 1.1f + side) * 0.14f
                        val kx = sx + cos(baseAng + wave) * bodyR * 2.1f
                        val ky = sy + sin(baseAng + wave) * bodyR * 2.1f
                        val tx = sx + cos(baseAng + wave * 1.4f + side * 0.22f) * bodyR * 3.4f
                        val ty = sy + sin(baseAng + wave * 1.4f + side * 0.22f) * bodyR * 3.4f
                        canvas.drawLine(sx, sy, kx, ky, linePaint)
                        canvas.drawLine(kx, ky, tx, ty, linePaint)
                    }
                }
                // Abdomen + cephalothorax + amber dorsal mark
                fillPaint.color = 0xFF292524.toInt()
                canvas.drawCircle(sx - ca * bodyR * 1.05f, sy - sa * bodyR * 1.05f, bodyR * 1.18f, fillPaint)
                fillPaint.color = 0xFFF59E0B.toInt()
                canvas.drawCircle(sx - ca * bodyR * 1.05f, sy - sa * bodyR * 1.05f, bodyR * 0.40f, fillPaint)
                fillPaint.color = 0xFF44403C.toInt()
                canvas.drawCircle(sx + ca * bodyR * 0.55f, sy + sa * bodyR * 0.55f, bodyR * 0.72f, fillPaint)
            }
            ForestArthropodKind.CARABUS_GROUND_BEETLE -> {
                val r = (halfPx * 0.45f).coerceAtLeast(1.6f * d)
                fillPaint.color = 0xFF047857.toInt()
                canvas.drawOval(sx - r * 1.25f, sy - r * 0.8f, sx + r * 1.25f, sy + r * 0.8f, fillPaint)
                fillPaint.color = 0xFF34D399.toInt()
                canvas.drawCircle(sx + ca * r * 0.4f, sy + sa * r * 0.4f, r * 0.42f, fillPaint)
            }
            ForestArthropodKind.WOODLAND_PILLBUG_ISOPOD -> {
                val r = (halfPx * 0.42f).coerceAtLeast(1.5f * d)
                fillPaint.color = 0xFF64748B.toInt()
                canvas.drawOval(sx - r * 1.1f, sy - r * 0.75f, sx + r * 1.1f, sy + r * 0.75f, fillPaint)
                linePaint.color = 0xFF94A3B8.toInt(); linePaint.strokeWidth = max(0.7f, 0.8f * d)
                canvas.drawLine(sx - px * r * 0.7f, sy - py * r * 0.7f, sx + px * r * 0.7f, sy + py * r * 0.7f, linePaint)
            }
        }
        if (includeLabels && cameraZoom >= 3.2f) {
            badgePaint.color = if (bug.kind == ForestArthropodKind.TINY_WOODLAND_SPIDER) 0xFFFDE047.toInt() else 0xFFA5D6A7.toInt()
            canvas.drawText(bug.kind.label, sx + halfPx + 4f * d, sy + 3f * d, badgePaint)
        }
    }

    /** Hardware OpenGL ES 2.0 emission of forest-floor micro-fauna (Millipede, Tiny Spider + silk strand, Beetle, Isopod). */
    fun emitForestFloorMicroFaunaGl(
        sim: SanctuaryGroveSimulation,
        reg: GroveFieldRegistry,
        emitEllipsoid: (Boolean, Float, Float, Float, Float, Float, Float, Int, Int, Int) -> Unit,
        emitPrism: (Boolean, Float, Float, Float, Float, Float, Float, Float, Float, Int) -> Unit,
        emitPoint: (Float, Float, Float, Int, Float) -> Unit,
    ) {
        val bugs = sim.volumetricCycle.forestBugs
        for (i in bugs.indices) {
            val bug = bugs[i]
            val by = reg.terrainHeightAt(bug.x, bug.z) + 0.032f
            val ca = cos(bug.headingRad); val sa = sin(bug.headingRad)
            val px = -sa; val py = ca
            when (bug.kind) {
                ForestArthropodKind.LITTER_MILLIPEDE -> {
                    for (s in -3..3) {
                        val sway = sin(bug.legPhase * 1.4f - s * 0.65f) * 0.014f
                        val sx = bug.x + ca * (s * 0.026f) + px * sway
                        val sz = bug.z + sa * (s * 0.026f) + py * sway
                        val col = if ((s and 1) == 0) 0xFF7C3F19.toInt() else 0xFFB45E26.toInt()
                        emitEllipsoid(true, sx, by, sz, 0.018f, 0.014f, 0.018f, col, 4, 2)
                    }
                    emitPoint(bug.x + ca * 0.095f, by + 0.015f, bug.z + sa * 0.095f, 0xFFF59E0B.toInt(), 3.2f)
                }
                ForestArthropodKind.TINY_WOODLAND_SPIDER -> {
                    emitEllipsoid(true, bug.x - ca * 0.022f, by + 0.008f, bug.z - sa * 0.022f, 0.022f, 0.018f, 0.022f, 0xFF292524.toInt(), 4, 2)
                    emitEllipsoid(true, bug.x + ca * 0.016f, by + 0.006f, bug.z + sa * 0.016f, 0.014f, 0.012f, 0.014f, 0xFFF59E0B.toInt(), 4, 2)
                    // Silk web radiating strands
                    for (sp in 0 until 4) {
                        val a = sp * (PI.toFloat() / 4f)
                        emitPrism(false, bug.x - cos(a) * 0.16f, by + 0.005f, bug.z - sin(a) * 0.16f, bug.x + cos(a) * 0.16f, by + 0.005f, bug.z + sin(a) * 0.16f, 0.0025f, 0.0025f, 0xAACCFBF1.toInt())
                    }
                    emitPoint(bug.x, by + 0.025f, bug.z, 0xFFFDE047.toInt(), 3.5f)
                }
                ForestArthropodKind.CARABUS_GROUND_BEETLE -> {
                    emitEllipsoid(true, bug.x, by, bug.z, 0.024f, 0.015f, 0.018f, 0xFF059669.toInt(), 4, 2)
                }
                ForestArthropodKind.WOODLAND_PILLBUG_ISOPOD -> {
                    emitEllipsoid(true, bug.x, by, bug.z, 0.018f, 0.011f, 0.014f, 0xFF64748B.toInt(), 4, 2)
                }
            }
        }
    }

    /** Renders orthographic metric scale bar, zoom lens badge, pulsing reticle, and Inspect Card HUD. */
    fun drawOrthoScaleAndInspectionHudSw(
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        w: Float,
        h: Float,
        d: Float,
        cameraMode: GroveCameraMode,
        cameraZoom: Float,
        tf: Typeface,
        projector: GroveProjector,
    ) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf }

        // 1) Orthographic Metric Scale Bar & Magnification Lens Badge
        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
            val extX = sim.solver.worldExtentX(); val extZ = sim.solver.worldExtentZ()
            val availW = (w - 32f * d).coerceAtLeast(20f)
            val availH = (h - 58f * d).coerceAtLeast(20f)
            val pxPerM = (kotlin.math.min(availW / extX, availH / extZ) * cameraZoom).coerceAtLeast(1f)
            val barM = when {
                pxPerM >= 220f -> 0.25f
                pxPerM >= 95f -> 0.5f
                pxPerM >= 45f -> 1.0f
                pxPerM >= 20f -> 2.0f
                pxPerM >= 9f -> 5.0f
                else -> 10.0f
            }
            val barPx = (barM * pxPerM).coerceIn(32f * d, 140f * d)
            txt.textSize = 9.0f * d; txt.color = 0xFFE0F2FE.toInt(); txt.textAlign = Paint.Align.LEFT
            val unitLbl = if (barM < 1f) "${(barM * 100f).toInt()} cm" else "${barM.toInt()} m"
            val lensLbl = if (cameraZoom >= 6f) "MICRO LENS" else "ORTHO"
            val scaleLbl = String.format(Locale.US, "%s %.1f× • %s", lensLbl, cameraZoom, unitLbl)
            val labelW = txt.measureText(scaleLbl)
            val panelW = max(barPx + 20f * d, labelW + 20f * d)
            val right = w - 8f * d
            val left = (right - panelW).coerceAtLeast(8f * d)
            val bx = right - barPx - 10f * d
            val by = h - 20f * d
            fill.color = 0xD2061318.toInt()
            canvas.drawRoundRect(left, by - 24f * d, right, h - 8f * d, 7f * d, 7f * d, fill)
            stroke.color = 0x8838BDF8.toInt(); stroke.strokeWidth = 1.0f * d
            canvas.drawRoundRect(left, by - 24f * d, right, h - 8f * d, 7f * d, 7f * d, stroke)
            stroke.color = 0xFF38BDF8.toInt(); stroke.strokeWidth = 2.0f * d
            canvas.drawLine(bx, by, bx + barPx, by, stroke)
            canvas.drawLine(bx, by - 4f * d, bx, by + 3f * d, stroke)
            canvas.drawLine(bx + barPx, by - 4f * d, bx + barPx, by + 3f * d, stroke)
            canvas.drawText(scaleLbl, left + 10f * d, by - 9f * d, txt)
        }

        // 2) Active Inspection Reticle (+ Illuminated Optical Micro-Lens Loupe for bugs) + Floating Card
        cardCloserBtnRect.setEmpty(); cardWalkBtnRect.setEmpty(); cardCloseBtnRect.setEmpty()
        val rec = activeInspection ?: return
        val trackedBug = if (rec.id.startsWith("bug:")) {
            val bid = rec.id.removePrefix("bug:").toIntOrNull()
            sim.volumetricCycle.forestBugs.firstOrNull { it.id == bid }
        } else null
        val targetX = trackedBug?.x ?: rec.worldX
        val targetZ = trackedBug?.z ?: rec.worldZ
        val ry = sim.fieldRegistry.terrainHeightAt(targetX, targetZ) + 0.08f
        val pt = FloatArray(4)
        projector(targetX, ry, targetZ, pt)
        if (pt[3] > 0.1f && pt[0] in -40f..(w + 40f) && pt[1] in -40f..(h + 40f)) {
            if (trackedBug != null && cameraMode == GroveCameraMode.TOP_DOWN_ORTHO && cameraZoom >= 4.0f) {
                val loupeR = 52f * d
                fill.color = 0xE82D4234.toInt()
                canvas.drawCircle(pt[0], pt[1], loupeR, fill)
                fill.color = 0xE0607D5C.toInt()
                canvas.drawCircle(pt[0], pt[1], loupeR * 0.88f, fill)
                stroke.color = 0x4467E8F9.toInt(); stroke.strokeWidth = 0.8f * d
                canvas.drawLine(pt[0] - loupeR + 6f * d, pt[1], pt[0] + loupeR - 6f * d, pt[1], stroke)
                canvas.drawLine(pt[0], pt[1] - loupeR + 6f * d, pt[0], pt[1] + loupeR - 6f * d, stroke)
                drawArticulatedArthropodSw(
                    canvas, trackedBug, pt[0], pt[1], halfPx = 24f * d, d = d,
                    cameraZoom = cameraZoom, fillPaint = fill, linePaint = stroke,
                    badgePaint = txt, includeLabels = false,
                )
                val pulse = 1.0f + 0.06f * sin(sim.solver.simTimeSec * 4.0f)
                stroke.style = Paint.Style.STROKE
                stroke.color = 0xEE38F8FF.toInt(); stroke.strokeWidth = 2.0f * d
                canvas.drawCircle(pt[0], pt[1], loupeR * pulse, stroke)
                stroke.color = 0xCCFACC15.toInt(); stroke.strokeWidth = 1.4f * d
                canvas.drawCircle(pt[0], pt[1], loupeR + 5f * d, stroke)
            } else {
                val pulse = 1.0f + 0.14f * sin(sim.solver.simTimeSec * 4.5f)
                stroke.color = 0xEE38F8FF.toInt(); stroke.strokeWidth = 2.0f * d
                canvas.drawCircle(pt[0], pt[1], 18f * d * pulse, stroke)
                stroke.color = 0xEEFACC15.toInt(); stroke.strokeWidth = 1.4f * d
                canvas.drawCircle(pt[0], pt[1], 26f * d, stroke)
            }
        }

        val isLandscape = w > h * 1.2f
        val cw = if (isLandscape) (w * 0.56f).coerceAtMost(380f * d) else (w - 24f * d).coerceAtMost(420f * d)
        val ch = 96f * d
        val cl = if (isLandscape) 12f * d else (w - cw) * 0.5f
        val ct = if (isLandscape) 12f * d else 132f * d
        fill.style = Paint.Style.FILL
        fill.color = 0xEA05141C.toInt()
        canvas.drawRoundRect(cl, ct, cl + cw, ct + ch, 11f * d, 11f * d, fill)
        stroke.style = Paint.Style.STROKE
        stroke.color = 0xCC38BDF8.toInt(); stroke.strokeWidth = 1.5f * d
        canvas.drawRoundRect(cl, ct, cl + cw, ct + ch, 11f * d, 11f * d, stroke)

        txt.textAlign = Paint.Align.LEFT
        txt.textSize = 8.2f * d; txt.color = 0xFFFACC15.toInt()
        canvas.drawText(rec.category, cl + 10f * d, ct + 14f * d, txt)
        txt.textSize = 11.4f * d; txt.color = Color.WHITE
        canvas.drawText(rec.title, cl + 10f * d, ct + 29f * d, txt)
        txt.textSize = 8.6f * d; txt.color = 0xFF67E8F9.toInt()
        canvas.drawText(rec.liveReadings, cl + 10f * d, ct + 43f * d, txt)
        txt.textSize = 8.0f * d; txt.color = 0xFFCBD5E1.toInt()
        val noteLine = if (rec.firstPrinciplesNote.length > 76) rec.firstPrinciplesNote.take(73) + "…" else rec.firstPrinciplesNote
        canvas.drawText(noteLine, cl + 10f * d, ct + 57f * d, txt)

        // Action Buttons: 🔍 Closer | 🚶 Walk | ✕
        val by = ct + 65f * d; val bh = 23f * d
        cardCloserBtnRect.set(cl + 10f * d, by, cl + 96f * d, by + bh)
        cardWalkBtnRect.set(cl + 104f * d, by, cl + 186f * d, by + bh)
        cardCloseBtnRect.set(cl + cw - 40f * d, by, cl + cw - 10f * d, by + bh)
        for ((r, lbl, col) in listOf(
            Triple(cardCloserBtnRect, "🔍 Closer", 0xFF0E7490.toInt()),
            Triple(cardWalkBtnRect, "🚶 Walk", 0xFF065F46.toInt()),
            Triple(cardCloseBtnRect, "✕", 0xFF7F1D1D.toInt()),
        )) {
            fill.color = col
            canvas.drawRoundRect(r, 6f * d, 6f * d, fill)
            txt.textSize = 8.8f * d; txt.color = Color.WHITE; txt.textAlign = Paint.Align.CENTER
            canvas.drawText(lbl, r.centerX(), r.centerY() + 3.2f * d, txt)
        }
        txt.textAlign = Paint.Align.LEFT
    }
}
