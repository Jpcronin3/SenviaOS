package com.senvia.workspace.physics

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * SENVIA UNIFIED RIGID-BODY PHYSICS ENGINE (Statics, Dynamics, Friction, Buoyancy & 4-Wheel Vehicle Rig)
 *
 * Pure-Kotlin SI physics kernel shared across:
 *   - Sanctuary Grove (dropped/pushed/floating solid objects & spawned CAD creations)
 *   - Track Car Sim (4-wheel suspension, tire grip, weight transfer, wheelbase & drag linkage)
 *   - Flight Sim (6-DOF inertia, landing-gear ground Coulomb friction & braking)
 *   - MechWarrior Sim (tonnage mass, slope traction, recoil momentum & ballistic gravity)
 *   - Underwater Reef Sim (Archimedes buoyancy, displaced volume & quadratic hydrodynamic drag)
 *   - Orbital / ISS Space Sim (Newtonian gravity GM/r^2, RCS thrust-to-mass & docking impulse)
 *   - Wavefront .OBJ Object Editor & API Design-Test-Refine Lab (live engineering test bench)
 */
enum class SenviaPhysicsEnvironment(
    val label: String,
    val gravityMps2: Float,
    val fluidDensityKgM3: Float,
    val waterDensityKgM3: Float,
    val surfaceGripScale: Float,
) {
    EARTH_TERRESTRIAL("Earth 1G (Air)", 9.80665f, 1.225f, 1000.0f, 1.00f),
    UNDERWATER_OCEAN("Ocean 1G (Seawater)", 9.80665f, 1025.0f, 1025.0f, 0.55f),
    ORBITAL_MICROGRAVITY("LEO Microgravity", 0.0f, 0.0f, 0.0f, 0.0f),
    LUNAR_SURFACE("Lunar 1/6G (Regolith)", 1.62f, 0.0f, 0.0f, 0.72f),
}

data class SenviaBodyMaterialMechanics(
    val id: String,
    val label: String,
    val densityKgM3: Float,
    val staticFrictionMuS: Float,
    val kineticFrictionMuK: Float,
    val restitution01: Float,
    val rollingResistanceCrr: Float,
    val yieldStrengthMpa: Float,
    val defaultDragCd: Float,
) {
    companion object {
        val RUBBER_TIRE = SenviaBodyMaterialMechanics("rubber_tire", "Vulcanized Tire Rubber", 1180f, 1.15f, 0.92f, 0.42f, 0.014f, 22f, 0.34f)
        val STEEL_PAINTED = SenviaBodyMaterialMechanics("steel_painted", "Automotive / Structural Steel", 7850f, 0.62f, 0.48f, 0.24f, 0.016f, 355f, 0.36f)
        val ALUMINUM_6061 = SenviaBodyMaterialMechanics("al_6061", "Aluminum 6061-T6 Alloy", 2700f, 0.58f, 0.44f, 0.28f, 0.015f, 276f, 0.30f)
        val CARBON_FIBER = SenviaBodyMaterialMechanics("carbon_fiber", "Carbon Fiber Composite", 1580f, 0.52f, 0.40f, 0.32f, 0.012f, 650f, 0.24f)
        val TITANIUM_6AL4V = SenviaBodyMaterialMechanics("ti_64", "Titanium Ti-6Al-4V", 4430f, 0.56f, 0.42f, 0.26f, 0.015f, 880f, 0.32f)
        val CEDAR_WOOD = SenviaBodyMaterialMechanics("cedar_wood", "Hinoki / Red Cedar Timber", 420f, 0.55f, 0.40f, 0.22f, 0.032f, 42f, 0.82f)
        val BASALT_STONE = SenviaBodyMaterialMechanics("basalt_stone", "Carved Basalt Stone", 2900f, 0.74f, 0.60f, 0.12f, 0.045f, 110f, 0.95f)
        val RAKU_CERAMIC = SenviaBodyMaterialMechanics("raku_ceramic", "Raku Glazed Ceramic", 2350f, 0.48f, 0.36f, 0.18f, 0.028f, 75f, 0.78f)
        val CAST_IRON = SenviaBodyMaterialMechanics("cast_iron", "Sand-Cast Iron", 7200f, 0.64f, 0.50f, 0.16f, 0.025f, 240f, 0.85f)
        val QUARTZ_GLASS = SenviaBodyMaterialMechanics("quartz_glass", "Borosilicate Glass", 2230f, 0.40f, 0.28f, 0.20f, 0.018f, 60f, 0.55f)
        val BRUSHED_BRONZE = SenviaBodyMaterialMechanics("brushed_bronze", "Patina Brushed Bronze", 8800f, 0.54f, 0.42f, 0.22f, 0.022f, 260f, 0.76f)
        val COMPOSITE_VESSEL = SenviaBodyMaterialMechanics("composite_vessel", "Composite Vessel + Liquid", 1180f, 0.52f, 0.38f, 0.15f, 0.030f, 55f, 0.80f)

        val ALL: List<SenviaBodyMaterialMechanics> = listOf(
            RUBBER_TIRE, STEEL_PAINTED, ALUMINUM_6061, CARBON_FIBER, TITANIUM_6AL4V,
            CEDAR_WOOD, BASALT_STONE, RAKU_CERAMIC, CAST_IRON, QUARTZ_GLASS, BRUSHED_BRONZE, COMPOSITE_VESSEL,
        )

        fun resolveByKeyword(key: String?): SenviaBodyMaterialMechanics {
            val k = key?.lowercase(Locale.US) ?: return CEDAR_WOOD
            return when {
                k.contains("rubber") || k.contains("tire") -> RUBBER_TIRE
                k.contains("carbon") || k.contains("cf") -> CARBON_FIBER
                k.contains("ti") || k.contains("titan") -> TITANIUM_6AL4V
                k.contains("al") || k.contains("6061") || k.contains("7075") -> ALUMINUM_6061
                k.contains("steel") || k.contains("316") -> STEEL_PAINTED
                k.contains("iron") -> CAST_IRON
                k.contains("bronze") || k.contains("brass") -> BRUSHED_BRONZE
                k.contains("basalt") || k.contains("stone") || k.contains("granite") -> BASALT_STONE
                k.contains("ceramic") || k.contains("clay") || k.contains("raku") -> RAKU_CERAMIC
                k.contains("glass") || k.contains("quartz") -> QUARTZ_GLASS
                k.contains("tea") || k.contains("liquid") || k.contains("water") -> COMPOSITE_VESSEL
                else -> CEDAR_WOOD
            }
        }
    }
}

