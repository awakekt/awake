/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.sqrt

/**
 * Zero-allocation Dual-Quaternion Skinning (DQS) encoder, decoder, and CPU vertex blender.
 *
 * Supports two flat float layouts:
 * - **Compact palette** ([FLOATS_PER_JOINT] = 8 floats/joint): `[rx, ry, rz, rw, dx, dy, dz, dw]`
 *   storing the unit rotation quaternion `qReal` followed by the dual translation quaternion
 *   `qDual = 0.5 * (t, 0) * qReal`. Halves bone payload size versus 16-float matrices.
 * - **GPU matrix-slot palette** ([MATRIX_SLOT_FLOATS] = 16 floats/joint): packs `qReal` in
 *   column 0, `qDual` in column 1, `(1, 1, 1, 0)` in column 2, and `(tx, ty, tz, -1f)` in
 *   column 3. The negative `c3.w` sentinel lets Awake's skinned vertex shaders switch to DQS
 *   in place across every skinned, instanced, and shadow-depth pass while keeping `c3.xyz`
 *   compatible with joint-position lookups.
 */
object DualQuaternionSkinning {
    /** Floats per joint in a compact dual-quaternion palette (`qReal` + `qDual`). */
    const val FLOATS_PER_JOINT: Int = 8

    /** Floats per joint in a GPU matrix-slot palette carrying dual-quaternion data. */
    const val MATRIX_SLOT_FLOATS: Int = 16

    private const val HALF = 0.5f
    private const val TWO = 2f
    private const val MIN_LEN_SQ = 1e-12f
    private const val SENTINEL_OFFSET = 15
    private const val TX_OFFSET = 12
    private const val TY_OFFSET = 13
    private const val TZ_OFFSET = 14
    private const val COL1 = 4
    private const val COL2 = 8
    private const val INFLUENCES = 4

    /**
     * Returns `true` when the 16-float joint slot at [offset] in [palette] carries a
     * dual-quaternion transform (`c3.w < 0f`) rather than a standard affine 4x4 matrix (`c3.w == 1f`).
     */
    fun isDualQuaternionMatrixSlot(palette: FloatArray, offset: Int): Boolean =
        offset >= 0 && offset + SENTINEL_OFFSET < palette.size && palette[offset + SENTINEL_OFFSET] < 0f

    /**
     * Encodes a column-major 4x4 rigid bone matrix at [matrixOffset] in [matrix] into a compact
     * 8-float unit dual quaternion (`qReal`, `qDual`) at [outOffset] in [outDualQuat].
     *
     * Rotation columns are orthonormalized so tiny uniform-scale drift never denormalizes `qReal`.
     * Allocates nothing.
     */
    fun encodeFromMatrix(
        matrix: FloatArray,
        matrixOffset: Int,
        outDualQuat: FloatArray,
        outOffset: Int,
    ) {
        extractUnitQuat(matrix, matrixOffset, outDualQuat, outOffset)
        val qx = outDualQuat[outOffset]
        val qy = outDualQuat[outOffset + 1]
        val qz = outDualQuat[outOffset + 2]
        val qw = outDualQuat[outOffset + 3]
        val tx = matrix[matrixOffset + TX_OFFSET]
        val ty = matrix[matrixOffset + TY_OFFSET]
        val tz = matrix[matrixOffset + TZ_OFFSET]
        outDualQuat[outOffset + COL1] = HALF * (tx * qw + ty * qz - tz * qy)
        outDualQuat[outOffset + COL1 + 1] = HALF * (-tx * qz + ty * qw + tz * qx)
        outDualQuat[outOffset + COL1 + 2] = HALF * (tx * qy - ty * qx + tz * qw)
        outDualQuat[outOffset + COL1 + 3] = HALF * (-tx * qx - ty * qy - tz * qz)
    }

