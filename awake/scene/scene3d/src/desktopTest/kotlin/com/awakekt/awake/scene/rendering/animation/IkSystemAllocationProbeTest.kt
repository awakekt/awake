/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.rendering.animation

import com.awakekt.awake.core.animation.Bone
import com.awakekt.awake.core.animation.BoneAxis
import com.awakekt.awake.core.animation.FootPlacementSolver
import com.awakekt.awake.core.animation.FootTarget
import com.awakekt.awake.core.animation.LookAtIkConfig
import com.awakekt.awake.core.animation.LookAtIkSolver
import com.awakekt.awake.core.animation.Skeleton
import com.awakekt.awake.core.animation.Skin
import com.awakekt.awake.core.animation.TwoBoneIkSolver
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.inverse
import com.awakekt.awake.ecs.World
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [IkSystem] evaluates every enabled [IkRig] task and rewrites [SkinnedPose.jointPalette] in place,
 * allocating 0 bytes per frame once warmed up (verified under `-XX:-DoEscapeAnalysis`).
 */
class IkSystemAllocationProbeTest {
    @Test
    fun steadyStateIkSystemUpdateAllocatesNothing() {
        val skeleton = buildBipedSkeleton()
        val skin = buildSkin(skeleton)
        val world = World()
        val system = IkSystem()

        repeat(CHARACTERS) { idx ->
            val entity = world.create()
            val footSolver = FootPlacementSolver(skeleton, 0, listOf(1, 2, 3), listOf(4, 5, 6))
            val lookSolver = LookAtIkSolver(skeleton, listOf(7, 8), LookAtIkConfig(aimAxis = BoneAxis.PosZ))
            val armSolver = TwoBoneIkSolver(skeleton, 9, 10, 11)
            val rig = IkRig(
                skeleton = skeleton,
                skin = skin,
                tasks = mutableListOf(
                    IkTask.FootPlacement(
                        solver = footSolver,
                        leftTarget = FootTarget(groundY = 0.05f, hasGroundHit = true),
                        rightTarget = FootTarget(groundY = -0.05f, hasGroundHit = true),
                        leftPole = Vec3f(-0.15f, 0.5f, 1f),
                        rightPole = Vec3f(0.15f, 0.5f, 1f),
                    ),
                    IkTask.LookAt(
                        solver = lookSolver,
                        targetPosition = Vec3f(0.4f * (idx % 3 - 1), 1.6f, 2f),
                    ),
                    IkTask.TwoBone(
                        solver = armSolver,
                        targetPosition = Vec3f(0.45f, 1.3f, 0.35f),
                        poleTarget = Vec3f(0.4f, 1.2f, -1f),
                    ),
                ),
            )
            world.add(entity, rig)
            world.add(entity, SkinnedPose(FloatArray(skin.joints.size * 16)))
        }

        repeat(WARMUP_FRAMES) { system.update(world, STEP) }

        val quietest = (1..WINDOWS).minOf {
            val start = allocated()
            repeat(MEASURED_FRAMES) { system.update(world, STEP) }
            allocated() - start
        }
        assertEquals(0L, quietest / MEASURED_FRAMES, "IkSystem bytes allocated per frame")
    }

    private fun buildBipedSkeleton(): Skeleton = Skeleton(
        bones = listOf(
            Bone(Vec3f(0f, 1.0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(1, 4, 7), "Hips"),
            Bone(Vec3f(-0.15f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(2), "LeftUpperLeg"),
            Bone(Vec3f(0f, -0.5f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(3), "LeftLowerLeg"),
            Bone(Vec3f(0f, -0.5f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "LeftFoot"),
            Bone(Vec3f(0.15f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(5), "RightUpperLeg"),
            Bone(Vec3f(0f, -0.5f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(6), "RightLowerLeg"),
            Bone(Vec3f(0f, -0.5f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "RightFoot"),
            Bone(Vec3f(0f, 0.4f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(8, 9), "Spine"),
            Bone(Vec3f(0f, 0.3f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "Head"),
            Bone(Vec3f(0.2f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(10), "RightUpperArm"),
            Bone(Vec3f(0.3f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(11), "RightLowerArm"),
            Bone(Vec3f(0.3f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "RightHand"),
        ),
        roots = listOf(0),
    )

    private fun buildSkin(skeleton: Skeleton): Skin {
        val globals = Array(skeleton.bones.size) { Mat4() }
        fun visit(bone: Int, parent: Mat4?) {
            val local = skeleton.bones[bone].localTransform()
            globals[bone] = if (parent == null) local else Mat4.multiplyColumnMajor(parent, local)
            skeleton.bones[bone].children.forEach { visit(it, globals[bone]) }
        }
        skeleton.roots.forEach { visit(it, null) }
        val joints = skeleton.bones.indices.toList()
        return Skin(joints, joints.map { requireNotNull(globals[it].inverse()) })
    }

    private val threadBean = ManagementFactory.getThreadMXBean() as ThreadMXBean
    private fun allocated(): Long = threadBean.currentThreadAllocatedBytes

    private companion object {
        const val CHARACTERS = 16
        const val STEP = 1f / 60f
        const val WARMUP_FRAMES = 300
        const val MEASURED_FRAMES = 600
        const val WINDOWS = 4
    }
}