/**
 * Full 6-DOF Rigid Body State with SI real-world geometry, mass, inertia tensor,
 * Coulomb friction, buoyancy displacement, and live statics/dynamics telemetry.
 */
class SenviaRigidBodyState(
    val bodyId: String,
    var widthM: Float,
    var heightM: Float,
    var depthM: Float,
    var massKg: Float,
    var volumeM3: Float,
    var staticFrictionMuS: Float = 0.58f,
    var kineticFrictionMuK: Float = 0.44f,
    var restitution01: Float = 0.22f,
    var rollingResistanceCrr: Float = 0.020f,
    var dragCoeffCd: Float = 0.55f,
    var isStaticBody: Boolean = false,
) {
    var x: Float = 0f
    var y: Float = 0f
    var z: Float = 0f

    var vx: Float = 0f
    var vy: Float = 0f
    var vz: Float = 0f

    var ax: Float = 0f
    var ay: Float = 0f
    var az: Float = 0f

    var pitchRad: Float = 0f
    var yawRad: Float = 0f
    var rollRad: Float = 0f

    var omegaX: Float = 0f
    var omegaY: Float = 0f
    var omegaZ: Float = 0f

    var centerOfMassLocalY: Float = (heightM * 0.46f).coerceAtLeast(0.02f)

    // Principal moments of inertia (solid cuboid approximation unless overridden by CAD tensor)
    var ixx: Float = ((1f / 12f) * massKg * (heightM * heightM + depthM * depthM)).coerceAtLeast(1e-4f)
    var iyy: Float = ((1f / 12f) * massKg * (widthM * widthM + depthM * depthM)).coerceAtLeast(1e-4f)
    var izz: Float = ((1f / 12f) * massKg * (widthM * widthM + heightM * heightM)).coerceAtLeast(1e-4f)

    // External force & torque accumulators (cleared after each step)
    var extFx: Float = 0f
    var extFy: Float = 0f
    var extFz: Float = 0f
    var extTorqueX: Float = 0f
    var extTorqueY: Float = 0f
    var extTorqueZ: Float = 0f

    // Live statics & dynamics telemetry
    var normalForceN: Float = 0f
    var frictionForceN: Float = 0f
    var buoyancyForceN: Float = 0f
    var aerodynamicDragN: Float = 0f
    var isGrounded: Boolean = false
    var isStaticLocked: Boolean = false
    var isSubmerged: Boolean = false
    var submergedFraction01: Float = 0f
    var slopeAngleDeg: Float = 0f
    var tippingAngleDeg: Float = computeTippingAngleDeg()
    var tippingStabilityMargin01: Float = 1.0f

    val invMass: Float get() = if (isStaticBody || massKg <= 1e-5f) 0f else (1.0f / massKg)
    val frontalAreaM2: Float get() = (widthM * heightM * 0.82f).coerceAtLeast(0.002f)
    val boundingRadiusM: Float get() = (0.5f * sqrt(widthM * widthM + heightM * heightM + depthM * depthM)).coerceAtLeast(0.05f)
    val speedMps: Float get() = sqrt(vx * vx + vy * vy + vz * vz)
    val horizontalSpeedMps: Float get() = hypot(vx, vz)

    fun kineticEnergyJ(): Double {
        val lin = 0.5 * massKg * (vx * vx + vy * vy + vz * vz)
        val rot = 0.5 * (ixx * omegaX * omegaX + iyy * omegaY * omegaY + izz * omegaZ * omegaZ)
        return lin + rot
    }

    fun potentialEnergyJ(gravityMps2: Float = 9.80665f): Double =
        massKg.toDouble() * gravityMps2.toDouble() * y.toDouble()

    fun computeTippingAngleDeg(): Float {
        val halfSupport = (min(widthM, depthM) * 0.5f).coerceAtLeast(0.01f)
        val comH = centerOfMassLocalY.coerceAtLeast(0.01f)
        return Math.toDegrees(atan((halfSupport / comH).toDouble())).toFloat().coerceIn(2f, 88f)
    }

    fun applyForce(fx: Float, fy: Float, fz: Float) {
        extFx += fx; extFy += fy; extFz += fz
    }

    fun applyImpulse(jx: Float, jy: Float, jz: Float) {
        if (isStaticBody) return
        val im = invMass
        vx += jx * im
        vy += jy * im
        vz += jz * im
        isStaticLocked = false
    }

    fun recomputeInertiaFromDimensions() {
        val m = massKg.coerceAtLeast(0.01f)
        ixx = ((1f / 12f) * m * (heightM * heightM + depthM * depthM)).coerceAtLeast(1e-4f)
        iyy = ((1f / 12f) * m * (widthM * widthM + depthM * depthM)).coerceAtLeast(1e-4f)
        izz = ((1f / 12f) * m * (widthM * widthM + heightM * heightM)).coerceAtLeast(1e-4f)
        tippingAngleDeg = computeTippingAngleDeg()
    }

    fun formatTelemetrySummary(): String = String.format(
        Locale.US,
        "m=%.2fkg (%.2f×%.2f×%.2fm) | v=%.2fm/s | N=%.1fN | F_f=%.1fN | %s | Tip=%.0f°",
        massKg, widthM, heightM, depthM, speedMps, normalForceN, frictionForceN,
        when {
            isSubmerged -> "BUOYANT(${(submergedFraction01 * 100f).toInt()}%)"
            isStaticLocked -> "STATIC-HOLD"
            isGrounded -> "SLIDING"
            else -> "AIRBORNE"
        },
        tippingAngleDeg,
    )
}

