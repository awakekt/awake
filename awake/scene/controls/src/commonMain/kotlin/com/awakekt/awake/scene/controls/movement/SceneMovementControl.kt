/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.controls.movement

import com.awakekt.awake.core.schema.PropertyRange
import com.awakekt.awake.scene.binding.SceneBinding
import com.awakekt.awake.scene.document.SceneComponent
import com.awakekt.awake.scene.document.SceneValidationIssue
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Marks the entity the player moves. [speed] and [runSpeed] (while running) are in units per second;
 * a null [speed] uses the system's, a null [runSpeed] keeps [speed]. A player follows the scene's
 * `move`, `jump` and `run` input actions, which `input_actions` binds. [turnSpeed] is how many radians
 * per second it turns to face where it moves; 0 leaves its facing alone. [driver] is what sets the
 * intent: the local player (the default), or code such as AI or a network, in world space. A zero
 * speed keeps the actor stationary while retaining its movement controller.
 *
 * @property speed Standard movement speed in units per second, or `null` to use the system default.
 * @property runSpeed Accelerated run speed in units per second, or `null` to keep [speed].
 * @property turnSpeed Angular rotation rate in radians per second when turning toward movement direction.
 * @property driver What sets the intent: [MovementDriver.Player] or [MovementDriver.Agent].
 */
@Serializable
@SerialName("movement_control")
@SceneBinding(MovementControl::class)
data class SceneMovementControl(
    @PropertyRange(min = 0.0) val speed: Float? = null,
    @PropertyRange(min = 0.0) val runSpeed: Float? = null,
    @PropertyRange(min = 0.0) val turnSpeed: Float = 0f,
    val driver: MovementDriver = MovementDriver.Player,
) : SceneComponent {
    override fun validate(path: String): List<SceneValidationIssue> = buildList {
        if (speed != null && speed < 0f) {
            add(SceneValidationIssue(path, "movement_control.speed must not be negative"))
        }
        if (runSpeed != null && runSpeed < 0f) {
            add(SceneValidationIssue(path, "movement_control.runSpeed must not be negative"))
        }
        if (turnSpeed < 0f) add(SceneValidationIssue(path, "movement_control.turnSpeed must not be negative"))
    }
}
