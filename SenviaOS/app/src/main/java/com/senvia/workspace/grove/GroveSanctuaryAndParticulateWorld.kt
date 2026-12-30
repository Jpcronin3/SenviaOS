package com.senvia.workspace.grove
import kotlin.math.hypot

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LightingColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Botanical growth-habit archetypes governing distinct stem, crown, rosette, reed, and stolon morphologies.
 */
enum class PlantGrowthHabitArchetype(val botanicalLabel: String) {
    MONOPODIAL_HIGH_BOLE_PINE("Monopodial Whorled High-Bole Pine"),
    EXCURRENT_PYRAMIDAL_CONIFER("Excurrent Pyramidal Cedar/Fir Spire"),
    SYMPODIAL_BROAD_DECIDUOUS("Sympodial Bifurcating Broadleaf Crown"),
    PLAGIOTROPIC_ARCHING_UNDERSTORY("Plagiotropic Multi-Stem Vine-Maple Clump"),
    BASAL_ROSETTE_SWORD_FERN("Basal-Rosette Unrolling Frond Crown"),
    ORTHOTROPIC_RIPARIAN_REED("Orthotropic Clonal Cattail Reed"),
    STOLONIFEROUS_CREEPING_HERB("Stoloniferous Ground-Hugging Clover"),
}

class BasalRosetteSwordFern(
    val fernIndex: Int,
    val x: Float,
    val z: Float,
    val frondCount: Int,
    val frondLengthM: Float,
    val crownArchM: Float,
    val seedPhaseRad: Float,
)

class RiparianCattailCluster(
    val clusterIndex: Int,
    val x: Float,
    val z: Float,
    val culmCount: Int,
    val stalkHeightM: Float,
    val hasVelvetSpike: Boolean,
    val seedPhaseRad: Float,
)

/**
 * Logarithmic Plant Dispersion & Distinct Botanical Growth-Habit System:
 * Disperses woodland trees, understory shrubs, basal-rosette Sword-Ferns (`Polystichum munitum`),
 * and riparian Cattail Reeds (`Typha latifolia`) via logarithmic radial spirals:
 *   `r_k = r_clearing + c_disp * ln(1 + k / k_0)`
 * keeping the Architectural Sanctuary courtyard and Pond sightlines open and uncluttered while clustering
 * diverse plant growth habits naturally along moisture and light gradients.
 */
class LogarithmicFloraSystem {
    val swordFerns = ArrayList<BasalRosetteSwordFern>(28)
    val riparianCattails = ArrayList<RiparianCattailCluster>(24)

    private val pBase = FloatArray(4)
    private val pMid = FloatArray(4)
    private val pTip = FloatArray(4)
    private val frondPath = Path()

    companion object {
        fun logarithmicRadialMeters(index: Int, clearingRadiusM: Float, scaleM: Float, kneeK0: Float = 2.4f): Float {
            val k = max(0, index).toFloat()
            return clearingRadiusM + scaleM * ln(1.0f + k / kneeK0.coerceAtLeast(0.25f))
        }

        /**
         * Gently remaps seeded tree positions outward from the Sanctuary Courtyard (`sanctX, sanctZ`)
         * using a smooth logarithmic radial envelope `r_log = r_min + c * ln(1 + k / k_0)` so zero trees
         * crowd the walkable Sanctuary Pavilion or smother central clearing sightlines.
         */
        fun disperseTreeCoordLogarithmically(
            treeIdx: Int,
            rawX: Float,
            rawZ: Float,
            wx: Float,
            wz: Float,
            sanctX: Float,
            sanctZ: Float,
            pondX: Float,
            pondZ: Float,
            outXZ: FloatArray,
        ) {
            var tx = rawX
            var tz = rawZ
            val dxS = tx - sanctX
            val dzS = tz - sanctZ
            val distS = sqrt(dxS * dxS + dzS * dzS)
            val minSanctClearM = logarithmicRadialMeters(treeIdx % 9, clearingRadiusM = 4.25f, scaleM = 1.65f, kneeK0 = 2.2f)
            if (distS < minSanctClearM) {
                val ang = if (distS > 0.08f) atan2(dzS, dxS) else (treeIdx * GrovePiTessellationMath.GOLDEN_ANGLE_PI_F)
                tx = sanctX + cos(ang) * minSanctClearM
                tz = sanctZ + sin(ang) * minSanctClearM
            }
            // Keep open reflecting pond basin clear of submerged tree trunks while framing shoreline logarithmically
            val dxP = tx - pondX
            val dzP = tz - pondZ
            val distP = sqrt(dxP * dxP + dzP * dzP)
            val minPondShoreM = 3.15f + 0.55f * ln(1.0f + (treeIdx % 7).toFloat() * 0.6f)
            if (distP < minPondShoreM) {
                val angP = if (distP > 0.08f) atan2(dzP, dxP) else (treeIdx * 1.9f)
                tx = pondX + cos(angP) * minPondShoreM
                tz = pondZ + sin(angP) * minPondShoreM
            }
            outXZ[0] = tx.coerceIn(0.85f, wx - 0.85f)
            outXZ[1] = tz.coerceIn(0.85f, wz - 0.85f)
        }
    }

    fun seedLogarithmicFernsAndReeds(
        reg: GroveFieldRegistry,
        sanctuary: GroveSanctuaryArchitecture,
        trees: List<TreeEntity>,
    ) {
        swordFerns.clear()
        riparianCattails.clear()
        val wx = reg.worldExtentX()
        val wz = reg.worldExtentZ()
        val pondX = wx * 0.24f
        val pondZ = wz * 0.27f

        // 1) 24 Basal-Rosette Sword-Ferns (`Polystichum munitum`) dispersed logarithmically around woodland shade & Sanctuary perimeter
        for (k in 0 until 24) {
            val rLog = logarithmicRadialMeters(k, clearingRadiusM = 4.05f, scaleM = 3.25f, kneeK0 = 2.6f)
            val theta = k * GrovePiTessellationMath.GOLDEN_ANGLE_PI_F + 0.42f
            val fx = (sanctuary.centerX + cos(theta) * rLog).coerceIn(1.1f, wx - 1.1f)
            val fz = (sanctuary.centerZ + sin(theta) * rLog).coerceIn(1.1f, wz - 1.1f)
            if (reg.waterDepthAt(fx, fz) > 0.01f) continue
            if (sanctuary.isInsideWalkwayOrPlinth(fx, fz, marginM = 0.45f)) continue
            var trunkBlocked = false
            for (te in trees) {
                val dx = fx - te.baseX
                val dz = fz - te.baseZ
                if (dx * dx + dz * dz < 0.34f) {
                    trunkBlocked = true
                    break
                }
            }
            if (trunkBlocked) continue
            swordFerns.add(
                BasalRosetteSwordFern(
                    fernIndex = swordFerns.size,
                    x = fx,
                    z = fz,
                    frondCount = 7 + (k % 4),
                    frondLengthM = 0.46f + 0.18f * ((k * 5) % 7) / 6.0f,
                    crownArchM = 0.26f + 0.10f * ((k * 3) % 5) / 4.0f,
                    seedPhaseRad = k * 1.13f,
                )
            )
        }

        // 2) 20 Orthotropic Clonal Riparian Cattail Reed Clusters (`Typha latifolia`) dispersed logarithmically along the Pond littoral shelf
        for (k in 0 until 20) {
            val shoreOffset = 0.18f * ln(1.0f + k / 2.8f)
            val rShore = 2.45f + shoreOffset + 0.32f * sin(k * 1.7f)
            val theta = k * (GrovePiTessellationMath.TWO_PI_F / 20.0f) + 0.14f * sin(k * 2.3f)
            val rx = (pondX + cos(theta) * rShore * 1.12f).coerceIn(1.0f, wx - 1.0f)
            val rz = (pondZ + sin(theta) * rShore * 0.96f).coerceIn(1.0f, wz - 1.0f)
            val hw = reg.waterDepthAt(rx, rz)
            // Cattails thrive strictly in shallow littoral water or saturated shoreline mud (0.0 .. 0.22 m depth)
            if (hw > 0.24f || sanctuary.isInsideWalkwayOrPlinth(rx, rz, marginM = 0.55f)) continue
            riparianCattails.add(
                RiparianCattailCluster(
                    clusterIndex = riparianCattails.size,
                    x = rx,
                    z = rz,
                    culmCount = 5 + (k % 4),
                    stalkHeightM = 0.78f + 0.30f * ((k * 7) % 6) / 5.0f,
                    hasVelvetSpike = (k % 3 != 2),
                    seedPhaseRad = k * 0.87f,
                )
            )
        }
    }

    fun drawSingleSwordFernRosette(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        fern: BasalRosetteSwordFern,
        season: GroveSeason,
        simTimeSec: Float,
        fogAlpha: Int,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val baseY = reg.terrainHeightAt(fern.x, fern.z)
        projector(fern.x, baseY + 0.03f, fern.z, pBase)
        if (pBase[3] <= 0f) return
        val sc = pBase[2].coerceIn(0.08f, 8.0f)
        if (sc < 0.14f) return

        val gustUW = FloatArray(2)
        GroveStormWindAndRainEngine.sampleGustVectorAt(reg, fern.x, 0.35f, fern.z, simTimeSec, gustUW)
        val sway = 0.035f * sin(simTimeSec * 2.4f + fern.seedPhaseRad) + gustUW[0] * 0.038f
        val swayZ = 0.025f * cos(simTimeSec * 2.1f + fern.seedPhaseRad) + gustUW[1] * 0.038f
        val visAlpha = (232 - (fogAlpha * 0.5f).toInt()).coerceIn(90, 238)
        val rachisCol = when (season) {
            GroveSeason.SPRING_BUDBREAK -> Color.argb(visAlpha, 74, 168, 68)
            GroveSeason.SUMMER_CANOPY -> Color.argb(visAlpha, 46, 128, 54)
            GroveSeason.AUTUMN_ABSCISSION -> Color.argb(visAlpha, 78, 134, 52)
            GroveSeason.WINTER_DORMANCY -> Color.argb(visAlpha, 58, 98, 54)
        }
        val pinnaCol = when (season) {
            GroveSeason.SPRING_BUDBREAK -> Color.argb(visAlpha, 118, 204, 88)
            GroveSeason.SUMMER_CANOPY -> Color.argb(visAlpha, 72, 162, 74)
            GroveSeason.AUTUMN_ABSCISSION -> Color.argb(visAlpha, 118, 164, 66)
            GroveSeason.WINTER_DORMANCY -> Color.argb(visAlpha, 76, 118, 68)
        }

        fillPaint.shader = null
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND

        for (f in 0 until fern.frondCount) {
            val az = fern.seedPhaseRad + f * (GrovePiTessellationMath.TWO_PI_F / fern.frondCount.toFloat())
            val ca = cos(az)
            val sa = sin(az)
            val midX = fern.x + ca * fern.frondLengthM * 0.52f + sway
            val midZ = fern.z + sa * fern.frondLengthM * 0.52f + swayZ
            val gustFlatten = (hypot(sway, swayZ) * 0.35f).coerceAtMost(fern.crownArchM * 0.55f)
            val midY = baseY + fern.crownArchM - gustFlatten * 0.45f
            val tipX = fern.x + ca * fern.frondLengthM + sway * 1.75f
            val tipZ = fern.z + sa * fern.frondLengthM + swayZ * 1.75f
            val tipY = reg.terrainHeightAt(tipX, tipZ) + 0.07f

            projector(midX, midY, midZ, pMid)
            projector(tipX, tipY, tipZ, pTip)
            if (pMid[3] <= 0f || pTip[3] <= 0f) continue

            frondPath.reset()
            frondPath.moveTo(pBase[0], pBase[1])
            frondPath.quadTo(pMid[0], pMid[1], pTip[0], pTip[1])
            linePaint.color = rachisCol
            linePaint.strokeWidth = max(1.0f, 1.55f * d * sc.coerceAtMost(1.8f))
            canvas.drawPath(frondPath, linePaint)

            // Pinnate sword-fern leaflets along each arching frond when close enough to resolve
            val fernLod = GroveObjectProcessPipeline.classifyDistanceLod(pBase[3], 1.0f)
            if ((fernLod == GroveDistanceLodTier.NEAR_HERO || fernLod == GroveDistanceLodTier.MID_DETAIL) && sc >= 0.36f) {
                val dx = pTip[0] - pBase[0]
                val dy = pTip[1] - pBase[1]
                val lenPx = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
                val nx = -dy / lenPx
                val ny = dx / lenPx
                linePaint.color = pinnaCol
                linePaint.strokeWidth = max(0.8f, 1.05f * d * sc.coerceAtMost(1.6f))
                for (p in 1..4) {
                    val u = p / 5.0f
                    val iu = 1.0f - u
                    val bx = iu * iu * pBase[0] + 2f * iu * u * pMid[0] + u * u * pTip[0]
                    val by = iu * iu * pBase[1] + 2f * iu * u * pMid[1] + u * u * pTip[1]
                    val pinW = (1.05f - 0.65f * u) * 4.4f * d * sc.coerceAtMost(1.8f)
                    canvas.drawLine(bx - nx * pinW, by - ny * pinW, bx + nx * pinW, by + ny * pinW, linePaint)
                }
            }
        }
        // Dark brown basal fiddlehead crown rosette center
        fillPaint.color = Color.argb(visAlpha, 62, 44, 28)
        canvas.drawCircle(pBase[0], pBase[1], max(1.2f, 2.0f * d * sc.coerceAtMost(1.6f)), fillPaint)
        linePaint.strokeCap = Paint.Cap.BUTT
    }

