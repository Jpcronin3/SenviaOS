package com.senvia.workspace.grove

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * SenviaOS Grove Biome Landmarks, Flocking Small Songbirds, Hummingbirds, Jungle Ecosystem
 * (Stepped Pyramid, Hanging Vines, Black Panther, Monkeys, Scarlet Macaw Parrot),
 * Desert Valley Oasis (Joshua Trees, Bubbling Spring & Flowing River), Cypress Swamp,
 * and True-to-Life Interspecies Awareness & Interaction Engine.
 */
object GroveBiomesFlocksAndJungle {

    enum class GroveBirdSpecies(
        val commonName: String,
        val plumageCol: Int,
        val breastCol: Int,
        val scaleMul: Float,
        val voiceVariant: Int,
        val hasCrest: Boolean,
        val forkedTail: Boolean,
        val soaringGlide: Boolean,
    ) {
        STELLERS_JAY("Steller's Jay", 0xFF1D4ED8.toInt(), 0xFF1E293B.toInt(), 1.15f, 0, true, false, false),
        VARIED_THRUSH("Varied Thrush", 0xFF475569.toInt(), 0xFFEA580C.toInt(), 1.05f, 2, false, false, false),
        CEDAR_WAXWING("Cedar Waxwing", 0xFFA68A64.toInt(), 0xFFFDE047.toInt(), 0.95f, 3, true, false, false),
        WESTERN_TANAGER("Western Tanager", 0xFFDC2626.toInt(), 0xFFFACC15.toInt(), 0.98f, 4, false, false, false),
        BELTED_KINGFISHER("Belted Kingfisher", 0xFF3B6E8C.toInt(), 0xFFF8FAFC.toInt(), 1.18f, 6, true, false, false),
        BARN_SWALLOW("Barn Swallow", 0xFF1E3A8A.toInt(), 0xFFD97706.toInt(), 0.92f, 3, false, true, false),
        RED_TAILED_HAWK("Red-Tailed Hawk", 0xFF78350F.toInt(), 0xFFFEF3C7.toInt(), 1.85f, 7, false, false, true),
        CANYON_WREN("Canyon Wren", 0xFFB45309.toInt(), 0xFFFDE68A.toInt(), 0.88f, 5, false, false, false),
    }

    private data class FlockBird(
        var x: Float,
        var y: Float,
        var z: Float,
        var vx: Float,
        var vy: Float,
        var vz: Float,
        var wingPhase: Float,
        var plumageCol: Int,
        var breastCol: Int,
        var species: GroveBirdSpecies = GroveBirdSpecies.VARIED_THRUSH,
        var startledSec: Float = 0f,
    )

    enum class HummingbirdBehaviorState {
        PERCHED_WATCHING,
        HOVER_STUDYING,
        FLIGHT_WATCHING,
        BRIEF_NECTAR_SIP,
    }

    private data class GroveHummingbird(
        var x: Float,
        var y: Float,
        var z: Float,
        var targetX: Float,
        var targetY: Float,
        var targetZ: Float,
        var hoverTimer: Float,
        var gorgetCol: Int,
        var phase: Float,
        var curiousOfSteward: Boolean = false,
        var state: HummingbirdBehaviorState = HummingbirdBehaviorState.PERCHED_WATCHING,
        var gazeYawRad: Float = 0f,
        var headTurnOffsetRad: Float = 0f,
        var headScanTimer: Float = 0.9f,
        var wingActivity01: Float = 0f,
        var watchTargetX: Float = 0f,
        var watchTargetZ: Float = 0f,
        var boutCounter: Int = 0,
    )

    private data class JunglePanther(
        var x: Float = -3.6f,
        var z: Float = 4.2f,
        var heading: Float = 0.4f,
        var stridePhase: Float = 0f,
        var stalking: Boolean = false,
        var alertSec: Float = 0f,
    )

    private data class JungleMonkey(
        var x: Float,
        var y: Float,
        var z: Float,
        var vineAnchorX: Float,
        var vineAnchorZ: Float,
        var swingPhase: Float,
        var alarmSec: Float = 0f,
        var coatCol: Int,
    )

    private data class JungleParrot(
        var x: Float = 4.2f,
        var y: Float = 4.6f,
        var z: Float = -2.4f,
        var orbitAngle: Float = 0f,
        var perched: Boolean = true,
        var callSec: Float = 0f,
    )

    private val flock = ArrayList<FlockBird>(16)
    private val hummingbirds = ArrayList<GroveHummingbird>(3)
    private val panther = JunglePanther()
    private val monkeys = ArrayList<JungleMonkey>(3)
    private val parrot = JungleParrot()

    @Volatile var livePredatorX: Float = -100f
    @Volatile var livePredatorZ: Float = -100f
    @Volatile var liveAnacondaX: Float = -100f
    @Volatile var liveAnacondaZ: Float = -100f

    fun updateLiveJunglePredators(pumaX: Float, pumaZ: Float, anacondaX: Float, anacondaZ: Float) {
        livePredatorX = pumaX
        livePredatorZ = pumaZ
        liveAnacondaX = anacondaX
        liveAnacondaZ = anacondaZ
    }

    /** Copies `[x, y, z, vx, vy, vz, wingPhase]` (stride 7) + colors per songbird for OpenGL parity. */
    fun copyFlockSnapshots(outStride7: FloatArray, outCols: IntArray): Int {
        ensureSeeded()
        val n = minOf(flock.size, minOf(outStride7.size / 7, outCols.size))
        for (i in 0 until n) {
            val b = flock[i]
            val o = i * 7
            outStride7[o] = b.x; outStride7[o + 1] = b.y; outStride7[o + 2] = b.z
            outStride7[o + 3] = b.vx; outStride7[o + 4] = b.vy; outStride7[o + 5] = b.vz
            outStride7[o + 6] = b.wingPhase
            outCols[i] = b.plumageCol
        }
        return n
    }

    /** Copies per-bird species scale, breast plumage color & silhouette flags for OpenGL bird diversity. */
    fun copyFlockDiversitySnapshots(outScales: FloatArray, outBreastCols: IntArray, outSpeciesOrd: IntArray): Int {
        ensureSeeded()
        val n = minOf(flock.size, minOf(outScales.size, minOf(outBreastCols.size, outSpeciesOrd.size)))
        for (i in 0 until n) {
            val sp: GroveBirdSpecies = flock[i].species
            outScales[i] = sp.scaleMul
            outBreastCols[i] = sp.breastCol
            outSpeciesOrd[i] = sp.ordinal
        }
        return n
    }

    /** Copies `[x, y, z, phase]` (stride 4) + gorget colors per hummingbird for OpenGL parity. */
    fun copyHummingbirdSnapshots(outStride4: FloatArray, outCols: IntArray): Int {
        ensureSeeded()
        val n = minOf(hummingbirds.size, minOf(outStride4.size / 4, outCols.size))
        for (i in 0 until n) {
            val h = hummingbirds[i]
            val o = i * 4
            outStride4[o] = h.x; outStride4[o + 1] = h.y; outStride4[o + 2] = h.z
            outStride4[o + 3] = h.phase
            outCols[i] = h.gorgetCol
        }
        return n
    }

    /** Copies `[x, y, z, phase, wingActivity01, gazeYawRad]` (stride 6) + gorget colors per hummingbird (Stage 135). */
    fun copyHummingbirdStudySnapshots(outStride6: FloatArray, outCols: IntArray): Int {
        ensureSeeded()
        val n = minOf(hummingbirds.size, minOf(outStride6.size / 6, outCols.size))
        for (i in 0 until n) {
            val h = hummingbirds[i]
            val o = i * 6
            outStride6[o] = h.x; outStride6[o + 1] = h.y; outStride6[o + 2] = h.z
            outStride6[o + 3] = h.phase
            outStride6[o + 4] = h.wingActivity01
            outStride6[o + 5] = h.gazeYawRad + h.headTurnOffsetRad
            outCols[i] = h.gorgetCol
        }
        return n
    }

