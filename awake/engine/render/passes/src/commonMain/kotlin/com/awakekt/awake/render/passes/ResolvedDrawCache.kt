/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.passes

import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.render.command.GpuDrawRequest
import com.awakekt.awake.render.command.GpuResolvedDraw
import com.awakekt.awake.render.command.MaterialBinding
import com.awakekt.awake.render.command.PipelineHandle
import com.awakekt.awake.render.command.PreparedDraw
import com.awakekt.awake.render.command.toGpuResolvedDraw
import com.awakekt.awake.render.pipeline.DepthRenderKey
import com.awakekt.awake.render.pipeline.depthSortKey

/**
 * Caches the last [GpuResolvedDraw] packet resolved for each draw slot and hands it back while
 * every resolved field matches (#1555, #1742).
 *
 * A moving camera or moving model prepares draws every frame, but the resolved packet's buffers,
 * bindings, pipeline, and opaque sort key stay unchanged because motion lives in the draw's
 * uniform block. Packets are immutable, so reusing a matching packet avoids per-draw heap
 * allocation while remaining safe across cached frames.
 *
 * Buckets are addressed by draw kind ([SINGLE], [INSTANCED], [EDGE]) and frame-in-flight index
 * (`0` for single-slot backends such as WebGPU), then indexed by slot. Backends whose material
 * bindings wrap an underlying native handle per frame may supply [sameBinding] to compare the
 * wrapped handle without rebuilding the packet.
 *
 * @param sameBinding Comparator invoked when two non-null [MaterialBinding] references are not
 * identical (`!==`). Defaults to structural equality (`==`).
 */