    fun drawSingleRiparianCattailCluster(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        reed: RiparianCattailCluster,
        season: GroveSeason,
        simTimeSec: Float,
        fogAlpha: Int,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val baseY = reg.terrainHeightAt(reed.x, reed.z)
        projector(reed.x, baseY + 0.02f, reed.z, pBase)
        if (pBase[3] <= 0f) return
        val sc = pBase[2].coerceIn(0.08f, 8.0f)
        if (sc < 0.13f) return

        val visAlpha = (236 - (fogAlpha * 0.5f).toInt()).coerceIn(92, 242)
        val bladeCol = when (season) {
            GroveSeason.SPRING_BUDBREAK -> Color.argb(visAlpha, 86, 174, 88)
            GroveSeason.SUMMER_CANOPY -> Color.argb(visAlpha, 64, 148, 78)
            GroveSeason.AUTUMN_ABSCISSION -> Color.argb(visAlpha, 158, 146, 74)
            GroveSeason.WINTER_DORMANCY -> Color.argb(visAlpha, 142, 128, 86)
        }
        val reedGust = FloatArray(2)
        GroveStormWindAndRainEngine.sampleGustVectorAt(reg, reed.x, 0.65f, reed.z, simTimeSec, reedGust)
        val flutter = 0.045f + 0.075f * GroveStormWindAndRainEngine.stormIntensity01
        val breezeX = flutter * sin(simTimeSec * (2.1f + 2.8f * GroveStormWindAndRainEngine.stormIntensity01) + reed.seedPhaseRad) + reedGust[0] * 0.058f
        val breezeZ = (flutter * 0.7f) * cos(simTimeSec * 1.9f + reed.seedPhaseRad) + reedGust[1] * 0.058f

        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND
        fillPaint.shader = null

        for (c in 0 until reed.culmCount) {
            val offAng = reed.seedPhaseRad + c * 1.25f
            val ox = reed.x + cos(offAng) * 0.09f
            val oz = reed.z + sin(offAng) * 0.09f
            val hStalk = reed.stalkHeightM * (0.82f + 0.07f * (c % 3))
            projector(ox, baseY + 0.02f, oz, pMid)
            projector(ox + breezeX + cos(offAng) * 0.05f, baseY + hStalk, oz + breezeZ + sin(offAng) * 0.05f, pTip)
            if (pMid[3] <= 0f || pTip[3] <= 0f) continue

            linePaint.color = bladeCol
            linePaint.strokeWidth = max(1.0f, 1.45f * d * sc.coerceAtMost(1.8f))
            canvas.drawLine(pMid[0], pMid[1], pTip[0], pTip[1], linePaint)

            // Signature dark-mahogany cylindrical velvet cattail seed-head spike on central orthotropic culm!
            if (reed.hasVelvetSpike && c == 0) {
                val spkX0 = pMid[0] * 0.28f + pTip[0] * 0.72f
                val spkY0 = pMid[1] * 0.28f + pTip[1] * 0.72f
                val spkX1 = pMid[0] * 0.08f + pTip[0] * 0.92f
                val spkY1 = pMid[1] * 0.08f + pTip[1] * 0.92f
                linePaint.color = Color.argb(visAlpha, 78, 44, 28)
                linePaint.strokeWidth = max(2.2f, 3.6f * d * sc.coerceAtMost(1.9f))
                canvas.drawLine(spkX0, spkY0, spkX1, spkY1, linePaint)
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }
}

/**
 * Physical 3D Walkable Architectural Sanctuary Pavilion (`GroveSanctuaryArchitecture`):
 * Built in the sunlit central clearing of Sanctuary Grove (`(0.48 * wx, 0.52 * wz)`):
 * - 3D Triangulated Stepped Octagonal Granite & Basalt Plinth (`outerRadius = 3.35 m`, `innerFloorRadius = 2.68 m`,
 *   rising `+0.36 m` via 3 carved stone steps, with golden-cyan pi-geodesic mosaic floor tiles and 4 wide open cardinal staircases!).
 * - 8 Depth-Sorted Octagonal Columns (carved basalt plinth pedestals + fluted Western Redcedar timber shafts + corbelled capitals)
 *   placed at octagonal vertices `theta_k = (k + 0.5) * pi / 4` so N / S / E / W cardinal entrances are wide open for the Steward!
 * - Central Sacred Hearth Brazier & Astrolabe Altar (with 3D dancing fire tongues) + 4 Inscribed First-Principles Axiom Stelae.
 * - Overhead Vaulted Cedar Ring-Beam, 8 Radial Truss Ribs, Shingled Canopy Eaves & Open Starlight/Sunbeam Oculus Roof Dome.
 * - Basalt Stepping-Stone Garden Path connecting the Sanctuary West Staircase to the Reflecting Pond East Shore.
 */
/**
 * Authoritative Sanctuary Trail Network: defines the crushed-sandstone & flagstone footpaths
 * connecting the Central Sanctuary Pavilion, Salish Shore Pier Dock, Eastern Bamboo Forest Gateway
 * (`KYOTO_BAMBOO_GROVE`), Reflecting Pond, Stone Grove Library, Candle Shrine, and Kyoto Teahouse.
 * Zero per-query allocations; shared by both Software 3D+ and OpenGL ES 2.0 renderers plus wisp guiding.
 */
object GroveSanctuaryTrailNetwork {
    const val TRAIL_CORE_HALF_W: Float = 0.74f
    const val TRAIL_CURB_OUTER_W: Float = 0.96f
    const val TRAIL_EDGE_BLEND_W: Float = 1.18f

    private val pA = FloatArray(4)
    private val pB = FloatArray(4)
    private val pC = FloatArray(4)
    private val pD = FloatArray(4)
    private val pathBuf = Path()

    fun clearingCenterX(extX: Float): Float = extX * 0.48f
    fun clearingCenterZ(extZ: Float): Float = extZ * 0.52f
    fun ringRadiusM(): Float = GroveSanctuaryArchitecture.OUTER_PLINTH_RADIUS_M + 0.55f

    private fun segDist(px: Float, pz: Float, ax: Float, az: Float, bx: Float, bz: Float): Float {
        val abx = bx - ax
        val abz = bz - az
        val lenSq = abx * abx + abz * abz
        if (lenSq < 1e-6f) return hypot(px - ax, pz - az)
        val t = (((px - ax) * abx + (pz - az) * abz) / lenSq).coerceIn(0f, 1f)
        val cx = ax + t * abx
        val cz = az + t * abz
        return hypot(px - cx, pz - cz)
    }

    private fun curvedSegDist(
        px: Float,
        pz: Float,
        ax: Float,
        az: Float,
        bx: Float,
        bz: Float,
        bendX: Float,
        bendZ: Float,
        steps: Int = 5,
    ): Float {
        var best = 999f
        var prevX = ax
        var prevZ = az
        for (i in 1..steps) {
            val u = i.toFloat() / steps.toFloat()
            val arc = sin(u * PI.toFloat())
            val nx = ax + (bx - ax) * u + bendX * arc
            val nz = az + (bz - az) * u + bendZ * arc
            val d = segDist(px, pz, prevX, prevZ, nx, nz)
            if (d < best) best = d
            prevX = nx
            prevZ = nz
        }
        return best
    }

    fun distanceToTrailCenterM(
        wx: Float,
        wz: Float,
        extX: Float,
        extZ: Float,
        hasLibrary: Boolean = true,
        libX: Float = extX * 0.76f,
        libZ: Float = extZ * 0.26f,
        hasTeahouse: Boolean = false,
        teaX: Float = extX * 0.30f,
        teaZ: Float = extZ * 0.64f,
    ): Float {
        val cx = clearingCenterX(extX)
        val cz = clearingCenterZ(extZ)
        val rRing = ringRadiusM()
        var best = abs(hypot(wx - cx, wz - cz) - rRing)

        // Branch 0: Salish Dock Promenade (South Pavilion Stairs -> Salish Shore Pier)
        val dSouth = curvedSegDist(wx, wz, cx, cz + rRing, extX * 0.50f, extZ - 2.92f, 0.28f, 0f, 5)
        if (dSouth < best) best = dSouth

        // Branch 1: Bamboo Forest Trail (East Pavilion Stairs -> East Bamboo Forest Gateway)
        val dEast = curvedSegDist(wx, wz, cx + rRing, cz, extX - 0.80f, extZ * 0.50f, 0f, 0.42f, 6)
        if (dEast < best) best = dEast

        // Branch 2: Reflecting Pond & West Frontier Trail + Pond Overlook Spur
        val jx = extX * 0.32f
        val jz = extZ * 0.41f
        val dW1 = curvedSegDist(wx, wz, cx - rRing, cz, jx, jz, -0.18f, -0.18f, 4)
        if (dW1 < best) best = dW1
        val dW2 = curvedSegDist(wx, wz, jx, jz, 0.80f, extZ * 0.50f, 0f, 0.22f, 4)
        if (dW2 < best) best = dW2
        val dPond = segDist(wx, wz, jx, jz, extX * 0.31f, extZ * 0.34f)
        if (dPond < best) best = dPond

        // Branch 3: North Frontier Trail
        val dNorth = curvedSegDist(wx, wz, cx, cz - rRing, extX * 0.50f, 0.80f, -0.25f, 0f, 5)
        if (dNorth < best) best = dNorth

        // Branch 4: Stone Grove Library Walk
        if (hasLibrary) {
            val dLib = curvedSegDist(wx, wz, cx + rRing * 0.72f, cz - rRing * 0.68f, libX, libZ + 2.45f, 0.24f, -0.18f, 4)
            if (dLib < best) best = dLib
        }

        // Branch 5: Candle Shrine & Kyoto Bamboo Teahouse Walk
        val swX = cx - rRing * 0.65f
        val swZ = cz + rRing * 0.74f
        if (hasTeahouse) {
            val dTea1 = curvedSegDist(wx, wz, swX, swZ, teaX, teaZ + 2.25f, -0.18f, 0.14f, 4)
            if (dTea1 < best) best = dTea1
            val dTea2 = curvedSegDist(wx, wz, extX * 0.22f, extZ * 0.47f, teaX, teaZ + 2.25f, -0.22f, 0f, 4)
            if (dTea2 < best) best = dTea2
        }
        val dCandle = curvedSegDist(wx, wz, swX, swZ, extX * 0.24f, extZ * 0.76f, 0.22f, 0.18f, 4)
        if (dCandle < best) best = dCandle
        // Branch 6: SE Vernacular & World Heritage Plaza Trail Spur
        val dPlaza = curvedSegDist(wx, wz, cx + rRing * 0.70f, cz + rRing * 0.70f, extX * 0.68f, extZ * 0.70f + 4.8f, 0.25f, 0.18f, 4)
        if (dPlaza < best) best = dPlaza
        return best
    }

    fun trailSurfaceWeights(distM: Float): Float {
        return when {
            distM <= TRAIL_CORE_HALF_W -> 1.0f
            distM <= TRAIL_EDGE_BLEND_W -> {
                val u = 1.0f - ((distM - TRAIL_CORE_HALF_W) / (TRAIL_EDGE_BLEND_W - TRAIL_CORE_HALF_W)).coerceIn(0f, 1f)
                u * u * (3f - 2f * u)
            }
            else -> 0.0f
        }
    }

    private fun samplePoly5(
        s01: Float,
        x0: Float, z0: Float,
        x1: Float, z1: Float,
        x2: Float, z2: Float,
        x3: Float, z3: Float,
        x4: Float, z4: Float,
        outXZ: FloatArray,
    ) {
        val s = s01.coerceIn(0f, 1f) * 4.0f
        val seg = floor(s).toInt().coerceIn(0, 3)
        val u = (s - seg).coerceIn(0f, 1f)
        val ax = when (seg) { 0 -> x0; 1 -> x1; 2 -> x2; else -> x3 }
        val az = when (seg) { 0 -> z0; 1 -> z1; 2 -> z2; else -> z3 }
        val bx = when (seg) { 0 -> x1; 1 -> x2; 2 -> x3; else -> x4 }
        val bz = when (seg) { 0 -> z1; 1 -> z2; 2 -> z3; else -> z4 }
        outXZ[0] = ax + (bx - ax) * u
        outXZ[1] = az + (bz - az) * u
    }

    fun sampleBambooGuideTrail(
        s01: Float,
        isBambooBiome: Boolean,
        extX: Float,
        extZ: Float,
        teaX: Float,
        teaZ: Float,
        outXZ: FloatArray,
    ) {
        val cx = clearingCenterX(extX)
        val cz = clearingCenterZ(extZ)
        val rRing = ringRadiusM()
        if (!isBambooBiome) {
            val midEastX = 0.5f * (cx + rRing + extX - 1.25f)
            val midEastZ = 0.5f * (cz + extZ * 0.50f) + 0.42f
            samplePoly5(
                s01,
                extX * 0.50f, extZ * 0.72f,
                cx + 2.2f, cz + 2.8f,
                cx + rRing, cz,
                midEastX, midEastZ,
                extX - 1.25f, extZ * 0.50f,
                outXZ,
            )
        } else {
            samplePoly5(
                s01,
                1.35f, extZ * 0.50f,
                extX * 0.24f, extZ * 0.48f,
                teaX, teaZ + 2.35f,
                cx, cz + rRing,
                extX - 2.1f, extZ * 0.50f,
                outXZ,
            )
        }
    }

    fun projectOntoBambooGuideTrailS01(
        wx: Float,
        wz: Float,
        isBambooBiome: Boolean,
        extX: Float,
        extZ: Float,
        teaX: Float,
        teaZ: Float,
    ): Float {
        val tmp = FloatArray(2)
        var bestS = 0f
        var bestDist = 999f
        for (i in 0..24) {
            val s = i / 24.0f
            sampleBambooGuideTrail(s, isBambooBiome, extX, extZ, teaX, teaZ, tmp)
            val d = hypot(wx - tmp[0], wz - tmp[1])
            if (d < bestDist) {
                bestDist = d
                bestS = s
            }
        }
        return bestS
    }

    fun distanceToBambooGuideTrailM(
        wx: Float,
        wz: Float,
        isBambooBiome: Boolean,
        extX: Float,
        extZ: Float,
        teaX: Float,
        teaZ: Float,
    ): Float {
        val tmp = FloatArray(2)
        val s = projectOntoBambooGuideTrailS01(wx, wz, isBambooBiome, extX, extZ, teaX, teaZ)
        sampleBambooGuideTrail(s, isBambooBiome, extX, extZ, teaX, teaZ, tmp)
        return hypot(wx - tmp[0], wz - tmp[1])
    }

    fun visitAllTrailSegments(
        extX: Float,
        extZ: Float,
        hasLibrary: Boolean,
        libX: Float,
        libZ: Float,
        hasTeahouse: Boolean,
        teaX: Float,
        teaZ: Float,
        stoneSpacingM: Float,
        emitStone: (Float, Float, Float, Float, Boolean, Int) -> Unit,
    ) {
        val cx = clearingCenterX(extX)
        val cz = clearingCenterZ(extZ)
        val rRing = ringRadiusM()
        var idx = 0

        // Ring around Central Pavilion
        val ringSteps = max(12, ((2.0f * PI.toFloat() * rRing) / stoneSpacingM).roundToInt())
        for (k in 0 until ringSteps) {
            val a = k * (2.0f * PI.toFloat() / ringSteps.toFloat())
            val wx = cx + cos(a) * rRing
            val wz = cz + sin(a) * rRing
            emitStone(wx, wz, -sin(a), cos(a), true, idx++)
        }

        fun walkBranch(ax: Float, az: Float, bx: Float, bz: Float, bendX: Float, bendZ: Float) {
            val approxLen = hypot(bx - ax, bz - az) + hypot(bendX, bendZ) * 0.55f
            val n = max(2, (approxLen / stoneSpacingM).roundToInt())
            for (k in 0..n) {
                val u = k.toFloat() / n.toFloat()
                val arc = sin(u * PI.toFloat())
                val dArc = cos(u * PI.toFloat()) * PI.toFloat()
                val wx = ax + (bx - ax) * u + bendX * arc
                val wz = az + (bz - az) * u + bendZ * arc
                val tx = (bx - ax) + bendX * dArc
                val tz = (bz - az) + bendZ * dArc
                val tl = hypot(tx, tz).coerceAtLeast(1e-4f)
                emitStone(wx, wz, tx / tl, tz / tl, false, idx++)
            }
        }

        // Branch 0: Salish Dock Promenade
        walkBranch(cx, cz + rRing, extX * 0.50f, extZ - 2.92f, 0.28f, 0f)
        // Branch 1: Bamboo Forest Trail (East)
        walkBranch(cx + rRing, cz, extX - 0.80f, extZ * 0.50f, 0f, 0.42f)
        // Branch 2: Reflecting Pond & West Frontier Trail
        val jx = extX * 0.32f
        val jz = extZ * 0.41f
        walkBranch(cx - rRing, cz, jx, jz, -0.18f, -0.18f)
        walkBranch(jx, jz, 0.80f, extZ * 0.50f, 0f, 0.22f)
        walkBranch(jx, jz, extX * 0.31f, extZ * 0.34f, 0f, 0f)
        // Branch 3: North Frontier Trail
        walkBranch(cx, cz - rRing, extX * 0.50f, 0.80f, -0.25f, 0f)
        // Branch 4: Stone Grove Library Walk
        if (hasLibrary) {
            walkBranch(cx + rRing * 0.72f, cz - rRing * 0.68f, libX, libZ + 2.45f, 0.24f, -0.18f)
        }
        // Branch 5: Candle Shrine & Kyoto Teahouse Walk
        val swX = cx - rRing * 0.65f
        val swZ = cz + rRing * 0.74f
        if (hasTeahouse) {
            walkBranch(swX, swZ, teaX, teaZ + 2.25f, -0.18f, 0.14f)
            walkBranch(extX * 0.22f, extZ * 0.47f, teaX, teaZ + 2.25f, -0.22f, 0f)
        }
        walkBranch(swX, swZ, extX * 0.24f, extZ * 0.76f, 0.22f, 0.18f)
        // Branch 6: SE Vernacular & World Heritage Plaza Trail Spur
        walkBranch(cx + rRing * 0.70f, cz + rRing * 0.70f, extX * 0.68f, extZ * 0.70f + 4.8f, 0.25f, 0.18f)
    }

    private fun drawTrailQuadSw(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        ax: Float, az: Float, bx: Float, bz: Float,
        halfW: Float,
        baseArgb: Int,
        sunAboveHorizon: Boolean,
        projector: GroveProjector,
        fillPaint: Paint,
    ) {
        val dx = bx - ax
        val dz = bz - az
        val len = hypot(dx, dz).coerceAtLeast(1e-4f)
        val rx = (-dz / len) * halfW
        val rz = (dx / len) * halfW
        val yA = reg.terrainHeightAt(ax, az) + 0.018f
        val yB = reg.terrainHeightAt(bx, bz) + 0.018f
        projector(ax - rx, yA, az - rz, pA)
        projector(ax + rx, yA, az + rz, pB)
        projector(bx + rx, yB, bz + rz, pC)
        projector(bx - rx, yB, bz - rz, pD)
        if (pA[3] <= 0.15f || pB[3] <= 0.15f || pC[3] <= 0.15f || pD[3] <= 0.15f) return
        pathBuf.reset()
        pathBuf.moveTo(pA[0], pA[1])
        pathBuf.lineTo(pB[0], pB[1])
        pathBuf.lineTo(pC[0], pC[1])
        pathBuf.lineTo(pD[0], pD[1])
        pathBuf.close()
        fillPaint.shader = null
        fillPaint.color = StewardLanternLighting.illuminateArgb(baseArgb, 0.5f * (ax + bx), 0.5f * (yA + yB), 0.5f * (az + bz), sunAboveHorizon)
        canvas.drawPath(pathBuf, fillPaint)
    }

    private fun drawTrailSignpostSw(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        wx: Float,
        wz: Float,
        yawRad: Float,
        label: String,
        shade: Float,
        sunAboveHorizon: Boolean,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint?,
        cleanViewMode: Boolean,
    ) {
        val gy = reg.terrainHeightAt(wx, wz)
        projector(wx, gy, wz, pA)
        projector(wx, gy + 1.18f, wz, pB)
        if (pA[3] <= 0.2f || pB[3] <= 0.2f) return
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = max(2.2f * d, 0.08f * 32f * d * pA[2]).coerceIn(2.2f * d, 9f * d)
        linePaint.color = StewardLanternLighting.illuminateArgb(
            GrovePiTessellationMath.scaleColorRgb(0xFF5D4037.toInt(), shade, 255),
            wx, gy + 0.6f, wz, sunAboveHorizon,
        )
        canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
        val bx = wx + cos(yawRad) * 0.42f
        val bz = wz + sin(yawRad) * 0.42f
        projector(wx, gy + 0.96f, wz, pC)
        projector(bx, gy + 0.96f, bz, pD)
        if (pC[3] > 0.2f && pD[3] > 0.2f) {
            linePaint.strokeWidth = max(4.5f * d, 0.16f * 32f * d * pC[2]).coerceIn(4.5f * d, 14f * d)
            linePaint.color = StewardLanternLighting.illuminateArgb(
                GrovePiTessellationMath.scaleColorRgb(0xFF8C6239.toInt(), shade, 255),
                bx, gy + 0.96f, bz, sunAboveHorizon,
            )
            canvas.drawLine(pC[0], pC[1], pD[0], pD[1], linePaint)
        }
        if (!cleanViewMode && badgePaint != null && pB[3] < 24f) {
            val tw = badgePaint.measureText(label)
            val tx = pB[0] - tw * 0.5f
            val ty = pB[1] - 5f * d
            fillPaint.shader = null
            fillPaint.color = 0xAA0C1E24.toInt()
            canvas.drawRoundRect(tx - 4f * d, ty - 10f * d, tx + tw + 4f * d, ty + 3f * d, 3.5f * d, 3.5f * d, fillPaint)
            badgePaint.color = 0xFFFEF3C7.toInt()
            canvas.drawText(label, tx, ty, badgePaint)
        }
    }

    fun drawTrailNetworkFlagstonesCurbsAndSignpostsSw(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        solar: SolarTraversalTracker,
        hasLibrary: Boolean,
        libX: Float,
        libZ: Float,
        hasTeahouse: Boolean,
        teaX: Float,
        teaZ: Float,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint?,
        cleanViewMode: Boolean,
    ) {
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val cx = clearingCenterX(extX)
        val cz = clearingCenterZ(extZ)
        val rRing = ringRadiusM()
        val sunUp = if (solar.sunAboveHorizon) sin(solar.solarElevationRad).coerceIn(0.12f, 1.0f) else 0.14f
        val shade = (0.48f + 0.56f * sunUp).coerceIn(0.45f, 1.08f)
        val bedCol = GrovePiTessellationMath.scaleColorRgb(0xFFC4B08B.toInt(), shade, 232)
        val stoneCol = GrovePiTessellationMath.scaleColorRgb(0xFF6B7882.toInt(), shade, 246)
        val curbCol = GrovePiTessellationMath.scaleColorRgb(0xFF526058.toInt(), shade, 240)

        // 1) Compacted warm sandstone-gravel footpath beds
        val ringQuads = 24
        for (k in 0 until ringQuads) {
            val a0 = k * (2.0f * PI.toFloat() / ringQuads.toFloat())
            val a1 = (k + 1) * (2.0f * PI.toFloat() / ringQuads.toFloat())
            drawTrailQuadSw(
                canvas, reg,
                cx + cos(a0) * rRing, cz + sin(a0) * rRing,
                cx + cos(a1) * rRing, cz + sin(a1) * rRing,
                TRAIL_CORE_HALF_W, bedCol, solar.sunAboveHorizon, projector, fillPaint,
            )
        }
        fun drawBranchBed(ax: Float, az: Float, bx: Float, bz: Float, bendX: Float, bendZ: Float, segs: Int) {
            var px = ax
            var pz = az
            for (k in 1..segs) {
                val u = k.toFloat() / segs.toFloat()
                val arc = sin(u * PI.toFloat())
                val nx = ax + (bx - ax) * u + bendX * arc
                val nz = az + (bz - az) * u + bendZ * arc
                drawTrailQuadSw(canvas, reg, px, pz, nx, nz, TRAIL_CORE_HALF_W, bedCol, solar.sunAboveHorizon, projector, fillPaint)
                px = nx
                pz = nz
            }
        }
        drawBranchBed(cx, cz + rRing, extX * 0.50f, extZ - 2.92f, 0.28f, 0f, 8)
        drawBranchBed(cx + rRing, cz, extX - 0.80f, extZ * 0.50f, 0f, 0.42f, 10)
        val jx = extX * 0.32f
        val jz = extZ * 0.41f
        drawBranchBed(cx - rRing, cz, jx, jz, -0.18f, -0.18f, 5)
        drawBranchBed(jx, jz, 0.80f, extZ * 0.50f, 0f, 0.22f, 6)
        drawBranchBed(jx, jz, extX * 0.31f, extZ * 0.34f, 0f, 0f, 2)
        drawBranchBed(cx, cz - rRing, extX * 0.50f, 0.80f, -0.25f, 0f, 8)
        if (hasLibrary) drawBranchBed(cx + rRing * 0.72f, cz - rRing * 0.68f, libX, libZ + 2.45f, 0.24f, -0.18f, 6)
        val swX = cx - rRing * 0.65f
        val swZ = cz + rRing * 0.74f
        if (hasTeahouse) {
            drawBranchBed(swX, swZ, teaX, teaZ + 2.25f, -0.18f, 0.14f, 5)
            drawBranchBed(extX * 0.22f, extZ * 0.47f, teaX, teaZ + 2.25f, -0.22f, 0f, 5)
        }
        drawBranchBed(swX, swZ, extX * 0.24f, extZ * 0.76f, 0.22f, 0.18f, 6)

        // 2) Laid basalt flagstones & alternating mossy border cobblestones
        visitAllTrailSegments(extX, extZ, hasLibrary, libX, libZ, hasTeahouse, teaX, teaZ, 1.05f) { wx, wz, dirX, dirZ, _, idx ->
            val gy = reg.terrainHeightAt(wx, wz) + 0.025f
            projector(wx, gy, wz, pA)
            if (pA[3] > 0.2f && pA[3] < 38f) {
                val sc = pA[2].coerceIn(0.08f, 6f)
                val rx = (0.31f * 32f * d * sc).coerceIn(2.6f * d, 22f * d)
                val ry = rx * 0.56f
                fillPaint.shader = null
                fillPaint.color = StewardLanternLighting.illuminateArgb(stoneCol, wx, gy, wz, solar.sunAboveHorizon)
                canvas.drawOval(pA[0] - rx, pA[1] - ry, pA[0] + rx, pA[1] + ry, fillPaint)
                linePaint.style = Paint.Style.STROKE
                linePaint.strokeWidth = 0.7f * d
                linePaint.color = 0x6694A3B8.toInt()
                canvas.drawOval(pA[0] - rx, pA[1] - ry, pA[0] + rx, pA[1] + ry, linePaint)
            }
            if ((idx and 1) == 0) {
                val side = if ((idx and 2) == 0) 1f else -1f
                val cxW = wx + (-dirZ) * 0.82f * side
                val czW = wz + dirX * 0.82f * side
                val cyW = reg.terrainHeightAt(cxW, czW) + 0.03f
                projector(cxW, cyW, czW, pB)
                if (pB[3] > 0.2f && pB[3] < 34f) {
                    val rc = (0.14f * 32f * d * pB[2]).coerceIn(1.6f * d, 10f * d)
                    fillPaint.color = StewardLanternLighting.illuminateArgb(curbCol, cxW, cyW, czW, solar.sunAboveHorizon)
                    canvas.drawOval(pB[0] - rc, pB[1] - rc * 0.62f, pB[0] + rc, pB[1] + rc * 0.62f, fillPaint)
                }
            }
        }

        // 3) Cedar directional trailhead signposts around Sanctuary clearing
        drawTrailSignpostSw(canvas, reg, cx + rRing + 1.05f, cz - 1.05f, 0.0f, "🎋 Bamboo Forest →", shade, solar.sunAboveHorizon, d, projector, fillPaint, linePaint, badgePaint, cleanViewMode)
        drawTrailSignpostSw(canvas, reg, cx + 1.05f, cz + rRing + 1.05f, PI.toFloat() * 0.5f, "⛵ Salish Dock ↓", shade, solar.sunAboveHorizon, d, projector, fillPaint, linePaint, badgePaint, cleanViewMode)
        if (hasLibrary) {
            drawTrailSignpostSw(canvas, reg, cx + rRing * 0.82f + 0.7f, cz - rRing * 0.82f - 0.5f, -0.78f, "🏛 Stone Library ↗", shade, solar.sunAboveHorizon, d, projector, fillPaint, linePaint, badgePaint, cleanViewMode)
        }
        val westLbl = if (hasTeahouse) "🍵 Teahouse ↙" else "🪷 Pond ←"
        drawTrailSignpostSw(canvas, reg, cx - rRing - 1.05f, cz - 1.05f, PI.toFloat(), westLbl, shade, solar.sunAboveHorizon, d, projector, fillPaint, linePaint, badgePaint, cleanViewMode)

        // 4) Framing starter Moso Bamboo culms & arch flanking the East Bamboo Trail Gateway
        val gateX = extX - 1.55f
        val gateZ = extZ * 0.50f
        linePaint.style = Paint.Style.STROKE
        for (side in intArrayOf(-1, 1)) {
            for (c in 0 until 3) {
                val bx = gateX - 0.35f + c * 0.35f
                val bz = gateZ + side * (1.42f + c * 0.24f)
                val by = reg.terrainHeightAt(bx, bz)
                val h = 4.2f + c * 0.45f
                projector(bx, by, bz, pA)
                projector(bx + (c - 1) * 0.14f, by + h, bz - side * 0.24f, pB)
                if (pA[3] > 0.2f && pB[3] > 0.2f) {
                    linePaint.strokeWidth = (0.09f * 32f * d * pA[2]).coerceIn(2.4f * d, 11f * d)
                    linePaint.color = StewardLanternLighting.illuminateArgb(
                        if ((c and 1) == 0) 0xFF4D8A38.toInt() else 0xFF5FA145.toInt(),
                        bx, by + h * 0.5f, bz, solar.sunAboveHorizon,
                    )
                    canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
                }
            }
        }
        val archY = reg.terrainHeightAt(gateX, gateZ) + 3.25f
        projector(gateX, archY, gateZ - 1.65f, pA)
        projector(gateX, archY, gateZ + 1.65f, pB)
        if (pA[3] > 0.2f && pB[3] > 0.2f) {
            linePaint.strokeWidth = (0.11f * 32f * d * pA[2]).coerceIn(3f * d, 12f * d)
            linePaint.color = StewardLanternLighting.illuminateArgb(0xFF6B8E23.toInt(), gateX, archY, gateZ, solar.sunAboveHorizon)
            canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
        }
    }
}

class GroveSanctuaryArchitecture {
    companion object {
        const val PILLAR_COUNT: Int = 8
        const val OUTER_PLINTH_RADIUS_M: Float = 3.35f
        const val INNER_FLOOR_RADIUS_M: Float = 2.68f
        const val PILLAR_RING_RADIUS_M: Float = 2.48f
        const val PILLAR_COLLISION_RADIUS_M: Float = 0.23f
        const val FLOOR_RISE_M: Float = 0.36f
        const val EAVE_HEIGHT_M: Float = 2.68f
        const val DOME_APEX_HEIGHT_M: Float = 3.62f
        const val OCULUS_RADIUS_M: Float = 0.72f
    }

    var centerX: Float = 9.6f
        private set
    var centerZ: Float = 10.4f
        private set
    var baseGroundY: Float = 0.65f
        private set

    val pillarWorldX = FloatArray(PILLAR_COUNT)
    val pillarWorldZ = FloatArray(PILLAR_COUNT)
    val steleWorldX = FloatArray(4)
    val steleWorldZ = FloatArray(4)
    val pathStoneX = FloatArray(7)
    val pathStoneZ = FloatArray(7)
    private var cachedExtX: Float = 36f
    private var cachedExtZ: Float = 36f

    private val pA = FloatArray(4)
    private val pB = FloatArray(4)
    private val pC = FloatArray(4)
    private val pD = FloatArray(4)
    private val pTop0 = FloatArray(4)
    private val ringTopX = FloatArray(PILLAR_COUNT)
    private val ringTopY = FloatArray(PILLAR_COUNT)
    private val ringTopVis = BooleanArray(PILLAR_COUNT)
    private val oculusX = FloatArray(PILLAR_COUNT)
    private val oculusY = FloatArray(PILLAR_COUNT)
    private val oculusVis = BooleanArray(PILLAR_COUNT)
    private val flamePath = Path()

    fun configureInClearing(reg: GroveFieldRegistry) {
        val wx = reg.worldExtentX()
        val wz = reg.worldExtentZ()
        cachedExtX = wx
        cachedExtZ = wz
        centerX = wx * 0.48f
        centerZ = wz * 0.52f
        baseGroundY = reg.terrainHeightAt(centerX, centerZ)

        for (k in 0 until PILLAR_COUNT) {
            // Offset by +pi/8 so N, S, E, W cardinal axes have wide 1.90 m open archways!
            val ang = (k.toFloat() + 0.5f) * (GrovePiTessellationMath.TWO_PI_F / PILLAR_COUNT.toFloat())
            pillarWorldX[k] = centerX + cos(ang) * PILLAR_RING_RADIUS_M
            pillarWorldZ[k] = centerZ + sin(ang) * PILLAR_RING_RADIUS_M
        }
        for (s in 0 until 4) {
            val ang = (s.toFloat() + 0.5f) * GrovePiTessellationMath.HALF_PI_F
            steleWorldX[s] = centerX + cos(ang) * 1.62f
            steleWorldZ[s] = centerZ + sin(ang) * 1.62f
        }
        // Basalt stepping-stone garden walkway from West Sanctuary Steps toward Reflecting Pond East Bank
        val pondEastX = wx * 0.31f
        val pondEastZ = wz * 0.34f
        val westStepX = centerX - OUTER_PLINTH_RADIUS_M - 0.25f
        val westStepZ = centerZ - 0.15f
        for (i in pathStoneX.indices) {
            val u = (i + 1).toFloat() / (pathStoneX.size + 1).toFloat()
            pathStoneX[i] = westStepX * (1f - u) + pondEastX * u
            pathStoneZ[i] = westStepZ * (1f - u) + pondEastZ * u + 0.22f * sin(u * PI.toFloat())
        }
    }

    fun isInsideWalkwayOrPlinth(wx: Float, wz: Float, marginM: Float = 0.25f): Boolean {
        val dx = wx - centerX
        val dz = wz - centerZ
        if (dx * dx + dz * dz <= (OUTER_PLINTH_RADIUS_M + marginM) * (OUTER_PLINTH_RADIUS_M + marginM)) return true
        for (i in pathStoneX.indices) {
            val sx = wx - pathStoneX[i]
            val sz = wz - pathStoneZ[i]
            if (sx * sx + sz * sz <= (0.52f + marginM) * (0.52f + marginM)) return true
        }
        if (GroveSanctuaryTrailNetwork.distanceToTrailCenterM(wx, wz, cachedExtX, cachedExtZ) <= (0.80f + marginM)) {
            return true
        }
        return false
    }

    /**
     * Smoothly raises walkable elevation up the 3 carved octagonal granite steps onto the `+0.36 m` Sanctuary mosaic floor!
     */
    fun walkableFloorElevationAt(reg: GroveFieldRegistry, wx: Float, wz: Float): Float {
        val rawGround = reg.terrainHeightAt(wx, wz)
        val dx = wx - centerX
        val dz = wz - centerZ
        val r = sqrt(dx * dx + dz * dz)
        if (r > OUTER_PLINTH_RADIUS_M + 0.18f) return rawGround
        val sanctFloorY = baseGroundY + FLOOR_RISE_M
        return if (r <= INNER_FLOOR_RADIUS_M) {
            max(rawGround, sanctFloorY)
        } else {
            val rampT = ((OUTER_PLINTH_RADIUS_M + 0.18f - r) / (OUTER_PLINTH_RADIUS_M + 0.18f - INNER_FLOOR_RADIUS_M)).coerceIn(0f, 1f)
            max(rawGround, rawGround * (1f - rampT) + sanctFloorY * rampT)
        }
    }

    /**
     * Resolves solid capsule non-penetration against the 8 Redcedar/Basalt Sanctuary Columns & Central Brazier Pedestal
     * while allowing free walkable entry through all 4 cardinal staircases into the Sanctuary interior!
     */
    fun resolveStewardAndFaunaCollisions(reg: GroveFieldRegistry, steward: StewardTraversalState, animals: List<AnimalStructuralGraph>) {
        val wxMax = reg.worldExtentX() - 0.85f
        val wzMax = reg.worldExtentZ() - 0.85f

        // 1) Steward vs 8 Columns + Central Brazier Pedestal (radius 0.42 m) + 4 Stelae (radius 0.20 m)
        val stR = 0.24f
        for (k in 0 until PILLAR_COUNT) {
            val dx = steward.x - pillarWorldX[k]
            val dz = steward.z - pillarWorldZ[k]
            val minR = PILLAR_COLLISION_RADIUS_M + stR
            val d2 = dx * dx + dz * dz
            if (d2 < minR * minR && d2 > 1.0e-6f) {
                val dist = sqrt(d2)
                val push = minR - dist
                steward.x = (steward.x + (dx / dist) * push).coerceIn(0.10f, reg.worldExtentX() - 0.10f)
                steward.z = (steward.z + (dz / dist) * push).coerceIn(0.10f, reg.worldExtentZ() - 0.10f)
            }
        }
        val bDx = steward.x - centerX
        val bDz = steward.z - centerZ
        val bMin = 0.44f + stR
        val bD2 = bDx * bDx + bDz * bDz
        if (bD2 < bMin * bMin && bD2 > 1.0e-6f) {
            val dist = sqrt(bD2)
            steward.x = (steward.x + (bDx / dist) * (bMin - dist)).coerceIn(0.10f, reg.worldExtentX() - 0.10f)
            steward.z = (steward.z + (bDz / dist) * (bMin - dist)).coerceIn(0.10f, reg.worldExtentZ() - 0.10f)
        }
        steward.y = walkableFloorElevationAt(reg, steward.x, steward.z)

        // 2) Terrestrial animals vs 8 Columns + floor elevation lift when stepping onto plinth
        for (ag in animals) {
            if (ag.species.hasAerodynamicWings && ag.avianFlightState != AvianFlightActivityState.STANDING) continue
            val aR = (ag.effectiveShoulderHeightM() * 0.26f).coerceIn(0.12f, 0.34f)
            for (k in 0 until PILLAR_COUNT) {
                val dx = ag.rootX - pillarWorldX[k]
                val dz = ag.rootZ - pillarWorldZ[k]
                val minR = PILLAR_COLLISION_RADIUS_M + aR
                val d2 = dx * dx + dz * dz
                if (d2 < minR * minR && d2 > 1.0e-6f) {
                    val dist = sqrt(d2)
                    val pushX = (dx / dist) * (minR - dist)
                    val pushZ = (dz / dist) * (minR - dist)
                    ag.rootX = (ag.rootX + pushX).coerceIn(0.85f, wxMax)
                    ag.rootZ = (ag.rootZ + pushZ).coerceIn(0.85f, wzMax)
                    for (b in ag.bones) {
                        b.startX += pushX; b.endX += pushX
                        b.startZ += pushZ; b.endZ += pushZ
                    }
                }
            }
            val walkFloor = walkableFloorElevationAt(reg, ag.rootX, ag.rootZ)
            val rawFloor = reg.terrainHeightAt(ag.rootX, ag.rootZ)
            val lift = walkFloor - rawFloor
            if (lift > 0.01f) {
                ag.rootY += lift
                for (b in ag.bones) {
                    b.startY += lift
                    b.endY += lift
                }
            }
        }
    }

    /**
     * Kind 7: Renders the Basalt Stepping-Stone Garden Path + 3-Tier Stepped Octagonal Granite/Basalt Sanctuary Plinth +
     * Inlaid Golden-Teal Pi-Compass Mosaic Sanctuary Floor (`Canvas.VertexMode.TRIANGLES`).
     */
    fun drawSteppedPlinthMosaicAndGardenPath(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        solar: SolarTraversalTracker,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
        hasLibrary: Boolean = false,
        libX: Float = reg.worldExtentX() * 0.76f,
        libZ: Float = reg.worldExtentZ() * 0.26f,
        hasTeahouse: Boolean = false,
        teaX: Float = reg.worldExtentX() * 0.30f,
        teaZ: Float = reg.worldExtentZ() * 0.64f,
        badgePaint: Paint? = null,
        cleanViewMode: Boolean = false,
    ) {
        val sunUp = if (solar.sunAboveHorizon) sin(solar.solarElevationRad).coerceIn(0.12f, 1.0f) else 0.14f
        val shade = (0.48f + 0.56f * sunUp).coerceIn(0.45f, 1.08f)

        // 0) Continuous Sanctuary Footpath Network, Laid Flagstones, Mossy Curbs, Signposts & Bamboo Gate Culms
        GroveSanctuaryTrailNetwork.drawTrailNetworkFlagstonesCurbsAndSignpostsSw(
            canvas = canvas,
            reg = reg,
            solar = solar,
            hasLibrary = hasLibrary,
            libX = libX,
            libZ = libZ,
            hasTeahouse = hasTeahouse,
            teaX = teaX,
            teaZ = teaZ,
            d = d,
            projector = projector,
            fillPaint = fillPaint,
            linePaint = linePaint,
            badgePaint = badgePaint,
            cleanViewMode = cleanViewMode,
        )

        // 1) Basalt Stepping-Stone Garden Path to Reflecting Pond
        fillPaint.shader = null
        linePaint.style = Paint.Style.STROKE
        for (i in pathStoneX.indices) {
            val sx = pathStoneX[i]
            val sz = pathStoneZ[i]
            val sy = reg.terrainHeightAt(sx, sz) + 0.025f
            projector(sx, sy, sz, pA)
            if (pA[3] > 0f) {
                val rx = (0.34f * 32f * d * pA[2]).coerceIn(3.5f * d, 26f * d)
                val ry = rx * 0.56f
                fillPaint.color = StewardLanternLighting.illuminateArgb(
                    GrovePiTessellationMath.scaleColorRgb(0xFF54636E.toInt(), shade, 238),
                    sx, sy, sz, solar.sunAboveHorizon,
                )
                canvas.drawOval(pA[0] - rx, pA[1] - ry, pA[0] + rx, pA[1] + ry, fillPaint)
                linePaint.color = 0x8890A4AE.toInt()
                linePaint.strokeWidth = 0.9f * d
                canvas.drawOval(pA[0] - rx, pA[1] - ry, pA[0] + rx, pA[1] + ry, linePaint)
            }
        }

        // 2) 3-Tier Stepped Octagonal Granite & Columnar-Basalt Sanctuary Plinth
        val tiers = arrayOf(
            floatArrayOf(OUTER_PLINTH_RADIUS_M, -0.95f, 0.12f),
            floatArrayOf(3.02f, 0.12f, 0.24f),
            floatArrayOf(INNER_FLOOR_RADIUS_M, 0.24f, FLOOR_RISE_M),
        )
        GrovePiTessellationMath.beginTriangleBatch()
        for (tIdx in tiers.indices) {
            val rTier = tiers[tIdx][0]
            val yBot = baseGroundY + tiers[tIdx][1]
            val yTop = baseGroundY + tiers[tIdx][2]
            val topBaseCol = when (tIdx) {
                0 -> 0xFF475560.toInt()
                1 -> 0xFF566672.toInt()
                else -> 0xFF667885.toInt()
            }
            val topCol = GrovePiTessellationMath.scaleColorRgb(topBaseCol, shade, 248)
            projector(centerX, yTop, centerZ, pC)
            if (pC[3] <= 0f) continue

            for (k in 0 until PILLAR_COUNT) {
                val kNext = (k + 1) % PILLAR_COUNT
                val a0 = (k.toFloat() + 0.5f) * (GrovePiTessellationMath.TWO_PI_F / PILLAR_COUNT.toFloat())
                val a1 = (kNext.toFloat() + 0.5f) * (GrovePiTessellationMath.TWO_PI_F / PILLAR_COUNT.toFloat())
                val x0 = centerX + cos(a0) * rTier
                val z0 = centerZ + sin(a0) * rTier
                val x1 = centerX + cos(a1) * rTier
                val z1 = centerZ + sin(a1) * rTier

                // Vertical riser face of step
                val nMidX = cos(0.5f * (a0 + a1))
                val nMidZ = sin(0.5f * (a0 + a1))
                val faceLit = (0.42f + 0.58f * (nMidX * solar.sunDirX + nMidZ * solar.sunDirZ).coerceAtLeast(0f)) * shade
                val riserCol = GrovePiTessellationMath.scaleColorRgb(0xFF323E47.toInt(), faceLit.coerceIn(0.30f, 1.05f), 252)

                projector(x0, max(yBot, reg.terrainHeightAt(x0, z0) - 0.04f), z0, pA)
                projector(x1, max(yBot, reg.terrainHeightAt(x1, z1) - 0.04f), z1, pB)
                projector(x1, yTop, z1, pD)
                projector(x0, yTop, z0, pTop0)
                val pTop0X = pTop0[0]
                val pTop0Y = pTop0[1]
                val pTop0Vis = pTop0[3] > 0f

                if (pA[3] > 0f && pB[3] > 0f && pD[3] > 0f && pTop0Vis) {
                    GrovePiTessellationMath.pushTriangulatedQuad(
                        pA[0], pA[1], riserCol,
                        pB[0], pB[1], riserCol,
                        pD[0], pD[1], riserCol,
                        pTop0X, pTop0Y, riserCol,
                    )
                }
                // Horizontal step tread / octagonal floor slab
                if (pTop0Vis && pD[3] > 0f) {
                    val tileCol = if (tIdx == 2 && (k % 2 == 0)) {
                        GrovePiTessellationMath.scaleColorRgb(0xFF5D727D.toInt(), shade, 248)
                    } else topCol
                    GrovePiTessellationMath.pushTriangle(
                        pC[0], pC[1], tileCol,
                        pTop0X, pTop0Y, tileCol,
                        pD[0], pD[1], tileCol,
                    )
                }
            }
        }

        // 3) Inner Golden-Teal Pi-Dodecagram Compass Sanctuary Mosaic Medallion (`r = 1.48 m`)
        val floorY = baseGroundY + FLOOR_RISE_M + 0.008f
        projector(centerX, floorY, centerZ, pC)
        if (pC[3] > 0f) {
            val mosaicGold = GrovePiTessellationMath.scaleColorRgb(0xFFC8A24E.toInt(), shade, 224)
            val mosaicTeal = GrovePiTessellationMath.scaleColorRgb(0xFF1F5D66.toInt(), shade, 228)
            for (m in 0 until 12) {
                val a0 = m * (GrovePiTessellationMath.TWO_PI_F / 12.0f)
                val a1 = (m + 1) * (GrovePiTessellationMath.TWO_PI_F / 12.0f)
                projector(centerX + cos(a0) * 1.45f, floorY, centerZ + sin(a0) * 1.45f, pA)
                projector(centerX + cos(a1) * 1.45f, floorY, centerZ + sin(a1) * 1.45f, pB)
                if (pA[3] > 0f && pB[3] > 0f) {
                    val mCol = if (m % 2 == 0) mosaicTeal else mosaicGold
                    GrovePiTessellationMath.pushTriangle(pC[0], pC[1], mosaicGold, pA[0], pA[1], mCol, pB[0], pB[1], mCol)
                }
            }
        }
        GrovePiTessellationMath.flushTriangleBatch(
            canvas, fillPaint, true, 0x55A7D8DE, 0.85f * d, linePaint,
        )
    }

    /**
     * Kind 8: Renders one individual depth-sorted 3D Sanctuary Column (`pillarIndex in 0..7`) with:
     *   - Carved hexagonal basalt pedestal base (`+0.36 m .. +0.76 m`),
     *   - Tapered Western Redcedar timber shaft (`+0.76 m .. +2.44 m`) with warm sunlit wood shading,
     *   - Carved cedar & bronze corbelled capital (`+2.44 m .. +2.68 m`).
     */
    /**
     * Enforces solid physical collision against all 8 3D Sanctuary Columns (`radius = 0.26m`) so the Steward
     * and wildlife treat every pillar as a real physical 3D stone-and-cedar object.
     */
    fun resolvePhysicalPillarCollisions(posX: Float, posZ: Float, entityRadiusM: Float, outXZ: FloatArray): Boolean {
        var cx = posX
        var cz = posZ
        var hit = false
        val minClear = 0.25f + entityRadiusM
        for (i in 0 until PILLAR_COUNT) {
            val dx = cx - pillarWorldX[i]
            val dz = cz - pillarWorldZ[i]
            val d2 = dx * dx + dz * dz
            if (d2 < minClear * minClear) {
                val dist = sqrt(d2).coerceAtLeast(1.0e-4f)
                val push = minClear - dist
                cx += (dx / dist) * push
                cz += (dz / dist) * push
                hit = true
            }
        }
        // Also collide against the 4 3D Axiom Obelisks (`radius = 0.17m`)
        val obClear = 0.17f + entityRadiusM
        for (s in 0 until 4) {
            val dx = cx - steleWorldX[s]
            val dz = cz - steleWorldZ[s]
            val d2 = dx * dx + dz * dz
            if (d2 < obClear * obClear) {
                val dist = sqrt(d2).coerceAtLeast(1.0e-4f)
                val push = obClear - dist
                cx += (dx / dist) * push
                cz += (dz / dist) * push
                hit = true
            }
        }
        outXZ[0] = cx
        outXZ[1] = cz
        return hit
    }

    /**
     * Reusable 3D Tapered Obelisk Builder (3D stepped granite plinth + 4-sided battered slate-jade shaft +
     * 4-face sunlit golden-bronze pyramidion apex, depth-sorted with per-face Lambertian normals!).
     */
    fun push3dModeledObeliskWorld(
        wx: Float,
        yBase: Float,
        wz: Float,
        totalHeightM: Float,
        baseHalfWidthM: Float,
        solar: SolarTraversalTracker,
        alpha: Int,
        projector: GroveProjector,
    ) {
        val p0 = FloatArray(4)
        val p1 = FloatArray(4)
        val p2 = FloatArray(4)
        val p3 = FloatArray(4)

        projector(wx, yBase + totalHeightM * 0.5f, wz, p0)
        if (p0[3] <= 0.18f) return
        // Physical dimension viewing gate
        val spanPx = totalHeightM * 32f * p0[2]
        if (totalHeightM < 0.08f || spanPx < 2.2f) return

        val sunX = solar.sunDirX
        val sunY = solar.sunDirY.coerceAtLeast(0.18f)
        val sunZ = solar.sunDirZ

        val pedH = totalHeightM * 0.16f
        val pyramidH = totalHeightM * 0.18f
        val yPedTop = yBase + pedH
        val yShaftTop = yBase + totalHeightM - pyramidH
        val yApex = yBase + totalHeightM

        val rPed = baseHalfWidthM * 1.34f
        val rBot = baseHalfWidthM
        val rTop = baseHalfWidthM * 0.64f

        val cAngles = floatArrayOf(0.7853982f, 2.3561945f, 3.9269907f, 5.497787f) // 45, 135, 225, 315 deg square corners
        val faceNormX = floatArrayOf(0f, -1f, 0f, 1f)
        val faceNormZ = floatArrayOf(1f, 0f, -1f, 0f)

        for (f in 0 until 4) {
            val fn = (f + 1) and 3
            val ca0 = cos(cAngles[f]) * 1.4142135f
            val sa0 = sin(cAngles[f]) * 1.4142135f
            val ca1 = cos(cAngles[fn]) * 1.4142135f
            val sa1 = sin(cAngles[fn]) * 1.4142135f

            val ndotl = (faceNormX[f] * sunX + 0.18f * sunY + faceNormZ[f] * sunZ).coerceIn(-0.25f, 1.0f)
            val fShade = (0.50f + 0.56f * ndotl.coerceAtLeast(0f)).coerceIn(0.42f, 1.16f)
            val pedCol = GrovePiTessellationMath.scaleColorRgb(0xFF475863.toInt(), fShade, alpha)
            val shaftCol = GrovePiTessellationMath.scaleColorRgb(0xFF2B4A54.toInt(), fShade, alpha)
            val pyrCol = GrovePiTessellationMath.scaleColorRgb(0xFFD9AE52.toInt(), (fShade * 1.12f).coerceAtMost(1.25f), alpha)

            // 1. 3D Pedestal Face
            projector(wx + ca0 * (rPed * 0.707f), yBase, wz + sa0 * (rPed * 0.707f), p0)
            projector(wx + ca1 * (rPed * 0.707f), yBase, wz + sa1 * (rPed * 0.707f), p1)
            projector(wx + ca1 * (rPed * 0.66f), yPedTop, wz + sa1 * (rPed * 0.66f), p2)
            projector(wx + ca0 * (rPed * 0.66f), yPedTop, wz + sa0 * (rPed * 0.66f), p3)
            if (p0[3] > 0.15f && p1[3] > 0.15f && p2[3] > 0.15f && p3[3] > 0.15f) {
                val dPed = 0.25f * (p0[3] + p1[3] + p2[3] + p3[3])
                GrovePiTessellationMath.pushDepthSortedTriangle(p0[0], p0[1], pedCol, p1[0], p1[1], pedCol, p2[0], p2[1], pedCol, dPed)
                GrovePiTessellationMath.pushDepthSortedTriangle(p0[0], p0[1], pedCol, p2[0], p2[1], pedCol, p3[0], p3[1], pedCol, dPed)
            }

            // 2. 3D Tapered Monolith Shaft Face
            projector(wx + ca0 * (rBot * 0.707f), yPedTop, wz + sa0 * (rBot * 0.707f), p0)
            projector(wx + ca1 * (rBot * 0.707f), yPedTop, wz + sa1 * (rBot * 0.707f), p1)
            projector(wx + ca1 * (rTop * 0.707f), yShaftTop, wz + sa1 * (rTop * 0.707f), p2)
            projector(wx + ca0 * (rTop * 0.707f), yShaftTop, wz + sa0 * (rTop * 0.707f), p3)
            if (p0[3] > 0.15f && p1[3] > 0.15f && p2[3] > 0.15f && p3[3] > 0.15f) {
                val dSh = 0.25f * (p0[3] + p1[3] + p2[3] + p3[3])
                GrovePiTessellationMath.pushDepthSortedTriangle(p0[0], p0[1], shaftCol, p1[0], p1[1], shaftCol, p2[0], p2[1], shaftCol, dSh)
                GrovePiTessellationMath.pushDepthSortedTriangle(p0[0], p0[1], shaftCol, p2[0], p2[1], shaftCol, p3[0], p3[1], shaftCol, dSh)
            }

            // 3. 3D Pyramidion Capstone Triangle Face
            projector(wx, yApex, wz, p0)
            if (p0[3] > 0.15f && p2[3] > 0.15f && p3[3] > 0.15f) {
                val dPyr = (p0[3] + p2[3] + p3[3]) / 3.0f
                GrovePiTessellationMath.pushDepthSortedTriangle(p3[0], p3[1], pyrCol, p2[0], p2[1], pyrCol, p0[0], p0[1], pyrCol, dPyr)
            }
        }
    }

    /**
     * True 3D 8-Sided World-Space Physical Pillar Object (`drawSingleSanctuaryColumn`):
     * Renders an octagonal basalt plinth + tapered 8-flute Western Redcedar shaft + bronze-ringed capital
     * using genuine world-space 3D vertices and per-face depth sorting + depth-buffer occlusion writing!
     */
    fun drawSingleSanctuaryColumn(
        canvas: Canvas,
        pillarIndex: Int,
        solar: SolarTraversalTracker,
        fogAlpha: Int,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (pillarIndex !in 0 until PILLAR_COUNT) return
        val px = pillarWorldX[pillarIndex]
        val pz = pillarWorldZ[pillarIndex]
        val yFloor = baseGroundY + FLOOR_RISE_M
        val yPedTop = yFloor + 0.38f
        val yCapBot = baseGroundY + EAVE_HEIGHT_M - 0.24f
        val yCapTop = baseGroundY + EAVE_HEIGHT_M

        projector(px, yFloor + 1.1f, pz, pA)
        if (pA[3] <= 0.20f) return
        val alpha = 255
        val sunX = solar.sunDirX
        val sunY = solar.sunDirY.coerceAtLeast(0.16f)
        val sunZ = solar.sunDirZ

        val sides = 8
        val p0 = FloatArray(4)
        val p1 = FloatArray(4)
        val p2 = FloatArray(4)
        val p3 = FloatArray(4)
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var nearDepth = Float.MAX_VALUE

        GrovePiTessellationMath.beginTriangleBatch()
        for (s in 0 until sides) {
            val a0 = s * (GrovePiTessellationMath.TWO_PI_F / sides.toFloat())
            val a1 = (s + 1) * (GrovePiTessellationMath.TWO_PI_F / sides.toFloat())
            val ca0 = cos(a0); val sa0 = sin(a0)
            val ca1 = cos(a1); val sa1 = sin(a1)
            val nmx = cos(0.5f * (a0 + a1))
            val nmz = sin(0.5f * (a0 + a1))
            val ndotl = (nmx * sunX + 0.15f * sunY + nmz * sunZ).coerceIn(-0.2f, 1.0f)
            val shade = (0.48f + 0.58f * ndotl.coerceAtLeast(0f)).coerceIn(0.42f, 1.14f)

            val pedCol = GrovePiTessellationMath.scaleColorRgb(0xFF53636E.toInt(), shade, alpha)
            val shaftCol = GrovePiTessellationMath.scaleColorRgb(0xFF9A5A34.toInt(), shade, alpha)
            val capCol = GrovePiTessellationMath.scaleColorRgb(0xFFCFA24A.toInt(), shade * 1.05f, alpha)

            fun pushTier(rBot: Float, y0: Float, rTop: Float, y1: Float, col: Int) {
                projector(px + ca0 * rBot, y0, pz + sa0 * rBot, p0)
                projector(px + ca1 * rBot, y0, pz + sa1 * rBot, p1)
                projector(px + ca1 * rTop, y1, pz + sa1 * rTop, p2)
                projector(px + ca0 * rTop, y1, pz + sa0 * rTop, p3)
                if (p0[3] > 0.18f && p1[3] > 0.18f && p2[3] > 0.18f && p3[3] > 0.18f) {
                    val dAvg = 0.25f * (p0[3] + p1[3] + p2[3] + p3[3])
                    nearDepth = min(nearDepth, dAvg)
                    minX = min(minX, min(min(p0[0], p1[0]), min(p2[0], p3[0])))
                    maxX = max(maxX, max(max(p0[0], p1[0]), max(p2[0], p3[0])))
                    minY = min(minY, min(min(p0[1], p1[1]), min(p2[1], p3[1])))
                    maxY = max(maxY, max(max(p0[1], p1[1]), max(p2[1], p3[1])))
                    GrovePiTessellationMath.pushDepthSortedTriangle(p0[0], p0[1], col, p1[0], p1[1], col, p2[0], p2[1], col, dAvg)
                    GrovePiTessellationMath.pushDepthSortedTriangle(p0[0], p0[1], col, p2[0], p2[1], col, p3[0], p3[1], col, dAvg)
                }
            }

            pushTier(0.24f, yFloor, 0.20f, yPedTop, pedCol)
            pushTier(0.168f, yPedTop, 0.142f, yCapBot, shaftCol)
            pushTier(0.150f, yCapBot, 0.24f, yCapTop, capCol)
        }
        GrovePiTessellationMath.flushDepthSortedTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)
        if (nearDepth < Float.MAX_VALUE && maxX > minX) {
            val coreHalf = (maxX - minX) * 0.38f
            val cxScreen = 0.5f * (minX + maxX)
            GroveSceneDepthBuffer.writeSolidScreenRect(cxScreen - coreHalf, minY, cxScreen + coreHalf, maxY, nearDepth)
        }
    }

    /**
     * Kind 9: Central Sanctuary Hearth Brazier Altar + 4 True 3D Modeled Obelisks (`push3dModeledObeliskWorld`).
     */
    fun drawCentralBrazierAltarAndAxiomStelae(
        canvas: Canvas,
        solar: SolarTraversalTracker,
        candleLit: Boolean,
        simTimeSec: Float,
        fogAlpha: Int,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val yFloor = baseGroundY + FLOOR_RISE_M
        val alpha = 255
        val sunUp = if (solar.sunAboveHorizon) sin(solar.solarElevationRad).coerceIn(0.15f, 1.0f) else 0.18f
        val shade = (0.52f + 0.52f * sunUp).coerceIn(0.48f, 1.12f)

        fillPaint.shader = null
        GrovePiTessellationMath.beginTriangleBatch()

        // 1) 4 True 3D Modeled Obelisks (4-sided tapered monoliths + golden pyramidion capstones + 3D pedestals!)
        for (s in 0 until 4) {
            push3dModeledObeliskWorld(
                wx = steleWorldX[s],
                yBase = yFloor,
                wz = steleWorldZ[s],
                totalHeightM = 1.08f,
                baseHalfWidthM = 0.145f,
                solar = solar,
                alpha = alpha,
                projector = projector,
            )
        }

        // 2) 3D Octagonal Carved Basalt Altar & Bronze Hearth Brazier (`centerX, centerZ`)
        val sides = 8
        val p0 = FloatArray(4)
        val p1 = FloatArray(4)
        val p2 = FloatArray(4)
        val p3 = FloatArray(4)
        for (s in 0 until sides) {
            val a0 = s * (GrovePiTessellationMath.TWO_PI_F / sides.toFloat())
            val a1 = (s + 1) * (GrovePiTessellationMath.TWO_PI_F / sides.toFloat())
            val ndotl = (cos(0.5f * (a0 + a1)) * solar.sunDirX + sin(0.5f * (a0 + a1)) * solar.sunDirZ).coerceAtLeast(0f)
            val fShade = shade * (0.72f + 0.36f * ndotl)
            val altarStone = GrovePiTessellationMath.scaleColorRgb(0xFF455763.toInt(), fShade, alpha)
            val bronzeBowl = GrovePiTessellationMath.scaleColorRgb(0xFFB8893A.toInt(), fShade * 1.1f, alpha)

            projector(centerX + cos(a0) * 0.36f, yFloor, centerZ + sin(a0) * 0.36f, p0)
            projector(centerX + cos(a1) * 0.36f, yFloor, centerZ + sin(a1) * 0.36f, p1)
            projector(centerX + cos(a1) * 0.22f, yFloor + 0.72f, centerZ + sin(a1) * 0.22f, p2)
            projector(centerX + cos(a0) * 0.22f, yFloor + 0.72f, centerZ + sin(a0) * 0.22f, p3)
            if (p0[3] > 0.15f && p1[3] > 0.15f && p2[3] > 0.15f && p3[3] > 0.15f) {
                val da = 0.25f * (p0[3] + p1[3] + p2[3] + p3[3])
                GrovePiTessellationMath.pushDepthSortedTriangle(p0[0], p0[1], altarStone, p1[0], p1[1], altarStone, p2[0], p2[1], altarStone, da)
                GrovePiTessellationMath.pushDepthSortedTriangle(p0[0], p0[1], altarStone, p2[0], p2[1], altarStone, p3[0], p3[1], altarStone, da)
            }
            projector(centerX + cos(a1) * 0.42f, yFloor + 0.96f, centerZ + sin(a1) * 0.42f, p0)
            projector(centerX + cos(a0) * 0.42f, yFloor + 0.96f, centerZ + sin(a0) * 0.42f, p1)
            if (p0[3] > 0.15f && p1[3] > 0.15f && p2[3] > 0.15f && p3[3] > 0.15f) {
                val db = 0.25f * (p0[3] + p1[3] + p2[3] + p3[3])
                GrovePiTessellationMath.pushDepthSortedTriangle(p3[0], p3[1], bronzeBowl, p2[0], p2[1], bronzeBowl, p0[0], p0[1], bronzeBowl, db)
                GrovePiTessellationMath.pushDepthSortedTriangle(p3[0], p3[1], bronzeBowl, p0[0], p0[1], bronzeBowl, p1[0], p1[1], bronzeBowl, db)
            }
        }
        GrovePiTessellationMath.flushDepthSortedTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)

        // 3) Sacred Hearth Flame
        projector(centerX, yFloor + 0.98f, centerZ, pC)
        if (candleLit && pC[3] > 0.18f && !GroveSceneDepthBuffer.isOccluded(pC[0], pC[1], pC[3], 0.12f)) {
            val bowlHalf = (0.42f * 32f * d * pC[2]).coerceIn(4.2f * d, 40f * d)
            val flicker = 0.86f + 0.14f * sin(simTimeSec * 11.4f)
            val swayPx = sin(simTimeSec * 6.8f) * bowlHalf * 0.16f
            val flameH = bowlHalf * 1.42f * flicker

            flamePath.reset()
            flamePath.moveTo(pC[0] - bowlHalf * 0.52f, pC[1])
            flamePath.quadTo(pC[0] - bowlHalf * 0.38f, pC[1] - flameH * 0.65f, pC[0] + swayPx, pC[1] - flameH)
            flamePath.quadTo(pC[0] + bowlHalf * 0.38f, pC[1] - flameH * 0.65f, pC[0] + bowlHalf * 0.52f, pC[1])
            flamePath.close()
            fillPaint.color = 0xEEFF8F00.toInt()
            canvas.drawPath(flamePath, fillPaint)

            flamePath.reset()
            flamePath.moveTo(pC[0] - bowlHalf * 0.26f, pC[1])
            flamePath.quadTo(pC[0] - bowlHalf * 0.16f, pC[1] - flameH * 0.45f, pC[0] + swayPx * 0.6f, pC[1] - flameH * 0.68f)
            flamePath.quadTo(pC[0] + bowlHalf * 0.16f, pC[1] - flameH * 0.45f, pC[0] + bowlHalf * 0.26f, pC[1])
            flamePath.close()
            fillPaint.color = 0xF4FFF59D.toInt()
            canvas.drawPath(flamePath, fillPaint)
        }
    }

