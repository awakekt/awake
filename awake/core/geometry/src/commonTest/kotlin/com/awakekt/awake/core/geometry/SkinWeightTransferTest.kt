/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.geometry

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SkinWeightTransferTest {
    @Test
    fun transfersWeightsFromRiggedReferenceToStaticArmorShell() {
        val body = buildSkinnedTube(radius = 0.25f, rings = 8, sectors = 12, rigidSplit = false)
        val armorShell = buildStaticTube(radius = 0.30f, rings = 6, sectors = 10)

        val skinnedArmor = armorShell.transferSkinWeights(
            reference = body,
            config = SkinWeightTransferConfig(blendNeighbors = 3, smoothingIterations = 1),
        )

        assertEquals(VertexFormat.PositionNormalColorUvSkin, skinnedArmor.format)
        assertEquals(armorShell.indices.size, skinnedArmor.indices.size)
        val stride = skinnedArmor.format.strideFloats
        val posOff = skinnedArmor.format.floatOffsetOf(VertexSemantic.Position)
        val jOff = skinnedArmor.format.floatOffsetOf(VertexSemantic.JointIndices)
        val wOff = skinnedArmor.format.floatOffsetOf(VertexSemantic.JointWeights)
        val vCount = skinnedArmor.vertices.size / stride

        var checkedBottom = 0
        var checkedTop = 0
        var checkedMid = 0
        for (v in 0 until vCount) {
            val base = v * stride
            val y = skinnedArmor.vertices[base + posOff + 1]
            var wSum = 0f
            var w0 = 0f
            var w1 = 0f
            for (s in 0 until 4) {
                val j = skinnedArmor.vertices[base + jOff + s].toRawBits()
                val w = skinnedArmor.vertices[base + wOff + s]
                wSum += w
                if (j == 0) w0 += w
                if (j == 1) w1 += w
            }
            assertEquals(1f, wSum, 1e-4f, "Weights must sum to 1 at vertex $v")
            when {
                y < 0.05f -> {
                    assertTrue(w0 > 0.85f, "Bottom armor vertex should follow joint 0, got w0=$w0")
                    checkedBottom++
                }
                y > 0.95f -> {
                    assertTrue(w1 > 0.85f, "Top armor vertex should follow joint 1, got w1=$w1")
                    checkedTop++
                }
                y in 0.45f..0.55f -> {
                    assertTrue(w0 in 0.30f..0.70f && w1 in 0.30f..0.70f, "Mid vertex should blend joints 0 and 1: w0=$w0 w1=$w1")
                    checkedMid++
                }
            }
        }
        assertTrue(checkedBottom > 0 && checkedTop > 0 && checkedMid > 0)
    }

    @Test
    fun smoothSkinWeightsSoftensRigidSeamWhileKeepingUvSplitsIdentical() {
        // Build a rigged tube with a harsh 1-bone rigid split at y=0.5 AND duplicated UV seam column (s=0 and s=sectors)!
        val rigid = buildSkinnedTube(radius = 0.25f, rings = 8, sectors = 10, rigidSplit = true)
        val smoothed = rigid.smoothSkinWeights(iterations = 3, strength = 0.6f)

        val stride = smoothed.format.strideFloats
        val posOff = smoothed.format.floatOffsetOf(VertexSemantic.Position)
        val jOff = smoothed.format.floatOffsetOf(VertexSemantic.JointIndices)
        val wOff = smoothed.format.floatOffsetOf(VertexSemantic.JointWeights)
        val vCount = smoothed.vertices.size / stride

        var multiBoneNearSeam = 0
        val cols = 11 // sectors + 1 (duplicated UV seam at col 0 and col 10)
        for (r in 0..8) {
            val seamA = r * cols
            val seamB = r * cols + 10
            // UV-split coincident vertices MUST have identical smoothed weights so seams never crack!
            for (s in 0 until 4) {
                assertEquals(
                    smoothed.vertices[seamA * stride + jOff + s].toRawBits(),
                    smoothed.vertices[seamB * stride + jOff + s].toRawBits(),
                    "Seam split vertices at ring $r must share identical joint indices",
                )
                assertEquals(
                    smoothed.vertices[seamA * stride + wOff + s],
                    smoothed.vertices[seamB * stride + wOff + s],
                    1e-5f,
                    "Seam split vertices at ring $r must share identical weights",
                )
            }
        }

        for (v in 0 until vCount) {
            val base = v * stride
            val y = smoothed.vertices[base + posOff + 1]
            var wSum = 0f
            var nonZero = 0
            for (s in 0 until 4) {
                val w = smoothed.vertices[base + wOff + s]
                wSum += w
                if (w > 0.05f) nonZero++
            }
            assertEquals(1f, wSum, 1e-4f)
            if (y in 0.35f..0.65f && nonZero >= 2) multiBoneNearSeam++
        }
        assertTrue(
            multiBoneNearSeam >= cols * 2,
            "Expected rigid joint seam to soften into >=2 bone weights, got $multiBoneNearSeam",
        )
    }

    private companion object {
        fun buildSkinnedTube(radius: Float, rings: Int, sectors: Int, rigidSplit: Boolean): MeshGeometry {
            val fmt = VertexFormat.PositionNormalColorUvSkin
            val stride = fmt.strideFloats
            val cols = sectors + 1
            val verts = FloatArray((rings + 1) * cols * stride)
            for (r in 0..rings) {
                val y = r.toFloat() / rings
                val w1 = if (rigidSplit) {
                    if (y >= 0.5f) 1f else 0f
                } else {
                    y
                }
                val w0 = 1f - w1
                for (s in 0..sectors) {
                    val a = (s.toFloat() / sectors) * (2.0 * PI).toFloat()
                    val nx = cos(a)
                    val nz = sin(a)
                    val base = (r * cols + s) * stride
                    verts[base] = nx * radius
                    verts[base + 1] = y
                    verts[base + 2] = nz * radius
                    verts[base + 3] = nx
                    verts[base + 4] = 0f
                    verts[base + 5] = nz
                    verts[base + 6] = 1f
                    verts[base + 7] = 1f
                    verts[base + 8] = 1f
                    verts[base + 9] = s.toFloat() / sectors
                    verts[base + 10] = y
                    verts[base + 11] = Float.fromBits(0)
                    verts[base + 12] = Float.fromBits(1)
                    verts[base + 13] = Float.fromBits(0)
                    verts[base + 14] = Float.fromBits(0)
                    verts[base + 15] = w0
                    verts[base + 16] = w1
                    verts[base + 17] = 0f
                    verts[base + 18] = 0f
                }
            }
            return MeshGeometry(verts, buildTubeIndices(rings, sectors), fmt)
        }

        fun buildStaticTube(radius: Float, rings: Int, sectors: Int): MeshGeometry {
            val fmt = VertexFormat.PositionNormalColorUv
            val stride = fmt.strideFloats
            val cols = sectors + 1
            val verts = FloatArray((rings + 1) * cols * stride)
            for (r in 0..rings) {
                val y = r.toFloat() / rings
                for (s in 0..sectors) {
                    val a = (s.toFloat() / sectors) * (2.0 * PI).toFloat()
                    val nx = cos(a)
                    val nz = sin(a)
                    val base = (r * cols + s) * stride
                    verts[base] = nx * radius
                    verts[base + 1] = y
                    verts[base + 2] = nz * radius
                    verts[base + 3] = nx
                    verts[base + 4] = 0f
                    verts[base + 5] = nz
                    verts[base + 6] = 0.8f
                    verts[base + 7] = 0.85f
                    verts[base + 8] = 0.9f
                    verts[base + 9] = s.toFloat() / sectors
                    verts[base + 10] = y
                }
            }
            return MeshGeometry(verts, buildTubeIndices(rings, sectors), fmt)
        }

        fun buildTubeIndices(rings: Int, sectors: Int): IntArray {
            val cols = sectors + 1
            val idx = IntArray(rings * sectors * 6)
            var p = 0
            for (r in 0 until rings) {
                for (s in 0 until sectors) {
                    val a = r * cols + s
                    val b = a + 1
                    val c = (r + 1) * cols + s
                    val d = c + 1
                    idx[p++] = a; idx[p++] = c; idx[p++] = b
                    idx[p++] = b; idx[p++] = c; idx[p++] = d
                }
            }
            return idx
        }
    }
}
