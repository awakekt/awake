/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.asset.shaderpack

import com.awakekt.awake.asset.terrain.clipmap.ClipmapBlockRange
import com.awakekt.awake.asset.terrain.clipmap.ClipmapRingState
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.terrain.PagedTerrain

internal const val TERRAIN_FLOATS_PER_PLANE = 4
internal const val TERRAIN_CASTING_PLANE_COUNT = 5
internal const val TERRAIN_FRUSTUM_PLANE_COUNT = 6
private const val TERRAIN_DEGENERATE_PLANE_SQ = 1e-12f

/**
 * Zero-allocation frustum and footprint culler for [TerrainRenderFeature]'s clipmap blocks across
 * main scene, standalone `SceneDepth`, and per-cascade shadow depth passes.
 */
internal object TerrainClipmapCuller {
    fun resolveFootprint(
        terrain: PagedTerrain?,
        sampling: FloatArray,
        out: FloatArray,
    ): FloatArray {
        if (terrain != null) {
            val layout = terrain.layout
            val minX = (layout.minX - terrain.originX).toFloat()
            val minZ = (layout.minZ - terrain.originZ).toFloat()
            out[0] = minX
            out[1] = minX + layout.cellCountX * layout.cellSize
            out[2] = minZ
            out[3] = minZ + layout.cellCountZ * layout.cellSize
        } else {
            val halfX = sampling[0] * 0.5f
            val halfZ = sampling[1] * 0.5f
            out[0] = -halfX
            out[1] = halfX
            out[2] = -halfZ
            out[3] = halfZ
        }
        return out
    }

    @Suppress("LongParameterList")
    fun collectDepthRuns(
        blocks: List<ClipmapBlockRange>,
        ringStates: List<ClipmapRingState>,
        phaseX: Float,
        phaseZ: Float,
        originX: Float,
        originZ: Float,
        footprint: FloatArray,
        minY: Float,
        maxY: Float,
        planes: FloatArray,
        planeFloats: Int,
        outFirstIndices: IntArray,
        outIndexCounts: IntArray,
    ): Long {
        val hasFootprint = footprint[1] > footprint[0] && footprint[3] > footprint[2]
        val maxRuns = minOf(outFirstIndices.size, outIndexCounts.size)
        var runCount = 0
        var curStart = -1
        var curCount = 0
        var drawnBlocks = 0
        var overflow = false
        var blockIdx = 0
        while (blockIdx < blocks.size && !overflow) {
            val block = blocks[blockIdx]
            if (isBlockVisible(block, ringStates, phaseX, phaseZ, originX, originZ, hasFootprint, footprint, minY, maxY, planes, planeFloats)) {
                drawnBlocks += 1
                if (curCount == 0) {
                    curStart = block.firstIndex
                    curCount = block.indexCount
                } else if (curStart + curCount == block.firstIndex) {
                    curCount += block.indexCount
                } else if (runCount < maxRuns) {
                    outFirstIndices[runCount] = curStart
                    outIndexCounts[runCount] = curCount
                    runCount += 1
                    curStart = block.firstIndex
                    curCount = block.indexCount
                } else {
                    overflow = true
                }
            }
            blockIdx += 1
        }
        if (!overflow && curCount > 0) {
            if (runCount < maxRuns) {
                outFirstIndices[runCount] = curStart
                outIndexCounts[runCount] = curCount
                runCount += 1
            } else {
                overflow = true
            }
        }
        return if (overflow) -1L else (runCount.toLong() shl 32) or (drawnBlocks.toLong() and 0xFFFFFFFFL)
    }

    @Suppress("LongParameterList")
    fun isBlockVisible(
        block: ClipmapBlockRange,
        ringStates: List<ClipmapRingState>,
        phaseX: Float,
        phaseZ: Float,
        originX: Float,
        originZ: Float,
        hasFootprint: Boolean,
        footprint: FloatArray,
        minY: Float,
        maxY: Float,
        planes: FloatArray,
        planeFloats: Int,
    ): Boolean = isBlockVisible(
        block,
        ringStates,
        phaseX,
        phaseZ,
        originX,
        originZ,
        hasFootprint,
        footprint[0],
        footprint[1],
        footprint[2],
        footprint[3],
        minY,
        maxY,
        planes,
        planeFloats,
    )

