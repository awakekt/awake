/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.rendering.animation

import com.awakekt.awake.core.animation.AnimationPose
import com.awakekt.awake.core.animation.CcdIkSolver
import com.awakekt.awake.core.animation.FabrikIkSolver
import com.awakekt.awake.core.animation.FootPlacementSolver
import com.awakekt.awake.core.animation.FootTarget
import com.awakekt.awake.core.animation.LookAtIkSolver
import com.awakekt.awake.core.animation.Skeleton
import com.awakekt.awake.core.animation.Skin
import com.awakekt.awake.core.animation.SplineIkSolver
import com.awakekt.awake.core.animation.TwoBoneIkSolver
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f

/**
 * ECS component attaching an ordered stack of inverse kinematics solvers to a skinned entity.
 *
 * Evaluated by [IkSystem] after [AnimationSystem] so gameplay systems can update target vectors
 * in place each frame without heap allocations. Works both layered on top of an [Animator]
 * (copies [com.awakekt.awake.core.animation.AnimationPlayer.latestPose] into [workingPose] so
 * paused clips never accumulate drift) and standalone without an [Animator] (seeds from bind pose).
 *
 * @property skeleton Skeleton whose joints are solved by [tasks].
 * @property skin Skin binding used to write the final [SkinnedPose.jointPalette] after IK completes.
 * @property tasks Ordered list of IK solve tasks executed sequentially on [workingPose].
 * @property enabled Master switch disabling all IK evaluation for this entity when `false`.
 */
class IkRig(
    val skeleton: Skeleton,
    val skin: Skin,
    val tasks: MutableList<IkTask> = mutableListOf(),
    var enabled: Boolean = true,
) {
    /** Reusable pose buffer mutated by [IkSystem] so per-frame IK allocates nothing. */
    val workingPose: AnimationPose = AnimationPose(skeleton)
}

/**
 * One reusable IK pass executed by [IkSystem] over an entity's [IkRig.workingPose].
 *
 * Targets are mutable properties updated in place by gameplay systems (such as raycast ground
 * probes, aim controllers, or spline handle drivers) to maintain zero per-frame allocations.
 */
sealed interface IkTask {
    /** Whether this pass runs on the current frame. */
    var enabled: Boolean

    /** Blend factor in `0f..1f` between the incoming pose and this solver's output. */
    var weight: Float

    /**
     * Analytic 3-bone limb pass backed by [TwoBoneIkSolver].
     *
     * @property solver Pre-constructed two-bone solver.
     * @property targetPosition Mutable model-space end-effector target.
     * @property poleTarget Optional model-space knee/elbow bend hint.
     * @property targetRotation Optional model-space end-effector orientation.
     * @property softLimit Reach cap fraction preventing full-extension snap.
     * @property weight Blend weight in `0f..1f`.
     * @property enabled Whether this task executes on the current frame.
     */
    @Suppress("LongParameterList")
    class TwoBone(
        val solver: TwoBoneIkSolver,
        val targetPosition: Vec3f = Vec3f(),
        var poleTarget: Vec3f? = null,
        var targetRotation: Quat? = null,
        var softLimit: Float = TwoBoneIkSolver.DEFAULT_SOFT_LIMIT,
        override var weight: Float = 1f,
        override var enabled: Boolean = true,
    ) : IkTask

    /**
     * Multi-joint FABRIK reach pass backed by [FabrikIkSolver].
     *
     * @property solver Pre-constructed FABRIK solver.
     * @property targetPosition Mutable model-space end-effector target.
     * @property poleTarget Optional model-space pole bias.
     * @property weight Blend weight in `0f..1f`.
     * @property enabled Whether this task executes on the current frame.
     */
    class Fabrik(
        val solver: FabrikIkSolver,
        val targetPosition: Vec3f = Vec3f(),
        var poleTarget: Vec3f? = null,
        override var weight: Float = 1f,
        override var enabled: Boolean = true,
    ) : IkTask

    /**
     * Constrained cyclic coordinate descent pass backed by [CcdIkSolver].
     *
     * @property solver Pre-constructed CCD solver.
     * @property targetPosition Mutable model-space end-effector target.
     * @property weight Blend weight in `0f..1f`.
     * @property enabled Whether this task executes on the current frame.
     */
    class Ccd(
        val solver: CcdIkSolver,
        val targetPosition: Vec3f = Vec3f(),
        override var weight: Float = 1f,
        override var enabled: Boolean = true,
    ) : IkTask

    /**
     * Multi-bone weighted look-at / aim pass backed by [LookAtIkSolver].
     *
     * @property solver Pre-constructed look-at solver.
     * @property targetPosition Mutable model-space point to aim toward.
     * @property weight Blend weight in `0f..1f`.
     * @property enabled Whether this task executes on the current frame.
     */
    class LookAt(
        val solver: LookAtIkSolver,
        val targetPosition: Vec3f = Vec3f(),
        override var weight: Float = 1f,
        override var enabled: Boolean = true,
    ) : IkTask

    /**
     * Bipedal ground-adaptation pass backed by [FootPlacementSolver].
     *
     * @property solver Pre-constructed foot-placement solver.
     * @property leftTarget Mutable ground probe result for the left foot.
     * @property rightTarget Mutable ground probe result for the right foot.
     * @property leftPole Optional model-space left knee bend hint.
     * @property rightPole Optional model-space right knee bend hint.
     * @property weight Blend weight in `0f..1f`.
     * @property enabled Whether this task executes on the current frame.
     */
    @Suppress("LongParameterList")
    class FootPlacement(
        val solver: FootPlacementSolver,
        val leftTarget: FootTarget = FootTarget(),
        val rightTarget: FootTarget = FootTarget(),
        var leftPole: Vec3f? = null,
        var rightPole: Vec3f? = null,
        override var weight: Float = 1f,
        override var enabled: Boolean = true,
    ) : IkTask

    /**
     * Spline or Ribbon IK pass backed by [SplineIkSolver].
     *
     * @property solver Pre-constructed spline/ribbon solver.
     * @property controlPoints Mutable list of model-space spline control points.
     * @property rootUp Reference up vector seeding parallel transport.
     * @property startTwistRadians Root axial roll when [controlTwists] is `null`.
     * @property endTwistRadians Tip axial roll when [controlTwists] is `null`.
     * @property controlTwists Optional per-control-point twist angles (invokes `solveRibbon`).
     * @property weight Blend weight in `0f..1f`.
     * @property enabled Whether this task executes on the current frame.
     */
    @Suppress("LongParameterList")
    class Spline(
        val solver: SplineIkSolver,
        val controlPoints: List<Vec3f>,
        val rootUp: Vec3f = Vec3f(0f, 0f, 1f),
        var startTwistRadians: Float = 0f,
        var endTwistRadians: Float = 0f,
        var controlTwists: FloatArray? = null,
        override var weight: Float = 1f,
        override var enabled: Boolean = true,
    ) : IkTask
}
