package com.senvia.workspace.sims

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.senvia.workspace.grove.GrovePiTessellationMath
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Physical cloud morphology types governing vertical aspect ratio, optical water/ice density `rho_c in [0..1]`,
 * convective thermal updraft velocity, wispy filament vs. billowing cumulus rendering, and Beer-Lambert sunlight shadows!
 */
enum class VolumetricCloudMorphology(
    val label: String,
    val minOpticalDensity: Float,
    val maxOpticalDensity: Float,
    val coreUpdraftMps: Float,
    val extinctionCoeff: Float,
    val isWispy: Boolean,
) {
    WISPY_CIRRUS("Wispy Cirrus", 0.13f, 0.27f, 0.15f, 0.42f, true),
    WISPY_VEIL_STRATUS("Wispy Veil", 0.20f, 0.36f, 0.35f, 0.58f, true),
    CUMULUS_HUMILIS("Cumulus", 0.56f, 0.78f, 2.05f, 1.48f, false),
    CUMULUS_CONGESTUS("Towering Cumulus", 0.80f, 0.97f, 4.25f, 2.05f, false);
}

enum class PilotFlightPhase(val label: String) {
    IN_COCKPIT_JET("IN COCKPIT"),
    EJECT_FREEFALL("EJECT FREEFALL"),
    PARACHUTE_CANOPY("PARACHUTE GLIDE"),
    LANDED_ON_GROUND("LANDED SAFELY");
}

/**
 * Coupled 3D Moving Eulerian Atmospheric Fluid & Aerodynamic Resistance Solver (`FlightAtmosphericFluidSolver`):
 *
 * 1. Solves a moving `12 x 8 x 12` (`960 m x 480 m x 960 m`) local 3D fluid velocity perturbation field
 *    `u_air(x,y,z,t) = u_Ekman(y) + u_grid(x,y,z,t)` with:
 *      - Altitude Ekman wind-shear profile
 *      - Solar mountain-slope thermal plumes & cumulus cloud convective updraft cores (+compensating downdraft curls)
 *      - Aircraft bound-vortex wingtip circulation (`Gamma = L / (rho * V * b)`) & twin-jet exhaust momentum wash
 *      - Semi-Lagrangian advection, turbulent eddy diffusion (`nu_t * laplacian(u)`), and divergence damping (`div(u) -> 0`)
 * 2. Computes true fluid-relative airspeed `v_rel = v_body - u_air`, Sutherland dynamic viscosity `mu(T)`,
 *    chord Reynolds number `Re`, turbulent skin-friction drag `C_f(Re) = 0.074 * Re^(-0.2)`, Oswald induced vortex drag,
 *    transonic wave drag, control-surface/rudder deflection resistance, liquid-water cloud drag boost, and
 *    rotational fluid damping torques opposing roll/pitch/yaw rates.
 */
class FlightAtmosphericFluidSolver {

    companion object {
        const val NX: Int = 12
        const val NY: Int = 8
        const val NZ: Int = 12
        const val TOTAL_CELLS: Int = NX * NY * NZ
        const val CELL_XZ_M: Float = 80.0f
        const val CELL_Y_M: Float = 60.0f
        private const val CHORD_MEAN_M: Float = 1.62f
    }

    private val du = FloatArray(TOTAL_CELLS)
    private val dv = FloatArray(TOTAL_CELLS)
    private val dw = FloatArray(TOTAL_CELLS)
    private val nextU = FloatArray(TOTAL_CELLS)
    private val nextV = FloatArray(TOTAL_CELLS)
    private val nextW = FloatArray(TOTAL_CELLS)
    private val tempPerturbC = FloatArray(TOTAL_CELLS)
    private val nextTempC = FloatArray(TOTAL_CELLS)
    private val pressurePerturbPa = FloatArray(TOTAL_CELLS)
    private val nextPressurePa = FloatArray(TOTAL_CELLS)
    private val divField = FloatArray(TOTAL_CELLS)
    // Coupled 3D Navier-Stokes Cloud Condensed-Water/Fog Density `rho_c` [kg/m^3] & Parcel-to-Atmosphere Density Differential `delta_rho = rho_parcel - rho_atm` [kg/m^3]
    private val cloudLiquidDensityKgM3 = FloatArray(TOTAL_CELLS)
    private val nextCloudDensityKgM3 = FloatArray(TOTAL_CELLS)
    private val densityDifferentialKgM3 = FloatArray(TOTAL_CELLS)

    var gridOriginX: Float = -0.5f * NX * CELL_XZ_M
        private set
    var gridOriginY: Float = 300.0f
        private set
    var gridOriginZ: Float = -0.5f * NZ * CELL_XZ_M
        private set

    // Live Coupled 3D Navier-Stokes (Velocity u, Temperature T, Pressure p) & Aerodynamic Telemetry
    var localWindX: Float = 8.5f; private set
    var localWindY: Float = 0.0f; private set
    var localWindZ: Float = 2.8f; private set
    var localFluidSpeedMps: Float = 8.95f; private set
    var localFluidTempC: Float = 10.5f; private set
    var localFluidPressureKpa: Float = 95.4f; private set
    var localDynamicPressureDeltaPa: Float = 0.0f; private set
    var postPoissonDivergenceRms: Float = 0.0f; private set
    var trueAirspeedRelMps: Float = 78.0f; private set
    var effectiveFluidDensityKgM3: Float = 1.14f; private set
    var localAtmDensityKgM3: Float = 1.14f; private set
    var localCloudDensityKgM3: Float = 0.0f; private set
    var localCloudAtmDensityDiffKgM3: Float = 0.0f; private set
    var airfoilCloudCutStrength01: Float = 0.0f; private set
    var airfoilDraggedVaporKgM3: Float = 0.0f; private set
    var reynoldsNumberMillions: Float = 8.2f; private set
    var totalDragResistanceN: Float = 1650.0f; private set
    var skinFrictionCd: Float = 0.018f; private set
    var controlDeflectionCd: Float = 0.002f; private set
    var wingtipCirculationM2ps: Float = 18.0f; private set
    var activeAirfoilDesignation: String = "NACA 64A204 Supercritical + LEX"; private set
    var leftWingLocalAlphaRad: Float = 0.04f; private set
    var rightWingLocalAlphaRad: Float = 0.04f; private set
    var tailDownwashAngleRad: Float = 0.02f; private set
    var leFlapScheduleRad: Float = 0.0f; private set
    var airfoilClTotal: Float = 0.34f; private set
    var airfoilLiftTotalN: Float = 26_000f; private set
    var airfoilSideForceN: Float = 0.0f; private set
    var airfoilPitchRestoringAccel: Float = 0.0f; private set
    var airfoilRollFluidTorqueAccel: Float = 0.0f; private set
    var airfoilYawWeathercockAccel: Float = 0.0f; private set

    private val pA = FloatArray(4)
    private val pB = FloatArray(4)
    private val pC = FloatArray(4)
    private val pD = FloatArray(4)
    private val windSampleTmp = FloatArray(3)
    private val windLeftWing = FloatArray(3)
    private val windRightWing = FloatArray(3)
    private val windTailPlane = FloatArray(3)
    private val ribbonPath = Path()
    private val vaporPath = Path()

    private fun idx(ix: Int, iy: Int, iz: Int): Int =
        ((iy * NZ) + iz) * NX + ix

    fun reset() {
        du.fill(0f)
        dv.fill(0f)
        dw.fill(0f)
        tempPerturbC.fill(0f)
        nextTempC.fill(0f)
        pressurePerturbPa.fill(0f)
        nextPressurePa.fill(0f)
        divField.fill(0f)
        cloudLiquidDensityKgM3.fill(0f)
        nextCloudDensityKgM3.fill(0f)
        densityDifferentialKgM3.fill(0f)
        localCloudDensityKgM3 = 0f
        localCloudAtmDensityDiffKgM3 = 0f
        airfoilCloudCutStrength01 = 0f
        airfoilDraggedVaporKgM3 = 0f
    }

