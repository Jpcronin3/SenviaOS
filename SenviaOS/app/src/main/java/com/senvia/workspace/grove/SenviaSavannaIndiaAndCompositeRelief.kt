package com.senvia.workspace.grove

import com.senvia.workspace.cad.CadTexGenPreset
import com.senvia.workspace.cad.SenviaCompositeImageModelingWorkflow
import com.senvia.workspace.render.SenviaProceduralSurfaceTextures
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Biome-Adapted 3D Fauna Variants (Desert Coyote, Black-Tailed Jackrabbit, African Savanna Impala,
 * Black-Backed Jackal, Savanna Hare, Leopard Tortoise, Grey Crowned Crane, Indian Chital Deer,
 * Indian Bengal Fox, Indian Star Tortoise, Indian Peafowl), Khasi Hills Living *Ficus elastica*
 * Rubber-Tree Root Bridge 3D geometry, and Deccan/Ellora Carved Stone Temple + 3D Composite-Image
 * Embossed Relief Frieze emitter.
 */
object SenviaSavannaIndiaAndCompositeRelief {

    private fun cloneAdapted(
        base: AnimalStructuralGraph,
        animalId: String,
        displayName: String,
        speciesId: String,
        commonName: String,
        shoulderH: Float,
        massKg: Float,
        primaryArgb: Int,
        accentArgb: Int,
        maturity: Float = 0.96f,
        canSwim: Boolean = base.species.canSwim,
        socialAnchorId: String? = null,
    ): AnimalStructuralGraph {
        val g = AnimalStructuralGraph(
            animalId = animalId,
            displayName = displayName,
            species = base.species.copy(
                speciesId = speciesId,
                commonName = commonName,
                adultShoulderHeightM = shoulderH,
                adultBodyMassKg = massKg,
                canSwim = canSwim,
                primaryCoatArgb = primaryArgb,
                accentCoatArgb = accentArgb,
            ),
            physiology = base.physiology,
            initialMaturity = maturity,
            startX = base.rootX,
            startZ = base.rootZ,
        )
        g.socialAnchorAnimalId = socialAnchorId
        for (b in base.bones) g.addBone(b)
        for (j in base.joints) g.addJoint(j)
        for (a in base.actuators) g.addActuator(a)
        for (l in base.ligaments) g.addLigament(l)
        for (s in base.sensors) g.addSensor(s)
        g.applyDevelopmentalMaturity(maturity)
        return g
    }

    // ── Sonoran & Red Rock Desert Adaptations ─────────────────────────────────────────────────────
    fun buildDesertCoyote(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
        socialAnchorId: String? = null,
    ): AnimalStructuralGraph = cloneAdapted(
        base = SanctuaryAnimalFactory.buildCascadeRedFox(animalId, displayName, startX, startZ),
        animalId = animalId,
        displayName = displayName,
        speciesId = "vulpes_canis_latrans",
        commonName = "Desert Coyote",
        shoulderH = 0.50f,
        massKg = 14.5f,
        primaryArgb = 0xFFB59B78.toInt(),
        accentArgb = 0xFFEDE2CE.toInt(),
        maturity = 0.98f,
        socialAnchorId = socialAnchorId,
    )

    fun buildDesertJackrabbit(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
        socialAnchorId: String? = null,
    ): AnimalStructuralGraph = cloneAdapted(
        base = SanctuaryAnimalFactory.buildMeadowCottontailBunny(animalId, displayName, startX, startZ),
        animalId = animalId,
        displayName = displayName,
        speciesId = "sylvilagus_lepus_jackrabbit",
        commonName = "Black-Tailed Jackrabbit",
        shoulderH = 0.26f,
        massKg = 2.8f,
        primaryArgb = 0xFFC2A47C.toInt(),
        accentArgb = 0xFFF2E8D5.toInt(),
        maturity = 0.97f,
        socialAnchorId = socialAnchorId,
    )

