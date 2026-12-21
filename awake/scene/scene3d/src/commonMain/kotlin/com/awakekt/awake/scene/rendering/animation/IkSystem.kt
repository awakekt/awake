/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.rendering.animation

import com.awakekt.awake.ecs.System
import com.awakekt.awake.ecs.World
import com.awakekt.awake.ecs.componentType
import com.awakekt.awake.ecs.family
import com.awakekt.awake.ecs.get

/**
 * Evaluates every enabled [IkRig] after [AnimationSystem] and before rendering reads [SkinnedPose].
 *
 * For each entity carrying both [IkRig] and [SkinnedPose]:
 * 1. Seeds [IkRig.workingPose] from [Animator]'s latest evaluated pose when present, or bind pose
 *    for standalone procedural IK rigs.
 * 2. Runs each enabled [IkTask] sequentially in place with zero heap allocation.
 * 3. Rewrites [SkinnedPose.jointPalette] in place when the existing palette array fits.
 */
class IkSystem : System {
    override fun update(world: World, delta: Float) {
        world.family(IK_RIG, SKINNED_POSE).forEach { entity, rig, skinnedPose ->
            if (!rig.enabled || rig.tasks.isEmpty() || skinnedPose.isCulledOut) return@forEach

            val animator = world.get(entity, ANIMATOR)
            if (animator != null) {
                rig.workingPose.copyFrom(animator.player.latestPose)
            } else {
                rig.workingPose.resetToBindPose()
            }

            val tasks = rig.tasks
            for (i in tasks.indices) {
                executeTask(rig, tasks[i], delta)
            }

            val neededFloats = rig.skin.joints.size * MATRIX_FLOATS
            val existing = skinnedPose.jointPalette
            val mode = skinnedPose.skinningMode
            skinnedPose.jointPalette = if (existing.size >= neededFloats) {
                rig.workingPose.jointPalette(rig.skin, existing, mode)
            } else {
                rig.workingPose.jointPalette(rig.skin, mode)
            }
            skinnedPose.markPoseDirty()
        }
    }

    private fun executeTask(rig: IkRig, task: IkTask, delta: Float) {
        if (!task.enabled || task.weight <= 0f) return
        val pose = rig.workingPose
        when (task) {
            is IkTask.TwoBone -> task.solver.solve(
                pose = pose,
                targetPosition = task.targetPosition,
                poleTarget = task.poleTarget,
                targetRotation = task.targetRotation,
                weight = task.weight,
                softLimit = task.softLimit,
            )
            is IkTask.Fabrik -> task.solver.solve(
                pose = pose,
                targetPosition = task.targetPosition,
                poleTarget = task.poleTarget,
                weight = task.weight,
            )
            is IkTask.Ccd -> task.solver.solve(
                pose = pose,
                targetPosition = task.targetPosition,
                weight = task.weight,
            )
            is IkTask.LookAt -> task.solver.solve(
                pose = pose,
                targetPosition = task.targetPosition,
                weight = task.weight,
            )
            is IkTask.FootPlacement -> task.solver.solve(
                pose = pose,
                leftTarget = task.leftTarget,
                rightTarget = task.rightTarget,
                leftPole = task.leftPole,
                rightPole = task.rightPole,
                deltaSeconds = delta,
                weight = task.weight,
            )
            is IkTask.Spline -> {
                val twists = task.controlTwists
                if (twists != null) {
                    task.solver.solveRibbon(pose, task.controlPoints, twists, task.rootUp, task.weight)
                } else {
                    task.solver.solve(
                        pose,
                        task.controlPoints,
                        task.rootUp,
                        task.startTwistRadians,
                        task.endTwistRadians,
                        task.weight,
                    )
                }
            }
        }
    }

    private companion object {
        val IK_RIG = componentType<IkRig>()
        val SKINNED_POSE = componentType<SkinnedPose>()
        val ANIMATOR = componentType<Animator>()
    }
}

private const val MATRIX_FLOATS = 16
