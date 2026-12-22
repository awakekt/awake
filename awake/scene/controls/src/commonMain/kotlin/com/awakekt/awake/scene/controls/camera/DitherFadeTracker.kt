/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.controls.camera

import com.awakekt.awake.ecs.ComponentTypeId
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.World
import com.awakekt.awake.scene.rendering.mesh.DitherFade
import kotlin.math.abs

/**
 * Zero-allocation ECS tracker that applies [DitherFade] opacity onto mesh entities (such as
 * characters and their attached equipment or mounts fading near the camera) while composing
 * cleanly with external fade writers such as occluder fading.
 *
 * When another system already wrote a lower [DitherFade.opacity] on an entity, this tracker keeps
 * the minimum opacity and restores the external opacity once this tracker stops fading the entity.
 * All structural `world.add` and `world.remove` mutations are buffered until [flush] so active ECS
 * family queries are never mutated mid-iteration.
 */
class DitherFadeTracker {
    private var meshPacked = LongArray(INITIAL_CAPACITY)
    private var meshWritten = FloatArray(INITIAL_CAPACITY)
    private var meshExternal = FloatArray(INITIAL_CAPACITY)
    private var meshSeen = BooleanArray(INITIAL_CAPACITY)

    private var addPacked = LongArray(INITIAL_CAPACITY)
    private var addOpacity = FloatArray(INITIAL_CAPACITY)
    private var addCount = 0

    /** Number of mesh entities currently tracked by this fade pass. */
    var trackedCount: Int = 0
        private set

    /** Marks every currently tracked entity unseen for the upcoming frame pass. */
    fun beginFrame() {
        for (i in 0 until trackedCount) meshSeen[i] = false
        addCount = 0
    }

    /**
     * Records desired [opacity] (`< 1f`) for [mesh], updating an existing [DitherFade] in-place or
     * queueing an addition for [flush] while preserving any lower opacity written externally.
     */
    fun apply(world: World, mesh: Entity, opacity: Float, ditherType: ComponentTypeId) {
        val packed = mesh.packed
        val idx = indexOf(packed)
        val existing = world.get<DitherFade>(mesh, ditherType)
        val external = resolveExternal(idx, existing)
        val finalOpacity = minOf(external, opacity)
        if (existing != null) {
            existing.opacity = finalOpacity
        } else {
            queueAdd(packed, finalOpacity)
        }
        recordTracked(idx, packed, finalOpacity, external)
    }

    /**
     * Commits queued [DitherFade] additions and restores external opacity (or removes [DitherFade])
     * on entities that were not marked by [apply] during this frame.
     */
    fun flush(world: World, ditherType: ComponentTypeId) {
        for (i in 0 until addCount) {
            val entity = Entity(addPacked[i])
            if (world.isAlive(entity)) {
                val existing = world.get<DitherFade>(entity, ditherType)
                if (existing != null) {
                    existing.opacity = addOpacity[i]
                } else {
                    world.add(entity, ditherType, DitherFade(addOpacity[i]))
                }
            }
        }
        addCount = 0
        var i = 0
        while (i < trackedCount) {
            if (meshSeen[i]) {
                i++
            } else {
                restoreAt(world, i, ditherType)
                swapRemove(i)
            }
        }
    }

    /** Clears all tracked entity records (for example when switching worlds or generations). */
    fun reset() {
        trackedCount = 0
        addCount = 0
    }

    private fun resolveExternal(idx: Int, existing: DitherFade?): Float = when {
        existing == null -> 1f
        idx < 0 -> existing.opacity
        abs(existing.opacity - meshWritten[idx]) > OPACITY_EPSILON -> existing.opacity
        else -> meshExternal[idx]
    }

    private fun recordTracked(idx: Int, packed: Long, written: Float, external: Float) {
        val slot = if (idx >= 0) {
            idx
        } else {
            if (trackedCount == meshPacked.size) {
                val next = meshPacked.size * GROWTH
                meshPacked = meshPacked.copyOf(next)
                meshWritten = meshWritten.copyOf(next)
                meshExternal = meshExternal.copyOf(next)
                meshSeen = meshSeen.copyOf(next)
            }
            trackedCount++
        }
        meshPacked[slot] = packed
        meshWritten[slot] = written
        meshExternal[slot] = external
        meshSeen[slot] = true
    }

    private fun restoreAt(world: World, idx: Int, ditherType: ComponentTypeId) {
        val entity = Entity(meshPacked[idx])
        val existing = if (world.isAlive(entity)) world.get<DitherFade>(entity, ditherType) else null
        if (existing != null && abs(existing.opacity - meshWritten[idx]) <= OPACITY_EPSILON) {
            val external = meshExternal[idx]
            if (external < 1f) {
                existing.opacity = external
            } else {
                world.remove<DitherFade>(entity, ditherType)
            }
        }
    }

    private fun indexOf(packed: Long): Int {
        var found = NOT_FOUND
        for (i in 0 until trackedCount) {
            if (meshPacked[i] == packed) {
                found = i
                break
            }
        }
        return found
    }

    private fun queueAdd(packed: Long, opacity: Float) {
        if (addCount == addPacked.size) {
            val next = addPacked.size * GROWTH
            addPacked = addPacked.copyOf(next)
            addOpacity = addOpacity.copyOf(next)
        }
        addPacked[addCount] = packed
        addOpacity[addCount] = opacity
        addCount++
    }

    private fun swapRemove(idx: Int) {
        val last = --trackedCount
        if (idx != last) {
            meshPacked[idx] = meshPacked[last]
            meshWritten[idx] = meshWritten[last]
            meshExternal[idx] = meshExternal[last]
            meshSeen[idx] = meshSeen[last]
        }
    }

    private companion object {
        const val INITIAL_CAPACITY = 32
        const val GROWTH = 2
        const val NOT_FOUND = -1
        const val OPACITY_EPSILON = 1e-4f
    }
}
