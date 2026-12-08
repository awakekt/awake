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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AnimationClipOpsTest {
    @Test
    fun trimSlicesExactInterpolatedEndpointsRebasesToZeroAndPreservesChannels() {
        val skeleton = buildHumanoidWithClavicles()
        val times = floatArrayOf(0f, 1f, 2f, 3f)
        val transValues = floatArrayOf(
            0f, 1f, 0f,
            2f, 1f, 4f,
            4f, 3f, 8f,
            6f, 3f, 12f,
        )
        val rotValues = FloatArray(4 * 4)
        for (i in 0 until 4) {
            val q = Quat.fromAxisAngle(Vec3f.UP, (i * 0.5f))
            rotValues[i * 4] = q.x
            rotValues[i * 4 + 1] = q.y
            rotValues[i * 4 + 2] = q.z
            rotValues[i * 4 + 3] = q.w
        }
        val clip = AnimationClip(
            name = "walk_full",
            channels = listOf(
                AnimationChannel(0, AnimationProperty.Translation, AnimationSampler(times, transValues, 3)),
                AnimationChannel(0, AnimationProperty.Rotation, AnimationSampler(times, rotValues, 4)),
            ),
        )

        val trimmed = clip.trim(startSeconds = 0.5f, endSeconds = 2.5f, newName = "walk_mid")
        assertEquals("walk_mid", trimmed.name)
        assertEquals(2.0f, trimmed.duration, 1e-5f)
        assertEquals(2, trimmed.channels.size)
        assertEquals(0, trimmed.channels[0].targetBone)
        assertEquals(AnimationProperty.Translation, trimmed.channels[0].property)
        assertEquals(AnimationProperty.Rotation, trimmed.channels[1].property)
        assertEquals(0f, trimmed.channels[0].sampler.times.first(), 1e-6f)
        assertEquals(2.0f, trimmed.channels[0].sampler.times.last(), 1e-5f)
        // Interior keys at 1.0 (rebased 0.5) and 2.0 (rebased 1.5) should be preserved.
        assertEquals(4, trimmed.channels[0].sampler.times.size)

        val origPose = AnimationPose(skeleton)
        val trimPose = AnimationPose(skeleton)
        for (offset in listOf(0f, 0.5f, 1.0f, 1.5f, 2.0f)) {
            origPose.resetToBindPose()
            origPose.sample(clip, 0.5f + offset)
            trimPose.resetToBindPose()
            trimPose.sample(trimmed, offset)

            val expectedT = origPose.boneTranslation(0)
            val actualT = trimPose.boneTranslation(0)
            assertEquals(expectedT.x, actualT.x, 1e-4f)
            assertEquals(expectedT.y, actualT.y, 1e-4f)
            assertEquals(expectedT.z, actualT.z, 1e-4f)

            assertQuatEquivalent(origPose.boneRotation(0), trimPose.boneRotation(0), 1e-3f)
        }
    }

    @Test
    fun makeLoopableMatchesStartAndEndPoseWithinToleranceWithZeroPop() {
        val skeleton = buildHumanoidWithClavicles()
        // Non-periodic motion: start and end poses are far apart in both translation and rotation.
        val frames = 31
        val times = FloatArray(frames) { it / 30f }
        val hipsTrans = FloatArray(frames * 3)
        val armRot = FloatArray(frames * 4)
        for (i in 0 until frames) {
            val t = times[i]
            hipsTrans[i * 3] = 0.25f * sin(t * 2.3f)
            hipsTrans[i * 3 + 1] = 1.0f + 0.15f * t
            hipsTrans[i * 3 + 2] = 0.30f * cos(t * 1.7f)
            val q = Quat.fromEuler(Vec3f(0.4f + 0.9f * t, -0.3f + 1.2f * t, 0.2f * sin(t * 4f)))
            armRot[i * 4] = q.x
            armRot[i * 4 + 1] = q.y
            armRot[i * 4 + 2] = q.z
            armRot[i * 4 + 3] = q.w
        }
        val raw = AnimationClip(
            name = "raw_cycle",
            channels = listOf(
                AnimationChannel(0, AnimationProperty.Translation, AnimationSampler(times, hipsTrans, 3)),
                AnimationChannel(3, AnimationProperty.Rotation, AnimationSampler(times, armRot, 4)),
            ),
        )

        val looped = raw.makeLoopable(blendDurationSeconds = 0.2f, sampleRateHz = 30f, newName = "loop_cycle")
        assertEquals("loop_cycle", looped.name)
        assertEquals(0.8f, looped.duration, 1e-4f)

        val startPose = AnimationPose(skeleton).apply { sample(looped, 0f) }
        val endPose = AnimationPose(skeleton).apply { sample(looped, looped.duration) }
        val startT = startPose.boneTranslation(0)
        val endT = endPose.boneTranslation(0)
        assertEquals(startT.x, endT.x, 1e-3f)
        assertEquals(startT.y, endT.y, 1e-3f)
        assertEquals(startT.z, endT.z, 1e-3f)
        assertQuatEquivalent(startPose.boneRotation(3), endPose.boneRotation(3), 1e-3f)

        // Verify frame-to-frame rotation deltas stay smooth across the entire loop (no sudden pop).
        val prevPose = AnimationPose(skeleton)
        val curPose = AnimationPose(skeleton)
        var maxStepDotLoss = 0f
        val samples = 24
        for (i in 0 until samples) {
            val t0 = (i.toFloat() / samples) * looped.duration
            val t1 = ((i + 1).toFloat() / samples) * looped.duration
            prevPose.sample(looped, t0)
            curPose.sample(looped, t1)
            val qa = prevPose.boneRotation(3)
            val qb = curPose.boneRotation(3)
            val absDot = abs(qa.x * qb.x + qa.y * qb.y + qa.z * qb.z + qa.w * qb.w)
            val loss = 1f - absDot
            if (loss > maxStepDotLoss) maxStepDotLoss = loss
        }
        assertTrue(maxStepDotLoss < 0.05f, "Expected smooth loop transitions without pops, got maxDotLoss=$maxStepDotLoss")
    }

    @Test
    fun mirrorSwapsHumanoidAndFallbackNamedChannelsAndDoubleMirrorRoundTrips() {
        val skeleton = buildHumanoidWithClavicles()
        // Bones: 0=Hips, 1=clavicle_l, 2=clavicle_r, 3=LeftUpperArm, 4=RightUpperArm, 5=LeftLowerArm, 6=RightLowerArm
        val times = floatArrayOf(0f, 0.5f, 1.0f)
        val hipsT = floatArrayOf(
            0.10f, 1.0f, 0.20f,
            0.30f, 1.1f, 0.40f,
            -0.05f, 1.0f, 0.60f,
        )
        val leftArmQ = quatSeries(
            Quat.fromEuler(Vec3f(0.3f, 0.5f, 0.7f)),
            Quat.fromEuler(Vec3f(-0.2f, 0.8f, 0.4f)),
            Quat.fromEuler(Vec3f(0.1f, -0.4f, 0.9f)),
        )
        val leftClavQ = quatSeries(
            Quat.fromEuler(Vec3f(0.1f, 0.2f, 0.3f)),
            Quat.fromEuler(Vec3f(0.2f, 0.3f, 0.1f)),
            Quat.fromEuler(Vec3f(0.0f, 0.1f, 0.2f)),
        )
        val orig = AnimationClip(
            name = "punch_left",
            channels = listOf(
                AnimationChannel(0, AnimationProperty.Translation, AnimationSampler(times, hipsT, 3)),
                AnimationChannel(1, AnimationProperty.Rotation, AnimationSampler(times, leftClavQ, 4)),
                AnimationChannel(3, AnimationProperty.Rotation, AnimationSampler(times, leftArmQ, 4)),
            ),
        )

        val mirrored = orig.mirror(skeleton, mirrorAxis = Vec3f.RIGHT, newName = "punch_right")
        assertEquals("punch_right", mirrored.name)
        // Left clavicle (1) -> Right clavicle (2) via L/R naming fallback!
        assertTrue(mirrored.channels.any { it.targetBone == 2 && it.property == AnimationProperty.Rotation })
        // LeftUpperArm (3) -> RightUpperArm (4) via RigProfile.Humanoid!
        assertTrue(mirrored.channels.any { it.targetBone == 4 && it.property == AnimationProperty.Rotation })

        // Check Hips X translation negated while Y and Z preserved.
        val mPose = AnimationPose(skeleton).apply { sample(mirrored, 0.5f) }
        val mHipsT = mPose.boneTranslation(0)
        assertEquals(-0.30f, mHipsT.x, 1e-5f)
        assertEquals(1.1f, mHipsT.y, 1e-5f)
        assertEquals(0.40f, mHipsT.z, 1e-5f)

        // Check LeftUpperArm rotation mirrored onto RightUpperArm: (x, -y, -z, w).
        val origArmPose = AnimationPose(skeleton).apply { sample(orig, 0.5f) }
        val origArmQ = origArmPose.boneRotation(3)
        val expectedMirroredArmQ = Quat(origArmQ.x, -origArmQ.y, -origArmQ.z, origArmQ.w)
        assertQuatEquivalent(expectedMirroredArmQ, mPose.boneRotation(4), 1e-4f)

        // Double mirror must round-trip identically to the original pose (both X axis and diagonal axis!).
        for (axis in listOf(Vec3f.RIGHT, Vec3f(1f, 0f, 1f))) {
            val roundTripped = orig.mirror(skeleton, axis).mirror(skeleton, axis)
            val pOrig = AnimationPose(skeleton)
            val pRt = AnimationPose(skeleton)
            for (t in listOf(0f, 0.25f, 0.5f, 0.75f, 1.0f)) {
                pOrig.resetToBindPose(); pOrig.sample(orig, t)
                pRt.resetToBindPose(); pRt.sample(roundTripped, t)
                val t0 = pOrig.boneTranslation(0)
                val t1 = pRt.boneTranslation(0)
                assertEquals(t0.x, t1.x, 1e-4f)
                assertEquals(t0.y, t1.y, 1e-4f)
                assertEquals(t0.z, t1.z, 1e-4f)
                for (b in skeleton.bones.indices) {
                    assertQuatEquivalent(pOrig.boneRotation(b), pRt.boneRotation(b), 1e-4f)
                }
            }
        }
    }

    @Test
    fun extractRootMotionLocksHorizontalDriftAndReturnsExactDisplacement() {
        val skeleton = buildHumanoidWithClavicles()
        val times = floatArrayOf(0f, 0.5f, 1.0f)
        val rootTrans = floatArrayOf(
            0.2f, 1.00f, -0.5f,
            0.7f, 1.08f, 0.5f,
            1.2f, 1.02f, 1.5f,
        )
        val clip = AnimationClip(
            name = "run_forward",
            channels = listOf(
                AnimationChannel(0, AnimationProperty.Translation, AnimationSampler(times, rootTrans, 3)),
            ),
        )

        // Lock XZ only (keep Y bobbing in place).
        val xzResult = clip.extractRootMotion(
            rootBoneIndex = 0,
            lockHorizontalXZ = true,
            lockVerticalY = false,
            newName = "run_in_place",
        )
        assertEquals("run_in_place", xzResult.inPlaceClip.name)
        assertEquals(1.0f, xzResult.totalDisplacement.x, 1e-5f)
        assertEquals(0.0f, xzResult.totalDisplacement.y, 1e-5f)
        assertEquals(2.0f, xzResult.totalDisplacement.z, 1e-5f)
        assertEquals(9, xzResult.rootTranslations.size)

        val pose = AnimationPose(skeleton)
        for (k in times.indices) {
            pose.resetToBindPose()
            pose.sample(xzResult.inPlaceClip, times[k])
            val t = pose.boneTranslation(0)
            // XZ stays constant at frame 0 (0.2, -0.5).
            assertEquals(0.2f, t.x, 1e-5f)
            assertEquals(-0.5f, t.z, 1e-5f)
            // Y retains original vertical bobbing.
            assertEquals(rootTrans[k * 3 + 1], t.y, 1e-5f)
            // In-place + extracted == original trajectory!
            assertEquals(rootTrans[k * 3], t.x + xzResult.rootTranslations[k * 3], 1e-5f)
            assertEquals(rootTrans[k * 3 + 1], t.y + xzResult.rootTranslations[k * 3 + 1], 1e-5f)
            assertEquals(rootTrans[k * 3 + 2], t.z + xzResult.rootTranslations[k * 3 + 2], 1e-5f)
        }

        // Lock both XZ and Y.
        val fullResult = clip.extractRootMotion(rootBoneIndex = 0, lockHorizontalXZ = true, lockVerticalY = true)
        assertEquals(0.02f, fullResult.totalDisplacement.y, 1e-5f)
        pose.sample(fullResult.inPlaceClip, 0.5f)
        assertEquals(1.00f, pose.boneTranslation(0).y, 1e-5f)
    }

    @Test
    fun mirrorPreservesUprightBindPoseAndWorldReflectionOnNonIdentityRig() {
        // Real DCC rigs often orient root/pelvis bones 90 deg from world axes and give L/R limbs opposing bind axes.
        val rootBindQ = Quat.fromAxisAngle(Vec3f.FORWARD, (PI * 0.5).toFloat())
        val leftArmBindQ = Quat.fromAxisAngle(Vec3f.UP, 0.4f)
        val rightArmBindQ = Quat.fromAxisAngle(Vec3f.UP, -0.4f) * Quat.fromAxisAngle(Vec3f.RIGHT, PI.toFloat())
        val skeleton = Skeleton(
            bones = listOf(
                Bone(Vec3f(0f, 1.0f, 0f), rootBindQ, Vec3f.ONE, null, listOf(1, 2), "Hips"),
                Bone(Vec3f(0f, -0.2f, 0f), leftArmBindQ, Vec3f.ONE, null, listOf(3), "Bip01 L Clavicle"),
                Bone(Vec3f(0f, 0.2f, 0f), rightArmBindQ, Vec3f.ONE, null, listOf(4), "Bip01 R Clavicle"),
                Bone(Vec3f(0.3f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "LeftUpperArm"),
                Bone(Vec3f(0.3f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "RightUpperArm"),
            ),
            roots = listOf(0),
        )
        val times = floatArrayOf(0f, 1f)
        // Frame 0: pure bind pose; Frame 1: lift left arm up (+Z in world = +90 deg world delta around +Z).
        val worldLiftQ = Quat.fromAxisAngle(Vec3f.FORWARD, 0.8f)
        val rootInv = Quat(-rootBindQ.x, -rootBindQ.y, -rootBindQ.z, rootBindQ.w)
        val posedLeftLocal = rootInv * worldLiftQ * rootBindQ * leftArmBindQ
        val clip = AnimationClip(
            name = "raise_left",
            channels = listOf(
                AnimationChannel(0, AnimationProperty.Translation, AnimationSampler(times, floatArrayOf(0f, 1.0f, 0f, 0.2f, 1.1f, 0f), 3)),
                AnimationChannel(0, AnimationProperty.Rotation, AnimationSampler(times, quatSeries(rootBindQ, rootBindQ), 4)),
                AnimationChannel(1, AnimationProperty.Rotation, AnimationSampler(times, quatSeries(leftArmBindQ, posedLeftLocal), 4)),
            ),
        )

        val mirrored = clip.mirror(skeleton, mirrorAxis = Vec3f.RIGHT)
        val bindMirrored = AnimationPose(skeleton).apply { sample(mirrored, 0f) }
        // Bind pose must remain exact bind pose (never flipped upside down).
        assertQuatEquivalent(rootBindQ, bindMirrored.boneRotation(0), 1e-4f)
        assertQuatEquivalent(rightArmBindQ, bindMirrored.boneRotation(2), 1e-4f)
        assertEquals(1.0f, bindMirrored.boneTranslation(0).y, 1e-4f)

        // Frame 1: Hips world +X shift mirrors to -X while keeping Y = 1.1.
        val pose1 = AnimationPose(skeleton).apply { sample(mirrored, 1f) }
        assertEquals(-0.2f, pose1.boneTranslation(0).x, 1e-4f)
        assertEquals(1.1f, pose1.boneTranslation(0).y, 1e-4f)

        // Double mirror round-trips identically on non-identity-bind rigs too.
        val roundTripped = mirrored.mirror(skeleton, mirrorAxis = Vec3f.RIGHT)
        val rt1 = AnimationPose(skeleton).apply { sample(roundTripped, 1f) }
        assertQuatEquivalent(rootBindQ, rt1.boneRotation(0), 1e-4f)
        assertQuatEquivalent(posedLeftLocal, rt1.boneRotation(1), 1e-4f)
    }

    private companion object {
        fun buildHumanoidWithClavicles(): Skeleton = Skeleton(
            bones = listOf(
                Bone(Vec3f(0f, 1.0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(1, 2), "Hips"),
                Bone(Vec3f(0.1f, 0.4f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(3), "clavicle_l"),
                Bone(Vec3f(-0.1f, 0.4f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(4), "clavicle_r"),
                Bone(Vec3f(0.2f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(5), "LeftUpperArm"),
                Bone(Vec3f(-0.2f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(6), "RightUpperArm"),
                Bone(Vec3f(0.3f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "LeftLowerArm"),
                Bone(Vec3f(-0.3f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "RightLowerArm"),
            ),
            roots = listOf(0),
        )

        fun quatSeries(vararg quats: Quat): FloatArray {
            val out = FloatArray(quats.size * 4)
            for (i in quats.indices) {
                out[i * 4] = quats[i].x
                out[i * 4 + 1] = quats[i].y
                out[i * 4 + 2] = quats[i].z
                out[i * 4 + 3] = quats[i].w
            }
            return out
        }

        fun assertQuatEquivalent(expected: Quat, actual: Quat, tol: Float) {
            val dot = abs(expected.x * actual.x + expected.y * actual.y + expected.z * actual.z + expected.w * actual.w)
            assertTrue(
                dot >= 1f - tol,
                "Expected quaternions equivalent within $tol, got |dot|=$dot (expected=$expected, actual=$actual)",
            )
        }
    }
}