    // ── African Acacia & Baobab Savanna Adaptations ───────────────────────────────────────────────
    fun buildAfricanSavannaImpala(
        animalId: String,
        displayName: String,
        maturity: Float,
        startX: Float,
        startZ: Float,
        socialAnchorId: String? = null,
    ): AnimalStructuralGraph = cloneAdapted(
        base = SanctuaryAnimalFactory.buildColumbianBlackTailedDeer(animalId, displayName, maturity, startX, startZ, socialAnchorId),
        animalId = animalId,
        displayName = displayName,
        speciesId = "odocoileus_aepyceros_impala",
        commonName = "Savanna Impala",
        shoulderH = 0.88f,
        massKg = 54.0f,
        primaryArgb = 0xFFC87A3B.toInt(),
        accentArgb = 0xFFF6EFE2.toInt(),
        maturity = maturity,
        socialAnchorId = socialAnchorId,
    )

    fun buildAfricanBlackBackedJackal(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
        socialAnchorId: String? = null,
    ): AnimalStructuralGraph = cloneAdapted(
        base = SanctuaryAnimalFactory.buildCascadeRedFox(animalId, displayName, startX, startZ),
        animalId = animalId,
        displayName = displayName,
        speciesId = "vulpes_lupulella_jackal",
        commonName = "Black-Backed Jackal",
        shoulderH = 0.42f,
        massKg = 9.4f,
        primaryArgb = 0xFFC58B4E.toInt(),
        accentArgb = 0xFF2D333B.toInt(),
        maturity = 0.97f,
        socialAnchorId = socialAnchorId,
    )

    fun buildAfricanSavannaHare(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
        socialAnchorId: String? = null,
    ): AnimalStructuralGraph = cloneAdapted(
        base = SanctuaryAnimalFactory.buildMeadowCottontailBunny(animalId, displayName, startX, startZ),
        animalId = animalId,
        displayName = displayName,
        speciesId = "sylvilagus_savanna_hare",
        commonName = "African Savanna Hare",
        shoulderH = 0.23f,
        massKg = 2.1f,
        primaryArgb = 0xFFB68C5A.toInt(),
        accentArgb = 0xFFEFE4CE.toInt(),
        maturity = 0.96f,
        socialAnchorId = socialAnchorId,
    )

    fun buildAfricanLeopardTortoise(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
    ): AnimalStructuralGraph = cloneAdapted(
        base = GroveTurtleFactory.buildWesternPondTurtle(animalId, displayName, startX, startZ),
        animalId = animalId,
        displayName = displayName,
        speciesId = "actinemys_stigmochelys_pardalis",
        commonName = "Leopard Tortoise",
        shoulderH = 0.18f,
        massKg = 11.5f,
        primaryArgb = 0xFFD4A857.toInt(),
        accentArgb = 0xFF3E3122.toInt(),
        canSwim = false,
    )

    fun buildAfricanCrownedCrane(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
    ): AnimalStructuralGraph = cloneAdapted(
        base = SanctuaryAnimalFactory.buildGreatBlueHeron(animalId, displayName, startX, startZ),
        animalId = animalId,
        displayName = displayName,
        speciesId = "ardea_balearica_crane",
        commonName = "Grey Crowned Crane",
        shoulderH = 0.96f,
        massKg = 3.8f,
        primaryArgb = 0xFF64748B.toInt(),
        accentArgb = 0xFFFACC15.toInt(),
    )

    // ── India (Meghalaya Root Forest & Deccan Carved Stone Temple) Adaptations ───────────────────
    fun buildIndianChitalDeer(
        animalId: String,
        displayName: String,
        maturity: Float,
        startX: Float,
        startZ: Float,
        socialAnchorId: String? = null,
    ): AnimalStructuralGraph = cloneAdapted(
        base = SanctuaryAnimalFactory.buildColumbianBlackTailedDeer(animalId, displayName, maturity, startX, startZ, socialAnchorId),
        animalId = animalId,
        displayName = displayName,
        speciesId = "odocoileus_axis_chital",
        commonName = "Indian Chital Spotted Deer",
        shoulderH = 0.86f,
        massKg = 48.0f,
        primaryArgb = 0xFFB86B35.toInt(),
        accentArgb = 0xFFF8F4EC.toInt(),
        maturity = maturity,
        socialAnchorId = socialAnchorId,
    )

