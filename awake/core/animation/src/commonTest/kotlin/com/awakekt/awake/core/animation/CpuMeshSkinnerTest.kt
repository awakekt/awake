/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class CpuMeshSkinnerTest {

    private fun translationMatrix(tx: Float, ty: Float, tz: Float): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        tx, ty, tz, 1f,
    )

    @Test
    fun blendsTwoJointMatricesAndPreservesZeroWeightFallback() {
        val bind = floatArrayOf(
            1f,
            2f,
            3f,
            -1f,
            0f,
            0f,
        )
        val jointIndices = intArrayOf(
            0,
            1,
            0,
            0,
            0,
            0,
            0,
            0,
        )
        val jointWeights = floatArrayOf(
            0.25f,
            0.75f,
            0f,
            0f,
            0f,
            0f,
            0f,
            0f,
        )
        val palette = translationMatrix(0f, 4f, 0f) + translationMatrix(8f, 0f, 0f)
        val out = FloatArray(bind.size)

        CpuMeshSkinner.skinPositions(bind, jointIndices, jointWeights, palette, out)

        // Vertex 0: 0.25 * (1, 6, 3) + 0.75 * (9, 2, 3) = (7, 3, 3)
        assertTrue(abs(out[0] - 7f) < 1e-4f)
        assertTrue(abs(out[1] - 3f) < 1e-4f)
        assertTrue(abs(out[2] - 3f) < 1e-4f)

        // Vertex 1 (zero weights): bind position preserved verbatim.
        assertTrue(abs(out[3] - (-1f)) < 1e-4f)
        assertTrue(abs(out[4] - 0f) < 1e-4f)
        assertTrue(abs(out[5] - 0f) < 1e-4f)
    }
}
