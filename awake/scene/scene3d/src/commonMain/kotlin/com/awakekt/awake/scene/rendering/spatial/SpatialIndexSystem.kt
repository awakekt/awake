/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.rendering.spatial

import com.awakekt.awake.core.spatial.IntIdSet
import com.awakekt.awake.core.spatial.SpatialGrid
import com.awakekt.awake.ecs.System
import com.awakekt.awake.ecs.World
import com.awakekt.awake.scene.core.transform.StaticTransform
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.rendering.RenderSystem3D
import com.awakekt.awake.scene.rendering.mesh.MeshBounds
import com.awakekt.awake.scene.rendering.mesh.MeshBoundsFallback

/**
 * Keeps the scene's [SpatialIndex] current, so [RenderSystem3D] can ask which entities are in
 * front of the camera instead of testing every one of them.
 *
 * Install it before [RenderSystem3D] -- what it writes this frame is what culling reads this
 * frame. A scene without it has no index and [RenderSystem3D] falls back to testing each entity,
 * which is what it did before this existed.
 *
 * Indexes exactly the entities `MeshBounds` already opts in: bounds are what both the index and
 * the culling test need, and an entity without them is never culled anyway.
 *
 * ### What it costs, measured
 *
 * Do not install this expecting free frames. At 10k props spread over 2km
 * (`SpatialCullingBenchmarks`), one frame's numbers are:
 *
 * - frustum query through the grid: **6.5us**
 * - the same answer by testing every entity against a shared plane list: **34us**
 * - keeping this index current for those 10k entities: **67us**
 *
 * So for culling ALONE the index loses: 73us of query plus maintenance against 34us of plain
 * scanning. Maintenance is a full pass because this ECS reports neither movement nor
 * destruction, so the only way to know an entity moved is to look.
 *
 * It wins when several queries share that one pass -- culling plus AI range queries plus
 * picking, say -- or when the scene grows enough that scanning dominates. One query per frame is
 * not that case, which is why nothing installs this by default.
 *
 * Per-frame reconciliation uses a stamp-backed [IntIdSet] (zero boxing) and skips re-inserting
 * already-indexed entities whose `Transform.worldVersion` (set by `TransformSystem`, notably
 * frozen on [StaticTransform] props) and `MeshBounds` have not changed since their last insert,
 * allocating 0 B/frame in steady state (`SpatialCullingAllocationProbeTest`). Entities whose
 * `worldVersion` is still 0 (transforms updated without `TransformSystem`) fall back to
 * `MeshBounds.worldBounds(transform)` so direct matrix mutations stay exact.
 *
 * Entities that no longer exist are dropped by comparing the indexed set against the live one,
 * rather than by hooking destruction: nothing in this ECS reports a destroyed entity, and a
 * stale entry would be returned by every query until something noticed.
 */
class SpatialIndexSystem :
    System,
    AutoCloseable {

    /** Ids seen this frame, to find the ones the grid still holds and the world no longer has. */
    private val live = IntIdSet()
    private var stale = IntArray(0)
    private var staleCount = 0
    private val boundsFallback = MeshBoundsFallback()

    private var indexedGrid: SpatialGrid? = null
    private var indexedCount = 0
    private var indexedGeneration = IntArray(0)
    private var indexedVersion = IntArray(0)
    private var indexedTransform = arrayOfNulls<Transform>(0)
    private var indexedBounds = arrayOfNulls<MeshBounds>(0)

    override fun update(world: World, delta: Float) {
        val grid = (world.findSpatialIndex() ?: install(world)).grid.core
        // Re-sync tracking if the grid was swapped or mutated externally (clear/remove/insert).
        if (grid !== indexedGrid || grid.size != indexedCount) {
            resetTracking(grid)
        }
        live.clear()
        // A renderer added without bounds gets its mesh's here too, before it would be missed.
        boundsFallback.attach(world)
        world.family(TRANSFORM, BOUNDS).forEach { entity, transform, bounds ->
            val id = entity.id
            live.add(id)
            val version = transform.worldVersion
            if (isUnchanged(id, entity.generation, transform, bounds, version)) return@forEach
            grid.insert(id, bounds.worldBounds(transform))
            recordIndexed(id, entity.generation, transform, bounds, version)
        }
        if (grid.size == live.size) return
        pruneStale(grid)
    }

    /** Releases cached component references and resets tracking arrays. */
    override fun close() {
        live.clear()
        stale = IntArray(0)
        staleCount = 0
        indexedGrid = null
        indexedCount = 0
        indexedGeneration = IntArray(0)
        indexedVersion = IntArray(0)
        indexedTransform = arrayOfNulls(0)
        indexedBounds = arrayOfNulls(0)
    }

    private fun isUnchanged(
        id: Int,
        generation: Int,
        transform: Transform,
        bounds: MeshBounds,
        version: Int,
    ): Boolean {
        if (version <= 0 || id >= indexedVersion.size) return false
        val sameSlot = indexedVersion[id] == version && indexedGeneration[id] == generation
        return sameSlot && indexedTransform[id] === transform && indexedBounds[id] === bounds
    }

    private fun recordIndexed(
        id: Int,
        generation: Int,
        transform: Transform,
        bounds: MeshBounds,
        version: Int,
    ) {
        ensureCapacity(id)
        if (indexedTransform[id] == null) indexedCount += 1
        indexedGeneration[id] = generation
        indexedVersion[id] = version
        if (indexedTransform[id] !== transform) indexedTransform[id] = transform
        if (indexedBounds[id] !== bounds) indexedBounds[id] = bounds
    }

    private fun pruneStale(grid: SpatialGrid) {
        staleCount = 0
        for (id in grid.ids) {
            if (id !in live) appendStale(id)
        }
        for (i in 0 until staleCount) {
            val id = stale[i]
            grid.remove(id)
            clearSlot(id)
        }
    }

    private fun appendStale(id: Int) {
        if (staleCount == stale.size) {
            stale = stale.copyOf(maxOf(staleCount + 1, stale.size * 2, DEFAULT_CAPACITY))
        }
        stale[staleCount++] = id
    }

    private fun clearSlot(id: Int) {
        if (id >= indexedTransform.size) return
        if (indexedTransform[id] != null) indexedCount -= 1
        indexedGeneration[id] = 0
        indexedVersion[id] = 0
        indexedTransform[id] = null
        indexedBounds[id] = null
    }

    private fun resetTracking(grid: SpatialGrid) {
        indexedGrid = grid
        indexedCount = 0
        indexedGeneration.fill(0)
        indexedVersion.fill(0)
        indexedTransform.fill(null)
        indexedBounds.fill(null)
    }

    private fun ensureCapacity(id: Int) {
        if (id < indexedVersion.size) return
        val newSize = maxOf(id + 1, maxOf(DEFAULT_CAPACITY, indexedVersion.size * 2))
        indexedGeneration = indexedGeneration.copyOf(newSize)
        indexedVersion = indexedVersion.copyOf(newSize)
        indexedTransform = indexedTransform.copyOf(newSize)
        indexedBounds = indexedBounds.copyOf(newSize)
    }

    private fun install(world: World): SpatialIndex {
        val index = SpatialIndex()
        world.add(world.create(), index)
        return index
    }

    private companion object {
        val TRANSFORM = Transform::class
        val BOUNDS = MeshBounds::class
    }
}

private const val DEFAULT_CAPACITY = 64