    /**
     * Kind 10: Solid Opaque 3D Sanctuary Shingled Roof Dome (`+2.68 m .. +3.62 m`):
     * Uses 100% opaque (`alpha = 255`) depth-sorted 3D roof slabs with physical thickness (eave fascia + outer
     * shingle shell), eliminating pond-water bleed-through and eliminating hidden internal rafter lines bleeding
     * through the outer roof!
     */
    fun drawVaultedTimberOculusDome(
        canvas: Canvas,
        solar: SolarTraversalTracker,
        fogAlpha: Int,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
        cutawayActive: Boolean = false,
    ) {
        val yEaveBot = baseGroundY + EAVE_HEIGHT_M - 0.11f
        val yEaveTop = baseGroundY + EAVE_HEIGHT_M
        val yOculus = baseGroundY + DOME_APEX_HEIGHT_M
        val ringD = FloatArray(PILLAR_COUNT)
        val oculusD = FloatArray(PILLAR_COUNT)
        val fasciaBotX = FloatArray(PILLAR_COUNT)
        val fasciaBotY = FloatArray(PILLAR_COUNT)
        var anyVis = false

        for (k in 0 until PILLAR_COUNT) {
            val ang = (k.toFloat() + 0.5f) * (GrovePiTessellationMath.TWO_PI_F / PILLAR_COUNT.toFloat())
            val ex = centerX + cos(ang) * (PILLAR_RING_RADIUS_M + 0.36f)
            val ez = centerZ + sin(ang) * (PILLAR_RING_RADIUS_M + 0.36f)
            projector(ex, yEaveTop, ez, pA)
            ringTopX[k] = pA[0]
            ringTopY[k] = pA[1]
            ringD[k] = pA[3]
            ringTopVis[k] = pA[3] > 0.20f

            projector(ex, yEaveBot, ez, pA)
            fasciaBotX[k] = pA[0]
            fasciaBotY[k] = pA[1]

            val ox = centerX + cos(ang) * OCULUS_RADIUS_M
            val oz = centerZ + sin(ang) * OCULUS_RADIUS_M
            projector(ox, yOculus, oz, pB)
            oculusX[k] = pB[0]
            oculusY[k] = pB[1]
            oculusD[k] = pB[3]
            oculusVis[k] = pB[3] > 0.20f
            if (ringTopVis[k] && oculusVis[k]) anyVis = true
        }
        if (!anyVis) return

        val sunUp = if (solar.sunAboveHorizon) sin(solar.solarElevationRad).coerceIn(0.14f, 1.0f) else 0.18f
        val shade = (0.54f + 0.52f * sunUp).coerceIn(0.48f, 1.14f)

        GrovePiTessellationMath.beginTriangleBatch()
        for (k in 0 until PILLAR_COUNT) {
            val kn = (k + 1) % PILLAR_COUNT
            if (!ringTopVis[k] || !ringTopVis[kn] || !oculusVis[k] || !oculusVis[kn]) continue
            val aMid = (k.toFloat() + 1.0f) * (GrovePiTessellationMath.TWO_PI_F / PILLAR_COUNT.toFloat())
            val facetSun = (0.54f + 0.50f * (cos(aMid) * solar.sunDirX + sin(aMid) * solar.sunDirZ).coerceAtLeast(-0.25f)) * shade
            val roofAlpha = if (cutawayActive) 68 else 255
            val shingleCol = GrovePiTessellationMath.scaleColorRgb(
                if (k % 2 == 0) 0xFF36524D.toInt() else 0xFF43615B.toInt(),
                facetSun.coerceIn(0.40f, 1.14f),
                roofAlpha,
            )
            val ridgeTrimCol = GrovePiTessellationMath.scaleColorRgb(0xFF8C5330.toInt(), facetSun.coerceIn(0.44f, 1.10f), roofAlpha)
            val fasciaCol = GrovePiTessellationMath.scaleColorRgb(0xFF5D3A22.toInt(), facetSun.coerceIn(0.36f, 1.02f), roofAlpha)

            val dSlope = 0.25f * (ringD[k] + ringD[kn] + oculusD[kn] + oculusD[k])
            GrovePiTessellationMath.pushDepthSortedTriangle(
                ringTopX[k], ringTopY[k], shingleCol,
                ringTopX[kn], ringTopY[kn], shingleCol,
                oculusX[kn], oculusY[kn], ridgeTrimCol,
                dSlope,
            )
            GrovePiTessellationMath.pushDepthSortedTriangle(
                ringTopX[k], ringTopY[k], shingleCol,
                oculusX[kn], oculusY[kn], ridgeTrimCol,
                oculusX[k], oculusY[k], ridgeTrimCol,
                dSlope,
            )
            // Physical 11cm Cedar Eave Fascia Thickness Band
            val dFascia = 0.5f * (ringD[k] + ringD[kn]) - 0.02f
            GrovePiTessellationMath.pushDepthSortedTriangle(
                fasciaBotX[k], fasciaBotY[k], fasciaCol,
                fasciaBotX[kn], fasciaBotY[kn], fasciaCol,
                ringTopX[kn], ringTopY[kn], fasciaCol,
                dFascia,
            )
            GrovePiTessellationMath.pushDepthSortedTriangle(
                fasciaBotX[k], fasciaBotY[k], fasciaCol,
                ringTopX[kn], ringTopY[kn], fasciaCol,
                ringTopX[k], ringTopY[k], fasciaCol,
                dFascia,
            )
        }
        GrovePiTessellationMath.flushDepthSortedTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)
    }
}

