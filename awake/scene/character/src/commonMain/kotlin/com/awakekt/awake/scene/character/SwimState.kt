/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.character

/**
 * Mutable, zero-allocation swimming state stepped by [SwimMotion] and [SwimShore].
 *
 * Attach this component to a swimming entity (or hold it inside a higher-level controller) while
 * its [CharacterController] runs in [CharacterMotionMode.Free]. Local players drive [moveX],
 * [moveForward], and the camera basis ([forwardX], [forwardZ], [rightX], [rightZ], [cameraPitch]);
 * authoritative servers, networked prediction replays, and AI swimmers set [worldControlled] to
 * `true` and drive [worldMoveX], [worldMoveZ], and [diveIntent] directly.
 *
 * @property waterY World-space Y coordinate of the active water surface.
 * @property waterDepth Current water depth at the swimmer's feet (`waterY - feetY`) in metres.
 */
class SwimState(
    var waterY: Float = 0f,
    var waterDepth: Float = 0f,
) {
    /** Current locomotion phase ([SwimPhase.Float], [SwimPhase.SurfaceSwim], or [SwimPhase.Underwater]). */
    var phase: SwimPhase = SwimPhase.Float

    /** True when the water surface sits above the swimmer's head. */
    var underwater: Boolean = false

    /** Camera-relative right swim input in `[-1, 1]`. */
    var moveX: Float = 0f

    /** Camera-relative forward swim input in `[-1, 1]`. */
    var moveForward: Float = 0f

    /** World-space X swim direction used when [worldControlled] is `true`. */
    var worldMoveX: Float = 0f

    /** World-space Z swim direction used when [worldControlled] is `true`. */
    var worldMoveZ: Float = 0f

    /**
     * When `true`, [SwimMotion.step] reads [worldMoveX], [worldMoveZ], and [diveIntent] directly
     * instead of projecting [moveX]/[moveForward] through the camera basis.
     */
    var worldControlled: Boolean = false

    /** Explicit downward dive intent carried in [worldControlled] mode. */
    var diveIntent: Boolean = false

    /** Latest camera-projected world X intent populated by [SwimMotion.updateKeyedIntent]. */
    var keyedWorldX: Float = 0f

    /** Latest camera-projected world Z intent populated by [SwimMotion.updateKeyedIntent]. */
    var keyedWorldZ: Float = 0f

    /** Latest ascend intent populated by [SwimMotion.updateKeyedIntent]. */
    var keyedAscend: Boolean = false

    /** Latest dive intent populated by [SwimMotion.updateKeyedIntent]. */
    var keyedDive: Boolean = false

    /** Latest run-mode flag populated by [SwimMotion.updateKeyedIntent]. */
    var keyedRun: Boolean = true

    /** True while a primary ascend/jump control is held. */
    var ascendHeld: Boolean = false

    /** True while a primary dive control is held. */
    var diveHeld: Boolean = false

    /** True while a secondary touch ascend control is held. */
    var touchAscendHeld: Boolean = false

    /** True while a secondary touch dive control is held. */
    var touchDiveHeld: Boolean = false

    /** True for normal/fast swimming; `false` for slow swimming. */
    var runMode: Boolean = true

    /** Remaining duration in seconds of a tap-triggered ascend pulse. */
    var ascendPulseSeconds: Float = 0f

    /** Remaining duration in seconds of a tap-triggered dive pulse. */
    var divePulseSeconds: Float = 0f

    /** Active camera horizontal forward X component (unit vector). */
    var forwardX: Float = 0f

    /** Active camera horizontal forward Z component (unit vector). */
    var forwardZ: Float = -1f

    /** Active camera horizontal right X component (unit vector). */
    var rightX: Float = 1f

    /** Active camera horizontal right Z component (unit vector). */
    var rightZ: Float = 0f

    /** Active camera vertical pitch in radians (negative looks downward into water). */
    var cameraPitch: Float = DEFAULT_CAMERA_PITCH

    /** Current smoothed world-space X velocity in m/s. */
    var vx: Float = 0f

    /** Current smoothed world-space Y velocity in m/s. */
    var vy: Float = 0f

    /** Current smoothed world-space Z velocity in m/s. */
    var vz: Float = 0f

    /** Current smoothed body pitch in radians suitable for [CharacterController.steppedPitch]. */
    var bodyPitch: Float = 0f

    /** Whether any ascend hold or ascend pulse is currently active. */
    val isAscending: Boolean
        get() = ascendHeld || touchAscendHeld || ascendPulseSeconds > 0f

    /** Whether any sustained dive button (primary or touch) is currently held. */
    val isDiveHeld: Boolean
        get() = diveHeld || touchDiveHeld

    /** Whether any dive hold, dive pulse, or explicit [diveIntent] is currently active. */
    val isDiveActive: Boolean
        get() = isDiveHeld || divePulseSeconds > 0f || diveIntent

    /** Clears all directional and vertical swim inputs while keeping velocity and water state. */
    fun clearInput() {
        moveX = 0f
        moveForward = 0f
        worldMoveX = 0f
        worldMoveZ = 0f
        ascendHeld = false
        diveHeld = false
        touchAscendHeld = false
        touchDiveHeld = false
        diveIntent = false
        ascendPulseSeconds = 0f
        divePulseSeconds = 0f
    }

    /** Default camera constants for [SwimState]. */
    companion object {
        /** Default downward-angled camera pitch in radians. */
        const val DEFAULT_CAMERA_PITCH: Float = -0.35f
    }
}