    private fun sampleGridCellTrilinear(arr: FloatArray, gxRaw: Float, gyRaw: Float, gzRaw: Float): Float {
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

    private fun isaTempCelsiusAt(altM: Float): Float =
        15.0f - 0.0065f * altM.coerceIn(0.0f, 11000.0f)

    private fun isaPressurePaAt(altM: Float): Float {
        val factor = (1.0f - 2.25577e-5f * altM.coerceIn(0.0f, 11000.0f)).coerceAtLeast(0.18f)
        return 101325.0f * factor.pow(5.25588f)
    }

    /**
     * Advances the coupled 3D Boussinesq Navier-Stokes atmospheric solver on `STRATUM_MEDIUM_FIELD`:
     *  - Momentum:  du/dt + (u . grad)u = -(1/rho) grad(p') + nu_eff * laplacian(u) + g * beta * dT * ey + f_body
     *  - Thermal:   dT/dt + (u . grad)T = alpha_eff * laplacian(T) + S_solar + S_latent + S_jet
     *  - Continuity / Poisson Projection: laplacian(p') = (rho / dt) * div(u*)  (6-iteration 3D Jacobi solver)
     */
    fun stepFluidSolver(
        dtRaw: Float,
        engine: SenviaFlightSimulatorEngine,
        activeClouds: Int,
    ) {
        val dt = dtRaw.coerceIn(0.01f, 0.16f)
        gridOriginX = engine.posX - 0.5f * NX * CELL_XZ_M
        gridOriginY = (engine.posY - 0.5f * NY * CELL_Y_M).coerceAtLeast(10.0f)
        gridOriginZ = engine.posZ - 0.5f * NZ * CELL_XZ_M

        val solarThermalGain = (engine.sunDirY.coerceIn(0.0f, 1.0f)) * 1.45f
        val cloudLimit = min(activeClouds, engine.cloudPool.size)
        val refTempK = (isaTempCelsiusAt(engine.posY) + 273.15f).coerceAtLeast(220.0f)
        val boussinesqBeta = 1.0f / refTempK
        val rhoRef = (isaPressurePaAt(engine.posY) / (287.05f * refTempK)).coerceIn(0.38f, 1.28f)

        val invDx2 = 1.0f / (CELL_XZ_M * CELL_XZ_M)
        val invDy2 = 1.0f / (CELL_Y_M * CELL_Y_M)
        val eddyViscM2ps = 28.0f
        val eddyThermalDiffM2ps = 34.0f

        // 1) Semi-Lagrangian Nonlinear Advection ((u . grad)u, (u . grad)T) + Viscous/Thermal Laplacians + Boussinesq Buoyancy
        for (iy in 0 until NY) {
            val wy = gridOriginY + (iy + 0.5f) * CELL_Y_M
            val ym = (iy - 1).coerceAtLeast(0)
            val yp = (iy + 1).coerceAtMost(NY - 1)
            val altNorm = (wy / 3200.0f).coerceIn(0.0f, 2.2f)
            val shearMag = 4.8f + 7.2f * altNorm.pow(0.65f)
            val veerAngle = 0.28f + 0.42f * altNorm
            val ekmanU = shearMag * cos(veerAngle)
            val ekmanW = shearMag * sin(veerAngle)

            for (iz in 0 until NZ) {
                val wz = gridOriginZ + (iz + 0.5f) * CELL_XZ_M
                val zm = (iz - 1).coerceAtLeast(0)
                val zp = (iz + 1).coerceAtMost(NZ - 1)
                for (ix in 0 until NX) {
                    val wx = gridOriginX + (ix + 0.5f) * CELL_XZ_M
                    val xm = (ix - 1).coerceAtLeast(0)
                    val xp = (ix + 1).coerceAtMost(NX - 1)
                    val c = idx(ix, iy, iz)

                    // Semi-Lagrangian backtrace along total velocity u = u_Ekman + u_perturb
                    val totU = ekmanU + du[c]
                    val totV = dv[c]
                    val totW = ekmanW + dw[c]
                    val prevGx = ix.toFloat() - (totU * dt) / CELL_XZ_M
                    val prevGy = iy.toFloat() - (totV * dt) / CELL_Y_M
                    val prevGz = iz.toFloat() - (totW * dt) / CELL_XZ_M

                    val advU = sampleGridCellTrilinear(du, prevGx, prevGy, prevGz)
                    val advV = sampleGridCellTrilinear(dv, prevGx, prevGy, prevGz)
                    val advW = sampleGridCellTrilinear(dw, prevGx, prevGy, prevGz)
                    val advT = sampleGridCellTrilinear(tempPerturbC, prevGx, prevGy, prevGz)
                    val advRhoC = sampleGridCellTrilinear(cloudLiquidDensityKgM3, prevGx, prevGy, prevGz)

                    // Mountain ridge orographic lift + solar valley thermal heating
                    val terrH = engine.terrainElevationAt(wx, wz)
                    val heightAgl = (wy - terrH).coerceAtLeast(10.0f)
                    val ridgeSlopeX = (engine.terrainElevationAt(wx + 50f, wz) - terrH) * 0.02f
                    val ridgeSlopeZ = (engine.terrainElevationAt(wx, wz + 50f) - terrH) * 0.02f
                    val orographicUp = (-(ridgeSlopeX * 8.5f + ridgeSlopeZ * 2.8f)) * exp(-heightAgl / 420.0f)
                    val solarHeatingC = solarThermalGain * (0.85f + terrH / 320.0f) * exp(-heightAgl / 640.0f) *
                        (0.6f + 0.4f * sin(wx * 0.004f + engine.simTimeSec * 0.35f)) * 2.1f

                    // Cumulus / Stratus Condensed Liquid-Water Density Source `rho_c,eq` [kg/m^3], Latent Heat & Evaporative Shell Differential
                    var cloudThermalV = 0.0f
                    var cloudLatentHeatC = 0.0f
                    var cloudTargetDensityKgM3 = 0.0f
                    var vaporHumidityRatioQv = 0.0f
                    for (ci in 0 until min(32, cloudLimit)) {
                        val cl = engine.cloudPool[ci]
                        val dx = engine.wrapCloudDelta(cl.relX - wx)
                        val dz = engine.wrapCloudDelta(cl.relZ - wz)
                        val r2 = (dx * dx + dz * dz) / (cl.radiusH * cl.radiusH)
                        val halfThick = (cl.thicknessV * 0.65f).coerceAtLeast(22.0f)
                        val yDistNorm = abs(wy - (cl.baseY + cl.thicknessV * 0.45f)) / halfThick
                        if (r2 < 1.75f && yDistNorm < 1.35f) {
                            val vertEnv = exp(-yDistNorm * yDistNorm * 1.65f)
                            val horizEnv = exp(-r2 * 1.85f)
                            // Carve airfoil-cut trough directly into the 3D equilibrium cloud density source!
                            val cutFactor = if (cl.wakeParting01 > 0.03f) {
                                val cdx = dx + cl.cutOffsetRelX
                                val cdz = dz + cl.cutOffsetRelZ
                                val perp = abs(cdx * (-cl.cutFwdZ) + cdz * cl.cutFwdX)
                                val cleaveWidthM = 28.0f + cl.radiusH * 0.38f * cl.wakeParting01
                                val trough = exp(-(perp * perp) / (cleaveWidthM * cleaveWidthM))
                                (1.0f - 0.88f * cl.wakeParting01 * trough).coerceIn(0.08f, 1.0f)
                            } else 1.0f
                            val lwcPeak = cl.liquidWaterDensityKgM3 * vertEnv * horizEnv * cutFactor
                            if (lwcPeak > cloudTargetDensityKgM3) cloudTargetDensityKgM3 = lwcPeak
                            vaporHumidityRatioQv = max(vaporHumidityRatioQv, 0.0085f * cl.opticalDensity01 * vertEnv * horizEnv)
                            if (!cl.morphology.isWispy) {
                                if (r2 < 0.82f) {
                                    val coreShape = (1.0f - r2 / 0.82f) * cl.opticalDensity01 * vertEnv
                                    cloudThermalV += cl.morphology.coreUpdraftMps * coreShape
                                    cloudLatentHeatC += 1.85f * coreShape
                                } else {
                                    // Evaporatively cooled cloud-edge entrainment shell (denser than ambient air -> downdraft!)
                                    val ringShape = ((1.75f - r2) / 0.93f) * cl.opticalDensity01 * vertEnv
                                    cloudThermalV -= 0.42f * cl.morphology.coreUpdraftMps * ringShape
                                    cloudLatentHeatC -= 0.72f * ringShape
                                }
                            }
                        }
                    }

                    // Anisotropic 3D physical Laplacians [m^-2] for Velocity, Temperature & Cloud Fog Density!
                    val lapU = (du[idx(xm, iy, iz)] + du[idx(xp, iy, iz)] - 2f * du[c]) * invDx2 +
                        (du[idx(ix, ym, iz)] + du[idx(ix, yp, iz)] - 2f * du[c]) * invDy2 +
                        (du[idx(ix, iy, zm)] + du[idx(ix, iy, zp)] - 2f * du[c]) * invDx2
                    val lapV = (dv[idx(xm, iy, iz)] + dv[idx(xp, iy, iz)] - 2f * dv[c]) * invDx2 +
                        (dv[idx(ix, ym, iz)] + dv[idx(ix, yp, iz)] - 2f * dv[c]) * invDy2 +
                        (dv[idx(ix, iy, zm)] + dv[idx(ix, iy, zp)] - 2f * dv[c]) * invDx2
                    val lapW = (dw[idx(xm, iy, iz)] + dw[idx(xp, iy, iz)] - 2f * dw[c]) * invDx2 +
                        (dw[idx(ix, ym, iz)] + dw[idx(ix, yp, iz)] - 2f * dw[c]) * invDy2 +
                        (dw[idx(ix, iy, zm)] + dw[idx(ix, iy, zp)] - 2f * dw[c]) * invDx2
                    val lapT = (tempPerturbC[idx(xm, iy, iz)] + tempPerturbC[idx(xp, iy, iz)] - 2f * tempPerturbC[c]) * invDx2 +
                        (tempPerturbC[idx(ix, ym, iz)] + tempPerturbC[idx(ix, yp, iz)] - 2f * tempPerturbC[c]) * invDy2 +
                        (tempPerturbC[idx(ix, iy, zm)] + tempPerturbC[idx(ix, iy, zp)] - 2f * tempPerturbC[c]) * invDx2
                    val lapRhoC = (cloudLiquidDensityKgM3[idx(xm, iy, iz)] + cloudLiquidDensityKgM3[idx(xp, iy, iz)] - 2f * cloudLiquidDensityKgM3[c]) * invDx2 +
                        (cloudLiquidDensityKgM3[idx(ix, ym, iz)] + cloudLiquidDensityKgM3[idx(ix, yp, iz)] - 2f * cloudLiquidDensityKgM3[c]) * invDy2 +
                        (cloudLiquidDensityKgM3[idx(ix, iy, zm)] + cloudLiquidDensityKgM3[idx(ix, iy, zp)] - 2f * cloudLiquidDensityKgM3[c]) * invDx2

                    val targetTempAnomC = (solarHeatingC + cloudLatentHeatC).coerceIn(-6.5f, 9.5f)
                    val newTempAnom = (advT + (eddyThermalDiffM2ps * lapT + (targetTempAnomC - advT) * 0.52f) * dt).coerceIn(-8.0f, 14.0f)
                    nextTempC[c] = newTempAnom

                    // Solve 3D Navier-Stokes Cloud Density Continuity Equation: d(rho_c)/dt + (u.grad)rho_c = nu_c * lap(rho_c) + S_cond
                    // Rapidly evaporate residual cloud liquid water outside active cloud cores (`cloudTargetDensityKgM3 < advRhoC`)
                    val eddyCloudDiffM2ps = 22.0f
                    val cloudRelaxRate = if (cloudTargetDensityKgM3 < advRhoC) 3.6f else 0.58f
                    val newRhoC = (advRhoC + (eddyCloudDiffM2ps * lapRhoC + (cloudTargetDensityKgM3 - advRhoC) * cloudRelaxRate) * dt)
                        .coerceIn(0.0f, 0.0052f)
                    nextCloudDensityKgM3[c] = newRhoC

                    // Explicit Cloud-to-Atmosphere Density Differential `delta_rho = rho_parcel - rho_atm` [kg/m^3]:
                    // Moist virtual temperature `(1 + 0.608 * q_v)` lowers parcel density in humid warm cores, while condensed
                    // liquid-water mass loading `+newRhoC` and evaporative edge cooling increase parcel density!
                    val localIsaTempK = (isaTempCelsiusAt(wy) + 273.15f).coerceAtLeast(218.0f)
                    val localRhoAtm = (isaPressurePaAt(wy) / (287.05f * localIsaTempK)).coerceIn(0.35f, 1.26f)
                    val virtualTempDeltaK = newTempAnom + localIsaTempK * (0.608f * vaporHumidityRatioQv)
                    val deltaRho = (-localRhoAtm * (virtualTempDeltaK / localIsaTempK) + newRhoC).coerceIn(-0.065f, 0.065f)

                    // Full Baroclinic Density-Differential Buoyancy Acceleration: a_y = -g * (delta_rho / rho_atm) [m/s^2]
                    val baroclinicBuoyancyAccel = -9.80665f * (deltaRho / localRhoAtm)
                    // Horizontal Baroclinic Pressure-Density Gradient across cloud boundaries drives realistic cloud-edge entrainment!
                    val gradRhoX = (densityDifferentialKgM3[idx(xp, iy, iz)] - densityDifferentialKgM3[idx(xm, iy, iz)]) / (2f * CELL_XZ_M)
                    val gradRhoZ = (densityDifferentialKgM3[idx(ix, iy, zp)] - densityDifferentialKgM3[idx(ix, iy, zm)]) / (2f * CELL_XZ_M)
                    val baroclinicHorizScale = (9.80665f * CELL_Y_M) / localRhoAtm

                    densityDifferentialKgM3[c] = deltaRho
                    val targetV = (orographicUp + cloudThermalV).coerceIn(-5.5f, 7.5f)
                    val swirlU = 1.15f * sin(wz * 0.0032f + engine.simTimeSec * 0.45f) - baroclinicHorizScale * gradRhoX * 0.42f
                    val swirlW = 1.05f * cos(wx * 0.0032f - engine.simTimeSec * 0.38f) - baroclinicHorizScale * gradRhoZ * 0.42f

                    nextU[c] = (advU + (eddyViscM2ps * lapU + (swirlU - advU) * 0.38f) * dt).coerceIn(-24f, 24f)
                    nextV[c] = (advV + (eddyViscM2ps * lapV + baroclinicBuoyancyAccel * 2.45f + (targetV - advV) * 0.65f) * dt).coerceIn(-12f, 14f)
                    nextW[c] = (advW + (eddyViscM2ps * lapW + (swirlW - advW) * 0.38f) * dt).coerceIn(-24f, 24f)
                }
            }
        }
        System.arraycopy(nextTempC, 0, tempPerturbC, 0, TOTAL_CELLS)
        System.arraycopy(nextCloudDensityKgM3, 0, cloudLiquidDensityKgM3, 0, TOTAL_CELLS)

        // 2) Airfoil Spanwise Cloud Cleaving + Aerodynamic Boundary-Layer / Wingtip-Vortex Cloud Drag & Entrainment!
        if (engine.ejectSystem.phase == PilotFlightPhase.IN_COCKPIT_JET) {
            val cx = NX / 2
            val cy = NY / 2
            val cz = NZ / 2
            val thrustMean = 0.5f * (engine.leftJetThrust01 + engine.rightJetThrust01)
            val jetSpd = engine.airspeedMps.coerceAtLeast(25f)
            val circSwirl = (0.24f * wingtipCirculationM2ps).coerceIn(-9.5f, 9.5f)
            val cMid = idx(cx, cy, cz)
            val rhoCloudHere = cloudLiquidDensityKgM3[cMid]

            // Airfoil form-drag wake pulls ambient air & cloud fog FORWARD along `+engine.vel` (`u_drag`), while jet core exhaust mixes aft
            val airfoilForwardDragMps = (jetSpd * (0.14f + 0.08f * abs(airfoilClTotal))).coerceIn(3.5f, 22.0f)
            val aftExhaustCellX = (cx - engine.fwdX.roundToInt()).coerceIn(1, NX - 2)
            val aftExhaustCellZ = (cz - engine.fwdZ.roundToInt()).coerceIn(1, NZ - 2)
            val fwdLeadCellX = (cx + engine.fwdX.roundToInt()).coerceIn(1, NX - 2)
            val fwdLeadCellZ = (cz + engine.fwdZ.roundToInt()).coerceIn(1, NZ - 2)

            // Airfoils slice a clean trough out of `cloudLiquidDensityKgM3[cMid]` and entrain/drag that cleaved cloud mass forward!
            val cutFraction = (0.48f + 0.36f * (jetSpd / 110.0f)).coerceIn(0.35f, 0.86f)
            val cleavedMassKgM3 = rhoCloudHere * cutFraction
            cloudLiquidDensityKgM3[cMid] = (rhoCloudHere - cleavedMassKgM3).coerceAtLeast(0f)

            // Deposit forward-dragged cloud vapor ahead/along the aircraft flight vector (`fwdLeadCell`) & persist on wing boundary layer!
            val cLead = idx(fwdLeadCellX, cy, fwdLeadCellZ)
            cloudLiquidDensityKgM3[cLead] = (cloudLiquidDensityKgM3[cLead] + cleavedMassKgM3 * 0.64f).coerceAtMost(0.0052f)
            nextU[cMid] = (nextU[cMid] + engine.fwdX * airfoilForwardDragMps).coerceIn(-24f, 24f)
            nextV[cMid] = (nextV[cMid] + engine.fwdY * airfoilForwardDragMps * 0.65f - abs(circSwirl) * 0.78f).coerceIn(-14f, 14f)
            nextW[cMid] = (nextW[cMid] + engine.fwdZ * airfoilForwardDragMps).coerceIn(-24f, 24f)

            val cAft = idx(aftExhaustCellX, cy, aftExhaustCellZ)
            val jetWash = 8.5f * thrustMean
            nextU[cAft] = (nextU[cAft] - engine.fwdX * jetWash + engine.fwdX * airfoilForwardDragMps * 0.45f).coerceIn(-24f, 24f)
            nextW[cAft] = (nextW[cAft] - engine.fwdZ * jetWash + engine.fwdZ * airfoilForwardDragMps * 0.45f).coerceIn(-24f, 24f)
            tempPerturbC[cAft] = (tempPerturbC[cAft] + 5.8f * thrustMean).coerceIn(-8.0f, 18.0f)

            // Rapidly dissipate airfoil-entrained cloud mist clinging to & streaming off the wings upon exiting clouds
            val entrainedPickup = if (rhoCloudHere > 2.5e-5f || engine.inCloudImmersion01 > 0.14f) {
                max(cleavedMassKgM3 * 0.92f, engine.inCloudImmersion01 * 0.0012f)
            } else {
                0.0f
            }
            airfoilDraggedVaporKgM3 = max(
                airfoilDraggedVaporKgM3 * exp(-dt * 4.2f),
                entrainedPickup,
            ).coerceIn(0.0f, 0.0042f)
            airfoilCloudCutStrength01 = if (rhoCloudHere > 4.0e-5f || engine.inCloudImmersion01 > 0.12f) {
                max(airfoilCloudCutStrength01 * 0.85f, cutFraction)
            } else {
                airfoilCloudCutStrength01 * exp(-dt * 3.5f)
            }

            if (cx > 1 && cx < NX - 2 && cy > 0 && cy < NY - 1) {
                val cLeft = idx(cx - 1, cy, cz)
                val cRight = idx(cx + 1, cy, cz)
                // Spanwise wingtip cleavage & outward counter-rotating vortex rollup of cloud fog
                val spanCleavedL = cloudLiquidDensityKgM3[cLeft] * (cutFraction * 0.42f)
                val spanCleavedR = cloudLiquidDensityKgM3[cRight] * (cutFraction * 0.42f)
                cloudLiquidDensityKgM3[cLeft] = (cloudLiquidDensityKgM3[cLeft] - spanCleavedL * 0.5f).coerceAtLeast(0f)
                cloudLiquidDensityKgM3[cRight] = (cloudLiquidDensityKgM3[cRight] - spanCleavedR * 0.5f).coerceAtLeast(0f)
                nextV[cLeft] = (nextV[cLeft] + abs(circSwirl) * 0.64f).coerceIn(-14f, 14f)
                nextV[cRight] = (nextV[cRight] + abs(circSwirl) * 0.64f).coerceIn(-14f, 14f)
                nextU[cLeft] = (nextU[cLeft] - engine.rightX * abs(circSwirl) * 0.48f + engine.fwdX * airfoilForwardDragMps * 0.35f).coerceIn(-24f, 24f)
                nextU[cRight] = (nextU[cRight] + engine.rightX * abs(circSwirl) * 0.48f + engine.fwdX * airfoilForwardDragMps * 0.35f).coerceIn(-24f, 24f)
            }
        } else {
            airfoilDraggedVaporKgM3 *= exp(-dt * 4.5f)
            airfoilCloudCutStrength01 *= exp(-dt * 4.5f)
        }

        // 3) 6-Iteration 3D Jacobi Pressure-Poisson Projection: laplacian(p') = (rho / dt) * div(u*)
        val inv2Dx = 0.5f / CELL_XZ_M
        val inv2Dy = 0.5f / CELL_Y_M
        val poissonDiag = 2.0f * (invDx2 + invDy2 + invDx2)
        val rhsScale = rhoRef / dt
        divField.fill(0f)
        for (iy in 1 until NY - 1) {
            for (iz in 1 until NZ - 1) {
                for (ix in 1 until NX - 1) {
                    val c = idx(ix, iy, iz)
                    val divU = (nextU[idx(ix + 1, iy, iz)] - nextU[idx(ix - 1, iy, iz)]) * inv2Dx +
                        (nextV[idx(ix, iy + 1, iz)] - nextV[idx(ix, iy - 1, iz)]) * inv2Dy +
                        (nextW[idx(ix, iy, iz + 1)] - nextW[idx(ix, iy, iz - 1)]) * inv2Dx
                    divField[c] = divU * rhsScale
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
                        val neighborSum = (srcP[idx(ix - 1, iy, iz)] + srcP[idx(ix + 1, iy, iz)]) * invDx2 +
                            (srcP[idx(ix, iy - 1, iz)] + srcP[idx(ix, iy + 1, iz)]) * invDy2 +
                            (srcP[idx(ix, iy, iz - 1)] + srcP[idx(ix, iy, iz + 1)]) * invDx2
                        dstP[c] = ((neighborSum - divField[c]) / poissonDiag).coerceIn(-1850.0f, 1850.0f)
                    }
                }
            }
            // Homogeneous Neumann pressure boundary condition (dp'/dn = 0)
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

        // 4) Chorin-Temam Velocity Projection: u^(n+1) = u* - (dt / rho) * grad(p')
        val projScale = dt / rhoRef
        for (i in 0 until TOTAL_CELLS) {
            du[i] = nextU[i]
            dv[i] = nextV[i]
            dw[i] = nextW[i]
        }
        var postDivAcc = 0.0f
        var interiorN = 0
        for (iy in 1 until NY - 1) {
            for (iz in 1 until NZ - 1) {
                for (ix in 1 until NX - 1) {
                    val c = idx(ix, iy, iz)
                    val dpdx = (pressurePerturbPa[idx(ix + 1, iy, iz)] - pressurePerturbPa[idx(ix - 1, iy, iz)]) * inv2Dx
                    val dpdy = (pressurePerturbPa[idx(ix, iy + 1, iz)] - pressurePerturbPa[idx(ix, iy - 1, iz)]) * inv2Dy
                    val dpdz = (pressurePerturbPa[idx(ix, iy, iz + 1)] - pressurePerturbPa[idx(ix, iy, iz - 1)]) * inv2Dx
                    du[c] = (du[c] - projScale * dpdx).coerceIn(-22f, 22f)
                    dv[c] = (dv[c] - projScale * dpdy).coerceIn(-14f, 14f)
                    dw[c] = (dw[c] - projScale * dpdz).coerceIn(-22f, 22f)
                }
            }
        }
        for (iy in 1 until NY - 1) {
            for (iz in 1 until NZ - 1) {
                for (ix in 1 until NX - 1) {
                    val dPost = (du[idx(ix + 1, iy, iz)] - du[idx(ix - 1, iy, iz)]) * inv2Dx +
                        (dv[idx(ix, iy + 1, iz)] - dv[idx(ix, iy - 1, iz)]) * inv2Dy +
                        (dw[idx(ix, iy, iz + 1)] - dw[idx(ix, iy, iz - 1)]) * inv2Dx
                    postDivAcc += dPost * dPost
                    interiorN++
                }
            }
        }
        postPoissonDivergenceRms = if (interiorN > 0) sqrt(postDivAcc / interiorN.toFloat()) else 0f

        // Update live aircraft-CG Navier-Stokes (Velocity |u|, Temperature T, Pressure P, Cloud Density & Atm Differential) telemetry
        val nsTmp = FloatArray(5)
        sampleNavierStokesStateAt(engine.posX, engine.posY, engine.posZ, nsTmp)
        localFluidSpeedMps = sqrt(nsTmp[0] * nsTmp[0] + nsTmp[1] * nsTmp[1] + nsTmp[2] * nsTmp[2])
        localFluidTempC = nsTmp[3]
        localFluidPressureKpa = nsTmp[4]
        localAtmDensityKgM3 = rhoRef
        val cgFx = ((engine.posX - gridOriginX) / CELL_XZ_M - 0.5f).coerceIn(0.0f, NX - 1.001f)
        val cgFy = ((engine.posY - gridOriginY) / CELL_Y_M - 0.5f).coerceIn(0.0f, NY - 1.001f)
        val cgFz = ((engine.posZ - gridOriginZ) / CELL_XZ_M - 0.5f).coerceIn(0.0f, NZ - 1.001f)
        localCloudDensityKgM3 = sampleGridCellTrilinear(cloudLiquidDensityKgM3, cgFx, cgFy, cgFz)
        localCloudAtmDensityDiffKgM3 = sampleGridCellTrilinear(densityDifferentialKgM3, cgFx, cgFy, cgFz)
    }

    /**
     * Trilinearly samples the 3D atmospheric wind vector `(u, v, w)` [m/s] at world position `(wx, wy, wz)`.
     */
    fun sampleFluidWindAt(wx: Float, wy: Float, wz: Float, outUVW: FloatArray) {
        // Altitude Ekman wind-shear profile (gentle near valley floor, stronger & veering aloft)
        val altNorm = (wy / 3200.0f).coerceIn(0.0f, 2.2f)
        val shearMag = 4.8f + 7.2f * altNorm.pow(0.65f)
        val veerAngle = 0.28f + 0.42f * altNorm
        val baseU = shearMag * cos(veerAngle)
        val baseW = shearMag * sin(veerAngle)

        val fx = ((wx - gridOriginX) / CELL_XZ_M - 0.5f).coerceIn(0.0f, (NX - 1.001f))
        val fy = ((wy - gridOriginY) / CELL_Y_M - 0.5f).coerceIn(0.0f, (NY - 1.001f))
        val fz = ((wz - gridOriginZ) / CELL_XZ_M - 0.5f).coerceIn(0.0f, (NZ - 1.001f))

        val x0 = fx.toInt().coerceIn(0, NX - 2); val tx = fx - x0
        val y0 = fy.toInt().coerceIn(0, NY - 2); val ty = fy - y0
        val z0 = fz.toInt().coerceIn(0, NZ - 2); val tz = fz - z0

        fun trilinear(arr: FloatArray): Float {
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

        outUVW[0] = baseU + trilinear(du)
        outUVW[1] = trilinear(dv)
        outUVW[2] = baseW + trilinear(dw)
    }

    /**
     * Samples the full coupled 3D Navier-Stokes state `[u, v, w (m/s), temperature (°C), pressure (kPa)]`
     * at world coordinates `(wx, wy, wz)`.
     */
    fun sampleNavierStokesStateAt(wx: Float, wy: Float, wz: Float, outState5: FloatArray) {
        sampleFluidWindAt(wx, wy, wz, windSampleTmp)
        val fx = ((wx - gridOriginX) / CELL_XZ_M - 0.5f).coerceIn(0.0f, NX - 1.001f)
        val fy = ((wy - gridOriginY) / CELL_Y_M - 0.5f).coerceIn(0.0f, NY - 1.001f)
        val fz = ((wz - gridOriginZ) / CELL_XZ_M - 0.5f).coerceIn(0.0f, NZ - 1.001f)
        val dTempC = sampleGridCellTrilinear(tempPerturbC, fx, fy, fz)
        val dPressPa = sampleGridCellTrilinear(pressurePerturbPa, fx, fy, fz)
        localDynamicPressureDeltaPa = dPressPa
        outState5[0] = windSampleTmp[0]
        outState5[1] = windSampleTmp[1]
        outState5[2] = windSampleTmp[2]
        outState5[3] = isaTempCelsiusAt(wy) + dTempC
        outState5[4] = ((isaPressurePaAt(wy) + dPressPa) * 0.001f).coerceAtLeast(12.0f)
    }

    /**
     * Evaluates Sutherland dynamic viscosity, chord Reynolds number, liquid-water cloud density augmentation,
     * parasitic skin-friction + induced + compressibility wave + control-deflection drag resistance,
     * and fluid rotational damping!
     */
    fun evaluateAircraftFluidResistance(
        tempK: Float,
        isaDensityKgM3: Float,
        inCloudImmersion01: Float,
        tasRelMps: Float,
        mach: Float,
        cl: Float,
        aspectRatio: Float,
        wingAreaM2: Float,
        flapsDeployed: Boolean,
        stallAtten: Float,
        cmdPitch: Float,
        cmdRoll: Float,
        cmdRudder: Float,
        windUVW: FloatArray,
    ): Float {
        localWindX = windUVW[0]
        localWindY = windUVW[1]
        localWindZ = windUVW[2]
        trueAirspeedRelMps = tasRelMps

        // Effective fluid density couples directly to Navier-Stokes parcel-atmosphere density differential `delta_rho` & condensed cloud LWC!
        localAtmDensityKgM3 = isaDensityKgM3
        effectiveFluidDensityKgM3 = (isaDensityKgM3 + localCloudAtmDensityDiffKgM3 + localCloudDensityKgM3 * 4.5f + 0.016f * inCloudImmersion01)
            .coerceIn(0.32f, 1.34f)

        // Sutherland's Law for air dynamic viscosity mu(T) [Pa*s]
        val muPas = (1.716e-5f * (tempK / 273.15f).pow(1.5f) * (383.55f / (tempK + 110.4f))).coerceAtLeast(1.0e-5f)
        val re = ((effectiveFluidDensityKgM3 * tasRelMps * CHORD_MEAN_M) / muPas).coerceAtLeast(2.5e5f)
        reynoldsNumberMillions = re * 1.0e-6f

        // Prandtl-Schlichting turbulent boundary-layer skin-friction + upward-pivoting spoiler/flap drag!
        val cfTurb = 0.074f / re.pow(0.20f)
        skinFrictionCd = (cfTurb * 2.85f + (if (flapsDeployed) 0.165f else 0.008f)).coerceIn(0.014f, 0.24f)

        // Control-surface & rudder aerodynamic deflection drag resistance + cloud droplet impingement resistance
        controlDeflectionCd = 0.012f * (cmdPitch * cmdPitch) +
            0.009f * (cmdRoll * cmdRoll) +
            0.017f * (cmdRudder * cmdRudder) +
            0.006f * inCloudImmersion01 +
            (if (flapsDeployed) 0.055f else 0.0f)

        // Transonic compressibility wave resistance above M_crit = 0.72
        val overMach = (mach - 0.72f).coerceAtLeast(0.0f)
        val waveCd = 0.22f * overMach * overMach

        val inducedCd = (cl * cl) / (PI.toFloat() * aspectRatio * 0.82f)
        val totalCd = skinFrictionCd + inducedCd + controlDeflectionCd + waveCd + 0.18f * (1.0f - stallAtten)

        val qDyn = 0.5f * effectiveFluidDensityKgM3 * tasRelMps * tasRelMps
        totalDragResistanceN = qDyn * wingAreaM2 * totalCd
        val liftEstN = qDyn * wingAreaM2 * abs(cl)
        wingtipCirculationM2ps = (liftEstN / (effectiveFluidDensityKgM3 * tasRelMps.coerceAtLeast(20f) * 10.9f)).coerceIn(0f, 95f)
        return totalDragResistanceN
    }

    /**
     * Multi-Surface Jet Airfoil Fluid-Aerodynamic Solver:
     * Accounts explicitly for each jet's true airfoil geometry & distributed 3D fluid flow across:
     *   1) Port Wing Panel (`-b/3`),
     *   2) Starboard Wing Panel (`+b/3`),
     *   3) Horizontal Stabilator / Elevon Tail (`-5.5 m`, immersed in finite-wing downwash `epsilon = 2*CL / (pi*AR)`),
     *   4) Twin Canted Vertical Stabilizers (sideslip `beta` & rudder fluid authority).
     *
     * Airfoil Profiles:
     *   - **F-35A Lightning II (`F35A`)**: NACA 64A204 cambered supercritical wing (`t/c = 4%`, `alpha_0L = -1.4°`)
     *     with Prandtl-Glauert compressibility scaling, automatic FBW Leading-Edge Flap camber scheduling,
     *     and Chine-LEX bound-vortex lift.
     *   - **F-117A Nighthawk (`F117A`)**: Sharp-leading-edge faceted flat-plate diamond delta airfoil (`67.5°` sweep)
     *     governed by Polhamus (1966) Leading-Edge Vortex-Suction Lift:
     *     `C_L(alpha) = K_p * sin(alpha) * cos^2(alpha) + K_v * cos(alpha) * sin^2(alpha) * sgn(alpha)`.
     */
    fun evaluateMultiSurfaceJetAirfoilForces(
        engine: SenviaFlightSimulatorEngine,
        airframeId: String,
        refWingAreaM2: Float,
        tempK: Float,
        isaDensityKgM3: Float,
        inCloudImmersion01: Float,
        speedOfSound: Float,
        flapsDeployed: Boolean,
        cmdPitch: Float,
        cmdRoll: Float,
        cmdRudder: Float,
        cgWindUVW: FloatArray,
    ): Float {
        val isFacetedDeltaF117 = airframeId.contains("117")
        activeAirfoilDesignation = if (isFacetedDeltaF117) {
            "67.5° Faceted Diamond Delta (Polhamus Vortex-Lift)"
        } else {
            "NACA 64A204 Supercritical + Auto LE-Flap + LEX"
        }

        val wingSpanM = if (isFacetedDeltaF117) 13.20f else 10.70f
        val aspectRatio = if (isFacetedDeltaF117) 2.38f else 2.68f
        val effAreaM2 = if (isFacetedDeltaF117) refWingAreaM2 * 1.08f else refWingAreaM2
        val halfPanelArmM = wingSpanM * 0.33f
        val tailArmM = if (isFacetedDeltaF117) 5.10f else 5.85f

        // Sample 3D fluid velocity separately at Port Wing, Starboard Wing, and Tailplane!
        sampleFluidWindAt(
            engine.posX - engine.rightX * halfPanelArmM,
            engine.posY - engine.rightY * halfPanelArmM,
            engine.posZ - engine.rightZ * halfPanelArmM,
            windLeftWing,
        )
        sampleFluidWindAt(
            engine.posX + engine.rightX * halfPanelArmM,
            engine.posY + engine.rightY * halfPanelArmM,
            engine.posZ + engine.rightZ * halfPanelArmM,
            windRightWing,
        )
        sampleFluidWindAt(
            engine.posX - engine.fwdX * tailArmM,
            engine.posY - engine.fwdY * tailArmM,
            engine.posZ - engine.fwdZ * tailArmM,
            windTailPlane,
        )

        fun evalPanelSectionCl(localAlphaRad: Float, machEff: Float, leFlapRad: Float, aileronBiasRad: Float): Float {
            val aEff = (localAlphaRad + aileronBiasRad).coerceIn(-0.62f, 0.72f)
            return if (isFacetedDeltaF117) {
                // Polhamus (1966) potential + leading-edge vortex-suction lift on sharp 67.5-deg swept faceted airfoil!
                val sa = sin(aEff)
                val ca = cos(aEff)
                val sgn = if (aEff >= 0f) 1.0f else -1.0f
                val kp = 3.15f + (if (flapsDeployed) 0.38f else 0.0f)
                val kv = 3.45f
                val rawCl = kp * sa * ca * ca + kv * ca * sa * sa * sgn + (if (flapsDeployed) 0.22f else 0.11f)
                // Smooth vortex breakdown attenuation only beyond 31 deg (0.54 rad)
                val bdRatio = abs(aEff) / 0.54f
                (rawCl / (1.0f + bdRatio.pow(5.0f))).coerceIn(-1.25f, 1.68f)
            } else {
                // F-35A NACA 64A204 cambered supercritical blended airfoil + Chine-LEX vortex + Auto LE-Flap!
                val pgBeta = sqrt((1.0f - (machEff.coerceAtMost(0.86f) * machEff.coerceAtMost(0.86f))).coerceAtLeast(0.26f))
                val a2d = (2.0f * PI.toFloat()) / pgBeta
                val a3d = a2d / (1.0f + a2d / (PI.toFloat() * aspectRatio * 0.90f))
                val alphaZeroLift = -0.145f - 0.18f * leFlapRad - (if (flapsDeployed) 0.085f else 0.0f)
                val effAlpha = aEff - alphaZeroLift
                val linearCl = a3d * effAlpha
                val lexVortexCl = 1.42f * sin(effAlpha) * abs(sin(effAlpha)) * cos(effAlpha)
                // LE-flap camber scheduling keeps boundary layer attached cleanly up to 26.5 deg (0.46 rad)!
                val critAlpha = 0.45f + 0.12f * leFlapRad
                val sepRatio = abs(aEff) / critAlpha
                val sepAtten = 1.0f / (1.0f + sepRatio.pow(4.5f))
                ((linearCl + lexVortexCl) * sepAtten).coerceIn(-1.35f, 2.05f)
            }
        }

        // CG relative airflow
        val rvxCg = engine.velX - cgWindUVW[0]
        val rvyCg = engine.velY - cgWindUVW[1]
        val rvzCg = engine.velZ - cgWindUVW[2]
        val tasCg = sqrt(rvxCg * rvxCg + rvyCg * rvyCg + rvzCg * rvzCg).coerceAtLeast(22.0f)
        val mach = (tasCg / speedOfSound.coerceAtLeast(290f)).coerceIn(0.05f, 1.25f)

        val vFwdCg = (rvxCg * engine.fwdX + rvyCg * engine.fwdY + rvzCg * engine.fwdZ).coerceAtLeast(18.0f)
        val vUpCg = rvxCg * engine.upX + rvyCg * engine.upY + rvzCg * engine.upZ
        val vRightCg = rvxCg * engine.rightX + rvyCg * engine.rightY + rvzCg * engine.rightZ
        val alphaCg = atan2(-vUpCg, vFwdCg).coerceIn(-0.55f, 0.60f)
        val betaCg = atan2(vRightCg, vFwdCg).coerceIn(-0.48f, 0.48f)

        // Automatic FBW Leading-Edge Flap camber schedule (`0 .. 22 deg` proportional to positive AoA)
        leFlapScheduleRad = if (isFacetedDeltaF117) 0.0f else ((alphaCg - 0.04f) * 0.72f).coerceIn(0.0f, 0.38f)

        // Local Left & Right wing panel AoA including 3D fluid updraft gradient + roll-rate kinematics (`+- p * y_arm / V`)!
        val rvxL = engine.velX - windLeftWing[0]
        val rvyL = engine.velY - windLeftWing[1]
        val rvzL = engine.velZ - windLeftWing[2]
        val vFwdL = (rvxL * engine.fwdX + rvyL * engine.fwdY + rvzL * engine.fwdZ).coerceAtLeast(18.0f)
        val vUpL = (rvxL * engine.upX + rvyL * engine.upY + rvzL * engine.upZ) - engine.rollRateRadSec * halfPanelArmM
        leftWingLocalAlphaRad = atan2(-vUpL, vFwdL).coerceIn(-0.58f, 0.62f)

        val rvxR = engine.velX - windRightWing[0]
        val rvyR = engine.velY - windRightWing[1]
        val rvzR = engine.velZ - windRightWing[2]
        val vFwdR = (rvxR * engine.fwdX + rvyR * engine.fwdY + rvzR * engine.fwdZ).coerceAtLeast(18.0f)
        val vUpR = (rvxR * engine.upX + rvyR * engine.upY + rvzR * engine.upZ) + engine.rollRateRadSec * halfPanelArmM
        rightWingLocalAlphaRad = atan2(-vUpR, vFwdR).coerceIn(-0.58f, 0.62f)

        val flaperonDefl = cmdRoll * 0.14f
        val clLeft = evalPanelSectionCl(leftWingLocalAlphaRad, mach, leFlapScheduleRad, flaperonDefl)
        val clRight = evalPanelSectionCl(rightWingLocalAlphaRad, mach, leFlapScheduleRad, -flaperonDefl)
        val clWingMean = 0.5f * (clLeft + clRight)

        // Finite-wing 3D Helmholtz downwash angle at horizontal stabilator / elevon station: `epsilon = 2*CL / (pi*AR)`
        tailDownwashAngleRad = ((2.0f * clWingMean) / (PI.toFloat() * aspectRatio.coerceAtLeast(1.4f)) * 0.40f).coerceIn(-0.22f, 0.28f)
        val rvxT = engine.velX - windTailPlane[0]
        val rvyT = engine.velY - windTailPlane[1]
        val rvzT = engine.velZ - windTailPlane[2]
        val vFwdT = (rvxT * engine.fwdX + rvyT * engine.fwdY + rvzT * engine.fwdZ).coerceAtLeast(18.0f)
        val vUpT = (rvxT * engine.upX + rvyT * engine.upY + rvzT * engine.upZ) - engine.pitchRateRadSec * tailArmM
        val alphaTail = atan2(-vUpT, vFwdT) - tailDownwashAngleRad - cmdPitch * 0.28f
        val clTail = (2.45f * alphaTail).coerceIn(-0.85f, 0.85f)

        // Applying positive lift (`cmdPitch > 0`) adds camber/flaperon lift boost without losing total lift to negative tail download
        val climbFlaperonBoost = cmdPitch.coerceAtLeast(0.0f) * 0.44f
        val tailLiftCoupling = if (cmdPitch > 0.05f) 0.06f * clTail.coerceAtLeast(0f) else 0.18f * clTail
        airfoilClTotal = (clWingMean + tailLiftCoupling + climbFlaperonBoost).coerceIn(-1.35f, 2.18f)
        if (cmdPitch > 0.15f && airfoilClTotal < 0.45f) {
            airfoilClTotal = 0.45f + cmdPitch * 0.35f
        }

        // Evaluate Sutherland viscous + induced + faceted/wave drag resistance
        val critStall = if (isFacetedDeltaF117) 0.46f else 0.45f
        val stallAtten = (1.0f / (1.0f + (abs(alphaCg) / critStall).pow(4.5f))).coerceIn(0.25f, 1.0f)
        val baseDragN = evaluateAircraftFluidResistance(
            tempK = tempK,
            isaDensityKgM3 = isaDensityKgM3,
            inCloudImmersion01 = inCloudImmersion01,
            tasRelMps = tasCg,
            mach = mach,
            cl = airfoilClTotal,
            aspectRatio = aspectRatio * 2.4f, // blended body lifting efficiency factor
            wingAreaM2 = effAreaM2,
            flapsDeployed = flapsDeployed,
            stallAtten = stallAtten,
            cmdPitch = cmdPitch,
            cmdRoll = cmdRoll,
            cmdRudder = cmdRudder,
            windUVW = cgWindUVW,
        )
        val qDyn = 0.5f * effectiveFluidDensityKgM3 * tasCg * tasCg
        val facetFormExtraDragN = if (isFacetedDeltaF117) (qDyn * effAreaM2 * 0.0075f) else 0.0f
        totalDragResistanceN = baseDragN + facetFormExtraDragN

        airfoilLiftTotalN = qDyn * effAreaM2 * airfoilClTotal
        airfoilSideForceN = qDyn * effAreaM2 * (0.26f * cmdRudder - 0.82f * betaCg)

        // Aerodynamic Pitch-Restoring Stability (`Cm_alpha < 0`) shifted by pilot pitch command so lift climbs smoothly:
        val trimAlpha = (if (flapsDeployed) 0.055f else 0.036f) + cmdPitch * 0.22f
        val qScale = (qDyn / 3600.0f).coerceIn(0.35f, 1.75f)
        airfoilPitchRestoringAccel = (-2.65f * (alphaCg - trimAlpha) - 1.35f * engine.pitchRateRadSec) * qScale
        // Differential left/right wing fluid lift torque (captures thermal updraft shear & aerodynamic roll damping `Cl_p < 0`!)
        airfoilRollFluidTorqueAccel = ((clLeft - clRight) * 1.10f) * qScale
        // Directional vertical-fin weathercock stability (`Cn_beta`)
        airfoilYawWeathercockAccel = (1.85f * betaCg) * qScale

        wingtipCirculationM2ps = (abs(airfoilLiftTotalN) / (effectiveFluidDensityKgM3 * tasCg * wingSpanM)).coerceIn(0f, 95f)
        return totalDragResistanceN
    }

    /**
     * Renders wingtip bound-vortex condensation ribbons (strictly ahead of the chase camera so they never wrap
     * underneath the camera lens!) and short, depth-gated 3D fluid wind vectors when `[🌊 Fluid Solver]` is toggled on.
     */
    /**
     * Two-Pass 3D Airfoil Streamline & Aerodynamic Condensation Renderer:
     * - `upperPass == false`: Draws lower-wing high-pressure streamlines passing underneath the opaque 3D airframe.
     * - `upperPass == true`: Draws upper-camber Bernoulli suction streamlines curving over the airfoil profile
     *   (leading-edge upwash -> high-velocity suction compression -> trailing-edge Kutta downwash), LEX/delta leading-edge
     *   vortex spirals, upper-wing & LEX low-pressure aerodynamic condensation vapor blankets, helical wingtip/flap-tip
     *   vortex condensation trails, and transonic Prandtl-Glauert shock-expansion vapor cones!
     */
    fun drawAirfoilStreamlinesAndCondensation3D(
        canvas: Canvas,
        engine: SenviaFlightSimulatorEngine,
        w: Float,
        h: Float,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
        upperPass: Boolean,
    ) {
        if (engine.ejectSystem.phase != PilotFlightPhase.IN_COCKPIT_JET) return
        if (engine.cameraMode == FlightCameraMode.COCKPIT_HUD) return
        if (!engine.showAirfoilStreamlines && !engine.showFluidStreamlines) return

        val px = engine.renderPosX
        val py = engine.renderPosY
        val pz = engine.renderPosZ
        val fx = engine.renderFwdX; val fy = engine.renderFwdY; val fz = engine.renderFwdZ
        val ux = engine.renderUpX; val uy = engine.renderUpY; val uz = engine.renderUpZ
        val rx = engine.renderRightX; val ry = engine.renderRightY; val rz = engine.renderRightZ

        val isF117 = (engine.dogfightSystem.playerAirframe == TacticalJetAirframe.F117_NIGHTHAWK)
        val halfSpanM = if (isF117) 5.85f else 5.30f
        val alphaRad = engine.angleOfAttackRad.coerceIn(-0.38f, 0.48f)
        val absAlpha = abs(alphaRad)
        val clNow = airfoilClTotal.coerceIn(-1.2f, 1.85f)
        val gNow = engine.gLoadFactor
        val mach = engine.machNumber
        val cloudHum = engine.inCloudImmersion01

        // Proximity to humid cloud layer (820..1480 m) boosts adiabatic expansion vapor condensation!
        val cloudLayerHum = (1.0f - abs(py - 1120.0f) / 620.0f).coerceIn(0.0f, 0.55f)
        val ambientHum = (0.38f + 0.62f * max(cloudHum, cloudLayerHum)).coerceIn(0.35f, 1.0f)
        val suctionPeak = (0.35f + 2.8f * absAlpha + 0.28f * (gNow - 1.0f).coerceAtLeast(0f) + 0.45f * abs(clNow)).coerceIn(0.2f, 2.4f)
        val vaporIntensity01 = ((suctionPeak * ambientHum - 0.34f) / 0.95f).coerceIn(0.0f, 1.0f)

        fun projectLocal(lf: Float, lu: Float, lr: Float, out: FloatArray): Boolean {
            val wx = px + fx * lf + ux * lu + rx * lr
            val wy = py + fy * lf + uy * lu + ry * lr
            val wz = pz + fz * lf + uz * lu + rz * lr
            engine.projectWorldPoint(wx, wy, wz, w, h, out)
            return out[3] > 3.2f && out[0] in -120f..(w + 120f) && out[1] in -120f..(h + 120f)
        }

        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND
        fillPaint.shader = null

        // 1) 3D Curved Streamlines Flowing Under (`upperPass == false`) and Over (`upperPass == true`) the Airfoils!
        if (engine.showAirfoilStreamlines) {
            val spanFractions = floatArrayOf(0.24f, 0.44f, 0.64f, 0.82f, 0.96f)
            val flowPhase = (engine.simTimeSec * (2.8f + engine.airspeedMps * 0.032f)) % 1.0f

            for (side in intArrayOf(-1, 1)) {
                for (sIdx in spanFractions.indices) {
                    val eta = spanFractions[sIdx]
                    val spanM = side * eta * halfSpanM
                    // Local swept wing leading-edge and trailing-edge chord coordinates [m]
                    val leFwd = if (isF117) (1.95f - 4.75f * eta) else (1.65f - 2.45f * eta)
                    val teFwd = if (isF117) (-4.35f + 0.85f * eta) else (-1.85f - 0.12f * eta)
                    val localChord = (leFwd - teFwd).coerceAtLeast(0.75f)

                    ribbonPath.reset()
                    var started = false
                    val nSamples = 11
                    for (k in 0..nSamples) {
                        val u = k.toFloat() / nSamples.toFloat() // 0 = upstream ahead of LE, 1 = downstream wake
                        val lf = (leFwd + 1.55f) - u * (localChord + 3.45f)
                        // Normalized chord coordinate x/c: <0 ahead of LE, 0..1 over airfoil, >1 in wake
                        val xOverC = (leFwd - lf) / localChord
                        val lu = if (!upperPass) {
                            // Lower-surface pressure streamline: stagnation split -> slight ventral deflection -> trailing downwash
                            when {
                                xOverC < 0f -> -alphaRad * 0.36f * (1.0f / (1.0f - xOverC * 1.6f))
                                xOverC <= 1f -> {
                                    val thickness = 0.11f * localChord * sin(xOverC * PI.toFloat())
                                    -0.06f - thickness * 0.72f - alphaRad * 0.14f * xOverC
                                }
                                else -> -0.07f - (xOverC - 1f) * (0.20f + 0.42f * clNow)
                            }
                        } else {
                            // Upper-surface Bernoulli suction streamline: leading-edge upwash -> cambered suction dome -> Kutta downwash!
                            when {
                                xOverC < 0f -> {
                                    val upwash = (0.08f + 0.44f * alphaRad) * exp(xOverC * 2.1f)
                                    0.05f + upwash
                                }
                                xOverC <= 1f -> {
                                    val arch = sin(xOverC.pow(0.72f) * PI.toFloat())
                                    val camberLift = (0.14f + 0.22f * clNow.coerceAtLeast(0f) + 0.28f * absAlpha) * localChord * 0.42f
                                    0.07f + camberLift * arch + 0.04f * (1f - eta)
                                }
                                else -> {
                                    val wakeS = xOverC - 1.0f
                                    0.06f - wakeS * (0.22f + 0.48f * clNow)
                                }
                            }
                        }
                        // Slight outboard spanwise vortex rollup near wingtip (`eta > 0.78`)
                        val tipCurlR = if (eta > 0.78f && xOverC > 0.5f) {
                            side * (xOverC - 0.5f) * 0.18f * (if (upperPass) -1f else 1f)
                        } else 0f

                        if (projectLocal(lf, lu, spanM + tipCurlR, pA)) {
                            if (!started) {
                                ribbonPath.moveTo(pA[0], pA[1])
                                started = true
                            } else {
                                ribbonPath.lineTo(pA[0], pA[1])
                            }
                        } else if (started) {
                            break
                        }
                    }

                    if (started) {
                        if (!upperPass) {
                            linePaint.color = 0x7238BDF8
                            linePaint.strokeWidth = 1.05f * d
                            canvas.drawPath(ribbonPath, linePaint)
                        } else {
                            // Color-code upper suction streamlines by local Cp acceleration (Cyan -> Electric Teal -> High-CL Gold!)
                            val hiLiftMix = ((abs(clNow) - 0.35f) / 0.85f).coerceIn(0f, 1f)
                            val rCol = (56 + (194 * hiLiftMix).roundToInt()).coerceIn(40, 250)
                            val gCol = (238 - (34 * hiLiftMix).roundToInt()).coerceIn(170, 248)
                            val bCol = (255 - (155 * hiLiftMix).roundToInt()).coerceIn(85, 255)
                            linePaint.color = Color.argb(176, rCol, gCol, bCol)
                            linePaint.strokeWidth = (1.35f + 0.35f * hiLiftMix) * d
                            canvas.drawPath(ribbonPath, linePaint)

                            // Animated high-speed velocity tracer packet racing over the upper camber!
                            val uPulse = ((flowPhase + sIdx * 0.21f) % 1.0f)
                            val lfP = (leFwd + 0.8f) - uPulse * (localChord + 2.2f)
                            val xcP = ((leFwd - lfP) / localChord).coerceIn(0f, 1f)
                            val luP = 0.08f + (0.14f + 0.24f * clNow.coerceAtLeast(0f) + 0.28f * absAlpha) * localChord * 0.42f * sin(xcP.pow(0.72f) * PI.toFloat())
                            if (projectLocal(lfP, luP, spanM, pA) && projectLocal(lfP - 0.48f, luP * 0.96f, spanM, pB)) {
                                linePaint.color = 0xDDFFFFFF.toInt()
                                linePaint.strokeWidth = 1.85f * d
                                canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
                            }
                        }
                    }
                }

                // Upper-Pass Chine-LEX / Polhamus Sharp-Delta Leading-Edge Coiling Vortex Streamline!
                if (upperPass && (absAlpha > 0.045f || gNow > 1.25f || engine.showFluidStreamlines)) {
                    ribbonPath.reset()
                    var lexStarted = false
                    for (step in 0..14) {
                        val t = step / 14.0f
                        val lf = 2.15f - t * 5.65f
                        val coreR = side * (0.68f + t * 1.45f)
                        val coreU = 0.16f + t * (0.22f + 0.75f * absAlpha)
                        val helixAng = side * (t * 11.5f - engine.simTimeSec * 14.0f)
                        val rad = 0.06f + t * (0.16f + 0.22f * absAlpha)
                        if (projectLocal(lf, coreU + sin(helixAng) * rad, coreR + cos(helixAng) * rad, pA)) {
                            if (!lexStarted) {
                                ribbonPath.moveTo(pA[0], pA[1]); lexStarted = true
                            } else {
                                ribbonPath.lineTo(pA[0], pA[1])
                            }
                        }
                    }
                    if (lexStarted) {
                        linePaint.color = 0xCCE0F2FE.toInt()
                        linePaint.strokeWidth = 1.45f * d
                        canvas.drawPath(ribbonPath, linePaint)
                    }
                }
            }
        }

        if (!upperPass) {
            linePaint.strokeCap = Paint.Cap.BUTT
            return
        }

        // 2) AERODYNAMIC CONDENSATION REGIME A: Upper-Wing & LEX Adiabatic Expansion Vapor Blankets!
        if (vaporIntensity01 > 0.08f) {
            fillPaint.style = Paint.Style.FILL
            val baseVapAlpha = (vaporIntensity01 * 156f).roundToInt().coerceIn(16, 168)
            for (side in intArrayOf(-1, 1)) {
                // Multi-layered feathered low-pressure vapor fan blanketing the upper wing & chine root
                for (layer in 0..2) {
                    val spread = 1.0f - layer * 0.20f
                    val liftU = 0.11f + layer * 0.055f + 0.18f * vaporIntensity01
                    val jitter = 0.12f * sin(engine.simTimeSec * 15.0f + layer * 1.9f + side)
                    val ok0 = projectLocal(if (isF117) 1.75f else 1.55f, liftU * 0.75f, side * 0.78f, pA)
                    val ok1 = projectLocal(if (isF117) -2.45f else -0.82f, liftU, side * (halfSpanM * 0.78f * spread), pB)
                    val ok2 = projectLocal((if (isF117) -3.55f else -1.88f) + jitter, liftU * 0.85f, side * (halfSpanM * 0.72f * spread), pC)
                    val ok3 = projectLocal((if (isF117) -2.85f else -1.72f) + jitter, liftU * 1.15f, side * 0.92f, pD)
                    if (ok0 && ok1 && ok2 && ok3) {
                        vaporPath.reset()
                        vaporPath.moveTo(pA[0], pA[1])
                        vaporPath.lineTo(pB[0], pB[1])
                        vaporPath.lineTo(pC[0], pC[1])
                        vaporPath.lineTo(pD[0], pD[1])
                        vaporPath.close()
                        val lAlpha = ((baseVapAlpha * (0.52f + 0.24f * layer)).roundToInt()).coerceIn(12, 162)
                        fillPaint.color = Color.argb(lAlpha, 240, 249, 255)
                        canvas.drawPath(vaporPath, fillPaint)
                    }
                }
            }
        }

        // 3) AERODYNAMIC CONDENSATION REGIME B: Helical Wingtip (& Deployed Flap-Tip) Vortex Condensation Trails!
        val circNorm = (wingtipCirculationM2ps / 42.0f).coerceIn(0.12f, 1.0f)
        val tipVapor01 = max(vaporIntensity01, ((gNow - 1.25f) * 0.45f + cloudHum * 0.85f + circNorm * 0.35f)).coerceIn(0f, 1f)
        if (tipVapor01 > 0.16f || engine.showAirfoilStreamlines) {
            val tipAlpha = ((0.30f + 0.70f * tipVapor01) * 195f).roundToInt().coerceIn(38, 210)
            for (side in intArrayOf(-1, 1)) {
                val stations = if (engine.flapsDeployed) floatArrayOf(1.0f, 0.62f) else floatArrayOf(1.0f)
                for (stFrac in stations) {
                    val tipSpan = side * halfSpanM * stFrac
                    val tipFwd = if (isF117) (-2.95f * stFrac) else (-1.65f)
                    ribbonPath.reset()
                    var started = false
                    for (s in 0..8) {
                        val distBack = s * 0.92f // Capped at 7.36 m so it stays strictly ahead of the 15.5 m chase camera!
                        val swirlAng = side * (engine.simTimeSec * 12.0f - s * 0.85f)
                        val swirlR = (0.03f + s * 0.028f) * (0.5f + 0.5f * tipVapor01)
                        val dropU = -s * 0.035f * clNow.coerceAtLeast(0f)
                        if (projectLocal(tipFwd - distBack, 0.06f + dropU + sin(swirlAng) * swirlR, tipSpan + cos(swirlAng) * swirlR, pA) && pA[3] > 6.8f) {
                            if (!started) {
                                ribbonPath.moveTo(pA[0], pA[1]); started = true
                            } else {
                                ribbonPath.lineTo(pA[0], pA[1])
                            }
                        } else {
                            break
                        }
                    }
                    if (started) {
                        // Outer soft condensation sheath + bright white vortex core
                        linePaint.color = Color.argb((tipAlpha * 0.42f).roundToInt().coerceIn(14, 96), 218, 242, 255)
                        linePaint.strokeWidth = (2.6f + 2.4f * tipVapor01) * d
                        canvas.drawPath(ribbonPath, linePaint)
                        linePaint.color = Color.argb(tipAlpha, 248, 252, 255)
                        linePaint.strokeWidth = (1.15f + 0.95f * tipVapor01) * d
                        canvas.drawPath(ribbonPath, linePaint)
                    }
                }
            }
        }

        // 3B) AIRFOIL CLOUD-DRAG ENTRAINMENT PLUMES: Physical cloud fog dragged off swept wing trailing edges
        //     while inside/exiting clouds, dissipating swiftly in clear air!
        val draggedFog01 = ((airfoilDraggedVaporKgM3 / 0.0018f) + engine.inCloudImmersion01 * 0.42f).coerceIn(0.0f, 1.0f)
        if (draggedFog01 > 0.07f) {
            fillPaint.style = Paint.Style.FILL
            val mistBaseAlpha = (draggedFog01 * 108f).roundToInt().coerceIn(8, 124)
            val spanStations = floatArrayOf(0.30f, 0.58f, 0.86f)
            for (side in intArrayOf(-1, 1)) {
                for (stIdx in spanStations.indices) {
                    val eta = spanStations[stIdx]
                    val spanM = side * eta * halfSpanM
                    val teFwd = if (isF117) (-4.15f + 0.75f * eta) else (-1.82f - 0.14f * eta)
                    val dragLen = (1.55f + 3.5f * draggedFog01) * (1.0f - 0.16f * stIdx)
                    val flutter = 0.16f * sin(engine.simTimeSec * 9.5f + stIdx * 1.7f + side)
                    val downwashDrop = -0.18f - 0.34f * clNow.coerceAtLeast(0f)
                    val okA = projectLocal(teFwd + 0.35f, 0.06f, spanM - side * 0.48f, pA)
                    val okB = projectLocal(teFwd + 0.35f, 0.06f, spanM + side * 0.48f, pB)
                    val okC = projectLocal(teFwd - dragLen, downwashDrop + flutter, spanM + side * (0.85f + 0.35f * draggedFog01), pC)
                    val okD = projectLocal(teFwd - dragLen, downwashDrop - flutter * 0.5f, spanM - side * (0.65f + 0.25f * draggedFog01), pD)
                    if (okA && okB && okC && okD) {
                        vaporPath.reset()
                        vaporPath.moveTo(pA[0], pA[1])
                        vaporPath.lineTo(pB[0], pB[1])
                        vaporPath.lineTo(pC[0], pC[1])
                        vaporPath.lineTo(pD[0], pD[1])
                        vaporPath.close()
                        val wispAlpha = (mistBaseAlpha * (0.88f - 0.18f * stIdx)).roundToInt().coerceIn(8, 128)
                        fillPaint.color = Color.argb(wispAlpha, 232, 244, 254)
                        canvas.drawPath(vaporPath, fillPaint)
                    }
                }
            }
        }

        // 4) AERODYNAMIC CONDENSATION REGIME C: Transonic Prandtl-Glauert Shock-Expansion Vapor Cone (Mach 0.84 .. 1.16)!
        if (mach in 0.84f..1.16f) {
            val coneBell = (1.0f - abs(mach - 0.98f) / 0.15f).coerceIn(0f, 1f)
            val coneAlpha = (coneBell * (115f + 85f * ambientHum)).roundToInt().coerceIn(0, 192)
            if (coneAlpha > 14) {
                val segs = 16
                val rFront = 1.45f
                val rAft = 3.85f + 0.75f * coneBell
                val fFront = -0.35f
                val fAft = -2.65f
                fillPaint.style = Paint.Style.FILL
                for (i in 0 until segs) {
                    val a0 = (i.toFloat() / segs) * 2.0f * PI.toFloat()
                    val a1 = ((i + 1).toFloat() / segs) * 2.0f * PI.toFloat()
                    val okA = projectLocal(fFront, sin(a0) * rFront * 0.62f + 0.12f, cos(a0) * rFront, pA)
                    val okB = projectLocal(fFront, sin(a1) * rFront * 0.62f + 0.12f, cos(a1) * rFront, pB)
                    val okC = projectLocal(fAft, sin(a1) * rAft * 0.62f + 0.12f, cos(a1) * rAft, pC)
                    val okD = projectLocal(fAft, sin(a0) * rAft * 0.62f + 0.12f, cos(a0) * rAft, pD)
                    if (okA && okB && okC && okD) {
                        vaporPath.reset()
                        vaporPath.moveTo(pA[0], pA[1])
                        vaporPath.lineTo(pB[0], pB[1])
                        vaporPath.lineTo(pC[0], pC[1])
                        vaporPath.lineTo(pD[0], pD[1])
                        vaporPath.close()
                        val rim = 0.65f + 0.35f * abs(cos(a0))
                        fillPaint.color = Color.argb((coneAlpha * rim).roundToInt().coerceIn(10, 185), 244, 250, 255)
                        canvas.drawPath(vaporPath, fillPaint)
                    }
                }
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }

    /**
     * Renders physical cloud fog entrained & dragged forward off the swept wing trailing edges and wingtips
     * whenever the airfoils slice through or emerge from a dense cloud volume (visible even when Streamlines are OFF!).
     */
    fun drawAirfoilDraggedCloudFogPlumes3D(
        canvas: Canvas,
        engine: SenviaFlightSimulatorEngine,
        w: Float,
        h: Float,
        d: Float,
        fillPaint: Paint,
    ) {
        if (engine.ejectSystem.phase != PilotFlightPhase.IN_COCKPIT_JET) return
        if (engine.cameraMode == FlightCameraMode.COCKPIT_HUD) return
        val draggedFog01 = ((airfoilDraggedVaporKgM3 / 0.0018f) + engine.inCloudImmersion01 * 0.42f).coerceIn(0.0f, 1.0f)
        if (draggedFog01 <= 0.07f) return

        val px = engine.renderPosX; val py = engine.renderPosY; val pz = engine.renderPosZ
        val fx = engine.renderFwdX; val fy = engine.renderFwdY; val fz = engine.renderFwdZ
        val ux = engine.renderUpX; val uy = engine.renderUpY; val uz = engine.renderUpZ
        val rx = engine.renderRightX; val ry = engine.renderRightY; val rz = engine.renderRightZ
        val isF117 = (engine.dogfightSystem.playerAirframe == TacticalJetAirframe.F117_NIGHTHAWK)
        val halfSpanM = if (isF117) 5.85f else 5.30f
        val clNow = airfoilClTotal.coerceIn(-1.2f, 1.85f)

        fun projectWing(lf: Float, lu: Float, lr: Float, out: FloatArray): Boolean {
            engine.projectWorldPoint(
                px + fx * lf + ux * lu + rx * lr,
                py + fy * lf + uy * lu + ry * lr,
                pz + fz * lf + uz * lu + rz * lr,
                w, h, out,
            )
            return out[3] > 3.2f && out[0] in -120f..(w + 120f) && out[1] in -120f..(h + 120f)
        }

        fillPaint.shader = null
        fillPaint.style = Paint.Style.FILL
        val mistBaseAlpha = (draggedFog01 * 112f).roundToInt().coerceIn(8, 126)
        val spanStations = floatArrayOf(0.28f, 0.56f, 0.84f, 0.98f)
        for (side in intArrayOf(-1, 1)) {
            for (stIdx in spanStations.indices) {
                val eta = spanStations[stIdx]
                val spanM = side * eta * halfSpanM
                val teFwd = if (isF117) (-4.15f + 0.75f * eta) else (-1.82f - 0.14f * eta)
                val dragLen = (1.55f + 3.5f * draggedFog01) * (1.0f - 0.16f * stIdx)
                val flutter = 0.16f * sin(engine.simTimeSec * 9.5f + stIdx * 1.7f + side)
                val downwashDrop = -0.18f - 0.36f * clNow.coerceAtLeast(0f)
                val okA = projectWing(teFwd + 0.35f, 0.06f, spanM - side * 0.52f, pA)
                val okB = projectWing(teFwd + 0.35f, 0.06f, spanM + side * 0.52f, pB)
                val okC = projectWing(teFwd - dragLen, downwashDrop + flutter, spanM + side * (0.92f + 0.38f * draggedFog01), pC)
                val okD = projectWing(teFwd - dragLen, downwashDrop - flutter * 0.5f, spanM - side * (0.68f + 0.25f * draggedFog01), pD)
                if (okA && okB && okC && okD) {
                    vaporPath.reset()
                    vaporPath.moveTo(pA[0], pA[1])
                    vaporPath.lineTo(pB[0], pB[1])
                    vaporPath.lineTo(pC[0], pC[1])
                    vaporPath.lineTo(pD[0], pD[1])
                    vaporPath.close()
                    val wispAlpha = (mistBaseAlpha * (0.90f - 0.16f * stIdx)).roundToInt().coerceIn(8, 132)
                    fillPaint.color = Color.argb(wispAlpha, 232, 245, 255)
                    canvas.drawPath(vaporPath, fillPaint)
                }
            }
        }
    }

    fun drawFluidStreamlinesAndWingtipVortices(
        canvas: Canvas,
        engine: SenviaFlightSimulatorEngine,
        w: Float,
        h: Float,
        d: Float,
        linePaint: Paint,
    ) {
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND

        // 1) Wingtip condensation vortex ribbons — strictly gated on user streamline toggles so turning Streamlines OFF hides 100%!
        val showCondensation = engine.showFluidStreamlines ||
            (engine.showAirfoilStreamlines && (engine.gLoadFactor > 1.85f || engine.inCloudImmersion01 > 0.32f))
        if (showCondensation && engine.ejectSystem.phase == PilotFlightPhase.IN_COCKPIT_JET && engine.cameraMode != FlightCameraMode.COCKPIT_HUD) {
            val vortAlpha = if (engine.showFluidStreamlines) 132 else ((engine.gLoadFactor - 1.65f) * 65f + engine.inCloudImmersion01 * 88f).toInt().coerceIn(20, 128)
            linePaint.color = Color.argb(vortAlpha, 198, 242, 255)
            linePaint.strokeWidth = 1.2f * d
            val halfSpan = if (engine.dogfightSystem.playerAirframe == TacticalJetAirframe.F117_NIGHTHAWK) 5.25f else 5.35f
            for (side in intArrayOf(-1, 1)) {
                val tipBaseX = engine.renderPosX - engine.renderFwdX * 1.5f + engine.renderRightX * (halfSpan * side)
                val tipBaseY = engine.renderPosY - engine.renderFwdY * 1.5f + engine.renderRightY * (halfSpan * side)
                val tipBaseZ = engine.renderPosZ - engine.renderFwdZ * 1.5f + engine.renderRightZ * (halfSpan * side)
                ribbonPath.reset()
                var started = false
                for (s in 0..5) {
                    val distBack = s * 1.35f
                    val swirlAng = engine.simTimeSec * 8.5f + s * 0.75f * side
                    val swirlR = 0.05f + s * 0.04f
                    val wx = tipBaseX - engine.renderFwdX * distBack + engine.renderRightX * cos(swirlAng) * swirlR
                    val wy = tipBaseY - engine.renderFwdY * distBack + engine.renderUpY * sin(swirlAng) * swirlR
                    val wz = tipBaseZ - engine.renderFwdZ * distBack + engine.renderRightZ * cos(swirlAng) * swirlR
                    engine.projectWorldPoint(wx, wy, wz, w, h, pA)
                    if (pA[3] > 7.5f && pA[0] in -40f..(w + 40f) && pA[1] in -40f..(h + 40f)) {
                        if (!started) {
                            ribbonPath.moveTo(pA[0], pA[1]); started = true
                        } else {
                            ribbonPath.lineTo(pA[0], pA[1])
                        }
                    } else {
                        break
                    }
                }
                if (started) canvas.drawPath(ribbonPath, linePaint)
            }
        }

        if (!engine.showFluidStreamlines) {
            linePaint.strokeCap = Paint.Cap.BUTT
            return
        }

        // 2) Compact, depth-gated 3D Local Fluid Wind Vectors (`depth in 26..280 m`, max screen length `26dp` -> ZERO sky streaks!)
        val maxVecPx = 26.0f * d
        for (iy in 2..6 step 2) {
            for (iz in 2..9 step 2) {
                for (ix in 2..9 step 2) {
                    val wx = gridOriginX + (ix + 0.5f) * CELL_XZ_M
                    val wy = gridOriginY + (iy + 0.5f) * CELL_Y_M
                    val wz = gridOriginZ + (iz + 0.5f) * CELL_XZ_M
                    engine.projectWorldPoint(wx, wy, wz, w, h, pA)
                    if (pA[3] < 26.0f || pA[3] > 280.0f) continue
                    if (pA[0] < 12f || pA[0] > w - 12f || pA[1] < 12f || pA[1] > h - 12f) continue

                    sampleFluidWindAt(wx, wy, wz, windSampleTmp)
                    engine.projectWorldPoint(
                        wx + windSampleTmp[0] * 0.85f,
                        wy + windSampleTmp[1] * 1.35f,
                        wz + windSampleTmp[2] * 0.85f,
                        w, h, pB,
                    )
                    if (pB[3] > 22.0f) {
                        var dx = pB[0] - pA[0]
                        var dy = pB[1] - pA[1]
                        val len = sqrt(dx * dx + dy * dy)
                        if (len < 1.5f) continue
                        if (len > maxVecPx) {
                            val s = maxVecPx / len
                            dx *= s; dy *= s
                        }
                        val updraft = windSampleTmp[1]
                        linePaint.color = if (updraft > 0.65f) {
                            0x88FACC15.toInt()
                        } else if (updraft < -0.55f) {
                            0x88818CF8.toInt()
                        } else {
                            0x7738F8FF.toInt()
                        }
                        linePaint.strokeWidth = 1.15f * d
                        canvas.drawLine(pA[0], pA[1], pA[0] + dx, pA[1] + dy, linePaint)
                    }
                }
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }
}

/**
 * Rocket Seat Ejection, Departing Unmanned 3D Ghost Jet & Steerable Ram-Air Parachute System (`FlightEjectParachuteSystem`):
 * Uses the EXACT SAME Twin-Thumb Cockpit Controls as the Jet:
 *   - Both thumbs UP -> Pull front risers -> Steep Speed Dive
 *   - Both thumbs DOWN -> Pull rear brake toggles -> High-Lift Slow Float & Soft Landing Flare
 *   - Thumbs move relative vertically -> Asymmetric toggle pull -> Banked Spiral Canopy Turn
 *   - Both thumbs shift Left/Right -> Harness weight-shift / Crabbing Slip Yaw across the 3D fluid wind!
 */
class FlightEjectParachuteSystem {

    var phase: PilotFlightPhase = PilotFlightPhase.IN_COCKPIT_JET
        private set
    var phaseElapsedSec: Float = 0.0f
        private set
    var canopyInflation01: Float = 0.0f
        private set
    var lastTouchdownVerticalMps: Float = 0.0f
        private set

    // Departing Unmanned 3D Ghost Aircraft State (flies away across the clouds after you eject!)
    var ghostJetActive: Boolean = false
        private set
    var ghostX: Float = 0f; private set
    var ghostY: Float = 700f; private set
    var ghostZ: Float = 0f; private set
    var ghostVx: Float = 0f; private set
    var ghostVy: Float = 0f; private set
    var ghostVz: Float = -80f; private set
    var ghostFwdX: Float = 0f; private set
    var ghostFwdY: Float = 0f; private set
    var ghostFwdZ: Float = -1f; private set
    var ghostRightX: Float = 1f; private set
    var ghostRightY: Float = 0f; private set
    var ghostRightZ: Float = 0f; private set
    var ghostUpX: Float = 0f; private set
    var ghostUpY: Float = 1f; private set
    var ghostUpZ: Float = 0f; private set

    // Parachute heading, pitch, and pendulum roll state
    var chuteHeadingRad: Float = 0.0f
        private set
    var chuteBankRad: Float = 0.0f
        private set
    var chutePitchRad: Float = -0.15f
        private set

    private val windTmp = FloatArray(3)
    private val canopyTopPts = FloatArray(16 * 4)
    private val canopyBotPts = FloatArray(16 * 4)
    private val p0 = FloatArray(4)
    private val p1 = FloatArray(4)
    private val p2 = FloatArray(4)

    fun resetToCockpit() {
        phase = PilotFlightPhase.IN_COCKPIT_JET
        phaseElapsedSec = 0f
        canopyInflation01 = 0f
        ghostJetActive = false
        chuteBankRad = 0f
        chutePitchRad = -0.12f
    }

    /**
     * Cycles Eject -> Deploy Chute Immediately (if freefalling) -> Re-Board Jet Cockpit!
     */
    fun triggerEjectOrReboard(engine: SenviaFlightSimulatorEngine) {
        when (phase) {
            PilotFlightPhase.IN_COCKPIT_JET -> {
                // 1) Snapshot current jet into Ghost Jet so you watch your aircraft fly off through the clouds!
                ghostJetActive = true
                ghostX = engine.posX; ghostY = engine.posY; ghostZ = engine.posZ
                ghostVx = engine.velX; ghostVy = engine.velY; ghostVz = engine.velZ
                ghostFwdX = engine.fwdX; ghostFwdY = engine.fwdY; ghostFwdZ = engine.fwdZ
                ghostRightX = engine.rightX; ghostRightY = engine.rightY; ghostRightZ = engine.rightZ
                ghostUpX = engine.upX; ghostUpY = engine.upY; ghostUpZ = engine.upZ

                // 2) Rocket ejection seat impulse (+21.5 m/s upward along aircraft dorsal Up axis!)
                chuteHeadingRad = atan2(engine.fwdX, -engine.fwdZ)
                chuteBankRad = 0f
                chutePitchRad = -0.10f
                engine.posX += engine.upX * 1.6f
                engine.posY += engine.upY * 1.6f
                engine.posZ += engine.upZ * 1.6f
                engine.velX = engine.velX * 0.72f + engine.upX * 21.5f
                engine.velY = engine.velY * 0.72f + engine.upY * 21.5f
                engine.velZ = engine.velZ * 0.72f + engine.upZ * 21.5f

                val agl = engine.posY - engine.terrainElevationAt(engine.posX, engine.posZ)
                phase = if (agl < 210.0f) PilotFlightPhase.PARACHUTE_CANOPY else PilotFlightPhase.EJECT_FREEFALL
                phaseElapsedSec = 0f
                canopyInflation01 = if (phase == PilotFlightPhase.PARACHUTE_CANOPY) 0.18f else 0f
            }
            PilotFlightPhase.EJECT_FREEFALL -> {
                phase = PilotFlightPhase.PARACHUTE_CANOPY
                phaseElapsedSec = 0f
                canopyInflation01 = 0.16f
            }
            PilotFlightPhase.PARACHUTE_CANOPY, PilotFlightPhase.LANDED_ON_GROUND -> {
                reboardJetInFlight(engine)
            }
        }
    }

    fun reboardJetInFlight(engine: SenviaFlightSimulatorEngine) {
        if (ghostJetActive && ghostY > engine.terrainElevationAt(ghostX, ghostZ) + 80.0f) {
            engine.posX = ghostX
            engine.posY = ghostY.coerceIn(450f, 4500f)
            engine.posZ = ghostZ
            engine.velX = ghostVx; engine.velY = ghostVy; engine.velZ = ghostVz
            engine.fwdX = ghostFwdX; engine.fwdY = ghostFwdY; engine.fwdZ = ghostFwdZ
            engine.rightX = ghostRightX; engine.rightY = ghostRightY; engine.rightZ = ghostRightZ
            engine.upX = ghostUpX; engine.upY = ghostUpY; engine.upZ = ghostUpZ
        } else {
            engine.posY = max(engine.posY + 420.0f, 920.0f)
            engine.velX = sin(chuteHeadingRad) * 82.0f
            engine.velY = 2.5f
            engine.velZ = -cos(chuteHeadingRad) * 82.0f
            engine.fwdX = sin(chuteHeadingRad); engine.fwdY = 0.03f; engine.fwdZ = -cos(chuteHeadingRad)
            engine.rightX = cos(chuteHeadingRad); engine.rightY = 0f; engine.rightZ = sin(chuteHeadingRad)
            engine.upX = 0f; engine.upY = 1f; engine.upZ = 0f
        }
        resetToCockpit()
    }

    /**
     * Steps the departing 3D Ghost Jet and the Ejected Pilot / Steerable Ram-Air Parafoil in the 3D fluid wind field!
     */
    fun stepEjectedPilotAndGhostJet(
        dt: Float,
        engine: SenviaFlightSimulatorEngine,
        fluid: FlightAtmosphericFluidSolver,
    ) {
        phaseElapsedSec += dt

        // 1) Advance departing unmanned Ghost Jet across the sky
        if (ghostJetActive) {
            ghostX += ghostVx * dt
            ghostY += ghostVy * dt
            ghostZ += ghostVz * dt
            // Gentle trimmed cruise climb so the jet stays majestically visible above terrain
            val minJetAlt = engine.terrainElevationAt(ghostX, ghostZ) + 140.0f
            if (ghostY < minJetAlt) {
                ghostY = minJetAlt
                if (ghostVy < 1.5f) ghostVy = 2.5f
            }
            ghostVy += (0.8f - ghostVy) * min(1f, 0.45f * dt)
        }

        val groundY = engine.terrainElevationAt(engine.posX, engine.posZ)
        if (phase == PilotFlightPhase.LANDED_ON_GROUND) {
            engine.posY = groundY + 1.85f
            engine.velX = 0f; engine.velY = 0f; engine.velZ = 0f
            canopyInflation01 = (canopyInflation01 - 0.65f * dt).coerceAtLeast(0.08f)
            syncBodyBasisToParachute(engine)
            return
        }

        // Sample 3D fluid wind & thermal updrafts at pilot's current coordinates!
        fluid.sampleFluidWindAt(engine.posX, engine.posY, engine.posZ, windTmp)
        val pilotMassKg = 96.0f
        val rho = fluid.effectiveFluidDensityKgM3.coerceIn(0.45f, 1.26f)

        if (phase == PilotFlightPhase.EJECT_FREEFALL) {
            // Automatic ripcord deployment after 0.80 s (or low-altitude reserve AAD at 175 m AGL!)
            if (phaseElapsedSec >= 0.80f || (engine.posY - groundY) < 175.0f) {
                phase = PilotFlightPhase.PARACHUTE_CANOPY
                phaseElapsedSec = 0f
                canopyInflation01 = 0.14f
            }
            // Freefall body aerodynamic drag resistance + twin-thumb skydiving body track steering!
            val rvx = engine.velX - windTmp[0]
            val rvy = engine.velY - windTmp[1]
            val rvz = engine.velZ - windTmp[2]
            val relSpd = sqrt(rvx * rvx + rvy * rvy + rvz * rvz).coerceAtLeast(1.0f)
            val bodyCdA = 0.68f // Skydiver spread-eagle drag area [m^2]
            val dragForce = 0.5f * rho * relSpd * relSpd * bodyCdA
            val ax = -(rvx / relSpd) * (dragForce / pilotMassKg)
            val ay = -(rvy / relSpd) * (dragForce / pilotMassKg) - SenviaFlightSimulatorEngine.GRAVITY_SI
            val az = -(rvz / relSpd) * (dragForce / pilotMassKg)

            engine.velX += ax * dt
            engine.velY += ay * dt
            engine.velZ += az * dt
            chuteHeadingRad += (engine.yokeRollInput * 1.2f + engine.rudderInput * 0.9f) * dt
        } else if (phase == PilotFlightPhase.PARACHUTE_CANOPY) {
            // Smooth dynamic-pressure ram-air canopy inflation (`0.14 -> 1.0` over ~1.1 s)
            canopyInflation01 = (canopyInflation01 + 0.88f * dt).coerceIn(0.10f, 1.0f)

            // Twin-Thumb Parafoil Control Mapping:
            // - pitchCmd < 0 (Both thumbs UP)   -> Front-riser speed dive (higher forward speed, faster sink)
            // - pitchCmd > 0 (Both thumbs DOWN) -> Rear-brake toggle flare/lift (high C_L + C_D, gentle float!)
            // - rollCmd (Relative thumb Y)      -> Asymmetric toggle pull -> banked spiral canopy turn!
            // - yawSlipCmd (Both thumbs L/R)    -> Harness weight-shift / flat crabbing yaw & lateral slip!
            val pitchCmd = engine.yokePitchInput.coerceIn(-1f, 1f)
            val rollCmd = engine.yokeRollInput.coerceIn(-1f, 1f)
            val yawSlipCmd = engine.rudderInput.coerceIn(-1f, 1f)

            val targetBank = (rollCmd * 0.68f).coerceIn(-0.72f, 0.72f)
            chuteBankRad += (targetBank - chuteBankRad) * min(1f, 4.8f * dt)
            val turnRate = (sin(chuteBankRad) * 1.28f) + (yawSlipCmd * 0.72f)
            chuteHeadingRad = GrovePiTessellationMath.wrapAngleSignedPi(chuteHeadingRad + turnRate * dt)

            val targetPitch = (-0.18f + pitchCmd * 0.24f).coerceIn(-0.46f, 0.14f)
            chutePitchRad += (targetPitch - chutePitchRad) * min(1f, 4.2f * dt)

            val fwdDirX = sin(chuteHeadingRad)
            val fwdDirZ = -cos(chuteHeadingRad)
            val rightDirX = cos(chuteHeadingRad)
            val rightDirZ = sin(chuteHeadingRad)

            // Target air-relative forward glide speed & vertical sink rate solved from parafoil polar + fluid resistance!
            val canopyAreaM2 = 0.9f + 28.6f * canopyInflation01
            val flareBrake01 = pitchCmd.coerceAtLeast(0f)
            val diveRiser01 = (-pitchCmd).coerceAtLeast(0f)

            val targetRelFwdSpd = (12.2f + diveRiser01 * 7.8f - flareBrake01 * 6.0f) * (0.4f + 0.6f * canopyInflation01)
            val targetRelLatSpd = yawSlipCmd * 4.6f * canopyInflation01

            // Vertical fluid resistance balance: 0.5 * rho * v_sink^2 * S * C_D_vert = m * g
            val cdVert = (1.32f + 0.62f * flareBrake01 - 0.36f * diveRiser01).coerceIn(0.75f, 2.10f)
            val eqSinkSpeed = sqrt((2.0f * pilotMassKg * SenviaFlightSimulatorEngine.GRAVITY_SI) / (rho * canopyAreaM2 * cdVert).coerceAtLeast(0.5f))
            // Banked spiral increases sink via 1/cos(bank); rear-toggle flare momentarily converts forward kinetic energy into upward lift!
            val bankSinkMult = 1.0f / cos(chuteBankRad).coerceAtLeast(0.62f)
            val targetRelVertVel = -(eqSinkSpeed * bankSinkMult).coerceIn(2.05f, 28.0f) + flareBrake01 * 1.15f

            val desVx = windTmp[0] + fwdDirX * targetRelFwdSpd + rightDirX * targetRelLatSpd
            val desVy = windTmp[1] + targetRelVertVel
            val desVz = windTmp[2] + fwdDirZ * targetRelFwdSpd + rightDirZ * targetRelLatSpd

            val fluidCoupling = (1.8f + 3.4f * canopyInflation01) * dt
            engine.velX += (desVx - engine.velX) * min(1f, fluidCoupling)
            engine.velY += (desVy - engine.velY) * min(1f, fluidCoupling)
            engine.velZ += (desVz - engine.velZ) * min(1f, fluidCoupling)
        }

        engine.posX += engine.velX * dt
        engine.posY += engine.velY * dt
        engine.posZ += engine.velZ * dt

        val newGroundY = engine.terrainElevationAt(engine.posX, engine.posZ)
        if (engine.posY <= newGroundY + 1.85f) {
            lastTouchdownVerticalMps = abs(engine.velY)
            engine.posY = newGroundY + 1.85f
            engine.velX = 0f; engine.velY = 0f; engine.velZ = 0f
            chuteBankRad = 0f
            phase = PilotFlightPhase.LANDED_ON_GROUND
        }

        syncBodyBasisToParachute(engine)
    }

    private fun syncBodyBasisToParachute(engine: SenviaFlightSimulatorEngine) {
        val ch = cos(chuteHeadingRad)
        val sh = sin(chuteHeadingRad)
        val cb = cos(chuteBankRad)
        val sb = sin(chuteBankRad)
        val cp = cos(chutePitchRad)
        val sp = sin(chutePitchRad)

        // Forward = heading + pitch
        engine.fwdX = sh * cp
        engine.fwdY = sp
        engine.fwdZ = -ch * cp

        // Right tilted by pendulum bank
        engine.rightX = ch * cb
        engine.rightY = -sb
        engine.rightZ = sh * cb

        // Up = Right x Fwd
        engine.upX = engine.rightY * engine.fwdZ - engine.rightZ * engine.fwdY
        engine.upY = engine.rightZ * engine.fwdX - engine.rightX * engine.fwdZ
        engine.upZ = engine.rightX * engine.fwdY - engine.rightY * engine.fwdX
    }

    /**
     * Renders the 3D Triangulated 7-Cell Arched Ram-Air Parafoil Canopy, 8 Kevlar Suspension Risers,
     * and Articulated 3D Skydiver Pilot (`Canvas.VertexMode.TRIANGLES`)!
     */
    fun drawParachuteAndPilot3D(
        canvas: Canvas,
        engine: SenviaFlightSimulatorEngine,
        w: Float,
        h: Float,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (phase == PilotFlightPhase.IN_COCKPIT_JET) return
        if (engine.cameraMode == FlightCameraMode.COCKPIT_HUD) {
            // In 1st-person helmet view under parachute, draw left & right overhead suspension risers framing the canopy!
            if (canopyInflation01 > 0.12f) {
                linePaint.style = Paint.Style.STROKE
                linePaint.color = 0xCCBAE6FD.toInt()
                linePaint.strokeWidth = 2.4f * d
                val pullL = (engine.yokeRollInput.coerceAtMost(0f) * -18f + engine.yokePitchInput.coerceAtLeast(0f) * 16f) * d
                val pullR = (engine.yokeRollInput.coerceAtLeast(0f) * 18f + engine.yokePitchInput.coerceAtLeast(0f) * 16f) * d
                canvas.drawLine(w * 0.22f, h * 0.85f, w * 0.16f, 0f + pullL, linePaint)
                canvas.drawLine(w * 0.78f, h * 0.85f, w * 0.84f, 0f + pullR, linePaint)
                // Brake toggle handles
                fillPaint.color = SenviaUiChrome.ACCENT_GOLD
                canvas.drawRoundRect(w * 0.17f, h * 0.34f + pullL, w * 0.23f, h * 0.38f + pullL, 4f * d, 4f * d, fillPaint)
                canvas.drawRoundRect(w * 0.77f, h * 0.34f + pullR, w * 0.83f, h * 0.38f + pullR, 4f * d, 4f * d, fillPaint)
            }
            return
        }

        val px = engine.renderPosX
        val py = engine.renderPosY
        val pz = engine.renderPosZ

        // 1) Project & draw articulated 3D Pilot in flight suit & helmet
        engine.projectWorldPoint(px, py + 0.55f, pz, w, h, p0) // Helmet
        engine.projectWorldPoint(px, py - 0.15f, pz, w, h, p1) // Harness hips
        engine.projectWorldPoint(px - engine.fwdX * 0.25f, py - 0.95f, pz - engine.fwdZ * 0.25f, w, h, p2) // Boots
        if (p0[3] <= 0f || p1[3] <= 0f) return
        val scPilot = (p0[2] * 0.08f).coerceIn(0.35f, 4.5f)

        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND
        // Torso & legs
        linePaint.color = 0xFF1E3A5F.toInt()
        linePaint.strokeWidth = max(2.2f, 5.2f * d * scPilot)
        canvas.drawLine(p0[0], p0[1] + 2f * d, p1[0], p1[1], linePaint)
        if (p2[3] > 0f) {
            linePaint.strokeWidth = max(1.6f, 3.4f * d * scPilot)
            canvas.drawLine(p1[0] - 2f * d * scPilot, p1[1], p2[0] - 2.5f * d * scPilot, p2[1], linePaint)
            canvas.drawLine(p1[0] + 2f * d * scPilot, p1[1], p2[0] + 2.5f * d * scPilot, p2[1], linePaint)
        }
        // Arms reaching up to parachute toggle risers!
        val shoulderY = 0.72f * p0[1] + 0.28f * p1[1]
        linePaint.color = 0xFF38BDF8.toInt()
        linePaint.strokeWidth = max(1.4f, 2.6f * d * scPilot)
        canvas.drawLine(p0[0] - 2f * d * scPilot, shoulderY, p0[0] - 7.5f * d * scPilot, p0[1] - 6f * d * scPilot, linePaint)
        canvas.drawLine(p0[0] + 2f * d * scPilot, shoulderY, p0[0] + 7.5f * d * scPilot, p0[1] - 6f * d * scPilot, linePaint)

        // Flight helmet & gold reflective visor
        fillPaint.shader = null
        fillPaint.color = 0xFFF8FAFC.toInt()
        val helmR = max(2.4f, 3.8f * d * scPilot)
        canvas.drawCircle(p0[0], p0[1], helmR, fillPaint)
        fillPaint.color = SenviaUiChrome.ACCENT_GOLD
        canvas.drawCircle(p0[0], p0[1] - helmR * 0.1f, helmR * 0.58f, fillPaint)

        // 2) Draw 3D Triangulated 7-Cell Curved Ram-Air Parafoil Canopy & 8 Suspension Risers!
        if (canopyInflation01 <= 0.05f) {
            linePaint.strokeCap = Paint.Cap.BUTT
            return
        }

        val inf = canopyInflation01.coerceIn(0.08f, 1.0f)
        val halfSpanM = 4.65f * inf
        val chordM = 1.95f * inf
        val riserLenM = 5.4f * (0.45f + 0.55f * inf)
        val nRibs = 8 // 7 ram-air cells across 8 rib stations!

        var allProjected = true
        for (r in 0 until nRibs) {
            val u = (r.toFloat() / (nRibs - 1).toFloat()) * 2.0f - 1.0f // -1 .. +1
            val archDropM = 0.88f * u * u * inf
            val spanOff = u * halfSpanM
            val canopyCenterX = px + engine.upX * (riserLenM - archDropM) + engine.rightX * spanOff
            val canopyCenterY = py + engine.upY * (riserLenM - archDropM) + engine.rightY * spanOff
            val canopyCenterZ = pz + engine.upZ * (riserLenM - archDropM) + engine.rightZ * spanOff

            // Leading edge & trailing edge of rib r
            val leadX = canopyCenterX + engine.fwdX * (chordM * 0.52f)
            val leadY = canopyCenterY + engine.fwdY * (chordM * 0.52f)
            val leadZ = canopyCenterZ + engine.fwdZ * (chordM * 0.52f)

            val trailFlapDrop = (engine.yokePitchInput.coerceAtLeast(0f) * 0.28f + (if (u < 0f) -engine.yokeRollInput.coerceAtMost(0f) else engine.yokeRollInput.coerceAtLeast(0f)) * 0.24f) * abs(u)
            val trailX = canopyCenterX - engine.fwdX * (chordM * 0.48f) - engine.upX * trailFlapDrop
            val trailY = canopyCenterY - engine.fwdY * (chordM * 0.48f) - engine.upY * trailFlapDrop
            val trailZ = canopyCenterZ - engine.fwdZ * (chordM * 0.48f) - engine.upZ * trailFlapDrop

            engine.projectWorldPoint(leadX, leadY, leadZ, w, h, p1)
            engine.projectWorldPoint(trailX, trailY, trailZ, w, h, p2)
            if (p1[3] <= 0f || p2[3] <= 0f) {
                allProjected = false
                break
            }
            canopyTopPts[r * 4] = p1[0]; canopyTopPts[r * 4 + 1] = p1[1]
            canopyBotPts[r * 4] = p2[0]; canopyBotPts[r * 4 + 1] = p2[1]
        }

        if (allProjected) {
            // Tensioned Kevlar suspension lines from pilot harness up to leading & trailing rib stations
            linePaint.color = 0xAAcbd5e1.toInt()
            linePaint.strokeWidth = max(0.75f, 1.0f * d)
            val hLx = p0[0] - 3f * d * scPilot
            val hRx = p0[0] + 3f * d * scPilot
            val hY = p0[1] + 1f * d * scPilot
            for (r in 0 until nRibs) {
                val anchorX = if (r < nRibs / 2) hLx else hRx
                canvas.drawLine(anchorX, hY, canopyTopPts[r * 4], canopyTopPts[r * 4 + 1], linePaint)
                if (r == 0 || r == nRibs - 1 || r == 3 || r == 4) {
                    canvas.drawLine(anchorX, hY, canopyBotPts[r * 4], canopyBotPts[r * 4 + 1], linePaint)
                }
            }

            // 7-Cell Triangulated Parafoil Wing (`Canvas.VertexMode.TRIANGLES`) in High-Visibility Cyber-Cyan / Gold / Crimson stripes!
            val sunBright = (0.58f + 0.48f * engine.sunDirY.coerceAtLeast(0f) + engine.starVisibility01 * 0.20f).coerceIn(0.42f, 1.15f)
            GrovePiTessellationMath.beginTriangleBatch()
            for (cell in 0 until nRibs - 1) {
                val stripeBase = when (cell) {
                    0, 6 -> 0xFFEF4444.toInt() // Wingtip rescue crimson
                    1, 5 -> 0xFFFACC15.toInt() // High-vis aviation gold
                    else -> 0xFF0EA5E9.toInt() // Center Senvia sky-cyan
                }
                val litLead = GrovePiTessellationMath.scaleColorRgb(stripeBase, sunBright, 244)
                val litTrail = GrovePiTessellationMath.scaleColorRgb(stripeBase, sunBright * 0.82f, 244)
                GrovePiTessellationMath.pushTriangulatedQuad(
                    canopyTopPts[cell * 4], canopyTopPts[cell * 4 + 1], litLead,
                    canopyTopPts[(cell + 1) * 4], canopyTopPts[(cell + 1) * 4 + 1], litLead,
                    canopyBotPts[(cell + 1) * 4], canopyBotPts[(cell + 1) * 4 + 1], litTrail,
                    canopyBotPts[cell * 4], canopyBotPts[cell * 4 + 1], litTrail,
                )
            }
            GrovePiTessellationMath.flushTriangleBatch(
                canvas,
                fillPaint,
                true,
                0x88FFFFFF.toInt(),
                0.8f * d,
                linePaint,
            )
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }
}
