/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.character

/**
 * Water depth thresholds and swimming speeds for [SwimMotion] and [SwimShore].
 *
 * Depth values are measured in metres from the water surface down to the swimmer's feet. Keeping
 * [exitDepth] strictly below [enterDepth] and [headExitDepth] strictly below [headSubmergeDepth]
 * prevents jitter across shore and waterline boundaries.
 *
 * @property enterDepth Minimum water depth required to transition from wading into swimming.
 * @property exitDepth Depth below which a swimmer exits water back to grounded walking.
 * @property headSubmergeDepth Depth at which the swimmer's head becomes submerged underwater.
 * @property headExitDepth Depth below which a submerged swimmer's head clears the surface again.
 * @property floatFeetDepth Equilibrium feet depth while floating or treading upright at rest.
 * @property surfaceSwimFeetDepth Equilibrium feet depth while swimming horizontally at the surface.
 * @property swimSpeed Horizontal speed in m/s when swimming at the surface in run mode.
 * @property slowSwimSpeed Horizontal speed in m/s when swimming in slow/walk mode.
 * @property underwaterSwimSpeed Horizontal speed in m/s when swimming underwater in run mode.
 * @property ascendSpeed Upward vertical speed in m/s when ascending from underwater.
 * @property diveHoldSpeed Downward vertical speed in m/s (<= 0) while holding a dive control.
 * @property divePulseSpeed Downward vertical speed in m/s (<= 0) during a brief tap-triggered dive pulse.
 * @property surfaceHopSpeed Upward vertical speed in m/s when pressing ascend near the water surface.
 */
data class SwimProfile(
    val enterDepth: Float = DEFAULT_ENTER_DEPTH,
    val exitDepth: Float = DEFAULT_EXIT_DEPTH,
    val headSubmergeDepth: Float = DEFAULT_HEAD_SUBMERGE_DEPTH,
    val headExitDepth: Float = DEFAULT_HEAD_EXIT_DEPTH,
    val floatFeetDepth: Float = DEFAULT_FLOAT_FEET_DEPTH,
    val surfaceSwimFeetDepth: Float = DEFAULT_SURFACE_SWIM_FEET_DEPTH,
    val swimSpeed: Float = DEFAULT_SWIM_SPEED,
    val slowSwimSpeed: Float = DEFAULT_SLOW_SWIM_SPEED,
    val underwaterSwimSpeed: Float = DEFAULT_UNDERWATER_SWIM_SPEED,
    val ascendSpeed: Float = DEFAULT_ASCEND_SPEED,
    val diveHoldSpeed: Float = DEFAULT_DIVE_HOLD_SPEED,
    val divePulseSpeed: Float = DEFAULT_DIVE_PULSE_SPEED,
    val surfaceHopSpeed: Float = DEFAULT_SURFACE_HOP_SPEED,
) {
    init {
        require(enterDepth > 0f) { "enterDepth must be > 0, was $enterDepth" }
        require(exitDepth in 0f..enterDepth) { "exitDepth must be in 0..$enterDepth, was $exitDepth" }
        require(headExitDepth <= headSubmergeDepth) {
            "headExitDepth ($headExitDepth) must be <= headSubmergeDepth ($headSubmergeDepth)"
        }
        require(swimSpeed >= 0f && slowSwimSpeed >= 0f && underwaterSwimSpeed >= 0f) {
            "horizontal swim speeds must be >= 0"
        }
        require(ascendSpeed >= 0f && surfaceHopSpeed >= 0f) {
            "ascend speeds must be >= 0"
        }
        require(diveHoldSpeed <= 0f && divePulseSpeed <= 0f) {
            "dive speeds must be <= 0"
        }
    }

    /** Default humanoid swimming constants and singleton profile. */
    companion object {
        /** Default chest-deep water entry threshold in metres. */
        const val DEFAULT_ENTER_DEPTH: Float = 1.18f

        /** Default shore-exit water depth threshold in metres. */
        const val DEFAULT_EXIT_DEPTH: Float = 1.02f

        /** Default depth at which the swimmer's head submerges in metres. */
        const val DEFAULT_HEAD_SUBMERGE_DEPTH: Float = 1.48f

        /** Default depth below which the swimmer's head clears the surface in metres. */
        const val DEFAULT_HEAD_EXIT_DEPTH: Float = 1.34f

        /** Default resting float feet depth (waterline near collarbone) in metres. */
        const val DEFAULT_FLOAT_FEET_DEPTH: Float = 1.22f

        /** Default surface swimming feet depth (torso submerged, head clear) in metres. */
        const val DEFAULT_SURFACE_SWIM_FEET_DEPTH: Float = 1.10f

        /** Default surface horizontal swim speed in m/s. */
        const val DEFAULT_SWIM_SPEED: Float = 3.4f

        /** Default slow-mode horizontal swim speed in m/s. */
        const val DEFAULT_SLOW_SWIM_SPEED: Float = 1.9f

        /** Default underwater horizontal swim speed in m/s. */
        const val DEFAULT_UNDERWATER_SWIM_SPEED: Float = 3.8f

        /** Default underwater ascent speed in m/s. */
        const val DEFAULT_ASCEND_SPEED: Float = 2.8f

        /** Default sustained dive vertical velocity in m/s. */
        const val DEFAULT_DIVE_HOLD_SPEED: Float = -2.35f

        /** Default tap-pulse dive vertical velocity in m/s. */
        const val DEFAULT_DIVE_PULSE_SPEED: Float = -2.1f

        /** Default surface ascend hop vertical speed in m/s. */
        const val DEFAULT_SURFACE_HOP_SPEED: Float = 2.6f

        /** Reusable default profile matching humanoid proportions. */
        val Default: SwimProfile = SwimProfile()
    }
}
