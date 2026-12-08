/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.showcase.examples

import com.awakekt.awake.core.animation.Bone
import com.awakekt.awake.core.animation.RigProblem
import com.awakekt.awake.core.animation.RigProfileMatch
import com.awakekt.awake.core.animation.Skeleton
import com.awakekt.awake.core.animation.Skin
import com.awakekt.awake.core.animation.detectProfile
import com.awakekt.awake.core.animation.errors
import com.awakekt.awake.core.animation.validate
import com.awakekt.awake.core.animation.validateSkinWeights
import com.awakekt.awake.core.animation.warnings
import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.core.geometry.VertexSemantic
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f

internal enum class FkVsIkRigAuditPreset(val label: String) {
    ActiveRig("Active"),
    InjectFaults("Weird Bone"),
    BrokenHumanoid("Bad Human"),
}

/**
 * Snapshot of [Skeleton.validate], [validateSkinWeights], and [Skeleton.detectProfile] results
 * displayed in the `fk-vs-ik` showcase HUD and highlighted on the 3D skeleton overlay.
 */
internal data class FkVsIkRigAuditReport(
    val preset: FkVsIkRigAuditPreset,
    val profileMatch: RigProfileMatch,
    val problems: List<RigProblem>,
    val flaggedBoneIndices: Set<Int>,
) {
    val errorCount: Int get() = problems.errors().size
    val warningCount: Int get() = problems.warnings().size
    val profileName: String get() = profileMatch.profile.name
    val coveragePercent: Int get() = (profileMatch.coverage * 100f).toInt()
}

/**
 * Runs `:awake:core:animation` rig diagnostics ([Skeleton.validate], [validateSkinWeights], and
 * [Skeleton.detectProfile]) for the `fk-vs-ik` showcase.
 */
internal object FkVsIkRigAudit {
    fun evaluate(
        preset: FkVsIkRigAuditPreset,
        activeSkeleton: Skeleton,
        activeSkin: Skin,
        activeGeometry: MeshGeometry,
    ): FkVsIkRigAuditReport = when (preset) {
        FkVsIkRigAuditPreset.ActiveRig -> auditRig(preset, activeSkeleton, activeSkin, activeGeometry)
        FkVsIkRigAuditPreset.InjectFaults -> auditInjectedFaults(activeSkeleton, activeSkin, activeGeometry)
        FkVsIkRigAuditPreset.BrokenHumanoid -> auditBrokenHumanoid()
    }

    private fun auditRig(
        preset: FkVsIkRigAuditPreset,
        skeleton: Skeleton,
        skin: Skin,
        geometry: MeshGeometry,
    ): FkVsIkRigAuditReport {
        val rigProblems = skeleton.validate(skin)
        val weightProblems = validateMeshSkinWeights(geometry, skin.joints.size)
        val profileMatch = skeleton.detectProfile()
        val combined = rigProblems + weightProblems + profileMatch.problems
        return FkVsIkRigAuditReport(
            preset = preset,
            profileMatch = profileMatch,
            problems = combined,
            flaggedBoneIndices = combined.mapNotNull { it.boneIndex }.toSet(),
        )
    }

