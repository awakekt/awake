/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.PI
import kotlin.math.acos

/**
 * Zero-allocation multi-bone weighted Look-At / Aim IK solver (for character spine -> neck -> head
 * tracking, eye/weapon aiming, and articulated turrets).
 *
 * Distributes the aim rotation smoothly across [chain] using per-bone progressive weights so the
 * proximal joints share natural follow-through while the distal tip aims accurately at
 * [targetPosition], clamped within [LookAtIkConfig.maxAngleRadians] of each bone's authored
 * bind orientation. Once constructed, repeated [solve] calls allocate nothing.
 *
 * @property skeleton Skeleton whose hierarchy defines the chain's ancestry.
 * @property chain Ordered bone indices from base (for example, `Spine`) to aim tip (for example, `Head`); at least 1 bone.
 * @property config Local aim axis, cone angle clamp, and optional per-bone distribution weights.
 */
class LookAtIkSolver(
    val skeleton: Skeleton,
    val chain: List<Int>,
    val config: LookAtIkConfig = LookAtIkConfig(),
) {
    /** Angular error in radians between the final bone's aim axis and the target direction after the last [solve]. */
    var lastAimErrorRadians: Float = 0f
        private set

    private val chainSize = chain.size
    private val chainIndices = chain.toIntArray()
    private val workspace: IkPoseWorkspace
    private val stepFractions = FloatArray(chainSize)
    private val perBoneConeLimit = FloatArray(chainSize)
    private val localAimAxis = axisVector(config.aimAxis)

    // Reusable per-solve scratch objects.
    private val bonePos = Vec3f()
    private val currentAim = Vec3f()
    private val desiredAim = Vec3f()
    private val fallbackAxis = Vec3f()
    private val curGlobalRot = Quat()
    private val deltaWorld = Quat()
    private val newGlobalRot = Quat()
    private val localRot = Quat()
    private val boneCone = Array(chainSize) { IkJointConstraint.Cone(PI.toFloat()) }

    init {
        require(chainSize >= 1) { "LookAtIkSolver requires at least 1 bone in the chain." }
        if (chainSize >= 2) {
            IkPoseWorkspace.validateHierarchicalChain(skeleton, chain, "LookAtIkSolver")
        } else {
            require(chain[0] in skeleton.bones.indices) {
                "LookAtIkSolver chain[0] = ${chain[0]} is outside 0 until ${skeleton.bones.size}."
            }
        }
        workspace = IkPoseWorkspace(skeleton, chainIndices)
        initializeWeights()
    }

    /**
     * Rotates [chain] in [pose] so the distal bone's [LookAtIkConfig.aimAxis] points toward
     * [targetPosition] in model space, blended by [weight].
     *
     * @param pose Target pose to update in place.
     * @param targetPosition Model-space point to look at or aim toward.
     * @param weight Blend factor in `0f..1f` between existing pose rotations and the aim solve.
     */
    fun solve(
        pose: AnimationPose,
        targetPosition: Vec3f,
        weight: Float = 1f,
    ) {
        val clampedWeight = weight.coerceIn(0f, 1f)
        if (clampedWeight <= 0f) return

        workspace.evaluatePose(pose)
        for (i in 0 until chainSize) {
            solveBoneAim(pose, i, targetPosition)
        }
        workspace.commitWorkingRotations(pose, chainSize, clampedWeight)
        syncPostBlendError(pose, targetPosition, clampedWeight)
    }

    /**
     * Copies the model-space position of chain bone [chainIndex] from the most recent [solve] into [out].
     *
     * @param chainIndex Index in `0 until chain.size`.
     * @param out Destination vector written in place.
     * @return [out].
     */
    fun boneWorldPosition(chainIndex: Int, out: Vec3f = Vec3f()): Vec3f {
        require(chainIndex in 0 until chainSize) { "chainIndex must be in 0 until $chainSize, got $chainIndex." }
        return workspace.readChainWorldPos(chainIndex, out)
    }

    /**
     * Copies the model-space rotation of chain bone [chainIndex] from the most recent [solve] into [out].
     *
     * @param chainIndex Index in `0 until chain.size`.
     * @param out Destination quaternion written in place.
     * @return [out].
     */
    fun boneWorldRotation(chainIndex: Int, out: Quat = Quat()): Quat {
        require(chainIndex in 0 until chainSize) { "chainIndex must be in 0 until $chainSize, got $chainIndex." }
        return workspace.readChainWorldRot(chainIndex, out)
    }

    private fun initializeWeights() {
        val raw = if (config.boneWeights.isEmpty()) {
            FloatArray(chainSize) { i -> (i + 1).toFloat() }
        } else {
            require(config.boneWeights.size == chainSize) {
                "LookAtIkConfig boneWeights size (${config.boneWeights.size}) must match chain size ($chainSize)."
            }
            FloatArray(chainSize) { i -> config.boneWeights[i].coerceAtLeast(0f) }
        }
        var total = 0f
        for (w in raw) total += w
        if (total <= SplineIkMath.EPSILON) {
            raw.fill(1f)
            total = chainSize.toFloat()
        }
        var suffixSum = total
        for (i in 0 until chainSize) {
            val normalizedW = raw[i] / total
            stepFractions[i] = if (suffixSum > SplineIkMath.EPSILON) (raw[i] / suffixSum).coerceIn(0f, 1f) else 1f
            suffixSum -= raw[i]
            val limit = (config.maxAngleRadians * normalizedW * BONE_LIMIT_HEADROOM).coerceIn(0f, config.maxAngleRadians)
            perBoneConeLimit[i] = limit
            boneCone[i] = IkJointConstraint.Cone(limit)
        }
    }

    private fun solveBoneAim(pose: AnimationPose, chainIdx: Int, targetPosition: Vec3f) {
        workspace.readChainWorldPos(chainIdx, bonePos)
        val dist = IkPoseWorkspace.normalizeDelta(bonePos, targetPosition, desiredAim)
        if (dist <= SplineIkMath.EPSILON) return

        // Use tip's current world aim direction so cumulative rotations across the chain converge to 0 error.
        workspace.readChainWorldRot(chainSize - 1, curGlobalRot)
        SplineIkMath.rotateInto(curGlobalRot, localAimAxis, currentAim)
        SplineIkMath.orthogonalizeUp(DEFAULT_UP, currentAim, fallbackAxis)
        SplineIkMath.fromToQuat(currentAim, desiredAim, fallbackAxis, deltaWorld)
        IkPoseWorkspace.scaleQuatAngleInPlace(deltaWorld, stepFractions[chainIdx], perBoneConeLimit[chainIdx])

        workspace.readChainWorldRot(chainIdx, curGlobalRot)
        SplineIkMath.multiplyQuatInto(curGlobalRot, deltaWorld, newGlobalRot)
        IkPoseWorkspace.normalizeQuatInPlace(newGlobalRot)

        workspace.toLocalRotation(chainIdx, newGlobalRot, localRot)
        workspace.clampLocalConstraint(chainIdx, boneCone[chainIdx], localRot)
        IkPoseWorkspace.writeQuat(workspace.workingLocalRot, chainIdx, localRot)
        workspace.propagateChainGlobals(pose, chainIdx)
    }

    private fun syncPostBlendError(pose: AnimationPose, targetPosition: Vec3f, weight: Float) {
        if (weight < 1f) {
            for (i in 0 until chainSize) {
                val qBase = chainIndices[i] * QUAT_FLOATS
                val dst = i * QUAT_FLOATS
                for (k in 0 until QUAT_FLOATS) {
                    workspace.workingLocalRot[dst + k] = pose.rotation[qBase + k]
                }
            }
            workspace.propagateChainGlobals(pose, 0)
        }
        workspace.readChainWorldPos(chainSize - 1, bonePos)
        workspace.readChainWorldRot(chainSize - 1, curGlobalRot)
        SplineIkMath.rotateInto(curGlobalRot, localAimAxis, currentAim)
        val dist = IkPoseWorkspace.normalizeDelta(bonePos, targetPosition, desiredAim)
        if (dist <= SplineIkMath.EPSILON) {
            lastAimErrorRadians = 0f
        } else {
            val dot = (currentAim.x * desiredAim.x + currentAim.y * desiredAim.y + currentAim.z * desiredAim.z)
                .coerceIn(-1f, 1f)
            lastAimErrorRadians = acos(dot)
        }
    }

    private fun axisVector(axis: BoneAxis): Vec3f = when (axis) {
        BoneAxis.PosX -> Vec3f(1f, 0f, 0f)
        BoneAxis.NegX -> Vec3f(-1f, 0f, 0f)
        BoneAxis.PosY -> Vec3f(0f, 1f, 0f)
        BoneAxis.NegY -> Vec3f(0f, -1f, 0f)
        BoneAxis.PosZ -> Vec3f(0f, 0f, 1f)
        BoneAxis.NegZ -> Vec3f(0f, 0f, -1f)
    }
}

