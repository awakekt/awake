/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.character

import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.physics.PhysicsWorld
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Pure, zero-allocation shore-exit detection and riverbank/dock climb assist for [SwimMotion].
 *
 * Keeps a swimmer smoothly in [CharacterMotionMode.Free] while gliding up a rising riverbank,
 * beach, or low dock/pier lip, and reports [shouldExitWater] once walkable ground directly beneath
 * the swimmer (heightfield terrain or static bridge/pier geometry) is shallower than the active
 * exit depth. Vertical masonry walls and sheer cliffs rising above the climb allowance are
 * rejected so solid boundaries stay impassable.
 */
object SwimShore {
    /** Small upward lift applied when transitioning from swimming back onto dry ground. */
    const val EXIT_LIFT_EPSILON: Float = 0.04f

    /**
     * Returns `true` when the swimmer should leave water and return to grounded movement: either
     * [surfaceY] is `Float.NaN` (outside any water volume) or walkable ground beneath [position]
     * is shallower than [profile]'s `exitDepth` while [feetY] is near that floor.
     */
    fun shouldExitWater(
        surfaceY: Float,
        feetY: Float,
        position: Vec3f,
        controller: CharacterController,
        groundHeight: ((x: Float, z: Float) -> Float?)? = null,
        profile: SwimProfile = SwimProfile.Default,
    ): Boolean {
        if (surfaceY.isNaN()) return true
        val floorHere = groundHeightOrNaN(controller, position.x, position.z, groundHeight)
        return !floorHere.isNaN() &&
            (surfaceY - floorHere) < profile.exitDepth &&
            feetY <= floorHere + SHORE_FLOOR_TOLERANCE
    }

    /**
     * Computes the maximum allowed capsule-center Y for [CharacterController.freeMaxY] and boosts
     * [state]'s upward velocity (`vy`) when swimming into a climbable shore bank or low dock lip.
     *
     * Pass a reusable scratch [rayOrigin] to keep per-step physics probes allocation-free.
     */
    fun applyClimbAssist(
        controller: CharacterController,
        position: Vec3f,
        state: SwimState,
        feetOffset: Float,
        surfaceY: Float,
        physics: PhysicsWorld? = null,
        rayOrigin: Vec3f = Vec3f(),
        groundHeight: ((x: Float, z: Float) -> Float?)? = null,
        profile: SwimProfile = SwimProfile.Default,
    ): Float {
        val feetY = position.y - feetOffset
        var maxY = SwimMotion.maxCenterY(surfaceY, feetOffset, state.isAscending, profile)
        val speedSq = state.vx * state.vx + state.vz * state.vz
        val climbFloor = if (!state.isDiveActive && speedSq >= SHORE_MIN_SPEED * SHORE_MIN_SPEED) {
            probeClimbFloor(controller, position, state, surfaceY, speedSq, physics, rayOrigin, groundHeight, profile)
        } else {
            Float.NaN
        }
        if (!climbFloor.isNaN() && surfaceY - climbFloor < profile.enterDepth) {
            val targetFeet = minOf(climbFloor + SHORE_STEP_LIFT, surfaceY + SHORE_MAX_CLIMB_ABOVE_WATER)
            val safeMaxFeet = maxOf(
                targetFeet + SHORE_CLIMB_HEADROOM,
                surfaceY - profile.exitDepth + SHORE_CLIMB_HEADROOM,
            )
            maxY = max(maxY, safeMaxFeet + feetOffset)
            val climbVy = ((targetFeet - feetY) * SHORE_CLIMB_GAIN).coerceIn(0f, SHORE_CLIMB_MAX_VY)
            if (climbVy > state.vy) state.vy = climbVy
        }
        return maxY
    }

    /**
     * Returns the higher of the optional [groundHeight] sample at `([x], [z])` and
     * [CharacterController.groundHeightBelow], or `Float.NaN` if neither detects ground.
     */
    fun groundHeightOrNaN(
        controller: CharacterController,
        x: Float,
        z: Float,
        groundHeight: ((x: Float, z: Float) -> Float?)? = null,
    ): Float {
        val terrainY = groundHeight?.invoke(x, z) ?: Float.NaN
        val colliderY = controller.groundHeightBelow(SHORE_PROBE_DISTANCE) ?: Float.NaN
        return highestOf(terrainY, colliderY)
    }
}

