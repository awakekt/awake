/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AnimationRetargeterTest {
    @Test
    fun retargetsPoseAcrossDifferentNamesHeightsAndTPoseToAPose() {
        // Source: 1.8m T-pose humanoid with Mixamo-style names.
        val src = buildTestHumanoid(
            scale = 1.0f,
            armDropAngleRad = 0f, // Horizontal T-pose
            prefix = "mixamorig:",
            useBlenderNames = false,
            armRollRad = 0.4f,
        )
        // Target: 1.2m A-pose humanoid with Blender-style names and different bone roll.
        val tgt = buildTestHumanoid(
            scale = 2f / 3f,
            armDropAngleRad = -0.65f, // Angled-down A-pose
            prefix = "",
            useBlenderNames = true,
            armRollRad = -0.5f,
        )

        val retargeter = AnimationRetargeter.fromProfile(src, tgt, RigProfile.Humanoid)
        assertEquals(2f / 3f, retargeter.resolvedTranslationScale, 0.05f)
        assertTrue(retargeter.mapping.sourceToTargetBone.size >= 14)

        // Source stays at T-pose (arms horizontal), lifts hips +0.30m upward.
        val srcPose = AnimationPose(src)
        srcPose.setBoneTransform(0, Vec3f(0f, 1.0f + 0.30f, 0f), src.bones[0].rotation)

        val tgtPose = AnimationPose(tgt)
        retargeter.retargetPose(srcPose, tgtPose)

        // Hips should move up by 0.30 * (2/3) = +0.20m in target space.
        val tgtHipsPos = boneWorldPosition(tgt, tgtPose, 0)
        val bindHipsPos = boneWorldPosition(tgt, AnimationPose(tgt), 0)
        assertEquals(0.20f, tgtHipsPos.y - bindHipsPos.y, 0.02f)

        // Target A-pose left upper arm should have aligned horizontally into T-pose (elbow Y == shoulder Y).
        val tgtShoulder = boneWorldPosition(tgt, tgtPose, 4)
        val tgtElbow = boneWorldPosition(tgt, tgtPose, 5)
        val armDirY = (tgtElbow.y - tgtShoulder.y) / dist(tgtShoulder, tgtElbow)
        assertTrue(abs(armDirY) < 0.08f, "Expected horizontal retargeted arm dirY ~= 0, got $armDirY")

        // Now raise source left arm +60 deg upward around world Z; target arm should match direction closely!
        val raiseQuat = axisAngleQuat(0f, 0f, 1f, 1.05f)
        val srcShoulderLocal = mulQuat(src.bones[4].rotation, raiseQuat)
        srcPose.setBoneTransform(4, src.bones[4].translation, srcShoulderLocal)
        retargeter.retargetPose(srcPose, tgtPose)

        val srcDir = unitDir(boneWorldPosition(src, srcPose, 4), boneWorldPosition(src, srcPose, 5))
        val tgtDir = unitDir(boneWorldPosition(tgt, tgtPose, 4), boneWorldPosition(tgt, tgtPose, 5))
        val dot = srcDir.x * tgtDir.x + srcDir.y * tgtDir.y + srcDir.z * tgtDir.z
        assertTrue(dot > 0.98f, "Expected aligned raised arm direction (dot > 0.98), got dot=$dot src=$srcDir tgt=$tgtDir")
    }

    @Test
    fun retargetClipBakesSmoothHemisphereContinuousChannels() {
        val src = buildTestHumanoid(scale = 1.0f, armDropAngleRad = 0f, prefix = "", useBlenderNames = false)
        val tgt = buildTestHumanoid(scale = 0.8f, armDropAngleRad = -0.4f, prefix = "", useBlenderNames = true)
        val retargeter = AnimationRetargeter.fromProfile(src, tgt, RigProfile.Humanoid)

        val q0 = src.bones[4].rotation
        val qMid = mulQuat(q0, axisAngleQuat(0f, 0f, 1f, 1.4f))
        val clip = AnimationClip(
            name = "wave",
            channels = listOf(
                AnimationChannel(
                    targetBone = 4,
                    property = AnimationProperty.Rotation,
                    sampler = AnimationSampler(
                        times = floatArrayOf(0f, 0.5f, 1.0f),
                        values = floatArrayOf(
                            q0.x, q0.y, q0.z, q0.w,
                            qMid.x, qMid.y, qMid.z, qMid.w,
                            q0.x, q0.y, q0.z, q0.w,
                        ),
                        componentsPerKeyframe = 4,
                    ),
                ),
            ),
        )

        val baked = retargeter.retargetClip(clip, sampleRateHz = 20f)
        assertEquals("wave", baked.name)
        assertEquals(1.0f, baked.duration, 1e-4f)
        assertTrue(baked.channels.any { it.targetBone == 0 && it.property == AnimationProperty.Translation })
        assertTrue(baked.channels.any { it.targetBone == 4 && it.property == AnimationProperty.Rotation })

        // Verify all baked quaternions are unit-length and hemisphere-continuous.
        for (ch in baked.channels) {
            if (ch.property != AnimationProperty.Rotation) continue
            val vals = ch.sampler.values
            val count = ch.sampler.times.size
            for (i in 0 until count) {
                val b = i * 4
                val norm = sqrt(
                    vals[b] * vals[b] + vals[b + 1] * vals[b + 1] +
                        vals[b + 2] * vals[b + 2] + vals[b + 3] * vals[b + 3],
                )
                assertEquals(1f, norm, 1e-3f)
                if (i > 0) {
                    val p = (i - 1) * 4
                    val dot = vals[p] * vals[b] + vals[p + 1] * vals[b + 1] +
                        vals[p + 2] * vals[b + 2] + vals[p + 3] * vals[b + 3]
                    assertTrue(dot >= 0f, "Expected continuous quaternion hemisphere, got dot=$dot at frame $i")
                }
            }
        }
    }

    @Test
    fun retargetsZUpSourceOntoYUpTargetViaAxisAlignment() {
        val srcYUp = buildTestHumanoid(scale = 1f, armDropAngleRad = 0f, prefix = "", useBlenderNames = false)
        // Rotate source root bone by Rx(-90 deg) to simulate a legacy -Z-up skeleton.
        val rotMinus90 = axisAngleQuat(1f, 0f, 0f, -(PI / 2.0).toFloat())
        val rotPlus90 = axisAngleQuat(1f, 0f, 0f, (PI / 2.0).toFloat())
        val zUpBones = srcYUp.bones.mapIndexed { idx, b ->
            if (idx == 0) {
                b.copy(translation = rotMinus90.rotate(b.translation), rotation = mulQuat(b.rotation, rotMinus90))
            } else {
                b
            }
        }
        val srcZUp = Skeleton(zUpBones, srcYUp.roots)
        val tgtYUp = buildTestHumanoid(scale = 1f, armDropAngleRad = 0f, prefix = "", useBlenderNames = true)

        val retargeter = AnimationRetargeter.fromProfile(
            srcZUp,
            tgtYUp,
            RigProfile.Humanoid,
            RetargetConfig(sourceToTargetRotation = rotPlus90),
        )
        val srcPose = AnimationPose(srcZUp)
        // Shift source hips along source "up" (-Z -> becomes +Y after Rx(+90)).
        val shiftedHips = Vec3f(
            srcZUp.bones[0].translation.x,
            srcZUp.bones[0].translation.y,
            srcZUp.bones[0].translation.z - 0.25f,
        )
        srcPose.setBoneTransform(0, shiftedHips, srcZUp.bones[0].rotation)

        val tgtPose = AnimationPose(tgtYUp)
        retargeter.retargetPose(srcPose, tgtPose)

        val bindHips = boneWorldPosition(tgtYUp, AnimationPose(tgtYUp), 0)
        val curHips = boneWorldPosition(tgtYUp, tgtPose, 0)
        assertEquals(0.25f, curHips.y - bindHips.y, 0.02f)
    }

    private companion object {
        fun buildTestHumanoid(
            scale: Float,
            armDropAngleRad: Float,
            prefix: String,
            useBlenderNames: Boolean,
            armRollRad: Float = 0f,
        ): Skeleton {
            fun n(mix: String, bl: String) = if (useBlenderNames) bl else "$prefix$mix"
            val lArmRot = mulQuat(axisAngleQuat(1f, 0f, 0f, armRollRad), axisAngleQuat(0f, 0f, 1f, armDropAngleRad))
            val rArmRot = mulQuat(axisAngleQuat(1f, 0f, 0f, -armRollRad), axisAngleQuat(0f, 0f, 1f, -armDropAngleRad))
            val bones = listOf(
                Bone(Vec3f(0f, 1.0f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(1, 10, 13), n("Hips", "pelvis")),
                Bone(Vec3f(0f, 0.2f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(2, 4, 7), n("Spine", "spine_01")),
                Bone(Vec3f(0f, 0.35f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(3), n("Neck", "neck_01")),
                Bone(Vec3f(0f, 0.15f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), n("Head", "head")),
                // Left arm: 4, 5, 6
                Bone(Vec3f(0.2f * scale, 0.3f * scale, 0f), lArmRot, Vec3f.ONE, null, listOf(5), n("LeftArm", "upper_arm.L")),
                Bone(Vec3f(0.3f * scale, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(6), n("LeftForeArm", "forearm.L")),
                Bone(Vec3f(0.28f * scale, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), n("LeftHand", "hand.L")),
                // Right arm: 7, 8, 9
                Bone(Vec3f(-0.2f * scale, 0.3f * scale, 0f), rArmRot, Vec3f.ONE, null, listOf(8), n("RightArm", "upper_arm.R")),
                Bone(Vec3f(-0.3f * scale, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(9), n("RightForeArm", "forearm.R")),
                Bone(Vec3f(-0.28f * scale, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), n("RightHand", "hand.R")),
                // Left leg: 10, 11, 12
                Bone(Vec3f(0.12f * scale, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(11), n("LeftUpLeg", "thigh.L")),
                Bone(Vec3f(0f, -0.5f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(12), n("LeftLeg", "shin.L")),
                Bone(Vec3f(0f, -0.5f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), n("LeftFoot", "foot.L")),
                // Right leg: 13, 14, 15
                Bone(Vec3f(-0.12f * scale, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(14), n("RightUpLeg", "thigh.R")),
                Bone(Vec3f(0f, -0.5f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(15), n("RightLeg", "shin.R")),
                Bone(Vec3f(0f, -0.5f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), n("RightFoot", "foot.R")),
            )
            return Skeleton(bones, roots = listOf(0))
        }

        fun axisAngleQuat(ax: Float, ay: Float, az: Float, angle: Float): Quat {
            val h = angle * 0.5f
            val s = sin(h)
            return Quat(ax * s, ay * s, az * s, cos(h))
        }

        fun mulQuat(first: Quat, second: Quat): Quat {
            val out = Quat()
            SplineIkMath.multiplyQuatInto(first, second, out)
            return out
        }

        fun boneWorldPosition(skeleton: Skeleton, pose: AnimationPose, targetBone: Int): Vec3f {
            val ws = IkPoseWorkspace(skeleton, intArrayOf(targetBone))
            ws.evaluatePose(pose)
            return ws.readChainWorldPos(0, Vec3f())
        }

        fun dist(a: Vec3f, b: Vec3f): Float = IkPoseWorkspace.distanceBetween(a, b)

        fun unitDir(a: Vec3f, b: Vec3f): Vec3f {
            val out = Vec3f()
            IkPoseWorkspace.normalizeDelta(a, b, out)
            return out
        }
    }
}
