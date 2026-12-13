/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.geometry

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MorphTargetBakerTest {
    @Test
    fun bakeAccumulatesWeightedPositionAndNormalDeltasWithRegionMask() {
        val basePos = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f)
        val baseNrm = floatArrayOf(0f, 1f, 0f, 0f, 1f, 0f)
        val target = MorphTarget(
            id = "widen",
            positionDeltas = floatArrayOf(0.5f, 0f, 0f, 1.0f, 0.2f, 0f),
            normalDeltas = floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f),
            regionMask = floatArrayOf(0.5f, 1.0f),
        )
        val baked = MorphTargetBaker.bake(basePos, baseNrm, listOf(target), mapOf("widen" to 0.5f))

        // Vertex 0: effective weight 0.25 -> dx = 0.125.
        assertEquals(0.125f, baked.positions[0], 1e-5f)
        // Vertex 1: effective weight 0.50 -> x = 1.5, y = 0.1.
        assertEquals(1.5f, baked.positions[3], 1e-5f)
        assertEquals(0.1f, baked.positions[4], 1e-5f)
        // Normals must be re-normalized to unit length.
        val len1 = sqrt(
            baked.normals[3] * baked.normals[3] +
                baked.normals[4] * baked.normals[4] +
                baked.normals[5] * baked.normals[5],
        )
        assertEquals(1f, len1, 1e-5f)
        assertTrue(baked.normals[3] > 0f)
    }

    @Test
    fun bakeIntoSupportsNegativeWeightsAndBufferReuse() {
        val basePos = floatArrayOf(0f, 1f, 0f)
        val baseNrm = floatArrayOf(0f, 0f, 1f)
        val target = MorphTarget("stretch", floatArrayOf(0f, 0.4f, 0f))
        val outPos = FloatArray(3)
        val outNrm = FloatArray(3)

        MorphTargetBaker.bakeInto(basePos, baseNrm, listOf(target), mapOf("stretch" to -0.5f), outPos, outNrm)
        assertEquals(0.8f, outPos[1], 1e-5f)

        MorphTargetBaker.bakeInto(basePos, baseNrm, listOf(target), emptyMap(), outPos, outNrm)
        assertTrue(abs(outPos[1] - 1f) < 1e-5f)
    }
}