/**
 * Full-Scale 16-Vertebra 3D Articulated Green Anaconda (`Eunectes murinus`, ~4.16 m, 54 kg)
 * & Comprehensive 3D Anatomical Model Upgrades for All Sanctuary Fauna!
 */
object GroveSanctuaryFaunaUpgrades {
    private val saddlePath = Path()
    private val headPath = Path()
    private val p0 = FloatArray(4)
    private val p1 = FloatArray(4)

    /**
     * Strict real-world natural habitat gating per Sanctuary locale so NO out-of-habitat animals appear
     * and every biome hosts a rich, ecologically authentic wildlife community!
     */
    fun isAnimalActiveInBiome(ag: AnimalStructuralGraph, biome: GroveBiomeEnvironment): Boolean {
        val spId = ag.species.speciesId.lowercase(java.util.Locale.US)
        return when {
            // Tropical Mesoamerican Rainforest exclusive (Anaconda, Puma, White-Nosed Coati)
            spId.contains("eunectes") -> biome == GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID
            spId.contains("puma") -> biome == GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID
            spId.contains("nasua") -> biome == GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID
            // Desert & Red Rock Canyon exclusive (Roadrunner, Desert Coyote, Black-Tailed Jackrabbit, Desert Kit Fox, Sonoran Desert Tortoise)
            spId.contains("canis_latrans") -> biome == GroveBiomeEnvironment.SONORAN_ARID_DESERT ||
                biome == GroveBiomeEnvironment.RED_ROCK_CANYON_MESA
            spId.contains("jackrabbit") -> biome == GroveBiomeEnvironment.SONORAN_ARID_DESERT ||
                biome == GroveBiomeEnvironment.RED_ROCK_CANYON_MESA ||
                biome == GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE
            spId.contains("geococcyx") -> biome == GroveBiomeEnvironment.SONORAN_ARID_DESERT ||
                biome == GroveBiomeEnvironment.RED_ROCK_CANYON_MESA
            spId.contains("vulpes_macrotis") -> biome == GroveBiomeEnvironment.SONORAN_ARID_DESERT ||
                biome == GroveBiomeEnvironment.RED_ROCK_CANYON_MESA ||
                biome == GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE ||
                biome == GroveBiomeEnvironment.NILE_GIZA_LIMESTONE_PLATEAU
            spId.contains("gopherus") -> biome == GroveBiomeEnvironment.SONORAN_ARID_DESERT ||
                biome == GroveBiomeEnvironment.RED_ROCK_CANYON_MESA
            // African Savanna & Nile edge adapted fauna
            spId.contains("aepyceros") || spId.contains("savanna_hare") ->
                biome == GroveBiomeEnvironment.AFRICAN_ACACIA_SAVANNA
            spId.contains("lupulella") || spId.contains("stigmochelys") || spId.contains("balearica") ->
                biome == GroveBiomeEnvironment.AFRICAN_ACACIA_SAVANNA ||
                    biome == GroveBiomeEnvironment.NILE_GIZA_LIMESTONE_PLATEAU
            // India (Meghalaya Living Root Forest & Deccan Carved Temple) + Jiangnan peafowl/deer
            spId.contains("axis_chital") || spId.contains("pavo_cristatus") ->
                biome == GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST ||
                    biome == GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE ||
                    biome == GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY
            spId.contains("bengalensis") || spId.contains("geochelone") ->
                biome == GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST ||
                    biome == GroveBiomeEnvironment.DECCAN_CARVED_STONE_TEMPLE
            // Kyoto Bamboo Grove exclusive Sika Deer
            spId.contains("cervus_nippon") -> biome == GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE
            // Patagonia Glacial Fjord exclusive Guanaco
            spId.contains("lama_guanicoe") -> biome == GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD
            // Alpine Mountain River & Patagonia Glacial Fjord cold-mountain fauna (Culpeo Fox & Snowshoe Hare)
            spId.contains("lycalopex") -> biome == GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD ||
                biome == GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER
            spId.contains("lepus") -> biome == GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD ||
                biome == GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER
            // Coastal Estuary, Cypress Bayou & PNW Riparian River Otters
            spId.contains("lontra") -> biome == GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW ||
                biome == GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU ||
                biome == GroveBiomeEnvironment.PNW_SANCTUARY_FOREST
            // Bayou & Coastal Estuary Snowy Great Egret
            spId.contains("ardea_alba") -> biome == GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU ||
                biome == GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW
            // Pacific Northwest / Temperate Conifer Woodland Douglas Squirrels
            spId.contains("tamiasciurus") -> biome == GroveBiomeEnvironment.PNW_SANCTUARY_FOREST ||
                biome == GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER ||
                biome == GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW ||
                biome == GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE ||
                biome == GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS ||
                biome == GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY ||
                biome == GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY
            // Columbian Black-Tailed Deer / woodland deer
            spId.contains("odocoileus") -> biome == GroveBiomeEnvironment.PNW_SANCTUARY_FOREST ||
                biome == GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER ||
                biome == GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW ||
                biome == GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS ||
                biome == GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY ||
                biome == GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND
            // Cascade Red Fox
            spId.contains("vulpes") -> biome == GroveBiomeEnvironment.PNW_SANCTUARY_FOREST ||
                biome == GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER ||
                biome == GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE ||
                biome == GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS ||
                biome == GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY ||
                biome == GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND ||
                biome == GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY
            // Cottontail Rabbit / hare niche
            spId.contains("sylvilagus") -> biome == GroveBiomeEnvironment.PNW_SANCTUARY_FOREST ||
                biome == GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW ||
                biome == GroveBiomeEnvironment.SONORAN_ARID_DESERT ||
                biome == GroveBiomeEnvironment.RED_ROCK_CANYON_MESA ||
                biome == GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU ||
                biome == GroveBiomeEnvironment.SALISBURY_CHALK_MEGALITH_DOWNS ||
                biome == GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND ||
                biome == GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE ||
                biome == GroveBiomeEnvironment.DORDOGNE_KARST_CAVE_VALLEY
            // Riparian Garter Snake
            spId.contains("thamnophis") -> biome == GroveBiomeEnvironment.PNW_SANCTUARY_FOREST ||
                biome == GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW ||
                biome == GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU ||
                biome == GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE ||
                biome == GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY
            // Western Pond Turtle
            spId.contains("actinemys") -> biome == GroveBiomeEnvironment.PNW_SANCTUARY_FOREST ||
                biome == GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER ||
                biome == GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW ||
                biome == GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE ||
                biome == GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU ||
                biome == GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID ||
                biome == GroveBiomeEnvironment.AEGEAN_OLIVE_MARBLE_HEADLAND ||
                biome == GroveBiomeEnvironment.JIANGNAN_MULBERRY_PRINT_VALLEY ||
                biome == GroveBiomeEnvironment.NILE_GIZA_LIMESTONE_PLATEAU
            // Barred Owl (Strix varia) & Canyon Barn Owl (Tyto alba)
            spId.contains("strix_varia") || spId.contains("tyto_alba") ->
                GroveWalkableStairsAndPerchedOwl.isOwlActiveInBiome(spId, biome)
            // Great Blue Heron (wetlands, rivers, estuaries, bayou, jungle — never arid desert, mesa, or dry steppe)
            spId.contains("ardea") -> biome != GroveBiomeEnvironment.SONORAN_ARID_DESERT &&
                biome != GroveBiomeEnvironment.RED_ROCK_CANYON_MESA &&
                biome != GroveBiomeEnvironment.ANATOLIAN_LIMESTONE_STEPPE
            else -> true
        }
    }

    /**
     * Builds the agile desert-cursorial **Greater Roadrunner (`geococcyx_californianus`)** exclusive to
     * `SONORAN_ARID_DESERT` and `RED_ROCK_CANYON_MESA`: streaked brown/buff plumage, shaggy dark crest,
     * decurved bill, long white-tipped cocked tail rudder, and fast cursorial zygodactyl stride.
     */
    fun buildGreaterRoadrunner(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
    ): AnimalStructuralGraph {
        val spec = AnimalSpeciesParameters(
            speciesId = "geococcyx_californianus",
            commonName = "Greater Roadrunner",
            coatType = CoatMorphologyType.FEATHER_PLUMAGE,
            adultShoulderHeightM = 0.28f,
            adultBodyMassKg = 0.36f,
            baseWalkSpeedMps = 1.85f,
            trotOrCruiseSpeedMps = 4.90f,
            maxSprintOrFlightSpeedMps = 8.90f,
            coatInsulationConductanceWPerM2K = 2.4f,
            adultSurfaceAreaM2 = 0.16f,
            hasLoadBearingLimbs = true,
            hasAerodynamicWings = false,
            canSwim = false,
            primaryCoatArgb = 0xFF7B5B3E.toInt(),
            accentCoatArgb = 0xFFE5D2B5.toInt(),
        )
        val phys = PhysiologyState(isEndotherm = true, targetCoreTempC = 41.1f, maxEnergyJoules = 28000.0)
        val g = AnimalStructuralGraph(animalId, displayName, spec, phys, 1.0f, startX, startZ)

        // 0=KeelSternum, 1=PelvisTailRudder, 2=CervicalLower, 3=HeadBill, 4..5=ShortLeftWing, 6..7=ShortRightWing, 8..9=LeftLeg, 10..11=RightLeg
        g.addBone(BoneNode(0, "keel_sternum_root", StructuralNodeType.SKELETON_ROOT, -1, 0.96f, 0.12f, 0f, 0.19f, 0.044f, densityKgPerM3 = 760f))
        g.addBone(BoneNode(1, "pelvis_tail", StructuralNodeType.VERTEBRA, 0, -0.96f, 0.24f, 0f, 0.28f, 0.026f, densityKgPerM3 = 740f))
        g.addBone(BoneNode(2, "cervical_s_lower", StructuralNodeType.VERTEBRA, 0, 0.62f, 0.78f, 0f, 0.13f, 0.020f, densityKgPerM3 = 740f))
        g.addBone(BoneNode(3, "cervical_head_bill", StructuralNodeType.BONE, 2, 0.94f, 0.18f, 0f, 0.14f, 0.022f, densityKgPerM3 = 740f))

        g.addBone(BoneNode(4, "left_wing_humerus", StructuralNodeType.BONE, 0, -0.35f, 0.04f, -0.93f, 0.14f, 0.018f, limbGroupIndex = 4))
        g.addBone(BoneNode(5, "left_wing_primaries", StructuralNodeType.APPENDAGE_TIP, 4, -0.42f, -0.02f, -0.90f, 0.16f, 0.014f, limbGroupIndex = 4))
        g.addBone(BoneNode(6, "right_wing_humerus", StructuralNodeType.BONE, 0, -0.35f, 0.04f, 0.93f, 0.14f, 0.018f, limbGroupIndex = 5))
        g.addBone(BoneNode(7, "right_wing_primaries", StructuralNodeType.APPENDAGE_TIP, 6, -0.42f, -0.02f, 0.90f, 0.16f, 0.014f, limbGroupIndex = 5))

        g.addBone(BoneNode(8, "left_tibiotarsus", StructuralNodeType.BONE, 1, 0.12f, -0.99f, -0.06f, 0.17f, 0.015f, limbGroupIndex = 0))
        g.addBone(BoneNode(9, "left_tarsus_toes", StructuralNodeType.APPENDAGE_TIP, 8, -0.05f, -0.99f, 0f, 0.17f, 0.011f, isGroundContactTip = true, limbGroupIndex = 0))
        g.addBone(BoneNode(10, "right_tibiotarsus", StructuralNodeType.BONE, 1, 0.12f, -0.99f, 0.06f, 0.17f, 0.015f, limbGroupIndex = 1))
        g.addBone(BoneNode(11, "right_tarsus_toes", StructuralNodeType.APPENDAGE_TIP, 10, -0.05f, -0.99f, 0f, 0.17f, 0.011f, isGroundContactTip = true, limbGroupIndex = 1))

        g.addJoint(JointNode(0, "furcula_coracoid_ring", 0, 1, JointType.ELASTIC, -0.10f, 0.10f, isClosedLoopConstraint = true))
        g.addJoint(JointNode(1, "cervical_base_joint", 0, 2, JointType.BALL_AND_SOCKET, -0.85f, 0.70f))
        g.addJoint(JointNode(2, "cervical_head_strike_joint", 2, 3, JointType.HINGE, -0.95f, 0.60f))
        g.addJoint(JointNode(3, "left_wing_shoulder", 0, 4, JointType.BALL_AND_SOCKET, -0.35f, 0.35f))
        g.addJoint(JointNode(4, "left_wing_wrist", 4, 5, JointType.HINGE, -0.35f, 0.30f))
        g.addJoint(JointNode(5, "right_wing_shoulder", 0, 6, JointType.BALL_AND_SOCKET, -0.35f, 0.35f))
        g.addJoint(JointNode(6, "right_wing_wrist", 6, 7, JointType.HINGE, -0.35f, 0.30f))
        g.addJoint(JointNode(7, "left_hip_sprint", 1, 8, JointType.HINGE, -1.05f, 1.05f))
        g.addJoint(JointNode(8, "left_intertarsal_mid_hinge", 8, 9, JointType.HINGE, -1.25f, 0.25f))
        g.addJoint(JointNode(9, "right_hip_sprint", 1, 10, JointType.HINGE, -1.05f, 1.05f))
        g.addJoint(JointNode(10, "right_intertarsal_mid_hinge", 10, 11, JointType.HINGE, -1.25f, 0.25f))
        return g
    }

