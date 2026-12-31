package com.senvia.workspace.grove

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.widget.Toast
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 3D Articulated Pacific Chorus Frogs (`Pseudacris regilla`) & Floating Lotus Lily Pads:
 * Renders 8 notched emerald Nymphaea lily pads with ivory-rose lotus blossoms across the
 * Reflecting Pond, inhabited by 10 articulated 3D Pacific Chorus Frogs hopping along mossy
 * shoreline stones and lily pads with Z-hinged femur-tibia ballistic leaps, pulsing golden
 * subgular vocal sacs, pond surface ripple rings, and two-syllable FM "kreck-ek" chorus calls.
 */
class SanctuaryPondFrogSystem {
    companion object {
        const val LILY_PAD_COUNT: Int = 8
        const val FROG_COUNT: Int = 10
        val sharedPredatorXZ = FloatArray(16)
        @Volatile var sharedPredatorCount: Int = 0

        fun publishPredators(animals: List<AnimalStructuralGraph>) {
            var count = 0
            for (idx in animals.indices) {
                val ag = animals[idx]
                val sp = ag.species.speciesId
                val isPred = sp.contains("ardea") || sp.contains("vulpes") ||
                    sp.contains("eunectes") || sp.contains("thamnophis")
                if (isPred && ag.airborneAltitudeM <= 2.2f && count < 8) {
                    sharedPredatorXZ[count * 2] = ag.rootX
                    sharedPredatorXZ[count * 2 + 1] = ag.rootZ
                    count++
                }
            }
            sharedPredatorCount = count
        }
    }

    val padX = FloatArray(LILY_PAD_COUNT)
    val padZ = FloatArray(LILY_PAD_COUNT)
    val padRadiusM = FloatArray(LILY_PAD_COUNT)
    val padNotchRad = FloatArray(LILY_PAD_COUNT)
    val padHasLotus = BooleanArray(LILY_PAD_COUNT)

    val frogX = FloatArray(FROG_COUNT)
    val frogY = FloatArray(FROG_COUNT)
    val frogZ = FloatArray(FROG_COUNT)
    val frogHeading = FloatArray(FROG_COUNT)
    val frogStartX = FloatArray(FROG_COUNT)
    val frogStartZ = FloatArray(FROG_COUNT)
    val frogTargetX = FloatArray(FROG_COUNT)
    val frogTargetZ = FloatArray(FROG_COUNT)
    val frogHopProgress = FloatArray(FROG_COUNT) { -1f }
    val frogHopCooldown = FloatArray(FROG_COUNT)
    val frogVocalSac01 = FloatArray(FROG_COUNT)
    private val frogHushSec = FloatArray(FROG_COUNT)
    val frogMorphBronze = BooleanArray(FROG_COUNT)

    private var seeded = false
    private var chorusClockSec = 0f

    private val pA = FloatArray(4)
    private val pB = FloatArray(4)
    private val pC = FloatArray(4)
    private val pD = FloatArray(4)
    private val padPath = Path()

    fun seedNearPond(reg: GroveFieldRegistry) {
        val wx = reg.worldExtentX()
        val wz = reg.worldExtentZ()
        val pondCx = wx * 0.26f
        val pondCz = wz * 0.27f

        for (i in 0 until LILY_PAD_COUNT) {
            val ang = (i.toFloat() / LILY_PAD_COUNT) * 2.0f * PI.toFloat() + 0.35f
            val rad = 0.85f + (i % 3) * 0.55f
            var px = (pondCx + cos(ang) * rad).coerceIn(1.2f, wx - 1.2f)
            var pz = (pondCz + sin(ang) * rad).coerceIn(1.2f, wz - 1.2f)
            if (reg.waterDepthAt(px, pz) < 0.04f) {
                px = pondCx + cos(ang) * 0.65f
                pz = pondCz + sin(ang) * 0.65f
            }
            padX[i] = px
            padZ[i] = pz
            padRadiusM[i] = 0.22f + (i % 3) * 0.05f
            padNotchRad[i] = ang + 1.1f
            padHasLotus[i] = (i % 2 == 0)
        }

        for (f in 0 until FROG_COUNT) {
            if (f < 5) {
                val pIdx = f % LILY_PAD_COUNT
                frogX[f] = padX[pIdx]
                frogZ[f] = padZ[pIdx]
            } else {
                val ang = ((f - 5).toFloat() / 5f) * 2.0f * PI.toFloat() + 0.22f
                val shoreR = 2.15f + (f % 2) * 0.42f
                frogX[f] = (pondCx + cos(ang) * shoreR).coerceIn(1.1f, wx - 1.1f)
                frogZ[f] = (pondCz + sin(ang) * shoreR).coerceIn(1.1f, wz - 1.1f)
            }
            val wDepth = reg.waterDepthAt(frogX[f], frogZ[f])
            val surfY = reg.terrainHeightAt(frogX[f], frogZ[f]) + max(0f, wDepth)
            frogY[f] = surfY + 0.02f
            frogHeading[f] = atan2(pondCz - frogZ[f], pondCx - frogX[f])
            frogHopProgress[f] = -1f
            frogHopCooldown[f] = 1.4f + (f * 0.67f)
            frogVocalSac01[f] = 0f
            frogMorphBronze[f] = (f % 3 == 1)
        }
        seeded = true
    }

    fun triggerChorusCallAndLeap(reg: GroveFieldRegistry, frogIndex: Int = -1) {
        if (!seeded) seedNearPond(reg)
        if (frogIndex in 0 until FROG_COUNT) {
            frogVocalSac01[frogIndex] = 1.0f
            initiateFrogLeap(reg, frogIndex)
            GroveSoundSynthesizer.triggerPacificChorusFrogRibbit(0.94f + (frogIndex % 4) * 0.05f)
        } else {
            for (i in 0 until min(3, FROG_COUNT)) {
                val idx = (i * 3) % FROG_COUNT
                frogVocalSac01[idx] = 1.0f
                initiateFrogLeap(reg, idx)
            }
            GroveSoundSynthesizer.triggerPacificChorusFrogRibbit(1.02f)
        }
    }

    private fun initiateFrogLeap(reg: GroveFieldRegistry, f: Int) {
        val wx = reg.worldExtentX()
        val wz = reg.worldExtentZ()
        val pondCx = wx * 0.26f
        val pondCz = wz * 0.27f
        frogStartX[f] = frogX[f]
        frogStartZ[f] = frogZ[f]

        // Alternate hopping onto a nearby lily pad vs. mossy shoreline perch
        val targetPad = (f + (chorusClockSec * 3f).toInt()) % LILY_PAD_COUNT
        val goPad = ((f + targetPad) % 2 == 0) && hypot(padX[targetPad] - frogX[f], padZ[targetPad] - frogZ[f]) < 2.6f
        if (goPad) {
            frogTargetX[f] = padX[targetPad]
            frogTargetZ[f] = padZ[targetPad]
        } else {
            val ang = atan2(frogZ[f] - pondCz, frogX[f] - pondCx) + (if (f % 2 == 0) 0.52f else -0.48f)
            val rad = 1.85f + (f % 3) * 0.38f
            frogTargetX[f] = (pondCx + cos(ang) * rad).coerceIn(1.0f, wx - 1.0f)
            frogTargetZ[f] = (pondCz + sin(ang) * rad).coerceIn(1.0f, wz - 1.0f)
        }
        frogHeading[f] = atan2(frogTargetZ[f] - frogStartZ[f], frogTargetX[f] - frogStartX[f])
        frogHopProgress[f] = 0.0f
    }

