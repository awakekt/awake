/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.character

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure, zero-allocation 3D water locomotion math paired with [SwimState] and [SwimShore].
 *
 * Supports surface buoyancy floating, horizontal surface swimming, underwater head-submersion
 * hysteresis, camera-pitch-steered diving and climbing, tap pulses, and a deterministic
 * world-space input mode ([SwimState.worldControlled]) so client prediction and authoritative
 * servers simulate identical 3D swimming trajectories.
 */
object SwimMotion {
    /** Camera pitch threshold (radians, negative = looking down) to start diving from the surface. */
    const val DIVE_CAMERA_PITCH: Float = -0.58f

    /** Camera pitch threshold (radians) to continue diving downward while already underwater. */
    const val UNDERWATER_DIVE_PITCH: Float = -0.22f

    /** Camera pitch threshold (radians) to climb upward while swimming forward underwater. */
    const val UNDERWATER_CLIMB_PITCH: Float = 0.08f

    /** Default duration in seconds for a tap-triggered ascend or dive pulse. */
    const val PULSE_DURATION_SECONDS: Float = 0.72f

    /**
     * Converts camera-relative swim inputs and camera pitch on [state] into deterministic
     * world-space keyed intent (`keyedWorldX`, `keyedWorldZ`, `keyedAscend`, `keyedDive`,
     * `keyedRun`) for network transmission or replay recording.
     */
    fun updateKeyedIntent(state: SwimState) {
        val inX = applyDeadzone(state.moveX)
        val inFwd = applyDeadzone(state.moveForward)
        val len = sqrt(inX * inX + inFwd * inFwd)
        val nx = if (len > 1f) inX / len else inX
        val nf = if (len > 1f) inFwd / len else inFwd
        state.keyedWorldX = state.forwardX * nf + state.rightX * nx
        state.keyedWorldZ = state.forwardZ * nf + state.rightZ * nx
        val ascending = state.isAscending
        val diveButton = state.isDiveHeld || state.divePulseSeconds > 0f
        state.keyedAscend = ascending
        state.keyedDive = !ascending && (diveButton || isPitchDive(state, nf))
        state.keyedRun = state.runMode
    }

    /**
     * Advances [state]'s velocity, body pitch, underwater flag, and [SwimPhase] by [delta]
     * seconds. Allocates nothing.
     */
    fun step(
        state: SwimState,
        feetY: Float,
        waterY: Float,
        delta: Float,
        profile: SwimProfile = SwimProfile.Default,
    ) {
        if (delta <= 0f) return
        val depth = prepareSwimStep(state, feetY, waterY, delta, profile)
        val speed = currentSpeed(state, profile)
        val wantVx: Float
        val wantVz: Float
        val movingHorizontal: Boolean
        val normFwd: Float
        if (state.worldControlled) {
            val wx = applyDeadzone(state.worldMoveX)
            val wz = applyDeadzone(state.worldMoveZ)
            val wLen = sqrt(wx * wx + wz * wz)
            val ux = if (wLen > 1f) wx / wLen else wx
            val uz = if (wLen > 1f) wz / wLen else wz
            wantVx = ux * speed
            wantVz = uz * speed
            movingHorizontal = wLen > INPUT_DEADZONE
            normFwd = 0f
        } else {
            val inX = applyDeadzone(state.moveX)
            val inFwd = applyDeadzone(state.moveForward)
            val inputLen = sqrt(inX * inX + inFwd * inFwd)
            val normX = if (inputLen > 1f) inX / inputLen else inX
            normFwd = if (inputLen > 1f) inFwd / inputLen else inFwd
            wantVx = (state.forwardX * normFwd + state.rightX * normX) * speed
            wantVz = (state.forwardZ * normFwd + state.rightZ * normX) * speed
            movingHorizontal = inputLen > INPUT_DEADZONE
        }
        val wantVy = desiredVerticalVelocity(state, depth, normFwd, movingHorizontal, speed, profile)
        smoothAndFinalize(state, wantVx, wantVy, wantVz, depth, delta, profile)
    }

