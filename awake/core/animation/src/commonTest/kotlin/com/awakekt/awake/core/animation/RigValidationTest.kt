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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RigValidationTest {

    @Test
    fun cleanHumanoidRigAndWeightsPassWithNoProblems() {
        val skeleton = buildHumanoidSkeleton()
        val skin = buildMatchingSkin(skeleton)

        val problems = skeleton.validate(skin)
        assertTrue(problems.isEmpty(), "Expected clean rig to pass, got: $problems")
        assertFalse(problems.hasErrors())

        val indices = intArrayOf(0, 1, 0, 0, 2, 3, 0, 0)
        val weights = floatArrayOf(0.6f, 0.4f, 0f, 0f, 0.25f, 0.75f, 0f, 0f)
        val weightProblems = validateSkinWeights(indices, weights, skin.joints.size)
        assertTrue(weightProblems.isEmpty(), "Expected clean weights to pass, got: $weightProblems")
    }

    @Test
    fun detectsStructuralHierarchyErrors() {
        val empty = Skeleton(bones = emptyList(), roots = emptyList())
        assertTrue(empty.validate().any { it.kind == RigProblem.Kind.EmptySkeleton && it.severity == RigProblemSeverity.Error })

        val badGraph = Skeleton(
            bones = listOf(
                bone(name = "Root", y = 0f, children = listOf(1, 2, 99)),
                bone(name = "A", y = 1f, children = listOf(3)),
                bone(name = "B", y = 1f, children = listOf(3)), // Duplicate parent on 3
                bone(name = "C", y = 2f, children = listOf(0)), // Cycle back to 0
                bone(name = "Orphan", y = 5f), // Unreachable
            ),
            roots = listOf(0, 42), // 42 is InvalidRoot
        )
        val kinds = badGraph.validate().map { it.kind }.toSet()
        assertTrue(RigProblem.Kind.InvalidRoot in kinds)
        assertTrue(RigProblem.Kind.InvalidChild in kinds)
        assertTrue(RigProblem.Kind.DuplicateParent in kinds)
        assertTrue(RigProblem.Kind.Cycle in kinds)
        assertTrue(RigProblem.Kind.UnreachableBone in kinds)
        assertFalse(RigProblem.Kind.ZeroLengthBone in kinds, "Unreachable bones should not trigger false zero-length warnings")
    }

    @Test
    fun detectsTransformAndBoneLengthAnomalies() {
        val bakedMirrored = Mat4.fromTrs(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f(-1f, 1f, 1f))
        val skeleton = Skeleton(
            bones = listOf(
                bone(name = "Root", y = 0f, children = listOf(1, 2, 3, 4, 5, 6)),
                bone(name = "NanBone", y = Float.NaN),
                Bone(Vec3f(0f, 1f, 0f), Quat(0f, 0f, 0f, 2.5f), Vec3f.ONE, null, emptyList(), "BadQuat"),
                Bone(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f(-1f, 1f, 1f), null, emptyList(), "NegScale"),
                Bone(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f(1f, 2f, 1f), null, emptyList(), "NonUniform"),
                Bone(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f(0.01f, 0.01f, 0.01f), null, emptyList(), "CmScale"),
                Bone(Vec3f.ZERO, Quat.IDENTITY, Vec3f.ONE, bakedMirrored, listOf(7), "BakedMirrored"),
                bone(name = "CollapsedInternal", y = 0f, children = listOf(8)),
                bone(name = "GiantOutlier", y = 25f),
            ),
            roots = listOf(0),
        )

        val problems = skeleton.validate()
        val kinds = problems.map { it.kind }.toSet()
        assertTrue(RigProblem.Kind.NotFinite in kinds)
        assertTrue(RigProblem.Kind.InvalidRotation in kinds)
        assertTrue(problems.count { it.kind == RigProblem.Kind.NegativeScale } >= 2)
        assertTrue(RigProblem.Kind.NonUniformScale in kinds)
        assertTrue(RigProblem.Kind.ExtremeScale in kinds)
        assertTrue(RigProblem.Kind.ZeroLengthBone in kinds)
        assertTrue(RigProblem.Kind.OutlierBoneLength in kinds)
    }

    @Test
    fun detectsSkinAndVertexWeightErrors() {
        val skeleton = buildLinearChain(5)
        val singularIbm = Mat4().apply { data.fill(0f) }
        val wrongIbm = Mat4.fromTrs(Vec3f(10f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE)
        val oversizedJoints = (0 until 65).map { it % skeleton.bones.size }
        val oversizedIbms = List(65) { Mat4() }
        val overLimitSkin = Skin(oversizedJoints, oversizedIbms)
        assertTrue(skeleton.validate(overLimitSkin).any { it.kind == RigProblem.Kind.JointCountLimit })

        val badSkin = Skin(
            joints = listOf(0, 1, 99),
            inverseBindMatrices = listOf(singularIbm, wrongIbm),
        )
        val skinKinds = skeleton.validate(badSkin).map { it.kind }.toSet()
        assertTrue(RigProblem.Kind.InvalidSkinJoint in skinKinds)
        assertTrue(RigProblem.Kind.SingularInverseBind in skinKinds)
        assertTrue(RigProblem.Kind.InverseBindMismatch in skinKinds)

        // Vertex weight checks
        assertTrue(validateSkinWeights(intArrayOf(0, 1), floatArrayOf(1f), 4).any { it.kind == RigProblem.Kind.InvalidVertexWeight })
        val badIndices = intArrayOf(
            9, 0, 0, 0, // out-of-range joint with non-zero weight
            0, 0, 0, 0, // zero total weight
            0, 1, 0, 0, // unnormalized sum = 0.6
        )
        val badWeights = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 0f, 0f, 0f,
            0.4f, 0.2f, 0f, 0f,
        )
        val weightProblems = validateSkinWeights(badIndices, badWeights, jointCount = 4)
        val weightKinds = weightProblems.map { it.kind }.toSet()
        assertTrue(RigProblem.Kind.InvalidVertexWeight in weightKinds)
        assertTrue(RigProblem.Kind.ZeroVertexWeight in weightKinds)
        assertTrue(RigProblem.Kind.UnnormalizedVertexWeight in weightKinds)
        assertTrue(weightProblems.hasErrors())
        assertEquals(2, weightProblems.errors().size)
        assertEquals(1, weightProblems.warnings().size)
    }

    @Test
    fun detectsLeftRightSymmetryMismatch() {
        val skeleton = Skeleton(
            bones = listOf(
                bone(name = "Hips", y = 1f, children = listOf(1, 2)),
                bone(name = "LeftUpperArm", x = 0.25f, y = 0.4f, children = listOf(3)),
                bone(name = "RightUpperArm", x = -0.25f, y = 0.4f, children = emptyList()),
                bone(name = "LeftForeArm", x = 0.60f, y = 0f),
            ),
            roots = listOf(0),
        )
        val problems = skeleton.validate()
        assertTrue(problems.any { it.kind == RigProblem.Kind.SymmetryMismatch && it.detail.contains("child count") })

        val unequalLen = Skeleton(
            bones = listOf(
                bone(name = "Hips", y = 1f, children = listOf(1, 2)),
                bone(name = "arm_l", x = 0.30f, y = 0f),
                bone(name = "arm_r", x = -0.75f, y = 0f),
            ),
            roots = listOf(0),
        )
        assertTrue(unequalLen.validate().any { it.kind == RigProblem.Kind.SymmetryMismatch && it.detail.contains("bone length") })
    }

    @Test
    fun detectsHumanoidProfileAndFlagsBrokenAnatomy() {
        val clean = buildHumanoidSkeleton()
        val match = clean.detectProfile()
        assertEquals(RigProfile.Humanoid, match.profile)
        assertEquals(1f, match.coverage)
        assertTrue(match.missingRequiredSlots.isEmpty())
        assertTrue(match.problems.isEmpty(), "Expected no anatomy warnings, got: ${match.problems}")
        val leftLegChain = match.chainOf(RigSlot.LeftUpperLeg, RigSlot.LeftLowerLeg, RigSlot.LeftFoot)
        assertNotNull(leftLegChain)
        assertEquals(3, leftLegChain.size)

        // Break the humanoid: drop RightFoot, drop Head below Hips, put both arms on +X.
        val brokenBones = clean.bones.mapIndexedNotNull { idx, b ->
            when (b.name) {
                "mixamorig:RightFoot" -> null
                "mixamorig:RightLeg" -> b.copy(children = emptyList())
                "mixamorig:Head" -> b.copy(translation = Vec3f(0f, -2.0f, 0f))
                "mixamorig:RightArm" -> b.copy(translation = Vec3f(0.25f, 0.05f, 0f))
                else -> b
            }
        }
        val broken = Skeleton(bones = brokenBones, roots = listOf(0))
        val brokenMatch = broken.detectProfile()
        assertEquals(RigProfile.Humanoid, brokenMatch.profile, "Partially broken humanoid should still detect as Humanoid, not SplineChain")
        assertNull(brokenMatch.chainOf(RigSlot.RightUpperLeg, RigSlot.RightLowerLeg, RigSlot.RightFoot))
        val kinds = brokenMatch.problems.map { it.kind }.toSet()
        assertTrue(RigProblem.Kind.MissingProfileBone in kinds)
        assertTrue(RigProblem.Kind.AnatomyOrder in kinds)
        assertTrue(RigProblem.Kind.AnatomySide in kinds)
    }

    @Test
    fun detectsQuadrupedAvianAndSplineChainProfiles() {
        val quadruped = buildQuadrupedSkeleton()
        val quadMatch = quadruped.detectProfile()
        assertEquals(RigProfile.Quadruped, quadMatch.profile)
        assertEquals(1f, quadMatch.coverage)
        assertTrue(quadMatch.problems.isEmpty(), "Expected clean quadruped, got: ${quadMatch.problems}")

        val avian = buildAvianSkeleton()
        val avianMatch = avian.detectProfile()
        assertEquals(RigProfile.Avian, avianMatch.profile)
        assertEquals(1f, avianMatch.coverage)
        assertTrue(avianMatch.problems.isEmpty(), "Expected clean avian, got: ${avianMatch.problems}")

        val tail = buildLinearChain(9)
        val tailMatch = tail.detectProfile()
        assertEquals(RigProfile.SplineChain, tailMatch.profile)
        assertEquals(1f, tailMatch.coverage)
        assertTrue(tailMatch.problems.isEmpty())

        // Flat sibling ribbon rig (root with 9 sibling deform joints) also satisfies SplineChain.
        val ribbon = Skeleton(
            bones = buildList {
                add(bone(name = "RibbonRoot", y = 0f, children = (1..9).toList()))
                for (i in 1..9) add(bone(name = "RibbonDeform_$i", y = i * 0.5f))
            },
            roots = listOf(0),
        )
        val ribbonMatch = ribbon.detectProfile()
        assertEquals(RigProfile.SplineChain, ribbonMatch.profile)
        assertEquals(1f, ribbonMatch.coverage)
    }

    private fun bone(
        name: String,
        x: Float = 0f,
        y: Float = 0f,
        z: Float = 0f,
        children: List<Int> = emptyList(),
    ): Bone = Bone(
        translation = Vec3f(x, y, z),
        rotation = Quat.IDENTITY,
        scale = Vec3f.ONE,
        matrix = null,
        children = children,
        name = name,
    )

    private fun buildMatchingSkin(skeleton: Skeleton): Skin {
        val globals = skeleton.computeBindGlobals()
        val joints = skeleton.bones.indices.toList()
        val ibms = joints.map { requireNotNull(globals[it].inverse()) }
        return Skin(joints = joints, inverseBindMatrices = ibms)
    }

    private fun buildLinearChain(count: Int): Skeleton = Skeleton(
        bones = List(count) { i ->
            bone(
                name = "Bone_$i",
                y = if (i == 0) 0f else 0.5f,
                children = if (i + 1 < count) listOf(i + 1) else emptyList(),
            )
        },
        roots = listOf(0),
    )

    private fun buildHumanoidSkeleton(): Skeleton = Skeleton(
        bones = listOf(
            bone("mixamorig:Hips", y = 1.0f, children = listOf(1, 11, 14)), // 0
            bone("mixamorig:Spine", y = 0.2f, children = listOf(2)), // 1
            bone("mixamorig:Chest", y = 0.25f, children = listOf(3, 5, 8)), // 2
            bone("mixamorig:Neck", y = 0.15f, children = listOf(4)), // 3
            bone("mixamorig:Head", y = 0.15f), // 4
            bone("mixamorig:LeftArm", x = 0.2f, y = 0.05f, children = listOf(6)), // 5
            bone("mixamorig:LeftForeArm", x = 0.28f, children = listOf(7)), // 6
            bone("mixamorig:LeftHand", x = 0.24f), // 7
            bone("mixamorig:RightArm", x = -0.2f, y = 0.05f, children = listOf(9)), // 8
            bone("mixamorig:RightForeArm", x = -0.28f, children = listOf(10)), // 9
            bone("mixamorig:RightHand", x = -0.24f), // 10
            bone("mixamorig:LeftUpLeg", x = 0.12f, y = -0.1f, children = listOf(12)), // 11
            bone("mixamorig:LeftLeg", y = -0.45f, children = listOf(13)), // 12
            bone("mixamorig:LeftFoot", y = -0.42f), // 13
            bone("mixamorig:RightUpLeg", x = -0.12f, y = -0.1f, children = listOf(15)), // 14
            bone("mixamorig:RightLeg", y = -0.45f, children = listOf(16)), // 15
            bone("mixamorig:RightFoot", y = -0.42f), // 16
        ),
        roots = listOf(0),
    )

    private fun buildQuadrupedSkeleton(): Skeleton = Skeleton(
        bones = listOf(
            bone("Hips", y = 0.9f, z = -0.4f, children = listOf(1, 7, 9, 11)), // 0
            bone("Spine", y = 0.05f, z = 0.8f, children = listOf(2, 3, 5)), // 1
            bone("Head", y = 0.25f, z = 0.3f), // 2
            bone("FrontLeftUpperLeg", x = 0.22f, y = -0.35f, children = listOf(4)), // 3
            bone("FrontLeftFoot", y = -0.5f), // 4
            bone("FrontRightUpperLeg", x = -0.22f, y = -0.35f, children = listOf(6)), // 5
            bone("FrontRightFoot", y = -0.5f), // 6
            bone("BackLeftUpperLeg", x = 0.22f, y = -0.35f, children = listOf(8)), // 7
            bone("BackLeftFoot", y = -0.5f), // 8
            bone("BackRightUpperLeg", x = -0.22f, y = -0.35f, children = listOf(10)), // 9
            bone("BackRightFoot", y = -0.5f), // 10
            bone("Tail_01", z = -0.35f), // 11
        ),
        roots = listOf(0),
    )

    private fun buildAvianSkeleton(): Skeleton = Skeleton(
        bones = listOf(
            bone("Body", y = 0.8f, children = listOf(1, 2, 4, 6, 7, 8)), // 0
            bone("Head", y = 0.35f, z = 0.2f), // 1
            bone("Wing_L", x = 0.25f, y = 0.05f, children = listOf(3)), // 2
            bone("Wing_Tip_L", x = 0.65f), // 3
            bone("Wing_R", x = -0.25f, y = 0.05f, children = listOf(5)), // 4
            bone("Wing_Tip_R", x = -0.65f), // 5
            bone("Talon_L", x = 0.1f, y = -0.6f), // 6
            bone("Talon_R", x = -0.1f, y = -0.6f), // 7
            bone("Tail", z = -0.4f), // 8
        ),
        roots = listOf(0),
    )
}
