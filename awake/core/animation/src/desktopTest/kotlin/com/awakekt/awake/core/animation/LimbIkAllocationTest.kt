/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test

/** Solving Two-Bone, FABRIK, CCD, LookAt, FootPlacement, and masked/additive blends allocates nothing. */
class LimbIkAllocationTest {
    private val bones = List(5) { i ->
        Bone(
            translation = if (i == 0) Vec3f(0f, 0f, 0f) else Vec3f(0f, 0.5f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3f(1f, 1f, 1f),
            matrix = null,
            children = if (i < 4) listOf(i + 1) else emptyList(),
            name = "joint_$i",
        )
    }
    private val skeleton = Skeleton(bones, roots = listOf(0))
    private val skin = Skin(
        joints = List(5) { it },
        inverseBindMatrices = List(5) { i -> Mat4().apply { m13 = -i * 0.5f } },
    )

    @Test
    fun solvingTwoBoneFabrikAndCcdEveryFrameAllocatesNothing() {
        val twoBone = TwoBoneIkSolver(skeleton, 0, 1, 2)
        val fabrik = FabrikIkSolver(
            skeleton,
            List(5) { it },
            FabrikIkConfig(maxIterations = 10, tolerance = 1e-3f, maxBendRadians = 1.2f),
        )
        val ccd = CcdIkSolver(
            skeleton,
            List(5) { it },
            CcdIkConfig(maxIterations = 12, tolerance = 1e-3f, dampingFactor = 0.8f),
            constraints = listOf(
                IkJointConstraint.Cone(1.1f),
                IkJointConstraint.Hinge(Vec3f(0f, 0f, 1f), 0f, 2.2f),
                IkJointConstraint.Hinge(Vec3f(0f, 0f, 1f), -1.5f, 1.5f),
                IkJointConstraint.None,
            ),
        )

        val lookAt = LookAtIkSolver(skeleton, listOf(1, 2, 3), LookAtIkConfig(aimAxis = BoneAxis.PosZ))
        val mask = BoneMask.fromSubtree(skeleton, rootBone = 2)
        val overlayPose = AnimationPose(skeleton)
        val refPose = AnimationPose(skeleton)

        val pose = AnimationPose(skeleton)
        val palette = FloatArray(skin.joints.size * 16)
        val target = Vec3f()
        val pole = Vec3f(0f, 0.8f, 1.5f)
        val endRot = Quat(0f, 0f, 0f, 1f)
        val outPos = Vec3f()

        fun frames(count: Int) = repeat(count) { frame ->
            val t = frame * 0.04f
            pose.resetToBindPose()
            when (frame % 4) {
                0 -> {
                    target.set(sin(t) * 0.4f, 0.65f + cos(t) * 0.2f, 0.25f)
                    twoBone.solve(pose, target, poleTarget = pole, targetRotation = endRot, weight = 0.85f)
                    twoBone.boneWorldPosition(2, outPos)
                }
                1 -> {
                    target.set(sin(t) * 0.9f, 1.2f + cos(t) * 0.4f, sin(t * 0.5f) * 0.5f)
                    fabrik.solve(pose, target, poleTarget = pole, weight = 1f)
                    fabrik.boneWorldPosition(4, outPos)
                }
                2 -> {
                    target.set(-0.6f + sin(t) * 0.3f, 1.1f + cos(t) * 0.3f, 0.2f)
                    ccd.solve(pose, target, weight = 0.9f)
                    ccd.boneWorldPosition(4, outPos)
                }
                else -> {
                    target.set(sin(t) * 1.5f, 1.4f, 2.2f)
                    lookAt.solve(pose, target, weight = 1f)
                    pose.blendMasked(overlayPose, mask, 0.5f)
                    pose.blendAdditive(overlayPose, refPose, 0.3f, mask)
                }
            }
            pose.jointPalette(skin, palette)
        }

        frames(WARMUP_FRAMES)
        assertAllocatesNothing(
            readAllocation(MEASURED_FRAMES) { frames(MEASURED_FRAMES) },
            "Two-Bone / FABRIK / CCD / LookAt / blendMasked / blendAdditive",
        )
    }

    @Test
    fun footPlacementSolverAllocatesNothingEveryFrame() {
        val biped = Skeleton(
            bones = listOf(
                Bone(Vec3f(0f, 1.0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(1, 4), "Hips"),
                Bone(Vec3f(-0.15f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(2), "LeftUpperLeg"),
                Bone(Vec3f(0f, -0.5f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(3), "LeftLowerLeg"),
                Bone(Vec3f(0f, -0.5f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "LeftFoot"),
                Bone(Vec3f(0.15f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(5), "RightUpperLeg"),
                Bone(Vec3f(0f, -0.5f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(6), "RightLowerLeg"),
                Bone(Vec3f(0f, -0.5f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "RightFoot"),
            ),
            roots = listOf(0),
        )
        val solver = FootPlacementSolver(biped, 0, listOf(1, 2, 3), listOf(4, 5, 6))
        val pose = AnimationPose(biped)
        val left = FootTarget(groundY = 0.05f, groundNormal = Vec3f(0f, 1f, 0f), hasGroundHit = true)
        val right = FootTarget(groundY = -0.10f, groundNormal = Vec3f(0f, 1f, 0f), hasGroundHit = true)
        val leftPole = Vec3f(-0.15f, 0.5f, 1f)
        val rightPole = Vec3f(0.15f, 0.5f, 1f)
        val outPos = Vec3f()

        fun frames(count: Int) = repeat(count) { frame ->
            val t = frame * 0.05f
            pose.resetToBindPose()
            left.groundY = 0.08f * sin(t)
            right.groundY = -0.08f * sin(t)
            left.groundNormal.set(-0.25f * sin(t), 0.968f, 0f)
            right.groundNormal.set(-0.25f * sin(t), 0.968f, 0f)
            solver.solve(pose, left, right, leftPole, rightPole, deltaSeconds = 1f / 60f, weight = 1f)
            solver.leftBoneWorldPosition(2, outPos)
            solver.rightBoneWorldPosition(2, outPos)
        }

        frames(WARMUP_FRAMES)
        assertAllocatesNothing(
            readAllocation(MEASURED_FRAMES) { frames(MEASURED_FRAMES) },
            "FootPlacementSolver",
        )
    }

    private companion object {
        const val WARMUP_FRAMES = 2_000
        const val MEASURED_FRAMES = 600
    }
}
