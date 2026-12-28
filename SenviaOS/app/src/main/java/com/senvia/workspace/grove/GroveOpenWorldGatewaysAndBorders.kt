package com.senvia.workspace.grove

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Connected 9-biome open-world perimeter geometry shared by Software 3D+ and OpenGL ES:
 * - Out-of-bounds terrain skirt aprons blending seamlessly into neighboring biomes
 * - Proportional low rock faces / stepped strata ledges framing non-gateway edges (0.65m .. 2.35m)
 * - Walkable cardinal overgrowth tunnel gateways (4.6m wide x 3.8m long x 2.95m crown arch)
 *   keeping the night sky and Milky Way completely unobstructed.
 */
object GroveOpenWorldGatewaysAndBorders {
    const val GATEWAY_HALF_WIDTH_M = 2.30f
    const val GATEWAY_LENGTH_M = 3.80f
    const val GATEWAY_CROWN_HEIGHT_M = 2.95f
    const val SKIRT_DEPTH_M = 14.0f
    const val EDGE_ROCK_SLOTS = 16

    // Cardinal direction deltas: 0=North, 1=East, 2=South, 3=West
    val DIR_DX = intArrayOf(0, 1, 0, -1)
    val DIR_DZ = intArrayOf(-1, 0, 1, 0)

    private val pA = FloatArray(4)
    private val pB = FloatArray(4)
    private val pC = FloatArray(4)
    private val pD = FloatArray(4)
    private val pE = FloatArray(4)
    private val polyPath = Path()
    private val rockXZ = FloatArray(2)
    private val gateXZ = FloatArray(2)

    fun isGatewayActive(biome: GroveBiomeEnvironment, dirIdx: Int): Boolean {
        // Reserve the southern shoreline of the Salish Coastal Estuary for the boat pier.
        return !(dirIdx == 2 && biome == GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW)
    }

    fun gatewayCenterXZ(dirIdx: Int, extX: Float, extZ: Float, outXZ: FloatArray) {
        when (dirIdx) {
            0 -> { outXZ[0] = extX * 0.50f; outXZ[1] = 0.0f }
            1 -> { outXZ[0] = extX; outXZ[1] = extZ * 0.50f }
            2 -> { outXZ[0] = extX * 0.50f; outXZ[1] = extZ }
            else -> { outXZ[0] = 0.0f; outXZ[1] = extZ * 0.50f }
        }
    }

    fun edgeRockClusterCoords(slot: Int, extX: Float, extZ: Float, seed: Int, outXZ: FloatArray): Boolean {
        val side = slot and 3
        val idxOnSide = slot / 4 // 0..3 -> 2 on each side of the cardinal gateway
        val frac = when (idxOnSide) {
            0 -> 0.14f
            1 -> 0.30f
            2 -> 0.70f
            else -> 0.86f
        }
        val j = (((slot * 53 + seed) % 100) / 100f - 0.5f) * 0.08f
        val inset = 0.35f + (((slot * 19 + seed) % 100) / 100f) * 1.15f
        val wx = when (side) {
            0, 1 -> ((frac + j) * extX).coerceIn(1.2f, extX - 1.2f)
            2 -> inset
            else -> extX - inset
        }
        val wz = when (side) {
            0 -> inset
            1 -> extZ - inset
            else -> ((frac + j) * extZ).coerceIn(1.2f, extZ - 1.2f)
        }
        // Keep a wide clearance around the cardinal overgrowth tunnel approaches
        if ((abs(wx - extX * 0.5f) < GATEWAY_HALF_WIDTH_M + 1.6f && (wz < 4.5f || wz > extZ - 4.5f)) ||
            (abs(wz - extZ * 0.5f) < GATEWAY_HALF_WIDTH_M + 1.6f && (wx < 4.5f || wx > extX - 4.5f))
        ) {
            return false
        }
        outXZ[0] = wx
        outXZ[1] = wz
        return true
    }

