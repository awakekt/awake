/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Vec3f
import kotlin.math.PI
import kotlin.math.sqrt

/**
 * Angular joint limit applied by inverse kinematics solvers (such as [CcdIkSolver]) relative to a
 * bone's authored bind-pose orientation.
 */
sealed interface IkJointConstraint {
    /** Unconstrained spherical ball joint. */
    data object None : IkJointConstraint

    /**
     * Conical swing limit keeping a bone's rotation within [maxAngleRadians] of its authored bind
     * orientation in every direction.
     *
     * @property maxAngleRadians Maximum allowed rotation angle in radians (`0f..PI`).
     */
    data class Cone(
        val maxAngleRadians: Float,
    ) : IkJointConstraint {
        init {
            require(maxAngleRadians.isFinite() && maxAngleRadians in 0f..PI.toFloat()) {
                "Cone maxAngleRadians must be in 0..PI, got $maxAngleRadians."
            }
        }
    }

    /**
     * Single-axis revolute hinge restricting rotation strictly around [axis] (expressed in the
     * bone's bind-pose local frame) between [minAngleRadians] and [maxAngleRadians].
     *
     * @property axis Non-zero hinge rotation axis in the bone's bind local space.
     * @property minAngleRadians Minimum signed angle in radians (`-PI..PI`, `<= maxAngleRadians`).
     * @property maxAngleRadians Maximum signed angle in radians (`-PI..PI`, `>= minAngleRadians`).
     */
    data class Hinge(
        val axis: Vec3f,
        val minAngleRadians: Float,
        val maxAngleRadians: Float,
    ) : IkJointConstraint {
        internal val unitAxisX: Float
        internal val unitAxisY: Float
        internal val unitAxisZ: Float

        init {
            val len = sqrt(axis.x * axis.x + axis.y * axis.y + axis.z * axis.z)
            require(len.isFinite() && len > AXIS_EPSILON) {
                "Hinge axis must be finite and non-zero, got (${axis.x}, ${axis.y}, ${axis.z})."
            }
            require(minAngleRadians.isFinite() && maxAngleRadians.isFinite()) {
                "Hinge angles must be finite, got $minAngleRadians..$maxAngleRadians."
            }
            require(minAngleRadians <= maxAngleRadians) {
                "Hinge minAngleRadians ($minAngleRadians) must be <= maxAngleRadians ($maxAngleRadians)."
            }
            require(minAngleRadians >= -PI.toFloat() && maxAngleRadians <= PI.toFloat()) {
                "Hinge angles must lie within -PI..PI, got $minAngleRadians..$maxAngleRadians."
            }
            unitAxisX = axis.x / len
            unitAxisY = axis.y / len
            unitAxisZ = axis.z / len
        }
    }
}

private const val AXIS_EPSILON = 1e-6f
