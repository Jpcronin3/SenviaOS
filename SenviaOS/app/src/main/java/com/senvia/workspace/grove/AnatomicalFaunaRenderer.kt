package com.senvia.workspace.grove

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Hardware-accelerated botanical, material-textured, active-sprite & 3-layer anatomical fauna renderer:
 * 1. Replaces flat solid fills with RHP 5-level MipTextureChain BitmapShaders (moss loam, sunlit meadow grass,
 *    columnar basalt, UV-scrolling caustic pond water, fibrous cedar bark, mossy maple bark, pelage, plumage, scales).
 * 2. Renders tapered bark-textured trunks/branches, root-collar buttresses, and layered botanical leaf-bough textures.
 * 3. Renders 4-frame active world sprites (flickering candle flame, wind-advected tumbling maple leaves,
 *    hovering dragonflies/pollen motes, pond water ripples, and ceremonial keystone entity sprites).
 * 4. Models all 6 fauna species through 3 anatomical layers:
 *      Articulated Bone Rig -> Contracting Fusiform Muscle Bellies & Tendons -> Textured Coat + Hair/Fur Strands & Slotted Feathers.
 */
object AnatomicalFaunaRenderer {
    private val quadPath = Path()
    private val musclePath = Path()
    private val featherPath = Path()
    private val earPath = Path()
    private val detailPath = Path()
    private val bmpMatrix = Matrix()
    private val spriteRect = RectF()

    fun barkTextureForSpecies(speciesId: String): GroveMaterialTexture = when (speciesId) {
        "pinus_ponderosa", "pinus_edulis", "pinus_contorta", "larix_lyallii" -> GroveMaterialTexture.BARK_PINE_PUZZLE
        "thuja_plicata", "pseudotsuga_menziesii", "taxodium_distichum", "juniperus_osteosperma", "pilgerodendron_uviferum" -> GroveMaterialTexture.BARK_CEDAR_FIBROUS
        else -> GroveMaterialTexture.BARK_MAPLE_LICHEN
    }

    fun foliageTextureForSpecies(speciesId: String): GroveMaterialTexture = when (speciesId) {
        "pinus_ponderosa" -> GroveMaterialTexture.FOLIAGE_PINE_FASCICLES
        "acer_circinatum" -> GroveMaterialTexture.FOLIAGE_VINE_MAPLE_PALMATE
        "acer_macrophyllum" -> GroveMaterialTexture.FOLIAGE_MAPLE_AMBER
        "thuja_plicata", "pseudotsuga_menziesii" -> GroveMaterialTexture.FOLIAGE_CONIFER_BOUGH
        else -> GroveMaterialTexture.FOLIAGE_ALDER_SERRATE
    }

    fun coatTextureForSpecies(speciesId: String, coatType: CoatMorphologyType): GroveMaterialTexture =
        if (speciesId.contains("sylvilagus")) GroveMaterialTexture.PELAGE_COTTONTAIL_AGOUTI else coatTextureForAnimal(coatType)

    fun coatTextureForAnimal(coatType: CoatMorphologyType): GroveMaterialTexture = when (coatType) {
        CoatMorphologyType.FUR_PELAGE -> GroveMaterialTexture.PELAGE_DEER_RUSSET
        CoatMorphologyType.FEATHER_PLUMAGE -> GroveMaterialTexture.PLUMAGE_AVIAN_IRIDESCENT
        CoatMorphologyType.ECTOTHERM_SCALES -> GroveMaterialTexture.SCALES_RIPARIAN_DORSAL
    }

    fun terrainTextureForCell(reg: GroveFieldRegistry, x: Int, z: Int): GroveMaterialTexture {
        val i2 = reg.idx2D(x, z)
        if (reg.waterDepthM[i2] > 0.015f) return GroveMaterialTexture.BASALT_RIDGE_STONE
        if (reg.soilConductivity[i2] > 1.75f) return GroveMaterialTexture.BASALT_RIDGE_STONE
        if (reg.canopyShadow2D[i2] < 0.24f) return GroveMaterialTexture.MEADOW_SUN_GRASS
        return GroveMaterialTexture.FOREST_MOSS_LOAM
    }

    /**
     * Draws a tapered bark-textured trunk or branch segment polygon (with root-collar buttress flare at depth == 0)
     * and resets paint.shader = null afterward so downstream draws stay clean.
     */
    fun drawTexturedBarkSegment(
        canvas: Canvas,
        sx0: Float,
        sy0: Float,
        sx1: Float,
        sy1: Float,
        r0Px: Float,
        r1Px: Float,
        isTrunkBase: Boolean,
        barkChain: MipTextureChain?,
        mipLevel: Int,
        mipFiltering: Boolean,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val dx = sx1 - sx0
        val dy = sy1 - sy0
        val len = sqrt(dx * dx + dy * dy)
        if (len < 0.8f) return
        val nx = -dy / len
        val ny = dx / len

        val baseFlare = if (isTrunkBase) r0Px * 1.42f else r0Px
        quadPath.reset()
        quadPath.moveTo(sx0 + nx * baseFlare, sy0 + ny * baseFlare)
        if (isTrunkBase) {
            val midX = sx0 + dx * 0.28f
            val midY = sy0 + dy * 0.28f
            quadPath.quadTo(midX + nx * r0Px * 0.96f, midY + ny * r0Px * 0.96f, sx1 + nx * r1Px, sy1 + ny * r1Px)
            quadPath.lineTo(sx1 - nx * r1Px, sy1 - ny * r1Px)
            quadPath.quadTo(midX - nx * r0Px * 0.96f, midY - ny * r0Px * 0.96f, sx0 - nx * baseFlare, sy0 - ny * baseFlare)
        } else {
            quadPath.lineTo(sx1 + nx * r1Px, sy1 + ny * r1Px)
            quadPath.lineTo(sx1 - nx * r1Px, sy1 - ny * r1Px)
            quadPath.lineTo(sx0 - nx * baseFlare, sy0 - ny * baseFlare)
        }
        quadPath.close()

        val angleDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat() - 90f
        if (barkChain != null) {
            val bHash = GroveTextureVariance.hash2D((sx0 * 3f).toInt(), (sy0 * 3f).toInt(), 0x4B1D)
            fillPaint.color = 0xFFFFFFFF.toInt()
            fillPaint.colorFilter = GroveTextureVariance.organicTintFilter(bHash)
            fillPaint.shader = barkChain.configuredVariedShader(
                mipLevel = mipLevel,
                mipFilteringEnabled = mipFiltering,
                baseScaleX = 0.28f,
                baseScaleY = 0.28f,
                anchorScreenX = sx0,
                anchorScreenY = sy0,
                spatialHash = bHash,
                allowIsotropicRotation = false,
                baseRotationDeg = angleDeg,
            )
            canvas.drawPath(quadPath, fillPaint)
            fillPaint.shader = null
            fillPaint.colorFilter = null
        } else {
            fillPaint.shader = null
            fillPaint.color = 0xFF6D5442.toInt()
            canvas.drawPath(quadPath, fillPaint)
        }

        // Subtle cylindrical bark shadow rim
        linePaint.color = 0x5524170E
        linePaint.strokeWidth = 0.9f
        canvas.drawLine(sx0 - nx * baseFlare, sy0 - ny * baseFlare, sx1 - nx * r1Px, sy1 - ny * r1Px, linePaint)
    }

    /**
     * Draws multi-layered rotated botanical leaf-bough texture clusters (maple palmate sprays, conifer needle boughs,
     * or serrated alder/vine-maple clusters) sampled from the tree's RHP mip level.
     */
    fun drawBotanicalFoliageBough(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radiusPx: Float,
        seedAngleDeg: Float,
        foliageChain: MipTextureChain?,
        mipLevel: Int,
        mipFiltering: Boolean,
        lodLevel: Int,
        paint: Paint,
    ) {
        if (foliageChain == null || radiusPx < 2.2f) return
        val bmp = foliageChain.bitmapAtMip(mipLevel, mipFiltering)
        val bw = bmp.width.coerceAtLeast(1).toFloat()
        val bh = bmp.height.coerceAtLeast(1).toFloat()

        paint.shader = null
        paint.color = 0xFFFFFFFF.toInt()

        // Deterministic per-cluster organic variance: mirror parity, anisotropic leaf-spray aspect, & chlorophyll/carotenoid micro-tint!
        val fHash = GroveTextureVariance.hash2D((seedAngleDeg * 17f).toInt(), (radiusPx * 11f).toInt(), 0x7F3A)
        val flipMain = GroveTextureVariance.mirrorParity(fHash, 18)
        val aspectX = GroveTextureVariance.scaleJitter(fHash, 2, 0.16f) * 0.86f
        val aspectY = GroveTextureVariance.scaleJitter(fHash, 9, 0.12f) * 0.68f
        paint.colorFilter = GroveTextureVariance.organicTintFilter(fHash)

        val scaleMain = (radiusPx * 1.84f) / bw
        paint.alpha = if (lodLevel <= 1) 208 else 224
        bmpMatrix.reset()
        bmpMatrix.postTranslate(-bw * 0.5f, -bh * 0.5f)
        bmpMatrix.postScale(scaleMain * aspectX * flipMain, scaleMain * aspectY)
        bmpMatrix.postRotate(seedAngleDeg + GroveTextureVariance.signedFromHash(fHash, 14) * 22f)
        bmpMatrix.postTranslate(cx, cy)
        canvas.drawBitmap(bmp, bmpMatrix, paint)

        if (lodLevel >= 2 && radiusPx >= 7.5f) {
            val subHash = GroveTextureVariance.hash2D(fHash, 19, 0x3C91)
            val scaleSub = scaleMain * (0.68f + 0.10f * GroveTextureVariance.unitFromHash(subHash, 4))
            paint.colorFilter = GroveTextureVariance.organicTintFilter(subHash)
            paint.alpha = 156
            bmpMatrix.reset()
            bmpMatrix.postTranslate(-bw * 0.5f, -bh * 0.5f)
            bmpMatrix.postScale(scaleSub * (-flipMain), scaleSub * GroveTextureVariance.scaleJitter(subHash, 7, 0.12f))
            bmpMatrix.postRotate(seedAngleDeg + 54f + GroveTextureVariance.signedFromHash(subHash, 11) * 28f)
            bmpMatrix.postTranslate(
                cx + radiusPx * 0.28f * GroveTextureVariance.signedFromHash(subHash, 1),
                cy - radiusPx * 0.22f,
            )
            canvas.drawBitmap(bmp, bmpMatrix, paint)
        }
        paint.alpha = 255
        paint.colorFilter = null
    }

    /**
     * Draws a contracting fusiform skeletal muscle belly spindle + proximal/distal white tendon insertions.
     * Bulges dynamically by (1 + 0.30 * activation) as Hill muscle activation fires!
     */
    fun drawFusiformMuscleBelly(
        canvas: Canvas,
        ox: Float,
        oy: Float,
        ix: Float,
        iy: Float,
        baseBellyHalfWidthPx: Float,
        activation: Float,
        exposedEcorcheStyle: Boolean,
        coatChain: MipTextureChain?,
        mipLevel: Int,
        mipFiltering: Boolean,
        fallbackCoatRgb: Int,
        envAlpha: Int,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val dx = ix - ox
        val dy = iy - oy
        val len = sqrt(dx * dx + dy * dy)
        if (len < 1.5f) return
        val ux = dx / len
        val uy = dy / len
        val nx = -uy
        val ny = ux

        // Proximal & distal tendon fractions (~14% origin tendon, ~18% insertion tendon; fusiform belly between)
        val bStartX = ox + dx * 0.12f
        val bStartY = oy + dy * 0.12f
        val bEndX = ox + dx * 0.84f
        val bEndY = oy + dy * 0.84f
        val midX = ox + dx * 0.46f
        val midY = oy + dy * 0.46f

        val act = activation.coerceIn(0f, 1f)
        val bulge = baseBellyHalfWidthPx * (1.0f + 0.30f * act)

        if (exposedEcorcheStyle) {
            // Draw glistening silver-ivory origin & insertion tendons
            linePaint.color = Color.argb(envAlpha, 236, 232, 218)
            linePaint.strokeWidth = max(1.2f, baseBellyHalfWidthPx * 0.45f)
            canvas.drawLine(ox, oy, bStartX, bStartY, linePaint)
            canvas.drawLine(bEndX, bEndY, ix, iy, linePaint)
        }

        musclePath.reset()
        musclePath.moveTo(bStartX, bStartY)
        musclePath.quadTo(midX + nx * bulge, midY + ny * bulge, bEndX, bEndY)
        musclePath.quadTo(midX - nx * bulge * 0.88f, midY - ny * bulge * 0.88f, bStartX, bStartY)
        musclePath.close()

        if (exposedEcorcheStyle) {
            fillPaint.shader = null
            // Striated ecorche muscle crimson brightening toward warm arterial scarlet at high Hill activation
            val r = (138 + (108 * act).toInt()).coerceIn(0, 255)
            val g = (38 + (36 * act).toInt()).coerceIn(0, 255)
            val b = (44 - (14 * act).toInt()).coerceIn(0, 255)
            fillPaint.color = Color.argb(envAlpha, r, g, b)
            canvas.drawPath(musclePath, fillPaint)

            // Multi-fiber pennate/fusiform myofibril striations + silver-white aponeurosis tendon sheath flare
            linePaint.color = Color.argb((envAlpha * 0.62f).toInt(), 255, 176, 158)
            linePaint.strokeWidth = 0.85f
            canvas.drawLine(bStartX, bStartY, bEndX, bEndY, linePaint)
            if (bulge >= 2.6f) {
                for (s in intArrayOf(-1, 1)) {
                    val offX = nx * bulge * 0.44f * s
                    val offY = ny * bulge * 0.44f * s
                    canvas.drawLine(
                        bStartX * 0.75f + midX * 0.25f + offX * 0.4f,
                        bStartY * 0.75f + midY * 0.25f + offY * 0.4f,
                        bEndX * 0.75f + midX * 0.25f + offX * 0.4f,
                        bEndY * 0.75f + midY * 0.25f + offY * 0.4f,
                        linePaint,
                    )
                }
                // Tendon-to-muscle myotendinous junction sheath highlight
                linePaint.color = Color.argb((envAlpha * 0.82f).toInt(), 245, 241, 232)
                linePaint.strokeWidth = max(1.0f, baseBellyHalfWidthPx * 0.34f)
                canvas.drawLine(ox, oy, bStartX * 0.82f + midX * 0.18f, bStartY * 0.82f + midY * 0.18f, linePaint)
                canvas.drawLine(bEndX * 0.82f + midX * 0.18f, bEndY * 0.82f + midY * 0.18f, ix, iy, linePaint)
            }
        } else if (coatChain != null && envAlpha >= 140 && bulge >= 2.4f && len >= 5.0f) {
            // Curved 3D Fusiform Muscle-Spindle Surface Warping (`drawBitmapMesh` cylindrical foreshortening + Kajiya-Kay rim sheen!)
            val cHash = GroveTextureVariance.hash2D(fallbackCoatRgb, (baseBellyHalfWidthPx * 20f).toInt(), 0x51A7)
            canvas.save()
            canvas.clipPath(musclePath)
            GroveCurvedSurfaceTexturer.drawCurvedTubeSurface(
                canvas = canvas,
                bmp = coatChain.bitmapAtMip(mipLevel, mipFiltering),
                x0 = bStartX, y0 = bStartY,
                ctrlX = midX, ctrlY = midY,
                x1 = bEndX, y1 = bEndY,
                r0Px = bulge * 0.44f,
                rMidPx = bulge * 1.05f,
                r1Px = bulge * 0.40f,
                sunSide = -1.0f,
                spatialHash = cHash,
                envAlpha = envAlpha,
                anisotropicRimGain = 0.22f,
                paint = fillPaint,
            )
            canvas.restore()
        } else if (coatChain != null && envAlpha >= 140) {
            val angDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
            val cHash = GroveTextureVariance.hash2D(fallbackCoatRgb, (baseBellyHalfWidthPx * 20f).toInt(), 0x51A7)
            fillPaint.color = Color.argb(envAlpha, 255, 255, 255)
            fillPaint.colorFilter = GroveTextureVariance.organicTintFilter(cHash)
            fillPaint.shader = coatChain.configuredVariedShader(
                mipLevel = mipLevel,
                mipFilteringEnabled = mipFiltering,
                baseScaleX = 0.34f,
                baseScaleY = 0.34f,
                anchorScreenX = ox,
                anchorScreenY = oy,
                spatialHash = cHash,
                allowIsotropicRotation = false,
                baseRotationDeg = angDeg,
            )
            canvas.drawPath(musclePath, fillPaint)
            fillPaint.shader = null
            fillPaint.colorFilter = null
        } else {
            fillPaint.shader = null
            fillPaint.color = (fallbackCoatRgb and 0x00FFFFFF) or (envAlpha shl 24)
            canvas.drawPath(musclePath, fillPaint)
        }
    }

