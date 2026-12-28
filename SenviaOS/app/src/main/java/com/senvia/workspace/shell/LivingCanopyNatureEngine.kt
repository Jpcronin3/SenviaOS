package com.senvia.workspace.shell

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import com.senvia.workspace.config.SenviaPreferences
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Living Canopy Botanical Nature Engine (v2):
 *   - Multi-inflection Catmull-Rom S-curve & catenary winding vines with lateral offshoot twigs;
 *   - 3-tier dense foliage: woodland fern fronds, compound 3-leaf sprays, and swaying seed-plume reeds;
 *   - Naturally distributed botanical flower clusters (open blooms + companion blooms + teardrop buds);
 *   - After-Dusk firefly lanterns & moonlit moss shading;
 *   - Autonomous social AI birds that gather in flocks at reed beds & blossom patches to feed together,
 *     hover at wildflowers, perch on curving vines, and scout the Cognitive Core.
 *
 * Pre-allocated Paths/Paints for zero per-frame heap garbage on the hardware Canopy Canvas.
 */
object LivingCanopyNatureEngine {

    private const val MAX_BIRDS = 6
    private const val TRAIL_LEN = 5
    private const val MOTE_COUNT = 18

    private const val STATE_PERCHED = 0
    private const val STATE_FLYING_ARC = 1
    private const val STATE_HOVER_FLOWER = 2
    private const val STATE_CORE_SCOUT = 3
    private const val STATE_GATHER_FEED = 4

    /** Multi-waypoint winding vine interpolated via smooth Catmull-Rom -> Cubic Bezier curves. */
    private class WindingVineChain(
        val points: FloatArray,
        val baseWidth: Float,
        val tipWidth: Float,
        val leafDensity: Int,
        val hasLateralTwigs: Boolean = true,
        val isLowerDeck: Boolean = false,
    )

    private class FernAnchor(
        val x: Float,
        val y: Float,
        val angleRad: Float,
        val length: Float,
        val curveSign: Float,
        val isLowerDeck: Boolean = false,
    )

    /** Swaying reed / seed-plume bed where birds gather to perch on reeds and feed on seeds. */
    private class ReedBedSpec(
        val baseX: Float,
        val baseY: Float,
        val stalkCount: Int,
        val height: Float,
        val leanDir: Float,
        val isLowerDeck: Boolean = false,
    )

    /** Natural botanical flower cluster (cyme/inflorescence) with unequal blooms + unopened buds. */
    private class FlowerClusterSpec(
        val cx: Float,
        val cy: Float,
        val primaryRadius: Float,
        val bloomCount: Int,
        val budCount: Int,
        val spread: Float,
        val seed: Int,
        val isLowerDeck: Boolean = false,
    )

    /** Communal gathering & feeding ground (anchored at reed plumes or dense blossom/berry nodes). */
    private class FeedingPatch(
        val x: Float,
        val y: Float,
        val isReedBed: Boolean,
        val isLowerDeck: Boolean = false,
    )

    private class AiBirdAgent(val slot: Int) {
        var initialized: Boolean = false
        var state: Int = STATE_PERCHED
        var x: Float = 120f
        var y: Float = 140f
        var vx: Float = 0f
        var vy: Float = 0f
        var facing: Float = 1f
        var bankRad: Float = 0f

        var startX: Float = 120f
        var startY: Float = 140f
        var ctrlX: Float = 240f
        var ctrlY: Float = 80f
        var targetX: Float = 360f
        var targetY: Float = 140f
        var flightProgress: Float = 0f
        var flightDurationSec: Float = 1.6f

        var perchAnchorIdx: Int = 0
        var flowerClusterIdx: Int = 0
        var feedPatchIdx: Int = 0
        var feedSlotOffset: Float = 0f
        var peckPhase: Float = 0f
        var stateTimerSec: Float = 1.5f
        var wingPhase: Float = 0f
        var chirpPulseSec: Float = 0f
        var orbitAngleRad: Float = 0f

        val trailX = FloatArray(TRAIL_LEN)
        val trailY = FloatArray(TRAIL_LEN)
        var trailHead: Int = 0
        var trailSampleAcc: Float = 0f
    }

    private val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val leafFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val petalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val birdFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val birdStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val vinePath = Path()
    private val leafPath = Path()
    private val birdBodyPath = Path()
    private val birdWingPath = Path()

    private val birds = Array(MAX_BIRDS) { AiBirdAgent(it) }
    private var lastUpdateUptimeMs: Long = 0L
    private var lastLayoutLandscape: Boolean = false
    private var rngSeed: Int = 0x5E471A23
    private var activeSocialPatchIdx: Int = 0
    private var socialGatherCooldownSec: Float = 2.4f

    // -------------------------------------------------------------------------
    // PORTRAIT WINDING S-CURVE VINES, FERNS, REEDS & NATURAL FLOWER CLUSTERS
    // -------------------------------------------------------------------------
    private val portraitVines = arrayOf(
        // Left border winding S-curve climbing vine (meanders naturally across margin)
        WindingVineChain(
            floatArrayOf(18f, 1582f, 34f, 1435f, 14f, 1280f, 33f, 1110f, 15f, 935f, 32f, 760f, 16f, 585f, 35f, 405f, 17f, 215f, 30f, 36f),
            baseWidth = 4.4f, tipWidth = 2.2f, leafDensity = 2,
        ),
        // Secondary intertwined left companion vine
        WindingVineChain(
            floatArrayOf(30f, 1540f, 15f, 1365f, 32f, 1190f, 18f, 1015f, 30f, 845f, 19f, 665f, 31f, 485f, 22f, 295f, 42f, 96f, 118f, 30f),
            baseWidth = 2.8f, tipWidth = 1.3f, leafDensity = 2, hasLateralTwigs = false,
        ),
        // Upper-left hanging catenary canopy boughs curving gently toward Cognitive Core
        WindingVineChain(
            floatArrayOf(28f, 38f, 92f, 20f, 166f, 46f, 232f, 74f, 292f, 78f),
            baseWidth = 3.2f, tipWidth = 1.4f, leafDensity = 3,
        ),
        WindingVineChain(
            floatArrayOf(26f, 265f, 68f, 218f, 116f, 196f, 158f, 154f, 196f, 132f),
            baseWidth = 2.7f, tipWidth = 1.2f, leafDensity = 3,
        ),
        // Right border winding S-curve climbing vine
        WindingVineChain(
            floatArrayOf(702f, 1582f, 686f, 1430f, 706f, 1270f, 687f, 1105f, 705f, 930f, 688f, 755f, 704f, 580f, 685f, 398f, 703f, 210f, 690f, 36f),
            baseWidth = 4.4f, tipWidth = 2.2f, leafDensity = 2,
        ),
        // Secondary intertwined right companion vine
        WindingVineChain(
            floatArrayOf(690f, 1535f, 705f, 1360f, 688f, 1185f, 702f, 1010f, 689f, 840f, 701f, 660f, 688f, 480f, 698f, 290f, 678f, 94f, 602f, 30f),
            baseWidth = 2.8f, tipWidth = 1.3f, leafDensity = 2, hasLateralTwigs = false,
        ),
        // Upper-right hanging catenary canopy boughs
        WindingVineChain(
            floatArrayOf(692f, 38f, 628f, 20f, 554f, 46f, 488f, 74f, 428f, 78f),
            baseWidth = 3.2f, tipWidth = 1.4f, leafDensity = 3,
        ),
        WindingVineChain(
            floatArrayOf(694f, 265f, 652f, 218f, 604f, 196f, 562f, 154f, 524f, 132f),
            baseWidth = 2.7f, tipWidth = 1.2f, leafDensity = 3,
        ),
        // Organic asymmetric Cognitive Core wreath boughs cradling outside r=176
        WindingVineChain(
            floatArrayOf(154f, 256f, 156f, 344f, 192f, 422f, 262f, 468f, 348f, 480f),
            baseWidth = 2.9f, tipWidth = 1.4f, leafDensity = 3,
        ),
        WindingVineChain(
            floatArrayOf(566f, 256f, 564f, 344f, 528f, 422f, 458f, 468f, 372f, 480f),
            baseWidth = 2.9f, tipWidth = 1.4f, leafDensity = 3,
        ),
        // Undulating multi-wave horizontal vine garland above launcher deck (y ~ 595)
        WindingVineChain(
            floatArrayOf(22f, 598f, 118f, 586f, 236f, 602f, 360f, 589f, 484f, 602f, 602f, 586f, 698f, 597f),
            baseWidth = 2.5f, tipWidth = 1.7f, leafDensity = 2,
        ),
        // Lower-deck undulating runners (between launchers/meters, above Triadic, and framing 3D Cube)
        WindingVineChain(
            floatArrayOf(28f, 744f, 145f, 737f, 285f, 749f, 435f, 738f, 575f, 749f, 692f, 743f),
            baseWidth = 2.2f, tipWidth = 1.5f, leafDensity = 2, isLowerDeck = true,
        ),
        WindingVineChain(
            floatArrayOf(30f, 1272f, 150f, 1263f, 290f, 1277f, 430f, 1264f, 570f, 1277f, 690f, 1270f),
            baseWidth = 2.4f, tipWidth = 1.6f, leafDensity = 2, isLowerDeck = true,
        ),
    )

    private val landscapeVines = arrayOf(
        // Left outer winding S-curve vine
        WindingVineChain(
            floatArrayOf(18f, 850f, 32f, 705f, 14f, 545f, 31f, 380f, 15f, 205f, 26f, 22f, 140f, 14f, 285f, 28f, 415f, 20f),
            baseWidth = 4.1f, tipWidth = 1.5f, leafDensity = 2,
        ),
        // Center trellis winding double-vine up x ~ 740 branching left & right at canopy crown
        WindingVineChain(
            floatArrayOf(738f, 852f, 752f, 700f, 728f, 535f, 750f, 370f, 730f, 195f, 740f, 24f, 615f, 14f, 488f, 34f),
            baseWidth = 4.2f, tipWidth = 1.5f, leafDensity = 2,
        ),
        WindingVineChain(
            floatArrayOf(744f, 820f, 730f, 620f, 748f, 440f, 734f, 255f, 742f, 26f, 865f, 14f, 1005f, 30f, 1135f, 20f),
            baseWidth = 2.9f, tipWidth = 1.4f, leafDensity = 2,
        ),
        // Right outer winding S-curve vine
        WindingVineChain(
            floatArrayOf(1462f, 850f, 1448f, 695f, 1466f, 530f, 1449f, 365f, 1465f, 195f, 1454f, 22f, 1335f, 14f, 1205f, 28f),
            baseWidth = 4.1f, tipWidth = 1.5f, leafDensity = 2,
        ),
        // Left-pane Cognitive Core wreath boughs
        WindingVineChain(
            floatArrayOf(166f, 302f, 172f, 396f, 214f, 474f, 286f, 514f, 362f, 524f),
            baseWidth = 2.7f, tipWidth = 1.4f, leafDensity = 3,
        ),
        WindingVineChain(
            floatArrayOf(574f, 302f, 568f, 396f, 526f, 474f, 454f, 514f, 378f, 524f),
            baseWidth = 2.7f, tipWidth = 1.4f, leafDensity = 3,
        ),
        // Left-pane & Right-pane horizontal undulating garlands
        WindingVineChain(
            floatArrayOf(22f, 640f, 155f, 631f, 315f, 646f, 485f, 632f, 635f, 645f, 732f, 638f),
            baseWidth = 2.3f, tipWidth = 1.5f, leafDensity = 2,
        ),
        WindingVineChain(
            floatArrayOf(750f, 542f, 905f, 533f, 1085f, 548f, 1275f, 534f, 1454f, 541f),
            baseWidth = 2.3f, tipWidth = 1.5f, leafDensity = 2, isLowerDeck = true,
        ),
    )

