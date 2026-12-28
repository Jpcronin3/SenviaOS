package com.senvia.workspace.sky

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Antiglobular Interior-Surfaced 3-Sphere / Glome (`S^3 ⊂ R^4`) Celestial Projection.
 *
 * Every terrestrial observer looks *inward* from the center of a concave `4π sr` sky vault
 * ("antiglobular space") rather than outward at a globe. Lifting each location's proper
 * `J2000 → Horizon` rotation matrix `R ∈ SO(3)` to a unit quaternion `q = (w, x, y, z) ∈ S^3`
 * places every Earth biome's sky dome on the double cover of the 3-sphere (glome), letting
 * gateway-approach previews and cross-world transitions glide smoothly along shortest-arc
 * geodesics (`slerpS3`) — even across the Pacific antimeridian and between hemispheres.
 */
object SenviaCelestialGlomeS3 {

    /**
     * Computes the unit quaternion `q = (w, x, y, z) ∈ S^3` matching
     * `SenviaSkyEphemeris.worldFromEquatorialOfDate(lst, lat) * precMat9`.
     */
    fun observerQuaternion(
        latDeg: Double,
        lonEastDeg: Double,
        gmstDeg: Double,
        precMat9: DoubleArray,
        outQ4: DoubleArray,
    ) {
        val lst = SenviaSkyEphemeris.normDeg(gmstDeg + lonEastDeg)
        val mDate = SenviaSkyEphemeris.worldFromEquatorialOfDate(lst, latDeg)
        val mJ2000 = SenviaSkyEphemeris.mulMat(mDate, precMat9)
        matrix3x3ToQuat(mJ2000, outQ4)
    }

    /** Shepperd numerically-stable `SO(3) → S^3` unit quaternion extraction (row-major `m9`). */
    fun matrix3x3ToQuat(m: DoubleArray, outQ4: DoubleArray) {
        val m00 = m[0]; val m01 = m[1]; val m02 = m[2]
        val m10 = m[3]; val m11 = m[4]; val m12 = m[5]
        val m20 = m[6]; val m21 = m[7]; val m22 = m[8]
        val trace = m00 + m11 + m22
        val w: Double
        val x: Double
        val y: Double
        val z: Double
        when {
            trace > 0.0 -> {
                val s = sqrt(trace + 1.0) * 2.0
                w = 0.25 * s
                x = (m21 - m12) / s
                y = (m02 - m20) / s
                z = (m10 - m01) / s
            }
            m00 > m11 && m00 > m22 -> {
                val s = sqrt(1.0 + m00 - m11 - m22) * 2.0
                w = (m21 - m12) / s
                x = 0.25 * s
                y = (m01 + m10) / s
                z = (m02 + m20) / s
            }
            m11 > m22 -> {
                val s = sqrt(1.0 + m11 - m00 - m22) * 2.0
                w = (m02 - m20) / s
                x = (m01 + m10) / s
                y = 0.25 * s
                z = (m12 + m21) / s
            }
            else -> {
                val s = sqrt(1.0 + m22 - m00 - m11) * 2.0
                w = (m10 - m01) / s
                x = (m02 + m20) / s
                y = (m12 + m21) / s
                z = 0.25 * s
            }
        }
        val norm = sqrt(w * w + x * x + y * y + z * z).coerceAtLeast(1e-12)
        outQ4[0] = w / norm
        outQ4[1] = x / norm
        outQ4[2] = y / norm
        outQ4[3] = z / norm
    }