    fun stepFrogs(
        reg: GroveFieldRegistry,
        pondWaves: GrovePondWaveformEngine,
        steward: StewardTraversalState,
        isRaining: Boolean,
        sunAboveHorizon: Boolean,
        dt: Float,
    ) {
        if (!seeded) seedNearPond(reg)
        chorusClockSec += dt

        for (f in 0 until FROG_COUNT) {
            if (frogVocalSac01[f] > 0f) {
                frogVocalSac01[f] = (frogVocalSac01[f] - dt * 1.65f).coerceAtLeast(0f)
            }

            if (frogHopProgress[f] >= 0f) {
                val nextP = frogHopProgress[f] + dt * 2.15f
                if (nextP >= 1.0f) {
                    frogX[f] = frogTargetX[f]
                    frogZ[f] = frogTargetZ[f]
                    val wd = reg.waterDepthAt(frogX[f], frogZ[f])
                    frogY[f] = reg.terrainHeightAt(frogX[f], frogZ[f]) + max(0f, wd) + 0.02f
                    frogHopProgress[f] = -1f
                    frogHopCooldown[f] = if (isRaining) 2.2f + (f % 4) * 0.7f else 3.4f + (f % 5) * 0.9f
                    if (wd > 0.03f) {
                        pondWaves.emitWaveImpulse(reg, frogX[f], frogZ[f], 0.022f, ringCount = 3)
                    }
                } else {
                    frogHopProgress[f] = nextP
                    frogX[f] = frogStartX[f] + (frogTargetX[f] - frogStartX[f]) * nextP
                    frogZ[f] = frogStartZ[f] + (frogTargetZ[f] - frogStartZ[f]) * nextP
                    val wd = reg.waterDepthAt(frogX[f], frogZ[f])
                    val baseSurf = reg.terrainHeightAt(frogX[f], frogZ[f]) + max(0f, wd)
                    val arc = 4.0f * nextP * (1.0f - nextP) * 0.34f
                    frogY[f] = baseSurf + 0.02f + arc
                }
            } else {
                frogHopCooldown[f] -= dt
                val stewDist = hypot(steward.x - frogX[f], steward.z - frogZ[f])
                val stewMoving = hypot(steward.vx, steward.vz) > 0.30f
                val tooCloseToSing = stewDist < 5.4f || (stewMoving && stewDist < 7.2f)
                if (tooCloseToSing) {
                    frogHushSec[f] = 3.2f + (f % 4) * 0.65f
                    frogVocalSac01[f] = (frogVocalSac01[f] - dt * 3.8f).coerceAtLeast(0f)
                } else if (frogHushSec[f] > 0f) {
                    frogHushSec[f] = (frogHushSec[f] - dt).coerceAtLeast(0f)
                }
                var predatorNear = false
                for (pIdx in 0 until sharedPredatorCount) {
                    val pd = hypot(sharedPredatorXZ[pIdx * 2] - frogX[f], sharedPredatorXZ[pIdx * 2 + 1] - frogZ[f])
                    if (pd < 2.35f) {
                        predatorNear = true
                        break
                    }
                }
                if ((stewDist < 1.15f && stewMoving) || predatorNear) {
                    frogVocalSac01[f] = if (predatorNear) 0.45f else 0f
                    initiateFrogLeap(reg, f)
                } else if (frogHopCooldown[f] <= 0f) {
                    if (frogHushSec[f] <= 0f && stewDist >= 5.6f && (f + chorusClockSec.toInt()) % 4 == 0) {
                        val chorusActive = !sunAboveHorizon || isRaining
                        if (chorusActive && Math.random() < 0.32) {
                            frogVocalSac01[f] = 1.0f
                            GroveSoundSynthesizer.triggerPacificChorusFrogRibbit(0.90f + Math.random().toFloat() * 0.22f)
                        }
                    }
                    initiateFrogLeap(reg, f)
                } else {
                    val wd = reg.waterDepthAt(frogX[f], frogZ[f])
                    val rippleBob = if (wd > 0.03f) 0.008f * sin(chorusClockSec * 2.8f + f) else 0f
                    frogY[f] = reg.terrainHeightAt(frogX[f], frogZ[f]) + max(0f, wd) + 0.02f + rippleBob
                }
            }
        }
    }

    fun drawLilyPadsAndFrogs3D(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        solar: SolarTraversalTracker,
        simTimeSec: Float,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (!seeded) seedNearPond(reg)
        val sunL = if (solar.sunAboveHorizon) (0.58f + 0.42f * sin(solar.solarElevationRad)).coerceIn(0.45f, 1.05f) else 0.34f
        fillPaint.shader = null
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND

        // 1) Floating Notched Emerald Nymphaea Lily Pads & Ivory-Rose Water Lotus Blossoms
        for (i in 0 until LILY_PAD_COUNT) {
            val wd = reg.waterDepthAt(padX[i], padZ[i])
            val py = reg.terrainHeightAt(padX[i], padZ[i]) + max(0.01f, wd) + 0.008f + 0.005f * sin(simTimeSec * 2.4f + i)
            projector(padX[i], py, padZ[i], pA)
            if (pA[3] <= 0.15f) continue
            if (GroveSceneDepthBuffer.isOccluded(pA[0], pA[1], pA[3], 0.18f)) continue

            val rM = padRadiusM[i]
            padPath.reset()
            var started = false
            val segs = 12
            for (s in 0..segs) {
                val frac = 0.08f + 0.84f * (s.toFloat() / segs.toFloat())
                val ang = padNotchRad[i] + frac * 2.0f * PI.toFloat()
                projector(padX[i] + cos(ang) * rM, py, padZ[i] + sin(ang) * rM, pB)
                if (pB[3] > 0.1f) {
                    if (!started) {
                        padPath.moveTo(pA[0], pA[1])
                        started = true
                    }
                    padPath.lineTo(pB[0], pB[1])
                }
            }
            if (started) {
                padPath.close()
                val padBase = GrovePiTessellationMath.scaleColorRgb(0xFF2E7D47.toInt(), sunL, 238)
                fillPaint.color = StewardLanternLighting.illuminateArgb(padBase, padX[i], py, padZ[i], solar.sunAboveHorizon)
                canvas.drawPath(padPath, fillPaint)
                linePaint.color = GrovePiTessellationMath.scaleColorRgb(0xFF66BB6A.toInt(), sunL, 190)
                linePaint.strokeWidth = max(0.8f, 1.0f * d * pA[2].coerceIn(0.4f, 1.8f))
                canvas.drawPath(padPath, linePaint)

                if (padHasLotus[i]) {
                    val sc = pA[2].coerceIn(0.35f, 2.2f)
                    val petalR = (3.4f * d * sc).coerceIn(1.8f * d, 9.5f * d)
                    fillPaint.color = GrovePiTessellationMath.scaleColorRgb(0xFFF8BBD0.toInt(), sunL * 1.08f, 245)
                    for (k in 0 until 5) {
                        val pa = k * 1.256f + simTimeSec * 0.15f
                        canvas.drawCircle(pA[0] + cos(pa) * petalR * 0.55f, pA[1] - 1.2f * d + sin(pa) * petalR * 0.35f, petalR * 0.52f, fillPaint)
                    }
                    fillPaint.color = 0xFFFFD54F.toInt()
                    canvas.drawCircle(pA[0], pA[1] - 1.4f * d, petalR * 0.34f, fillPaint)
                }
            }
        }

        // 2) 10 Articulated 3D Pacific Chorus Frogs (Z-hinged hindlegs, dark mask stripe, golden vocal sac & bulging eyes)
        for (f in 0 until FROG_COUNT) {
            val fx = frogX[f]
            val fy = frogY[f]
            val fz = frogZ[f]
            projector(fx, fy + 0.035f, fz, pA)
            if (pA[3] <= 0.15f) continue
            if (GroveSceneDepthBuffer.isOccluded(pA[0], pA[1], pA[3], 0.18f)) continue

            val sc = pA[2].coerceIn(0.38f, 2.6f)
            val headAng = frogHeading[f]
            val fwdX = cos(headAng)
            val fwdZ = sin(headAng)
            val rightX = -fwdZ
            val rightZ = fwdX
            val leaping = frogHopProgress[f] >= 0f
            val hopExt = if (leaping) sin(frogHopProgress[f] * PI.toFloat()).coerceIn(0.25f, 1.0f) else 0f
            if (sc >= 0.55f) {
                GroveCc0ArticulatedFaunaMeshes.drawRigidCc0Frog3D(
                    canvas = canvas,
                    fx = fx, fy = fy, fz = fz,
                    headingRad = headAng,
                    hopExtension01 = hopExt,
                    bronzeMorph = frogMorphBronze[f],
                    sunDirX = solar.sunDirX,
                    sunDirY = solar.sunDirY,
                    sunDirZ = solar.sunDirZ,
                    projector = projector,
                    fillPaint = fillPaint,
                    linePaint = linePaint,
                )
                continue
            }

            val baseCoat = if (frogMorphBronze[f]) 0xFF8D7B4A.toInt() else 0xFF4CAF50.toInt()
            val dorsalCol = StewardLanternLighting.illuminateArgb(
                GrovePiTessellationMath.scaleColorRgb(baseCoat, sunL * 1.05f, 255),
                fx, fy + 0.04f, fz, solar.sunAboveHorizon,
            )
            val limbCol = GrovePiTessellationMath.scaleColorRgb(baseCoat, sunL * 0.86f, 255)

            val noseX = fx + fwdX * 0.075f
            val noseY = fy + 0.046f + hopExt * 0.02f
            val noseZ = fz + fwdZ * 0.075f
            val hipX = fx - fwdX * 0.065f
            val hipY = fy + 0.024f
            val hipZ = fz - fwdZ * 0.065f
            projector(noseX, noseY, noseZ, pB)
            projector(hipX, hipY, hipZ, pC)
            if (pB[3] <= 0.1f || pC[3] <= 0.1f) continue

            // Articulated Z-folded or ballistic-extended femur -> knee -> tibiofibula -> webbed foot!
            for (side in intArrayOf(-1, 1)) {
                val kneeOut = if (leaping) 0.045f else 0.085f
                val kneeFwd = if (leaping) -0.085f else 0.015f
                val kx = hipX + fwdX * kneeFwd + rightX * (side * kneeOut)
                val ky = hipY + (if (leaping) -0.01f else 0.028f)
                val kz = hipZ + fwdZ * kneeFwd + rightZ * (side * kneeOut)

                val footBack = if (leaping) -0.175f else -0.035f
                val footOut = if (leaping) 0.055f else 0.072f
                val ankleX = hipX + fwdX * footBack + rightX * (side * footOut)
                val ankleY = if (leaping) (hipY - 0.03f) else (fy + 0.005f)
                val ankleZ = hipZ + fwdZ * footBack + rightZ * (side * footOut)

                projector(kx, ky, kz, pD)
                if (pD[3] > 0.1f) {
                    linePaint.color = limbCol
                    linePaint.strokeWidth = max(1.4f, 2.5f * d * sc)
                    canvas.drawLine(pC[0], pC[1], pD[0], pD[1], linePaint)
                    val kxPx = pD[0]
                    val kyPx = pD[1]
                    projector(ankleX, ankleY, ankleZ, pD)
                    if (pD[3] > 0.1f) {
                        linePaint.strokeWidth = max(1.2f, 2.0f * d * sc)
                        canvas.drawLine(kxPx, kyPx, pD[0], pD[1], linePaint)
                    }
                }

                // Forelimbs
                val handX = fx + fwdX * 0.048f + rightX * (side * 0.058f)
                val handY = if (leaping) (fy + 0.025f) else (fy + 0.004f)
                val handZ = fz + fwdZ * 0.048f + rightZ * (side * 0.058f)
                projector(handX, handY, handZ, pD)
                if (pD[3] > 0.1f) {
                    linePaint.color = limbCol
                    linePaint.strokeWidth = max(1.1f, 1.7f * d * sc)
                    canvas.drawLine(pA[0], pA[1], pD[0], pD[1], linePaint)
                }
            }

            // Sculpted dorsal body capsule
            linePaint.color = dorsalCol
            linePaint.strokeWidth = max(3.2f, 6.2f * d * sc)
            canvas.drawLine(pC[0], pC[1], pB[0], pB[1], linePaint)

            // Signature Pacific Chorus Frog dark loreal eye-mask stripe
            linePaint.color = 0xDD1F2922.toInt()
            linePaint.strokeWidth = max(1.0f, 1.6f * d * sc)
            canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)

            // Inflating translucent golden subgular vocal sac during "kreck-ek" chorus call!
            val sac = frogVocalSac01[f]
            if (sac > 0.06f) {
                val sacPulse = sac * (0.82f + 0.18f * sin(simTimeSec * 48.0f))
                projector(noseX + fwdX * 0.018f, noseY - 0.020f, noseZ + fwdZ * 0.018f, pD)
                if (pD[3] > 0.1f) {
                    val sacR = (3.8f * d * sc * (0.45f + 0.75f * sacPulse)).coerceIn(1.8f * d, 9.5f * d)
                    fillPaint.color = Color.argb(215, 255, 224, 112)
                    canvas.drawCircle(pD[0], pD[1], sacR, fillPaint)
                }
            }

            // Bulging golden-amber amphibian eyes with horizontal pupils
            for (side in intArrayOf(-1, 1)) {
                projector(noseX - fwdX * 0.016f + rightX * (side * 0.032f), noseY + 0.018f, noseZ - fwdZ * 0.016f + rightZ * (side * 0.032f), pD)
                if (pD[3] > 0.1f) {
                    val eyeR = (1.65f * d * sc).coerceIn(1.1f * d, 4.2f * d)
                    fillPaint.color = 0xFFFFD54F.toInt()
                    canvas.drawCircle(pD[0], pD[1], eyeR, fillPaint)
                    fillPaint.color = 0xFF111614.toInt()
                    canvas.drawCircle(pD[0], pD[1], eyeR * 0.52f, fillPaint)
                }
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }
}

/**
 * 3D Wind-Advected Helical Falling Leaves & Phyllotactic Golden-Spiral Canopy Leaf Dispersion:
 * - Renders airy golden-angle (`137.508 deg`) sub-twig leaf-spray dispersion around outer canopy shoots
 *   so maple, alder, cedar, fir, and pine branches display natural dappled botanical leaf separation.
 * - Simulates 96 wind-blown 3D tumbling leaves detaching from deciduous & conifer crowns, accelerating
 *   shedding and horizontal drift during gusts & storms, fluttering helically onto ground and water!
 */
class SanctuaryWindFallingLeafSystem {
    companion object {
        const val MAX_FALLING_LEAVES: Int = 96
        private const val GOLDEN_ANGLE: Float = 2.3999631f
    }

