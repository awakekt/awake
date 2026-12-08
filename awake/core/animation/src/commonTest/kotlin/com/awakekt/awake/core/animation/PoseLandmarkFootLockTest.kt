/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PoseLandmarkFootLockTest {
    @Test
    fun pinPlantedFeetReducesStanceDriftWhilePreservingAirborneSwingHeight() {
        val rig = buildBipedSkeleton()
        // Construct a 31-frame (1.0s @ 30Hz) walking clip via PoseLandmarkSolver where:
        // - Frames 0..14: Left foot is on the ground (y ~= 0.0) but skates horizontally by 0.14m in Z;
        //   Right foot lifts cleanly into an airborne swing peaking at y = 0.28m around frame 7!
        // - Frames 16..30: Right foot is on the ground (y ~= 0.0) with 0.14m horizontal skate;
        //   Left foot lifts into an airborne swing peaking at y = 0.28m around frame 23!
        val frames = buildSkatingWalkLandmarks(frameCount = 31)
        val solver = PoseLandmarkSolver(
            targetSkeleton = rig,
            config = LandmarkSolveConfig(
                smoothingAlpha = 0.9f,
                groundFloorY = 0f,
                alignInitialFacingToTarget = true,
            ),
        )
        val rawClip = solver.buildClip(frames, clipName = "walk_skate")
        val cleanedClip = rawClip.pinPlantedFeet(
            skeleton = rig,
            config = FootLockConfig(
                floorY = 0f,
                maxContactHeight = 0.08f,
                maxHorizontalSpeed = 0.45f,
                minStanceFrames = 4,
                blendFrames = 3,
                sampleRateHz = 30f,
            ),
            newName = "walk_locked",
        )
        assertEquals("walk_locked", cleanedClip.name)
        assertEquals(rawClip.duration, cleanedClip.duration, 1e-4f)

        // Left foot stance interior (frames 2..12): horizontal drift must drop substantially!
        val rawLeftStanceDrift = measureHorizontalSpan(rig, rawClip, bone = 3, startFrame = 2, endFrame = 12)
        val cleanLeftStanceDrift = measureHorizontalSpan(rig, cleanedClip, bone = 3, startFrame = 2, endFrame = 12)
        assertTrue(rawLeftStanceDrift > 0.05f, "Test setup should exhibit noticeable raw skate: $rawLeftStanceDrift")
        assertTrue(
            cleanLeftStanceDrift < rawLeftStanceDrift * 0.25f,
            "Expected pinPlantedFeet to reduce left stance drift >75%: raw=$rawLeftStanceDrift clean=$cleanLeftStanceDrift",
        )

        // Right foot stance interior (frames 18..28): horizontal drift must also drop substantially!
        val rawRightStanceDrift = measureHorizontalSpan(rig, rawClip, bone = 6, startFrame = 18, endFrame = 28)
        val cleanRightStanceDrift = measureHorizontalSpan(rig, cleanedClip, bone = 6, startFrame = 18, endFrame = 28)
        assertTrue(rawRightStanceDrift > 0.05f, "Test setup should exhibit noticeable right raw skate: $rawRightStanceDrift")
        assertTrue(
            cleanRightStanceDrift < rawRightStanceDrift * 0.25f,
            "Expected pinPlantedFeet to reduce right stance drift >75%: raw=$rawRightStanceDrift clean=$cleanRightStanceDrift",
        )

        // Airborne swing peaks must remain preserved!
        val rawRightPeakY = measureMaxHeight(rig, rawClip, bone = 6, startFrame = 4, endFrame = 11)
        val cleanRightPeakY = measureMaxHeight(rig, cleanedClip, bone = 6, startFrame = 4, endFrame = 11)
        assertTrue(rawRightPeakY > 0.15f, "Expected right swing peak > 0.15m, got $rawRightPeakY")
        assertEquals(rawRightPeakY, cleanRightPeakY, 0.02f, "Airborne right swing height must be preserved")

        val rawLeftPeakY = measureMaxHeight(rig, rawClip, bone = 3, startFrame = 20, endFrame = 27)
        val cleanLeftPeakY = measureMaxHeight(rig, cleanedClip, bone = 3, startFrame = 20, endFrame = 27)
        assertTrue(rawLeftPeakY > 0.15f, "Expected left swing peak > 0.15m, got $rawLeftPeakY")
        assertEquals(rawLeftPeakY, cleanLeftPeakY, 0.02f, "Airborne left swing height must be preserved")
    }

    @Test
    fun pinPlantedFeetLeavesFullyAirborneClipUntouched() {
        val rig = buildBipedSkeleton()
        val times = floatArrayOf(0f, 0.5f, 1.0f)
        // Hips lifted high so both feet remain well above maxContactHeight throughout.
        val hipsTrans = floatArrayOf(0f, 1.6f, 0f, 0f, 1.8f, 0.2f, 0f, 1.6f, 0.4f)
        val clip = AnimationClip(
            name = "jump",
            channels = listOf(
                AnimationChannel(0, AnimationProperty.Translation, AnimationSampler(times, hipsTrans, 3)),
            ),
        )
        val cleaned = clip.pinPlantedFeet(rig, FootLockConfig(floorY = 0f, maxContactHeight = 0.08f), newName = "jump_clean")
        assertEquals("jump_clean", cleaned.name)
        assertEquals(1, cleaned.channels.size)
        val p0 = AnimationPose(rig).apply { sample(clip, 0.5f) }
        val p1 = AnimationPose(rig).apply { sample(cleaned, 0.5f) }
        assertEquals(p0.boneTranslation(0), p1.boneTranslation(0))
    }

    private companion object {
        const val FPS = 30f

        fun buildBipedSkeleton(): Skeleton = Skeleton(
            bones = listOf(
                Bone(Vec3f(0f, 1.0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(1, 4, 7), "Hips"),
                Bone(Vec3f(0.12f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(2), "LeftUpperLeg"),
                Bone(Vec3f(0f, -0.50f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(3), "LeftLowerLeg"),
                Bone(Vec3f(0f, -0.50f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "LeftFoot"),
                Bone(Vec3f(-0.12f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(5), "RightUpperLeg"),
                Bone(Vec3f(0f, -0.50f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(6), "RightLowerLeg"),
                Bone(Vec3f(0f, -0.50f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "RightFoot"),
                Bone(Vec3f(0f, 0.25f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(8, 10, 13), "Spine"),
                Bone(Vec3f(0f, 0.25f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(9), "Neck"),
                Bone(Vec3f(0f, 0.18f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "Head"),
                Bone(Vec3f(0.20f, 0.22f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(11), "LeftUpperArm"),
                Bone(Vec3f(0.28f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(12), "LeftLowerArm"),
                Bone(Vec3f(0.24f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "LeftHand"),
                Bone(Vec3f(-0.20f, 0.22f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(14), "RightUpperArm"),
                Bone(Vec3f(-0.28f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(15), "RightLowerArm"),
                Bone(Vec3f(-0.24f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "RightHand"),
            ),
            roots = listOf(0),
        )

        fun buildSkatingWalkLandmarks(frameCount: Int): List<HumanoidLandmarkFrame> = List(frameCount) { f ->
            val time = f / FPS
            val hipZ = f * 0.008f
            val hipY = 0.94f
            val lHip = Vec3f(0.12f, hipY, hipZ)
            val rHip = Vec3f(-0.12f, hipY, hipZ)

            // Phase 0 (frames 0..14): Left stance (skating +0.14m in Z at y=0), Right bent-knee swing (peak > 0.25m).
            // Phase 1 (frames 16..30): Right stance (skating +0.14m in Z at y=0), Left bent-knee swing (peak > 0.25m).
            val lKnee: Vec3f
            val leftFoot: Vec3f
            val rKnee: Vec3f
            val rightFoot: Vec3f
            if (f <= 14) {
                val u = f / 14f
                val swingArc = sin(u * PI.toFloat())
                leftFoot = Vec3f(0.12f, 0.0f, -0.06f + u * 0.14f)
                lKnee = Vec3f(0.12f, 0.47f, (lHip.z + leftFoot.z) * 0.5f + 0.14f)
                rKnee = Vec3f(-0.12f, hipY - 0.47f + 0.20f * swingArc, rHip.z + 0.14f + 0.28f * swingArc)
                rightFoot = Vec3f(-0.12f, 0.32f * swingArc, rKnee.z - 0.14f - 0.22f * swingArc)
            } else {
                val u = ((f - 15) / 15f).coerceIn(0f, 1f)
                val swingArc = sin(u * PI.toFloat())
                rightFoot = Vec3f(-0.12f, 0.0f, 0.18f + u * 0.14f)
                rKnee = Vec3f(-0.12f, 0.47f, (rHip.z + rightFoot.z) * 0.5f + 0.14f)
                lKnee = Vec3f(0.12f, hipY - 0.47f + 0.20f * swingArc, lHip.z + 0.14f + 0.28f * swingArc)
                leftFoot = Vec3f(0.12f, 0.32f * swingArc, lKnee.z - 0.14f - 0.22f * swingArc)
            }

            HumanoidLandmarkFrame(
                timestampSeconds = time,
                positions = mapOf(
                    RigSlot.Hips to Vec3f(0f, hipY, hipZ),
                    RigSlot.Spine to Vec3f(0f, hipY + 0.25f, hipZ),
                    RigSlot.Neck to Vec3f(0f, hipY + 0.50f, hipZ),
                    RigSlot.Head to Vec3f(0f, hipY + 0.68f, hipZ),
                    RigSlot.LeftUpperArm to Vec3f(0.20f, hipY + 0.47f, hipZ),
                    RigSlot.LeftLowerArm to Vec3f(0.48f, hipY + 0.47f, hipZ),
                    RigSlot.LeftHand to Vec3f(0.72f, hipY + 0.47f, hipZ),
                    RigSlot.RightUpperArm to Vec3f(-0.20f, hipY + 0.47f, hipZ),
                    RigSlot.RightLowerArm to Vec3f(-0.48f, hipY + 0.47f, hipZ),
                    RigSlot.RightHand to Vec3f(-0.72f, hipY + 0.47f, hipZ),
                    RigSlot.LeftUpperLeg to lHip,
                    RigSlot.LeftLowerLeg to lKnee,
                    RigSlot.LeftFoot to leftFoot,
                    RigSlot.RightUpperLeg to rHip,
                    RigSlot.RightLowerLeg to rKnee,
                    RigSlot.RightFoot to rightFoot,
                ),
            )
        }

        fun sampleFootWorldPositions(
            rig: Skeleton,
            clip: AnimationClip,
            bone: Int,
            startFrame: Int,
            endFrame: Int,
        ): List<Vec3f> {
            val parentOf = buildParentIndices(rig)
            val topo = buildTopologicalOrder(rig, parentOf)
            val pose = AnimationPose(rig)
            val gPos = FloatArray(rig.bones.size * 3)
            val gRot = FloatArray(rig.bones.size * 4)
            val gScale = FloatArray(rig.bones.size * 3)
            return (startFrame..endFrame).map { f ->
                pose.resetToBindPose()
                pose.sample(clip, f / FPS)
                evaluateSkeletonGlobals(rig, parentOf, topo, pose, gPos, gRot, gScale)
                Vec3f(gPos[bone * 3], gPos[bone * 3 + 1], gPos[bone * 3 + 2])
            }
        }

        fun measureHorizontalSpan(rig: Skeleton, clip: AnimationClip, bone: Int, startFrame: Int, endFrame: Int): Float {
            val pts = sampleFootWorldPositions(rig, clip, bone, startFrame, endFrame)
            var maxDist = 0f
            for (i in pts.indices) {
                for (j in i + 1 until pts.size) {
                    val dx = pts[i].x - pts[j].x
                    val dz = pts[i].z - pts[j].z
                    val d = sqrt(dx * dx + dz * dz)
                    if (d > maxDist) maxDist = d
                }
            }
            return maxDist
        }

        fun measureMaxHeight(rig: Skeleton, clip: AnimationClip, bone: Int, startFrame: Int, endFrame: Int): Float =
            sampleFootWorldPositions(rig, clip, bone, startFrame, endFrame).maxOf { it.y }
    }
}