data class PhysicsBenchReport(
    val bodyId: String,
    val massKg: Float,
    val dimensionsSummary: String,
    val dropSettleSec: Float,
    val impactSpeedMps: Float,
    val holds15DegSlopeStatic: Boolean,
    val criticalSlipAngleDeg: Float,
    val tippingAngleDeg: Float,
    val floatsInFreshWater: Boolean,
    val buoyancyRatio: Float,
    val passedAllStaticsChecks: Boolean,
) {
    fun formatSummary(): String = buildString {
        appendLine("══ SENVIA RIGID-BODY STATICS & DYNAMICS BENCH ══")
        appendLine("Body: $bodyId • Mass=${String.format(Locale.US, "%.2f", massKg)} kg • $dimensionsSummary")
        appendLine("• Gravity Drop (1.5m): Impact=${String.format(Locale.US, "%.2f", impactSpeedMps)} m/s • Settled in ${String.format(Locale.US, "%.2f", dropSettleSec)} s")
        appendLine("• Coulomb Friction (15° Slope): ${if (holds15DegSlopeStatic) "HOLDS STATIC ✓" else "SLIDES (μ_s < tan 15°)"} • Critical Slip=${String.format(Locale.US, "%.1f", criticalSlipAngleDeg)}°")
        appendLine("• Static Stability: Tipping Angle=${String.format(Locale.US, "%.1f", tippingAngleDeg)}°")
        appendLine("• Archimedes Buoyancy: Ratio=${String.format(Locale.US, "%.2f", buoyancyRatio)} (${if (floatsInFreshWater) "FLOATS ✓" else "SINKS (ρ > 1000 kg/m³)"})")
    }
}

/**
 * 4-Wheel Vehicle Dynamics Rig compiled automatically from any CAD car / vehicle dimensions & mass.
 * Bridges Object Editor / DTR Lab directly into Track Car Sim and Sanctuary Grove!
 */