    internal val lx = FloatArray(MAX_FALLING_LEAVES)
    internal val ly = FloatArray(MAX_FALLING_LEAVES)
    internal val lz = FloatArray(MAX_FALLING_LEAVES)
    internal val lvx = FloatArray(MAX_FALLING_LEAVES)
    internal val lvy = FloatArray(MAX_FALLING_LEAVES)
    internal val lvz = FloatArray(MAX_FALLING_LEAVES)
    internal val lPhase = FloatArray(MAX_FALLING_LEAVES)
    internal val lRoll = FloatArray(MAX_FALLING_LEAVES)
    internal val lColor = IntArray(MAX_FALLING_LEAVES)
    private val lKind = IntArray(MAX_FALLING_LEAVES) // 0=Nine-lobe Maple, 1=Serrated Alder, 2=Cedar/Pine spray
    private val lGroundRestSec = FloatArray(MAX_FALLING_LEAVES)
    private var seeded = false

    private val windSample = FloatArray(3)
    private val gustOut = FloatArray(2)
    private val waterVelOut = FloatArray(2)
    private val pLeaf = FloatArray(4)
    private val pTwig = FloatArray(4)
    private val leafPoly = Path()

    private fun pickCanopyLeafColor(season: GroveSeason, kind: Int, seedIdx: Int): Int {
        return when (kind) {
            0 -> when (season) {
                GroveSeason.AUTUMN_ABSCISSION -> when (seedIdx % 4) {
                    0 -> 0xFFE65100.toInt()
                    1 -> 0xFFD84315.toInt()
                    2 -> 0xFFF9A825.toInt()
                    else -> 0xFFC62828.toInt()
                }
                GroveSeason.SPRING_BUDBREAK -> 0xFF8BC34A.toInt()
                GroveSeason.SUMMER_CANOPY -> 0xFF689F38.toInt()
                GroveSeason.WINTER_DORMANCY -> 0xFF8D6E63.toInt()
            }
            1 -> when (season) {
                GroveSeason.AUTUMN_ABSCISSION -> if (seedIdx % 2 == 0) 0xFFFBBC04.toInt() else 0xFFD4AC3D.toInt()
                GroveSeason.WINTER_DORMANCY -> 0xFFA1887F.toInt()
                else -> 0xFF81C784.toInt()
            }
            else -> if (seedIdx % 2 == 0) 0xFF388E3C.toInt() else 0xFF2E7D5B.toInt()
        }
    }

    private fun respawnLeafFromTrees(
        idx: Int,
        reg: GroveFieldRegistry,
        trees: List<TreeEntity>,
        season: GroveSeason,
        scatterHeightRandom: Boolean,
    ) {
        val wx = reg.worldExtentX()
        val wz = reg.worldExtentZ()
        if (trees.isNotEmpty()) {
            // Prefer deciduous Vine Maple & Red Alder crowns (75%) plus wind-stripped conifer sprays (25%)
            val tIdx = (idx * 7 + (lPhase[idx] * 13f).toInt().coerceAtLeast(0)) % trees.size
            val chosen = trees[tIdx]
            val spId = chosen.genome.speciesId
            val kind = when {
                spId.contains("circinatum") -> 0
                spId.contains("rubra") -> 1
                idx % 4 != 0 -> 0
                else -> 2
            }
            val ang = idx * GOLDEN_ANGLE + lPhase[idx]
            val rad = (0.55f + (idx % 5) * 0.34f) * chosen.maturityScale
            lx[idx] = (chosen.baseX + cos(ang) * rad).coerceIn(0.6f, wx - 0.6f)
            lz[idx] = (chosen.baseZ + sin(ang) * rad).coerceIn(0.6f, wz - 0.6f)
            val groundY = reg.terrainHeightAt(lx[idx], lz[idx])
            val crownTop = groundY + chosen.genome.baseTrunkLengthM * chosen.maturityScale * 1.35f
            ly[idx] = if (scatterHeightRandom) {
                groundY + 0.35f + ((idx % 12) / 12f) * (crownTop - groundY)
            } else {
                crownTop * (0.76f + 0.22f * ((idx % 5) / 4f))
            }
            lKind[idx] = kind
            lColor[idx] = pickCanopyLeafColor(season, kind, idx)
        } else {
            lx[idx] = 2.0f + (idx % 12) * 1.3f
            lz[idx] = 2.0f + (idx / 12) * 1.8f
            ly[idx] = reg.terrainHeightAt(lx[idx], lz[idx]) + 2.8f
            lKind[idx] = idx % 2
            lColor[idx] = pickCanopyLeafColor(season, lKind[idx], idx)
        }
        lvx[idx] = 0f
        lvy[idx] = -0.36f - (idx % 4) * 0.07f
        lvz[idx] = 0f
        lGroundRestSec[idx] = 0f
    }

    fun burstLeavesNear(x: Float, y: Float, z: Float, season: GroveSeason) {
        for (k in 0 until 14) {
            val idx = (k * 6) % MAX_FALLING_LEAVES
            val ang = k * GOLDEN_ANGLE
            lx[idx] = x + cos(ang) * 0.38f
            ly[idx] = y + 0.45f + (k % 3) * 0.22f
            lz[idx] = z + sin(ang) * 0.38f
            lvx[idx] = cos(ang) * 1.25f
            lvy[idx] = 0.55f + (k % 3) * 0.25f
            lvz[idx] = sin(ang) * 1.25f
            lGroundRestSec[idx] = 0f
            lColor[idx] = pickCanopyLeafColor(season, idx % 2, idx)
        }
    }