    private fun auditInjectedFaults(
        baseSkeleton: Skeleton,
        baseSkin: Skin,
        geometry: MeshGeometry,
    ): FkVsIkRigAuditReport {
        val mirroredIdx = (3).coerceAtMost(baseSkeleton.bones.lastIndex)
        val outlierIdx = (6).coerceAtMost(baseSkeleton.bones.lastIndex)
        val badIbmJoint = (5).coerceAtMost(baseSkin.joints.lastIndex)

        val mutatedBones = baseSkeleton.bones.mapIndexed { idx, bone ->
            when (idx) {
                mirroredIdx -> bone.copy(scale = Vec3f(-1f, 1f, 1f))
                outlierIdx -> bone.copy(translation = Vec3f(bone.translation.x, bone.translation.y + 5.5f, bone.translation.z))
                else -> bone
            }
        }
        val mutatedSkeleton = baseSkeleton.copy(bones = mutatedBones)
        val mutatedIbms = baseSkin.inverseBindMatrices.mapIndexed { idx, ibm ->
            if (idx == badIbmJoint) Mat4.fromTrs(Vec3f(2.5f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE) else ibm
        }
        val mutatedSkin = baseSkin.copy(inverseBindMatrices = mutatedIbms)
        return auditRig(FkVsIkRigAuditPreset.InjectFaults, mutatedSkeleton, mutatedSkin, geometry)
    }

    private fun auditBrokenHumanoid(): FkVsIkRigAuditReport {
        val skeleton = brokenHumanoidSkeleton
        val rigProblems = skeleton.validate()
        val profileMatch = skeleton.detectProfile()
        val combined = rigProblems + profileMatch.problems
        return FkVsIkRigAuditReport(
            preset = FkVsIkRigAuditPreset.BrokenHumanoid,
            profileMatch = profileMatch,
            problems = combined,
            flaggedBoneIndices = emptySet(),
        )
    }

    private fun validateMeshSkinWeights(geometry: MeshGeometry, jointCount: Int): List<RigProblem> {
        val format = geometry.format
        val indicesOffset = format.floatOffsetOf(VertexSemantic.JointIndices)
        val weightsOffset = format.floatOffsetOf(VertexSemantic.JointWeights)
        if (indicesOffset < 0 || weightsOffset < 0) return emptyList()
        val stride = format.strideFloats
        val vertexCount = geometry.vertices.size / stride
        val jointIndices = IntArray(vertexCount * JOINTS_PER_VERTEX)
        val jointWeights = FloatArray(vertexCount * JOINTS_PER_VERTEX)
        for (v in 0 until vertexCount) {
            val baseV = v * stride
            val dst = v * JOINTS_PER_VERTEX
            for (slot in 0 until JOINTS_PER_VERTEX) {
                jointIndices[dst + slot] = geometry.vertices[baseV + indicesOffset + slot].toRawBits()
                jointWeights[dst + slot] = geometry.vertices[baseV + weightsOffset + slot]
            }
        }
        return validateSkinWeights(jointIndices, jointWeights, jointCount)
    }

    private val brokenHumanoidSkeleton: Skeleton = Skeleton(
        bones = listOf(
            bone("Hips", y = 1.0f, children = listOf(1, 11, 14)), // 0
            bone("Spine", y = 0.2f, children = listOf(2)), // 1
            bone("Chest", y = 0.25f, children = listOf(3, 5, 8)), // 2
            bone("Neck", y = 0.15f, children = listOf(4)), // 3
            bone("Head", y = -2.0f), // 4: inverted below Hips (AnatomyOrder)
            bone("LeftUpperArm", x = 0.2f, y = 0.05f, children = listOf(6)), // 5
            bone("LeftLowerArm", x = 0.30f, children = listOf(7)), // 6
            bone("LeftHand", x = 0.24f), // 7
            bone("RightUpperArm", x = 0.2f, y = 0.05f, children = listOf(9)), // 8: same +X side (AnatomySide)
            bone("RightLowerArm", x = -0.65f, children = listOf(10)), // 9: length asymmetry (SymmetryMismatch)
            bone("RightHand", x = -0.24f), // 10
            bone("LeftUpperLeg", x = 0.12f, y = -0.1f, children = listOf(12)), // 11
            bone("LeftLowerLeg", y = -0.45f, children = listOf(13)), // 12
            bone("LeftFoot", y = -0.42f), // 13
            bone("RightUpperLeg", x = -0.12f, y = -0.1f, children = listOf(15)), // 14
            bone("RightLowerLeg", y = -0.45f), // 15: missing RightFoot (MissingProfileBone + SymmetryMismatch)
        ),
        roots = listOf(0),
    )

    private fun bone(
        name: String,
        x: Float = 0f,
        y: Float = 0f,
        z: Float = 0f,
        children: List<Int> = emptyList(),
    ): Bone = Bone(Vec3f(x, y, z), Quat.IDENTITY, Vec3f.ONE, null, children, name)

    private const val JOINTS_PER_VERTEX = 4
}