    // Lush woodland understory fern fronds
    private val portraitFerns = arrayOf(
        FernAnchor(22f, 1572f, -1.05f, 66f, 1f),
        FernAnchor(28f, 1565f, -0.68f, 52f, 1f),
        FernAnchor(698f, 1572f, -2.09f, 66f, -1f),
        FernAnchor(692f, 1565f, -2.46f, 52f, -1f),
        FernAnchor(24f, 594f, -0.52f, 46f, 1f),
        FernAnchor(696f, 594f, -2.62f, 46f, -1f),
        FernAnchor(26f, 42f, 0.62f, 48f, 1f),
        FernAnchor(694f, 42f, 2.52f, 48f, -1f),
        FernAnchor(178f, 382f, 0.45f, 40f, 1f),
        FernAnchor(542f, 382f, 2.69f, 40f, -1f),
        FernAnchor(30f, 1272f, -0.45f, 42f, 1f, isLowerDeck = true),
        FernAnchor(690f, 1272f, -2.69f, 42f, -1f, isLowerDeck = true),
    )

    private val landscapeFerns = arrayOf(
        FernAnchor(20f, 846f, -0.95f, 62f, 1f),
        FernAnchor(26f, 842f, -0.58f, 48f, 1f),
        FernAnchor(740f, 846f, -1.25f, 56f, 1f),
        FernAnchor(740f, 846f, -1.89f, 56f, -1f),
        FernAnchor(1460f, 846f, -2.18f, 62f, -1f),
        FernAnchor(1454f, 842f, -2.55f, 48f, -1f),
        FernAnchor(24f, 26f, 0.58f, 46f, 1f),
        FernAnchor(1456f, 26f, 2.56f, 46f, -1f),
    )

    // Swaying lakeside/meadow reeds & golden seed-plumes where birds gather & feed!
    private val portraitReedBeds = arrayOf(
        ReedBedSpec(42f, 596f, 5, 78f, 1f),
        ReedBedSpec(678f, 596f, 5, 78f, -1f),
        ReedBedSpec(52f, 1574f, 6, 94f, 1f),
        ReedBedSpec(668f, 1574f, 6, 94f, -1f),
        ReedBedSpec(74f, 1272f, 4, 58f, 1f, isLowerDeck = true),
        ReedBedSpec(646f, 1272f, 4, 58f, -1f, isLowerDeck = true),
    )

    private val landscapeReedBeds = arrayOf(
        ReedBedSpec(44f, 848f, 5, 84f, 1f),
        ReedBedSpec(714f, 848f, 5, 82f, -1f),
        ReedBedSpec(766f, 848f, 5, 82f, 1f),
        ReedBedSpec(1436f, 848f, 5, 84f, -1f),
        ReedBedSpec(56f, 638f, 4, 62f, 1f),
    )

    // Naturally distributed organic flower clusters (varying bloom counts, unequal spacing, plus buds!)
    private val portraitFlowerClusters = arrayOf(
        FlowerClusterSpec(84f, 34f, 6.6f, 3, 2, 19f, 11),
        FlowerClusterSpec(218f, 68f, 6.2f, 4, 2, 22f, 23),
        FlowerClusterSpec(134f, 184f, 5.8f, 2, 2, 16f, 37),
        FlowerClusterSpec(26f, 355f, 6.0f, 3, 1, 17f, 49),
        FlowerClusterSpec(212f, 434f, 6.4f, 3, 2, 20f, 61),
        FlowerClusterSpec(338f, 478f, 6.8f, 4, 3, 24f, 73),
        FlowerClusterSpec(636f, 34f, 6.6f, 3, 2, 19f, 89),
        FlowerClusterSpec(502f, 68f, 6.2f, 4, 2, 22f, 101),
        FlowerClusterSpec(586f, 184f, 5.8f, 2, 2, 16f, 113),
        FlowerClusterSpec(694f, 368f, 6.0f, 3, 1, 17f, 127),
        FlowerClusterSpec(508f, 434f, 6.4f, 3, 2, 20f, 139),
        FlowerClusterSpec(142f, 591f, 5.8f, 3, 2, 18f, 151),
        FlowerClusterSpec(364f, 593f, 6.2f, 2, 2, 16f, 163),
        FlowerClusterSpec(576f, 590f, 5.8f, 3, 2, 18f, 179),
        FlowerClusterSpec(24f, 882f, 5.9f, 2, 2, 15f, 193),
        FlowerClusterSpec(696f, 924f, 5.9f, 3, 1, 17f, 211),
        FlowerClusterSpec(26f, 1148f, 6.1f, 3, 2, 18f, 223),
        FlowerClusterSpec(694f, 1166f, 6.1f, 2, 2, 16f, 239),
        FlowerClusterSpec(196f, 742f, 5.4f, 2, 2, 15f, 251, isLowerDeck = true),
        FlowerClusterSpec(528f, 745f, 5.4f, 3, 1, 16f, 269, isLowerDeck = true),
        FlowerClusterSpec(168f, 1269f, 6.0f, 3, 2, 19f, 281, isLowerDeck = true),
        FlowerClusterSpec(384f, 1271f, 6.3f, 3, 2, 20f, 293, isLowerDeck = true),
        FlowerClusterSpec(562f, 1269f, 5.9f, 2, 2, 16f, 307, isLowerDeck = true),
        FlowerClusterSpec(34f, 1495f, 6.4f, 3, 2, 19f, 317),
        FlowerClusterSpec(686f, 1488f, 6.4f, 3, 2, 19f, 331),
    )

    private val landscapeFlowerClusters = arrayOf(
        FlowerClusterSpec(118f, 22f, 6.4f, 3, 2, 19f, 17),
        FlowerClusterSpec(312f, 24f, 6.2f, 3, 2, 18f, 31),
        FlowerClusterSpec(22f, 330f, 6.0f, 3, 1, 17f, 43),
        FlowerClusterSpec(224f, 482f, 6.3f, 3, 2, 20f, 59),
        FlowerClusterSpec(370f, 522f, 6.6f, 4, 2, 23f, 71),
        FlowerClusterSpec(516f, 482f, 6.3f, 3, 2, 20f, 83),
        FlowerClusterSpec(605f, 22f, 6.0f, 3, 2, 18f, 97),
        FlowerClusterSpec(740f, 165f, 6.4f, 3, 2, 19f, 109),
        FlowerClusterSpec(738f, 425f, 6.1f, 3, 2, 18f, 127),
        FlowerClusterSpec(895f, 20f, 6.2f, 3, 2, 19f, 137),
        FlowerClusterSpec(1115f, 24f, 6.0f, 2, 2, 16f, 149),
        FlowerClusterSpec(1330f, 20f, 6.4f, 3, 2, 19f, 167),
        FlowerClusterSpec(1456f, 355f, 6.0f, 3, 2, 18f, 181),
        FlowerClusterSpec(1456f, 665f, 6.2f, 3, 1, 17f, 197),
        FlowerClusterSpec(188f, 636f, 5.6f, 3, 2, 17f, 213),
        FlowerClusterSpec(548f, 642f, 5.6f, 3, 2, 17f, 229),
        FlowerClusterSpec(940f, 538f, 5.9f, 3, 2, 18f, 241, isLowerDeck = true),
        FlowerClusterSpec(1280f, 542f, 5.9f, 3, 2, 18f, 257, isLowerDeck = true),
    )

    // Communal gathering & feeding patches (at reed seed-heads & dense flower/berry clusters!)
    private val portraitFeedingPatches = arrayOf(
        FeedingPatch(64f, 552f, isReedBed = true),
        FeedingPatch(656f, 552f, isReedBed = true),
        FeedingPatch(344f, 474f, isReedBed = false),
        FeedingPatch(218f, 66f, isReedBed = false),
        FeedingPatch(502f, 66f, isReedBed = false),
        FeedingPatch(82f, 1510f, isReedBed = true),
        FeedingPatch(638f, 1510f, isReedBed = true),
        FeedingPatch(96f, 1236f, isReedBed = true, isLowerDeck = true),
    )

    private val landscapeFeedingPatches = arrayOf(
        FeedingPatch(68f, 786f, isReedBed = true),
        FeedingPatch(700f, 786f, isReedBed = true),
        FeedingPatch(782f, 786f, isReedBed = true),
        FeedingPatch(1414f, 786f, isReedBed = true),
        FeedingPatch(370f, 518f, isReedBed = false),
        FeedingPatch(740f, 162f, isReedBed = false),
    )

    private val portraitPerches = floatArrayOf(
        86f, 32f,
        226f, 70f,
        148f, 176f,
        196f, 408f,
        304f, 474f,
        416f, 474f,
        524f, 408f,
        572f, 176f,
        494f, 70f,
        634f, 32f,
        104f, 591f,
        275f, 596f,
        445f, 597f,
        616f, 591f,
        28f, 832f,
        692f, 832f,
        128f, 1268f,
        360f, 1272f,
        592f, 1269f,
    )

    private val landscapePerches = floatArrayOf(
        130f, 20f,
        295f, 24f,
        220f, 480f,
        355f, 520f,
        518f, 480f,
        615f, 22f,
        740f, 158f,
        740f, 415f,
        740f, 635f,
        900f, 20f,
        1115f, 24f,
        1325f, 20f,
        175f, 636f,
        555f, 642f,
        955f, 538f,
        1285f, 542f,
    )

