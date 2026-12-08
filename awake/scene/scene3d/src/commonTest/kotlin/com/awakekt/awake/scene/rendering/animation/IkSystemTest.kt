/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.rendering.animation

import com.awakekt.awake.core.animation.Bone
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
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class IkSystemTest {

    @Test
    fun ikSystemSolvesTasksIntoSkinnedPosePalette() {
        val skeleton = Skeleton(
            bones = listOf(
                Bone(Vec3f(0f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(1), "root"),
                Bone(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(2), "mid"),
                Bone(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "tip"),
            ),
            roots = listOf(0),
        )
        val skin = Skin(
            joints = listOf(0, 1, 2),
            inverseBindMatrices = listOf(
                Mat4(),
                requireNotNull(Mat4.fromTrs(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f.ONE).inverse()),
                requireNotNull(Mat4.fromTrs(Vec3f(0f, 2f, 0f), Quat.IDENTITY, Vec3f.ONE).inverse()),
            ),
        )
        val solver = TwoBoneIkSolver(skeleton, 0, 1, 2)
        val lookAt = LookAtIkSolver(skeleton, listOf(2), LookAtIkConfig())
        val twoBoneTask = IkTask.TwoBone(
            solver = solver,
            targetPosition = Vec3f(0.8f, 1.1f, 0f),
            poleTarget = Vec3f(-1f, 1f, 0f),
        )
        val lookAtTask = IkTask.LookAt(
            solver = lookAt,
            targetPosition = Vec3f(0.8f, 1.1f, 2f),
        )

        val world = World()
        val entity = world.create()
        val palette = FloatArray(3 * 16)
        val skinnedPose = SkinnedPose(palette)
        world.add(entity, skinnedPose)
        world.add(entity, IkRig(skeleton, skin, mutableListOf(twoBoneTask, lookAtTask)))

        val system = IkSystem()
        system.update(world, 1f / 60f)

        val tipMat = requireNotNull(skin.jointTransform(skinnedPose.jointPalette, 2))
        assertTrue(abs(tipMat.m03 - 0.8f) < 1e-2f, "IkSystem should place tip X at 0.8, got ${tipMat.m03}")
        assertTrue(abs(tipMat.m13 - 1.1f) < 1e-2f, "IkSystem should place tip Y at 1.1, got ${tipMat.m13}")
        assertTrue(skinnedPose.jointPalette === palette, "IkSystem should write palette in place without reallocating")
    }
}