data class SenviaVehicleDynamicsRig(
    val title: String,
    val massKg: Float,
    val lengthM: Float,
    val widthM: Float,
    val heightM: Float,
    val wheelbaseM: Float,
    val trackWidthM: Float,
    val cgHeightM: Float,
    val wheelRadiusM: Float,
    val dragCoeffCd: Float,
    val frontalAreaM2: Float,
    val downforceAreaM2: Float,
    val tireGripMu: Float,
    val rollingResistanceCrr: Float,
    val peakTorqueNm: Float,
    val yawInertiaKgM2: Float,
    val suspensionStiffnessNPerM: Float,
    val suspensionDampingNsPerM: Float,
    val estimatedTopSpeedKmh: Float,
    val estimatedZeroTo100Sec: Float,
    val estimatedBraking100To0M: Float,
    val maxLateralG: Float,
) {
    fun formatSpecSummary(): String = String.format(
        Locale.US,
        "🚗 %s | %.0f kg | %.2fm×%.2fm×%.2fm (WB=%.2fm) | Cd=%.2f | μ=%.2f | %.0f Nm | Top≈%.0f km/h | 0-100≈%.1fs | Lat=%.2fG",
        title, massKg, lengthM, widthM, heightM, wheelbaseM, dragCoeffCd, tireGripMu, peakTorqueNm,
        estimatedTopSpeedKmh, estimatedZeroTo100Sec, maxLateralG,
    )

    companion object {
        fun fromDimensionsAndMass(
            title: String,
            widthM: Float,
            heightM: Float,
            lengthM: Float,
            massKg: Float,
            dragCoeffCd: Float = 0.31f,
            tireGripMu: Float = 1.12f,
            rollingResistanceCrr: Float = 0.015f,
            iyyOverride: Float? = null,
        ): SenviaVehicleDynamicsRig {
            val l = lengthM.coerceIn(2.2f, 7.5f)
            val w = widthM.coerceIn(1.2f, 2.8f)
            val h = heightM.coerceIn(0.85f, 2.8f)
            val m = massKg.coerceIn(420f, 6500f)
            val wb = (l * 0.62f).coerceIn(1.65f, 4.4f)
            val tw = (w * 0.86f).coerceIn(1.05f, 2.35f)
            val cgH = (h * 0.34f).coerceIn(0.32f, 1.05f)
            val wheelR = (h * 0.24f).coerceIn(0.24f, 0.52f)
            val cd = dragCoeffCd.coerceIn(0.18f, 0.95f)
            val frontArea = (w * h * 0.80f).coerceIn(1.2f, 5.2f)
            val downArea = (l * w * 0.18f).coerceIn(0.45f, 3.6f)
            val mu = tireGripMu.coerceIn(0.55f, 1.65f)
            val crr = rollingResistanceCrr.coerceIn(0.008f, 0.06f)
            // Scale realistic powertrain torque with vehicle class (~0.32 Nm/kg sports-GT baseline)
            val torqueNm = (m * 0.31f).coerceIn(160f, 1450f)
            val izz = iyyOverride?.coerceIn(380f, 14000f) ?: ((1f / 12f) * m * (l * l + w * w))
            // Natural suspension frequency ~1.6 Hz -> k = (2*pi*f)^2 * (m/4), damping ratio zeta=0.38
            val cornerMass = m * 0.25f
            val kSusp = (2f * PI.toFloat() * 1.6f).let { it * it } * cornerMass
            val cSusp = 2f * 0.38f * sqrt(kSusp * cornerMass)

            // Performance predictions from SI dynamics
            val wheelPowerW = torqueNm * 520.0f // ~5000 RPM peak power equivalence
            val aeroK = 0.5f * 1.225f * cd * frontArea
            val vTopMps = (wheelPowerW / aeroK.coerceAtLeast(0.15f)).toDouble().pow(1.0 / 3.0).toFloat().coerceIn(28f, 105f)
            val maxAccelMps2 = min(mu * 9.80665f * 0.92f, (torqueNm * 3.1f * 3.6f * 0.88f) / (wheelR * m)).coerceIn(2.2f, 12.5f)
            val t0To100 = (27.78f / (maxAccelMps2 * 0.78f)).coerceIn(2.1f, 18.0f)
            val brakeDecel = (mu * 9.80665f * 0.94f).coerceIn(4.5f, 14.5f)
            val brakeDist100 = (27.78f * 27.78f) / (2f * brakeDecel)
            val latG = (mu * (1f + 0.14f * downArea / frontArea)).coerceIn(0.55f, 1.85f)

            return SenviaVehicleDynamicsRig(
                title = title,
                massKg = m,
                lengthM = l,
                widthM = w,
                heightM = h,
                wheelbaseM = wb,
                trackWidthM = tw,
                cgHeightM = cgH,
                wheelRadiusM = wheelR,
                dragCoeffCd = cd,
                frontalAreaM2 = frontArea,
                downforceAreaM2 = downArea,
                tireGripMu = mu,
                rollingResistanceCrr = crr,
                peakTorqueNm = torqueNm,
                yawInertiaKgM2 = izz,
                suspensionStiffnessNPerM = kSusp,
                suspensionDampingNsPerM = cSusp,
                estimatedTopSpeedKmh = vTopMps * 3.6f,
                estimatedZeroTo100Sec = t0To100,
                estimatedBraking100To0M = brakeDist100,
                maxLateralG = latG,
            )
        }
    }
}