    fun neighborLabel(dirIdx: Int): String {
        val nbr = SenviaNoaaBiomeAndWorldManager.neighborBiomeForEdge(DIR_DX[dirIdx], DIR_DZ[dirIdx])
        val shortName = nbr.localeName.substringBefore(",").substringBefore("/").trim()
        return "→ $shortName"
    }

    private fun shadeRgb(rgb: Int, mul: Float, alpha: Int = 255): Int {
        val r = (((rgb ushr 16) and 0xFF) * mul).toInt().coerceIn(0, 255)
        val g = (((rgb ushr 8) and 0xFF) * mul).toInt().coerceIn(0, 255)
        val b = ((rgb and 0xFF) * mul).toInt().coerceIn(0, 255)
        return Color.argb(alpha.coerceIn(0, 255), r, g, b)
    }

    private fun mixRgb(a: Int, b: Int, tRaw: Float): Int {
        val t = tRaw.coerceIn(0f, 1f)
        val ar = (a ushr 16) and 0xFF; val ag = (a ushr 8) and 0xFF; val ab = a and 0xFF
        val br = (b ushr 16) and 0xFF; val bg = (b ushr 8) and 0xFF; val bb = b and 0xFF
        return Color.rgb(
            (ar + (br - ar) * t).toInt().coerceIn(0, 255),
            (ag + (bg - ag) * t).toInt().coerceIn(0, 255),
            (ab + (bb - ab) * t).toInt().coerceIn(0, 255),
        )
    }

    private fun rockColorForBiome(b: GroveBiomeEnvironment): Int = when (b) {
        GroveBiomeEnvironment.RED_ROCK_CANYON_MESA -> 0xA65236
        GroveBiomeEnvironment.SONORAN_ARID_DESERT -> 0x9C7A56
        GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD -> 0x677582
        GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER -> 0x636E73
        GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE -> 0x5B665A
        GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW -> 0x616B68
        GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU -> 0x4E5B4C
        GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID -> 0x526149
        GroveBiomeEnvironment.AFRICAN_ACACIA_SAVANNA -> 0x9C7845
        GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST -> 0x3D5B42
        GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE -> 0x6D635B
        GroveBiomeEnvironment.NILE_GIZA_LIMESTONE_PLATEAU -> 0xC9A875
        GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE -> 0xB69D7A
        GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND -> 0xB9B8B0
        GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS -> 0x8F968A
        GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY -> 0x837B70
        GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY -> 0x6E786E
        GroveBiomeEnvironment.PNW_SANCTUARY_FOREST -> 0x4F5E56
    }

    /**
     * Draws seamless out-of-bounds ground skirts outside all 4 edges in Software 3D+ so the active
     * biome blends softly into neighboring biomes instead of ending in a floating square cut.
     */
    fun drawTerrainSkirtsSw(
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        cameraMode: GroveCameraMode,
        projector: (Float, Float, Float, FloatArray) -> Unit,
        fillPaint: Paint,
    ) {
        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) return
        val reg = sim.fieldRegistry
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val isDay = sim.solarTracker.sunAboveHorizon
        val lightMul = if (isDay) 0.78f else 0.34f
        val activeRgb = SenviaNoaaBiomeAndWorldManager.biomeFloorTintRgb(SenviaNoaaBiomeAndWorldManager.activeBiome)
        val segs = 6
        fillPaint.shader = null
        fillPaint.style = Paint.Style.FILL