    fun stepFallingLeaves(
        sim: SanctuaryGroveSimulation,
        dt: Float,
    ) {
        val reg = sim.fieldRegistry
        val season = sim.microEcology.currentSeason
        val trees = sim.treeEntities
        if (!seeded) {
            for (i in 0 until MAX_FALLING_LEAVES) {
                lPhase[i] = i * 0.73f
                lRoll[i] = i * 0.41f
                respawnLeafFromTrees(i, reg, trees, season, scatterHeightRandom = true)
            }
            seeded = true
        }

        val wxMax = reg.worldExtentX() - 0.35f
        val wzMax = reg.worldExtentZ() - 0.35f
        val storm01 = GroveStormWindAndRainEngine.stormIntensity01
        val simTime = sim.solver.simTimeSec

        // Active leaf budget adapts naturally to season & wind intensity (rich year-round wind shedding!)
        val activeBudget = when {
            storm01 > 0.45f -> MAX_FALLING_LEAVES
            season == GroveSeason.AUTUMN_ABSCISSION -> MAX_FALLING_LEAVES
            season == GroveSeason.SPRING_BUDBREAK -> 64
            season == GroveSeason.SUMMER_CANOPY -> 56
            else -> 44
        }

        for (i in 0 until activeBudget) {
            lPhase[i] += dt * (2.6f + storm01 * 3.4f + (i % 3) * 0.45f)
            lRoll[i] += dt * (3.2f + storm01 * 5.2f)

            val wd = reg.waterDepthAt(lx[i], lz[i])
            val surfY = reg.terrainHeightAt(lx[i], lz[i]) + max(0f, wd)

            if (ly[i] <= surfY + 0.025f) {
                ly[i] = surfY + 0.018f
                GroveStormWindAndRainEngine.sampleGustVectorAt(reg, lx[i], ly[i] + 0.2f, lz[i], simTime, gustOut)
                val gustMag = hypot(gustOut[0], gustOut[1])
                // Strong wind gusts lift fallen leaves back into swirling ground eddies!
                if (gustMag > 1.85f && (i + simTime.toInt()) % 5 == 0) {
                    ly[i] += 0.16f
                    lvx[i] = gustOut[0] * 0.55f
                    lvy[i] = 0.42f + storm01 * 0.45f
                    lvz[i] = gustOut[1] * 0.55f
                    lGroundRestSec[i] = 0f
                } else {
                    if (wd > 0.03f) {
                        // Advect floating leaves along shallow-water flow velocity + gentle surface wind shear
                        reg.waterVelocityAt(lx[i], lz[i], waterVelOut)
                        lx[i] = (lx[i] + (waterVelOut[0] * 0.78f + gustOut[0] * 0.14f) * dt).coerceIn(0.35f, wxMax)
                        lz[i] = (lz[i] + (waterVelOut[1] * 0.78f + gustOut[1] * 0.14f) * dt).coerceIn(0.35f, wzMax)
                    }
                    lGroundRestSec[i] += dt * (0.55f + storm01 * 0.85f)
                    if (lGroundRestSec[i] >= 3.6f) {
                        respawnLeafFromTrees(i, reg, trees, season, scatterHeightRandom = false)
                    }
                }
                continue
            }

            sim.solver.sampleVelocityWorld(lx[i], ly[i], lz[i], windSample)
            GroveStormWindAndRainEngine.sampleGustVectorAt(reg, lx[i], ly[i], lz[i], simTime, gustOut)

            // Helical aerodynamic autorotation flutter + 3D wind advection
            val flutterR = 0.58f + 0.35f * storm01
            val flX = cos(lPhase[i]) * flutterR
            val flZ = sin(lPhase[i] * 1.18f) * flutterR
            val targetVx = windSample[0] * 1.35f + gustOut[0] * 0.68f + flX
            val targetVz = windSample[2] * 1.35f + gustOut[1] * 0.68f + flZ
            val terminalSink = -0.44f - 0.14f * (i % 3) + 0.16f * sin(lPhase[i] * 1.7f) + windSample[1] * 0.35f

            lvx[i] += (targetVx - lvx[i]) * min(1f, dt * 4.8f)
            lvz[i] += (targetVz - lvz[i]) * min(1f, dt * 4.8f)
            lvy[i] += (terminalSink - lvy[i]) * min(1f, dt * 3.6f)

            lx[i] += lvx[i] * dt
            ly[i] += lvy[i] * dt
            lz[i] += lvz[i] * dt

            // Wrap windward-to-leeward across sector boundaries during strong wind so leaves stream endlessly!
            if (lx[i] < 0.35f) lx[i] = wxMax - 0.15f
            if (lx[i] > wxMax) lx[i] = 0.50f
            if (lz[i] < 0.35f) lz[i] = wzMax - 0.15f
            if (lz[i] > wzMax) lz[i] = 0.50f
        }
    }

    fun drawPhyllotacticCanopyDispersionAndFallingLeaves(
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val solar = sim.solarTracker
        val season = sim.microEcology.currentSeason
        val simTime = sim.solver.simTimeSec
        val sunL = if (solar.sunAboveHorizon) (0.60f + 0.40f * sin(solar.solarElevationRad)).coerceIn(0.45f, 1.08f) else 0.32f
        val storm01 = GroveStormWindAndRainEngine.stormIntensity01
        fillPaint.shader = null
        linePaint.style = Paint.Style.STROKE

        // 1) Phyllotactic Golden-Spiral Sub-Twig Foliage Dispersion around outer depth >= 3 canopy shoots!
        if (season != GroveSeason.WINTER_DORMANCY) {
            for (te in sim.treeEntities) {
                val rhp = sim.resolutionHierarchy.resolutionForTree(te.entityIndex)
                if ((rhp?.textureMip ?: 1) > 2) continue
                if (te.genome.speciesId == "carnegiea_saguaro") continue
                val isMapleDisp = te.genome.speciesId.startsWith("acer_")
                val isAiryTreeDisp = isMapleDisp || te.genome.speciesId.isNotEmpty()
                val segs = te.currentPhysicalState.canopySegments
                val stride = if (isAiryTreeDisp) (if (segs.size > 90) 6 else 5) else 3
                for (sIdx in segs.indices step stride) {
                    val seg = segs[sIdx]
                    if (seg.depth < 3 || seg.leafClusterRadius <= 0.04f) continue
                    GroveStormWindAndRainEngine.sampleGustVectorAt(sim.fieldRegistry, seg.x1, seg.y1, seg.z1, simTime, gustOut)
                    val flutter = 0.045f + 0.11f * storm01
                    val puffMax = if (isAiryTreeDisp) 0 else 1
                    for (p in 0..puffMax) {
                        val phi = (sIdx * 3 + p) * GOLDEN_ANGLE
                        val dispR = seg.leafClusterRadius * (0.58f + 0.32f * p)
                        val px = seg.x1 + cos(phi) * dispR + gustOut[0] * 0.045f + sin(simTime * 3.8f + phi) * flutter
                        val py = seg.y1 + ((p - 1) * 0.35f) * dispR + cos(simTime * 3.1f + phi) * flutter * 0.5f
                        val pz = seg.z1 + sin(phi) * dispR + gustOut[1] * 0.045f
                        projector(px, py, pz, pTwig)
                        if (pTwig[3] <= 0.2f) continue
                        if (GroveSceneDepthBuffer.isOccluded(pTwig[0], pTwig[1], pTwig[3], 0.22f)) continue

                        val sc = pTwig[2].coerceIn(0.03f, 18.0f)
                        val leafPx = (2.5f * d * sc).coerceIn(1.1f * d, 14.0f * d)
                        val shade = sunL * (0.86f + 0.22f * ((p + sIdx) % 3) / 2f)
                        fillPaint.color = StewardLanternLighting.illuminateArgb(
                            GrovePiTessellationMath.scaleColorRgb(seg.tintArgb, shade, 215),
                            px, py, pz, solar.sunAboveHorizon,
                        )
                        val tilt = phi + gustOut[0] * 0.35f
                        val dx = cos(tilt) * leafPx
                        val dy = sin(tilt) * leafPx * 0.65f
                        val wdx = -sin(tilt) * leafPx * 0.30f
                        val wdy = cos(tilt) * leafPx * 0.22f
                        leafPoly.reset()
                        leafPoly.moveTo(pTwig[0] - dx, pTwig[1] - dy)
                        leafPoly.lineTo(pTwig[0] + wdx, pTwig[1] + wdy)
                        leafPoly.lineTo(pTwig[0] + dx, pTwig[1] + dy)
                        leafPoly.lineTo(pTwig[0] - wdx, pTwig[1] - wdy)
                        leafPoly.close()
                        canvas.drawPath(leafPoly, fillPaint)
                        if (sc > 0.85f) {
                            linePaint.color = GrovePiTessellationMath.scaleColorRgb(seg.tintArgb, shade * 1.24f, 175)
                            linePaint.strokeWidth = max(0.6f, 0.75f * d)
                            canvas.drawLine(pTwig[0] - dx, pTwig[1] - dy, pTwig[0] + dx, pTwig[1] + dy, linePaint)
                        }
                    }
                }
            }
        }

        // 2) 96 3D Tumbling Wind-Blown Falling Leaves (lobed maple stars, serrated alder blades & conifer needles)
        if (!seeded) return
        val activeBudget = when {
            storm01 > 0.45f || season == GroveSeason.AUTUMN_ABSCISSION -> MAX_FALLING_LEAVES
            season == GroveSeason.SPRING_BUDBREAK -> 64
            season == GroveSeason.SUMMER_CANOPY -> 56
            else -> 44
        }

        for (i in 0 until activeBudget) {
            projector(lx[i], ly[i], lz[i], pLeaf)
            if (pLeaf[3] <= 0.15f) continue
            if (GroveSceneDepthBuffer.isOccluded(pLeaf[0], pLeaf[1], pLeaf[3], 0.18f)) continue

            val sc = pLeaf[2].coerceIn(0.35f, 2.4f)
            val rPx = (3.4f * d * sc).coerceIn(1.6f * d, 8.2f * d)
            val rollCos = cos(lRoll[i]).coerceIn(-1f, 1f)
            val aspect = (0.32f + 0.68f * abs(rollCos))
            val litCol = StewardLanternLighting.illuminateArgb(
                GrovePiTessellationMath.scaleColorRgb(lColor[i], sunL * (0.85f + 0.20f * abs(rollCos)), 238),
                lx[i], ly[i], lz[i], solar.sunAboveHorizon,
            )
            fillPaint.color = litCol

            val cx = pLeaf[0]
            val cy = pLeaf[1]
            val yaw = lPhase[i] * 0.85f
            if (lKind[i] == 0) {
                // 5-Pointed Palmate Maple Leaf silhouette tumbling in 3D
                leafPoly.reset()
                for (v in 0 until 10) {
                    val a = yaw + v * (PI.toFloat() / 5f)
                    val rad = if (v % 2 == 0) rPx else rPx * 0.35f
                    val vx = cx + cos(a) * rad
                    val vy = cy + sin(a) * rad * aspect
                    if (v == 0) leafPoly.moveTo(vx, vy) else leafPoly.lineTo(vx, vy)
                }
                leafPoly.close()
                canvas.drawPath(leafPoly, fillPaint)
            } else {
                // Serrated elliptic Alder leaf / cedar spray (slender lanceolate profile)
                val ux = cos(yaw) * rPx
                val uy = sin(yaw) * rPx * aspect
                val nx = -sin(yaw) * rPx * 0.28f * aspect
                val ny = cos(yaw) * rPx * 0.28f
                leafPoly.reset()
                leafPoly.moveTo(cx + ux, cy + uy)
                leafPoly.lineTo(cx + nx, cy + ny)
                leafPoly.lineTo(cx - ux, cy - uy)
                leafPoly.lineTo(cx - nx, cy - ny)
                leafPoly.close()
                canvas.drawPath(leafPoly, fillPaint)
            }
        }
    }
}

/**
 * Direct Sanctuary Animal, Frog, Object & Library Tap-to-Interact Director + Enhanced 3D Micro-Details:
 * Lets the Steward tap any wildlife animal, Pacific Chorus Frog, Sanctuary artifact, Central Hearth Brazier,
 * Axiom Stele, or the Stone Grove Library to trigger physical/acoustic/visual interactions and rich 3D detail!
 */
object SanctuaryInteractiveWorldDirector {
    @Volatile var lastStewardX: Float = 10.0f
    @Volatile var lastStewardZ: Float = 10.0f