    /**
     * Encodes a column-major 4x4 bone matrix at [matrixOffset] in [matrix] into Awake's 16-float
     * GPU matrix-slot DQS representation at [outOffset] in [outPalette].
     *
     * Safe for in-place conversion when `matrix === outPalette && matrixOffset == outOffset`.
     * Allocates nothing.
     */
    fun encodeMatrixSlot(
        matrix: FloatArray,
        matrixOffset: Int,
        outPalette: FloatArray,
        outOffset: Int,
    ) {
        val tx = matrix[matrixOffset + TX_OFFSET]
        val ty = matrix[matrixOffset + TY_OFFSET]
        val tz = matrix[matrixOffset + TZ_OFFSET]
        encodeFromMatrix(matrix, matrixOffset, outPalette, outOffset)
        outPalette[outOffset + COL2] = 1f
        outPalette[outOffset + COL2 + 1] = 1f
        outPalette[outOffset + COL2 + 2] = 1f
        outPalette[outOffset + COL2 + 3] = 0f
        outPalette[outOffset + TX_OFFSET] = tx
        outPalette[outOffset + TY_OFFSET] = ty
        outPalette[outOffset + TZ_OFFSET] = tz
        outPalette[outOffset + SENTINEL_OFFSET] = -1f
    }

    /**
     * Reconstructs a standard column-major 4x4 rigid transform matrix at [outOffset] in [outMatrix]
     * from a DQS-encoded 16-float slot at [offset] in [palette]. Allocates nothing.
     */
    fun decodeMatrixSlotToMatrix(
        palette: FloatArray,
        offset: Int,
        outMatrix: FloatArray,
        outOffset: Int,
    ) {
        val qx = palette[offset]
        val qy = palette[offset + 1]
        val qz = palette[offset + 2]
        val qw = palette[offset + 3]
        val dx = palette[offset + COL1]
        val dy = palette[offset + COL1 + 1]
        val dz = palette[offset + COL1 + 2]
        val dw = palette[offset + COL1 + 3]

        val xx = qx * qx
        val yy = qy * qy
        val zz = qz * qz
        val xy = qx * qy
        val xz = qx * qz
        val yz = qy * qz
        val wx = qw * qx
        val wy = qw * qy
        val wz = qw * qz

        outMatrix[outOffset] = 1f - TWO * (yy + zz)
        outMatrix[outOffset + 1] = TWO * (xy + wz)
        outMatrix[outOffset + 2] = TWO * (xz - wy)
        outMatrix[outOffset + 3] = 0f

        outMatrix[outOffset + COL1] = TWO * (xy - wz)
        outMatrix[outOffset + COL1 + 1] = 1f - TWO * (xx + zz)
        outMatrix[outOffset + COL1 + 2] = TWO * (yz + wx)
        outMatrix[outOffset + COL1 + 3] = 0f

        outMatrix[outOffset + COL2] = TWO * (xz + wy)
        outMatrix[outOffset + COL2 + 1] = TWO * (yz - wx)
        outMatrix[outOffset + COL2 + 2] = 1f - TWO * (xx + yy)
        outMatrix[outOffset + COL2 + 3] = 0f

        outMatrix[outOffset + TX_OFFSET] = TWO * (qw * dx - dw * qx + (qy * dz - qz * dy))
        outMatrix[outOffset + TY_OFFSET] = TWO * (qw * dy - dw * qy + (qz * dx - qx * dz))
        outMatrix[outOffset + TZ_OFFSET] = TWO * (qw * dz - dw * qz + (qx * dy - qy * dx))
        outMatrix[outOffset + SENTINEL_OFFSET] = 1f
    }

