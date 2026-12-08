/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.rendering.animation

import com.awakekt.awake.core.animation.AnimationClip
import com.awakekt.awake.core.animation.AnimationLibrary
import com.awakekt.awake.core.animation.AnimationPlayer
import com.awakekt.awake.core.animation.Bone
import com.awakekt.awake.core.animation.DualQuaternionSkinning
import com.awakekt.awake.core.animation.Skeleton
import com.awakekt.awake.core.animation.Skin
import com.awakekt.awake.core.animation.SkinningMode
import com.awakekt.awake.core.animation.TwoBoneIkSolver
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.inverse
import com.awakekt.awake.ecs.World
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DualQuaternionSceneSystemTest {
    @Test
    fun animationSystemAndSkinnedPoseSupportDualQuaternionModeAndRuntimeToggle() {
        val bones = listOf(
            Bone(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(1), "Root"),
            Bone(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "Tip"),
        )
        val skeleton = Skeleton(bones, roots = listOf(0))
        val inv0 = Mat4().setTrs(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f.ONE).inverse()!!
        val inv1 = Mat4().setTrs(Vec3f(0f, 2f, 0f), Quat.IDENTITY, Vec3f.ONE).inverse()!!
        val skin = Skin(listOf(0, 1), listOf(inv0, inv1))

        val clip = AnimationClip(
            name = "twist",
            channels = listOf(
                com.awakekt.awake.core.animation.AnimationChannel(
                    targetBone = 1,
                    property = com.awakekt.awake.core.animation.AnimationProperty.Rotation,
                    sampler = com.awakekt.awake.core.animation.AnimationSampler(
                        times = floatArrayOf(0f, 1f),
                        values = floatArrayOf(
                            0f,
                            0f,
                            0f,
                            1f,
                            0f,
                            sin((PI * 0.4).toFloat()),
                            0f,
                            cos((PI * 0.4).toFloat()),
                        ),
                        componentsPerKeyframe = 4,
                    ),
                ),
            ),
        )

        val world = World()
        val player = AnimationPlayer(AnimationLibrary(skeleton, mapOf("twist" to clip))).apply { play("twist") }
        val poseComp = SkinnedPose(FloatArray(2 * 16)).apply { skinningMode = SkinningMode.DualQuaternion }
        val entity = world.create()
        world.add(entity, Animator(player, skin))
        world.add(entity, poseComp)

        val animSystem = AnimationSystem()
        animSystem.update(world, 0.5f)
        assertTrue(DualQuaternionSkinning.isDualQuaternionMatrixSlot(poseComp.jointPalette, 0))
        assertTrue(DualQuaternionSkinning.isDualQuaternionMatrixSlot(poseComp.jointPalette, 16))

        // SkinnedPose.getJointMatrix decodes a clean rigid matrix (m33 == 1f) from DQS slots!
        val decoded = Mat4()
        poseComp.getJointMatrix(1, decoded)
        assertEquals(1f, decoded.data[15], 1e-5f)

        // Switching back to Linear even at delta=0 immediately re-encodes LBS matrices.
        poseComp.skinningMode = SkinningMode.Linear
        animSystem.update(world, 0f)
        assertFalse(DualQuaternionSkinning.isDualQuaternionMatrixSlot(poseComp.jointPalette, 0))
        assertEquals(1f, poseComp.jointPalette[15], 1e-5f)
    }

    @Test
    fun ikSystemHonorsSkinnedPoseDualQuaternionMode() {
        val bones = listOf(
            Bone(Vec3f.ZERO, Quat.IDENTITY, Vec3f.ONE, null, listOf(1), "Upper"),
            Bone(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(2), "Lower"),
            Bone(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "End"),
        )
        val skeleton = Skeleton(bones, roots = listOf(0))
        val skin = Skin(
            joints = listOf(0, 1, 2),
            inverseBindMatrices = listOf(
                Mat4(),
                Mat4().setTrs(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f.ONE).inverse()!!,
                Mat4().setTrs(Vec3f(0f, 2f, 0f), Quat.IDENTITY, Vec3f.ONE).inverse()!!,
            ),
        )
        val solver = TwoBoneIkSolver(skeleton, rootBone = 0, midBone = 1, endBone = 2)
        val rig = IkRig(
            skeleton = skeleton,
            skin = skin,
            tasks = mutableListOf(IkTask.TwoBone(solver, targetPosition = Vec3f(0.8f, 1.0f, 0f), poleTarget = Vec3f(0f, 1f, 1f))),
        )
        val poseComp = SkinnedPose(FloatArray(3 * 16)).apply { skinningMode = SkinningMode.DualQuaternion }

        val world = World()
        val entity = world.create()
        world.add(entity, rig)
        world.add(entity, poseComp)

        IkSystem().update(world, 1f / 60f)
        assertTrue(DualQuaternionSkinning.isDualQuaternionMatrixSlot(poseComp.jointPalette, 0))
        assertTrue(DualQuaternionSkinning.isDualQuaternionMatrixSlot(poseComp.jointPalette, 16))
        assertTrue(DualQuaternionSkinning.isDualQuaternionMatrixSlot(poseComp.jointPalette, 32))
    }
}