    fun notifyTouchRipple(designX: Float, designY: Float, isLandscape: Boolean) {
        val perches = if (isLandscape) landscapePerches else portraitPerches
        val clusters = if (isLandscape) landscapeFlowerClusters else portraitFlowerClusters
        val patches = if (isLandscape) landscapeFeedingPatches else portraitFeedingPatches
        for (b in birds) {
            if (!b.initialized) continue
            if ((b.state == STATE_PERCHED || b.state == STATE_GATHER_FEED) &&
                hypot(b.x - designX, b.y - designY) < 160f
            ) {
                launchBirdToNextTarget(b, perches, clusters, patches, isLandscape, forceFlight = true)
            }
        }
    }

    fun renderCanopyNatureLayer(
        canvas: Canvas,
        isLandscape: Boolean,
        lowerDeckSlideOffsetPx: Float,
        keypadSlideProgress: Float,
        flowerStyle: String,
        birdCount: Int,
        duskMode: Boolean,
        telemetry: SenviaTelemetry,
    ) {
        val nowMs = SystemClock.uptimeMillis()
        val dtSec = if (lastUpdateUptimeMs == 0L) {
            0.033f
        } else {
            ((nowMs - lastUpdateUptimeMs) / 1000f).coerceIn(0.005f, 0.12f)
        }
        lastUpdateUptimeMs = nowMs
        val tSec = (nowMs % 3_600_000L) / 1000f

        if (isLandscape != lastLayoutLandscape) {
            lastLayoutLandscape = isLandscape
            for (b in birds) b.initialized = false
        }

        val vines = if (isLandscape) landscapeVines else portraitVines
        val ferns = if (isLandscape) landscapeFerns else portraitFerns
        val reeds = if (isLandscape) landscapeReedBeds else portraitReedBeds
        val clusters = if (isLandscape) landscapeFlowerClusters else portraitFlowerClusters
        val patches = if (isLandscape) landscapeFeedingPatches else portraitFeedingPatches
        val perches = if (isLandscape) landscapePerches else portraitPerches
        val showLowerGarlands = keypadSlideProgress < 0.85f
        val activeBirds = birdCount.coerceIn(0, MAX_BIRDS)

        // Coordinate periodic communal flock gathering at a reed bed or blossom patch!
        socialGatherCooldownSec -= dtSec
        if (activeBirds > 0 && socialGatherCooldownSec <= 0f && patches.isNotEmpty()) {
            socialGatherCooldownSec = 9.5f + (nextRand() % 45) * 0.1f
            var pick = nextRand() % patches.size
            if (patches[pick].isLowerDeck && !showLowerGarlands) {
                pick = 0
            }
            activeSocialPatchIdx = pick
            val patch = patches[pick]
            var invited = 0
            for (i in 0 until activeBirds) {
                val ag = birds[i]
                if (!ag.initialized) continue
                if (ag.state == STATE_PERCHED || (invited == 0 && ag.state != STATE_GATHER_FEED)) {
                    sendBirdToGatherPatch(ag, pick, patch, invited)
                    invited++
                    if (invited >= min(activeBirds, 3)) break
                }
            }
        }

        // 1. Precompute firefly positions first so nearby ferns, vines, leaves & wildflowers receive directional proximity glow & shadow contrast!
        updateFireflyFieldPositions(isLandscape, tSec, duskMode)

        // 2. Understory woodland fern fronds for deep layered foliage (stationary Y anchors; zero drift on keypad slide)
        @Suppress("UNUSED_PARAMETER")
        val stationaryVineOffset = lowerDeckSlideOffsetPx * 0f
        for ((fIdx, fn) in ferns.withIndex()) {
            if (fn.isLowerDeck && !showLowerGarlands) continue
            val yOff = stationaryVineOffset
            drawFernFrond(canvas, fn.x, fn.y + yOff, fn.angleRad, fn.length, fn.curveSign, tSec, fIdx, duskMode)
        }

        // 3. Swaying lakeside reeds & golden seed-plume beds (stationary Y anchors)
        for ((rIdx, rb) in reeds.withIndex()) {
            if (rb.isLowerDeck && !showLowerGarlands) continue
            val yOff = stationaryVineOffset
            var birdFeedingHere = false
            for (i in 0 until activeBirds) {
                val ag = birds[i]
                if (ag.initialized && ag.state == STATE_GATHER_FEED &&
                    hypot(ag.x - rb.baseX, ag.y - (rb.baseY + yOff - rb.height * 0.65f)) < 58f
                ) {
                    birdFeedingHere = true
                    break
                }
            }
            drawReedBed(canvas, rb, yOff, tSec, rIdx, duskMode, birdFeedingHere)
        }

        // 4. Multi-bend Catmull-Rom winding vines, lateral shoots, compound leaf sprays & tendrils
        //    Horizontal vine dividers remain 100% stationary at fixed structural rungs (never coupled to keypad slide).
        for ((vIdx, vc) in vines.withIndex()) {
            val yOff = stationaryVineOffset
            drawWindingVineChain(canvas, vc, vIdx, yOff, tSec, duskMode)
        }

        // 5. Naturally distributed botanical wildflower clusters & teardrop buds (stationary Y anchors)
        val palette = resolveFlowerPalette(flowerStyle, duskMode)
        for ((cIdx, cl) in clusters.withIndex()) {
            if (cl.isLowerDeck && !showLowerGarlands) continue
            val yOff = stationaryVineOffset
            var visited = false
            for (i in 0 until activeBirds) {
                val ag = birds[i]
                if (ag.initialized &&
                    ((ag.state == STATE_HOVER_FLOWER && ag.flowerClusterIdx == cIdx) ||
                        (ag.state == STATE_GATHER_FEED && hypot(ag.x - cl.cx, ag.y - (cl.cy + yOff)) < 36f))
                ) {
                    visited = true
                    break
                }
            }
            drawNaturalFlowerCluster(canvas, cl, yOff, palette, tSec, visited, duskMode)
        }

        // 6. Autonomous Social AI Birds (perching, arc-flying, flower-hovering, core-scouting, and communal reed/flower feeding!)
        val aiExcited = telemetry.llm >= 500 || telemetry.audio >= 240
        for (i in 0 until activeBirds) {
            val bird = birds[i]
            if (!bird.initialized) {
                seedBird(bird, perches, patches, i)
            }
            stepBirdAi(bird, dtSec, tSec, perches, clusters, patches, isLandscape, showLowerGarlands, aiExcited)
            drawAiBird(canvas, bird, i, tSec, aiExcited, duskMode)
        }

        // 6B. Pinpoint firefly insects (drawn crisp over foliage with ZERO circular halo blobs!)
        drawAtmosphericMotesOrFireflies(canvas, isLandscape, tSec, duskMode)

        // 7. Iridescent Hummingbirds (respects AI Birds disabled state when activeBirds == 0)
        if (activeBirds > 0) {
            drawHomeHummingbirds(canvas, clusters.toList(), tSec, duskMode, isLandscape, showLowerGarlands)
        }
    }

    private fun resolveFlowerPalette(style: String, duskMode: Boolean): IntArray {
        if (duskMode && style == SenviaPreferences.FLOWER_STYLE_WILDFLOWER) {
            return intArrayOf(
                0xFFF5EFE0.toInt(), // Moonlit evening-primrose cream
                0xFFE5A4BE.toInt(), // Soft dusk rose
                0xFFE8CA78.toInt(), // Warm candlelit gold
                0xFFB8A4E8.toInt(), // Twilight bellflower violet
            )
        }
        return when (style) {
            SenviaPreferences.FLOWER_STYLE_JASMINE -> intArrayOf(
                0xFFFFFDF5.toInt(),
                0xFFEAFCEB.toInt(),
                0xFFFFEFA8.toInt(),
                0xFFD7F9E2.toInt(),
            )
            SenviaPreferences.FLOWER_STYLE_SUNLIT -> intArrayOf(
                0xFFFFDE73.toInt(),
                0xFFFF9E8A.toInt(),
                0xFFFFF3C4.toInt(),
                0xFFD8B4FE.toInt(),
            )
            else -> intArrayOf(
                0xFFFFFBEB.toInt(),
                0xFFFFB3C8.toInt(),
                0xFFFFE074.toInt(),
                0xFFCBB2FE.toInt(),
            )
        }
    }

    private val fireflyPosX = FloatArray(MOTE_COUNT)
    private val fireflyPosY = FloatArray(MOTE_COUNT)
    private val fireflyPulse = FloatArray(MOTE_COUNT)
    private val fireflyRange = FloatArray(MOTE_COUNT)
    private var fireflyFieldActive: Boolean = false
    private val canopyLightSample = FloatArray(3) // [0]=intensity 0..1, [1]=dirX_to_bug, [2]=dirY_to_bug

    private fun updateFireflyFieldPositions(isLandscape: Boolean, tSec: Float, duskMode: Boolean) {
        fireflyFieldActive = duskMode
        val w = if (isLandscape) SenviaRenderer.LAND_DESIGN_W else 720f
        val h = if (isLandscape) SenviaRenderer.LAND_DESIGN_H else 1612f
        for (i in 0 until MOTE_COUNT) {
            val seedF = (i * 97 + 31).toFloat()
            val baseX = ((seedF * 53.7f) % (w - 60f)) + 30f
            val riseSpeed = if (duskMode) (6.5f + (i % 4) * 2.8f) else (10.5f + (i % 4) * 4.0f)
            val rawY = h - ((tSec * riseSpeed + seedF * 41.3f) % (h - 40f)) - 20f
            val driftX = baseX + sin(tSec * 0.78f + i * 1.3f) * (if (duskMode) 24f else 17f)
            val pulse = 0.5f + 0.5f * sin(tSec * (if (duskMode) 2.5f else 1.9f) + i * 1.1f)
            fireflyPosX[i] = driftX
            fireflyPosY[i] = rawY
            fireflyPulse[i] = 0.24f + 0.76f * pulse
            fireflyRange[i] = 105f + (i % 4) * 24f
        }
    }

    private fun sampleCanopyFireflyProximity(ox: Float, oy: Float, out3: FloatArray) {
        if (!fireflyFieldActive) {
            out3[0] = 0f; out3[1] = 0f; out3[2] = -1f
            return
        }
        var sumI = 0f
        var sumX = 0f
        var sumY = 0f
        for (i in 0 until MOTE_COUNT) {
            val r = fireflyRange[i]
            val dx = fireflyPosX[i] - ox
            val dy = fireflyPosY[i] - oy
            if (abs(dx) > r || abs(dy) > r) continue
            val dist = hypot(dx, dy)
            if (dist >= r) continue
            val f = 1f - dist / r
            val c = fireflyPulse[i] * f * f
            sumI += c
            val invD = 1f / dist.coerceAtLeast(1f)
            sumX += (dx * invD) * c
            sumY += (dy * invD) * c
        }
        out3[0] = sumI.coerceIn(0f, 1.0f)
        val vL = hypot(sumX, sumY)
        if (vL > 1e-4f) {
            out3[1] = sumX / vL
            out3[2] = sumY / vL
        } else {
            out3[1] = 0f; out3[2] = -1f
        }
    }

