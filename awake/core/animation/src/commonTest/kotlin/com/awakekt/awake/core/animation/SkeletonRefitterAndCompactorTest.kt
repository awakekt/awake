/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SkeletonRefitterAndCompactorTest {
    @Test
    fun refitAppliesChildCompensationAndPreservesAuthoredRootScale() {
        val root = Bone(Vec3f(0f, 0f, 0f), Quat.IDENTITY, Vec3f(0.01f, 0.01f, 0.01f), null, listOf(1), "Root")
        val torso = Bone(Vec3f(0f, 100f, 0f), Quat.IDENTITY, Vec3f(1f, 1f, 1f), null, listOf(2), "mixamorig:Spine2")
        val head = Bone(Vec3f(0f, 50f, 0f), Quat.IDENTITY, Vec3f(1f, 1f, 1f), null, emptyList(), "mixamorig:Head")
        val skeleton = Skeleton(listOf(root, torso, head), listOf(0))
        val skin = Skin(listOf(0, 1, 2), listOf(Mat4(), Mat4(), Mat4()))

        val refitted = SkeletonRefitter.refit(
            skeleton = skeleton,
            skin = skin,
            overrides = listOf(BoneProportionOverride("Spine2", BoneScaleAxis.Width, 1.25f, childCompensate = true)),
            jointDeltas = listOf(JointTranslationDelta("Head", 0f, 5f, 0f)),
        )

        // Tiny centimeter root scale (0.01f) must be preserved, not clamped upward.
        assertEquals(0.01f, refitted.skeleton.bones[0].scale.x, 1e-6f)
        // Torso scaled by 1.25 on X; direct child Head compensated by 1 / 1.25 = 0.8 on X.
        assertEquals(1.25f, refitted.skeleton.bones[1].scale.x, 1e-5f)
        assertEquals(0.8f, refitted.skeleton.bones[2].scale.x, 1e-5f)
        assertEquals(55f, refitted.skeleton.bones[2].translation.y, 1e-5f)
        // Global bind * inverse bind must equal identity for every joint.
        for (j in 0 until 3) {
            val prod = Mat4.multiplyColumnMajor(refitted.globalBindTransforms[j], refitted.skin.inverseBindMatrices[j])
            assertEquals(1f, prod.data[0], 1e-4f)
            assertEquals(1f, prod.data[5], 1e-4f)
            assertEquals(1f, prod.data[10], 1e-4f)
            assertEquals(1f, prod.data[15], 1e-4f)
            assertTrue(abs(prod.data[12]) < 1e-4f)
        }
    }

    @Test
    fun scaleClipsMultipliesScaleChannelsForOverriddenBones() {
        val skeleton = Skeleton(
            bones = listOf(
                Bone(Vec3f(0f, 0f, 0f), Quat.IDENTITY, Vec3f(1f, 1f, 1f), null, emptyList(), "Hips"),
            ),
            roots = listOf(0),
        )
        val clip = AnimationClip(
            name = "idle",
            channels = listOf(
                AnimationChannel(0, AnimationProperty.Scale, AnimationSampler(floatArrayOf(0f), floatArrayOf(1f, 1f, 1f), 3)),
            ),
        )
        val scaled = SkeletonRefitter.scaleClips(
            clips = mapOf("idle" to clip),
            skeleton = skeleton,
            overrides = listOf(BoneProportionOverride("Hips", BoneScaleAxis.Uniform, 1.15f, childCompensate = false)),
        )
        val vals = scaled.getValue("idle").channels[0].sampler.values
        assertEquals(1.15f, vals[0], 1e-5f)
        assertEquals(1.15f, vals[1], 1e-5f)
        assertEquals(1.15f, vals[2], 1e-5f)
    }

    @Test
    fun skinCompactorShrinksOversizedSkinAndRemapsJointIndices() {
        val total = 70
        val skin = Skin(List(total) { it }, List(total) { Mat4() })
        // Only joints 0..57 carry non-zero weights; 58..69 are unweighted leaf tips.
        val indices = IntArray(58 * 4) { i -> if (i % 4 == 0) i / 4 else 0 }
        val weights = FloatArray(58 * 4) { i -> if (i % 4 == 0) 1f else 0f }

        val compacted = SkinCompactor.compactToMaxJoints(skin, listOf(indices), listOf(weights), maxJoints = 64)
        assertEquals(58, compacted.skin.joints.size)
        val remap = assertNotNull(compacted.jointRemap)
        assertEquals(57, remap[57])

        val alreadySmall = SkinCompactor.compactToMaxJoints(compacted.skin, listOf(indices), listOf(weights), maxJoints = 64)
        assertNull(alreadySmall.jointRemap)
    }

    @Test
    fun buildJointRemapMatchesNamespaceStrippedBoneNames() {
        val rigSkel = Skeleton(
            listOf(
                Bone(Vec3f(0f, 0f, 0f), Quat.IDENTITY, Vec3f(1f, 1f, 1f), null, listOf(1), "mixamorig:Hips"),
                Bone(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f(1f, 1f, 1f), null, emptyList(), "mixamorig:Head"),
            ),
            listOf(0),
        )
        val rigSkin = Skin(listOf(0, 1), listOf(Mat4(), Mat4()))
        val partSkel = Skeleton(
            listOf(Bone(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f(1f, 1f, 1f), null, emptyList(), "Head")),
            listOf(0),
        )
        val partSkin = Skin(listOf(0), listOf(Mat4()))

        val lookup = SkinCompactor.buildSkinSlotLookup(rigSkel, rigSkin)
        val remap = SkinCompactor.buildJointRemap(partSkel, partSkin, lookup)
        assertEquals(1, remap[0])
    }
}