    /**
     * Transforms a single vertex position (and optional unit normal) on the CPU using Dual-Quaternion
     * Linear Blending (DLB) with shortest-arc antipodality handling.
     *
     * Works with both compact 8-float palettes (`strideFloats = 8`) and GPU 16-float DQS palettes
     * (`strideFloats = 16`). Allocates nothing.
     */
    @Suppress("LongParameterList")
    fun skinVertex(
        position: Vec3f,
        normal: Vec3f?,
        joint0: Int,
        joint1: Int,
        joint2: Int,
        joint3: Int,
        weight0: Float,
        weight1: Float,
        weight2: Float,
        weight3: Float,
        palette: FloatArray,
        strideFloats: Int = FLOATS_PER_JOINT,
        outPosition: Vec3f,
        outNormal: Vec3f? = null,
    ) {
        val b0 = joint0 * strideFloats
        val r0x = palette[b0]
        val r0y = palette[b0 + 1]
        val r0z = palette[b0 + 2]
        val r0w = palette[b0 + 3]

        var brx = r0x * weight0
        var bry = r0y * weight0
        var brz = r0z * weight0
        var brw = r0w * weight0
        var bdx = palette[b0 + COL1] * weight0
        var bdy = palette[b0 + COL1 + 1] * weight0
        var bdz = palette[b0 + COL1 + 2] * weight0
        var bdw = palette[b0 + COL1 + 3] * weight0

        fun accum(joint: Int, weight: Float) {
            if (weight == 0f) return
            val b = joint * strideFloats
            val rx = palette[b]
            val ry = palette[b + 1]
            val rz = palette[b + 2]
            val rw = palette[b + 3]
            val signedW = if (r0x * rx + r0y * ry + r0z * rz + r0w * rw < 0f) -weight else weight
            brx += rx * signedW
            bry += ry * signedW
            brz += rz * signedW
            brw += rw * signedW
            bdx += palette[b + COL1] * signedW
            bdy += palette[b + COL1 + 1] * signedW
            bdz += palette[b + COL1 + 2] * signedW
            bdw += palette[b + COL1 + 3] * signedW
        }

        accum(joint1, weight1)
        accum(joint2, weight2)
        accum(joint3, weight3)

        val lenSq = brx * brx + bry * bry + brz * brz + brw * brw
        if (lenSq <= MIN_LEN_SQ) {
            outPosition.set(position)
            if (normal != null && outNormal != null) outNormal.set(normal)
            return
        }
        val invLen = 1f / sqrt(lenSq)
        applyNormalizedDualQuat(
            position = position,
            normal = normal,
            qx = brx * invLen,
            qy = bry * invLen,
            qz = brz * invLen,
            qw = brw * invLen,
            rawDx = bdx * invLen,
            rawDy = bdy * invLen,
            rawDz = bdz * invLen,
            rawDw = bdw * invLen,
            outPosition = outPosition,
            outNormal = outNormal,
        )
    }

    @Suppress("LongParameterList")
    private fun applyNormalizedDualQuat(
        position: Vec3f,
        normal: Vec3f?,
        qx: Float,
        qy: Float,
        qz: Float,
        qw: Float,
        rawDx: Float,
        rawDy: Float,
        rawDz: Float,
        rawDw: Float,
        outPosition: Vec3f,
        outNormal: Vec3f?,
    ) {
        // Enforce unit dual-quaternion orthogonality (qReal . qDual == 0) for exact rigid translation.
        val ortho = qx * rawDx + qy * rawDy + qz * rawDz + qw * rawDw
        val dx = rawDx - qx * ortho
        val dy = rawDy - qy * ortho
        val dz = rawDz - qz * ortho
        val dw = rawDw - qw * ortho

        val tpx = TWO * (qy * position.z - qz * position.y)
        val tpy = TWO * (qz * position.x - qx * position.z)
        val tpz = TWO * (qx * position.y - qy * position.x)
        val rxp = position.x + qw * tpx + (qy * tpz - qz * tpy)
        val ryp = position.y + qw * tpy + (qz * tpx - qx * tpz)
        val rzp = position.z + qw * tpz + (qx * tpy - qy * tpx)
        val tx = TWO * (qw * dx - dw * qx + (qy * dz - qz * dy))
        val ty = TWO * (qw * dy - dw * qy + (qz * dx - qx * dz))
        val tz = TWO * (qw * dz - dw * qz + (qx * dy - qy * dx))
        outPosition.set(rxp + tx, ryp + ty, rzp + tz)

        if (normal != null && outNormal != null) {
            val tnx = TWO * (qy * normal.z - qz * normal.y)
            val tny = TWO * (qz * normal.x - qx * normal.z)
            val tnz = TWO * (qx * normal.y - qy * normal.x)
            outNormal.set(
                normal.x + qw * tnx + (qy * tnz - qz * tny),
                normal.y + qw * tny + (qz * tnx - qx * tnz),
                normal.z + qw * tnz + (qx * tny - qy * tnx),
            )
        }
    }