    fun buildIndianBengalFox(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
    ): AnimalStructuralGraph = cloneAdapted(
        base = SanctuaryAnimalFactory.buildCascadeRedFox(animalId, displayName, startX, startZ),
        animalId = animalId,
        displayName = displayName,
        speciesId = "vulpes_bengalensis_fox",
        commonName = "Indian Bengal Fox",
        shoulderH = 0.37f,
        massKg = 3.2f,
        primaryArgb = 0xFFA98B67.toInt(),
        accentArgb = 0xFFEAE1CF.toInt(),
    )

    fun buildIndianStarTortoise(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
    ): AnimalStructuralGraph = cloneAdapted(
        base = GroveTurtleFactory.buildWesternPondTurtle(animalId, displayName, startX, startZ),
        animalId = animalId,
        displayName = displayName,
        speciesId = "actinemys_geochelone_elegans",
        commonName = "Indian Star Tortoise",
        shoulderH = 0.15f,
        massKg = 3.4f,
        primaryArgb = 0xFFC8963E.toInt(),
        accentArgb = 0xFF231F1B.toInt(),
        canSwim = false,
    )

    fun buildIndianPeafowl(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
    ): AnimalStructuralGraph = cloneAdapted(
        base = SanctuaryAnimalFactory.buildGreatBlueHeron(animalId, displayName, startX, startZ),
        animalId = animalId,
        displayName = displayName,
        speciesId = "ardea_pavo_cristatus",
        commonName = "Indian Peafowl",
        shoulderH = 0.72f,
        massKg = 4.5f,
        primaryArgb = 0xFF1D4ED8.toInt(),
        accentArgb = 0xFF10B981.toInt(),
    )

    fun isAdaptedSpeciesId(speciesId: String): Boolean {
        val low = speciesId.lowercase(java.util.Locale.US)
        return "canis_latrans" in low || "jackrabbit" in low || "impala" in low || "jackal" in low ||
            "savanna_hare" in low || "stigmochelys" in low || "balearica" in low ||
            "axis_chital" in low || "bengalensis" in low || "geochelone" in low || "pavo_cristatus" in low
    }

