/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test

/** Live per-frame cross-skeleton retargeting allocates zero bytes on the hot path. */
class RetargeterAllocationTest {
    @Test
    fun retargetPoseEveryFrameAllocatesNothing() {
        val src = buildSimpleRig(scale = 1.0f)
        val tgt = buildSimpleRig(scale = 0.8f)
        val retargeter = AnimationRetargeter.fromProfile(src, tgt, RigProfile.Humanoid)
        val srcPose = AnimationPose(src)
        val tgtPose = AnimationPose(tgt)
        val hipsPos = Vec3f()
        val armRot = Quat()

        fun frames(count: Int) = repeat(count) { f ->
            val a = f * 0.04f
            srcPose.resetToBindPose()
            hipsPos.set(0f, 1.0f + 0.08f * sin(a), 0f)
            armRot.x = 0f
            armRot.y = 0f
            armRot.z = sin(a * 0.5f)
            armRot.w = cos(a * 0.5f)
            srcPose.setBoneTransform(0, hipsPos, src.bones[0].rotation)
            srcPose.setBoneTransform(4, src.bones[4].translation, armRot)
            retargeter.retargetPose(srcPose, tgtPose)
        }

        frames(WARMUP_FRAMES)
        assertAllocatesNothing(
            readAllocation(MEASURED_FRAMES) { frames(MEASURED_FRAMES) },
            "AnimationRetargeter.retargetPose",
        )
    }

    private companion object {
        const val WARMUP_FRAMES = 2_000
        const val MEASURED_FRAMES = 600

        fun buildSimpleRig(scale: Float): Skeleton = Skeleton(
            bones = listOf(
                Bone(Vec3f(0f, 1.0f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(1, 7, 10), "Hips"),
                Bone(Vec3f(0f, 0.25f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(2, 4), "Spine"),
                Bone(Vec3f(0f, 0.25f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(3), "Neck"),
                Bone(Vec3f(0f, 0.18f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "Head"),
                Bone(Vec3f(0.2f * scale, 0.2f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(5), "LeftUpperArm"),
                Bone(Vec3f(0.3f * scale, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(6), "LeftLowerArm"),
                Bone(Vec3f(0.25f * scale, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "LeftHand"),
                Bone(Vec3f(0.12f * scale, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(8), "LeftUpperLeg"),
                Bone(Vec3f(0f, -0.5f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(9), "LeftLowerLeg"),
                Bone(Vec3f(0f, -0.5f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "LeftFoot"),
                Bone(Vec3f(-0.12f * scale, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(11), "RightUpperLeg"),
                Bone(Vec3f(0f, -0.5f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(12), "RightLowerLeg"),
                Bone(Vec3f(0f, -0.5f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "RightFoot"),
            ),
            roots = listOf(0),
        )
    }
}