    /**
     * Converts the upper-3x3 rotation block of column-major matrix [m] at [off] into a canonicalized
     * unit quaternion (`w >= 0`) written to [out] at [outOff].
     */
    private fun extractUnitQuat(m: FloatArray, off: Int, out: FloatArray, outOff: Int) {
        val c0Len = sqrt(m[off] * m[off] + m[off + 1] * m[off + 1] + m[off + 2] * m[off + 2])
        val c1Len = sqrt(m[off + COL1] * m[off + COL1] + m[off + COL1 + 1] * m[off + COL1 + 1] + m[off + COL1 + 2] * m[off + COL1 + 2])
        val c2Len = sqrt(m[off + COL2] * m[off + COL2] + m[off + COL2 + 1] * m[off + COL2 + 1] + m[off + COL2 + 2] * m[off + COL2 + 2])
        if (c0Len <= MIN_LEN_SQ || c1Len <= MIN_LEN_SQ || c2Len <= MIN_LEN_SQ) {
            out[outOff] = 0f
            out[outOff + 1] = 0f
            out[outOff + 2] = 0f
            out[outOff + 3] = 1f
            return
        }
        writeNormalizedBasisQuat(
            m00 = m[off] / c0Len,
            m10 = m[off + 1] / c0Len,
            m20 = m[off + 2] / c0Len,
            m01 = m[off + COL1] / c1Len,
            m11 = m[off + COL1 + 1] / c1Len,
            m21 = m[off + COL1 + 2] / c1Len,
            m02 = m[off + COL2] / c2Len,
            m12 = m[off + COL2 + 1] / c2Len,
            m22 = m[off + COL2 + 2] / c2Len,
            out = out,
            outOff = outOff,
        )
    }

    @Suppress("LongParameterList")
    private fun writeNormalizedBasisQuat(
        m00: Float,
        m10: Float,
        m20: Float,
        m01: Float,
        m11: Float,
        m21: Float,
        m02: Float,
        m12: Float,
        m22: Float,
        out: FloatArray,
        outOff: Int,
    ) {
        val trace = m00 + m11 + m22
        val qx: Float
        val qy: Float
        val qz: Float
        val qw: Float
        when {
            trace > 0f -> {
                val s = sqrt(trace + 1f) * TWO
                qw = HALF * HALF * s
                qx = (m21 - m12) / s
                qy = (m02 - m20) / s
                qz = (m10 - m01) / s
            }
            m00 > m11 && m00 > m22 -> {
                val s = sqrt(1f + m00 - m11 - m22) * TWO
                qw = (m21 - m12) / s
                qx = HALF * HALF * s
                qy = (m01 + m10) / s
                qz = (m02 + m20) / s
            }
            m11 > m22 -> {
                val s = sqrt(1f + m11 - m00 - m22) * TWO
                qw = (m02 - m20) / s
                qx = (m01 + m10) / s
                qy = HALF * HALF * s
                qz = (m12 + m21) / s
            }
            else -> {
                val s = sqrt(1f + m22 - m00 - m11) * TWO
                qw = (m10 - m01) / s
                qx = (m02 + m20) / s
                qy = (m12 + m21) / s
                qz = HALF * HALF * s
            }
        }
        val qLen = sqrt(qx * qx + qy * qy + qz * qz + qw * qw)
        val inv = if (qLen > MIN_LEN_SQ) (if (qw < 0f) -1f / qLen else 1f / qLen) else 1f
        out[outOff] = qx * inv
        out[outOff + 1] = qy * inv
        out[outOff + 2] = qz * inv
        out[outOff + 3] = qw * inv
    }

    /** Convenience overload reading [Quat] and [Vec3f] into a compact 8-float dual quaternion. */
    fun fromRotationTranslation(rotation: Quat, translation: Vec3f, outDualQuat: FloatArray, outOffset: Int = 0) {
        val len = sqrt(rotation.x * rotation.x + rotation.y * rotation.y + rotation.z * rotation.z + rotation.w * rotation.w)
        val inv = if (len > MIN_LEN_SQ) (if (rotation.w < 0f) -1f / len else 1f / len) else 1f
        val qx = rotation.x * inv
        val qy = rotation.y * inv
        val qz = rotation.z * inv
        val qw = rotation.w * inv
        outDualQuat[outOffset] = qx
        outDualQuat[outOffset + 1] = qy
        outDualQuat[outOffset + 2] = qz
        outDualQuat[outOffset + 3] = qw
        outDualQuat[outOffset + COL1] = HALF * (translation.x * qw + translation.y * qz - translation.z * qy)
        outDualQuat[outOffset + COL1 + 1] = HALF * (-translation.x * qz + translation.y * qw + translation.z * qx)
        outDualQuat[outOffset + COL1 + 2] = HALF * (translation.x * qy - translation.y * qx + translation.z * qw)
        outDualQuat[outOffset + COL1 + 3] = HALF * (-translation.x * qx - translation.y * qy - translation.z * qz)
    }

    /** Number of joint influences blended per vertex by [skinVertex]. */
    internal const val MAX_INFLUENCES: Int = INFLUENCES
}