    /** Converts unit quaternion `q = (w, x, y, z) ∈ S^3` to row-major `3×3` matrix `outM9 ∈ SO(3)`. */
    fun quatToMatrix3x3(q: DoubleArray, outM9: DoubleArray) {
        val norm = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]).coerceAtLeast(1e-12)
        val w = q[0] / norm
        val x = q[1] / norm
        val y = q[2] / norm
        val z = q[3] / norm
        val xx = x * x; val yy = y * y; val zz = z * z
        val xy = x * y; val xz = x * z; val yz = y * z
        val wx = w * x; val wy = w * y; val wz = w * z
        outM9[0] = 1.0 - 2.0 * (yy + zz)
        outM9[1] = 2.0 * (xy - wz)
        outM9[2] = 2.0 * (xz + wy)
        outM9[3] = 2.0 * (xy + wz)
        outM9[4] = 1.0 - 2.0 * (xx + zz)
        outM9[5] = 2.0 * (yz - wx)
        outM9[6] = 2.0 * (xz - wy)
        outM9[7] = 2.0 * (yz + wx)
        outM9[8] = 1.0 - 2.0 * (xx + yy)
    }

    /**
     * Shortest-arc spherical linear interpolation (geodesic) on the glome `S^3`.
     * Flips sign of `qB` when `dot(qA, qB) < 0` to honor the antipodal double cover `q ~ -q`.
     */
    fun slerpS3(qA: DoubleArray, qB: DoubleArray, tRaw: Double, outQ4: DoubleArray) {
        val t = tRaw.coerceIn(0.0, 1.0)
        var bx = qB[1]; var by = qB[2]; var bz = qB[3]; var bw = qB[0]
        var dot = qA[0] * bw + qA[1] * bx + qA[2] * by + qA[3] * bz
        if (dot < 0.0) {
            dot = -dot
            bw = -bw; bx = -bx; by = -by; bz = -bz
        }
        val w: Double; val x: Double; val y: Double; val z: Double
        if (dot > 0.9995) {
            w = qA[0] + (bw - qA[0]) * t
            x = qA[1] + (bx - qA[1]) * t
            y = qA[2] + (by - qA[2]) * t
            z = qA[3] + (bz - qA[3]) * t
        } else {
            val theta0 = acos(dot.coerceIn(-1.0, 1.0))
            val sin0 = sin(theta0).coerceAtLeast(1e-12)
            val a = sin((1.0 - t) * theta0) / sin0
            val b = sin(t * theta0) / sin0
            w = qA[0] * a + bw * b
            x = qA[1] * a + bx * b
            y = qA[2] * a + by * b
            z = qA[3] * a + bz * b
        }
        val norm = sqrt(w * w + x * x + y * y + z * z).coerceAtLeast(1e-12)
        outQ4[0] = w / norm
        outQ4[1] = x / norm
        outQ4[2] = y / norm
        outQ4[3] = z / norm
    }

    /** Applies the glome geodesic delta `R_delta = R_glome * R_raw^T` to a solar-system BodyDirection. */
    fun rotateBody(raw: SenviaSkyEphemeris.BodyDirection, deltaM9: DoubleArray): SenviaSkyEphemeris.BodyDirection {
        val wx = (deltaM9[0] * raw.worldX + deltaM9[1] * raw.worldY + deltaM9[2] * raw.worldZ).toFloat()
        val wy = (deltaM9[3] * raw.worldX + deltaM9[4] * raw.worldY + deltaM9[5] * raw.worldZ).toFloat()
        val wz = (deltaM9[6] * raw.worldX + deltaM9[7] * raw.worldY + deltaM9[8] * raw.worldZ).toFloat()
        val altDeg = Math.toDegrees(kotlin.math.asin(wy.coerceIn(-1f, 1f).toDouble())).toFloat()
        val azDeg = SenviaSkyEphemeris.normDeg(Math.toDegrees(kotlin.math.atan2(wx.toDouble(), (-wz).toDouble()))).toFloat()
        return SenviaSkyEphemeris.BodyDirection(wx, wy, wz, altDeg, azDeg, raw.magnitude)
    }

    /**
     * Stateful observer orientation tracker on `S^3`. Blends softly toward a nearby biome's
     * sky dome as the Steward approaches an overgrowth gateway tunnel and glides along the
     * shortest `S^3` geodesic after crossing sectors around the world.
     */
    class GlomeSkyState {
        val activeQ4 = doubleArrayOf(1.0, 0.0, 0.0, 0.0)
        private val targetQ4 = doubleArrayOf(1.0, 0.0, 0.0, 0.0)
        private val neighborQ4 = doubleArrayOf(1.0, 0.0, 0.0, 0.0)
        private val blendedTargetQ4 = doubleArrayOf(1.0, 0.0, 0.0, 0.0)
        private val rawM9 = DoubleArray(9)
        private val glomeM9 = DoubleArray(9)
        private val deltaM9 = DoubleArray(9)
        private var initialized = false
        private var lastUpdateNs = 0L

        fun updateAndApply(
            snap: SenviaSkyEphemeris.Snapshot,
            neighborLatDeg: Double = Double.NaN,
            neighborLonDeg: Double = Double.NaN,
            gatewayBlend01: Double = 0.0,
        ): SenviaSkyEphemeris.Snapshot {
            val nowNs = System.nanoTime()
            val dtSec = if (lastUpdateNs == 0L) 0.05 else ((nowNs - lastUpdateNs) / 1.0e9).coerceIn(0.0, 0.25)
            lastUpdateNs = nowNs

            matrix3x3ToQuat(snap.worldFromJ2000, targetQ4)
            val edgeW = gatewayBlend01.coerceIn(0.0, 0.32)
            if (edgeW > 0.005 && neighborLatDeg.isFinite() && neighborLonDeg.isFinite()) {
                val gmst = SenviaSkyEphemeris.gmstDeg(snap.jd)
                val prec = SenviaSkyEphemeris.precessionJ2000ToDate(snap.jd)
                observerQuaternion(neighborLatDeg, neighborLonDeg, gmst, prec, neighborQ4)
                slerpS3(targetQ4, neighborQ4, edgeW, blendedTargetQ4)
            } else {
                blendedTargetQ4[0] = targetQ4[0]
                blendedTargetQ4[1] = targetQ4[1]
                blendedTargetQ4[2] = targetQ4[2]
                blendedTargetQ4[3] = targetQ4[3]
            }

            if (!initialized) {
                activeQ4[0] = blendedTargetQ4[0]
                activeQ4[1] = blendedTargetQ4[1]
                activeQ4[2] = blendedTargetQ4[2]
                activeQ4[3] = blendedTargetQ4[3]
                initialized = true
                return snap
            }

            val dot = abs(
                activeQ4[0] * blendedTargetQ4[0] +
                    activeQ4[1] * blendedTargetQ4[1] +
                    activeQ4[2] * blendedTargetQ4[2] +
                    activeQ4[3] * blendedTargetQ4[3],
            )
            val glideAlpha = (1.0 - exp(-dtSec * 2.2)).coerceIn(0.0, 1.0)
            slerpS3(activeQ4, blendedTargetQ4, glideAlpha, activeQ4)
            if (dot > 0.9999995) {
                return snap
            }

            quatToMatrix3x3(activeQ4, glomeM9)
            for (i in 0 until 9) rawM9[i] = snap.worldFromJ2000[i]
            val rawT = SenviaSkyEphemeris.transpose(rawM9)
            val dM = SenviaSkyEphemeris.mulMat(glomeM9, rawT)
            for (i in 0 until 9) deltaM9[i] = dM[i]
            val glomeDate = SenviaSkyEphemeris.mulMat(deltaM9, snap.worldFromDate)
            val pole = DoubleArray(3)
            SenviaSkyEphemeris.mul(glomeDate, 0.0, 0.0, 1.0, pole)
            return SenviaSkyEphemeris.Snapshot(
                jd = snap.jd,
                latDeg = snap.latDeg,
                lonEastDeg = snap.lonEastDeg,
                lstDeg = snap.lstDeg,
                worldFromDate = glomeDate,
                worldFromJ2000 = glomeM9.copyOf(),
                sun = rotateBody(snap.sun, deltaM9),
                moon = rotateBody(snap.moon, deltaM9),
                moonPhase = snap.moonPhase,
                moonDistanceEarthRadii = snap.moonDistanceEarthRadii,
                planets = snap.planets.map { (pl, b) -> pl to rotateBody(b, deltaM9) },
                poleWorldX = pole[0].toFloat(),
                poleWorldY = pole[1].toFloat(),
                poleWorldZ = pole[2].toFloat(),
            )
        }
    }
}