    private fun drawAtmosphericMotesOrFireflies(c: Canvas, isLandscape: Boolean, tSec: Float, duskMode: Boolean) {
        @Suppress("UNUSED_PARAMETER")
        val unusedLand = isLandscape
        for (i in 0 until MOTE_COUNT) {
            val driftX = fireflyPosX[i]
            val rawY = fireflyPosY[i]
            val pulse = fireflyPulse[i]
            if (duskMode) {
                // Crisp pinpoint firefly insect (pronotum + delicate wings + tiny lantern tip — NO glowing circle around bug!)
                val wingBlur = sin(tSec * 36f + i * 1.9f) * 0.6f
                petalPaint.color = 0x52CBD5E1
                c.drawCircle(driftX - 1.6f, rawY - 1.2f - wingBlur, 1.25f, petalPaint)
                c.drawCircle(driftX + 1.6f, rawY - 1.2f - wingBlur, 1.25f, petalPaint)
                petalPaint.color = 0xDD222B32.toInt()
                c.drawCircle(driftX, rawY - 1.3f, 1.25f, petalPaint)
                val coreA = (135f + pulse * 120f).toInt().coerceIn(130, 255)
                petalPaint.color = (coreA shl 24) or 0x00ECFCCB
                c.drawCircle(driftX, rawY + 0.8f, 1.55f + 0.55f * pulse, petalPaint)
            } else {
                val alpha = ((0.4f + 0.6f * pulse) * 130f).toInt().coerceIn(28, 148)
                val col = if (i % 3 == 0) 0x00FFE68A else 0x0086EFAC
                petalPaint.color = (alpha shl 24) or col
                c.drawCircle(driftX, rawY, 1.7f + (i % 3) * 0.6f, petalPaint)
            }
        }
    }

    private fun drawFernFrond(
        c: Canvas,
        ox: Float,
        oy: Float,
        baseAngleRad: Float,
        length: Float,
        curveSign: Float,
        tSec: Float,
        idx: Int,
        duskMode: Boolean,
    ) {
        val sway = sin(tSec * 1.15f + idx * 0.9f) * 0.08f
        val tipAngle = baseAngleRad + curveSign * 0.34f + sway
        val midAngle = baseAngleRad + curveSign * 0.16f + sway * 0.6f
        val mx = ox + cos(midAngle) * (length * 0.52f)
        val my = oy + sin(midAngle) * (length * 0.52f)
        val tx = ox + cos(tipAngle) * length
        val ty = oy + sin(tipAngle) * length

        vinePath.reset()
        vinePath.moveTo(ox, oy)
        vinePath.quadTo(mx, my, tx, ty)
        stemPaint.strokeWidth = 1.5f
        stemPaint.color = if (duskMode) 0xBB1E4632.toInt() else 0xCC245E38.toInt()
        c.drawPath(vinePath, stemPaint)

        // 6 pairs of delicate fern pinnae tapering toward the frond apex
        val pairs = 6
        for (p in 1..pairs) {
            val u = p.toFloat() / (pairs + 1).toFloat()
            val inv = 1f - u
            val px = inv * inv * ox + 2f * inv * u * mx + u * u * tx
            val py = inv * inv * oy + 2f * inv * u * my + u * u * ty
            val tangX = 2f * inv * (mx - ox) + 2f * u * (tx - mx)
            val tangY = 2f * inv * (my - oy) + 2f * u * (ty - my)
            val rAng = atan2(tangY, tangX)
            val pinnaLen = length * 0.28f * (1.08f - u * 0.68f)
            drawVeinedLeaf(c, px, py, rAng + 1.05f, pinnaLen, (p + idx) % 4, duskMode)
            drawVeinedLeaf(c, px, py, rAng - 1.05f, pinnaLen, (p + idx + 1) % 4, duskMode)
        }
    }

    private fun drawReedBed(
        c: Canvas,
        rb: ReedBedSpec,
        yOff: Float,
        tSec: Float,
        bedIdx: Int,
        duskMode: Boolean,
        birdFeedingHere: Boolean,
    ) {
        val extraBend = if (birdFeedingHere) 4.5f * rb.leanDir else 0f
        for (s in 0 until rb.stalkCount) {
            val spreadX = (s - (rb.stalkCount - 1) * 0.5f) * 6.8f
            val bx = rb.baseX + spreadX
            val by = rb.baseY + yOff
            val h = rb.height * (0.76f + ((s * 3 + bedIdx) % 4) * 0.09f)
            val breeze = sin(tSec * 1.45f + bedIdx * 0.8f + s * 0.65f) * 6.5f + extraBend
            val lean = rb.leanDir * (7f + s * 2.2f) + breeze
            val mx = bx + lean * 0.42f
            val my = by - h * 0.52f
            val tx = bx + lean
            val ty = by - h

            // Slender curving reed stalk
            vinePath.reset()
            vinePath.moveTo(bx, by)
            vinePath.quadTo(mx, my, tx, ty)
            stemPaint.strokeWidth = 1.65f
            stemPaint.color = if (duskMode) 0xCC3B6249.toInt() else 0xDD4D8B58.toInt()
            c.drawPath(vinePath, stemPaint)

            // Ribbon grass blade curving off lower stalk
            if (s % 2 == 0) {
                val bladeTipX = bx + rb.leanDir * (16f + s * 2f) + breeze * 0.5f
                val bladeTipY = by - h * 0.44f
                vinePath.reset()
                vinePath.moveTo(bx, by - 4f)
                vinePath.quadTo(bx + rb.leanDir * 6f, by - h * 0.32f, bladeTipX, bladeTipY)
                stemPaint.strokeWidth = 1.3f
                stemPaint.color = if (duskMode) 0xBB2C543D.toInt() else 0xCC3B7A4B.toInt()
                c.drawPath(vinePath, stemPaint)
            }

            // Plump golden-amber reed seed-plume / cattail head at stalk apex!
            val headAng = atan2(ty - my, tx - mx)
            val ca = cos(headAng)
            val sa = sin(headAng)
            stemPaint.strokeWidth = 4.4f
            stemPaint.color = if (duskMode) 0xDDBB9457.toInt() else 0xEED4A853.toInt()
            c.drawLine(tx - ca * 11f, ty - sa * 11f, tx + ca * 2f, ty + sa * 2f, stemPaint)

            // Fine sunlit golden seed grains along the plume
            petalPaint.color = if (duskMode) 0xDDE5C787.toInt() else 0xEEFFE082.toInt()
            c.drawCircle(tx - ca * 8.5f + sa * 1.4f, ty - sa * 8.5f - ca * 1.4f, 1.35f, petalPaint)
            c.drawCircle(tx - ca * 4.5f - sa * 1.4f, ty - sa * 4.5f + ca * 1.4f, 1.35f, petalPaint)
            c.drawCircle(tx - ca * 1.0f, ty - sa * 1.0f, 1.25f, petalPaint)
        }
    }

