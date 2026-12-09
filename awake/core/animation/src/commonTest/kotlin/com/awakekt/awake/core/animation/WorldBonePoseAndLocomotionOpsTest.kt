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
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WorldBonePoseAndLocomotionOpsTest {
    @Test
    fun worldBonePoseSolverKeepsChildWorldOrientationInvariantToParentPitch() {
        // 3-bone vertical chain: Pelvis(0) -> Thigh(1) -> Foot(2), with non-trivial bind rotations.
        val skeleton = Skeleton(
            bones = listOf(
                testBone(
                    name = "Pelvis",
                    translation = Vec3f(0f, 1.0f, 0f),
                    rotation = Quat.fromAxisAngle(Vec3f.UP, 0.35f),
                    children = listOf(1),
                ),
                testBone(
                    name = "Thigh",
                    translation = Vec3f(0f, -0.5f, 0f),
                    rotation = Quat.fromAxisAngle(Vec3f.RIGHT, -0.25f),
                    children = listOf(2),
                ),
                testBone(
                    name = "Foot",
                    translation = Vec3f(0f, -0.5f, 0f),
                    rotation = Quat.fromAxisAngle(Vec3f(0f, 0f, 1f), 0.15f),
                    children = emptyList(),
                ),
            ),
            roots = listOf(0),
        )
        val solver = WorldBonePoseSolver(skeleton)
        val pose = AnimationPose(skeleton)

        val pelvisDelta = Quat.fromAxisAngle(Vec3f.RIGHT, 0.70f)
        val thighDelta = Quat.fromAxisAngle(Vec3f.RIGHT, -0.45f)
        // Pin Foot to Quat.IDENTITY world delta (keep exact reference world orientation despite pelvis+thigh pitch!).
        solver.applyWorldRotationDeltas(
            pose = pose,
            rootBoneIndex = 0,
            rootWorldOffset = Vec3f(0f, 0.25f, -0.40f),
        ) { boneIndex ->
            when (boneIndex) {
                0 -> pelvisDelta
                1 -> thighDelta
                2 -> Quat.IDENTITY
                else -> null
            }
        }

        val worldRots = computeWorldRotations(skeleton, pose)
        val expectedPelvisW = normalizeQuat(solver.referenceWorldRotation(0) * pelvisDelta)
        val expectedThighW = normalizeQuat(solver.referenceWorldRotation(1) * thighDelta)
        val expectedFootW = solver.referenceWorldRotation(2)

        assertQuatEquivalent(expectedPelvisW, worldRots[0], 1e-4f)
        assertQuatEquivalent(expectedThighW, worldRots[1], 1e-4f)
        assertQuatEquivalent(expectedFootW, worldRots[2], 1e-4f)

        val rootPos = pose.boneTranslation(0)
        assertEquals(0f, rootPos.x, 1e-4f)
        assertEquals(1.25f, rootPos.y, 1e-4f)
        assertEquals(-0.40f, rootPos.z, 1e-4f)
    }

    @Test
    fun worldBonePoseSolverNullDeltaRidesWithParentAndBakeClipClosesLoopSmoothly() {
        val skeleton = Skeleton(
            bones = listOf(
                testBone(name = "Root", translation = Vec3f(0f, 0f, 0f), children = listOf(1)),
                testBone(
                    name = "Pelvis",
                    translation = Vec3f(0f, 1f, 0f),
                    rotation = Quat.fromAxisAngle(Vec3f.UP, 0.5f),
                    children = listOf(2),
                ),
                testBone(name = "Tail", translation = Vec3f(0f, 0f, 0.5f), children = emptyList()),
            ),
            roots = listOf(0),
        )
        val solver = WorldBonePoseSolver(skeleton)

        val clip = solver.bakeWorldDeltaClip(
            name = "procedural_bob",
            durationSeconds = 0.8f,
            sampleRateHz = 30f,
            looping = true,
            rootBoneIndex = 1,
            rootWorldOffset = { u -> Vec3f(0f, 0.15f * sin(u * TWO_PI), 0f) },
        ) { boneIndex, u ->
            when (boneIndex) {
                1 -> Quat.fromAxisAngle(Vec3f.RIGHT, 0.4f * sin(u * TWO_PI))
                else -> null // Tail passively rides along with Pelvis!
            }
        }

        assertEquals("procedural_bob", clip.name)
        assertEquals(0.8f, clip.duration, 1e-4f)

        val startPose = AnimationPose(skeleton).apply { sample(clip, 0f) }
        val endPose = AnimationPose(skeleton).apply { sample(clip, clip.duration) }
        for (b in skeleton.bones.indices) {
            assertQuatEquivalent(startPose.boneRotation(b), endPose.boneRotation(b), 1e-4f)
            assertVecNear(startPose.boneTranslation(b), endPose.boneTranslation(b), 1e-4f)
        }

        // At u = 0.25, Tail had null delta so its local rotation must still equal bind rotation (IDENTITY).
        val quarterPose = AnimationPose(skeleton).apply { sample(clip, clip.duration * 0.25f) }
        assertQuatEquivalent(Quat.IDENTITY, quarterPose.boneRotation(2), 1e-4f)
        // And Pelvis world offset (0, +0.15, 0) must be preserved accurately in local space.
        assertEquals(1.15f, quarterPose.boneTranslation(1).y, 1e-3f)
    }

    @Test
    fun measureContactLocomotionSpeedRecoversPlantedVelocityAndFlagsMoonwalking() {
        // Two alternating feet whose stance phase sweeps backward along +Z at exact speed 2.0 m/s
        // while forwardAxis is -Z (Awake/glTF forward).
        val skeleton = buildTwoFootWalkerSkeleton()
        val forwardClip = buildSyntheticFootCycleClip(
            durationSeconds = 1.0f,
            stanceSpeed = 2.0f,
            reverseSlip = false,
        )
        val metrics = forwardClip.measureContactLocomotionSpeed(
            skeleton = skeleton,
            contactBoneIndices = listOf(1, 2),
            forwardAxis = Vec3f(0f, 0f, -1f),
            sampleCount = 80,
        )

        assertTrue(metrics.forwardContactSamples > 20, "Expected forward contact samples, got $metrics")
        assertEquals(0, metrics.backwardSlipSamples, "Clean forward walk must have zero backward slip")
        assertEquals(0f, metrics.slipRatio, 1e-6f)
        assertEquals(2.0f, metrics.medianContactSpeed, 0.15f)
        assertEquals(2.0f, metrics.meanContactSpeed, 0.15f)

        // Now reverse the foot sweep while planted -> must flag backward slip (moonwalk)!
        val moonwalkClip = buildSyntheticFootCycleClip(
            durationSeconds = 1.0f,
            stanceSpeed = 2.0f,
            reverseSlip = true,
        )
        val moonwalkMetrics = moonwalkClip.measureContactLocomotionSpeed(
            skeleton = skeleton,
            contactBoneIndices = listOf(1, 2),
            forwardAxis = Vec3f(0f, 0f, -1f),
            sampleCount = 80,
        )

        assertEquals(0, moonwalkMetrics.forwardContactSamples)
        assertTrue(moonwalkMetrics.backwardSlipSamples > 20, "Expected moonwalk slip detection, got $moonwalkMetrics")
        assertTrue(moonwalkMetrics.slipRatio > 0.9f)
        assertEquals(0f, moonwalkMetrics.medianContactSpeed, 1e-6f)
    }

    @Test
    fun findPeakForwardPhaseAndRephaseBoneGroupsConvertsFourBeatWalkToRotaryGallop() {
        // Quadruped with 4 legs swinging along world X (pitch about +X swings foot along -Z/+Z).
        val skeleton = Skeleton(
            bones = listOf(
                testBone(name = "Hips", translation = Vec3f(0f, 1f, 0f), children = listOf(1, 2, 3, 4)),
                testBone(name = "FrontLeft", translation = Vec3f(-0.3f, 0f, -0.5f), children = listOf(5)),
                testBone(name = "FrontRight", translation = Vec3f(0.3f, 0f, -0.5f), children = listOf(6)),
                testBone(name = "BackLeft", translation = Vec3f(-0.3f, 0f, 0.5f), children = listOf(7)),
                testBone(name = "BackRight", translation = Vec3f(0.3f, 0f, 0.5f), children = listOf(8)),
                testBone(name = "FrontLeftFoot", translation = Vec3f(0f, -1f, 0f)),
                testBone(name = "FrontRightFoot", translation = Vec3f(0f, -1f, 0f)),
                testBone(name = "BackLeftFoot", translation = Vec3f(0f, -1f, 0f)),
                testBone(name = "BackRightFoot", translation = Vec3f(0f, -1f, 0f)),
            ),
            roots = listOf(0),
        )
        // Author 4-beat walk with peaks at LF=0.00, RF=0.50, LH=0.25, RH=0.75 and amplitude 0.40 rad.
        val walkClip = buildFourLegWalkClip(
            durationSeconds = 1.0f,
            legPeakPhases = floatArrayOf(0.00f, 0.50f, 0.25f, 0.75f),
            amplitudeRad = 0.40f,
        )

        val peakLF = walkClip.findPeakForwardPhase(skeleton, boneIndex = 5, sampleCount = 100)
        val peakRF = walkClip.findPeakForwardPhase(skeleton, boneIndex = 6, sampleCount = 100)
        val peakLH = walkClip.findPeakForwardPhase(skeleton, boneIndex = 7, sampleCount = 100)
        val peakRH = walkClip.findPeakForwardPhase(skeleton, boneIndex = 8, sampleCount = 100)

        assertPhaseNear(0.00f, peakLF, 0.03f)
        assertPhaseNear(0.50f, peakRF, 0.03f)
        assertPhaseNear(0.25f, peakLH, 0.03f)
        assertPhaseNear(0.75f, peakRH, 0.03f)

        // Rephase into rotary gallop timing (LF=0.00, RF=0.14, LH=0.48, RH=0.62) with 1.5x stride gain!
        val targetLF = 0.00f
        val targetRF = 0.14f
        val targetLH = 0.48f
        val targetRH = 0.62f
        val gallop = walkClip.rephaseBoneGroups(
            skeleton = skeleton,
            groups = listOf(
                BonePhaseGroup(setOf(1, 5), phaseShift = peakLF - targetLF, rotationGain = 1.5f),
                BonePhaseGroup(setOf(2, 6), phaseShift = peakRF - targetRF, rotationGain = 1.5f),
                BonePhaseGroup(setOf(3, 7), phaseShift = peakLH - targetLH, rotationGain = 1.5f),
                BonePhaseGroup(setOf(4, 8), phaseShift = peakRH - targetRH, rotationGain = 1.5f),
            ),
            durationSeconds = 0.6f,
            sampleRateHz = 60f,
            newName = "rotary_gallop",
        )

        assertEquals("rotary_gallop", gallop.name)
        assertEquals(0.6f, gallop.duration, 1e-4f)
        assertPhaseNear(targetLF, gallop.findPeakForwardPhase(skeleton, 5, sampleCount = 100), 0.03f)
        assertPhaseNear(targetRF, gallop.findPeakForwardPhase(skeleton, 6, sampleCount = 100), 0.03f)
        assertPhaseNear(targetLH, gallop.findPeakForwardPhase(skeleton, 7, sampleCount = 100), 0.03f)
        assertPhaseNear(targetRH, gallop.findPeakForwardPhase(skeleton, 8, sampleCount = 100), 0.03f)

        // Verify stride gain amplified leg rotation from 0.40 rad -> 0.60 rad at LF peak (u = 0f).
        val gallopPeakPose = AnimationPose(skeleton).apply { sample(gallop, 0f) }
        val expectedPeakRot = Quat.fromAxisAngle(Vec3f.RIGHT, 0.60f)
        assertQuatEquivalent(expectedPeakRot, gallopPeakPose.boneRotation(1), 1e-2f)

        // Verify seamless loop closure at t = 0 and t = duration.
        val endPose = AnimationPose(skeleton).apply { sample(gallop, gallop.duration) }
        for (b in 1..4) {
            assertQuatEquivalent(gallopPeakPose.boneRotation(b), endPose.boneRotation(b), 1e-3f)
        }
    }

    @Test
    fun rephaseBoneGroupsRejectsOverlappingGroups() {
        val skeleton = buildTwoFootWalkerSkeleton()
        val clip = buildSyntheticFootCycleClip(1.0f, 1.5f, reverseSlip = false)
        assertFailsWith<IllegalArgumentException> {
            clip.rephaseBoneGroups(
                skeleton = skeleton,
                groups = listOf(
                    BonePhaseGroup(setOf(1), phaseShift = 0.1f),
                    BonePhaseGroup(setOf(1, 2), phaseShift = 0.5f),
                ),
            )
        }
    }

    private fun testBone(
        name: String,
        translation: Vec3f = Vec3f.ZERO,
        rotation: Quat = Quat.IDENTITY,
        children: List<Int> = emptyList(),
    ): Bone = Bone(
        translation = translation,
        rotation = rotation,
        scale = Vec3f(1f, 1f, 1f),
        matrix = null,
        children = children,
        name = name,
    )

    private fun buildTwoFootWalkerSkeleton(): Skeleton = Skeleton(
        bones = listOf(
            testBone(name = "Hips", translation = Vec3f(0f, 1.0f, 0f), children = listOf(1, 2)),
            testBone(name = "LeftFoot", translation = Vec3f(-0.2f, -1.0f, 0f)),
            testBone(name = "RightFoot", translation = Vec3f(0.2f, -1.0f, 0f)),
        ),
        roots = listOf(0),
    )

    private fun buildSyntheticFootCycleClip(
        durationSeconds: Float,
        stanceSpeed: Float,
        reverseSlip: Boolean,
    ): AnimationClip {
        val samples = 81
        val times = FloatArray(samples) { i -> (i.toFloat() / (samples - 1)) * durationSeconds }
        val leftVals = FloatArray(samples * 3)
        val rightVals = FloatArray(samples * 3)
        val strideDistance = stanceSpeed * (durationSeconds * 0.5f)
        val dirSign = if (reverseSlip) -1f else 1f
        for (i in 0 until samples) {
            val u = if (i == samples - 1) 0f else i.toFloat() / (samples - 1)
            writeFootTrajectory(leftVals, i, -0.2f, u, strideDistance, dirSign)
            writeFootTrajectory(rightVals, i, 0.2f, (u + 0.5f) % 1f, strideDistance, dirSign)
        }
        return AnimationClip(
            name = if (reverseSlip) "moonwalk" else "walk",
            channels = listOf(
                AnimationChannel(1, AnimationProperty.Translation, AnimationSampler(times, leftVals, 3)),
                AnimationChannel(2, AnimationProperty.Translation, AnimationSampler(times.copyOf(), rightVals, 3)),
            ),
        )
    }

    private fun writeFootTrajectory(
        dst: FloatArray,
        index: Int,
        x: Float,
        u: Float,
        strideDistance: Float,
        dirSign: Float,
    ) {
        val halfStride = strideDistance * 0.5f
        val y: Float
        val z: Float
        if (u < 0.5f) {
            // Stance phase on ground (local y = -1f -> world y = 0f), sweeping along +Z (backward) for forward motion.
            val stanceT = u / 0.5f
            y = -1.0f
            z = dirSign * (-halfStride + stanceT * strideDistance)
        } else {
            // Swing phase clears the floor cleanly before returning forward.
            val swingT = (u - 0.5f) / 0.5f
            val lift = sqrt(sin(swingT * PI.toFloat()).coerceAtLeast(0f))
            y = -1.0f + 0.30f * lift
            z = dirSign * (halfStride - swingT * strideDistance)
        }
        dst[index * 3] = x
        dst[index * 3 + 1] = y
        dst[index * 3 + 2] = z
    }

    private fun buildFourLegWalkClip(
        durationSeconds: Float,
        legPeakPhases: FloatArray,
        amplitudeRad: Float,
    ): AnimationClip {
        val frames = 61
        val times = FloatArray(frames) { i -> (i.toFloat() / (frames - 1)) * durationSeconds }
        val channels = ArrayList<AnimationChannel>(4)
        for (leg in 0 until 4) {
            val peak = legPeakPhases[leg]
            val rots = FloatArray(frames * 4)
            for (f in 0 until frames) {
                val u = if (f == frames - 1) 0f else f.toFloat() / (frames - 1)
                // Right-handed rotation of (0, -1, 0) by +angle about +X swings the foot forward along -Z.
                val angle = amplitudeRad * cos((u - peak) * TWO_PI)
                val q = Quat.fromAxisAngle(Vec3f.RIGHT, angle)
                rots[f * 4] = q.x
                rots[f * 4 + 1] = q.y
                rots[f * 4 + 2] = q.z
                rots[f * 4 + 3] = q.w
            }
            channels += AnimationChannel(
                targetBone = leg + 1,
                property = AnimationProperty.Rotation,
                sampler = AnimationSampler(times.copyOf(), rots, 4),
            )
        }
        return AnimationClip(name = "quad_walk", channels = channels)
    }

    private fun computeWorldRotations(skeleton: Skeleton, pose: AnimationPose): Array<Quat> {
        val parentOf = buildParentIndices(skeleton)
        val order = buildTopologicalOrder(skeleton, parentOf)
        val out = Array(skeleton.bones.size) { Quat.IDENTITY }
        for (b in order) {
            val lr = normalizeQuat(pose.boneRotation(b))
            val p = parentOf[b]
            out[b] = if (p < 0) lr else normalizeQuat(lr * out[p])
        }
        return out
    }

    private fun normalizeQuat(q: Quat): Quat {
        val len = sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w)
        return if (len > 1e-6f) Quat(q.x / len, q.y / len, q.z / len, q.w / len) else Quat.IDENTITY
    }

    private fun assertQuatEquivalent(expected: Quat, actual: Quat, tol: Float) {
        val a = normalizeQuat(expected)
        val b = normalizeQuat(actual)
        val absDot = abs(a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w)
        assertTrue(1f - absDot <= tol, "Expected quaternion $a, got $b (1 - |dot| = ${1f - absDot})")
    }

    private fun assertVecNear(expected: Vec3f, actual: Vec3f, tol: Float) {
        assertEquals(expected.x, actual.x, tol)
        assertEquals(expected.y, actual.y, tol)
        assertEquals(expected.z, actual.z, tol)
    }

    private fun assertPhaseNear(expected: Float, actual: Float, tol: Float) {
        val diff = abs(((actual - expected + 1.5f) % 1f) - 0.5f)
        assertTrue(diff <= tol, "Expected phase ~$expected, got $actual (wrapped diff=$diff)")
    }

    private companion object {
        private const val TWO_PI = (2.0 * PI).toFloat()
    }
}
