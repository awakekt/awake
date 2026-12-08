/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal object SplineIkMath {
    const val EPSILON = 1e-6f

    fun crossAxisSign(aimComp: Int, aimSign: Float, upComp: Int, upSign: Float): Float {
        val cyclic = if ((aimComp + 1) % 3 == upComp) 1f else -1f
        return cyclic * aimSign * upSign
    }

    fun safeDivide(value: Float, denom: Float): Float =
        if (denom > EPSILON || denom < -EPSILON) value / denom else value

    fun orthogonalizeUp(candidateUp: Vec3f, unitTangent: Vec3f, out: Vec3f) {
        val dot = candidateUp.x * unitTangent.x + candidateUp.y * unitTangent.y + candidateUp.z * unitTangent.z
        var ux = candidateUp.x - unitTangent.x * dot
        var uy = candidateUp.y - unitTangent.y * dot
        var uz = candidateUp.z - unitTangent.z * dot
        var len = sqrt(ux * ux + uy * uy + uz * uz)
        if (len <= EPSILON) {
            val useX = abs(unitTangent.x) < 0.9f
            val ax = if (useX) 1f else 0f
            val ay = if (useX) 0f else 1f
            val fbDot = ax * unitTangent.x + ay * unitTangent.y
            ux = ax - unitTangent.x * fbDot
            uy = ay - unitTangent.y * fbDot
            uz = -unitTangent.z * fbDot
            len = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(EPSILON)
        }
        out.set(ux / len, uy / len, uz / len)
    }

    fun applyAxialTwist(unitTangent: Vec3f, unitUp: Vec3f, twistRadians: Float, out: Vec3f) {
        if (twistRadians == 0f) {
            out.set(unitUp)
            return
        }
        val c = cos(twistRadians)
        val s = sin(twistRadians)
        val sx = unitTangent.y * unitUp.z - unitTangent.z * unitUp.y
        val sy = unitTangent.z * unitUp.x - unitTangent.x * unitUp.z
        val sz = unitTangent.x * unitUp.y - unitTangent.y * unitUp.x
        out.set(unitUp.x * c + sx * s, unitUp.y * c + sy * s, unitUp.z * c + sz * s).normalize()
    }

    fun fromToQuat(from: Vec3f, to: Vec3f, fallbackAxis: Vec3f, out: Quat) {
        val dot = (from.x * to.x + from.y * to.y + from.z * to.z).coerceIn(-1f, 1f)
        when {
            dot > 1f - EPSILON -> {
                out.x = 0f
                out.y = 0f
                out.z = 0f
                out.w = 1f
            }
            dot < -1f + EPSILON -> {
                out.x = fallbackAxis.x
                out.y = fallbackAxis.y
                out.z = fallbackAxis.z
                out.w = 0f
            }
            else -> {
                val cx = from.y * to.z - from.z * to.y
                val cy = from.z * to.x - from.x * to.z
                val cz = from.x * to.y - from.y * to.x
                val w = 1f + dot
                val invLen = 1f / sqrt(cx * cx + cy * cy + cz * cz + w * w)
                out.x = cx * invLen
                out.y = cy * invLen
                out.z = cz * invLen
                out.w = w * invLen
            }
        }
    }

    fun rotateInto(q: Quat, v: Vec3f, out: Vec3f) {
        val vx = v.x
        val vy = v.y
        val vz = v.z
        val tx = 2f * (q.y * vz - q.z * vy)
        val ty = 2f * (q.z * vx - q.x * vz)
        val tz = 2f * (q.x * vy - q.y * vx)
        out.set(
            vx + q.w * tx + (q.y * tz - q.z * ty),
            vy + q.w * ty + (q.z * tx - q.x * tz),
            vz + q.w * tz + (q.x * ty - q.y * tx),
        )
    }

    /** Awake Quat multiplication written into [out] without allocating: `a` then `b`. */
    fun multiplyQuatInto(a: Quat, b: Quat, out: Quat) {
        val rx = b.w * a.x + b.x * a.w + b.y * a.z - b.z * a.y
        val ry = b.w * a.y - b.x * a.z + b.y * a.w + b.z * a.x
        val rz = b.w * a.z + b.x * a.y - b.y * a.x + b.z * a.w
        val rw = b.w * a.w - b.x * a.x - b.y * a.y - b.z * a.z
        out.x = rx
        out.y = ry
        out.z = rz
        out.w = rw
    }

    /** Converts a right-handed orthonormal 3x3 basis `(colX, colY, colZ)` into unit quaternion [out]. */
    fun quatFromBasis(colX: Vec3f, colY: Vec3f, colZ: Vec3f, out: Quat) {
        val m00 = colX.x
        val m10 = colX.y
        val m20 = colX.z
        val m01 = colY.x
        val m11 = colY.y
        val m21 = colY.z
        val m02 = colZ.x
        val m12 = colZ.y
        val m22 = colZ.z
        val trace = m00 + m11 + m22
        val x: Float
        val y: Float
        val z: Float
        val w: Float
        if (trace > 0f) {
            val s = 2f * sqrt(trace + 1f)
            w = 0.25f * s
            x = (m21 - m12) / s
            y = (m02 - m20) / s
            z = (m10 - m01) / s
        } else if (m00 > m11 && m00 > m22) {
            val s = 2f * sqrt(1f + m00 - m11 - m22)
            w = (m21 - m12) / s
            x = 0.25f * s
            y = (m01 + m10) / s
            z = (m02 + m20) / s
        } else if (m11 > m22) {
            val s = 2f * sqrt(1f + m11 - m00 - m22)
            w = (m02 - m20) / s
            x = (m01 + m10) / s
            y = 0.25f * s
            z = (m12 + m21) / s
        } else {
            val s = 2f * sqrt(1f + m22 - m00 - m11)
            w = (m10 - m01) / s
            x = (m02 + m20) / s
            y = (m12 + m21) / s
            z = 0.25f * s
        }
        val len = sqrt(x * x + y * y + z * z + w * w).coerceAtLeast(EPSILON)
        out.x = x / len
        out.y = y / len
        out.z = z / len
        out.w = w / len
    }

    /** Extracts translation, unit rotation, and scale from a baked [Mat4] using caller scratch vectors. */
    @Suppress("LongParameterList")
    fun decomposeBakedMatrix(
        m: Mat4,
        outPos: Vec3f,
        outRot: Quat,
        outScale: Vec3f,
        scratchX: Vec3f,
        scratchY: Vec3f,
        scratchZ: Vec3f,
    ) {
        outPos.set(m.m03, m.m13, m.m23)
        val sx = sqrt(m.m00 * m.m00 + m.m10 * m.m10 + m.m20 * m.m20).coerceAtLeast(EPSILON)
        val sy = sqrt(m.m01 * m.m01 + m.m11 * m.m11 + m.m21 * m.m21).coerceAtLeast(EPSILON)
        val sz = sqrt(m.m02 * m.m02 + m.m12 * m.m12 + m.m22 * m.m22).coerceAtLeast(EPSILON)
        outScale.set(sx, sy, sz)
        scratchX.set(m.m00 / sx, m.m10 / sx, m.m20 / sx)
        scratchY.set(m.m01 / sy, m.m11 / sy, m.m21 / sy)
        scratchZ.set(m.m02 / sz, m.m12 / sz, m.m22 / sz)
        quatFromBasis(scratchX, scratchY, scratchZ, outRot)
    }
}