    private fun drawWindingVineChain(
        c: Canvas,
        vc: WindingVineChain,
        chainIdx: Int,
        yOff: Float,
        tSec: Float,
        duskMode: Boolean,
    ) {
        val pts = vc.points
        val nPts = pts.size / 2
        if (nPts < 2) return

        val barkShadow = if (duskMode) 0xCC0D2317.toInt() else 0xCC11351E.toInt()
        val vineMid = if (duskMode) 0xE62C6E49.toInt() else 0xEE359458.toInt()
        val vineSap = if (duskMode) 0x8874B892.toInt() else 0xAA99F6B8.toInt()

        for (seg in 0 until (nPts - 1)) {
            val i0 = (seg - 1).coerceAtLeast(0)
            val i1 = seg
            val i2 = seg + 1
            val i3 = (seg + 2).coerceAtMost(nPts - 1)

            val swayA = sin(tSec * 0.95f + chainIdx * 0.7f + seg * 0.85f) * 2.6f
            val swayB = cos(tSec * 0.88f + chainIdx * 0.9f + (seg + 1) * 0.85f) * 2.6f

            val p0x = pts[i0 * 2]; val p0y = pts[i0 * 2 + 1] + yOff
            val p1x = pts[i1 * 2] + (if (seg > 0) swayA else 0f); val p1y = pts[i1 * 2 + 1] + yOff
            val p2x = pts[i2 * 2] + (if (seg + 1 < nPts - 1) swayB else 0f); val p2y = pts[i2 * 2 + 1] + yOff
            val p3x = pts[i3 * 2]; val p3y = pts[i3 * 2 + 1] + yOff

            // Catmull-Rom tangent conversion for silky C1 organic multi-bend S-curves
            val c1x = p1x + (p2x - p0x) / 6f
            val c1y = p1y + (p2y - p0y) / 6f
            val c2x = p2x - (p3x - p1x) / 6f
            val c2y = p2y - (p3y - p1y) / 6f

            val frac = seg.toFloat() / (nPts - 1).coerceAtLeast(1).toFloat()
            val w = vc.baseWidth + (vc.tipWidth - vc.baseWidth) * frac

            vinePath.reset()
            vinePath.moveTo(p1x, p1y)
            vinePath.cubicTo(c1x, c1y, c2x, c2y, p2x, p2y)

            var segProxI = 0f
            var segLx = 0f
            var segLy = -1f
            if (duskMode) {
                sampleCanopyFireflyProximity(0.5f * (p1x + p2x), 0.5f * (p1y + p2y), canopyLightSample)
                segProxI = canopyLightSample[0]
                segLx = canopyLightSample[1]
                segLy = canopyLightSample[2]
            }

            if (duskMode && segProxI > 0.03f) {
                // Deepened directional shadow contrast cast away from nearby firefly!
                c.save()
                c.translate(-segLx * (1.2f + 1.8f * segProxI), -segLy * (1.2f + 1.8f * segProxI))
                stemPaint.strokeWidth = w + 2.2f
                val umbraA = (175 + (75 * segProxI).toInt()).coerceIn(175, 250)
                stemPaint.color = (umbraA shl 24) or 0x0005110A
                c.drawPath(vinePath, stemPaint)
                c.restore()
            } else {
                stemPaint.strokeWidth = w + 1.6f
                stemPaint.color = barkShadow
                c.drawPath(vinePath, stemPaint)
            }

            stemPaint.strokeWidth = w
            stemPaint.color = vineMid
            c.drawPath(vinePath, stemPaint)

            stemPaint.strokeWidth = (w * 0.36f).coerceAtLeast(0.8f)
            stemPaint.color = vineSap
            c.drawPath(vinePath, stemPaint)

            // Soft golden-chartreuse rim glow strictly along vine contour facing the nearby firefly!
            if (duskMode && segProxI > 0.03f) {
                c.save()
                c.translate(segLx * 0.9f, segLy * 0.9f)
                stemPaint.strokeWidth = (w * 0.48f + 0.7f * segProxI).coerceAtLeast(1.0f)
                val glowA = (segProxI * 210f).toInt().coerceIn(18, 215)
                stemPaint.color = (glowA shl 24) or 0x00ECFCCB
                c.drawPath(vinePath, stemPaint)
                c.restore()
            }

            // Organic compound leaf sprays + single leaves along this winding curve
            val leavesHere = vc.leafDensity
            for (k in 1..leavesHere) {
                val u = (k.toFloat() - 0.35f) / leavesHere.toFloat()
                val lx = cubicAt(p1x, c1x, c2x, p2x, u)
                val ly = cubicAt(p1y, c1y, c2y, p2y, u)
                val tx = cubicTangentAt(p1x, c1x, c2x, p2x, u)
                val ty = cubicTangentAt(p1y, c1y, c2y, p2y, u)
                val stemAng = atan2(ty, tx)
                val hash = (chainIdx * 17 + seg * 7 + k * 13)
                val side = if (hash % 2 == 0) 1f else -1f
                val breeze = sin(tSec * 1.48f + hash * 0.6f) * 0.11f
                val baseLen = (11.2f + (hash % 5) * 1.9f) * (1.05f - frac * 0.24f)

                if (hash % 3 == 0) {
                    // Lush 3-leaf compound trifoliate spray!
                    val centerAng = stemAng + side * 0.96f + breeze
                    drawVeinedLeaf(c, lx, ly, centerAng, baseLen * 1.12f, hash % 4, duskMode)
                    drawVeinedLeaf(c, lx, ly, centerAng + 0.48f, baseLen * 0.78f, (hash + 1) % 4, duskMode)
                    drawVeinedLeaf(c, lx, ly, centerAng - 0.48f, baseLen * 0.76f, (hash + 2) % 4, duskMode)
                } else {
                    drawVeinedLeaf(c, lx, ly, stemAng + side * 0.88f + breeze, baseLen, hash % 4, duskMode)
                    if (hash % 4 == 1) {
                        // Paired opposite companion leaflet
                        drawVeinedLeaf(c, lx, ly, stemAng - side * 0.78f - breeze * 0.7f, baseLen * 0.72f, (hash + 2) % 4, duskMode)
                    }
                }
            }

            // Natural forked lateral offshoot twigs + curling spiral tendrils
            if (vc.hasLateralTwigs && (seg + chainIdx) % 2 == 1) {
                val tx = cubicTangentAt(p1x, c1x, c2x, p2x, 0.62f)
                val ty = cubicTangentAt(p1y, c1y, c2y, p2y, 0.62f)
                val ox = cubicAt(p1x, c1x, c2x, p2x, 0.62f)
                val oy = cubicAt(p1y, c1y, c2y, p2y, 0.62f)
                val side = if ((seg + chainIdx * 3) % 2 == 0) 1f else -1f
                val branchAng = atan2(ty, tx) + side * 0.78f + sin(tSec * 1.2f + seg) * 0.08f
                val twigLen = 18f + ((seg * 5 + chainIdx) % 3) * 5f
                val mx = ox + cos(branchAng) * (twigLen * 0.55f)
                val my = oy + sin(branchAng) * (twigLen * 0.55f)
                val ex = ox + cos(branchAng + side * 0.28f) * twigLen
                val ey = oy + sin(branchAng + side * 0.28f) * twigLen

                vinePath.reset()
                vinePath.moveTo(ox, oy)
                vinePath.quadTo(mx, my, ex, ey)
                stemPaint.strokeWidth = (w * 0.58f).coerceAtLeast(1.1f)
                stemPaint.color = vineMid
                c.drawPath(vinePath, stemPaint)

                drawVeinedLeaf(c, ex, ey, branchAng + side * 0.35f, 9.8f, (seg + 1) % 4, duskMode)
                if ((seg + chainIdx) % 3 == 1) {
                    drawSpiralTendril(c, ex, ey, branchAng + side * 0.5f, 0.76f, side, tSec, seg + chainIdx, duskMode)
                }
            }
        }
    }

    private fun drawVeinedLeaf(
        c: Canvas,
        ox: Float,
        oy: Float,
        angleRad: Float,
        length: Float,
        shadeVariant: Int,
        duskMode: Boolean,
    ) {
        val ca = cos(angleRad)
        val sa = sin(angleRad)
        val nx = -sa
        val ny = ca
        val halfW = length * 0.37f

        val tipX = ox + ca * length
        val tipY = oy + sa * length
        val midX = ox + ca * (length * 0.45f)
        val midY = oy + sa * (length * 0.45f)

        leafPath.reset()
        leafPath.moveTo(ox, oy)
        leafPath.quadTo(midX + nx * halfW, midY + ny * halfW, tipX, tipY)
        leafPath.quadTo(midX - nx * halfW * 0.88f, midY - ny * halfW * 0.88f, ox, oy)
        leafPath.close()

        leafFillPaint.color = if (duskMode) {
            when (shadeVariant) {
                0 -> 0xE02A6F4B.toInt()
                1 -> 0xE038885C.toInt()
                2 -> 0xE01F573A.toInt()
                else -> 0xE0469968.toInt()
            }
        } else {
            when (shadeVariant) {
                0 -> 0xE63CA662.toInt()
                1 -> 0xE654C87B.toInt()
                2 -> 0xE6287D46.toInt()
                else -> 0xE66AD68B.toInt()
            }
        }
        var leafProxI = 0f
        var lDx = 0f
        var lDy = -1f
        if (duskMode) {
            sampleCanopyFireflyProximity(midX, midY, canopyLightSample)
            leafProxI = canopyLightSample[0]
            lDx = canopyLightSample[1]
            lDy = canopyLightSample[2]
            if (leafProxI > 0.04f) {
                // Deepened leaf contrast shadow shifted away from the nearby firefly
                c.save()
                c.translate(-lDx * (1.1f + 1.5f * leafProxI), -lDy * (1.1f + 1.5f * leafProxI))
                petalPaint.color = (((110 + (115 * leafProxI).toInt()).coerceIn(110, 230)) shl 24) or 0x00051009
                c.drawPath(leafPath, petalPaint)
                c.restore()
            }
        }

        c.drawPath(leafPath, leafFillPaint)

        if (duskMode && leafProxI > 0.04f) {
            // Warm bioluminescent sheen on the leaf surface facing the firefly
            petalPaint.color = (((leafProxI * 155f).toInt().coerceIn(14, 165)) shl 24) or 0x00D9F99D
            c.drawPath(leafPath, petalPaint)
        }

        stemPaint.strokeWidth = if (duskMode && leafProxI > 0.05f) 1.05f else 0.82f
        stemPaint.color = if (duskMode && leafProxI > 0.05f) {
            (((140 + (110 * leafProxI).toInt()).coerceIn(140, 252)) shl 24) or 0x00FEF08A
        } else if (duskMode) {
            0x807AC29A.toInt()
        } else {
            0xAA9EF5B8.toInt()
        }
        c.drawLine(ox, oy, ox + ca * (length * 0.80f), oy + sa * (length * 0.80f), stemPaint)
    }

    private fun drawSpiralTendril(
        c: Canvas,
        ox: Float,
        oy: Float,
        baseAngleRad: Float,
        scale: Float,
        curlSign: Float,
        tSec: Float,
        idx: Int,
        duskMode: Boolean,
    ) {
        val sway = sin(tSec * 1.25f + idx * 1.1f) * 0.12f
        vinePath.reset()
        vinePath.moveTo(ox, oy)
        var curX = ox
        var curY = oy
        var ang = baseAngleRad + sway
        var stepLen = 5.2f * scale
        for (s in 0 until 9) {
            ang += curlSign * (0.34f + s * 0.09f)
            curX += cos(ang) * stepLen
            curY += sin(ang) * stepLen
            vinePath.lineTo(curX, curY)
            stepLen *= 0.84f
        }
        stemPaint.strokeWidth = 1.15f
        stemPaint.color = if (duskMode) 0xAA569E76.toInt() else 0xCC6EE798.toInt()
        c.drawPath(vinePath, stemPaint)
    }

    private fun drawNaturalFlowerCluster(
        c: Canvas,
        cl: FlowerClusterSpec,
        yOff: Float,
        palette: IntArray,
        tSec: Float,
        nectarGlow: Boolean,
        duskMode: Boolean,
    ) {
        val baseCx = cl.cx
        val baseCy = cl.cy + yOff

        // 1. Delicate green pedicel stems & unopened teardrop flower buds around cluster periphery
        for (b in 0 until cl.budCount) {
            val h = cl.seed * 13 + b * 47
            val ang = (h % 360) * 0.017453f + sin(tSec * 1.2f + b) * 0.06f
            val dist = cl.spread * (0.62f + (h % 5) * 0.11f)
            val bx = baseCx + cos(ang) * dist
            val by = baseCy + sin(ang) * dist

            stemPaint.strokeWidth = 1.0f
            stemPaint.color = if (duskMode) 0xAA2F6B4A.toInt() else 0xCC3B8C58.toInt()
            c.drawLine(baseCx, baseCy, bx, by, stemPaint)

            val budCol = palette[(cl.seed + b + 1) % palette.size]
            petalPaint.color = budCol
            c.drawCircle(bx, by, 2.5f + (b % 2) * 0.5f, petalPaint)
            petalPaint.color = if (duskMode) 0xCC245B3C.toInt() else 0xDD2E7D47.toInt()
            c.drawCircle(bx - cos(ang) * 1.4f, by - sin(ang) * 1.4f, 1.5f, petalPaint)
        }

        // 2. Asymmetrically distributed primary + companion wildflowers in the cluster
        for (i in 0 until cl.bloomCount) {
            val h = cl.seed * 29 + i * 71
            val dist = if (i == 0) 0f else cl.spread * (0.42f + (h % 7) * 0.09f)
            val ang = (h % 360) * 0.017453f
            val fx = baseCx + cos(ang) * dist
            val fy = baseCy + sin(ang) * dist
            if (i > 0) {
                stemPaint.strokeWidth = 1.05f
                stemPaint.color = if (duskMode) 0xAA2F6B4A.toInt() else 0xCC3B8C58.toInt()
                c.drawLine(baseCx, baseCy, fx, fy, stemPaint)
            }
            val sizeScale = if (i == 0) 1.0f else (0.66f + (h % 4) * 0.09f)
            val petals = if ((h % 3) == 0) 6 else 5
            val col = palette[(cl.seed + i) % palette.size]
            drawSmallWildflower(
                c = c,
                cx = fx,
                cy = fy,
                baseRadius = cl.primaryRadius * sizeScale,
                petals = petals,
                petalColor = col,
                tSec = tSec,
                phase = (h % 31) * 0.2f,
                nectarGlow = nectarGlow && i == 0,
            )
        }
    }

