/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.inverse
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LimbIkSolversTest {

    @Test
    fun twoBoneIkReachesTargetUnderPosedParentAndRespectsPoleAndEndRotation() {
        // Pelvis (0) -> LeftUpperLeg (1) -> LeftLowerLeg (2) -> LeftFoot (3)
        val skeleton = Skeleton(
            bones = listOf(
                bone("Hips", y = 1.0f, children = listOf(1)),
                bone("LeftUpperLeg", x = 0.15f, y = -0.05f, children = listOf(2)),
                bone("LeftLowerLeg", y = -0.45f, children = listOf(3)),
                bone("LeftFoot", y = -0.45f),
            ),
            roots = listOf(0),
        )
        val pose = AnimationPose(skeleton)
        // Pose pelvis with a non-trivial translation + rotation to verify parent-space handling.
        pose.setBoneTransform(0, Vec3f(0.3f, 1.1f, -0.2f), Quat.fromAxisAngle(Vec3f(0f, 1f, 0f), 0.4f))

        val solver = TwoBoneIkSolver.fromChain(skeleton, listOf(1, 2, 3))
        val target = Vec3f(0.45f, 0.45f, 0.10f)
        val poleForward = Vec3f(0.45f, 0.75f, 1.5f)
        val flatFootRot = Quat.fromAxisAngle(Vec3f(0f, 1f, 0f), 0.4f)

        solver.solve(pose, target, poleTarget = poleForward, targetRotation = flatFootRot)

        assertTrue(solver.lastError < 1e-3f, "Expected exact two-bone reach, got err=${solver.lastError}")
        val hip = solver.boneWorldPosition(0)
        val kneeForward = solver.boneWorldPosition(1)
        val ankle = solver.boneWorldPosition(2)
        assertApprox(0.45f, dist(hip, kneeForward), 1e-3f, "Upper leg length must be preserved")
        assertApprox(0.45f, dist(kneeForward, ankle), 1e-3f, "Lower leg length must be preserved")
        assertTrue(kneeForward.z > hip.z, "Knee should bend forward toward +Z pole, knee=$kneeForward hip=$hip")

        // Verify skin palette matches solved ankle world position.
        val skin = buildSkin(skeleton)
        val palette = pose.jointPalette(skin)
        val ankleMat = requireNotNull(skin.jointTransform(palette, 3))
        assertApprox(target.x, ankleMat.m03, 1e-3f, "Skinned ankle X")
        assertApprox(target.y, ankleMat.m13, 1e-3f, "Skinned ankle Y")
        assertApprox(target.z, ankleMat.m23, 1e-3f, "Skinned ankle Z")

        // Verify end-effector world rotation matches requested flatFootRot.
        val endRot = solver.boneWorldRotation(2)
        val dot = abs(endRot.x * flatFootRot.x + endRot.y * flatFootRot.y + endRot.z * flatFootRot.z + endRot.w * flatFootRot.w)
        assertTrue(dot > 0.999f, "End-effector world rotation should match targetRotation, dot=$dot")

        // Flip pole to +X and confirm knee swings toward +X while ankle stays on target.
        val poleSide = Vec3f(2.0f, 0.75f, 0.1f)
        solver.solve(pose, target, poleTarget = poleSide)
        val kneeSide = solver.boneWorldPosition(1)
        assertTrue(solver.lastError < 1e-3f, "Ankle should still hit target after pole swing")
        assertTrue(kneeSide.x > hip.x + 0.1f, "Knee should bend toward +X pole, knee=$kneeSide hip=$hip")
    }

    @Test
    fun twoBoneIkHandlesArbitraryAxisUnreachableTargetAndWeightBlending() {
        // Horizontal +X arm with bind rotation.
        val skeleton = Skeleton(
            bones = listOf(
                bone("Shoulder", x = 0f, y = 1.4f, children = listOf(1)),
                bone("Elbow", x = 0.35f, children = listOf(2)),
                bone("Wrist", x = 0.30f),
            ),
            roots = listOf(0),
        )
        val solver = TwoBoneIkSolver(skeleton, 0, 1, 2)
        val pose = AnimationPose(skeleton)

        // Weight 0 leaves pose completely unchanged.
        val target = Vec3f(0.25f, 1.65f, 0.25f)
        solver.solve(pose, target, weight = 0f)
        assertApprox(1f, pose.boneRotation(0).w, 1e-6f, "Weight 0 should not modify root")

        // Weight 0.5 moves partially toward target.
        solver.solve(pose, target, poleTarget = Vec3f(0.2f, 1.4f, -1f), weight = 0.5f)
        val halfError = solver.lastError
        assertTrue(halfError > 0.02f && halfError < 0.5f, "Weight 0.5 should blend halfway, got err=$halfError")

        // Unreachable target straightens toward target with finite transforms.
        val farTarget = Vec3f(0f, 5.0f, 0f)
        solver.solve(pose, farTarget, softLimit = 0.999f)
        val wrist = solver.boneWorldPosition(2)
        assertTrue(wrist.x.isFinite() && wrist.y.isFinite() && wrist.z.isFinite())
        assertApprox(1.4f + 0.65f * 0.999f, wrist.y, 1e-2f, "Unreachable arm should extend upward toward far target")

        assertFailsWith<IllegalArgumentException> { TwoBoneIkSolver.fromChain(skeleton, listOf(0, 1)) }
        assertFailsWith<IllegalArgumentException> { TwoBoneIkSolver(skeleton, 0, 2, 1) }
    }

    @Test
    fun fabrikReaches3dTargetPreservesLengthsHandlesCollinearAndPole() {
        val skeleton = buildChainSkeleton(count = 5, stepY = 0.5f)
        val chain = (0 until 5).toList()
        val solver = FabrikIkSolver(skeleton, chain, FabrikIkConfig(maxIterations = 20, tolerance = 1e-4f))
        val pose = AnimationPose(skeleton)

        // Reach an off-axis 3D target.
        val target = Vec3f(0.9f, 1.1f, 0.6f)
        solver.solve(pose, target)
        assertTrue(solver.lastError < 2e-3f, "FABRIK should converge on 3D target, got err=${solver.lastError}")
        assertApprox(0f, dist(Vec3f.ZERO, solver.boneWorldPosition(0)), 1e-5f, "Root must stay pinned")
        for (i in 0 until 4) {
            val segLen = dist(solver.boneWorldPosition(i), solver.boneWorldPosition(i + 1))
            assertApprox(0.5f, segLen, 1e-3f, "Segment $i length must stay 0.5")
        }

        // Verify skin palette matches FABRIK tip position.
        val skin = buildSkin(skeleton)
        val palette = pose.jointPalette(skin)
        val tipMat = requireNotNull(skin.jointTransform(palette, 4))
        assertApprox(target.x, tipMat.m03, 2e-3f, "Skinned tip X")
        assertApprox(target.y, tipMat.m13, 2e-3f, "Skinned tip Y")
        assertApprox(target.z, tipMat.m23, 2e-3f, "Skinned tip Z")

        // Collinear singularity test: straight bind chain pulled straight down toward (0, 1.0, 0) with +X pole.
        pose.resetToBindPose()
        val collinearTarget = Vec3f(0f, 1.0f, 0f)
        solver.solve(pose, collinearTarget, poleTarget = Vec3f(2f, 0.5f, 0f))
        assertTrue(solver.lastError < 5e-3f, "FABRIK should break collinearity and reach (0,1,0), got err=${solver.lastError}")
        assertTrue(solver.boneWorldPosition(2).x > 0.1f, "Mid joint should bend toward +X pole")

        // Unreachable target extends straight along ray.
        pose.resetToBindPose()
        solver.solve(pose, Vec3f(4f, 0f, 0f))
        val tip = solver.boneWorldPosition(4)
        assertApprox(2.0f, tip.x, 1e-3f, "Unreachable FABRIK chain should extend to total length 2.0 along +X")
        assertApprox(0f, tip.y, 1e-3f, "Unreachable FABRIK tip Y")
    }

    @Test
    fun fabrikRespectsInterSegmentBendConeLimit() {
        val skeleton = buildChainSkeleton(count = 5, stepY = 0.5f)
        val maxBend = 0.5f // ~28.6 deg per joint
        val solver = FabrikIkSolver(
            skeleton,
            (0 until 5).toList(),
            FabrikIkConfig(maxIterations = 24, tolerance = 1e-4f, maxBendRadians = maxBend),
        )
        val pose = AnimationPose(skeleton)
        solver.solve(pose, Vec3f(0.4f, 0.2f, 0f))

        for (i in 1 until 4) {
            val prev = solver.boneWorldPosition(i - 1)
            val curr = solver.boneWorldPosition(i)
            val next = solver.boneWorldPosition(i + 1)
            val angle = angleBetween(
                Vec3f(curr.x - prev.x, curr.y - prev.y, curr.z - prev.z),
                Vec3f(next.x - curr.x, next.y - curr.y, next.z - curr.z),
            )
            assertTrue(angle <= maxBend + 0.02f, "Joint $i bend angle $angle exceeded maxBendRadians $maxBend")
        }
    }

    @Test
    fun ccdReachesTargetAndEnforcesHingeAndConeConstraints() {
        val skeleton = buildChainSkeleton(count = 4, stepY = 0.6f)
        val chain = (0 until 4).toList()

        // 1. Unconstrained CCD with damping converges smoothly.
        val freeSolver = CcdIkSolver(
            skeleton,
            chain,
            CcdIkConfig(maxIterations = 32, tolerance = 1e-3f, dampingFactor = 0.7f),
        )
        val pose = AnimationPose(skeleton)
        val target3d = Vec3f(0.7f, 1.0f, -0.5f)
        freeSolver.solve(pose, target3d)
        assertTrue(freeSolver.lastError < 5e-3f, "Unconstrained CCD should reach 3D target, got err=${freeSolver.lastError}")

        // 2. Revolute Hinge around +Z allowing only positive angles [0, 2.0 rad] (bends toward -X in XY plane).
        val hinge = IkJointConstraint.Hinge(axis = Vec3f(0f, 0f, 1f), minAngleRadians = 0f, maxAngleRadians = 2.0f)
        val hingeSolver = CcdIkSolver(
            skeleton,
            chain,
            CcdIkConfig(maxIterations = 32, tolerance = 1e-3f),
            constraints = listOf(hinge, hinge, hinge),
        )

        // Allowed side (-X in XY plane): reaches target accurately and keeps Z = 0.
        pose.resetToBindPose()
        val allowedTarget = Vec3f(-0.9f, 1.1f, 0f)
        hingeSolver.solve(pose, allowedTarget)
        assertTrue(hingeSolver.lastError < 5e-3f, "Hinge CCD should reach target on allowed -X side, got err=${hingeSolver.lastError}")
        assertApprox(0f, hingeSolver.boneWorldPosition(3).z, 1e-3f, "Z-hinge chain must stay in XY plane")

        // Forbidden side (+X): hinge clamps at 0 rad so tip does not bend past +X=0.
        pose.resetToBindPose()
        val forbiddenTarget = Vec3f(1.0f, 1.0f, 0f)
        hingeSolver.solve(pose, forbiddenTarget)
        val tipForbidden = hingeSolver.boneWorldPosition(3)
        assertTrue(tipForbidden.x <= 1e-3f, "Hinge with min=0 must never bend into +X forbidden zone, got tip=$tipForbidden")

        // 3. Cone constraint limits every joint's local deviation from bind orientation.
        val maxCone = 0.4f
        val cone = IkJointConstraint.Cone(maxAngleRadians = maxCone)
        val coneSolver = CcdIkSolver(
            skeleton,
            chain,
            CcdIkConfig(maxIterations = 24, tolerance = 1e-3f),
            constraints = listOf(cone, cone, cone),
        )
        pose.resetToBindPose()
        coneSolver.solve(pose, Vec3f(0.5f, -1.0f, 0.5f))
        for (i in 0 until 3) {
            val q = pose.boneRotation(i)
            val sinHalf = sqrt(q.x * q.x + q.y * q.y + q.z * q.z)
            val angle = 2f * atan2(sinHalf, abs(q.w))
            assertTrue(angle <= maxCone + 1e-3f, "Bone $i cone angle $angle exceeded $maxCone")
        }
    }

    @Test
    fun rigProfileChainOfWiresDirectlyIntoTwoBoneIk() {
        val skeleton = Skeleton(
            bones = listOf(
                bone("Hips", y = 1.0f, children = listOf(1, 2, 5)),
                bone("Spine", y = 0.25f, children = listOf(8)),
                bone("LeftUpperLeg", x = 0.12f, y = -0.05f, children = listOf(3)),
                bone("LeftLowerLeg", y = -0.45f, children = listOf(4)),
                bone("LeftFoot", y = -0.45f),
                bone("RightUpperLeg", x = -0.12f, y = -0.05f, children = listOf(6)),
                bone("RightLowerLeg", y = -0.45f, children = listOf(7)),
                bone("RightFoot", y = -0.45f),
                bone("Head", y = 0.45f),
            ),
            roots = listOf(0),
        )
        val match = skeleton.matchProfile(RigProfile.Humanoid)
        val leftLeg = match.chainOf(RigSlot.LeftUpperLeg, RigSlot.LeftLowerLeg, RigSlot.LeftFoot)
        assertNotNull(leftLeg)

        val solver = TwoBoneIkSolver.fromChain(skeleton, leftLeg)
        val pose = AnimationPose(skeleton)
        solver.solve(pose, Vec3f(0.12f, 0.35f, 0.2f), poleTarget = Vec3f(0.12f, 0.6f, 1.2f))
        assertTrue(solver.lastError < 1e-3f, "Profile-resolved Two-Bone IK should reach foot target cleanly")
    }

    private fun bone(
        name: String,
        x: Float = 0f,
        y: Float = 0f,
        z: Float = 0f,
        children: List<Int> = emptyList(),
    ): Bone = Bone(Vec3f(x, y, z), Quat.IDENTITY, Vec3f.ONE, null, children, name)

    private fun buildChainSkeleton(count: Int, stepY: Float): Skeleton = Skeleton(
        bones = List(count) { i ->
            bone(
                name = "seg_$i",
                y = if (i == 0) 0f else stepY,
                children = if (i + 1 < count) listOf(i + 1) else emptyList(),
            )
        },
        roots = listOf(0),
    )

    private fun buildSkin(skeleton: Skeleton): Skin {
        val globals = skeleton.computeBindGlobals()
        val joints = skeleton.bones.indices.toList()
        return Skin(joints, joints.map { requireNotNull(globals[it].inverse()) })
    }

    private fun dist(a: Vec3f, b: Vec3f): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun angleBetween(a: Vec3f, b: Vec3f): Float {
        val la = sqrt(a.x * a.x + a.y * a.y + a.z * a.z)
        val lb = sqrt(b.x * b.x + b.y * b.y + b.z * b.z)
        if (la <= 1e-6f || lb <= 1e-6f) return 0f
        val dot = ((a.x * b.x + a.y * b.y + a.z * b.z) / (la * lb)).coerceIn(-1f, 1f)
        return acos(dot)
    }

    private fun assertApprox(expected: Float, actual: Float, tol: Float, label: String) {
        assertTrue(abs(expected - actual) <= tol, "$label: expected $expected +/- $tol, got $actual")
    }
}