    @Suppress("LongParameterList")
    fun isBlockVisible(
        block: ClipmapBlockRange,
        ringStates: List<ClipmapRingState>,
        phaseX: Float,
        phaseZ: Float,
        originX: Float,
        originZ: Float,
        hasFootprint: Boolean,
        footMinX: Float,
        footMaxX: Float,
        footMinZ: Float,
        footMaxZ: Float,
        minY: Float,
        maxY: Float,
        planes: FloatArray,
        planeFloats: Int,
    ): Boolean {
        val ring = ringStates[block.level]
        val pad = ring.spacing
        val centerX = ring.snappedCenter.x - phaseX
        val centerZ = ring.snappedCenter.z - phaseZ
        val preMinX = centerX + block.minLocalX - pad
        val preMaxX = centerX + block.maxLocalX + pad
        val preMinZ = centerZ + block.minLocalZ - pad
        val preMaxZ = centerZ + block.maxLocalZ + pad
        if (hasFootprint) {
            val outsideX = preMaxX < footMinX - pad || preMinX > footMaxX + pad
            val outsideZ = preMaxZ < footMinZ - pad || preMinZ > footMaxZ + pad
            if (outsideX || outsideZ) return false
        }
        val clampedMinX = if (hasFootprint) preMinX.coerceIn(footMinX, footMaxX) else preMinX
        val clampedMaxX = if (hasFootprint) preMaxX.coerceIn(footMinX, footMaxX) else preMaxX
        val clampedMinZ = if (hasFootprint) preMinZ.coerceIn(footMinZ, footMaxZ) else preMinZ
        val clampedMaxZ = if (hasFootprint) preMaxZ.coerceIn(footMinZ, footMaxZ) else preMaxZ
        return aabbIntersectsPlanes(
            planes,
            planeFloats,
            clampedMinX + originX,
            minY,
            clampedMinZ + originZ,
            clampedMaxX + originX,
            maxY,
            clampedMaxZ + originZ,
        )
    }

    fun extractPlanes(viewProjection: Mat4, out: FloatArray, castingOnly: Boolean): Int {
        val d = viewProjection.data
        if (isZeroOrIdentityMatrix(d)) return 0
        setPlane(out, 0, d[3] + d[0], d[7] + d[4], d[11] + d[8], d[15] + d[12])
        setPlane(out, 1, d[3] - d[0], d[7] - d[4], d[11] - d[8], d[15] - d[12])
        setPlane(out, 2, d[3] + d[1], d[7] + d[5], d[11] + d[9], d[15] + d[13])
        setPlane(out, 3, d[3] - d[1], d[7] - d[5], d[11] - d[9], d[15] - d[13])
        return if (castingOnly) {
            // Omit near plane so elevated terrain toward the sun still casts shadows into the cascade.
            setPlane(out, 4, d[3] - d[2], d[7] - d[6], d[11] - d[10], d[15] - d[14])
            TERRAIN_CASTING_PLANE_COUNT
        } else {
            // row3 + row2 is exact for OpenGL [-1, 1] and conservatively encloses Vulkan/WebGPU [0, 1].
            setPlane(out, 4, d[3] + d[2], d[7] + d[6], d[11] + d[10], d[15] + d[14])
            setPlane(out, 5, d[3] - d[2], d[7] - d[6], d[11] - d[10], d[15] - d[14])
            TERRAIN_FRUSTUM_PLANE_COUNT
        }
    }

    private fun setPlane(out: FloatArray, planeIndex: Int, nx: Float, ny: Float, nz: Float, dist: Float) {
        val base = planeIndex * TERRAIN_FLOATS_PER_PLANE
        out[base] = nx
        out[base + 1] = ny
        out[base + 2] = nz
        out[base + 3] = dist
    }

    @Suppress("LongParameterList")
    private fun aabbIntersectsPlanes(
        planes: FloatArray,
        planeFloats: Int,
        minX: Float,
        minY: Float,
        minZ: Float,
        maxX: Float,
        maxY: Float,
        maxZ: Float,
    ): Boolean {
        var base = 0
        while (base < planeFloats) {
            val nx = planes[base]
            val ny = planes[base + 1]
            val nz = planes[base + 2]
            val dist = planes[base + 3]
            val lenSq = nx * nx + ny * ny + nz * nz
            if (lenSq > TERRAIN_DEGENERATE_PLANE_SQ && lenSq.isFinite() && dist.isFinite()) {
                val px = if (nx >= 0f) maxX else minX
                val py = if (ny >= 0f) maxY else minY
                val pz = if (nz >= 0f) maxZ else minZ
                if (nx * px + ny * py + nz * pz + dist < 0f) return false
            }
            base += TERRAIN_FLOATS_PER_PLANE
        }
        return true
    }

    private fun isZeroOrIdentityMatrix(d: FloatArray): Boolean {
        var allZero = true
        var isIdentity = true
        for (i in 0 until 16) {
            val v = d[i]
            if (!v.isFinite()) return true
            if (v != 0f) allZero = false
            val expected = if (i % 5 == 0) 1f else 0f
            if (v != expected) isIdentity = false
        }
        return allZero || isIdentity
    }
}
