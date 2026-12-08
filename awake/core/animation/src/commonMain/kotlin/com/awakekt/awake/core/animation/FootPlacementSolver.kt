/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Zero-allocation bipedal ground-adaptation solver built on [TwoBoneIkSolver].
 *
 * Given ground contact heights and surface normals under the left and right feet (for example from
 * physics raycasts or heightfield sampling), computes the pelvis drop needed so the lower foot stays
 * reachable on slopes and stairs, shifts [hipsBone] smoothly, solves both 3-bone legs analytically,
 * and aligns each foot's orientation to its ground normal. Once constructed, repeated [solve] calls
 * allocate nothing.
 *
 * @property skeleton Skeleton containing the hips and both leg chains.
 * @property hipsBone Zero-based index of the pelvis / hips bone shifted vertically to prevent floating feet.
 * @property leftLegChain 3-bone contiguous chain `[leftUpperLeg, leftLowerLeg, leftFoot]`.
 * @property rightLegChain 3-bone contiguous chain `[rightUpperLeg, rightLowerLeg, rightFoot]`.
 * @property config Pelvis drop caps, smoothing speed, and foot sole clearance.
 */
class FootPlacementSolver(
    val skeleton: Skeleton,
    val hipsBone: Int,
    val leftLegChain: List<Int>,
    val rightLegChain: List<Int>,
    val config: FootPlacementConfig = FootPlacementConfig(),
) {
    /** Smoothed vertical pelvis offset applied in the most recent [solve] (negative = dropped toward ground). */
    var lastPelvisOffsetY: Float = 0f
        private set

    /** Remaining distance error for the left foot after the most recent [solve]. */
    var lastLeftError: Float = 0f
        private set

    /** Remaining distance error for the right foot after the most recent [solve]. */
    var lastRightError: Float = 0f
        private set

    private val leftSolver: TwoBoneIkSolver
    private val rightSolver: TwoBoneIkSolver
    private val workspace: IkPoseWorkspace

    // Reusable per-solve scratch objects.
    private val leftFootPos = Vec3f()
    private val rightFootPos = Vec3f()
    private val leftFootRot = Quat()
    private val rightFootRot = Quat()
    private val targetPos = Vec3f()
    private val normalVec = Vec3f()
    private val fallbackAxis = Vec3f()
    private val slopeDelta = Quat()
    private val targetRot = Quat()

    init {
        require(hipsBone in skeleton.bones.indices) {
            "FootPlacementSolver hipsBone $hipsBone is outside 0 until ${skeleton.bones.size}."
        }
        leftSolver = TwoBoneIkSolver.fromChain(skeleton, leftLegChain)
        rightSolver = TwoBoneIkSolver.fromChain(skeleton, rightLegChain)
        workspace = IkPoseWorkspace(skeleton, intArrayOf(hipsBone, leftLegChain[2], rightLegChain[2]))
    }

    /**
     * Adapts [hipsBone] and both legs in [pose] to [leftTarget] and [rightTarget] in model space.
     *
     * @param pose Target pose to update in place.
     * @param leftTarget Ground contact data under the left foot.
     * @param rightTarget Ground contact data under the right foot.
     * @param leftPole Optional model-space knee bend hint for the left leg.
     * @param rightPole Optional model-space knee bend hint for the right leg.
     * @param deltaSeconds Frame delta time for pelvis offset smoothing (`0f` snaps immediately).
     * @param weight Overall IK blend factor in `0f..1f`.
     */
    @Suppress("LongParameterList")
    fun solve(
        pose: AnimationPose,
        leftTarget: FootTarget,
        rightTarget: FootTarget,
        leftPole: Vec3f? = null,
        rightPole: Vec3f? = null,
        deltaSeconds: Float = 0f,
        weight: Float = 1f,
    ) {
        val clampedWeight = weight.coerceIn(0f, 1f)
        if (clampedWeight <= 0f) return

        workspace.evaluatePose(pose)
        workspace.readChainWorldPos(1, leftFootPos)
        workspace.readChainWorldPos(2, rightFootPos)
        workspace.readChainWorldRot(1, leftFootRot)
        workspace.readChainWorldRot(2, rightFootRot)

        val desiredDrop = computeRequiredPelvisDrop(leftTarget, rightTarget)
        val targetPelvisOffset = -desiredDrop
        lastPelvisOffsetY = smoothOffset(lastPelvisOffsetY, targetPelvisOffset, deltaSeconds)

        // Apply pelvis vertical shift directly on hipsBone translation Y.
        val hipsBase = hipsBone * VEC_FLOATS
        pose.translation[hipsBase + 1] += lastPelvisOffsetY * clampedWeight

        lastLeftError = solveSingleFoot(pose, leftSolver, leftFootPos, leftFootRot, leftTarget, leftPole, clampedWeight)
        lastRightError = solveSingleFoot(pose, rightSolver, rightFootPos, rightFootRot, rightTarget, rightPole, clampedWeight)
    }

    /**
     * Copies the model-space position of left leg bone [index] (`0`=hip, `1`=knee, `2`=foot) into [out].
     *
     * @param index Chain index in `0..2`.
     * @param out Destination vector written in place.
     * @return [out].
     */
    fun leftBoneWorldPosition(index: Int, out: Vec3f = Vec3f()): Vec3f = leftSolver.boneWorldPosition(index, out)

    /**
     * Copies the model-space position of right leg bone [index] (`0`=hip, `1`=knee, `2`=foot) into [out].
     *
     * @param index Chain index in `0..2`.
     * @param out Destination vector written in place.
     * @return [out].
     */
    fun rightBoneWorldPosition(index: Int, out: Vec3f = Vec3f()): Vec3f = rightSolver.boneWorldPosition(index, out)

    private fun computeRequiredPelvisDrop(left: FootTarget, right: FootTarget): Float {
        var drop = 0f
        if (left.hasGroundHit) {
            val delta = leftFootPos.y - (left.groundY + config.footHeightOffset)
            if (delta > drop) drop = delta
        }
        if (right.hasGroundHit) {
            val delta = rightFootPos.y - (right.groundY + config.footHeightOffset)
            if (delta > drop) drop = delta
        }
        return drop.coerceIn(0f, config.maxPelvisDrop)
    }

    private fun smoothOffset(current: Float, target: Float, deltaSeconds: Float): Float {
        if (deltaSeconds <= 0f || config.pelvisSmoothingRate <= 0f) return target
        val alpha = 1f - exp(-config.pelvisSmoothingRate * deltaSeconds)
        return current + (target - current) * alpha
    }

    @Suppress("LongParameterList")
    private fun solveSingleFoot(
        pose: AnimationPose,
        solver: TwoBoneIkSolver,
        baseFootPos: Vec3f,
        baseFootRot: Quat,
        footTarget: FootTarget,
        pole: Vec3f?,
        weight: Float,
    ): Float {
        if (!footTarget.hasGroundHit) return 0f
        val desiredY = (footTarget.groundY + config.footHeightOffset).coerceIn(
            baseFootPos.y - config.maxPelvisDrop,
            baseFootPos.y + config.maxFootLift,
        )
        targetPos.set(baseFootPos.x, desiredY, baseFootPos.z)
        val rotOrNull = if (config.alignFootToNormal) {
            computeSlopeRotation(baseFootRot, footTarget.groundNormal)
        } else {
            null
        }
        solver.solve(pose, targetPos, poleTarget = pole, targetRotation = rotOrNull, weight = weight)
        return solver.lastError
    }

    private fun computeSlopeRotation(baseFootRot: Quat, normal: Vec3f): Quat {
        val len = sqrt(normal.x * normal.x + normal.y * normal.y + normal.z * normal.z)
        if (len <= SplineIkMath.EPSILON) {
            targetRot.set(baseFootRot)
            return targetRot
        }
        normalVec.set(normal.x / len, normal.y / len, normal.z / len)
        SplineIkMath.orthogonalizeUp(DEFAULT_FWD, WORLD_UP, fallbackAxis)
        SplineIkMath.fromToQuat(WORLD_UP, normalVec, fallbackAxis, slopeDelta)
        SplineIkMath.multiplyQuatInto(baseFootRot, slopeDelta, targetRot)
        IkPoseWorkspace.normalizeQuatInPlace(targetRot)
        return targetRot
    }

    /** Convenience constructors wiring directly from a matched [RigProfileMatch]. */
    companion object {
        /**
         * Creates a [FootPlacementSolver] directly from a humanoid [RigProfileMatch], or `null`
         * if hips or either 3-bone leg chain is missing.
         *
         * @param skeleton Target skeleton.
         * @param match Result of [Skeleton.matchProfile]`(RigProfile.Humanoid)` or [Skeleton.detectProfile].
         * @param config Ground-adaptation thresholds.
         * @return Configured [FootPlacementSolver], or `null` when required slots are absent.
         */
        fun fromProfileMatch(
            skeleton: Skeleton,
            match: RigProfileMatch,
            config: FootPlacementConfig = FootPlacementConfig(),
        ): FootPlacementSolver? {
            val hips = match.slotToBone[RigSlot.Hips]
            val left = match.chainOf(RigSlot.LeftUpperLeg, RigSlot.LeftLowerLeg, RigSlot.LeftFoot)
            val right = match.chainOf(RigSlot.RightUpperLeg, RigSlot.RightLowerLeg, RigSlot.RightFoot)
            return if (hips != null && left != null && right != null) {
                FootPlacementSolver(skeleton, hips, left, right, config)
            } else {
                null
            }
        }
    }
}

