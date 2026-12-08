/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Zero-allocation FABRIK (Forward And Backward Reaching Inverse Kinematics) solver over an
 * arbitrary-length contiguous bone chain (`>= 2` bones).
 *
 * Solves joint positions directly in model space by alternating tip-to-root (forward) and
 * root-to-tip (backward) distance-preserving projections, optionally nudging interior joints onto
 * a [poleTarget] half-plane and clamping inter-segment bend angles, then reconstructs minimal-twist
 * parent-relative rotations into an [AnimationPose].
 *
 * Ideal for multi-joint organic chains (arms, tentacles, tails, spines, mech legs) where smooth
 * natural reach and fast convergence matter more than per-joint hinge limits (for strict local
 * hinge/cone constraints, prefer [CcdIkSolver]). Once constructed, repeated [solve] calls allocate
 * nothing.
 *
 * @property skeleton Skeleton whose hierarchy defines the chain's parent-child ancestry.
 * @property chain Ordered contiguous parent-child bone indices from root to end-effector (at least 2).
 * @property config Iteration limit, convergence tolerance, and optional inter-segment bend limit.
 */
class FabrikIkSolver(
    val skeleton: Skeleton,
    val chain: List<Int>,
    val config: FabrikIkConfig = FabrikIkConfig(),
) {
    /** Total segment length across [chain] measured in the most recent [solve]. */
    var lastTotalLength: Float = 0f
        private set

    /** Number of FABRIK iterations executed in the most recent [solve]. */
    var lastIterations: Int = 0
        private set

    /** End-effector distance to target after the most recent [solve]. */
    var lastError: Float = 0f
        private set

    private val chainSize = chain.size
    private val chainIndices = chain.toIntArray()
    private val workspace: IkPoseWorkspace

    // Pre-allocated solver state buffers.
    private val positions = FloatArray(chainSize * VEC_FLOATS)
    private val origDirs = FloatArray((chainSize - 1) * VEC_FLOATS)
    private val lengths = FloatArray(chainSize - 1)

    // Reusable per-solve scratch objects.
    private val rootOrigin = Vec3f()
    private val scratchA = Vec3f()
    private val scratchB = Vec3f()
    private val scratchC = Vec3f()
    private val scratchDir = Vec3f()
    private val scratchPrevDir = Vec3f()
    private val scratchPerp = Vec3f()
    private val scratchFallback = Vec3f()
    private val scratchCurRot = Quat()
    private val scratchDeltaRot = Quat()
    private val scratchSolvedRot = Quat()
    private val scratchLocalRot = Quat()

    init {
        IkPoseWorkspace.validateHierarchicalChain(skeleton, chain, "FabrikIkSolver")
        workspace = IkPoseWorkspace(skeleton, chainIndices)
    }

    /**
     * Solves [chain] so its end-effector (`chain.last()`) reaches [targetPosition] in model space,
     * writing parent-relative bone rotations into [pose] blended by [weight].
     *
     * @param pose Target pose to update in place.
     * @param targetPosition Desired model-space position of the end-effector bone.
     * @param poleTarget Optional model-space point biasing which side interior joints bend toward.
     * @param weight Blend factor in `0..1` between the pose's existing rotations and the IK solution.
     */
    fun solve(
        pose: AnimationPose,
        targetPosition: Vec3f,
        poleTarget: Vec3f? = null,
        weight: Float = 1f,
    ) {
        val clampedWeight = weight.coerceIn(0f, 1f)
        if (clampedWeight <= 0f) return

        workspace.evaluatePose(pose)
        val totalLen = measureCurrentChain()
        lastTotalLength = totalLen
        if (totalLen <= SplineIkMath.EPSILON) {
            lastIterations = 0
            workspace.readChainWorldPos(chainSize - 1, scratchA)
            lastError = IkPoseWorkspace.distanceBetween(scratchA, targetPosition)
            return
        }

        IkPoseWorkspace.readVec(positions, 0, rootOrigin)
        val distToTarget = IkPoseWorkspace.distanceBetween(rootOrigin, targetPosition)
        val hasBendLimit = config.maxBendRadians < PI.toFloat() - BEND_LIMIT_EPSILON

        if (distToTarget >= totalLen - SplineIkMath.EPSILON && !hasBendLimit) {
            solveUnreachable(targetPosition)
            lastIterations = 1
        } else {
            perturbIfCollinear(targetPosition, poleTarget)
            lastIterations = runIterations(targetPosition, poleTarget, hasBendLimit)
        }

        reconstructRotations(pose, clampedWeight)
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

    private fun measureCurrentChain(): Float {
        var total = 0f
        for (i in 0 until chainSize) {
            workspace.readChainWorldPos(i, scratchA)
            IkPoseWorkspace.writeVec(positions, i, scratchA)
        }
        for (i in 0 until chainSize - 1) {
            IkPoseWorkspace.readVec(positions, i, scratchA)
            IkPoseWorkspace.readVec(positions, i + 1, scratchB)
            val len = IkPoseWorkspace.normalizeDelta(scratchA, scratchB, scratchDir)
            lengths[i] = len
            IkPoseWorkspace.writeVec(origDirs, i, scratchDir)
            total += len
        }
        return total
    }

    private fun solveUnreachable(targetPosition: Vec3f) {
        IkPoseWorkspace.normalizeDelta(rootOrigin, targetPosition, scratchDir)
        IkPoseWorkspace.writeVec(positions, 0, rootOrigin)
        scratchA.set(rootOrigin)
        for (i in 0 until chainSize - 1) {
            val len = lengths[i]
            scratchA.set(
                scratchA.x + scratchDir.x * len,
                scratchA.y + scratchDir.y * len,
                scratchA.z + scratchDir.z * len,
            )
            IkPoseWorkspace.writeVec(positions, i + 1, scratchA)
        }
    }

    private fun perturbIfCollinear(targetPosition: Vec3f, poleTarget: Vec3f?) {
        if (chainSize < 3) return
        val dist = IkPoseWorkspace.normalizeDelta(rootOrigin, targetPosition, scratchDir)
        if (dist <= SplineIkMath.EPSILON) {
            IkPoseWorkspace.readVec(origDirs, 0, scratchDir)
        }
        var maxDeviation = 0f
        for (i in 1 until chainSize - 1) {
            IkPoseWorkspace.readVec(positions, i, scratchA)
            scratchB.set(scratchA.x - rootOrigin.x, scratchA.y - rootOrigin.y, scratchA.z - rootOrigin.z)
            val dot = scratchB.x * scratchDir.x + scratchB.y * scratchDir.y + scratchB.z * scratchDir.z
            scratchC.set(
                scratchB.x - scratchDir.x * dot,
                scratchB.y - scratchDir.y * dot,
                scratchB.z - scratchDir.z * dot,
            )
            val dev = sqrt(scratchC.x * scratchC.x + scratchC.y * scratchC.y + scratchC.z * scratchC.z)
            if (dev > maxDeviation) maxDeviation = dev
        }
        if (maxDeviation > COLLINEAR_EPSILON) return

        var hasPerp = false
        if (poleTarget != null) {
            scratchB.set(poleTarget.x - rootOrigin.x, poleTarget.y - rootOrigin.y, poleTarget.z - rootOrigin.z)
            hasPerp = IkPoseWorkspace.projectPerpendicularUnit(scratchB, scratchDir, scratchPerp)
        }
        if (!hasPerp) {
            SplineIkMath.orthogonalizeUp(DEFAULT_POLE_HINT, scratchDir, scratchPerp)
        }
        val ratio = (dist / lastTotalLength).coerceIn(0f, 1f)
        val sagitta = sqrt((1f - ratio * ratio).coerceAtLeast(0f))
        val peakBump = (lastTotalLength * COLLINEAR_ARCH_SCALE * sagitta).coerceAtLeast(COLLINEAR_MIN_BUMP)
        val invSpan = PI.toFloat() / (chainSize - 1)
        for (i in 1 until chainSize - 1) {
            val archWeight = sin(i * invSpan)
            val bump = peakBump * archWeight
            IkPoseWorkspace.readVec(positions, i, scratchA)
            scratchA.set(
                scratchA.x + scratchPerp.x * bump,
                scratchA.y + scratchPerp.y * bump,
                scratchA.z + scratchPerp.z * bump,
            )
            IkPoseWorkspace.writeVec(positions, i, scratchA)
        }
    }

    private fun runIterations(targetPosition: Vec3f, poleTarget: Vec3f?, hasBendLimit: Boolean): Int {
        val cosMaxBend = if (hasBendLimit) cos(config.maxBendRadians) else -1f
        val sinMaxBend = if (hasBendLimit) sin(config.maxBendRadians) else 0f
        var iterations = 0
        for (iter in 0 until config.maxIterations) {
            IkPoseWorkspace.readVec(positions, chainSize - 1, scratchA)
            if (IkPoseWorkspace.distanceBetween(scratchA, targetPosition) <= config.tolerance) break
            iterations = iter + 1

            if (poleTarget != null) {
                applyPoleProjection(targetPosition, poleTarget)
            }

            // Forward pass: pull tip to target and walk backward to root.
            IkPoseWorkspace.writeVec(positions, chainSize - 1, targetPosition)
            for (i in chainSize - 2 downTo 0) {
                IkPoseWorkspace.readVec(positions, i + 1, scratchA)
                IkPoseWorkspace.readVec(positions, i, scratchB)
                val len = IkPoseWorkspace.normalizeDelta(scratchA, scratchB, scratchDir)
                if (len <= SplineIkMath.EPSILON) {
                    IkPoseWorkspace.readVec(origDirs, i, scratchDir)
                    scratchDir.set(-scratchDir.x, -scratchDir.y, -scratchDir.z)
                }
                val segLen = lengths[i]
                scratchC.set(
                    scratchA.x + scratchDir.x * segLen,
                    scratchA.y + scratchDir.y * segLen,
                    scratchA.z + scratchDir.z * segLen,
                )
                IkPoseWorkspace.writeVec(positions, i, scratchC)
            }

            // Backward pass: pin root and walk forward to tip (applying optional bend cone).
            IkPoseWorkspace.writeVec(positions, 0, rootOrigin)
            for (i in 0 until chainSize - 1) {
                IkPoseWorkspace.readVec(positions, i, scratchA)
                IkPoseWorkspace.readVec(positions, i + 1, scratchB)
                val len = IkPoseWorkspace.normalizeDelta(scratchA, scratchB, scratchDir)
                if (len <= SplineIkMath.EPSILON) {
                    IkPoseWorkspace.readVec(origDirs, i, scratchDir)
                }
                if (hasBendLimit && i > 0) {
                    clampSegmentBend(i, cosMaxBend, sinMaxBend)
                }
                val segLen = lengths[i]
                scratchC.set(
                    scratchA.x + scratchDir.x * segLen,
                    scratchA.y + scratchDir.y * segLen,
                    scratchA.z + scratchDir.z * segLen,
                )
                IkPoseWorkspace.writeVec(positions, i + 1, scratchC)
            }
        }
        return iterations
    }

    private fun clampSegmentBend(segmentIndex: Int, cosMaxBend: Float, sinMaxBend: Float) {
        IkPoseWorkspace.readVec(positions, segmentIndex - 1, scratchB)
        IkPoseWorkspace.readVec(positions, segmentIndex, scratchC)
        val prevLen = IkPoseWorkspace.normalizeDelta(scratchB, scratchC, scratchPrevDir)
        if (prevLen <= SplineIkMath.EPSILON) return
        val dot = scratchPrevDir.x * scratchDir.x +
            scratchPrevDir.y * scratchDir.y +
            scratchPrevDir.z * scratchDir.z
        if (dot < cosMaxBend) {
            if (!IkPoseWorkspace.projectPerpendicularUnit(scratchDir, scratchPrevDir, scratchPerp)) {
                SplineIkMath.orthogonalizeUp(DEFAULT_POLE_HINT, scratchPrevDir, scratchPerp)
            }
            scratchDir.set(
                scratchPrevDir.x * cosMaxBend + scratchPerp.x * sinMaxBend,
                scratchPrevDir.y * cosMaxBend + scratchPerp.y * sinMaxBend,
                scratchPrevDir.z * cosMaxBend + scratchPerp.z * sinMaxBend,
            )
        }
    }

    private fun applyPoleProjection(targetPosition: Vec3f, poleTarget: Vec3f) {
        val chordLen = IkPoseWorkspace.normalizeDelta(rootOrigin, targetPosition, scratchDir)
        if (chordLen <= SplineIkMath.EPSILON) return
        scratchC.set(poleTarget.x - rootOrigin.x, poleTarget.y - rootOrigin.y, poleTarget.z - rootOrigin.z)
        if (!IkPoseWorkspace.projectPerpendicularUnit(scratchC, scratchDir, scratchPerp)) return

        for (i in 1 until chainSize - 1) {
            IkPoseWorkspace.readVec(positions, i, scratchA)
            val dx = scratchA.x - rootOrigin.x
            val dy = scratchA.y - rootOrigin.y
            val dz = scratchA.z - rootOrigin.z
            val along = dx * scratchDir.x + dy * scratchDir.y + dz * scratchDir.z
            val px = dx - scratchDir.x * along
            val py = dy - scratchDir.y * along
            val pz = dz - scratchDir.z * along
            val radius = sqrt(px * px + py * py + pz * pz)
            if (radius > SplineIkMath.EPSILON) {
                scratchB.set(
                    rootOrigin.x + scratchDir.x * along + scratchPerp.x * radius,
                    rootOrigin.y + scratchDir.y * along + scratchPerp.y * radius,
                    rootOrigin.z + scratchDir.z * along + scratchPerp.z * radius,
                )
                IkPoseWorkspace.writeVec(positions, i, scratchB)
            }
        }
    }

    private fun reconstructRotations(pose: AnimationPose, weight: Float) {
        for (i in 0 until chainSize - 1) {
            workspace.readChainWorldPos(i, scratchA)
            workspace.readChainWorldPos(i + 1, scratchB)
            val curLen = IkPoseWorkspace.normalizeDelta(scratchA, scratchB, scratchPrevDir)

            IkPoseWorkspace.readVec(positions, i, scratchA)
            IkPoseWorkspace.readVec(positions, i + 1, scratchB)
            val targetLen = IkPoseWorkspace.normalizeDelta(scratchA, scratchB, scratchDir)

            if (curLen > SplineIkMath.EPSILON && targetLen > SplineIkMath.EPSILON) {
                workspace.readChainWorldRot(i, scratchCurRot)
                SplineIkMath.orthogonalizeUp(DEFAULT_POLE_HINT, scratchPrevDir, scratchFallback)
                SplineIkMath.fromToQuat(scratchPrevDir, scratchDir, scratchFallback, scratchDeltaRot)
                SplineIkMath.multiplyQuatInto(scratchCurRot, scratchDeltaRot, scratchSolvedRot)
                IkPoseWorkspace.normalizeQuatInPlace(scratchSolvedRot)
                workspace.toLocalRotation(i, scratchSolvedRot, scratchLocalRot)
                IkPoseWorkspace.writeQuat(workspace.workingLocalRot, i, scratchLocalRot)
                workspace.propagateChainGlobals(pose, i)
            }
        }
        workspace.commitWorkingRotations(pose, chainSize - 1, weight)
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
        workspace.readChainWorldPos(chainSize - 1, scratchA)
        lastError = IkPoseWorkspace.distanceBetween(scratchA, targetPosition)
    }
}

/**
 * Configuration for [FabrikIkSolver].
 *
 * @property maxIterations Maximum forward/backward passes per solve (`>= 1`).
 * @property tolerance Stop early once the end-effector is within this distance of the target.
 * @property maxBendRadians Maximum allowed bend angle in radians between consecutive segments (`0..PI`; `PI` disables bend clamping).
 */
data class FabrikIkConfig(
    val maxIterations: Int = DEFAULT_MAX_ITERATIONS,
    val tolerance: Float = DEFAULT_TOLERANCE,
    val maxBendRadians: Float = PI.toFloat(),
) {
    init {
        require(maxIterations >= 1) { "FabrikIkConfig maxIterations must be >= 1, got $maxIterations." }
        require(tolerance.isFinite() && tolerance >= 0f) { "FabrikIkConfig tolerance must be >= 0, got $tolerance." }
        require(maxBendRadians.isFinite() && maxBendRadians > 0f && maxBendRadians <= PI.toFloat()) {
            "FabrikIkConfig maxBendRadians must be in (0, PI], got $maxBendRadians."
        }
    }

    /** Default convergence and bend parameters for [FabrikIkSolver]. */
    companion object {
        /** Default maximum FABRIK iterations per solve. */
        const val DEFAULT_MAX_ITERATIONS: Int = 10

        /** Default end-effector convergence tolerance in skeleton units. */
        const val DEFAULT_TOLERANCE: Float = 1e-3f
    }
}

private val DEFAULT_POLE_HINT = Vec3f(0f, 0f, 1f)
private const val VEC_FLOATS = 3
private const val QUAT_FLOATS = 4
private const val COLLINEAR_EPSILON = 1e-4f
private const val COLLINEAR_ARCH_SCALE = 0.35f
private const val COLLINEAR_MIN_BUMP = 1e-3f
private const val BEND_LIMIT_EPSILON = 1e-4f