    /**
     * Khasi Hills Living *Ficus elastica* Rubber-Tree Root Bridge (single- or double-decker).
     * Naturally grown across monsoon gorges, anchoring deep (-0.95m) into both banks with
     * catenary primary suspension roots, interwoven diagonal lattice handrails, river-slate
     * stepping slabs, and hanging aerial tendrils.
     */
    fun emitLivingRubberRootBridge3D(
        brX: Float,
        brY: Float,
        brZ: Float,
        isDoubleDecker: Boolean,
        pushBoxCenter: (Float, Float, Float, Float, Float, Float, Int) -> Unit,
        pushPrism: (Float, Float, Float, Float, Float, Float, Float, Float, Int) -> Unit,
    ) {
        val barkDark = 0xFF5D4030.toInt()
        val barkWarm = SenviaProceduralSurfaceTextures.sampleFaceColor(CadTexGenPreset.FICUS_LIVING_ROOT_WEAVE, 0.45f, 0.55f, 1.04f)
        val mossCol = 0xFF2E6F40.toInt()
        val slateCol = 0xFF6B7280.toInt()
        val halfSpan = 2.65f
        val bankAnchorH = if (isDoubleDecker) 4.45f else 3.40f

        // Twin massive buttressed Ficus elastica trunks anchored deeply into both gorge banks
        for (sideX in intArrayOf(-1, 1)) {
            val tx = brX + sideX * (halfSpan + 0.35f)
            for (sideZ in intArrayOf(-1, 1)) {
                val tz = brZ + sideZ * 0.98f
                pushPrism(tx, brY - 0.95f, tz, tx - sideX * 0.14f, brY + bankAnchorH, tz, 0.36f, 0.19f, barkDark)
                // Flared bank buttress roots plunging beneath ground
                pushPrism(tx, brY + 0.85f, tz, tx + sideX * 0.78f, brY - 0.85f, tz + sideZ * 0.48f, 0.17f, 0.08f, barkWarm)
                pushPrism(tx, brY + 0.55f, tz, tx - sideX * 0.55f, brY - 0.65f, tz - sideZ * 0.25f, 0.14f, 0.07f, barkDark)
                // Canopy foliage tuft crowning anchor trunks
                pushBoxCenter(tx - sideX * 0.12f, brY + bankAnchorH + 0.35f, tz, 1.05f, 0.55f, 0.95f, mossCol)
            }
        }

        val deckLevels = if (isDoubleDecker) floatArrayOf(0.42f, 2.08f) else floatArrayOf(0.42f)
        for ((tierIdx, deckOffY) in deckLevels.withIndex()) {
            val segs = 12
            val sagAmp = if (tierIdx == 0) 0.18f else 0.28f
            for (i in 0 until segs) {
                val u0 = i.toFloat() / segs
                val u1 = (i + 1).toFloat() / segs
                val x0 = brX + (u0 - 0.5f) * 2f * halfSpan
                val x1 = brX + (u1 - 0.5f) * 2f * halfSpan
                val s0 = 4f * u0 * (1f - u0)
                val s1 = 4f * u1 * (1f - u1)
                val y0 = brY + deckOffY - sagAmp * s0
                val y1 = brY + deckOffY - sagAmp * s1
                val railY0 = y0 + 0.98f + 0.18f * (1f - s0)
                val railY1 = y1 + 0.98f + 0.18f * (1f - s1)
                // 3 primary interwoven deck root cables per segment
                for (rzOff in floatArrayOf(-0.62f, 0f, 0.62f)) {
                    pushPrism(x0, y0, brZ + rzOff, x1, y1, brZ + rzOff, 0.095f, 0.090f, if (rzOff == 0f) barkWarm else barkDark)
                }
                // Living handrail cables + interwoven diagonal root-lattice struts
                for (sideZ in intArrayOf(-1, 1)) {
                    val rz = brZ + sideZ * 0.88f
                    pushPrism(x0, railY0, rz, x1, railY1, rz, 0.068f, 0.062f, barkWarm)
                    pushPrism(x0, y0, rz * 0.0f + brZ + sideZ * 0.72f, x1, railY1, rz, 0.042f, 0.036f, barkDark)
                    pushPrism(x1, y1, brZ + sideZ * 0.72f, x0, railY0, rz, 0.036f, 0.034f, mossCol)
                    // Hanging aerial root tendrils dropping toward water
                    if (tierIdx == 0 && i % 2 == 1) {
                        val dropLen = 0.45f + (i % 3) * 0.22f
                        pushPrism(x0, y0 - 0.04f, brZ + sideZ * 0.70f, x0 + 0.04f, y0 - dropLen, brZ + sideZ * 0.68f, 0.022f, 0.010f, barkWarm)
                    }
                }
                // Flat river-slate stepping stones cradled cleanly within living roots
                if (i < segs) {
                    val mx = 0.5f * (x0 + x1)
                    val my = 0.5f * (y0 + y1) + 0.06f
                    pushBoxCenter(mx, my, brZ, 0.19f, 0.045f, 0.58f, if (i % 2 == 0) slateCol else 0xFF7B8078.toInt())
                }
            }
        }
    }