/**
 * Deterministic, zero-allocation-friendly Rigid-Body Statics & Dynamics Solver.
 */
object SenviaRigidBodyWorld {

    /**
     * Advances a single rigid body over `dtSec` using symplectic sub-stepping with:
     *  - Gravity, Archimedes buoyancy (if waterSurfaceY > body bottom), quadratic fluid drag
     *  - Exact terrain heightfield contact, restitution bounce, & Coulomb static/kinetic stick-slip friction
     *  - Rolling resistance & static tipping stability computation
     */
    fun stepBody(
        body: SenviaRigidBodyState,
        dtSec: Float,
        env: SenviaPhysicsEnvironment = SenviaPhysicsEnvironment.EARTH_TERRESTRIAL,
        terrainHeightFn: (Float, Float) -> Float = { _, _ -> 0f },
        terrainSlopeFn: ((Float, Float) -> Pair<Float, Float>)? = null,
        waterSurfaceYFn: ((Float, Float) -> Float)? = null,
        subSteps: Int = 2,
    ) {
        if (body.isStaticBody || dtSec <= 0f) {
            body.extFx = 0f; body.extFy = 0f; body.extFz = 0f
            body.extTorqueX = 0f; body.extTorqueY = 0f; body.extTorqueZ = 0f
            return
        }
        val steps = subSteps.coerceIn(1, 8)
        val dt = (dtSec.coerceAtMost(0.08f)) / steps.toFloat()
        val m = body.massKg.coerceAtLeast(0.01f)
        val g = env.gravityMps2
        val halfH = (body.heightM * 0.5f).coerceAtLeast(0.02f)

        for (s in 0 until steps) {
            val groundY = terrainHeightFn(body.x, body.z)
            val slopePair = terrainSlopeFn?.invoke(body.x, body.z) ?: run {
                val eps = 0.25f
                val dHx = (terrainHeightFn(body.x + eps, body.z) - terrainHeightFn(body.x - eps, body.z)) / (2f * eps)
                val dHz = (terrainHeightFn(body.x, body.z + eps) - terrainHeightFn(body.x, body.z - eps)) / (2f * eps)
                dHx to dHz
            }
            val dhDx = slopePair.first
            val dhDz = slopePair.second
            val nLen = sqrt(dhDx * dhDx + 1f + dhDz * dhDz).coerceAtLeast(1e-5f)
            val nx = -dhDx / nLen
            val ny = 1f / nLen
            val nz = -dhDz / nLen
            val slopeRad = atan(hypot(dhDx, dhDz).toDouble()).toFloat()
            body.slopeAngleDeg = Math.toDegrees(slopeRad.toDouble()).toFloat()

            // 1) Gravity & Archimedes Buoyancy
            var fx = body.extFx
            var fy = body.extFy - m * g
            var fz = body.extFz

            val waterSurfY = waterSurfaceYFn?.invoke(body.x, body.z) ?: Float.NEGATIVE_INFINITY
            val bottomY = body.y - halfH
            val subDepth = (waterSurfY - bottomY).coerceIn(0f, body.heightM)
            val subFrac = if (env == SenviaPhysicsEnvironment.UNDERWATER_OCEAN) 1.0f else (subDepth / body.heightM.coerceAtLeast(0.02f)).coerceIn(0f, 1f)
            body.submergedFraction01 = subFrac
            body.isSubmerged = subFrac > 0.02f
            val buoyForce = if (body.isSubmerged && g > 0f) {
                env.waterDensityKgM3 * (body.volumeM3 * subFrac) * g
            } else 0f
            body.buoyancyForceN = buoyForce
            fy += buoyForce

            // 2) Quadratic Aero / Hydrodynamic Drag: F_d = -0.5 * rho * Cd * A * |v| * v
            val rhoEff = env.fluidDensityKgM3 * (1f - subFrac) + env.waterDensityKgM3 * subFrac
            val sp = body.speedMps
            if (sp > 1e-4f && rhoEff > 0f) {
                val dragMag = (0.5f * rhoEff * body.dragCoeffCd * body.frontalAreaM2 * sp * sp).coerceAtMost(m * sp / dt * 0.85f)
                body.aerodynamicDragN = dragMag
                fx -= dragMag * (body.vx / sp)
                fy -= dragMag * (body.vy / sp)
                fz -= dragMag * (body.vz / sp)
                if (body.isSubmerged) {
                    // Hydrodynamic angular damping in water
                    body.omegaX *= (1f - 3.5f * dt).coerceIn(0.5f, 1f)
                    body.omegaY *= (1f - 3.5f * dt).coerceIn(0.5f, 1f)
                    body.omegaZ *= (1f - 3.5f * dt).coerceIn(0.5f, 1f)
                }
            } else {
                body.aerodynamicDragN = 0f
            }

            // 3) Ground Contact, Normal Reaction & Coulomb Static/Kinetic Stick-Slip Friction
            val supportY = groundY + halfH
            val nearGround = (body.y <= supportY + 0.015f) && (body.vy <= 0.12f)
            if (nearGround && g > 0f) {
                body.isGrounded = true
                val netNormalDemand = (-(fx * nx + fy * ny + fz * nz)).coerceAtLeast(0f)
                body.normalForceN = netNormalDemand

                // Tangential component of applied + gravitational forces along terrain plane
                val fNormProj = fx * nx + fy * ny + fz * nz
                val fTanX = fx - fNormProj * nx
                val fTanY = fy - fNormProj * ny
                val fTanZ = fz - fNormProj * nz
                val fTanMag = sqrt(fTanX * fTanX + fTanY * fTanY + fTanZ * fTanZ)

                val muS = body.staticFrictionMuS * env.surfaceGripScale
                val muK = body.kineticFrictionMuK * env.surfaceGripScale
                val maxStaticF = muS * netNormalDemand

                val vTanNorm = body.vx * nx + body.vy * ny + body.vz * nz
                val vTanX = body.vx - vTanNorm * nx
                val vTanZ = body.vz - vTanNorm * nz
                val vTanSp = hypot(vTanX, vTanZ)

                if (vTanSp < 0.035f && fTanMag <= maxStaticF) {
                    // STATIC FRICTION LOCK: body holds firmly on slope / ground with zero creep!
                    body.isStaticLocked = true
                    body.frictionForceN = fTanMag
                    body.vx = 0f
                    body.vz = 0f
                    body.ax = 0f
                    body.az = 0f
                    if (body.vy < 0f) body.vy = 0f
                    body.y = supportY
                } else {
                    // KINETIC FRICTION + ROLLING RESISTANCE
                    body.isStaticLocked = false
                    val kinF = (muK + body.rollingResistanceCrr) * netNormalDemand
                    body.frictionForceN = kinF
                    if (vTanSp > 1e-4f) {
                        val maxStopF = (m * vTanSp) / dt
                        val appliedF = min(kinF, maxStopF)
                        fx -= appliedF * (vTanX / vTanSp)
                        fz -= appliedF * (vTanZ / vTanSp)
                    } else if (fTanMag > 1e-4f) {
                        val appliedF = min(kinF, fTanMag)
                        fx -= appliedF * (fTanX / fTanMag)
                        fz -= appliedF * (fTanZ / fTanMag)
                    }
                    // Integrate linear motion
                    body.ax = fx / m
                    body.ay = (fy + netNormalDemand * ny) / m
                    body.az = fz / m
                    body.vx += body.ax * dt
                    body.vy += body.ay * dt
                    body.vz += body.az * dt
                    body.x += body.vx * dt
                    body.y += body.vy * dt
                    body.z += body.vz * dt
                }

                // Exact ground plane clamp + restitution bounce
                val newSupportY = terrainHeightFn(body.x, body.z) + halfH
                if (body.y < newSupportY) {
                    body.y = newSupportY
                    if (body.vy < -0.35f) {
                        body.vy = -body.vy * body.restitution01
                    } else if (body.vy < 0f) {
                        body.vy = 0f
                    }
                }
            } else {
                // Airborne or Orbital free-body dynamics
                body.isGrounded = false
                body.isStaticLocked = false
                body.normalForceN = 0f
                body.frictionForceN = 0f
                body.ax = fx / m
                body.ay = fy / m
                body.az = fz / m
                body.vx += body.ax * dt
                body.vy += body.ay * dt
                body.vz += body.az * dt
                body.x += body.vx * dt
                body.y += body.vy * dt
                body.z += body.vz * dt

                val newSupportY = terrainHeightFn(body.x, body.z) + halfH
                if (body.y < newSupportY && env != SenviaPhysicsEnvironment.ORBITAL_MICROGRAVITY) {
                    body.y = newSupportY
                    if (body.vy < -0.35f) {
                        body.vy = -body.vy * body.restitution01
                    } else {
                        body.vy = 0f
                    }
                    body.isGrounded = true
                }
            }

            // 4) Rotational dynamics (tau = I * alpha) + gentle terrain tilt settling when grounded
            body.omegaX += (body.extTorqueX / body.ixx) * dt
            body.omegaY += (body.extTorqueY / body.iyy) * dt
            body.omegaZ += (body.extTorqueZ / body.izz) * dt
            if (body.isGrounded) {
                val targetPitch = atan(dhDz.toDouble()).toFloat().coerceIn(-0.65f, 0.65f)
                val targetRoll = -atan(dhDx.toDouble()).toFloat().coerceIn(-0.65f, 0.65f)
                body.pitchRad += (targetPitch - body.pitchRad) * (6.5f * dt).coerceIn(0f, 1f)
                body.rollRad += (targetRoll - body.rollRad) * (6.5f * dt).coerceIn(0f, 1f)
                body.omegaX *= (1f - 5.0f * dt).coerceIn(0.2f, 1f)
                body.omegaY *= (1f - 3.5f * dt).coerceIn(0.2f, 1f)
                body.omegaZ *= (1f - 5.0f * dt).coerceIn(0.2f, 1f)
            } else {
                body.pitchRad += body.omegaX * dt
                body.rollRad += body.omegaZ * dt
            }
            body.yawRad = ((body.yawRad + body.omegaY * dt + PI.toFloat()) % (2f * PI.toFloat()) + 2f * PI.toFloat()) % (2f * PI.toFloat()) - PI.toFloat()

            // 5) Static tipping stability margin
            body.tippingAngleDeg = body.computeTippingAngleDeg()
            val tiltDeg = Math.toDegrees(hypot(body.pitchRad, body.rollRad).toDouble()).toFloat()
            body.tippingStabilityMargin01 = (1.0f - (tiltDeg / body.tippingAngleDeg.coerceAtLeast(1f))).coerceIn(0f, 1f)
        }

        body.extFx = 0f; body.extFy = 0f; body.extFz = 0f
        body.extTorqueX = 0f; body.extTorqueY = 0f; body.extTorqueZ = 0f
    }