    private var auraWorldX: Float = 0f
    private var auraWorldY: Float = 0f
    private var auraWorldZ: Float = 0f
    private var auraLabel: String = ""
    private var auraColorArgb: Int = SenviaUiChrome.ACCENT_GOLD
    private var auraUntilSimSec: Float = -10f

    private val p0 = FloatArray(4)
    private val p1 = FloatArray(4)
    private val p2 = FloatArray(4)

    fun updateStewardPosition(steward: StewardTraversalState) {
        lastStewardX = steward.x
        lastStewardZ = steward.z
    }

    fun handleWorldTapInteraction(
        context: Context,
        sim: SanctuaryGroveSimulation,
        tapWx: Float,
        tapWz: Float,
    ): String? {
        val reg = sim.fieldRegistry
        val nowSim = sim.solver.simTimeSec

        // 0) Check The Origin (0·1·φ·π) NW Moss Glade & 3D Cyan Dodecagram {12/5} Resonance Lattice
        val originMsg = GroveOriginAndDodecagramSanctuary.handleWorldTapInteraction(context, sim, tapWx, tapWz)
        if (originMsg != null) {
            auraWorldX = GroveOriginAndDodecagramSanctuary.lastTapAuraX
            auraWorldY = GroveOriginAndDodecagramSanctuary.lastTapAuraY
            auraWorldZ = GroveOriginAndDodecagramSanctuary.lastTapAuraZ
            auraLabel = GroveOriginAndDodecagramSanctuary.lastTapAuraLabel
            auraColorArgb = GroveOriginAndDodecagramSanctuary.lastTapAuraColorArgb
            auraUntilSimSec = nowSim + 3.8f
            return originMsg
        }

        // 1) Check Articulated Grove Animals (`sim.animalGraphs`)
        var bestAnimal: AnimalStructuralGraph? = null
        var bestAnimalDist = 1.95f
        val activeBiome = SenviaNoaaBiomeAndWorldManager.activeBiome
        for (ag in sim.animalGraphs) {
            if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(ag, activeBiome)) continue
            val dist = hypot(ag.rootX - tapWx, ag.rootZ - tapWz)
            if (dist < bestAnimalDist) {
                bestAnimalDist = dist
                bestAnimal = ag
            }
        }
        if (bestAnimal != null) {
            val ag = bestAnimal
            // Turn gently toward Steward & emit species-authentic call + kinship aura!
            val toSteward = atan2(sim.steward.z - ag.rootZ, sim.steward.x - ag.rootX)
            ag.headingRad += ((toSteward - ag.headingRad) * 0.35f).coerceIn(-0.65f, 0.65f)
            val spId = ag.species.speciesId
            when {
                ag.species.hasAerodynamicWings -> GroveSoundSynthesizer.triggerWoodlandBirdChirp(if (spId.contains("corvus")) 1 else 0)
                spId.contains("eunectes") || spId.contains("thamnophis") -> GroveSoundSynthesizer.triggerDodecagramTone(2, 0.55f)
                else -> GroveSoundSynthesizer.triggerDodecagramTone(7, 0.72f)
            }
            sim.windFallingLeaves.burstLeavesNear(ag.rootX, ag.rootY + 0.5f, ag.rootZ, sim.microEcology.currentSeason)
            auraWorldX = ag.rootX
            auraWorldY = ag.rootY + 0.12f
            auraWorldZ = ag.rootZ
            auraLabel = "✦ ${ag.displayName}"
            auraColorArgb = 0xFF69F0AE.toInt()
            auraUntilSimSec = nowSim + 3.6f

            val reaction = when {
                spId.contains("odocoileus") -> "bows antlers gently & nibbles wild clover"
                spId.contains("vulpes") -> "perks ears, plumes rufous tail & chirrs curiously"
                spId.contains("sylvilagus") -> "twitches nose & hops in a friendly clover circle"
                spId.contains("eunectes") -> "coils smoothly in a calm sinusoidal S-curve & flicksinfrared tongue"
                spId.contains("thamnophis") -> "glides through the dewy sedge grass with golden stripe shimmer"
                spId.contains("ardea") -> "rustles slate-blue crest plumes & sounds a reed-marsh greeting"
                spId.contains("geococcyx") -> "flashes its shaggy crest, cocks its white-tipped tail, and sprints off — 'Meep-meep!'"
                spId.contains("corvus") -> "ruffles iridescent throat hackles & answers with a resonant kronk"
                else -> "acknowledges the Steward calmly"
            }
            val msg = "${ag.displayName} $reaction (${ag.bones.size} bones • ${ag.actuators.size} muscles)"
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            return msg
        }

        // 2) Check Pacific Chorus Frogs around the Reflecting Pond (`sim.pondFrogSystem`)
        val frogs = sim.pondFrogSystem
        var bestFrog = -1
        var bestFrogDist = 1.50f
        for (f in 0 until SanctuaryPondFrogSystem.FROG_COUNT) {
            val dFrog = hypot(frogs.frogX[f] - tapWx, frogs.frogZ[f] - tapWz)
            if (dFrog < bestFrogDist) {
                bestFrogDist = dFrog
                bestFrog = f
            }
        }
        if (bestFrog >= 0) {
            frogs.triggerChorusCallAndLeap(reg, bestFrog)
            auraWorldX = frogs.frogX[bestFrog]
            auraWorldY = frogs.frogY[bestFrog] + 0.05f
            auraWorldZ = frogs.frogZ[bestFrog]
            auraLabel = "🐸 Kreck-ek!"
            auraColorArgb = 0xFFFFD54F.toInt()
            auraUntilSimSec = nowSim + 2.8f
            val morph = if (frogs.frogMorphBronze[bestFrog]) "Bronze" else "Emerald"
            val msg = "🐸 Pacific Chorus Frog ($morph morph) inflates golden vocal sac — 'Kreck-ek!' — and leaps!"
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            return msg
        }

        // 2b) Check Sanctuary Lumina Wisps (`sim.entities`) for tight direct tap communion (never steals walk taps)
        var bestWisp: KeystoneEntityState? = null
        var bestWispDist = 0.55f
        for (e in sim.entities) {
            val dWisp = hypot(e.x - tapWx, e.z - tapWz)
            if (dWisp < bestWispDist) {
                bestWispDist = dWisp
                bestWisp = e
            }
        }
        if (bestWisp != null) {
            val e = bestWisp
            e.swirlFlourishSec = 2.6f
            e.stewardBond01 = 1.0f
            e.chimeCooldownSec = 3.2f
            GroveSoundSynthesizer.triggerKoshiBell(e.dodecagramTone % 4)
            sim.floraAndCollisions.spawnContactBurst(
                ContactEffectKind.CLOVER_PETAL_MOTE,
                e.x, e.renderY, e.z,
                5, e.accentArgb,
            )
            auraWorldX = e.x
            auraWorldY = e.renderY - 0.35f
            auraWorldZ = e.z
            auraLabel = "✦ ${e.name} • ${e.wispRoleTitle}"
            auraColorArgb = e.accentArgb
            auraUntilSimSec = nowSim + 3.8f
            val msg = "✦ ${e.name} (${e.wispRoleTitle}) — Bioluminescent Sanctuary wisp! Stand calmly or light your lantern to invite an undulating orbital dance."
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            return msg
        }

