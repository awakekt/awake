/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.character

import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.physics.PhysicsWorld
import com.awakekt.awake.scene.controls.movement.MovementControl
import com.awakekt.awake.scene.core.transform.Transform

/**
 * Deterministic safety net that rescues characters trapped inside closed static triangle-mesh
 * colliders (such as late-streaming props that spawn around a moving player).
 *
 * Tracks active movement stalls in flat primitive arrays with zero steady-state allocations. Only
 * after a character actively attempts to move for [stuckSeconds] without leaving [movedMetres] of
 * its anchor does it run [EnclosedMeshProbe.findEscape] to verify backface enclosure and teleport
 * the character onto clear space. Runs identically on offline clients, networked clients, and
 * authoritative servers.
 *
 * @param stuckSeconds Continuous blocked movement duration before running an enclosure probe.
 * @param movedMetres Displacement radius from the anchor that counts as movement progress.
 * @param probeCooldownSeconds Minimum wait between unsuccessful probes on the same entity.
 * @param postEscapeCooldownSeconds Minimum wait after a successful escape before probing again.
 * @param probe Backface probe used to verify enclosure and locate a clear exit.
 * @param groundHeight Optional terrain height lookup `(x, z) -> y?` used to keep escape points
 *   above terrain.
 */
@Suppress("LongParameterList")
class EnclosedMeshEscape(
    private val stuckSeconds: Float = DEFAULT_STUCK_SECONDS,
    movedMetres: Float = DEFAULT_MOVED_METRES,
    private val probeCooldownSeconds: Float = DEFAULT_PROBE_COOLDOWN_SECONDS,
    private val postEscapeCooldownSeconds: Float = DEFAULT_POST_ESCAPE_COOLDOWN_SECONDS,
    private val probe: EnclosedMeshProbe = EnclosedMeshProbe(),
    private val groundHeight: ((Float, Float) -> Float?)? = null,
) {
    init {
        require(stuckSeconds.isFinite() && stuckSeconds > 0f) { "stuckSeconds must be positive: $stuckSeconds" }
        require(movedMetres.isFinite() && movedMetres > 0f) { "movedMetres must be positive: $movedMetres" }
        require(probeCooldownSeconds.isFinite() && probeCooldownSeconds >= 0f) {
            "probeCooldownSeconds must be non-negative: $probeCooldownSeconds"
        }
        require(postEscapeCooldownSeconds.isFinite() && postEscapeCooldownSeconds >= 0f) {
            "postEscapeCooldownSeconds must be non-negative: $postEscapeCooldownSeconds"
        }
    }

    private val movedSq: Float = movedMetres * movedMetres
    private var trackedCount = 0
    private var ids = LongArray(INITIAL_CAPACITY)
    private var anchorX = FloatArray(INITIAL_CAPACITY)
    private var anchorY = FloatArray(INITIAL_CAPACITY)
    private var anchorZ = FloatArray(INITIAL_CAPACITY)
    private var blockedSec = FloatArray(INITIAL_CAPACITY)
    private var cooldownSec = FloatArray(INITIAL_CAPACITY)
    private val escapeTarget = Vec3f()

    /**
     * Advances horizontal stall tracking for an actively moving character identified by [entityId]
     * and teleports it clear if enclosed. Returns `true` if the character was rescued this step.
     *
     * Call [reset] instead when the character is idle, dead, or not trying to move.
     */
    fun step(
        entityId: Long,
        controller: CharacterController,
        transform: Transform,
        physics: PhysicsWorld,
        delta: Float,
    ): Boolean = stepInternal(entityId, controller, transform, physics, delta, includeVertical = false)

    /**
     * Advances 3D stall tracking (counting vertical displacement as progress, suitable for swimming
     * or free flight) and teleports clear if enclosed. Returns `true` if rescued this step.
     */
    fun step3d(
        entityId: Long,
        controller: CharacterController,
        transform: Transform,
        physics: PhysicsWorld,
        delta: Float,
    ): Boolean = stepInternal(entityId, controller, transform, physics, delta, includeVertical = true)

    /** Clears the accumulated stall timer for [entityId] (for example while standing idle). */
    fun reset(entityId: Long) {
        for (i in 0 until trackedCount) {
            if (ids[i] == entityId) {
                blockedSec[i] = 0f
                break
            }
        }
    }

    /** Clears all tracked stall slots across every entity. */
    fun clear() {
        trackedCount = 0
    }

    @Suppress("LongParameterList")
    private fun stepInternal(
        entityId: Long,
        controller: CharacterController,
        transform: Transform,
        physics: PhysicsWorld,
        delta: Float,
        includeVertical: Boolean,
    ): Boolean {
        if (!delta.isFinite() || delta <= 0f) return false
        val at = transform.position
        val slot = slotOf(entityId, at)
        if (cooldownSec[slot] > 0f) cooldownSec[slot] = (cooldownSec[slot] - delta).coerceAtLeast(0f)
        var escaped = false
        if (movedPastAnchor(slot, at, includeVertical)) {
            resetAnchor(slot, at)
        } else {
            blockedSec[slot] += delta
            if (blockedSec[slot] >= stuckSeconds && cooldownSec[slot] <= 0f) {
                blockedSec[slot] = 0f
                cooldownSec[slot] = probeCooldownSeconds
                if (probe.findEscape(physics, controller, at, escapeTarget, groundHeight)) {
                    controller.teleport(transform, escapeTarget)
                    resetAnchor(slot, transform.position)
                    cooldownSec[slot] = postEscapeCooldownSeconds
                    escaped = true
                }
            }
        }
        return escaped
    }

    private fun movedPastAnchor(slot: Int, at: Vec3f, includeY: Boolean): Boolean {
        val dx = at.x - anchorX[slot]
        val dy = if (includeY) at.y - anchorY[slot] else 0f
        val dz = at.z - anchorZ[slot]
        return dx * dx + dy * dy + dz * dz > movedSq
    }

    private fun slotOf(entityId: Long, at: Vec3f): Int {
        for (i in 0 until trackedCount) {
            if (ids[i] == entityId) return i
        }
        if (trackedCount == ids.size) grow()
        val slot = trackedCount++
        ids[slot] = entityId
        resetAnchor(slot, at)
        cooldownSec[slot] = 0f
        return slot
    }

    private fun resetAnchor(slot: Int, at: Vec3f) {
        anchorX[slot] = at.x
        anchorY[slot] = at.y
        anchorZ[slot] = at.z
        blockedSec[slot] = 0f
    }

    private fun grow() {
        val next = ids.size * GROWTH
        ids = ids.copyOf(next)
        anchorX = anchorX.copyOf(next)
        anchorY = anchorY.copyOf(next)
        anchorZ = anchorZ.copyOf(next)
        blockedSec = blockedSec.copyOf(next)
        cooldownSec = cooldownSec.copyOf(next)
    }

    /** Neutral defaults for [EnclosedMeshEscape]. */
    companion object {
        /** Default blocked movement duration before probing for enclosure, in seconds. */
        const val DEFAULT_STUCK_SECONDS: Float = 0.35f

        /** Default anchor displacement radius that resets the stall timer, in world units. */
        const val DEFAULT_MOVED_METRES: Float = 0.25f

        /** Default cooldown between unsuccessful enclosure probes, in seconds. */
        const val DEFAULT_PROBE_COOLDOWN_SECONDS: Float = 0.5f

        /** Default cooldown after a successful escape teleport, in seconds. */
        const val DEFAULT_POST_ESCAPE_COOLDOWN_SECONDS: Float = 0.5f

        /** Default squared horizontal input magnitude treated as active movement intent. */
        const val DEFAULT_MIN_MOVE_INTENT_SQ: Float = 0.01f

        private const val INITIAL_CAPACITY = 8
        private const val GROWTH = 2
    }
}

/** Returns `true` when this [MovementControl] expresses active walk or jump intent. */
fun MovementControl.hasMovementIntent(
    minMoveIntentSq: Float = EnclosedMeshEscape.DEFAULT_MIN_MOVE_INTENT_SQ,
): Boolean = jump || moveX * moveX + moveZ * moveZ > minMoveIntentSq