    private fun drawSmallWildflower(
        c: Canvas,
        cx: Float,
        cy: Float,
        baseRadius: Float,
        petals: Int,
        petalColor: Int,
        tSec: Float,
        phase: Float,
        nectarGlow: Boolean,
    ) {
        val bloomBreath = 0.94f + 0.08f * sin(tSec * 1.55f + phase)
        val r = baseRadius * bloomBreath * (if (nectarGlow) 1.16f else 1.0f)
        val rot = phase + sin(tSec * 0.7f + phase) * 0.08f

        if (nectarGlow) {
            petalPaint.color = 0x55FFE875
            c.drawCircle(cx, cy, r * 2.1f, petalPaint)
        }

        sampleCanopyFireflyProximity(cx, cy, canopyLightSample)
        val fProxI = canopyLightSample[0]
        val fLx = canopyLightSample[1]
        val fLy = canopyLightSample[2]

        // Deepened calyx shadow contrast shifted away from nearby firefly!
        val shShiftX = if (fProxI > 0.03f) (-fLx * (1.2f + 1.8f * fProxI)) else 0f
        val shShiftY = if (fProxI > 0.03f) (-fLy * (1.2f + 1.8f * fProxI)) else 0.8f
        val shAlpha = if (fProxI > 0.03f) (145 + (95 * fProxI).toInt()).coerceIn(145, 242) else 0x80
        petalPaint.color = (shAlpha shl 24) or 0x000A2213
        c.drawCircle(cx + shShiftX, cy + shShiftY, r * (0.94f + 0.12f * fProxI), petalPaint)

        val step = (Math.PI * 2.0 / petals.toDouble()).toFloat()
        val petalDist = r * 0.63f
        val petalR = r * 0.53f
        for (p in 0 until petals) {
            val a = rot + p * step
            val ca = cos(a)
            val sa = sin(a)
            val pxP = cx + ca * petalDist
            val pyP = cy + sa * petalDist
            petalPaint.color = petalColor
            c.drawCircle(pxP, pyP, petalR, petalPaint)
            // Soft warm bioluminescent glow on flower petals facing the nearby firefly!
            if (fProxI > 0.03f) {
                val facing = ((ca * fLx + sa * fLy) * 0.5f + 0.5f).coerceIn(0.15f, 1.0f)
                val glowA = (fProxI * facing * 185f).toInt().coerceIn(0, 195)
                if (glowA > 10) {
                    petalPaint.color = (glowA shl 24) or 0x00FEF08A
                    c.drawCircle(pxP + fLx * 0.35f, pyP + fLy * 0.35f, petalR * 0.88f, petalPaint)
                }
            }
        }

        petalPaint.color = if (nectarGlow || fProxI > 0.22f) 0xFFFFF380.toInt() else 0xFFF2C94C.toInt()
        c.drawCircle(cx, cy, r * 0.35f, petalPaint)
        petalPaint.color = 0xCCFFFFFF.toInt()
        c.drawCircle(cx - r * 0.11f, cy - r * 0.11f, r * 0.13f, petalPaint)
    }

    private fun seedBird(
        b: AiBirdAgent,
        perches: FloatArray,
        patches: Array<FeedingPatch>,
        slot: Int,
    ) {
        val perchCount = perches.size / 2
        val pIdx = ((slot * 3 + 1) % perchCount).coerceAtLeast(0)
        b.perchAnchorIdx = pIdx
        b.x = perches[pIdx * 2]
        b.y = perches[pIdx * 2 + 1]
        b.facing = if (b.x < 360f) 1f else -1f
        b.wingPhase = slot * 1.3f
        for (i in 0 until TRAIL_LEN) {
            b.trailX[i] = b.x
            b.trailY[i] = b.y
        }
        b.initialized = true
        if (slot < 2 && patches.isNotEmpty()) {
            // Start with 2 companion birds flying in to gather & feed at the first reed bed!
            sendBirdToGatherPatch(b, 0, patches[0], slot)
        } else if (slot % 2 == 0) {
            val nextIdx = (pIdx + 3 + slot) % perchCount
            beginArcFlight(b, perches[nextIdx * 2], perches[nextIdx * 2 + 1], nextIdx, STATE_FLYING_ARC)
        } else {
            b.state = STATE_PERCHED
            b.stateTimerSec = 1.2f + slot * 0.55f
        }
    }

    private fun sendBirdToGatherPatch(
        b: AiBirdAgent,
        patchIdx: Int,
        patch: FeedingPatch,
        socialRank: Int,
    ) {
        val offsets = floatArrayOf(-19f, 16f, -5f, 29f)
        val offX = offsets[socialRank % offsets.size]
        val offY = (socialRank % 2) * 4.5f
        b.feedPatchIdx = patchIdx
        b.feedSlotOffset = offX
        b.peckPhase = socialRank * 1.7f
        beginArcFlight(b, patch.x + offX, patch.y + offY, patchIdx, STATE_GATHER_FEED)
        b.stateTimerSec = 3.8f + (nextRand() % 22) * 0.11f
    }

    private fun beginArcFlight(
        b: AiBirdAgent,
        destX: Float,
        destY: Float,
        destAnchorIdx: Int,
        flightState: Int,
    ) {
        b.startX = b.x
        b.startY = b.y
        b.targetX = destX
        b.targetY = destY
        if (flightState == STATE_FLYING_ARC) {
            b.perchAnchorIdx = destAnchorIdx
        } else if (flightState == STATE_HOVER_FLOWER) {
            b.flowerClusterIdx = destAnchorIdx
        }
        val dist = hypot(destX - b.startX, destY - b.startY).coerceAtLeast(36f)
        val arcLift = (dist * 0.24f).coerceIn(26f, 130f)
        b.ctrlX = (b.startX + destX) * 0.5f + ((nextRand() % 55) - 27).toFloat()
        b.ctrlY = min(b.startY, destY) - arcLift
        b.flightProgress = 0f
        b.flightDurationSec = (dist / 230f).coerceIn(0.90f, 2.55f)
        b.state = flightState
    }

    private fun launchBirdToNextTarget(
        b: AiBirdAgent,
        perches: FloatArray,
        clusters: Array<FlowerClusterSpec>,
        patches: Array<FeedingPatch>,
        isLandscape: Boolean,
        forceFlight: Boolean = false,
        aiExcited: Boolean = false,
    ) {
        val roll = nextRand() % 100
        // 36% chance to join or start a communal gathering & feeding flock at a reed bed / blossom patch!
        if (!forceFlight && roll < 36 && patches.isNotEmpty()) {
            // Check if another bird is already feeding so we gather together socially!
            var chosenIdx = -1
            varmatesCount = 0
            for (other in birds) {
                if (other !== b && other.initialized && other.state == STATE_GATHER_FEED) {
                    chosenIdx = other.feedPatchIdx
                    varMatesCount++
                }
            }
            val pIdx = if (chosenIdx >= 0) chosenIdx else (nextRand() % patches.size)
            val patch = patches[pIdx]
            if (!patch.isLowerDeck || isLandscape) {
                sendBirdToGatherPatch(b, pIdx, patch, b.slot + varMatesCount)
                return
            }
        }
        if (!forceFlight && roll in 36..62 && clusters.isNotEmpty()) {
            var cIdx = nextRand() % clusters.size
            if (clusters[cIdx].isLowerDeck) cIdx = (cIdx + 1) % clusters.size
            val cl = clusters[cIdx]
            val side = if (cl.cx < (if (isLandscape) 740f else 360f)) 1f else -1f
            beginArcFlight(b, cl.cx + side * 16f, cl.cy - 3f, cIdx, STATE_HOVER_FLOWER)
            b.stateTimerSec = 1.5f + (nextRand() % 12) * 0.1f
            return
        }
        if (!forceFlight && ((aiExcited && roll in 63..86) || roll in 84..94)) {
            b.state = STATE_CORE_SCOUT
            b.orbitAngleRad = atan2(
                b.y - (if (isLandscape) 320f else 274f),
                b.x - (if (isLandscape) 370f else 360f),
            )
            b.stateTimerSec = 2.0f + (nextRand() % 10) * 0.12f
            return
        }

        val perchCount = perches.size / 2
        var nextP = (b.perchAnchorIdx + 2 + (nextRand() % (perchCount - 2).coerceAtLeast(1))) % perchCount
        for (other in birds) {
            if (other !== b && other.initialized && other.perchAnchorIdx == nextP) {
                nextP = (nextP + 1) % perchCount
            }
        }
        beginArcFlight(b, perches[nextP * 2], perches[nextP * 2 + 1], nextP, STATE_FLYING_ARC)
    }

    private var varMatesCount: Int = 0
    private var varmatesCount: Int
        get() = varMatesCount
        set(v) { varMatesCount = v }