        // 3) Check Kyoto Bamboo Teahouse (`sim.kyotoTeahouse`) with live Physical Object Schema tea status
        val tea = sim.kyotoTeahouse
        if (tea.presentInSector && hypot(tea.centerX - tapWx, tea.centerZ - tapWz) <= 2.35f) {
            val teaMsg = tea.toggleStewardTeaSession(sim)
            val liveTeaSummary = SenviaWorldObjectRegistry.teaHotStatusSummary()
            auraWorldX = tea.centerX
            auraWorldY = tea.baseGroundY + tea.engawaFloorRiseM + 0.12f
            auraWorldZ = tea.centerZ
            auraLabel = if (sim.steward.isSittingForTea) liveTeaSummary else "🍵 Refreshed"
            auraColorArgb = 0xFF69F0AE.toInt()
            auraUntilSimSec = nowSim + 4.5f
            val fullMsg = "$teaMsg\n$liveTeaSummary"
            Toast.makeText(context, fullMsg, Toast.LENGTH_SHORT).show()
            return fullMsg
        }

        // 4) Check Stone Grove Library (`sim.stoneGroveLibrary`)
        val lib = sim.stoneGroveLibrary
        if (lib.presentInSector && hypot(lib.centerX - tapWx, lib.centerZ - tapWz) <= 3.65f) {
            GroveSoundSynthesizer.triggerDodecagramTone(11, 0.90f)
            auraWorldX = lib.centerX
            auraWorldY = lib.baseGroundY + 0.48f
            auraWorldZ = lib.centerZ + 1.8f
            auraLabel = "🏛 Grove Library Interior Open"
            auraColorArgb = SenviaUiChrome.ACCENT_GOLD
            auraUntilSimSec = nowSim + 4.5f
            val stewardAtDoor = lib.isStewardAtEntrance(sim.steward)
            if (stewardAtDoor) {
                runCatching {
                    val intent = Intent(context, SenviaGroveActivity::class.java)
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                }
                val msg = "🏛 Entering Sanctuary Stone Grove Library — Opening 9-Volume First-Principles Encyclopedia!"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                return msg
            } else {
                val msg = "🏛 Walking to Stone Grove Library Reading Hall (Cutaway interior reveals 42 Codices & Lectern; tap again at portal to open Encyclopedia)"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                return msg
            }
        }

        // 4) Check Central Sanctuary Hearth Brazier (requires Steward proximity <= 2.9m so you never extinguish it from across the area!)
        val sanct = sim.sanctuaryArchitecture
        if (hypot(sanct.centerX - tapWx, sanct.centerZ - tapWz) <= 1.35f) {
            val stewDistHearth = hypot(sim.steward.x - sanct.centerX, sim.steward.z - sanct.centerZ)
            if (stewDistHearth > 2.95f) {
                sim.steward.targetX = sanct.centerX
                sim.steward.targetZ = sanct.centerZ + 1.45f
                sim.steward.hasTapTarget = true
                Toast.makeText(context, "🚶 Walking closer to Pavilion Hearth (${stewDistHearth.roundToInt()}m)…", Toast.LENGTH_SHORT).show()
                return "Walking closer to Pavilion Hearth"
            }
            val hearthWet = sim.isPositionInWaterFeature(sim.fieldRegistry, sanct.centerX, sanct.centerZ, sanct.baseGroundY + 0.36f)
            if (hearthWet && !sim.sanctuaryCandleLit) {
                auraWorldX = sanct.centerX; auraWorldY = sanct.baseGroundY + 0.42f; auraWorldZ = sanct.centerZ
                auraLabel = ""
                auraColorArgb = 0xFF38BDF8.toInt()
                auraUntilSimSec = nowSim + 3.0f
                val msg = "💧 Hearth is in a water feature — water extinguishes the flame."
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                return msg
            }
            sim.sanctuaryCandleLit = !sim.sanctuaryCandleLit
            GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.88f)
            auraWorldX = sanct.centerX
            auraWorldY = sanct.baseGroundY + 0.42f
            auraWorldZ = sanct.centerZ
            val litNow = sim.effectiveHearthBrazierLit
            auraLabel = ""
            auraColorArgb = 0xFFFFB74D.toInt()
            auraUntilSimSec = nowSim + 3.4f
            val msg = if (litNow) {
                "🔥 Ignited Central Sanctuary Hearth Brazier!"
            } else {
                "🌙 Banked Sanctuary Hearth to quiet starlight observation mode"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            return msg
        }

        // 4B) Direct 3D tap pickup for Steward's Brass Lantern pedestal in Sector (0,0) (requires Steward <= 3.1m)
        if (!SanctuaryStewardshipQuestEngine.hasBrassLantern &&
            SenviaNoaaBiomeAndWorldManager.sectorX == 0 && SenviaNoaaBiomeAndWorldManager.sectorZ == 0
        ) {
            val (lx, lz) = SanctuaryStewardshipQuestEngine.lanternPickupXZ(sim.fieldRegistry.worldExtentX(), sim.fieldRegistry.worldExtentZ())
            if (hypot(lx - tapWx, lz - tapWz) <= 1.65f) {
                val stewDistL = hypot(sim.steward.x - lx, sim.steward.z - lz)
                if (stewDistL > 3.10f) {
                    sim.steward.targetX = lx; sim.steward.targetZ = lz; sim.steward.hasTapTarget = true
                    Toast.makeText(context, "🚶 Walking to Brass Lantern (${stewDistL.roundToInt()}m)…", Toast.LENGTH_SHORT).show()
                    return "Walking to Brass Lantern"
                }
                SanctuaryStewardshipQuestEngine.hasBrassLantern = true
                StewardLanternLighting.refillFuel(1.0f)
                sim.steward.lanternLit = true
                StewardLanternLighting.stepFuelAndSyncState(sim.steward, hasEquippedLantern = true, dtSec = 0f, simTimeSec = sim.solver.simTimeSec)
                GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.58f)
                auraWorldX = lx
                auraWorldY = sim.fieldRegistry.terrainHeightAt(lx, lz) + 0.45f
                auraWorldZ = lz
                auraUntilSimSec = nowSim + 3.4f
                auraLabel = ""
                auraColorArgb = 0xFFFDE047.toInt()
                return "🏮 Picked up & lit Steward's Brass Lantern (wide 15m soft amber beam)!"
            }
        }

