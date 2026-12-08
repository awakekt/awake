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

/**
 * Zero-allocation CCD (Cyclic Coordinate Descent) Inverse Kinematics solver over an
 * arbitrary-length contiguous bone chain (`>= 2` bones) with per-joint [IkJointConstraint] support
 * ([IkJointConstraint.None], [IkJointConstraint.Cone], and [IkJointConstraint.Hinge]).
 *
 * Iterates from the penultimate joint back to the chain root, rotating each joint incrementally so
 * the end-effector moves closer to [targetPosition] while strictly respecting each joint's angular
 * constraint in its authored bind-pose local frame. Ideal for robotic arms, mechanical turrets,
 * look-at necks, claws, and articulated limbs that need hard hinge or cone limits.
 *
 * Once constructed, repeated [solve] calls allocate nothing.
 *
 * @property skeleton Skeleton whose hierarchy defines the chain's parent-child ancestry.
 * @property chain Ordered contiguous parent-child bone indices from root to end-effector (at least 2).
 * @property config Iteration limit, convergence tolerance, damping, and per-step angle cap.
 * @property constraints Optional per-bone constraints aligned with [chain] (empty for unconstrained, or size `chain.size - 1` / `chain.size`).
 */
class CcdIkSolver(
    val skeleton: Skeleton,
    val chain: List<Int>,
    val config: CcdIkConfig = CcdIkConfig(),
    val constraints: List<IkJointConstraint> = emptyList(),
) {
    /** Number of CCD iterations executed in the most recent [solve]. */
    var lastIterations: Int = 0
        private set

    /** End-effector distance to target after the most recent [solve]. */
    var lastError: Float = 0f
        private set

    private val chainSize = chain.size
    private val chainIndices = chain.toIntArray()
    private val workspace: IkPoseWorkspace
    private val jointConstraints: Array<IkJointConstraint>

    // Reusable per-solve scratch objects.
    private val jointPos = Vec3f()
    private val endPos = Vec3f()
    private val toEnd = Vec3f()
    private val toTarget = Vec3f()
    private val fallbackAxis = Vec3f()
    private val scratchAxis = Vec3f()
    private val curGlobalRot = Quat()
    private val deltaWorld = Quat()
    private val newGlobalRot = Quat()
    private val localRot = Quat()
    private val scratchParentRot = Quat()
    private val scratchBindRot = Quat()
    private val scratchFrameRot = Quat()

    init {
        IkPoseWorkspace.validateHierarchicalChain(skeleton, chain, "CcdIkSolver")
        val validConstraintCount = constraints.isEmpty() ||
            constraints.size == chainSize ||
            constraints.size == chainSize - 1
        require(validConstraintCount) {
            "CcdIkSolver constraints must be empty or match chain size ($chainSize or ${chainSize - 1}), got ${constraints.size}."
        }
        workspace = IkPoseWorkspace(skeleton, chainIndices)
        jointConstraints = Array(chainSize) { i -> constraints.getOrElse(i) { IkJointConstraint.None } }
    }

    /**
     * Solves [chain] so its end-effector (`chain.last()`) approaches [targetPosition] in model
     * space while obeying [constraints], writing parent-relative rotations into [pose] blended by
     * [weight].
     *
     * @param pose Target pose to update in place.
     * @param targetPosition Desired model-space position of the end-effector bone.
     * @param weight Blend factor in `0..1` between the pose's existing rotations and the IK solution.
     */
    fun solve(
        pose: AnimationPose,
        targetPosition: Vec3f,
        weight: Float = 1f,
    ) {
        val clampedWeight = weight.coerceIn(0f, 1f)
        if (clampedWeight <= 0f) return

        workspace.evaluatePose(pose)
        var iterations = 0
        for (iter in 0 until config.maxIterations) {
            workspace.readChainWorldPos(chainSize - 1, endPos)
            if (IkPoseWorkspace.distanceBetween(endPos, targetPosition) <= config.tolerance) break
            iterations = iter + 1
            for (i in chainSize - 2 downTo 0) {
                solveJointStep(pose, i, targetPosition)
            }
        }
        lastIterations = iterations

        workspace.commitWorkingRotations(pose, chainSize - 1, clampedWeight)
        syncPostBlendGlobals(pose, targetPosition, clampedWeight)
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

    private fun solveJointStep(pose: AnimationPose, chainIdx: Int, targetPosition: Vec3f) {
        workspace.readChainWorldPos(chainIdx, jointPos)
        workspace.readChainWorldPos(chainSize - 1, endPos)
        val endLen = IkPoseWorkspace.normalizeDelta(jointPos, endPos, toEnd)
        val targetLen = IkPoseWorkspace.normalizeDelta(jointPos, targetPosition, toTarget)
        if (endLen <= SplineIkMath.EPSILON || targetLen <= SplineIkMath.EPSILON) return

        val constraint = jointConstraints[chainIdx]
        resolveFallbackAxis(chainIdx, constraint)
        SplineIkMath.fromToQuat(toEnd, toTarget, fallbackAxis, deltaWorld)
        if (config.dampingFactor < 1f || config.maxStepRadians < PI.toFloat()) {
            IkPoseWorkspace.scaleQuatAngleInPlace(deltaWorld, config.dampingFactor, config.maxStepRadians)
        }

        workspace.readChainWorldRot(chainIdx, curGlobalRot)
        SplineIkMath.multiplyQuatInto(curGlobalRot, deltaWorld, newGlobalRot)
        IkPoseWorkspace.normalizeQuatInPlace(newGlobalRot)

        workspace.toLocalRotation(chainIdx, newGlobalRot, localRot)
        workspace.clampLocalConstraint(chainIdx, constraint, localRot)
        IkPoseWorkspace.writeQuat(workspace.workingLocalRot, chainIdx, localRot)
        workspace.propagateChainGlobals(pose, chainIdx)
    }

    private fun resolveFallbackAxis(chainIdx: Int, constraint: IkJointConstraint) {
        if (constraint is IkJointConstraint.Hinge) {
            val sign = if (abs(constraint.maxAngleRadians) >= abs(constraint.minAngleRadians)) 1f else -1f
            scratchAxis.set(
                constraint.unitAxisX * sign,
                constraint.unitAxisY * sign,
                constraint.unitAxisZ * sign,
            )
            IkPoseWorkspace.readQuat(workspace.bindLocalRot, chainIdx, scratchBindRot)
            val parent = workspace.boneParent[chainIndices[chainIdx]]
            if (parent < 0) {
                SplineIkMath.rotateInto(scratchBindRot, scratchAxis, fallbackAxis)
            } else {
                IkPoseWorkspace.readQuat(workspace.globalRot, parent, scratchParentRot)
                SplineIkMath.multiplyQuatInto(scratchBindRot, scratchParentRot, scratchFrameRot)
                SplineIkMath.rotateInto(scratchFrameRot, scratchAxis, fallbackAxis)
            }
        } else {
            SplineIkMath.orthogonalizeUp(DEFAULT_POLE_HINT, toEnd, fallbackAxis)
        }
    }

    private fun syncPostBlendGlobals(pose: AnimationPose, targetPosition: Vec3f, weight: Float) {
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
        workspace.readChainWorldPos(chainSize - 1, endPos)
        lastError = IkPoseWorkspace.distanceBetween(endPos, targetPosition)
    }
}

/**
 * Configuration for [CcdIkSolver].
 *
 * @property maxIterations Maximum cyclic sweeps over the chain per solve (`>= 1`).
 * @property tolerance Stop early once the end-effector is within this distance of the target.
 * @property dampingFactor Fraction `(0..1]` of each joint's desired rotation applied per sweep (lower values spread bend more evenly across long chains).
 * @property maxStepRadians Maximum per-joint rotation step in radians per sweep (`(0, PI]`).
 */
data class CcdIkConfig(
    val maxIterations: Int = DEFAULT_MAX_ITERATIONS,
    val tolerance: Float = DEFAULT_TOLERANCE,
    val dampingFactor: Float = DEFAULT_DAMPING_FACTOR,
    val maxStepRadians: Float = PI.toFloat(),
) {
    init {
        require(maxIterations >= 1) { "CcdIkConfig maxIterations must be >= 1, got $maxIterations." }
        require(tolerance.isFinite() && tolerance >= 0f) { "CcdIkConfig tolerance must be >= 0, got $tolerance." }
        require(dampingFactor.isFinite() && dampingFactor > 0f && dampingFactor <= 1f) {
            "CcdIkConfig dampingFactor must be in (0, 1], got $dampingFactor."
        }
        require(maxStepRadians.isFinite() && maxStepRadians > 0f && maxStepRadians <= PI.toFloat()) {
            "CcdIkConfig maxStepRadians must be in (0, PI], got $maxStepRadians."
        }
    }

    /** Default convergence and damping parameters for [CcdIkSolver]. */
    companion object {
        /** Default maximum CCD iterations per solve. */
        const val DEFAULT_MAX_ITERATIONS: Int = 16

        /** Default end-effector convergence tolerance in skeleton units. */
        const val DEFAULT_TOLERANCE: Float = 1e-3f

        /** Default per-step damping multiplier (`1f` = undamped full step). */
        const val DEFAULT_DAMPING_FACTOR: Float = 1f
    }
}

private val DEFAULT_POLE_HINT = Vec3f(0f, 0f, 1f)
private const val QUAT_FLOATS = 4