    /**
     * Builds the ~52 kg, 20-bone articulated **Mesoamerican Puma (`puma_concolor`)** exclusive to the
     * Tropical Jungle Pyramid river corridor, with stalking feline musculature, whiskers, rounded black-backed
     * ears, and long black-tipped balancing tail.
     */
    fun buildMesoamericanPuma(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
    ): AnimalStructuralGraph {
        val spec = AnimalSpeciesParameters(
            speciesId = "puma_concolor",
            commonName = "Mesoamerican Puma",
            coatType = CoatMorphologyType.FUR_PELAGE,
            adultShoulderHeightM = 0.64f,
            adultBodyMassKg = 52.0f,
            baseWalkSpeedMps = 1.25f,
            trotOrCruiseSpeedMps = 3.20f,
            maxSprintOrFlightSpeedMps = 8.40f,
            coatInsulationConductanceWPerM2K = 2.6f,
            adultSurfaceAreaM2 = 1.42f,
            hasLoadBearingLimbs = true,
            hasAerodynamicWings = false,
            canSwim = true,
            primaryCoatArgb = 0xFFC68E4E.toInt(),
            accentCoatArgb = 0xFFF3E4CA.toInt(),
        )
        val phys = PhysiologyState(isEndotherm = true, targetCoreTempC = 38.6f, maxEnergyJoules = 380000.0)
        val g = AnimalStructuralGraph(animalId, displayName, spec, phys, 1.0f, startX, startZ)

        // Axial skeleton (0..4): long lithe feline spine, powerful shoulders, short blunt cougar muzzle
        g.addBone(BoneNode(0, "pelvis_root", StructuralNodeType.SKELETON_ROOT, -1, 1f, 0f, 0f, 0.22f, 0.115f))
        g.addBone(BoneNode(1, "lumbar_spine", StructuralNodeType.VERTEBRA, 0, 1f, 0.03f, 0f, 0.30f, 0.105f))
        g.addBone(BoneNode(2, "thoracic_ribcage", StructuralNodeType.VERTEBRA, 1, 1f, -0.02f, 0f, 0.32f, 0.135f))
        g.addBone(BoneNode(3, "cervical_neck", StructuralNodeType.VERTEBRA, 2, 0.85f, 0.42f, 0f, 0.20f, 0.088f))
        g.addBone(BoneNode(4, "puma_skull_muzzle", StructuralNodeType.BONE, 3, 0.96f, -0.10f, 0f, 0.18f, 0.074f))

        g.addJoint(JointNode(0, "lumbar_joint", 0, 1, JointType.SPINAL_COUPLING, -0.36f, 0.36f))
        g.addJoint(JointNode(1, "thoracic_joint", 1, 2, JointType.SPINAL_COUPLING, -0.30f, 0.30f))
        g.addJoint(JointNode(2, "cervical_joint", 2, 3, JointType.BALL_AND_SOCKET, -0.85f, 0.65f))
        g.addJoint(JointNode(3, "atlanto_muzzle_joint", 3, 4, JointType.SADDLE, -0.60f, 0.55f))
        g.addJoint(JointNode(4, "thoracic_sling_loop", 1, 2, JointType.ELASTIC, -0.08f, 0.08f, isClosedLoopConstraint = true))

        // 4 Muscular Feline Limbs (ids 5..16)
        val limbNames = arrayOf("front_left", "front_right", "hind_left", "hind_right")
        val pIds = intArrayOf(2, 2, 0, 0)
        for (L in 0 until 4) {
            val uId = 5 + L * 3
            val mId = 6 + L * 3
            val pawId = 7 + L * 3
            val lat = if (L % 2 == 0) -0.15f else 0.15f
            val isHind = (L >= 2)
            g.addBone(BoneNode(uId, "${limbNames[L]}_upper", StructuralNodeType.BONE, pIds[L], 0.05f, -0.98f, lat, if (isHind) 0.27f else 0.25f, 0.068f, limbGroupIndex = L))
            g.addBone(BoneNode(mId, "${limbNames[L]}_mid", StructuralNodeType.BONE, uId, -0.06f, -0.98f, 0f, if (isHind) 0.25f else 0.24f, 0.048f, limbGroupIndex = L))
            g.addBone(BoneNode(pawId, "${limbNames[L]}_paw", StructuralNodeType.APPENDAGE_TIP, mId, 0.12f, -0.98f, 0f, if (isHind) 0.16f else 0.15f, 0.036f, isGroundContactTip = true, limbGroupIndex = L))

            val j0 = g.joints.size
            g.addJoint(JointNode(j0, "${limbNames[L]}_hip_shoulder", pIds[L], uId, JointType.BALL_AND_SOCKET, -0.95f, 0.95f))
            val j1 = g.joints.size
            g.addJoint(JointNode(j1, "${limbNames[L]}_mid_hinge", uId, mId, JointType.HINGE, -1.42f, 0.18f))
            val j2 = g.joints.size
            g.addJoint(JointNode(j2, "${limbNames[L]}_wrist_ankle", mId, pawId, JointType.HINGE, -0.72f, 0.72f))
            if (L % 2 == 1) g.addEdge(uId - 3, uId, EdgeType.SYMMETRY)

            g.addActuator(
                ActuatorNode(
                    id = g.actuators.size,
                    name = "${limbNames[L]}_biceps_femoris_extensor",
                    type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                    origins = listOf(MuscleAttachmentPoint(pIds[L], 0.7f, 0.055f)),
                    insertions = listOf(MuscleAttachmentPoint(mId, 0.7f, 0.042f), MuscleAttachmentPoint(pawId, 0.85f, 0.030f)),
                    crossedJointIds = intArrayOf(j0, j1, j2),
                    adultMaxForceN = 1480f,
                    adultOptimalLengthM = 0.34f,
                    actionSign = 1.0f,
                ),
            )
            g.addActuator(
                ActuatorNode(
                    id = g.actuators.size,
                    name = "${limbNames[L]}_iliopsoas_flexor",
                    type = ActuatorType.SKELETAL_MUSCLE,
                    origins = listOf(MuscleAttachmentPoint(pIds[L], 0.45f, 0.046f)),
                    insertions = listOf(MuscleAttachmentPoint(mId, 0.38f, 0.035f), MuscleAttachmentPoint(pawId, 0.45f, 0.025f)),
                    crossedJointIds = intArrayOf(j0, j1, j2),
                    adultMaxForceN = 980f,
                    adultOptimalLengthM = 0.30f,
                    actionSign = -1.0f,
                ),
            )
            g.addLigament(
                PassiveLigamentNode(
                    id = g.ligaments.size,
                    name = "${limbNames[L]}_feline_achilles_ligament",
                    crossedJointId = j1,
                    originBoneId = uId,
                    originAlongBone = 0.78f,
                    insertionBoneId = pawId,
                    insertionAlongBone = 0.35f,
                    neutralAngleRad = -0.38f,
                    slackHalfBandRad = 0.28f,
                    stiffnessNmPerRad = 62.0f,
                ),
            )
        }

        // 3-Bone Long Muscular Puma Tail (ids 17, 18, 19)
        g.addBone(BoneNode(17, "caudal_tail_1", StructuralNodeType.VERTEBRA, 0, -0.92f, -0.18f, 0f, 0.22f, 0.030f))
        g.addBone(BoneNode(18, "caudal_tail_2", StructuralNodeType.VERTEBRA, 17, -0.90f, -0.22f, 0f, 0.22f, 0.026f))
        g.addBone(BoneNode(19, "caudal_tail_3", StructuralNodeType.APPENDAGE_TIP, 18, -0.88f, -0.10f, 0f, 0.20f, 0.022f))
        val jt1 = g.joints.size
        g.addJoint(JointNode(jt1, "caudal_joint_1", 0, 17, JointType.BALL_AND_SOCKET, -0.58f, 0.58f))
        val jt2 = g.joints.size
        g.addJoint(JointNode(jt2, "caudal_joint_2", 17, 18, JointType.SPINAL_COUPLING, -0.55f, 0.55f))
        val jt3 = g.joints.size
        g.addJoint(JointNode(jt3, "caudal_joint_3", 18, 19, JointType.SPINAL_COUPLING, -0.55f, 0.55f))

        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "sacrocaudalis_puma_tail_levator",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.2f, 0.036f)),
                insertions = listOf(MuscleAttachmentPoint(18, 0.5f, 0.026f), MuscleAttachmentPoint(19, 0.5f, 0.022f)),
                crossedJointIds = intArrayOf(jt1, jt2, jt3),
                adultMaxForceN = 280f,
                adultOptimalLengthM = 0.34f,
                actionSign = 1.0f,
            ),
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "puma_longissimus_dorsi_extensor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.4f, 0.068f)),
                insertions = listOf(MuscleAttachmentPoint(1, 0.65f, 0.060f), MuscleAttachmentPoint(2, 0.68f, 0.064f)),
                crossedJointIds = intArrayOf(0, 1, 4),
                adultMaxForceN = 1260f,
                adultOptimalLengthM = 0.42f,
                actionSign = 1.0f,
            ),
        )

        SanctuaryAnimalFactory.populateStandardSensorySuite(g, headBoneId = 4, rootBoneId = 0, visionRange = 28.0f, smellRange = 24.0f)
        g.applyDevelopmentalMaturity(1.0f)
        return g
    }

    /**
     * Builds the unmistakable ~4.16 m, 54.0 kg, 16-segment articulated 3D **Green Anaconda (`eunectes_murinus`)**
     * patrolling and swimming between the Reflecting Pond East Shore and the Sanctuary Courtyard West Steps!
     */
    fun buildGreenAnaconda(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
    ): AnimalStructuralGraph {
        val spec = AnimalSpeciesParameters(
            speciesId = "eunectes_murinus",
            commonName = "Green Anaconda",
            coatType = CoatMorphologyType.ECTOTHERM_SCALES,
            adultShoulderHeightM = 0.115f,
            adultBodyMassKg = 54.0f,
            baseWalkSpeedMps = 0.62f,
            trotOrCruiseSpeedMps = 0.92f,
            maxSprintOrFlightSpeedMps = 1.65f,
            coatInsulationConductanceWPerM2K = 5.6f,
            adultSurfaceAreaM2 = 1.48f,
            hasLoadBearingLimbs = false,
            hasAerodynamicWings = false,
            canSwim = true,
            primaryCoatArgb = 0xFF3E6135.toInt(), // Deep olive-emerald boa scales
            accentCoatArgb = 0xFFD9C074.toInt(),  // Golden-ochre ventral & ocelli rim countershading
        )
        val phys = PhysiologyState(isEndotherm = false, targetCoreTempC = 25.5f, maxEnergyJoules = 260000.0)
        phys.bodyTemperatureD = 23.8
        val g = AnimalStructuralGraph(animalId, displayName, spec, phys, 1.0f, startX, startZ)
        g.headingRad = -0.65f

        // 28 Articulated High-DOF Vertebral Segments (`28 * 0.16 m = 4.48 m` full-scale Green Anaconda with 27 2-DOF spinal joints!)
        // Heavy muscular mid-body girth (`radiusM = 0.096 m`) tapering smoothly to independent cervical neck & prehensile tail!
        g.addBone(
            BoneNode(
                id = 0,
                name = "boa_cranium_jaw_root",
                nodeType = StructuralNodeType.SKELETON_ROOT,
                parentBoneId = -1,
                restDirX = 1f, restDirY = 0f, restDirZ = 0f,
                adultLengthM = 0.19f,
                baseRadiusM = 0.068f,
                isGroundContactTip = true,
            )
        )
        for (seg in 1..27) {
            val u = seg.toFloat() / 27.0f
            val girthProfile = when {
                u < 0.14f -> 0.70f + 2.05f * u
                u < 0.64f -> 1.00f + 0.08f * sin(((u - 0.14f) / 0.50f) * PI.toFloat())
                else -> (1.0f - ((u - 0.64f) / 0.36f) * 0.78f).coerceAtLeast(0.18f)
            }
            val segLen = if (seg <= 22) 0.165f else 0.142f
            val segRad = (0.096f * girthProfile).coerceIn(0.017f, 0.104f)
            g.addBone(
                BoneNode(
                    id = seg,
                    name = "anaconda_vertebra_$seg",
                    nodeType = StructuralNodeType.VERTEBRA,
                    parentBoneId = seg - 1,
                    restDirX = -1f, restDirY = 0f, restDirZ = 0f,
                    adultLengthM = segLen,
                    baseRadiusM = segRad,
                    isGroundContactTip = true,
                )
            )
            g.addJoint(
                JointNode(
                    id = seg - 1,
                    name = "anaconda_spinal_joint_$seg",
                    proximalBoneId = seg - 1,
                    distalBoneId = seg,
                    type = JointType.SPINAL_COUPLING,
                    lowerLimitX = -0.34f, upperLimitX = 0.34f,
                    lowerLimitY = -0.82f, upperLimitY = 0.82f,
                )
            )
        }

        // 9 Bilateral Dextral (+1) & Sinistral (-1) Epaxial / Costocutaneous Constrictor & Rectilinear Muscle Chains
        // spanning ALL 27 spinal joints (`0..26`) from cranial jaw/neck to prehensile tail tip!
        for (m in 0 until 9) {
            val j0 = m * 3
            val j1 = (j0 + 1).coerceAtMost(26)
            val j2 = (j0 + 2).coerceAtMost(26)
            val bStart = j0
            val bMid = (j0 + 2).coerceAtMost(27)
            val bEnd = (j0 + 3).coerceAtMost(27)
            val taperForce = (680f * (1.0f - 0.065f * m)).coerceAtLeast(260f)
            g.addActuator(
                ActuatorNode(
                    id = g.actuators.size,
                    name = "anaconda_semispinalis_iliocostalis_dextral_$m",
                    type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                    origins = listOf(MuscleAttachmentPoint(bStart, 0.5f, 0.068f)),
                    insertions = listOf(
                        MuscleAttachmentPoint(bMid, 0.5f, 0.072f),
                        MuscleAttachmentPoint(bEnd, 0.65f, 0.058f),
                    ),
                    crossedJointIds = intArrayOf(j0, j1, j2),
                    adultMaxForceN = taperForce,
                    adultOptimalLengthM = 0.78f,
                    actionSign = 1.0f,
                )
            )
            g.addActuator(
                ActuatorNode(
                    id = g.actuators.size,
                    name = "anaconda_costocutaneous_obliquus_sinistral_$m",
                    type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                    origins = listOf(MuscleAttachmentPoint(bStart, 0.45f, 0.064f)),
                    insertions = listOf(
                        MuscleAttachmentPoint(bMid, 0.55f, 0.068f),
                        MuscleAttachmentPoint(bEnd, 0.60f, 0.054f),
                    ),
                    crossedJointIds = intArrayOf(j0, j1, j2),
                    adultMaxForceN = taperForce,
                    adultOptimalLengthM = 0.78f,
                    actionSign = -1.0f,
                )
            )
        }

        g.addSensor(SensorNode(0, SensorType.VISION, 0, 16.0f, fieldOfViewRad = 2.6f, noiseStd = 0.03f))
        g.addSensor(SensorNode(1, SensorType.SMELL, 0, 24.0f, fieldOfViewRad = 6.28f, noiseStd = 0.03f))
        g.addSensor(SensorNode(2, SensorType.TEMPERATURE, 0, 8.5f, fieldOfViewRad = 2.4f, noiseStd = 0.02f)) // Labial IR pit organs!
        g.addSensor(SensorNode(3, SensorType.TOUCH, 0, 2.5f, fieldOfViewRad = 6.28f, noiseStd = 0.02f))
        g.addSensor(SensorNode(4, SensorType.HYDRATION, 0, 0.3f, fieldOfViewRad = 6.28f, noiseStd = 0.01f))
        g.addSensor(SensorNode(5, SensorType.ENERGY_RESERVE, 0, 0.3f, fieldOfViewRad = 6.28f, noiseStd = 0.01f))
        g.applyDevelopmentalMaturity(1.0f)
        return g
    }

    /**
     * Renders the Green Anaconda's signature 22 dark-obsidian-rimmed golden-ochre dorsal saddle ocelli blotches,
     * lateral golden eye-spots, wet dermal specular highlight ridge, sculpted 3D triangular boa wedge skull,
     * dark post-orbital temporal stripe, labial infrared heat-pit row, amber slit eyes, and flicking forked tongue!
     */
    fun drawGreenAnacondaDorsalOcelliAndBoaHead(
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
        val nb = ag.bones.size
        if (nb < 6) return
        fillPaint.shader = null
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND

        // 1) Alternating Dark-Obsidian & Golden-Ochre Dorsal Saddle Blotches + Lateral Ocelli along all 16 Vertebrae!
        for (i in 1 until nb) {
            if (!visArr[i]) continue
            val sc = scArr[i].coerceIn(0.10f, 4.5f)
            val radPx = max(2.2f, ag.bones[i].radiusM * 32f * d * sc)
            val bdx = sx1[i] - sx0[i]
            val bdy = sy1[i] - sy0[i]
            val bLen = sqrt(bdx * bdx + bdy * bdy).coerceAtLeast(1f)
            val ux = bdx / bLen
            val uy = bdy / bLen
            val nx = -uy
            val ny = ux

            // Continuous wet olive-gold dorsal specular ridge highlight
            linePaint.color = Color.argb((envAlpha * 0.46f).toInt(), 188, 214, 142)
            linePaint.strokeWidth = max(1.0f, radPx * 0.24f)
            canvas.drawLine(sx0[i] - nx * radPx * 0.18f, sy0[i] - ny * radPx * 0.18f, sx1[i] - nx * radPx * 0.18f, sy1[i] - ny * radPx * 0.18f, linePaint)

            // 1..2 bold oval boa dorsal saddle blotches per vertebra
            val blotches = if (i in 2..11) 2 else 1
            for (b in 0 until blotches) {
                val u = if (blotches == 1) 0.5f else (0.28f + 0.46f * b)
                val cx = sx0[i] * (1f - u) + sx1[i] * u
                val cy = sy0[i] * (1f - u) + sy1[i] * u
                val alt = ((i * 2 + b) % 2 == 0) 
                val offN = (if (alt) 0.12f else -0.10f) * radPx
                val bx = cx + nx * offN
                val by = cy + ny * offN
                val rx = radPx * 0.62f
                val ry = radPx * 0.44f

                // Outer obsidian-black boa saddle ring
                saddlePath.reset()
                saddlePath.moveTo(bx - ux * rx, by - uy * rx)
                saddlePath.quadTo(bx + nx * ry * 1.25f, by + ny * ry * 1.25f, bx + ux * rx, by + uy * rx)
                saddlePath.quadTo(bx - nx * ry * 1.25f, by - ny * ry * 1.25f, bx - ux * rx, by - uy * rx)
                saddlePath.close()
                fillPaint.color = Color.argb((envAlpha * 0.88f).toInt(), 20, 26, 18)
                canvas.drawPath(saddlePath, fillPaint)

                // Inner warm golden-ochre ocellus core
                fillPaint.color = Color.argb((envAlpha * 0.80f).toInt(), 196, 164, 72)
                canvas.drawCircle(bx, by, max(1.0f, radPx * 0.24f), fillPaint)

                // Ventrolateral golden-rimmed dark eye-spot (`ocellus`)
                if (radPx >= 4.0f * d) {
                    val lx = cx + nx * radPx * 0.58f
                    val ly = cy + ny * radPx * 0.58f
                    fillPaint.color = Color.argb((envAlpha * 0.82f).toInt(), 224, 192, 96)
                    canvas.drawCircle(lx, ly, radPx * 0.22f, fillPaint)
                    fillPaint.color = Color.argb((envAlpha * 0.90f).toInt(), 22, 24, 18)
                    canvas.drawCircle(lx, ly, radPx * 0.12f, fillPaint)
                }
            }
        }

        // 2) Sculpted 3D Triangular Green Anaconda Wedge Head (`bone 0`: start = neck base, end = snout apex!)
        if (visArr[0]) {
            val scH = scArr[0].coerceIn(0.12f, 4.5f)
            val neckX = sx0[0]; val neckY = sy0[0]
            val snoutX = sx1[0]; val snoutY = sy1[0]
            val hdx = snoutX - neckX
            val hdy = snoutY - neckY
            val hLen = max(4.5f * d, sqrt(hdx * hdx + hdy * hdy))
            val ux = if (abs(hdx) + abs(hdy) > 0.5f) hdx / hLen else 1f
            val uy = if (abs(hdx) + abs(hdy) > 0.5f) hdy / hLen else 0f
            val nx = -uy
            val ny = ux
            val jawHalfW = max(3.6f * d, 0.088f * 32f * d * scH)
            val snoutHalfW = jawHalfW * 0.46f

            // Broad flared temporal masseter jaw corners -> blunt rounded boa rostral snout
            val jawLx = neckX + ux * hLen * 0.22f + nx * jawHalfW
            val jawLy = neckY + uy * hLen * 0.22f + ny * jawHalfW
            val jawRx = neckX + ux * hLen * 0.22f - nx * jawHalfW
            val jawRy = neckY + uy * hLen * 0.22f - ny * jawHalfW
            val tipLx = snoutX + nx * snoutHalfW
            val tipLy = snoutY + ny * snoutHalfW
            val tipRx = snoutX - nx * snoutHalfW
            val tipRy = snoutY - ny * snoutHalfW

            headPath.reset()
            headPath.moveTo(neckX + nx * jawHalfW * 0.62f, neckY + ny * jawHalfW * 0.62f)
            headPath.lineTo(jawLx, jawLy)
            headPath.lineTo(tipLx, tipLy)
            headPath.quadTo(snoutX + ux * snoutHalfW * 0.65f, snoutY + uy * snoutHalfW * 0.65f, tipRx, tipRy)
            headPath.lineTo(jawRx, jawRy)
            headPath.lineTo(neckX - nx * jawHalfW * 0.62f, neckY - ny * jawHalfW * 0.62f)
            headPath.close()

            fillPaint.color = Color.argb(envAlpha, 58, 92, 48)
            canvas.drawPath(headPath, fillPaint)
            linePaint.color = Color.argb(envAlpha, 24, 38, 20)
            linePaint.strokeWidth = max(1.0f, 1.25f * d)
            canvas.drawPath(headPath, linePaint)

            // Signature Eunectes murinus black-bordered orange-gold post-orbital temporal stripe!
            for (side in intArrayOf(-1, 1)) {
                val eyeX = neckX * 0.36f + snoutX * 0.64f + nx * side * jawHalfW * 0.46f
                val eyeY = neckY * 0.36f + snoutY * 0.64f + ny * side * jawHalfW * 0.46f
                val jCornerX = neckX + ux * hLen * 0.16f + nx * side * jawHalfW * 0.88f
                val jCornerY = neckY + uy * hLen * 0.16f + ny * side * jawHalfW * 0.88f

                linePaint.color = Color.argb(envAlpha, 218, 146, 48)
                linePaint.strokeWidth = max(1.3f, jawHalfW * 0.26f)
                canvas.drawLine(eyeX, eyeY, jCornerX, jCornerY, linePaint)
                linePaint.color = Color.argb(envAlpha, 18, 22, 16)
                linePaint.strokeWidth = max(0.8f, jawHalfW * 0.13f)
                canvas.drawLine(eyeX, eyeY + ny * 0.8f * d, jCornerX, jCornerY + ny * 0.8f * d, linePaint)

                // Dorsal-set golden-amber boa eye + vertical elliptical pupil + specular catchlight
                val eyeR = max(1.45f, 0.017f * 32f * d * scH)
                fillPaint.color = 0xFFE6A82E.toInt()
                canvas.drawCircle(eyeX, eyeY, eyeR, fillPaint)
                fillPaint.color = 0xFF101410.toInt()
                canvas.drawLine(eyeX - nx * eyeR * 0.72f, eyeY - ny * eyeR * 0.72f, eyeX + nx * eyeR * 0.72f, eyeY + ny * eyeR * 0.72f, linePaint)
                fillPaint.color = 0xF2FFFFFF.toInt()
                canvas.drawCircle(eyeX + ux * eyeR * 0.25f, eyeY - eyeR * 0.25f, max(0.65f, eyeR * 0.34f), fillPaint)
            }

            // Labial infrared thermoreceptor pit organs along rostral upper lip
            if (jawHalfW >= 5.0f * d) {
                fillPaint.color = Color.argb(envAlpha, 20, 26, 18)
                for (pit in -2..2) {
                    val px = snoutX + nx * pit * (snoutHalfW * 0.42f) - ux * 1.1f * d
                    val py = snoutY + ny * pit * (snoutHalfW * 0.42f) - uy * 1.1f * d
                    canvas.drawCircle(px, py, max(0.65f, 0.85f * d), fillPaint)
                }
            }

            // Periodic crimson-black vomeronasal forked tongue flick!
            val flickCycle = simTimeSec % 2.4f
            if (flickCycle < 0.65f) {
                val ext = 0.55f + 0.45f * sin(flickCycle * 14.0f)
                val tLen = max(4.5f * d, 0.11f * 32f * d * scH) * ext
                val forkX = snoutX + ux * tLen
                val forkY = snoutY + uy * tLen
                linePaint.color = 0xFFC62828.toInt()
                linePaint.strokeWidth = max(1.0f, 1.15f * d)
                canvas.drawLine(snoutX, snoutY, forkX, forkY, linePaint)
                val tineL = tLen * 0.42f
                canvas.drawLine(forkX, forkY, forkX + (ux * 0.76f + nx * 0.54f) * tineL, forkY + (uy * 0.76f + ny * 0.54f) * tineL, linePaint)
                canvas.drawLine(forkX, forkY, forkX + (ux * 0.76f - nx * 0.54f) * tineL, forkY + (uy * 0.76f - ny * 0.54f) * tineL, linePaint)
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }

    /**
     * Enhances ALL existing Sanctuary animal models (Deer, Fawn, Cascade Red Fox, Meadow Cottontail Bunny,
     * Great Blue Heron, Sanctuary Raven) with high-clarity anatomical landmarks so every species is vivid at a glance!
     */
    fun drawUpgradedFaunaLandmarks(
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
        val spId = ag.species.speciesId
        val nb = ag.bones.size
        if (nb < 4) return
        fillPaint.shader = null
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND

        // 1) Avian Upgrades: Folded two-tier wing covert shields, Heron streaked S-neck plumes & Raven throat hackles!
        if (spId.contains("ardea") || spId.contains("corvus")) {
            val isHeron = spId.contains("ardea")
            if (visArr[0] && visArr[1]) {
                val scB = scArr[0].coerceIn(0.10f, 2.6f)
                val bx0 = sx0[0]; val by0 = sy0[0]
                val bx1 = sx1[1]; val by1 = sy1[1]
                val wingR = (if (isHeron) 0.105f else 0.068f) * 32f * d * scB
                // Layered folded wing-covert shield on torso flank when standing/perched
                if (ag.avianFlightState == AvianFlightActivityState.STANDING || ag.avianFlightState == AvianFlightActivityState.PERCHED) {
                    saddlePath.reset()
                    saddlePath.moveTo(bx1, by1 - wingR * 0.35f)
                    saddlePath.quadTo((bx0 + bx1) * 0.5f, (by0 + by1) * 0.5f - wingR * 0.85f, bx0, by0 + wingR * 0.20f)
                    saddlePath.quadTo((bx0 + bx1) * 0.5f, (by0 + by1) * 0.5f + wingR * 0.55f, bx1, by1 - wingR * 0.35f)
                    saddlePath.close()
                    fillPaint.color = if (isHeron) Color.argb((envAlpha * 0.86f).toInt(), 86, 114, 138) else Color.argb((envAlpha * 0.88f).toInt(), 38, 46, 68)
                    canvas.drawPath(saddlePath, fillPaint)
                }
                if (isHeron && visArr[2]) {
                    // Shaggy white-and-slate Heron foreneck & breast plumes!
                    linePaint.color = Color.argb((envAlpha * 0.82f).toInt(), 232, 236, 240)
                    linePaint.strokeWidth = max(0.9f, 1.3f * d * scB)
                    val nx0 = sx0[2]; val ny0 = sy0[2]
                    for (pl in 0..2) {
                        canvas.drawLine(nx0, ny0 + pl * 1.8f * d, nx0 + (if (sx1[2] >= nx0) 1f else -1f) * 4.5f * d * scB, ny0 + (4.5f + pl * 2.2f) * d * scB, linePaint)
                    }
                } else if (!isHeron && visArr[2]) {
                    // Shaggy lanceolate Raven throat hackles & nasal culmen bristles!
                    val hx0 = sx0[2]; val hy0 = sy0[2]
                    val dir = if (sx1[2] >= hx0) 1f else -1f
                    linePaint.color = Color.argb(envAlpha, 48, 58, 78)
                    linePaint.strokeWidth = max(0.85f, 1.15f * d * scB)
                    for (hk in 0..2) {
                        canvas.drawLine(hx0, hy0 + 1.5f * d, hx0 + dir * (2.5f + hk * 1.1f) * d * scB, hy0 + (3.6f + hk * 1.4f) * d * scB, linePaint)
                    }
                }
            }
            linePaint.strokeCap = Paint.Cap.BUTT
            return
        }

        // 2) Quadruped Upgrades (Deer, Fox, Cottontail Bunny)
        if (nb < 5 || !visArr[2] || !visArr[3] || !visArr[4]) {
            linePaint.strokeCap = Paint.Cap.BUTT
            return
        }
        val scHead = scArr[4].coerceIn(0.10f, 2.6f)
        val scChest = scArr[2].coerceIn(0.10f, 2.6f)
        val cranX = sx0[4]; val cranY = sy0[4]
        val noseX = sx1[4]; val noseY = sy1[4]
        val dir = if (noseX >= cranX) 1f else -1f

        when {
            spId.contains("odocoileus") -> {
                // Creamy-white Columbian Deer neck/brisket bib + preorbital scent-gland crease + mature branched velvet/antler tines!
                linePaint.color = Color.argb((envAlpha * 0.78f).toInt(), 246, 239, 226)
                linePaint.strokeWidth = max(1.4f, 0.045f * 32f * d * scChest)
                canvas.drawLine(sx0[3] + dir * 1.8f * d, sy0[3] + 2.2f * d, cranX + dir * 1.2f * d, cranY + 2.0f * d, linePaint)

                if (ag.maturityAge >= 0.88f && scHead >= 0.28f) {
                    // Sculpted 2-point Columbian Black-Tailed Forked Antler Crown (strictly affine/local around cranium!)
                    val antH = max(3.6f, 0.135f * 32f * d * scHead)
                    linePaint.color = Color.argb(envAlpha, 196, 172, 134)
                    linePaint.strokeWidth = max(1.1f, 0.018f * 32f * d * scHead)
                    for (side in intArrayOf(-1, 1)) {
                        val beamX = cranX - dir * antH * (0.14f - 0.08f * side)
                        val beamY = cranY - antH * (0.92f + 0.06f * side)
                        val browX = cranX + dir * antH * 0.28f
                        val browY = cranY - antH * 0.56f
                        val forkX = beamX + dir * antH * 0.26f
                        val forkY = beamY - antH * 0.28f
                        canvas.drawLine(cranX, cranY - 1.2f * d, beamX, beamY, linePaint)
                        canvas.drawLine(cranX * 0.55f + beamX * 0.45f, (cranY - 1.2f * d) * 0.55f + beamY * 0.45f, browX, browY, linePaint)
                        canvas.drawLine(beamX, beamY, forkX, forkY, linePaint)
                    }
                }
            }
            spId.contains("vulpes") -> {
                // Cascade Red Fox crisp snow-white chest cravat & flared cheek ruff + dark carnassial muzzle accent!
                val chestX = sx1[2]
                val chestY = sy1[2]
                headPath.reset()
                headPath.moveTo(cranX, cranY + 1.2f * d)
                headPath.quadTo(cranX - dir * 3.6f * d * scHead, (cranY + chestY) * 0.5f + 2.0f * d, chestX + dir * 2.4f * d * scChest, chestY + 4.5f * d * scChest)
                headPath.quadTo(cranX + dir * 2.2f * d * scHead, cranY + 3.8f * d * scHead, cranX, cranY + 1.2f * d)
                headPath.close()
                fillPaint.color = Color.argb((envAlpha * 0.88f).toInt(), 250, 246, 238)
                canvas.drawPath(headPath, fillPaint)
            }
            spId.contains("sylvilagus") -> {
                // Cottontail Bunny warm cinnamon-rufous nape patch + rounded cheek puff & dark ear-tip caps!
                fillPaint.color = Color.argb((envAlpha * 0.84f).toInt(), 178, 104, 62)
                canvas.drawCircle(sx1[3] - dir * 1.6f * d * scHead, sy1[3] + 0.6f * d, max(1.3f, 0.032f * 32f * d * scHead), fillPaint)
                fillPaint.color = Color.argb((envAlpha * 0.78f).toInt(), 246, 238, 226)
                canvas.drawCircle(cranX * 0.45f + noseX * 0.55f, cranY * 0.45f + noseY * 0.55f + 1.1f * d * scHead, max(1.2f, 0.024f * 32f * d * scHead), fillPaint)
            }
            spId.contains("puma") -> {
                // Mesoamerican Puma cream chin/whisker pads, dark tear-streak malar lines, amber predator eyes & black tail tip!
                val chinX = cranX * 0.35f + noseX * 0.65f
                val chinY = cranY * 0.35f + noseY * 0.65f + 1.1f * d * scHead
                fillPaint.color = Color.argb((envAlpha * 0.90f).toInt(), 246, 234, 212)
                canvas.drawCircle(chinX, chinY, max(1.4f, 0.028f * 32f * d * scHead), fillPaint)
                fillPaint.color = Color.argb(envAlpha, 28, 22, 18)
                canvas.drawCircle(noseX, noseY, max(1.3f, 0.018f * 32f * d * scHead), fillPaint)
                fillPaint.color = Color.argb(envAlpha, 228, 174, 52)
                canvas.drawCircle(cranX + dir * 2.0f * d * scHead, cranY - 0.8f * d * scHead, max(1.1f, 0.013f * 32f * d * scHead), fillPaint)
                if (nb >= 20 && visArr[19]) {
                    fillPaint.color = Color.argb(envAlpha, 22, 18, 16)
                    canvas.drawCircle(sx1[19], sy1[19], max(1.6f, 0.025f * 32f * d * scArr[19]), fillPaint)
                }
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }
}

/**
 * Corner-Attached Ground Texture Engine + Particulate Ground & Particulate Water Engine (`GroveCornerLockedGroundAndParticulates`):
 * 1) `drawCornerAttachedGroundTileMesh`:
 *    Binds each ground tile's texture bitmap strictly to the **4 projected world corners**
 *    `cornerLattice.cornerScreenX/Y[c00, c10, c01, c11]` (+ 5 world-projected edge-midpoint & center vertices)
 *    via `canvas.drawBitmapMesh(bmp, 2, 2, meshVerts18, 0, meshColors9, 0, fillPaint)` — guaranteeing **0.0 px**
 *    texture sliding or swimming when the Steward walks, strafes, or orbits!
 * 2) `drawCornerLockedParticulateGround`:
 *    Renders world-seeded mineral pebbles, dark humus crumbs, quartz/mica glints, conifer needles, and bryophyte moss tufts
 *    via exact bilinear interpolation of the 4 projected world corners `(c00, c10, c11, c01)`.
 * 3) `drawParticulatePondWater3D`, `drawDrivingLakeParticulateWater`, & `drawDrivingWorldTexturedTerrain`:
 *    Brings 3D Lagrangian advected water parcels, sub-surface caustic particles, surface-tension foam motes,
 *    and world-anchored ground textures to Sanctuary Grove, Track Car Sim, and Flight Sim!
 */
object GroveCornerLockedGroundAndParticulates {
    // Pre-allocated 3x3 (9-vertex) `drawBitmapMesh(bmp, 2, 2, ...)` scratch buffers — ZERO per-frame heap allocations!
    private val meshVerts18 = FloatArray(18)
    private val meshColors9 = IntArray(9)
    private val pMid = FloatArray(4)
    private val pPeb = FloatArray(4)
    private val pT0 = FloatArray(4)
    private val pT1 = FloatArray(4)
    private val pT2 = FloatArray(4)
    private val pT3 = FloatArray(4)

    /**
     * Draws one terrain cell `(x, z) -> (x+1, z+1)` with its texture bitmap **attached strictly at the 4 projected world corners**
     * `(c00, c10, c01, c11)` via a perspective-subdivided `2x2` `Canvas.drawBitmapMesh`!
     * Returns `true` when all 9 world vertices projected cleanly in front of the camera near plane;
     * returns `false` only for the 1..2 near-plane-straddling tiles directly under the lens (which fall back to `buildGroundTrianglePath`).
     */
    fun drawCornerAttachedGroundTileMesh(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        lattice: GroveCornerLockedTerrainLattice,
        bmp: Bitmap,
        c00: Int,
        c10: Int,
        c11: Int,
        c01: Int,
        wx0: Float,
        wx1: Float,
        wz0: Float,
        wz1: Float,
        hillLight: Float,
        benthicWetness: Float,
        cellHash: Int,
        wScreen: Float,
        hScreen: Float,
        projector: GroveProjector,
        fillPaint: Paint,
    ): Boolean {
        if (!lattice.cornerVis[c00] || !lattice.cornerVis[c10] || !lattice.cornerVis[c11] || !lattice.cornerVis[c01]) {
            return false
        }
        val sx00 = lattice.cornerScreenX[c00]; val sy00 = lattice.cornerScreenY[c00]
        val sx10 = lattice.cornerScreenX[c10]; val sy10 = lattice.cornerScreenY[c10]
        val sx11 = lattice.cornerScreenX[c11]; val sy11 = lattice.cornerScreenY[c11]
        val sx01 = lattice.cornerScreenX[c01]; val sy01 = lattice.cornerScreenY[c01]

        // Fast viewport frustum guard
        val minX = min(min(sx00, sx10), min(sx11, sx01))
        val maxX = max(max(sx00, sx10), max(sx11, sx01))
        val minY = min(min(sy00, sy10), min(sy11, sy01))
        val maxY = max(max(sy00, sy10), max(sy11, sy01))
        if (maxX < -160f || minX > wScreen + 160f || maxY < -160f || minY > hScreen + 160f) {
            return true
        }
        if (maxX - minX > wScreen * 2.4f || maxY - minY > hScreen * 2.4f) {
            // Very close near-plane grazing tile: let analytic near-plane triangle clipper handle it smoothly
            return false
        }

        val y00 = lattice.cornerWorldY[c00]
        val y10 = lattice.cornerWorldY[c10]
        val y11 = lattice.cornerWorldY[c11]
        val y01 = lattice.cornerWorldY[c01]
        val wxM = 0.5f * (wx0 + wx1)
        val wzM = 0.5f * (wz0 + wz1)

        // Row 0: (wx0, wz0), (wxM, wz0), (wx1, wz0)
        meshVerts18[0] = sx00; meshVerts18[1] = sy00
        projector(wxM, 0.5f * (y00 + y10), wz0, pMid)
        if (pMid[3] <= 0f) return false
        meshVerts18[2] = pMid[0]; meshVerts18[3] = pMid[1]
        meshVerts18[4] = sx10; meshVerts18[5] = sy10

        // Row 1: (wx0, wzM), (wxM, wzM), (wx1, wzM)
        projector(wx0, 0.5f * (y00 + y01), wzM, pMid)
        if (pMid[3] <= 0f) return false
        meshVerts18[6] = pMid[0]; meshVerts18[7] = pMid[1]

        val yCenter = 0.25f * (y00 + y10 + y11 + y01)
        projector(wxM, yCenter, wzM, pMid)
        if (pMid[3] <= 0f) return false
        meshVerts18[8] = pMid[0]; meshVerts18[9] = pMid[1]

        projector(wx1, 0.5f * (y10 + y11), wzM, pMid)
        if (pMid[3] <= 0f) return false
        meshVerts18[10] = pMid[0]; meshVerts18[11] = pMid[1]

        // Row 2: (wx0, wz1), (wxM, wz1), (wx1, wz1)
        meshVerts18[12] = sx01; meshVerts18[13] = sy01
        projector(wxM, 0.5f * (y01 + y11), wz1, pMid)
        if (pMid[3] <= 0f) return false
        meshVerts18[14] = pMid[0]; meshVerts18[15] = pMid[1]
        meshVerts18[16] = sx11; meshVerts18[17] = sy11

        // Deterministic static per-tile organic tint + smooth hillshade modulation across the 9 corner-locked vertices
        val effHill = (if (benthicWetness > 0.015f) hillLight * 0.76f else hillLight).coerceIn(0.12f, 1.12f)
        val rTint = (1.0f + GroveTextureVariance.signedFromHash(cellHash, 2) * 0.07f) * effHill
        val gTint = (1.0f + GroveTextureVariance.signedFromHash(cellHash, 9) * 0.07f) * effHill
        val bTint = (1.0f + GroveTextureVariance.signedFromHash(cellHash, 17) * 0.06f) * (if (benthicWetness > 0.015f) effHill * 1.08f else effHill)

        val biome = SenviaNoaaBiomeAndWorldManager.activeBiome
        val rockStartY = if (biome == GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER) 0.44f else 0.54f
        val rockFullY = if (biome == GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER) 0.72f else 0.86f
        val tCenterRaw = ((yCenter - rockStartY) / (rockFullY - rockStartY)).coerceIn(0f, 1f)
        val centerRockBlend01 = tCenterRaw * tCenterRaw * (3.0f - 2.0f * tCenterRaw)
        val isRockyStrata = centerRockBlend01 >= 0.48f
        // Smooth C2 rounded mid-shoulder vertex screen Y so rock-to-grass elevation transitions curve organically instead of creasing!
        if (centerRockBlend01 in 0.08f..0.92f) {
            val billow = sin(centerRockBlend01 * PI.toFloat()) * 1.85f
            meshVerts18[9] -= billow
            meshVerts18[3] -= billow * 0.55f
            meshVerts18[7] -= billow * 0.55f
            meshVerts18[11] -= billow * 0.55f
            meshVerts18[15] -= billow * 0.55f
        }
        val vxArr = floatArrayOf(wx0, wxM, wx1, wx0, wxM, wx1, wx0, wxM, wx1)
        val vzArr = floatArrayOf(wz0, wz0, wz0, wzM, wzM, wzM, wz1, wz1, wz1)
        val vyArr = floatArrayOf(y00, 0.5f * (y00 + y10), y10, 0.5f * (y00 + y01), yCenter, 0.5f * (y10 + y11), y01, 0.5f * (y01 + y11), y11)

        for (v in 0 until 9) {
            val tv = ((vyArr[v] - rockStartY) / (rockFullY - rockStartY)).coerceIn(0f, 1f)
            val rockW = tv * tv * (3.0f - 2.0f * tv)
            val grassContrast = 0.96f + 0.04f * (((cellHash ushr (v * 2)) and 3) / 1.5f)
            val slateContrast = 0.86f + 0.14f * (((cellHash ushr (v * 3)) and 7) / 3.5f)
            val rockContrast = grassContrast * (1f - rockW) + slateContrast * rockW
            var bR = rTint * rockContrast
            var bG = gTint * rockContrast
            var bB = bTint * rockContrast
            if (biome.isAridDesert) {
                bR *= 1.32f; bG *= 1.02f; bB *= 0.74f
            } else {
                // Smooth mossy-emerald shoulder rim (`rockW ~ 0.35`) feathering continuously into cool alpine basalt (`rockW -> 1.0`)!
                val mossRim = 4.0f * rockW * (1.0f - rockW)
                bR *= (1.0f - 0.05f * rockW - 0.03f * mossRim)
                bG *= (1.0f - 0.03f * rockW + 0.07f * mossRim)
                bB *= (1.0f + 0.06f * rockW - 0.02f * mossRim)
            }
            val warm = StewardLanternLighting.evaluateWarmth01(vxArr[v], vyArr[v], vzArr[v], 1.15f)
            val snow = SenviaNoaaBiomeAndWorldManager.seasonalSnowCoverAt(reg, vxArr[v], vzArr[v])
            if (snow > 0.01f) {
                val snowL = hillLight.coerceIn(0.14f, 1.05f)
                bR = bR * (1f - snow) + (0.93f * snowL) * snow
                bG = bG * (1f - snow) + (0.96f * snowL) * snow
                bB = bB * (1f - snow) + (0.99f * snowL) * snow
            }
            val cr = (255f * bR + 148f * warm).roundToInt().coerceIn(10, 255)
            val cg = (255f * bG + 102f * warm).roundToInt().coerceIn(12, 255)
            val cb = (255f * bB + 36f * warm).roundToInt().coerceIn(16, 255)
            meshColors9[v] = Color.argb(255, cr, cg, cb)
        }

        fillPaint.shader = null
        fillPaint.colorFilter = null
        fillPaint.color = 0xFFFFFFFF.toInt()
        canvas.drawBitmapMesh(bmp, 2, 2, meshVerts18, 0, meshColors9, 0, fillPaint)

        // Lush meadow micro-flora tufts / desert varnish pebbles on open ground (`centerRockBlend01 < 0.30f`)!
        val spanPx = maxX - minX
        if (centerRockBlend01 < 0.30f && spanPx >= 22f && (cellHash and 3) == 0) {
            val uF = 0.22f + 0.56f * (((cellHash ushr 2) and 15) / 15f)
            val vF = 0.22f + 0.56f * (((cellHash ushr 6) and 15) / 15f)
            val fxScreen = (sx00 * (1f - uF) + sx10 * uF) * (1f - vF) + (sx01 * (1f - uF) + sx11 * uF) * vF
            val fyScreen = (sy00 * (1f - uF) + sy10 * uF) * (1f - vF) + (sy01 * (1f - uF) + sy11 * uF) * vF
            val tuftR = (spanPx * 0.085f).coerceIn(1.6f, 4.8f)
            if (biome.isAridDesert) {
                // Sun-baked iron-oxide desert pebbles & dry alkali bunchgrass
                fillPaint.style = Paint.Style.FILL
                fillPaint.color = Color.argb(124, 152, 98, 66)
                canvas.drawOval(fxScreen - tuftR, fyScreen - tuftR * 0.55f, fxScreen + tuftR, fyScreen + tuftR * 0.55f, fillPaint)
                fillPaint.color = Color.argb(108, 188, 156, 102)
                canvas.drawCircle(fxScreen + tuftR * 1.15f, fyScreen - tuftR * 0.35f, tuftR * 0.52f, fillPaint)
            } else {
                // Woodland clover / fern micro-sprigs & alpine wildflower blossoms
                fillPaint.style = Paint.Style.STROKE
                fillPaint.strokeWidth = 1.15f
                fillPaint.color = Color.argb(118, 62, 118, 58)
                canvas.drawLine(fxScreen, fyScreen, fxScreen - tuftR * 1.1f, fyScreen - tuftR * 1.25f, fillPaint)
                canvas.drawLine(fxScreen, fyScreen, fxScreen + tuftR * 1.05f, fyScreen - tuftR * 1.15f, fillPaint)
                fillPaint.style = Paint.Style.FILL
                if (((cellHash ushr 10) and 3) == 0) {
                    fillPaint.color = if (((cellHash ushr 12) and 1) == 0) Color.argb(148, 246, 212, 102) else Color.argb(142, 216, 180, 248)
                    canvas.drawCircle(fxScreen - tuftR * 0.35f, fyScreen - tuftR * 1.15f, (tuftR * 0.44f).coerceAtLeast(1.2f), fillPaint)
                }
            }
        }

        // Multi-lobed velvet bryophyte moss cushions along the rounded rock-to-grass transition contour (`0.12 < centerRockBlend01 < 0.78`)!
        if (!biome.isAridDesert && centerRockBlend01 in 0.12f..0.78f && spanPx >= 16f) {
            val mossAlpha = (sin(((centerRockBlend01 - 0.12f) / 0.66f) * PI.toFloat()) * 138f).roundToInt().coerceIn(26, 142)
            fillPaint.style = Paint.Style.FILL
            val uA = 0.24f + 0.52f * ((cellHash and 15) / 15f)
            val vA = 0.24f + 0.52f * (((cellHash ushr 4) and 15) / 15f)
            val mxScreen = (sx00 * (1f - uA) + sx10 * uA) * (1f - vA) + (sx01 * (1f - uA) + sx11 * uA) * vA
            val myScreen = (sy00 * (1f - uA) + sy10 * uA) * (1f - vA) + (sy01 * (1f - uA) + sy11 * uA) * vA
            val cushionRx = (spanPx * 0.20f).coerceIn(2.6f, 10.2f)
            fillPaint.color = Color.argb(mossAlpha, 76, 126, 66)
            canvas.drawOval(mxScreen - cushionRx, myScreen - cushionRx * 0.58f, mxScreen + cushionRx, myScreen + cushionRx * 0.58f, fillPaint)
            // Sunlit chartreuse upper bryophyte lobe for 3D pillow volume
            fillPaint.color = Color.argb((mossAlpha * 0.78f).roundToInt(), 116, 166, 86)
            canvas.drawOval(mxScreen - cushionRx * 0.55f, myScreen - cushionRx * 0.48f, mxScreen + cushionRx * 0.62f, myScreen + cushionRx * 0.18f, fillPaint)
        }

        // Corner-locked multi-scale geological rock strata striations, basalt fractures, quartz flecks & lichen rosettes (`centerRockBlend01 >= 0.40f`)!
        if (centerRockBlend01 >= 0.40f && spanPx >= 18f) {
            val rockAlphaScale = ((centerRockBlend01 - 0.40f) / 0.60f).coerceIn(0.18f, 1.0f)
            val fracU0 = 0.15f + 0.25f * ((cellHash and 15) / 15f)
            val fracU1 = 0.62f + 0.26f * (((cellHash ushr 4) and 15) / 15f)
            val fx0 = sx00 + (sx10 - sx00) * fracU0
            val fy0 = sy00 + (sy10 - sy00) * fracU0
            val fx1 = sx01 + (sx11 - sx01) * fracU1
            val fy1 = sy01 + (sy11 - sy01) * fracU1
            fillPaint.style = Paint.Style.STROKE
            fillPaint.strokeWidth = 1.18f
            val strataDark = if (biome.isAridDesert) Color.argb((112 * rockAlphaScale).roundToInt(), 92, 46, 28)
            else Color.argb((108 * rockAlphaScale).roundToInt(), 28, 36, 43)
            fillPaint.color = strataDark
            canvas.drawLine(fx0, fy0, fx1, fy1, fillPaint)
            val cx0 = sx00 + (sx01 - sx00) * fracU1
            val cy0 = sy00 + (sy01 - sy00) * fracU1
            val cx1 = sx10 + (sx11 - sx10) * fracU0
            val cy1 = sy10 + (sy11 - sy10) * fracU0
            fillPaint.color = if (biome.isAridDesert) Color.argb((84 * rockAlphaScale).roundToInt(), 142, 74, 44)
            else Color.argb((78 * rockAlphaScale).roundToInt(), 38, 50, 56)
            canvas.drawLine(cx0, cy0, cx1, cy1, fillPaint)
            // Secondary parallel bedding plane line
            if (spanPx >= 28f) {
                canvas.drawLine(
                    0.5f * (fx0 + sx10), 0.5f * (fy0 + sy10),
                    0.5f * (fx1 + sx11), 0.5f * (fy1 + sy11),
                    fillPaint,
                )
            }
            fillPaint.style = Paint.Style.FILL
            val lx = 0.5f * (fx0 + cx1)
            val ly = 0.5f * (fy0 + cy1)
            fillPaint.color = if ((cellHash and 1) == 0) {
                Color.argb((142 * rockAlphaScale).roundToInt(), 212, 220, 226) // Quartz fleck
            } else {
                Color.argb((128 * rockAlphaScale).roundToInt(), 148, 174, 116) // Crustose lichen rosette
            }
            canvas.drawCircle(lx, ly, 2.0f, fillPaint)
        }
        return true
    }

    private val waterVerts18 = FloatArray(18)
    private val waterColors9 = IntArray(9)
    private val pWat = FloatArray(4)
    private val pFootSub = FloatArray(4)
    private val pSurfSub = FloatArray(4)
    private val subVeilRect = RectF()

    /**
     * Renders a Sanctuary Reflecting Pond water tile strictly locked to its 4 projected 3D world corners
     * `(wx0..wx1, waterSurfaceY, wz0..wz1)` via `Canvas.drawBitmapMesh(bmp, 2, 2, ...)`!
     * Eliminates 100% of screen-space `BitmapShader` sliding when the Steward walks, turns, or zooms,
     * while feathering shoreline corner alpha smoothly to 0 where `terrainElevation >= waterSurfaceY`!
     */
    fun drawCornerAttachedWaterTileMesh(
        canvas: Canvas,
        bmp: Bitmap,
        wx0: Float,
        wx1: Float,
        wz0: Float,
        wz1: Float,
        y00: Float,
        y10: Float,
        y11: Float,
        y01: Float,
        hw00: Float,
        hw10: Float,
        hw11: Float,
        hw01: Float,
        waterSurfaceY: Float,
        baseWaterAlpha: Int,
        simTimeSec: Float,
        cellHash: Int,
        wScreen: Float,
        hScreen: Float,
        projector: GroveProjector,
        fillPaint: Paint,
    ): Boolean {
        val wxM = 0.5f * (wx0 + wx1)
        val wzM = 0.5f * (wz0 + wz1)

        val xs = floatArrayOf(wx0, wxM, wx1)
        val zs = floatArrayOf(wz0, wzM, wz1)
        val hws = floatArrayOf(
            hw00, 0.5f * (hw00 + hw10), hw10,
            0.5f * (hw00 + hw01), 0.25f * (hw00 + hw10 + hw11 + hw01), 0.5f * (hw10 + hw11),
            hw01, 0.5f * (hw01 + hw11), hw11,
        )
        val terrYs = floatArrayOf(
            y00, 0.5f * (y00 + y10), y10,
            0.5f * (y00 + y01), 0.25f * (y00 + y10 + y11 + y01), 0.5f * (y10 + y11),
            y01, 0.5f * (y01 + y11), y11,
        )

        var minSx = Float.MAX_VALUE
        var maxSx = -Float.MAX_VALUE
        var minSy = Float.MAX_VALUE
        var maxSy = -Float.MAX_VALUE

        for (rz in 0..2) {
            for (rx in 0..2) {
                val idx = rz * 3 + rx
                val vx = xs[rx]
                val vz = zs[rz]
                val microRipple = 0.008f * sin(vx * 2.6f + vz * 2.2f + simTimeSec * 2.8f)
                val wy = max(terrYs[idx] - 0.004f, waterSurfaceY + microRipple)
                projector(vx, wy, vz, pWat)
                if (pWat[3] <= 0.15f) return false
                val sx = pWat[0]
                val sy = pWat[1]
                waterVerts18[idx * 2] = sx
                waterVerts18[idx * 2 + 1] = sy
                if (sx < minSx) minSx = sx
                if (sx > maxSx) maxSx = sx
                if (sy < minSy) minSy = sy
                if (sy > maxSy) maxSy = sy

                val localHw = hws[idx]
                // Smooth shoreline alpha feather: 0 on dry bank corners -> translucent Fresnel-weighted sky reflection!
                val shoreCoverage = (localHw / 0.065f).coerceIn(0.0f, 1.0f)
                val causticPulse = 0.94f + 0.06f * sin(simTimeSec * 2.2f + (cellHash and 31) * 0.2f + idx * 0.9f)
                val vAlpha = (baseWaterAlpha * shoreCoverage * 0.78f).roundToInt().coerceIn(0, 142)
                val cr = (218f * causticPulse).roundToInt().coerceIn(168, 240)
                val cg = (224f * causticPulse).roundToInt().coerceIn(176, 244)
                val cb = (226f * causticPulse).roundToInt().coerceIn(180, 246)
                waterColors9[idx] = Color.argb(vAlpha, cr, cg, cb)
            }
        }
        val margin = 220f
        if (maxSx < -margin || minSx > wScreen + margin || maxSy < -margin || minSy > hScreen + margin) {
            return false
        }

        fillPaint.shader = null
        fillPaint.colorFilter = waterDesatFilter
        fillPaint.color = 0xFFFFFFFF.toInt()
        canvas.drawBitmapMesh(bmp, 2, 2, waterVerts18, 0, waterColors9, 0, fillPaint)
        fillPaint.colorFilter = null
        return true
    }

    private val waterDesatFilter: ColorMatrixColorFilter by lazy {
        val cm = ColorMatrix().apply { setSaturation(0.14f) }
        ColorMatrixColorFilter(cm)
    }

    private val waterShimmerMatrix = Matrix()
    private val waterContactShimmer40 = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(Color.argb(38, 38, 138, 168), Color.argb(17, 52, 158, 184), 0x00000000),
        floatArrayOf(0f, 0.58f, 1f),
        Shader.TileMode.CLAMP,
    )

    /**
     * Renders perspective-foreshortened water-plane meniscus ripples and a soft radial contact sheen
     * at `y = groundY + waterDepthM` around a wading Steward or wading animal — zero rectangular box edges!
     */
    fun drawWadingWaterSubmersionOverlay(
        canvas: Canvas,
        worldX: Float,
        groundY: Float,
        worldZ: Float,
        waterDepthM: Float,
        bodyRadiusM: Float,
        simTimeSec: Float,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (waterDepthM <= 0.018f) return
        val surfY = groundY + waterDepthM + 0.008f * sin(worldX * 2.5f + worldZ * 2.1f + simTimeSec * 2.8f)
        projector(worldX, groundY, worldZ, pFootSub)
        projector(worldX, surfY, worldZ, pSurfSub)
        if (pFootSub[3] <= 0.15f || pSurfSub[3] <= 0.15f) return

        val sc = pSurfSub[2].coerceIn(0.12f, 8.0f)
        val halfW = max(5.5f * d, bodyRadiusM * 34f * d * sc)
        val pulse = 1.0f + 0.10f * sin(simTimeSec * 4.2f + worldX * 1.7f)
        val menRx = halfW * 0.96f * pulse
        val menRy = max(1.8f * d, menRx * 0.30f)

        // Soft radial water-contact shimmer fading smoothly to 0 at the ellipse rim (no box/roundRect!)
        val contactAlpha = (20 + (waterDepthM * 48f).toInt()).coerceIn(16, 40)
        fillPaint.colorFilter = null
        fillPaint.color = Color.argb((contactAlpha * 255) / 38, 255, 255, 255).let { 0xFFFFFFFF.toInt() }
        fillPaint.alpha = ((contactAlpha / 38f) * 255f).roundToInt().coerceIn(80, 255)
        waterShimmerMatrix.setScale(menRx * 1.15f, menRy * 1.25f)
        waterShimmerMatrix.postTranslate(pSurfSub[0], pSurfSub[1])
        waterContactShimmer40.setLocalMatrix(waterShimmerMatrix)
        fillPaint.shader = waterContactShimmer40
        subVeilRect.set(
            pSurfSub[0] - menRx * 1.15f,
            pSurfSub[1] - menRy * 1.25f,
            pSurfSub[0] + menRx * 1.15f,
            pSurfSub[1] + menRy * 1.25f,
        )
        canvas.drawOval(subVeilRect, fillPaint)
        fillPaint.shader = null
        fillPaint.alpha = 255

        // Inner water-surface meniscus ring + expanding phase-faded outer ripple ring
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = max(0.95f, 1.25f * d)
        linePaint.color = Color.argb(148, 176, 238, 252)
        subVeilRect.set(pSurfSub[0] - menRx, pSurfSub[1] - menRy, pSurfSub[0] + menRx, pSurfSub[1] + menRy)
        canvas.drawOval(subVeilRect, linePaint)

        val phase = ((simTimeSec * 0.85f + worldX * 0.37f + worldZ * 0.29f) % 1.0f + 1.0f) % 1.0f
        val outerRx = menRx * (1.05f + 0.75f * phase)
        val outerRy = max(1.8f * d, outerRx * 0.30f)
        val outerAlpha = ((1.0f - phase) * 112f).roundToInt().coerceIn(0, 112)
        if (outerAlpha > 6) {
            linePaint.strokeWidth = max(0.75f, 1.0f * d)
            linePaint.color = Color.argb(outerAlpha, 168, 232, 248)
            subVeilRect.set(pSurfSub[0] - outerRx, pSurfSub[1] - outerRy, pSurfSub[0] + outerRx, pSurfSub[1] + outerRy)
            canvas.drawOval(subVeilRect, linePaint)
        }
    }

    /**
     * Renders Particulate Ground grains (mineral pebbles, humus soil crumbs, fallen conifer needles, quartz/mica flecks,
     * and bryophyte moss micro-tufts) strictly pinned to world barycentric coordinates `(u, v)` inside the 4 tile corners
     * `(c00, c10, c11, c01)` — zero sliding when the character moves!
     */
    fun drawCornerLockedParticulateGround(
        canvas: Canvas,
        lattice: GroveCornerLockedTerrainLattice,
        c00: Int,
        c10: Int,
        c11: Int,
        c01: Int,
        chosenTex: GroveMaterialTexture,
        hillLight: Float,
        benthicWetness: Float,
        cellAvgScale: Float,
        cameraZoom: Float,
        cellHash: Int,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (!lattice.cornerVis[c00] || !lattice.cornerVis[c10] || !lattice.cornerVis[c11] || !lattice.cornerVis[c01]) return
        val detailFactor = cellAvgScale * cameraZoom
        if (detailFactor < 0.42f) return

        val x00 = lattice.cornerScreenX[c00]; val y00 = lattice.cornerScreenY[c00]
        val x10 = lattice.cornerScreenX[c10]; val y10 = lattice.cornerScreenY[c10]
        val x11 = lattice.cornerScreenX[c11]; val y11 = lattice.cornerScreenY[c11]
        val x01 = lattice.cornerScreenX[c01]; val y01 = lattice.cornerScreenY[c01]

        val grainCount = when {
            detailFactor >= 1.75f -> 9
            detailFactor >= 0.92f -> 5
            else -> 3
        }
        val lit = (hillLight * (if (benthicWetness > 0.015f) 0.74f else 1.0f)).coerceIn(0.35f, 1.15f)
        fillPaint.shader = null
        fillPaint.colorFilter = null

        for (g in 0 until grainCount) {
            val h = GroveTextureVariance.hash2D(cellHash, g * 97 + 13, 0x517C)
            val u = 0.10f + 0.80f * ((h and 0xFF) / 255.0f)
            val v = 0.10f + 0.80f * (((h ushr 8) and 0xFF) / 255.0f)
            val iu = 1.0f - u
            val iv = 1.0f - v

            // Exact bilinear interpolation from the 4 projected world corners -> 100% world-pinned particulate!
            val px = iu * iv * x00 + u * iv * x10 + u * v * x11 + iu * v * x01
            val py = iu * iv * y00 + u * iv * y10 + u * v * y11 + iu * v * y01

            val kind = (h ushr 16) and 3
            val radPx = ((0.75f + 0.65f * ((h ushr 18) and 3) * 0.35f) * d * cellAvgScale.coerceIn(0.55f, 1.85f)).coerceIn(0.8f, 3.8f * d)

            when {
                benthicWetness > 0.02f -> {
                    // Submerged smooth river pebble & golden-silica benthic sand grain!
                    fillPaint.color = if (kind == 0) {
                        GrovePiTessellationMath.scaleColorRgb(0xFFC2A878.toInt(), lit, 185)
                    } else {
                        GrovePiTessellationMath.scaleColorRgb(0xFF4F646F.toInt(), lit, 195)
                    }
                    canvas.drawCircle(px, py, radPx * 1.15f, fillPaint)
                }
                chosenTex == GroveMaterialTexture.BASALT_RIDGE_STONE -> {
                    // Angular basalt scree grit & glistening mica/quartz mineral fleck
                    fillPaint.color = if (kind == 0) {
                        GrovePiTessellationMath.scaleColorRgb(0xFFD7E2E8.toInt(), lit * 1.12f, 195)
                    } else {
                        GrovePiTessellationMath.scaleColorRgb(0xFF37454E.toInt(), lit, 205)
                    }
                    canvas.drawCircle(px, py, radPx, fillPaint)
                }
                chosenTex == GroveMaterialTexture.SOIL_HUMUS_CRUMB -> {
                    // Rich dark forest humus aggregate crumb & fallen russet pine needle
                    if (kind == 2 && detailFactor >= 0.85f) {
                        val ang = ((h ushr 20) and 15) * 0.39f
                        val nLen = radPx * 2.1f
                        linePaint.style = Paint.Style.STROKE
                        linePaint.color = GrovePiTessellationMath.scaleColorRgb(0xFF8D5B38.toInt(), lit, 190)
                        linePaint.strokeWidth = max(0.75f, 0.85f * d)
                        canvas.drawLine(px - cos(ang) * nLen, py - sin(ang) * nLen, px + cos(ang) * nLen, py + sin(ang) * nLen, linePaint)
                    } else {
                        fillPaint.color = GrovePiTessellationMath.scaleColorRgb(0xFF4A3525.toInt(), lit, 205)
                        canvas.drawCircle(px, py, radPx, fillPaint)
                    }
                }
                else -> {
                    // Woodland moss micro-tuft, clover loam crumb, or warm pebble fleck
                    fillPaint.color = when (kind) {
                        0 -> GrovePiTessellationMath.scaleColorRgb(0xFF7CB342.toInt(), lit * 1.06f, 190)
                        1 -> GrovePiTessellationMath.scaleColorRgb(0xFF5D4632.toInt(), lit, 185)
                        else -> GrovePiTessellationMath.scaleColorRgb(0xFF9E947E.toInt(), lit, 178)
                    }
                    canvas.drawCircle(px, py, radPx, fillPaint)
                }
            }
        }
    }

    /**
     * Renders 3D Particulate Water in the Sanctuary Reflecting Pond:
     *   - 148 Lagrangian advected 3D fluid parcels drifting along wind-driven surface circulation & shallow-water wave orbitals,
     *   - Sub-surface suspended cyan-emerald mineral & plankton caustic motes at true 3D water depths `0.15 * hw .. 0.85 * hw`,
     *   - Capillary surface-tension shoreline foam beads & solar Fresnel sparkle glints!
     */
    fun drawParticulatePondWater3D(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        solar: SolarTraversalTracker,
        pondWaves: GrovePondWaveformEngine?,
        simTimeSec: Float,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
    ) {
        val wx = reg.worldExtentX()
        val wz = reg.worldExtentZ()
        val pondCx = wx * 0.24f
        val pondCz = wz * 0.27f
        val sunUp = if (solar.sunAboveHorizon) sin(solar.solarElevationRad).coerceIn(0.08f, 1.0f) else 0.10f

        fillPaint.shader = null
        fillPaint.colorFilter = null

        val parcelCount = 148
        for (i in 0 until parcelCount) {
            // Smooth Lagrangian gyre + capillary radial oscillation inside the pond basin
            val seedAng = i * GrovePiTessellationMath.GOLDEN_ANGLE_PI_F
            val rNorm = sqrt(((i + 0.5f) / parcelCount.toFloat()).coerceIn(0.02f, 0.99f))
            val angularVel = (0.11f + 0.07f * (1.0f - rNorm)) * (if (i % 5 == 0) -0.7f else 1.0f)
            val curAng = seedAng + simTimeSec * angularVel + 0.14f * sin(simTimeSec * 1.4f + i * 0.37f)
            val radX = rNorm * 3.25f
            val radZ = rNorm * 2.95f

            val px = (pondCx + cos(curAng) * radX).coerceIn(0.6f, wx - 0.6f)
            val pz = (pondCz + sin(curAng) * radZ).coerceIn(0.6f, wz - 0.6f)
            val hw = reg.waterDepthAt(px, pz)
            if (hw <= 0.014f) continue

            val bedY = reg.terrainHeightAt(px, pz)
            val gx = (px / reg.cellSizeX).toInt().coerceIn(0, reg.sizeX - 1)
            val gz = (pz / reg.cellSizeZ).toInt().coerceIn(0, reg.sizeZ - 1)
            val cellIdx = reg.idx2D(gx, gz)
            val waveLift = pondWaves?.waveHeightAtCell(reg, cellIdx, px, pz, simTimeSec) ?: 0f
            val surfY = bedY + hw + waveLift

            val isShoreFoam = (hw < 0.065f)
            val isSubsurfaceParcel = (!isShoreFoam && (i % 3 != 0))
            val depthFrac = if (isSubsurfaceParcel) (0.28f + 0.52f * ((i * 7) % 11) / 10.0f) else 0.98f
            val py = bedY + hw * depthFrac + waveLift * depthFrac

            projector(px, py, pz, pPeb)
            if (pPeb[3] <= 0f) continue
            val sc = pPeb[2].coerceIn(0.10f, 6.0f)
            if (sc < 0.14f) continue

            val shimmer = 0.55f + 0.45f * sin(simTimeSec * 4.6f + i * 1.91f)
            when {
                isShoreFoam -> {
                    // Subtle capillary surface-tension shoreline micro-foam cluster
                    val foamAlpha = (62 + (46f * shimmer).toInt()).coerceIn(42, 118)
                    fillPaint.color = Color.argb(foamAlpha, 224, 228, 226)
                    val rPx = (1.10f * d * sc.coerceAtMost(1.8f)).coerceIn(0.8f, 3.0f * d)
                    canvas.drawCircle(pPeb[0], pPeb[1], rPx, fillPaint)
                }
                isSubsurfaceParcel -> {
                    // Delicate translucent sunlit mineral & caustic motes beneath clear water
                    val subAlpha = (22 + (38f * sunUp * shimmer).toInt()).coerceIn(18, 64)
                    fillPaint.color = if (i % 2 == 0) {
                        Color.argb(subAlpha, 214, 218, 202)
                    } else {
                        Color.argb(subAlpha, 198, 206, 198)
                    }
                    val rPx = (1.0f * d * sc.coerceAtMost(1.7f)).coerceIn(0.75f, 2.6f * d)
                    canvas.drawCircle(pPeb[0], pPeb[1], rPx, fillPaint)
                }
                else -> {
                    // Soft silver-white surface Fresnel solar glint
                    projector(px, surfY + 0.005f, pz, pPeb)
                    if (pPeb[3] > 0f) {
                        val glAlpha = (55 + (88f * sunUp * shimmer).toInt()).coerceIn(42, 148)
                        fillPaint.color = Color.argb(glAlpha, 236, 238, 236)
                        val rPx = (1.15f * d * sc.coerceAtMost(1.9f)).coerceIn(0.85f, 3.2f * d)
                        canvas.drawCircle(pPeb[0], pPeb[1], rPx, fillPaint)
                    }
                }
            }
        }
    }

    /**
     * Renders a World-Corner-Anchored Triangulated Ground Mesh + Static World-Seeded Particulate Turf/Gravel
     * across the Driving Simulator circuit domain (`[-150..+150 m] x [-110..+110 m]`), so ground textures and soil/grass
     * particulates stay 100% locked to world coordinates as the car drives and turns!
     */
    fun drawDrivingWorldTexturedTerrain(
        canvas: Canvas,
        camX: Float,
        camZ: Float,
        sunDirX: Float,
        sunDirY: Float,
        sunDirZ: Float,
        lakeCx: Float,
        lakeCz: Float,
        lakeRx: Float,
        lakeRz: Float,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val cellM = 24.0f
        val snapX = floor(camX / cellM) * cellM
        val snapZ = floor(camZ / cellM) * cellM
        val sunUp = sunDirY.coerceIn(0.10f, 1.0f)
        val shadeBase = (0.46f + 0.58f * sunUp).coerceIn(0.42f, 1.06f)

        GrovePiTessellationMath.beginTriangleBatch()
        for (gz in -6..5) {
            val z0 = snapZ + gz * cellM
            val z1 = z0 + cellM
            val cellIz = (z0 / cellM).roundToInt()
            for (gx in -6..5) {
                val x0 = snapX + gx * cellM
                val x1 = x0 + cellM
                val cellIx = (x0 / cellM).roundToInt()

                projector(x0, -0.06f, z0, pT0)
                projector(x1, -0.06f, z0, pT1)
                projector(x1, -0.06f, z1, pT2)
                projector(x0, -0.06f, z1, pT3)
                if (pT0[3] <= 0f || pT1[3] <= 0f || pT2[3] <= 0f || pT3[3] <= 0f) continue

                val hash = GroveTextureVariance.hash2D(cellIx, cellIz, 0x3C91)
                val mx = 0.5f * (x0 + x1)
                val mz = 0.5f * (z0 + z1)
                val lNorm = ((mx - lakeCx) / (lakeRx + 14f)) * ((mx - lakeCx) / (lakeRx + 14f)) +
                    ((mz - lakeCz) / (lakeRz + 14f)) * ((mz - lakeCz) / (lakeRz + 14f))

                val baseTurf = when {
                    lNorm < 1.15f -> 0xFF2B5948.toInt() // Riparian pond-verge sedge loam
                    (hash and 3) == 0 -> 0xFF335E38.toInt() // Sunlit fescue meadow tile
                    (hash and 3) == 1 -> 0xFF294F32.toInt() // Mossy clover turf tile
                    (hash and 3) == 2 -> 0xFF3B5A36.toInt() // Warm olive-grassland strata
                    else -> 0xFF2E5439.toInt()
                }
                val microLit = shadeBase * (0.92f + 0.14f * ((hash and 15) / 15.0f))
                val cA = GrovePiTessellationMath.scaleColorRgb(baseTurf, microLit, 232)
                val cB = GrovePiTessellationMath.scaleColorRgb(baseTurf, microLit * 0.93f, 232)

                GrovePiTessellationMath.pushTriangle(pT0[0], pT0[1], cA, pT1[0], pT1[1], cB, pT2[0], pT2[1], cA)
                GrovePiTessellationMath.pushTriangle(pT0[0], pT0[1], cA, pT2[0], pT2[1], cA, pT3[0], pT3[1], cB)
            }
        }
        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)

        // World-corner-interpolated Particulate Ground (pebbles, clover loam crumbs & grass tufts) near the car!
        fillPaint.shader = null
        for (gz in -3..2) {
            val z0 = snapZ + gz * cellM
            val z1 = z0 + cellM
            val cellIz = (z0 / cellM).roundToInt()
            for (gx in -3..2) {
                val x0 = snapX + gx * cellM
                val x1 = x0 + cellM
                val cellIx = (x0 / cellM).roundToInt()
                projector(x0, -0.04f, z0, pT0)
                projector(x1, -0.04f, z0, pT1)
                projector(x1, -0.04f, z1, pT2)
                projector(x0, -0.04f, z1, pT3)
                if (pT0[3] <= 0f || pT1[3] <= 0f || pT2[3] <= 0f || pT3[3] <= 0f) continue

                val cellHash = GroveTextureVariance.hash2D(cellIx, cellIz, 0x71E3)
                for (p in 0 until 6) {
                    val h = GroveTextureVariance.hash2D(cellHash, p * 53 + 7, 0x29A1)
                    val u = 0.08f + 0.84f * ((h and 0xFF) / 255.0f)
                    val v = 0.08f + 0.84f * (((h ushr 8) and 0xFF) / 255.0f)
                    val iu = 1f - u; val iv = 1f - v
                    val px = iu * iv * pT0[0] + u * iv * pT1[0] + u * v * pT2[0] + iu * v * pT3[0]
                    val py = iu * iv * pT0[1] + u * iv * pT1[1] + u * v * pT2[1] + iu * v * pT3[1]
                    fillPaint.color = if ((p and 1) == 0) {
                        GrovePiTessellationMath.scaleColorRgb(0xFF7CB342.toInt(), shadeBase, 185)
                    } else {
                        GrovePiTessellationMath.scaleColorRgb(0xFF8D7B65.toInt(), shadeBase, 175)
                    }
                    canvas.drawCircle(px, py, (1.15f + 0.45f * (p and 1)) * d, fillPaint)
                }
            }
        }
    }

    /**
     * Renders 128 Shimmering Particulate Water Parcels, Plunge-Pool Foam Motes & Radial Wave Glints
     * on the Driving Simulator's Infield Fountain Lake!
     */
    fun drawDrivingLakeParticulateWater(
        canvas: Canvas,
        lakeCx: Float,
        lakeSurfaceY: Float,
        lakeCz: Float,
        lakeRx: Float,
        lakeRz: Float,
        fountainEnabled: Boolean,
        simTimeSec: Float,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
    ) {
        fillPaint.shader = null
        val count = 128
        for (i in 0 until count) {
            val baseR = sqrt(((i + 0.5f) / count.toFloat()).coerceIn(0.03f, 0.98f))
            // Outward fountain radial surface drift wrapping smoothly from plunge ring to shoreline
            val advectR = if (fountainEnabled) ((baseR + simTimeSec * 0.055f + (i % 7) * 0.04f) % 0.98f).coerceAtLeast(0.05f) else baseR
            val ang = i * GrovePiTessellationMath.GOLDEN_ANGLE_PI_F + simTimeSec * (0.09f * (1.1f - advectR))
            val wx = lakeCx + cos(ang) * lakeRx * advectR
            val wz = lakeCz + sin(ang) * lakeRz * advectR
            val wy = lakeSurfaceY + 0.02f * sin(advectR * 18f - simTimeSec * 3.8f)

            projector(wx, wy, wz, pPeb)
            if (pPeb[3] <= 0f) continue
            val sc = pPeb[2].coerceIn(0.05f, 3.0f)
            val gl = 0.55f + 0.45f * sin(simTimeSec * 5.2f + i * 1.7f)
            val isFoam = (advectR > 0.88f || (fountainEnabled && advectR < 0.24f))
            fillPaint.color = if (isFoam) {
                Color.argb((135 + (95f * gl).toInt()).coerceIn(100, 235), 228, 250, 255)
            } else {
                Color.argb((96 + (104f * gl).toInt()).coerceIn(75, 205), 96, 228, 245)
            }
            val rPx = ((if (isFoam) 1.65f else 1.25f) * d * (0.65f + 0.55f * sc)).coerceIn(0.9f, 3.8f * d)
            canvas.drawCircle(pPeb[0], pPeb[1], rPx, fillPaint)
        }
    }
}

/**
 * Multi-Layer High-Detail Meteorological Cloud Renderer (`DetailedCloudArtist`):
 * Upgrades sky cloud decks across Sanctuary Grove and Track Car Sim with:
 *   - High-troposphere `Cirrus uncinus` ("mare's-tail") hooked ice-crystal comma heads & wind-sheared gossamer filaments,
 *   - Mid-troposphere `Altocumulus` cellular cloudlet patches with solar translucent rims,
 *   - Multi-octave 9-floret `Cumulus mediocris` & `Cumulus congestus` cauliflower towers with Mie forward-scattered
 *     silver-lining solar rims, crisp sunlit upper turrets, ambient mid-billows, and Beer-Lambert dark self-shadowed bases!
 */
object DetailedCloudArtist {
    private val fogDstRect = RectF()
    private val fogPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var cachedTintRgb: Int = -1
    private var cachedTintFilter: LightingColorFilter? = null

    // Exact Flight-Sim Pre-Baked 96x96 Continuous Gaussian-FBM Soft Fog & Sheared Wispy Mist Kernels (`alpha -> 0` at r=1 -> ZERO bubble dots!)
    val softFogSheetBitmap: Bitmap by lazy {
        val sz = 96
        val pixels = IntArray(sz * sz)
        val half = (sz - 1) * 0.5f
        for (y in 0 until sz) {
            val ny = (y - half) / half
            for (x in 0 until sz) {
                val nx = (x - half) / half
                val r2 = nx * nx + ny * ny
                if (r2 >= 1.0f) {
                    pixels[y * sz + x] = 0
                } else {
                    val fbm = 0.84f +
                        0.10f * sin(nx * 5.2f + ny * 3.4f) * cos(ny * 4.7f - nx * 2.6f) +
                        0.06f * cos(nx * 9.8f - ny * 7.1f)
                    val edgeTaper = (1.0f - r2) * (1.0f - r2)
                    val gauss = exp(-r2 * 2.35f) * edgeTaper * fbm
                    val a = (gauss * 255.0f).roundToInt().coerceIn(0, 255)
                    pixels[y * sz + x] = (a shl 24) or 0x00FFFFFF
                }
            }
        }
        Bitmap.createBitmap(pixels, sz, sz, Bitmap.Config.ARGB_8888)
    }

    val wispyMistFilamentBitmap: Bitmap by lazy {
        val sz = 96
        val pixels = IntArray(sz * sz)
        val half = (sz - 1) * 0.5f
        for (y in 0 until sz) {
            val ny = (y - half) / half
            for (x in 0 until sz) {
                val nx = (x - half) / half
                val shearY = ny + 0.16f * sin(nx * 3.6f)
                val r2 = nx * nx * 0.92f + shearY * shearY * 1.85f
                if (r2 >= 1.0f) {
                    pixels[y * sz + x] = 0
                } else {
                    val streak = 0.76f + 0.24f * cos(shearY * 8.5f + sin(nx * 4.4f) * 1.8f)
                    val taper = (1.0f - r2) * (1.0f - r2)
                    val a = (exp(-r2 * 2.1f) * taper * streak * 235.0f).roundToInt().coerceIn(0, 255)
                    pixels[y * sz + x] = (a shl 24) or 0x00FFFFFF
                }
            }
        }
        Bitmap.createBitmap(pixels, sz, sz, Bitmap.Config.ARGB_8888)
    }

    fun drawSoftAtmosphericFogVeil(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        halfW: Float,
        halfH: Float,
        rgb: Int,
        alpha: Int,
        rotDeg: Float = 0f,
        wispyFilament: Boolean = false,
    ) {
        val a = alpha.coerceIn(0, 255)
        if (a <= 3 || halfW <= 1.2f || halfH <= 1.2f) return
        val cleanRgb = rgb and 0x00FFFFFF
        if (cleanRgb != cachedTintRgb || cachedTintFilter == null) {
            cachedTintRgb = cleanRgb
            cachedTintFilter = LightingColorFilter(cleanRgb, 0)
        }
        fogPaint.colorFilter = cachedTintFilter
        fogPaint.alpha = a
        val bmp = if (wispyFilament) wispyMistFilamentBitmap else softFogSheetBitmap
        fogDstRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        if (abs(rotDeg) > 0.8f) {
            canvas.save()
            canvas.rotate(rotDeg, cx, cy)
            canvas.drawBitmap(bmp, null, fogDstRect, fogPaint)
            canvas.restore()
        } else {
            canvas.drawBitmap(bmp, null, fogDstRect, fogPaint)
        }
    }

    fun computeTwilightFogTintRgb(baseGray: Int, daylight01: Float, twilight01: Float, isRim: Boolean): Int {
        val warmAddR = (twilight01 * (if (isRim) 46f else 22f)).roundToInt()
        val warmAddG = (twilight01 * (if (isRim) 18f else 6f)).roundToInt()
        val nightBlueB = ((1.0f - daylight01) * 28f).roundToInt()
        val lift = if (isRim) 28 else 0
        val r = (baseGray + lift + warmAddR).coerceIn(38, 254)
        val g = (baseGray + lift + warmAddG).coerceIn(46, 253)
        val b = (baseGray + lift + nightBlueB).coerceIn(64, 255)
        return (r shl 16) or (g shl 8) or b
    }

    private fun lerpRgb(rgb0: Int, rgb1: Int, tRaw: Float): Int {
        val t = tRaw.coerceIn(0f, 1f)
        val r0 = (rgb0 ushr 16) and 0xFF; val g0 = (rgb0 ushr 8) and 0xFF; val b0 = rgb0 and 0xFF
        val r1 = (rgb1 ushr 16) and 0xFF; val g1 = (rgb1 ushr 8) and 0xFF; val b1 = rgb1 and 0xFF
        val r = (r0 + (r1 - r0) * t).roundToInt().coerceIn(0, 255)
        val g = (g0 + (g1 - g0) * t).roundToInt().coerceIn(0, 255)
        val b = (b0 + (b1 - b0) * t).roundToInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or b
    }

    fun drawDetailedRelativeSkyCloudCell(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        cw: Float,
        ch: Float,
        cType: Int,
        optDens: Float,
        baseGray: Int,
        sunScreenX: Float,
        sunAboveHorizon: Boolean,
        isPrecipitating: Boolean,
        cellSeed: Int,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
        liquidWaterDensityKgM3: Float = 0.0010f,
        daylight01: Float = 1.0f,
        twilight01: Float = 0.0f,
        windShearDrag: Float = 0.14f,
        draggedFogMass01: Float = 0.24f,
        simTimeSec: Float = 0.0f,
    ) {
        val sunDirSign = if (sunScreenX >= cx) 1.0f else -1.0f
        val silverProximity = if (sunAboveHorizon) (1.0f - (abs(sunScreenX - cx) / (cw * 4.5f)).coerceIn(0f, 1f)) else (0.35f * twilight01)
        val densityNorm = ((liquidWaterDensityKgM3 - 0.0002f) / 0.0026f).coerceIn(0f, 1f)

        val topCloudRgb = computeTwilightFogTintRgb(baseGray, daylight01, twilight01, isRim = false)
        val rimCloudRgb = computeTwilightFogTintRgb(min(250, baseGray + 18), daylight01, twilight01, isRim = true)
        val darkAtten = (1.0f - (0.28f + 0.26f * densityNorm + 0.14f * optDens)).coerceIn(0.38f, 0.90f)
        val darkBaseRgb = (
            ((((topCloudRgb ushr 16) and 0xFF) * darkAtten).roundToInt().coerceIn(28, 235) shl 16) or
                (((((topCloudRgb ushr 8) and 0xFF) * (darkAtten * 1.03f)).roundToInt().coerceIn(34, 240)) shl 8) or
                ((((topCloudRgb and 0xFF) * (darkAtten * 1.10f)).roundToInt().coerceIn(48, 250)))
            )

        if (cType == 0) {
            // 1) High-Altitude Wind-Sheared Cirrus / Mist Filaments (clearly legible soft natural silver ribbons)
            val wispAlpha = ((68f + 92f * optDens) * (0.58f + 0.42f * daylight01)).roundToInt().coerceIn(38, 152)
            drawSoftAtmosphericFogVeil(canvas, cx, cy, cw * 1.56f, ch * 0.56f, topCloudRgb, wispAlpha, rotDeg = windShearDrag * 11f, wispyFilament = true)
            drawSoftAtmosphericFogVeil(canvas, cx + sunDirSign * cw * 0.24f, cy - ch * 0.12f, cw * 1.24f, ch * 0.40f, rimCloudRgb, (wispAlpha * 0.80f).roundToInt(), rotDeg = -windShearDrag * 7f, wispyFilament = false)
            return
        }

        if (cType == 1) {
            // 2) Mid-Level Stratified Altostratus / Altocumulus Mist Sheet Bank
            val acAlpha = ((82f + 100f * optDens) * (0.56f + 0.44f * daylight01)).roundToInt().coerceIn(48, 174)
            drawSoftAtmosphericFogVeil(canvas, cx, cy + ch * 0.14f, cw * 1.45f, ch * 0.64f, darkBaseRgb, (acAlpha * 0.78f).roundToInt(), wispyFilament = true)
            for (p in 0 until 4) {
                val frac = (p / 3.0f) * 2.0f - 1.0f
                val px = cx + frac * cw * 0.72f
                val py = cy + sin(cellSeed * 1.3f + p * 1.7f + simTimeSec * 0.08f) * ch * 0.18f
                val sw = cw * (0.70f - 0.14f * abs(frac))
                val sh = ch * 0.58f
                drawSoftAtmosphericFogVeil(canvas, px, py, sw, sh, lerpRgb(darkBaseRgb, topCloudRgb, 0.62f), (acAlpha * 0.88f).roundToInt(), wispyFilament = false)
                drawSoftAtmosphericFogVeil(canvas, px + sunDirSign * cw * 0.08f, py - ch * 0.10f, sw * 0.94f, sh * 0.70f, rimCloudRgb, (acAlpha * (0.64f + 0.26f * silverProximity)).roundToInt(), rotDeg = frac * 6f, wispyFilament = true)
            }
            return
        }

        // 3) Coupled Navier-Stokes Convective Fog Cumulus & Baroclinic Congestus Banks (soft natural cream-ivory/dove-silver bodies!)
        val towerScaleBase = if (cType == 3) 1.28f else 1.0f
        val fogAlpha = ((95f + 98f * optDens) * (0.54f + 0.46f * daylight01) * (0.86f + 0.14f * densityNorm)).roundToInt().coerceIn(58, 192)
        val bellyCol = lerpRgb(darkBaseRgb, topCloudRgb, 0.34f)
        val midFogCol = lerpRgb(darkBaseRgb, topCloudRgb, 0.68f)
        val crownFogCol = lerpRgb(topCloudRgb, rimCloudRgb, 0.56f + 0.34f * silverProximity)

        // Layer A: Broad soft-feathered horizontal LCL condensation base fog stratum (Beer-Lambert self-shadowed)
        drawSoftAtmosphericFogVeil(canvas, cx, cy + ch * 0.22f, cw * 1.34f, ch * 0.58f, bellyCol, fogAlpha, wispyFilament = false)
        drawSoftAtmosphericFogVeil(canvas, cx - windShearDrag * cw * 0.28f, cy + ch * 0.30f, cw * 1.48f, ch * 0.40f, darkBaseRgb, (fogAlpha * 0.72f).roundToInt(), wispyFilament = true)

        // Layer B: 5 Wide Overlapping Gaussian-FBM Convective Vapor Veils (stretched fog domes, NEVER circular bubble dots!)
        val effLayers = if (cType == 3) 6 else 5
        val sunShiftX = sunDirSign * cw * 0.11f
        for (L in 0 until effLayers) {
            val frac = (L.toFloat() / (effLayers - 1).toFloat()) * 2.0f - 1.0f
            val towerScale = if (cType == 3 && abs(frac) < 0.52f) 1.26f else towerScaleBase
            val sheetHalfW = cw * (0.74f - 0.18f * abs(frac)) * towerScale
            val sheetHalfH = (ch * (0.54f - 0.10f * abs(frac)) * towerScale).coerceAtLeast(sheetHalfW * 0.36f)
            val lx = cx + frac * cw * 0.66f
            val ly = cy - ch * (0.22f * towerScale - 0.14f * abs(frac) + 0.05f * sin(cellSeed + L * 1.4f))

            if (fogAlpha > 26) {
                drawSoftAtmosphericFogVeil(
                    canvas, lx + sunShiftX, ly - sheetHalfH * 0.16f,
                    sheetHalfW * 1.12f, sheetHalfH * 0.90f,
                    rimCloudRgb, (fogAlpha * (0.48f + 0.28f * silverProximity)).roundToInt(),
                    wispyFilament = false,
                )
            }
            drawSoftAtmosphericFogVeil(
                canvas, lx, ly + sheetHalfH * 0.06f,
                sheetHalfW, sheetHalfH * 0.86f,
                midFogCol, (fogAlpha * 0.90f).roundToInt(),
                wispyFilament = false,
            )
            drawSoftAtmosphericFogVeil(
                canvas, lx + sunShiftX * 0.45f, ly - sheetHalfH * 0.08f,
                sheetHalfW * 1.06f, sheetHalfH * 0.62f,
                crownFogCol, (fogAlpha * 0.78f).roundToInt(),
                rotDeg = sin(cellSeed + L.toFloat()) * 8f,
                wispyFilament = true,
            )
        }

        // Layer C: Wind-Sheared Entrained Trailing Fog Plumes dragged downwind out of the cloud bank!
        if (draggedFogMass01 > 0.14f) {
            val plumeAlpha = (fogAlpha * draggedFogMass01 * 0.68f).roundToInt().coerceIn(16, 132)
            for (s in 1..3) {
                val t = s / 3.0f
                val sx = cx + windShearDrag * cw * (0.85f + 0.75f * t)
                val sy = cy + ch * (0.04f + 0.12f * t)
                drawSoftAtmosphericFogVeil(
                    canvas, sx, sy,
                    cw * (0.64f - 0.10f * s), ch * (0.36f - 0.05f * s),
                    lerpRgb(midFogCol, rimCloudRgb, t * 0.65f),
                    (plumeAlpha * (1.06f - 0.24f * t)).roundToInt(),
                    rotDeg = windShearDrag * 14f,
                    wispyFilament = true,
                )
            }
        }

        // Layer D: Soft Virga Mist Veil & Slanted Rain Shafts under precipitating cells
        if (isPrecipitating && optDens > 0.48f) {
            drawSoftAtmosphericFogVeil(
                canvas, cx - 5f * d, cy + ch * 1.05f,
                cw * 0.96f, ch * 0.88f,
                lerpRgb(darkBaseRgb, 0xAAB6BE, 0.45f),
                (fogAlpha * 0.42f).roundToInt().coerceIn(16, 86),
                rotDeg = -8f,
                wispyFilament = true,
            )
            linePaint.style = Paint.Style.STROKE
            linePaint.color = Color.argb(46, 196, 206, 212)
            linePaint.strokeWidth = 1.0f * d
            for (v in -2..2) {
                val vx0 = cx + v * (cw * 0.28f)
                canvas.drawLine(vx0, cy + ch * 0.48f, vx0 - 8f * d, cy + ch * 1.88f, linePaint)
            }
        }
    }
}