class ResolvedDrawCache(
    private val sameBinding: (MaterialBinding?, MaterialBinding?) -> Boolean,
) {
    /** Creates a cache using structural equality (`==`) when two material bindings differ by identity. */
    constructor() : this(DEFAULT_SAME_BINDING)

    private val byKey = ArrayList<ArrayList<GpuResolvedDraw?>>()

    /** Number of cached packets handed back without constructing a new [GpuResolvedDraw]. */
    var reused: Long = 0L
        private set

    /** Number of new [GpuResolvedDraw] packets built on cache misses. */
    var built: Long = 0L
        private set

    /**
     * Returns the cached packet for `(kind, frameIndex = 0, slot)` if it matches [draw] with no
     * depth-pass override, or builds and caches a new [GpuResolvedDraw].
     */
    fun resolve(kind: Int, slot: Int, draw: PreparedDraw): GpuResolvedDraw = resolve(
        kind = kind,
        frameIndex = 0,
        slot = slot,
        draw = draw,
        depthRenderKey = null,
        alphaCutoff = draw.alphaCutoff,
        depthPipeline = draw.depthPipeline,
        depthMaterialBinding = draw.depthMaterialBinding,
        depthJointPaletteBinding = draw.depthJointPaletteBinding,
    )

    /**
     * Returns the cached packet for `(kind, frameIndex, slot)` if it matches [draw] with no
     * depth-pass override, or builds and caches a new [GpuResolvedDraw].
     */
    fun resolve(kind: Int, frameIndex: Int, slot: Int, draw: PreparedDraw): GpuResolvedDraw = resolve(
        kind = kind,
        frameIndex = frameIndex,
        slot = slot,
        draw = draw,
        depthRenderKey = null,
        alphaCutoff = draw.alphaCutoff,
        depthPipeline = draw.depthPipeline,
        depthMaterialBinding = draw.depthMaterialBinding,
        depthJointPaletteBinding = draw.depthJointPaletteBinding,
    )

    /**
     * Returns the cached packet for `(kind, frameIndex = 0, slot)` if it matches [draw] and
     * [depthRenderKey], or builds and caches a new [GpuResolvedDraw].
     */
    fun resolve(
        kind: Int,
        slot: Int,
        draw: PreparedDraw,
        depthRenderKey: DepthRenderKey?,
    ): GpuResolvedDraw = resolve(
        kind = kind,
        frameIndex = 0,
        slot = slot,
        draw = draw,
        depthRenderKey = depthRenderKey,
        alphaCutoff = draw.alphaCutoff,
        depthPipeline = draw.depthPipeline,
        depthMaterialBinding = draw.depthMaterialBinding,
        depthJointPaletteBinding = draw.depthJointPaletteBinding,
    )

    /**
     * Returns the cached packet for `(kind, frameIndex, slot)` if it matches [draw] and
     * [depthRenderKey], or builds and caches a new [GpuResolvedDraw].
     */
    fun resolve(
        kind: Int,
        frameIndex: Int,
        slot: Int,
        draw: PreparedDraw,
        depthRenderKey: DepthRenderKey?,
    ): GpuResolvedDraw = resolve(
        kind = kind,
        frameIndex = frameIndex,
        slot = slot,
        draw = draw,
        depthRenderKey = depthRenderKey,
        alphaCutoff = draw.alphaCutoff,
        depthPipeline = draw.depthPipeline,
        depthMaterialBinding = draw.depthMaterialBinding,
        depthJointPaletteBinding = draw.depthJointPaletteBinding,
    )

    /**
     * Returns the cached packet for `(kind, frameIndex = 0, slot)` if it matches [draw] and the
     * supplied depth-pass fields, or builds and caches a new [GpuResolvedDraw].
     */
    @Suppress("LongParameterList")
    fun resolve(
        kind: Int,
        slot: Int,
        draw: PreparedDraw,
        depthRenderKey: DepthRenderKey?,
        alphaCutoff: Float,
        depthPipeline: PipelineHandle?,
        depthMaterialBinding: MaterialBinding?,
        depthJointPaletteBinding: MaterialBinding?,
    ): GpuResolvedDraw = resolve(
        kind = kind,
        frameIndex = 0,
        slot = slot,
        draw = draw,
        depthRenderKey = depthRenderKey,
        alphaCutoff = alphaCutoff,
        depthPipeline = depthPipeline,
        depthMaterialBinding = depthMaterialBinding,
        depthJointPaletteBinding = depthJointPaletteBinding,
    )

    /**
     * Returns the cached packet for `(kind, frameIndex, slot)` if every field matches [draw] and
     * the supplied depth-pass fields, or builds and caches a new [GpuResolvedDraw].
     */
    @Suppress("LongParameterList")
    fun resolve(
        kind: Int,
        frameIndex: Int,
        slot: Int,
        draw: PreparedDraw,
        depthRenderKey: DepthRenderKey?,
        alphaCutoff: Float,
        depthPipeline: PipelineHandle?,
        depthMaterialBinding: MaterialBinding?,
        depthJointPaletteBinding: MaterialBinding?,
    ): GpuResolvedDraw {
        val slots = slotsFor(frameIndex * KINDS + kind)
        while (slots.size <= slot) slots += null
        val cached = slots[slot]
        if (cached != null &&
            cached.holdsDepth(depthRenderKey, alphaCutoff, depthPipeline, depthMaterialBinding, depthJointPaletteBinding, sameBinding) &&
            cached.holds(draw, sameBinding)
        ) {
            reused += 1
            return cached
        }
        built += 1
        return draw.toGpuResolvedDraw(
            depthRenderKey = depthRenderKey,
            alphaCutoff = alphaCutoff,
            depthPipeline = depthPipeline,
            depthMaterialBinding = depthMaterialBinding,
            depthJointPaletteBinding = depthJointPaletteBinding,
        ).also { slots[slot] = it }
    }

    /** Drops all cached packets so subsequent draws resolve freshly against current GPU handles. */
    fun clear() {
        for (i in byKey.indices) {
            byKey[i].clear()
        }
    }

    private fun slotsFor(key: Int): ArrayList<GpuResolvedDraw?> {
        while (byKey.size <= key) byKey += ArrayList<GpuResolvedDraw?>()
        return byKey[key]
    }

    /** Slot bucket constants and kind selection helpers for [ResolvedDrawCache]. */
    companion object {
        /** Bucket kind for ordinary single-instance draws. */
        const val SINGLE: Int = 0

        /** Bucket kind for instanced draw runs. */
        const val INSTANCED: Int = 1

        /** Bucket kind for wireframe-overlay edge draws. */
        const val EDGE: Int = 2

        private const val KINDS: Int = 3

        private val DEFAULT_SAME_BINDING: (MaterialBinding?, MaterialBinding?) -> Boolean = { a, b -> a == b }

        /** Returns the bucket kind for a draw: [EDGE] for overlay edges, [INSTANCED] for instanced runs, else [SINGLE]. */
        fun kindOf(edges: Boolean, instanced: Boolean): Int = when {
            edges -> EDGE
            instanced -> INSTANCED
            else -> SINGLE
        }
    }
}

