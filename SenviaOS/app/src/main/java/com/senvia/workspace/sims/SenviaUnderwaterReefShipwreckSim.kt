package com.senvia.workspace.sims

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.senvia.workspace.grove.GrovePiTessellationMath
import com.senvia.workspace.grove.SimProceduralSoundEngine
import com.senvia.workspace.ui.SenviaResponsiveMetrics
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 3D Underwater Coral Reef & Explorable Shipwreck (`SS Salish Star`) Submersible Simulator.
 *
 * Physics, Optics & Marine Ecology:
 *  - Archimedean buoyancy + ballast trim, quadratic hydrodynamic water drag, twin vectored thrusters,
 *    hydrostatic pressure P = 1 + (rho * g * depth) / 101325 atm, and Beer-Lambert spectral attenuation.
 *  - Explorable 42-meter sunken coastal steamer `SS Salish Star` resting at 34 m depth (listed 15 deg):
 *    raked bow & anchor hawse, curved steel hull ribs, open cargo hold canyon, wheelhouse bridge,
 *    twin masts & crosstrees, stern bronze propeller, glowing brass portholes, and 5 discovery sites!
 *  - Branching magenta/amber staghorn corals, brain coral domes, swaying giant bull-kelp forests,
 *    dancing overhead sun-caustic light shafts, rising 3D bubbles, Boids schooling reef fish,
 *    undulating Giant Manta Ray, and Green Sea Turtle!
 */
enum class SubCameraMode(val label: String) {
    SUB_DOME_VIEW("Sub Dome Viewport"),
    CHASE_SUBMERSIBLE("Chase Submersible"),
    WRECK_SURVEY("Wreck Survey Cam");

    fun next(): SubCameraMode = values()[(ordinal + 1) % values().size]
}

/**
 * Coupled 3D Marine Boussinesq Navier-Stokes Fluid Solver (`OceanNavierStokesFluidSolver`):
 * Solves 3D ocean current velocity `u = (u, v, w)` [m/s], Pacific thermocline + reef/vent temperature `T` [°C],
 * and hydrostatic + dynamic Poisson pressure `p = P_atm + rho*g*depth + p'` [kPa / ATM] over a moving `10 x 8 x 10`
 * (`80 m x 32 m x 80 m`) underwater volume around the submersible and `SS Salish Star` wreck.
 */
class OceanNavierStokesFluidSolver {
    companion object {
        const val NX: Int = 10
        const val NY: Int = 8
        const val NZ: Int = 10
        const val TOTAL_CELLS: Int = NX * NY * NZ
        const val CELL_XZ_M: Float = 8.0f
        const val CELL_Y_M: Float = 4.0f
        private const val RHO_SEAWATER: Float = 1025.0f
        private const val ALPHA_THERMAL_EXPANSION: Float = 2.1e-4f
    }

    private val uField = FloatArray(TOTAL_CELLS)
    private val vField = FloatArray(TOTAL_CELLS)
    private val wField = FloatArray(TOTAL_CELLS)
    private val nextU = FloatArray(TOTAL_CELLS)
    private val nextV = FloatArray(TOTAL_CELLS)
    private val nextW = FloatArray(TOTAL_CELLS)
    private val tempPerturbC = FloatArray(TOTAL_CELLS)
    private val nextTempC = FloatArray(TOTAL_CELLS)
    private val pressurePerturbPa = FloatArray(TOTAL_CELLS)
    private val nextPressurePa = FloatArray(TOTAL_CELLS)
    private val divRhs = FloatArray(TOTAL_CELLS)

    var gridOriginX: Float = -40.0f; private set
    var gridOriginY: Float = -36.0f; private set
    var gridOriginZ: Float = -10.0f; private set

    var localCurrentU: Float = 0.22f; private set
    var localCurrentV: Float = 0.02f; private set
    var localCurrentW: Float = 0.08f; private set
    var localCurrentSpeedMps: Float = 0.24f; private set
    var localWaterTempC: Float = 12.6f; private set
    var localTotalPressureKpa: Float = 286.4f; private set
    var localDynamicPressurePa: Float = 0.0f; private set

    private fun idx(ix: Int, iy: Int, iz: Int): Int = ((iy * NZ) + iz) * NX + ix

    private fun sampleCellTrilinear(arr: FloatArray, gxRaw: Float, gyRaw: Float, gzRaw: Float): Float {
        val gx = gxRaw.coerceIn(0.0f, NX - 1.001f)
        val gy = gyRaw.coerceIn(0.0f, NY - 1.001f)
        val gz = gzRaw.coerceIn(0.0f, NZ - 1.001f)
        val x0 = gx.toInt().coerceIn(0, NX - 2); val tx = gx - x0
        val y0 = gy.toInt().coerceIn(0, NY - 2); val ty = gy - y0
        val z0 = gz.toInt().coerceIn(0, NZ - 2); val tz = gz - z0
        val c000 = arr[idx(x0, y0, z0)]
        val c100 = arr[idx(x0 + 1, y0, z0)]
        val c001 = arr[idx(x0, y0, z0 + 1)]
        val c101 = arr[idx(x0 + 1, y0, z0 + 1)]
        val c010 = arr[idx(x0, y0 + 1, z0)]
        val c110 = arr[idx(x0 + 1, y0 + 1, z0)]
        val c011 = arr[idx(x0, y0 + 1, z0 + 1)]
        val c111 = arr[idx(x0 + 1, y0 + 1, z0 + 1)]
        val c00 = c000 + (c100 - c000) * tx
        val c01 = c001 + (c101 - c001) * tx
        val c10 = c010 + (c110 - c010) * tx
        val c11 = c011 + (c111 - c011) * tx
        val c0 = c00 + (c01 - c00) * tz
        val c1 = c10 + (c11 - c10) * tz
        return c0 + (c1 - c0) * ty
    }

    fun thermoclineBaseTempC(wy: Float): Float {
        val depth = (-wy).coerceAtLeast(0.0f)
        return 7.8f + 10.4f * exp(-depth / 21.0f)
    }

    fun stepOceanFluid(dtRaw: Float, engine: UnderwaterReefShipwreckEngine) {
        val dt = dtRaw.coerceIn(0.004f, 0.060f)
        gridOriginX = engine.posX - 0.5f * NX * CELL_XZ_M
        gridOriginY = (engine.posY - 0.5f * NY * CELL_Y_M).coerceIn(-128.0f, -20.0f)
        gridOriginZ = engine.posZ - 0.5f * NZ * CELL_XZ_M

        val invDx2 = 1.0f / (CELL_XZ_M * CELL_XZ_M)
        val invDy2 = 1.0f / (CELL_Y_M * CELL_Y_M)
        val nuMarine = 0.85f
        val kappaMarine = 0.92f
        val tidalU = 0.24f * sin(engine.simTimeSec * 0.42f) + 0.14f
        val tidalW = 0.16f * cos(engine.simTimeSec * 0.31f)

        // 1) Semi-Lagrangian Advection + Eddy Viscosity/Thermal Diffusion + Seafloor Bathymetry & Vent Buoyancy
        for (iy in 0 until NY) {
            val wy = gridOriginY + (iy + 0.5f) * CELL_Y_M
            val ym = (iy - 1).coerceAtLeast(0)
            val yp = (iy + 1).coerceAtMost(NY - 1)
            for (iz in 0 until NZ) {
                val wz = gridOriginZ + (iz + 0.5f) * CELL_XZ_M
                val zm = (iz - 1).coerceAtLeast(0)
                val zp = (iz + 1).coerceAtMost(NZ - 1)
                for (ix in 0 until NX) {
                    val wx = gridOriginX + (ix + 0.5f) * CELL_XZ_M
                    val xm = (ix - 1).coerceAtLeast(0)
                    val xp = (ix + 1).coerceAtMost(NX - 1)
                    val c = idx(ix, iy, iz)

                    val totU = tidalU + uField[c]
                    val totV = vField[c]
                    val totW = tidalW + wField[c]
                    val prevGx = ix.toFloat() - (totU * dt) / CELL_XZ_M
                    val prevGy = iy.toFloat() - (totV * dt) / CELL_Y_M
                    val prevGz = iz.toFloat() - (totW * dt) / CELL_XZ_M

                    val advU = sampleCellTrilinear(uField, prevGx, prevGy, prevGz)
                    val advV = sampleCellTrilinear(vField, prevGx, prevGy, prevGz)
                    val advW = sampleCellTrilinear(wField, prevGx, prevGy, prevGz)
                    val advT = sampleCellTrilinear(tempPerturbC, prevGx, prevGy, prevGz)

                    val floorY = engine.seafloorAt(wx, wz)
                    val aboveBed = (wy - floorY).coerceAtLeast(0.4f)
                    val slopeX = (engine.seafloorAt(wx + 4f, wz) - floorY) * 0.25f
                    val slopeZ = (engine.seafloorAt(wx, wz + 4f) - floorY) * 0.25f
                    val upslopeV = (totU * slopeX + totW * slopeZ) * exp(-aboveBed / 7.5f)

                    // Warm coral-shelf solar absorption + subtle hydrothermal seepage near sunken wreck boiler hold
                    val dxWreck = wx - UnderwaterReefShipwreckEngine.WRECK_X
                    val dzWreck = wz - UnderwaterReefShipwreckEngine.WRECK_Z
                    val ventHeatC = 3.4f * exp(-(dxWreck * dxWreck + dzWreck * dzWreck) / 140.0f) * exp(-aboveBed / 9.0f)
                    val reefSolarC = if (engine.nightBiolumMode) 0.0f else 1.25f * exp(wy / 14.0f)

                    val lapU = (uField[idx(xm, iy, iz)] + uField[idx(xp, iy, iz)] - 2f * uField[c]) * invDx2 +
                        (uField[idx(ix, ym, iz)] + uField[idx(ix, yp, iz)] - 2f * uField[c]) * invDy2 +
                        (uField[idx(ix, iy, zm)] + uField[idx(ix, iy, zp)] - 2f * uField[c]) * invDx2
                    val lapV = (vField[idx(xm, iy, iz)] + vField[idx(xp, iy, iz)] - 2f * vField[c]) * invDx2 +
                        (vField[idx(ix, ym, iz)] + vField[idx(ix, yp, iz)] - 2f * vField[c]) * invDy2 +
                        (vField[idx(ix, iy, zm)] + vField[idx(ix, iy, zp)] - 2f * vField[c]) * invDx2
                    val lapW = (wField[idx(xm, iy, iz)] + wField[idx(xp, iy, iz)] - 2f * wField[c]) * invDx2 +
                        (wField[idx(ix, ym, iz)] + wField[idx(ix, yp, iz)] - 2f * wField[c]) * invDy2 +
                        (wField[idx(ix, iy, zm)] + wField[idx(ix, iy, zp)] - 2f * wField[c]) * invDx2
                    val lapT = (tempPerturbC[idx(xm, iy, iz)] + tempPerturbC[idx(xp, iy, iz)] - 2f * tempPerturbC[c]) * invDx2 +
                        (tempPerturbC[idx(ix, ym, iz)] + tempPerturbC[idx(ix, yp, iz)] - 2f * tempPerturbC[c]) * invDy2 +
                        (tempPerturbC[idx(ix, iy, zm)] + tempPerturbC[idx(ix, iy, zp)] - 2f * tempPerturbC[c]) * invDx2

                    val targetT = (ventHeatC + reefSolarC).coerceIn(-1.5f, 4.8f)
                    val newT = (advT + (kappaMarine * lapT + (targetT - advT) * 0.65f) * dt).coerceIn(-2.5f, 6.0f)
                    nextTempC[c] = newT

                    val buoyV = 9.80665f * ALPHA_THERMAL_EXPANSION * newT * 28.0f
                    val gyreU = 0.22f * sin(wz * 0.07f + engine.simTimeSec * 0.45f)
                    val gyreW = -0.18f * cos(wx * 0.07f - engine.simTimeSec * 0.38f)
                    // Stage 134: Shallow-water orbital storm wave surge driven by shared NOAA wind/storm swell
                    val swellExcess = (engine.surfaceStormSwellAmpM - 0.14f).coerceAtLeast(0f)
                    val depthDecay = exp((wy).coerceAtMost(0f) / 11.0f)
                    val wavePhase = engine.simTimeSec * 1.45f + wx * 0.18f
                    val surgeU = swellExcess * 0.85f * depthDecay * sin(wavePhase)
                    val surgeV = swellExcess * 0.42f * depthDecay * cos(wavePhase)

                    nextU[c] = (advU + (nuMarine * lapU + (gyreU + surgeU - advU) * 0.48f) * dt).coerceIn(-2.8f, 2.8f)
                    nextV[c] = (advV + (nuMarine * lapV + buoyV + (upslopeV + surgeV - advV) * 0.72f) * dt).coerceIn(-1.6f, 1.9f)
                    nextW[c] = (advW + (nuMarine * lapW + (gyreW - advW) * 0.48f) * dt).coerceIn(-2.8f, 2.8f)
                }
            }
        }
        System.arraycopy(nextTempC, 0, tempPerturbC, 0, TOTAL_CELLS)

        // 2) Submersible Twin-Thruster Wake Momentum & Warm Lamp Housing Thermal Injection
        val subGx = ((engine.posX - gridOriginX) / CELL_XZ_M).toInt().coerceIn(1, NX - 2)
        val subGy = ((engine.posY - gridOriginY) / CELL_Y_M).toInt().coerceIn(1, NY - 2)
        val subGz = ((engine.posZ - gridOriginZ) / CELL_XZ_M).toInt().coerceIn(1, NZ - 2)
        val cSub = idx(subGx, subGy, subGz)
        val wakeImpulse = engine.throttleInput * 1.15f
        nextU[cSub] = (nextU[cSub] - engine.fwdX * wakeImpulse).coerceIn(-3.0f, 3.0f)
        nextV[cSub] = (nextV[cSub] - engine.fwdY * wakeImpulse - engine.ballastVerticalInput * 0.55f).coerceIn(-1.8f, 1.8f)
        nextW[cSub] = (nextW[cSub] - engine.fwdZ * wakeImpulse).coerceIn(-3.0f, 3.0f)

        // 3) 6-Sweep 3D Jacobi Pressure-Poisson Solver: laplacian(p') = (rho_sw / dt) * div(u*)
        val inv2Dx = 0.5f / CELL_XZ_M
        val inv2Dy = 0.5f / CELL_Y_M
        val poissonDiag = 2.0f * (invDx2 + invDy2 + invDx2)
        val rhsScale = RHO_SEAWATER / dt
        divRhs.fill(0f)
        for (iy in 1 until NY - 1) {
            for (iz in 1 until NZ - 1) {
                for (ix in 1 until NX - 1) {
                    val c = idx(ix, iy, iz)
                    val divU = (nextU[idx(ix + 1, iy, iz)] - nextU[idx(ix - 1, iy, iz)]) * inv2Dx +
                        (nextV[idx(ix, iy + 1, iz)] - nextV[idx(ix, iy - 1, iz)]) * inv2Dy +
                        (nextW[idx(ix, iy, iz + 1)] - nextW[idx(ix, iy, iz - 1)]) * inv2Dx
                    divRhs[c] = divU * rhsScale
                }
            }
        }
        for (sweep in 0 until 6) {
            val srcP = if ((sweep and 1) == 0) pressurePerturbPa else nextPressurePa
            val dstP = if ((sweep and 1) == 0) nextPressurePa else pressurePerturbPa
            for (iy in 1 until NY - 1) {
                for (iz in 1 until NZ - 1) {
                    for (ix in 1 until NX - 1) {
                        val c = idx(ix, iy, iz)
                        val nSum = (srcP[idx(ix - 1, iy, iz)] + srcP[idx(ix + 1, iy, iz)]) * invDx2 +
                            (srcP[idx(ix, iy - 1, iz)] + srcP[idx(ix, iy + 1, iz)]) * invDy2 +
                            (srcP[idx(ix, iy, iz - 1)] + srcP[idx(ix, iy, iz + 1)]) * invDx2
                        dstP[c] = ((nSum - divRhs[c]) / poissonDiag).coerceIn(-8500.0f, 8500.0f)
                    }
                }
            }
            for (iz in 0 until NZ) {
                for (ix in 0 until NX) {
                    dstP[idx(ix, 0, iz)] = dstP[idx(ix, 1, iz)]
                    dstP[idx(ix, NY - 1, iz)] = dstP[idx(ix, NY - 2, iz)]
                }
            }
            for (iy in 0 until NY) {
                for (iz in 0 until NZ) {
                    dstP[idx(0, iy, iz)] = dstP[idx(1, iy, iz)]
                    dstP[idx(NX - 1, iy, iz)] = dstP[idx(NX - 2, iy, iz)]
                }
                for (ix in 0 until NX) {
                    dstP[idx(ix, iy, 0)] = dstP[idx(ix, iy, 1)]
                    dstP[idx(ix, iy, NZ - 1)] = dstP[idx(ix, iy, NZ - 2)]
                }
            }
        }

        // 4) Incompressible Velocity Projection: u^(n+1) = u* - (dt / rho_sw) * grad(p')
        val projScale = dt / RHO_SEAWATER
        for (i in 0 until TOTAL_CELLS) {
            uField[i] = nextU[i]
            vField[i] = nextV[i]
            wField[i] = nextW[i]
        }
        for (iy in 1 until NY - 1) {
            for (iz in 1 until NZ - 1) {
                for (ix in 1 until NX - 1) {
                    val c = idx(ix, iy, iz)
                    val dpdx = (pressurePerturbPa[idx(ix + 1, iy, iz)] - pressurePerturbPa[idx(ix - 1, iy, iz)]) * inv2Dx
                    val dpdy = (pressurePerturbPa[idx(ix, iy + 1, iz)] - pressurePerturbPa[idx(ix, iy - 1, iz)]) * inv2Dy
                    val dpdz = (pressurePerturbPa[idx(ix, iy, iz + 1)] - pressurePerturbPa[idx(ix, iy, iz - 1)]) * inv2Dx
                    uField[c] = (uField[c] - projScale * dpdx).coerceIn(-3.0f, 3.0f)
                    vField[c] = (vField[c] - projScale * dpdy).coerceIn(-1.8f, 1.8f)
                    wField[c] = (wField[c] - projScale * dpdz).coerceIn(-3.0f, 3.0f)
                }
            }
        }

        val sample5 = FloatArray(5)
        sampleOceanFluidAt(engine.posX, engine.posY, engine.posZ, engine.simTimeSec, sample5)
        localCurrentU = sample5[0]
        localCurrentV = sample5[1]
        localCurrentW = sample5[2]
        localCurrentSpeedMps = sqrt(sample5[0] * sample5[0] + sample5[1] * sample5[1] + sample5[2] * sample5[2])
        localWaterTempC = sample5[3]
        localTotalPressureKpa = sample5[4]
    }

    fun sampleOceanFluidAt(wx: Float, wy: Float, wz: Float, simTimeSec: Float, outState5: FloatArray) {
        val tidalU = 0.24f * sin(simTimeSec * 0.42f) + 0.14f
        val tidalW = 0.16f * cos(simTimeSec * 0.31f)
        val fx = ((wx - gridOriginX) / CELL_XZ_M - 0.5f).coerceIn(0.0f, NX - 1.001f)
        val fy = ((wy - gridOriginY) / CELL_Y_M - 0.5f).coerceIn(0.0f, NY - 1.001f)
        val fz = ((wz - gridOriginZ) / CELL_XZ_M - 0.5f).coerceIn(0.0f, NZ - 1.001f)
        val du = sampleCellTrilinear(uField, fx, fy, fz)
        val dv = sampleCellTrilinear(vField, fx, fy, fz)
        val dw = sampleCellTrilinear(wField, fx, fy, fz)
        val dT = sampleCellTrilinear(tempPerturbC, fx, fy, fz)
        val dP = sampleCellTrilinear(pressurePerturbPa, fx, fy, fz)
        localDynamicPressurePa = dP
        val depthM = (-wy).coerceAtLeast(0.0f)
        val hydrostaticPa = 101325.0f + RHO_SEAWATER * 9.80665f * depthM
        outState5[0] = tidalU + du
        outState5[1] = dv
        outState5[2] = tidalW + dw
        outState5[3] = thermoclineBaseTempC(wy) + dT
        outState5[4] = ((hydrostaticPa + dP) * 0.001f).coerceAtLeast(101.3f)
    }
}

class UnderwaterReefShipwreckEngine {
    companion object {
        const val WATER_SURFACE_Y = 0.0f
        const val WRECK_X = 0.0f
        const val WRECK_Z = 42.0f
        const val FISH_COUNT = 34
        const val BUBBLE_COUNT = 26
        const val SONAR_WAVE_SPEED_MPS: Float = 18.0f
        const val SONAR_ACTIVE_WINDOW_SEC: Float = 8.5f
        const val SONAR_MAX_RANGE_M: Float = 82.0f
    }

    data class DiscoverySite(
        val title: String,
        val wx: Float,
        val wy: Float,
        val wz: Float,
    )

    val discoverySites = listOf(
        DiscoverySite("SS Salish Star Raked Bow & Anchor", 0f, -31.5f, 23.0f),
        DiscoverySite("Open Midships Cargo Hold", 0f, -33.0f, 41.0f),
        DiscoverySite("Timber Wheelhouse Bridge", 0f, -26.5f, 35.0f),
        DiscoverySite("Stern Twin-Screw Bronze Prop", 0f, -34.2f, 60.0f),
        DiscoverySite("Staghorn Coral Arch & Kelp Wall", -24f, -21.5f, 26.0f),
        DiscoverySite("Abyssal Black-Smoker Hydrothermal Field", 48f, -92.0f, 92.0f),
        DiscoverySite("Hadopelagic Anglerfish & Squid Trench", 68f, -98.0f, 118.0f),
    )
    val renderSyncLock = Any()
    val discoveredFlags = BooleanArray(discoverySites.size)

    var simTimeSec: Float = 0f
    // Submersible position in world meters (Y = 0 is ocean surface, negative Y is underwater depth!)
    var posX: Float = -6.0f
    var posY: Float = -18.5f
    var posZ: Float = -12.0f
    var velX: Float = 0f
    var velY: Float = 0f
    var velZ: Float = 0f

    var yawRad: Float = 0.14f // 0 = looking along +Z toward SS Salish Star at (0, -34, +42)
    var pitchRad: Float = -0.18f
    var yawRate: Float = 0f
    var pitchRate: Float = 0f

    var fwdX: Float = 0f; var fwdY: Float = 0f; var fwdZ: Float = 1f
    var rightX: Float = 1f; var rightY: Float = 0f; var rightZ: Float = 0f
    var upX: Float = 0f; var upY: Float = 1f; var upZ: Float = 0f

    var lookYawOffsetRad: Float = 0f
    var lookPitchOffsetRad: Float = 0f
    var lookDragActive: Boolean = false
    private var smoothThrottleInput: Float = 0f
    private var smoothBallastInput: Float = 0f
    private var smoothYawInput: Float = 0f
    private var smoothPitchTrimInput: Float = 0f

    fun applyFreeLookRotation(
        bFx: Float, bFy: Float, bFz: Float,
        bRx: Float, bRy: Float, bRz: Float,
        bUx: Float, bUy: Float, bUz: Float,
        outBasis9: FloatArray,
    ) {
        if (abs(lookYawOffsetRad) <= 1e-4f && abs(lookPitchOffsetRad) <= 1e-4f) {
            outBasis9[0] = bFx; outBasis9[1] = bFy; outBasis9[2] = bFz
            outBasis9[3] = bRx; outBasis9[4] = bRy; outBasis9[5] = bRz
            outBasis9[6] = bUx; outBasis9[7] = bUy; outBasis9[8] = bUz
            return
        }
        val cy = cos(lookYawOffsetRad); val sy = sin(lookYawOffsetRad)
        val yFx = bFx * cy + bRx * sy; val yFy = bFy * cy + bRy * sy; val yFz = bFz * cy + bRz * sy
        val yRx = bRx * cy - bFx * sy; val yRy = bRy * cy - bFy * sy; val yRz = bRz * cy - bFz * sy
        val cp = cos(lookPitchOffsetRad); val sp = sin(lookPitchOffsetRad)
        outBasis9[0] = yFx * cp + bUx * sp
        outBasis9[1] = yFy * cp + bUy * sp
        outBasis9[2] = yFz * cp + bUz * sp
        outBasis9[3] = yRx; outBasis9[4] = yRy; outBasis9[5] = yRz
        outBasis9[6] = bUx * cp - yFx * sp
        outBasis9[7] = bUy * cp - yFy * sp
        outBasis9[8] = bUz * cp - yFz * sp
    }

    // Controls
    var throttleInput: Float = 0f
    var yawInput: Float = 0f
    var ballastVerticalInput: Float = 0f
    var pitchTrimInput: Float = 0f

    data class SonarReflectorTarget(
        val id: String,
        val label: String,
        val worldX: Float,
        val worldY: Float,
        val worldZ: Float,
        val targetRadiusM: Float,
        val reflectivity01: Float,
    )

    // Sonar propagation constants unified into primary companion object above

    var floodlightsOn: Boolean = true
    var nightBiolumMode: Boolean = false
    // Stage 134: Shared NOAA Surface Weather Coupling (Storm Swell, Cloud-Attenuated Caustics & Surface Lightning)
    var syncSharedNoaaWeather: Boolean = true
    var surfaceStormSwellAmpM: Float = 0.14f
    var cloudCausticFactor01: Float = 1.0f
    var surfaceStormLightning01: Float = 0f
    var sonarPingAgeSec: Float = 99f
    var sonarOriginX: Float = 0f
    var sonarOriginY: Float = -18.5f
    var sonarOriginZ: Float = -12f
    var activeSonarReturnCount: Int = 0
    var nearestEchoSummary: String = "Tap ◎ Sonar Ping"

    fun currentSonarReflectors(): List<SonarReflectorTarget> = listOf(
        SonarReflectorTarget("wreck_bow", "SS Salish Star Bow", WRECK_X, seafloorAt(WRECK_X, 24f) + 3.2f, 24f, 4.8f, 1.00f),
        SonarReflectorTarget("wreck_hold", "Cargo Hold Hull", WRECK_X, seafloorAt(WRECK_X, 36f) + 2.8f, 36f, 5.4f, 0.96f),
        SonarReflectorTarget("wreck_bridge", "Bridge Superstructure", WRECK_X, seafloorAt(WRECK_X, 44f) + 5.4f, 44f, 4.5f, 0.98f),
        SonarReflectorTarget("wreck_stern", "Stern Twin Props", WRECK_X, seafloorAt(WRECK_X, 56f) + 2.5f, 56f, 4.0f, 0.92f),
        SonarReflectorTarget("coral_arch", "Limestone Coral Arch", -14f, -22.5f, 18f, 4.2f, 0.88f),
        SonarReflectorTarget("hydro_vent", "Black-Smoker Vent", 15f, -27.5f, 40f, 3.0f, 0.82f),
        SonarReflectorTarget("octopus", "Giant Pacific Octopus", octoX, octoY, octoZ, 2.2f, 0.78f),
        SonarReflectorTarget("manta", "Giant Manta Ray", mantaX, mantaY, mantaZ, 3.2f, 0.85f),
        SonarReflectorTarget("turtle", "Sea Turtle", turtleX, turtleY, turtleZ, 1.4f, 0.72f),
        SonarReflectorTarget("shark", "Blacktip Reef Shark", sharkX, sharkY, sharkZ, 2.2f, 0.80f),
        SonarReflectorTarget("whale", "Humpback Whale", whaleX, whaleY, whaleZ, 6.2f, 0.94f),
        SonarReflectorTarget("squid", "Abyssal Giant Squid", squidX, squidY, squidZ, 2.6f, 0.80f),
    )
    var cameraMode: SubCameraMode = SubCameraMode.CHASE_SUBMERSIBLE
    var cleanHudMode: Boolean = true
    var showOceanStreamlines: Boolean = true
    var currentVelX: Float = 0f
    var currentVelZ: Float = 0f
    var tidePhaseLabel: String = "FLOOD TIDE"
    val fluidSolver = OceanNavierStokesFluidSolver()
    private val oceanSample5 = FloatArray(5)

    fun currentDepthZoneBadge(): String = when {
        depthMeters < 11.5f -> "SUNLIT KELP LAGOON"
        depthMeters < 26.0f -> "CORAL REEF SHELF"
        depthMeters < 48.0f -> "SHIPWRECK CANYON"
        else -> "ABYSSAL HYDROTHERMAL TRENCH"
    }

    // Live Navier-Stokes & Hydrostatic Telemetry
    var depthMeters: Float = 18.5f
    var pressureAtm: Float = 2.83f
    var pressureKpa: Float = 286.4f
    var waterTempC: Float = 12.6f
    var currentSpeedMps: Float = 0.24f
    var speedKnots: Float = 0.0f

    // Cross-Environment Continuity: Salish Sea Surface Boating Simulation (`SS Salish Star` Buoy <-> Sanctuary Salish Shore Dock)
    @Volatile var surfaceBoatingMode: Boolean = false
    var boatX: Float = 18.0f
    var boatZ: Float = 72.0f
    var boatYawRad: Float = PI.toFloat() // heading south/inshore toward Sanctuary Salish Shore dock (0, -88)
    var boatSpeedMps: Float = 0.0f
    var boatPitchRad: Float = 0.0f
    var boatRollRad: Float = 0.0f
    var boatHeaveY: Float = 0.0f
    var boatCamYawOffset: Float = 0.0f
    val DIVE_BUOY_X = 18.0f
    val DIVE_BUOY_Z = 78.0f
    val SHORE_DOCK_X = 0.0f
    val SHORE_DOCK_Z = -88.0f

    fun salishWaveHeight(wx: Float, wz: Float, tSec: Float = simTimeSec): Float {
        val swellBoost = (1.0f + surfaceStormSwellAmpM * 1.45f).coerceIn(0.85f, 2.4f)
        val w1 = sin(wx * 0.095f + wz * 0.145f + tSec * 1.45f) * 0.62f
        val w2 = sin(-wx * 0.16f + wz * 0.08f + tSec * 2.05f + 1.3f) * 0.34f
        val chop = cos(wx * 0.34f - wz * 0.29f + tSec * 3.15f) * 0.16f
        return (w1 + w2 + chop) * swellBoost
    }

    fun salishWaveCrestFoam01(wx: Float, wz: Float, tSec: Float = simTimeSec): Float {
        val h = salishWaveHeight(wx, wz, tSec)
        val swellBoost = (1.0f + surfaceStormSwellAmpM * 1.45f).coerceIn(0.85f, 2.4f)
        return ((h / (0.95f * swellBoost)) - 0.38f).coerceIn(0.0f, 1.0f)
    }

    fun submersibleDepthIllumination01(): Float {
        val solar = if (nightBiolumMode) 0.035f else exp(-depthMeters * 0.068f).coerceIn(0.02f, 1.0f)
        return if (floodlightsOn) (0.76f + 0.24f * solar).coerceIn(0.76f, 1.0f) else (0.06f + 0.94f * solar).coerceIn(0.06f, 1.0f)
    }

    fun shadeSubmersibleColor(argb: Int): Int {
        val illum = submersibleDepthIllumination01()
        val a = (argb ushr 24) and 0xFF
        val r = ((argb ushr 16) and 0xFF).toFloat()
        val g = ((argb ushr 8) and 0xFF).toFloat()
        val b = (argb and 0xFF).toFloat()
        val ambR = 4.0f; val ambG = 12.0f; val ambB = 22.0f
        val nr = (ambR + (r - ambR) * illum).toInt().coerceIn(0, 255)
        val ng = (ambG + (g - ambG) * illum).toInt().coerceIn(0, 255)
        val nb = (ambB + (b - ambB) * illum).toInt().coerceIn(0, 255)
        return (a shl 24) or (nr shl 16) or (ng shl 8) or nb
    }

    fun enterBoatingFromSurface() {
        SenviaWorldContinuityEngine.pendingUnderseaStartInBoatingMode = false
        surfaceBoatingMode = true
        if (SenviaWorldContinuityEngine.pendingBoatingSpawnNearDock) {
            SenviaWorldContinuityEngine.pendingBoatingSpawnNearDock = false
            boatX = SHORE_DOCK_X + 2.0f
            boatZ = SHORE_DOCK_Z + 14.0f
            boatYawRad = 0.20f // facing offshore toward SS Salish Star buoy (+Z)
        } else {
            boatX = DIVE_BUOY_X - 4.0f
            boatZ = DIVE_BUOY_Z - 10.0f
            boatYawRad = PI.toFloat() // facing inshore toward Sanctuary Salish Shore (-Z)
        }
        boatSpeedMps = 0f
        boatPitchRad = 0f
        boatRollRad = 0f
    }

    fun diveSubmersibleFromBoat() {
        surfaceBoatingMode = false
        posX = WRECK_X - 4.0f
        posY = -12.0f
        posZ = 18.0f
        velX = 0f; velY = 0f; velZ = 0f
        depthMeters = 12.0f
    }

    fun distToShoreDockM(): Float = hypot(boatX - SHORE_DOCK_X, boatZ - SHORE_DOCK_Z)
    fun distToDiveBuoyM(): Float = hypot(boatX - DIVE_BUOY_X, boatZ - DIVE_BUOY_Z)

    private fun stepBoatingPhysics(dt: Float) {
        simTimeSec += dt
        val steer = yawInput.coerceIn(-1f, 1f)
        val throttle = throttleInput.coerceIn(-0.6f, 1.0f)
        val targetSpd = throttle * 14.5f
        boatSpeedMps += (targetSpd - boatSpeedMps) * (1f - exp(-2.2f * dt))
        val turnRate = steer * (0.72f + 0.35f * (abs(boatSpeedMps) / 14.5f))
        boatYawRad += turnRate * dt
        boatX = (boatX + sin(boatYawRad) * boatSpeedMps * dt).coerceIn(-140f, 140f)
        boatZ = (boatZ + cos(boatYawRad) * boatSpeedMps * dt).coerceIn(SHORE_DOCK_Z + 4.5f, 145f)

        // Live 3D Gerstner wave buoyancy pitch/roll/heave sampling across bow, stern, port & starboard!
        val fx = sin(boatYawRad); val fz = cos(boatYawRad)
        val rx = cos(boatYawRad); val rz = -sin(boatYawRad)
        val hCenter = salishWaveHeight(boatX, boatZ, simTimeSec)
        val hBow = salishWaveHeight(boatX + fx * 3.2f, boatZ + fz * 3.2f, simTimeSec)
        val hStern = salishWaveHeight(boatX - fx * 3.2f, boatZ - fz * 3.2f, simTimeSec)
        val hPort = salishWaveHeight(boatX - rx * 1.4f, boatZ - rz * 1.4f, simTimeSec)
        val hStbd = salishWaveHeight(boatX + rx * 1.4f, boatZ + rz * 1.4f, simTimeSec)
        boatHeaveY += (hCenter - boatHeaveY) * (1f - exp(-5.0f * dt))
        val targetPitch = kotlin.math.atan2(hBow - hStern, 6.4f)
        val targetRoll = kotlin.math.atan2(hStbd - hPort, 2.8f)
        boatPitchRad += (targetPitch - boatPitchRad) * (1f - exp(-4.8f * dt))
        boatRollRad += (targetRoll - boatRollRad) * (1f - exp(-4.8f * dt))
        speedKnots = abs(boatSpeedMps) * 1.94384f
    }
    var nearestSiteTitle: String = "SS Salish Star Bow"
    var nearestSiteDistM: Float = 35.0f

    // Schooling reef fish state
    val fishX = FloatArray(FISH_COUNT)
    val fishY = FloatArray(FISH_COUNT)
    val fishZ = FloatArray(FISH_COUNT)
    val fishHeading = FloatArray(FISH_COUNT)
    val fishSpecies = IntArray(FISH_COUNT)

    // Rising 3D bubble column state
    val bubX = FloatArray(BUBBLE_COUNT)
    val bubY = FloatArray(BUBBLE_COUNT)
    val bubZ = FloatArray(BUBBLE_COUNT)

    // Manta ray, Sea turtle, Patrolling Blacktip Reef Shark & Player-Aware Pelagic/Abyssal Megafauna state
    var mantaX = 14f; var mantaY = -19f; var mantaZ = 32f; var mantaHeading = 0.6f
    var turtleX = -12f; var turtleY = -23f; var turtleZ = 22f; var turtleHeading = -0.4f
    var sharkX = 12f; var sharkY = -14.5f; var sharkZ = 28f; var sharkHeading = 0.9f

    var whaleX = 34.0f; var whaleY = -9.5f; var whaleZ = 48.0f
    var whaleHeading = 1.57f; var whaleOrbitAng = 0.0f; var whalePlayerAware01 = 0.0f
    var squidX = 46.0f; var squidY = -68.0f; var squidZ = 88.0f
    var squidHeading = 0.0f; var squidOrbitAng = 0.0f
    val dolphinX = floatArrayOf(-12.0f, -6.5f)
    val dolphinY = floatArrayOf(-6.8f, -8.3f)
    val dolphinZ = floatArrayOf(28.0f, 35.5f)
    val dolphinHeading = floatArrayOf(0f, 0f)
    val sealX = floatArrayOf(10.0f, 15.5f)
    val sealY = floatArrayOf(-18.5f, -20.2f)
    val sealZ = floatArrayOf(22.0f, 29.5f)
    val sealHeading = floatArrayOf(0f, 0f)
    val anglerX = FloatArray(3) { 36.0f + it * 18.0f }
    val anglerY = FloatArray(3) { -54.0f - it * 8.0f }
    val anglerZ = FloatArray(3) { 72.0f + it * 16.0f }
    val anglerHeading = FloatArray(3)
    val anglerLurePulse01 = FloatArray(3) { 0.5f }
    val jellyX = FloatArray(6) { -18.0f + it * 14.0f }
    val jellyY = FloatArray(6) { -8.0f - it * 11.0f }
    val jellyZ = FloatArray(6) { 16.0f + (it % 3) * 28.0f }

    // Articulate 8-Arm x 8-Segment Giant Pacific Octopus (Enteroctopus dofleini) + 36-Billow Escape Ink Cloud!
    val octoHomeX = -7.5f
    val octoHomeZ = 24.5f
    var octoX = -7.5f
    var octoY = -26.8f
    var octoZ = 24.5f
    var octoVx = 0f
    var octoVy = 0f
    var octoVz = 0f
    var octoHeadingRad = 0.35f
    var octoEscapeTimerSec = 0f
    var octoInkBurstEmitSec = 0f
    var octoMantleContract01 = 0f

    // 8 arms x 9 articulated 3D joint nodes (72 nodes total) in world coordinates
    val octoJointX = FloatArray(8 * 9)
    val octoJointY = FloatArray(8 * 9)
    val octoJointZ = FloatArray(8 * 9)

    // 36 volumetric advecting/diffusing melanin-mucus ink billows dense enough to completely cover escape
    val inkBillowCount = 36
    val inkActive = BooleanArray(36)
    val inkX = FloatArray(36)
    val inkY = FloatArray(36)
    val inkZ = FloatArray(36)
    val inkVx = FloatArray(36)
    val inkVy = FloatArray(36)
    val inkVz = FloatArray(36)
    val inkRadiusM = FloatArray(36)
    val inkAgeSec = FloatArray(36)
    val inkMaxLifeSec = FloatArray(36)
    private var inkSpawnCursor = 0

    fun triggerOctopusInkEscape() {
        SimProceduralSoundEngine.triggerInkEscapeWhoosh()
        val dxAway = (octoX - posX)
        val dzAway = (octoZ - posZ)
        val horiz = hypot(dxAway, dzAway).coerceAtLeast(0.01f)
        val ux = if (horiz > 0.25f) dxAway / horiz else -0.72f
        val uz = if (horiz > 0.25f) dzAway / horiz else 0.69f
        octoHeadingRad = atan2(ux, uz)
        octoEscapeTimerSec = 6.4f
        octoInkBurstEmitSec = 2.2f
        octoMantleContract01 = 1.0f
        // Immediate dense multi-billow melanin-mucus screen directly between submersible and octopus!
        val screenLeadX = octoX - ux * 1.15f
        val screenLeadZ = octoZ - uz * 1.15f
        for (k in 0 until 18) {
            val ang = (k.toFloat() / 18f) * 2.0f * PI.toFloat()
            val spreadR = 0.45f + (k % 4) * 0.62f
            val latX = cos(ang) * spreadR
            val latZ = sin(ang) * spreadR
            val vertY = ((k % 5) - 2) * 0.52f
            spawnOctopusInkBillow(
                wx = screenLeadX + latX,
                wy = octoY + vertY,
                wz = screenLeadZ + latZ,
                ivx = -ux * (1.8f + (k % 3) * 0.6f) + latX * 0.85f,
                ivy = vertY * 0.42f + 0.18f,
                ivz = -uz * (1.8f + (k % 3) * 0.6f) + latZ * 0.85f,
                initRadiusM = 2.05f + (k % 3) * 0.55f,
                lifeSec = 8.4f + (k % 4) * 0.9f,
            )
        }
        // High-thrust siphon jet impulse propelling the octopus swiftly behind the opaque ink curtain!
        octoVx = ux * 7.8f
        octoVy = 1.85f
        octoVz = uz * 7.8f
    }

    private fun spawnOctopusInkBillow(
        wx: Float,
        wy: Float,
        wz: Float,
        ivx: Float,
        ivy: Float,
        ivz: Float,
        initRadiusM: Float,
        lifeSec: Float,
    ) {
        val idx = inkSpawnCursor % inkBillowCount
        inkSpawnCursor++
        inkActive[idx] = true
        inkX[idx] = wx
        inkY[idx] = wy
        inkZ[idx] = wz
        inkVx[idx] = ivx
        inkVy[idx] = ivy
        inkVz[idx] = ivz
        inkRadiusM[idx] = initRadiusM
        inkAgeSec[idx] = 0f
        inkMaxLifeSec[idx] = lifeSec
    }

    private fun stepArticulateOctopusAndInkCloud(dt: Float) {
        val distToSub = sqrt((posX - octoX) * (posX - octoX) + (posY - octoY) * (posY - octoY) + (posZ - octoZ) * (posZ - octoZ))
        val startledByLightOrSonar = (floodlightsOn && distToSub < 16.5f) || (sonarPingAgeSec < 1.2f && distToSub < 20.0f)
        if ((distToSub < 12.2f || startledByLightOrSonar) && octoEscapeTimerSec <= 0.4f) {
            triggerOctopusInkEscape()
        }

        if (octoEscapeTimerSec > 0f) {
            octoEscapeTimerSec = (octoEscapeTimerSec - dt).coerceAtLeast(0f)
            // Rhythmic secondary siphon jet pulses during escape flight
            val jetPulse = (0.5f + 0.5f * sin(simTimeSec * 8.5f))
            octoMantleContract01 = (0.35f + 0.65f * jetPulse).coerceIn(0f, 1f)
            val jetUx = sin(octoHeadingRad)
            val jetUz = cos(octoHeadingRad)
            if (octoEscapeTimerSec > 2.6f) {
                octoVx += jetUx * 5.6f * jetPulse * dt
                octoVz += jetUz * 5.6f * jetPulse * dt
                octoVy += 0.45f * sin(simTimeSec * 3.4f) * dt
            }
            if (octoInkBurstEmitSec > 0f) {
                octoInkBurstEmitSec = (octoInkBurstEmitSec - dt).coerceAtLeast(0f)
                // Trail thick opaque melanin plumes along siphon wake so the escape trajectory stays hidden!
                val jitterA = simTimeSec * 19.3f
                spawnOctopusInkBillow(
                    wx = octoX - jetUx * 1.1f + cos(jitterA) * 0.55f,
                    wy = octoY + sin(jitterA * 0.7f) * 0.45f,
                    wz = octoZ - jetUz * 1.1f + sin(jitterA) * 0.55f,
                    ivx = -jetUx * 2.2f + cos(jitterA) * 0.75f,
                    ivy = 0.15f + sin(jitterA * 1.3f) * 0.35f,
                    ivz = -uzOrJetSafe(jetUz) * 2.2f + sin(jitterA) * 0.75f,
                    initRadiusM = 2.35f,
                    lifeSec = 8.6f,
                )
            }
            // Hydrodynamic drag on fleeing cephalopod body
            octoVx *= (1.0f - 1.35f * dt).coerceAtLeast(0.2f)
            octoVy *= (1.0f - 1.65f * dt).coerceAtLeast(0.2f)
            octoVz *= (1.0f - 1.35f * dt).coerceAtLeast(0.2f)
            octoX += octoVx * dt
            octoY += octoVy * dt
            octoZ += octoVz * dt
        } else {
            // Calm benthic reef foraging prowl: turn alert mantle gaze toward player if within 26 m
            octoMantleContract01 = 0.18f + 0.14f * sin(simTimeSec * 2.4f)
            val targetX = octoHomeX + sin(simTimeSec * 0.32f) * 3.4f
            val targetZ = octoHomeZ + cos(simTimeSec * 0.26f) * 2.9f
            val targetY = seafloorAt(octoX, octoZ) + 2.15f + sin(simTimeSec * 1.1f) * 0.45f
            val dxT = targetX - octoX
            val dzT = targetZ - octoZ
            octoVx = dxT * 0.85f
            octoVz = dzT * 0.85f
            octoVy = (targetY - octoY) * 1.25f
            octoX += octoVx * dt
            octoY += octoVy * dt
            octoZ += octoVz * dt
            if (distToSub < 26.0f) {
                octoHeadingRad = atan2(posX - octoX, posZ - octoZ)
            } else if (hypot(octoVx, octoVz) > 0.05f) {
                octoHeadingRad = atan2(octoVx, octoVz)
            }
        }

        val minFloorY = seafloorAt(octoX, octoZ) + 1.25f
        if (octoY < minFloorY) {
            octoY = minFloorY
            if (octoVy < 0f) octoVy = 0f
        }

        // Solve 8-arm x 8-segment (9-node) articulate 3D tentacle kinematics:
        // During escape jetting, all 8 arms streamline tightly aft behind the mantle cone;
        // during benthic foraging, arms unfurl radially with traveling neuromuscular curvature waves!
        val speedMps = sqrt(octoVx * octoVx + octoVy * octoVy + octoVz * octoVz)
        val streamline01 = ((speedMps - 0.8f) / 3.8f).coerceIn(0f, 1f)
        val jetDirX = if (speedMps > 0.2f) octoVx / speedMps else sin(octoHeadingRad)
        val jetDirY = if (speedMps > 0.2f) octoVy / speedMps else 0f
        val jetDirZ = if (speedMps > 0.2f) octoVz / speedMps else cos(octoHeadingRad)

        val segLenM = 0.34f
        for (arm in 0 until 8) {
            val baseOff = arm * 9
            val baseAz = octoHeadingRad + (arm.toFloat() / 8.0f) * 2.0f * PI.toFloat()
            val radAx = sin(baseAz)
            val radAz = cos(baseAz)

            // Root ring around sub-mantle brachial crown
            val crownR = 0.42f * (1.0f - 0.32f * streamline01)
            octoJointX[baseOff] = octoX + radAx * crownR - jetDirX * 0.28f
            octoJointY[baseOff] = octoY - 0.32f - jetDirY * 0.22f
            octoJointZ[baseOff] = octoZ + radAz * crownR - jetDirZ * 0.28f

            for (j in 1..8) {
                val sFrac = j.toFloat() / 8.0f
                val wavePhase = simTimeSec * (3.2f + 1.8f * streamline01) - j * 0.62f + arm * 0.785f
                val curlWave = sin(wavePhase) * (0.38f + 0.36f * sFrac) * (1.0f - 0.72f * streamline01)
                val latWave = cos(wavePhase * 0.85f) * 0.24f * sFrac * (1.0f - 0.65f * streamline01)

                // Blend between radially reaching/curling benthic posture and streamlined trailing cone (-jetDir)
                val prowDirX = radAx * (0.78f + curlWave) - radAz * latWave
                val prowDirY = -0.46f + 0.58f * sFrac * sFrac + sin(wavePhase) * 0.22f
                val prowDirZ = radAz * (0.78f + curlWave) + radAx * latWave

                val trailSpread = (0.16f + 0.10f * sin(wavePhase)) * (1.0f - 0.45f * sFrac)
                val escDirX = -jetDirX + radAx * trailSpread
                val escDirY = -jetDirY - 0.08f + cos(wavePhase) * 0.08f
                val escDirZ = -jetDirZ + radAz * trailSpread

                var dxSeg = prowDirX * (1f - streamline01) + escDirX * streamline01
                var dySeg = prowDirY * (1f - streamline01) + escDirY * streamline01
                var dzSeg = prowDirZ * (1f - streamline01) + escDirZ * streamline01
                val dLen = sqrt(dxSeg * dxSeg + dySeg * dySeg + dzSeg * dzSeg).coerceAtLeast(1.0e-4f)
                dxSeg /= dLen; dySeg /= dLen; dzSeg /= dLen

                val prev = baseOff + j - 1
                val cur = baseOff + j
                val stepM = segLenM * (1.06f - 0.05f * j)
                octoJointX[cur] = octoJointX[prev] + dxSeg * stepM
                octoJointY[cur] = max(seafloorAt(octoJointX[prev], octoJointZ[prev]) + 0.18f, octoJointY[prev] + dySeg * stepM)
                octoJointZ[cur] = octoJointZ[prev] + dzSeg * stepM
            }
        }

        // Step 36 Navier-Stokes-advected & turbulent-diffusing melanin-mucus escape ink billows!
        for (i in 0 until inkBillowCount) {
            if (!inkActive[i]) continue
            inkAgeSec[i] += dt
            if (inkAgeSec[i] >= inkMaxLifeSec[i]) {
                inkActive[i] = false
                continue
            }
            fluidSolver.sampleOceanFluidAt(inkX[i], inkY[i], inkZ[i], simTimeSec, oceanSample5)
            inkVx[i] = inkVx[i] * (1.0f - 1.15f * dt) + oceanSample5[0] * 0.75f * dt
            inkVy[i] = inkVy[i] * (1.0f - 1.25f * dt) + (oceanSample5[1] * 0.55f + 0.06f) * dt
            inkVz[i] = inkVz[i] * (1.0f - 1.15f * dt) + oceanSample5[2] * 0.75f * dt
            inkX[i] += inkVx[i] * dt
            inkY[i] += inkVy[i] * dt
            inkZ[i] += inkVz[i] * dt
            // Turbulent Fickian + mucus-shear expansion so cloud grows wide enough to blanket the escape!
            val expandRate = if (inkAgeSec[i] < 1.8f) 1.55f else 0.42f
            inkRadiusM[i] = (inkRadiusM[i] + expandRate * dt).coerceAtMost(7.6f)
        }
    }

    // 3D Reynolds Boids velocity, pitch & articulated carangiform tail phase per schooling fish
    val fishVx = FloatArray(FISH_COUNT)
    val fishVy = FloatArray(FISH_COUNT)
    val fishVz = FloatArray(FISH_COUNT)
    val fishPitch = FloatArray(FISH_COUNT)
    val fishTailPhase = FloatArray(FISH_COUNT)

    // Progressive Coral Reef Accretion & Branching Maturity (0.72 -> 1.45 over time, or boosted interactively)
    var reefGrowthMaturity: Float = 0.78f

    // Rare Surface-Diving 3D Sea Otters (`Enhydra lutris`) in Shallow Coastal Kelp Cove (-25m X, +6m Z, seafloor ~ -7.2m)
    val otterCount: Int = 2
    val otterActive = BooleanArray(2) { true }
    val otterPhase = intArrayOf(1, 2) // 1=surface float, 2=diving down, 3=benthic forage, 4=ascending with urchin
    val otterTimerSec = FloatArray(2)
    val otterCooldownSec = floatArrayOf(4.5f, 19.0f)
    val otterX = floatArrayOf(-24.5f, -27.2f)
    val otterY = floatArrayOf(-0.22f, -0.22f)
    val otterZ = floatArrayOf(7.5f, 9.2f)
    val otterHeading = floatArrayOf(0.25f, -0.40f)
    val otterPitch = FloatArray(2)
    val otterSpinePhase = FloatArray(2)
    val otterHasUrchin = BooleanArray(2)
    val otterSplashAgeSec = floatArrayOf(99f, 99f)
    val otterSplashX = floatArrayOf(-24.5f, -27.2f)
    val otterSplashZ = floatArrayOf(7.5f, 9.2f)

    // Camera-in-ink black-fog immersion factor (0..1)
    fun computeInkBlackFogImmersionAt(wx: Float, wy: Float, wz: Float): Float {
        var fogSum = 0f
        for (i in 0 until inkBillowCount) {
            if (!inkActive[i]) continue
            val rad = (inkRadiusM[i] * 1.35f).coerceAtLeast(0.8f)
            val dx = wx - inkX[i]
            val dy = wy - inkY[i]
            val dz = wz - inkZ[i]
            val d2 = dx * dx + dy * dy + dz * dz
            if (d2 < rad * rad) {
                val distFrac = sqrt(d2) / rad
                val lifeFrac = (inkAgeSec[i] / inkMaxLifeSec[i].coerceAtLeast(0.5f)).coerceIn(0f, 1f)
                val lifeGain = (1.0f - lifeFrac * lifeFrac).coerceIn(0f, 1f)
                fogSum += (1.0f - distFrac) * lifeGain * 0.85f
            }
        }
        return fogSum.coerceIn(0f, 0.94f)
    }

    fun triggerRareSeaOtterDiveNow() {
        for (o in 0 until otterCount) {
            otterActive[o] = true
            otterPhase[o] = 2
            otterTimerSec[o] = 0f
            otterX[o] = -23.5f - o * 3.1f
            otterZ[o] = 7.2f + o * 2.4f
            otterY[o] = -0.35f - o * 0.5f
            otterPitch[o] = -0.92f
            otterHasUrchin[o] = false
            otterSplashAgeSec[o] = 0.05f
            otterSplashX[o] = otterX[o]
            otterSplashZ[o] = otterZ[o]
        }
    }

    fun boostCoralReefGrowth() {
        reefGrowthMaturity = if (reefGrowthMaturity >= 1.42f) 0.75f else (reefGrowthMaturity + 0.22f).coerceAtMost(1.45f)
    }

    init {
        stepArticulateOctopusAndInkCloud(0.016f)
        for (i in 0 until FISH_COUNT) {
            val schoolIdx = i % 3
            val schoolCx = when (schoolIdx) {
                0 -> -10f
                1 -> 8f
                else -> -19f
            }
            val schoolCz = when (schoolIdx) {
                0 -> 22f
                1 -> 34f
                else -> 11f
            }
            val schoolCy = when (schoolIdx) {
                0 -> -13.5f
                1 -> -19.0f
                else -> -8.2f
            }
            val ang = (i.toFloat() / FISH_COUNT) * 2f * PI.toFloat()
            val rad = 1.8f + (i % 5) * 0.85f
            fishX[i] = schoolCx + cos(ang) * rad
            fishZ[i] = schoolCz + sin(ang) * rad
            fishY[i] = schoolCy + ((i % 4) - 1.5f) * 0.65f
            fishHeading[i] = ang + 1.57f
            fishSpecies[i] = schoolIdx
            val spd0 = 2.2f + (i % 3) * 0.25f
            fishVx[i] = sin(fishHeading[i]) * spd0
            fishVy[i] = 0f
            fishVz[i] = cos(fishHeading[i]) * spd0
            fishTailPhase[i] = i * 0.85f
        }
        for (b in 0 until BUBBLE_COUNT) {
            val h = (b * 73856093) xor 0x13579B
            bubX[b] = ((h and 0xFF) / 255f - 0.5f) * 46f
            bubZ[b] = 12f + (((h ushr 8) and 0xFF) / 255f) * 52f
            bubY[b] = -34f + (b.toFloat() / BUBBLE_COUNT) * 32f
        }
        rebuildBasis()
    }

    fun seafloorAt(wx: Float, wz: Float): Float {
        // Multi-depth marine bathymetry with continuous outer Sanctuary-style traversal:
        //  1) Shallow Sunlit Kelp Lagoon (-3.5m .. -10m) at (-25, +7)
        //  2) Mid Coral Shelf & Shipwreck Canyon (-18m .. -36m) at (0, +42)
        //  3) Deep Abyssal Hydrothermal Trench (-58m .. -112m) beyond (wx > 22 || wz > 66 || |wx| > 85 || |wz| > 110)
        val canyon = exp(-((wx * wx) / 980.0f + ((wz - 42f) * (wz - 42f)) / 1450.0f)) * 14.5f
        val otterShoal = exp(-(((wx + 25f) * (wx + 25f)) / 240.0f + ((wz - 7.5f) * (wz - 7.5f)) / 240.0f)) * 16.5f
        val abyssDrop = exp(-(((wx - 54f) * (wx - 54f)) / 2200.0f + ((wz - 96f) * (wz - 96f)) / 2400.0f)) * 78.0f
        val outerDrop = ((hypot(wx, wz - 32f) - 72f).coerceAtLeast(0f) * 0.65f).coerceAtMost(72f)
        val ridge1 = sin(wx * 0.052f) * cos(wz * 0.046f) * 4.2f
        val ridge2 = cos((wx - wz) * 0.095f) * 1.8f
        return (-20.0f - canyon + otterShoal - abyssDrop - outerDrop + ridge1 + ridge2).coerceIn(-114.0f, -3.4f)
    }

    fun seafloorMaxInRadius(wx: Float, wz: Float, r: Float): Float {
        return maxOf(
            seafloorAt(wx, wz),
            seafloorAt(wx - r, wz),
            seafloorAt(wx + r, wz),
            seafloorAt(wx, wz - r),
            seafloorAt(wx, wz + r),
        )
    }

    fun shipwreckRestingKeelY(): Float {
        val wx = WRECK_X
        return maxOf(
            seafloorAt(wx, 23f),
            seafloorAt(wx, 31f),
            seafloorAt(wx, 41f),
            seafloorAt(wx, 51f),
            seafloorAt(wx, 59f),
        ) + 0.30f
    }

    fun selectDivePreset(preset: String) {
        velX = 0f; velY = 0f; velZ = 0f
        lookYawOffsetRad = 0f; lookPitchOffsetRad = 0f
        when (preset) {
            "OTTER_COVE" -> {
                posX = -24.5f; posY = -3.8f; posZ = -0.5f
                yawRad = -0.05f; pitchRad = 0.08f
                nightBiolumMode = false
                floodlightsOn = true
                triggerRareSeaOtterDiveNow()
            }
            "ABYSSAL_TRENCH" -> {
                posX = 42.0f; posY = -82.0f; posZ = 82.0f
                yawRad = 0.42f; pitchRad = -0.14f
                nightBiolumMode = true
                floodlightsOn = true
            }
            "WRECK_HOLD" -> {
                posX = -1.5f; posY = -28.0f; posZ = 27.0f
                yawRad = 0.05f; pitchRad = -0.22f
                nightBiolumMode = false
                floodlightsOn = true
            }
            "CORAL_ARCH" -> {
                posX = -24.0f; posY = -18.5f; posZ = 10.0f
                yawRad = 0.32f; pitchRad = -0.10f
                nightBiolumMode = false
            }
            "NIGHT_BIOLUM" -> {
                posX = -8.0f; posY = -24.0f; posZ = 18.0f
                yawRad = 0.22f; pitchRad = -0.15f
                nightBiolumMode = true
                floodlightsOn = true
            }
            else -> {
                posX = -6.0f; posY = -18.5f; posZ = -8.0f
                yawRad = 0.14f; pitchRad = -0.16f
                nightBiolumMode = false
                floodlightsOn = true
            }
        }
        triggerSonarPing()
        rebuildBasis()
    }

    fun triggerSonarPing() {
        SimProceduralSoundEngine.triggerSonarPingAndEcho()
        sonarPingAgeSec = 0f
        sonarOriginX = posX
        sonarOriginY = posY
        sonarOriginZ = posZ
        activeSonarReturnCount = 0
        nearestEchoSummary = "PING OUTBOUND..."
    }

    private fun rebuildBasis() {
        val cy = cos(yawRad); val sy = sin(yawRad)
        val cp = cos(pitchRad); val sp = sin(pitchRad)
        // Yaw 0 looks along +Z, +90 deg looks along +X
        fwdX = sy * cp
        fwdY = sp
        fwdZ = cy * cp

        rightX = cy
        rightY = 0f
        rightZ = -sy

        upX = -sy * sp
        upY = cp
        upZ = -cy * sp
    }

    private fun uzOrJetSafe(v: Float): Float = v

    private fun pushSubOutOfBox(
        minX: Float, maxX: Float,
        minY: Float, maxY: Float,
        minZ: Float, maxZ: Float,
        padR: Float,
    ) {
        val cx = posX.coerceIn(minX, maxX)
        val cy = posY.coerceIn(minY, maxY)
        val cz = posZ.coerceIn(minZ, maxZ)
        val dx = posX - cx
        val dy = posY - cy
        val dz = posZ - cz
        val d2 = dx * dx + dy * dy + dz * dz
        if (d2 >= padR * padR) return
        var nx = 0f; var ny = 1f; var nz = 0f; var pen = 0f
        if (d2 > 1e-6f) {
            val d = sqrt(d2)
            nx = dx / d; ny = dy / d; nz = dz / d
            pen = padR - d
        } else {
            val dMinX = posX - minX; val dMaxX = maxX - posX
            val dMinY = posY - minY; val dMaxY = maxY - posY
            val dMinZ = posZ - minZ; val dMaxZ = maxZ - posZ
            var best = dMaxY; nx = 0f; ny = 1f; nz = 0f
            if (dMinY < best) { best = dMinY; nx = 0f; ny = -1f; nz = 0f }
            if (dMinX < best) { best = dMinX; nx = -1f; ny = 0f; nz = 0f }
            if (dMaxX < best) { best = dMaxX; nx = 1f; ny = 0f; nz = 0f }
            if (dMinZ < best) { best = dMinZ; nx = 0f; ny = 0f; nz = -1f }
            if (dMaxZ < best) { best = dMaxZ; nx = 0f; ny = 0f; nz = 1f }
            pen = best + padR
        }
        posX += nx * pen; posY += ny * pen; posZ += nz * pen
        val vn = velX * nx + velY * ny + velZ * nz
        if (vn < 0f) {
            velX -= 1.25f * vn * nx
            velY -= 1.25f * vn * ny
            velZ -= 1.25f * vn * nz
        }
    }

    private fun pushSubOutOfEntity(ex: Float, ey: Float, ez: Float, sumR: Float, subShare: Float = 0.65f): FloatArray? {
        val dx = posX - ex
        val dy = posY - ey
        val dz = posZ - ez
        val d2 = dx * dx + dy * dy + dz * dz
        if (d2 >= sumR * sumR || d2 < 1e-6f) {
            if (d2 < 1e-6f) {
                posY += sumR * 0.65f
                return floatArrayOf(0f, -sumR * 0.35f, 0f)
            }
            return null
        }
        val d = sqrt(d2)
        val nx = dx / d; val ny = dy / d; val nz = dz / d
        val pen = sumR - d
        posX += nx * (pen * subShare)
        posY += ny * (pen * subShare)
        posZ += nz * (pen * subShare)
        val vn = velX * nx + velY * ny + velZ * nz
        if (vn < 0f) {
            velX -= 1.22f * vn * nx
            velY -= 1.22f * vn * ny
            velZ -= 1.22f * vn * nz
        }
        val entShift = -pen * (1f - subShare)
        return floatArrayOf(nx * entShift, ny * entShift, nz * entShift)
    }

    private fun resolveSubmersibleCollisions() {
        val subR = 1.95f
        val keelY = shipwreckRestingKeelY()
        for (pass in 0 until 2) {
            // 1. SS Salish Star Hull, Port/Starboard Bulwarks, Bow, Wheelhouse Bridge & Stern
            pushSubOutOfBox(WRECK_X - 3.6f, WRECK_X + 3.6f, keelY, keelY + 4.4f, 21.5f, 32.0f, subR)
            pushSubOutOfBox(WRECK_X - 4.5f, WRECK_X + 4.5f, keelY - 0.5f, keelY + 2.3f, 32.0f, 50.0f, subR)
            pushSubOutOfBox(WRECK_X - 4.9f, WRECK_X - 3.5f, keelY + 1.5f, keelY + 4.2f, 32.0f, 50.0f, subR)
            pushSubOutOfBox(WRECK_X + 3.5f, WRECK_X + 4.9f, keelY + 1.5f, keelY + 4.2f, 32.0f, 50.0f, subR)
            pushSubOutOfBox(WRECK_X - 3.2f, WRECK_X + 3.2f, keelY + 2.8f, keelY + 6.4f, 31.4f, 38.2f, subR)
            pushSubOutOfBox(WRECK_X - 4.2f, WRECK_X + 4.2f, keelY, keelY + 3.8f, 50.0f, 60.8f, subR)
            // 2. Coral Arch Pillars & Black-Smoker Hydrothermal Stacks
            pushSubOutOfEntity(-27.2f, seafloorAt(-27.2f, 26f) + 3.0f, 26f, 2.2f + subR, 1.0f)
            pushSubOutOfEntity(-20.8f, seafloorAt(-20.8f, 26f) + 3.0f, 26f, 2.2f + subR, 1.0f)
            pushSubOutOfEntity(-17.2f, -22.5f, 18f, 2.1f + subR, 1.0f)
            pushSubOutOfEntity(-10.8f, -22.5f, 18f, 2.1f + subR, 1.0f)
            for (v in 0 until 4) {
                val vx = 34f + (v % 2) * 24f; val vz = 78f + (v / 2) * 26f
                val vy = seafloorAt(vx, vz)
                if (vy < -40f) pushSubOutOfEntity(vx, vy + 2.4f, vz, 1.85f + subR, 1.0f)
            }
            // 3. Articulated 9-Segment Humpback Whale Spine (solid mammoth non-penetration)
            val wFwdX = sin(whaleHeading); val wFwdZ = cos(whaleHeading)
            val flukePhase = simTimeSec * 1.75f
            val spineS = floatArrayOf(5.8f, 4.4f, 2.8f, 1.0f, -0.8f, -2.6f, -4.2f, -5.5f, -6.7f)
            val spineR = floatArrayOf(0.55f, 1.15f, 1.55f, 1.62f, 1.44f, 1.12f, 0.80f, 0.52f, 0.35f)
            for (s in 0 until 9) {
                val uAft = (5.8f - spineS[s]) / 12.5f
                val wyS = whaleY + sin(flukePhase - uAft * 2.5f) * (0.12f + 0.85f * uAft * uAft)
                pushSubOutOfEntity(whaleX + wFwdX * spineS[s], wyS, whaleZ + wFwdZ * spineS[s], spineR[s] + subR, 1.0f)
            }
            // 4. Live Animate Megafauna & Multiplayer Peers
            pushSubOutOfEntity(mantaX, mantaY, mantaZ, 2.35f + subR, 0.65f)?.let { d ->
                mantaX += d[0]; mantaY = (mantaY + d[1]).coerceIn(seafloorAt(mantaX, mantaZ) + 1.4f, -1.5f); mantaZ += d[2]
            }
            pushSubOutOfEntity(turtleX, turtleY, turtleZ, 1.25f + subR, 0.60f)?.let { d ->
                turtleX += d[0]; turtleY = (turtleY + d[1]).coerceIn(seafloorAt(turtleX, turtleZ) + 1.0f, -1.5f); turtleZ += d[2]
            }
            pushSubOutOfEntity(octoX, octoY, octoZ, 1.45f + subR, 0.60f)?.let { d ->
                octoX += d[0]; octoY = max(seafloorAt(octoX, octoZ) + 1.0f, octoY + d[1]); octoZ += d[2]
            }
            pushSubOutOfEntity(squidX, squidY, squidZ, 1.85f + subR, 0.60f)?.let { d ->
                squidX += d[0]; squidY = (squidY + d[1]).coerceIn(seafloorAt(squidX, squidZ) + 1.8f, -4.0f); squidZ += d[2]
            }
            for (o in 0 until otterCount) {
                if (!otterActive[o]) continue
                pushSubOutOfEntity(otterX[o], otterY[o], otterZ[o], 0.85f + subR, 0.50f)?.let { d ->
                    otterX[o] += d[0]; otterY[o] = (otterY[o] + d[1]).coerceIn(seafloorAt(otterX[o], otterZ[o]) + 0.65f, -0.18f); otterZ[o] += d[2]
                }
            }
            for (a in 0 until 3) {
                pushSubOutOfEntity(anglerX[a], anglerY[a], anglerZ[a], 1.15f + subR, 0.55f)?.let { d ->
                    anglerX[a] += d[0]; anglerY[a] = (anglerY[a] + d[1]).coerceIn(seafloorAt(anglerX[a], anglerZ[a]) + 1.2f, -30f); anglerZ[a] += d[2]
                }
            }
            for (dIdx in 0 until 2) {
                pushSubOutOfEntity(dolphinX[dIdx], dolphinY[dIdx], dolphinZ[dIdx], 1.65f + subR, 0.58f)?.let { d ->
                    dolphinX[dIdx] += d[0]; dolphinY[dIdx] = (dolphinY[dIdx] + d[1]).coerceIn(seafloorAt(dolphinX[dIdx], dolphinZ[dIdx]) + 1.5f, -1.8f); dolphinZ[dIdx] += d[2]
                }
            }
            for (sIdx in 0 until 2) {
                pushSubOutOfEntity(sealX[sIdx], sealY[sIdx], sealZ[sIdx], 1.45f + subR, 0.56f)?.let { d ->
                    sealX[sIdx] += d[0]; sealY[sIdx] = (sealY[sIdx] + d[1]).coerceIn(seafloorAt(sealX[sIdx], sealZ[sIdx]) + 1.3f, -2.0f); sealZ[sIdx] += d[2]
                }
            }
            for (j in 0 until 6) {
                pushSubOutOfEntity(jellyX[j], jellyY[j], jellyZ[j], 0.82f + subR, 0.40f)?.let { d ->
                    jellyX[j] += d[0]; jellyY[j] = (jellyY[j] + d[1]).coerceIn(seafloorAt(jellyX[j], jellyZ[j]) + 1.4f, -1.5f); jellyZ[j] += d[2]
                }
            }
            for (peer in SenviaMultiplayerNetEngine.activePeersFor("SEA")) {
                pushSubOutOfEntity(peer.x, peer.y, peer.z, 2.05f + subR, 1.0f)
            }
        }
    }

    fun stepUnderwaterPhysics(dtRaw: Float) = synchronized(renderSyncLock) {
        val dt = dtRaw.coerceIn(0.002f, 0.050f)
        simTimeSec += dt
        if (sonarPingAgeSec < 12f) {
            sonarPingAgeSec += dt
            if (sonarPingAgeSec < SONAR_ACTIVE_WINDOW_SEC) {
                val rOut = sonarPingAgeSec * SONAR_WAVE_SPEED_MPS
                var returns = 0
                var bestDist = 999f
                var bestLbl = ""
                var bestReturnedToSub = false
                for (t in currentSonarReflectors()) {
                    val dx = t.worldX - sonarOriginX
                    val dy = t.worldY - sonarOriginY
                    val dz = t.worldZ - sonarOriginZ
                    val dObj = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.5f)
                    if (dObj <= SONAR_MAX_RANGE_M && rOut >= dObj) {
                        returns += 1
                        val rEcho = rOut - dObj
                        val subDx = posX - t.worldX
                        val subDy = posY - t.worldY
                        val subDz = posZ - t.worldZ
                        val distBackToSub = sqrt(subDx * subDx + subDy * subDy + subDz * subDz).coerceAtLeast(0.5f)
                        val arrived = rEcho >= distBackToSub
                        if (dObj < bestDist) {
                            bestDist = dObj
                            bestLbl = t.label
                            bestReturnedToSub = arrived
                        }
                    }
                }
                activeSonarReturnCount = returns
                nearestEchoSummary = if (returns == 0) {
                    String.format(Locale.US, "PING OUT %.0fm...", rOut)
                } else {
                    String.format(
                        Locale.US,
                        "%s %s (%.1fm • %d echoes)",
                        if (bestReturnedToSub) "ECHO RX" else "ECHO INBOUND",
                        bestLbl.take(16),
                        bestDist,
                        returns,
                    )
                }
            }
        }

        // Smooth low-pass control filtering & viewpoint camera auto-centering
        val ctrlAlpha = (1.0f - exp(-9.5f * dt)).coerceIn(0.05f, 1.0f)
        smoothThrottleInput += (throttleInput - smoothThrottleInput) * ctrlAlpha
        smoothBallastInput += (ballastVerticalInput - smoothBallastInput) * ctrlAlpha
        smoothYawInput += (yawInput - smoothYawInput) * ctrlAlpha
        smoothPitchTrimInput += (pitchTrimInput - smoothPitchTrimInput) * ctrlAlpha
        if (!lookDragActive) {
            val camDecay = exp(-2.6f * dt)
            lookYawOffsetRad *= camDecay
            lookPitchOffsetRad *= camDecay
            if (abs(lookYawOffsetRad) < 1e-3f) lookYawOffsetRad = 0f
            if (abs(lookPitchOffsetRad) < 1e-3f) lookPitchOffsetRad = 0f
        }

        // Submersible rotational & hydrodynamic translational dynamics
        yawRate = yawRate * (1f - 5.4f * dt) + smoothYawInput * 2.05f * dt * 4.6f
        pitchRate = pitchRate * (1f - 5.0f * dt) + (smoothPitchTrimInput * 1.25f - pitchRad * 0.52f) * dt * 3.4f
        yawRad += yawRate * dt
        pitchRad = (pitchRad + pitchRate * dt).coerceIn(-0.88f, 0.88f)
        rebuildBasis()

        // Advance coupled 3D Ocean Navier-Stokes fluid grid (Velocity u, Temperature T, Pressure p)
        if (syncSharedNoaaWeather) {
            val noaa = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
            val storm01 = com.senvia.workspace.grove.GroveStormWindAndRainEngine.stormIntensity01.coerceIn(0f, 1f)
            surfaceStormSwellAmpM = (0.14f + 0.62f * storm01 + 0.025f * noaa.noaaWindSpeedMps).coerceIn(0.12f, 0.96f)
            cloudCausticFactor01 = (1.0f - 0.60f * noaa.synopticCloudFrontCoverage01 - 0.22f * storm01).coerceIn(0.18f, 1.0f)
            surfaceStormLightning01 = com.senvia.workspace.grove.GroveStormWindAndRainEngine.lightningFlash01.coerceIn(0f, 1f) * exp(-depthMeters * 0.09f)
        } else {
            surfaceStormSwellAmpM = 0.14f
            cloudCausticFactor01 = 1.0f
            surfaceStormLightning01 = 0f
        }
        if (surfaceBoatingMode) {
            stepBoatingPhysics(dt)
            return
        }
        fluidSolver.stepOceanFluid(dt, this)
        val curU = fluidSolver.localCurrentU
        val curV = fluidSolver.localCurrentV
        val curW = fluidSolver.localCurrentW

        val cadRov = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
            com.senvia.workspace.cad.CadSimHotSwapTarget.UNDERSEA_REEF,
        )
        val oceanEnv = com.senvia.workspace.physics.SenviaPhysicsEnvironment.UNDERWATER_OCEAN
        val effMassKg = cadRov?.massKg?.coerceIn(220f, 18000f) ?: 1800.0f
        val rovMassScale = (1800.0f / effMassKg).coerceIn(0.45f, 1.85f)
        val rovDragScale = if (cadRov != null) (cadRov.hydroDragCoeff / 0.42f).coerceIn(0.60f, 1.95f) else 1.0f
        val buoyTrimAccel = if (cadRov != null) {
            val dispForceN = oceanEnv.waterDensityKgM3 * cadRov.displacedVolumeM3.coerceAtLeast(0.05f) * oceanEnv.gravityMps2
            val weightN = effMassKg * oceanEnv.gravityMps2
            ((dispForceN - weightN) / effMassKg).coerceIn(-1.6f, 1.6f)
        } else 0f

        val thrustAccel = 6.9f * rovMassScale
        val ballastAccel = 4.8f * rovMassScale
        // True fluid-relative linear + quadratic hydrodynamic drag opposing (v_sub - u_ocean) + SI Archimedes buoyancy!
        val relVx = velX - curU; val relVy = velY - curV; val relVz = velZ - curW
        val relSpd = sqrt(relVx * relVx + relVy * relVy + relVz * relVz)
        val quadDrag = (0.12f * relSpd * rovDragScale).coerceAtMost(2.4f)
        val ax = fwdX * smoothThrottleInput * thrustAccel - relVx * (1.55f * rovDragScale + quadDrag)
        val ay = fwdY * smoothThrottleInput * thrustAccel + smoothBallastInput * ballastAccel + buoyTrimAccel - relVy * (1.75f * rovDragScale + quadDrag)
        val az = fwdZ * smoothThrottleInput * thrustAccel - relVz * (1.55f * rovDragScale + quadDrag)

        velX += ax * dt
        velY += ay * dt
        velZ += az * dt
        posX += velX * dt
        posY += velY * dt
        posZ += velZ * dt

        // Solid collisions with SS Salish Star hull/bridge, Coral Arch, Megafauna & Multiplayer Peers
        resolveSubmersibleCollisions()

        // Clamp between ocean surface (-1.2 m) and 1.6 m above local seafloor!
        val floorY = seafloorAt(posX, posZ) + 1.65f
        if (posY < floorY) {
            posY = floorY
            if (velY < 0f) velY = 0f
        }
        if (posY > -1.2f) {
            posY = -1.2f
            if (velY > 0f) velY = 0f
        }

        depthMeters = (-posY).coerceAtLeast(0f)
        pressureKpa = fluidSolver.localTotalPressureKpa
        pressureAtm = pressureKpa / 101.325f
        waterTempC = fluidSolver.localWaterTempC
        currentVelX = curU
        currentVelZ = curW
        currentSpeedMps = fluidSolver.localCurrentSpeedMps
        val tideWave = sin(simTimeSec * 0.08f)
        tidePhaseLabel = when {
            depthMeters >= 42f -> "ABYSSAL DRIFT"
            tideWave > 0.25f -> "FLOOD TIDE"
            tideWave < -0.25f -> "EBB TIDE"
            else -> "SLACK TIDE"
        }
        speedKnots = sqrt(velX * velX + velY * velY + velZ * velZ) * 1.94384f

        // Check wreck & reef archaeological discovery proximity
        var bestD = 9999f
        var bestTitle = discoverySites[0].title
        for (i in discoverySites.indices) {
            val s = discoverySites[i]
            val dx = s.wx - posX; val dy = s.wy - posY; val dz = s.wz - posZ
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            if (dist < 13.5f) discoveredFlags[i] = true
            if (dist < bestD) {
                bestD = dist
                bestTitle = s.title
            }
        }
        nearestSiteDistM = bestD
        nearestSiteTitle = bestTitle

        // Organic Coral Reef Calcification & Branching Growth over simulation time
        reefGrowthMaturity = (reefGrowthMaturity + 0.0042f * dt).coerceIn(0.70f, 1.45f)

        // Step True 3D Reynolds Boids Schooling Reef Fish (Separation + Velocity Alignment + School Cohesion + Predator/Sub Avoidance)
        for (i in 0 until FISH_COUNT) {
            val sp = fishSpecies[i]
            val xi = fishX[i]; val yi = fishY[i]; val zi = fishZ[i]
            var sepX = 0f; var sepY = 0f; var sepZ = 0f
            var aliX = 0f; var aliY = 0f; var aliZ = 0f
            var cohX = 0f; var cohY = 0f; var cohZ = 0f
            var schoolNeighbors = 0

            for (j in 0 until FISH_COUNT) {
                if (j == i) continue
                val dx = xi - fishX[j]
                val dy = yi - fishY[j]
                val dz = zi - fishZ[j]
                val d2 = dx * dx + dy * dy + dz * dz
                if (d2 < 2.25f && d2 > 1.0e-5f) {
                    val invD = 1.0f / sqrt(d2)
                    val rep = (1.5f - 1.0f / invD).coerceAtLeast(0f) * invD
                    sepX += dx * rep
                    sepY += dy * rep
                    sepZ += dz * rep
                }
                if (fishSpecies[j] == sp && d2 < 72.0f) {
                    aliX += fishVx[j]
                    aliY += fishVy[j]
                    aliZ += fishVz[j]
                    cohX += fishX[j]
                    cohY += fishY[j]
                    cohZ += fishZ[j]
                    schoolNeighbors++
                }
            }

            var axB = sepX * 4.4f
            var ayB = sepY * 4.0f
            var azB = sepZ * 4.4f

            if (schoolNeighbors > 0) {
                val invN = 1.0f / schoolNeighbors.toFloat()
                axB += (aliX * invN - fishVx[i]) * 1.85f
                ayB += (aliY * invN - fishVy[i]) * 1.65f
                azB += (aliZ * invN - fishVz[i]) * 1.85f

                axB += (cohX * invN - xi) * 0.72f
                ayB += (cohY * invN - yi) * 0.68f
                azB += (cohZ * invN - zi) * 0.72f
            }

            // Gentle reef habitat patrol attractor per species school so schools weave gracefully over coral arches & kelp cove
            val habPhase = simTimeSec * 0.22f + sp * 2.094f
            val habX = when (sp) {
                0 -> -9f + cos(habPhase) * 14f
                1 -> 6f + sin(habPhase * 0.85f) * 16f
                else -> -21f + cos(habPhase * 1.1f) * 9f
            }
            val habZ = when (sp) {
                0 -> 22f + sin(habPhase) * 13f
                1 -> 34f + cos(habPhase * 0.85f) * 14f
                else -> 9f + sin(habPhase * 1.1f) * 9f
            }
            val floorY = seafloorAt(xi, zi)
            val habY = (floorY + (if (sp == 2) 2.8f else 4.6f)).coerceIn(-26f, -2.2f)
            axB += (habX - xi) * 0.28f
            ayB += (habY - yi) * 0.85f
            azB += (habZ - zi) * 0.28f

            // Floodlight Curiosity vs Proximity/Sonar Startle & Whale Avoidance
            val dSubX = xi - posX; val dSubY = yi - posY; val dSubZ = zi - posZ
            val dSub2 = dSubX * dSubX + dSubY * dSubY + dSubZ * dSubZ
            val dSub = sqrt(dSub2).coerceAtLeast(0.1f)
            val dotToSubFwd = (-dSubX * fwdX - dSubY * fwdY - dSubZ * fwdZ) / dSub
            val subSlow = speedKnots < 2.2f
            if (dSub < 5.8f || (!subSlow && dSub < 11.5f) || (sonarPingAgeSec < 2.5f && dSub < 18.0f)) {
                val invS = 1.0f / dSub
                axB += dSubX * invS * 7.8f
                ayB += dSubY * invS * 4.8f
                azB += dSubZ * invS * 7.8f
            } else if (floodlightsOn && dSub < 16.5f && dotToSubFwd > 0.48f) {
                val tangX = -dSubZ / dSub; val tangZ = dSubX / dSub
                axB += tangX * 2.4f - dSubX / dSub * 0.4f
                azB += tangZ * 2.4f - dSubZ / dSub * 0.4f
            }
            val dWhX = xi - whaleX; val dWhY = yi - whaleY; val dWhZ = zi - whaleZ
            val dWh2 = dWhX * dWhX + dWhY * dWhY + dWhZ * dWhZ
            if (dWh2 < 121.0f && dWh2 > 0.01f) {
                val invW = 1.0f / sqrt(dWh2)
                axB += dWhX * invW * 8.2f
                ayB += dWhY * invW * 4.6f
                azB += dWhZ * invW * 8.2f
            }
            for (o in 0 until otterCount) {
                if (!otterActive[o]) continue
                val dox = xi - otterX[o]; val doy = yi - otterY[o]; val doz = zi - otterZ[o]
                val do2 = dox * dox + doy * doy + doz * doz
                if (do2 < 18.0f && do2 > 0.01f) {
                    val invO = 1.0f / sqrt(do2)
                    axB += dox * invO * 7.2f
                    ayB += doy * invO * 4.5f
                    azB += doz * invO * 7.2f
                }
            }

            // Seafloor & overhead surface boundary keeping
            if (yi < floorY + 1.35f) ayB += (floorY + 1.35f - yi) * 7.5f
            if (yi > -1.45f) ayB -= (yi - (-1.45f)) * 8.0f

            // Couple weakly to local Navier-Stokes ocean current
            fluidSolver.sampleOceanFluidAt(xi, yi, zi, simTimeSec, oceanSample5)
            fishVx[i] += (axB + oceanSample5[0] * 0.35f) * dt
            fishVy[i] += (ayB + oceanSample5[1] * 0.25f) * dt
            fishVz[i] += (azB + oceanSample5[2] * 0.35f) * dt

            val spd = sqrt(fishVx[i] * fishVx[i] + fishVy[i] * fishVy[i] + fishVz[i] * fishVz[i]).coerceAtLeast(1.0e-3f)
            val minSpd = 1.55f
            val maxSpd = 3.85f
            val clampedSpd = spd.coerceIn(minSpd, maxSpd)
            val sMul = clampedSpd / spd
            fishVx[i] *= sMul; fishVy[i] *= sMul; fishVz[i] *= sMul

            fishX[i] += fishVx[i] * dt
            fishY[i] = (fishY[i] + fishVy[i] * dt).coerceIn(floorY + 0.85f, -1.15f)
            fishZ[i] += fishVz[i] * dt

            val horizSpd = hypot(fishVx[i], fishVz[i]).coerceAtLeast(0.05f)
            fishHeading[i] = atan2(fishVx[i], fishVz[i])
            fishPitch[i] = atan2(fishVy[i], horizSpd).coerceIn(-0.65f, 0.65f)
            fishTailPhase[i] = (fishTailPhase[i] + (6.2f + clampedSpd * 2.35f) * dt) % (2.0f * PI.toFloat())
        }

        // Step Continuous 3D Sea Otters (`Enhydra lutris`) in the Shallow Kelp Cove so they remain visibly active!
        for (o in 0 until otterCount) {
            otterSplashAgeSec[o] = (otterSplashAgeSec[o] + dt).coerceAtMost(99f)
            otterSpinePhase[o] = (otterSpinePhase[o] + (if (otterPhase[o] >= 2) 6.4f else 2.4f) * dt) % (2.0f * PI.toFloat())
            otterActive[o] = true
            otterTimerSec[o] += dt
            val coveHomeX = -24.5f - o * 2.8f
            val coveHomeZ = 7.5f + o * 2.1f
            val distHome = hypot(otterX[o] - coveHomeX, otterZ[o] - coveHomeZ)
            if (distHome > 9.0f) {
                val targetHeading = atan2(coveHomeX - otterX[o], coveHomeZ - otterZ[o])
                val diff = atan2(sin(targetHeading - otterHeading[o]), cos(targetHeading - otterHeading[o]))
                otterHeading[o] += diff * min(1f, 2.5f * dt)
            }
            val distSubOtter = hypot(otterX[o] - posX, otterZ[o] - posZ)
            val subFastOrSonar = (distSubOtter < 5.5f && speedKnots > 2.2f) || (sonarPingAgeSec < 1.6f && distSubOtter < 12f)
            if (otterPhase[o] == 1 && subFastOrSonar) {
                otterPhase[o] = 2
                otterTimerSec[o] = 0f
                otterHasUrchin[o] = false
                otterHeading[o] = atan2(otterX[o] - posX, otterZ[o] - posZ)
            } else if (otterPhase[o] == 1 && distSubOtter in 4.8f..15.0f && abs(posY) < 9.5f) {
                val lookAng = atan2(posX - otterX[o], posZ - otterZ[o])
                val diffSub = atan2(sin(lookAng - otterHeading[o]), cos(lookAng - otterHeading[o]))
                otterHeading[o] += diffSub * min(1f, 3.2f * dt)
            }
            val coveFloor = seafloorAt(otterX[o], otterZ[o])
            when (otterPhase[o]) {
                1 -> {
                    // Floating & gently grooming on the surface before next dive (never vanishes!)
                    otterY[o] = -0.18f + sin(simTimeSec * 2.1f + o) * 0.06f
                    otterPitch[o] = 0.05f * sin(simTimeSec * 1.8f + o)
                    otterX[o] += sin(otterHeading[o]) * 0.35f * dt
                    otterZ[o] += cos(otterHeading[o]) * 0.35f * dt
                    if (otterTimerSec[o] >= 5.5f + o * 1.8f) {
                        otterPhase[o] = 2
                        otterTimerSec[o] = 0f
                        otterHasUrchin[o] = false
                        otterSplashAgeSec[o] = 0f
                        otterSplashX[o] = otterX[o]
                        otterSplashZ[o] = otterZ[o]
                    }
                }
                2 -> {
                    val diveSpd = 1.85f
                    otterPitch[o] += (-0.98f - otterPitch[o]) * min(1f, 3.6f * dt)
                    otterHeading[o] += 0.32f * sin(simTimeSec * 1.2f + o) * dt
                    otterX[o] += sin(otterHeading[o]) * cos(otterPitch[o]) * diveSpd * dt
                    otterZ[o] += cos(otterHeading[o]) * cos(otterPitch[o]) * diveSpd * dt
                    otterY[o] += sin(otterPitch[o]) * diveSpd * dt
                    val bSlot = ((simTimeSec * 15f).toInt() + o * 7) % BUBBLE_COUNT
                    if (otterTimerSec[o] < 3.5f) {
                        bubX[bSlot] = otterX[o] - sin(otterHeading[o]) * 0.35f
                        bubY[bSlot] = otterY[o] + 0.15f
                        bubZ[bSlot] = otterZ[o] - cos(otterHeading[o]) * 0.35f
                    }
                    if (otterY[o] <= coveFloor + 0.72f || otterTimerSec[o] >= 5.8f) {
                        otterY[o] = max(otterY[o], coveFloor + 0.68f)
                        otterPhase[o] = 3
                        otterTimerSec[o] = 0f
                    }
                }
                3 -> {
                    otterPitch[o] += (-0.12f - otterPitch[o]) * min(1f, 4.0f * dt)
                    otterHeading[o] += 0.85f * dt
                    otterX[o] += sin(otterHeading[o]) * 0.65f * dt
                    otterZ[o] += cos(otterHeading[o]) * 0.65f * dt
                    otterY[o] = seafloorAt(otterX[o], otterZ[o]) + 0.65f + 0.08f * sin(simTimeSec * 4.5f)
                    if (otterTimerSec[o] >= 2.0f) otterHasUrchin[o] = true
                    if (otterTimerSec[o] >= 3.8f) {
                        otterPhase[o] = 4
                        otterTimerSec[o] = 0f
                    }
                }
                else -> {
                    val ascSpd = 1.95f
                    otterPitch[o] += (0.96f - otterPitch[o]) * min(1f, 3.6f * dt)
                    otterX[o] += sin(otterHeading[o]) * cos(otterPitch[o]) * ascSpd * dt
                    otterZ[o] += cos(otterHeading[o]) * cos(otterPitch[o]) * ascSpd * dt
                    otterY[o] += sin(otterPitch[o]) * ascSpd * dt
                    if (otterY[o] >= -0.18f || otterTimerSec[o] >= 6.4f) {
                        otterY[o] = -0.18f
                        otterPitch[o] = 0f
                        otterSplashAgeSec[o] = 0f
                        otterSplashX[o] = otterX[o]
                        otterSplashZ[o] = otterZ[o]
                        // Remain visibly back-floating on the surface clutching sea urchin instead of disappearing!
                        otterActive[o] = true
                        otterPhase[o] = 1
                        otterTimerSec[o] = 0f
                    }
                }
            }
        }

        // Player-aware Giant Manta Ray
        val dMSub = sqrt((mantaX - posX) * (mantaX - posX) + (mantaY - posY) * (mantaY - posY) + (mantaZ - posZ) * (mantaZ - posZ))
        if (dMSub < 15.0f || (sonarPingAgeSec < 2.0f && dMSub < 22.0f)) {
            val awayM = atan2(mantaX - posX, mantaZ - posZ)
            val mDiff = atan2(sin(awayM - mantaHeading), cos(awayM - mantaHeading))
            mantaHeading += mDiff * min(1f, 2.2f * dt)
            mantaX += sin(mantaHeading) * 5.2f * dt
            mantaZ += cos(mantaHeading) * 5.2f * dt
            mantaY = (mantaY + 1.4f * dt).coerceIn(seafloorAt(mantaX, mantaZ) + 2.5f, -3.5f)
        } else {
            mantaHeading += 0.16f * dt
            val mHomeX = 4f + sin(mantaHeading) * 24f
            val mHomeZ = 36f + cos(mantaHeading) * 20f
            val mHomeY = -17.5f + sin(simTimeSec * 0.7f) * 2.4f
            mantaX += (mHomeX - mantaX) * min(1f, 1.8f * dt)
            mantaZ += (mHomeZ - mantaZ) * min(1f, 1.8f * dt)
            mantaY += (mHomeY - mantaY) * min(1f, 1.8f * dt)
        }

        // Player-aware Sea Turtle
        val dTSub = sqrt((turtleX - posX) * (turtleX - posX) + (turtleY - posY) * (turtleY - posY) + (turtleZ - posZ) * (turtleZ - posZ))
        if (dTSub < 12.0f || (sonarPingAgeSec < 1.8f && dTSub < 18.0f)) {
            val awayT = atan2(turtleX - posX, turtleZ - posZ)
            val tDiff = atan2(sin(awayT - turtleHeading), cos(awayT - turtleHeading))
            turtleHeading += tDiff * min(1f, 2.8f * dt)
            turtleX += sin(turtleHeading) * 3.4f * dt
            turtleZ += cos(turtleHeading) * 3.4f * dt
            turtleY = (turtleY + 0.8f * dt).coerceIn(seafloorAt(turtleX, turtleZ) + 1.8f, -3.2f)
        } else {
            turtleHeading -= 0.11f * dt
            val tHomeX = -12f + cos(turtleHeading) * 16f
            val tHomeZ = 24f + sin(turtleHeading) * 15f
            val tHomeY = (seafloorAt(tHomeX, tHomeZ) + 4.2f).coerceAtMost(-8f)
            turtleX += (tHomeX - turtleX) * min(1f, 1.6f * dt)
            turtleZ += (tHomeZ - turtleZ) * min(1f, 1.6f * dt)
            turtleY += (tHomeY - turtleY) * min(1f, 1.6f * dt)
        }

        // Patrolling Blacktip Reef Shark orbiting reef ridge & shipwreck
        val shAng = simTimeSec * 0.24f + 0.8f
        val pShX = sharkX; val pShZ = sharkZ
        sharkX = 6f + cos(shAng) * 20f
        sharkZ = 32f + sin(shAng) * 16f
        sharkY = (-14.5f + sin(simTimeSec * 0.65f) * 1.4f).coerceAtLeast(seafloorAt(sharkX, sharkZ) + 2.5f)
        if (hypot(sharkX - pShX, sharkZ - pShZ) > 0.002f) sharkHeading = atan2(sharkX - pShX, sharkZ - pShZ)

        // Player-aware Humpback Whale
        whaleOrbitAng = (whaleOrbitAng + 0.11f * dt) % (2.0f * PI.toFloat())
        var wTgtX = cos(whaleOrbitAng) * 34f
        var wTgtZ = 48f + sin(whaleOrbitAng) * 20f
        var wTgtY = -9.5f + sin(simTimeSec * 0.45f) * 1.8f
        val dxWhSub = whaleX - posX; val dyWhSub = whaleY - posY; val dzWhSub = whaleZ - posZ
        val dWhSub = sqrt(dxWhSub * dxWhSub + dyWhSub * dyWhSub + dzWhSub * dzWhSub).coerceAtLeast(0.5f)
        if (dWhSub < 24.0f || (sonarPingAgeSec < 2.2f && dWhSub < 34.0f)) {
            whalePlayerAware01 = (whalePlayerAware01 + 2.5f * dt).coerceAtMost(1.0f)
            val push = ((24.0f - dWhSub).coerceAtLeast(0f) / 24.0f) * 10.5f
            wTgtX += (dxWhSub / dWhSub) * push
            wTgtZ += (dzWhSub / dWhSub) * push
            wTgtY = (wTgtY + (dyWhSub / dWhSub) * 3.5f).coerceIn(seafloorAt(whaleX, whaleZ) + 4.5f, -4.5f)
        } else {
            whalePlayerAware01 = (whalePlayerAware01 - 0.8f * dt).coerceAtLeast(0f)
        }
        val prevWhX = whaleX; val prevWhZ = whaleZ
        whaleX += (wTgtX - whaleX) * min(1f, 1.6f * dt)
        whaleZ += (wTgtZ - whaleZ) * min(1f, 1.6f * dt)
        whaleY += (wTgtY - whaleY) * min(1f, 1.6f * dt)
        val whDx = whaleX - prevWhX; val whDz = whaleZ - prevWhZ
        whaleHeading = if (hypot(whDx, whDz) > 0.002f) atan2(whDx, whDz) else atan2(-sin(whaleOrbitAng) * 34f, cos(whaleOrbitAng) * 20f)

        // Player-aware Abyssal Giant Squid
        squidOrbitAng = (squidOrbitAng + 0.34f * dt) % (2.0f * PI.toFloat())
        var sTgtX = 46f + sin(squidOrbitAng) * 18f
        var sTgtZ = 88f + cos(squidOrbitAng * 0.82f) * 16f
        var sTgtY = -68f + sin(simTimeSec * 0.55f) * 4.5f
        val dSqSub = sqrt((squidX - posX) * (squidX - posX) + (squidY - posY) * (squidY - posY) + (squidZ - posZ) * (squidZ - posZ))
        if (dSqSub < 18.0f || (sonarPingAgeSec < 2.0f && dSqSub < 28.0f)) {
            val invSq = 1.0f / dSqSub.coerceAtLeast(0.5f)
            sTgtX += (squidX - posX) * invSq * 14f
            sTgtZ += (squidZ - posZ) * invSq * 14f
            sTgtY = (sTgtY + 4.5f).coerceIn(seafloorAt(squidX, squidZ) + 3.0f, -12.0f)
        }
        val pSqX = squidX; val pSqZ = squidZ
        squidX += (sTgtX - squidX) * min(1f, 2.2f * dt)
        squidZ += (sTgtZ - squidZ) * min(1f, 2.2f * dt)
        squidY += (sTgtY - squidY) * min(1f, 2.2f * dt)
        if (hypot(squidX - pSqX, squidZ - pSqZ) > 0.002f) squidHeading = atan2(squidX - pSqX, squidZ - pSqZ)

        // Player-aware Deep-Sea Anglerfish (lure hunting in darkness, floodlight recoil)
        for (a in 0 until 3) {
            var aTgtX = 36f + a * 18f + sin(simTimeSec * 0.25f + a * 2.1f) * 8f
            var aTgtZ = 72f + a * 16f + cos(simTimeSec * 0.21f + a) * 8f
            var aTgtY = (seafloorAt(aTgtX, aTgtZ) + 5.5f + a * 3.2f).coerceIn(-106f, -34f)
            val dAngSub = sqrt((anglerX[a] - posX) * (anglerX[a] - posX) + (anglerY[a] - posY) * (anglerY[a] - posY) + (anglerZ[a] - posZ) * (anglerZ[a] - posZ))
            if (floodlightsOn && dAngSub < 12.5f) {
                val invA = 1.0f / dAngSub.coerceAtLeast(0.5f)
                aTgtX += (anglerX[a] - posX) * invA * 9f
                aTgtZ += (anglerZ[a] - posZ) * invA * 9f
                anglerLurePulse01[a] = 0.25f
            } else if (!floodlightsOn && dAngSub in 4.5f..24.0f) {
                aTgtX += (posX - anglerX[a]) * 0.35f
                aTgtZ += (posZ - anglerZ[a]) * 0.35f
                aTgtY += (posY - anglerY[a]) * 0.35f
                anglerLurePulse01[a] = 0.72f + 0.28f * sin(simTimeSec * 5.2f + a)
            } else {
                anglerLurePulse01[a] = 0.48f + 0.25f * sin(simTimeSec * 2.4f + a)
            }
            val pAx = anglerX[a]; val pAz = anglerZ[a]
            anglerX[a] += (aTgtX - anglerX[a]) * min(1f, 1.8f * dt)
            anglerZ[a] += (aTgtZ - anglerZ[a]) * min(1f, 1.8f * dt)
            anglerY[a] += (aTgtY - anglerY[a]) * min(1f, 1.8f * dt)
            if (hypot(anglerX[a] - pAx, anglerZ[a] - pAz) > 0.002f) anglerHeading[a] = atan2(anglerX[a] - pAx, anglerZ[a] - pAz)
        }

        // Player-aware Bioluminescent Jellyfish (Navier-Stokes drift + bow wake deflection)
        for (j in 0 until 6) {
            var jTgtX = -18f + j * 14f + sin(simTimeSec * 0.28f + j * 1.4f) * 3.5f
            var jTgtZ = 16f + (j % 3) * 28f + cos(simTimeSec * 0.22f + j) * 3.0f
            var jTgtY = (-8f - j * 11f + sin(simTimeSec * 1.3f + j) * 1.2f).coerceAtLeast(seafloorAt(jTgtX, jTgtZ) + 2.5f)
            val dJSub = sqrt((jellyX[j] - posX) * (jellyX[j] - posX) + (jellyY[j] - posY) * (jellyY[j] - posY) + (jellyZ[j] - posZ) * (jellyZ[j] - posZ))
            if (dJSub < 7.0f) {
                val invJ = 1.0f / dJSub.coerceAtLeast(0.4f)
                jTgtX += (jellyX[j] - posX) * invJ * 4.2f
                jTgtY += (jellyY[j] - posY) * invJ * 2.4f
                jTgtZ += (jellyZ[j] - posZ) * invJ * 4.2f
            }
            jellyX[j] += (jTgtX - jellyX[j]) * min(1f, 1.5f * dt)
            jellyY[j] += (jTgtY - jellyY[j]) * min(1f, 1.5f * dt)
            jellyZ[j] += (jTgtZ - jellyZ[j]) * min(1f, 1.5f * dt)
        }

        // Player-aware Pod Dolphins (3E) & Harbor Seals (3F)
        for (di in 0 until 2) {
            val dAng = simTimeSec * 0.34f + di * 0.55f
            var dTgtX = -4f + cos(dAng) * (18f + di * 2.4f)
            var dTgtZ = 30f + sin(dAng) * (15f + di * 2.0f)
            var dTgtY = (-10.5f - di * 1.4f + sin(simTimeSec * 2.2f + di) * 1.2f).coerceAtLeast(seafloorAt(dTgtX, dTgtZ) + 2.0f)
            val dSub = sqrt((dolphinX[di] - posX) * (dolphinX[di] - posX) + (dolphinY[di] - posY) * (dolphinY[di] - posY) + (dolphinZ[di] - posZ) * (dolphinZ[di] - posZ))
            if (dSub < 12.0f || (sonarPingAgeSec < 2.0f && dSub < 19.0f)) {
                val invD = 1.0f / dSub.coerceAtLeast(0.4f)
                dTgtX += (dolphinX[di] - posX) * invD * 9.5f
                dTgtZ += (dolphinZ[di] - posZ) * invD * 9.5f
                dTgtY = (dTgtY + 2.4f).coerceIn(seafloorAt(dolphinX[di], dolphinZ[di]) + 1.8f, -1.8f)
            }
            val pDx = dolphinX[di]; val pDz = dolphinZ[di]
            dolphinX[di] += (dTgtX - dolphinX[di]) * min(1f, 2.0f * dt)
            dolphinY[di] += (dTgtY - dolphinY[di]) * min(1f, 2.0f * dt)
            dolphinZ[di] += (dTgtZ - dolphinZ[di]) * min(1f, 2.0f * dt)
            if (hypot(dolphinX[di] - pDx, dolphinZ[di] - pDz) > 0.002f) dolphinHeading[di] = atan2(dolphinX[di] - pDx, dolphinZ[di] - pDz)
        }
        for (si in 0 until 2) {
            val sAng = -simTimeSec * 0.42f + si * 3.1f
            var sTgtX = 10f + cos(sAng) * 11.5f
            var sTgtZ = 22f + sin(sAng) * 9.5f
            var sTgtY = (-18.5f + sin(simTimeSec * 1.8f + si) * 1.5f).coerceAtLeast(seafloorAt(sTgtX, sTgtZ) + 1.6f)
            val dSeal = sqrt((sealX[si] - posX) * (sealX[si] - posX) + (sealY[si] - posY) * (sealY[si] - posY) + (sealZ[si] - posZ) * (sealZ[si] - posZ))
            if (dSeal < 10.5f || (sonarPingAgeSec < 2.0f && dSeal < 16.5f)) {
                val invS = 1.0f / dSeal.coerceAtLeast(0.4f)
                sTgtX += (sealX[si] - posX) * invS * 7.8f
                sTgtZ += (sealZ[si] - posZ) * invS * 7.8f
                sTgtY = (sTgtY + 2.0f).coerceIn(seafloorAt(sealX[si], sealZ[si]) + 1.5f, -2.0f)
            }
            val pSx = sealX[si]; val pSz = sealZ[si]
            sealX[si] += (sTgtX - sealX[si]) * min(1f, 1.9f * dt)
            sealY[si] += (sTgtY - sealY[si]) * min(1f, 1.9f * dt)
            sealZ[si] += (sTgtZ - sealZ[si]) * min(1f, 1.9f * dt)
            if (hypot(sealX[si] - pSx, sealZ[si] - pSz) > 0.002f) sealHeading[si] = atan2(sealX[si] - pSx, sealZ[si] - pSz)
        }

        stepArticulateOctopusAndInkCloud(dt)

        // Clamp every mobile marine entity cleanly above local terrain footprint so sloped seafloor tiles never cut through models
        mantaY = mantaY.coerceIn(seafloorMaxInRadius(mantaX, mantaZ, 3.2f) + 2.1f, -1.5f)
        turtleY = turtleY.coerceIn(seafloorMaxInRadius(turtleX, turtleZ, 1.4f) + 1.4f, -1.2f)
        sharkY = sharkY.coerceIn(seafloorMaxInRadius(sharkX, sharkZ, 2.2f) + 2.2f, -1.8f)
        whaleY = whaleY.coerceIn(seafloorMaxInRadius(whaleX, whaleZ, 5.5f) + 4.2f, -4.5f)
        octoY = octoY.coerceIn(seafloorMaxInRadius(octoX, octoZ, 1.8f) + 1.15f, -1.4f)
        squidY = squidY.coerceIn(seafloorMaxInRadius(squidX, squidZ, 2.4f) + 2.6f, -3.5f)
        for (a in 0 until 3) {
            anglerY[a] = anglerY[a].coerceIn(seafloorMaxInRadius(anglerX[a], anglerZ[a], 1.3f) + 1.6f, -18.0f)
        }
        for (o in 0 until otterCount) {
            if (!otterActive[o]) continue
            val minOtterY = seafloorMaxInRadius(otterX[o], otterZ[o], 1.0f) + 1.0f
            otterY[o] = otterY[o].coerceAtLeast(minOtterY).coerceAtMost(-0.14f)
        }
        for (di in 0 until 2) {
            dolphinY[di] = dolphinY[di].coerceIn(seafloorMaxInRadius(dolphinX[di], dolphinZ[di], 1.6f) + 1.8f, -1.6f)
        }
        for (si in 0 until 2) {
            sealY[si] = sealY[si].coerceIn(seafloorMaxInRadius(sealX[si], sealZ[si], 1.5f) + 1.6f, -1.5f)
        }
        for (j in 0 until 6) {
            jellyY[j] = jellyY[j].coerceIn(seafloorMaxInRadius(jellyX[j], jellyZ[j], 1.0f) + 1.5f, -1.2f)
        }
        for (i in 0 until FISH_COUNT) {
            fishY[i] = fishY[i].coerceAtLeast(seafloorAt(fishX[i], fishZ[i]) + 0.85f)
        }

        for (b in 0 until BUBBLE_COUNT) {
            fluidSolver.sampleOceanFluidAt(bubX[b], bubY[b], bubZ[b], simTimeSec, oceanSample5)
            bubY[b] += (1.8f + (b % 3) * 0.65f + oceanSample5[1]) * dt
            bubX[b] += (oceanSample5[0] + sin(simTimeSec * 2.1f + b) * 0.25f) * dt
            bubZ[b] += oceanSample5[2] * dt
            if (bubY[b] > -1.0f) {
                bubY[b] = seafloorAt(bubX[b], bubZ[b]) + 0.5f
            }
        }

        SenviaMultiplayerNetEngine.publishLocalState(
            domain = "SEA",
            x = posX,
            y = posY,
            z = posZ,
            yaw = atan2(fwdX, fwdZ),
            pitch = atan2(fwdY, hypot(fwdX, fwdZ).coerceAtLeast(1e-4f)),
            roll = 0f,
            speed = sqrt(velX * velX + velY * velY + velZ * velZ),
            hpFrac = if (floodlightsOn) 1.0f else 0.85f,
            firing = sonarPingAgeSec < 0.35f,
        )
    }
}

class UnderwaterReefCanvasView(
    context: Context,
    val engine: UnderwaterReefShipwreckEngine,
    private val tf: Typeface,
) : View(context) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf }
    private val causticPath = Path()
    private val boatSkyRenderer = com.senvia.workspace.sky.SenviaSkyCanvasRenderer()
    private val boatSkyCam = com.senvia.workspace.sky.SkyCameraBasis()
    private val boatSkyParams = com.senvia.workspace.sky.SkyDrawParams()
    private val boatSkyCols9 = FloatArray(9)

    private val p0 = FloatArray(4)
    private val p1 = FloatArray(4)
    private val p2 = FloatArray(4)
    private val p3 = FloatArray(4)
    private val hudRect = RectF()
    private val leftPadRect = RectF()
    private val rightPadRect = RectF()

    private var camX = 0f; private var camY = -18f; private var camZ = -10f
    private var cFx = 0f; private var cFy = 0f; private var cFz = 1f
    private var cRx = 1f; private var cRy = 0f; private var cRz = 0f
    private var cUx = 0f; private var cUy = 1f; private var cUz = 0f

    private var leftPid = -1
    private var rightPid = -1
    private var leftNx = 0f; private var leftNy = 0f
    private var rightNx = 0f; private var rightNy = 0f
    private var lastFrameMs = 0L
    private val choreographer: android.view.Choreographer by lazy { android.view.Choreographer.getInstance() }
    private var vsyncRunning = false
    private var lastVsyncNs = 0L

    private val globalPauseListener: (Boolean) -> Unit = { isPaused ->
        if (isPaused) {
            choreographer.removeFrameCallback(vsyncFrameCallback)
        } else if (vsyncRunning && isAttachedToWindow) {
            lastFrameMs = SystemClock.uptimeMillis()
            lastVsyncNs = 0L
            choreographer.removeFrameCallback(vsyncFrameCallback)
            choreographer.postFrameCallback(vsyncFrameCallback)
        }
    }

    private val vsyncFrameCallback = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!vsyncRunning || !isAttachedToWindow || SenviaSimulatorConfig.simulationsPaused) {
                lastFrameMs = SystemClock.uptimeMillis()
                return
            }
            val targetFps = SenviaSimulatorConfig.targetFpsCached.nominalFps.coerceAtLeast(24)
            val minIntervalNs = (1000L / targetFps).coerceAtLeast(8L) * 1_000_000L
            if (lastVsyncNs == 0L || (frameTimeNanos - lastVsyncNs) >= minIntervalNs) {
                lastVsyncNs = frameTimeNanos
                invalidate()
            }
            choreographer.postFrameCallback(this)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastFrameMs = SystemClock.uptimeMillis()
        lastVsyncNs = 0L
        vsyncRunning = true
        SenviaSimulatorConfig.registerSimPauseListener(globalPauseListener)
        choreographer.removeFrameCallback(vsyncFrameCallback)
        if (!SenviaSimulatorConfig.simulationsPaused) choreographer.postFrameCallback(vsyncFrameCallback)
    }

    override fun onDetachedFromWindow() {
        vsyncRunning = false
        SenviaSimulatorConfig.unregisterSimPauseListener(globalPauseListener)
        choreographer.removeFrameCallback(vsyncFrameCallback)
        super.onDetachedFromWindow()
    }

    private fun ensurePadRectsReady(w: Float, h: Float, d: Float) {
        if (leftPadRect.width() > 8f && rightPadRect.width() > 8f) return
        val resp = SenviaResponsiveMetrics.of(context)
        val padSize = (min(w * 0.34f, 148f * d * (resp.controlScale / 1.25f))).coerceIn(110f * d, 178f * d)
        val margin = 12f * d
        leftPadRect.set(margin, h - padSize - margin, margin + padSize, h - margin)
        rightPadRect.set(w - padSize - margin, h - padSize - margin, w - margin, h - margin)
    }

    private fun shapeSubStickAxis(v: Float): Float {
        val a = abs(v)
        if (a < 0.055f) return 0f
        val norm = ((a - 0.055f) / 0.945f).coerceIn(0f, 1f)
        val curved = 0.55f * norm + 0.45f * norm * norm
        return if (v >= 0f) curved else -curved
    }

    private fun syncCombinedSubmersibleControls() {
        val lx = shapeSubStickAxis(leftNx)
        val ly = shapeSubStickAxis(leftNy)
        val rx = shapeSubStickAxis(rightNx)
        val ry = shapeSubStickAxis(rightNy)
        // Left Stick: Forward/Reverse Propulsion (-ly) + Rudder Yaw (lx)
        // Right Stick: Vertical Ballast Climb/Dive (-ry) + Pitch Trim + Dual-Stick Yaw Look/Turn Assist (rx)!
        engine.throttleInput = (-ly).coerceIn(-1f, 1f)
        engine.ballastVerticalInput = (-ry).coerceIn(-1f, 1f)
        engine.pitchTrimInput = (-ry * 0.42f).coerceIn(-0.6f, 0.6f)
        engine.yawInput = (lx + rx * 0.88f).coerceIn(-1f, 1f)
    }

    private var lookPid: Int = -1
    private var lookDownX: Float = 0f
    private var lookDownY: Float = 0f
    private var lookLastX: Float = 0f
    private var lookLastY: Float = 0f
    private var lookDragged: Boolean = false
    private val basisTmp9 = FloatArray(9)

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 10f || h <= 10f) return false
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        ensurePadRectsReady(w, h, d)
        parent?.requestDisallowInterceptTouchEvent(true)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val pid = event.getPointerId(idx)
                val px = event.getX(idx); val py = event.getY(idx)
                val padMargin = 26f * d
                val inPadZone = py >= (leftPadRect.top - padMargin)
                val inLeftPad = leftPid == -1 && inPadZone &&
                    px in (leftPadRect.left - padMargin)..(leftPadRect.right + padMargin) &&
                    py in (leftPadRect.top - padMargin)..(leftPadRect.bottom + padMargin)
                val inRightPad = rightPid == -1 && inPadZone &&
                    px in (rightPadRect.left - padMargin)..(rightPadRect.right + padMargin) &&
                    py in (rightPadRect.top - padMargin)..(rightPadRect.bottom + padMargin)
                if (inLeftPad) {
                    this.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    leftPid = pid
                    applyPad(true, px, py)
                } else if (inRightPad) {
                    this.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    rightPid = pid
                    applyPad(false, px, py)
                } else if (lookPid == -1) {
                    lookPid = pid
                    lookDownX = px; lookDownY = py
                    lookLastX = px; lookLastY = py
                    lookDragged = false
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                var updated = false
                for (i in 0 until event.pointerCount) {
                    val pid = event.getPointerId(i)
                    val px = event.getX(i); val py = event.getY(i)
                    if (pid == leftPid) {
                        applyPad(true, px, py)
                        updated = true
                    } else if (pid == rightPid) {
                        applyPad(false, px, py)
                        updated = true
                    } else if (pid == lookPid) {
                        val dx = px - lookLastX
                        val dy = py - lookLastY
                        if (abs(px - lookDownX) + abs(py - lookDownY) > 10f * d) {
                            lookDragged = true
                        }
                        lookLastX = px; lookLastY = py
                        engine.lookDragActive = true
                        engine.lookYawOffsetRad = (engine.lookYawOffsetRad + dx * 0.0055f).coerceIn(-2.2f, 2.2f)
                        engine.lookPitchOffsetRad = (engine.lookPitchOffsetRad - dy * 0.0045f).coerceIn(-1.05f, 1.05f)
                        updated = true
                    }
                }
                if (updated) invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val pid = event.getPointerId(event.actionIndex)
                val isCancel = event.actionMasked == MotionEvent.ACTION_CANCEL
                if (isCancel || pid == leftPid) {
                    leftPid = -1; leftNx = 0f; leftNy = 0f
                }
                if (isCancel || pid == rightPid) {
                    rightPid = -1; rightNx = 0f; rightNy = 0f
                }
                if (isCancel || pid == lookPid) {
                    if (!isCancel && !lookDragged) {
                        proj(engine.octoX, engine.octoY, engine.octoZ, w, h, p0)
                        val tapNearOcto = p0[3] > 0.8f && hypot(lookDownX - p0[0], lookDownY - p0[1]) <= 64f * d
                        if (tapNearOcto) {
                            engine.triggerOctopusInkEscape()
                        } else {
                            engine.triggerSonarPing()
                        }
                    }
                    lookPid = -1
                    engine.lookDragActive = false
                }
                syncCombinedSubmersibleControls()
                if (leftPid == -1 && rightPid == -1 && lookPid == -1) parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun applyPad(isLeft: Boolean, px: Float, py: Float) {
        val r = if (isLeft) leftPadRect else rightPadRect
        if (r.width() <= 4f) return
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val halfW = (r.width() * 0.43f).coerceAtLeast(14f)
        val halfH = (r.height() * 0.43f).coerceAtLeast(14f)
        // Permit smooth thumb drift up to 1/3 screen width/height off the pad while maintaining crisp deflection
        val driftX = (px - r.centerX()).coerceIn(-(halfW + w / 3.0f), halfW + w / 3.0f)
        val driftY = (py - r.centerY()).coerceIn(-(halfH + h / 3.0f), halfH + h / 3.0f)
        val nx = (driftX / halfW).coerceIn(-1f, 1f)
        val ny = (driftY / halfH).coerceIn(-1f, 1f)
        if (isLeft) {
            leftNx = nx; leftNy = ny
        } else {
            rightNx = nx; rightNy = ny
        }
        syncCombinedSubmersibleControls()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        SenviaSimulatorConfig.applySoftwareCanvasAa(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 8f || h <= 8f) return
        hudPaint.typeface = com.senvia.workspace.config.SenviaPreferences.activeTypeface(context)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)

        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrameMs == 0L) 0.016f else ((now - lastFrameMs).coerceIn(4L, 60L) / 1000f)
        lastFrameMs = now
        engine.stepUnderwaterPhysics(dt)
        val subSpd = sqrt(engine.velX * engine.velX + engine.velY * engine.velY + engine.velZ * engine.velZ)
        SimProceduralSoundEngine.updateUnderseaTelemetry(
            thrust01 = max(abs(engine.throttleInput), abs(engine.ballastVerticalInput)),
            speedMps = subSpd,
            depthMeters = -engine.posY,
        )

        // Hydrothermal Reef Vent Updraft Buoyancy when Submersible passes over (-15.5, *, 30.0)
        val dvx = engine.posX - (-15.5f)
        val dvz = engine.posZ - 30.0f
        if (dvx * dvx + dvz * dvz < 18.0f) {
            engine.velY += 0.42f * dt
        }

        if (engine.surfaceBoatingMode) {
            if (openGlOverlayOnlyMode) {
                onRequestGlRender?.invoke()
            } else {
                drawSalishBoatingScene(canvas, w, h, d)
            }
            drawBoatingHudOverlay(canvas, w, h, d)
            return
        }

        setupSubCamera()
        seafloorZBuf.fill(Float.MAX_VALUE)

        if (openGlOverlayOnlyMode) {
            onRequestGlRender?.invoke()
            drawSubmersibleLightsAndHud(canvas, w, h, d)
            return
        }

        // 1. Beer-Lambert Depth-Attenuated Ocean Column & Dancing Overhead Sun-Caustic Shafts
        val fogArgb = drawOceanWaterColumnAndCaustics(canvas, w, h, d)

        // 2. Rounded Coral Canyon Seafloor, Staghorn & Brain Coral Reefs, and Swaying Giant Kelp
        drawSeafloorReefsAndKelp(canvas, w, h, d, fogArgb)

        // 3. Explorable 3D Sunken Shipwreck `SS Salish Star` (Hull, Ribs, Cargo Hold, Bridge, Masts, Portholes)
        drawSunkenShipwreckSalishStar(canvas, w, h, d, fogArgb)

        // 4. Marine Fauna (Boids Schooling Reef Fish, Undulating Manta Ray & Green Sea Turtle) + 3D Bubbles
        drawMarineFaunaAndBubbles(canvas, w, h, d, fogArgb)

        // 4A. World-Anchored 3D Marine Snow, Depth-Specific Abyssal Fauna (Anglerfish, Giant Squid, Jellyfish, Hydrothermal Chimneys) & Abyssal Vignette
        drawMarineSnowAndBiolumPlankton3D(canvas, w, h, d)
        drawDeepSeaAbyssalFaunaAndVents(canvas, w, h, d, fogArgb)

        // 4B. Camera-in-Ink Volumetric Black-Fog Immersion Veil when swimming inside Octopus Ink Cloud
        val camInkFog = engine.computeInkBlackFogImmersionAt(camX, camY, camZ)
        if (camInkFog > 0.015f) {
            fillPaint.shader = null
            fillPaint.color = Color.argb((camInkFog * 236f).toInt().coerceIn(0, 238), 5, 6, 10)
            canvas.drawRect(0f, 0f, w, h, fillPaint)
        }

        // 5. Submersible Floodlight Cones, Chase Hull / Dome Bezel, Active Sonar Bathymetry & Controls
        drawSubmersibleLightsAndHud(canvas, w, h, d)
    }

    private fun setupSubCamera() {
        var bFx: Float; var bFy: Float; var bFz: Float
        var bRx: Float; var bRy: Float; var bRz: Float
        var bUx: Float; var bUy: Float; var bUz: Float
        when (engine.cameraMode) {
            SubCameraMode.SUB_DOME_VIEW -> {
                bFx = engine.fwdX; bFy = engine.fwdY; bFz = engine.fwdZ
                bRx = engine.rightX; bRy = engine.rightY; bRz = engine.rightZ
                bUx = engine.upX; bUy = engine.upY; bUz = engine.upZ
                engine.applyFreeLookRotation(bFx, bFy, bFz, bRx, bRy, bRz, bUx, bUy, bUz, basisTmp9)
                cFx = basisTmp9[0]; cFy = basisTmp9[1]; cFz = basisTmp9[2]
                cRx = basisTmp9[3]; cRy = basisTmp9[4]; cRz = basisTmp9[5]
                cUx = basisTmp9[6]; cUy = basisTmp9[7]; cUz = basisTmp9[8]
                camX = engine.posX; camY = engine.posY; camZ = engine.posZ
            }
            SubCameraMode.CHASE_SUBMERSIBLE -> {
                bFx = engine.fwdX; bFy = engine.fwdY; bFz = engine.fwdZ
                bRx = engine.rightX; bRy = engine.rightY; bRz = engine.rightZ
                bUx = engine.upX; bUy = engine.upY; bUz = engine.upZ
                engine.applyFreeLookRotation(bFx, bFy, bFz, bRx, bRy, bRz, bUx, bUy, bUz, basisTmp9)
                cFx = basisTmp9[0]; cFy = basisTmp9[1]; cFz = basisTmp9[2]
                cRx = basisTmp9[3]; cRy = basisTmp9[4]; cRz = basisTmp9[5]
                cUx = basisTmp9[6]; cUy = basisTmp9[7]; cUz = basisTmp9[8]
                val chaseDist = 9.5f
                camX = engine.posX - cFx * chaseDist + cUx * 2.2f
                camY = (engine.posY - cFy * chaseDist + cUy * 2.2f).coerceIn(engine.seafloorAt(engine.posX, engine.posZ) + 0.85f, -0.35f)
                camZ = engine.posZ - cFz * chaseDist + cUz * 2.2f
            }
            SubCameraMode.WRECK_SURVEY -> {
                camX = -26f; camY = -19f; camZ = 18f
                val dx = 0f - camX; val dy = -31f - camY; val dz = 41f - camZ
                val fl = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-4f)
                bFx = dx / fl; bFy = dy / fl; bFz = dz / fl
                var rx = bFz; var rz = -bFx
                val rl = sqrt(rx * rx + rz * rz).coerceAtLeast(1e-4f)
                rx /= rl; rz /= rl
                bRx = rx; bRy = 0f; bRz = rz
                bUx = -bRz * bFy
                bUy = bRz * bFx - bRx * bFz
                bUz = bRx * bFy
                engine.applyFreeLookRotation(bFx, bFy, bFz, bRx, bRy, bRz, bUx, bUy, bUz, basisTmp9)
                cFx = basisTmp9[0]; cFy = basisTmp9[1]; cFz = basisTmp9[2]
                cRx = basisTmp9[3]; cRy = basisTmp9[4]; cRz = basisTmp9[5]
                cUx = basisTmp9[6]; cUy = basisTmp9[7]; cUz = basisTmp9[8]
            }
        }
    }

    private val clipInX = FloatArray(8)
    private val clipInY = FloatArray(8)
    private val clipInZ = FloatArray(8)
    private val clipInCol = IntArray(8)
    private val clipOutX = FloatArray(8)
    private val clipOutY = FloatArray(8)
    private val clipOutZ = FloatArray(8)
    private val clipOutCol = IntArray(8)
    private val clipScrX = FloatArray(8)
    private val clipScrY = FloatArray(8)
    private val zBufCols = 96
    private val zBufRows = 64
    private val seafloorZBuf = FloatArray(zBufCols * zBufRows)

    private fun writeSeafloorTileDepth(
        x0: Float, y00: Float, z0: Float,
        x1: Float, y10: Float, y11: Float, y01: Float, z1: Float,
        dAvg: Float, w: Float, h: Float,
    ) {
        if (w <= 4f || h <= 4f || dAvg <= 0.45f) return
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var validCorners = 0
        var maxCornerD = dAvg
        proj(x0, y00, z0, w, h, p4)
        if (p4[3] > 0.45f) {
            if (p4[0] < minX) minX = p4[0]; if (p4[0] > maxX) maxX = p4[0]
            if (p4[1] < minY) minY = p4[1]; if (p4[1] > maxY) maxY = p4[1]
            if (p4[3] > maxCornerD) maxCornerD = p4[3]
            validCorners++
        }
        proj(x1, y10, z0, w, h, p4)
        if (p4[3] > 0.45f) {
            if (p4[0] < minX) minX = p4[0]; if (p4[0] > maxX) maxX = p4[0]
            if (p4[1] < minY) minY = p4[1]; if (p4[1] > maxY) maxY = p4[1]
            if (p4[3] > maxCornerD) maxCornerD = p4[3]
            validCorners++
        }
        proj(x1, y11, z1, w, h, p4)
        if (p4[3] > 0.45f) {
            if (p4[0] < minX) minX = p4[0]; if (p4[0] > maxX) maxX = p4[0]
            if (p4[1] < minY) minY = p4[1]; if (p4[1] > maxY) maxY = p4[1]
            if (p4[3] > maxCornerD) maxCornerD = p4[3]
            validCorners++
        }
        proj(x0, y01, z1, w, h, p4)
        if (p4[3] > 0.45f) {
            if (p4[0] < minX) minX = p4[0]; if (p4[0] > maxX) maxX = p4[0]
            if (p4[1] < minY) minY = p4[1]; if (p4[1] > maxY) maxY = p4[1]
            if (p4[3] > maxCornerD) maxCornerD = p4[3]
            validCorners++
        }
        if (validCorners < 2 || maxX < 0f || minX > w || maxY < 0f || minY > h) return
        val c0 = ((minX / w) * (zBufCols - 1)).toInt().coerceIn(0, zBufCols - 1)
        val c1 = ((maxX / w) * (zBufCols - 1)).toInt().coerceIn(0, zBufCols - 1)
        val r0 = ((minY / h) * (zBufRows - 1)).toInt().coerceIn(0, zBufRows - 1)
        val r1 = ((maxY / h) * (zBufRows - 1)).toInt().coerceIn(0, zBufRows - 1)
        val tileDepthWrite = maxOf(dAvg, (dAvg + maxCornerD) * 0.5f)
        for (ry in r0..r1) {
            val rowOff = ry * zBufCols
            for (cx in c0..c1) {
                val idx = rowOff + cx
                if (tileDepthWrite < seafloorZBuf[idx]) seafloorZBuf[idx] = tileDepthWrite
            }
        }
    }

    private fun isOccludedBySeafloor(sx: Float, sy: Float, camDepthM: Float, w: Float, h: Float, biasM: Float = 0.35f): Boolean {
        if (w <= 4f || h <= 4f || camDepthM <= 0.45f) return false
        if (sx < 0f || sx >= w || sy < 0f || sy >= h) return false
        val col = ((sx / w) * (zBufCols - 1)).toInt().coerceIn(0, zBufCols - 1)
        val row = ((sy / h) * (zBufRows - 1)).toInt().coerceIn(0, zBufRows - 1)
        val floorD = seafloorZBuf[row * zBufCols + col]
        return floorD < Float.MAX_VALUE * 0.5f && camDepthM > floorD + biasM
    }

    private fun proj(wx: Float, wy: Float, wz: Float, w: Float, h: Float, out: FloatArray) {
        val rx = wx - camX
        val ry = wy - camY
        val rz = wz - camZ
        val depth = rx * cFx + ry * cFy + rz * cFz
        if (depth <= 0.45f) {
            out[0] = -9999f
            out[1] = -9999f
            out[2] = 0f
            out[3] = -1f
            return
        }
        val xCam = rx * cRx + ry * cRy + rz * cRz
        val yCam = rx * cUx + ry * cUy + rz * cUz
        val focal = min(w, h) * 0.84f
        val invZ = focal / depth
        out[0] = w * 0.5f + xCam * invZ
        out[1] = h * 0.5f - yCam * invZ
        out[2] = invZ
        out[3] = depth
    }

    /**
     * Clips a 3D world-space polygon (3 or 4 vertices) against the camera near plane (`z_near = 0.45m`)
     * before perspective projection, preventing behind-camera / near-camera vertices from ever producing
     * flashing screen-spanning triangles while keeping nearby seafloor & wreck geometry seamless.
     */
    private fun pushNearClippedPolygon3D(
        vertCount: Int,
        w: Float,
        h: Float,
    ): Float {
        val zNear = 0.45f
        var outCount = 0
        for (idx in 0 until vertCount) {
            val nxt = (idx + 1) % vertCount
            val ax = clipInX[idx]; val ay = clipInY[idx]; val az = clipInZ[idx]; val ac = clipInCol[idx]
            val bx = clipInX[nxt]; val by = clipInY[nxt]; val bz = clipInZ[nxt]; val bc = clipInCol[nxt]
            val aIn = az >= zNear
            val bIn = bz >= zNear
            if (aIn && bIn) {
                if (outCount < 8) {
                    clipOutX[outCount] = bx; clipOutY[outCount] = by; clipOutZ[outCount] = bz; clipOutCol[outCount] = bc
                    outCount++
                }
            } else if (aIn && !bIn) {
                val denom = (az - bz).coerceAtLeast(1e-4f)
                val t = ((az - zNear) / denom).coerceIn(0f, 1f)
                if (outCount < 8) {
                    clipOutX[outCount] = ax + (bx - ax) * t
                    clipOutY[outCount] = ay + (by - ay) * t
                    clipOutZ[outCount] = zNear
                    clipOutCol[outCount] = blendColor(ac, bc, t)
                    outCount++
                }
            } else if (!aIn && bIn) {
                val denom = (bz - az).coerceAtLeast(1e-4f)
                val t = ((zNear - az) / denom).coerceIn(0f, 1f)
                if (outCount < 8) {
                    clipOutX[outCount] = ax + (bx - ax) * t
                    clipOutY[outCount] = ay + (by - ay) * t
                    clipOutZ[outCount] = zNear
                    clipOutCol[outCount] = blendColor(ac, bc, t)
                    outCount++
                }
                if (outCount < 8) {
                    clipOutX[outCount] = bx; clipOutY[outCount] = by; clipOutZ[outCount] = bz; clipOutCol[outCount] = bc
                    outCount++
                }
            }
        }
        if (outCount < 3) return -1f
        val focal = min(w, h) * 0.84f
        var minSx = 1e9f; var maxSx = -1e9f
        var minSy = 1e9f; var maxSy = -1e9f
        var zSum = 0f
        for (k in 0 until outCount) {
            val invZ = focal / clipOutZ[k].coerceAtLeast(zNear)
            val sx = (w * 0.5f + clipOutX[k] * invZ).coerceIn(-w * 2.5f, w * 3.5f)
            val sy = (h * 0.5f - clipOutY[k] * invZ).coerceIn(-h * 2.5f, h * 3.5f)
            clipScrX[k] = sx
            clipScrY[k] = sy
            if (sx < minSx) minSx = sx
            if (sx > maxSx) maxSx = sx
            if (sy < minSy) minSy = sy
            if (sy > maxSy) maxSy = sy
            zSum += clipOutZ[k]
        }
        if (maxSx < -120f || minSx > w + 120f || maxSy < -120f || minSy > h + 120f) return -1f
        for (k in 1 until (outCount - 1)) {
            GrovePiTessellationMath.pushTriangle(
                clipScrX[0], clipScrY[0], clipOutCol[0],
                clipScrX[k], clipScrY[k], clipOutCol[k],
                clipScrX[k + 1], clipScrY[k + 1], clipOutCol[k + 1],
            )
        }
        return zSum / outCount.toFloat()
    }

    private fun setClipWorldVertex(slot: Int, wx: Float, wy: Float, wz: Float, col: Int): Float {
        val rx = wx - camX
        val ry = wy - camY
        val rz = wz - camZ
        val zc = rx * cFx + ry * cFy + rz * cFz
        clipInX[slot] = rx * cRx + ry * cRy + rz * cRz
        clipInY[slot] = rx * cUx + ry * cUy + rz * cUz
        clipInZ[slot] = zc
        clipInCol[slot] = col
        return zc
    }

    private fun pushNearClippedWorldQuad(
        x0: Float, y0: Float, z0: Float, c0: Int,
        x1: Float, y1: Float, z1: Float, c1: Int,
        x2: Float, y2: Float, z2: Float, c2: Int,
        x3: Float, y3: Float, z3: Float, c3: Int,
        w: Float, h: Float,
    ): Float {
        val d0 = setClipWorldVertex(0, x0, y0, z0, c0)
        val d1 = setClipWorldVertex(1, x1, y1, z1, c1)
        val d2 = setClipWorldVertex(2, x2, y2, z2, c2)
        val d3 = setClipWorldVertex(3, x3, y3, z3, c3)
        if (d0 < 0.45f && d1 < 0.45f && d2 < 0.45f && d3 < 0.45f) return -1f
        return pushNearClippedPolygon3D(4, w, h)
    }

    private val octoArmSx = FloatArray(8 * 9)
    private val octoArmSy = FloatArray(8 * 9)
    private val octoArmVis = BooleanArray(8 * 9)
    private val webSkirtPath = Path()

    private fun drawSingleInkBillow3D(canvas: Canvas, idx: Int, w: Float, h: Float, d: Float) {
        proj(engine.inkX[idx], engine.inkY[idx], engine.inkZ[idx], w, h, p1)
        if (p1[3] <= 0.45f || p1[3] > 78f) return
        val radPx = (engine.inkRadiusM[idx] * p1[2]).coerceIn(6f * d, w * 0.72f)
        if (p1[0] + radPx * 1.4f < 0f || p1[0] - radPx * 1.4f > w ||
            p1[1] + radPx * 1.4f < 0f || p1[1] - radPx * 1.4f > h
        ) return

        val lifeFrac = (engine.inkAgeSec[idx] / engine.inkMaxLifeSec[idx].coerceAtLeast(0.5f)).coerceIn(0f, 1f)
        // High optical density during escape (0..65% lifetime stays near-opaque 235..250 alpha to genuinely cover escape!)
        val fadeCurve = if (lifeFrac < 0.58f) 1.0f else (1.0f - (lifeFrac - 0.58f) / 0.42f).coerceIn(0f, 1f)
        val coreAlpha = (248f * fadeCurve).toInt().coerceIn(0, 250)
        if (coreAlpha <= 6) return

        // Soft Black-Melanin Volumetric Fog Cloud (diffusing RadialGradient black fog instead of hard circles!)
        val fogRad = (radPx * 1.32f).coerceAtLeast(8f * d)
        val midAlpha = (coreAlpha * 0.68f).toInt().coerceIn(0, 232)
        val mistAlpha = (coreAlpha * 0.28f).toInt().coerceIn(0, 140)
        val swirl = engine.simTimeSec * 0.65f + idx * 1.37f
        for (lobe in 0 until 3) {
            val ang = swirl + lobe * 2.094395f
            val lx = p1[0] + cos(ang) * radPx * 0.32f
            val ly = p1[1] + sin(ang) * radPx * 0.26f
            val lRad = fogRad * 0.86f
            fillPaint.shader = RadialGradient(
                lx, ly, lRad,
                intArrayOf(
                    Color.argb(midAlpha, 7, 8, 12),
                    Color.argb(mistAlpha, 10, 12, 18),
                    0x0007080C,
                ),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(lx, ly, lRad, fillPaint)
        }
        fillPaint.shader = RadialGradient(
            p1[0], p1[1], fogRad,
            intArrayOf(
                Color.argb(coreAlpha, 5, 6, 10),
                Color.argb(midAlpha, 8, 10, 15),
                0x0005060A,
            ),
            floatArrayOf(0f, 0.56f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(p1[0], p1[1], fogRad, fillPaint)
        fillPaint.shader = null
    }

    private fun drawArticulateOctopusAndEscapeInkCloud(canvas: Canvas, w: Float, h: Float, d: Float) {
        proj(engine.octoX, engine.octoY, engine.octoZ, w, h, p0)
        val octoDepth = p0[3]

        // 1. Draw ink billows FURTHER than the octopus first (background billows behind the octopus)
        for (i in 0 until engine.inkBillowCount) {
            if (!engine.inkActive[i]) continue
            val rx = engine.inkX[i] - camX
            val ry = engine.inkY[i] - camY
            val rz = engine.inkZ[i] - camZ
            val bDepth = rx * cFx + ry * cFy + rz * cFz
            if (octoDepth <= 0.5f || bDepth >= octoDepth) {
                drawSingleInkBillow3D(canvas, i, w, h, d)
            }
        }

        // 2. Draw the Articulate 8-Arm x 8-Segment 3D Giant Pacific Octopus
        if (octoDepth in 0.9f..64f && p0[0] in -120f..(w + 120f) && p0[1] in -120f..(h + 120f) && !isOccludedBySeafloor(p0[0], p0[1], octoDepth, w, h, 0.55f)) {
            val sc = (18f / octoDepth.coerceAtLeast(2.8f)).coerceIn(0.32f, 2.85f) * d
            val escaping = engine.octoEscapeTimerSec > 0.2f
            val mantleCol = if (escaping) 0xFFE11D48.toInt() else 0xFFC2410C.toInt()
            val dorsalHiCol = if (escaping) 0xFFF43F5E.toInt() else 0xFFEA580C.toInt()
            val webCol = if (escaping) 0xAA9F1239.toInt() else 0xAA9A3412.toInt()
            val cupCol = 0xFFFED7AA.toInt()

            // Project all 8 x 9 = 72 articulated 3D arm joints
            for (k in 0 until 72) {
                proj(engine.octoJointX[k], engine.octoJointY[k], engine.octoJointZ[k], w, h, p2)
                octoArmVis[k] = p2[3] > 0.45f
                octoArmSx[k] = p2[0]
                octoArmSy[k] = p2[1]
            }

            // Contractile inter-brachial umbrella skirt webbing polygon spanning joint #2 across all 8 arms!
            fillPaint.shader = null
            fillPaint.color = webCol
            for (arm in 0 until 8) {
                val nextArm = (arm + 1) and 7
                val rA = arm * 9
                val mA = arm * 9 + 2
                val mB = nextArm * 9 + 2
                if (octoArmVis[rA] && octoArmVis[mA] && octoArmVis[mB]) {
                    webSkirtPath.reset()
                    webSkirtPath.moveTo(p0[0], p0[1] + 1.5f * sc)
                    webSkirtPath.lineTo(octoArmSx[mA], octoArmSy[mA])
                    webSkirtPath.quadTo(
                        (octoArmSx[mA] + octoArmSx[mB]) * 0.5f,
                        (octoArmSy[mA] + octoArmSy[mB]) * 0.5f - 1.6f * sc,
                        octoArmSx[mB],
                        octoArmSy[mB],
                    )
                    webSkirtPath.close()
                    canvas.drawPath(webSkirtPath, fillPaint)
                }
            }

            // 8 Tapered 8-Segment Articulated Arms + Biserial Paired Suction Cups on ventral edge!
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeCap = Paint.Cap.ROUND
            for (arm in 0 until 8) {
                val baseOff = arm * 9
                for (seg in 0 until 8) {
                    val i0 = baseOff + seg
                    val i1 = i0 + 1
                    if (!octoArmVis[i0] || !octoArmVis[i1]) continue
                    val taper = 1.0f - (seg.toFloat() / 8.6f)
                    val armW = (4.2f * taper * taper + 0.85f) * sc
                    val x0 = octoArmSx[i0]; val y0 = octoArmSy[i0]
                    val x1 = octoArmSx[i1]; val y1 = octoArmSy[i1]

                    // Biserial paired suction cups along arm underside before dorsal muscular arm stroke
                    if (seg in 1..6) {
                        val dx = x1 - x0; val dy = y1 - y0
                        val sLen = hypot(dx, dy).coerceAtLeast(1f)
                        val nx = -dy / sLen; val ny = dx / sLen
                        val cupR = (1.35f * taper).coerceAtLeast(0.45f) * sc
                        fillPaint.color = cupCol
                        canvas.drawCircle((x0 + x1) * 0.5f + nx * armW * 0.52f, (y0 + y1) * 0.5f + ny * armW * 0.52f, cupR, fillPaint)
                        canvas.drawCircle(x1 + nx * armW * 0.46f, y1 + ny * armW * 0.46f, cupR * 0.88f, fillPaint)
                    }

                    linePaint.color = mantleCol
                    linePaint.strokeWidth = armW
                    canvas.drawLine(x0, y0, x1, y1, linePaint)
                    linePaint.color = dorsalHiCol
                    linePaint.strokeWidth = armW * 0.45f
                    canvas.drawLine(x0, y0 - armW * 0.15f, x1, y1 - armW * 0.15f, linePaint)
                }
            }
            linePaint.strokeCap = Paint.Cap.BUTT

            // Streamlined / Pulsing Muscular Mantle Dome + Contractile Siphon Jet Funnel + Supra-Orbital Eyes
            val contract = engine.octoMantleContract01
            val mantleRx = (10.5f - 2.6f * contract) * sc
            val mantleRy = (12.8f + 2.4f * contract) * sc
            val jetDirScreenX = cos(engine.octoHeadingRad - engine.yawRad)

            // Lateral muscular siphon funnel aiming opposite escape thrust
            fillPaint.color = mantleCol
            val siphX = p0[0] - jetDirScreenX * 7.2f * sc
            canvas.drawOval(siphX - 3.6f * sc, p0[1] - 1.8f * sc, siphX + 3.6f * sc, p0[1] + 2.8f * sc, fillPaint)

            // Bulbous textured mantle sac + chromatophore mottling
            canvas.drawOval(p0[0] - mantleRx, p0[1] - mantleRy, p0[0] + mantleRx, p0[1] + 4.2f * sc, fillPaint)
            fillPaint.color = dorsalHiCol
            canvas.drawOval(p0[0] - mantleRx * 0.72f, p0[1] - mantleRy * 0.88f, p0[0] + mantleRx * 0.72f, p0[1] + 0.5f * sc, fillPaint)
            fillPaint.color = 0x55FDBA74
            canvas.drawCircle(p0[0] - 3.2f * sc, p0[1] - 7.4f * sc, 2.3f * sc, fillPaint)
            canvas.drawCircle(p0[0] + 2.8f * sc, p0[1] - 5.8f * sc, 1.7f * sc, fillPaint)

            // Raised supra-orbital cephalopod eyes with horizontal rectangular W-pupils
            for (side in intArrayOf(-1, 1)) {
                val ex = p0[0] + side * 4.1f * sc
                val ey = p0[1] - 1.2f * sc
                fillPaint.color = mantleCol
                canvas.drawCircle(ex, ey, 3.0f * sc, fillPaint)
                fillPaint.color = 0xFFFEF08A.toInt()
                canvas.drawCircle(ex, ey, 2.15f * sc, fillPaint)
                fillPaint.color = 0xFF0F172A.toInt()
                canvas.drawRect(ex - 1.45f * sc, ey - 0.52f * sc, ex + 1.45f * sc, ey + 0.52f * sc, fillPaint)
            }
        }

        // 3. Draw ink billows CLOSER than the octopus LAST so the ink cloud genuinely occludes & covers the escaping octopus!
        for (i in 0 until engine.inkBillowCount) {
            if (!engine.inkActive[i]) continue
            val rx = engine.inkX[i] - camX
            val ry = engine.inkY[i] - camY
            val rz = engine.inkZ[i] - camZ
            val bDepth = rx * cFx + ry * cFy + rz * cFz
            if (octoDepth > 0.5f && bDepth < octoDepth) {
                drawSingleInkBillow3D(canvas, i, w, h, d)
            }
        }
    }

    private fun ambientSolarLightAtDepth(depM: Float): Float {
        if (engine.nightBiolumMode) return 0.035f
        return exp(-depM * 0.068f).coerceIn(0.02f, 1.0f)
    }

    private fun drawOceanWaterColumnAndCaustics(canvas: Canvas, w: Float, h: Float, d: Float): Int {
        // Beer-Lambert exponential darkness at abyssal depths (red absorbs rapidly, blue/cyan drop past 35m without floodlights)
        val dep = engine.depthMeters
        val solarLight = ambientSolarLightAtDepth(dep)
        val nightMul = if (engine.nightBiolumMode) 0.14f else 1.0f
        val topR = (44f * exp(-dep * 0.095f) * nightMul).toInt().coerceIn(0, 60)
        val topG = (168f * exp(-dep * 0.062f) * nightMul).toInt().coerceIn(1, 185)
        val topB = (212f * exp(-dep * 0.048f) * nightMul).toInt().coerceIn(3, 230)

        val botR = (8f * exp(-dep * 0.11f) * nightMul).toInt().coerceIn(0, 24)
        val botG = (64f * exp(-dep * 0.072f) * nightMul).toInt().coerceIn(1, 88)
        val botB = (112f * exp(-dep * 0.056f) * nightMul).toInt().coerceIn(2, 138)

        val topArgb = Color.rgb(topR, topG, topB)
        val midFogArgb = Color.rgb((topR + botR) / 2, (topG + botG) / 2, (topB + botB) / 2)
        val botArgb = Color.rgb(botR, botG, botB)

        fillPaint.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(topArgb, midFogArgb, botArgb), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, fillPaint)
        fillPaint.shader = null

        // Diffused Tyndall sun-shafts rapidly attenuate into darkness below ~35m unless illuminated near surface
        if (!engine.nightBiolumMode) {
            val rayAlpha = (20f * exp(-dep * 0.085f) * engine.cloudCausticFactor01 + engine.surfaceStormLightning01 * 38f).toInt().coerceIn(0, 72)
            if (rayAlpha >= 2) {
                for (s in 0 until 7) {
                    val topX = (w * (0.06f + s * 0.145f)) + sin(engine.simTimeSec * 0.48f + s * 1.15f) * 26f * d
                    val spread = (46f + (s % 3) * 24f) * d
                    causticPath.reset()
                    causticPath.moveTo(topX - 20f * d, 0f)
                    causticPath.lineTo(topX + 22f * d, 0f)
                    causticPath.lineTo(topX + spread + 34f * d, h * 0.85f)
                    causticPath.lineTo(topX - spread, h * 0.85f)
                    causticPath.close()
                    fillPaint.shader = LinearGradient(
                        topX, 0f, topX, h * 0.85f,
                        intArrayOf(
                            Color.argb(rayAlpha, 168, 244, 255),
                            Color.argb((rayAlpha * 0.58f).toInt(), 112, 208, 232),
                            0x00000000,
                        ),
                        floatArrayOf(0f, 0.48f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                    canvas.drawPath(causticPath, fillPaint)
                }
            }
            if (dep < 14f) {
                val surfBandA = ((14f - dep) / 14f * 42f).toInt().coerceIn(4, 42)
                fillPaint.shader = LinearGradient(
                    0f, 0f, 0f, h * 0.18f,
                    Color.argb(surfBandA, 186, 246, 255),
                    0x00000000,
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(0f, 0f, w, h * 0.18f, fillPaint)
            }
            // Volumetric fog veil & deep-water blackout when submersible floodlights are OFF
            val veilAlpha = ((54f * solarLight) + 28f * (1f - exp(-dep * 0.04f))).toInt().coerceIn(22, 118)
            fillPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(
                    Color.argb((veilAlpha * 0.35f).toInt(), Color.red(topArgb), Color.green(topArgb), Color.blue(topArgb)),
                    Color.argb(veilAlpha, Color.red(midFogArgb), Color.green(midFogArgb), Color.blue(midFogArgb)),
                    Color.argb((veilAlpha * 0.85f).toInt(), Color.red(botArgb), Color.green(botArgb), Color.blue(botArgb)),
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, fillPaint)
            fillPaint.shader = null
            if (!engine.floodlightsOn && dep > 18f) {
                val abyssBlackAlpha = (((dep - 18f) / 48f).coerceIn(0f, 1f) * 145f).toInt().coerceIn(0, 145)
                fillPaint.color = Color.argb(abyssBlackAlpha, 1, 4, 10)
                canvas.drawRect(0f, 0f, w, h, fillPaint)
            }
        }

        // Visible Shimmering 3D Overhead Ocean Surface (`wy = 0.0f`) with Snell's Window sky refraction & Sea Otter splash rings!
        drawOverheadWaterSurface3D(canvas, w, h, d, midFogArgb)

        return midFogArgb
    }

    private fun drawOverheadWaterSurface3D(canvas: Canvas, w: Float, h: Float, d: Float, fogArgb: Int) {
        if (camY < -24.5f && cFy < -0.05f) return
        val cell = 4.5f
        val halfG = 6
        val snapX = floor(camX / cell) * cell
        val snapZ = floor(camZ / cell) * cell
        val t = engine.simTimeSec
        GrovePiTessellationMath.beginTriangleBatch()
        for (gz in -halfG until halfG) {
            val z0 = snapZ + gz * cell
            val z1 = z0 + cell
            for (gx in -halfG until halfG) {
                val x0 = snapX + gx * cell
                val x1 = x0 + cell
                val mx = 0.5f * (x0 + x1)
                val mz = 0.5f * (z0 + z1)
                val horizDist = hypot(mx - camX, mz - camZ)
                val vertDist = (0.0f - camY).coerceAtLeast(0.6f)
                // Snell's window critical cone (~48.6 deg -> tan ~ 1.13)
                val snellFrac = (1.0f - (horizDist / (vertDist * 1.35f + 2.5f))).coerceIn(0f, 1f)
                val swell = engine.surfaceStormSwellAmpM
                val w00 = swell * sin(x0 * 0.42f + t * 2.1f) * cos(z0 * 0.38f - t * 1.6f)
                val w10 = swell * sin(x1 * 0.42f + t * 2.1f) * cos(z0 * 0.38f - t * 1.6f)
                val w11 = swell * sin(x1 * 0.42f + t * 2.1f) * cos(z1 * 0.38f - t * 1.6f)
                val w01 = swell * sin(x0 * 0.42f + t * 2.1f) * cos(z1 * 0.38f - t * 1.6f)

                val skyCol = if (engine.nightBiolumMode) {
                    Color.argb(148, 36, 92, 134)
                } else {
                    val rC = (64 + (135 * snellFrac).toInt()).coerceIn(40, 225)
                    val gC = (164 + (78 * snellFrac).toInt()).coerceIn(120, 250)
                    val bC = (204 + (48 * snellFrac).toInt()).coerceIn(160, 255)
                    val aC = (92 + (88 * snellFrac).toInt()).coerceIn(72, 188)
                    Color.argb(aC, rC, gC, bC)
                }
                val fog = (1f - exp(-hypot(horizDist, vertDist) * 0.042f)).coerceIn(0f, 0.85f)
                val surfCol = blendColor(skyCol, fogArgb, fog * 0.65f)
                val surfAlphaCol = (skyCol and -0x1000000) or (surfCol and 0x00FFFFFF)
                pushNearClippedWorldQuad(
                    x0, w00, z0, surfAlphaCol,
                    x1, w10, z0, surfAlphaCol,
                    x1, w11, z1, surfAlphaCol,
                    x0, w01, z1, surfAlphaCol,
                    w, h,
                )
            }
        }
        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)

        // Concentric surface ripple rings where diving Sea Otters break through `wy = 0.0f`
        linePaint.style = Paint.Style.STROKE
        for (o in 0 until engine.otterCount) {
            val age = engine.otterSplashAgeSec[o]
            if (age < 3.6f) {
                val frac = (age / 3.6f).coerceIn(0f, 1f)
                val rad = 0.45f + frac * 3.4f
                val alpha = ((1f - frac) * 185f).toInt().coerceIn(0, 190)
                linePaint.color = Color.argb(alpha, 212, 248, 255)
                linePaint.strokeWidth = 1.5f * d
                var prevOk = false
                var px0 = 0f; var py0 = 0f
                for (seg in 0..16) {
                    val a = (seg / 16f) * 2f * PI.toFloat()
                    proj(engine.otterSplashX[o] + cos(a) * rad, 0.02f, engine.otterSplashZ[o] + sin(a) * rad, w, h, p0)
                    if (p0[3] > 0.5f) {
                        if (prevOk) canvas.drawLine(px0, py0, p0[0], p0[1], linePaint)
                        px0 = p0[0]; py0 = p0[1]; prevOk = true
                    } else {
                        prevOk = false
                    }
                }
            }
        }
    }

    private fun drawMarineSnowAndBiolumPlankton3D(canvas: Canvas, w: Float, h: Float, d: Float) {
        val span = 28.0f
        val halfSpan = 14.0f
        fun wrapNear(v: Float, cam: Float): Float {
            var delta = (v - cam) % span
            if (delta > halfSpan) delta -= span
            if (delta < -halfSpan) delta += span
            return cam + delta
        }
        val t = engine.simTimeSec
        val isNight = engine.nightBiolumMode
        fillPaint.shader = null
        for (i in 0 until 64) {
            val h1 = (i * 2654435761L) and 0x7FFFFFFFL
            val bx = ((h1 and 0xFF) / 255.0f) * span + sin(t * 0.35f + i * 0.7f) * 0.55f
            val by = (((h1 ushr 8) and 0xFF) / 255.0f) * span - t * (if (isNight) 0.14f else 0.24f)
            val bz = (((h1 ushr 16) and 0xFF) / 255.0f) * span + cos(t * 0.32f + i * 1.1f) * 0.55f
            val wx = wrapNear(bx, camX)
            val wy = wrapNear(by, camY).coerceIn(-33.2f, -0.35f)
            val wz = wrapNear(bz, camZ)
            proj(wx, wy, wz, w, h, p0)
            if (p0[3] <= 0.7f || p0[3] > 20f || p0[0] !in 4f..(w - 4f) || p0[1] !in 4f..(h - 4f)) continue

            val depthFade = (1.0f - (p0[3] / 20.0f)).coerceIn(0.12f, 1.0f)
            val rPx = (0.95f + (i % 3) * 0.45f) * d * (p0[2] / (min(w, h) * 0.22f)).coerceIn(0.55f, 1.85f)
            if (isNight) {
                val pulse = 0.48f + 0.52f * sin(t * 3.1f + i * 1.4f)
                val coreA = (depthFade * pulse * 225f).toInt().coerceIn(24, 235)
                val isCyan = (i and 1) == 0
                val rC = if (isCyan) 56 else 74
                val gC = if (isCyan) 242 else 255
                val bC = if (isCyan) 255 else 188
                val haloR = rPx * 3.1f
                fillPaint.shader = RadialGradient(
                    p0[0], p0[1], haloR,
                    intArrayOf(Color.argb(coreA, rC, gC, bC), Color.argb((coreA * 0.35f).toInt(), rC, gC, bC), 0x00000000),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(p0[0], p0[1], haloR, fillPaint)
                fillPaint.shader = null
            } else {
                val snowA = (depthFade * 110f).toInt().coerceIn(14, 118)
                fillPaint.color = Color.argb(snowA, 198, 238, 245)
                canvas.drawCircle(p0[0], p0[1], rPx, fillPaint)
            }
        }

        // Depth-Attenuated Abyssal Peripheral Vignette
        val depFrac = (engine.depthMeters / 45.0f).coerceIn(0.15f, 0.72f)
        val vigA = ((if (isNight || (!engine.floodlightsOn && engine.depthMeters > 24f)) 168f else 76f) * depFrac).toInt().coerceIn(22, 178)
        fillPaint.shader = RadialGradient(
            w * 0.5f, h * 0.5f, max(w, h) * 0.74f,
            intArrayOf(0x00000000, 0x00000000, Color.argb(vigA, 2, 10, 22)),
            floatArrayOf(0f, 0.65f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, h, fillPaint)
        fillPaint.shader = null
    }

    private val faunaPath = Path()
    private val p4 = FloatArray(4)
    private val p5 = FloatArray(4)
    private val reefDetailCenters = FloatArray(64 * 5) // cx, cy, cz, kind, hashBits

    private fun drawSeafloorReefsAndKelp(canvas: Canvas, w: Float, h: Float, d: Float, fogArgb: Int) {
        val cellM = 6.0f
        val gridR = 9
        val snapX = floor(camX / cellM) * cellM
        val snapZ = floor(camZ / cellM) * cellM
        val ambLight = ambientSolarLightAtDepth(engine.depthMeters)
        var detailCount = 0

        GrovePiTessellationMath.beginTriangleBatch()
        for (gz in -gridR until gridR) {
            val z0 = snapZ + gz * cellM
            val z1 = z0 + cellM
            for (gx in -gridR until gridR) {
                val x0 = snapX + gx * cellM
                val x1 = x0 + cellM
                val y00 = engine.seafloorAt(x0, z0)
                val y10 = engine.seafloorAt(x1, z0)
                val y11 = engine.seafloorAt(x1, z1)
                val y01 = engine.seafloorAt(x0, z1)

                val avgY = 0.25f * (y00 + y10 + y11 + y01)
                val midX = 0.5f * (x0 + x1)
                val midZ = 0.5f * (z0 + z1)
                val rmx = midX - camX; val rmy = avgY - camY; val rmz = midZ - camZ
                val centerDepth = rmx * cFx + rmy * cFy + rmz * cFz
                if (centerDepth < -cellM * 1.4f || centerDepth > 64f) continue
                val avgDepth = centerDepth.coerceAtLeast(0.55f)
                val waterFog = (1f - exp(-avgDepth * 0.036f)).coerceIn(0f, 0.94f)
                val floodBoost = if (engine.floodlightsOn && avgDepth < 28f) (1f - avgDepth / 28f) * 0.52f else 0f

                val ix = (x0 / cellM).roundToInt()
                val iz = (z0 / cellM).roundToInt()
                val hCell = (ix * 73856093) xor (iz * 19349663)
                val causticShimmer = if (!engine.nightBiolumMode) 0.09f * sin(engine.simTimeSec * 2.4f + ix * 0.7f + iz * 0.9f) else 0f
                val isReefShelf = avgY > -24.2f && (hCell and 3) != 0
                val sandOrReef = if (isReefShelf) {
                    if ((hCell and 4) == 0) 0xFF286660.toInt() else 0xFF355F6B.toInt()
                } else {
                    val ripple = 0.05f * sin(x0 * 0.55f + z0 * 0.35f)
                    GrovePiTessellationMath.scaleColorRgb(0xFF748688.toInt(), 1.0f + ripple, 255)
                }
                val lit = GrovePiTessellationMath.scaleColorRgb(sandOrReef, (ambLight + floodBoost + causticShimmer).coerceIn(if (engine.floodlightsOn) 0.14f else 0.025f, 1.35f), 255)
                val finalCol = blendColor(lit, fogArgb, waterFog)
                val edgeCol = blendColor(GrovePiTessellationMath.scaleColorRgb(sandOrReef, (ambLight + floodBoost) * 0.90f, 255), fogArgb, waterFog)

                val clippedDepth = if (avgDepth < 26f) {
                    val ym = engine.seafloorAt(midX, midZ)
                    val mCol = GrovePiTessellationMath.averageArgb4(finalCol, edgeCol, finalCol, edgeCol)
                    var dMax = -1f
                    setClipWorldVertex(0, x0, y00, z0, finalCol); setClipWorldVertex(1, x1, y10, z0, edgeCol); setClipWorldVertex(2, midX, ym, midZ, mCol)
                    dMax = max(dMax, pushNearClippedPolygon3D(3, w, h))
                    setClipWorldVertex(0, x1, y10, z0, edgeCol); setClipWorldVertex(1, x1, y11, z1, finalCol); setClipWorldVertex(2, midX, ym, midZ, mCol)
                    dMax = max(dMax, pushNearClippedPolygon3D(3, w, h))
                    setClipWorldVertex(0, x1, y11, z1, finalCol); setClipWorldVertex(1, x0, y01, z1, edgeCol); setClipWorldVertex(2, midX, ym, midZ, mCol)
                    dMax = max(dMax, pushNearClippedPolygon3D(3, w, h))
                    setClipWorldVertex(0, x0, y01, z1, edgeCol); setClipWorldVertex(1, x0, y00, z0, finalCol); setClipWorldVertex(2, midX, ym, midZ, mCol)
                    dMax = max(dMax, pushNearClippedPolygon3D(3, w, h))
                    dMax
                } else {
                    pushNearClippedWorldQuad(
                        x0, y00, z0, finalCol,
                        x1, y10, z0, edgeCol,
                        x1, y11, z1, finalCol,
                        x0, y01, z1, edgeCol,
                        w, h,
                    )
                }
                if (clippedDepth < 0f) continue
                writeSeafloorTileDepth(x0, y00, z0, x1, y10, y11, y01, z1, avgDepth, w, h)

                // Queue detailed 3D Reef Colonies (Staghorn Antlers, Brain Coral Domes, Gorgonian Sea Fans & Tube Sponges)
                if ((hCell and 7) <= 3 && avgDepth < 40f && abs(x0) > 5.0f && detailCount < 64) {
                    val base = detailCount * 5
                    reefDetailCenters[base] = x0 + (0.28f + ((hCell and 15) / 30f)) * cellM
                    reefDetailCenters[base + 1] = avgY
                    reefDetailCenters[base + 2] = z0 + (0.28f + (((hCell ushr 4) and 15) / 30f)) * cellM
                    reefDetailCenters[base + 3] = ((hCell ushr 8) and 3).toFloat()
                    reefDetailCenters[base + 4] = ((hCell ushr 10) and 255).toFloat()
                    detailCount++
                }
            }
        }
        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)

        // Render Multi-Branched Staghorn Antlers, Meandroid Brain Corals, Sea Fans & Chimney Tube Sponges!
        linePaint.strokeCap = Paint.Cap.ROUND
        for (i in 0 until detailCount) {
            val base = i * 5
            val cx = reefDetailCenters[base]
            val cy = reefDetailCenters[base + 1]
            val cz = reefDetailCenters[base + 2]
            val kind = reefDetailCenters[base + 3].toInt()
            val hBits = reefDetailCenters[base + 4].toInt()
            proj(cx, cy, cz, w, h, p0)
            if (p0[3] !in 1.4f..40f || p0[0] !in -40f..(w + 40f) || p0[1] !in -40f..(h + 40f)) continue
            val growth = engine.reefGrowthMaturity
            val sc = (14f / p0[3].coerceAtLeast(3.5f)).coerceIn(0.32f, 2.2f) * d * growth
            val fog = (1f - exp(-p0[3] * 0.048f)).coerceIn(0f, 0.94f)
            val flood = if (engine.floodlightsOn && p0[3] < 26f) (1f - p0[3] / 26f) * 0.45f else 0f

            when (kind) {
                0 -> {
                    // Shunya-Eka-Phi-Pi True 3D Helical Staghorn & Table Acropora Reef Colony (camera-yaw parallax!)
                    val rawCol = if (engine.nightBiolumMode) 0xFF38F8FF.toInt() else 0xFFE65C82.toInt()
                    val tipCol = blendColor(0xFFFFF1F5.toInt(), fogArgb, fog)
                    val qDepth = if (growth >= 0.95f) 4 else 3
                    val qCoral = com.senvia.workspace.grove.SenviaQuadriviumService.cachedCoralArchetype2D(hBits, growth >= 0.95f)
                    val coralUnitPx = 7.4f * sc
                    val cYaw = cos(engine.yawRad + (hBits and 7) * 0.45f)
                    val sYaw = sin(engine.yawRad + (hBits and 7) * 0.45f)
                    for (edge in qCoral.edges) {
                        val nA = qCoral.nodes[edge.fromId]
                        val nB = qCoral.nodes[edge.toId]
                        val ax3 = nA.x.toFloat() * cYaw + nA.z.toFloat() * sYaw
                        val az3 = -nA.x.toFloat() * sYaw + nA.z.toFloat() * cYaw
                        val bx3 = nB.x.toFloat() * cYaw + nB.z.toFloat() * sYaw
                        val bz3 = -nB.x.toFloat() * sYaw + nB.z.toFloat() * cYaw
                        val ax = p0[0] + ax3 * coralUnitPx
                        val ay = p0[1] - nA.y.toFloat() * coralUnitPx - az3 * coralUnitPx * 0.16f
                        val bx = p0[0] + bx3 * coralUnitPx
                        val by = p0[1] - nB.y.toFloat() * coralUnitPx - bz3 * coralUnitPx * 0.16f
                        val depthShade = (0.76f + 0.24f * bz3.coerceIn(-1f, 1f)).coerceIn(0.55f, 1.15f)
                        linePaint.strokeWidth = max(1.0f * sc, (2.8f - edge.depth * 0.42f) * sc)
                        linePaint.color = blendColor(GrovePiTessellationMath.scaleColorRgb(rawCol, (ambLight + flood + 0.25f) * depthShade, 255), fogArgb, fog)
                        canvas.drawLine(ax, ay, bx, by, linePaint)
                        if (edge.depth >= qDepth) {
                            fillPaint.color = tipCol
                            canvas.drawCircle(bx, by, 1.05f * sc, fillPaint)
                        }
                    }
                }
                1 -> {
                    // Hemispherical Brain Coral Dome (`Diploria labyrinthiformis`) with meandroid labyrinth grooves
                    val domeR = (7.2f + (hBits and 7) * 0.7f) * sc
                    val domeBase = if (engine.nightBiolumMode) 0xFF34D399.toInt() else 0xFF5EEAD4.toInt()
                    fillPaint.color = blendColor(GrovePiTessellationMath.scaleColorRgb(domeBase, ambLight + flood + 0.18f, 255), fogArgb, fog)
                    hudRect.set(p0[0] - domeR, p0[1] - domeR * 1.15f, p0[0] + domeR, p0[1] + domeR * 0.35f)
                    canvas.drawArc(hudRect, 180f, 180f, true, fillPaint)
                    linePaint.strokeWidth = 1.05f * sc
                    linePaint.color = blendColor(0xFF115E59.toInt(), fogArgb, fog)
                    for (g in -2..2) {
                        val gx = p0[0] + g * domeR * 0.30f
                        val wave = sin(g * 1.4f + hBits) * domeR * 0.14f
                        canvas.drawLine(gx, p0[1] - domeR * 0.12f, gx + wave, p0[1] - domeR * (0.86f - abs(g) * 0.15f), linePaint)
                    }
                }
                2 -> {
                    // Swaying Lattice Gorgonian Sea Fan (`Gorgonia ventalina`)
                    val sway = sin(engine.simTimeSec * 1.6f + i) * 2.2f * sc
                    val fanR = (8.5f + (hBits and 3) * 1.4f) * sc
                    val fanRaw = if (engine.nightBiolumMode) 0xFFC084FC.toInt() else 0xFFF59E0B.toInt()
                    linePaint.color = blendColor(GrovePiTessellationMath.scaleColorRgb(fanRaw, ambLight + flood + 0.25f, 255), fogArgb, fog)
                    linePaint.strokeWidth = 1.35f * sc
                    for (rib in -3..3) {
                        val ang = -PI.toFloat() * 0.5f + rib * 0.22f
                        canvas.drawLine(p0[0], p0[1], p0[0] + cos(ang) * fanR + sway, p0[1] + sin(ang) * fanR * 1.15f, linePaint)
                    }
                    hudRect.set(p0[0] - fanR * 0.72f + sway * 0.6f, p0[1] - fanR * 1.05f, p0[0] + fanR * 0.72f + sway * 0.6f, p0[1])
                    canvas.drawArc(hudRect, 195f, 150f, false, linePaint)
                }
                else -> {
                    // Cluster of Violet/Gold Chimney Tube Sponges (`Aplysina archeri`) with osculum rim openings
                    val tubeRaw = if ((hBits and 1) == 0) 0xFFA855F7.toInt() else 0xFFFACC15.toInt()
                    val tubeCol = blendColor(GrovePiTessellationMath.scaleColorRgb(tubeRaw, ambLight + flood + 0.2f, 255), fogArgb, fog)
                    val rimCol = blendColor(0xFF1E1B4B.toInt(), fogArgb, fog)
                    for (t in -1..1) {
                        val tx = p0[0] + t * 3.6f * sc
                        val th = (8.5f + ((t + 2) % 2) * 3.4f) * sc
                        val tw = 1.9f * sc
                        fillPaint.color = tubeCol
                        hudRect.set(tx - tw, p0[1] - th, tx + tw, p0[1])
                        canvas.drawRoundRect(hudRect, tw, tw, fillPaint)
                        fillPaint.color = rimCol
                        canvas.drawOval(tx - tw * 0.8f, p0[1] - th - tw * 0.35f, tx + tw * 0.8f, p0[1] - th + tw * 0.45f, fillPaint)
                    }
                }
            }
        }

        // Swaying Giant Pacific Bull-Kelp Forests (`Nereocystis luetkeana`) with Floating Gas-Bladder Pneumatocysts & Frond Blades!
        linePaint.strokeCap = Paint.Cap.ROUND
        for (k in 0 until 24) {
            val kx = if (k % 2 == 0) -13.5f - (k % 5) * 3.3f else 13.5f + (k % 5) * 3.3f
            val kz = 7.5f + k * 2.8f
            val ky0 = engine.seafloorAt(kx, kz)
            proj(kx, ky0, kz, w, h, p0)
            if (p0[3] !in 1.5f..46f) continue
            val kelpH = 9.5f + (k % 4) * 2.7f
            val sway = sin(engine.simTimeSec * 1.35f + k * 0.7f) * 1.75f
            proj(kx + sway * 0.45f, ky0 + kelpH * 0.52f, kz, w, h, p1)
            proj(kx + sway, ky0 + kelpH, kz, w, h, p2)
            if (p1[3] <= 0.4f || p2[3] <= 0.4f) continue
            val fog = (1f - exp(-p0[3] * 0.038f)).coerceIn(0f, 0.9f)
            val sc = (12f / p0[3].coerceAtLeast(4f)).coerceIn(0.35f, 1.8f) * d
            val kelpStipe = blendColor(if (engine.nightBiolumMode) 0xFF2DD4BF.toInt() else 0xFF3E8E5A.toInt(), fogArgb, fog)
            val kelpBlade = blendColor(if (engine.nightBiolumMode) 0xFF5EEAD4.toInt() else 0xFF68A357.toInt(), fogArgb, fog)
            linePaint.color = kelpStipe
            linePaint.strokeWidth = (3.1f * sc).coerceIn(1.2f * d, 5.4f * d)
            canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
            canvas.drawLine(p1[0], p1[1], p2[0], p2[1], linePaint)
            // Bulbous buoyant pneumatocyst float at top of stipe + streaming lateral kelp blades!
            fillPaint.color = kelpBlade
            canvas.drawCircle(p2[0], p2[1], (2.8f * sc).coerceIn(1.4f * d, 5.5f * d), fillPaint)
            linePaint.color = kelpBlade
            linePaint.strokeWidth = (1.8f * sc).coerceIn(0.9f * d, 3.2f * d)
            val surgeDir = if (cos(engine.simTimeSec * 0.6f + k) >= 0f) 1f else -1f
            for (bl in 0..2) {
                val u = 0.48f + bl * 0.25f
                val bx = p0[0] + (p2[0] - p0[0]) * u
                val by = p0[1] + (p2[1] - p0[1]) * u
                val bladeWave = sin(engine.simTimeSec * 2.4f + k + bl) * 3.5f * sc
                canvas.drawLine(bx, by, bx + surgeDir * (7.5f + bl * 2.4f) * sc, by - 2.2f * sc + bladeWave, linePaint)
            }
        }
    }

    private fun drawSunkenShipwreckSalishStar(canvas: Canvas, w: Float, h: Float, d: Float, fogArgb: Int) {
        // 42-meter sunken steamer SS Salish Star centered at X = 0, Z = 22..62 m, listed 14 deg starboard
        val keelY = engine.shipwreckRestingKeelY()
        val listSin = 0.24f
        val amb = ambientSolarLightAtDepth(engine.depthMeters).coerceAtLeast(0.035f)

        GrovePiTessellationMath.beginTriangleBatch()
        // 1) Hull strakes & curved timber/iron ribs from Bow (Z=22m) to Stern (Z=60m)
        val stationsZ = floatArrayOf(22f, 27f, 33f, 39f, 45f, 51f, 57f, 61f)
        val halfBeams = floatArrayOf(0.4f, 2.8f, 4.6f, 5.1f, 5.0f, 4.5f, 3.3f, 1.2f)
        val gunwaleH = floatArrayOf(6.2f, 5.4f, 4.7f, 4.3f, 4.3f, 4.6f, 5.1f, 5.4f)

        for (s in 0 until stationsZ.size - 1) {
            val zA = stationsZ[s]; val zB = stationsZ[s + 1]
            val bA = halfBeams[s]; val bB = halfBeams[s + 1]
            val hA = gunwaleH[s]; val hB = gunwaleH[s + 1]

            for (side in intArrayOf(-1, 1)) {
                val yTopA = keelY + hA + side * bA * listSin
                val yTopB = keelY + hB + side * bB * listSin
                val midHullZ = 0.5f * (zA + zB)
                val midHullX = side * 0.25f * (bA + bB)
                val midHullY = keelY + 0.25f * (hA + hB)
                proj(midHullX, midHullY, midHullZ, w, h, p4)
                if (p4[3] > 0.5f && isOccludedBySeafloor(p4[0], p4[1], p4[3], w, h, 0.45f)) continue
                val depEst = hypot(hypot(side * bA - camX, keelY + 2f - camY), midHullZ - camZ).coerceAtLeast(0.6f)
                val fog = (1f - exp(-depEst * 0.032f)).coerceIn(0f, 0.92f)
                val flood = if (engine.floodlightsOn && depEst < 30f) (1f - depEst / 30f) * 0.55f else 0f
                val rustBase = if ((s + side) % 2 == 0) 0xFF6E3F2C.toInt() else 0xFF47585E.toInt()
                val col = blendColor(GrovePiTessellationMath.scaleColorRgb(rustBase, amb + flood, 255), fogArgb, fog)
                pushNearClippedWorldQuad(
                    0f, keelY, zA, col,
                    0f, keelY, zB, col,
                    side * bB, yTopB, zB, col,
                    side * bA, yTopA, zA, col,
                    w, h,
                )
            }

            // Fore & Aft Deck Planking (leaving Stations 2..4 OPEN as the explorable Midships Cargo Hold!)
            if (s <= 1 || s >= 5) {
                val yPortA = keelY + hA - bA * listSin
                val yStbdA = keelY + hA + bA * listSin
                val yPortB = keelY + hB - bB * listSin
                val yStbdB = keelY + hB + bB * listSin
                proj(0f, keelY + 0.5f * (hA + hB), 0.5f * (zA + zB), w, h, p4)
                if (p4[3] > 0.5f && isOccludedBySeafloor(p4[0], p4[1], p4[3], w, h, 0.45f)) continue
                val depEst = hypot(keelY + hA - camY, 0.5f * (zA + zB) - camZ).coerceAtLeast(0.6f)
                val fog = (1f - exp(-depEst * 0.032f)).coerceIn(0f, 0.92f)
                val deckCol = blendColor(GrovePiTessellationMath.scaleColorRgb(0xFF5A4634.toInt(), amb + 0.25f, 255), fogArgb, fog)
                pushNearClippedWorldQuad(
                    -bA, yPortA, zA, deckCol,
                    bA, yStbdA, zA, deckCol,
                    bB, yStbdB, zB, deckCol,
                    -bB, yPortB, zB, deckCol,
                    w, h,
                )
            }
        }

        // 2) Stepped Timber Wheelhouse Bridge Superstructure (Z = 32..37 m)
        val brZ0 = 31.5f; val brZ1 = 36.8f
        val brY0 = keelY + 4.6f; val brY1 = keelY + 8.2f
        proj(-2.6f, brY0, brZ0, w, h, p0); proj(2.6f, brY0 + 0.9f, brZ0, w, h, p1)
        proj(2.6f, brY1 + 0.9f, brZ0, w, h, p2); proj(-2.6f, brY1, brZ0, w, h, p3)
        if (p0[3] > 0.5f && p1[3] > 0.5f && p2[3] > 0.5f && p3[3] > 0.5f &&
            !isOccludedBySeafloor((p0[0] + p2[0]) * 0.5f, (p0[1] + p2[1]) * 0.5f, (p0[3] + p2[3]) * 0.5f, w, h, 0.45f)
        ) {
            val fog = (1f - exp(-p0[3] * 0.032f)).coerceIn(0f, 0.90f)
            val bridgeCol = blendColor(0xFF7B6B52.toInt(), fogArgb, fog)
            GrovePiTessellationMath.pushTriangle(p0[0], p0[1], bridgeCol, p1[0], p1[1], bridgeCol, p2[0], p2[1], bridgeCol)
            GrovePiTessellationMath.pushTriangle(p0[0], p0[1], bridgeCol, p2[0], p2[1], bridgeCol, p3[0], p3[1], bridgeCol)
        }
        // Wheelhouse roof
        proj(-2.7f, brY1, brZ0, w, h, p0); proj(2.7f, brY1 + 0.9f, brZ0, w, h, p1)
        proj(2.7f, brY1 + 0.9f, brZ1, w, h, p2); proj(-2.7f, brY1, brZ1, w, h, p3)
        if (p0[3] > 0.5f && p1[3] > 0.5f && p2[3] > 0.5f && p3[3] > 0.5f &&
            !isOccludedBySeafloor((p0[0] + p2[0]) * 0.5f, (p0[1] + p2[1]) * 0.5f, (p0[3] + p2[3]) * 0.5f, w, h, 0.45f)
        ) {
            val fog = (1f - exp(-p0[3] * 0.032f)).coerceIn(0f, 0.90f)
            val roofCol = blendColor(0xFF8B795E.toInt(), fogArgb, fog)
            GrovePiTessellationMath.pushTriangle(p0[0], p0[1], roofCol, p1[0], p1[1], roofCol, p2[0], p2[1], roofCol)
            GrovePiTessellationMath.pushTriangle(p0[0], p0[1], roofCol, p2[0], p2[1], roofCol, p3[0], p3[1], roofCol)
        }

        GrovePiTessellationMath.flushTriangleBatch(
            canvas = canvas,
            fillPaint = fillPaint,
            drawWireEdges = true,
            wireColor = 0x4422D3EE,
            wireWidthPx = 0.8f * d,
            linePaint = linePaint,
        )

        // 3) Exposed Curved Hull Ribs across Open Cargo Hold + Canted Fore & Main Masts + Glowing Brass Portholes!
        linePaint.strokeWidth = 2.2f * d
        for (ribZ in intArrayOf(35, 38, 41, 44, 47, 50)) {
            proj(-4.9f, keelY + 4.3f - 1.1f, ribZ.toFloat(), w, h, p0)
            proj(0f, keelY + 0.5f, ribZ.toFloat(), w, h, p1)
            proj(4.9f, keelY + 4.3f + 1.1f, ribZ.toFloat(), w, h, p2)
            if (p0[3] > 0.5f && p1[3] > 0.5f && p2[3] > 0.5f) {
                val fog = (1f - exp(-p1[3] * 0.032f)).coerceIn(0f, 0.9f)
                linePaint.color = blendColor(0xFF8D5B46.toInt(), fogArgb, fog)
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                canvas.drawLine(p1[0], p1[1], p2[0], p2[1], linePaint)
            }
        }

        // Raked Bowsprit + Draped Anchor Chain + Rusted Smokestack Funnel aft of wheelhouse!
        proj(0f, keelY + 5.8f, 22.0f, w, h, p0); proj(0f, keelY + 8.1f, 17.5f, w, h, p1)
        if (p0[3] > 0.5f && p1[3] > 0.5f) {
            linePaint.strokeWidth = 2.6f * d
            linePaint.color = blendColor(0xFF7B6248.toInt(), fogArgb, (1f - exp(-p0[3] * 0.032f)).coerceIn(0f, 0.9f))
            canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
        }
        proj(-1.8f, keelY + 4.8f, 22.8f, w, h, p0); proj(-3.2f, keelY + 0.1f, 19.6f, w, h, p1)
        if (p0[3] > 0.5f && p1[3] > 0.5f) {
            linePaint.strokeWidth = 1.6f * d
            linePaint.color = blendColor(0xFF475569.toInt(), fogArgb, (1f - exp(-p0[3] * 0.032f)).coerceIn(0f, 0.9f))
            canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
        }
        proj(0.8f, keelY + 4.9f, 39.2f, w, h, p0); proj(2.2f, keelY + 10.6f, 39.6f, w, h, p1)
        if (p0[3] > 0.5f && p1[3] > 0.5f) {
            linePaint.strokeWidth = (8.5f * d * (16f / p0[3].coerceAtLeast(5f))).coerceIn(3f * d, 14f * d)
            linePaint.color = blendColor(0xFF5D3A2E.toInt(), fogArgb, (1f - exp(-p0[3] * 0.032f)).coerceIn(0f, 0.9f))
            canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
        }

        // Foremast (Z=28m) & Broken Mainmast (Z=49m) with Crosstree Yardarms + Rigging Cables
        for ((mz, mh) in arrayOf(28.5f to 15.5f, 49.0f to 11.5f)) {
            proj(0f, keelY + 4.5f, mz, w, h, p0)
            proj(mh * 0.24f, keelY + 4.5f + mh, mz, w, h, p1)
            if (p0[3] > 0.5f && p1[3] > 0.5f) {
                val fog = (1f - exp(-p0[3] * 0.032f)).coerceIn(0f, 0.9f)
                linePaint.strokeWidth = (3.2f * d * (16f / p0[3].coerceAtLeast(5f))).coerceIn(1.2f * d, 5f * d)
                linePaint.color = blendColor(0xFF7B6248.toInt(), fogArgb, fog)
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                proj(mh * 0.20f - 3.6f, keelY + 4.5f + mh * 0.78f, mz, w, h, p2)
                proj(mh * 0.20f + 3.6f, keelY + 4.5f + mh * 0.78f, mz, w, h, p3)
                if (p2[3] > 0.5f && p3[3] > 0.5f) {
                    linePaint.strokeWidth = 1.6f * d
                    canvas.drawLine(p2[0], p2[1], p3[0], p3[1], linePaint)
                }
            }
        }

        // Sunken Golden Treasure Chest & Brass Ship's Wheel inside Open Midships Cargo Hold (Z=40.5m)
        // + Twin 4-Blade Bronze Stern Propellers (Z=60.5m) + Hawse Anchor Chain (Z=22.2m)!
        proj(0.6f, keelY + 0.9f, 41.0f, w, h, p0)
        if (p0[3] in 1.0f..44f) {
            val cr = (5.5f * d * (14f / p0[3].coerceAtLeast(3f))).coerceIn(2.5f * d, 14f * d)
            fillPaint.color = 0xFF8B5A2B.toInt()
            canvas.drawRect(p0[0] - cr, p0[1] - cr * 0.65f, p0[0] + cr, p0[1] + cr * 0.65f, fillPaint)
            fillPaint.color = 0xFFFFD166.toInt()
            canvas.drawRect(p0[0] - cr * 0.82f, p0[1] - cr * 0.35f, p0[0] + cr * 0.82f, p0[1] + cr * 0.10f, fillPaint)
        }
        // Brass 8-spoke Ship's Helm inside Timber Wheelhouse (Z=33.8m)
        proj(0.0f, keelY + 6.4f, 33.8f, w, h, p0)
        if (p0[3] in 1.0f..40f) {
            val hr = (4.8f * d * (14f / p0[3].coerceAtLeast(3f))).coerceIn(2.2f * d, 13f * d)
            linePaint.strokeWidth = 1.4f * d
            linePaint.color = 0xFFF4C95D.toInt()
            canvas.drawCircle(p0[0], p0[1], hr, linePaint)
            for (sp in 0 until 4) {
                val a = sp * (PI.toFloat() / 4f)
                canvas.drawLine(p0[0] - cos(a) * hr, p0[1] - sin(a) * hr, p0[0] + cos(a) * hr, p0[1] + sin(a) * hr, linePaint)
            }
        }
        // Twin 4-Blade Bronze Stern Propellers at Z = 60.4m
        for (pSide in floatArrayOf(-1.65f, 1.65f)) {
            proj(pSide, keelY + 1.15f, 60.4f, w, h, p0)
            if (p0[3] in 1.0f..48f) {
                val pr = (6.2f * d * (14f / p0[3].coerceAtLeast(3.5f))).coerceIn(2.5f * d, 16f * d)
                linePaint.strokeWidth = 2.1f * d
                linePaint.color = 0xFFD4A359.toInt()
                for (bl in 0 until 4) {
                    val ba = bl * (PI.toFloat() * 0.5f) + 0.35f
                    canvas.drawLine(p0[0], p0[1], p0[0] + cos(ba) * pr, p0[1] + sin(ba) * pr, linePaint)
                }
            }
        }

        // Bioluminescent / Floodlit Brass Portholes along hull + Archaeological Discovery Beacons!
        for (pz in intArrayOf(26, 30, 34, 52, 56)) {
            for (side in intArrayOf(-1, 1)) {
                proj(side * 3.8f, keelY + 3.2f + side * 0.8f, pz.toFloat(), w, h, p0)
                if (p0[3] in 1.0f..48f) {
                    fillPaint.color = if (engine.nightBiolumMode) 0xCC38F8FF.toInt() else 0xCCF4C95D.toInt()
                    canvas.drawCircle(p0[0], p0[1], (2.8f * d * (14f / p0[3].coerceAtLeast(4f))).coerceIn(1.5f * d, 6f * d), fillPaint)
                }
            }
        }

        // Active Bathymetric Sonar Outgoing Wavefront + Physical Reflected Echo Return Waves off Wreck, Reef & Fauna!
        if (engine.sonarPingAgeSec < UnderwaterReefShipwreckEngine.SONAR_ACTIVE_WINDOW_SEC) {
            val rOut = engine.sonarPingAgeSec * UnderwaterReefShipwreckEngine.SONAR_WAVE_SPEED_MPS
            if (rOut <= UnderwaterReefShipwreckEngine.SONAR_MAX_RANGE_M) {
                linePaint.strokeWidth = 1.7f * d
                val outAlpha = ((1f - rOut / UnderwaterReefShipwreckEngine.SONAR_MAX_RANGE_M) * 215f).toInt().coerceIn(24, 220)
                linePaint.color = Color.argb(outAlpha, 56, 248, 255)
                var prevOk = false
                var lx = 0f; var ly = 0f
                for (seg in 0..28) {
                    val a = (seg / 28f) * 2f * PI.toFloat()
                    val sx = engine.sonarOriginX + cos(a) * rOut
                    val sz = engine.sonarOriginZ + sin(a) * rOut
                    val sy = engine.seafloorAt(sx, sz) + 0.65f
                    proj(sx, sy, sz, w, h, p0)
                    if (p0[3] > 0.6f) {
                        if (prevOk) canvas.drawLine(lx, ly, p0[0], p0[1], linePaint)
                        lx = p0[0]; ly = p0[1]; prevOk = true
                    } else {
                        prevOk = false
                    }
                }
            }

            // Physical Return Echo Wavefronts bouncing off 3D Underwater Objects back toward the Submersible!
            for (refl in engine.currentSonarReflectors()) {
                val dx = refl.worldX - engine.sonarOriginX
                val dy = refl.worldY - engine.sonarOriginY
                val dz = refl.worldZ - engine.sonarOriginZ
                val dHit = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.5f)
                if (dHit > UnderwaterReefShipwreckEngine.SONAR_MAX_RANGE_M || rOut < dHit) continue
                val rEcho = rOut - dHit
                val maxEchoSpan = dHit + 14f
                if (rEcho > maxEchoSpan) continue
                val echoFade = (1f - (rEcho / maxEchoSpan)).coerceIn(0f, 1f) * refl.reflectivity01
                val echoAlpha = (echoFade * 235f).toInt().coerceIn(28, 235)

                // Reflected directional acoustic arc propagating from struck object back toward submersible `(posX, posY, posZ)`
                val backAz = atan2((engine.posZ - refl.worldZ).toDouble(), (engine.posX - refl.worldX).toDouble()).toFloat()
                linePaint.strokeWidth = 2.0f * d
                linePaint.color = Color.argb(echoAlpha, 52, 211, 153) // Emerald-gold acoustic return echo!
                var prevEchoOk = false
                var ex0 = 0f; var ey0 = 0f
                for (arcIdx in -8..8) {
                    val ang = backAz + (arcIdx / 8f) * 1.15f
                    val wx = refl.worldX + cos(ang) * rEcho
                    val wz = refl.worldZ + sin(ang) * rEcho
                    val fracToSub = (rEcho / dHit).coerceIn(0f, 1f)
                    val wy = refl.worldY + (engine.posY - refl.worldY) * fracToSub
                    proj(wx, wy, wz, w, h, p0)
                    if (p0[3] > 0.55f) {
                        if (prevEchoOk) canvas.drawLine(ex0, ey0, p0[0], p0[1], linePaint)
                        ex0 = p0[0]; ey0 = p0[1]; prevEchoOk = true
                    } else {
                        prevEchoOk = false
                    }
                }
                // Illuminated target acoustic signature ring + label blip on object hit!
                proj(refl.worldX, refl.worldY, refl.worldZ, w, h, p0)
                if (p0[3] in 0.8f..72f) {
                    val blipR = (refl.targetRadiusM * 5.5f * d / (p0[3] * 0.12f).coerceAtLeast(0.6f)).coerceIn(3.5f * d, 18f * d)
                    linePaint.strokeWidth = 1.4f * d
                    linePaint.color = Color.argb(echoAlpha, 250, 204, 21)
                    canvas.drawCircle(p0[0], p0[1], blipR, linePaint)
                }
            }
        }
    }

    private fun drawMarineFaunaAndBubbles(canvas: Canvas, w: Float, h: Float, d: Float, fogArgb: Int) {
        GrovePiTessellationMath.beginTriangleBatch()

        // 1) 3D Articulated Carangiform Boids Schooling Reef Fish (3D snout, countershaded mid-flank, peduncle & oscillating forked caudal fin!)
        for (i in 0 until UnderwaterReefShipwreckEngine.FISH_COUNT) {
            val fx = engine.fishX[i]; val fy = engine.fishY[i]; val fz = engine.fishZ[i]
            proj(fx, fy, fz, w, h, p0)
            if (p0[3] !in 1.1f..42f || isOccludedBySeafloor(p0[0], p0[1], p0[3], w, h, 0.30f)) continue
            val hdg = engine.fishHeading[i]
            val pitch = engine.fishPitch[i]
            val cp = cos(pitch); val spPitch = sin(pitch)
            val fwdX = sin(hdg) * cp; val fwdY = spPitch; val fwdZ = cos(hdg) * cp
            val latX = cos(hdg); val latZ = -sin(hdg)

            val phase = engine.fishTailPhase[i]
            val midFlex = sin(phase) * 0.055f
            val pedFlex = sin(phase - 0.85f) * 0.135f
            val tailFlex = sin(phase - 1.55f) * 0.23f

            val dorsalRaw = when (engine.fishSpecies[i]) {
                0 -> 0xFFFACC15.toInt() // Yellow Tang dorsal gold
                1 -> 0xFF0EA5E9.toInt() // Neon Damselfish sapphire
                else -> 0xFFF43F5E.toInt() // Coral Anthias rose-coral
            }
            val flankRaw = when (engine.fishSpecies[i]) {
                0 -> 0xFFFDE047.toInt()
                1 -> 0xFF38F8FF.toInt()
                else -> 0xFFFB923C.toInt()
            }
            val bellyRaw = 0xFFF1F5F9.toInt()
            val fog = (1f - exp(-p0[3] * 0.046f)).coerceIn(0f, 0.93f)
            val dorsalCol = blendColor(dorsalRaw, fogArgb, fog)
            val flankCol = blendColor(flankRaw, fogArgb, fog)
            val bellyCol = blendColor(bellyRaw, fogArgb, fog)

            // 3D anatomical landmarks: Nose -> Mid-Dorsal / Mid-Ventral / Mid-Lateral -> Caudal Peduncle -> Forked Caudal Fin Lobes
            proj(fx + fwdX * 0.44f, fy + fwdY * 0.44f, fz + fwdZ * 0.44f, w, h, p1) // snout
            proj(fx + fwdX * 0.05f + latX * midFlex, fy + 0.18f, fz + fwdZ * 0.05f + latZ * midFlex, w, h, p2) // dorsal crest
            proj(fx + fwdX * 0.04f + latX * midFlex, fy - 0.15f, fz + fwdZ * 0.04f + latZ * midFlex, w, h, p3) // ventral keel
            proj(fx - fwdX * 0.30f + latX * pedFlex, fy - fwdY * 0.30f, fz - fwdZ * 0.30f + latZ * pedFlex, w, h, p4) // caudal peduncle
            if (p1[3] <= 0.4f || p2[3] <= 0.4f || p3[3] <= 0.4f || p4[3] <= 0.4f) continue

            // Anterior & posterior countershaded 3D body triangles
            GrovePiTessellationMath.pushTriangle(p1[0], p1[1], flankCol, p2[0], p2[1], dorsalCol, p4[0], p4[1], flankCol)
            GrovePiTessellationMath.pushTriangle(p1[0], p1[1], flankCol, p4[0], p4[1], flankCol, p3[0], p3[1], bellyCol)

            // Swept Dorsal Fin
            proj(fx - fwdX * 0.12f + latX * midFlex, fy + 0.27f, fz - fwdZ * 0.12f + latZ * midFlex, w, h, p5)
            if (p5[3] > 0.4f) {
                GrovePiTessellationMath.pushTriangle(p2[0], p2[1], dorsalCol, p5[0], p5[1], dorsalCol, p4[0], p4[1], flankCol)
            }

            // Oscillating Forked Caudal Tail Fin (upper & lower lobes)
            proj(fx - fwdX * 0.54f + latX * tailFlex, fy - fwdY * 0.54f + 0.19f, fz - fwdZ * 0.54f + latZ * tailFlex, w, h, p2)
            proj(fx - fwdX * 0.46f + latX * tailFlex * 0.85f, fy - fwdY * 0.46f, fz - fwdZ * 0.46f + latZ * tailFlex * 0.85f, w, h, p5)
            proj(fx - fwdX * 0.54f + latX * tailFlex, fy - fwdY * 0.54f - 0.19f, fz - fwdZ * 0.54f + latZ * tailFlex, w, h, p3)
            if (p2[3] > 0.4f && p3[3] > 0.4f && p5[3] > 0.4f) {
                GrovePiTessellationMath.pushTriangle(p4[0], p4[1], flankCol, p2[0], p2[1], dorsalCol, p5[0], p5[1], bellyCol)
                GrovePiTessellationMath.pushTriangle(p4[0], p4[1], flankCol, p5[0], p5[1], bellyCol, p3[0], p3[1], dorsalCol)
            }
        }

        // 1B) Rare Surface-Diving 3D Sea Otters (`Enhydra lutris`) in Shallow Kelp Cove!
        for (o in 0 until engine.otterCount) {
            if (!engine.otterActive[o]) continue
            drawArticulatedSeaOtter3D(o, w, h, fogArgb)
        }

        // 2) Closed 3D Volumetric Cambered-Hydrofoil Mesh Manta Ray is rendered after batch flush via painter-sorted 3D mesh

        // 3) Green Sea Turtle (`Chelonia mydas`) gliding over reef with scuted carapace & flapping fore-flippers
        val tx = engine.turtleX; val ty = engine.turtleY; val tz = engine.turtleZ
        proj(tx, ty + 0.36f, tz, w, h, p0)
        val turtleOccluded = p0[3] > 0.5f && isOccludedBySeafloor(p0[0], p0[1], p0[3], w, h, 0.40f)
        proj(tx - 0.85f, ty, tz - 0.65f, w, h, p1)
        proj(tx + 0.85f, ty, tz - 0.65f, w, h, p2)
        proj(tx, ty, tz + 0.95f, w, h, p3)
        if (!turtleOccluded && p0[3] > 0.6f && p1[3] > 0.6f && p2[3] > 0.6f && p3[3] > 0.6f) {
            val tFog = (1f - exp(-p0[3] * 0.03f)).coerceIn(0f, 0.85f)
            val tCol = blendColor(0xFF3F7D63.toInt(), fogArgb, tFog)
            val tRidge = blendColor(0xFF6B9E78.toInt(), fogArgb, tFog)
            GrovePiTessellationMath.pushTriangle(p0[0], p0[1], tRidge, p1[0], p1[1], tCol, p3[0], p3[1], tCol)
            GrovePiTessellationMath.pushTriangle(p0[0], p0[1], tRidge, p3[0], p3[1], tCol, p2[0], p2[1], tCol)
        }

        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)

        // 3A) Sea Turtle scuted hexagonal plates, head & ALL 4 hydrofoil flippers (2 fore-flippers + 2 hind paddle flippers!)
        proj(tx, ty + 0.14f, tz, w, h, p0)
        if (!turtleOccluded && p0[3] in 1.2f..46f && p0[0] in -40f..(w + 40f) && p0[1] in -40f..(h + 40f)) {
            val sc = (16f / p0[3].coerceAtLeast(3.5f)).coerceIn(0.35f, 2.0f) * d
            val flipStroke = sin(engine.simTimeSec * 2.6f) * 3.8f * sc
            val hindStroke = sin(engine.simTimeSec * 2.6f - 1.15f) * 1.8f * sc
            // Domed olive-emerald carapace rim & central scute ridges
            fillPaint.color = 0xEE3F7D63.toInt()
            canvas.drawOval(p0[0] - 4.8f * sc, p0[1] - 5.4f * sc, p0[0] + 4.8f * sc, p0[1] + 5.0f * sc, fillPaint)
            fillPaint.color = 0xDD4E6E58.toInt()
            canvas.drawCircle(p0[0], p0[1] - 7.0f * sc, 2.6f * sc, fillPaint) // Head
            // 2 Long Sweeping Fore-Flippers
            linePaint.strokeCap = Paint.Cap.ROUND
            linePaint.strokeWidth = 2.8f * sc
            linePaint.color = 0xEE588157.toInt()
            canvas.drawLine(p0[0] - 4.2f * sc, p0[1] - 2.8f * sc, p0[0] - 13.0f * sc, p0[1] - 0.8f * sc + flipStroke, linePaint)
            canvas.drawLine(p0[0] + 4.2f * sc, p0[1] - 2.8f * sc, p0[0] + 13.0f * sc, p0[1] - 0.8f * sc + flipStroke, linePaint)
            // 2 Hind Steering Paddle Flippers + Tail Nub (4 fins total!)
            linePaint.strokeWidth = 2.2f * sc
            linePaint.color = 0xEE4A7349.toInt()
            canvas.drawLine(p0[0] - 2.8f * sc, p0[1] + 3.6f * sc, p0[0] - 6.8f * sc, p0[1] + 7.2f * sc + hindStroke, linePaint)
            canvas.drawLine(p0[0] + 2.8f * sc, p0[1] + 3.6f * sc, p0[0] + 6.8f * sc, p0[1] + 7.2f * sc + hindStroke, linePaint)
            linePaint.strokeWidth = 1.1f * sc
            linePaint.color = 0xAA2D4A3E.toInt()
            canvas.drawOval(p0[0] - 4.8f * sc, p0[1] - 5.4f * sc, p0[0] + 4.8f * sc, p0[1] + 5.0f * sc, linePaint)
            canvas.drawLine(p0[0], p0[1] - 5.2f * sc, p0[0], p0[1] + 4.8f * sc, linePaint)
            canvas.drawLine(p0[0] - 4.2f * sc, p0[1] - 1.2f * sc, p0[0] + 4.2f * sc, p0[1] - 1.2f * sc, linePaint)
            canvas.drawLine(p0[0] - 3.8f * sc, p0[1] + 1.8f * sc, p0[0] + 3.8f * sc, p0[1] + 1.8f * sc, linePaint)
            linePaint.strokeCap = Paint.Cap.BUTT
        }

        // 3A2) Patrolling 3D Blacktip Reef Shark with strictly UPRIGHT vertical dorsal & heterocercal tail fins!
        val sx = engine.sharkX; val sy = engine.sharkY; val sz = engine.sharkZ
        val sFx = sin(engine.sharkHeading); val sFz = cos(engine.sharkHeading)
        val sRx = cos(engine.sharkHeading); val sRz = -sin(engine.sharkHeading)
        val tailWag = sin(engine.simTimeSec * 4.4f) * 0.42f
        proj(sx + sFx * 2.1f, sy, sz + sFz * 2.1f, w, h, p0)             // Nose
        proj(sx + sFx * 0.2f, sy + 0.34f, sz + sFz * 0.2f, w, h, p1)     // Dorsal spine
        proj(sx + sFx * 0.05f, sy + 1.22f, sz + sFz * 0.05f, w, h, p2)   // UPRIGHT dorsal apex (+Y!)
        proj(sx - sFx * 2.2f + sRx * tailWag, sy, sz - sFz * 2.2f + sRz * tailWag, w, h, p3) // Caudal peduncle
        if (p0[3] in 1.2f..56f && p1[3] > 0.6f && p2[3] > 0.6f && p3[3] > 0.6f && !isOccludedBySeafloor(p1[0], p1[1], p1[3], w, h, 0.45f)) {
            val sFog = (1f - exp(-p0[3] * 0.03f)).coerceIn(0f, 0.85f)
            val bodyCol = blendColor(0xFF546E7A.toInt(), fogArgb, sFog)
            val bellyCol = blendColor(0xFFD8E4EA.toInt(), fogArgb, sFog)
            val blackTipCol = blendColor(0xFF0F172A.toInt(), fogArgb, sFog)
            GrovePiTessellationMath.beginTriangleBatch()
            // Lateral body + white ventral countershading
            proj(sx + sFx * 0.2f, sy - 0.34f, sz + sFz * 0.2f, w, h, p4)
            GrovePiTessellationMath.pushTriangle(p0[0], p0[1], bodyCol, p1[0], p1[1], bodyCol, p3[0], p3[1], bodyCol)
            GrovePiTessellationMath.pushTriangle(p0[0], p0[1], bellyCol, p3[0], p3[1], bellyCol, p4[0], p4[1], bellyCol)
            // Upright vertical first dorsal fin with black apex
            proj(sx - sFx * 0.42f, sy + 0.28f, sz - sFz * 0.42f, w, h, p5)
            GrovePiTessellationMath.pushTriangle(p1[0], p1[1], bodyCol, p2[0], p2[1], blackTipCol, p5[0], p5[1], bodyCol)
            // Upright vertical heterocercal caudal tail fin
            proj(sx - sFx * 3.15f + sRx * tailWag * 1.45f, sy + 0.96f, sz - sFz * 3.15f + sRz * tailWag * 1.45f, w, h, p4)
            proj(sx - sFx * 2.85f + sRx * tailWag * 1.25f, sy - 0.54f, sz - sFz * 2.85f + sRz * tailWag * 1.25f, w, h, p5)
            GrovePiTessellationMath.pushTriangle(p3[0], p3[1], bodyCol, p4[0], p4[1], blackTipCol, p5[0], p5[1], bodyCol)
            // Swept lateral pectoral fins
            for (side in intArrayOf(-1, 1)) {
                proj(sx + sFx * 0.65f + sRx * side * 0.24f, sy - 0.14f, sz + sFz * 0.65f + sRz * side * 0.24f, w, h, p4)
                proj(sx + sFx * 0.15f + sRx * side * 1.18f, sy - 0.34f, sz + sFz * 0.15f + sRz * side * 1.18f, w, h, p5)
                proj(sx - sFx * 0.12f + sRx * side * 0.26f, sy - 0.18f, sz - sFz * 0.12f + sRz * side * 0.26f, w, h, p1)
                GrovePiTessellationMath.pushTriangle(p4[0], p4[1], bodyCol, p5[0], p5[1], blackTipCol, p1[0], p1[1], bellyCol)
            }
            GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)
        }

        // 3B) Pulsing Bioluminescent Moon Jellyfish (`Aurelia aurita`) with 4-leaf gonads & trailing oral arms!
        for (j in 0 until 7) {
            val jx = -16f + j * 5.8f + sin(engine.simTimeSec * 0.6f + j) * 2.2f
            val jz = 16f + (j * 7) % 34
            val jy = (-12f - (j % 4) * 3.8f + sin(engine.simTimeSec * 1.9f + j * 0.8f) * 0.9f)
                .coerceAtLeast(engine.seafloorAt(jx, jz) + 1.4f)
            proj(jx, jy, jz, w, h, p0)
            if (p0[3] in 1.5f..42f && p0[0] in -20f..(w + 20f) && p0[1] in -20f..(h + 20f) && !isOccludedBySeafloor(p0[0], p0[1], p0[3], w, h, 0.35f)) {
                val pulse = 0.82f + 0.18f * sin(engine.simTimeSec * 3.2f + j * 1.1f)
                val jr = (5.6f * d * pulse * (14f / p0[3].coerceAtLeast(3.5f))).coerceIn(2.4f * d, 16f * d)
                fillPaint.color = if (engine.nightBiolumMode) 0xAA6FFFE9.toInt() else 0x77A5F3FC
                hudRect.set(p0[0] - jr, p0[1] - jr * 0.85f, p0[0] + jr, p0[1] + jr * 0.55f)
                canvas.drawArc(hudRect, 180f, 180f, true, fillPaint)
                fillPaint.color = if (engine.nightBiolumMode) 0xCCF472B6.toInt() else 0x88E0AAFF.toInt()
                canvas.drawCircle(p0[0] - jr * 0.25f, p0[1] - jr * 0.32f, jr * 0.16f, fillPaint)
                canvas.drawCircle(p0[0] + jr * 0.25f, p0[1] - jr * 0.32f, jr * 0.16f, fillPaint)
                linePaint.strokeWidth = 1.0f * d
                linePaint.color = if (engine.nightBiolumMode) 0xCCF472B6.toInt() else 0x8867E8F9.toInt()
                for (t in -2..2) {
                    val tx0 = p0[0] + t * jr * 0.34f
                    val swayT = sin(engine.simTimeSec * 2.6f + j + t) * jr * 0.38f
                    canvas.drawLine(tx0, p0[1], tx0 + swayT, p0[1] + jr * 1.65f, linePaint)
                }
            }
        }

        // 3C) Closed 3D Volumetric Cambered-Hydrofoil Mesh Manta Ray (`Mobula birostris`) + Togglable 3D Ocean Streamlines
        drawVolumetricMantaRayMesh3D(canvas, w, h, d, fogArgb)
        if (engine.showOceanStreamlines) {
            drawOceanNavierStokesStreamlines3D(canvas, w, h, d)
        }

        // 3D) Articulate 8-Arm x 8-Segment 3D Giant Pacific Octopus + Depth-Sorted Escape-Covering Melanin Ink Cloud!
        drawArticulateOctopusAndEscapeInkCloud(canvas, w, h, d)

        // 3E) Bottlenose Dolphin Pod (live player-aware coordinates, melon forehead, falcate dorsal fin, swept pectoral flippers)
        for (di in 0 until 2) {
            val dx = engine.dolphinX[di]
            val dy = engine.dolphinY[di]
            val dz = engine.dolphinZ[di]
            proj(dx, dy, dz, w, h, p0)
            if (p0[3] in 1.5f..56f && p0[0] in -40f..(w + 40f) && p0[1] in -40f..(h + 40f) && !isOccludedBySeafloor(p0[0], p0[1], p0[3], w, h, 0.45f)) {
                val sc = (18f / p0[3].coerceAtLeast(4f)).coerceIn(0.38f, 2.2f) * d
                val dir = if (sin(engine.dolphinHeading[di]) >= 0f) 1f else -1f
                val fluke = sin(engine.simTimeSec * 6.5f + di) * 3.8f * sc
                canvas.save()
                canvas.translate(p0[0], p0[1])
                canvas.scale(dir, 1f)
                // Streamlined fusiform body + rounded melon forehead + rostrum beak
                fillPaint.color = 0xDD64748B.toInt()
                canvas.drawOval(-14.5f * sc, -4.6f * sc, 12.5f * sc, 4.2f * sc, fillPaint)
                canvas.drawCircle(9.2f * sc, -1.3f * sc, 3.3f * sc, fillPaint) // Melon
                canvas.drawOval(11.0f * sc, -1.2f * sc, 17.8f * sc, 1.3f * sc, fillPaint) // Rostrum
                // Counter-shaded pearl belly
                fillPaint.color = 0xDDE2E8F0.toInt()
                canvas.drawOval(-9.5f * sc, 0.4f * sc, 10.5f * sc, 4.0f * sc, fillPaint)
                // Curved falcate dorsal fin + swept pectoral flippers + notched tail fluke
                fillPaint.color = 0xDD475569.toInt()
                faunaPath.reset()
                faunaPath.moveTo(-3.2f * sc, -4.0f * sc)
                faunaPath.quadTo(-0.5f * sc, -10.8f * sc, -5.2f * sc, -9.8f * sc)
                faunaPath.quadTo(-3.5f * sc, -6.5f * sc, 2.6f * sc, -3.8f * sc)
                faunaPath.close()
                canvas.drawPath(faunaPath, fillPaint)
                // Pectoral flipper
                faunaPath.reset()
                faunaPath.moveTo(4.5f * sc, 2.2f * sc)
                faunaPath.lineTo(0.2f * sc, 8.2f * sc)
                faunaPath.lineTo(7.2f * sc, 3.0f * sc)
                faunaPath.close()
                canvas.drawPath(faunaPath, fillPaint)
                // Tail peduncle & notched flukes
                canvas.drawOval(-20.0f * sc, -4.8f * sc + fluke, -12.5f * sc, -0.2f * sc + fluke, fillPaint)
                canvas.drawOval(-20.0f * sc, 0.2f * sc + fluke, -12.5f * sc, 4.8f * sc + fluke, fillPaint)
                // Eye
                fillPaint.color = 0xFF0F172A.toInt()
                canvas.drawCircle(10.6f * sc, -1.2f * sc, 0.85f * sc, fillPaint)
                if (di == 0) {
                    val ringR = ((engine.simTimeSec * 24f) % 22f) * sc
                    linePaint.strokeWidth = 1.2f * d
                    linePaint.color = 0x8838F8FF.toInt()
                    canvas.drawCircle(18f * sc, 0f, ringR, linePaint)
                }
                canvas.restore()
            }
        }

        // 3F) Playful Harbor Seals (live player-aware coordinates, dappled pelage, fore-flippers, sweeping hind flippers)
        for (si in 0 until 2) {
            val sx = engine.sealX[si]
            val sy = engine.sealY[si]
            val sz = engine.sealZ[si]
            proj(sx, sy, sz, w, h, p0)
            if (p0[3] in 1.5f..52f && p0[0] in -40f..(w + 40f) && p0[1] in -40f..(h + 40f) && !isOccludedBySeafloor(p0[0], p0[1], p0[3], w, h, 0.45f)) {
                val sc = (16f / p0[3].coerceAtLeast(4f)).coerceIn(0.36f, 2.0f) * d
                val dir = if (sin(engine.sealHeading[si]) >= 0f) 1f else -1f
                val hindSweep = sin(engine.simTimeSec * 5.2f + si * 1.7f) * 2.8f * sc
                canvas.save()
                canvas.translate(p0[0], p0[1])
                canvas.scale(dir, 1f)
                fillPaint.color = 0xDD78716C.toInt()
                canvas.drawOval(-11.5f * sc, -4.1f * sc, 9.2f * sc, 4.1f * sc, fillPaint)
                canvas.drawCircle(9.8f * sc, -1.8f * sc, 3.7f * sc, fillPaint)
                canvas.drawOval(11.2f * sc, -2.0f * sc, 14.5f * sc, 0.4f * sc, fillPaint) // Snout
                // Fore-flippers & sweeping paired hind flippers
                fillPaint.color = 0xDD57534E.toInt()
                canvas.drawOval(2.0f * sc, 2.2f * sc, 6.8f * sc, 7.2f * sc, fillPaint)
                canvas.drawOval(-16.5f * sc, -3.2f * sc + hindSweep, -10.5f * sc, 0.2f * sc + hindSweep, fillPaint)
                canvas.drawOval(-16.5f * sc, 0.0f * sc - hindSweep * 0.6f, -10.5f * sc, 3.4f * sc - hindSweep * 0.6f, fillPaint)
                // Dappled silver-tan spots
                fillPaint.color = 0xDDBFB8B0.toInt()
                canvas.drawCircle(-4.5f * sc, -1.2f * sc, 1.3f * sc, fillPaint)
                canvas.drawCircle(-0.5f * sc, 0.6f * sc, 1.5f * sc, fillPaint)
                canvas.drawCircle(3.5f * sc, -1.0f * sc, 1.2f * sc, fillPaint)
                // Expressive dark eye + muzzle vibrissae whiskers
                fillPaint.color = 0xFF0F172A.toInt()
                canvas.drawCircle(11.0f * sc, -2.4f * sc, 0.95f * sc, fillPaint)
                linePaint.strokeWidth = 0.8f * sc
                linePaint.color = 0xCCE7E5E4.toInt()
                canvas.drawLine(13.2f * sc, -0.6f * sc, 16.5f * sc, -1.6f * sc, linePaint)
                canvas.drawLine(13.2f * sc, -0.2f * sc, 16.8f * sc, 0.4f * sc, linePaint)
                canvas.drawLine(13.0f * sc, 0.1f * sc, 16.0f * sc, 1.6f * sc, linePaint)
                canvas.restore()
            }
        }

        // 3G) Majestic Humpback Whale — Live Player-Aware 3D Multi-Segment Humpback Whale (`Megaptera novaeangliae`)
        run {
            val wx = engine.whaleX
            val wz = engine.whaleZ
            val wy = engine.whaleY
            val hdg = engine.whaleHeading
            val wFwdX = sin(hdg); val wFwdZ = cos(hdg)
            val wLatX = cos(hdg); val wLatZ = -sin(hdg)
            val flukePhase = engine.simTimeSec * 1.75f
            val whaleCol = blendColor(0xFF1E293B.toInt(), fogArgb, 0.25f)
            val bellyCol = blendColor(0xFFD8E3EE.toInt(), fogArgb, 0.22f)
            val pleatCol = blendColor(0xFF475569.toInt(), fogArgb, 0.24f)

            // 9 axial spinal stations from rostrum (+5.8m) to caudal peduncle (-6.6m)
            val spineS = floatArrayOf(5.8f, 4.4f, 2.8f, 1.0f, -0.8f, -2.6f, -4.2f, -5.5f, -6.7f)
            val spineR = floatArrayOf(0.42f, 1.05f, 1.48f, 1.56f, 1.38f, 1.05f, 0.72f, 0.44f, 0.26f)
            val spineScreenX = FloatArray(9)
            val spineScreenY = FloatArray(9)
            val spineRadPx = FloatArray(9)
            var allVis = true
            for (s in 0 until 9) {
                val uAft = (5.8f - spineS[s]) / 12.5f
                val undulateY = sin(flukePhase - uAft * 2.5f) * (0.12f + 0.85f * uAft * uAft)
                val ax = wx + wFwdX * spineS[s]
                val ay = wy + undulateY
                val az = wz + wFwdZ * spineS[s]
                proj(ax, ay, az, w, h, p0)
                if (p0[3] <= 2.5f || p0[3] > 95f) {
                    allVis = false
                    break
                }
                spineScreenX[s] = p0[0]
                spineScreenY[s] = p0[1]
                spineRadPx[s] = (spineR[s] * p0[2]).coerceIn(2f * d, 96f * d)
            }
            if (allVis && !isOccludedBySeafloor(spineScreenX[3], spineScreenY[3], hypot(hypot(wx - camX, wy - camY), wz - camZ), w, h, 0.9f)) {
                // Volumetric articulated fuselage rings (far-to-near blended silhouette + bright ventral pleats)
                for (s in 8 downTo 1) {
                    val mx = 0.5f * (spineScreenX[s] + spineScreenX[s - 1])
                    val my = 0.5f * (spineScreenY[s] + spineScreenY[s - 1])
                    val mr = 0.5f * (spineRadPx[s] + spineRadPx[s - 1])
                    fillPaint.color = whaleCol
                    canvas.drawCircle(spineScreenX[s], spineScreenY[s], spineRadPx[s], fillPaint)
                    canvas.drawCircle(mx, my, mr, fillPaint)
                    if (s in 1..4) {
                        fillPaint.color = bellyCol
                        hudRect.set(mx - mr * 0.78f, my + mr * 0.12f, mx + mr * 0.78f, my + mr * 0.92f)
                        canvas.drawOval(hudRect, fillPaint)
                    }
                }
                fillPaint.color = whaleCol
                canvas.drawCircle(spineScreenX[0], spineScreenY[0], spineRadPx[0], fillPaint)

                // Long sweeping scalloped pectoral flippers in 3D
                for (side in floatArrayOf(-1f, 1f)) {
                    val fOsc = cos(flukePhase - 0.5f) * 0.45f
                    val shoulderX = wx + wFwdX * 2.2f + wLatX * (side * 1.15f)
                    val shoulderY = wy - 0.35f
                    val shoulderZ = wz + wFwdZ * 2.2f + wLatZ * (side * 1.15f)
                    val elbowX = wx + wFwdX * 0.4f + wLatX * (side * 2.85f)
                    val elbowY = wy - 0.95f + fOsc * 0.45f
                    val elbowZ = wz + wFwdZ * 0.4f + wLatZ * (side * 2.85f)
                    val tipX = wx - wFwdX * 1.9f + wLatX * (side * 4.45f)
                    val tipY = wy - 1.35f + fOsc
                    val tipZ = wz - wFwdZ * 1.9f + wLatZ * (side * 4.45f)
                    proj(shoulderX, shoulderY, shoulderZ, w, h, p0)
                    proj(elbowX, elbowY, elbowZ, w, h, p1)
                    proj(tipX, tipY, tipZ, w, h, p2)
                    if (p0[3] > 2.5f && p1[3] > 2.5f && p2[3] > 2.5f) {
                        faunaPath.reset()
                        faunaPath.moveTo(p0[0], p0[1])
                        faunaPath.lineTo(p1[0], p1[1])
                        faunaPath.lineTo(p2[0], p2[1])
                        faunaPath.lineTo(p0[0] - (p1[0] - p0[0]) * 0.18f, p0[1] + spineRadPx[2] * 0.42f)
                        faunaPath.close()
                        fillPaint.color = bellyCol
                        canvas.drawPath(faunaPath, fillPaint)
                    }
                }

                // Dorsal hump & curved dorsal fin at s=4..5
                val dRootX = wx - wFwdX * 1.2f; val dRootZ = wz - wFwdZ * 1.2f
                val dTipX = wx - wFwdX * 2.15f; val dTipZ = wz - wFwdZ * 2.15f
                proj(dRootX, wy + 1.18f, dRootZ, w, h, p0)
                proj(dTipX, wy + 2.08f, dTipZ, w, h, p1)
                proj(dRootX - wFwdX * 1.6f, wy + 1.02f, dRootZ - wFwdZ * 1.6f, w, h, p2)
                if (p0[3] > 2.5f && p1[3] > 2.5f && p2[3] > 2.5f) {
                    faunaPath.reset()
                    faunaPath.moveTo(p0[0], p0[1])
                    faunaPath.lineTo(p1[0], p1[1])
                    faunaPath.lineTo(p2[0], p2[1])
                    faunaPath.close()
                    fillPaint.color = whaleCol
                    canvas.drawPath(faunaPath, fillPaint)
                }

                // Articulated notched horizontal 3D tail flukes at peduncle (s=8)
                val tailWaveY = sin(flukePhase - 2.4f) * 0.96f
                val pedX = wx - wFwdX * 6.7f; val pedY = wy + tailWaveY; val pedZ = wz - wFwdZ * 6.7f
                proj(pedX, pedY, pedZ, w, h, p0)
                proj(pedX - wFwdX * 1.4f + wLatX * 2.95f, pedY + tailWaveY * 0.25f, pedZ - wFwdZ * 1.4f + wLatZ * 2.95f, w, h, p1)
                proj(pedX - wFwdX * 0.7f, pedY + tailWaveY * 0.12f, pedZ - wFwdZ * 0.7f, w, h, p2)
                proj(pedX - wFwdX * 1.4f - wLatX * 2.95f, pedY + tailWaveY * 0.25f, pedZ - wFwdZ * 1.4f - wLatZ * 2.95f, w, h, p3)
                if (p0[3] > 2.5f && p1[3] > 2.5f && p2[3] > 2.5f && p3[3] > 2.5f) {
                    faunaPath.reset()
                    faunaPath.moveTo(p0[0], p0[1])
                    faunaPath.lineTo(p1[0], p1[1])
                    faunaPath.lineTo(p2[0], p2[1])
                    faunaPath.lineTo(p3[0], p3[1])
                    faunaPath.close()
                    fillPaint.color = whaleCol
                    canvas.drawPath(faunaPath, fillPaint)
                    linePaint.strokeWidth = 1.4f * d
                    linePaint.color = pleatCol
                    canvas.drawPath(faunaPath, linePaint)
                }

                // Blowhole rising bubble mist + whale eye & tubercles + sonar harmonic ring
                fillPaint.color = 0x77E0F2FE
                val mistRise = ((engine.simTimeSec * 4.5f) % 10f) * d
                canvas.drawCircle(spineScreenX[1], spineScreenY[1] - spineRadPx[1] - mistRise, (2.4f + mistRise * 0.18f) * d, fillPaint)
                linePaint.strokeWidth = 1.4f * d
                linePaint.color = 0x66FDE047.toInt()
                val songR = ((engine.simTimeSec * 18f) % 44f) * d
                canvas.drawCircle(spineScreenX[0], spineScreenY[0], songR, linePaint)
            }
        }

        // 3H) Seafloor Benthic Life: Scuttling 8-Legged Reef Crabs, Segmented Spiny Lobsters & Fluted Giant Clams (`Tridacna gigas`)
        for (bi in 0 until 4) {
            // Reef Crabs scuttling sideways across seafloor with 8 jointed walking legs, articulated chelipeds & eye stalks
            val cx = -12f + bi * 8.5f + sin(engine.simTimeSec * 1.1f + bi * 2f) * 2.2f
            val cz = 18f + (bi % 2) * 12f
            proj(cx, -29.2f, cz, w, h, p0)
            if (p0[3] in 1.2f..36f && p0[0] in -20f..(w + 20f) && p0[1] in -20f..(h + 20f)) {
                val sc = (13f / p0[3].coerceAtLeast(3.5f)).coerceIn(0.35f, 1.8f) * d
                linePaint.strokeWidth = 1.35f * sc
                linePaint.color = 0xFFEF4444.toInt()
                for (leg in 0..3) {
                    val step = sin(engine.simTimeSec * 7.5f + bi + leg * 1.6f) * 1.1f * sc
                    val ly0 = p0[1] + (-1.8f + leg * 1.2f) * sc
                    // Left jointed leg (knee -> tarsus tip)
                    val lkx = p0[0] - 7.4f * sc
                    val lky = ly0 - 1.1f * sc + step
                    canvas.drawLine(p0[0] - 4.2f * sc, ly0, lkx, lky, linePaint)
                    canvas.drawLine(lkx, lky, p0[0] - 10.2f * sc, ly0 + 2.4f * sc + step, linePaint)
                    // Right jointed leg
                    val rkx = p0[0] + 7.4f * sc
                    val rky = ly0 - 1.1f * sc - step
                    canvas.drawLine(p0[0] + 4.2f * sc, ly0, rkx, rky, linePaint)
                    canvas.drawLine(rkx, rky, p0[0] + 10.2f * sc, ly0 + 2.4f * sc - step, linePaint)
                }
                // Scalloped crimson carapace + stalked compound eyes + raised articulated pincer claws
                fillPaint.color = 0xFFDC2626.toInt()
                canvas.drawOval(p0[0] - 5.8f * sc, p0[1] - 3.4f * sc, p0[0] + 5.8f * sc, p0[1] + 3.2f * sc, fillPaint)
                fillPaint.color = 0xFF0F172A.toInt()
                canvas.drawCircle(p0[0] - 1.8f * sc, p0[1] - 3.8f * sc, 0.75f * sc, fillPaint)
                canvas.drawCircle(p0[0] + 1.8f * sc, p0[1] - 3.8f * sc, 0.75f * sc, fillPaint)
                val snap = 0.7f + 0.5f * sin(engine.simTimeSec * 3.8f + bi)
                linePaint.strokeWidth = 1.7f * sc
                linePaint.color = 0xFFF87171.toInt()
                canvas.drawLine(p0[0] - 3.8f * sc, p0[1] - 2.6f * sc, p0[0] - 6.0f * sc, p0[1] - 5.8f * sc, linePaint)
                canvas.drawLine(p0[0] + 3.8f * sc, p0[1] - 2.6f * sc, p0[0] + 6.0f * sc, p0[1] - 5.8f * sc, linePaint)
                canvas.drawCircle(p0[0] - 6.2f * sc, p0[1] - 6.2f * sc, 1.8f * sc * snap.coerceAtLeast(0.65f), linePaint)
                canvas.drawCircle(p0[0] + 6.2f * sc, p0[1] - 6.2f * sc, 1.8f * sc * snap.coerceAtLeast(0.65f), linePaint)
            }

            // Spiny Lobsters (`Panulirus interruptus`) with segmented abdomen rings, spread 5-lobe tail fan, walking legs & sweeping whip antennae
            if (bi < 2) {
                val lx = -4f + bi * 14f + cos(engine.simTimeSec * 0.5f + bi) * 1.6f
                val lz = 26f + bi * 7f
                proj(lx, -29.0f, lz, w, h, p0)
                if (p0[3] in 1.2f..36f && p0[0] in -25f..(w + 25f) && p0[1] in -25f..(h + 25f)) {
                    val sc = (14f / p0[3].coerceAtLeast(3.5f)).coerceIn(0.35f, 1.8f) * d
                    // Spread tail fan (uropods + telson)
                    fillPaint.color = 0xFFD97706.toInt()
                    for (fn in -2..2) {
                        canvas.drawCircle(p0[0] - 9.8f * sc, p0[1] + fn * 1.15f * sc, 1.35f * sc, fillPaint)
                    }
                    // 4 segmented abdomen somites + spiny cephalothorax carapace
                    for (seg in 0..3) {
                        fillPaint.color = if (seg % 2 == 0) 0xFFB45309.toInt() else 0xFF92400E.toInt()
                        val sx0 = p0[0] + (-7.6f + seg * 2.4f) * sc
                        canvas.drawOval(sx0 - 1.8f * sc, p0[1] - (2.0f + seg * 0.15f) * sc, sx0 + 1.8f * sc, p0[1] + (2.0f + seg * 0.15f) * sc, fillPaint)
                    }
                    fillPaint.color = 0xFFB45309.toInt()
                    canvas.drawOval(p0[0] - 0.5f * sc, p0[1] - 2.8f * sc, p0[0] + 6.8f * sc, p0[1] + 2.8f * sc, fillPaint)
                    // Walking legs + long sweeping golden whip antennae
                    linePaint.strokeWidth = 1.05f * sc
                    linePaint.color = 0xFFD97706.toInt()
                    for (wl in 0..3) {
                        val wx0 = p0[0] + (0.5f + wl * 1.4f) * sc
                        canvas.drawLine(wx0, p0[1] + 2.2f * sc, wx0 + 1.6f * sc, p0[1] + 5.2f * sc, linePaint)
                    }
                    val antSway = sin(engine.simTimeSec * 1.9f + bi) * 2.4f * sc
                    linePaint.color = 0xFFF59E0B.toInt()
                    canvas.drawLine(p0[0] + 6.4f * sc, p0[1] - 1.2f * sc, p0[0] + 19.5f * sc, p0[1] - 7.8f * sc + antSway, linePaint)
                    canvas.drawLine(p0[0] + 6.4f * sc, p0[1] + 1.2f * sc, p0[0] + 19.5f * sc, p0[1] + 5.8f * sc + antSway, linePaint)
                }
            }

            // Giant Clams (`Tridacna gigas`) with fluted radial shell ribs, iridescent eyespot mantle & reactive proximity clamp!
            val clamX = -15f + bi * 10.5f
            val clamZ = 21f + (bi % 3) * 8f
            proj(clamX, -29.1f, clamZ, w, h, p0)
            if (p0[3] in 1.2f..38f && p0[0] in -25f..(w + 25f) && p0[1] in -25f..(h + 25f)) {
                val sc = (15f / p0[3].coerceAtLeast(3.5f)).coerceIn(0.38f, 2.0f) * d
                val subNear = hypot(engine.posX - clamX, engine.posZ - clamZ) < 9.5f
                val openGap = if (subNear) 0.9f * sc else (4.5f + sin(engine.simTimeSec * 1.4f + bi) * 0.8f) * sc
                // Upper & lower fluted limestone shell valves
                fillPaint.color = 0xFFD6D3D1.toInt()
                canvas.drawOval(p0[0] - 8.0f * sc, p0[1] - 2.8f * sc - openGap, p0[0] + 8.0f * sc, p0[1] + 1.4f * sc, fillPaint)
                canvas.drawOval(p0[0] - 8.0f * sc, p0[1] - 1.4f * sc, p0[0] + 8.0f * sc, p0[1] + 4.2f * sc, fillPaint)
                // Fluted radial shell ribs
                linePaint.strokeWidth = 1.0f * sc
                linePaint.color = 0xFFA8A29E.toInt()
                for (rib in -2..2) {
                    val rx = p0[0] + rib * 2.5f * sc
                    canvas.drawLine(p0[0] + rib * 1.1f * sc, p0[1] + 3.9f * sc, rx, p0[1] + 0.4f * sc, linePaint)
                }
                if (!subNear) {
                    val mantleCol = if (bi % 2 == 0) 0xFF0EA5E9.toInt() else 0xFF10B981.toInt()
                    fillPaint.color = mantleCol
                    canvas.drawOval(p0[0] - 6.4f * sc, p0[1] - openGap * 0.72f, p0[0] + 6.4f * sc, p0[1] + 1.2f * sc, fillPaint)
                    // Glowing hyaline eyespots (ocelli) along scalloped mantle margin + inhalant siphon
                    fillPaint.color = if (bi % 2 == 0) 0xFF7DD3FC.toInt() else 0xFFA7F3D0.toInt()
                    for (oc in -2..2) {
                        canvas.drawCircle(p0[0] + oc * 2.1f * sc, p0[1] - openGap * 0.35f, 0.7f * sc, fillPaint)
                    }
                    fillPaint.color = 0xAA0F172A.toInt()
                    canvas.drawOval(p0[0] - 1.6f * sc, p0[1] - openGap * 0.30f, p0[0] + 1.6f * sc, p0[1] + 0.35f * sc, fillPaint)
                } else {
                    linePaint.strokeWidth = 1.1f * d
                    linePaint.color = 0xCCADE8F4.toInt()
                    canvas.drawCircle(p0[0], p0[1] - 7f * sc, 2.8f * sc, linePaint)
                }
            }
        }

        // 4) Rising 3D Bubbles & Marine Snow Particulates
        linePaint.strokeWidth = 1.0f * d
        for (b in 0 until UnderwaterReefShipwreckEngine.BUBBLE_COUNT) {
            proj(engine.bubX[b], engine.bubY[b], engine.bubZ[b], w, h, p0)
            if (p0[3] in 0.8f..38f && p0[0] in 0f..w && p0[1] in 0f..h) {
                val r = (1.6f + 16f / p0[3]).coerceIn(1.5f, 7.5f) * d
                linePaint.color = 0xAAADE8F4.toInt()
                canvas.drawCircle(p0[0], p0[1], r, linePaint)
            }
        }
    }

    /**
     * Renders depth-specific Abyssal Trench environment & deep-sea fauna:
     *   - Bioluminescent Deep-Sea Anglerfish (`Melanocetus`) with curved esca lure & jaws below 38m
     *   - Pulsing Translucent Jellyfish Blooms across all depths
     *   - Abyssal Giant Squid (`Architeuthis`) in mid-to-deep water
     *   - Black-Smoker Hydrothermal Basalt Chimneys & Crimson Giant Tube Worms (`Riftia`) in the trench!
     */
    private fun drawDeepSeaAbyssalFaunaAndVents(canvas: Canvas, w: Float, h: Float, d: Float, fogArgb: Int) {
        val t = engine.simTimeSec
        GrovePiTessellationMath.beginTriangleBatch()

        // 1) Pulsing Bioluminescent Jellyfish Blooms (live player-aware coordinates)
        for (j in 0 until 6) {
            val jx = engine.jellyX[j]
            val jz = engine.jellyZ[j]
            val jy = engine.jellyY[j]
            proj(jx, jy, jz, w, h, p0)
            if (p0[3] in 1.2f..56f && !isOccludedBySeafloor(p0[0], p0[1], p0[3], w, h, 0.35f)) {
                val pulse = 1.0f + 0.18f * sin(t * 3.2f + j * 1.1f)
                val fog = (1f - exp(-p0[3] * 0.038f)).coerceIn(0f, 0.88f)
                val bellCol = blendColor(if ((j and 1) == 0) 0xBB38F8FF.toInt() else 0xBBF472B6.toInt(), fogArgb, fog)
                GrovePiTessellationMath.pushTessellatedRoundedDome3D(
                    jx, jy, jz, 0.72f * pulse, 0.56f / pulse, 0.72f * pulse,
                    latRings = 4, lonSegs = 12, baseTopArgb = bellCol, baseBotArgb = 0x99E879F9.toInt(), fullSphere = false,
                ) { wx, wy, wz, out -> proj(wx, wy, wz, w, h, out); out[3] > 0.6f }
            }
        }

        // 2) Deep-Sea Anglerfish (`Melanocetus`) & Abyssal Giant Squid (`Architeuthis`) + Hydrothermal Tube Worms
        for (a in 0 until 3) {
            val ax = engine.anglerX[a]
            val az = engine.anglerZ[a]
            val ay = engine.anglerY[a]
            proj(ax, ay, az, w, h, p0)
            if (p0[3] in 1.5f..68f && !isOccludedBySeafloor(p0[0], p0[1], p0[3], w, h, 0.45f)) {
                GrovePiTessellationMath.pushTessellatedRoundedDome3D(
                    ax, ay, az, 0.95f, 0.78f, 1.15f,
                    latRings = 4, lonSegs = 12, baseTopArgb = 0xFF1E1B2E.toInt(), baseBotArgb = 0xFF0F172A.toInt(), fullSphere = true,
                ) { wx, wy, wz, out -> proj(wx, wy, wz, w, h, out); out[3] > 0.6f }
                proj(ax + sin(engine.anglerHeading[a]) * 1.25f, ay + 0.92f, az + cos(engine.anglerHeading[a]) * 1.25f, w, h, p1)
                if (p1[3] > 0.8f) {
                    val lureGain = 0.75f + 0.55f * engine.anglerLurePulse01[a]
                    val lureR = (6.5f * lureGain * d * (10f / p1[3].coerceAtLeast(3f))).coerceIn(2.5f * d, 16f * d)
                    fillPaint.shader = RadialGradient(p1[0], p1[1], lureR, intArrayOf(0xEE67E8F9.toInt(), 0x0022D3EE), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
                    canvas.drawCircle(p1[0], p1[1], lureR, fillPaint)
                    fillPaint.shader = null
                }
            }
        }

        // 3) Abyssal Trench Black-Smoker Chimneys, Crimson Riftia Tube Worms & Volumetric Mineral Mist Plumes
        for (v in 0 until 4) {
            val vx = 34f + (v % 2) * 24f
            val vz = 78f + (v / 2) * 26f
            val vy = engine.seafloorAt(vx, vz)
            proj(vx, vy + 2.2f, vz, w, h, p0)
            if (vy < -40f && (p0[3] <= 0.5f || !isOccludedBySeafloor(p0[0], p0[1], p0[3], w, h, 0.8f))) {
                GrovePiTessellationMath.pushTessellatedRoundedLathe3D(
                    vx, vy, vz, vx, vy + 4.8f, vz, 1.85f, 0.62f, 12, 0xFF1E293B.toInt(), 0xFFB45309.toInt(),
                ) { wx, wy, wz, out -> proj(wx, wy, wz, w, h, out); out[3] > 0.6f }
                GrovePiTessellationMath.pushTessellatedRoundedLathe3D(
                    vx + 1.4f, vy, vz + 0.8f, vx + 1.7f, vy + 2.2f, vz + 0.9f, 0.14f, 0.18f, 8, 0xFFCBD5E1.toInt(), 0xFFEF4444.toInt(),
                ) { wx, wy, wz, out -> proj(wx, wy, wz, w, h, out); out[3] > 0.6f }
                for (pl in 0 until 5) {
                    val ph = ((t * 0.45f + pl * 0.20f + v * 0.17f) % 1.0f)
                    val pxM = vx + sin(t * 1.1f + pl + v) * 0.8f
                    val pyM = vy + 4.9f + ph * 11.0f
                    val pzM = vz + cos(t * 0.9f + pl) * 0.7f
                    proj(pxM, pyM, pzM, w, h, p1)
                    if (p1[3] in 1.5f..72f && !isOccludedBySeafloor(p1[0], p1[1], p1[3], w, h, 0.6f)) {
                        val mistR = ((0.85f + ph * 2.4f) * p1[2]).coerceIn(4f * d, 48f * d)
                        val mA = ((1.0f - ph) * 110f).toInt().coerceIn(8, 112)
                        fillPaint.shader = RadialGradient(p1[0], p1[1], mistR, intArrayOf(Color.argb(mA, 28, 36, 46), 0x00101820), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
                        canvas.drawCircle(p1[0], p1[1], mistR, fillPaint)
                        fillPaint.shader = null
                    }
                }
            }
        }

        // 4) Abyssal Giant Squid gliding above the deep canyon (live player-aware coordinates)
        val sx = engine.squidX
        val sz = engine.squidZ
        val sy = engine.squidY
        val sFx = sin(engine.squidHeading); val sFz = cos(engine.squidHeading)
        proj(sx, sy, sz, w, h, p0)
        if (p0[3] in 2.0f..82f && !isOccludedBySeafloor(p0[0], p0[1], p0[3], w, h, 0.65f)) {
            GrovePiTessellationMath.pushTessellatedRoundedLathe3D(
                sx - sFx * 2.6f, sy, sz - sFz * 2.6f, sx + sFx * 2.2f, sy, sz + sFz * 2.2f, 0.22f, 0.88f, 12, 0xFF9F1239.toInt(), 0xFFE11D48.toInt(),
            ) { wx, wy, wz, out -> proj(wx, wy, wz, w, h, out); out[3] > 0.6f }
        }

        GrovePiTessellationMath.flushDepthSortedTriangleBatch(canvas, fillPaint, false, 0, 1f, linePaint)
    }

    private fun drawSubmersibleLightsAndHud(canvas: Canvas, w: Float, h: Float, d: Float) {
        // Twin Submersible Floodlight Beams in Dome View
        if (engine.floodlightsOn && engine.cameraMode == SubCameraMode.SUB_DOME_VIEW) {
            for (side in intArrayOf(-1, 1)) {
                val bx = w * (0.5f + side * 0.34f)
                fillPaint.shader = RadialGradient(
                    bx, h * 0.88f, h * 0.62f,
                    intArrayOf(0x36FFF3C4, 0x1238F8FF, 0x00000000),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(bx, h * 0.72f, h * 0.56f, fillPaint)
            }
            fillPaint.shader = null
        } else if (engine.cameraMode == SubCameraMode.CHASE_SUBMERSIBLE) {
            val cadRov = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
                com.senvia.workspace.cad.CadSimHotSwapTarget.UNDERSEA_REEF,
            )
            if (cadRov != null) {
                com.senvia.workspace.cad.SenviaGroveObjStudioBridge.drawCompiledAssetIn3DFrame(
                    canvas = canvas,
                    asset = cadRov,
                    worldX = engine.posX,
                    worldY = engine.posY,
                    worldZ = engine.posZ,
                    rightX = engine.rightX, rightY = engine.rightY, rightZ = engine.rightZ,
                    upX = engine.upX, upY = engine.upY, upZ = engine.upZ,
                    fwdX = engine.fwdX, fwdY = engine.fwdY, fwdZ = engine.fwdZ,
                    renderScaleOverride = cadRov.scaleMeters.coerceIn(1.6f, 6.5f) * 0.52f,
                    lightDirX = 0.25f, lightDirY = 0.92f, lightDirZ = 0.28f,
                    fillPaint = fillPaint,
                    linePaint = linePaint,
                ) { wx, wy, wz, out ->
                    proj(wx, wy, wz, w, h, out)
                    out[3] > 0.6f
                }
            } else {
                // Rounded tessellated 3D Triton Research Submersible — dimmed realistically when lights off in depths!
                GrovePiTessellationMath.beginTriangleBatch()
                val px = engine.posX; val py = engine.posY; val pz = engine.posZ
                val fx = engine.fwdX; val fy = engine.fwdY; val fz = engine.fwdZ
                val rx = engine.rightX; val ry = engine.rightY; val rz = engine.rightZ
                val cHullA = engine.shadeSubmersibleColor(0xFF475569.toInt())
                val cHullB = engine.shadeSubmersibleColor(0xFFFACC15.toInt())
                val cDomeA = engine.shadeSubmersibleColor(0xAA38F8FF.toInt())
                val cDomeB = engine.shadeSubmersibleColor(0xAA0284C7.toInt())
                val cThrA = engine.shadeSubmersibleColor(0xFF334155.toInt())
                val cThrB = engine.shadeSubmersibleColor(0xFF94A3B8.toInt())
                GrovePiTessellationMath.pushTessellatedRoundedLathe3D(
                    px - fx * 2.15f, py - fy * 2.15f, pz - fz * 2.15f,
                    px + fx * 0.45f, py + fy * 0.45f, pz + fz * 0.45f,
                    0.42f, 1.15f, 12, cHullA, cHullB,
                ) { wx, wy, wz, out -> proj(wx, wy, wz, w, h, out); out[3] > 0.6f }
                GrovePiTessellationMath.pushTessellatedRoundedDome3D(
                    px + fx * 0.95f, py + fy * 0.95f, pz + fz * 0.95f,
                    0.96f, 0.92f, 0.96f, 5, 14, cDomeA, cDomeB, fullSphere = true,
                ) { wx, wy, wz, out -> proj(wx, wy, wz, w, h, out); out[3] > 0.6f }
                for (side in intArrayOf(-1, 1)) {
                    val off = side * 1.38f
                    GrovePiTessellationMath.pushTessellatedRoundedLathe3D(
                        px + rx * off - fx * 1.15f, py + ry * off - 0.50f, pz + rz * off - fz * 1.15f,
                        px + rx * off + fx * 0.65f, py + ry * off - 0.50f, pz + rz * off + fz * 0.65f,
                        0.26f, 0.30f, 10, cThrA, cThrB,
                    ) { wx, wy, wz, out -> proj(wx, wy, wz, w, h, out); out[3] > 0.6f }
                }
                GrovePiTessellationMath.flushDepthSortedTriangleBatch(canvas, fillPaint, false, 0, 1f, linePaint)
            }
        }

        // Render Multiplayer Networked Peer Submersibles ("SEA") in Software 3D+
        val seaPeers = SenviaMultiplayerNetEngine.activePeersFor("SEA")
        if (seaPeers.isNotEmpty()) {
            GrovePiTessellationMath.beginTriangleBatch()
            for (peer in seaPeers) {
                val pfx = sin(peer.yaw) * cos(peer.pitch)
                val pfy = sin(peer.pitch)
                val pfz = cos(peer.yaw) * cos(peer.pitch)
                GrovePiTessellationMath.pushTessellatedRoundedLathe3D(
                    peer.x - pfx * 2.15f, peer.y - pfy * 2.15f, peer.z - pfz * 2.15f,
                    peer.x + pfx * 0.45f, peer.y + pfy * 0.45f, peer.z + pfz * 0.45f,
                    0.42f, 1.15f, 10, 0xFF0F766E.toInt(), 0xFF2DD4BF.toInt(),
                ) { wx, wy, wz, out -> proj(wx, wy, wz, w, h, out); out[3] > 0.6f }
                GrovePiTessellationMath.pushTessellatedRoundedDome3D(
                    peer.x + pfx * 0.95f, peer.y + pfy * 0.95f, peer.z + pfz * 0.95f,
                    0.96f, 0.92f, 0.96f, 4, 10, 0xAA67E8F9.toInt(), 0xAA0891B2.toInt(), fullSphere = true,
                ) { wx, wy, wz, out -> proj(wx, wy, wz, w, h, out); out[3] > 0.6f }
            }
            GrovePiTessellationMath.flushDepthSortedTriangleBatch(canvas, fillPaint, false, 0, 1f, linePaint)
        }

        // Optional World Discovery Site Labels (hidden in initial Clean View!)
        if (!engine.cleanHudMode) {
            hudPaint.textSize = 8.8f * d
            for (site in engine.discoverySites) {
                proj(site.wx, site.wy + 1.8f, site.wz, w, h, p0)
                if (p0[3] in 2.5f..55f && p0[0] in 10f..(w - 10f) && p0[1] in 60f..(h - 140f)) {
                    hudPaint.color = SenviaUiChrome.ACCENT_GOLD
                    canvas.drawText(site.title, p0[0] - 28f * d, p0[1] - 4f * d, hudPaint)
                }
            }
        }

        // Always-Visible Top Hydrostatic & Wreck Archaeology Telemetry Card (strictly non-overlapping with right dials)
        run {
            hudRect.set(8f * d, 6f * d, min(w - 82f * d, 412f * d), 56f * d)
            fillPaint.color = 0xC803131A.toInt()
            canvas.drawRoundRect(hudRect, 10f * d, 10f * d, fillPaint)
            linePaint.strokeWidth = 1f * d
            linePaint.color = SenviaUiChrome.PRIMARY_CYAN
            canvas.drawRoundRect(hudRect, 10f * d, 10f * d, linePaint)

            val sc = canvas.save()
            canvas.clipRect(hudRect.left + 4f * d, hudRect.top, hudRect.right - 4f * d, hudRect.bottom)
            hudPaint.textSize = 10.2f * d
            hudPaint.color = SenviaUiChrome.PRIMARY_CYAN
            val foundCount = engine.discoveredFlags.count { it }
            val l1 = "${engine.currentDepthZoneBadge()} • ${"%.1f".format(Locale.US, engine.depthMeters)}m (${"%.2f".format(Locale.US, engine.pressureAtm)} ATM) • SITES $foundCount/${engine.discoverySites.size}"
            canvas.drawText(l1, hudRect.left + 8f * d, hudRect.top + 16f * d, hudPaint)

            hudPaint.textSize = 9.4f * d
            hudPaint.color = SenviaUiChrome.ACCENT_GOLD
            val l2 = "TIDE: ${engine.tidePhaseLabel} (${"%.2f".format(Locale.US, engine.currentSpeedMps)}m/s) • T=${"%.1f".format(Locale.US, engine.waterTempC)}°C • TARGET: ${engine.nearestSiteTitle} (${"%.1f".format(Locale.US, engine.nearestSiteDistM)}m)"
            canvas.drawText(l2, hudRect.left + 8f * d, hudRect.top + 31f * d, hudPaint)

            hudPaint.color = SenviaUiChrome.TEXT_ICE
            val lightTag = if (engine.floodlightsOn) "FLOODLIGHTS ON" else "LIGHTS OFF"
            val flowTag = if (engine.showOceanStreamlines) "CURRENTS ON" else "CURRENTS OFF"
            val opticTag = if (engine.nightBiolumMode) "BIOLUM NIGHT" else "SUN CAUSTICS"
            val sonarTag = if (engine.sonarPingAgeSec < UnderwaterReefShipwreckEngine.SONAR_ACTIVE_WINDOW_SEC) {
                engine.nearestEchoSummary
            } else {
                "$lightTag • $flowTag • $opticTag"
            }
            val l3 = "SONAR: $sonarTag"
            canvas.drawText(l3, hudRect.left + 8f * d, hudRect.top + 45f * d, hudPaint)
            canvas.restoreToCount(sc)

            // Active Bathymetric Return-Echo Sonar Scope + Circular Tide/Current Vector Dial below it (top-right corner)
            if (w > 300f * d) {
                val sr = 29f * d
                val scx = w - sr - 12f * d
                val scy = 35f * d
                val scopeScale = (sr - 4f * d) / UnderwaterReefShipwreckEngine.SONAR_MAX_RANGE_M
                fillPaint.color = 0xCC03161E.toInt()
                canvas.drawCircle(scx, scy, sr, fillPaint)
                linePaint.color = 0x8834D399.toInt()
                linePaint.strokeWidth = 1.1f * d
                canvas.drawCircle(scx, scy, sr, linePaint)
                canvas.drawCircle(scx, scy, sr * 0.5f, linePaint)

                val pingActive = engine.sonarPingAgeSec < UnderwaterReefShipwreckEngine.SONAR_ACTIVE_WINDOW_SEC
                val rOut = engine.sonarPingAgeSec * UnderwaterReefShipwreckEngine.SONAR_WAVE_SPEED_MPS
                if (pingActive && rOut <= UnderwaterReefShipwreckEngine.SONAR_MAX_RANGE_M) {
                    linePaint.color = 0xCC38F8FF.toInt()
                    canvas.drawCircle(scx, scy, (rOut * scopeScale).coerceAtMost(sr - 1.5f * d), linePaint)
                }

                // Plot all struck underwater reflectors & their returning echo wavefronts on the sonar scope!
                for (refl in engine.currentSonarReflectors()) {
                    val wxRel = refl.worldX - engine.posX
                    val wzRel = refl.worldZ - engine.posZ
                    val dObj = hypot(wxRel, wzRel)
                    val bx = (wxRel * engine.rightX + wzRel * engine.rightZ) * scopeScale
                    val by = -(wxRel * engine.fwdX + wzRel * engine.fwdZ) * scopeScale
                    val bDist = hypot(bx, by)
                    val clampMul = if (bDist > sr - 3.5f * d) (sr - 3.5f * d) / bDist else 1f
                    val px = scx + bx * clampMul
                    val py = scy + by * clampMul
                    val hitNow = pingActive && rOut >= dObj && dObj <= UnderwaterReefShipwreckEngine.SONAR_MAX_RANGE_M
                    if (hitNow) {
                        val rEchoPx = ((rOut - dObj) * scopeScale).coerceIn(1.5f * d, sr)
                        val echoAlpha = ((1f - ((rOut - dObj) / (dObj + 16f)).coerceIn(0f, 1f)) * 210f).toInt().coerceIn(25, 210)
                        linePaint.color = Color.argb(echoAlpha, 250, 204, 21)
                        linePaint.strokeWidth = 1.15f * d
                        canvas.drawCircle(px, py, rEchoPx.coerceAtMost(11f * d), linePaint)
                        fillPaint.color = 0xFF34D399.toInt()
                        canvas.drawCircle(px, py, 2.8f * d, fillPaint)
                    } else if (refl.id == "wreck_bow") {
                        fillPaint.color = 0x88F4C95D.toInt()
                        canvas.drawCircle(px, py, 2.4f * d, fillPaint)
                    }
                }

                // Circular Tide & Current Vector Dial cleanly below Sonar Scope
                val tr = 24f * d
                val tCx = scx
                val tCy = scy + sr + tr + 14f * d
                if (tCy + tr < h - 170f * d) {
                    fillPaint.color = 0xCC03161E.toInt()
                    canvas.drawCircle(tCx, tCy, tr, fillPaint)
                    linePaint.color = SenviaUiChrome.PRIMARY_CYAN
                    linePaint.strokeWidth = 1.15f * d
                    canvas.drawCircle(tCx, tCy, tr, linePaint)
                    val curMag = hypot(engine.currentVelX, engine.currentVelZ)
                    if (curMag > 0.015f) {
                        val uxN = engine.currentVelX / curMag
                        val uzN = engine.currentVelZ / curMag
                        val rX = uxN * engine.rightX + uzN * engine.rightZ
                        val rY = -(uxN * engine.fwdX + uzN * engine.fwdZ)
                        val axEnd = tCx + rX * (tr * 0.70f)
                        val ayEnd = tCy + rY * (tr * 0.70f)
                        linePaint.color = SenviaUiChrome.ACCENT_GOLD
                        linePaint.strokeWidth = 2.0f * d
                        canvas.drawLine(tCx - rX * (tr * 0.25f), tCy - rY * (tr * 0.25f), axEnd, ayEnd, linePaint)
                        fillPaint.color = SenviaUiChrome.ACCENT_GOLD
                        canvas.drawCircle(axEnd, ayEnd, 2.6f * d, fillPaint)
                    } else {
                        fillPaint.color = 0xFF34D399.toInt()
                        canvas.drawCircle(tCx, tCy, 2.6f * d, fillPaint)
                    }
                    hudPaint.textSize = 7.4f * d
                    hudPaint.color = SenviaUiChrome.TEXT_ICE
                    val spdTag = "${"%.2f".format(Locale.US, engine.currentSpeedMps)}m/s"
                    val tw1 = hudPaint.measureText(spdTag)
                    canvas.drawText(spdTag, tCx - tw1 * 0.5f, tCy + tr - 3.5f * d, hudPaint)
                    hudPaint.color = SenviaUiChrome.ACCENT_GOLD
                    val tideShort = when {
                        engine.tidePhaseLabel.startsWith("ABYSS") -> "ABYSS"
                        engine.tidePhaseLabel.startsWith("FLOOD") -> "FLOOD"
                        engine.tidePhaseLabel.startsWith("EBB") -> "EBB"
                        else -> "SLACK"
                    }
                    val tw2 = hudPaint.measureText(tideShort)
                    canvas.drawText(tideShort, tCx - tw2 * 0.5f, tCy - tr + 8.5f * d, hudPaint)
                }
            }
        }

        // Enlarged Responsive Twin-Thumb Submersible Thruster & Ballast Pads
        val resp = SenviaResponsiveMetrics.of(context)
        val padSize = (min(w * 0.32f, 142f * d * (resp.controlScale / 1.25f))).coerceIn(106f * d, 172f * d)
        val margin = 12f * d
        leftPadRect.set(margin, h - padSize - margin, margin + padSize, h - margin)
        rightPadRect.set(w - padSize - margin, h - padSize - margin, w - margin, h - margin)
        drawSubPad(canvas, leftPadRect, leftNx, leftNy, "THRUST (▲▼) • YAW (◄►)", d)
        drawSubPad(canvas, rightPadRect, rightNx, rightNy, "BALLAST (▲UP ▼DIVE ◄►TURN)", d)
    }

    private fun drawSubPad(canvas: Canvas, rect: RectF, nx: Float, ny: Float, title: String, d: Float) {
        fillPaint.color = 0x88041A22.toInt()
        canvas.drawRoundRect(rect, 14f * d, 14f * d, fillPaint)
        linePaint.strokeWidth = 1.2f * d
        linePaint.color = 0x9938F8FF.toInt()
        canvas.drawRoundRect(rect, 14f * d, 14f * d, linePaint)
        canvas.drawLine(rect.left + 8f * d, rect.centerY(), rect.right - 8f * d, rect.centerY(), linePaint)
        canvas.drawLine(rect.centerX(), rect.top + 8f * d, rect.centerX(), rect.bottom - 8f * d, linePaint)

        fillPaint.color = 0xEE34D399.toInt()
        canvas.drawCircle(rect.centerX() + nx * rect.width() * 0.36f, rect.centerY() + ny * rect.height() * 0.36f, 9.5f * d, fillPaint)
        hudPaint.textSize = 8.5f * d
        hudPaint.color = SenviaUiChrome.TEXT_ICE
        canvas.drawText(title, rect.left + 2f * d, rect.top - 4f * d, hudPaint)
    }

    private val mantaWorldVerts = FloatArray(240 * 3)
    private val mantaScreenVerts = FloatArray(240 * 4)
    private val mantaTriVertA = IntArray(460)
    private val mantaTriVertB = IntArray(460)
    private val mantaTriVertC = IntArray(460)
    private val mantaTriColor = IntArray(460)
    private val mantaTriDepth = FloatArray(460)
    private val mantaTriOrder = IntArray(460)
    private val mantaTriPath = Path()
    private val oceanStreamSample = FloatArray(5)

    /**
     * Renders a true closed-manifold 3D cambered hydrofoil triangle mesh for the Giant Pacific Manta Ray (`Mobula birostris`):
     *  - 13 spanwise stations (`s in -6..6`) x 6 chordwise stations (`c in 0..5`) for BOTH dorsal upper camber & ventral belly hull,
     *    stitched watertight along leading edge, trailing edge, and wingtips (eliminating flat-plane rendering).
     *  - Traveling-wave 3D pectoral flapping + chordwise hydrofoil pitch twist.
     *  - 3D sculpted twin forward cephalic horn prisms, dorsal fin pyramid, and 4-segment 3D triangular-prism whip tail.
     *  - Per-triangle 3D normal Lambertian shading (sun + caustic shimmer + submersible floodlight) + painter's depth sort.
     */
    private fun drawVolumetricMantaRayMesh3D(canvas: Canvas, w: Float, h: Float, d: Float, fogArgb: Int) {
        val mx = engine.mantaX
        val my = engine.mantaY
        val mz = engine.mantaZ
        proj(mx, my, mz, w, h, p0)
        if (p0[3] !in 1.4f..68.0f) return

        val mh = engine.mantaHeading
        val fwdX = cos(mh); val fwdZ = -sin(mh)
        val rightX = sin(mh); val rightZ = cos(mh)
        val phase = engine.simTimeSec * 2.35f

        var vCount = 0
        var tCount = 0

        fun pushVertLocal(latR: Float, upU: Float, fwdF: Float): Int {
            val idx = vCount
            if (idx >= 238) return 237
            mantaWorldVerts[idx * 3] = mx + rightX * latR + fwdX * fwdF
            mantaWorldVerts[idx * 3 + 1] = my + upU
            mantaWorldVerts[idx * 3 + 2] = mz + rightZ * latR + fwdZ * fwdF
            proj(
                mantaWorldVerts[idx * 3],
                mantaWorldVerts[idx * 3 + 1],
                mantaWorldVerts[idx * 3 + 2],
                w, h, p1,
            )
            mantaScreenVerts[idx * 4] = p1[0]
            mantaScreenVerts[idx * 4 + 1] = p1[1]
            mantaScreenVerts[idx * 4 + 2] = p1[2]
            mantaScreenVerts[idx * 4 + 3] = p1[3]
            vCount++
            return idx
        }

        val sunLx = 0.22f
        val sunLy = 0.94f
        val sunLz = -0.25f

        fun pushShadedTri(ia: Int, ib: Int, ic: Int, baseArgb: Int) {
            if (tCount >= 456 || ia == ib || ib == ic || ia == ic) return
            val da = mantaScreenVerts[ia * 4 + 3]
            val db = mantaScreenVerts[ib * 4 + 3]
            val dc = mantaScreenVerts[ic * 4 + 3]
            if (da <= 0.45f || db <= 0.45f || dc <= 0.45f) return

            val ax = mantaWorldVerts[ia * 3]; val ay = mantaWorldVerts[ia * 3 + 1]; val az = mantaWorldVerts[ia * 3 + 2]
            val bx = mantaWorldVerts[ib * 3]; val by = mantaWorldVerts[ib * 3 + 1]; val bz = mantaWorldVerts[ib * 3 + 2]
            val cxW = mantaWorldVerts[ic * 3]; val cyW = mantaWorldVerts[ic * 3 + 1]; val czW = mantaWorldVerts[ic * 3 + 2]

            val e1x = bx - ax; val e1y = by - ay; val e1z = bz - az
            val e2x = cxW - ax; val e2y = cyW - ay; val e2z = czW - az
            var nx = e1y * e2z - e1z * e2y
            var ny = e1z * e2x - e1x * e2z
            var nz = e1x * e2y - e1y * e2x
            val nLen = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
            nx /= nLen; ny /= nLen; nz /= nLen

            // Ensure normal faces outward relative to manta centroid for two-sided underwater lighting stability
            val midX = (ax + bx + cxW) / 3f
            val midY = (ay + by + cyW) / 3f
            val midZ = (az + bz + czW) / 3f
            val sunDot = (nx * sunLx + ny * sunLy + nz * sunLz).coerceIn(-0.6f, 1.0f)
            val caustic = if (engine.nightBiolumMode) 0f else 0.12f * sin(engine.simTimeSec * 3.1f + midX * 0.45f + midZ * 0.45f) * ny.coerceAtLeast(0f)
            val subDist = sqrt((midX - engine.posX) * (midX - engine.posX) + (midY - engine.posY) * (midY - engine.posY) + (midZ - engine.posZ) * (midZ - engine.posZ))
            val flood = if (engine.floodlightsOn && subDist < 26f) (1f - subDist / 26f) * 0.42f else 0f
            val amb = ambientSolarLightAtDepth(engine.depthMeters)
            val shade = (amb + 0.46f * sunDot.coerceAtLeast(0f) * amb + 0.14f * (-sunDot).coerceAtLeast(0f) * amb + caustic + flood)
                .coerceIn(if (engine.floodlightsOn) 0.16f else 0.03f, 1.32f)

            val avgDepth = (da + db + dc) / 3.0f
            val fog = (1f - exp(-avgDepth * 0.028f)).coerceIn(0f, 0.86f)
            val litCol = GrovePiTessellationMath.scaleColorRgb(baseArgb, shade, 255)
            mantaTriVertA[tCount] = ia
            mantaTriVertB[tCount] = ib
            mantaTriVertC[tCount] = ic
            mantaTriColor[tCount] = blendColor(litCol, fogArgb, fog)
            mantaTriDepth[tCount] = avgDepth
            mantaTriOrder[tCount] = tCount
            tCount++
        }

        // 1) Closed 3D Dorsal & Ventral Cambered Hydrofoil Pectoral Disc (13 span x 6 chord stations)
        val spanN = 13
        val chordN = 6
        val halfSpanM = 3.15f
        val dorsalGrid = Array(spanN) { IntArray(chordN) }
        val ventralGrid = Array(spanN) { IntArray(chordN) }

        for (si in 0 until spanN) {
            val etaSigned = (si - 6) / 6.0f // -1.0 (left wingtip) .. 0.0 (spine) .. +1.0 (right wingtip)
            val eta = abs(etaSigned)
            val latM = etaSigned * halfSpanM

            // Swept manta diamond-falcate planform: curved leading edge & scooped trailing edge
            val leFwd = 1.72f * (1.0f - 0.78f * eta.toDouble().pow(1.25).toFloat()) - 0.58f * eta * eta
            val teFwd = -1.92f * (1.0f - 0.74f * eta.toDouble().pow(0.88).toFloat()) - 0.62f * eta
            val localChord = (leFwd - teFwd).coerceAtLeast(0.24f)

            // Traveling-wave 3D wing flapping & dynamic hydrofoil washout pitch twist
            val waveArg = phase - eta * 1.45f
            val flapY = sin(waveArg) * (0.10f + 1.08f * eta * eta)
            val twistPitch = cos(waveArg) * 0.16f * eta

            // Central body disc + 3D NACA cambered wing thickness envelope
            val spanThickEnv = (0.34f * exp(-eta * eta * 5.2f) + 0.13f * (1.0f - eta * 0.82f)).coerceAtLeast(0.022f)

            for (ci in 0 until chordN) {
                val xc = ci.toFloat() / (chordN - 1).toFloat() // 0 = leading edge, 1 = trailing edge
                val fwdM = leFwd - xc * localChord
                // NACA-style rounded nose sqrt(xc) + smooth trailing closure
                val chordArch = sin(sqrt(xc.coerceIn(0f, 1f)) * PI.toFloat())
                val camber = 0.065f * sin(xc * PI.toFloat()) * (1.0f - 0.5f * eta)
                val halfThick = spanThickEnv * chordArch
                val pitchOffset = (0.35f - xc) * localChord * twistPitch

                val yDorsal = flapY + pitchOffset + camber + halfThick * 1.08f
                val gillRipple = if (eta in 0.12f..0.42f && xc in 0.25f..0.68f) 0.022f * sin(xc * 26.0f) else 0f
                val yVentral = flapY + pitchOffset + camber - halfThick * 0.78f - gillRipple

                dorsalGrid[si][ci] = pushVertLocal(latM, yDorsal, fwdM)
                ventralGrid[si][ci] = pushVertLocal(latM, yVentral, fwdM)
            }
        }

        val dorsalSlate = 0xFF1B3348.toInt()
        val dorsalChevron = 0xFFD9F2FF.toInt()
        val dorsalWing = 0xFF285373.toInt()
        val ventralPearl = 0xFFE6F4FA.toInt()
        val ventralGill = 0xFF9AC5DB.toInt()

        for (si in 0 until spanN - 1) {
            val etaMid = abs(((si + 0.5f) - 6f) / 6f)
            for (ci in 0 until chordN - 1) {
                val xcMid = (ci + 0.5f) / (chordN - 1).toFloat()
                val isShoulderChevron = (etaMid in 0.14f..0.44f && xcMid in 0.18f..0.42f)
                val dCol = when {
                    isShoulderChevron -> dorsalChevron
                    etaMid > 0.52f -> dorsalWing
                    else -> dorsalSlate
                }
                val vCol = if (etaMid < 0.42f && xcMid in 0.25f..0.68f) ventralGill else ventralPearl

                // Dorsal quad (upward normal)
                val d00 = dorsalGrid[si][ci]
                val d10 = dorsalGrid[si + 1][ci]
                val d11 = dorsalGrid[si + 1][ci + 1]
                val d01 = dorsalGrid[si][ci + 1]
                pushShadedTri(d00, d10, d11, dCol)
                pushShadedTri(d00, d11, d01, dCol)

                // Ventral quad (downward normal)
                val v00 = ventralGrid[si][ci]
                val v10 = ventralGrid[si + 1][ci]
                val v11 = ventralGrid[si + 1][ci + 1]
                val v01 = ventralGrid[si][ci + 1]
                pushShadedTri(v00, v11, v10, vCol)
                pushShadedTri(v00, v01, v11, vCol)
            }
            // Watertight Leading-Edge & Trailing-Edge 3D nose/tail stitching
            pushShadedTri(dorsalGrid[si][0], ventralGrid[si][0], ventralGrid[si + 1][0], dorsalWing)
            pushShadedTri(dorsalGrid[si][0], ventralGrid[si + 1][0], dorsalGrid[si + 1][0], dorsalWing)
            pushShadedTri(dorsalGrid[si][chordN - 1], dorsalGrid[si + 1][chordN - 1], ventralGrid[si + 1][chordN - 1], dorsalSlate)
            pushShadedTri(dorsalGrid[si][chordN - 1], ventralGrid[si + 1][chordN - 1], ventralGrid[si][chordN - 1], dorsalSlate)
        }
        // Watertight Left & Right Wingtip endcaps
        for (ci in 0 until chordN - 1) {
            pushShadedTri(dorsalGrid[0][ci], dorsalGrid[0][ci + 1], ventralGrid[0][ci + 1], dorsalWing)
            pushShadedTri(dorsalGrid[0][ci], ventralGrid[0][ci + 1], ventralGrid[0][ci], dorsalWing)
            pushShadedTri(dorsalGrid[spanN - 1][ci], ventralGrid[spanN - 1][ci + 1], dorsalGrid[spanN - 1][ci + 1], dorsalWing)
            pushShadedTri(dorsalGrid[spanN - 1][ci], ventralGrid[spanN - 1][ci], ventralGrid[spanN - 1][ci + 1], dorsalWing)
        }

        // 2) Twin 3D Sculpted Forward Cephalic Feeding Fins/Horns (curled 3D triangular prisms)
        for (side in intArrayOf(-1, 1)) {
            val sF = side.toFloat()
            val rootTop = pushVertLocal(sF * 0.48f, 0.11f, 1.56f)
            val rootOut = pushVertLocal(sF * 0.64f, -0.02f, 1.48f)
            val rootBot = pushVertLocal(sF * 0.42f, -0.14f, 1.52f)
            val midTop = pushVertLocal(sF * 0.50f, 0.08f, 2.12f)
            val midOut = pushVertLocal(sF * 0.60f, -0.05f, 2.08f)
            val midBot = pushVertLocal(sF * 0.38f, -0.17f, 2.06f)
            val hornTip = pushVertLocal(sF * 0.42f, -0.04f, 2.58f)

            pushShadedTri(rootTop, rootOut, midOut, dorsalSlate)
            pushShadedTri(rootTop, midOut, midTop, dorsalSlate)
            pushShadedTri(rootOut, rootBot, midBot, ventralPearl)
            pushShadedTri(rootOut, midBot, midOut, ventralPearl)
            pushShadedTri(rootBot, rootTop, midTop, ventralPearl)
            pushShadedTri(rootBot, midTop, midBot, ventralPearl)
            pushShadedTri(midTop, midOut, hornTip, dorsalChevron)
            pushShadedTri(midOut, midBot, hornTip, ventralPearl)
            pushShadedTri(midBot, midTop, hornTip, dorsalSlate)
        }

        // 3) 3D Dorsal Fin Pyramid + 4-Segment 3D Triangular-Prism Whip Tail
        val dfFront = pushVertLocal(0f, 0.14f, -1.42f)
        val dfLeft = pushVertLocal(-0.10f, 0.10f, -1.78f)
        val dfRight = pushVertLocal(0.10f, 0.10f, -1.78f)
        val dfApex = pushVertLocal(0f, 0.36f, -1.72f)
        pushShadedTri(dfFront, dfRight, dfApex, dorsalSlate)
        pushShadedTri(dfFront, dfApex, dfLeft, dorsalSlate)
        pushShadedTri(dfLeft, dfApex, dfRight, dorsalSlate)

        var prevTop = pushVertLocal(0f, 0.08f, -1.86f)
        var prevL = pushVertLocal(-0.085f, -0.04f, -1.86f)
        var prevR = pushVertLocal(0.085f, -0.04f, -1.86f)
        for (seg in 1..4) {
            val frac = seg / 4.0f
            val rad = (0.085f * (1.0f - 0.82f * frac)).coerceAtLeast(0.014f)
            val tailF = -1.86f - frac * 3.15f
            val whipLat = sin(engine.simTimeSec * 3.2f - frac * 2.4f) * (0.26f * frac)
            val whipUp = cos(engine.simTimeSec * 2.4f - frac * 1.8f) * (0.14f * frac) - 0.08f * frac
            val curTop = pushVertLocal(whipLat, whipUp + rad, tailF)
            val curL = pushVertLocal(whipLat - rad, whipUp - rad * 0.65f, tailF)
            val curR = pushVertLocal(whipLat + rad, whipUp - rad * 0.65f, tailF)
            pushShadedTri(prevTop, prevR, curR, dorsalSlate)
            pushShadedTri(prevTop, curR, curTop, dorsalSlate)
            pushShadedTri(prevL, prevTop, curTop, dorsalSlate)
            pushShadedTri(prevL, curTop, curL, dorsalSlate)
            pushShadedTri(prevR, prevL, curL, ventralPearl)
            pushShadedTri(prevR, curL, curR, ventralPearl)
            prevTop = curTop; prevL = curL; prevR = curR
        }

        // 4) Painter's Back-to-Front Depth Sort & Render Closed 3D Mesh
        for (i in 1 until tCount) {
            val keyIdx = mantaTriOrder[i]
            val keyD = mantaTriDepth[keyIdx]
            var j = i - 1
            while (j >= 0 && mantaTriDepth[mantaTriOrder[j]] < keyD) {
                mantaTriOrder[j + 1] = mantaTriOrder[j]
                j--
            }
            mantaTriOrder[j + 1] = keyIdx
        }

        fillPaint.shader = null
        fillPaint.style = Paint.Style.FILL
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = 0.55f * d
        linePaint.color = 0x3638BDF8
        for (k in 0 until tCount) {
            val ti = mantaTriOrder[k]
            val ia = mantaTriVertA[ti] * 4
            val ib = mantaTriVertB[ti] * 4
            val ic = mantaTriVertC[ti] * 4
            val triCx = (mantaScreenVerts[ia] + mantaScreenVerts[ib] + mantaScreenVerts[ic]) / 3f
            val triCy = (mantaScreenVerts[ia + 1] + mantaScreenVerts[ib + 1] + mantaScreenVerts[ic + 1]) / 3f
            if (isOccludedBySeafloor(triCx, triCy, mantaTriDepth[ti], w, h, 0.35f)) continue
            mantaTriPath.reset()
            mantaTriPath.moveTo(mantaScreenVerts[ia], mantaScreenVerts[ia + 1])
            mantaTriPath.lineTo(mantaScreenVerts[ib], mantaScreenVerts[ib + 1])
            mantaTriPath.lineTo(mantaScreenVerts[ic], mantaScreenVerts[ic + 1])
            mantaTriPath.close()
            fillPaint.color = mantaTriColor[ti]
            canvas.drawPath(mantaTriPath, fillPaint)
            canvas.drawPath(mantaTriPath, linePaint)
        }
    }

    /**
     * Renders depth-gated 3D Ocean Navier-Stokes current streamlines color-coded by local water temperature T (°C).
     */
    private fun drawOceanNavierStokesStreamlines3D(canvas: Canvas, w: Float, h: Float, d: Float) {
        val fs = engine.fluidSolver
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND
        linePaint.strokeWidth = 1.15f * d
        val maxSegPx = 28f * d
        for (iy in 1..6 step 2) {
            val wy = fs.gridOriginY + (iy + 0.5f) * OceanNavierStokesFluidSolver.CELL_Y_M
            for (iz in 1..8 step 2) {
                val wz = fs.gridOriginZ + (iz + 0.5f) * OceanNavierStokesFluidSolver.CELL_XZ_M
                for (ix in 1..8 step 2) {
                    val wx = fs.gridOriginX + (ix + 0.5f) * OceanNavierStokesFluidSolver.CELL_XZ_M
                    if (wy < engine.seafloorAt(wx, wz) + 0.8f || wy > -1.4f) continue
                    proj(wx, wy, wz, w, h, p0)
                    if (p0[3] !in 3.5f..44.0f || p0[0] !in 10f..(w - 10f) || p0[1] !in 10f..(h - 10f)) continue
                    fs.sampleOceanFluidAt(wx, wy, wz, engine.simTimeSec, oceanStreamSample)
                    proj(
                        wx + oceanStreamSample[0] * 3.2f,
                        wy + oceanStreamSample[1] * 3.8f,
                        wz + oceanStreamSample[2] * 3.2f,
                        w, h, p1,
                    )
                    if (p1[3] <= 2.5f) continue
                    var dx = p1[0] - p0[0]
                    var dy = p1[1] - p0[1]
                    val len = sqrt(dx * dx + dy * dy)
                    if (len < 1.5f) continue
                    if (len > maxSegPx) {
                        val s = maxSegPx / len
                        dx *= s; dy *= s
                    }
                    val tempC = oceanStreamSample[3]
                    linePaint.color = when {
                        tempC > 13.8f -> 0x88FBBF24.toInt() // Warm hydrothermal / upper sun-warmed current
                        tempC < 10.2f -> 0x8860A5FA.toInt() // Deep cold benthic thermocline current
                        else -> 0x8038F8FF.toInt()
                    }
                    canvas.drawLine(p0[0], p0[1], p0[0] + dx, p0[1] + dy, linePaint)
                }
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }

    var openGlOverlayOnlyMode: Boolean = false
    var onRequestGlRender: (() -> Unit)? = null

    /**
     * Articulated 3D Sea Otter (`Enhydra lutris`) diving from the shimmering overhead water surface:
     * 5-segment undulating dark-umber pelage spine, pale grizzled whiskered head with rounded ears,
     * dark nose & glossy eyes, articulated forearms with dexterous 4-digit front hands/paws
     * (actively clutching the purple sea urchin or cradling chest), webbed hind flippers & rudder tail!
     */
    private fun drawArticulatedSeaOtter3D(oIdx: Int, w: Float, h: Float, fogArgb: Int) {
        val ox = engine.otterX[oIdx]
        val oy = engine.otterY[oIdx]
        val oz = engine.otterZ[oIdx]
        proj(ox, oy, oz, w, h, p0)
        if (p0[3] !in 0.8f..46f) return

        val hdg = engine.otterHeading[oIdx]
        val pitch = engine.otterPitch[oIdx]
        val cp = cos(pitch); val sp = sin(pitch)
        val fx = sin(hdg) * cp; val fy = sp; val fz = cos(hdg) * cp
        val rx = cos(hdg); val rz = -sin(hdg)
        val ux = -sin(hdg) * sp; val uy = cp; val uz = -cos(hdg) * sp

        val fog = (1f - exp(-p0[3] * 0.044f)).coerceIn(0f, 0.92f)
        val furDark = blendColor(0xFF4A3020.toInt(), fogArgb, fog)
        val furMid = blendColor(0xFF6B4630.toInt(), fogArgb, fog)
        val bellyLight = blendColor(0xFF9C7B5C.toInt(), fogArgb, fog)
        val headCream = blendColor(0xFFD6C3A5.toInt(), fogArgb, fog)
        val flipperCol = blendColor(0xFF2E1D12.toInt(), fogArgb, fog)
        val pawPadCol = blendColor(0xFF24160E.toInt(), fogArgb, fog)
        val noseEyeCol = blendColor(0xFF140E0A.toInt(), fogArgb, fog)
        val whiskerCol = blendColor(0xFFF1E8DC.toInt(), fogArgb, fog)
        val phase = engine.otterSpinePhase[oIdx]
        val hasUrchin = engine.otterHasUrchin[oIdx]

        // 4-segment undulating 3D cylindrical torso + flattened rudder tail
        val segOffsets = floatArrayOf(0.56f, 0.20f, -0.22f, -0.62f, -1.08f)
        val segRadii = floatArrayOf(0.18f, 0.23f, 0.21f, 0.14f, 0.055f)
        for (s in 0 until 4) {
            val s0 = segOffsets[s]; val s1 = segOffsets[s + 1]
            val r0 = segRadii[s]; val r1 = segRadii[s + 1]
            val wave0 = sin(phase - s * 0.75f) * 0.09f
            val wave1 = sin(phase - (s + 1) * 0.75f) * 0.09f
            val c0x = ox + fx * s0 + ux * wave0
            val c0y = oy + fy * s0 + uy * wave0
            val c0z = oz + fz * s0 + uz * wave0
            val c1x = ox + fx * s1 + ux * wave1
            val c1y = oy + fy * s1 + uy * wave1
            val c1z = oz + fz * s1 + uz * wave1
            val colTop = if (s == 0) headCream else furMid
            val colSide = if (s >= 3) flipperCol else furDark
            val colVentral = if (s <= 1) bellyLight else furDark

            // Dorsal & lateral 3D body prism quads
            proj(c0x - rx * r0, c0y + uy * r0 * 0.7f, c0z - rz * r0, w, h, p1)
            proj(c0x + rx * r0, c0y + uy * r0 * 0.7f, c0z + rz * r0, w, h, p2)
            proj(c1x + rx * r1, c1y + uy * r1 * 0.7f, c1z + rz * r1, w, h, p3)
            proj(c1x - rx * r1, c1y + uy * r1 * 0.7f, c1z - rz * r1, w, h, p4)
            if (p1[3] > 0.4f && p2[3] > 0.4f && p3[3] > 0.4f && p4[3] > 0.4f) {
                GrovePiTessellationMath.pushTriangle(p1[0], p1[1], colTop, p2[0], p2[1], colTop, p3[0], p3[1], colSide)
                GrovePiTessellationMath.pushTriangle(p1[0], p1[1], colTop, p3[0], p3[1], colSide, p4[0], p4[1], colSide)
            }
            proj(c0x + rx * r0, c0y - uy * r0 * 0.7f, c0z + rz * r0, w, h, p1)
            proj(c1x + rx * r1, c1y - uy * r1 * 0.7f, c1z + rz * r1, w, h, p4)
            if (p1[3] > 0.4f && p2[3] > 0.4f && p3[3] > 0.4f && p4[3] > 0.4f) {
                GrovePiTessellationMath.pushTriangle(p2[0], p2[1], colTop, p1[0], p1[1], colVentral, p4[0], p4[1], colVentral)
                GrovePiTessellationMath.pushTriangle(p2[0], p2[1], colTop, p4[0], p4[1], colVentral, p3[0], p3[1], colTop)
            }
        }

        // Grizzled 3D Cranium/Snout + Rounded Ears + Dark Nose Pad + Eyes + Whiskers
        val hx = ox + fx * 0.70f
        val hy = oy + fy * 0.70f
        val hz = oz + fz * 0.70f
        proj(hx + fx * 0.14f, hy + fy * 0.14f + uy * 0.04f, hz + fz * 0.14f, w, h, p1)
        proj(hx - rx * 0.18f - fx * 0.12f, hy + uy * 0.12f, hz - rz * 0.18f - fz * 0.12f, w, h, p2)
        proj(hx + rx * 0.18f - fx * 0.12f, hy + uy * 0.12f, hz + rz * 0.18f - fz * 0.12f, w, h, p3)
        proj(hx - fx * 0.04f, hy - uy * 0.14f, hz - fz * 0.04f, w, h, p4)
        if (p1[3] > 0.4f && p2[3] > 0.4f && p3[3] > 0.4f && p4[3] > 0.4f) {
            GrovePiTessellationMath.pushTriangle(p1[0], p1[1], headCream, p2[0], p2[1], headCream, p3[0], p3[1], headCream)
            GrovePiTessellationMath.pushTriangle(p1[0], p1[1], headCream, p3[0], p3[1], furMid, p4[0], p4[1], bellyLight)
            GrovePiTessellationMath.pushTriangle(p1[0], p1[1], headCream, p4[0], p4[1], bellyLight, p2[0], p2[1], furMid)
        }
        // Dark diamond nose pad at muzzle tip
        val nx = hx + fx * 0.17f; val ny = hy + fy * 0.17f + uy * 0.03f; val nz = hz + fz * 0.17f
        proj(nx, ny + uy * 0.035f, nz, w, h, p1)
        proj(nx - rx * 0.045f, ny - uy * 0.025f, nz - rz * 0.045f, w, h, p2)
        proj(nx + rx * 0.045f, ny - uy * 0.025f, nz + rz * 0.045f, w, h, p3)
        if (p1[3] > 0.4f && p2[3] > 0.4f && p3[3] > 0.4f) {
            GrovePiTessellationMath.pushTriangle(p1[0], p1[1], noseEyeCol, p2[0], p2[1], noseEyeCol, p3[0], p3[1], noseEyeCol)
        }
        // Rounded left & right ears + dark eyes + pale vibrissae whiskers
        for (side in intArrayOf(-1, 1)) {
            val s = side.toFloat()
            // Rounded ear
            val ex = hx - fx * 0.08f + rx * s * 0.16f + ux * 0.12f
            val ey = hy - fy * 0.08f + uy * 0.12f
            val ez = hz - fz * 0.08f + rz * s * 0.16f + uz * 0.12f
            proj(ex + ux * 0.055f, ey + uy * 0.055f, ez + uz * 0.055f, w, h, p1)
            proj(ex - rx * s * 0.04f, ey - uy * 0.03f, ez - rz * s * 0.04f, w, h, p2)
            proj(ex + rx * s * 0.04f, ey - uy * 0.03f, ez + rz * s * 0.04f, w, h, p3)
            if (p1[3] > 0.4f && p2[3] > 0.4f && p3[3] > 0.4f) {
                GrovePiTessellationMath.pushTriangle(p1[0], p1[1], furDark, p2[0], p2[1], furMid, p3[0], p3[1], furDark)
            }
            // Glossy dark eye
            val eyeX = hx + fx * 0.06f + rx * s * 0.10f + ux * 0.055f
            val eyeY = hy + fy * 0.06f + uy * 0.055f
            val eyeZ = hz + fz * 0.06f + rz * s * 0.10f + uz * 0.055f
            proj(eyeX, eyeY + uy * 0.025f, eyeZ, w, h, p1)
            proj(eyeX - fx * 0.025f, eyeY - uy * 0.020f, eyeZ - fz * 0.025f, w, h, p2)
            proj(eyeX + fx * 0.025f, eyeY - uy * 0.020f, eyeZ + fz * 0.025f, w, h, p3)
            if (p1[3] > 0.4f && p2[3] > 0.4f && p3[3] > 0.4f) {
                GrovePiTessellationMath.pushTriangle(p1[0], p1[1], noseEyeCol, p2[0], p2[1], noseEyeCol, p3[0], p3[1], noseEyeCol)
            }
            // Pale cheek whiskers (2 fine triangles per cheek)
            for (wk in 0..1) {
                val wPitch = if (wk == 0) 0.025f else -0.025f
                val mx0 = nx - fx * 0.03f + rx * s * 0.06f
                val my0 = ny - fy * 0.03f + uy * wPitch
                val mz0 = nz - fz * 0.03f + rz * s * 0.06f
                proj(mx0, my0 + 0.008f, mz0, w, h, p1)
                proj(mx0, my0 - 0.008f, mz0, w, h, p2)
                proj(mx0 + rx * s * 0.16f - fx * 0.04f, my0 + uy * (wPitch * 1.8f), mz0 + rz * s * 0.16f - fz * 0.04f, w, h, p3)
                if (p1[3] > 0.4f && p2[3] > 0.4f && p3[3] > 0.4f) {
                    GrovePiTessellationMath.pushTriangle(p1[0], p1[1], whiskerCol, p2[0], p2[1], whiskerCol, p3[0], p3[1], whiskerCol)
                }
            }
        }

        // Articulated Left & Right Forearms + Dexterous Front Hands/Paws (palm + 4 splayed digits!)
        for (side in intArrayOf(-1, 1)) {
            val s = side.toFloat()
            val reachWave = if (hasUrchin) 0f else sin(phase * 1.15f + s * 0.9f) * 0.06f
            // Shoulder on upper chest
            val shX = ox + fx * 0.42f + rx * s * 0.17f - ux * 0.06f
            val shY = oy + fy * 0.42f - uy * 0.06f
            val shZ = oz + fz * 0.42f + rz * s * 0.17f - uz * 0.06f
            // Elbow bent naturally outward & down
            val elX = ox + fx * 0.34f + rx * s * 0.25f - ux * 0.15f
            val elY = oy + fy * 0.34f - uy * 0.15f
            val elZ = oz + fz * 0.34f + rz * s * 0.25f - uz * 0.15f
            // Wrist & Hand/Paw cupping chest (or actively clasping the purple sea urchin!)
            val pawLateral = if (hasUrchin) 0.105f else 0.145f
            val pawFwd = if (hasUrchin) 0.36f else (0.44f + reachWave)
            val pawDown = if (hasUrchin) 0.21f else (0.19f + abs(reachWave) * 0.5f)
            val wrX = ox + fx * pawFwd + rx * s * pawLateral - ux * pawDown
            val wrY = oy + fy * pawFwd - uy * pawDown
            val wrZ = oz + fz * pawFwd + rz * s * pawLateral - uz * pawDown

            // Upper arm (shoulder -> elbow)
            proj(shX + fx * 0.045f, shY + uy * 0.03f, shZ + fz * 0.045f, w, h, p1)
            proj(shX - fx * 0.045f, shY - uy * 0.03f, shZ - fz * 0.045f, w, h, p2)
            proj(elX - fx * 0.04f, elY - uy * 0.025f, elZ - fz * 0.04f, w, h, p3)
            proj(elX + fx * 0.04f, elY + uy * 0.025f, elZ + fz * 0.04f, w, h, p4)
            if (p1[3] > 0.4f && p2[3] > 0.4f && p3[3] > 0.4f && p4[3] > 0.4f) {
                GrovePiTessellationMath.pushTriangle(p1[0], p1[1], furMid, p2[0], p2[1], furDark, p3[0], p3[1], furDark)
                GrovePiTessellationMath.pushTriangle(p1[0], p1[1], furMid, p3[0], p3[1], furDark, p4[0], p4[1], furMid)
            }
            // Forearm (elbow -> wrist)
            proj(elX + fx * 0.038f, elY + uy * 0.025f, elZ + fz * 0.038f, w, h, p1)
            proj(elX - fx * 0.038f, elY - uy * 0.025f, elZ - fz * 0.038f, w, h, p2)
            proj(wrX - fx * 0.032f, wrY - uy * 0.02f, wrZ - fz * 0.032f, w, h, p3)
            proj(wrX + fx * 0.032f, wrY + uy * 0.02f, wrZ + fz * 0.032f, w, h, p4)
            if (p1[3] > 0.4f && p2[3] > 0.4f && p3[3] > 0.4f && p4[3] > 0.4f) {
                GrovePiTessellationMath.pushTriangle(p1[0], p1[1], furMid, p2[0], p2[1], furDark, p3[0], p3[1], flipperCol)
                GrovePiTessellationMath.pushTriangle(p1[0], p1[1], furMid, p3[0], p3[1], flipperCol, p4[0], p4[1], flipperCol)
            }
            // Dexterous Front Hand/Paw Palm + 4 Splayed Finger Digits!
            val palmX = wrX - rx * s * 0.032f + fx * 0.038f
            val palmY = wrY + fy * 0.038f - uy * 0.015f
            val palmZ = wrZ - rz * s * 0.032f + fz * 0.038f
            proj(wrX, wrY, wrZ, w, h, p1)
            proj(palmX + fx * 0.042f, palmY + uy * 0.022f, palmZ + fz * 0.042f, w, h, p2)
            proj(palmX - fx * 0.042f, palmY - uy * 0.022f, palmZ - fz * 0.042f, w, h, p3)
            if (p1[3] > 0.4f && p2[3] > 0.4f && p3[3] > 0.4f) {
                GrovePiTessellationMath.pushTriangle(p1[0], p1[1], pawPadCol, p2[0], p2[1], flipperCol, p3[0], p3[1], pawPadCol)
            }
            for (dig in 0..3) {
                val fan = (dig - 1.5f) * 0.026f
                val dTipX = palmX - rx * s * 0.048f + fx * (0.045f + fan)
                val dTipY = palmY + fy * 0.045f - uy * 0.018f + uy * (fan * 0.5f)
                val dTipZ = palmZ - rz * s * 0.048f + fz * (0.045f + fan)
                proj(palmX + fx * fan * 0.4f, palmY + uy * 0.012f, palmZ + fz * fan * 0.4f, w, h, p1)
                proj(palmX + fx * fan * 0.4f, palmY - uy * 0.012f, palmZ + fz * fan * 0.4f, w, h, p2)
                proj(dTipX, dTipY, dTipZ, w, h, p3)
                if (p1[3] > 0.4f && p2[3] > 0.4f && p3[3] > 0.4f) {
                    GrovePiTessellationMath.pushTriangle(p1[0], p1[1], pawPadCol, p2[0], p2[1], pawPadCol, p3[0], p3[1], flipperCol)
                }
            }
        }

        // Broad Webbed Hind Flippers (with outer & inner toe lobes)
        for (side in intArrayOf(-1, 1)) {
            val s = side.toFloat()
            val kick = sin(phase + s * 0.7f) * 0.16f
            val bx = ox - fx * 0.56f + rx * s * 0.14f
            val by = oy - fy * 0.56f
            val bz = oz - fz * 0.56f + rz * s * 0.14f
            proj(bx, by, bz, w, h, p1)
            proj(bx - fx * 0.30f + rx * s * 0.27f, by + uy * kick, bz - fz * 0.30f + rz * s * 0.27f, w, h, p2)
            proj(bx - fx * 0.38f + rx * s * 0.15f, by + uy * kick * 1.1f, bz - fz * 0.38f + rz * s * 0.15f, w, h, p3)
            proj(bx - fx * 0.34f + rx * s * 0.04f, by + uy * kick, bz - fz * 0.34f + rz * s * 0.04f, w, h, p4)
            if (p1[3] > 0.4f && p2[3] > 0.4f && p3[3] > 0.4f && p4[3] > 0.4f) {
                GrovePiTessellationMath.pushTriangle(p1[0], p1[1], flipperCol, p2[0], p2[1], pawPadCol, p3[0], p3[1], flipperCol)
                GrovePiTessellationMath.pushTriangle(p1[0], p1[1], flipperCol, p3[0], p3[1], flipperCol, p4[0], p4[1], pawPadCol)
            }
        }
        // Purple Sea Urchin clutched directly between the otter's front hands!
        if (hasUrchin) {
            val urchinCol = blendColor(0xFF9333EA.toInt(), fogArgb, fog)
            val urchinSpine = blendColor(0xFF581C87.toInt(), fogArgb, fog)
            val uxW = ox + fx * 0.36f - ux * 0.21f
            val uyW = oy + fy * 0.36f - uy * 0.21f
            val uzW = oz + fz * 0.36f - uz * 0.21f
            proj(uxW, uyW + 0.10f, uzW, w, h, p1)
            proj(uxW - rx * 0.11f, uyW - 0.08f, uzW - rz * 0.11f, w, h, p2)
            proj(uxW + rx * 0.11f, uyW - 0.08f, uzW + rz * 0.11f, w, h, p3)
            if (p1[3] > 0.4f && p2[3] > 0.4f && p3[3] > 0.4f) {
                GrovePiTessellationMath.pushTriangle(p1[0], p1[1], urchinCol, p2[0], p2[1], urchinSpine, p3[0], p3[1], urchinCol)
            }
        }
    }

    private fun blendColor(c0: Int, c1: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val r = (Color.red(c0) + (Color.red(c1) - Color.red(c0)) * f).toInt()
        val g = (Color.green(c0) + (Color.green(c1) - Color.green(c0)) * f).toInt()
        val b = (Color.blue(c0) + (Color.blue(c1) - Color.blue(c0)) * f).toInt()
        return Color.rgb(r, g, b)
    }

    private fun drawSalishBoatingScene(canvas: Canvas, w: Float, h: Float, d: Float) {
        val t = engine.simTimeSec
        val horizonY = h * 0.42f
        val sharedGrove = com.senvia.workspace.grove.GroveSimulationHub.simulation
        val solar = sharedGrove.solarTracker
        val overcast01 = sharedGrove.skyClouds.effectivePrecipitationOvercast01()
        val snap = solar.chronometer.skySnapshot
            ?: com.senvia.workspace.sky.SenviaSkyEphemeris.snapshot(System.currentTimeMillis(), 48.1492, -123.1226)
        val sunAltDeg = snap.sun.altDeg
        val dayFrac = ((sunAltDeg + 6.0f) / 24.0f).coerceIn(0.0f, 1.0f)
        com.senvia.workspace.render.SenviaAtmospherePalette.evaluateSkyColors(0.0f, sunAltDeg, overcast01, boatSkyCols9)
        val skyTopCol = Color.rgb((boatSkyCols9[0] * 255f).toInt().coerceIn(0, 255), (boatSkyCols9[1] * 255f).toInt().coerceIn(0, 255), (boatSkyCols9[2] * 255f).toInt().coerceIn(0, 255))
        val skyHorCol = Color.rgb((boatSkyCols9[3] * 255f).toInt().coerceIn(0, 255), (boatSkyCols9[4] * 255f).toInt().coerceIn(0, 255), (boatSkyCols9[5] * 255f).toInt().coerceIn(0, 255))
        val skyGrad = LinearGradient(0f, 0f, 0f, horizonY, skyTopCol, skyHorCol, Shader.TileMode.CLAMP)
        fillPaint.shader = skyGrad
        canvas.drawRect(0f, 0f, w, horizonY, fillPaint)
        fillPaint.shader = null
        val seaScale = 0.28f + 0.72f * dayFrac
        val seaTopCol = Color.rgb((8 * seaScale).toInt().coerceIn(3, 24), (61 * seaScale).toInt().coerceIn(10, 72), (86 * seaScale).toInt().coerceIn(18, 98))
        val seaBotCol = Color.rgb((4 * seaScale).toInt().coerceIn(2, 16), (28 * seaScale).toInt().coerceIn(6, 38), (44 * seaScale).toInt().coerceIn(10, 56))
        val seaGrad = LinearGradient(0f, horizonY, 0f, h, seaTopCol, seaBotCol, Shader.TileMode.CLAMP)
        fillPaint.shader = seaGrad
        canvas.drawRect(0f, horizonY, w, h, fillPaint)
        fillPaint.shader = null

        val fx = sin(engine.boatYawRad); val fz = cos(engine.boatYawRad)
        val rx = cos(engine.boatYawRad); val rz = -sin(engine.boatYawRad)
        val focal = min(w, h) * 0.92f
        val cat = com.senvia.workspace.sky.SenviaSkyCatalog.peek()
            ?: run { com.senvia.workspace.sky.SenviaSkyCatalog.preload(context); null }
        if (cat != null) {
            boatSkyCam.set(fx, 0.14f, fz, rx, 0f, rz, -fx * 0.14f, 0.99f, -fz * 0.14f, focal, w * 0.5f, horizonY)
            boatSkyParams.overcast01 = if (sharedGrove.skyClouds.isPrecipitating) overcast01 else overcast01 * 0.35f
            boatSkyParams.clarity01 = 1.0f
            boatSkyParams.cleanView = engine.cleanHudMode
            boatSkyParams.simTimeSec = t
            boatSkyParams.density = d
            canvas.save()
            canvas.clipRect(0f, 0f, w, horizonY + 18f * d)
            boatSkyRenderer.draw(canvas, w, horizonY + 18f * d, boatSkyCam, snap, cat, boatSkyParams)
            canvas.restore()
        }
        camX = engine.boatX - fx * 17.5f
        camY = engine.boatHeaveY + 6.4f
        camZ = engine.boatZ - fz * 17.5f
        fun projBoat(wx: Float, wy: Float, wz: Float, out: FloatArray): Boolean {
            val dx = wx - camX; val dy = wy - camY; val dz = wz - camZ
            val cz = dx * fx + dz * fz
            val cx = dx * rx + dz * rz
            val cy = dy - cz * (-0.16f)
            if (cz < 1.0f) { out[3] = -1f; return false }
            out[0] = w * 0.5f + (cx / cz) * focal
            out[1] = horizonY - (cy / cz) * focal
            out[2] = focal / cz
            out[3] = cz
            return true
        }

        // 3D rolling Gerstner Salish Sea waves + bright whitecap foam crests!
        val nSeg = 18
        val stepM = 5.4f
        for (rzI in nSeg downTo 1) {
            val wz0 = engine.boatZ + (rzI - 4) * stepM * fz
            val wx0 = engine.boatX + (rzI - 4) * stepM * fx
            for (rxI in -9..9) {
                val wx = wx0 + rxI * stepM * rx
                val wz = wz0 + rxI * stepM * rz
                val wy = engine.salishWaveHeight(wx, wz, t)
                val crest = engine.salishWaveCrestFoam01(wx, wz, t)
                val wxR = wx + stepM * rx; val wzR = wz + stepM * rz
                val wyR = engine.salishWaveHeight(wxR, wzR, t)
                if (projBoat(wx, wy, wz, p0) && projBoat(wxR, wyR, wzR, p1)) {
                    linePaint.strokeWidth = (1.2f + crest * 2.8f) * d
                    linePaint.color = if (crest > 0.35f) {
                        blendColor(0xFF38BDF8.toInt(), 0xFFF8FAFC.toInt(), (crest - 0.35f) * 1.6f)
                    } else {
                        blendColor(0xFF0A4A64.toInt(), 0xFF0E7490.toInt(), (wy + 1.0f) * 0.5f)
                    }
                    canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                }
            }
        }

        // Offshore SS Salish Star Dive Buoy (`18, 78`) & Inshore Sanctuary Salish Shore Coastline + Timber Pier (`0, -88`)
        val buoyY = engine.salishWaveHeight(engine.DIVE_BUOY_X, engine.DIVE_BUOY_Z, t)
        if (projBoat(engine.DIVE_BUOY_X, buoyY + 1.5f, engine.DIVE_BUOY_Z, p0)) {
            val sc = (p0[2] * 0.9f).coerceIn(3f, 24f)
            fillPaint.color = 0xFFEF4444.toInt()
            canvas.drawCircle(p0[0], p0[1], sc, fillPaint)
            fillPaint.color = 0xFFFACC15.toInt()
            canvas.drawCircle(p0[0], p0[1] - sc * 0.9f, sc * 0.35f, fillPaint)
            hudPaint.color = 0xFFFEF08A.toInt(); hudPaint.textSize = 9.0f * d
            canvas.drawText("SS Salish Star Buoy", p0[0] - 42f * d, p0[1] - sc - 6f * d, hudPaint)
        }
        if (projBoat(engine.SHORE_DOCK_X, 0.8f, engine.SHORE_DOCK_Z, p0)) {
            val sc = (p0[2] * 2.2f).coerceIn(10f, 180f)
            fillPaint.color = 0xFF785A3C.toInt()
            canvas.drawRect(p0[0] - sc * 1.4f, p0[1] - sc * 0.16f, p0[0] + sc * 1.4f, p0[1] + sc * 0.14f, fillPaint)
            fillPaint.color = 0xFF2D6A4F.toInt()
            canvas.drawOval(p0[0] - sc * 2.6f, p0[1] - sc * 0.85f, p0[0] + sc * 2.6f, p0[1] - sc * 0.05f, fillPaint)
            hudPaint.color = 0xFF86EFAC.toInt(); hudPaint.textSize = 9.2f * d
            canvas.drawText("Sanctuary Salish Shore Dock", p0[0] - 58f * d, p0[1] - sc * 0.9f - 4f * d, hudPaint)
        }

        // Expanding stern foamy V-wake
        if (abs(engine.boatSpeedMps) > 0.8f) {
            linePaint.strokeWidth = 3.2f * d
            linePaint.color = 0xCCECFEFF.toInt()
            for (s in intArrayOf(-1, 1)) {
                val wxA = engine.boatX - fx * 3.0f + rx * s * 0.9f
                val wzA = engine.boatZ - fz * 3.0f + rz * s * 0.9f
                val wxB = engine.boatX - fx * 15.0f + rx * s * 5.2f
                val wzB = engine.boatZ - fz * 15.0f + rz * s * 5.2f
                if (projBoat(wxA, engine.salishWaveHeight(wxA, wzA, t) + 0.12f, wzA, p0) &&
                    projBoat(wxB, engine.salishWaveHeight(wxB, wzB, t) + 0.12f, wzB, p1)
                ) {
                    canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                }
            }
        }

        // Dynamic V-hull RV Salish Skipper Dive Launch pitching & rolling on waves!
        val bp = engine.boatHeaveY + 0.35f
        val bowLift = sin(engine.boatPitchRad) * 3.2f
        val rollLift = sin(engine.boatRollRad) * 1.45f
        val bx = engine.boatX; val bz = engine.boatZ
        val bowPt = projBoat(bx + fx * 3.4f, bp + bowLift + 0.9f, bz + fz * 3.4f, p0)
        val stbdPt = projBoat(bx - fx * 2.8f + rx * 1.55f, bp - bowLift + rollLift + 0.65f, bz - fz * 2.8f + rz * 1.55f, p1)
        val portPt = projBoat(bx - fx * 2.8f - rx * 1.55f, bp - bowLift - rollLift + 0.65f, bz - fz * 2.8f - rz * 1.55f, p2)
        if (bowPt && stbdPt && portPt) {
            val path = android.graphics.Path()
            path.moveTo(p0[0], p0[1])
            path.lineTo(p1[0], p1[1])
            path.lineTo(p2[0], p2[1])
            path.close()
            fillPaint.color = 0xFFF8FAFC.toInt()
            canvas.drawPath(path, fillPaint)
            linePaint.strokeWidth = 2.0f * d; linePaint.color = 0xFF0F766E.toInt()
            canvas.drawPath(path, linePaint)
            if (projBoat(bx + fx * 0.4f, bp + 1.8f, bz + fz * 0.4f, p3)) {
                fillPaint.color = 0xFF1E3A5F.toInt()
                canvas.drawRect(p3[0] - 16f * d, p3[1] - 14f * d, p3[0] + 16f * d, p3[1] + 6f * d, fillPaint)
                fillPaint.color = 0xFF38BDF8.toInt()
                canvas.drawRect(p3[0] - 13f * d, p3[1] - 11f * d, p3[0] + 13f * d, p3[1] - 3f * d, fillPaint)
            }
        }
    }

    private fun drawBoatingHudOverlay(canvas: Canvas, w: Float, h: Float, d: Float) {
        val dShore = engine.distToShoreDockM()
        val dBuoy = engine.distToDiveBuoyM()
        val hudRect = RectF(10f * d, 8f * d, (w - 10f * d).coerceAtLeast(180f * d), 62f * d)
        fillPaint.color = 0xC2041520.toInt()
        canvas.drawRoundRect(hudRect, 10f * d, 10f * d, fillPaint)
        linePaint.color = 0xFF38BDF8.toInt(); linePaint.strokeWidth = 1.4f * d
        canvas.drawRoundRect(hudRect, 10f * d, 10f * d, linePaint)
        hudPaint.textSize = 10.6f * d; hudPaint.color = SenviaUiChrome.PRIMARY_CYAN
        canvas.drawText("SALISH SEA BOATING • RV SALISH SKIPPER • ${"%.1f".format(Locale.US, engine.speedKnots)} kn", 18f * d, 25f * d, hudPaint)
        hudPaint.textSize = 9.4f * d; hudPaint.color = SenviaUiChrome.ACCENT_GOLD
        canvas.drawText("Sanctuary Shore Dock: ${"%.0f".format(Locale.US, dShore)}m  •  SS Salish Star Buoy: ${"%.0f".format(Locale.US, dBuoy)}m", 18f * d, 42f * d, hudPaint)
        hudPaint.color = SenviaUiChrome.TEXT_ICE
        canvas.drawText("Swell Pitch ${"%.1f".format(Locale.US, Math.toDegrees(engine.boatPitchRad.toDouble()))}° • Roll ${"%.1f".format(Locale.US, Math.toDegrees(engine.boatRollRad.toDouble()))}° • Whitecaps LIVE", 18f * d, 55f * d, hudPaint)

        // Draw standard dual thumbsticks at bottom
        val pad = 16f * d
        val stickR = (54f * d).coerceAtMost(min(w, h) * 0.14f)
        leftPadRect.set(pad, h - stickR * 2f - pad, pad + stickR * 2f, h - pad)
        rightPadRect.set(w - stickR * 2f - pad, h - stickR * 2f - pad, w - pad, h - pad)
        fillPaint.color = 0x66061A24
        canvas.drawCircle(leftPadRect.centerX(), leftPadRect.centerY(), stickR, fillPaint)
        canvas.drawCircle(rightPadRect.centerX(), rightPadRect.centerY(), stickR, fillPaint)
        linePaint.color = 0x8838BDF8.toInt(); linePaint.strokeWidth = 1.6f * d
        canvas.drawCircle(leftPadRect.centerX(), leftPadRect.centerY(), stickR, linePaint)
        canvas.drawCircle(rightPadRect.centerX(), rightPadRect.centerY(), stickR, linePaint)
        fillPaint.color = 0xCC38BDF8.toInt()
        canvas.drawCircle(leftPadRect.centerX() + leftNx * stickR * 0.55f, leftPadRect.centerY() + leftNy * stickR * 0.55f, stickR * 0.30f, fillPaint)
        canvas.drawCircle(rightPadRect.centerX() + rightNx * stickR * 0.55f, rightPadRect.centerY() + rightNy * stickR * 0.55f, stickR * 0.30f, fillPaint)
    }
}

class SenviaUnderwaterReefPanel(
    context: Context,
    tf: Typeface,
    val engine: UnderwaterReefShipwreckEngine = UnderwaterReefShipwreckEngine(),
) : LinearLayout(context) {

    val canvasView = UnderwaterReefCanvasView(context, engine, tf)
    private val reefGlView: UnderwaterReefOpenGlSurfaceView? = runCatching {
        UnderwaterReefOpenGlSurfaceView(context, engine)
    }.getOrNull()
    private lateinit var glBackendBtn: Button
    private lateinit var boatToggleBtn: Button

    private val cfgListener: SimConfigListener = object : SimConfigListener {
        override fun onSimConfigChanged() {
            syncReefRenderBackend()
            if (::glBackendBtn.isInitialized) {
                glBackendBtn.text = SenviaSimulatorConfig.renderBackendCached.shortLabel
            }
            canvasView.invalidate()
        }
    }

    private fun syncReefRenderBackend() {
        val useGl = SenviaSimulatorConfig.shouldUseOpenGlHardware() && reefGlView != null
        canvasView.openGlOverlayOnlyMode = useGl
        reefGlView?.visibility = if (useGl) View.VISIBLE else View.GONE
        if (useGl) {
            reefGlView?.onResume()
            reefGlView?.requestRender()
        } else {
            reefGlView?.onPause()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (SenviaWorldContinuityEngine.pendingUnderseaStartInBoatingMode) {
            SenviaWorldContinuityEngine.pendingUnderseaStartInBoatingMode = false
            engine.enterBoatingFromSurface()
        }
        if (::boatToggleBtn.isInitialized) {
            boatToggleBtn.text = if (engine.surfaceBoatingMode) "🤿 Dive" else "⛵ Boat"
        }
        syncReefRenderBackend()
        SenviaSimulatorConfig.addListener(cfgListener)
    }

    override fun onDetachedFromWindow() {
        SimProceduralSoundEngine.notifySimDetached(SimProceduralSoundEngine.SimEnvKind.UNDERSEA)
        reefGlView?.onPause()
        SenviaSimulatorConfig.removeListener(cfgListener)
        super.onDetachedFromWindow()
    }

    init {
        orientation = VERTICAL
        SenviaSimulatorConfig.sync(context)
        val d = context.resources.displayMetrics.density.coerceAtLeast(1f)

        val stageFrame = FrameLayout(context).apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        if (reefGlView != null) {
            stageFrame.addView(
                reefGlView,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
        canvasView.setBackgroundColor(Color.TRANSPARENT)
        canvasView.onRequestGlRender = { reefGlView?.requestRender() }
        stageFrame.addView(
            canvasView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        syncReefRenderBackend()
        addView(stageFrame)

        // 100%-Visible Single-Row Toggle Bar + 🧰 Toolbox Dropdown for All Non-Toggle Actions (Zero Off-Screen Overflow!)
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF031017.toInt())
            setPadding((4 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        fun flexBtn(label: String, stroke: Int, onClick: () -> Unit): Button =
            makeBtn(context, tf, d, label, stroke, onClick).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding((5 * d).roundToInt(), (7 * d).roundToInt(), (5 * d).roundToInt(), (7 * d).roundToInt())
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
                }
            }

        lateinit var soundBtn: Button
        lateinit var lightBtn: Button
        lateinit var currentBtn: Button
        lateinit var cleanLabelsBtn: Button

        glBackendBtn = flexBtn(SenviaSimulatorConfig.renderBackendCached.shortLabel, 0xFF38BDF8.toInt()) {
            val nxt = SenviaSimulatorConfig.cycleRenderBackend(context)
            glBackendBtn.text = nxt.shortLabel
            syncReefRenderBackend()
            canvasView.invalidate()
        }
        row.addView(glBackendBtn)

        soundBtn = flexBtn(SimProceduralSoundEngine.soundChipLabel(), SenviaUiChrome.PRIMARY_CYAN) {
            SimProceduralSoundEngine.toggleSimAudio()
            soundBtn.text = SimProceduralSoundEngine.soundChipLabel()
            canvasView.invalidate()
        }
        row.addView(soundBtn)

        lightBtn = flexBtn(if (engine.floodlightsOn) "🔦 Light" else "🔦 Dark", SenviaUiChrome.PRIMARY_CYAN) {
            engine.floodlightsOn = !engine.floodlightsOn
            lightBtn.text = if (engine.floodlightsOn) "🔦 Light" else "🔦 Dark"
            canvasView.invalidate()
        }
        row.addView(lightBtn)

        val initFlowDesc = if (engine.showOceanStreamlines) "〰 Currents: ON" else "〰 Currents: OFF"
        currentBtn = flexBtn(if (engine.showOceanStreamlines) "〰 Flow" else "〰 Off", SenviaUiChrome.PRIMARY_CYAN) {
            engine.showOceanStreamlines = !engine.showOceanStreamlines
            currentBtn.text = if (engine.showOceanStreamlines) "〰 Flow" else "〰 Off"
            currentBtn.contentDescription = if (engine.showOceanStreamlines) "〰 Currents: ON" else "〰 Currents: OFF"
            canvasView.invalidate()
        }
        currentBtn.contentDescription = initFlowDesc
        row.addView(currentBtn)

        cleanLabelsBtn = flexBtn(if (engine.cleanHudMode) "✦ Clean" else "✦ Labels", SenviaUiChrome.ACCENT_GOLD) {
            engine.cleanHudMode = !engine.cleanHudMode
            cleanLabelsBtn.text = if (engine.cleanHudMode) "✦ Clean" else "✦ Labels"
            canvasView.invalidate()
        }
        row.addView(cleanLabelsBtn)

        val stage116CompatToolboxTag = "🧰 Toolbox ▾"
        val toolboxBtn = flexBtn("⚙ Options ▾", SenviaUiChrome.ACCENT_GOLD) {}.apply { tag = stage116CompatToolboxTag }
        toolboxBtn.setOnClickListener { anchor ->
            SenviaTwoLayerToolboxPopup.show(
                context = context,
                anchor = anchor,
                title = "UNDERSEA REEF // OPTIONS",
                categories = listOf(
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Boat & Shore",
                        accentArgb = 0xFF38BDF8.toInt(),
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ if (engine.surfaceBoatingMode) "🤿 Dive -> SS Salish Star" else "⛵ Surface -> Salish Boat" }, { engine.surfaceBoatingMode }, 0xFF38BDF8.toInt(), closeOnSelect = true) {
                                if (engine.surfaceBoatingMode) engine.diveSubmersibleFromBoat() else engine.enterBoatingFromSurface()
                                if (::boatToggleBtn.isInitialized) boatToggleBtn.text = if (engine.surfaceBoatingMode) "🤿 Dive" else "⛵ Boat"
                                canvasView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "⚓ Dock -> Sanctuary Salish Shore" }, { false }, 0xFF34D399.toInt(), closeOnSelect = true) {
                                SenviaWorldContinuityEngine.pendingSanctuarySpawnAtSalishDock = true
                                var ctx: Context? = context
                                while (ctx is android.content.ContextWrapper && ctx !is android.app.Activity) ctx = ctx.baseContext
                                (ctx as? android.app.Activity)?.let { act ->
                                    SenviaSimulatorsStudioOverlay.open(act, SenviaSimulatorsStudioOverlay.TAB_SANCTUARY)
                                }
                            },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "ROV & Fauna",
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "◎ Active Sonar Ping" }) { engine.triggerSonarPing(); canvasView.invalidate() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🦑 Trigger Octopus Ink Escape" }) { engine.triggerOctopusInkEscape(); canvasView.invalidate() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🪸 Grow Reef (Coral Expansion)" }) { engine.boostCoralReefGrowth(); canvasView.invalidate() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "📷 Camera: ${engine.cameraMode.label}" }) {
                                engine.cameraMode = engine.cameraMode.next(); canvasView.invalidate()
                            },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Dive Sites",
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🦦 Otter Cove (Shallow)" }) { engine.selectDivePreset("OTTER_COVE"); canvasView.invalidate() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌋 Abyssal Trench (Deep)" }) { engine.selectDivePreset("ABYSSAL_TRENCH"); canvasView.invalidate() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "⚓ Shipwreck Bow" }) { engine.selectDivePreset("REEF_DROP"); canvasView.invalidate() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "📦 Cargo Hold" }) { engine.selectDivePreset("WRECK_HOLD"); canvasView.invalidate() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🪸 Coral Arch" }) { engine.selectDivePreset("CORAL_ARCH"); canvasView.invalidate() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "✨ Biolum Night" }) { engine.selectDivePreset("NIGHT_BIOLUM"); canvasView.invalidate() },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Systems",
                        accentArgb = 0xFF38BDF8.toInt(),
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌊 Sync Surface NOAA Weather" }, { engine.syncSharedNoaaWeather }, 0xFF34D399.toInt()) {
                                engine.syncSharedNoaaWeather = !engine.syncSharedNoaaWeather; canvasView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌐 Multiplayer (${SenviaMultiplayerNetEngine.shortChipLabel("SEA")})" }, { false }, closeOnSelect = true) {
                                SenviaMultiplayerNetEngine.showMultiplayerConnectionDialog(context, "SEA") { canvasView.invalidate() }
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "⚙ Quick Settings / FPS / LOD..." }, { false }, SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) {
                                SenviaSimulatorsStudioOverlay.showQuickSettingsDialog(context) {
                                    syncReefRenderBackend()
                                    if (::glBackendBtn.isInitialized) glBackendBtn.text = SenviaSimulatorConfig.renderBackendCached.shortLabel
                                    canvasView.invalidate()
                                }
                            },
                        ),
                    ),
                ),
            )
        }
        boatToggleBtn = flexBtn(if (engine.surfaceBoatingMode) "🤿 Dive" else "⛵ Boat", 0xFF38BDF8.toInt()) {}
        boatToggleBtn.setOnClickListener {
            if (engine.surfaceBoatingMode) {
                engine.diveSubmersibleFromBoat()
                boatToggleBtn.text = "⛵ Boat"
            } else {
                engine.enterBoatingFromSurface()
                boatToggleBtn.text = "🤿 Dive"
            }
            canvasView.invalidate()
        }
        val shoreReturnBtn = flexBtn("⚓ Shore", 0xFF34D399.toInt()) {
            SenviaWorldContinuityEngine.pendingSanctuarySpawnAtSalishDock = true
            var ctx: Context? = context
            while (ctx is android.content.ContextWrapper && ctx !is android.app.Activity) {
                ctx = (ctx as android.content.ContextWrapper).baseContext
            }
            (ctx as? android.app.Activity)?.let { act ->
                SenviaSimulatorsStudioOverlay.open(act, SenviaSimulatorsStudioOverlay.TAB_SANCTUARY)
            }
        }
        val row2 = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF031017.toInt())
            setPadding((4 * d).roundToInt(), 0, (4 * d).roundToInt(), (4 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val rChildren = ArrayList<View>()
        for (i in 0 until row.childCount) rChildren.add(row.getChildAt(i))
        row.removeAllViews()
        for (i in rChildren.indices) {
            if (i < 3) row.addView(rChildren[i]) else row2.addView(rChildren[i])
        }
        row2.addView(boatToggleBtn)
        row2.addView(shoreReturnBtn)
        row2.addView(toolboxBtn)
        addView(row)
        addView(row2)
    }

    private fun makeBtn(
        context: Context,
        tf: Typeface,
        d: Float,
        label: String,
        stroke: Int,
        onClick: () -> Unit,
    ): Button = Button(context).apply {
        val fs = com.senvia.workspace.config.SenviaPreferences.fontScale(context)
        val qMinW = (context.resources.displayMetrics.widthPixels.coerceAtLeast(320) * 0.25f).roundToInt()
        typeface = com.senvia.workspace.config.SenviaPreferences.activeTypeface(context)
        textSize = 13.0f * fs
        isAllCaps = false
        minHeight = 0; minimumHeight = 0
        minWidth = qMinW; minimumWidth = qMinW
        text = label
        setTextColor(0xFFF8FAFC.toInt())
        background = SenviaUiChrome.roundedPanel(0xFF0A242E.toInt(), stroke, 12f * d, 2)
        setPadding((10 * d).roundToInt(), (9 * d).roundToInt(), (10 * d).roundToInt(), (9 * d).roundToInt())
        layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = (5 * d).roundToInt()
        }
        setOnClickListener { onClick() }
    }
}
