/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

private const val POS_FLOATS = 3
private const val INFLUENCES_PER_VERTEX = 4
private const val MAT4_FLOATS = 16
private const val WEIGHT_EPSILON = 1e-6f

/**
 * Pure multiplatform, zero-allocation CPU 4-bone linear blend skinning (LBS) evaluator.
 * Transforms bind-pose vertex positions using the same column-major 4x4 joint matrix palette
 * produced by [AnimationPose.jointPalette] so CPU systems (such as direct 3D texture painting
 * raycasts and posed hit queries) match the live animated GPU silhouette.
 */
object CpuMeshSkinner {

    /**
     * Evaluates 4-bone linear blend skinning for every vertex in [bindPositions] and writes the
     * posed 3-float positions into [outPositions] without allocating.
     *
     * Vertices whose weights sum to zero (or reference an out-of-range joint) pass through their
     * unskinned bind position unchanged.
     */
    fun skinPositions(
        bindPositions: FloatArray,
        jointIndices: IntArray,
        jointWeights: FloatArray,
        jointPalette: FloatArray,
        outPositions: FloatArray,
    ) {
        val vertexCount = bindPositions.size / POS_FLOATS
        require(outPositions.size >= vertexCount * POS_FLOATS) {
            "outPositions size ${outPositions.size} is smaller than required ${vertexCount * POS_FLOATS}"
        }
        val jointCount = jointPalette.size / MAT4_FLOATS
        val hasSkinData = jointIndices.size >= vertexCount * INFLUENCES_PER_VERTEX &&
            jointWeights.size >= vertexCount * INFLUENCES_PER_VERTEX
        if (!hasSkinData || jointCount == 0) {
            bindPositions.copyInto(outPositions, 0, 0, vertexCount * POS_FLOATS)
            return
        }
        for (v in 0 until vertexCount) {
            skinSingleVertex(v, bindPositions, jointIndices, jointWeights, jointPalette, jointCount, outPositions)
        }
    }

    /** Convenience overload allocating a fresh posed position array. */
    fun skinPositions(
        bindPositions: FloatArray,
        jointIndices: IntArray,
        jointWeights: FloatArray,
        jointPalette: FloatArray,
    ): FloatArray {
        val out = FloatArray(bindPositions.size)
        skinPositions(bindPositions, jointIndices, jointWeights, jointPalette, out)
        return out
    }

    @Suppress("LongParameterList")
    private fun skinSingleVertex(
        v: Int,
        bindPositions: FloatArray,
        jointIndices: IntArray,
        jointWeights: FloatArray,
        jointPalette: FloatArray,
        jointCount: Int,
        outPositions: FloatArray,
    ) {
        val pOff = v * POS_FLOATS
        val bx = bindPositions[pOff]
        val by = bindPositions[pOff + 1]
        val bz = bindPositions[pOff + 2]
        val sOff = v * INFLUENCES_PER_VERTEX

        var sx = 0f
        var sy = 0f
        var sz = 0f
        var weightSum = 0f

        for (k in 0 until INFLUENCES_PER_VERTEX) {
            val w = jointWeights[sOff + k]
            val j = jointIndices[sOff + k]
            if (w > WEIGHT_EPSILON && j in 0 until jointCount) {
                val m = j * MAT4_FLOATS
                // Column-major Mat4 matching AnimationPose.jointPalette and GPU skinning shaders.
                val tx = jointPalette[m] * bx + jointPalette[m + 4] * by + jointPalette[m + 8] * bz + jointPalette[m + 12]
                val ty = jointPalette[m + 1] * bx + jointPalette[m + 5] * by + jointPalette[m + 9] * bz + jointPalette[m + 13]
                val tz = jointPalette[m + 2] * bx + jointPalette[m + 6] * by + jointPalette[m + 10] * bz + jointPalette[m + 14]
                sx += tx * w
                sy += ty * w
                sz += tz * w
                weightSum += w
            }
        }

        if (weightSum > WEIGHT_EPSILON) {
            val invW = 1f / weightSum
            outPositions[pOff] = sx * invW
            outPositions[pOff + 1] = sy * invW
            outPositions[pOff + 2] = sz * invW
        } else {
            outPositions[pOff] = bx
            outPositions[pOff + 1] = by
            outPositions[pOff + 2] = bz
        }
    }
}
