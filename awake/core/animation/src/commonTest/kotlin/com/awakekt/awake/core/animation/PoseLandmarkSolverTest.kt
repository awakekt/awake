/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PoseLandmarkSolverTest {
    @Test
    fun mediaPipeAdapterMapsAllHumanoidSlotsWithYUpFlip() {
        val mp = FloatArray(33 * 3)
        fun setPt(idx: Int, x: Float, yDown: Float, z: Float) {
            mp[idx * 3] = x
            mp[idx * 3 + 1] = yDown
            mp[idx * 3 + 2] = z
        }
        // MediaPipe uses Y-down: nose is negative Y, ankles are positive Y.
        setPt(0, 0f, -0.70f, 0.05f)
        setPt(11, 0.20f, -0.45f, 0f)
        setPt(12, -0.20f, -0.45f, 0f)
        setPt(13, 0.45f, -0.45f, 0f)
        setPt(14, -0.45f, -0.45f, 0f)
        setPt(15, 0.70f, -0.45f, 0f)
        setPt(16, -0.70f, -0.45f, 0f)
        setPt(23, 0.12f, 0.0f, 0f)
        setPt(24, -0.12f, 0.0f, 0f)
        setPt(25, 0.12f, 0.45f, 0f)
        setPt(26, -0.12f, 0.45f, 0f)
        setPt(27, 0.12f, 0.90f, 0f)
        setPt(28, -0.12f, 0.90f, 0f)

        val vis = FloatArray(33) { 0.95f }
        val frame = HumanoidLandmarkFrame.fromMediaPipeWorldLandmarks(mp, timestampSeconds = 0.25f, visibilities = vis)

        assertEquals(0.25f, frame.timestampSeconds, 1e-5f)
        assertTrue(frame.positions[RigSlot.Head]!!.y > frame.positions[RigSlot.Hips]!!.y)
        assertTrue(frame.positions[RigSlot.Hips]!!.y > frame.positions[RigSlot.LeftFoot]!!.y)
        assertEquals(0f, frame.positions[RigSlot.Hips]!!.x, 1e-5f)
        assertEquals(0.95f, frame.confidences[RigSlot.LeftHand]!!, 1e-5f)
    }

    @Test
    fun solvesWaveAndSquatLandmarksIntoPlayableClipAcrossDifferentlyFacingRigs() {
        val zPlusRig = buildHumanoidRig(facingSign = 1f, scale = 1.0f)
        val zMinusRig = buildHumanoidRig(facingSign = -1f, scale = 0.75f)
        val frames = buildWaveAndSquatFrames()

        for (rig in listOf(zPlusRig, zMinusRig)) {
            val solver = PoseLandmarkSolver(
                targetSkeleton = rig,
                config = LandmarkSolveConfig(
                    smoothingAlpha = 0.85f,
                    groundFloorY = 0f,
                ),
            )
            val clip = solver.buildClip(frames, clipName = "video_wave_squat")
            assertEquals("video_wave_squat", clip.name)
            assertTrue(clip.duration > 0.25f)

            val endPose = AnimationPose(rig)
            endPose.sample(clip, clip.duration)
            val shoulderPos = boneWorldPos(rig, endPose, 4)
            val handPos = boneWorldPos(rig, endPose, 6)
            assertTrue(
                handPos.y > shoulderPos.y + 0.20f,
                "Expected raised hand above shoulder: handY=${handPos.y}, shoulderY=${shoulderPos.y}",
            )

            val midPose = AnimationPose(rig)
            midPose.sample(clip, clip.duration * 0.5f)
            val minFootY = minOf(boneWorldPos(rig, midPose, 12).y, boneWorldPos(rig, midPose, 15).y)
            assertEquals(0f, minFootY, 0.08f)
        }
    }

    private fun buildWaveAndSquatFrames(): List<HumanoidLandmarkFrame> = List(10) { i ->
        val t = i / 9f
        val squatDrop = 0.22f * sin(t * PI.toFloat())
        val armRaiseAngle = t * 1.45f
        val hipY = 1.0f - squatDrop
        val kneeZ = 0.28f * sin(t * PI.toFloat())
        val lShoulder = Vec3f(0.20f, hipY + 0.48f, 0f)
        val lElbow = Vec3f(
            lShoulder.x + 0.30f * cos(armRaiseAngle),
            lShoulder.y + 0.30f * sin(armRaiseAngle),
            0.05f,
        )
        val lWrist = Vec3f(
            lElbow.x + 0.25f * cos(armRaiseAngle + 0.35f),
            lElbow.y + 0.25f * sin(armRaiseAngle + 0.35f),
            0.10f,
        )
        HumanoidLandmarkFrame(
            timestampSeconds = i * (1f / 30f),
            positions = mapOf(
                RigSlot.Hips to Vec3f(0f, hipY, 0f),
                RigSlot.Spine to Vec3f(0f, hipY + 0.22f, 0f),
                RigSlot.Neck to Vec3f(0f, hipY + 0.48f, 0f),
                RigSlot.Head to Vec3f(0f, hipY + 0.68f, 0.04f),
                RigSlot.LeftUpperArm to lShoulder,
                RigSlot.LeftLowerArm to lElbow,
                RigSlot.LeftHand to lWrist,
                RigSlot.RightUpperArm to Vec3f(-0.20f, hipY + 0.48f, 0f),
                RigSlot.RightLowerArm to Vec3f(-0.26f, hipY + 0.20f, 0f),
                RigSlot.RightHand to Vec3f(-0.28f, hipY - 0.05f, 0.05f),
                RigSlot.LeftUpperLeg to Vec3f(0.12f, hipY, 0f),
                RigSlot.LeftLowerLeg to Vec3f(0.12f, hipY * 0.52f, kneeZ),
                RigSlot.LeftFoot to Vec3f(0.12f, 0.0f, 0f),
                RigSlot.RightUpperLeg to Vec3f(-0.12f, hipY, 0f),
                RigSlot.RightLowerLeg to Vec3f(-0.12f, hipY * 0.52f, kneeZ),
                RigSlot.RightFoot to Vec3f(-0.12f, 0.0f, 0f),
            ),
        )
    }

    @Test
    fun temporalSmoothingReducesInjectedLandmarkJitter() {
        val rig = buildHumanoidRig(facingSign = 1f, scale = 1f)
        val jitteryFrames = List(12) { i ->
            val jitter = if (i % 2 == 0) 0.20f else -0.20f
            HumanoidLandmarkFrame(
                timestampSeconds = i * (1f / 30f),
                positions = mapOf(
                    RigSlot.Hips to Vec3f(0f, 1.0f, 0f),
                    RigSlot.Spine to Vec3f(0f, 1.25f, 0f),
                    RigSlot.Neck to Vec3f(0f, 1.50f, 0f),
                    RigSlot.Head to Vec3f(0f, 1.70f, 0f),
                    RigSlot.LeftUpperArm to Vec3f(0.2f, 1.5f, 0f),
                    RigSlot.LeftLowerArm to Vec3f(0.5f, 1.5f + jitter, 0f),
                    RigSlot.LeftHand to Vec3f(0.75f, 1.5f + jitter * 1.5f, 0f),
                    RigSlot.RightUpperArm to Vec3f(-0.2f, 1.5f, 0f),
                    RigSlot.RightLowerArm to Vec3f(-0.5f, 1.5f, 0f),
                    RigSlot.RightHand to Vec3f(-0.75f, 1.5f, 0f),
                    RigSlot.LeftUpperLeg to Vec3f(0.12f, 1.0f, 0f),
                    RigSlot.LeftLowerLeg to Vec3f(0.12f, 0.5f, 0f),
                    RigSlot.LeftFoot to Vec3f(0.12f, 0.0f, 0f),
                    RigSlot.RightUpperLeg to Vec3f(-0.12f, 1.0f, 0f),
                    RigSlot.RightLowerLeg to Vec3f(-0.12f, 0.5f, 0f),
                    RigSlot.RightFoot to Vec3f(-0.12f, 0.0f, 0f),
                ),
            )
        }

        val rawClip = PoseLandmarkSolver(rig, config = LandmarkSolveConfig(smoothingAlpha = 1f)).buildClip(jitteryFrames)
        val smoothClip = PoseLandmarkSolver(rig, config = LandmarkSolveConfig(smoothingAlpha = 0.25f)).buildClip(jitteryFrames)

        val rawDelta = measureFrameToFrameDelta(rig, rawClip, 6, 12)
        val smoothDelta = measureFrameToFrameDelta(rig, smoothClip, 6, 12)
        assertTrue(
            smoothDelta < rawDelta * 0.55f,
            "Expected smoothing to cut jitter >45%: raw=$rawDelta smooth=$smoothDelta",
        )
    }

    @Test
    fun headStaysLevelWithTorsoWhenMediaPipeEarsAndNoseFaceStraightAhead() {
        val rig = buildHumanoidRig(facingSign = 1f, scale = 1f)
        val mp = FloatArray(33 * 3)
        fun setPt(idx: Int, x: Float, yUp: Float, z: Float) {
            mp[idx * 3] = x
            mp[idx * 3 + 1] = -yUp // MediaPipe Y-down
            mp[idx * 3 + 2] = z
        }
        // Standing straight facing +Z: nose is +0.10m IN FRONT of ear midpoint, ears sit level on X axis!
        setPt(0, 0f, 1.66f, 0.10f) // Nose (in front!)
        setPt(7, 0.08f, 1.66f, 0.0f) // Left ear
        setPt(8, -0.08f, 1.66f, 0.0f) // Right ear
        setPt(11, 0.20f, 1.48f, 0f)
        setPt(12, -0.20f, 1.48f, 0f)
        setPt(13, 0.45f, 1.48f, 0f)
        setPt(14, -0.45f, 1.48f, 0f)
        setPt(15, 0.70f, 1.48f, 0f)
        setPt(16, -0.70f, 1.48f, 0f)
        setPt(23, 0.12f, 1.0f, 0f)
        setPt(24, -0.12f, 1.0f, 0f)
        setPt(25, 0.12f, 0.5f, 0f)
        setPt(26, -0.12f, 0.5f, 0f)
        setPt(27, 0.12f, 0.0f, 0f)
        setPt(28, -0.12f, 0.0f, 0f)

        val frame = HumanoidLandmarkFrame.fromMediaPipeWorldLandmarks(mp, timestampSeconds = 0f, flipY = true)
        assertTrue(frame.headLeft != null && frame.headForward != null)
        // Head center should sit between ears (z ~= 0), NOT shifted forward to nose!
        assertEquals(0f, frame.positions[RigSlot.Head]!!.z, 1e-4f)

        val solver = PoseLandmarkSolver(rig)
        val pose = AnimationPose(rig)
        solver.solveFrame(frame, pose)
        val headRot = pose.boneRotation(3)
        // Head should stay nearly identity (|w| > 0.995 -> < 11 deg error; actually ~0 deg!) despite nose being +0.10m forward!
        assertTrue(
            kotlin.math.abs(headRot.w) > 0.995f,
            "Expected level head rotation (|w| > 0.995), got $headRot",
        )
    }

    @Test
    fun neutralFramePreservesBindPoseWhenHipsHasRotatedRootAncestors() {
        // Real glTF/3dsMax/Blender rigs wrap Hips under rotated Armature/RootNode ancestors!
        val base = buildHumanoidRig(facingSign = 1f, scale = 1f)
        val rootRot = Quat(0.70710677f, 0f, 0f, 0.70710677f) // +90 deg X
        val wrapperRot = Quat(-0.5f, 0.5f, -0.5f, 0.5f) // -120 deg diagonal
        val hipsCompRot = Quat(-0.5f, -0.5f, 0.5f, 0.5f) // compensates wrapper + root so Hips is upright
        val shiftedBones = ArrayList<Bone>(base.bones.size + 2)
        shiftedBones += Bone(Vec3f.ZERO, rootRot, Vec3f.ONE, null, listOf(1), "Armature")
        shiftedBones += Bone(Vec3f.ZERO, wrapperRot, Vec3f.ONE, null, listOf(2), "RootWrapper")
        for ((idx, b) in base.bones.withIndex()) {
            val shiftedChildren = b.children.map { it + 2 }
            shiftedBones += if (idx == 0) {
                b.copy(rotation = hipsCompRot, children = shiftedChildren)
            } else {
                b.copy(children = shiftedChildren)
            }
        }
        val wrappedRig = Skeleton(shiftedBones, roots = listOf(0))
        val match = wrappedRig.matchProfile(RigProfile.Humanoid)
        val solver = PoseLandmarkSolver(wrappedRig, match)

        // Feed exact bind-pose world positions as landmarks -> every bone should stay at bind pose!
        val bindPose = AnimationPose(wrappedRig)
        val positions = match.slotToBone.mapValues { (_, boneIdx) -> boneWorldPos(wrappedRig, bindPose, boneIdx) }
        val neutralFrame = HumanoidLandmarkFrame(timestampSeconds = 0f, positions = positions)
        val outPose = AnimationPose(wrappedRig)
        solver.solveFrame(neutralFrame, outPose)

        val hipsBone = match.slotToBone[RigSlot.Hips]!!
        val spineBone = match.slotToBone[RigSlot.Spine]!!
        val headBone = match.slotToBone[RigSlot.Head]!!
        for (boneIdx in listOf(hipsBone, spineBone, headBone)) {
            val expected = wrappedRig.bones[boneIdx].rotation
            val actual = outPose.boneRotation(boneIdx)
            val dot = kotlin.math.abs(
                expected.x * actual.x + expected.y * actual.y + expected.z * actual.z + expected.w * actual.w,
            )
            assertTrue(dot > 0.999f, "Bone $boneIdx (${wrappedRig.bones[boneIdx].name}) drifted from bind: dot=$dot expected=$expected actual=$actual")
        }
    }

    @Test
    fun solvesForwardKneeAndArmMotionOnMirroredNegativeZFacingRig() {
        // Legacy left-handed rig exported to right-handed space: bones named "Left*" sit at +X
        // while the mesh and knees actually face -Z (negative dot against (Left - Right) x Up).
        val mirroredRig = buildHumanoidRig(facingSign = 1f, scale = 1f)
        val solver = PoseLandmarkSolver(
            targetSkeleton = mirroredRig,
            config = LandmarkSolveConfig(
                smoothingAlpha = 1f,
                targetForward = Vec3f(0f, 0f, -1f),
            ),
        )
        // MediaPipe frame: subject faces +Z, reaches both hands forward (+Z) and bends knees forward (+Z).
        val mp = FloatArray(33 * 3)
        fun setPt(idx: Int, x: Float, yUp: Float, z: Float) {
            mp[idx * 3] = x
            mp[idx * 3 + 1] = -yUp
            mp[idx * 3 + 2] = z
        }
        setPt(0, 0f, 1.66f, 0.10f)
        setPt(7, 0.08f, 1.66f, 0.0f)
        setPt(8, -0.08f, 1.66f, 0.0f)
        setPt(11, 0.20f, 1.48f, 0f)
        setPt(12, -0.20f, 1.48f, 0f)
        setPt(13, 0.20f, 1.32f, 0.22f)
        setPt(14, -0.20f, 1.32f, 0.22f)
        setPt(15, 0.20f, 1.32f, 0.46f)
        setPt(16, -0.20f, 1.32f, 0.46f)
        setPt(23, 0.12f, 0.92f, 0f)
        setPt(24, -0.12f, 0.92f, 0f)
        setPt(25, 0.12f, 0.48f, 0.28f)
        setPt(26, -0.12f, 0.48f, 0.28f)
        setPt(27, 0.12f, 0.0f, 0f)
        setPt(28, -0.12f, 0.0f, 0f)
        val frame = HumanoidLandmarkFrame.fromMediaPipeWorldLandmarks(mp, timestampSeconds = 0f, flipY = true)

        val clip = solver.buildClip(listOf(frame), clipName = "mirrored_forward_check")
        val pose = AnimationPose(mirroredRig)
        pose.sample(clip, 0f)

        // Both knees (bones 11 and 14) and both hands (bones 6 and 9) must move toward -Z (the rig's true front)!
        val kneeAZ = boneWorldPos(mirroredRig, pose, 11).z
        val kneeBZ = boneWorldPos(mirroredRig, pose, 14).z
        val handAZ = boneWorldPos(mirroredRig, pose, 6).z
        val handBZ = boneWorldPos(mirroredRig, pose, 9).z
        assertTrue(kneeAZ < -0.15f && kneeBZ < -0.15f, "Expected knees to bend forward (-Z), got kneeAZ=$kneeAZ kneeBZ=$kneeBZ")
        assertTrue(handAZ < -0.30f && handBZ < -0.30f, "Expected hands to reach forward (-Z), got handAZ=$handAZ handBZ=$handBZ")
    }

    @Test
    fun clavicleFollowSharesOverheadArmElevationAndReducesUpperArmStrain() {
        // Generic humanoid rig with dedicated LeftShoulder / RightShoulder clavicle bones between Spine and UpperArm.
        val bones = listOf(
            Bone(Vec3f(0f, 1.0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(1, 12, 15), "Hips"),
            Bone(Vec3f(0f, 0.25f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(2, 4, 8), "Spine"),
            Bone(Vec3f(0f, 0.25f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(3), "Neck"),
            Bone(Vec3f(0f, 0.18f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "Head"),
            Bone(Vec3f(0.08f, 0.22f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(5), "LeftShoulder"),
            Bone(Vec3f(0.12f, -0.02f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(6), "LeftUpperArm"),
            Bone(Vec3f(0.20f, -0.22f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(7), "LeftLowerArm"),
            Bone(Vec3f(0.18f, -0.18f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "LeftHand"),
            Bone(Vec3f(-0.08f, 0.22f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(9), "RightShoulder"),
            Bone(Vec3f(-0.12f, -0.02f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(10), "RightUpperArm"),
            Bone(Vec3f(-0.20f, -0.22f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(11), "RightLowerArm"),
            Bone(Vec3f(-0.18f, -0.18f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "RightHand"),
            Bone(Vec3f(0.12f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(13), "LeftUpperLeg"),
            Bone(Vec3f(0f, -0.5f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(14), "LeftLowerLeg"),
            Bone(Vec3f(0f, -0.5f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "LeftFoot"),
            Bone(Vec3f(-0.12f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(16), "RightUpperLeg"),
            Bone(Vec3f(0f, -0.5f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(17), "RightLowerLeg"),
            Bone(Vec3f(0f, -0.5f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "RightFoot"),
        )
        val rig = Skeleton(bones, roots = listOf(0))
        val raisedFrame = HumanoidLandmarkFrame(
            timestampSeconds = 0f,
            positions = mapOf(
                RigSlot.Hips to Vec3f(0f, 1.0f, 0f),
                RigSlot.Spine to Vec3f(0f, 1.25f, 0f),
                RigSlot.Neck to Vec3f(0f, 1.50f, 0f),
                RigSlot.Head to Vec3f(0f, 1.68f, 0f),
                RigSlot.LeftUpperArm to Vec3f(0.20f, 1.45f, 0f),
                RigSlot.LeftLowerArm to Vec3f(0.24f, 1.74f, 0.05f),
                RigSlot.LeftHand to Vec3f(0.10f, 1.96f, 0.08f),
                RigSlot.RightUpperArm to Vec3f(-0.20f, 1.45f, 0f),
                RigSlot.RightLowerArm to Vec3f(-0.40f, 1.23f, 0f),
                RigSlot.RightHand to Vec3f(-0.58f, 1.05f, 0f),
                RigSlot.LeftUpperLeg to Vec3f(0.12f, 1.0f, 0f),
                RigSlot.LeftLowerLeg to Vec3f(0.12f, 0.5f, 0f),
                RigSlot.LeftFoot to Vec3f(0.12f, 0f, 0f),
                RigSlot.RightUpperLeg to Vec3f(-0.12f, 1.0f, 0f),
                RigSlot.RightLowerLeg to Vec3f(-0.12f, 0.5f, 0f),
                RigSlot.RightFoot to Vec3f(-0.12f, 0f, 0f),
            ),
        )

        val withClav = PoseLandmarkSolver(rig, config = LandmarkSolveConfig(smoothingAlpha = 1f, clavicleFollowWeight = 0.30f))
        val noClav = PoseLandmarkSolver(rig, config = LandmarkSolveConfig(smoothingAlpha = 1f, clavicleFollowWeight = 0f))
        val clipWith = withClav.buildClip(listOf(raisedFrame))
        val clipNo = noClav.buildClip(listOf(raisedFrame))

        // Clavicle channel (bone 4) must be baked into the clip and rotate upward when raising the arm!
        assertTrue(clipWith.channels.any { it.targetBone == 4 }, "Expected clavicle bone 4 channel in baked clip")
        val poseWith = AnimationPose(rig).also { it.sample(clipWith, 0f) }
        val poseNo = AnimationPose(rig).also { it.sample(clipNo, 0f) }

        val clavRot = poseWith.boneRotation(4)
        assertTrue(kotlin.math.abs(clavRot.w) < 0.985f, "Expected LeftShoulder clavicle to follow raised arm, got $clavRot")
        // UpperArm local rotation (bone 5) must be smaller when clavicle shares part of the lift (|w| closer to 1)!
        val uaWithW = kotlin.math.abs(poseWith.boneRotation(5).w)
        val uaNoW = kotlin.math.abs(poseNo.boneRotation(5).w)
        assertTrue(uaWithW > uaNoW + 0.05f, "Expected clavicle follow to reduce UpperArm local rotation: withW=$uaWithW noW=$uaNoW")
        // Hand still reaches high overhead!
        assertTrue(boneWorldPos(rig, poseWith, 7).y > boneWorldPos(rig, poseWith, 5).y + 0.30f)
    }

    private companion object {
        fun buildHumanoidRig(facingSign: Float, scale: Float): Skeleton {
            // Left is +X when facing +Z, and -X when facing -Z (right-handed anatomical symmetry).
            val leftX = facingSign
            val bones = listOf(
                Bone(Vec3f(0f, 1.0f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(1, 10, 13), "Hips"),
                Bone(Vec3f(0f, 0.25f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(2, 4, 7), "Spine"),
                Bone(Vec3f(0f, 0.25f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(3), "Neck"),
                Bone(Vec3f(0f, 0.18f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "Head"),
                Bone(Vec3f(0.2f * leftX * scale, 0.22f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(5), "LeftUpperArm"),
                Bone(Vec3f(0.3f * leftX * scale, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(6), "LeftLowerArm"),
                Bone(Vec3f(0.25f * leftX * scale, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "LeftHand"),
                Bone(Vec3f(-0.2f * leftX * scale, 0.22f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(8), "RightUpperArm"),
                Bone(Vec3f(-0.3f * leftX * scale, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(9), "RightLowerArm"),
                Bone(Vec3f(-0.25f * leftX * scale, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "RightHand"),
                Bone(Vec3f(0.12f * leftX * scale, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(11), "LeftUpperLeg"),
                Bone(Vec3f(0f, -0.5f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(12), "LeftLowerLeg"),
                Bone(Vec3f(0f, -0.5f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "LeftFoot"),
                Bone(Vec3f(-0.12f * leftX * scale, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(14), "RightUpperLeg"),
                Bone(Vec3f(0f, -0.5f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(15), "RightLowerLeg"),
                Bone(Vec3f(0f, -0.5f * scale, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "RightFoot"),
            )
            return Skeleton(bones, roots = listOf(0))
        }

        fun boneWorldPos(skeleton: Skeleton, pose: AnimationPose, bone: Int): Vec3f {
            val ws = IkPoseWorkspace(skeleton, intArrayOf(bone))
            ws.evaluatePose(pose)
            return ws.readChainWorldPos(0, Vec3f())
        }

        fun measureFrameToFrameDelta(skeleton: Skeleton, clip: AnimationClip, bone: Int, samples: Int): Float {
            val pose = AnimationPose(skeleton)
            var prev: Vec3f? = null
            var total = 0f
            for (i in 0 until samples) {
                val t = clip.duration * i / (samples - 1).coerceAtLeast(1)
                pose.sample(clip, t)
                val p = boneWorldPos(skeleton, pose, bone)
                if (prev != null) total += IkPoseWorkspace.distanceBetween(prev, p)
                prev = p
            }
            return total
        }
    }
}