/**
 * Mutable per-frame ground sample passed into [FootPlacementSolver.solve] (reusable across frames
 * with zero allocation).
 *
 * @property groundY Model-space height of the ground surface directly under the foot.
 * @property groundNormal Unit surface normal at the foot contact point (defaults to `+Y`).
 * @property hasGroundHit Whether a valid ground surface was detected under this foot.
 */
data class FootTarget(
    var groundY: Float = 0f,
    val groundNormal: Vec3f = Vec3f(0f, 1f, 0f),
    var hasGroundHit: Boolean = true,
)

/**
 * Thresholds governing [FootPlacementSolver].
 *
 * @property maxPelvisDrop Maximum downward shift of the hips in skeleton units to keep lower feet grounded.
 * @property maxFootLift Maximum upward lift of a foot above its animated height (for stairs/curbs).
 * @property footHeightOffset Vertical clearance from the ground surface to the ankle joint.
 * @property pelvisSmoothingRate Exponential smoothing rate (1/s) for pelvis drop (`0f` = instant).
 * @property alignFootToNormal Whether to tilt each foot's orientation to match [FootTarget.groundNormal].
 */
data class FootPlacementConfig(
    val maxPelvisDrop: Float = DEFAULT_MAX_PELVIS_DROP,
    val maxFootLift: Float = DEFAULT_MAX_FOOT_LIFT,
    val footHeightOffset: Float = 0f,
    val pelvisSmoothingRate: Float = DEFAULT_PELVIS_SMOOTHING,
    val alignFootToNormal: Boolean = true,
) {
    init {
        require(maxPelvisDrop.isFinite() && maxPelvisDrop >= 0f) { "maxPelvisDrop must be >= 0, got $maxPelvisDrop." }
        require(maxFootLift.isFinite() && maxFootLift >= 0f) { "maxFootLift must be >= 0, got $maxFootLift." }
        require(footHeightOffset.isFinite()) { "footHeightOffset must be finite." }
        require(pelvisSmoothingRate.isFinite() && pelvisSmoothingRate >= 0f) { "pelvisSmoothingRate must be >= 0." }
    }

    /** Default ground-adaptation parameters for bipedal characters. */
    companion object {
        /** Default maximum downward pelvis drop (0.45 m). */
        const val DEFAULT_MAX_PELVIS_DROP: Float = 0.45f

        /** Default maximum upward foot lift (0.50 m). */
        const val DEFAULT_MAX_FOOT_LIFT: Float = 0.50f

        /** Default exponential pelvis smoothing speed (14 / s). */
        const val DEFAULT_PELVIS_SMOOTHING: Float = 14f
    }
}

private val WORLD_UP = Vec3f(0f, 1f, 0f)
private val DEFAULT_FWD = Vec3f(0f, 0f, 1f)
private const val VEC_FLOATS = 3