    /**
     * Renders anatomical mammalian guard-hair & fur tufts along dorsal mane, brisket ruff, flank hair tracts,
     * ears/tail, and lush multi-bone Cascade Fox tail brush, deflecting subtly with ambient wind.
     */
    fun drawMammalianHairAndFur(
        canvas: Canvas,
        ag: AnimalStructuralGraph,
        boneScreenX0: FloatArray,
        boneScreenY0: FloatArray,
        boneScreenX1: FloatArray,
        boneScreenY1: FloatArray,
        boneScale: FloatArray,
        boneVis: BooleanArray,
        windScreenX: Float,
        rhpGeomLevel: Int,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        // Articulated CC0 1.0 3D meshes already carry true 3D triangulated ears, muzzle, coat & 3D bushy fox tail!
        if (GroveCc0ArticulatedFaunaMeshes.meshForSpeciesId(ag.species.speciesId) != null) return
        val isFox = ag.species.speciesId.contains("vulpes")
        val isPuma = ag.species.speciesId.contains("puma")
        val isJuvenileFawn = ag.maturityAge < 0.75f && ag.species.speciesId.contains("odocoileus")
        val coatRgb = ag.species.primaryCoatArgb and 0x00FFFFFF
        val accentRgb = ag.species.accentCoatArgb and 0x00FFFFFF
        val strandSteps = when {
            rhpGeomLevel >= 5 -> 7
            rhpGeomLevel == 4 -> 5
            rhpGeomLevel == 3 -> 3
            else -> 2
        }

        fillPaint.shader = null
        linePaint.strokeCap = Paint.Cap.ROUND

        for (bIdx in ag.bones.indices) {
            if (!boneVis[bIdx]) continue
            val b = ag.bones[bIdx]
            val x0 = boneScreenX0[bIdx]
            val y0 = boneScreenY0[bIdx]
            val x1 = boneScreenX1[bIdx]
            val y1 = boneScreenY1[bIdx]
            val sc = boneScale[bIdx]
            val dx = x1 - x0
            val dy = y1 - y0
            val len = sqrt(dx * dx + dy * dy)
            if (len < 1.2f) continue
            val ux = dx / len
            val uy = dy / len
            val nx = -uy
            val ny = ux

            // 1) Head anatomical details: tapered muzzle, dark nose pad, eye gleam, and fur-lined pinnae ears!
            if (b.name.contains("skull") || b.name.contains("muzzle")) {
                val earLen = (if (isPuma) 4.4f else if (isFox) 7.5f else 8.6f) * d * sc
                for (earSide in intArrayOf(-1, 1)) {
                    val ex = x0 + nx * (earSide * (if (isPuma) 2.8f else 2.2f) * d * sc) - ux * (2.5f * d * sc)
                    val ey = y0 - earLen + earSide * 1.4f * d * sc
                    linePaint.color = if (isPuma) 0xFF231B16.toInt() else (coatRgb or (240 shl 24))
                    linePaint.strokeWidth = (if (isPuma) 3.1f else 2.6f) * d * sc
                    canvas.drawLine(x0, y0, ex, ey, linePaint)
                    // Inner buff ear hair tuft
                    linePaint.color = accentRgb or (215 shl 24)
                    linePaint.strokeWidth = 1.2f * d * sc
                    canvas.drawLine(x0, y0, (x0 + ex) * 0.55f, (y0 + ey) * 0.55f, linePaint)
                }
                // Eye & dark rhinarium nose tip
                fillPaint.color = 0xFF1A1412.toInt()
                canvas.drawCircle(x1, y1, 1.8f * d * sc, fillPaint)
                canvas.drawCircle(x0 + dx * 0.42f, y0 + dy * 0.42f - 1.2f * d * sc, 1.5f * d * sc, fillPaint)
            }

            // 2) Sleek Tapered Cascade Fox Tail Brush OR Sleek Black-Tipped Feline Puma Tail
            if (b.name.contains("caudal_tail")) {
                val isTipSeg = b.name.endsWith("3")
                val isMidSeg = b.name.endsWith("2")
                val maxBrushW = when {
                    isPuma -> (if (isTipSeg) 1.35f else 1.85f) * d * sc
                    isTipSeg -> 1.55f * d * sc
                    isMidSeg -> 2.35f * d * sc
                    else -> 1.85f * d * sc
                }
                // Draw smooth tapered filled tail silhouette + sleek backward-swept guard hairs
                featherPath.reset()
                featherPath.moveTo(x0 + nx * maxBrushW * 0.55f, y0 + ny * maxBrushW * 0.55f)
                featherPath.quadTo(
                    (x0 + x1) * 0.5f + nx * maxBrushW,
                    (y0 + y1) * 0.5f + ny * maxBrushW,
                    x1 + (if (isTipSeg) 0f else nx * maxBrushW * 0.6f),
                    y1 + (if (isTipSeg) 0f else ny * maxBrushW * 0.6f),
                )
                featherPath.quadTo(
                    (x0 + x1) * 0.5f - nx * maxBrushW,
                    (y0 + y1) * 0.5f - ny * maxBrushW,
                    x0 - nx * maxBrushW * 0.55f,
                    y0 - ny * maxBrushW * 0.55f,
                )
                featherPath.close()
                fillPaint.color = when {
                    isPuma && isTipSeg -> 0xFF1A1512.toInt()
                    isTipSeg -> (0xFFF7F4EC.toInt() and 0x00FFFFFF) or (242 shl 24)
                    else -> (coatRgb or (235 shl 24))
                }
                canvas.drawPath(featherPath, fillPaint)
                for (s in 0..strandSteps) {
                    val t = s.toFloat() / strandSteps.toFloat()
                    val taper = if (isTipSeg) (1.0f - 0.68f * t) else 1.0f
                    val px = x0 + dx * t
                    val py = y0 + dy * t
                    val guardCol = when {
                        isPuma && isTipSeg && t > 0.30f -> 0xFF181410.toInt()
                        isTipSeg && t > 0.35f -> (0xFFF9F6F0.toInt() and 0x00FFFFFF) or (242 shl 24)
                        else -> (coatRgb or (220 shl 24))
                    }
                    for (side in intArrayOf(-1, 1)) {
                        val tx = px + ux * 3.2f * d * sc + nx * side * maxBrushW * taper + windScreenX * 0.7f
                        val ty = py + uy * 3.2f * d * sc + ny * side * maxBrushW * taper
                        linePaint.color = guardCol
                        linePaint.strokeWidth = max(0.8f, 1.05f * d * sc)
                        canvas.drawLine(px, py, tx, ty, linePaint)
                    }
                }
            }

            // 3) Dorsal spine, chest brisket ruff, & upper haunch directional guard-hair strands
            val isTorsoOrNeck = b.nodeType == StructuralNodeType.SKELETON_ROOT ||
                b.nodeType == StructuralNodeType.VERTEBRA ||
                b.name.contains("upper")
            if (isTorsoOrNeck && rhpGeomLevel >= 2) {
                val hairLen = (if (isFox) 4.4f else 3.4f) * d * sc
                val bodyHalfW = max(2.2f, b.radiusM * 30f * d * sc)
                for (s in 1..strandSteps) {
                    val t = s.toFloat() / (strandSteps + 1).toFloat()
                    val bx = x0 + dx * t + nx * bodyHalfW * 0.72f
                    val by = y0 + dy * t + ny * bodyHalfW * 0.72f
                    val tipX = bx - ux * hairLen * 0.85f + nx * hairLen * 0.55f + windScreenX
                    val tipY = by - uy * hairLen * 0.85f + ny * hairLen * 0.55f
                    linePaint.color = if (b.name.contains("neck") && isFox) (accentRgb or (210 shl 24)) else (coatRgb or (210 shl 24))
                    linePaint.strokeWidth = 1.15f * d * sc
                    canvas.drawLine(bx, by, tipX, tipY, linePaint)
                }

                // Fawn dappled white pelage spots along lumbar & thoracic back!
                if (isJuvenileFawn && (b.name.contains("lumbar") || b.name.contains("thoracic"))) {
                    fillPaint.color = 0xCCF9F3E6.toInt()
                    for (sp in 1..3) {
                        val ft = sp * 0.26f
                        canvas.drawCircle(x0 + dx * ft, y0 + dy * ft - 1.5f * d * sc, 1.4f * d * sc, fillPaint)
                    }
                }
            }

            // 4) Black-Tailed Deer iconic dark-dorsal / white-fringed tail at pelvis root
            if (!isFox && b.id == 0 && ag.species.speciesId.contains("odocoileus")) {
                val tx = x0 - ux * 6.5f * d * sc + windScreenX
                val ty = y0 + 5.2f * d * sc
                linePaint.color = accentRgb or (230 shl 24)
                linePaint.strokeWidth = 3.0f * d * sc
                canvas.drawLine(x0, y0, tx, ty, linePaint)
                linePaint.color = 0xEE231B16.toInt()
                linePaint.strokeWidth = 1.7f * d * sc
                canvas.drawLine(x0, y0, tx, ty, linePaint)
            }

            // 5) Cloven dark hooves at distal appendage tips (ungulates only, not Fox or Puma)
            if (b.isGroundContactTip && !isFox && !isPuma) {
                fillPaint.color = 0xFF261F1B.toInt()
                canvas.drawCircle(x1, y1, 2.0f * d * sc, fillPaint)
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }

    /**
     * Renders imbricated avian covert layers, fanned tail rectrices, crest/throat hackles,
     * and individually slotted primary & secondary flight remiges along articulated wing bones!
     */
    fun drawAvianFeatherPlumage(
        canvas: Canvas,
        ag: AnimalStructuralGraph,
        boneScreenX0: FloatArray,
        boneScreenY0: FloatArray,
        boneScreenX1: FloatArray,
        boneScreenY1: FloatArray,
        boneScale: FloatArray,
        boneVis: BooleanArray,
        rhpGeomLevel: Int,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (GroveCc0ArticulatedFaunaMeshes.meshForSpeciesId(ag.species.speciesId) != null &&
            ag.avianFlightState != AvianFlightActivityState.IN_FLIGHT &&
            ag.avianFlightState != AvianFlightActivityState.TAKEOFF
        ) return
        val isHeron = ag.species.speciesId.contains("ardea")
        val isRoadrunner = ag.species.speciesId.contains("geococcyx")
        val primaryCol = ag.species.primaryCoatArgb and 0x00FFFFFF
        val accentCol = ag.species.accentCoatArgb and 0x00FFFFFF
        val remigeCount = if (rhpGeomLevel >= 4) 7 else if (rhpGeomLevel == 3) 5 else 3

        fillPaint.shader = null
        linePaint.strokeCap = Paint.Cap.ROUND

        for (bIdx in ag.bones.indices) {
            if (!boneVis[bIdx]) continue
            val b = ag.bones[bIdx]
            val x0 = boneScreenX0[bIdx]
            val y0 = boneScreenY0[bIdx]
            val x1 = boneScreenX1[bIdx]
            val y1 = boneScreenY1[bIdx]
            val sc = boneScale[bIdx]
            val dx = x1 - x0
            val dy = y1 - y0
            val len = sqrt(dx * dx + dy * dy)
            if (len < 1.0f) continue
            val ux = dx / len
            val uy = dy / len
            val nx = -uy
            val ny = ux

            // 1) Wing Remiges: collapse cleanly & flush against body flanks when PERCHED / STANDING;
            //    fan slotted primary & secondary flight remiges ONLY when airborne or bathing!
            val wingsTuckedFlush = (ag.activeBehavior != AnimalBehaviorId.BATHE_SPLASH || ag.waterSplashIntensity <= 0.35f) &&
                (ag.avianFlightState == AvianFlightActivityState.PERCHED || ag.avianFlightState == AvianFlightActivityState.STANDING)
            if ((b.limbGroupIndex == 4 || b.limbGroupIndex == 5) && wingsTuckedFlush) {
                // Sleek folded wing contour hugging dorsal-lateral torso toward tail!
                val covertsW = (if (isHeron) 2.8f else 2.1f) * d * sc
                featherPath.reset()
                featherPath.moveTo(x0, y0 - covertsW * 0.45f)
                featherPath.quadTo((x0 + x1) * 0.5f, (y0 + y1) * 0.5f - covertsW * 0.85f, x1, y1)
                featherPath.quadTo((x0 + x1) * 0.5f, (y0 + y1) * 0.5f + covertsW * 0.65f, x0, y0 + covertsW * 0.35f)
                featherPath.close()
                val foldedCol = if (b.name.contains("primaries")) accentCol else primaryCol
                fillPaint.color = foldedCol or (232 shl 24)
                canvas.drawPath(featherPath, fillPaint)
                continue
            }
            if (b.limbGroupIndex == 4 || b.limbGroupIndex == 5) {
                val isOuterPrimaries = b.name.contains("primaries")
                val vaneLen = (if (isOuterPrimaries) 11.5f else 8.8f) * (if (isHeron) 1.32f else 1.0f) * d * sc
                val trailSign = if (b.limbGroupIndex == 4) 1f else -1f

                for (f in 0 until remigeCount) {
                    val t = (f + 0.5f) / remigeCount.toFloat()
                    val rx0 = x0 + dx * t
                    val ry0 = y0 + dy * t
                    // Fan remiges backward & slightly outward with slotted tips
                    val fanSpread = (t - 0.3f) * 0.45f
                    val fxDir = nx * trailSign * cos(fanSpread) + ux * (if (isOuterPrimaries) 0.48f else 0.15f)
                    val fyDir = ny * trailSign * cos(fanSpread) + uy * (if (isOuterPrimaries) 0.48f else 0.15f) + 0.25f
                    val fNorm = sqrt(fxDir * fxDir + fyDir * fyDir).coerceAtLeast(1e-4f)
                    val rx1 = rx0 + (fxDir / fNorm) * vaneLen
                    val ry1 = ry0 + (fyDir / fNorm) * vaneLen

                    // Tapered feather vane polygon + central rachis shaft
                    val vaneW = (1.8f - 0.5f * t) * d * sc
                    featherPath.reset()
                    featherPath.moveTo(rx0 - ux * vaneW, ry0 - uy * vaneW)
                    featherPath.quadTo((rx0 + rx1) * 0.5f + ux * vaneW, (ry0 + ry1) * 0.5f + uy * vaneW, rx1, ry1)
                    featherPath.quadTo((rx0 + rx1) * 0.5f - ux * vaneW, (ry0 + ry1) * 0.5f - uy * vaneW, rx0 - ux * vaneW, ry0 - uy * vaneW)
                    featherPath.close()

                    val vaneCol = if (isOuterPrimaries) accentCol else primaryCol
                    fillPaint.color = vaneCol or (228 shl 24)
                    canvas.drawPath(featherPath, fillPaint)

                    if (rhpGeomLevel >= 4) {
                        linePaint.color = 0x99CFD8DC.toInt()
                        linePaint.strokeWidth = 0.7f * d
                        canvas.drawLine(rx0, ry0, rx1, ry1, linePaint)
                    }
                }
            }

            // 2) Fanned Tail Rectrices behind synsacrum_tail (flaring wide during LANDING aerodynamic braking!)
            if (b.name.contains("synsacrum") || b.name.contains("pelvis_tail")) {
                val tailLen = (if (isRoadrunner) 0.56f else if (isHeron) 0.18f else 0.24f) * 32f * d * sc
                val flareStep = if (isRoadrunner) 0.08f else (0.12f + 0.18f * ag.tailFlareFraction)
                for (tr in -2..2) {
                    val spread = tr * flareStep
                    val tx = x1 + (ux * cos(spread) - uy * sin(spread)) * tailLen
                    val ty = y1 + (ux * sin(spread) + uy * cos(spread)) * tailLen - (if (isRoadrunner) tailLen * 0.26f else 0f)
                    linePaint.color = (if (isRoadrunner) 0xFF5D4037.toInt() else (primaryCol or (232 shl 24)))
                    linePaint.strokeWidth = max(1.1f, (if (isRoadrunner) 0.032f else 0.028f) * 32f * d * sc)
                    canvas.drawLine(x1, y1, tx, ty, linePaint)
                    if (isRoadrunner && tr in -1..1) {
                        fillPaint.color = 0xFFF5F5F4.toInt()
                        canvas.drawCircle(tx, ty, max(1.0f, 0.018f * 32f * d * sc), fillPaint)
                    }
                }
            }

            // 3) Tapered Arched Corvid Culmen / Heron Dagger Spear Bill / Roadrunner Decurved Bill & Crest
            if (b.name.contains("beak") || b.name.contains("bill")) {
                val billLen = (if (isHeron) 0.15f else if (isRoadrunner) 0.11f else 0.075f) * 32f * d * sc
                val bxTip = x1 + ux * billLen
                val byTip = y1 + uy * billLen + (if (isRoadrunner) 2.2f * d * sc else 0f)
                featherPath.reset()
                featherPath.moveTo(x1 + nx * 1.8f * d * sc, y1 + ny * 1.8f * d * sc)
                featherPath.lineTo(bxTip, byTip)
                featherPath.lineTo(x1 - nx * 1.8f * d * sc, y1 - ny * 1.8f * d * sc)
                featherPath.close()
                fillPaint.color = if (isHeron) 0xFFE6B84C.toInt() else if (isRoadrunner) 0xFF3E342C.toInt() else 0xFF37474F.toInt()
                canvas.drawPath(featherPath, fillPaint)

                // Heron black occipital head plumes or Roadrunner shaggy raised crest
                if (isHeron) {
                    linePaint.color = 0xEE1C252C.toInt()
                    linePaint.strokeWidth = 1.3f * d * sc
                    canvas.drawLine(x1, y1, x1 - ux * 7.5f * d * sc, y1 - 3.5f * d * sc, linePaint)
                } else if (isRoadrunner) {
                    linePaint.color = 0xEE2B2118.toInt()
                    linePaint.strokeWidth = 1.5f * d * sc
                    canvas.drawLine(x0, y0, x0 - ux * 5.8f * d * sc, y0 - 5.2f * d * sc, linePaint)
                    canvas.drawLine(x0, y0, x0 - ux * 4.2f * d * sc, y0 - 6.4f * d * sc, linePaint)
                }
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }

    /**
     * Renders hinged joint pivot pins, series-elastic tendons offset by physical osteological lever moment arms,
     * and passive counter-restoring ligament bands (glowing amber-gold as passive ligament tension counteracts joint extremes!).
     */
    fun drawHingePivotTendonsAndLigaments(
        canvas: Canvas,
        ag: AnimalStructuralGraph,
        boneScreenX0: FloatArray,
        boneScreenY0: FloatArray,
        boneScreenX1: FloatArray,
        boneScreenY1: FloatArray,
        boneScale: FloatArray,
        boneVis: BooleanArray,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val nb = ag.bones.size
        fillPaint.shader = null
        linePaint.strokeCap = Paint.Cap.ROUND

        // 1) 2D hinge circles eliminated — joint condyles & tendons are rendered in true depth-sorted 3D!
        for (j in ag.joints) {
            if (j.isClosedLoopConstraint) continue
            if (j.type == JointType.HINGE) {
                linePaint.strokeWidth = 0.9f * d
            }
        }

        // 2) Passive Counter-Restoring Ligament Bands (nuchal, suspensory fetlock, cruciate/Achilles, supraspinous)
        for (lig in ag.ligaments) {
            val b0 = lig.originBoneId
            val b1 = lig.insertionBoneId
            if (b0 !in 0 until nb || b1 !in 0 until nb || !boneVis[b0] || !boneVis[b1]) continue
            val sc = boneScale[b0]
            val x0 = boneScreenX0[b0] + (boneScreenX1[b0] - boneScreenX0[b0]) * lig.originAlongBone
            val y0 = boneScreenY0[b0] + (boneScreenY1[b0] - boneScreenY0[b0]) * lig.originAlongBone
            val x1 = boneScreenX0[b1] + (boneScreenX1[b1] - boneScreenX0[b1]) * lig.insertionAlongBone
            val y1 = boneScreenY0[b1] + (boneScreenY1[b1] - boneScreenY0[b1]) * lig.insertionAlongBone
            val tensionNorm = (kotlin.math.abs(lig.currentCounterTorqueNm) / 38.0f).coerceIn(0.12f, 1.0f)
            linePaint.color = Color.argb(
                (145 + (105 * tensionNorm).toInt()).coerceIn(140, 252),
                255,
                (215 - (85 * tensionNorm).toInt()).coerceIn(110, 230),
                64,
            )
            linePaint.strokeWidth = (1.2f + 1.8f * tensionNorm) * d * sc.coerceAtMost(1.5f)
            canvas.drawLine(x0, y0, x1, y1, linePaint)
        }

        // 3) Offset Series-Elastic Tendon Insertions showing hinged lever moment arm r_eff(q)
        for (act in ag.actuators) {
            val oPt = act.origins.firstOrNull() ?: continue
            val oId = oPt.boneId
            if (oId !in 0 until nb || !boneVis[oId]) continue
            val sc = boneScale[oId]
            val sign = act.actionSign
            val odx = boneScreenX1[oId] - boneScreenX0[oId]
            val ody = boneScreenY1[oId] - boneScreenY0[oId]
            val olen = sqrt(odx * odx + ody * ody).coerceAtLeast(1f)
            val onx = (-ody / olen) * sign
            val ony = (odx / olen) * sign
            val leverPx = (act.effectiveHingeMomentArmM * 32f * d * sc).coerceIn(1.2f * d, 9.5f * d)
            val ox = boneScreenX0[oId] + odx * oPt.normalizedAlongBone + onx * leverPx
            val oy = boneScreenY0[oId] + ody * oPt.normalizedAlongBone + ony * leverPx

            val stretchNorm = (act.tendonStretchM / 0.018f).coerceIn(0f, 1f)
            linePaint.color = Color.argb(215, 240, 244, (210 + (45 * stretchNorm).toInt()).coerceAtMost(255))
            linePaint.strokeWidth = (1.0f + 1.1f * stretchNorm) * d
            for (ins in act.insertions) {
                val iId = ins.boneId
                if (iId !in 0 until nb || !boneVis[iId]) continue
                val idx = boneScreenX1[iId] - boneScreenX0[iId]
                val idy = boneScreenY1[iId] - boneScreenY0[iId]
                val ilen = sqrt(idx * idx + idy * idy).coerceAtLeast(1f)
                val inx = (-idy / ilen) * sign
                val iny = (idx / ilen) * sign
                val ix = boneScreenX0[iId] + idx * ins.normalizedAlongBone + inx * leverPx * 0.85f
                val iy = boneScreenY0[iId] + idy * ins.normalizedAlongBone + iny * leverPx * 0.85f
                val txStart = ox + (ix - ox) * 0.78f
                val tyStart = oy + (iy - oy) * 0.78f
                canvas.drawLine(txStart, tyStart, ix, iy, linePaint)
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }

    /**
     * Sculpted Multi-Plane Cranial, Facial, Orbital Eye + Catchlight, Pinnae Ear, Whisker, Hoof, Fox Stocking & Serpent Stripe Anatomy:
     * Gives every animal distinct, recognizable biological landmarks & Kajiya-Kay / Marschner dual-highlight sheen!
     */
    fun drawDetailedSpeciesAnatomyFeatures(
        canvas: Canvas,
        ag: AnimalStructuralGraph,
        sx0: FloatArray,
        sy0: FloatArray,
        sx1: FloatArray,
        sy1: FloatArray,
        scArr: FloatArray,
        visArr: BooleanArray,
        simTimeSec: Float,
        envAlpha: Int,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (envAlpha < 110 || ag.bones.isEmpty()) return
        val spId = ag.species.speciesId
        val nb = ag.bones.size
        fillPaint.shader = null
        linePaint.strokeCap = Paint.Cap.ROUND

        // 0) Full-Scale 16-Vertebra Green Anaconda (`eunectes_murinus`): 22 Dark-Rimmed Golden-Ochre Dorsal Saddle Ocelli & 3D Boa Wedge Head!
        if (spId.contains("eunectes")) {
            GroveSanctuaryFaunaUpgrades.drawGreenAnacondaDorsalOcelliAndBoaHead(
                canvas, ag, sx0, sy0, sx1, sy1, scArr, visArr, simTimeSec, envAlpha, d, fillPaint, linePaint,
            )
            return
        }
        // CC0 1.0 3D triangulated meshes already include full 3D volumetric shape; enhance close-ups with alive eye irises, corneal catchlights & mystacial whiskers
        if (GroveCc0ArticulatedFaunaMeshes.meshForSpeciesId(spId) != null) {
            val headIdx = when {
                spId.contains("ardea") || spId.contains("geococcyx") -> 3
                spId.contains("corvus") || spId.contains("actinemys") -> 2
                else -> 4
            }
            if (headIdx < nb && visArr[headIdx]) {
                val scH = scArr[headIdx].coerceIn(0.08f, 2.35f)
                if (scH >= 0.40f) {
                    val crX = sx0[headIdx]; val crY = sy0[headIdx]
                    val nsX = sx1[headIdx]; val nsY = sy1[headIdx]
                    val dirH = if (nsX >= crX) 1f else -1f
                    val isAvianOrTurtle = spId.contains("ardea") || spId.contains("geococcyx") || spId.contains("corvus") || spId.contains("actinemys")
                    val ex = crX * (if (isAvianOrTurtle) 0.38f else 0.56f) + nsX * (if (isAvianOrTurtle) 0.62f else 0.44f)
                    val ey = crY * (if (isAvianOrTurtle) 0.42f else 0.68f) + nsY * (if (isAvianOrTurtle) 0.58f else 0.32f) - max(0.8f, 0.012f * 32f * d * scH)
                    val eyeR = max(1.1f, (if (spId.contains("ardea")) 0.010f else 0.013f) * 32f * d * scH)
                    val isFoxCc0 = spId.contains("vulpes")
                    val isBunnyCc0 = spId.contains("sylvilagus")
                    if (isFoxCc0) {
                        fillPaint.color = Color.argb(envAlpha, 230, 161, 46)
                        canvas.drawCircle(ex, ey, eyeR, fillPaint)
                        fillPaint.color = Color.argb(envAlpha, 20, 16, 14)
                        canvas.drawOval(ex - eyeR * 0.34f, ey - eyeR * 0.78f, ex + eyeR * 0.34f, ey + eyeR * 0.78f, fillPaint)
                    } else {
                        fillPaint.color = Color.argb(envAlpha, 22, 18, 16)
                        canvas.drawCircle(ex, ey, eyeR, fillPaint)
                    }
                    fillPaint.color = Color.argb((envAlpha * 0.94f).toInt(), 248, 250, 252)
                    canvas.drawCircle(ex + dirH * eyeR * 0.25f, ey - eyeR * 0.26f, max(0.55f, eyeR * 0.32f), fillPaint)
                    if (isFoxCc0 || isBunnyCc0) {
                        linePaint.color = Color.argb((envAlpha * 0.74f).toInt(), 245, 242, 235)
                        linePaint.strokeWidth = max(0.55f, 0.45f * d)
                        val wLen = max(2.2f, 0.044f * 32f * d * scH)
                        for (w in -1..1) {
                            canvas.drawLine(
                                nsX - dirH * eyeR * 0.5f,
                                nsY + w * 0.60f * d,
                                nsX - dirH * wLen,
                                nsY + (w * 1.6f + 0.45f) * d,
                                linePaint,
                            )
                        }
                    }
                }
            }
            linePaint.strokeCap = Paint.Cap.BUTT
            return
        }

        // Apply upgraded species landmarks for non-CC0 procedural fauna
        GroveSanctuaryFaunaUpgrades.drawUpgradedFaunaLandmarks(
            canvas, ag, sx0, sy0, sx1, sy1, scArr, visArr, envAlpha, d, fillPaint, linePaint,
        )

        // 1) Riparian Garter Serpent: Golden-Yellow Dorsal + Lateral Longitudinal Stripes, Glossy Eye & Flicking Forked Tongue!
        if (spId.contains("thamnophis")) {
            linePaint.color = Color.argb(envAlpha, 238, 204, 88)
            for (i in 0 until nb) {
                if (!visArr[i]) continue
                val sc = scArr[i]
                linePaint.strokeWidth = max(0.85f, ag.bones[i].radiusM * 0.55f * 32f * d * sc)
                canvas.drawLine(sx0[i], sy0[i], sx1[i], sy1[i], linePaint)
            }
            if (visArr[0]) {
                val scH = scArr[0]
                val hx = sx1[0]; val hy = sy1[0]
                val hdx = hx - sx0[0]; val hdy = hy - sy0[0]
                val hLen = sqrt(hdx * hdx + hdy * hdy).coerceAtLeast(1f)
                val ux = hdx / hLen; val uy = hdy / hLen
                val eyeR = max(1.0f, 0.006f * 32f * d * scH)
                fillPaint.color = 0xFF141818.toInt()
                canvas.drawCircle(hx - ux * eyeR * 1.4f, hy - eyeR * 0.8f, eyeR, fillPaint)
                fillPaint.color = 0xEEFFFFFF.toInt()
                canvas.drawCircle(hx - ux * eyeR * 1.2f, hy - eyeR * 1.1f, eyeR * 0.36f, fillPaint)
                // Periodic vomeronasal forked tongue flick!
                if ((simTimeSec % 2.1f) < 0.48f) {
                    val tLen = max(2.5f, 0.032f * 32f * d * scH)
                    val tx = hx + ux * tLen
                    val ty = hy + uy * tLen
                    linePaint.color = 0xFFD32F2F.toInt()
                    linePaint.strokeWidth = max(0.7f, 0.55f * d)
                    canvas.drawLine(hx, hy, tx, ty, linePaint)
                    canvas.drawLine(tx, ty, tx + (ux * 0.7f - uy * 0.5f) * tLen * 0.38f, ty + (uy * 0.7f + ux * 0.5f) * tLen * 0.38f, linePaint)
                    canvas.drawLine(tx, ty, tx + (ux * 0.7f + uy * 0.5f) * tLen * 0.38f, ty + (uy * 0.7f - ux * 0.5f) * tLen * 0.38f, linePaint)
                }
            }
            linePaint.strokeCap = Paint.Cap.BUTT
            return
        }

        // 2) Avian Sculpted Beak Polygon, Wing Covert Fans, Heron/Roadrunner Crest Plumes & Orbital Eye!
        if (spId.contains("corvus") || spId.contains("ardea") || spId.contains("geococcyx")) {
            val isHeron = spId.contains("ardea")
            val isRoadrunner = spId.contains("geococcyx")
            val headIdx = if (isHeron || isRoadrunner) 3 else 2
            if (headIdx < nb && visArr[headIdx]) {
                val scH = scArr[headIdx].coerceIn(0.08f, 2.35f)
                val hx0 = sx0[headIdx]; val hy0 = sy0[headIdx]
                val hx1 = sx1[headIdx]; val hy1 = sy1[headIdx]
                val dirH = if (hx1 >= hx0) 1f else -1f
                val cxH = hx0 * 0.38f + hx1 * 0.62f
                val cyH = hy0 * 0.38f + hy1 * 0.62f
                val eyeR = max(1.15f, (if (isHeron) 0.011f else if (isRoadrunner) 0.010f else 0.0085f) * 32f * d * scH)

                // Sculpted triangulated culmen & mandible beak polygon
                val beakLen = max(2.8f, (if (isHeron) 0.125f else if (isRoadrunner) 0.095f else 0.062f) * 32f * d * scH)
                val beakHalfH = max(1.0f, (if (isHeron) 0.018f else if (isRoadrunner) 0.016f else 0.020f) * 32f * d * scH)
                val tipX = hx1 + dirH * beakLen
                val tipY = hy1 + (if (isHeron) 0.4f else if (isRoadrunner) 2.4f else 1.2f) * d * scH
                detailPath.reset()
                detailPath.moveTo(hx1, hy1 - beakHalfH)
                detailPath.lineTo(tipX, tipY)
                detailPath.lineTo(hx1, hy1 + beakHalfH * 0.85f)
                detailPath.close()
                fillPaint.color = if (isHeron) Color.argb(envAlpha, 218, 168, 52) else if (isRoadrunner) Color.argb(envAlpha, 62, 52, 44) else Color.argb(envAlpha, 26, 30, 36)
                canvas.drawPath(detailPath, fillPaint)

                if (isRoadrunner) {
                    // Streaked buff breast accent, shaggy dark crest, and cobalt/orange postorbital skin streak
                    linePaint.color = Color.argb(envAlpha, 43, 33, 24)
                    linePaint.strokeWidth = max(1.2f, 0.018f * 32f * d * scH)
                    canvas.drawLine(hx0, hy0 - eyeR * 0.6f, hx0 - dirH * beakLen * 0.62f, hy0 - beakHalfH * 3.1f, linePaint)
                    canvas.drawLine(hx0, hy0 - eyeR * 0.2f, hx0 - dirH * beakLen * 0.48f, hy0 - beakHalfH * 3.8f, linePaint)
                    fillPaint.color = Color.argb(envAlpha, 37, 99, 235)
                    canvas.drawCircle(cxH - dirH * eyeR * 1.4f, cyH, eyeR * 0.85f, fillPaint)
                    fillPaint.color = Color.argb(envAlpha, 249, 115, 22)
                    canvas.drawCircle(cxH - dirH * eyeR * 2.5f, cyH + eyeR * 0.15f, eyeR * 0.70f, fillPaint)
                    // Cocked white-tipped tail rudder behind pelvis_tail (bone 1)
                    if (nb > 1 && visArr[1]) {
                        val tx0 = sx0[1]; val ty0 = sy0[1]
                        val tx1 = sx1[1] - dirH * beakLen * 1.35f
                        val ty1 = sy1[1] - beakHalfH * 2.2f
                        linePaint.color = Color.argb(envAlpha, 93, 64, 55)
                        linePaint.strokeWidth = max(1.8f, 0.028f * 32f * d * scH)
                        canvas.drawLine(tx0, ty0, tx1, ty1, linePaint)
                        fillPaint.color = Color.argb(envAlpha, 245, 245, 244)
                        canvas.drawCircle(tx1, ty1, max(1.1f, eyeR * 0.9f), fillPaint)
                    }
                } else if (isHeron) {
                    // Great Blue Heron black supercilium + swept occipital pi-curved crest plumes!
                    linePaint.color = Color.argb(envAlpha, 22, 28, 36)
                    linePaint.strokeWidth = max(1.0f, 0.015f * 32f * d * scH)
                    val crestX = hx0 - dirH * beakLen * 0.68f
                    val crestY = hy0 - beakHalfH * 2.2f
                    canvas.drawLine(hx0, hy0 - eyeR * 0.8f, crestX, crestY, linePaint)
                    canvas.drawLine(hx0, hy0 - eyeR * 0.4f, crestX * 0.85f + hx0 * 0.15f, crestY + eyeR * 1.1f, linePaint)

                    fillPaint.color = 0xEEFAF8F2.toInt()
                    canvas.drawCircle(cxH, cyH, eyeR * 1.55f, fillPaint)
                    fillPaint.color = 0xFFFFC107.toInt()
                    canvas.drawCircle(cxH, cyH, eyeR, fillPaint)
                }
                fillPaint.color = 0xFF101418.toInt()
                canvas.drawCircle(cxH, cyH, eyeR * (if (isHeron) 0.58f else 0.95f), fillPaint)
                fillPaint.color = 0xF0FFFFFF.toInt()
                canvas.drawCircle(cxH - eyeR * 0.28f, cyH - eyeR * 0.30f, max(0.55f, eyeR * 0.32f), fillPaint)
            }
            linePaint.strokeCap = Paint.Cap.BUTT
            return
        }

        // 3) Quadruped Mammals (Columbian Black-Tailed Deer, Cascade Red Fox, Meadow Cottontail Bunny):
        //    True affine convex combinations (zero off-body sight-line rays!) + rich 3D polygonal anatomy!
        if (nb < 5 || !visArr[3] || !visArr[4]) {
            linePaint.strokeCap = Paint.Cap.BUTT
            return
        }
        val isDeer = spId.contains("odocoileus")
        val isFox = spId.contains("vulpes")
        val isBunny = spId.contains("sylvilagus")
        val isPuma = spId.contains("puma")

        if (spId.contains("actinemys")) {
            linePaint.strokeCap = Paint.Cap.BUTT
            return
        }
        val scHead = scArr[4].coerceIn(0.08f, 2.35f)
        val craniumX = sx0[4]; val craniumY = sy0[4]
        val noseX = sx1[4]; val noseY = sy1[4]
        val dirSign = if (noseX >= craniumX) 1f else -1f

        // White/cream throat & whisker muzzle countershading patch (Deer, Fox, Bunny & Puma)
        if (scHead >= 0.25f) {
            detailPath.reset()
            val jawMidX = craniumX * 0.42f + noseX * 0.58f
            val jawMidY = craniumY * 0.42f + noseY * 0.58f + max(1.4f, 0.022f * 32f * d * scHead)
            detailPath.moveTo(craniumX, craniumY + max(1.2f, 0.020f * 32f * d * scHead))
            detailPath.quadTo(jawMidX, jawMidY + max(1.0f, 0.016f * 32f * d * scHead), noseX - dirSign * 1.2f * d, noseY + 0.6f * d)
            detailPath.lineTo(jawMidX, jawMidY - 0.5f * d)
            detailPath.close()
            fillPaint.color = Color.argb((envAlpha * 0.85f).toInt(), 247, 241, 230)
            canvas.drawPath(detailPath, fillPaint)
        }

        // Wet Rhinarium Nose Pad + Mystacial Whiskers (Fox, Bunny & Puma)
        val noseRad = max(1.1f, (if (isDeer) 0.020f else if (isPuma) 0.015f else if (isFox) 0.013f else 0.0095f) * 32f * d * scHead)
        fillPaint.color = if (isBunny) 0xFFE5989B.toInt() else if (isPuma) 0xFF281D1A.toInt() else 0xFF1E1916.toInt()
        canvas.drawCircle(noseX, noseY, noseRad, fillPaint)

        if ((isFox || isBunny || isPuma) && noseRad >= 1.20f) {
            linePaint.color = 0xBBF5F2EB.toInt()
            linePaint.strokeWidth = max(0.55f, 0.45f * d)
            val wLen = max(2.2f, (if (isPuma) 0.056f else if (isFox) 0.048f else 0.044f) * 32f * d * scHead)
            for (w in -1..1) {
                canvas.drawLine(
                    noseX - dirSign * noseRad * 0.5f,
                    noseY + w * 0.65f * d,
                    noseX - dirSign * wLen,
                    noseY + (w * 1.7f + 0.5f) * d,
                    linePaint,
                )
            }
        }

        // Expressive Orbital Eye + Supraorbital Brow + Iris + White Corneal Catchlight
        val eyeX = craniumX * 0.58f + noseX * 0.42f
        val eyeY = craniumY * 0.68f + noseY * 0.32f - max(1.0f, 0.016f * 32f * d * scHead)
        val eyeRad = max(1.2f, (if (isDeer) 0.018f else if (isPuma) 0.015f else if (isFox) 0.013f else 0.0145f) * 32f * d * scHead)
        if (isFox || isPuma) {
            fillPaint.color = Color.argb(envAlpha, 230, 168, 50)
            canvas.drawCircle(eyeX, eyeY, eyeRad, fillPaint)
            fillPaint.color = Color.argb(envAlpha, 20, 16, 14)
            canvas.drawOval(eyeX - eyeRad * 0.35f, eyeY - eyeRad * 0.80f, eyeX + eyeRad * 0.35f, eyeY + eyeRad * 0.80f, fillPaint)
        } else {
            // Pale peri-orbital eye ring for Deer & Cottontail Bunny!
            fillPaint.color = Color.argb((envAlpha * 0.65f).toInt(), 242, 232, 216)
            canvas.drawCircle(eyeX, eyeY, eyeRad * 1.28f, fillPaint)
            fillPaint.color = 0xFF1B1410.toInt()
            canvas.drawCircle(eyeX, eyeY, eyeRad, fillPaint)
        }
        fillPaint.color = 0xF2FFFFFF.toInt()
        canvas.drawCircle(eyeX + dirSign * eyeRad * 0.26f, eyeY - eyeRad * 0.28f, max(0.55f, eyeRad * 0.32f), fillPaint)

        if (isDeer) {
            // Sculpted 3D Bezier Cupped Pinnae Ears (strictly affine convex combinations — zero off-head rays!)
            val earLen = max(3.4f, 0.142f * 32f * d * scHead)
            val earBaseY = craniumY - eyeRad * 0.5f
            for (e in intArrayOf(-1, 1)) {
                val ex = craniumX - dirSign * earLen * (0.40f + 0.15f * e)
                val ey = craniumY - earLen * (0.86f + 0.08f * e)
                val ew = earLen * 0.24f
                earPath.reset()
                earPath.moveTo(craniumX, earBaseY)
                earPath.quadTo(craniumX * 0.55f + ex * 0.45f - dirSign * ew, earBaseY * 0.45f + ey * 0.55f, ex, ey)
                earPath.quadTo(craniumX * 0.45f + ex * 0.55f + dirSign * ew * 0.7f, earBaseY * 0.55f + ey * 0.45f, craniumX, earBaseY)
                earPath.close()
                fillPaint.color = Color.argb(envAlpha, 138, 89, 55)
                canvas.drawPath(earPath, fillPaint)

                // Inner pale cream concha (strictly affine `0.38 * base + 0.62 * tip`!)
                val inTipX = craniumX * 0.38f + ex * 0.62f
                val inTipY = earBaseY * 0.38f + ey * 0.62f
                linePaint.color = Color.argb(envAlpha, 244, 230, 210)
                linePaint.strokeWidth = max(0.9f, 0.018f * 32f * d * scHead)
                canvas.drawLine(craniumX * 0.82f + ex * 0.18f, earBaseY * 0.82f + ey * 0.18f, inTipX, inTipY, linePaint)
            }

            // Subtle sunlit dappled pi-rosette spots along dorsal/upper flank on juvenile/fawn or sunlit coat
            if (visArr[1] && scArr[1] >= 0.35f) {
                val bx0 = sx0[1]; val by0 = sy0[1]
                val bx1 = sx1[1]; val by1 = sy1[1]
                fillPaint.color = Color.argb((envAlpha * 0.44f).toInt(), 248, 238, 220)
                val spotR = max(0.75f, 0.011f * 32f * d * scArr[1])
                for (k in 1..4) {
                    val u = k / 5.0f
                    val spX = bx0 * (1f - u) + bx1 * u
                    val spY = by0 * (1f - u) + by1 * u - spotR * (1.2f + 0.7f * sin(k * GrovePiTessellationMath.THIRD_PI_F))
                    canvas.drawCircle(spX, spY, spotR, fillPaint)
                }
            }

            // Columbian Black-Tailed Deer signature bicolored flag tail polygon (strictly affine!) & split cloven hooves + dewclaws
            if (visArr[0]) {
                val scTail = scArr[0].coerceIn(0.08f, 2.20f)
                val rX = sx0[0]; val rY = sy0[0]
                val tx = rX - dirSign * max(2.2f, 0.078f * 32f * d * scTail)
                val ty = rY + max(2.5f, 0.096f * 32f * d * scTail)
                val tw = max(1.3f, 0.026f * 32f * d * scTail)
                // White ventral fringe
                detailPath.reset()
                detailPath.moveTo(rX, rY)
                detailPath.quadTo(rX * 0.45f + tx * 0.55f + dirSign * tw, rY * 0.45f + ty * 0.55f, tx, ty)
                detailPath.quadTo(rX * 0.45f + tx * 0.55f - dirSign * tw, rY * 0.45f + ty * 0.55f, rX, rY)
                detailPath.close()
                fillPaint.color = Color.argb(envAlpha, 248, 241, 230)
                canvas.drawPath(detailPath, fillPaint)
                // Dark black-brown dorsal stripe (strictly affine convex blend!)
                val midTx = rX * 0.30f + tx * 0.70f
                val midTy = rY * 0.30f + ty * 0.70f
                linePaint.color = Color.argb(envAlpha, 30, 24, 21)
                linePaint.strokeWidth = max(1.15f, 0.020f * 32f * d * scTail)
                canvas.drawLine(rX, rY, midTx, midTy, linePaint)
            }
            for (b in ag.bones) {
                if (b.isGroundContactTip && b.id < nb && visArr[b.id]) {
                    val hRad = max(1.25f, 0.022f * 32f * d * scArr[b.id])
                    val hx = sx1[b.id]; val hy = sy1[b.id]
                    fillPaint.color = 0xFF211A16.toInt()
                    // Split cloven anterior/posterior ungulate digits + subtle fetlock dewclaw
                    canvas.drawOval(hx - hRad * 0.95f, hy - hRad * 0.82f, hx + hRad * 0.25f, hy + hRad * 0.35f, fillPaint)
                    canvas.drawOval(hx - hRad * 0.05f, hy - hRad * 0.82f, hx + hRad * 1.20f, hy + hRad * 0.35f, fillPaint)
                    val dewX = sx0[b.id] * 0.22f + hx * 0.78f - dirSign * hRad * 0.65f
                    val dewY = sy0[b.id] * 0.22f + hy * 0.78f
                    canvas.drawCircle(dewX, dewY, max(0.65f, hRad * 0.32f), fillPaint)
                }
            }
        } else if (isFox) {
            // Triangulated black-backed upright vulpine pinnae ears + cream auricular tufts
            val earH = max(2.8f, 0.090f * 32f * d * scHead)
            val earW = earH * 0.42f
            val baseEy = craniumY - eyeRad * 0.35f
            for (e in intArrayOf(-1, 1)) {
                val bx = craniumX + dirSign * e * earW * 0.38f
                val ex = bx + dirSign * e * earW * 0.28f
                val ey = craniumY - earH
                earPath.reset()
                earPath.moveTo(bx - earW * 0.48f, baseEy)
                earPath.lineTo(ex, ey)
                earPath.lineTo(bx + earW * 0.48f, baseEy)
                earPath.close()
                fillPaint.color = Color.argb(envAlpha, 28, 23, 20)
                canvas.drawPath(earPath, fillPaint)

                earPath.reset()
                earPath.moveTo(bx - earW * 0.24f, baseEy)
                earPath.lineTo(bx * 0.35f + ex * 0.65f, baseEy * 0.35f + ey * 0.65f)
                earPath.lineTo(bx + earW * 0.24f, baseEy)
                earPath.close()
                fillPaint.color = Color.argb(envAlpha, 248, 239, 226)
                canvas.drawPath(earPath, fillPaint)
            }
            // Signature Cascade Red Fox black lower-leg stockings & triangulated russet + snow-white-tipped tail brush!
            for (b in ag.bones) {
                if (b.isGroundContactTip && b.id < nb && visArr[b.id]) {
                    linePaint.color = 0xEE1D1916.toInt()
                    linePaint.strokeWidth = max(1.35f, 0.025f * 32f * d * scArr[b.id])
                    canvas.drawLine(sx0[b.id], sy0[b.id], sx1[b.id], sy1[b.id], linePaint)
                }
            }
            if (nb >= 20 && visArr[17] && visArr[18] && visArr[19]) {
                val scT = scArr[18].coerceIn(0.08f, 2.3f)
                val brushR = max(2.2f, 0.056f * 32f * d * scT)
                val tdx = sx1[19] - sx0[17]
                val tdy = sy1[19] - sy0[17]
                val tLen = sqrt(tdx * tdx + tdy * tdy).coerceAtLeast(1f)
                val nx = -tdy / tLen
                val ny = tdx / tLen

                // Multi-faceted russet brush body
                detailPath.reset()
                detailPath.moveTo(sx0[17], sy0[17])
                detailPath.quadTo(sx1[17] + nx * brushR, sy1[17] + ny * brushR, sx1[18] + nx * brushR * 0.72f, sy1[18] + ny * brushR * 0.72f)
                detailPath.lineTo(sx1[19], sy1[19])
                detailPath.lineTo(sx1[18] - nx * brushR * 0.72f, sy1[18] - ny * brushR * 0.72f)
                detailPath.quadTo(sx1[17] - nx * brushR, sy1[17] - ny * brushR, sx0[17], sy0[17])
                detailPath.close()
                fillPaint.color = Color.argb(envAlpha, 210, 98, 42)
                canvas.drawPath(detailPath, fillPaint)

                // Snow-white tail brush lantern tip
                detailPath.reset()
                detailPath.moveTo(sx0[19] + nx * brushR * 0.65f, sy0[19] + ny * brushR * 0.65f)
                detailPath.lineTo(sx1[19], sy1[19])
                detailPath.lineTo(sx0[19] - nx * brushR * 0.65f, sy0[19] - ny * brushR * 0.65f)
                detailPath.close()
                fillPaint.color = Color.argb(envAlpha, 251, 248, 240)
                canvas.drawPath(detailPath, fillPaint)
            }
        } else if (isBunny) {
            // Long sculpted 3D Cottontail Bunny pinnae ears (warm agouti outer + translucent rose-pink inner concha)
            val earLen = max(3.8f, 0.148f * 32f * d * scHead)
            val earW = earLen * 0.22f
            val baseEy = craniumY - eyeRad * 0.45f
            for (e in intArrayOf(-1, 1)) {
                val tiltAngle = -GrovePiTessellationMath.HALF_PI_F - dirSign * (0.28f + 0.18f * e)
                val ex = craniumX + cos(tiltAngle) * earLen
                val ey = baseEy + sin(tiltAngle) * earLen
                val perpX = -sin(tiltAngle) * earW
                val perpY = cos(tiltAngle) * earW

                earPath.reset()
                earPath.moveTo(craniumX, baseEy)
                earPath.quadTo((craniumX + ex) * 0.5f + perpX, (baseEy + ey) * 0.5f + perpY, ex, ey)
                earPath.quadTo((craniumX + ex) * 0.5f - perpX, (baseEy + ey) * 0.5f - perpY, craniumX, baseEy)
                earPath.close()
                fillPaint.color = Color.argb(envAlpha, 152, 118, 86)
                canvas.drawPath(earPath, fillPaint)

                // Rose-pink inner auricular hollow (strictly affine!)
                val inX = craniumX * 0.25f + ex * 0.75f
                val inY = baseEy * 0.25f + ey * 0.75f
                linePaint.color = Color.argb((envAlpha * 0.82f).toInt(), 232, 168, 174)
                linePaint.strokeWidth = max(0.85f, earW * 0.52f)
                canvas.drawLine(craniumX * 0.78f + ex * 0.22f, baseEy * 0.78f + ey * 0.22f, inX, inY, linePaint)
            }
            // Signature fluffy white Cottontail pom-pom at caudal rump (`sx0[0], sy0[0]`)!
            if (visArr[0]) {
                val scRump = scArr[0].coerceIn(0.08f, 2.2f)
                val puffR = max(1.8f, 0.038f * 32f * d * scRump)
                val px = sx0[0] - dirSign * puffR * 0.55f
                val py = sy0[0] - puffR * 0.15f
                fillPaint.color = Color.argb(envAlpha, 250, 247, 240)
                canvas.drawCircle(px, py, puffR, fillPaint)
                canvas.drawCircle(px - dirSign * puffR * 0.38f, py - puffR * 0.25f, puffR * 0.72f, fillPaint)
            }
        } else if (isPuma) {
            // Rounded black-backed feline pinnae ears with white central ocelli spots
            val earH = max(2.6f, 0.078f * 32f * d * scHead)
            val earW = earH * 0.62f
            val baseEy = craniumY - eyeRad * 0.35f
            for (e in intArrayOf(-1, 1)) {
                val ex = craniumX + dirSign * e * earW * 0.42f
                val ey = baseEy - earH * 0.78f
                fillPaint.color = Color.argb(envAlpha, 34, 26, 20)
                canvas.drawOval(ex - earW * 0.52f, ey - earH * 0.42f, ex + earW * 0.52f, baseEy + earH * 0.12f, fillPaint)
                fillPaint.color = Color.argb(envAlpha, 244, 239, 230)
                canvas.drawCircle(ex - dirSign * earW * 0.10f, (ey + baseEy) * 0.5f, max(0.85f, earW * 0.24f), fillPaint)
            }
            // Padded tawny feline paws on ground-contact bones
            for (b in ag.bones) {
                if (b.isGroundContactTip && b.id < nb && visArr[b.id]) {
                    val pawR = max(1.4f, 0.026f * 32f * d * scArr[b.id])
                    val px = sx1[b.id]; val py = sy1[b.id]
                    fillPaint.color = Color.argb(envAlpha, 176, 132, 82)
                    canvas.drawOval(px - pawR * 1.05f, py - pawR * 0.68f, px + pawR * 1.05f, py + pawR * 0.55f, fillPaint)
                    fillPaint.color = Color.argb(envAlpha, 58, 44, 34)
                    canvas.drawCircle(px, py + pawR * 0.16f, max(0.65f, pawR * 0.36f), fillPaint)
                }
            }
            // Dark charcoal-black tail tip on caudal bone 19
            if (nb >= 20 && visArr[19]) {
                val scTip = scArr[19].coerceIn(0.08f, 2.2f)
                linePaint.color = Color.argb(envAlpha, 26, 21, 18)
                linePaint.strokeWidth = max(1.8f, 0.032f * 32f * d * scTip)
                canvas.drawLine(sx0[19] * 0.35f + sx1[19] * 0.65f, sy0[19] * 0.35f + sy1[19] * 0.65f, sx1[19], sy1[19], linePaint)
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }

    /**
     * Renders pure articulated anatomical osteology (`PURE_SKELETON` mode):
     *   - Sculpted cranium, orbital socket, nasal/beak rostrum & articulated mandible
     *   - Cervical, thoracic, lumbar & caudal vertebral centra + dorsal neural spinous processes
     *   - Curved paired thoracic ribcage hoops & sternum/keel carina
     *   - Scapular blade & pelvic ilium/ischium girdles
     *   - Flared bicondylar long-bone shafts (humerus, radius/ulna, femur, tibia/fibula, metapodial & ungual/phalanges)
     */
    fun drawPureArticulatedSkeletonOsteology(
        canvas: Canvas,
        ag: AnimalStructuralGraph,
        sx0: FloatArray,
        sy0: FloatArray,
        sx1: FloatArray,
        sy1: FloatArray,
        scArr: FloatArray,
        visArr: BooleanArray,
        envAlpha: Int,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val nb = ag.bones.size
        if (nb == 0) return
        fillPaint.shader = null
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND

        val ivoryMain = Color.argb(envAlpha, 244, 239, 224)
        val ivoryShadow = Color.argb(envAlpha, 198, 188, 166)
        val cartilageCyan = Color.argb((envAlpha * 0.85f).toInt(), 184, 222, 224)
        val isBird = ag.species.coatType == CoatMorphologyType.FEATHER_PLUMAGE
        val isReptile = ag.species.coatType == CoatMorphologyType.ECTOTHERM_SCALES
        val isTurtle = ag.species.speciesId.contains("actinemys")

        // 1. Thoracic Ribcage Hoops, Dorsal Spinous Processes & Scapular/Pelvic Girdles
        for (i in 0 until nb) {
            if (!visArr[i]) continue
            val b = ag.bones[i]
            val sc = scArr[i].coerceIn(0.10f, 3.2f)
            val x0 = sx0[i]; val y0 = sy0[i]
            val x1 = sx1[i]; val y1 = sy1[i]
            val dx = x1 - x0; val dy = y1 - y0
            val segLen = sqrt(dx * dx + dy * dy).coerceAtLeast(1.0f)
            val nx = -dy / segLen
            val ny = dx / segLen
            // Ensure dorsal direction points upward in screen space (`dorsalY <= 0`)
            val dorsalSign = if (ny <= 0f) 1f else -1f
            val dxUp = nx * dorsalSign
            val dyUp = ny * dorsalSign

            val isAxialSpine = b.limbGroupIndex < 0
            if (isAxialSpine) {
                val vertebrae = if (isReptile && !isTurtle) 6 else 5
                val spineProcLen = (b.radiusM * 16f * d * sc).coerceIn(1.6f * d, 11f * d)
                val ribDepthPx = (b.radiusM * 36f * d * sc).coerceIn(3.2f * d, 26f * d)

                for (v in 1..vertebrae) {
                    val u = v.toFloat() / (vertebrae + 1).toFloat()
                    val vx = x0 + dx * u
                    val vy = y0 + dy * u

                    // Vertebral centrum nodule + dorsal neural spinous process
                    fillPaint.color = ivoryShadow
                    canvas.drawCircle(vx, vy, max(1.1f, 1.5f * d * sc), fillPaint)
                    linePaint.color = ivoryMain
                    linePaint.strokeWidth = max(0.9f, 1.25f * d * sc)
                    canvas.drawLine(vx, vy, vx + dxUp * spineProcLen, vy + dyUp * spineProcLen, linePaint)

                    // Curved paired thoracic ribs strictly on true ribcage bone (`i == 2` thoracic_ribcage on quadrupeds,
                    // `i == 0` keel_sternum on birds, or full body on serpents — leaving `i == 1` lumbar_spine rib-free!)
                    val isTrueRibcageBone = when {
                        isBird -> (i == 0)
                        isTurtle -> (i == 1)
                        isReptile -> (i < nb - 2)
                        else -> (i == 2)
                    }
                    if (isTrueRibcageBone) {
                        val taper = sin(u * GrovePiTessellationMath.PI_F).coerceIn(0.48f, 1.0f)
                        val rSpan = ribDepthPx * taper
                        val sweepBack = (dx / segLen) * (-rSpan * 0.24f)
                        detailPath.reset()
                        detailPath.moveTo(vx, vy)
                        detailPath.quadTo(
                            vx - dxUp * rSpan * 0.55f + sweepBack,
                            vy - dyUp * rSpan * 0.55f,
                            vx - dxUp * rSpan + sweepBack * 0.5f,
                            vy - dyUp * rSpan,
                        )
                        linePaint.color = ivoryMain
                        linePaint.strokeWidth = max(0.95f, 1.35f * d * sc)
                        canvas.drawPath(detailPath, linePaint)
                    }
                }

                // Avian keeled sternum carina (`i == 0`) OR Turtle bony dorsal carapace rib-dome (`i == 1`) OR Quadruped scapula (`i == 2`) & pelvis (`i == 0`)!
                if (isBird && i == 0) {
                    val keelX = 0.5f * (x0 + x1) - dxUp * ribDepthPx * 1.15f
                    val keelY = 0.5f * (y0 + y1) - dyUp * ribDepthPx * 1.15f
                    detailPath.reset()
                    detailPath.moveTo(x0 - dxUp * ribDepthPx * 0.65f, y0 - dyUp * ribDepthPx * 0.65f)
                    detailPath.lineTo(keelX, keelY)
                    detailPath.lineTo(x1 - dxUp * ribDepthPx * 0.55f, y1 - dyUp * ribDepthPx * 0.55f)
                    detailPath.close()
                    fillPaint.color = Color.argb((envAlpha * 0.72f).toInt(), 232, 226, 206)
                    canvas.drawPath(detailPath, fillPaint)
                } else if (isTurtle && i == 1) {
                    linePaint.color = ivoryMain
                    linePaint.strokeWidth = max(1.3f, 1.9f * d * sc)
                    val domeR = ribDepthPx * 1.15f
                    canvas.drawArc(
                        0.5f * (x0 + x1) - domeR,
                        0.5f * (y0 + y1) - domeR * 0.85f,
                        0.5f * (x0 + x1) + domeR,
                        0.5f * (y0 + y1) + domeR * 0.45f,
                        180f, 180f, true, linePaint,
                    )
                } else if (!isReptile && i == 0) {
                    // Pelvic ilium/ischium girdle plate at hip root
                    val pelR = (b.radiusM * 18f * d * sc).coerceIn(2.4f * d, 13f * d)
                    linePaint.color = ivoryShadow
                    linePaint.strokeWidth = max(1.4f, 2.2f * d * sc)
                    canvas.drawOval(x0 - pelR, y0 - pelR * 0.62f, x0 + pelR, y0 + pelR * 0.62f, linePaint)
                } else if (!isReptile && i == 2) {
                    // Triangular scapular shoulder blade at withers/thorax junction
                    val scapL = (b.radiusM * 22f * d * sc).coerceIn(2.8f * d, 15f * d)
                    detailPath.reset()
                    detailPath.moveTo(x0, y0)
                    detailPath.lineTo(x0 + dxUp * scapL * 0.55f - (dx / segLen) * scapL * 0.45f, y0 + dyUp * scapL * 0.55f)
                    detailPath.lineTo(x0 - dxUp * scapL * 0.35f, y0 - dyUp * scapL * 0.35f)
                    detailPath.close()
                    fillPaint.color = Color.argb((envAlpha * 0.78f).toInt(), 228, 221, 202)
                    canvas.drawPath(detailPath, fillPaint)
                }
            }
        }

        // 2. Bicondylar Cortical Bone Shafts & Flared Epiphyseal Joint Condyles
        for (i in 0 until nb) {
            if (!visArr[i]) continue
            val b = ag.bones[i]
            val sc = scArr[i].coerceIn(0.10f, 3.2f)
            val isImpaired = ag.impairments.any { it.affectedNodeId == b.id }
            val shaftW = max(1.25f, (b.radiusM * 15.5f + 0.9f) * d * sc)

            // Outer cortical shadow + bright ivory marrow ridge
            linePaint.color = if (isImpaired) 0xFFFF5252.toInt() else ivoryShadow
            linePaint.strokeWidth = shaftW * 1.28f
            canvas.drawLine(sx0[i], sy0[i], sx1[i], sy1[i], linePaint)

            linePaint.color = if (isImpaired) 0xFFFF8A80.toInt() else ivoryMain
            linePaint.strokeWidth = shaftW * 0.78f
            canvas.drawLine(sx0[i], sy0[i], sx1[i], sy1[i], linePaint)

            // Proximal & distal epiphyseal condyle flares + articular cartilage disc
            val condyleR = max(1.35f, shaftW * 0.78f)
            fillPaint.color = ivoryMain
            canvas.drawCircle(sx0[i], sy0[i], condyleR, fillPaint)
            canvas.drawCircle(sx1[i], sy1[i], condyleR * 0.88f, fillPaint)
            fillPaint.color = cartilageCyan
            canvas.drawCircle(sx0[i], sy0[i], condyleR * 0.42f, fillPaint)
        }

        // 3. Sculpted Cranium, Dark Orbital Eye Socket & Articulated Mandible Jawbone
        val headIdx = when {
            isBird -> if (ag.species.speciesId.contains("ardea")) min(3, nb - 1) else min(2, nb - 1)
            isReptile && !isTurtle -> 0
            else -> min(4, nb - 1)
        }
        if (headIdx in 0 until nb && visArr[headIdx]) {
            val scH = scArr[headIdx].coerceIn(0.12f, 2.6f)
            val hx0 = sx0[headIdx]; val hy0 = sy0[headIdx]
            val hx1 = sx1[headIdx]; val hy1 = sy1[headIdx]
            val dir = if (hx1 >= hx0) 1f else -1f
            val skullLen = sqrt((hx1 - hx0) * (hx1 - hx0) + (hy1 - hy0) * (hy1 - hy0)).coerceAtLeast(3.5f * d * scH)
            val skullH = max(2.4f * d, skullLen * 0.44f)

            detailPath.reset()
            detailPath.moveTo(hx0 - dir * skullH * 0.25f, hy0 - skullH * 0.55f)
            detailPath.quadTo(0.5f * (hx0 + hx1), hy0 - skullH * 0.85f, hx1 + dir * skullH * 0.35f, hy1 - skullH * 0.12f)
            detailPath.lineTo(hx1 + dir * skullH * 0.22f, hy1 + skullH * 0.25f)
            detailPath.lineTo(hx0, hy0 + skullH * 0.38f)
            detailPath.close()
            fillPaint.color = ivoryMain
            canvas.drawPath(detailPath, fillPaint)

            // Articulated lower mandible jawbone
            linePaint.color = ivoryShadow
            linePaint.strokeWidth = max(1.0f, skullH * 0.24f)
            canvas.drawLine(hx0 + dir * skullH * 0.1f, hy0 + skullH * 0.36f, hx1 + dir * skullH * 0.18f, hy1 + skullH * 0.34f, linePaint)

            // Deep dark cranial orbit socket
            val orbX = hx0 * 0.54f + hx1 * 0.46f
            val orbY = hy0 * 0.58f + hy1 * 0.42f - skullH * 0.16f
            fillPaint.color = Color.argb(envAlpha, 26, 32, 38)
            canvas.drawCircle(orbX, orbY, max(1.1f * d, skullH * 0.26f), fillPaint)
        }

        linePaint.strokeCap = Paint.Cap.BUTT
    }

    private val p3dA = FloatArray(4)
    private val p3dB = FloatArray(4)
    private val p3dC = FloatArray(4)
    private val p3dD = FloatArray(4)
    private val ringPrevX = FloatArray(8)
    private val ringPrevY = FloatArray(8)
    private val ringPrevZ = FloatArray(8)
    private val ringCurX = FloatArray(8)
    private val ringCurY = FloatArray(8)
    private val ringCurZ = FloatArray(8)

    private fun push3dQuadWorld(
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float,
        dx: Float, dy: Float, dz: Float,
        baseArgb: Int,
        sunDirX: Float, sunDirY: Float, sunDirZ: Float,
        specGain: Float,
        envAlpha: Int,
        projector: GroveProjector,
    ) {
        projector(ax, ay, az, p3dA)
        projector(bx, by, bz, p3dB)
        projector(cx, cy, cz, p3dC)
        projector(dx, dy, dz, p3dD)
        if (p3dA[3] <= 0.05f || p3dB[3] <= 0.05f || p3dC[3] <= 0.05f || p3dD[3] <= 0.05f) return
        val e1x = bx - ax; val e1y = by - ay; val e1z = bz - az
        val e2x = dx - ax; val e2y = dy - ay; val e2z = dz - az
        var nx = e1y * e2z - e1z * e2y
        var ny = e1z * e2x - e1x * e2z
        var nz = e1x * e2y - e1y * e2x
        val nl = sqrt(nx * nx + ny * ny + nz * nz)
        if (nl < 1.0e-7f) return
        nx /= nl; ny /= nl; nz /= nl
        val col = GrovePiTessellationMath.computeBlinnPhongArgb(
            baseArgb, nx, abs(ny) * 0.6f + ny * 0.4f, nz,
            sunDirX, sunDirY, sunDirZ, 0f, 0.35f, 0.93f, specGain, envAlpha,
        )
        val avgY = (ay + by + cy + dy) * 0.25f
        val avgD = if (p3dA[3] == 1.0f && p3dB[3] == 1.0f) (12.0f - avgY) else ((p3dA[3] + p3dB[3] + p3dC[3] + p3dD[3]) * 0.25f)
        GrovePiTessellationMath.pushQuadWithDepth(
            p3dA[0], p3dA[1], col,
            p3dB[0], p3dB[1], col,
            p3dC[0], p3dC[1], col,
            p3dD[0], p3dD[1], col,
            avgD, false,
        )
    }

    /**
     * pushes a 6-sided 3D anatomical lofted volume (used for both 3D bicondylar bones & 3D sculpted fusiform/pennate muscle bellies!).
     */
    private fun push3dAnatomicalSpindleWorld(
        ox: Float, oy: Float, oz: Float,
        ix: Float, iy: Float, iz: Float,
        rightX: Float, rightZ: Float,
        rStart: Float,
        rBellyDorsal: Float,
        rBellyLateral: Float,
        rEnd: Float,
        tendonStartFrac: Float,
        tendonEndFrac: Float,
        bellyArgb: Int,
        tendonArgb: Int,
        sunDirX: Float, sunDirY: Float, sunDirZ: Float,
        specGain: Float,
        envAlpha: Int,
        projector: GroveProjector,
    ) {
        val dx = ix - ox; val dy = iy - oy; val dz = iz - oz
        val len = sqrt(dx * dx + dy * dy + dz * dz)
        if (len < 1.0e-4f) return
        val tx = dx / len; val ty = dy / len; val tz = dz / len
        val rd = rightX * tx + rightZ * tz
        var rx = rightX - tx * rd
        var ry = -ty * rd
        var rz = rightZ - tz * rd
        var rl = sqrt(rx * rx + ry * ry + rz * rz)
        if (rl < 1.0e-3f) { rx = 1f; ry = 0f; rz = 0f; rl = 1f }
        rx /= rl; ry /= rl; rz /= rl
        var ux = ry * tz - rz * ty
        var uy = rz * tx - rx * tz
        var uz = rx * ty - ry * tx
        val ul = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1.0e-4f)
        ux /= ul; uy /= ul; uz /= ul

        val stations = floatArrayOf(0.0f, tendonStartFrac, 0.44f, 0.72f, tendonEndFrac, 1.0f)
        val sides = 6
        for (st in stations.indices) {
            val u = stations[st]
            val cx = ox + dx * u
            val cy = oy + dy * u
            val cz = oz + dz * u
            val profile = when (st) {
                0 -> 0.0f
                1 -> 0.48f
                2 -> 1.0f
                3 -> 0.84f
                4 -> 0.42f
                else -> 0.0f
            }
            val radU = rStart * (1f - u) + rEnd * u + (rBellyDorsal - 0.5f * (rStart + rEnd)).coerceAtLeast(0f) * profile
            val radR = (rStart * (1f - u) + rEnd * u) * 0.85f + (rBellyLateral - 0.45f * (rStart + rEnd)).coerceAtLeast(0f) * profile
            for (s in 0 until sides) {
                val ang = s * (GrovePiTessellationMath.TWO_PI_F / sides.toFloat())
                val ca = cos(ang)
                val sa = sin(ang)
                ringCurX[s] = cx + ux * (sa * radU) + rx * (ca * radR)
                ringCurY[s] = cy + uy * (sa * radU) + ry * (ca * radR)
                ringCurZ[s] = cz + uz * (sa * radU) + rz * (ca * radR)
            }
            if (st > 0) {
                val isTendonSeg = (st == 1 && tendonStartFrac > 0.04f) || (st == 5 && tendonEndFrac < 0.96f)
                val segCol = if (isTendonSeg) tendonArgb else bellyArgb
                val segSpec = if (isTendonSeg) (specGain + 0.14f) else specGain
                for (s in 0 until sides) {
                    val sn = (s + 1) % sides
                    push3dQuadWorld(
                        ringPrevX[s], ringPrevY[s], ringPrevZ[s],
                        ringPrevX[sn], ringPrevY[sn], ringPrevZ[sn],
                        ringCurX[sn], ringCurY[sn], ringCurZ[sn],
                        ringCurX[s], ringCurY[s], ringCurZ[s],
                        segCol, sunDirX, sunDirY, sunDirZ, segSpec, envAlpha, projector,
                    )
                }
            }
            for (s in 0 until sides) {
                ringPrevX[s] = ringCurX[s]; ringPrevY[s] = ringCurY[s]; ringPrevZ[s] = ringCurZ[s]
            }
        }
    }

    /**
     * Renders true 3D depth-sorted triangulated vertebrate osteology (`PURE_SKELETON` & `SKELETON_MUSCLE_XRAY`),
     * modeled on Ellenberger/Baum/Dittrich comparative plates & Smithsonian CC0 3D vertebrate digitizations:
     *   - Paired Left & Right 3D curved thoracic costal ribs + 3D ventral sternum strictly on `thoracic_ribcage`
     *   - Rib-free lumbar arch with dorsal spinous & lateral transverse processes
     *   - Paired Left & Right 3D scapular blades (with scapular spine) & 3D iliac-ischial pelvic girdle wings
     *   - 3D faceted cranium, orbital eye sockets, nasal rostrum & articulated mandible
     *   - 3D bicondylar long-bone shafts with olecranon elbow & calcaneal hock tuber
     */
    fun draw3dVertebrateOsteologyWorld(
        canvas: Canvas,
        ag: AnimalStructuralGraph,
        sunDirX: Float,
        sunDirY: Float,
        sunDirZ: Float,
        envAlpha: Int,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val nb = ag.bones.size
        if (nb == 0) return
        val fwdX = cos(ag.headingRad)
        val fwdZ = sin(ag.headingRad)
        val rightX = -fwdZ
        val rightZ = fwdX
        val spId = ag.species.speciesId
        val isBird = ag.species.coatType == CoatMorphologyType.FEATHER_PLUMAGE
        val isReptile = ag.species.coatType == CoatMorphologyType.ECTOTHERM_SCALES
        val isTurtle = spId.contains("actinemys")
        val standH = ag.effectiveShoulderHeightM().coerceAtLeast(0.08f)

        val ivoryBone = 0xFFF3EDE0.toInt()
        val ivoryCortical = 0xFFDDD3BE.toInt()
        val cartilageCol = 0xFFB8DEE0.toInt()
        val orbitDark = 0xFF1E242B.toInt()

        GrovePiTessellationMath.beginTriangleBatch()

        // 1. 3D Bicondylar Bone Shafts + Epiphyseal Condyles across all bones
        for (i in 0 until nb) {
            val b = ag.bones[i]
            val impaired = ag.impairments.any { it.affectedNodeId == b.id }
            val col = if (impaired) 0xFFFF6E6E.toInt() else ivoryBone
            val isSpine = b.limbGroupIndex < 0
            val rShaft = if (isSpine) (b.radiusM * 0.34f).coerceAtLeast(0.008f) else (b.radiusM * 0.42f).coerceAtLeast(0.007f)
            push3dAnatomicalSpindleWorld(
                ox = b.startX, oy = b.startY, oz = b.startZ,
                ix = b.endX, iy = b.endY, iz = b.endZ,
                rightX = rightX, rightZ = rightZ,
                rStart = rShaft * 1.38f,
                rBellyDorsal = rShaft * 0.86f,
                rBellyLateral = rShaft * 0.82f,
                rEnd = rShaft * 1.32f,
                tendonStartFrac = 0.14f,
                tendonEndFrac = 0.86f,
                bellyArgb = col,
                tendonArgb = cartilageCol,
                sunDirX = sunDirX, sunDirY = sunDirY, sunDirZ = sunDirZ,
                specGain = 0.18f, envAlpha = envAlpha, projector = projector,
            )

            // Dorsal neural spinous processes along spine (tallest at thoracic withers i==2!)
            if (isSpine && i <= 3) {
                val spinousCount = if (i == 2) 5 else 4
                val procH = when {
                    !isBird && i == 2 -> standH * 0.105f
                    !isBird && i == 1 -> standH * 0.058f
                    else -> standH * 0.042f
                }
                val pw = rShaft * 0.45f
                for (v in 1..spinousCount) {
                    val u = v.toFloat() / (spinousCount + 1).toFloat()
                    val vx = b.startX + (b.endX - b.startX) * u
                    val vy = b.startY + (b.endY - b.startY) * u
                    val vz = b.startZ + (b.endZ - b.startZ) * u
                    val tiltBack = if (i == 2) (-0.28f * procH) else 0.05f * procH
                    push3dQuadWorld(
                        vx - rightX * pw, vy, vz - rightZ * pw,
                        vx + rightX * pw, vy, vz + rightZ * pw,
                        vx + rightX * pw * 0.5f + fwdX * tiltBack, vy + procH, vz + rightZ * pw * 0.5f + fwdZ * tiltBack,
                        vx - rightX * pw * 0.5f + fwdX * tiltBack, vy + procH, vz - rightZ * pw * 0.5f + fwdZ * tiltBack,
                        ivoryCortical, sunDirX, sunDirY, sunDirZ, 0.12f, envAlpha, projector,
                    )
                }
            }
        }

        // 2. Paired Left & Right 3D Curved Thoracic Ribcage + Sternum (strictly on `thoracic_ribcage`!)
        val ribBoneIdx = when {
            isBird -> 0
            isTurtle -> 1
            isReptile -> -1
            else -> if (nb > 2) 2 else -1
        }
        if (ribBoneIdx in 0 until nb) {
            val rb = ag.bones[ribBoneIdx]
            val numPairs = if (isBird) 5 else 8
            val chestDepth = if (isBird) (standH * 0.24f) else (standH * 0.33f)
            val chestHalfW = if (isBird) (standH * 0.16f) else (standH * 0.17f)
            val ribThick = (standH * 0.016f).coerceAtLeast(0.004f)
            var prevStX = 0f; var prevStY = 0f; var prevStZ = 0f
            for (r in 1..numPairs) {
                val u = r.toFloat() / (numPairs + 1).toFloat()
                val archEnv = sin(u * GrovePiTessellationMath.PI_F).coerceIn(0.52f, 1.0f)
                val spX = rb.startX + (rb.endX - rb.startX) * u
                val spY = rb.startY + (rb.endY - rb.startY) * u
                val spZ = rb.startZ + (rb.endZ - rb.startZ) * u
                val dep = chestDepth * archEnv
                val wid = chestHalfW * archEnv
                val sweep = -dep * 0.22f
                val stX = spX + fwdX * (sweep * 0.4f)
                val stY = spY - dep
                val stZ = spZ + fwdZ * (sweep * 0.4f)

                for (side in intArrayOf(-1, 1)) {
                    val midX = spX + rightX * (side * wid) + fwdX * sweep
                    val midY = spY - dep * 0.52f
                    val midZ = spZ + rightZ * (side * wid) + fwdZ * sweep
                    // Upper costal arch (vertebra -> lateral barrel)
                    push3dQuadWorld(
                        spX - fwdX * ribThick, spY, spZ - fwdZ * ribThick,
                        spX + fwdX * ribThick, spY, spZ + fwdZ * ribThick,
                        midX + fwdX * ribThick, midY, midZ + fwdZ * ribThick,
                        midX - fwdX * ribThick, midY, midZ - fwdZ * ribThick,
                        ivoryBone, sunDirX, sunDirY, sunDirZ, 0.16f, envAlpha, projector,
                    )
                    // Lower costal cartilage arch (lateral barrel -> ventral sternum)
                    val colCart = if (r <= numPairs - 2) cartilageCol else ivoryCortical
                    push3dQuadWorld(
                        midX - fwdX * ribThick, midY, midZ - fwdZ * ribThick,
                        midX + fwdX * ribThick, midY, midZ + fwdZ * ribThick,
                        stX + fwdX * ribThick, stY, stZ + fwdZ * ribThick,
                        stX - fwdX * ribThick, stY, stZ - fwdZ * ribThick,
                        colCart, sunDirX, sunDirY, sunDirZ, 0.16f, envAlpha, projector,
                    )
                }
                if (r > 1) {
                    // Ventral 3D Sternum bar (plus avian keel carina on birds!)
                    push3dQuadWorld(
                        prevStX - rightX * ribThick, prevStY, prevStZ - rightZ * ribThick,
                        prevStX + rightX * ribThick, prevStY, prevStZ + rightZ * ribThick,
                        stX + rightX * ribThick, stY, stZ + rightZ * ribThick,
                        stX - rightX * ribThick, stY, stZ - rightZ * ribThick,
                        ivoryCortical, sunDirX, sunDirY, sunDirZ, 0.16f, envAlpha, projector,
                    )
                    if (isBird) {
                        val keelDrop = standH * 0.11f * archEnv
                        push3dQuadWorld(
                            prevStX, prevStY, prevStZ,
                            stX, stY, stZ,
                            stX, stY - keelDrop, stZ,
                            prevStX, prevStY - keelDrop, prevStZ,
                            ivoryBone, sunDirX, sunDirY, sunDirZ, 0.18f, envAlpha, projector,
                        )
                    }
                }
                prevStX = stX; prevStY = stY; prevStZ = stZ
            }
        } else if (isReptile && !isTurtle) {
            // Serpent 3D paired lateral ribs along vertebral chain
            for (i in 0 until min(nb - 1, 14)) {
                val sb = ag.bones[i]
                val mx = 0.5f * (sb.startX + sb.endX)
                val my = 0.5f * (sb.startY + sb.endY)
                val mz = 0.5f * (sb.startZ + sb.endZ)
                val rw = (sb.radiusM * 1.35f).coerceAtLeast(0.015f)
                val rt = (sb.radiusM * 0.22f).coerceAtLeast(0.003f)
                for (side in intArrayOf(-1, 1)) {
                    val lx = mx + rightX * (side * rw)
                    val ly = my - rw * 0.55f
                    val lz = mz + rightZ * (side * rw)
                    push3dQuadWorld(
                        mx - fwdX * rt, my, mz - fwdZ * rt,
                        mx + fwdX * rt, my, mz + fwdZ * rt,
                        lx + fwdX * rt, ly, lz + fwdZ * rt,
                        lx - fwdX * rt, ly, lz - fwdZ * rt,
                        ivoryBone, sunDirX, sunDirY, sunDirZ, 0.15f, envAlpha, projector,
                    )
                }
            }
        }

        // 3. Quadruped 3D Triangular Scapular Blades & 3D Iliac-Ischial Pelvic Girdle Wings!
        if (!isBird && !isReptile && nb >= 5) {
            val thorax = ag.bones[2]
            val pelvis = ag.bones[0]
            for (side in intArrayOf(-1, 1)) {
                val latS = standH * 0.148f * side
                val shBone = ag.bones.getOrNull(if (side < 0) 5 else 8)
                val glenoidX = shBone?.startX ?: (thorax.endX + rightX * latS)
                val glenoidY = shBone?.startY ?: (thorax.endY - standH * 0.14f)
                val glenoidZ = shBone?.startZ ?: (thorax.endZ + rightZ * latS)
                val topFrontX = thorax.startX * 0.35f + thorax.endX * 0.65f + rightX * (latS * 0.62f)
                val topFrontY = thorax.endY + standH * 0.05f
                val topFrontZ = thorax.startZ * 0.35f + thorax.endZ * 0.65f + rightZ * (latS * 0.62f)
                val topBackX = thorax.startX * 0.72f + thorax.endX * 0.28f + rightX * (latS * 0.68f)
                val topBackY = thorax.startY + standH * 0.04f
                val topBackZ = thorax.startZ * 0.72f + thorax.endZ * 0.28f + rightZ * (latS * 0.68f)
                push3dQuadWorld(
                    topFrontX, topFrontY, topFrontZ,
                    topBackX, topBackY, topBackZ,
                    glenoidX - fwdX * (standH * 0.025f), glenoidY, glenoidZ - fwdZ * (standH * 0.025f),
                    glenoidX + fwdX * (standH * 0.025f), glenoidY, glenoidZ + fwdZ * (standH * 0.025f),
                    ivoryCortical, sunDirX, sunDirY, sunDirZ, 0.18f, envAlpha, projector,
                )

                // 3D Pelvic Ilium -> Acetabulum -> Ischium wing
                val hipBone = ag.bones.getOrNull(if (side < 0) 11 else 14)
                val acetX = hipBone?.startX ?: (pelvis.startX + rightX * (standH * 0.16f * side))
                val acetY = hipBone?.startY ?: (pelvis.startY - standH * 0.05f)
                val acetZ = hipBone?.startZ ?: (pelvis.startZ + rightZ * (standH * 0.16f * side))
                val iliumX = pelvis.endX + rightX * (standH * 0.13f * side)
                val iliumY = pelvis.endY + standH * 0.045f
                val iliumZ = pelvis.endZ + rightZ * (standH * 0.13f * side)
                val ischX = pelvis.startX - fwdX * (standH * 0.05f) + rightX * (standH * 0.11f * side)
                val ischY = pelvis.startY - standH * 0.03f
                val ischZ = pelvis.startZ - fwdZ * (standH * 0.05f) + rightZ * (standH * 0.11f * side)
                push3dQuadWorld(
                    iliumX, iliumY, iliumZ,
                    pelvis.endX, pelvis.endY + standH * 0.03f, pelvis.endZ,
                    ischX, ischY, ischZ,
                    acetX, acetY, acetZ,
                    ivoryCortical, sunDirX, sunDirY, sunDirZ, 0.18f, envAlpha, projector,
                )
            }
        }

        // 4. 3D Faceted Cranium, Zygomatic Arch, Dark Orbital Sockets & Articulated Mandible
        val headIdx = when {
            isBird -> if (spId.contains("ardea")) min(3, nb - 1) else min(2, nb - 1)
            isReptile && !isTurtle -> 0
            else -> min(4, nb - 1)
        }
        if (headIdx in 0 until nb) {
            val hb = ag.bones[headIdx]
            val skW = (hb.lengthM * 0.30f).coerceAtLeast(0.018f)
            val skH = (hb.lengthM * 0.34f).coerceAtLeast(0.020f)
            // Cranial vault & tapering nasal rostrum
            push3dAnatomicalSpindleWorld(
                ox = hb.startX, oy = hb.startY + skH * 0.12f, oz = hb.startZ,
                ix = hb.endX, iy = hb.endY + skH * 0.04f, iz = hb.endZ,
                rightX = rightX, rightZ = rightZ,
                rStart = skH * 0.62f,
                rBellyDorsal = skH * 0.72f,
                rBellyLateral = skW * 0.78f,
                rEnd = skH * 0.24f,
                tendonStartFrac = 0.05f,
                tendonEndFrac = 0.95f,
                bellyArgb = ivoryBone,
                tendonArgb = ivoryCortical,
                sunDirX = sunDirX, sunDirY = sunDirY, sunDirZ = sunDirZ,
                specGain = 0.20f, envAlpha = envAlpha, projector = projector,
            )
            // Articulated lower mandible jawbone
            push3dAnatomicalSpindleWorld(
                ox = hb.startX + (hb.endX - hb.startX) * 0.10f,
                oy = hb.startY - skH * 0.32f,
                oz = hb.startZ + (hb.endZ - hb.startZ) * 0.10f,
                ix = hb.endX - (hb.endX - hb.startX) * 0.06f,
                iy = hb.endY - skH * 0.18f,
                iz = hb.endZ - (hb.endZ - hb.startZ) * 0.06f,
                rightX = rightX, rightZ = rightZ,
                rStart = skH * 0.24f,
                rBellyDorsal = skH * 0.28f,
                rBellyLateral = skW * 0.48f,
                rEnd = skH * 0.14f,
                tendonStartFrac = 0.05f,
                tendonEndFrac = 0.95f,
                bellyArgb = ivoryCortical,
                tendonArgb = ivoryCortical,
                sunDirX = sunDirX, sunDirY = sunDirY, sunDirZ = sunDirZ,
                specGain = 0.15f, envAlpha = envAlpha, projector = projector,
            )
            // Left & Right 3D recessed dark orbital sockets
            val oxMid = hb.startX * 0.56f + hb.endX * 0.44f
            val oyMid = hb.startY * 0.56f + hb.endY * 0.44f + skH * 0.14f
            val ozMid = hb.startZ * 0.56f + hb.endZ * 0.44f
            val orbR = skH * 0.28f
            for (side in intArrayOf(-1, 1)) {
                val ex = oxMid + rightX * (side * skW * 0.74f)
                val ez = ozMid + rightZ * (side * skW * 0.74f)
                push3dQuadWorld(
                    ex - fwdX * orbR, oyMid - orbR, ez - fwdZ * orbR,
                    ex + fwdX * orbR, oyMid - orbR, ez + fwdZ * orbR,
                    ex + fwdX * orbR, oyMid + orbR, ez + fwdZ * orbR,
                    ex - fwdX * orbR, oyMid + orbR, ez - fwdZ * orbR,
                    orbitDark, sunDirX, sunDirY, sunDirZ, 0.04f, envAlpha, projector,
                )
            }
        }

        GrovePiTessellationMath.flushDepthSortedTriangleBatch(
            canvas = canvas,
            fillPaint = fillPaint,
            drawWireEdges = false,
            wireColor = 0,
            wireWidthPx = 0f,
            linePaint = linePaint,
        )
    }

    /**
     * Renders true 3D multi-faceted anatomical skeletal musculature & silver-white aponeurosis/tendon insertions
     * (`EXPOSED_MUSCLES` & `SKELETON_MUSCLE_XRAY`), replacing flat 2D strokes with convex 3D anatomical muscle bellies
     * (*trapezius, latissimus dorsi, deltoideus, pectoralis, triceps brachii, brachialis, longissimus dorsi,
     * gluteus medius, biceps femoris, quadriceps/vastus lateralis, gastrocnemius + Achilles tendon*) that swell
     * radially in 3D as Hill muscle activation fires!
     */
    /**
     * Emits bone-bound, fully articulated 3D fusiform skeletal muscle & tendon triangles in world space `(wx, wy, wz)`
     * so BOTH Enhanced Software 3D+ and Hardware OpenGL ES 2.0 render the exact same bone-locked musculature!
     *
     * Every muscle belly is anchored strictly to its corresponding proximal origin bone frame and distal insertion
     * bone frame (`tBone`, `nHingeSagittal`, `bLateral`) and exhibits isovolumetric Hill contraction bulging
     * (`bulge ~ sqrt(L_rest / L_current) * (1 + 0.36 * activation)`).
     */
    @Synchronized
    fun emitVertebrateOsteologyTrianglesWorld(
        ag: AnimalStructuralGraph,
        triSink: (
            ax: Float, ay: Float, az: Float,
            bx: Float, by: Float, bz: Float,
            cx: Float, cy: Float, cz: Float,
            argb: Int,
        ) -> Unit,
    ) {
        val nb = ag.bones.size
        if (nb == 0) return
        val fwdX = cos(ag.headingRad)
        val fwdZ = sin(ag.headingRad)
        val rightX = -fwdZ
        val rightZ = fwdX
        val spId = ag.species.speciesId
        val isBird = ag.species.coatType == CoatMorphologyType.FEATHER_PLUMAGE
        val isReptile = ag.species.coatType == CoatMorphologyType.ECTOTHERM_SCALES
        val isTurtle = spId.contains("actinemys")
        val standH = ag.effectiveShoulderHeightM().coerceAtLeast(0.08f)

        val ivoryBone = 0xFFF3EDE0.toInt()
        val ivoryCortical = 0xFFDDD3BE.toInt()
        val cartilageCol = 0xFFB8DEE0.toInt()
        val orbitDark = 0xFF1E242B.toInt()

        fun emitQuad(
            ax: Float, ay: Float, az: Float,
            bx: Float, by: Float, bz: Float,
            cx: Float, cy: Float, cz: Float,
            dx: Float, dy: Float, dz: Float,
            col: Int,
        ) {
            triSink(ax, ay, az, bx, by, bz, cx, cy, cz, col)
            triSink(ax, ay, az, cx, cy, cz, dx, dy, dz, col)
        }

        fun emitBoneSpindle(
            ox: Float, oy: Float, oz: Float,
            ix: Float, iy: Float, iz: Float,
            rStart: Float, rBellyDorsal: Float, rBellyLateral: Float, rEnd: Float,
            bellyCol: Int, epiphysealCol: Int,
        ) {
            val dx = ix - ox; val dy = iy - oy; val dz = iz - oz
            val len = sqrt(dx * dx + dy * dy + dz * dz)
            if (len < 0.006f) return
            val tx = dx / len; val ty = dy / len; val tz = dz / len
            var lx = rightX; var ly = 0f; var lz = rightZ
            val dDot = tx * lx + tz * lz
            lx -= tx * dDot; ly -= ty * dDot; lz -= tz * dDot
            val ll = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(1e-4f)
            lx /= ll; ly /= ll; lz /= ll
            var nx = ly * tz - lz * ty; var ny = lz * tx - lx * tz; var nz = lx * ty - ly * tx
            val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-4f)
            nx /= nl; ny /= nl; nz /= nl

            val stations = floatArrayOf(0f, 0.14f, 0.50f, 0.86f, 1.0f)
            val radD = floatArrayOf(rStart, rBellyDorsal * 0.82f, rBellyDorsal, rBellyDorsal * 0.82f, rEnd)
            val radL = floatArrayOf(rStart * 0.90f, rBellyLateral * 0.82f, rBellyLateral, rBellyLateral * 0.82f, rEnd * 0.90f)
            val sides = 6
            for (st in 0 until 4) {
                val u0 = stations[st]; val u1 = stations[st + 1]
                val c0x = ox + dx * u0; val c0y = oy + dy * u0; val c0z = oz + dz * u0
                val c1x = ox + dx * u1; val c1y = oy + dy * u1; val c1z = oz + dz * u1
                val rd0 = radD[st]; val rl0 = radL[st]
                val rd1 = radD[st + 1]; val rl1 = radL[st + 1]
                val ringCol = if (st == 0 || st == 3) epiphysealCol else bellyCol
                for (s in 0 until sides) {
                    val a0 = s * (2.0f * Math.PI.toFloat() / sides.toFloat())
                    val a1 = (s + 1) * (2.0f * Math.PI.toFloat() / sides.toFloat())
                    val ca0 = cos(a0); val sa0 = sin(a0); val ca1 = cos(a1); val sa1 = sin(a1)
                    emitQuad(
                        c0x + nx * (ca0 * rd0) + lx * (sa0 * rl0), c0y + ny * (ca0 * rd0) + ly * (sa0 * rl0), c0z + nz * (ca0 * rd0) + lz * (sa0 * rl0),
                        c0x + nx * (ca1 * rd0) + lx * (sa1 * rl0), c0y + ny * (ca1 * rd0) + ly * (sa1 * rl0), c0z + nz * (ca1 * rd0) + lz * (sa1 * rl0),
                        c1x + nx * (ca1 * rd1) + lx * (sa1 * rl1), c1y + ny * (ca1 * rd1) + ly * (sa1 * rl1), c1z + nz * (ca1 * rd1) + lz * (sa1 * rl1),
                        c1x + nx * (ca0 * rd1) + lx * (sa0 * rl1), c1y + ny * (ca0 * rd1) + ly * (sa0 * rl1), c1z + nz * (ca0 * rd1) + lz * (sa0 * rl1),
                        ringCol,
                    )
                }
            }
        }

        // 1. Bicondylar Bone Shafts & Dorsal Spinous Processes
        for (i in 0 until nb) {
            val b = ag.bones[i]
            val impaired = ag.impairments.any { it.affectedNodeId == b.id }
            val col = if (impaired) 0xFFFF6E6E.toInt() else ivoryBone
            val isSpine = b.limbGroupIndex < 0
            val rShaft = if (isSpine) (b.radiusM * 0.34f).coerceAtLeast(0.008f) else (b.radiusM * 0.42f).coerceAtLeast(0.007f)
            emitBoneSpindle(
                b.startX, b.startY, b.startZ,
                b.endX, b.endY, b.endZ,
                rShaft * 1.38f, rShaft * 0.86f, rShaft * 0.82f, rShaft * 1.32f,
                col, cartilageCol,
            )
            if (isSpine && i <= 3) {
                val spinousCount = if (i == 2) 5 else 4
                val procH = when {
                    !isBird && i == 2 -> standH * 0.105f
                    !isBird && i == 1 -> standH * 0.058f
                    else -> standH * 0.042f
                }
                val pw = rShaft * 0.45f
                for (v in 1..spinousCount) {
                    val u = v.toFloat() / (spinousCount + 1).toFloat()
                    val vx = b.startX + (b.endX - b.startX) * u
                    val vy = b.startY + (b.endY - b.startY) * u
                    val vz = b.startZ + (b.endZ - b.startZ) * u
                    val tiltBack = if (i == 2) (-0.28f * procH) else 0.05f * procH
                    emitQuad(
                        vx - rightX * pw, vy, vz - rightZ * pw,
                        vx + rightX * pw, vy, vz + rightZ * pw,
                        vx + rightX * pw * 0.5f + fwdX * tiltBack, vy + procH, vz + rightZ * pw * 0.5f + fwdZ * tiltBack,
                        vx - rightX * pw * 0.5f + fwdX * tiltBack, vy + procH, vz - rightZ * pw * 0.5f + fwdZ * tiltBack,
                        ivoryCortical,
                    )
                }
            }
        }

        // 2. Paired Left & Right 3D Curved Thoracic Ribcage + Sternum (strictly on thorax)
        val ribBoneIdx = when {
            isBird -> 0
            isTurtle -> 1
            isReptile -> -1
            else -> if (nb > 2) 2 else -1
        }
        if (ribBoneIdx in 0 until nb) {
            val rb = ag.bones[ribBoneIdx]
            val numPairs = if (isBird) 5 else 8
            val chestDepth = if (isBird) (standH * 0.24f) else (standH * 0.33f)
            val chestHalfW = if (isBird) (standH * 0.16f) else (standH * 0.17f)
            val ribThick = (standH * 0.016f).coerceAtLeast(0.004f)
            var prevStX = 0f; var prevStY = 0f; var prevStZ = 0f
            for (r in 1..numPairs) {
                val u = r.toFloat() / (numPairs + 1).toFloat()
                val archEnv = sin(u * Math.PI.toFloat()).coerceIn(0.52f, 1.0f)
                val spX = rb.startX + (rb.endX - rb.startX) * u
                val spY = rb.startY + (rb.endY - rb.startY) * u
                val spZ = rb.startZ + (rb.endZ - rb.startZ) * u
                val dep = chestDepth * archEnv
                val wid = chestHalfW * archEnv
                val sweep = -dep * 0.22f
                val stX = spX + fwdX * (sweep * 0.4f)
                val stY = spY - dep
                val stZ = spZ + fwdZ * (sweep * 0.4f)
                for (side in intArrayOf(-1, 1)) {
                    val midX = spX + rightX * (side * wid) + fwdX * sweep
                    val midY = spY - dep * 0.52f
                    val midZ = spZ + rightZ * (side * wid) + fwdZ * sweep
                    emitQuad(
                        spX - fwdX * ribThick, spY, spZ - fwdZ * ribThick,
                        spX + fwdX * ribThick, spY, spZ + fwdZ * ribThick,
                        midX + fwdX * ribThick, midY, midZ + fwdZ * ribThick,
                        midX - fwdX * ribThick, midY, midZ - fwdZ * ribThick,
                        ivoryBone,
                    )
                    emitQuad(
                        midX - fwdX * ribThick, midY, midZ - fwdZ * ribThick,
                        midX + fwdX * ribThick, midY, midZ + fwdZ * ribThick,
                        stX + fwdX * ribThick, stY, stZ + fwdZ * ribThick,
                        stX - fwdX * ribThick, stY, stZ - fwdZ * ribThick,
                        if (r <= numPairs - 2) cartilageCol else ivoryCortical,
                    )
                }
                if (r > 1) {
                    emitQuad(
                        prevStX - rightX * ribThick, prevStY, prevStZ - rightZ * ribThick,
                        prevStX + rightX * ribThick, prevStY, prevStZ + rightZ * ribThick,
                        stX + rightX * ribThick, stY, stZ + rightZ * ribThick,
                        stX - rightX * ribThick, stY, stZ - rightZ * ribThick,
                        ivoryCortical,
                    )
                    if (isBird) {
                        val keelDrop = standH * 0.11f * archEnv
                        emitQuad(prevStX, prevStY, prevStZ, stX, stY, stZ, stX, stY - keelDrop, stZ, prevStX, prevStY - keelDrop, prevStZ, ivoryBone)
                    }
                }
                prevStX = stX; prevStY = stY; prevStZ = stZ
            }
        }

        // 3. 3D Triangular Scapular Blades & 3D Iliac-Ischial Pelvic Girdle Wings
        if (!isBird && !isReptile && nb >= 5) {
            val thorax = ag.bones[2]
            val pelvis = ag.bones[0]
            for (side in intArrayOf(-1, 1)) {
                val latS = standH * 0.148f * side
                val shBone = ag.bones.getOrNull(if (side < 0) 5 else 8)
                val glenoidX = shBone?.startX ?: (thorax.endX + rightX * latS)
                val glenoidY = shBone?.startY ?: (thorax.endY - standH * 0.14f)
                val glenoidZ = shBone?.startZ ?: (thorax.endZ + rightZ * latS)
                emitQuad(
                    thorax.startX * 0.35f + thorax.endX * 0.65f + rightX * (latS * 0.62f), thorax.endY + standH * 0.05f, thorax.startZ * 0.35f + thorax.endZ * 0.65f + rightZ * (latS * 0.62f),
                    thorax.startX * 0.72f + thorax.endX * 0.28f + rightX * (latS * 0.68f), thorax.startY + standH * 0.04f, thorax.startZ * 0.72f + thorax.endZ * 0.28f + rightZ * (latS * 0.68f),
                    glenoidX - fwdX * (standH * 0.025f), glenoidY, glenoidZ - fwdZ * (standH * 0.025f),
                    glenoidX + fwdX * (standH * 0.025f), glenoidY, glenoidZ + fwdZ * (standH * 0.025f),
                    ivoryCortical,
                )
                val hipBone = ag.bones.getOrNull(if (side < 0) 11 else 14)
                val acetX = hipBone?.startX ?: (pelvis.startX + rightX * (standH * 0.16f * side))
                val acetY = hipBone?.startY ?: (pelvis.startY - standH * 0.05f)
                val acetZ = hipBone?.startZ ?: (pelvis.startZ + rightZ * (standH * 0.16f * side))
                emitQuad(
                    pelvis.endX + rightX * (standH * 0.13f * side), pelvis.endY + standH * 0.045f, pelvis.endZ + rightZ * (standH * 0.13f * side),
                    pelvis.endX, pelvis.endY + standH * 0.03f, pelvis.endZ,
                    pelvis.startX - fwdX * (standH * 0.05f) + rightX * (standH * 0.11f * side), pelvis.startY - standH * 0.03f, pelvis.startZ - fwdZ * (standH * 0.05f) + rightZ * (standH * 0.11f * side),
                    acetX, acetY, acetZ,
                    ivoryCortical,
                )
            }
        }

        // 4. 3D Faceted Cranium, Dark Orbital Sockets & Mandible
        val headIdx = when {
            isBird -> if (spId.contains("ardea")) min(3, nb - 1) else min(2, nb - 1)
            isReptile && !isTurtle -> 0
            else -> min(4, nb - 1)
        }
        if (headIdx in 0 until nb) {
            val hb = ag.bones[headIdx]
            val skW = (hb.lengthM * 0.30f).coerceAtLeast(0.018f)
            val skH = (hb.lengthM * 0.34f).coerceAtLeast(0.020f)
            emitBoneSpindle(hb.startX, hb.startY + skH * 0.12f, hb.startZ, hb.endX, hb.endY + skH * 0.04f, hb.endZ, skH * 0.62f, skH * 0.72f, skW * 0.78f, skH * 0.24f, ivoryBone, ivoryCortical)
            emitBoneSpindle(
                hb.startX + (hb.endX - hb.startX) * 0.10f, hb.startY - skH * 0.32f, hb.startZ + (hb.endZ - hb.startZ) * 0.10f,
                hb.endX - (hb.endX - hb.startX) * 0.06f, hb.endY - skH * 0.18f, hb.endZ - (hb.endZ - hb.startZ) * 0.06f,
                skH * 0.24f, skH * 0.28f, skW * 0.48f, skH * 0.14f, ivoryCortical, ivoryCortical,
            )
            val oxMid = hb.startX * 0.56f + hb.endX * 0.44f
            val oyMid = hb.startY * 0.56f + hb.endY * 0.44f + skH * 0.14f
            val ozMid = hb.startZ * 0.56f + hb.endZ * 0.44f
            val orbR = skH * 0.28f
            for (side in intArrayOf(-1, 1)) {
                val ex = oxMid + rightX * (side * skW * 0.74f)
                val ez = ozMid + rightZ * (side * skW * 0.74f)
                emitQuad(
                    ex - fwdX * orbR, oyMid - orbR, ez - fwdZ * orbR,
                    ex + fwdX * orbR, oyMid - orbR, ez + fwdZ * orbR,
                    ex + fwdX * orbR, oyMid + orbR, ez + fwdZ * orbR,
                    ex - fwdX * orbR, oyMid + orbR, ez - fwdZ * orbR,
                    orbitDark,
                )
            }
        }
    }

    @Synchronized
    fun emitBoneBoundMusculatureTrianglesWorld(
        ag: AnimalStructuralGraph,
        triSink: (
            ax: Float, ay: Float, az: Float,
            bx: Float, by: Float, bz: Float,
            cx: Float, cy: Float, cz: Float,
            argb: Int,
        ) -> Unit,
    ) {
        val nb = ag.bones.size
        if (nb == 0) return
        val fwdX = cos(ag.headingRad)
        val fwdZ = sin(ag.headingRad)
        val rightX = -fwdZ
        val rightZ = fwdX
        val tendCol = 0xFFEDE8DC.toInt()
        val deepMuscleBase = 0xFF8E2430.toInt()

        fun muscleCrimsonForAct(act01: Float): Int {
            val a = act01.coerceIn(0f, 1f)
            val r = (146 + (98 * a).toInt()).coerceIn(0, 255)
            val g = (34 + (38 * a).toInt()).coerceIn(0, 255)
            val b = (42 - (12 * a).toInt()).coerceIn(0, 255)
            return Color.argb(255, r, g, b)
        }

        fun emitSpindle(
            ox: Float, oy: Float, oz: Float,
            ix: Float, iy: Float, iz: Float,
            latRefX: Float, latRefY: Float, latRefZ: Float,
            rStart: Float, rBellyDorsal: Float, rBellyLateral: Float, rEnd: Float,
            tendonStartFrac: Float, tendonEndFrac: Float,
            bellyArgb: Int, tendonArgb: Int,
        ) {
            val dx = ix - ox
            val dy = iy - oy
            val dz = iz - oz
            val len = sqrt(dx * dx + dy * dy + dz * dz)
            if (len < 0.008f) return
            val tx = dx / len
            val ty = dy / len
            val tz = dz / len

            // Orthonormal lateral & dorsal vectors bound strictly to this bone/muscle axis!
            val dotLat = tx * latRefX + ty * latRefY + tz * latRefZ
            var lx = latRefX - tx * dotLat
            var ly = latRefY - ty * dotLat
            var lz = latRefZ - tz * dotLat
            var lNorm = sqrt(lx * lx + ly * ly + lz * lz)
            if (lNorm < 1.0e-3f) {
                lx = rightX; ly = 0f; lz = rightZ
                lNorm = sqrt(lx * lx + lz * lz).coerceAtLeast(1.0e-4f)
            }
            lx /= lNorm; ly /= lNorm; lz /= lNorm

            var nx = ly * tz - lz * ty
            var ny = lz * tx - lx * tz
            var nz = lx * ty - ly * tx
            val nNorm = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1.0e-4f)
            nx /= nNorm; ny /= nNorm; nz /= nNorm

            val stations = floatArrayOf(0.0f, tendonStartFrac.coerceIn(0.08f, 0.28f), 0.46f, tendonEndFrac.coerceIn(0.62f, 0.90f), 1.0f)
            val radD = floatArrayOf(rStart, rBellyDorsal * 0.72f, rBellyDorsal, rBellyDorsal * 0.68f, rEnd)
            val radL = floatArrayOf(rStart * 0.88f, rBellyLateral * 0.72f, rBellyLateral, rBellyLateral * 0.68f, rEnd * 0.88f)
            val cols = intArrayOf(tendonArgb, bellyArgb, bellyArgb, bellyArgb, tendonArgb)

            val sides = 6
            for (st in 0 until 4) {
                val u0 = stations[st]
                val u1 = stations[st + 1]
                val c0x = ox + dx * u0; val c0y = oy + dy * u0; val c0z = oz + dz * u0
                val c1x = ox + dx * u1; val c1y = oy + dy * u1; val c1z = oz + dz * u1
                val rd0 = radD[st]; val rl0 = radL[st]
                val rd1 = radD[st + 1]; val rl1 = radL[st + 1]
                val ringCol = if (st == 0 || st == 3) cols[st] else bellyArgb

                for (s in 0 until sides) {
                    val a0 = s * (2.0f * Math.PI.toFloat() / sides.toFloat())
                    val a1 = (s + 1) * (2.0f * Math.PI.toFloat() / sides.toFloat())
                    val ca0 = cos(a0); val sa0 = sin(a0)
                    val ca1 = cos(a1); val sa1 = sin(a1)

                    val p00x = c0x + nx * (ca0 * rd0) + lx * (sa0 * rl0)
                    val p00y = c0y + ny * (ca0 * rd0) + ly * (sa0 * rl0)
                    val p00z = c0z + nz * (ca0 * rd0) + lz * (sa0 * rl0)

                    val p01x = c0x + nx * (ca1 * rd0) + lx * (sa1 * rl0)
                    val p01y = c0y + ny * (ca1 * rd0) + ly * (sa1 * rl0)
                    val p01z = c0z + nz * (ca1 * rd0) + lz * (sa1 * rl0)

                    val p11x = c1x + nx * (ca1 * rd1) + lx * (sa1 * rl1)
                    val p11y = c1y + ny * (ca1 * rd1) + ly * (sa1 * rl1)
                    val p11z = c1z + nz * (ca1 * rd1) + lz * (sa1 * rl1)

                    val p10x = c1x + nx * (ca0 * rd1) + lx * (sa0 * rl1)
                    val p10y = c1y + ny * (ca0 * rd1) + ly * (sa0 * rl1)
                    val p10z = c1z + nz * (ca0 * rd1) + lz * (sa0 * rl1)

                    triSink(p00x, p00y, p00z, p10x, p10y, p10z, p11x, p11y, p11z, ringCol)
                    triSink(p00x, p00y, p00z, p11x, p11y, p11z, p01x, p01y, p01z, ringCol)
                }
            }
        }

        // Helper: compute bone-local sagittal normal (in the joint flexion plane) & bone-local lateral axis
        fun computeBoneFrame(b: BoneNode, outSagAndLat6: FloatArray) {
            val dx = b.endX - b.startX
            val dy = b.endY - b.startY
            val dz = b.endZ - b.startZ
            val bLen = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1.0e-4f)
            val tx = dx / bLen; val ty = dy / bLen; val tz = dz / bLen

            // Use parent bone axis if available to lock muscle plane to actual joint hinge plane!
            val pBone = if (b.parentBoneId in 0 until nb) ag.bones[b.parentBoneId] else null
            var lx = rightX; var ly = 0f; var lz = rightZ
            if (pBone != null && b.limbGroupIndex >= 0) {
                val pdx = pBone.endX - pBone.startX
                val pdy = pBone.endY - pBone.startY
                val pdz = pBone.endZ - pBone.startZ
                val pLen = sqrt(pdx * pdx + pdy * pdy + pdz * pdz).coerceAtLeast(1.0e-4f)
                val ptx = pdx / pLen; val pty = pdy / pLen; val ptz = pdz / pLen
                // Hinge axis = parentAxis x childAxis (stabilized toward animal right/left so knee/elbow flip never occurs)
                var hx = pty * tz - ptz * ty
                var hy = ptz * tx - ptx * tz
                var hz = ptx * ty - pty * tx
                val hLen = sqrt(hx * hx + hy * hy + hz * hz)
                if (hLen > 0.14f) {
                    hx /= hLen; hy /= hLen; hz /= hLen
                    if (hx * rightX + hz * rightZ < 0f) {
                        hx = -hx; hy = -hy; hz = -hz
                    }
                    lx = hx * 0.72f + rightX * 0.28f
                    ly = hy * 0.72f
                    lz = hz * 0.72f + rightZ * 0.28f
                }
            }
            val dotL = lx * tx + ly * ty + lz * tz
            lx -= tx * dotL; ly -= ty * dotL; lz -= tz * dotL
            val lNorm = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(1.0e-4f)
            lx /= lNorm; ly /= lNorm; lz /= lNorm

            // Sagittal normal in bone flexion plane = lateral x boneTangent
            var sx = ly * tz - lz * ty
            var sy = lz * tx - lx * tz
            var sz = lx * ty - ly * tx
            val sNorm = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1.0e-4f)
            sx /= sNorm; sy /= sNorm; sz /= sNorm

            outSagAndLat6[0] = sx; outSagAndLat6[1] = sy; outSagAndLat6[2] = sz
            outSagAndLat6[3] = lx; outSagAndLat6[4] = ly; outSagAndLat6[5] = lz
        }

        val frameA = FloatArray(6)
        val frameB = FloatArray(6)

        // 1. Bone-Wrapped Deep Epaxial, Stylopod & Zeugopod Muscle Sleeves (strictly co-moving with each bone!)
        for (i in 0 until nb) {
            val b = ag.bones[i]
            computeBoneFrame(b, frameA)
            var localAct = 0.16f
            for (act in ag.actuators) {
                if (act.origins.any { it.boneId == b.id } || act.insertions.any { it.boneId == b.id }) {
                    localAct = max(localAct, act.activation)
                }
            }
            val curLen = sqrt((b.endX - b.startX) * (b.endX - b.startX) + (b.endY - b.startY) * (b.endY - b.startY) + (b.endZ - b.startZ) * (b.endZ - b.startZ)).coerceAtLeast(0.01f)
            val restRatio = (b.lengthM.coerceAtLeast(0.015f) / curLen).coerceIn(0.78f, 1.32f)
            val swell = (1.0f + 0.34f * localAct.coerceIn(0f, 1f)) * sqrt(restRatio)
            val isDistalCannonOrPaw = b.isGroundContactTip && b.limbGroupIndex in 0..3
            val isMidZeugopod = !b.isGroundContactTip && b.limbGroupIndex in 0..3 && b.parentBoneId >= 5
            val rDorsal = when {
                isDistalCannonOrPaw -> b.radiusM * 0.44f
                isMidZeugopod -> b.radiusM * 0.96f * swell
                b.limbGroupIndex in 0..3 -> b.radiusM * 1.28f * swell
                b.limbGroupIndex in 4..5 -> b.radiusM * 0.90f * swell
                else -> b.radiusM * 0.96f * swell
            }.coerceAtLeast(0.008f)
            val rLat = rDorsal * (if (b.limbGroupIndex < 0) 0.88f else 0.78f)
            val tEnd = when {
                isDistalCannonOrPaw -> 0.34f
                isMidZeugopod -> 0.64f
                else -> 0.86f
            }
            emitSpindle(
                ox = b.startX, oy = b.startY, oz = b.startZ,
                ix = b.endX, iy = b.endY, iz = b.endZ,
                latRefX = frameA[3], latRefY = frameA[4], latRefZ = frameA[5],
                rStart = rDorsal * 0.44f,
                rBellyDorsal = rDorsal,
                rBellyLateral = rLat,
                rEnd = rDorsal * (if (isDistalCannonOrPaw) 0.34f else 0.40f),
                tendonStartFrac = 0.12f,
                tendonEndFrac = tEnd,
                bellyArgb = if (isDistalCannonOrPaw) tendCol else muscleCrimsonForAct(localAct),
                tendonArgb = tendCol,
            )
        }

        // 2. Joint-Spanning Agonist/Antagonist Muscle Bellies Bound Directly to Origin & Insertion Bone Frames!
        val isBilateralBody = ag.species.coatType != CoatMorphologyType.ECTOTHERM_SCALES && nb >= 7
        for (act in ag.actuators) {
            val orig = act.origins.firstOrNull() ?: continue
            val oBone = ag.bones.getOrNull(orig.boneId) ?: continue
            computeBoneFrame(oBone, frameA)
            val u0 = orig.normalizedAlongBone.coerceIn(0.06f, 0.94f)
            val baseOx = oBone.startX + (oBone.endX - oBone.startX) * u0
            val baseOy = oBone.startY + (oBone.endY - oBone.startY) * u0
            val baseOz = oBone.startZ + (oBone.endZ - oBone.startZ) * u0

            val limbSide = when (oBone.limbGroupIndex) {
                0, 2, 4 -> -1
                1, 3, 5 -> 1
                else -> 0
            }
            val sideMode = when {
                limbSide != 0 -> limbSide
                act.name.contains("left") || act.name.contains("sinistral") -> -1
                act.name.contains("right") || act.name.contains("dextral") -> 1
                else -> 0
            }
            val sides = if (sideMode == 0 && isBilateralBody) intArrayOf(-1, 1) else intArrayOf(sideMode)
            val mCol = muscleCrimsonForAct(act.activation)

            for (ins in act.insertions) {
                val iBone = ag.bones.getOrNull(ins.boneId) ?: continue
                computeBoneFrame(iBone, frameB)
                val u1 = ins.normalizedAlongBone.coerceIn(0.06f, 0.94f)
                val baseIx = iBone.startX + (iBone.endX - iBone.startX) * u1
                val baseIy = iBone.startY + (iBone.endY - iBone.startY) * u1
                val baseIz = iBone.startZ + (iBone.endZ - iBone.startZ) * u1

                val spanDist = sqrt(
                    (baseIx - baseOx) * (baseIx - baseOx) +
                        (baseIy - baseOy) * (baseIy - baseOy) +
                        (baseIz - baseOz) * (baseIz - baseOz)
                ).coerceAtLeast(0.015f)
                val nomSpan = (oBone.lengthM * (1f - u0) + iBone.lengthM * u1).coerceAtLeast(0.02f)
                val isoBulge = sqrt((nomSpan / spanDist).coerceIn(0.72f, 1.45f))
                val swell = (1.0f + 0.38f * act.activation.coerceIn(0f, 1f)) * isoBulge

                // Bind origin offset strictly to oBone's local sagittal flexion normal & lateral vector!
                val armOrigM = (oBone.radiusM * 0.78f + abs(orig.momentArmM) * 0.35f).coerceIn(0.008f, 0.072f) * act.actionSign
                val armInsM = (iBone.radiusM * 0.62f + abs(ins.momentArmM) * 0.28f).coerceIn(0.006f, 0.052f) * act.actionSign

                for (latS in sides) {
                    val latOrigM = latS * (oBone.radiusM * 0.48f).coerceIn(0.006f, 0.065f)
                    val latInsM = latS * (iBone.radiusM * 0.40f).coerceIn(0.005f, 0.052f)

                    val ox = baseOx + frameA[0] * armOrigM + frameA[3] * latOrigM
                    val oy = baseOy + frameA[1] * armOrigM + frameA[4] * latOrigM
                    val oz = baseOz + frameA[2] * armOrigM + frameA[5] * latOrigM

                    val ix = baseIx + frameB[0] * armInsM + frameB[3] * latInsM
                    val iy = baseIy + frameB[1] * armInsM + frameB[4] * latInsM
                    val iz = baseIz + frameB[2] * armInsM + frameB[5] * latInsM

                    val bellyR = ((oBone.radiusM * 0.56f + abs(orig.momentArmM) * 0.34f) * swell).coerceIn(0.008f, 0.068f)
                    val bellyCol = if (act.actionSign >= 0f) {
                        mCol
                    } else {
                        GrovePiTessellationMath.scaleColorRgb(deepMuscleBase, 0.92f + 0.26f * act.activation, 255)
                    }
                    emitSpindle(
                        ox = ox, oy = oy, oz = oz,
                        ix = ix, iy = iy, iz = iz,
                        latRefX = 0.5f * (frameA[3] + frameB[3]),
                        latRefY = 0.5f * (frameA[4] + frameB[4]),
                        latRefZ = 0.5f * (frameA[5] + frameB[5]),
                        rStart = bellyR * 0.32f,
                        rBellyDorsal = bellyR,
                        rBellyLateral = bellyR * 0.78f,
                        rEnd = bellyR * 0.25f,
                        tendonStartFrac = 0.14f,
                        tendonEndFrac = 0.74f,
                        bellyArgb = bellyCol,
                        tendonArgb = tendCol,
                    )
                }
            }
        }
    }

    fun draw3dSculptedAnatomicalMusculatureWorld(
        canvas: Canvas,
        ag: AnimalStructuralGraph,
        sunDirX: Float,
        sunDirY: Float,
        sunDirZ: Float,
        envAlpha: Int,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val pA = FloatArray(4)
        val pB = FloatArray(4)
        val pC = FloatArray(4)
        GrovePiTessellationMath.beginTriangleBatch()

        emitBoneBoundMusculatureTrianglesWorld(ag) { ax, ay, az, bx, by, bz, cx, cy, cz, baseCol ->
            projector(ax, ay, az, pA)
            projector(bx, by, bz, pB)
            projector(cx, cy, cz, pC)
            if (pA[3] > 0.08f && pB[3] > 0.08f && pC[3] > 0.08f) {
                val e1x = bx - ax; val e1y = by - ay; val e1z = bz - az
                val e2x = cx - ax; val e2y = cy - ay; val e2z = cz - az
                var nx = e1y * e2z - e1z * e2y
                var ny = e1z * e2x - e1x * e2z
                var nz = e1x * e2y - e1y * e2x
                val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1.0e-5f)
                nx /= nl; ny /= nl; nz /= nl
                val ndotl = abs(nx * sunDirX + ny * sunDirY.coerceAtLeast(0.15f) + nz * sunDirZ)
                val shade = (0.58f + 0.48f * ndotl).coerceIn(0.48f, 1.16f)
                val shadedCol = GrovePiTessellationMath.scaleColorRgb(baseCol, shade, envAlpha)
                val depthAvg = (pA[3] + pB[3] + pC[3]) / 3.0f
                GrovePiTessellationMath.pushDepthSortedTriangle(
                    pA[0], pA[1], shadedCol,
                    pB[0], pB[1], shadedCol,
                    pC[0], pC[1], shadedCol,
                    depthAvg,
                )
            }
        }

        GrovePiTessellationMath.flushDepthSortedTriangleBatch(
            canvas = canvas,
            fillPaint = fillPaint,
            drawWireEdges = false,
            wireColor = 0,
            wireWidthPx = 0f,
            linePaint = linePaint,
        )
    }
}