    /**
     * Deccan / Ellora Monolithic Carved Basalt Stone Temple with real 3D displaced
     * composite-image bas-relief frieze bands sampled directly from
     * `SenviaCompositeImageModelingWorkflow.cachedTempleReliefChannels`.
     */
    fun emitCarvedTempleAndEmbossedFriezes3D(
        fp: EnterableBuildingFootprint,
        isElloraHeritage: Boolean,
        roofAlpha: Int,
        flicker: Float,
        box: (Float, Float, Float, Float, Float, Float, Int) -> Unit,
        emitFlame: (Float, Float, Float, Float, Float) -> Unit,
        tex: (CadTexGenPreset, Float, Int) -> Int,
    ) {
        val cx = fp.centerX; val cz = fp.centerZ
        val hw = fp.halfW; val hd = fp.halfD; val wt = fp.wallThickM
        val gy = fp.baseGroundY; val fy = gy + fp.plinthRiseM; val wh = fp.wallHeightM
        val foundH = fp.plinthRiseM + 0.95f
        val bas = CadTexGenPreset.CARVED_DECCAN_BASALT_RELIEF
        val brass = CadTexGenPreset.BRUSHED_BRASS

        // Deep basalt jagati stepped platform seated -0.95 m into graded plateau
        box(cx, gy - 0.95f, cz, hw + 0.85f, foundH, hd + 0.85f, tex(bas, 0.86f, 255))
        box(cx, fy - 0.14f, cz, hw + 0.40f, 0.14f, hd + 0.40f, tex(bas, 0.98f, 255))

        // Ellora monolithic rock-cut escarpment side cliffs & twin carved dhvajastambha victory pillars
        if (isElloraHeritage) {
            box(cx - hw - 2.35f, gy - 0.95f, cz - 0.65f, 0.92f, 5.85f, hd + 2.4f, tex(bas, 0.72f, 255))
            box(cx + hw + 2.35f, gy - 0.95f, cz - 0.65f, 0.92f, 5.85f, hd + 2.4f, tex(bas, 0.72f, 255))
            box(cx, gy - 0.95f, cz - hd - 2.15f, hw + 3.2f, 6.45f, 0.95f, tex(bas, 0.68f, 255))
            for (s in intArrayOf(-1, 1)) {
                val px = cx + s * 2.55f; val pz = cz + hd + 1.45f
                box(px, fy - 0.95f, pz, 0.44f, 1.30f, 0.44f, tex(bas, 0.96f, 255))
                box(px, fy + 0.35f, pz, 0.28f, 3.65f, 0.28f, tex(bas, 1.08f, 255))
                box(px, fy + 4.00f, pz, 0.48f, 0.32f, 0.48f, tex(brass, 1.02f, 255))
            }
        }

        // Hollow mandapa sanctum walls + open +Z gopuram doorway + carved pillars
        box(cx, fy, cz - hd + wt * 0.5f, hw, wh, wt * 0.5f, tex(bas, 0.90f, 255))
        box(cx - hw + wt * 0.5f, fy, cz, wt * 0.5f, wh, hd, tex(bas, 0.96f, 255))
        box(cx + hw - wt * 0.5f, fy, cz, wt * 0.5f, wh, hd, tex(bas, 0.96f, 255))
        val pierW = (hw - fp.doorHalfWidthM) * 0.5f
        box(cx - fp.doorHalfWidthM - pierW, fy, cz + hd - wt * 0.5f, pierW, wh, wt * 0.5f, tex(bas, 1.02f, 255))
        box(cx + fp.doorHalfWidthM + pierW, fy, cz + hd - wt * 0.5f, pierW, wh, wt * 0.5f, tex(bas, 1.02f, 255))
        box(cx, fy + wh - 0.58f, cz + hd - wt * 0.5f, fp.doorHalfWidthM + 0.35f, 0.58f, wt * 0.62f, tex(bas, 1.12f, 255))
        for (s in intArrayOf(-1, 1)) {
            box(cx + s * (fp.doorHalfWidthM + 0.28f), fy, cz + hd + 0.22f, 0.24f, wh, 0.24f, tex(bas, 1.15f, 255))
        }
        // Garbhagriha inner altar pedestal + brass oil lamp
        box(cx, fy, cz - 1.15f, 0.92f, 0.64f, 0.62f, tex(bas, 1.08f, 255))
        box(cx, fy + 0.64f, cz - 1.15f, 0.26f, 0.22f, 0.26f, tex(brass, 1.12f, 255))
        emitFlame(cx, fy + 0.86f, cz - 1.15f, 1.18f, flicker)

        // Tiered pyramidal Dravidian/Nagara shikhara spire with amalaka crown disc & kalasha finial
        box(cx, fy + wh, cz, hw + 0.35f, 0.34f, hd + 0.35f, tex(bas, 0.95f, roofAlpha))
        val tiers = if (isElloraHeritage) 5 else 4
        for (t in 0 until tiers) {
            val f = (0.86f - t * 0.16f).coerceAtLeast(0.22f)
            box(cx, fy + wh + 0.34f + t * 0.72f, cz - 0.35f, hw * f * 0.88f, 0.72f, hd * f * 0.88f, tex(bas, 0.96f + t * 0.05f, roofAlpha))
        }
        val spireTop = fy + wh + 0.34f + tiers * 0.72f
        box(cx, spireTop, cz - 0.35f, 0.88f, 0.26f, 0.88f, tex(bas, 1.16f, roofAlpha)) // ribbed amalaka disc
        box(cx, spireTop + 0.26f, cz - 0.35f, 0.24f, 0.56f, 0.24f, tex(brass, 1.18f, roofAlpha)) // gilded kalasha

        // Project real 3D displaced composite-image relief frieze onto interior sanctum rear wall & exterior piers
        val lotusCh = SenviaCompositeImageModelingWorkflow.cachedTempleReliefChannels("indian_temple_lotus_frieze")
        val elloraCh = SenviaCompositeImageModelingWorkflow.cachedTempleReliefChannels("ellora_elephants_and_pilasters")
        emitReliefBand(lotusCh, cx, fy + 1.05f, cz - hd + wt + 0.04f, 1.0f, 3.6f, 1.65f, 0.14f, box)
        emitReliefBand(elloraCh, cx - fp.doorHalfWidthM - pierW, fy + 0.55f, cz + hd + 0.04f, 1.0f, pierW * 1.65f, 2.05f, 0.13f, box)
        emitReliefBand(elloraCh, cx + fp.doorHalfWidthM + pierW, fy + 0.55f, cz + hd + 0.04f, 1.0f, pierW * 1.65f, 2.05f, 0.13f, box)
    }

    private fun emitReliefBand(
        ch: SenviaCompositeImageModelingWorkflow.CompositeImageChannels,
        cx: Float,
        by: Float,
        faceZ: Float,
        normalSignZ: Float,
        widthM: Float,
        heightM: Float,
        depthM: Float,
        box: (Float, Float, Float, Float, Float, Float, Int) -> Unit,
    ) {
        val cols = 10
        val rows = 6
        val cw = widthM / cols
        val rh = heightM / rows
        for (r in 0 until rows) {
            val sy = ((r.toFloat() / (rows - 1)) * (ch.height - 1)).toInt().coerceIn(0, ch.height - 1)
            for (c in 0 until cols) {
                val sx = ((c.toFloat() / (cols - 1)) * (ch.width - 1)).toInt().coerceIn(0, ch.width - 1)
                val idx = sy * ch.width + sx
                val h = ch.height01[idx]
                val col = ch.albedoArgb[idx]
                val d = (0.02f + h * depthM) * 0.5f
                val px = cx + (c + 0.5f - cols * 0.5f) * cw
                val py = by + r * rh
                box(px, py, faceZ + normalSignZ * d, cw * 0.50f, rh * 0.98f, d, col)
            }
        }
    }
}
