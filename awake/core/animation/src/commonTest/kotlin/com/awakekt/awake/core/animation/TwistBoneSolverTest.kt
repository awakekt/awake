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
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TwistBoneSolverTest {
    @Test
    fun swingTwistDecomposeReconstructsArbitraryAnd180DegreeRotations() {
        val axes = listOf(
            Vec3f(1f, 0f, 0f),
            Vec3f(0f, 1f, 0f),
            Vec3f(0f, 0f, 1f),
            Vec3f(1f, 2f, -1f), // unnormalized oblique axis
        )
        val rotations = listOf(
            Quat.IDENTITY,
            Quat(0f, 0f, 0f, -1f), // negative identity
            Quat.fromAxisAngle(Vec3f(0f, 1f, 0f), 0.85f), // pure twist on Y
            Quat.fromAxisAngle(Vec3f(1f, 0f, 0f), 1.1f), // pure swing vs Y
            Quat.fromAxisAngle(Vec3f(1f, 0f, 0f), PI.toFloat()), // 180-deg pure swing vs Y
            Quat.fromAxisAngle(Vec3f(0f, 1f, 0f), PI.toFloat()), // 180-deg pure twist on Y
            Quat.fromAxisAngle(Vec3f(0f, 0f, 1f), PI.toFloat()), // 180-deg pure swing vs X/Y
            Quat.fromAxisAngle(Vec3f(1f, 1f, 0f), PI.toFloat()), // 180-deg oblique
            Quat.fromEuler(Vec3f(0.6f, -1.3f, 0.9f)),
            Quat.fromEuler(Vec3f(-2.4f, 1.7f, -0.8f)),
            Quat(-0.3f, 0.5f, -0.4f, -0.70710677f), // negative w
        )

        val swing = Quat()
        val twist = Quat()
        for (axis in axes) {
            val unitAxis = axis.normalized()
            for (q in rotations) {
                swingTwistDecompose(q, axis, swing, twist)

                // Both factors must be finite unit quaternions.
                assertUnitQuat(swing)
                assertUnitQuat(twist)

                // Reconstruct rotation == outSwing * outTwist (Awake Quat.times convention).
                val reconstructed = swing * twist
                assertQuatEquivalent(q, reconstructed, 1e-4f)

                // Twist imaginary vector must be collinear with unitAxis (cross product == 0).
                val twistImag = Vec3f(twist.x, twist.y, twist.z)
                val crossLen = twistImag.cross(unitAxis).length3()
                assertTrue(crossLen < 1e-4f, "Twist axis must align with $unitAxis, crossLen=$crossLen")

                // Swing imaginary vector must be perpendicular to unitAxis (dot == 0).
                val swingAxial = swing.x * unitAxis.x + swing.y * unitAxis.y + swing.z * unitAxis.z
                assertEquals(0f, swingAxial, 1e-4f, "Swing must have zero axial projection onto $unitAxis")
            }
        }
    }

    @Test
    fun swingTwistDecomposeHandlesAliasedOutputsSafely() {
        val orig = Quat.fromEuler(Vec3f(0.7f, 1.1f, -0.5f))
        val axis = Vec3f(0f, 1f, 0f)
        val expectedSwing = Quat()
        val expectedTwist = Quat()
        swingTwistDecompose(orig, axis, expectedSwing, expectedTwist)

        val aliasedSwing = Quat().set(orig)
        val twistOut = Quat()
        swingTwistDecompose(aliasedSwing, axis, aliasedSwing, twistOut)
        assertQuatEquivalent(expectedSwing, aliasedSwing, 1e-5f)
        assertQuatEquivalent(expectedTwist, twistOut, 1e-5f)

        val swingOut = Quat()
        val aliasedTwist = Quat().set(orig)
        swingTwistDecompose(aliasedTwist, axis, swingOut, aliasedTwist)
        assertQuatEquivalent(expectedSwing, swingOut, 1e-5f)
        assertQuatEquivalent(expectedTwist, aliasedTwist, 1e-5f)
    }

    @Test
    fun twistBoneSolverDistributesAxialRollAndCounterTwistWhileIgnoringPureSwing() {
        // Hierarchy: 0=UpperArm, 1=UpperArmTwist (child), 2=Forearm, 3=ForearmTwist (child), 4=Hand (child of Forearm).
        val skeleton = Skeleton(
            bones = listOf(
                Bone(Vec3f.ZERO, Quat.IDENTITY, Vec3f.ONE, null, listOf(1, 2), "UpperArm"),
                Bone(Vec3f(0.15f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "UpperArmTwist"),
                Bone(Vec3f(0.30f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(3, 4), "Forearm"),
                Bone(Vec3f(0.15f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "ForearmTwist"),
                Bone(Vec3f(0.30f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "Hand"),
            ),
            roots = listOf(0),
        )
        val solver = TwistBoneSolver(
            configs = listOf(
                // Forearm twist follows +50% of Hand's axial roll around +X.
                TwistBoneConfig(sourceBoneIndex = 4, twistBoneIndex = 3, twistAxis = Vec3f.RIGHT, weight = 0.5f),
                // Upper-arm twist counter-rotates -50% of UpperArm's axial roll around +X.
                TwistBoneConfig(sourceBoneIndex = 0, twistBoneIndex = 1, twistAxis = Vec3f.RIGHT, weight = -0.5f),
            ),
        )

        val pose = AnimationPose(skeleton)
        // Hand rotates with 80 deg axial roll (+X) plus 35 deg swing (+Z).
        val handTwistRad = 1.4f
        val handRot = Quat.fromAxisAngle(Vec3f(0f, 0f, 1f), 0.6f) * Quat.fromAxisAngle(Vec3f.RIGHT, handTwistRad)
        // UpperArm rotates with 60 deg axial roll (+X) plus pure pitch.
        val upperTwistRad = 1.0f
        val upperRot = Quat.fromAxisAngle(Vec3f(0f, 1f, 0f), 0.5f) * Quat.fromAxisAngle(Vec3f.RIGHT, upperTwistRad)
        pose.setBoneTransform(4, skeleton.bones[4].translation, handRot)
        pose.setBoneTransform(0, skeleton.bones[0].translation, upperRot)

        solver.apply(pose)

        val forearmTwistAngle = signedTwistAngle(pose.boneRotation(3), Vec3f.RIGHT)
        val upperTwistAngle = signedTwistAngle(pose.boneRotation(1), Vec3f.RIGHT)
        assertEquals(handTwistRad * 0.5f, forearmTwistAngle, 1e-3f)
        assertEquals(-upperTwistRad * 0.5f, upperTwistAngle, 1e-3f)

        // Pure swing on Hand (no X twist) should leave ForearmTwist at identity.
        pose.resetToBindPose()
        pose.setBoneTransform(4, skeleton.bones[4].translation, Quat.fromAxisAngle(Vec3f(0f, 1f, 0f), 1.2f))
        solver.apply(pose)
        assertQuatEquivalent(Quat.IDENTITY, pose.boneRotation(3), 1e-4f)
    }

    private companion object {
        fun assertUnitQuat(q: Quat) {
            val len = sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w)
            assertEquals(1f, len, 1e-4f, "Expected unit quaternion, got $q (len=$len)")
        }

        fun assertQuatEquivalent(expected: Quat, actual: Quat, tol: Float) {
            val dot = abs(expected.x * actual.x + expected.y * actual.y + expected.z * actual.z + expected.w * actual.w)
            assertTrue(dot >= 1f - tol, "Expected equivalent quats (tol=$tol), |dot|=$dot, expected=$expected, actual=$actual")
        }

        fun signedTwistAngle(q: Quat, unitAxis: Vec3f): Float {
            val sign = if (q.w < 0f) -1f else 1f
            val sinHalf = (q.x * unitAxis.x + q.y * unitAxis.y + q.z * unitAxis.z) * sign
            return 2f * atan2(sinHalf, q.w * sign)
        }
    }
}