private const val SHORE_PROBE_DISTANCE = 1.6f
private const val SHORE_FLOOR_TOLERANCE = 0.65f
private const val SHORE_MIN_SPEED = 0.20f
private const val SHORE_NEAR_LOOKAHEAD = 0.35f
private const val SHORE_MID_LOOKAHEAD = 0.65f
private const val SHORE_CLIMB_HEADROOM = 0.12f
private const val SHORE_STEP_LIFT = 0.08f
private const val SHORE_CLIMB_GAIN = 6.5f
private const val SHORE_CLIMB_MAX_VY = 3.6f
private const val SHORE_MAX_CLIMB_ABOVE_WATER = 0.55f
private const val SHORE_WALL_CHECK_HEIGHT = 0.80f
private const val SHORE_WALL_INSIDE_EPSILON = 0.05f
private const val SHORE_MAX_CLIMB_SLOPE = 3.0f
private val DOWN = Vec3f(0f, -1f, 0f)

@Suppress("LongParameterList")
private fun probeClimbFloor(
    controller: CharacterController,
    position: Vec3f,
    state: SwimState,
    surfaceY: Float,
    speedSq: Float,
    physics: PhysicsWorld?,
    rayOrigin: Vec3f,
    groundHeight: ((x: Float, z: Float) -> Float?)?,
    profile: SwimProfile,
): Float {
    val inv = 1f / sqrt(speedSq)
    val dx = state.vx * inv
    val dz = state.vz * inv
    val px = position.x
    val pz = position.z
    val floorHere = SwimShore.groundHeightOrNaN(controller, px, pz, groundHeight)
    val near = probeAheadSurface(
        controller,
        px + dx * SHORE_NEAR_LOOKAHEAD,
        pz + dz * SHORE_NEAR_LOOKAHEAD,
        floorHere,
        SHORE_NEAR_LOOKAHEAD,
        surfaceY,
        state.underwater,
        profile.enterDepth,
        physics,
        rayOrigin,
        groundHeight,
    )
    val mid = probeAheadSurface(
        controller,
        px + dx * SHORE_MID_LOOKAHEAD,
        pz + dz * SHORE_MID_LOOKAHEAD,
        floorHere,
        SHORE_MID_LOOKAHEAD,
        surfaceY,
        state.underwater,
        profile.enterDepth,
        physics,
        rayOrigin,
        groundHeight,
    )
    return highestOf(highestOf(floorHere, near), mid)
}

@Suppress("LongParameterList")
private fun probeAheadSurface(
    controller: CharacterController,
    x: Float,
    z: Float,
    floorHere: Float,
    distance: Float,
    surfaceY: Float,
    underwater: Boolean,
    enterDepth: Float,
    physics: PhysicsWorld?,
    rayOrigin: Vec3f,
    groundHeight: ((x: Float, z: Float) -> Float?)?,
): Float {
    val sampledTerrain = groundHeight?.invoke(x, z)
    val terrainY = if (sampledTerrain != null && isClimbableTerrain(sampledTerrain, floorHere, distance, surfaceY)) {
        sampledTerrain
    } else {
        Float.NaN
    }
    val terrainDeep = terrainY.isNaN() || surfaceY - terrainY >= enterDepth
    val staticY = if (physics != null && !underwater && terrainDeep) {
        probeStaticLedge(physics, controller, x, z, surfaceY, enterDepth, rayOrigin)
    } else {
        Float.NaN
    }
    return highestOf(terrainY, staticY)
}

private fun isClimbableTerrain(height: Float, floorHere: Float, distance: Float, surfaceY: Float): Boolean {
    if (floorHere.isNaN()) return height <= surfaceY + SHORE_MAX_CLIMB_ABOVE_WATER
    return (height - floorHere) <= distance * SHORE_MAX_CLIMB_SLOPE
}

@Suppress("LongParameterList")
private fun probeStaticLedge(
    physics: PhysicsWorld,
    controller: CharacterController,
    x: Float,
    z: Float,
    surfaceY: Float,
    enterDepth: Float,
    rayOrigin: Vec3f,
): Float {
    val topY = surfaceY + SHORE_WALL_CHECK_HEIGHT
    val castDist = SHORE_WALL_CHECK_HEIGHT + enterDepth
    rayOrigin.set(x, topY, z)
    val hit = physics.raycast(rayOrigin, DOWN, castDist, ignore = controller.body)
    val valid = hit != null &&
        hit.distance > SHORE_WALL_INSIDE_EPSILON &&
        hit.point.y <= surfaceY + SHORE_MAX_CLIMB_ABOVE_WATER
    return if (valid) hit.point.y else Float.NaN
}

private fun highestOf(a: Float, b: Float): Float = when {
    a.isNaN() -> b
    b.isNaN() -> a
    else -> max(a, b)
}