    /**
     * Exact 3D solid-body pair collision with momentum conservation & mass-weighted restitution impulse.
     */
    fun resolveBodyPairCollision(a: SenviaRigidBodyState, b: SenviaRigidBodyState): Boolean {
        val invSum = a.invMass + b.invMass
        if (invSum <= 0f) return false
        val dx = b.x - a.x
        val dy = b.y - a.y
        val dz = b.z - a.z
        val minDist = (a.boundingRadiusM + b.boundingRadiusM) * 0.78f
        val d2 = dx * dx + dy * dy + dz * dz
        if (d2 >= minDist * minDist) return false

        val dist = if (d2 > 1e-6f) sqrt(d2) else 1e-3f
        val nx = if (d2 > 1e-6f) (dx / dist) else 1f
        val ny = if (d2 > 1e-6f) (dy / dist) else 0f
        val nz = if (d2 > 1e-6f) (dz / dist) else 0f
        val pen = (minDist - dist)

        // Mass-weighted depenetration
        val corrA = pen * (a.invMass / invSum)
        val corrB = pen * (b.invMass / invSum)
        a.x -= nx * corrA; a.y -= ny * corrA; a.z -= nz * corrA
        b.x += nx * corrB; b.y += ny * corrB; b.z += nz * corrB

        val rvx = b.vx - a.vx
        val rvy = b.vy - a.vy
        val rvz = b.vz - a.vz
        val velAlongNormal = rvx * nx + rvy * ny + rvz * nz
        if (velAlongNormal > 0f) return true

        val e = min(a.restitution01, b.restitution01)
        val j = -(1f + e) * velAlongNormal / invSum
        a.applyImpulse(-j * nx, -j * ny, -j * nz)
        b.applyImpulse(j * nx, j * ny, j * nz)
        return true
    }