    /**
     * Advances [state] like [step], steering horizontally along an explicit world-space direction
     * `([dirX], [dirZ])` (for point-and-click swimming or path following) while maintaining
     * surface buoyancy. Allocates nothing.
     */
    @Suppress("LongParameterList")
    fun stepWithDirection(
        state: SwimState,
        feetY: Float,
        waterY: Float,
        delta: Float,
        dirX: Float,
        dirZ: Float,
        profile: SwimProfile = SwimProfile.Default,
    ) {
        if (delta <= 0f) return
        val depth = prepareSwimStep(state, feetY, waterY, delta, profile)
        val speed = currentSpeed(state, profile)
        val wantVx = dirX * speed
        val wantVz = dirZ * speed
        val movingHorizontal = dirX * dirX + dirZ * dirZ > INPUT_DEADZONE * INPUT_DEADZONE
        val wantVy = buoyancyVelocity(state, depth, movingHorizontal, profile)
        smoothAndFinalize(state, wantVx, wantVy, wantVz, depth, delta, profile)
    }

    /**
     * Highest capsule-center Y allowed in [CharacterMotionMode.Free] while swimming at [waterY]
     * for a capsule whose feet lie [feetBelow] metres beneath its center.
     */
    fun maxCenterY(
        waterY: Float,
        feetBelow: Float,
        ascending: Boolean,
        profile: SwimProfile = SwimProfile.Default,
    ): Float = waterY - profile.surfaceSwimFeetDepth + feetBelow + if (ascending) ASCEND_MAX_Y_ALLOWANCE else 0f
}

private const val BUOYANCY_SPRING = 4.2f
private const val MAX_BUOYANCY_VY = 1.8f
private const val VELOCITY_SMOOTH_SECONDS = 0.14f
private const val PITCH_SMOOTH_SECONDS = 0.18f
private const val MAX_DIVE_PITCH = -0.44f
private const val MAX_RISE_PITCH = 0.36f
private const val INPUT_DEADZONE = 0.08f
private const val MOVE_ENTER_SPEED = 0.45f
private const val MOVE_EXIT_SPEED = 0.22f
private const val VERTICAL_MOVE_THRESHOLD = 0.55f
private const val DIVE_PHASE_DEPTH_MARGIN = 0.08f
private const val SURFACE_HOP_MARGIN = 0.15f
private const val PITCH_STEER_MIN_FORWARD = 0.2f
private const val MIN_SURFACE_DIVE_VY = -0.8f
private const val PITCH_VY_THRESHOLD = 0.40f
private const val PITCH_SPEED_DENOM_BIAS = 1.5f
private const val ASCEND_MAX_Y_ALLOWANCE = 0.04f

private fun applyDeadzone(value: Float): Float = if (abs(value) > INPUT_DEADZONE) value else 0f

private fun isPitchDive(state: SwimState, normFwd: Float): Boolean =
    normFwd > PITCH_STEER_MIN_FORWARD &&
        state.cameraPitch < if (state.underwater) SwimMotion.UNDERWATER_DIVE_PITCH else SwimMotion.DIVE_CAMERA_PITCH

private fun prepareSwimStep(
    state: SwimState,
    feetY: Float,
    waterY: Float,
    delta: Float,
    profile: SwimProfile,
): Float {
    state.waterY = waterY
    val depth = waterY - feetY
    state.waterDepth = depth
    state.underwater = if (state.underwater) depth >= profile.headExitDepth else depth >= profile.headSubmergeDepth
    if (state.ascendPulseSeconds > 0f) {
        state.ascendPulseSeconds = (state.ascendPulseSeconds - delta).coerceAtLeast(0f)
    }
    if (state.divePulseSeconds > 0f) {
        state.divePulseSeconds = (state.divePulseSeconds - delta).coerceAtLeast(0f)
    }
    return depth
}

private fun currentSpeed(state: SwimState, profile: SwimProfile): Float {
    val base = if (state.underwater) profile.underwaterSwimSpeed else profile.swimSpeed
    return if (state.runMode) base else profile.slowSwimSpeed
}

@Suppress("LongParameterList")
private fun smoothAndFinalize(
    state: SwimState,
    wantVx: Float,
    wantVy: Float,
    wantVz: Float,
    depth: Float,
    delta: Float,
    profile: SwimProfile,
) {
    val velAlpha = 1f - exp(-delta / VELOCITY_SMOOTH_SECONDS)
    state.vx += (wantVx - state.vx) * velAlpha
    state.vy += (wantVy - state.vy) * velAlpha
    state.vz += (wantVz - state.vz) * velAlpha

    val horizSpeed = sqrt(state.vx * state.vx + state.vz * state.vz)
    state.phase = resolvePhase(state, depth, horizSpeed, profile)

    val targetPitch = desiredBodyPitch(state, horizSpeed)
    val pitchAlpha = 1f - exp(-delta / PITCH_SMOOTH_SECONDS)
    state.bodyPitch += (targetPitch - state.bodyPitch) * pitchAlpha
}

