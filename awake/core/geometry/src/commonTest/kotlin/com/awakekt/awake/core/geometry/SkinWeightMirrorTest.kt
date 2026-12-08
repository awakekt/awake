/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SkinWeightMirrorTest {
    @Test
    fun auditDetectsBrokenClavicleAndMirrorRestoresFullSymmetryBitIdentically() {
        val jointPairs = mapOf(
            JOINT_CLAVICLE_L to JOINT_CLAVICLE_R,
            JOINT_ARM_L to JOINT_ARM_R,
        )
        // Build a symmetric torso+shoulders+arms skinned mesh, then intentionally break the
        // negative-X side (right clavicle missing weights: reassigned directly to chest/arm).
        val broken = buildSymmetricUpperBody(breakNegativeClavicle = true)

        val before = broken.auditSkinWeightSymmetry(jointPairs, toleranceRatio = 0.25f)
        assertFalse(before.isSymmetric, "Expected asymmetric clavicle to fail symmetry audit")
        val clavicleMismatch = before.mismatches.firstOrNull {
            it.leftJoint == JOINT_CLAVICLE_L && it.rightJoint == JOINT_CLAVICLE_R
        }
        assertTrue(clavicleMismatch != null, "Expected clavicle mismatch in ${before.mismatches}")
        assertTrue(clavicleMismatch.leftVertexCount > 0, "Expected positive left clavicle vertex count")
        assertEquals(0, clavicleMismatch.rightVertexCount, "Expected missing right clavicle weights")
        // Broken right clavicle creates direct chest <-> right-arm bridge triangles!
        val chestToRightArmBridge = before.directBridgeCounts[JOINT_CHEST to JOINT_ARM_R] ?: 0
        assertTrue(
            chestToRightArmBridge > 0,
            "Expected direct chest->rightArm bridge triangles when right clavicle weights are missing",
        )

        // Mirror authoritative positive-X side (+X = left) onto negative-X side (-X = right).
        val fixed = broken.mirrorSkinWeights(
            jointPairs = jointPairs,
            sourceSide = MirrorSide.Positive,
            axis = MirrorAxis.X,
            centerTolerance = 1e-3f,
            maxMatchDistance = 0.05f,
        )

        val after = fixed.auditSkinWeightSymmetry(jointPairs, toleranceRatio = 0.01f)
        assertTrue(after.isSymmetric, "Expected 100% L/R symmetry after mirroring, got ${after.mismatches}")
        assertTrue(after.mismatches.isEmpty())
        assertEquals(0, after.directBridgeCounts[JOINT_CHEST to JOINT_ARM_R] ?: 0)
        assertEquals(
            after.directBridgeCounts[JOINT_CHEST to JOINT_CLAVICLE_L],
            after.directBridgeCounts[JOINT_CHEST to JOINT_CLAVICLE_R],
        )

        // Verify indices and every non-skin attribute (Position, Normal, Color, Uv) are bit-identical!
        assertTrue(broken.indices.contentEquals(fixed.indices), "Indices must remain bit-identical")
        assertEquals(broken.format, fixed.format)
        val stride = fixed.format.strideFloats
        val jOff = fixed.format.floatOffsetOf(VertexSemantic.JointIndices)
        val wOff = fixed.format.floatOffsetOf(VertexSemantic.JointWeights)
        val vertCount = fixed.vertices.size / stride
        for (v in 0 until vertCount) {
            val base = v * stride
            for (c in 0 until stride) {
                val isSkinSlot = c in jOff until (jOff + 4) || c in wOff until (wOff + 4)
                if (!isSkinSlot) {
                    assertEquals(
                        broken.vertices[base + c].toRawBits(),
                        fixed.vertices[base + c].toRawBits(),
                        "Non-skin float at vertex $v offset $c must be bit-identical",
                    )
                }
            }
        }
    }

    @Test
    fun mirrorLeavesCenterPlaneAndUnmatchedVerticesUntouched() {
        val fmt = VertexFormat.PositionNormalColorUvSkin
        val verts = InterleavedVertices(fmt, 4)
        // v0: center plane (x = 0) weighted to chest.
        putSkinnedVertex(verts, 0, 0f, 1.0f, 0f, JOINT_CHEST, 1f)
        // v1: positive side (+0.5, 1.0, 0) weighted to left arm.
        putSkinnedVertex(verts, 1, 0.5f, 1.0f, 0f, JOINT_ARM_L, 1f)
        // v2: symmetric negative side (-0.5, 1.0, 0) initially broken (weighted to chest).
        putSkinnedVertex(verts, 2, -0.5f, 1.0f, 0f, JOINT_CHEST, 1f)
        // v3: asymmetric protruding pouch on negative side (-1.5, 1.0, 0) with NO match within 0.05.
        putSkinnedVertex(verts, 3, -1.5f, 1.0f, 0f, JOINT_ACCESSORY, 1f)

        val mesh = verts.build(intArrayOf(0, 1, 2, 0, 2, 3))
        val mirrored = mesh.mirrorSkinWeights(
            jointPairs = mapOf(JOINT_ARM_L to JOINT_ARM_R),
            sourceSide = MirrorSide.Positive,
            axis = MirrorAxis.X,
            centerTolerance = 1e-3f,
            maxMatchDistance = 0.05f,
        )

        val stride = fmt.strideFloats
        val jOff = fmt.floatOffsetOf(VertexSemantic.JointIndices)
        assertEquals(JOINT_CHEST, mirrored.vertices[0 * stride + jOff].toRawBits(), "Center vertex must stay untouched")
        assertEquals(JOINT_ARM_L, mirrored.vertices[1 * stride + jOff].toRawBits(), "Source vertex must stay untouched")
        assertEquals(JOINT_ARM_R, mirrored.vertices[2 * stride + jOff].toRawBits(), "Matched target must swap to right arm")
        assertEquals(
            JOINT_ACCESSORY,
            mirrored.vertices[3 * stride + jOff].toRawBits(),
            "Unmatched vertex outside maxMatchDistance must stay untouched",
        )
    }

    @Test
    fun mirrorSupportsNegativeSourceSideAndAlternateAxes() {
        val fmt = VertexFormat.PositionNormalColorUvSkin
        val verts = InterleavedVertices(fmt, 2)
        putSkinnedVertex(verts, 0, 0f, 0f, -0.4f, JOINT_ARM_R, 1f)
        putSkinnedVertex(verts, 1, 0f, 0f, +0.4f, JOINT_CHEST, 1f)
        val mesh = verts.build(intArrayOf(0, 1, 0))

        val mirrored = mesh.mirrorSkinWeights(
            jointPairs = mapOf(JOINT_ARM_L to JOINT_ARM_R),
            sourceSide = MirrorSide.Negative,
            axis = MirrorAxis.Z,
        )
        val stride = fmt.strideFloats
        val jOff = fmt.floatOffsetOf(VertexSemantic.JointIndices)
        assertEquals(JOINT_ARM_R, mirrored.vertices[0 * stride + jOff].toRawBits())
        assertEquals(JOINT_ARM_L, mirrored.vertices[1 * stride + jOff].toRawBits())
    }

    private companion object {
        const val JOINT_CHEST = 0
        const val JOINT_CLAVICLE_L = 1
        const val JOINT_ARM_L = 2
        const val JOINT_CLAVICLE_R = 3
        const val JOINT_ARM_R = 4
        const val JOINT_ACCESSORY = 5

        fun putSkinnedVertex(
            verts: InterleavedVertices,
            idx: Int,
            x: Float,
            y: Float,
            z: Float,
            joint0: Int,
            w0: Float,
            joint1: Int = 0,
            w1: Float = 0f,
        ) {
            verts.put(idx, VertexSemantic.Position, x, y, z)
            verts.put(idx, VertexSemantic.Normal, 0f, 0f, 1f)
            verts.put(idx, VertexSemantic.Color, 0.9f, 0.8f, 0.7f)
            verts.put(idx, VertexSemantic.Uv, x * 0.5f + 0.5f, y * 0.5f)
            verts.put(
                idx,
                VertexSemantic.JointIndices,
                Float.fromBits(joint0),
                Float.fromBits(joint1),
                Float.fromBits(0),
                Float.fromBits(0),
            )
            verts.put(idx, VertexSemantic.JointWeights, w0, w1, 0f, 0f)
        }

        /**
         * Builds a symmetric 7-column x 3-row quad strip spanning x in [-0.9, +0.9].
         *
         * Columns map `x = 0.0` to chest, `x = +/-0.3` to left/right clavicle (or broken to chest
         * on the negative side), and `x = +/-0.6, +/-0.9` to left/right arm.
         */
        fun buildSymmetricUpperBody(breakNegativeClavicle: Boolean): MeshGeometry {
            val xs = floatArrayOf(-0.9f, -0.6f, -0.3f, 0.0f, 0.3f, 0.6f, 0.9f)
            val ys = floatArrayOf(0.8f, 1.0f, 1.2f)
            val cols = xs.size
            val rows = ys.size
            val fmt = VertexFormat.PositionNormalColorUvSkin
            val verts = InterleavedVertices(fmt, cols * rows)
            for (r in 0 until rows) {
                for (c in 0 until cols) {
                    val x = xs[c]
                    val y = ys[r]
                    val idx = r * cols + c
                    val qw = when (c) {
                        0, 1 -> QuadWeight(JOINT_ARM_R, 1f, 0, 0f)
                        2 -> if (breakNegativeClavicle) {
                            QuadWeight(JOINT_CHEST, 0.8f, JOINT_ARM_R, 0.2f)
                        } else {
                            QuadWeight(JOINT_CLAVICLE_R, 0.75f, JOINT_CHEST, 0.25f)
                        }
                        3 -> QuadWeight(JOINT_CHEST, 1f, 0, 0f)
                        4 -> QuadWeight(JOINT_CLAVICLE_L, 0.75f, JOINT_CHEST, 0.25f)
                        else -> QuadWeight(JOINT_ARM_L, 1f, 0, 0f)
                    }
                    putSkinnedVertex(verts, idx, x, y, 0.1f, qw.j0, qw.w0, qw.j1, qw.w1)
                }
            }
            val indices = IntArray((rows - 1) * (cols - 1) * 6)
            var p = 0
            for (r in 0 until rows - 1) {
                for (c in 0 until cols - 1) {
                    val a = r * cols + c
                    val b = a + 1
                    val d = (r + 1) * cols + c
                    val e = d + 1
                    indices[p++] = a; indices[p++] = b; indices[p++] = e
                    indices[p++] = a; indices[p++] = e; indices[p++] = d
                }
            }
            return verts.build(indices)
        }

        data class QuadWeight(val j0: Int, val w0: Float, val j1: Int, val w1: Float)
    }
}
