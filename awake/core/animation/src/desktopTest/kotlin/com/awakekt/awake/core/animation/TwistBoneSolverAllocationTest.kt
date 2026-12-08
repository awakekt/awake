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

/** Hot-path swing-twist decomposition and twist-bone distribution allocate zero bytes per frame. */
class TwistBoneSolverAllocationTest {
    @Test
    fun twistBoneSolverApplyAllocatesNothingEveryFrame() {
        val skeleton = Skeleton(
            bones = listOf(
                Bone(Vec3f.ZERO, Quat.IDENTITY, Vec3f.ONE, null, listOf(1, 2), "UpperArm"),
                Bone(Vec3f(0.15f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "UpperArmTwist"),
                Bone(Vec3f(0.30f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(3, 4), "Forearm"),
                Bone(Vec3f(0.15f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "ForearmTwist"),
                Bone(Vec3f(0.30f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "Hand"),
            ),
            roots = listOf(0),
        )
        val solver = TwistBoneSolver(
            configs = listOf(
                TwistBoneConfig(sourceBoneIndex = 4, twistBoneIndex = 3, twistAxis = Vec3f.RIGHT, weight = 0.5f),
                TwistBoneConfig(sourceBoneIndex = 0, twistBoneIndex = 1, twistAxis = Vec3f.RIGHT, weight = -0.5f),
            ),
        )
        val pose = AnimationPose(skeleton)
        val rot = Quat()
        val swing = Quat()
        val twist = Quat()
        val axis = Vec3f(1f, 0f, 0f)
        val handTrans = skeleton.bones[4].translation
        val upperTrans = skeleton.bones[0].translation

        fun frames(count: Int) = repeat(count) { frame ->
            val a = frame * 0.05f
            pose.resetToBindPose()
            rot.x = sin(a * 0.5f) * 0.8f
            rot.y = cos(a * 0.3f) * 0.3f
            rot.z = sin(a * 0.2f) * 0.3f
            rot.w = cos(a * 0.5f)
            pose.setBoneTransform(4, handTrans, rot)
            pose.setBoneTransform(0, upperTrans, rot)
            swingTwistDecompose(rot, axis, swing, twist)
            solver.apply(pose)
        }

        frames(WARMUP_FRAMES)
        assertAllocatesNothing(
            readAllocation(MEASURED_FRAMES) { frames(MEASURED_FRAMES) },
            "TwistBoneSolver.apply + swingTwistDecompose",
        )
    }

    private companion object {
        const val WARMUP_FRAMES = 2_000
        const val MEASURED_FRAMES = 600
    }
}
