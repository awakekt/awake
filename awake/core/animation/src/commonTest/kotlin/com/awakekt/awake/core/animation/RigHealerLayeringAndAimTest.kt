/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.inverse
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RigHealerLayeringAndAimTest {

    @Test
    fun rigHealerNormalizesPrunesRecomputesIbmsAndCompactsUnusedJoints() {
        // 1. normalizeSkinWeights fixes negative, NaN, out-of-range, zero, and unnormalized weights.
        val indices = intArrayOf(
            99, 1, 0, 0, // out-of-range joint 99
            0, 0, 0, 0, // zero total weight
            0, 1, 2, 0, // unnormalized + negative
        )
        val weights = floatArrayOf(
            0.5f, 0.5f, 0f, 0f,
            0f, 0f, 0f, 0f,
            0.3f, 0.3f, -0.4f, Float.NaN,
        )
        val fixed = RigHealer.normalizeSkinWeights(indices, weights, jointCount = 4)
        assertEquals(3, fixed)
        assertTrue(validateSkinWeights(indices, weights, jointCount = 4).isEmpty())

        // 2. pruneSkinWeights reduces 6 influences per vertex to top 4 normalized.
        val raw6Idx = intArrayOf(0, 1, 2, 3, 4, 5)
        val raw6W = floatArrayOf(0.05f, 0.40f, 0.10f, 0.30f, 0.02f, 0.25f)
        val (prunedIdx, prunedW) = RigHealer.pruneSkinWeights(raw6Idx, raw6W, influencesPerVertex = 6, jointCount = 6)
        assertEquals(4, prunedIdx.size)
        assertTrue(validateSkinWeights(prunedIdx, prunedW, jointCount = 6).isEmpty())
        assertTrue(1 in prunedIdx && 3 in prunedIdx && 5 in prunedIdx && 2 in prunedIdx)

        // 3. recomputeInverseBindMatrices repairs drifted IBMs.
        val skel = buildBipedSkeleton()
        val driftedSkin = Skin(
            joints = skel.bones.indices.toList(),
            inverseBindMatrices = List(skel.bones.size) { Mat4.fromTrs(Vec3f(5f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE) },
        )
        assertTrue(skel.validate(driftedSkin).any { it.kind == RigProblem.Kind.InverseBindMismatch })
        val repairedSkin = RigHealer.recomputeInverseBindMatrices(skel, driftedSkin)
        assertTrue(skel.validate(repairedSkin).isEmpty(), "Expected clean rig after IBM repair")

        // 4. compactUnusedJoints strips unused joints from a 70-joint skin down under the 64-joint GPU cap.
        val oversizedJoints = (0 until 70).map { it % skel.bones.size }
        val oversizedIbms = oversizedJoints.map { Mat4() }
        val bigSkin = Skin(oversizedJoints, oversizedIbms)
        val vertIdx = intArrayOf(0, 2, 5, 0, 2, 7, 0, 0)
        val vertW = floatArrayOf(0.5f, 0.3f, 0.2f, 0f, 0.6f, 0.4f, 0f, 0f)
        val compacted = RigHealer.compactUnusedJoints(bigSkin, vertIdx, vertW)
        assertEquals(4, compacted.skin.joints.size)
        assertTrue(validateSkinWeights(compacted.jointIndices, vertW, compacted.skin.joints.size).isEmpty())
    }

    @Test
    fun boneMaskPartialBodyAndAdditiveBlendingLayerCleanly() {
        val skel = buildBipedSkeleton()
        val upperBodyMask = BoneMask.fromSubtree(skel, rootBone = 1) // Spine -> Neck -> Head
        assertEquals(0f, upperBodyMask.weightOf(0)) // Hips
        assertEquals(0f, upperBodyMask.weightOf(4)) // LeftUpperLeg
        assertEquals(1f, upperBodyMask.weightOf(1)) // Spine
        assertEquals(1f, upperBodyMask.weightOf(3)) // Head
        assertEquals(1f, upperBodyMask.inverted().weightOf(4))

        val basePose = AnimationPose(skel)
        val legRot = Quat.fromAxisAngle(Vec3f(1f, 0f, 0f), 0.7f)
        basePose.setBoneTransform(4, skel.bones[4].translation, legRot)

        val overlayPose = AnimationPose(skel)
        val headTurn = Quat.fromAxisAngle(Vec3f(0f, 1f, 0f), 0.8f)
        overlayPose.setBoneTransform(3, skel.bones[3].translation, headTurn)

        basePose.blendMasked(overlayPose, upperBodyMask, weight = 1f)
        // Lower body leg keeps its run rotation; upper body head adopts overlay turn.
        assertQuatClose(legRot, basePose.boneRotation(4), "Masked blend should preserve unmasked leg")
        assertQuatClose(headTurn, basePose.boneRotation(3), "Masked blend should apply masked head")

        // Additive layering: neutral delta (additive == reference) changes nothing; non-zero adds cleanly.
        val refPose = AnimationPose(skel)
        val addPose = AnimationPose(skel)
        val nod = Quat.fromAxisAngle(Vec3f(1f, 0f, 0f), 0.35f)
        addPose.setBoneTransform(3, Vec3f(0f, 0.20f, 0.05f), nod)

        val beforeAdd = basePose.boneRotation(3)
        basePose.blendAdditive(refPose, refPose, weight = 1f)
        assertQuatClose(beforeAdd, basePose.boneRotation(3), "Zero additive delta must be identity")

        basePose.blendAdditive(addPose, refPose, weight = 1f, mask = upperBodyMask)
        val expectedCombined = beforeAdd * nod // base first, then additive delta
        assertQuatClose(expectedCombined, basePose.boneRotation(3), "Additive rotation should compose cleanly on top of base")
        assertQuatClose(legRot, basePose.boneRotation(4), "Masked additive must leave unmasked leg untouched")
    }

    @Test
    fun lookAtIkDistributesRotationAcrossSpineNeckHeadAndClampsBehindTarget() {
        val skel = buildBipedSkeleton()
        val chain = listOf(1, 2, 3) // Spine -> Neck -> Head
        val solver = LookAtIkSolver(
            skel,
            chain,
            LookAtIkConfig(
                aimAxis = BoneAxis.PosZ,
                maxAngleRadians = 1.2f,
                boneWeights = listOf(0.2f, 0.3f, 0.5f),
            ),
        )
        val pose = AnimationPose(skel)
        val targetFrontRight = Vec3f(1.5f, 1.85f, 2.5f)
        solver.solve(pose, targetFrontRight)

        assertTrue(solver.lastAimErrorRadians < 0.05f, "Head should aim accurately at front-right target, err=${solver.lastAimErrorRadians}")
        // Verify rotation was distributed across spine, neck, and head (not just head!).
        assertTrue(abs(pose.boneRotation(1).w) < 0.9995f, "Spine should share look-at rotation")
        assertTrue(abs(pose.boneRotation(2).w) < 0.999f, "Neck should share look-at rotation")
        assertTrue(abs(pose.boneRotation(3).w) < 0.999f, "Head should share look-at rotation")

        // Target directly behind character should be clamped rather than spinning 180 degrees.
        pose.resetToBindPose()
        solver.solve(pose, Vec3f(0.1f, 1.7f, -4.0f))
        assertTrue(solver.lastAimErrorRadians > 0.5f, "Cone limit should prevent 180-degree neck break")
    }

    @Test
    fun footPlacementSolverDropsPelvisGroundsFeetAndAlignsToSlopeNormal() {
        val skel = buildBipedSkeleton()
        val match = skel.matchProfile(RigProfile.Humanoid)
        val solver = FootPlacementSolver.fromProfileMatch(
            skel,
            match,
            FootPlacementConfig(maxPelvisDrop = 0.5f, maxFootLift = 0.5f, pelvisSmoothingRate = 0f),
        )
        assertNotNull(solver)

        val pose = AnimationPose(skel)
        val slopeNormal = Vec3f(0.3f, 0.9539f, 0f)
        val leftGround = FootTarget(groundY = -0.25f, groundNormal = slopeNormal, hasGroundHit = true)
        val rightGround = FootTarget(groundY = 0.12f, groundNormal = slopeNormal, hasGroundHit = true)

        solver.solve(
            pose = pose,
            leftTarget = leftGround,
            rightTarget = rightGround,
            leftPole = Vec3f(0.12f, 0.5f, 1.5f),
            rightPole = Vec3f(-0.12f, 0.5f, 1.5f),
        )

        assertTrue(solver.lastPelvisOffsetY < -0.20f, "Pelvis should drop so lower left foot can reach -0.25m, got ${solver.lastPelvisOffsetY}")
        assertTrue(solver.lastLeftError < 2e-3f, "Left foot should ground cleanly, err=${solver.lastLeftError}")
        assertTrue(solver.lastRightError < 2e-3f, "Right foot should ground cleanly, err=${solver.lastRightError}")

        val leftFootWorld = solver.leftBoneWorldPosition(2)
        val rightFootWorld = solver.rightBoneWorldPosition(2)
        assertTrue(abs(leftFootWorld.y - (-0.25f)) < 2e-3f, "Left foot Y expected -0.25, got ${leftFootWorld.y}")
        assertTrue(abs(rightFootWorld.y - 0.12f) < 2e-3f, "Right foot Y expected 0.12, got ${rightFootWorld.y}")

        // Verify skinning palette matches the grounded feet.
        val globals = skel.computeBindGlobals()
        val skin = Skin(skel.bones.indices.toList(), skel.bones.indices.map { requireNotNull(globals[it].inverse()) })
        val palette = pose.jointPalette(skin)
        val rightAnkleMat = requireNotNull(skin.jointTransform(palette, 9))
        assertTrue(abs(rightAnkleMat.m13 - 0.12f) < 2e-3f, "Skinned right foot Y should be 0.12, got ${rightAnkleMat.m13}")
    }

    @Test
    fun ancestorOnlyWorkspaceSkipsUnrelatedBranchesOnLargeSkeleton() {
        // 100-bone skeleton: Root (0) -> Leg chain (1, 2, 3) plus 96 unrelated hair/prop bones.
        val bones = ArrayList<Bone>(100)
        bones.add(bone("Root", y = 1.0f, children = listOf(1, 4)))
        bones.add(bone("UpperLeg", y = 0f, children = listOf(2)))
        bones.add(bone("LowerLeg", y = -0.5f, children = listOf(3)))
        bones.add(bone("Foot", y = -0.5f))
        for (i in 4 until 100) {
            bones.add(bone("Extra_$i", x = 0.05f, children = if (i < 99) listOf(i + 1) else emptyList()))
        }
        val skel = Skeleton(bones, roots = listOf(0))
        val ws = IkPoseWorkspace(skel, intArrayOf(1, 2, 3))
        assertEquals(4, ws.evaluatedBoneCount, "Workspace must evaluate only chain + ancestors, not all 100 bones")

        val solver = TwoBoneIkSolver(skel, 1, 2, 3)
        val pose = AnimationPose(skel)
        val target = Vec3f(0f, 0.35f, 0.35f)
        solver.solve(pose, target, poleTarget = Vec3f(0f, 0.5f, 1.5f))
        val endPos = solver.boneWorldPosition(2)
        assertTrue(abs(endPos.y - target.y) < 1e-2f && abs(endPos.z - target.z) < 1e-2f, "End pos $endPos missed $target")
    }

    private fun buildBipedSkeleton(): Skeleton = Skeleton(
        bones = listOf(
            bone("Hips", y = 1.0f, children = listOf(1, 4, 7)), // 0
            bone("Spine", y = 0.30f, children = listOf(2)), // 1
            bone("Neck", y = 0.25f, children = listOf(3)), // 2
            bone("Head", y = 0.18f), // 3
            bone("LeftUpperLeg", x = 0.12f, y = -0.10f, children = listOf(5)), // 4
            bone("LeftLowerLeg", y = -0.45f, children = listOf(6)), // 5
            bone("LeftFoot", y = -0.45f), // 6
            bone("RightUpperLeg", x = -0.12f, y = -0.10f, children = listOf(8)), // 7
            bone("RightLowerLeg", y = -0.45f, children = listOf(9)), // 8
            bone("RightFoot", y = -0.45f), // 9
        ),
        roots = listOf(0),
    )

    private fun bone(name: String, x: Float = 0f, y: Float = 0f, z: Float = 0f, children: List<Int> = emptyList()): Bone =
        Bone(Vec3f(x, y, z), Quat.IDENTITY, Vec3f.ONE, null, children, name)

    private fun assertQuatClose(expected: Quat, actual: Quat, msg: String) {
        val lenE = sqrt(expected.x * expected.x + expected.y * expected.y + expected.z * expected.z + expected.w * expected.w)
        val lenA = sqrt(actual.x * actual.x + actual.y * actual.y + actual.z * actual.z + actual.w * actual.w)
        val dot = abs(
            (expected.x * actual.x + expected.y * actual.y + expected.z * actual.z + expected.w * actual.w) / (lenE * lenA),
        )
        assertTrue(dot > 0.998f, "$msg: dot=$dot expected=$expected actual=$actual")
    }
}