        // 4C) Clear & Collect Stones/Boulders or Trees obstructing the path when Steward is within 3.4m!
        val boulders = sim.volumetricCycle.basaltBoulders
        for (bi in boulders.indices) {
            val rk = boulders[bi]
            val tapD = hypot(rk.x - tapWx, rk.z - tapWz)
            if (tapD <= max(1.15f, rk.radiusX + 0.45f)) {
                val stewD = hypot(sim.steward.x - rk.x, sim.steward.z - rk.z)
                if (stewD <= 3.50f) {
                    val gainedStone = if (rk.radiusX >= 0.90f) 2 else 1
                    SanctuaryStewardshipQuestEngine.carriedCutStones += gainedStone
                    SanctuaryStewardshipQuestEngine.saveState(context)
                    sim.floraAndCollisions.spawnContactBurst(
                        ContactEffectKind.IMPACT_DUST_PUFF,
                        rk.x, sim.fieldRegistry.terrainHeightAt(rk.x, rk.z) + 0.25f, rk.z,
                        8, 0xFF94A3B8.toInt(),
                    )
                    GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.68f)
                    auraWorldX = rk.x; auraWorldY = sim.fieldRegistry.terrainHeightAt(rk.x, rk.z) + 0.2f; auraWorldZ = rk.z
                    auraLabel = ""; auraColorArgb = 0xFF94A3B8.toInt(); auraUntilSimSec = nowSim + 2.2f
                    boulders.removeAt(bi)
                    val msg = "⛏ Cleared path boulder — collected +$gainedStone Stone (Total: ${SanctuaryStewardshipQuestEngine.carriedCutStones})"
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    return msg
                } else {
                    sim.steward.targetX = rk.x; sim.steward.targetZ = rk.z; sim.steward.hasTapTarget = true
                    Toast.makeText(context, "🚶 Walk closer to clear & collect stone (${stewD.roundToInt()}m)…", Toast.LENGTH_SHORT).show()
                    return "Walking to path stone"
                }
            }
        }
        val treesList = sim.treeEntities
        for (ti in treesList.indices) {
            val tr = treesList[ti]
            val tapD = hypot(tr.baseX - tapWx, tr.baseZ - tapWz)
            if (tapD <= 1.20f) {
                val stewD = hypot(sim.steward.x - tr.baseX, sim.steward.z - tr.baseZ)
                if (stewD <= 3.40f && treesList.size > 4) {
                    val gainedWood = if (tr.maturityScale >= 0.85f) 2 else 1
                    SanctuaryStewardshipQuestEngine.carriedWoodLogs += gainedWood
                    SanctuaryStewardshipQuestEngine.saveState(context)
                    sim.floraAndCollisions.spawnContactBurst(
                        ContactEffectKind.BUSH_LEAF_RUSTLE,
                        tr.baseX, sim.fieldRegistry.terrainHeightAt(tr.baseX, tr.baseZ) + 0.8f, tr.baseZ,
                        10, 0xFF84CC16.toInt(),
                    )
                    GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.62f)
                    auraWorldX = tr.baseX; auraWorldY = sim.fieldRegistry.terrainHeightAt(tr.baseX, tr.baseZ) + 0.2f; auraWorldZ = tr.baseZ
                    auraLabel = ""; auraColorArgb = 0xFF84CC16.toInt(); auraUntilSimSec = nowSim + 2.2f
                    treesList.removeAt(ti)
                    val msg = "🪓 Cleared path tree — collected +$gainedWood Wood (Total: ${SanctuaryStewardshipQuestEngine.carriedWoodLogs} logs)"
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    return msg
                }
            }
        }

        // 5) Check Sanctuary Artifacts (requires Steward within 2.95m!)
        for (art in sim.sanctuaryArtifacts) {
            if (hypot(art.x - tapWx, art.z - tapWz) <= 1.45f) {
                val stewD = hypot(sim.steward.x - art.x, sim.steward.z - art.z)
                if (stewD > 2.95f) {
                    sim.steward.targetX = art.x; sim.steward.targetZ = art.z; sim.steward.hasTapTarget = true
                    Toast.makeText(context, "🚶 Walking closer to ${art.title} (${stewD.roundToInt()}m)…", Toast.LENGTH_SHORT).show()
                    return "Walking to ${art.title}"
                }
                auraWorldX = art.x
                auraWorldY = art.y + 0.15f
                auraWorldZ = art.z
                auraUntilSimSec = nowSim + 3.2f
                val msg = when {
                    !SanctuaryStewardshipQuestEngine.hasBrassLantern && (art.id == "sanctuary_candle_lantern" || art.isLit) -> {
                        SanctuaryStewardshipQuestEngine.hasBrassLantern = true
                        StewardLanternLighting.refillFuel(1.0f)
                        sim.steward.lanternLit = true
                        StewardLanternLighting.stepFuelAndSyncState(sim.steward, hasEquippedLantern = true, dtSec = 0f, simTimeSec = sim.solver.simTimeSec)
                        GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.58f)
                        auraLabel = "🏮 Brass Lantern Taken"
                        auraColorArgb = 0xFFFDE047.toInt()
                        "🏮 Took & lit Steward's Brass Lantern from the sanctuary shrine (wide 15m gentle amber beam)!"
                    }
                    art.id == "sanctuary_candle_lantern" -> {
                        if (sim.isPositionInWaterFeature(sim.fieldRegistry, art.x, art.z, art.y + 0.45f)) {
                            art.isLit = false
                            auraLabel = "💧 Quenched in Water"
                            auraColorArgb = 0xFF38BDF8.toInt()
                            "💧 Candle is in a water feature — water extinguishes the flame."
                        } else {
                            sim.sanctuaryCandleLit = !sim.sanctuaryCandleLit
                            val litNow = sim.effectiveCandleLanternLit
                            GroveSoundSynthesizer.triggerDodecagramTone(4, 0.82f)
                            auraLabel = if (litNow) "🕯 65W Lantern Lit" else "🕯 Lantern Rested"
                            auraColorArgb = 0xFFFFCC80.toInt()
                            if (litNow) "🕯 Lit 65W Octagonal Bronze Sanctuary Candle Lantern!" else "🕯 Extinguished Sanctuary Candle Lantern"
                        }
                    }
                    art.id == "autumn_harvest_gourd_litter" -> {
                        sim.windFallingLeaves.burstLeavesNear(art.x, art.y + 0.25f, art.z, sim.microEcology.currentSeason)
                        GroveSoundSynthesizer.triggerDodecagramTone(9, 0.75f)
                        auraLabel = "🍁 Harvest Swirl"
                        auraColorArgb = 0xFFFF8A65.toInt()
                        "🎃 Rustled Heirloom Harvest Gourds & Acorns — autumn maple leaves swirl into the breeze!"
                    }
                    else -> {
                        GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.75f)
                        auraLabel = "🪨 Cairn Resonance"
                        auraColorArgb = 0xFF80DEEA.toInt()
                        String.format(
                            Locale.US,
                            "🪨 Windward 5-Stone Basalt Wayfinder Cairn — Sector (%d, %d) • Elevation %.2f m",
                            SenviaNoaaBiomeAndWorldManager.sectorX,
                            SenviaNoaaBiomeAndWorldManager.sectorZ,
                            art.y,
                        )
                    }
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                return msg
            }
        }
        return null
    }

    fun drawEnhancedArtifactDetailsAndInteractionAura(
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        cleanViewMode: Boolean,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
    ) {
        val solar = sim.solarTracker
        val simTime = sim.solver.simTimeSec
        val sunL = if (solar.sunAboveHorizon) (0.58f + 0.42f * sin(solar.solarElevationRad)).coerceIn(0.45f, 1.05f) else 0.34f
        fillPaint.shader = null
        linePaint.style = Paint.Style.STROKE

        // 1) Finer Architectural & Natural Object Micro-Details on Sanctuary Artifacts
        for (art in sim.sanctuaryArtifacts) {
            projector(art.x, art.y, art.z, p0)
            if (p0[3] <= 0.2f) continue
            if (GroveSceneDepthBuffer.isOccluded(p0[0], p0[1], p0[3], 0.22f)) continue
            val sc = p0[2].coerceIn(0.4f, 2.4f)

            when (art.id) {
                "sanctuary_candle_lantern" -> {
                    // Fluted granite plinth cap + octagonal bronze lantern cage ribs, bevelled glass & carry ring finial!
                    projector(art.x, art.y + 0.42f, art.z, p1)
                    projector(art.x, art.y + 0.68f, art.z, p2)
                    if (p1[3] > 0.2f && p2[3] > 0.2f) {
                        val cageW = 4.8f * d * sc
                        fillPaint.color = if (sim.sanctuaryCandleLit) 0x55FFE082 else 0x3390CAF9
                        canvas.drawRoundRect(p2[0] - cageW, p2[1] - cageW * 0.6f, p2[0] + cageW, p1[1], 2f * d, 2f * d, fillPaint)
                        linePaint.color = 0xFFD7A86E.toInt()
                        linePaint.strokeWidth = max(1.0f, 1.35f * d * sc)
                        canvas.drawRoundRect(p2[0] - cageW, p2[1] - cageW * 0.6f, p2[0] + cageW, p1[1], 2f * d, 2f * d, linePaint)
                        // Conical bronze pagoda cap & hanging ring
                        canvas.drawLine(p2[0] - cageW * 1.25f, p2[1] - cageW * 0.6f, p2[0], p2[1] - cageW * 1.45f, linePaint)
                        canvas.drawLine(p2[0] + cageW * 1.25f, p2[1] - cageW * 0.6f, p2[0], p2[1] - cageW * 1.45f, linePaint)
                        canvas.drawCircle(p2[0], p2[1] - cageW * 1.72f, cageW * 0.34f, linePaint)
                    }
                }
                "autumn_harvest_gourd_litter" -> {
                    // Ribbed heirloom pumpkin meridian ribs, curly vine tendril, secondary squash & oak acorns!
                    projector(art.x, art.y + 0.16f, art.z, p1)
                    if (p1[3] > 0.2f) {
                        val gR = 5.2f * d * sc
                        linePaint.color = 0xAA8D3B08.toInt()
                        linePaint.strokeWidth = max(0.8f, 1.1f * d * sc)
                        canvas.drawOval(p1[0] - gR * 0.55f, p1[1] - gR * 0.92f, p1[0] + gR * 0.55f, p1[1] + gR * 0.92f, linePaint)
                        // Woody stem & secondary cream-striped delicata gourd
                        linePaint.color = 0xFF5D4037.toInt()
                        linePaint.strokeWidth = max(1.1f, 1.7f * d * sc)
                        canvas.drawLine(p1[0], p1[1] - gR * 0.85f, p1[0] + 1.8f * d * sc, p1[1] - gR * 1.35f, linePaint)
                        projector(art.x + 0.24f, art.y + 0.10f, art.z + 0.16f, p2)
                        if (p2[3] > 0.2f) {
                            fillPaint.color = GrovePiTessellationMath.scaleColorRgb(0xFFFBC02D.toInt(), sunL, 255)
                            canvas.drawCircle(p2[0], p2[1], 3.4f * d * sc, fillPaint)
                        }
                    }
                }
                "windward_basalt_cairn" -> {
                    // 5 Individually Stacked Balanced River-Basalt Stones tapering to an engraved Golden Compass Capstone!
                    for (tier in 0 until 5) {
                        val ty = art.y + 0.08f + tier * 0.145f
                        projector(art.x, ty, art.z, p1)
                        if (p1[3] <= 0.2f) continue
                        val rx = (5.6f - tier * 0.82f) * d * sc
                        val ry = rx * 0.54f
                        val shade = sunL * (0.82f + tier * 0.05f)
                        val stoneBase = if (tier % 2 == 0) 0xFF78909C.toInt() else 0xFF607D8B.toInt()
                        fillPaint.color = StewardLanternLighting.illuminateArgb(
                            GrovePiTessellationMath.scaleColorRgb(stoneBase, shade, 255),
                            art.x, ty, art.z, solar.sunAboveHorizon,
                        )
                        canvas.drawOval(p1[0] - rx, p1[1] - ry, p1[0] + rx, p1[1] + ry, fillPaint)
                        linePaint.color = 0x88263238.toInt()
                        linePaint.strokeWidth = max(0.7f, 0.9f * d)
                        canvas.drawOval(p1[0] - rx, p1[1] - ry, p1[0] + rx, p1[1] + ry, linePaint)
                        if (tier == 4) {
                            fillPaint.color = SenviaUiChrome.ACCENT_GOLD
                            canvas.drawCircle(p1[0], p1[1] - ry * 0.4f, max(1.3f, 1.8f * d * sc), fillPaint)
                        }
                    }
                }
            }
        }

        // 2) Glowing Engraved Golden Pi/Axiom Glyphs on the 4 Sanctuary Stelae
        val sanct = sim.sanctuaryArchitecture
        val glyphs = arrayOf("π", "∇", "Φ", "ℏ")
        for (sIdx in 0 until 4) {
            val sx = sanct.steleWorldX[sIdx]
            val sz = sanct.steleWorldZ[sIdx]
            val sy = sanct.baseGroundY + GroveSanctuaryArchitecture.FLOOR_RISE_M + 0.56f
            projector(sx, sy, sz, p0)
            if (p0[3] > 0.35f && !GroveSceneDepthBuffer.isOccluded(p0[0], p0[1], p0[3], 0.25f)) {
                val sc = p0[2].coerceIn(0.4f, 2.0f)
                if (sc >= 0.55f) {
                    val pulse = (165 + 75 * sin(simTime * 2.4f + sIdx * 1.57f)).roundToInt().coerceIn(110, 245)
                    badgePaint.color = Color.argb(pulse, 255, 213, 79)
                    canvas.drawText(glyphs[sIdx], p0[0] - 3.2f * d, p0[1] + 3.0f * d, badgePaint)
                }
            }
        }

        // 3) Active 3D Ground Interaction Ripple & Floating Kinship Badge
        val rem = auraUntilSimSec - simTime
        if (rem > 0f) {
            val frac = (1.0f - rem / 3.6f).coerceIn(0f, 1f)
            val ringR = 0.32f + frac * 1.05f
            val alpha = ((1.0f - frac) * 235f).roundToInt().coerceIn(25, 235)
            linePaint.color = (auraColorArgb and 0x00FFFFFF) or (alpha shl 24)
            linePaint.strokeWidth = max(1.5f, 2.4f * d)
            var prevOk = false
            var prevX = 0f
            var prevY = 0f
            for (k in 0..16) {
                val ang = (k.toFloat() / 16f) * 2.0f * PI.toFloat()
                projector(auraWorldX + cos(ang) * ringR, auraWorldY, auraWorldZ + sin(ang) * ringR, p0)
                if (p0[3] > 0.15f) {
                    if (prevOk) canvas.drawLine(prevX, prevY, p0[0], p0[1], linePaint)
                    prevX = p0[0]
                    prevY = p0[1]
                    prevOk = true
                } else {
                    prevOk = false
                }
            }
            // Pop-up text labels over animals/wisps/objects removed — keep only the subtle ground interaction ripple ring!
        }
    }

    /**
     * Draws a clean, unobtrusive Area Interaction Indicator Arrow pointing toward the nearest active
     * area object/interaction (findable Brass Lantern, Pavilion Hearth, Stone Library, Kyoto Teahouse,
     * or harvestable path stone/tree) so players always have clear spatial navigation without animal popups.
     */
    fun drawAreaInteractionIndicatorArrow(
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        w: Float,
        h: Float,
        cleanViewMode: Boolean,
        d: Float,
        projector: (Float, Float, Float, FloatArray) -> Unit,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
    ) {
        if (cleanViewMode || w < 120f || h < 120f) return
        val reg = sim.fieldRegistry
        val st = sim.steward
        var bestLabel = ""
        var bestX = 0f
        var bestY = 0f
        var bestZ = 0f
        var bestDist = Float.MAX_VALUE
        var bestCol = SenviaUiChrome.ACCENT_GOLD

        fun consider(label: String, wx: Float, wy: Float, wz: Float, priorityBiasM: Float, col: Int) {
            val dist = hypot(wx - st.x, wz - st.z)
            if (dist < 1.35f) return
            val score = dist - priorityBiasM
            if (score < bestDist) {
                bestDist = score
                bestLabel = "$label • ${dist.roundToInt()}m"
                bestX = wx; bestY = wy; bestZ = wz; bestCol = col
            }
        }

        if (!SanctuaryStewardshipQuestEngine.hasBrassLantern &&
            SenviaNoaaBiomeAndWorldManager.sectorX == 0 && SenviaNoaaBiomeAndWorldManager.sectorZ == 0
        ) {
            val (lx, lz) = SanctuaryStewardshipQuestEngine.lanternPickupXZ(reg.worldExtentX(), reg.worldExtentZ())
            consider("🏮 Brass Lantern", lx, reg.terrainHeightAt(lx, lz) + 0.65f, lz, 8.0f, 0xFFFDE047.toInt())
        }
        val sanct = sim.sanctuaryArchitecture
        consider(
            if (sim.effectiveHearthBrazierLit) "🔥 Pavilion Hearth" else "🕯 Light Hearth",
            sanct.centerX, sanct.baseGroundY + 1.15f, sanct.centerZ, 3.5f, 0xFFFFB74D.toInt(),
        )
        if (sim.stoneGroveLibrary.presentInSector) {
            val lib = sim.stoneGroveLibrary
            consider("🏛 Stone Library", lib.centerX, lib.baseGroundY + 1.6f, lib.centerZ + 2.0f, 2.5f, 0xFF38BDF8.toInt())
        }
        if (sim.kyotoTeahouse.presentInSector) {
            val tea = sim.kyotoTeahouse
            consider("🍵 Kyoto Teahouse", tea.centerX, tea.baseGroundY + 1.4f, tea.centerZ, 2.5f, 0xFF34D399.toInt())
        }
        for (art in sim.sanctuaryArtifacts) {
            if (art.id != "reflecting_pond_basin") {
                consider("✦ ${art.title.take(16)}", art.x, art.y + 0.65f, art.z, 1.0f, SenviaUiChrome.PRIMARY_CYAN)
            }
        }
        // Also highlight nearest harvestable path boulder within 8m
        for (rk in sim.volumetricCycle.basaltBoulders) {
            val bd = hypot(rk.x - st.x, rk.z - st.z)
            if (bd in 1.6f..7.5f) {
                consider("⛏ Clear Stone", rk.x, reg.terrainHeightAt(rk.x, rk.z) + 0.55f, rk.z, 2.0f, 0xFFCBD5E1.toInt())
            }
        }
        if (bestLabel.isEmpty()) return

        projector(bestX, bestY, bestZ, p0)
        val onScreen = (p0[3] > 0.35f && p0[0] in (28f * d)..(w - 28f * d) && p0[1] in (48f * d)..(h - 48f * d))
        val bob = sin(sim.solver.simTimeSec * 4.2f) * 3.5f * d
        if (onScreen) {
            // Crisp downward golden indicator arrow hovering cleanly over the interactive target
            val ax = p0[0]
            val ay = (p0[1] - 18f * d + bob).coerceIn(44f * d, h - 56f * d)
            val sz = 6.5f * d
            fillPaint.shader = null
            fillPaint.color = bestCol
            val tri = android.graphics.Path().apply {
                this.moveTo(ax, ay + sz)
                this.lineTo(ax - sz * 0.85f, ay - sz * 0.55f)
                this.lineTo(ax + sz * 0.85f, ay - sz * 0.55f)
                this.close()
            }
            canvas.drawPath(tri, fillPaint)
            badgePaint.color = bestCol
            val tw = badgePaint.measureText(bestLabel)
            canvas.drawText(bestLabel, (ax - tw * 0.5f).coerceIn(8f * d, w - tw - 8f * d), ay - sz - 3f * d, badgePaint)
        } else {
            // Directional compass edge arrow pointing toward the off-screen interaction relative to Steward heading
            val worldAng = kotlin.math.atan2(bestZ - st.z, bestX - st.x)
            var relAng = worldAng - st.headingRad
            while (relAng > PI.toFloat()) relAng -= (2.0 * PI).toFloat()
            while (relAng < -PI.toFloat()) relAng += (2.0 * PI).toFloat()
            val cx = w * 0.5f
            val cy = 58f * d
            val pillW = badgePaint.measureText("➤ $bestLabel") + 20f * d
            fillPaint.shader = null
            fillPaint.color = 0xAA061820.toInt()
            canvas.drawRoundRect(cx - pillW * 0.5f, cy - 11f * d, cx + pillW * 0.5f, cy + 5f * d, 8f * d, 8f * d, fillPaint)
            val arrowDir = when {
                relAng < -0.55f -> "◀"
                relAng > 0.55f -> "▶"
                abs(relAng) > 2.2f -> "▼"
                else -> "▲"
            }
            badgePaint.color = bestCol
            val txt = "$arrowDir $bestLabel"
            canvas.drawText(txt, cx - badgePaint.measureText(txt) * 0.5f, cy, badgePaint)
        }
    }
}