    private fun stepBirdAi(
        b: AiBirdAgent,
        dtSec: Float,
        tSec: Float,
        perches: FloatArray,
        clusters: Array<FlowerClusterSpec>,
        patches: Array<FeedingPatch>,
        isLandscape: Boolean,
        showLowerGarlands: Boolean,
        aiExcited: Boolean,
    ) {
        if (b.chirpPulseSec > 0f) {
            b.chirpPulseSec = (b.chirpPulseSec - dtSec).coerceAtLeast(0f)
        }

        when (b.state) {
            STATE_PERCHED -> {
                val pIdx = b.perchAnchorIdx.coerceIn(0, (perches.size / 2) - 1)
                val px = perches[pIdx * 2]
                val py = perches[pIdx * 2 + 1]
                if (!showLowerGarlands && py > 720f && !isLandscape) {
                    launchBirdToNextTarget(b, perches, clusters, patches, isLandscape, forceFlight = true)
                    return
                }
                b.x = px
                b.y = py + sin(tSec * 2.1f + b.slot * 1.4f) * 0.9f
                b.vx = 0f
                b.vy = 0f
                b.bankRad *= 0.82f
                b.wingPhase = 0f
                b.peckPhase = 0f

                b.stateTimerSec -= dtSec
                if (b.stateTimerSec <= 0f) {
                    launchBirdToNextTarget(b, perches, clusters, patches, isLandscape, aiExcited = aiExcited)
                } else if ((nextRand() % 210) == 0) {
                    if ((nextRand() % 2) == 0) b.facing = -b.facing
                    b.chirpPulseSec = 0.65f
                }
            }

            STATE_FLYING_ARC -> {
                advanceBezierFlight(b, dtSec, landingState = STATE_PERCHED, landingStaySec = 2.1f + (nextRand() % 22) * 0.1f)
            }

            STATE_GATHER_FEED -> {
                if (b.flightProgress < 1f) {
                    advanceBezierFlight(b, dtSec, landingState = STATE_GATHER_FEED, landingStaySec = b.stateTimerSec)
                    if (b.flightProgress >= 1f) {
                        // Social greeting chirp on joining the feeding flock!
                        b.chirpPulseSec = 0.75f
                    }
                } else {
                    val patch = patches[b.feedPatchIdx.coerceIn(0, patches.size - 1)]
                    if (patch.isLowerDeck && !showLowerGarlands && !isLandscape) {
                        launchBirdToNextTarget(b, perches, clusters, patches, isLandscape, forceFlight = true)
                        return
                    }
                    // Face inward toward the reed seed-plumes / flower cluster & flockmates
                    b.facing = if (b.feedSlotOffset <= 0f) 1f else -1f
                    val hopWave = sin(tSec * 2.8f + b.slot * 2.1f)
                    b.x = b.targetX + hopWave * 2.4f
                    b.y = b.targetY + abs(sin(tSec * 4.2f + b.slot)) * (-1.8f)
                    b.peckPhase += dtSec * 6.8f
                    // Periodic head-down pecking & seed-foraging tilt!
                    val peckWave = sin(b.peckPhase)
                    b.bankRad = if (peckWave > 0.25f) (0.44f * peckWave) else 0.04f
                    b.wingPhase = 0f

                    if ((nextRand() % 175) == 0) {
                        b.chirpPulseSec = 0.60f
                    }
                    b.stateTimerSec -= dtSec
                    if (b.stateTimerSec <= 0f) {
                        b.bankRad = 0f
                        launchBirdToNextTarget(b, perches, clusters, patches, isLandscape, forceFlight = true)
                    }
                }
            }

            STATE_HOVER_FLOWER -> {
                if (b.flightProgress < 1f) {
                    b.flightProgress += dtSec / (b.flightDurationSec * 0.85f)
                    val u = b.flightProgress.coerceIn(0f, 1f)
                    val s = u * u * (3f - 2f * u)
                    val inv = 1f - s
                    val nx = inv * inv * b.startX + 2f * inv * s * b.ctrlX + s * s * b.targetX
                    val ny = inv * inv * b.startY + 2f * inv * s * b.ctrlY + s * s * b.targetY
                    b.vx = (nx - b.x) / dtSec.coerceAtLeast(0.008f)
                    b.vy = (ny - b.y) / dtSec.coerceAtLeast(0.008f)
                    b.x = nx
                    b.y = ny
                    if (abs(b.vx) > 4f) b.facing = if (b.vx >= 0f) 1f else -1f
                    b.wingPhase += dtSec * 14.5f * 6.283185f
                    pushTrailPoint(b, dtSec)
                } else {
                    val cl = clusters[b.flowerClusterIdx.coerceIn(0, clusters.size - 1)]
                    b.x = b.targetX + sin(tSec * 5.2f + b.slot) * 2.2f
                    b.y = b.targetY + cos(tSec * 6.4f + b.slot) * 2.0f
                    b.facing = if (cl.cx >= b.x) 1f else -1f
                    b.bankRad = -0.18f
                    b.wingPhase += dtSec * 19.5f * 6.283185f
                    b.stateTimerSec -= dtSec
                    if (b.stateTimerSec <= 0f) {
                        launchBirdToNextTarget(b, perches, clusters, patches, isLandscape, forceFlight = true)
                    }
                }
            }

            STATE_CORE_SCOUT -> {
                val coreCx = if (isLandscape) 370f else 360f
                val coreCy = if (isLandscape) 320f else 274f
                val dir = if (b.slot % 2 == 0) 1f else -1f
                b.orbitAngleRad += dir * dtSec * (if (aiExcited) 1.50f else 1.12f)
                val orbitR = 204f + sin(tSec * 2.3f + b.slot) * 13f
                val nx = coreCx + cos(b.orbitAngleRad) * orbitR
                val ny = coreCy + sin(b.orbitAngleRad) * (orbitR * 0.88f)
                b.vx = (nx - b.x) / dtSec.coerceAtLeast(0.008f)
                b.vy = (ny - b.y) / dtSec.coerceAtLeast(0.008f)
                b.x = nx
                b.y = ny
                if (abs(b.vx) > 3f) b.facing = if (b.vx >= 0f) 1f else -1f
                b.bankRad = (b.vy * 0.0011f).coerceIn(-0.32f, 0.32f)
                b.wingPhase += dtSec * 10.8f * 6.283185f
                pushTrailPoint(b, dtSec)

                b.stateTimerSec -= dtSec
                if (b.stateTimerSec <= 0f) {
                    launchBirdToNextTarget(b, perches, clusters, patches, isLandscape, forceFlight = true)
                }
            }
        }
    }

    private fun advanceBezierFlight(
        b: AiBirdAgent,
        dtSec: Float,
        landingState: Int,
        landingStaySec: Float,
    ) {
        b.flightProgress += dtSec / b.flightDurationSec
        val u = b.flightProgress.coerceIn(0f, 1f)
        val s = u * u * (3f - 2f * u)
        val inv = 1f - s
        val nx = inv * inv * b.startX + 2f * inv * s * b.ctrlX + s * s * b.targetX
        val ny = inv * inv * b.startY + 2f * inv * s * b.ctrlY + s * s * b.targetY
        b.vx = (nx - b.x) / dtSec.coerceAtLeast(0.008f)
        b.vy = (ny - b.y) / dtSec.coerceAtLeast(0.008f)
        b.x = nx
        b.y = ny
        if (abs(b.vx) > 4f) b.facing = if (b.vx >= 0f) 1f else -1f
        b.bankRad = (b.vy * 0.0013f).coerceIn(-0.38f, 0.38f)

        val flapHz = when {
            u < 0.42f -> 11.5f
            u > 0.76f -> 13.5f
            else -> 4.2f
        }
        b.wingPhase += dtSec * flapHz * 6.283185f
        pushTrailPoint(b, dtSec)

        if (u >= 1f) {
            b.x = b.targetX
            b.y = b.targetY
            b.state = landingState
            b.stateTimerSec = landingStaySec
            b.chirpPulseSec = 0.55f
        }
    }

    private fun pushTrailPoint(b: AiBirdAgent, dtSec: Float) {
        b.trailSampleAcc += dtSec
        if (b.trailSampleAcc >= 0.045f) {
            b.trailSampleAcc = 0f
            b.trailHead = (b.trailHead + 1) % TRAIL_LEN
            b.trailX[b.trailHead] = b.x - b.facing * 8f
            b.trailY[b.trailHead] = b.y
        }
    }