/**
 * Configuration for [LookAtIkSolver].
 *
 * @property aimAxis Local bone axis that points toward the look-at target (typically [BoneAxis.PosZ] for character heads or [BoneAxis.PosY] for tails/turret barrels).
 * @property maxAngleRadians Maximum angular deflection in radians (`(0, PI]`) allowed across each bone's cone constraint.
 * @property boneWeights Optional per-bone distribution weights matching the chain length (empty defaults to ascending weights `1, 2, ..., n` so distal bones turn more than proximal ones).
 */
data class LookAtIkConfig(
    val aimAxis: BoneAxis = BoneAxis.PosZ,
    val maxAngleRadians: Float = DEFAULT_MAX_ANGLE_RADIANS,
    val boneWeights: List<Float> = emptyList(),
) {
    init {
        require(maxAngleRadians.isFinite() && maxAngleRadians > 0f && maxAngleRadians <= PI.toFloat()) {
            "LookAtIkConfig maxAngleRadians must be in (0, PI], got $maxAngleRadians."
        }
    }

    /** Default angular clamp for [LookAtIkSolver]. */
    companion object {
        /** Default maximum look-at cone angle (~70 degrees). */
        const val DEFAULT_MAX_ANGLE_RADIANS: Float = 1.22f
    }
}

private val DEFAULT_UP = Vec3f(0f, 1f, 0f)
private const val BONE_LIMIT_HEADROOM = 1.15f
private const val QUAT_FLOATS = 4