private fun resolvePhase(
    state: SwimState,
    depth: Float,
    horizSpeed: Float,
    profile: SwimProfile,
): SwimPhase {
    val diveInput = state.isDiveActive
    val intentionalVertical = state.isAscending || diveInput
    val moveThreshold = if (state.phase == SwimPhase.SurfaceSwim) MOVE_EXIT_SPEED else MOVE_ENTER_SPEED
    val activeMove = horizSpeed > moveThreshold || (intentionalVertical && abs(state.vy) > VERTICAL_MOVE_THRESHOLD)
    val divingDown = diveInput && depth > profile.floatFeetDepth + DIVE_PHASE_DEPTH_MARGIN
    return when {
        state.underwater || divingDown -> SwimPhase.Underwater
        activeMove -> SwimPhase.SurfaceSwim
        else -> SwimPhase.Float
    }
}

@Suppress("LongParameterList")
private fun desiredVerticalVelocity(
    state: SwimState,
    depth: Float,
    normFwd: Float,
    movingHorizontal: Boolean,
    speed: Float,
    profile: SwimProfile,
): Float {
    val ascending = state.isAscending
    val diveHeld = !ascending && (state.isDiveHeld || (state.worldControlled && state.diveIntent))
    val divePulse = !ascending && state.divePulseSeconds > 0f
    return when {
        ascending -> ascendVelocity(depth, profile)
        diveHeld -> profile.diveHoldSpeed
        divePulse -> profile.divePulseSpeed
        !state.worldControlled && normFwd > PITCH_STEER_MIN_FORWARD ->
            pitchVerticalVelocity(state, depth, normFwd, movingHorizontal, speed, profile)
        state.underwater -> 0f
        else -> buoyancyVelocity(state, depth, movingHorizontal, profile)
    }
}

private fun ascendVelocity(depth: Float, profile: SwimProfile): Float =
    if (depth <= profile.surfaceSwimFeetDepth + SURFACE_HOP_MARGIN) {
        profile.surfaceHopSpeed
    } else {
        profile.ascendSpeed
    }

@Suppress("LongParameterList")
private fun pitchVerticalVelocity(
    state: SwimState,
    depth: Float,
    normFwd: Float,
    movingHorizontal: Boolean,
    speed: Float,
    profile: SwimProfile,
): Float {
    val pitch = state.cameraPitch
    return when {
        state.underwater && pitch < SwimMotion.UNDERWATER_DIVE_PITCH ->
            (sin(pitch) * speed * normFwd).coerceIn(-speed, 0f)
        state.underwater && pitch > SwimMotion.UNDERWATER_CLIMB_PITCH ->
            (sin(pitch) * speed * normFwd).coerceIn(0f, profile.ascendSpeed)
        state.underwater -> 0f
        pitch < SwimMotion.DIVE_CAMERA_PITCH ->
            (sin(pitch) * speed * normFwd).coerceIn(-speed, MIN_SURFACE_DIVE_VY)
        else -> buoyancyVelocity(state, depth, movingHorizontal, profile)
    }
}

private fun buoyancyVelocity(
    state: SwimState,
    depth: Float,
    movingHorizontal: Boolean,
    profile: SwimProfile,
): Float {
    val targetDepth = if (movingHorizontal) profile.surfaceSwimFeetDepth else profile.floatFeetDepth
    val targetFeetY = state.waterY - targetDepth
    val currentFeetY = state.waterY - depth
    return ((targetFeetY - currentFeetY) * BUOYANCY_SPRING).coerceIn(-MAX_BUOYANCY_VY, MAX_BUOYANCY_VY)
}

private fun desiredBodyPitch(state: SwimState, horizSpeed: Float): Float {
    val vy = state.vy
    val denom = horizSpeed + PITCH_SPEED_DENOM_BIAS
    return when {
        state.phase == SwimPhase.Float -> 0f
        vy < -PITCH_VY_THRESHOLD && state.underwater -> MAX_DIVE_PITCH * (-vy / denom).coerceIn(0f, 1f)
        vy > PITCH_VY_THRESHOLD && state.underwater -> MAX_RISE_PITCH * (vy / denom).coerceIn(0f, 1f)
        else -> 0f
    }
}