    private fun drawAiBird(
        c: Canvas,
        b: AiBirdAgent,
        slot: Int,
        tSec: Float,
        aiExcited: Boolean,
        duskMode: Boolean,
    ) {
        val isLanded = b.state == STATE_PERCHED || (b.state == STATE_GATHER_FEED && b.flightProgress >= 1f)
        if (!isLanded) {
            for (i in 0 until TRAIL_LEN) {
                val idx = (b.trailHead - i + TRAIL_LEN) % TRAIL_LEN
                val alpha = ((TRAIL_LEN - i) * 24).coerceIn(12, 120)
                val trailRgb = if (duskMode) 0x00FDE68A else 0x0074F7B0
                birdFillPaint.color = (alpha shl 24) or trailRgb
                c.drawCircle(b.trailX[idx], b.trailY[idx], 2.0f - i * 0.30f, birdFillPaint)
            }
        }

        val plumagePrimary = if (duskMode) {
            when (slot % 4) {
                0 -> 0xFF4CA882.toInt()
                1 -> 0xFF5D9EA6.toInt()
                2 -> 0xFF7CA85C.toInt()
                else -> 0xFF64A68E.toInt()
            }
        } else {
            when (slot % 4) {
                0 -> 0xFF34D399.toInt()
                1 -> 0xFF5EEAD4.toInt()
                2 -> 0xFFA3E635.toInt()
                else -> 0xFF6EE7B7.toInt()
            }
        }
        val plumageBreast = when (slot % 3) {
            0 -> 0xFFFDE68A.toInt()
            1 -> 0xFFD9F99D.toInt()
            else -> 0xFFFBCFE8.toInt()
        }

        c.save()
        c.translate(b.x, b.y)
        c.scale(b.facing, 1f)
        c.rotate(Math.toDegrees(b.bankRad.toDouble()).toFloat())

        birdFillPaint.color = if (duskMode) 0x26C7A67B else if (aiExcited) 0x3886EFAC else 0x2252D68A
        c.drawCircle(0f, -2f, 14.5f, birdFillPaint)

        if (isLanded) {
            val isFeedingPeck = b.state == STATE_GATHER_FEED && sin(b.peckPhase) > 0.25f
            val tailBob = if (isFeedingPeck) -3.2f else sin(tSec * 3.1f + slot * 1.7f) * 1.4f

            // Slender legs grasping vine or reed stalk (kept upright visually)
            birdStrokePaint.strokeWidth = 1.15f
            birdStrokePaint.color = 0xFFD9C598.toInt()
            c.drawLine(-1.5f, 2f, -2.5f, 7.6f, birdStrokePaint)
            c.drawLine(2.0f, 2f, 1.6f, 7.6f, birdStrokePaint)

            // Forked songbird tail (tilts upward when pecking seeds!)
            birdBodyPath.reset()
            birdBodyPath.moveTo(-5f, 0f)
            birdBodyPath.lineTo(-14.5f, 3.6f + tailBob)
            birdBodyPath.lineTo(-12.2f, 0.7f + tailBob)
            birdBodyPath.lineTo(-15.0f, -1.6f + tailBob)
            birdBodyPath.lineTo(-5f, -2.2f)
            birdBodyPath.close()
            birdFillPaint.color = 0xFF165B38.toInt()
            c.drawPath(birdBodyPath, birdFillPaint)

            // Rounded torso & warm breast
            birdBodyPath.reset()
            birdBodyPath.moveTo(-6.5f, -1.5f)
            birdBodyPath.quadTo(0f, -7.2f, 6.5f, -3.5f)
            birdBodyPath.quadTo(7.5f, 2.2f, -1.0f, 3.6f)
            birdBodyPath.quadTo(-6.2f, 2.5f, -6.5f, -1.5f)
            birdBodyPath.close()
            birdFillPaint.color = plumagePrimary
            c.drawPath(birdBodyPath, birdFillPaint)

            birdFillPaint.color = plumageBreast
            c.drawCircle(2.6f, -0.3f, 3.2f, birdFillPaint)

            // Folded wing (slightly fluttered out during communal feeding excitement!)
            val wingLift = if (isFeedingPeck) -1.6f else 0f
            birdWingPath.reset()
            birdWingPath.moveTo(-4.8f, -2.2f)
            birdWingPath.quadTo(1.2f, -5.0f + wingLift, 3.5f, -1.0f)
            birdWingPath.quadTo(-2.5f, 1.8f, -9.2f, 1.2f + wingLift)
            birdWingPath.close()
            birdFillPaint.color = 0xFF1E7A4A.toInt()
            c.drawPath(birdWingPath, birdFillPaint)
            birdStrokePaint.strokeWidth = 0.9f
            birdStrokePaint.color = 0xB8B9FBC0.toInt()
            c.drawPath(birdWingPath, birdStrokePaint)

            // Head, beak & eye + tiny golden seed crumb when actively pecking!
            val headY = if (isFeedingPeck) -3.4f else -5.2f
            birdFillPaint.color = plumagePrimary
            c.drawCircle(6.2f, headY, 3.7f, birdFillPaint)
            birdBodyPath.reset()
            birdBodyPath.moveTo(9.4f, headY - 0.6f)
            birdBodyPath.lineTo(13.8f, headY + (if (isFeedingPeck) 1.4f else 0.4f))
            birdBodyPath.lineTo(9.4f, headY + 1.3f)
            birdBodyPath.close()
            birdFillPaint.color = 0xFFFACC15.toInt()
            c.drawPath(birdBodyPath, birdFillPaint)

            if (isFeedingPeck) {
                // Tiny golden seed/pollen grain at beak tip while feeding!
                petalPaint.color = 0xFFFFE082.toInt()
                c.drawCircle(14.8f, headY + 1.9f, 1.25f, petalPaint)
            }

            birdFillPaint.color = 0xFF071A10.toInt()
            c.drawCircle(7.3f, headY - 0.4f, 1.15f, birdFillPaint)
            birdFillPaint.color = 0xFFFFFFFF.toInt()
            c.drawCircle(7.6f, headY - 0.7f, 0.48f, birdFillPaint)

            if (b.chirpPulseSec > 0f) {
                val p = 1f - (b.chirpPulseSec / 0.75f).coerceIn(0f, 1f)
                val ringA = ((1f - p) * 185f).toInt().coerceIn(0, 185)
                birdStrokePaint.strokeWidth = 1.1f
                birdStrokePaint.color = (ringA shl 24) or (if (duskMode) 0x00FDE68A else 0x00A7F3D0)
                c.drawCircle(13.5f + p * 6f, -7.5f - p * 5f, 2.0f + p * 5.5f, birdStrokePaint)
                if (b.state == STATE_GATHER_FEED) {
                    // Second concentric social-flock call ripple!
                    c.drawCircle(13.5f + p * 4f, -7.5f - p * 3.5f, 1.2f + p * 3.2f, birdStrokePaint)
                }
            }
        } else {
            val flap = sin(b.wingPhase)
            val farWingTipY = -12.5f * flap - 3.5f
            val nearWingTipY = -14.8f * flap - 2.0f

            birdWingPath.reset()
            birdWingPath.moveTo(-1.0f, -2.2f)
            birdWingPath.quadTo(-4.5f, farWingTipY * 0.7f, -9.5f, farWingTipY)
            birdWingPath.quadTo(-3.2f, farWingTipY * 0.35f, 3.2f, -1.8f)
            birdWingPath.close()
            birdFillPaint.color = 0xCC1E7A4A.toInt()
            c.drawPath(birdWingPath, birdFillPaint)

            birdBodyPath.reset()
            birdBodyPath.moveTo(-6.5f, -0.5f)
            birdBodyPath.lineTo(-16.2f, -3.6f)
            birdBodyPath.lineTo(-13.0f, -0.3f)
            birdBodyPath.lineTo(-16.2f, 3.2f)
            birdBodyPath.lineTo(-6.5f, 1.4f)
            birdBodyPath.close()
            birdFillPaint.color = 0xFF165B38.toInt()
            c.drawPath(birdBodyPath, birdFillPaint)

            birdBodyPath.reset()
            birdBodyPath.moveTo(-7.5f, -0.6f)
            birdBodyPath.quadTo(0f, -5.6f, 7.8f, -2.4f)
            birdBodyPath.quadTo(8.2f, 2.4f, -0.5f, 3.0f)
            birdBodyPath.quadTo(-6.5f, 2.2f, -7.5f, -0.6f)
            birdBodyPath.close()
            birdFillPaint.color = plumagePrimary
            c.drawPath(birdBodyPath, birdFillPaint)

            birdFillPaint.color = plumageBreast
            c.drawCircle(3.2f, 0.4f, 2.7f, birdFillPaint)

            birdWingPath.reset()
            birdWingPath.moveTo(-2.2f, -1.2f)
            birdWingPath.quadTo(-1.5f, nearWingTipY * 0.78f, -7.2f, nearWingTipY)
            birdWingPath.quadTo(1.8f, nearWingTipY * 0.48f, 4.4f, -0.8f)
            birdWingPath.close()
            birdFillPaint.color = if (duskMode) 0xEE7AC29A.toInt() else 0xEE6EE7B7.toInt()
            c.drawPath(birdWingPath, birdFillPaint)
            birdStrokePaint.strokeWidth = 1.0f
            birdStrokePaint.color = 0xDDECFDF5.toInt()
            c.drawPath(birdWingPath, birdStrokePaint)

            birdFillPaint.color = plumagePrimary
            c.drawCircle(7.8f, -2.8f, 3.4f, birdFillPaint)
            birdBodyPath.reset()
            birdBodyPath.moveTo(10.8f, -3.5f)
            birdBodyPath.lineTo(15.2f, -2.5f)
            birdBodyPath.lineTo(10.8f, -1.6f)
            birdBodyPath.close()
            birdFillPaint.color = 0xFFFACC15.toInt()
            c.drawPath(birdBodyPath, birdFillPaint)

            birdFillPaint.color = 0xFF071A10.toInt()
            c.drawCircle(8.8f, -3.2f, 1.05f, birdFillPaint)
            birdFillPaint.color = 0xFFFFFFFF.toInt()
            c.drawCircle(9.1f, -3.5f, 0.45f, birdFillPaint)
        }

        c.restore()
    }

    private fun drawHomeHummingbirds(
        c: Canvas,
        clusters: List<FlowerClusterSpec>,
        tSec: Float,
        duskMode: Boolean,
        isLandscape: Boolean,
        showLowerGarlands: Boolean,
    ) {
        if (clusters.isEmpty()) return
        val visible = clusters.filter { !it.isLowerDeck || showLowerGarlands }
        if (visible.isEmpty()) return
        val hbCount = if (isLandscape) 2 else 2
        for (idx in 0 until hbCount) {
            val cycleSec = 4.2f + idx * 1.1f
            val stepIdx = ((tSec / cycleSec).toInt() + idx * 3) % visible.size
            val nextIdx = (stepIdx + 1) % visible.size
            val frac = (tSec % cycleSec) / cycleSec
            val dartU = ((frac - 0.76f) / 0.24f).coerceIn(0f, 1f)
            val smoothU = dartU * dartU * (3f - 2f * dartU)
            val a = visible[stepIdx]
            val b = visible[nextIdx]
            val hx = a.cx + (b.cx - a.cx) * smoothU + cos(tSec * 5.2f + idx * 2f) * 3.5f
            val hy = a.cy - 18f + (b.cy - a.cy) * smoothU + sin(tSec * 11.5f + idx * 1.7f) * 3.2f
            val facing = if (b.cx >= a.cx) 1f else -1f

            c.save()
            c.translate(hx, hy)
            c.scale(facing, 1f)
            if (duskMode) {
                birdFillPaint.color = 0x33FDE68A
                c.drawCircle(0f, 0f, 16f, birdFillPaint)
            }
            // High-frequency figure-8 blurred wings
            val blur = sin(tSec * 62f + idx * 2.1f)
            birdFillPaint.color = if (duskMode) 0x66A7F3D0 else 0x77D1FAE5
            c.save()
            c.rotate(-22f + blur * 26f)
            c.drawOval(-3.5f, -15f, 5.5f, 1f, birdFillPaint)
            c.restore()
            c.save()
            c.rotate(18f - blur * 22f)
            c.drawOval(-5f, -12f, 3.5f, 1f, birdFillPaint)
            c.restore()

            // Forked iridescent tail
            birdBodyPath.reset()
            birdBodyPath.moveTo(-5f, 1.2f)
            birdBodyPath.lineTo(-14f, 5.5f)
            birdBodyPath.lineTo(-10.5f, 2.0f)
            birdBodyPath.lineTo(-13.5f, -0.8f)
            birdBodyPath.close()
            birdFillPaint.color = 0xFF047857.toInt()
            c.drawPath(birdBodyPath, birdFillPaint)

            // Emerald body + ruby/amethyst shimmering gorget
            birdFillPaint.color = 0xFF10B981.toInt()
            c.drawOval(-6.2f, -3.2f, 5.8f, 3.4f, birdFillPaint)
            birdFillPaint.color = if (idx == 0) 0xFFE11D48.toInt() else 0xFFC026D3.toInt()
            c.drawCircle(4.8f, 0.5f, 2.8f, birdFillPaint)
            birdFillPaint.color = 0xFF059669.toInt()
            c.drawCircle(6.5f, -2.4f, 3.1f, birdFillPaint)

            // Needle-thin nectar beak
            birdStrokePaint.strokeWidth = 1.4f
            birdStrokePaint.color = 0xFF1E293B.toInt()
            c.drawLine(9.0f, -2.4f, 18.0f, -1.2f, birdStrokePaint)
            // Eye + glint
            birdFillPaint.color = 0xFF020617.toInt()
            c.drawCircle(7.4f, -2.8f, 0.95f, birdFillPaint)
            birdFillPaint.color = 0xFFFFFFFF.toInt()
            c.drawCircle(7.7f, -3.1f, 0.38f, birdFillPaint)
            c.restore()
        }
    }

    private fun cubicAt(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
        val u = 1f - t
        return u * u * u * p0 + 3f * u * u * t * p1 + 3f * u * t * t * p2 + t * t * t * p3
    }

    private fun cubicTangentAt(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
        val u = 1f - t
        return 3f * u * u * (p1 - p0) + 6f * u * t * (p2 - p1) + 3f * t * t * (p3 - p2)
    }

    private fun nextRand(): Int {
        var x = rngSeed
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        rngSeed = x
        return x and 0x7FFFFFFF
    }
}