private fun sameHandle(a: Any?, b: Any?): Boolean = a === b || a == b

private fun bindingsMatch(
    a: MaterialBinding?,
    b: MaterialBinding?,
    sameBinding: (MaterialBinding?, MaterialBinding?) -> Boolean,
): Boolean = a === b || (a != null && b != null && sameBinding(a, b))

@Suppress("LongParameterList")
private fun GpuResolvedDraw.holdsDepth(
    depthRenderKey: DepthRenderKey?,
    alphaCutoff: Float,
    depthPipeline: PipelineHandle?,
    depthMaterialBinding: MaterialBinding?,
    depthJointPaletteBinding: MaterialBinding?,
    sameBinding: (MaterialBinding?, MaterialBinding?) -> Boolean,
): Boolean = this.depthRenderKey == depthRenderKey &&
    this.alphaCutoff == alphaCutoff &&
    sameHandle(this.depthPipeline, depthPipeline) &&
    bindingsMatch(this.depthMaterialBinding, depthMaterialBinding, sameBinding) &&
    bindingsMatch(this.depthJointPaletteBinding, depthJointPaletteBinding, sameBinding)

private fun GpuResolvedDraw.holds(
    draw: PreparedDraw,
    sameBinding: (MaterialBinding?, MaterialBinding?) -> Boolean,
): Boolean = holdsBuffers(draw) && holdsBindings(draw, sameBinding) && holdsOrder(draw)

private fun GpuResolvedDraw.holdsBuffers(draw: PreparedDraw): Boolean =
    sameHandle(pipeline, draw.pipeline) &&
        vertexFormat == draw.vertexFormat &&
        sameHandle(vertexBuffer, draw.vertexBuffer) &&
        sameHandle(indexBuffer, draw.indexBuffer) &&
        elementCount == draw.elementCount &&
        instances == draw.instances &&
        sameHandle(instanceVertexBuffer, draw.instanceVertexBuffer) &&
        sameHandle(instanceColorBuffer, draw.instanceColorBuffer) &&
        sameHandle(instanceFrameBuffer, draw.instanceFrameBuffer)

private fun GpuResolvedDraw.holdsBindings(
    draw: PreparedDraw,
    sameBinding: (MaterialBinding?, MaterialBinding?) -> Boolean,
): Boolean = bindingsMatch(materialBinding, draw.materialBinding, sameBinding) &&
    bindingsMatch(jointPaletteBinding, draw.jointPaletteBinding, sameBinding) &&
    bindingsMatch(shadowBinding, draw.shadowBinding, sameBinding) &&
    bindingsMatch(sceneDepthBinding, draw.sceneDepthBinding, sameBinding)

private fun GpuResolvedDraw.holdsOrder(draw: PreparedDraw): Boolean =
    transparent == draw.transparent &&
        depthSortKey == draw.depthSortKey &&
        sortOrder == draw.sortOrder &&
        batchKey == draw.batchKey &&
        sortLayer == draw.sortLayer

/**
 * Returns the depth sort key for this draw relative to [cameraEye]: squared distance for
 * transparent draws, or `0f` for opaque draws so a moving camera leaves opaque packets unchanged
 * in [ResolvedDrawCache].
 */
fun GpuDrawRequest.resolvedDrawSortKey(transparent: Boolean, cameraEye: Vec3f): Float =
    if (transparent) depthSortKey(cameraEye) else 0f
