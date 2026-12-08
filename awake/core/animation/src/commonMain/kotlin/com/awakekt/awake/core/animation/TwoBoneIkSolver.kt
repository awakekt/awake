/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Zero-allocation analytic Two-Bone Inverse Kinematics solver (Law of Cosines) for 3-joint limbs
 * such as legs (`hip -> knee -> ankle`) and arms (`shoulder -> elbow -> wrist`).
 *
 * Computes the exact closed-form joint triangle in constant O(1) time without iteration, aligns
 * the bend plane cleanly toward an optional [poleTarget] (controlling where the knee or elbow
 * points), works on any artist-authored bone axis or parent hierarchy, and optionally locks the
 * end-effector bone's model-space orientation (for example, keeping a foot flat on a slope or a
 * hand aligned to a grip).
 *
 * Once constructed, repeated [solve] calls allocate nothing.
 *
 * @property skeleton Skeleton whose hierarchy defines the limb's parent-child ancestry.
 * @property rootBone Zero-based index of the upper limb bone (for example, thigh or upper arm).
 * @property midBone Zero-based index of the middle hinge bone (must be a child of [rootBone]).
 * @property endBone Zero-based index of the end-effector bone (must be a child of [midBone]).
 */
class TwoBoneIkSolver(
    val skeleton: Skeleton,
    val rootBone: Int,
    val midBone: Int,
    val endBone: Int,
) {
    /** Ordered 3-bone chain `[rootBone, midBone, endBone]`. */
    val chain: List<Int> = listOf(rootBone, midBone, endBone)

    /** Distance from the solved end-effector to the requested target after the last [solve] call. */
    var lastError: Float = 0f
        private set

    private val chainIndices = intArrayOf(rootBone, midBone, endBone)
    private val workspace: IkPoseWorkspace

    // Reusable per-solve scratch vectors and quaternions.
    private val posA = Vec3f()
    private val posB = Vec3f()
    private val posC = Vec3f()
    private val oldDirAB = Vec3f()
    private val oldDirBC = Vec3f()
    private val dirAT = Vec3f()
    private val bendDir = Vec3f()
    private val solvedB = Vec3f()
    private val solvedC = Vec3f()
    private val newDirAB = Vec3f()
    private val newDirBC = Vec3f()
    private val fallbackAxis = Vec3f()
    private val oldCross = Vec3f()
    private val newCross = Vec3f()
    private val rotOldNormal = Vec3f()
    private val carriedDirBC = Vec3f()
    private val scratchVec = Vec3f()

    private val rootGlobalRot0 = Quat()
    private val midGlobalRot0 = Quat()
    private val deltaRootAim = Quat()
    private val twistDelta = Quat()
    private val deltaRoot = Quat()
    private val rootGlobalRot = Quat()
    private val midGlobalRotAfterRoot = Quat()
    private val deltaMid = Quat()
    private val midGlobalRot = Quat()
    private val localRotScratch = Quat()

    init {
        IkPoseWorkspace.validateHierarchicalChain(skeleton, chain, "TwoBoneIkSolver", exactSize = 3)
        workspace = IkPoseWorkspace(skeleton, chainIndices)
    }

    /**
     * Solves the two-bone limb so [endBone] reaches [targetPosition] in model space, bending the
     * [midBone] hinge toward [poleTarget] when supplied, and writes parent-relative rotations into
     * [pose] blended by [weight].
     *
     * @param pose Target pose to update in place.
     * @param targetPosition Desired model-space position for [endBone].
     * @param poleTarget Optional model-space point indicating the desired bend direction for [midBone] (for example, in front of the knee or behind the elbow).
     * @param targetRotation Optional desired model-space orientation for [endBone]; leave `null` to keep its existing local rotation.
     * @param weight Blend factor in `0..1` between the pose's existing rotations and the IK solution.
     * @param softLimit Fraction of full extension (`0.5..1.0`) capping reach distance to prevent straight-limb knee/elbow pop.
     */
    @Suppress("LongParameterList")
    fun solve(
        pose: AnimationPose,
        targetPosition: Vec3f,
        poleTarget: Vec3f? = null,
        targetRotation: Quat? = null,
        weight: Float = 1f,
        softLimit: Float = DEFAULT_SOFT_LIMIT,
    ) {
        val clampedWeight = weight.coerceIn(0f, 1f)
        if (clampedWeight <= 0f) return

        workspace.evaluatePose(pose)
        workspace.readChainWorldPos(0, posA)
        workspace.readChainWorldPos(1, posB)
        workspace.readChainWorldPos(2, posC)

        val lenAB = IkPoseWorkspace.normalizeDelta(posA, posB, oldDirAB)
        val lenBC = IkPoseWorkspace.normalizeDelta(posB, posC, oldDirBC)
        if (lenAB <= SplineIkMath.EPSILON || lenBC <= SplineIkMath.EPSILON) {
            lastError = IkPoseWorkspace.distanceBetween(posC, targetPosition)
            return
        }

        val clampedSoft = softLimit.coerceIn(MIN_SOFT_LIMIT, 1f)
        val dist = computeTargetDirectionAndDistance(posA, targetPosition, lenAB, lenBC, clampedSoft)
        val cosAlpha = ((lenAB * lenAB + dist * dist - lenBC * lenBC) / (2f * lenAB * dist)).coerceIn(-1f, 1f)
        val sinAlpha = sqrt((1f - cosAlpha * cosAlpha).coerceAtLeast(0f))

        computeBendDirection(poleTarget)
        solvedB.set(
            posA.x + dirAT.x * (lenAB * cosAlpha) + bendDir.x * (lenAB * sinAlpha),
            posA.y + dirAT.y * (lenAB * cosAlpha) + bendDir.y * (lenAB * sinAlpha),
            posA.z + dirAT.z * (lenAB * cosAlpha) + bendDir.z * (lenAB * sinAlpha),
        )
        solvedC.set(posA.x + dirAT.x * dist, posA.y + dirAT.y * dist, posA.z + dirAT.z * dist)

        solveLimbRotations(pose, targetRotation, clampedWeight)
        updatePostBlendError(pose, targetPosition, clampedWeight)
    }

    /**
     * Copies the model-space position of chain bone [chainIndex] (`0` = root, `1` = mid, `2` = end)
     * from the most recent [solve] into [out].
     *
     * @param chainIndex Index in `0..2`.
     * @param out Destination vector written in place.
     * @return [out].
     */
    fun boneWorldPosition(chainIndex: Int, out: Vec3f = Vec3f()): Vec3f {
        require(chainIndex in 0..2) { "chainIndex must be in 0..2, got $chainIndex." }
        return workspace.readChainWorldPos(chainIndex, out)
    }

    /**
     * Copies the model-space rotation of chain bone [chainIndex] (`0` = root, `1` = mid, `2` = end)
     * from the most recent [solve] into [out].
     *
     * @param chainIndex Index in `0..2`.
     * @param out Destination quaternion written in place.
     * @return [out].
     */
    fun boneWorldRotation(chainIndex: Int, out: Quat = Quat()): Quat {
        require(chainIndex in 0..2) { "chainIndex must be in 0..2, got $chainIndex." }
        return workspace.readChainWorldRot(chainIndex, out)
    }

    private fun computeTargetDirectionAndDistance(
        origin: Vec3f,
        target: Vec3f,
        lenAB: Float,
        lenBC: Float,
        softLimit: Float,
    ): Float {
        val rawDist = IkPoseWorkspace.normalizeDelta(origin, target, dirAT)
        val minReach = abs(lenAB - lenBC) + REACH_EPSILON
        val maxReach = ((lenAB + lenBC) * softLimit).coerceAtLeast(minReach)
        return if (rawDist <= SplineIkMath.EPSILON) {
            dirAT.set(oldDirAB)
            minReach
        } else {
            rawDist.coerceIn(minReach, maxReach)
        }
    }

    private fun computeBendDirection(poleTarget: Vec3f?) {
        var resolved = false
        if (poleTarget != null) {
            scratchVec.set(poleTarget.x - posA.x, poleTarget.y - posA.y, poleTarget.z - posA.z)
            resolved = IkPoseWorkspace.projectPerpendicularUnit(scratchVec, dirAT, bendDir)
        }
        if (!resolved) {
            scratchVec.set(oldDirAB.x - oldDirBC.x, oldDirAB.y - oldDirBC.y, oldDirAB.z - oldDirBC.z)
            resolved = IkPoseWorkspace.projectPerpendicularUnit(scratchVec, dirAT, bendDir)
        }
        if (!resolved) {
            resolved = IkPoseWorkspace.projectPerpendicularUnit(oldDirAB, dirAT, bendDir)
        }
        if (!resolved) {
            SplineIkMath.orthogonalizeUp(DEFAULT_POLE_HINT, dirAT, bendDir)
        }
    }

    private fun solveLimbRotations(pose: AnimationPose, targetRotation: Quat?, weight: Float) {
        IkPoseWorkspace.normalizeDelta(posA, solvedB, newDirAB)
        IkPoseWorkspace.normalizeDelta(solvedB, solvedC, newDirBC)
        val axisLen = IkPoseWorkspace.crossInto(dirAT, bendDir, fallbackAxis)
        if (axisLen > SplineIkMath.EPSILON) {
            fallbackAxis.set(fallbackAxis.x / axisLen, fallbackAxis.y / axisLen, fallbackAxis.z / axisLen)
        }

        workspace.readChainWorldRot(0, rootGlobalRot0)
        workspace.readChainWorldRot(1, midGlobalRot0)

        SplineIkMath.fromToQuat(oldDirAB, newDirAB, fallbackAxis, deltaRootAim)
        computeRootDeltaWithPlaneAlignment()
        SplineIkMath.multiplyQuatInto(rootGlobalRot0, deltaRoot, rootGlobalRot)
        IkPoseWorkspace.normalizeQuatInPlace(rootGlobalRot)

        // Mid bone carries along with root delta, then swings from carriedDirBC to newDirBC.
        SplineIkMath.rotateInto(deltaRoot, oldDirBC, carriedDirBC)
        SplineIkMath.multiplyQuatInto(midGlobalRot0, deltaRoot, midGlobalRotAfterRoot)
        SplineIkMath.fromToQuat(carriedDirBC, newDirBC, fallbackAxis, deltaMid)
        SplineIkMath.multiplyQuatInto(midGlobalRotAfterRoot, deltaMid, midGlobalRot)
        IkPoseWorkspace.normalizeQuatInPlace(midGlobalRot)

        // Convert solved global rotations into parent-local space.
        workspace.toLocalRotation(0, rootGlobalRot, localRotScratch)
        IkPoseWorkspace.writeQuat(workspace.workingLocalRot, 0, localRotScratch)
        IkPoseWorkspace.writeQuat(workspace.globalRot, rootBone, rootGlobalRot)

        workspace.toLocalRotation(1, midGlobalRot, localRotScratch)
        IkPoseWorkspace.writeQuat(workspace.workingLocalRot, 1, localRotScratch)

        val commitCount = if (targetRotation != null) {
            IkPoseWorkspace.writeQuat(workspace.globalRot, midBone, midGlobalRot)
            workspace.toLocalRotation(2, targetRotation, localRotScratch)
            IkPoseWorkspace.writeQuat(workspace.workingLocalRot, 2, localRotScratch)
            3
        } else {
            2
        }
        workspace.commitWorkingRotations(pose, commitCount, weight)
    }

    private fun computeRootDeltaWithPlaneAlignment() {
        val oldCrossLen = IkPoseWorkspace.crossInto(oldDirAB, oldDirBC, oldCross)
        val newCrossLen = IkPoseWorkspace.crossInto(newDirAB, newDirBC, newCross)
        if (oldCrossLen > PLANE_EPSILON && newCrossLen > PLANE_EPSILON) {
            oldCross.set(oldCross.x / oldCrossLen, oldCross.y / oldCrossLen, oldCross.z / oldCrossLen)
            newCross.set(newCross.x / newCrossLen, newCross.y / newCrossLen, newCross.z / newCrossLen)
            SplineIkMath.rotateInto(deltaRootAim, oldCross, rotOldNormal)
            SplineIkMath.fromToQuat(rotOldNormal, newCross, newDirAB, twistDelta)
            SplineIkMath.multiplyQuatInto(deltaRootAim, twistDelta, deltaRoot)
        } else {
            deltaRoot.set(deltaRootAim)
        }
    }

    private fun updatePostBlendError(pose: AnimationPose, targetPosition: Vec3f, weight: Float) {
        if (weight < 1f) {
            for (i in 0 until 3) {
                val qBase = chainIndices[i] * QUAT_FLOATS
                val dst = i * QUAT_FLOATS
                for (k in 0 until QUAT_FLOATS) {
                    workspace.workingLocalRot[dst + k] = pose.rotation[qBase + k]
                }
            }
        }
        workspace.propagateChainGlobals(pose, 0)
        workspace.readChainWorldPos(2, scratchVec)
        lastError = IkPoseWorkspace.distanceBetween(scratchVec, targetPosition)
    }

    /** Factory helpers for constructing a [TwoBoneIkSolver] from a matched bone chain. */
    companion object {
        /** Default reach cap preventing knee/elbow hyper-extension snap (`0.9999f`). */
        const val DEFAULT_SOFT_LIMIT: Float = 0.9999f

        /**
         * Creates a [TwoBoneIkSolver] from a 3-bone [chain] (for example from
         * [RigProfileMatch.chainOf]`(RigSlot.LeftUpperLeg, RigSlot.LeftLowerLeg, RigSlot.LeftFoot)`).
         *
         * @param skeleton Skeleton owning the bones.
         * @param chain Ordered list of exactly 3 contiguous parent-child bone indices.
         * @return Configured [TwoBoneIkSolver].
         */
        fun fromChain(skeleton: Skeleton, chain: List<Int>): TwoBoneIkSolver {
            require(chain.size == 3) { "TwoBoneIkSolver.fromChain requires exactly 3 bone indices, got ${chain.size}." }
            return TwoBoneIkSolver(skeleton, chain[0], chain[1], chain[2])
        }
    }
}

private val DEFAULT_POLE_HINT = Vec3f(0f, 0f, 1f)
private const val MIN_SOFT_LIMIT = 0.5f
private const val REACH_EPSILON = 1e-4f
private const val PLANE_EPSILON = 1e-4f
private const val QUAT_FLOATS = 4