    /** Copies `[x, y, z, swingPhase, vineAnchorX, vineAnchorZ]` (stride 6) + coat colors per jungle monkey. */
    fun copyMonkeySnapshots(outStride6: FloatArray, outCols: IntArray): Int {
        ensureSeeded()
        val n = minOf(monkeys.size, minOf(outStride6.size / 6, outCols.size))
        for (i in 0 until n) {
            val m = monkeys[i]
            val o = i * 6
            outStride6[o] = m.x; outStride6[o + 1] = m.y; outStride6[o + 2] = m.z
            outStride6[o + 3] = m.swingPhase
            outStride6[o + 4] = m.vineAnchorX; outStride6[o + 5] = m.vineAnchorZ
            outCols[i] = m.coatCol
        }
        return n
    }

    /** Copies `[x, y, z, orbitAngle, perched(1f/0f)]` (len >= 5) for Scarlet Macaw OpenGL rendering. */
    fun copyParrotSnapshot(out5: FloatArray) {
        ensureSeeded()
        if (out5.size < 5) return
        out5[0] = parrot.x; out5[1] = parrot.y; out5[2] = parrot.z
        out5[3] = parrot.orbitAngle; out5[4] = if (parrot.perched) 1f else 0f
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tmpPath = Path()
    private val projA = FloatArray(4)
    private val projB = FloatArray(4)
    private val projC = FloatArray(4)
    private val projD = FloatArray(4)

    @Volatile var seeded: Boolean = false
    @Volatile var lastInteractionNotice: String = "Flock songbirds & woodland fauna calm"
    @Volatile var windChimeAutoEnabled: Boolean = true
    @Volatile var koshiBellAutoEnabled: Boolean = true
    private var simTimeSec: Float = 0f
    private var nextAmbientChimeSec: Float = 7.5f
    private var nextFaunaSoundSec: Float = 14.0f

    private fun ensureSeeded() {
        if (seeded) return
        seeded = true
        flock.clear()
        // Stage 123: 10 diverse North American & Sanctuary bird species (calmer density, richer species variety!)
        val speciesMix = arrayOf(
            GroveBirdSpecies.STELLERS_JAY,
            GroveBirdSpecies.VARIED_THRUSH,
            GroveBirdSpecies.CEDAR_WAXWING,
            GroveBirdSpecies.WESTERN_TANAGER,
            GroveBirdSpecies.BELTED_KINGFISHER,
            GroveBirdSpecies.BARN_SWALLOW,
            GroveBirdSpecies.RED_TAILED_HAWK,
            GroveBirdSpecies.CANYON_WREN,
            GroveBirdSpecies.STELLERS_JAY,
            GroveBirdSpecies.CEDAR_WAXWING,
        )
        for (i in speciesMix.indices) {
            val sp = speciesMix[i]
            val a = i * (2f * PI.toFloat() / speciesMix.size)
            val baseAlt = if (sp.soaringGlide) 6.6f else (3.3f + (i % 4) * 0.62f)
            flock.add(
                FlockBird(
                    x = cos(a) * (3.6f + (i % 3) * 1.35f),
                    y = baseAlt,
                    z = sin(a) * (3.6f + (i % 3) * 1.35f),
                    vx = -sin(a) * (if (sp.soaringGlide) 1.65f else 2.05f),
                    vy = 0f,
                    vz = cos(a) * (if (sp.soaringGlide) 1.65f else 2.05f),
                    wingPhase = i * 0.85f,
                    plumageCol = sp.plumageCol,
                    breastCol = sp.breastCol,
                    species = sp,
                )
            )
        }
        hummingbirds.clear()
        hummingbirds.add(GroveHummingbird(1.4f, 1.52f, 1.2f, 1.8f, 1.48f, 1.5f, 5.2f, 0xFFE11D48.toInt(), 0.2f, state = HummingbirdBehaviorState.HOVER_STUDYING, wingActivity01 = 1f, boutCounter = 0))
        hummingbirds.add(GroveHummingbird(-1.6f, 1.62f, -1.2f, -1.0f, 1.50f, -0.8f, 3.1f, 0xFFC026D3.toInt(), 2.1f, state = HummingbirdBehaviorState.HOVER_STUDYING, wingActivity01 = 1f, boutCounter = 2))
        hummingbirds.add(GroveHummingbird(0.6f, 1.72f, -2.0f, 1.1f, 1.62f, -1.4f, 4.6f, 0xFFFB7185.toInt(), 4.2f, state = HummingbirdBehaviorState.FLIGHT_WATCHING, wingActivity01 = 1f, boutCounter = 4))

        monkeys.clear()
        monkeys.add(JungleMonkey(-5.2f, 3.8f, -1.6f, -5.2f, -1.6f, 0.3f, 0f, 0xFF6B4423.toInt()))
        monkeys.add(JungleMonkey(4.9f, 4.1f, 2.1f, 4.9f, 2.1f, 2.1f, 0f, 0xFF7C4D2B.toInt()))
        monkeys.add(JungleMonkey(-1.2f, 4.5f, -5.4f, -1.2f, -5.4f, 4.0f, 0f, 0xFF5C3A21.toInt()))
    }

    private var wingHumAudioCooldownSec: Float = 0.0f

    fun isHummingbirdBiome(biome: GroveBiomeEnvironment): Boolean =
        biome != GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD

    /**
     * Advances biome wildlife, boids songbird flock, hummingbirds, interspecies awareness,
     * and ambient Wind Chimes / Koshi Bells / animal vocalizations.
     */
    fun stepEcosystem(
        dt: Float,
        biome: GroveBiomeEnvironment,
        stewardX: Float,
        stewardZ: Float,
        wind01: Float,
    ) {
        ensureSeeded()
        val stepDt = dt.coerceIn(0.008f, 0.08f)
        simTimeSec += stepDt

        // 1. Sparse, randomized ambient Wind Chimes & Koshi Bells driven by gentle breezes
        if (simTimeSec >= nextAmbientChimeSec) {
            nextAmbientChimeSec = simTimeSec + 11.5f + (Math.random().toFloat() * 15.5f) - wind01 * 2.5f
            if (windChimeAutoEnabled && wind01 > 0.16f && Math.random() < 0.58) {
                GroveSoundSynthesizer.triggerWindChimes(wind01)
            } else if (koshiBellAutoEnabled && Math.random() < 0.45) {
                val elem = (Math.random() * 4.0).toInt().coerceIn(0, 3)
                GroveSoundSynthesizer.triggerKoshiBell(elem)
            }
        }

        // 2. Jungle Canopy Fauna (Spider Monkeys, Scarlet Macaw Parrot) + Live Puma / Anaconda Interspecies Reactions
        if (biome == GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID) {
            // Sync fallback panther anchor to live 3D Mesoamerican Puma when present
            if (livePredatorX > -50f) {
                panther.x = livePredatorX
                panther.z = livePredatorZ
            }
            val effPredX = panther.x
            val effPredZ = panther.z

            // Monkeys notice Mesoamerican Puma or Green Anaconda prowling below and climb higher with alarm chatter!
            for (m in monkeys) {
                m.swingPhase += stepDt * (if (m.alarmSec > 0f) 4.8f else 2.2f)
                val pDist = hypot(m.x - effPredX, m.z - effPredZ)
                val aDist = if (liveAnacondaX > -50f) hypot(m.x - liveAnacondaX, m.z - liveAnacondaZ) else 99f
                if (pDist < 5.2f || aDist < 4.6f) {
                    m.alarmSec = 2.8f
                    m.y = min(5.9f, m.y + stepDt * 1.55f)
                    lastInteractionNotice = if (aDist < pDist) {
                        "Canopy Monkeys spot Green Anaconda below — high vine alarm climb!"
                    } else {
                        "Jungle Monkeys spot Mesoamerican Puma — alarm chatter & vine climb!"
                    }
                } else {
                    m.alarmSec = max(0f, m.alarmSec - stepDt)
                    val targetY = 3.7f + sin(m.swingPhase * 0.7f) * 0.35f
                    m.y += (targetY - m.y) * stepDt * 1.8f
                }
                m.x = m.vineAnchorX + sin(m.swingPhase) * 0.85f
                m.z = m.vineAnchorZ + cos(m.swingPhase * 0.8f) * 0.55f
            }

            // Scarlet Macaw Parrot orbits pyramid & answers flock / Koshi bells
            parrot.orbitAngle += stepDt * (if (parrot.perched) 0.15f else 0.75f)
            val cycle = (simTimeSec % 11f)
            parrot.perched = cycle < 4.2f
            if (parrot.perched) {
                parrot.x += (0.8f - parrot.x) * stepDt * 1.6f
                parrot.y += (5.2f - parrot.y) * stepDt * 1.6f
                parrot.z += (-3.6f - parrot.z) * stepDt * 1.6f
            } else {
                val r = 4.6f
                parrot.x = cos(parrot.orbitAngle) * r
                parrot.z = -1.8f + sin(parrot.orbitAngle) * r
                parrot.y = 5.0f + sin(simTimeSec * 1.8f) * 0.7f
            }
            parrot.callSec = max(0f, parrot.callSec - stepDt)
        }

        // 3. Flocking Small Songbirds (Boids: Cohesion + Alignment + Separation + Predator/Steward Awareness)
        var cx = 0f
        var cy = 0f
        var cz = 0f
        var avx = 0f
        var avy = 0f
        var avz = 0f
        for (b in flock) {
            cx += b.x; cy += b.y; cz += b.z
            avx += b.vx; avy += b.vy; avz += b.vz
        }
        val invN = 1f / flock.size.toFloat()
        cx *= invN; cy *= invN; cz *= invN
        avx *= invN; avy *= invN; avz *= invN

        // Gentle orbital flock anchor around grove canopy
        val anchorX = cos(simTimeSec * 0.22f) * 4.2f
        val anchorY = 4.0f + sin(simTimeSec * 0.55f) * 0.9f
        val anchorZ = sin(simTimeSec * 0.22f) * 4.2f

        for (i in 0 until flock.size) {
            val b = flock[i]
            b.wingPhase += stepDt * (if (b.startledSec > 0f) 24f else 15.5f)
            b.startledSec = max(0f, b.startledSec - stepDt)

            // Cohesion + alignment + anchor pull
            var ax = (cx - b.x) * 0.55f + (avx - b.vx) * 0.48f + (anchorX - b.x) * 0.42f
            var ay = (cy - b.y) * 0.50f + (avy - b.vy) * 0.45f + (anchorY - b.y) * 0.65f
            var az = (cz - b.z) * 0.55f + (avz - b.vz) * 0.48f + (anchorZ - b.z) * 0.42f

            // Separation from nearby flockmates
            for (j in 0 until flock.size) {
                if (i == j) continue
                val o = flock[j]
                val sdx = b.x - o.x
                val sdy = b.y - o.y
                val sdz = b.z - o.z
                val d2 = sdx * sdx + sdy * sdy + sdz * sdz
                if (d2 < 0.85f && d2 > 0.0001f) {
                    ax += sdx * 1.4f
                    ay += sdy * 1.1f
                    az += sdz * 1.4f
                }
            }

            // Interspecies awareness: wheel up if near Panther or Steward
            val dSteward = hypot(b.x - stewardX, b.z - stewardZ)
            if (dSteward < 2.2f && b.y < 3.2f) {
                ay += 3.8f
                b.startledSec = 1.6f
                lastInteractionNotice = "Songbird flock wheels skyward as Steward passes"
            }
            if (biome == GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID) {
                val dPanther = hypot(b.x - panther.x, b.z - panther.z)
                if (dPanther < 3.4f && b.y < 4.0f) {
                    ay += 4.5f
                    b.startledSec = 2.0f
                }
            }

            b.vx += ax * stepDt
            b.vy += ay * stepDt
            b.vz += az * stepDt
            val spd = hypot(hypot(b.vx, b.vz), b.vy).coerceAtLeast(0.01f)
            val maxSpd = if (b.startledSec > 0f) 4.4f else 2.8f
            if (spd > maxSpd) {
                b.vx = (b.vx / spd) * maxSpd
                b.vy = (b.vy / spd) * maxSpd
                b.vz = (b.vz / spd) * maxSpd
            }
            b.x += b.vx * stepDt
            b.y = (b.y + b.vy * stepDt).coerceIn(2.0f, 7.6f)
            b.z += b.vz * stepDt
        }

        // 4. Biome-Sorted Hummingbirds — spend ~48% perched & watching, ~38% hovering/flying & studying, ~14% brief nectar sips!
        if (isHummingbirdBiome(biome)) {
            for ((idx, hb) in hummingbirds.withIndex()) {
                // Pick closest observable subject (Steward within 7m, nearby songbird, or grove center)
                val dSt = hypot(stewardX - hb.x, stewardZ - hb.z)
                if (dSt < 7.2f) {
                    hb.watchTargetX = stewardX
                    hb.watchTargetZ = stewardZ
                } else if (flock.isNotEmpty()) {
                    val fb = flock[(idx * 3) % flock.size]
                    hb.watchTargetX = fb.x
                    hb.watchTargetZ = fb.z
                } else {
                    hb.watchTargetX = 0f
                    hb.watchTargetZ = 0f
                }
                val targetYaw = kotlin.math.atan2(hb.watchTargetZ - hb.z, hb.watchTargetX - hb.x)
                val dYaw = kotlin.math.atan2(sin(targetYaw - hb.gazeYawRad), cos(targetYaw - hb.gazeYawRad))
                hb.gazeYawRad += dYaw * min(1f, stepDt * 4.5f)
                hb.headScanTimer -= stepDt
                if (hb.headScanTimer <= 0f) {
                    hb.headScanTimer = 0.72f + ((idx * 17 + (simTimeSec * 10f).toInt()) % 6) * 0.11f
                    hb.headTurnOffsetRad = when (((simTimeSec * 2.1f).toInt() + idx) % 3) {
                        0 -> 0.42f
                        1 -> -0.38f
                        else -> 0.0f
                    }
                }

                val dx = hb.targetX - hb.x
                val dy = hb.targetY - hb.y
                val dz = hb.targetZ - hb.z
                val dist = hypot(hypot(dx, dz), dy)
                if (dist < 0.14f) {
                    val wantWings = if (hb.state == HummingbirdBehaviorState.PERCHED_WATCHING) 0f else 1f
                    hb.wingActivity01 += (wantWings - hb.wingActivity01) * min(1f, stepDt * 6.5f)
                    if (hb.state == HummingbirdBehaviorState.PERCHED_WATCHING) {
                        hb.x = hb.targetX; hb.y = hb.targetY; hb.z = hb.targetZ
                    }
                    hb.hoverTimer -= stepDt
                    if (hb.hoverTimer <= 0f) {
                        hb.boutCounter = (hb.boutCounter + 1) % 7
                        when (hb.boutCounter) {
                            0, 2, 4 -> {
                                // ~48% of bouts: Perch calmly on an elevated twig/branch & watch surroundings
                                val perchAng = simTimeSec * 0.28f + idx * 2.09f
                                val perchRad = 2.8f + (idx % 3) * 1.15f
                                hb.targetX = cos(perchAng) * perchRad
                                hb.targetY = 1.65f + (idx % 3) * 0.36f
                                hb.targetZ = sin(perchAng) * perchRad
                                hb.hoverTimer = 4.8f + (idx % 3) * 1.1f
                                hb.state = HummingbirdBehaviorState.PERCHED_WATCHING
                                hb.curiousOfSteward = dSt < 5.5f
                                if (idx == 0 && dSt < 6.0f) {
                                    lastInteractionNotice = "Hummingbird → Steward: perched on twig, calmly watching"
                                }
                            }
                            1, 5 -> {
                                // Hover in mid-air at a respectful 1.4..2.3m vantage & study Steward/birds
                                val obsAng = simTimeSec * 0.52f + idx * 1.85f
                                if (dSt < 5.6f && idx == 0) {
                                    hb.targetX = stewardX + cos(obsAng) * 1.45f
                                    hb.targetY = 1.82f
                                    hb.targetZ = stewardZ + sin(obsAng) * 1.45f
                                    hb.curiousOfSteward = true
                                    lastInteractionNotice = "Hummingbird → Steward: hovering curiously to study"
                                } else {
                                    val rad = 2.3f + (idx % 3) * 1.25f
                                    hb.targetX = cos(obsAng) * rad
                                    hb.targetY = 1.72f + (idx % 2) * 0.42f
                                    hb.targetZ = sin(obsAng) * rad
                                    hb.curiousOfSteward = false
                                }
                                hb.hoverTimer = 2.8f + idx * 0.45f
                                hb.state = HummingbirdBehaviorState.HOVER_STUDYING
                            }
                            3 -> {
                                // Active flying-arc inspection across the clearing while tracking motion
                                val arcAng = simTimeSec * 0.85f + idx * 2.4f
                                val rad = 3.2f + (idx % 2) * 1.4f
                                hb.targetX = cos(arcAng) * rad
                                hb.targetY = 2.05f + (idx % 3) * 0.25f
                                hb.targetZ = sin(arcAng) * rad
                                hb.hoverTimer = 2.4f + idx * 0.35f
                                hb.state = HummingbirdBehaviorState.FLIGHT_WATCHING
                                hb.curiousOfSteward = false
                            }
                            else -> {
                                // Only ~14% of bouts: brief quick nectar sip before returning to perch/watch
                                val flAng = simTimeSec * 0.65f + idx * 2.2f
                                val rad = 2.1f + (idx % 3) * 0.9f
                                hb.targetX = cos(flAng) * rad
                                hb.targetY = 0.96f + (idx % 2) * 0.22f
                                hb.targetZ = sin(flAng) * rad
                                hb.hoverTimer = 1.25f
                                hb.state = HummingbirdBehaviorState.BRIEF_NECTAR_SIP
                                hb.curiousOfSteward = false
                            }
                        }
                    }
                } else {
                    hb.wingActivity01 += (1f - hb.wingActivity01) * min(1f, stepDt * 9f)
                    val dart = (if (hb.state == HummingbirdBehaviorState.FLIGHT_WATCHING) 3.4f else 4.2f) * stepDt
                    hb.x += (dx / dist) * min(dist, dart)
                    hb.y += (dy / dist) * min(dist, dart)
                    hb.z += (dz / dist) * min(dist, dart)
                }
            }
            // Soft proximity-attenuated 56–65 Hz dipole wingbeat hum when a hummingbird flies/hovers near Steward
            wingHumAudioCooldownSec = max(0f, wingHumAudioCooldownSec - stepDt)
            if (wingHumAudioCooldownSec <= 0f) {
                var minHumDist = 999f
                var humAct = 0f
                for (hb in hummingbirds) {
                    if (hb.wingActivity01 < 0.24f) continue
                    val dH = hypot(hb.x - stewardX, hb.z - stewardZ)
                    if (dH < minHumDist) {
                        minHumDist = dH
                        humAct = hb.wingActivity01
                    }
                }
                if (minHumDist <= 6.2f) {
                    GroveSoundSynthesizer.triggerProximityHummingbirdWingHum(minHumDist, humAct)
                    wingHumAudioCooldownSec = 0.36f
                }
            }
        }

        // 5. Sparse, randomized biome-authentic animal vocalizations (frogs hush when Steward approaches!)
        if (simTimeSec >= nextFaunaSoundSec) {
            nextFaunaSoundSec = simTimeSec + 22.0f + (Math.random().toFloat() * 18.0f)
            val stewCenterDist = hypot(stewardX, stewardZ)
            when (biome) {
                GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID -> {
                    val pick = (Math.random() * 4.0).toInt().coerceIn(0, 3)
                    when (pick) {
                        0 -> {
                            lastInteractionNotice = "Spider Monkey → Troop: canopy contact chatter"
                            GroveSoundSynthesizer.triggerMonkeyChatter()
                        }
                        1 -> {
                            parrot.callSec = 1.2f
                            lastInteractionNotice = "Scarlet Macaw → Canopy Flock: twilight squawk"
                            GroveSoundSynthesizer.triggerParrotSquawk()
                        }
                        2 -> {
                            lastInteractionNotice = "Mesoamerican Puma → Jungle Edge: low territorial purr"
                            GroveSoundSynthesizer.triggerPantherGrowlPurr()
                        }
                        else -> {
                            lastInteractionNotice = "Emerald Hummingbird → Canopy Clearing: perched & studying surroundings"
                            GroveSoundSynthesizer.triggerHummingbirdHumChirp()
                        }
                    }
                }
                GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU -> {
                    if (stewCenterDist >= 6.0f) {
                        lastInteractionNotice = "Pacific Chorus Frog → Pondmates: dusk chorus call"
                        GroveSoundSynthesizer.triggerPacificChorusFrogRibbit(0.84f)
                    }
                }
                GroveBiomeEnvironment.SONORAN_ARID_DESERT,
                GroveBiomeEnvironment.RED_ROCK_CANYON_MESA -> {
                    lastInteractionNotice = "Canyon Wren → Oasis Mate: descending silver song"
                    GroveSoundSynthesizer.triggerFlockSongbirdChorus(GroveBirdSpecies.CANYON_WREN.voiceVariant)
                }
                else -> {
                    if (flock.isNotEmpty() && Math.random() < 0.72) {
                        val speakerIdx = (Math.random() * flock.size).toInt().coerceIn(0, flock.lastIndex)
                        val speaker = flock[speakerIdx]
                        val sameMate = flock.firstOrNull { it !== speaker && it.species == speaker.species }
                        val neighborBird = sameMate ?: flock[(speakerIdx + 1) % flock.size]
                        val relation = if (sameMate != null) "same-species mate" else neighborBird.species.commonName
                        lastInteractionNotice = "${speaker.species.commonName} → $relation: canopy contact song"
                        GroveSoundSynthesizer.triggerFlockSongbirdChorus(speaker.species.voiceVariant)
                    }
                }
            }
        }
    }

    /**
     * Renders biome-sorted landmarks, flora, fauna, flocking songbirds, and hummingbirds
     * into the Sanctuary Grove 3D/Isometric canvas.
     */
    fun drawBiomeOverlay(
        canvas: Canvas,
        biome: GroveBiomeEnvironment,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        d: Float,
        isNight: Boolean,
    ) {
        ensureSeeded()
        when (biome) {
            GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID -> {
                drawJungleSteppedPyramid(canvas, projectFn, d)
                drawJungleHangingVines(canvas, projectFn, d)
                // Articulated 3D Mesoamerican Puma (`puma_meso_10`) replaces legacy flat 2D Panther sprite
                drawJungleMonkeys(canvas, projectFn, d)
                drawJungleParrot(canvas, projectFn, d)
            }
            GroveBiomeEnvironment.SONORAN_ARID_DESERT -> {
                drawDesertOasisSpringAndRiver(canvas, projectFn, d)
                drawJoshuaTreesValley(canvas, projectFn, d)
            }
            GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU -> {
                drawCypressSwampTreesAndKnees(canvas, projectFn, d, isNight)
            }
            else -> Unit
        }

        // Flocking small songbirds across all biomes
        drawFlockingSongbirds(canvas, projectFn, d)

        // Hummingbirds in PNW, Tropical Jungle, and Desert Valley Oasis
        if (isHummingbirdBiome(biome)) {
            drawGroveHummingbirds(canvas, projectFn, d)
        }

        // Dusk / Night Sanctuary fireflies (pinpoint insects with zero circle halo, illuminating nearby foliage & blossoms!)
        if (isNight && !biome.isAridDesert) {
            drawSanctuaryPinpointFirefliesAndFloraGlow(canvas, projectFn, d)
        }
    }

    private fun drawSanctuaryPinpointFirefliesAndFloraGlow(
        c: Canvas,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        d: Float,
    ) {
        for (i in 0 until 12) {
            val baseAng = i * (2f * PI.toFloat() / 12f)
            val rad = 2.8f + (i % 4) * 1.45f
            val fx = cos(baseAng + simTimeSec * 0.16f) * rad + sin(simTimeSec * 0.9f + i) * 0.45f
            val fz = sin(baseAng + simTimeSec * 0.16f) * rad + cos(simTimeSec * 0.8f + i) * 0.45f
            val fy = 1.15f + (i % 3) * 0.55f + sin(simTimeSec * 1.5f + i * 1.1f) * 0.28f
            val pulse = 0.22f + 0.78f * (0.5f + 0.5f * sin(simTimeSec * (2.1f + (i % 4) * 0.35f) + i * 0.9f))

            projectFn(fx, fy, fz, projA)
            if (projA[3] <= 0f) continue
            val sc = projA[2].coerceIn(0.03f, 18.0f)

            // Illuminate nearby ground/shrub foliage patch directly underneath when firefly dips close (`fy < 1.65f`)
            if (fy < 1.68f) {
                projectFn(fx, 0.32f, fz, projB)
                if (projB[3] > 0f) {
                    val prox = ((1.72f - fy) / 0.85f).coerceIn(0f, 1f) * pulse
                    // Contrast shadow under lit shrub leaves + soft warm leaf-edge highlight (no circle around the firefly!)
                    fillPaint.color = (((85 * prox).toInt().coerceIn(0, 110)) shl 24) or 0x00050E09
                    c.drawOval(projB[0] - 5.5f * d * sc, projB[1] + 0.5f * d * sc, projB[0] + 5.5f * d * sc, projB[1] + 3.2f * d * sc, fillPaint)
                    fillPaint.color = (((155 * prox).toInt().coerceIn(0, 170)) shl 24) or 0x00D9F99D
                    c.drawOval(projB[0] - 4.0f * d * sc, projB[1] - 1.4f * d * sc, projB[0] + 4.0f * d * sc, projB[1] + 1.2f * d * sc, fillPaint)
                }
            }

            // Crisp pinpoint firefly body & bioluminescent abdomen speck (ZERO floating circle halo!)
            fillPaint.color = 0xDD1E293B.toInt()
            c.drawCircle(projA[0], projA[1] - 1.0f * d * sc, 1.05f * d * sc, fillPaint)
            val coreA = (135 + (120 * pulse).toInt()).coerceIn(130, 255)
            fillPaint.color = (coreA shl 24) or 0x00ECFCCB
            c.drawCircle(projA[0], projA[1] + 0.5f * d * sc, (1.35f + 0.45f * pulse) * d * sc, fillPaint)
        }
    }

    private fun drawJungleSteppedPyramid(
        c: Canvas,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        d: Float,
    ) {
        // World-aligned offset relative to sector center `(extX * 0.5, extZ * 0.5)` matching OpenGL `(0.68, 0.34)` on `36m x 36m`
        val baseX = 6.48f
        val baseZ = -5.76f
        val tiers = 5
        val tierColors = intArrayOf(0xFF6B6558.toInt(), 0xFF787162.toInt(), 0xFF857D6D.toInt(), 0xFF918876.toInt(), 0xFF9E9481.toInt())
        for (tier in 0 until tiers) {
            val halfW = 3.2f - tier * 0.52f
            val y0 = tier * 0.78f
            val y1 = y0 + 0.76f
            projectFn(baseX - halfW, y0, baseZ + halfW * 0.7f, projA)
            projectFn(baseX + halfW, y0, baseZ + halfW * 0.7f, projB)
            projectFn(baseX + halfW * 0.88f, y1, baseZ + halfW * 0.62f, projC)
            projectFn(baseX - halfW * 0.88f, y1, baseZ + halfW * 0.62f, projD)
            if (projA[3] <= 0f || projB[3] <= 0f || projC[3] <= 0f || projD[3] <= 0f) continue

            tmpPath.reset()
            tmpPath.moveTo(projA[0], projA[1])
            tmpPath.lineTo(projB[0], projB[1])
            tmpPath.lineTo(projC[0], projC[1])
            tmpPath.lineTo(projD[0], projD[1])
            tmpPath.close()
            fillPaint.color = tierColors[tier]
            c.drawPath(tmpPath, fillPaint)
            strokePaint.strokeWidth = 1.2f * d
            strokePaint.color = 0xAA3F3A32.toInt()
            c.drawPath(tmpPath, strokePaint)

            // Moss drapery creeping over stepped limestone edges
            fillPaint.color = 0x99357A38.toInt()
            c.drawCircle((projC[0] + projD[0]) * 0.5f - 10f * d, (projC[1] + projD[1]) * 0.5f + 2f * d, 4.5f * d, fillPaint)
        }
        // Central grand stone staircase
        projectFn(baseX - 0.62f, 0f, baseZ + 2.4f, projA)
        projectFn(baseX + 0.62f, 0f, baseZ + 2.4f, projB)
        projectFn(baseX + 0.42f, 3.85f, baseZ + 0.7f, projC)
        projectFn(baseX - 0.42f, 3.85f, baseZ + 0.7f, projD)
        if (projA[3] > 0f && projC[3] > 0f) {
            tmpPath.reset()
            tmpPath.moveTo(projA[0], projA[1])
            tmpPath.lineTo(projB[0], projB[1])
            tmpPath.lineTo(projC[0], projC[1])
            tmpPath.lineTo(projD[0], projD[1])
            tmpPath.close()
            fillPaint.color = 0xFFA89F8B.toInt()
            c.drawPath(tmpPath, fillPaint)
            // Staircase treads
            strokePaint.strokeWidth = 1.0f * d
            strokePaint.color = 0x994A4439.toInt()
            for (s in 1..9) {
                val u = s / 10f
                val lx = projA[0] + (projD[0] - projA[0]) * u
                val ly = projA[1] + (projD[1] - projA[1]) * u
                val rx = projB[0] + (projC[0] - projB[0]) * u
                val ry = projB[1] + (projC[1] - projB[1]) * u
                c.drawLine(lx, ly, rx, ry, strokePaint)
            }
        }
        // Summit stone sanctuary chamber + golden sun glyph
        projectFn(baseX, 4.35f, baseZ, projA)
        if (projA[3] > 0f) {
            val sc = projA[2].coerceIn(0.03f, 18.0f)
            fillPaint.color = 0xFF7D7463.toInt()
            c.drawRect(projA[0] - 18f * d * sc, projA[1] - 14f * d * sc, projA[0] + 18f * d * sc, projA[1] + 8f * d * sc, fillPaint)
            fillPaint.color = 0xFF1F1B16.toInt()
            c.drawRect(projA[0] - 5f * d * sc, projA[1] - 4f * d * sc, projA[0] + 5f * d * sc, projA[1] + 8f * d * sc, fillPaint)
            fillPaint.color = 0xFFEAB308.toInt()
            c.drawCircle(projA[0], projA[1] - 9f * d * sc, 2.4f * d * sc, fillPaint)
        }
    }

    private fun drawJungleHangingVines(
        c: Canvas,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        d: Float,
    ) {
        val anchors = arrayOf(
            floatArrayOf(-5.2f, -1.6f),
            floatArrayOf(-3.4f, 2.6f),
            floatArrayOf(4.9f, 2.1f),
            floatArrayOf(3.6f, -3.2f),
            floatArrayOf(-1.2f, -5.4f),
        )
        for ((idx, anc) in anchors.withIndex()) {
            val sway = sin(simTimeSec * 1.4f + idx * 1.3f) * 0.45f
            projectFn(anc[0], 6.4f, anc[1], projA)
            projectFn(anc[0] + sway, 2.2f, anc[1] + sway * 0.4f, projB)
            if (projA[3] <= 0f || projB[3] <= 0f) continue
            val midX = (projA[0] + projB[0]) * 0.5f + sin(simTimeSec * 1.9f + idx) * 9f * d
            val midY = (projA[1] + projB[1]) * 0.5f
            tmpPath.reset()
            tmpPath.moveTo(projA[0], projA[1])
            tmpPath.quadTo(midX, midY, projB[0], projB[1])

            // Check nearest firefly proximity to this hanging jungle vine for shadow contrast + warm vine/flower rim glow!
            val bugAng = (idx * 2) * (2f * PI.toFloat() / 12f) + simTimeSec * 0.16f
            val bugX = cos(bugAng) * 4.1f
            val bugZ = sin(bugAng) * 4.1f
            val vineDist = hypot(anc[0] - bugX, anc[1] - bugZ)
            val vineGlow = ((1f - (vineDist / 3.4f)).coerceIn(0f, 1f)) * (0.35f + 0.65f * (0.5f + 0.5f * sin(simTimeSec * 2.4f + idx)))

            // Deepened vine shadow edge + core vine + warm proximity rim highlight
            if (vineGlow > 0.04f) {
                c.save()
                c.translate(-1.4f * d, 1.2f * d)
                strokePaint.strokeWidth = 3.0f * d
                strokePaint.color = (((115 + (110 * vineGlow).toInt()).coerceIn(115, 225)) shl 24) or 0x0006120B
                c.drawPath(tmpPath, strokePaint)
                c.restore()
            }
            strokePaint.strokeWidth = 2.4f * d
            strokePaint.color = 0xDD1F6E3A.toInt()
            c.drawPath(tmpPath, strokePaint)
            if (vineGlow > 0.04f) {
                c.save()
                c.translate(0.9f * d, -0.5f * d)
                strokePaint.strokeWidth = 1.25f * d
                strokePaint.color = (((vineGlow * 200f).toInt().coerceIn(18, 210)) shl 24) or 0x00ECFCCB
                c.drawPath(tmpPath, strokePaint)
                c.restore()
            }

            // Lush vine leaves & hanging jungle orchid blossoms catching soft firefly glow & shadow contrast
            for (k in 1..5) {
                val u = k / 6f
                val lx = projA[0] + (projB[0] - projA[0]) * u + (if (k % 2 == 0) 4f else -4f) * d
                val ly = projA[1] + (projB[1] - projA[1]) * u
                if (vineGlow > 0.04f) {
                    fillPaint.color = (((95 + (115 * vineGlow).toInt()).coerceIn(95, 215)) shl 24) or 0x00051009
                    c.drawCircle(lx - 1.2f * d, ly + 1.2f * d, 3.2f * d, fillPaint)
                }
                fillPaint.color = 0xDD34A85E.toInt()
                c.drawCircle(lx, ly, 3.0f * d, fillPaint)
                if (vineGlow > 0.04f) {
                    fillPaint.color = (((vineGlow * 175f).toInt().coerceIn(16, 185)) shl 24) or 0x00D9F99D
                    c.drawCircle(lx + 0.7f * d, ly - 0.5f * d, 2.2f * d, fillPaint)
                }
                if (k == 3) {
                    fillPaint.color = if (vineGlow > 0.08f) 0xFFFEF08A.toInt() else 0xFFF472B6.toInt()
                    c.drawCircle(lx + 2.6f * d, ly + 1.8f * d, 2.1f * d, fillPaint)
                }
            }
        }
    }

    private fun drawJunglePanther(
        c: Canvas,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        d: Float,
    ) {
        projectFn(panther.x, 0.55f, panther.z, projA)
        if (projA[3] <= 0f) return
        val sc = projA[2].coerceIn(0.03f, 18.0f) * d
        val facing = if (cos(panther.heading) >= 0f) 1f else -1f
        val stride = sin(panther.stridePhase) * 6f * sc
        val crouch = if (panther.stalking) 3.2f * sc else 0f

        c.save()
        c.translate(projA[0], projA[1] + crouch)
        c.scale(facing, 1f)
        // Ground contact shadow
        fillPaint.color = 0x55000000
        c.drawOval(-18f * sc, 6f * sc, 18f * sc, 13f * sc, fillPaint)
        // Sinuous curved tail
        strokePaint.strokeWidth = 3.2f * sc
        strokePaint.color = 0xFF14181F.toInt()
        tmpPath.reset()
        tmpPath.moveTo(-14f * sc, -2f * sc)
        tmpPath.quadTo(-24f * sc, -10f * sc + sin(simTimeSec * 3.5f) * 4f * sc, -29f * sc, -4f * sc)
        c.drawPath(tmpPath, strokePaint)
        // Four 2-segment articulated feline legs (rear hip->stifle->hock->paw & front scapula->elbow->paw with full stride lift!)
        fun drawPantherLimb(hipX: Float, hipY: Float, isFore: Boolean, phaseRad: Float, darkBack: Boolean) {
            val s = sin(phaseRad)
            val lift = max(0f, -cos(phaseRad)) * 3.8f * sc
            val pawX = hipX + s * (if (isFore) 7.5f else 8.2f) * sc
            val pawY = 10.5f * sc - lift
            val midX = (hipX + pawX) * 0.5f + (if (isFore) -2.4f else 2.8f) * sc
            val midY = (hipY + pawY) * 0.5f - lift * 0.35f
            strokePaint.color = if (darkBack) 0xFF0B0E14.toInt() else 0xFF171C26.toInt()
            strokePaint.strokeWidth = 3.5f * sc
            c.drawLine(hipX, hipY, midX, midY, strokePaint)
            strokePaint.strokeWidth = 2.7f * sc
            c.drawLine(midX, midY, pawX, pawY, strokePaint)
            fillPaint.color = strokePaint.color
            c.drawOval(pawX - 1.8f * sc, pawY - 1.1f * sc, pawX + 2.4f * sc, pawY + 1.3f * sc, fillPaint)
        }
        drawPantherLimb(-11.5f * sc, -0.5f * sc, isFore = false, phaseRad = panther.stridePhase + PI.toFloat(), darkBack = true)
        drawPantherLimb(8.5f * sc, -0.5f * sc, isFore = true, phaseRad = panther.stridePhase, darkBack = true)
        drawPantherLimb(-9.5f * sc, 0.2f * sc, isFore = false, phaseRad = panther.stridePhase, darkBack = false)
        drawPantherLimb(10.5f * sc, 0.2f * sc, isFore = true, phaseRad = panther.stridePhase + PI.toFloat(), darkBack = false)
        // Sleek muscular obsidian torso + blue-black specular sheen
        fillPaint.color = 0xFF11151C.toInt()
        c.drawOval(-15f * sc, -7.5f * sc, 14f * sc, 4.5f * sc, fillPaint)
        fillPaint.color = 0x55334155
        c.drawOval(-10f * sc, -6.5f * sc, 10f * sc, -1.5f * sc, fillPaint)
        // Head, ears, glowing amber feline eyes
        fillPaint.color = 0xFF141923.toInt()
        c.drawCircle(15f * sc, -4.5f * sc, 5.2f * sc, fillPaint)
        c.drawCircle(12.8f * sc, -9.2f * sc, 1.9f * sc, fillPaint)
        c.drawCircle(16.6f * sc, -9.0f * sc, 1.8f * sc, fillPaint)
        fillPaint.color = 0xFFFACC15.toInt()
        c.drawCircle(17.2f * sc, -5.0f * sc, 1.25f * sc, fillPaint)
        c.restore()
    }

    private fun drawJungleMonkeys(
        c: Canvas,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        d: Float,
    ) {
        for (m in monkeys) {
            projectFn(m.x, m.y, m.z, projA)
            if (projA[3] <= 0f) continue
            val sc = projA[2].coerceIn(0.35f, 2.2f) * d
            val chatter = if (m.alarmSec > 0f) sin(simTimeSec * 22f) * 2.5f * sc else 0f

            c.save()
            c.translate(projA[0], projA[1] + chatter)
            // Prehensile curled tail
            strokePaint.strokeWidth = 2.1f * sc
            strokePaint.color = m.coatCol
            tmpPath.reset()
            tmpPath.moveTo(-4f * sc, 3f * sc)
            tmpPath.cubicTo(-13f * sc, 8f * sc, -15f * sc, -6f * sc, -8f * sc, -9f * sc)
            c.drawPath(tmpPath, strokePaint)
            // Articulated 2-segment brachiating arms & flexed hind legs gripping liana vine
            val swingA = sin(simTimeSec * 2.8f + m.x) * 3.0f * sc
            c.drawLine(-1f * sc, -2.5f * sc, -3.5f * sc + swingA * 0.4f, -8.5f * sc, strokePaint)
            c.drawLine(-3.5f * sc + swingA * 0.4f, -8.5f * sc, 1.5f * sc + swingA, -14f * sc, strokePaint)
            c.drawLine(3.2f * sc, -2.0f * sc, 6.2f * sc, -6.5f * sc, strokePaint)
            c.drawLine(6.2f * sc, -6.5f * sc, 4.5f * sc - swingA * 0.5f, -11.5f * sc, strokePaint)
            // Flexed hind knees & grasping feet
            c.drawLine(-2.5f * sc, 5.2f * sc, -5.5f * sc, 8.2f * sc, strokePaint)
            c.drawLine(-5.5f * sc, 8.2f * sc, -2.0f * sc, 11.2f * sc, strokePaint)
            c.drawLine(2.5f * sc, 5.2f * sc, 5.6f * sc, 8.0f * sc, strokePaint)
            c.drawLine(5.6f * sc, 8.0f * sc, 3.0f * sc, 11.0f * sc, strokePaint)
            // Body & head
            fillPaint.color = m.coatCol
            c.drawOval(-5.5f * sc, -4f * sc, 5.5f * sc, 6.5f * sc, fillPaint)
            c.drawCircle(0.5f * sc, -6.5f * sc, 4.0f * sc, fillPaint)
            // Tan face & alert eyes
            fillPaint.color = 0xFFD9B28B.toInt()
            c.drawCircle(1.8f * sc, -6.2f * sc, 2.5f * sc, fillPaint)
            fillPaint.color = 0xFF111827.toInt()
            c.drawCircle(2.6f * sc, -6.8f * sc, 0.7f * sc, fillPaint)
            // Alarm chatter acoustic ripple when panther is spotted!
            if (m.alarmSec > 0f) {
                strokePaint.strokeWidth = 1.2f * sc
                strokePaint.color = 0xBBFDE047.toInt()
                c.drawCircle(6f * sc, -8f * sc, 4.5f * sc + (simTimeSec * 8f % 5f) * sc, strokePaint)
            }
            c.restore()
        }
    }

    private fun drawJungleParrot(
        c: Canvas,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        d: Float,
    ) {
        projectFn(parrot.x, parrot.y, parrot.z, projA)
        if (projA[3] <= 0f) return
        val sc = projA[2].coerceIn(0.35f, 2.2f) * d
        val flap = if (parrot.perched) 0f else sin(simTimeSec * 14f) * 9f * sc

        c.save()
        c.translate(projA[0], projA[1])
        // Long scarlet & cobalt macaw tail feathers
        strokePaint.strokeWidth = 2.6f * sc
        strokePaint.color = 0xFFDC2626.toInt()
        c.drawLine(-4f * sc, 2f * sc, -15f * sc, 9f * sc, strokePaint)
        strokePaint.color = 0xFF2563EB.toInt()
        c.drawLine(-4f * sc, 3f * sc, -14f * sc, 11f * sc, strokePaint)
        // Scarlet torso + golden wing bar + cobalt primary feathers
        fillPaint.color = 0xFFEF4444.toInt()
        c.drawOval(-6f * sc, -3.5f * sc, 6f * sc, 4.0f * sc, fillPaint)
        fillPaint.color = 0xFFFACC15.toInt()
        c.drawOval(-4f * sc, -3f * sc - flap * 0.4f, 2.5f * sc, 1.5f * sc - flap * 0.4f, fillPaint)
        fillPaint.color = 0xFF2563EB.toInt()
        c.drawOval(-6.5f * sc, -1.5f * sc - flap, -0.5f * sc, 2.5f * sc - flap, fillPaint)
        // Head + ivory curved beak
        fillPaint.color = 0xFFDC2626.toInt()
        c.drawCircle(5.5f * sc, -3.2f * sc, 3.2f * sc, fillPaint)
        fillPaint.color = 0xFFFEF3C7.toInt()
        c.drawCircle(8.6f * sc, -2.8f * sc, 1.8f * sc, fillPaint)
        fillPaint.color = 0xFF111827.toInt()
        c.drawCircle(6.3f * sc, -3.6f * sc, 0.75f * sc, fillPaint)
        c.restore()
    }

    private fun drawDesertOasisSpringAndRiver(
        c: Canvas,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        d: Float,
    ) {
        // Natural bubbling spring pool
        projectFn(-2.8f, 0.04f, 1.8f, projA)
        if (projA[3] > 0f) {
            val sc = projA[2].coerceIn(0.35f, 2.4f) * d
            fillPaint.shader = RadialGradient(
                projA[0], projA[1], 38f * sc,
                intArrayOf(0xDD38BDF8.toInt(), 0xCC0EA5E9.toInt(), 0x9914B8A6.toInt(), 0x44A16207.toInt()),
                floatArrayOf(0f, 0.42f, 0.78f, 1f),
                Shader.TileMode.CLAMP,
            )
            c.drawOval(projA[0] - 38f * sc, projA[1] - 20f * sc, projA[0] + 38f * sc, projA[1] + 20f * sc, fillPaint)
            fillPaint.shader = null
            // Bubbling spring concentric ripples
            val rippleR = ((simTimeSec * 14f) % 18f) * sc
            strokePaint.strokeWidth = 1.4f * sc
            strokePaint.color = 0xAAE0F2FE.toInt()
            c.drawCircle(projA[0], projA[1], rippleR, strokePaint)
        }
        // Flowing desert valley oasis river winding from spring through valley
        tmpPath.reset()
        var started = false
        for (k in 0..10) {
            val u = k / 10f
            val rx = -2.8f + u * 9.2f
            val rz = 1.8f + sin(u * PI.toFloat() * 1.6f) * 2.2f
            projectFn(rx, 0.04f, rz, projB)
            if (projB[3] <= 0f) continue
            if (!started) {
                tmpPath.moveTo(projB[0], projB[1])
                started = true
            } else {
                tmpPath.lineTo(projB[0], projB[1])
            }
        }
        if (started) {
            strokePaint.strokeWidth = 14f * d
            strokePaint.color = 0xAA0284C7.toInt()
            c.drawPath(tmpPath, strokePaint)
            strokePaint.strokeWidth = 6f * d
            strokePaint.color = 0xBB7DD3FC.toInt()
            c.drawPath(tmpPath, strokePaint)
        }
    }

    private fun drawJoshuaTreesValley(
        c: Canvas,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        d: Float,
    ) {
        val spots = arrayOf(
            floatArrayOf(-5.2f, -2.0f, 3.3f),
            floatArrayOf(-1.6f, -4.4f, 3.8f),
            floatArrayOf(3.8f, -3.5f, 3.1f),
            floatArrayOf(5.4f, 2.4f, 3.6f),
            floatArrayOf(-4.5f, 3.9f, 2.9f),
        )
        for ((idx, sp) in spots.withIndex()) {
            projectFn(sp[0], 0f, sp[1], projA)
            projectFn(sp[0], sp[2] * 0.58f, sp[1], projB)
            if (projA[3] <= 0f || projB[3] <= 0f) continue
            val sc = projA[2].coerceIn(0.35f, 2.2f) * d
            // Fibrous gnarled Joshua Tree trunk
            strokePaint.strokeWidth = 7.5f * sc
            strokePaint.color = 0xFF6B533B.toInt()
            c.drawLine(projA[0], projA[1], projB[0], projB[1], strokePaint)

            // Dichotomous forked arms with spiky yucca rosettes & creamy desert blooms
            val armAngles = floatArrayOf(-0.95f, -0.35f, 0.45f, 1.05f)
            for ((aIdx, ang) in armAngles.withIndex()) {
                val len = (18f + ((idx + aIdx) % 3) * 5f) * sc
                val ex = projB[0] + sin(ang) * len
                val ey = projB[1] - cos(ang) * len * 0.9f
                strokePaint.strokeWidth = 4.2f * sc
                strokePaint.color = 0xFF785E42.toInt()
                c.drawLine(projB[0], projB[1], ex, ey, strokePaint)
                // Spiky yucca leaf rosette
                strokePaint.strokeWidth = 1.6f * sc
                strokePaint.color = 0xFF4D7C0F.toInt()
                for (r in 0 until 8) {
                    val ra = r * (PI.toFloat() / 4f) + idx * 0.2f
                    c.drawLine(ex, ey, ex + cos(ra) * 9.5f * sc, ey + sin(ra) * 9.5f * sc, strokePaint)
                }
                // Creamy Joshua blossom tip attracting oasis hummingbirds
                fillPaint.color = 0xFFFEF9C3.toInt()
                c.drawCircle(ex, ey - 3f * sc, 2.6f * sc, fillPaint)
            }
        }
    }

    private fun drawCypressSwampTreesAndKnees(
        c: Canvas,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        d: Float,
        isNight: Boolean,
    ) {
        val trees = arrayOf(
            floatArrayOf(-4.8f, -2.5f),
            floatArrayOf(4.6f, -3.0f),
            floatArrayOf(-3.6f, 3.8f),
            floatArrayOf(4.2f, 3.2f),
        )
        for ((idx, tr) in trees.withIndex()) {
            projectFn(tr[0], 0f, tr[1], projA)
            projectFn(tr[0], 4.6f, tr[1], projB)
            if (projA[3] <= 0f || projB[3] <= 0f) continue
            val sc = projA[2].coerceIn(0.35f, 2.2f) * d
            // Fluted buttress cypress trunk base
            tmpPath.reset()
            tmpPath.moveTo(projA[0] - 13f * sc, projA[1])
            tmpPath.quadTo(projA[0] - 5f * sc, (projA[1] + projB[1]) * 0.5f, projB[0] - 3.5f * sc, projB[1])
            tmpPath.lineTo(projB[0] + 3.5f * sc, projB[1])
            tmpPath.quadTo(projA[0] + 5f * sc, (projA[1] + projB[1]) * 0.5f, projA[0] + 13f * sc, projA[1])
            tmpPath.close()
            fillPaint.color = 0xFF4A4238.toInt()
            c.drawPath(tmpPath, fillPaint)

            // Woody cypress knees emerging from swamp water
            fillPaint.color = 0xFF5C5245.toInt()
            for (k in -2..2) {
                if (k == 0) continue
                val kx = projA[0] + k * 9.5f * sc
                val ky = projA[1] + abs(k) * 1.5f * sc
                c.drawOval(kx - 2.6f * sc, ky - 8f * sc, kx + 2.6f * sc, ky + 2f * sc, fillPaint)
            }

            // Draping Spanish moss curtains swaying in swamp breeze
            strokePaint.strokeWidth = 1.8f * sc
            strokePaint.color = 0xBB94A38B.toInt()
            val sway = sin(simTimeSec * 1.2f + idx) * 4.5f * sc
            for (m in -2..2) {
                val mx = projB[0] + m * 8f * sc
                val my = projB[1] + 4f * sc
                c.drawLine(mx, my, mx + sway, my + (18f + abs(m) * 3f) * sc, strokePaint)
            }
        }
        // Swamp twilight lightning bugs
        val bugCount = if (isNight) 14 else 6
        for (i in 0 until bugCount) {
            val bx = -5f + ((i * 2.3f + sin(simTimeSec * 0.6f + i)) % 10f)
            val bz = -4f + ((i * 1.7f + cos(simTimeSec * 0.5f + i)) % 8f)
            val by = 0.8f + (i % 4) * 0.55f + sin(simTimeSec * 1.4f + i) * 0.25f
            projectFn(bx, by, bz, projA)
            if (projA[3] <= 0f) continue
            val pulse = 0.35f + 0.65f * sin(simTimeSec * 3.0f + i * 1.3f)
            val a = (pulse * 110f).toInt().coerceIn(20, 120)
            fillPaint.color = (a shl 24) or 0x00FDE047
            c.drawCircle(projA[0], projA[1], 10f * d, fillPaint)
            fillPaint.color = 0xEEFEF9C3.toInt()
            c.drawCircle(projA[0], projA[1], 2.0f * d, fillPaint)
        }
    }

    private fun drawFlockingSongbirds(
        c: Canvas,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        d: Float,
    ) {
        for (b in flock) {
            projectFn(b.x, b.y, b.z, projA)
            if (projA[3] <= 0f) continue
            val sp = b.species
            val sc = (projA[2].coerceIn(0.28f, 1.9f)) * d * sp.scaleMul
            val facing = if (b.vx >= 0f) 1f else -1f
            val flap = if (sp.soaringGlide) (sin(b.wingPhase * 0.35f) * 2.2f * sc) else (sin(b.wingPhase) * 6.2f * sc)
            c.save()
            c.translate(projA[0], projA[1])
            c.scale(facing, 1f)
            // Species-distinct body, breast plumage, crest, beak, forked/broad tail & flapping/soaring wing
            fillPaint.color = b.plumageCol
            c.drawOval(-4.4f * sc, -2.0f * sc, 4.4f * sc, 2.0f * sc, fillPaint)
            fillPaint.color = b.breastCol
            c.drawOval(-0.5f * sc, -0.3f * sc, 3.6f * sc, 2.1f * sc, fillPaint)
            fillPaint.color = b.plumageCol
            c.drawCircle(4.4f * sc, -1.2f * sc, 1.85f * sc, fillPaint)
            if (sp.hasCrest) {
                tmpPath.reset()
                tmpPath.moveTo(3.4f * sc, -2.5f * sc)
                tmpPath.lineTo(1.8f * sc, -5.2f * sc)
                tmpPath.lineTo(5.0f * sc, -2.8f * sc)
                tmpPath.close()
                c.drawPath(tmpPath, fillPaint)
            }
            strokePaint.strokeWidth = 1.4f * sc
            strokePaint.color = 0xFF1E293B.toInt()
            val beakLen = if (sp == GroveBirdSpecies.BELTED_KINGFISHER) 4.4f else 2.2f
            c.drawLine(5.8f * sc, -1.2f * sc, (5.8f + beakLen) * sc, -0.8f * sc, strokePaint)
            strokePaint.strokeWidth = (if (sp.soaringGlide) 2.5f else 1.6f) * sc
            strokePaint.color = b.plumageCol
            if (sp.forkedTail) {
                c.drawLine(-3.8f * sc, -0.2f * sc, -9.2f * sc, -2.6f * sc, strokePaint)
                c.drawLine(-3.8f * sc, 0.2f * sc, -9.2f * sc, 1.8f * sc, strokePaint)
            } else {
                c.drawLine(-3.5f * sc, 0f, -8.2f * sc, -1.2f * sc, strokePaint)
            }
            val wingSpan = if (sp.soaringGlide) 6.5f else 3.8f
            c.drawLine(-0.5f * sc, -0.5f * sc, -wingSpan * sc, -3.4f * sc - flap, strokePaint)
            c.restore()
        }
    }

    private fun drawGroveHummingbirds(
        c: Canvas,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        d: Float,
    ) {
        for (hb in hummingbirds) {
            projectFn(hb.x, hb.y, hb.z, projA)
            if (projA[3] <= 0f) continue
            val sc = (projA[2].coerceIn(0.65f, 3.2f)) * d * 1.65f
            val facing = if (hb.watchTargetX >= hb.x) 1f else -1f
            val wingAct = hb.wingActivity01.coerceIn(0f, 1f)
            val isPerched = wingAct < 0.25f
            val bob = if (isPerched) 0f else sin(simTimeSec * 10.5f + hb.phase) * 2.6f * sc * wingAct
            val blur = sin(simTimeSec * 60f + hb.phase)

            c.save()
            c.translate(projA[0], projA[1] + bob)
            if (isPerched) {
                strokePaint.strokeWidth = 1.4f * sc
                strokePaint.color = 0xFF5D4037.toInt()
                c.drawLine(-9.5f * sc, 2.8f * sc, 9.5f * sc, 2.2f * sc, strokePaint)
            }
            c.scale(facing, 1f)
            if (isPerched) {
                fillPaint.color = 0xFF047857.toInt()
                c.drawOval(-6.8f * sc, -1.6f * sc, 1.5f * sc, 0.9f * sc, fillPaint)
            } else {
                val alphaBlur = (0x99 * wingAct).toInt().coerceIn(0x22, 0xAA)
                fillPaint.color = (alphaBlur shl 24) or 0xA7F3D0
                c.save()
                c.rotate(-24f + blur * 30f)
                c.drawOval(-2.2f * sc, -11.5f * sc, 3.8f * sc, 0.6f * sc, fillPaint)
                c.restore()
            }
            fillPaint.color = 0xFF059669.toInt()
            c.drawOval(-4.4f * sc, -2.2f * sc, 4.0f * sc, 2.1f * sc, fillPaint)
            fillPaint.color = 0xFF047857.toInt()
            c.drawOval(-7.6f * sc, -0.8f * sc, -3.5f * sc, 1.6f * sc, fillPaint)
            fillPaint.color = hb.gorgetCol
            c.drawCircle(3.2f * sc, 0.4f * sc, 2.0f * sc, fillPaint)
            c.save()
            c.translate(4.5f * sc, -1.4f * sc)
            c.rotate(hb.headTurnOffsetRad * 18f)
            fillPaint.color = 0xFF10B981.toInt()
            c.drawCircle(0f, 0f, 2.1f * sc, fillPaint)
            fillPaint.color = 0xFFF8FAFC.toInt()
            c.drawCircle(0.75f * sc, -0.55f * sc, 0.50f * sc, fillPaint)
            strokePaint.strokeWidth = 1.1f * sc
            strokePaint.color = 0xFF1E293B.toInt()
            c.drawLine(1.8f * sc, 0f, 8.6f * sc, 0.7f * sc, strokePaint)
            c.restore()
            c.restore()
        }
    }
}
