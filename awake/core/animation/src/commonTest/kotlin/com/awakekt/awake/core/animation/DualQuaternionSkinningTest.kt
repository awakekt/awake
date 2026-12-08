/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.inverse
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DualQuaternionSkinningTest {
    @Test
    fun matrixRoundTripPreservesRotationAndTranslation() {
        val rot = Quat(0.25f, -0.55f, 0.35f, 0.71589106f).also { q ->
            val len = sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w)
            q.x /= len
            q.y /= len
            q.z /= len
            q.w /= len
        }
        val trans = Vec3f(1.25f, -0.75f, 2.40f)
        val m = Mat4().setTrs(trans, rot, Vec3f.ONE)

        val slot = FloatArray(DualQuaternionSkinning.MATRIX_SLOT_FLOATS)
        DualQuaternionSkinning.encodeMatrixSlot(m.data, 0, slot, 0)
        assertTrue(DualQuaternionSkinning.isDualQuaternionMatrixSlot(slot, 0))
        assertFalse(DualQuaternionSkinning.isDualQuaternionMatrixSlot(m.data, 0))
        // c3.xyz preserves raw translation for fast joint-position lookups.
        assertEquals(trans.x, slot[12], 1e-4f)
        assertEquals(trans.y, slot[13], 1e-4f)
        assertEquals(trans.z, slot[14], 1e-4f)
        assertEquals(-1f, slot[15], 1e-6f)

        val decoded = FloatArray(DualQuaternionSkinning.MATRIX_SLOT_FLOATS)
        DualQuaternionSkinning.decodeMatrixSlotToMatrix(slot, 0, decoded, 0)
        for (i in 0 until 16) {
            assertEquals(m.data[i], decoded[i], 1e-4f, "Mismatch at matrix index $i")
        }
    }

    @Test
    fun dqsPreservesCylinderVolumeUnderLargeTwistWhereLbsCollapses() {
        val (pose, skin) = buildTwistedCylinderPose(twistDegrees = 160.0)
        val lbsPalette = pose.jointPalette(skin, SkinningMode.Linear)
        val dqsCompact = pose.dualQuaternionPalette(skin)
        val dqsMatrixSlot = pose.jointPalette(skin, SkinningMode.DualQuaternion)
        assertEquals(2 * DualQuaternionSkinning.FLOATS_PER_JOINT, dqsCompact.size)
        assertEquals(2 * DualQuaternionSkinning.MATRIX_SLOT_FLOATS, dqsMatrixSlot.size)

        val seamPos = Vec3f(0.25f, 0.5f, 0f)
        val seamNormal = Vec3f(1f, 0f, 0f)

        // LBS shrinks radius to 0.25 * cos(80 deg) ~= 0.043m (83% volume collapse!).
        val lbsPos = skinLbs(seamPos, 0, 1, 0.5f, 0.5f, lbsPalette)
        val lbsRadius = sqrt(lbsPos.x * lbsPos.x + lbsPos.z * lbsPos.z)
        assertTrue(lbsRadius < 0.06f, "Expected LBS candy-wrapper collapse, got lbsRadius=$lbsRadius")

        // DQS preserves exact 0.25m radius and unit normal!
        val dqsPos = Vec3f()
        val dqsNorm = Vec3f()
        DualQuaternionSkinning.skinVertex(
            seamPos, seamNormal, 0, 1, 0, 0, 0.5f, 0.5f, 0f, 0f,
            dqsCompact, DualQuaternionSkinning.FLOATS_PER_JOINT, dqsPos, dqsNorm,
        )
        assertEquals(0.25f, sqrt(dqsPos.x * dqsPos.x + dqsPos.z * dqsPos.z), 1e-3f)
        assertEquals(1f, sqrt(dqsNorm.x * dqsNorm.x + dqsNorm.y * dqsNorm.y + dqsNorm.z * dqsNorm.z), 1e-4f)

        // GPU 16-float matrix-slot DQS matches compact 8-float DQS and Skin.jointTransform!
        val dqsSlotPos = Vec3f()
        DualQuaternionSkinning.skinVertex(
            seamPos, null, 0, 1, 0, 0, 0.5f, 0.5f, 0f, 0f,
            dqsMatrixSlot, DualQuaternionSkinning.MATRIX_SLOT_FLOATS, dqsSlotPos,
        )
        assertEquals(dqsPos.x, dqsSlotPos.x, 1e-5f)
        assertEquals(dqsPos.y, dqsSlotPos.y, 1e-5f)
        assertEquals(dqsPos.z, dqsSlotPos.z, 1e-5f)

        val worldMatLbs = assertNotNull(skin.jointTransform(lbsPalette, 1))
        val worldMatDqs = assertNotNull(skin.jointTransform(dqsMatrixSlot, 1))
        for (i in 0 until 16) assertEquals(worldMatLbs.data[i], worldMatDqs.data[i], 1e-4f)
    }

    private fun buildTwistedCylinderPose(twistDegrees: Double): Pair<AnimationPose, Skin> {
        val bones = listOf(
            Bone(Vec3f.ZERO, Quat.IDENTITY, Vec3f.ONE, null, listOf(1), "Forearm"),
            Bone(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "Wrist"),
        )
        val skeleton = Skeleton(bones, roots = listOf(0))
        val inv0 = Mat4()
        val inv1 = Mat4().setTrs(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f.ONE).inverse()!!
        val skin = Skin(joints = listOf(0, 1), inverseBindMatrices = listOf(inv0, inv1))
        val pose = AnimationPose(skeleton)
        val rad = (twistDegrees * PI / 180.0).toFloat()
        pose.setBoneTransform(1, Vec3f(0f, 1f, 0f), Quat(0f, sin(rad * 0.5f), 0f, cos(rad * 0.5f)))
        return pose to skin
    }

    @Test
    fun shortestArcAntipodalityPreventsCancellationWhenOppositeHemisphereQuatsBlend() {
        val pal = FloatArray(2 * DualQuaternionSkinning.FLOATS_PER_JOINT)
        // Joint 0: identity + translation (0, 0, 0).
        pal[3] = 1f
        // Joint 1: antipodal identity (-0, -0, -0, -1) representing the EXACT same rotation with opposite sign!
        pal[11] = -1f

        val outPos = Vec3f()
        DualQuaternionSkinning.skinVertex(
            position = Vec3f(1f, 2f, 3f),
            normal = null,
            joint0 = 0,
            joint1 = 1,
            joint2 = 0,
            joint3 = 0,
            weight0 = 0.5f,
            weight1 = 0.5f,
            weight2 = 0f,
            weight3 = 0f,
            palette = pal,
            outPosition = outPos,
        )
        assertEquals(1f, outPos.x, 1e-5f)
        assertEquals(2f, outPos.y, 1e-5f)
        assertEquals(3f, outPos.z, 1e-5f)
    }

    private fun skinLbs(p: Vec3f, j0: Int, j1: Int, w0: Float, w1: Float, pal: FloatArray): Vec3f {
        val m0 = j0 * 16
        val m1 = j1 * 16
        val x0 = pal[m0] * p.x + pal[m0 + 4] * p.y + pal[m0 + 8] * p.z + pal[m0 + 12]
        val y0 = pal[m0 + 1] * p.x + pal[m0 + 5] * p.y + pal[m0 + 9] * p.z + pal[m0 + 13]
        val z0 = pal[m0 + 2] * p.x + pal[m0 + 6] * p.y + pal[m0 + 10] * p.z + pal[m0 + 14]
        val x1 = pal[m1] * p.x + pal[m1 + 4] * p.y + pal[m1 + 8] * p.z + pal[m1 + 12]
        val y1 = pal[m1 + 1] * p.x + pal[m1 + 5] * p.y + pal[m1 + 9] * p.z + pal[m1 + 13]
        val z1 = pal[m1 + 2] * p.x + pal[m1 + 6] * p.y + pal[m1 + 10] * p.z + pal[m1 + 14]
        return Vec3f(x0 * w0 + x1 * w1, y0 * w0 + y1 * w1, z0 * w0 + z1 * w1)
    }
}