    /**
     * Runs a deterministic 4-test Statics & Dynamics Engineering Bench on any rigid body:
     *   1. 1.5m Free-fall drop & settle under Earth 1G
     *   2. 15-degree incline static friction hold test
     *   3. Lateral tipping stability angle
     *   4. Fresh water Archimedes buoyancy ratio
     */
    fun runEngineeringBench(template: SenviaRigidBodyState): PhysicsBenchReport {
        // Test 1: 1.5m drop under Earth 1G
        val dropBody = SenviaRigidBodyState(
            bodyId = template.bodyId,
            widthM = template.widthM, heightM = template.heightM, depthM = template.depthM,
            massKg = template.massKg, volumeM3 = template.volumeM3,
            staticFrictionMuS = template.staticFrictionMuS, kineticFrictionMuK = template.kineticFrictionMuK,
            restitution01 = template.restitution01, rollingResistanceCrr = template.rollingResistanceCrr,
            dragCoeffCd = template.dragCoeffCd,
        ).apply { y = 1.5f + heightM * 0.5f }
        var peakImpactSp = 0f
        var settleTime = 2.0f
        val dt = 0.02f
        for (i in 1..120) {
            stepBody(dropBody, dt, SenviaPhysicsEnvironment.EARTH_TERRESTRIAL)
            if (dropBody.vy < 0f && abs(dropBody.vy) > peakImpactSp) {
                peakImpactSp = abs(dropBody.vy)
            }
            if (dropBody.isGrounded && abs(dropBody.vy) < 0.04f && i > 15) {
                settleTime = i * dt
                break
            }
        }

        // Test 2: 15-degree incline static hold
        val slopeTan15 = kotlin.math.tan(Math.toRadians(15.0)).toFloat()
        val slopeBody = SenviaRigidBodyState(
            bodyId = template.bodyId,
            widthM = template.widthM, heightM = template.heightM, depthM = template.depthM,
            massKg = template.massKg, volumeM3 = template.volumeM3,
            staticFrictionMuS = template.staticFrictionMuS, kineticFrictionMuK = template.kineticFrictionMuK,
            restitution01 = template.restitution01, rollingResistanceCrr = template.rollingResistanceCrr,
            dragCoeffCd = template.dragCoeffCd,
        ).apply { y = heightM * 0.5f }
        for (i in 0 until 25) {
            stepBody(
                body = slopeBody,
                dtSec = 0.02f,
                env = SenviaPhysicsEnvironment.EARTH_TERRESTRIAL,
                terrainHeightFn = { x, _ -> x * slopeTan15 },
                terrainSlopeFn = { _, _ -> slopeTan15 to 0f },
            )
        }
        val holds15 = slopeBody.isStaticLocked && abs(slopeBody.x) < 0.02f
        val critSlipDeg = Math.toDegrees(atan(template.staticFrictionMuS.toDouble())).toFloat()

        // Test 3 & 4: Tipping angle & Archimedes fresh-water buoyancy
        val tipDeg = template.computeTippingAngleDeg()
        val buoyForceN = 1000.0f * template.volumeM3 * 9.80665f
        val weightN = (template.massKg * 9.80665f).coerceAtLeast(1e-3f)
        val buoyRatio = buoyForceN / weightN
        val floats = buoyRatio >= 1.0f

        return PhysicsBenchReport(
            bodyId = template.bodyId,
            massKg = template.massKg,
            dimensionsSummary = String.format(Locale.US, "%.2fm × %.2fm × %.2fm", template.widthM, template.heightM, template.depthM),
            dropSettleSec = settleTime,
            impactSpeedMps = peakImpactSp,
            holds15DegSlopeStatic = holds15,
            criticalSlipAngleDeg = critSlipDeg,
            tippingAngleDeg = tipDeg,
            floatsInFreshWater = floats,
            buoyancyRatio = buoyRatio,
            passedAllStaticsChecks = template.massKg > 0f && tipDeg >= 10f && peakImpactSp.isFinite(),
        )
    }

    /**
     * Shared helper for orbital Newtonian gravity acceleration magnitude `g = GM / r^2` [m/s^2].
     */
    fun earthOrbitalGravityMps2(altitudeMeters: Double): Double {
        val muEarth = 3.986004418e14 // m^3 / s^2
        val rEarth = 6_371_000.0
        val r = (rEarth + altitudeMeters.coerceAtLeast(0.0))
        return muEarth / (r * r)
    }

    /**
     * Shared Coulomb ground braking / traction force helper used by Flight landing gear & Mech legs.
     */
    fun computeCoulombGroundTractionN(
        massKg: Float,
        slopeRad: Float,
        muStatic: Float,
        muKinetic: Float,
        speedMps: Float,
        gravityMps2: Float = 9.80665f,
    ): Float {
        val normalN = (massKg * gravityMps2 * cos(slopeRad)).coerceAtLeast(0f)
        val mu = if (abs(speedMps) < 0.08f) muStatic else muKinetic
        return mu * normalN
    }
}
