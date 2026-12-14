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

class SplineRibbonBuilderTest {

    @Test
    fun allThreeCrossSectionsProduceValidUnitNormalsAndIndices() {
        val curve = floatArrayOf(
            0f, 1.7f, 0f,
            0.05f, 1.55f, -0.12f,
            0.08f, 1.30f, -0.16f,
            0.04f, 1.05f, -0.10f,
        )
        for (section in RibbonCrossSection.entries) {
            val mesh = SplineRibbonBuilder.buildStrand(
                RibbonStrandSpec(
                    controlPoints = curve,
                    segments = 10,
                    profile = RibbonProfile(crossSection = section),
                ),
            )
            assertTrue(mesh.vertexCount > 0)
            assertTrue(mesh.triangleCount > 0)
            for (idx in mesh.indices) {
                assertTrue(idx in 0 until mesh.vertexCount, "Out-of-range index $idx for $section")
            }
            for (v in 0 until mesh.vertexCount) {
                val nx = mesh.normals[v * 3]
                val ny = mesh.normals[v * 3 + 1]
                val nz = mesh.normals[v * 3 + 2]
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                assertTrue(abs(len - 1f) < 1e-3f, "Normal not unit length ($len) for $section")
            }
            assertEquals(0f, mesh.uvs[1], 1e-5f, "Root V should start at 0")
            assertEquals(1f, mesh.uvs[(mesh.vertexCount - 1) * 2 + 1], 1e-5f, "Tip V should end at 1")
        }
    }

    @Test
    fun boneChainAssignsNormalizedRootToTipSkinWeights() {
        val mesh = SplineRibbonBuilder.buildStrand(
            RibbonStrandSpec(
                controlPoints = floatArrayOf(0f, 1f, 0f, 0f, 0.5f, 0f, 0f, 0f, 0f),
                segments = 8,
                boneChain = intArrayOf(5, 12, 19),
            ),
        )
        // Root ring binds 100% to bone 5; tip ring binds 100% to bone 19.
        assertEquals(5, mesh.jointIndices[0])
        assertEquals(1f, mesh.jointWeights[0], 1e-5f)

        val last = mesh.vertexCount - 1
        assertEquals(19, mesh.jointIndices[last * 4 + 1])
        assertEquals(1f, mesh.jointWeights[last * 4 + 1], 1e-5f)

        for (v in 0 until mesh.vertexCount) {
            val sum = mesh.jointWeights[v * 4] +
                mesh.jointWeights[v * 4 + 1] +
                mesh.jointWeights[v * 4 + 2] +
                mesh.jointWeights[v * 4 + 3]
            assertTrue(abs(sum - 1f) < 1e-5f, "Skin weights must sum to 1 (got $sum)")
        }
    }

    @Test
    fun buildClusterCombinesMultipleStrandsIntoSingleBatchedMesh() {
        val s1 = RibbonStrandSpec(floatArrayOf(0f, 1f, 0f, 0f, 0f, 0f), segments = 4)
        val s2 = RibbonStrandSpec(floatArrayOf(0.2f, 1f, 0f, 0.2f, 0f, 0f), segments = 6)
        val m1 = SplineRibbonBuilder.buildStrand(s1)
        val m2 = SplineRibbonBuilder.buildStrand(s2)
        val combined = SplineRibbonBuilder.buildCluster(listOf(s1, s2))
        assertEquals(m1.vertexCount + m2.vertexCount, combined.vertexCount)
        assertEquals(m1.triangleCount + m2.triangleCount, combined.triangleCount)
    }
}