        for (dir in 0 until 4) {
            val dx = DIR_DX[dir]; val dz = DIR_DZ[dir]
            val nbr = SenviaNoaaBiomeAndWorldManager.neighborBiomeForEdge(dx, dz)
            val nbrRgb = SenviaNoaaBiomeAndWorldManager.biomeFloorTintRgb(nbr)
            val skirtCol = shadeRgb(mixRgb(activeRgb, nbrRgb, 0.72f), lightMul, 240)
            for (s in 0 until segs) {
                val u0 = s.toFloat() / segs.toFloat()
                val u1 = (s + 1).toFloat() / segs.toFloat()
                val x0: Float; val z0: Float; val x1: Float; val z1: Float
                val ox0: Float; val oz0: Float; val ox1: Float; val oz1: Float
                when (dir) {
                    0 -> { // North (-Z)
                        x0 = u0 * extX; x1 = u1 * extX; z0 = 0f; z1 = 0f
                        ox0 = x0 - 1.5f * (1f - u0); ox1 = x1 + 1.5f * u1; oz0 = -SKIRT_DEPTH_M; oz1 = -SKIRT_DEPTH_M
                    }
                    1 -> { // East (+X)
                        x0 = extX; x1 = extX; z0 = u0 * extZ; z1 = u1 * extZ
                        ox0 = extX + SKIRT_DEPTH_M; ox1 = extX + SKIRT_DEPTH_M; oz0 = z0 - 1.5f * (1f - u0); oz1 = z1 + 1.5f * u1
                    }
                    2 -> { // South (+Z)
                        x0 = u0 * extX; x1 = u1 * extX; z0 = extZ; z1 = extZ
                        ox0 = x0 - 1.5f * (1f - u0); ox1 = x1 + 1.5f * u1; oz0 = extZ + SKIRT_DEPTH_M; oz1 = extZ + SKIRT_DEPTH_M
                    }
                    else -> { // West (-X)
                        x0 = 0f; x1 = 0f; z0 = u0 * extZ; z1 = u1 * extZ
                        ox0 = -SKIRT_DEPTH_M; ox1 = -SKIRT_DEPTH_M; oz0 = z0 - 1.5f * (1f - u0); oz1 = z1 + 1.5f * u1
                    }
                }
                val y0 = reg.terrainHeightAt(x0.coerceIn(0.1f, extX - 0.1f), z0.coerceIn(0.1f, extZ - 0.1f)) - 0.04f
                val y1 = reg.terrainHeightAt(x1.coerceIn(0.1f, extX - 0.1f), z1.coerceIn(0.1f, extZ - 0.1f)) - 0.04f
                val farDrop = -0.35f + 0.35f * sin(s * 1.4f + dir * 2.1f)
                projector(x0, y0, z0, pA)
                projector(x1, y1, z1, pB)
                projector(ox1, y1 + farDrop, oz1, pC)
                projector(ox0, y0 + farDrop, oz0, pD)
                if (pA[3] <= 0.15f || pB[3] <= 0.15f || pC[3] <= 0.15f || pD[3] <= 0.15f) continue
                polyPath.reset()
                polyPath.moveTo(pA[0], pA[1])
                polyPath.lineTo(pB[0], pB[1])
                polyPath.lineTo(pC[0], pC[1])
                polyPath.lineTo(pD[0], pD[1])
                polyPath.close()
                fillPaint.color = StewardLanternLighting.illuminateArgb(skirtCol, (x0 + ox0) * 0.5f, y0, (z0 + oz0) * 0.5f, isDay)
                canvas.drawPath(polyPath, fillPaint)
            }
        }
    }

    /** Draws one proportional low rock strata face (0.65m .. 2.35m tall) framing the sector edge. */
    fun drawSingleEdgeRockFaceSw(
        slot: Int,
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        cameraMode: GroveCameraMode,
        d: Float,
        projector: (Float, Float, Float, FloatArray) -> Unit,
        fillPaint: Paint,
    ) {
        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) return
        val reg = sim.fieldRegistry
        val extX = reg.worldExtentX(); val extZ = reg.worldExtentZ()
        if (!edgeRockClusterCoords(slot, extX, extZ, SenviaNoaaBiomeAndWorldManager.sectorSeed, rockXZ)) return
        val wx = rockXZ[0]; val wz = rockXZ[1]
        if (reg.waterDepthAt(wx, wz) > 0.35f) return
        val gy = reg.terrainHeightAt(wx, wz)
        val jitter = ((slot * 31 + SenviaNoaaBiomeAndWorldManager.sectorSeed) % 100) / 100f
        val h = 0.65f + 1.70f * jitter // Strictly low horizon profile: 0.65m .. 2.35m
        val rx = 1.15f + 0.95f * (1f - jitter * 0.5f)
        val rz = 0.85f + 0.70f * jitter
        val isDay = sim.solarTracker.sunAboveHorizon
        val baseRgb = rockColorForBiome(SenviaNoaaBiomeAndWorldManager.activeBiome)
        val faceCol = StewardLanternLighting.illuminateArgb(
            SenviaNoaaBiomeAndWorldManager.ecotoneBlendColorArgb(shadeRgb(baseRgb, 0.86f), wx, wz, extX, extZ),
            wx, gy + h * 0.5f, wz, isDay,
        )
        val capCol = StewardLanternLighting.illuminateArgb(
            shadeRgb(mixRgb(baseRgb, 0x9BB09D, 0.25f), 1.08f),
            wx, gy + h, wz, isDay,
        )
        val side = slot and 3
        val alongX = (side == 0 || side == 1)
        val spanX = if (alongX) rx else rz
        val spanZ = if (alongX) rz else rx

        projector(wx - spanX, gy - 0.1f, wz, pA)
        projector(wx + spanX, gy - 0.1f, wz, pB)
        projector(wx + spanX * 0.66f, gy + h, wz + spanZ * 0.12f, pC)
        projector(wx - spanX * 0.62f, gy + h * 0.86f, wz - spanZ * 0.08f, pD)
        if (pA[3] <= 0.2f || pB[3] <= 0.2f || pC[3] <= 0.2f || pD[3] <= 0.2f) return
        if (max(pA[0], pB[0]) < -80f * d || min(pA[0], pB[0]) > canvas.width + 80f * d) return

        fillPaint.shader = null
        fillPaint.style = Paint.Style.FILL
        polyPath.reset()
        polyPath.moveTo(pA[0], pA[1]); polyPath.lineTo(pB[0], pB[1]); polyPath.lineTo(pC[0], pC[1]); polyPath.lineTo(pD[0], pD[1]); polyPath.close()
        fillPaint.color = faceCol
        canvas.drawPath(polyPath, fillPaint)

        // Slight top ledge / mossy strata cap
        projector(wx, gy + h * 1.02f, wz - spanZ * 0.25f, pE)
        if (pE[3] > 0.2f) {
            polyPath.reset()
            polyPath.moveTo(pD[0], pD[1]); polyPath.lineTo(pC[0], pC[1]); polyPath.lineTo(pE[0], pE[1]); polyPath.close()
            fillPaint.color = capCol
            canvas.drawPath(polyPath, fillPaint)
        }
    }

    /**
     * Draws one walkable cardinal overgrowth tunnel gateway (4.6m wide x 3.8m long x 2.95m crown arch)
     * with mossy stone/root abutments, 3 arched vine/bough ribs, continuation path tinted to the
     * neighboring biome, and a subtle trail-cairn sign when within 14m.
     */
    fun drawSingleOvergrowthGatewaySw(
        dirIdx: Int,
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        cameraMode: GroveCameraMode,
        d: Float,
        projector: (Float, Float, Float, FloatArray) -> Unit,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
        cleanViewMode: Boolean,
    ) {
        val active = SenviaNoaaBiomeAndWorldManager.activeBiome
        if (!isGatewayActive(active, dirIdx)) return
        val reg = sim.fieldRegistry
        val extX = reg.worldExtentX(); val extZ = reg.worldExtentZ()
        gatewayCenterXZ(dirIdx, extX, extZ, gateXZ)
        val gx = gateXZ[0]; val gz = gateXZ[1]
        val ox = DIR_DX[dirIdx].toFloat(); val oz = DIR_DZ[dirIdx].toFloat()
        val tx = -oz; val tz = ox // Tangent across gateway width
        val gy = reg.terrainHeightAt(gx.coerceIn(0.2f, extX - 0.2f), gz.coerceIn(0.2f, extZ - 0.2f))
        val isDay = sim.solarTracker.sunAboveHorizon
        val nbr = SenviaNoaaBiomeAndWorldManager.neighborBiomeForEdge(DIR_DX[dirIdx], DIR_DZ[dirIdx])
        val nbrFloor = SenviaNoaaBiomeAndWorldManager.biomeFloorTintRgb(nbr)
        val stoneCol = StewardLanternLighting.illuminateArgb(shadeRgb(rockColorForBiome(active), 0.78f), gx, gy + 1.0f, gz, isDay)
        val barkCol = StewardLanternLighting.illuminateArgb(if (isDay) 0xFF3E3024.toInt() else 0xFF231D19.toInt(), gx, gy + 2.2f, gz, isDay)
        val foliageCol = StewardLanternLighting.illuminateArgb(
            SenviaNoaaBiomeAndWorldManager.ecotoneBlendColorArgb(0xEE2B6135.toInt(), gx, gz, extX, extZ),
            gx, gy + 2.7f, gz, isDay,
        )

        // 1) Outward continuation trail into neighbor biome
        val trailW = GATEWAY_HALF_WIDTH_M * 0.72f
        projector(gx - tx * trailW - ox * 1.4f, gy + 0.03f, gz - tz * trailW - oz * 1.4f, pA)
        projector(gx + tx * trailW - ox * 1.4f, gy + 0.03f, gz + tz * trailW - oz * 1.4f, pB)
        projector(gx + tx * trailW + ox * (GATEWAY_LENGTH_M + 3.2f), gy - 0.02f, gz + tz * trailW + oz * (GATEWAY_LENGTH_M + 3.2f), pC)
        projector(gx - tx * trailW + ox * (GATEWAY_LENGTH_M + 3.2f), gy - 0.02f, gz - tz * trailW + oz * (GATEWAY_LENGTH_M + 3.2f), pD)
        if (pA[3] > 0.2f && pB[3] > 0.2f && pC[3] > 0.2f && pD[3] > 0.2f) {
            fillPaint.shader = null
            fillPaint.style = Paint.Style.FILL
            polyPath.reset()
            polyPath.moveTo(pA[0], pA[1]); polyPath.lineTo(pB[0], pB[1]); polyPath.lineTo(pC[0], pC[1]); polyPath.lineTo(pD[0], pD[1]); polyPath.close()
            fillPaint.color = StewardLanternLighting.illuminateArgb(shadeRgb(mixRgb(nbrFloor, 0x8A7C66, 0.35f), if (isDay) 0.90f else 0.42f, 224), gx, gy, gz, isDay)
            canvas.drawPath(polyPath, fillPaint)
        }
        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) return

        // 2) Three arched overgrowth ribs spanning the 3.8m tunnel depth (low 2.95m crown keeps Milky Way open!)
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND
        fillPaint.shader = null
        fillPaint.style = Paint.Style.FILL
        val archSteps = 8
        for (rib in 0 until 3) {
            val depthOff = -0.8f + rib * 1.75f
            val rcx = gx + ox * depthOff
            val rcz = gz + oz * depthOff

            // Twin mossy stone abutments at base of each rib
            for (side in intArrayOf(-1, 1)) {
                val ax = rcx + tx * (GATEWAY_HALF_WIDTH_M + 0.12f) * side
                val az = rcz + tz * (GATEWAY_HALF_WIDTH_M + 0.12f) * side
                projector(ax, gy, az, pA)
                projector(ax, gy + 1.05f, az, pB)
                if (pA[3] > 0.2f && pB[3] > 0.2f) {
                    val sc = pA[2].coerceIn(0.04f, 12f)
                    linePaint.color = stoneCol
                    linePaint.strokeWidth = max(2.2f * d, 0.62f * 32f * d * sc)
                    canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
                }
            }

            // Curved bough/vine arch + trailing foliage sprays
            var prevOk = false
            var prevX = 0f; var prevY = 0f
            for (step in 0..archSteps) {
                val th = PI.toFloat() * (step.toFloat() / archSteps.toFloat())
                val uLat = cos(th) * (GATEWAY_HALF_WIDTH_M + 0.08f)
                val uH = 0.85f + sin(th) * (GATEWAY_CROWN_HEIGHT_M - 0.85f)
                projector(rcx + tx * uLat, gy + uH, rcz + tz * uLat, pA)
                if (pA[3] <= 0.2f) { prevOk = false; continue }
                val sc = pA[2].coerceIn(0.04f, 12f)
                if (prevOk) {
                    linePaint.color = barkCol
                    linePaint.strokeWidth = max(1.6f * d, (0.20f - 0.06f * abs(cos(th))) * 32f * d * sc)
                    canvas.drawLine(prevX, prevY, pA[0], pA[1], linePaint)
                }
                if (step in 1 until archSteps) {
                    fillPaint.color = foliageCol
                    val rad = max(2.5f * d, (0.46f + 0.14f * ((step + rib) % 2)) * 32f * d * sc)
                    canvas.drawCircle(pA[0], pA[1], rad, fillPaint)
                    // Subtle hanging vine frond
                    if (((step + rib) and 1) == 0) {
                        val drop = 0.34f + 0.18f * (rib % 2)
                        projector(rcx + tx * uLat, gy + uH - drop, rcz + tz * uLat, pC)
                        if (pC[3] > 0.2f) {
                            linePaint.color = foliageCol
                            linePaint.strokeWidth = max(1.0f * d, 0.055f * 32f * d * sc)
                            canvas.drawLine(pA[0], pA[1], pC[0], pC[1], linePaint)
                        }
                    }
                }
                prevX = pA[0]; prevY = pA[1]; prevOk = true
            }
        }

        // 3) Subtle trail-cairn sign when Steward is within 14m (never shown in cleanViewMode)
        if (!cleanViewMode) {
            val st = sim.steward
            val distM = hypot(st.x - gx, st.z - gz)
            if (distM <= 14.0f) {
                projector(gx, gy + GATEWAY_CROWN_HEIGHT_M + 0.42f, gz, pA)
                if (pA[3] > 0.3f && pA[0] > 16f * d && pA[0] < canvas.width - 16f * d) {
                    val alpha = (((14.0f - distM) / 6.0f).coerceIn(0f, 1f) * 210f).toInt()
                    if (alpha > 16) {
                        badgePaint.textAlign = Paint.Align.CENTER
                        badgePaint.textSize = 10.5f * d
                        badgePaint.color = Color.argb(alpha, 226, 238, 224)
                        canvas.drawText(neighborLabel(dirIdx), pA[0], pA[1], badgePaint)
                        badgePaint.textAlign = Paint.Align.LEFT
                    }
                }
            }
        }
    }

    /**
     * Emits the matching out-of-bounds terrain skirts, 16 proportional edge rock strata faces,
     * and walkable cardinal overgrowth tunnel gateways into the OpenGL ES vertex batch.
     */
    fun buildOpenWorldGl(
        reg: GroveFieldRegistry,
        isDay: Boolean,
        emitQuad: (Boolean, Float, Float, Float, Int, Float, Float, Float, Int, Float, Float, Float, Int, Float, Float, Float, Int) -> Unit,
        emitPrism: (Boolean, Float, Float, Float, Float, Float, Float, Float, Float, Int) -> Unit,
        emitBox: (Boolean, Float, Float, Float, Float, Float, Float, Int) -> Unit,
    ) {
        val extX = reg.worldExtentX(); val extZ = reg.worldExtentZ()
        val active = SenviaNoaaBiomeAndWorldManager.activeBiome
        val activeRgb = SenviaNoaaBiomeAndWorldManager.biomeFloorTintRgb(active)
        val lightMul = if (isDay) 0.78f else 0.34f

        // 1) Out-of-bounds terrain skirts
        val segs = 6
        for (dir in 0 until 4) {
            val dx = DIR_DX[dir]; val dz = DIR_DZ[dir]
            val nbr = SenviaNoaaBiomeAndWorldManager.neighborBiomeForEdge(dx, dz)
            val nbrRgb = SenviaNoaaBiomeAndWorldManager.biomeFloorTintRgb(nbr)
            val col = shadeRgb(mixRgb(activeRgb, nbrRgb, 0.72f), lightMul, 255)
            for (s in 0 until segs) {
                val u0 = s.toFloat() / segs.toFloat()
                val u1 = (s + 1).toFloat() / segs.toFloat()
                val x0: Float; val z0: Float; val x1: Float; val z1: Float
                val ox0: Float; val oz0: Float; val ox1: Float; val oz1: Float
                when (dir) {
                    0 -> { x0 = u0 * extX; x1 = u1 * extX; z0 = 0f; z1 = 0f; ox0 = x0; ox1 = x1; oz0 = -SKIRT_DEPTH_M; oz1 = -SKIRT_DEPTH_M }
                    1 -> { x0 = extX; x1 = extX; z0 = u0 * extZ; z1 = u1 * extZ; ox0 = extX + SKIRT_DEPTH_M; ox1 = extX + SKIRT_DEPTH_M; oz0 = z0; oz1 = z1 }
                    2 -> { x0 = u0 * extX; x1 = u1 * extX; z0 = extZ; z1 = extZ; ox0 = x0; ox1 = x1; oz0 = extZ + SKIRT_DEPTH_M; oz1 = extZ + SKIRT_DEPTH_M }
                    else -> { x0 = 0f; x1 = 0f; z0 = u0 * extZ; z1 = u1 * extZ; ox0 = -SKIRT_DEPTH_M; ox1 = -SKIRT_DEPTH_M; oz0 = z0; oz1 = z1 }
                }
                val y0 = reg.terrainHeightAt(x0.coerceIn(0.1f, extX - 0.1f), z0.coerceIn(0.1f, extZ - 0.1f)) - 0.04f
                val y1 = reg.terrainHeightAt(x1.coerceIn(0.1f, extX - 0.1f), z1.coerceIn(0.1f, extZ - 0.1f)) - 0.04f
                emitQuad(true, x0, y0, z0, col, x1, y1, z1, col, ox1, y1 - 0.25f, oz1, col, ox0, y0 - 0.25f, oz0, col)
            }
        }

        // 2) Proportional low rock faces framing outer edges (0.65m .. 2.35m)
        val rockBase = rockColorForBiome(active)
        for (slot in 0 until EDGE_ROCK_SLOTS) {
            if (!edgeRockClusterCoords(slot, extX, extZ, SenviaNoaaBiomeAndWorldManager.sectorSeed, rockXZ)) continue
            val wx = rockXZ[0]; val wz = rockXZ[1]
            if (reg.waterDepthAt(wx, wz) > 0.35f) continue
            val gy = reg.terrainHeightAt(wx, wz)
            val jitter = ((slot * 31 + SenviaNoaaBiomeAndWorldManager.sectorSeed) % 100) / 100f
            val h = 0.65f + 1.70f * jitter
            val alongX = (slot and 3) == 0 || (slot and 3) == 1
            val wX = if (alongX) 1.35f else 0.72f
            val wZ = if (alongX) 0.72f else 1.35f
            val rCol = SenviaNoaaBiomeAndWorldManager.ecotoneBlendColorArgb(shadeRgb(rockBase, 0.88f), wx, wz, extX, extZ)
            emitBox(true, wx, gy + h * 0.42f, wz, wX, h * 0.42f, wZ, rCol)
            emitBox(true, wx, gy + h * 0.84f, wz, wX * 0.72f, h * 0.18f, wZ * 0.72f, shadeRgb(rockBase, 1.04f))
        }

        // 3) Cardinal overgrowth tunnel gateways (4.6m wide x 3.8m long x 2.95m crown arch)
        val stoneCol = shadeRgb(rockBase, 0.78f)
        val barkCol = if (isDay) 0xFF423426.toInt() else 0xFF231D19.toInt()
        for (dir in 0 until 4) {
            if (!isGatewayActive(active, dir)) continue
            gatewayCenterXZ(dir, extX, extZ, gateXZ)
            val gx = gateXZ[0]; val gz = gateXZ[1]
            val ox = DIR_DX[dir].toFloat(); val oz = DIR_DZ[dir].toFloat()
            val tx = -oz; val tz = ox
            val gy = reg.terrainHeightAt(gx.coerceIn(0.2f, extX - 0.2f), gz.coerceIn(0.2f, extZ - 0.2f))
            val nbr = SenviaNoaaBiomeAndWorldManager.neighborBiomeForEdge(DIR_DX[dir], DIR_DZ[dir])
            val trailCol = shadeRgb(mixRgb(SenviaNoaaBiomeAndWorldManager.biomeFloorTintRgb(nbr), 0x8A7C66, 0.35f), if (isDay) 0.90f else 0.42f)
            val trailW = GATEWAY_HALF_WIDTH_M * 0.72f
            emitQuad(
                true,
                gx - tx * trailW - ox * 1.4f, gy + 0.03f, gz - tz * trailW - oz * 1.4f, trailCol,
                gx + tx * trailW - ox * 1.4f, gy + 0.03f, gz + tz * trailW - oz * 1.4f, trailCol,
                gx + tx * trailW + ox * (GATEWAY_LENGTH_M + 3.2f), gy - 0.01f, gz + tz * trailW + oz * (GATEWAY_LENGTH_M + 3.2f), trailCol,
                gx - tx * trailW + ox * (GATEWAY_LENGTH_M + 3.2f), gy - 0.01f, gz - tz * trailW + oz * (GATEWAY_LENGTH_M + 3.2f), trailCol,
            )
            val folCol = SenviaNoaaBiomeAndWorldManager.ecotoneBlendColorArgb(0xFF285F31.toInt(), gx, gz, extX, extZ)
            val archSegs = 6
            for (rib in 0 until 3) {
                val depthOff = -0.8f + rib * 1.75f
                val rcx = gx + ox * depthOff; val rcz = gz + oz * depthOff
                for (side in intArrayOf(-1, 1)) {
                    val ax = rcx + tx * (GATEWAY_HALF_WIDTH_M + 0.12f) * side
                    val az = rcz + tz * (GATEWAY_HALF_WIDTH_M + 0.12f) * side
                    emitPrism(true, ax, gy, az, ax, gy + 1.05f, az, 0.34f, 0.28f, stoneCol)
                }
                for (st in 0 until archSegs) {
                    val th0 = PI.toFloat() * (st.toFloat() / archSegs.toFloat())
                    val th1 = PI.toFloat() * ((st + 1).toFloat() / archSegs.toFloat())
                    val x0 = rcx + tx * cos(th0) * (GATEWAY_HALF_WIDTH_M + 0.08f)
                    val y0 = gy + 0.85f + sin(th0) * (GATEWAY_CROWN_HEIGHT_M - 0.85f)
                    val z0 = rcz + tz * cos(th0) * (GATEWAY_HALF_WIDTH_M + 0.08f)
                    val x1 = rcx + tx * cos(th1) * (GATEWAY_HALF_WIDTH_M + 0.08f)
                    val y1 = gy + 0.85f + sin(th1) * (GATEWAY_CROWN_HEIGHT_M - 0.85f)
                    val z1 = rcz + tz * cos(th1) * (GATEWAY_HALF_WIDTH_M + 0.08f)
                    emitPrism(true, x0, y0, z0, x1, y1, z1, 0.14f, 0.13f, barkCol)
                    if (st in 0 until archSegs) {
                        val mx = (x0 + x1) * 0.5f; val my = (y0 + y1) * 0.5f + 0.10f; val mz = (z0 + z1) * 0.5f
                        emitBox(true, mx, my, mz, 0.42f, 0.24f, 0.42f, folCol)
                    }
                }
            }
        }
    }
}
