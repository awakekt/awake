/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.asset.shaderpack

import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.core.geometry.VertexSemantic
import com.awakekt.awake.core.math.Aabb
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal const val DEFAULT_WATER_CHUNK_SIZE = 64f
internal const val DEFAULT_CLOUD_CHUNK_SIZE = 128f
internal const val CHUNK_CULLED: Byte = 0
internal const val CHUNK_STANDARD: Byte = 1
internal const val CHUNK_FAST: Byte = 2
internal const val SURFACE_FRUSTUM_FLOATS = 24

private const val TRIANGLE_INDICES = 3
private const val FLOATS_PER_BOUNDS = 6
private const val FLOATS_PER_PLANE = 4
private const val DEGENERATE_PLANE_SQ = 1e-12f
private const val CELL_KEY_SHIFT = 32
private const val CELL_KEY_MASK = 0xffffffffL

/** Result of spatially partitioning a procedural surface mesh into contiguous cell index ranges. */
internal class PartitionedSurface(
    val geometry: MeshGeometry,
    val chunks: SpatialSurfaceChunks?,
)

/**
 * Spatial index-range table for large procedural water and cloud meshes (for example 1–2 km
 * region-wide sheets).
 *
 * Triangles are grouped once at load time into contiguous index slices per 2D `(X, Z)` grid cell
 * with tight per-cell world-space AABBs stored in flat primitive arrays. At draw time, each cell is
 * frustum- and distance-culled with zero allocations, and adjacent visible cells are coalesced into
 * minimal `drawIndexed` runs.
 */
internal class SpatialSurfaceChunks(
    val chunkCount: Int,
    val firstIndices: IntArray,
    val indexCounts: IntArray,
    val bounds: FloatArray,
    val totalIndexCount: Int,
) {
    /**
     * Returns true when at least one chunk intersects [viewProjection]'s frustum and lies within
     * [maxDistance] of [eye] (when `maxDistance > 0f`). Writes planes into caller's [planes].
     */
    fun hasVisibleWithin(
        viewProjection: Mat4,
        origin: Vec3f,
        eye: Vec3f,
        maxDistance: Float,
        planes: FloatArray,
    ): Boolean {
        val cullFrustum = extractSurfaceFrustumPlanes(viewProjection, planes)
        val hasMaxDist = maxDistance > 0f && maxDistance.isFinite()
        val maxDistSq = if (hasMaxDist) maxDistance * maxDistance else Float.POSITIVE_INFINITY
        for (i in 0 until chunkCount) {
            val base = i * FLOATS_PER_BOUNDS
            val minX = bounds[base] + origin.x
            val minY = bounds[base + 1] + origin.y
            val minZ = bounds[base + 2] + origin.z
            val maxX = bounds[base + 3] + origin.x
            val maxY = bounds[base + 4] + origin.y
            val maxZ = bounds[base + 5] + origin.z
            if (hasMaxDist && pointToAabbDistSq(eye, minX, minY, minZ, maxX, maxY, maxZ) > maxDistSq) continue
            if (!cullFrustum || aabbIntersectsSurfaceFrustum(planes, minX, minY, minZ, maxX, maxY, maxZ)) {
                return true
            }
        }
        return false
    }

    /**
     * Classifies each chunk into [CHUNK_CULLED], [CHUNK_STANDARD], or [CHUNK_FAST] in [outStates]
     * without allocating. Returns the number of visible chunks.
     */
    @Suppress("LongParameterList")
    fun classifyVisible(
        viewProjection: Mat4,
        origin: Vec3f,
        eye: Vec3f,
        maxDistance: Float,
        fastLodDistance: Float,
        forceFast: Boolean,
        planes: FloatArray,
        outStates: ByteArray,
    ): Int {
        val cullFrustum = extractSurfaceFrustumPlanes(viewProjection, planes)
        val maxDistSq = squaredCutoff(maxDistance)
        val fastDistSq = if (forceFast) Float.POSITIVE_INFINITY else squaredCutoff(fastLodDistance)
        var visible = 0
        for (i in 0 until chunkCount) {
            val state = classifySingleChunk(i, origin, eye, maxDistSq, fastDistSq, forceFast, cullFrustum, planes)
            outStates[i] = state
            if (state != CHUNK_CULLED) visible += 1
        }
        return visible
    }

    @Suppress("LongParameterList")
    private fun classifySingleChunk(
        chunkIndex: Int,
        origin: Vec3f,
        eye: Vec3f,
        maxDistSq: Float,
        fastDistSq: Float,
        forceFast: Boolean,
        cullFrustum: Boolean,
        planes: FloatArray,
    ): Byte {
        val base = chunkIndex * FLOATS_PER_BOUNDS
        val minX = bounds[base] + origin.x
        val minY = bounds[base + 1] + origin.y
        val minZ = bounds[base + 2] + origin.z
        val maxX = bounds[base + 3] + origin.x
        val maxY = bounds[base + 4] + origin.y
        val maxZ = bounds[base + 5] + origin.z
        val distSq = if (maxDistSq.isFinite() || fastDistSq.isFinite()) {
            pointToAabbDistSq(eye, minX, minY, minZ, maxX, maxY, maxZ)
        } else {
            0f
        }
        val inView = distSq <= maxDistSq && (!cullFrustum || aabbIntersectsSurfaceFrustum(planes, minX, minY, minZ, maxX, maxY, maxZ))
        return when {
            !inView -> CHUNK_CULLED
            forceFast || distSq > fastDistSq -> CHUNK_FAST
            else -> CHUNK_STANDARD
        }
    }

    companion object {
        /**
         * Reorders [geometry]'s index buffer into spatial `(X, Z)` cells of [cellSize] world units
         * when the mesh spans wider than a single cell. Vertices are untouched, preserving exact
         * positions, normals, UVs, and winding; small meshes stay unpartitioned (`chunks = null`).
         */
        fun partition(geometry: MeshGeometry, cellSize: Float): PartitionedSurface {
            val posOffset = geometry.format.floatOffsetOf(VertexSemantic.Position)
            return if (!canPartition(geometry, cellSize, posOffset)) {
                PartitionedSurface(geometry, chunks = null)
            } else {
                buildPartitionedSurface(geometry, geometry.indices.size / TRIANGLE_INDICES, posOffset, cellSize)
            }
        }

        private fun canPartition(geometry: MeshGeometry, cellSize: Float, posOffset: Int): Boolean {
            val indices = geometry.indices
            val bounds = geometry.bounds
            val validMesh = cellSize > 0f && posOffset >= 0 && bounds != null
            val validTris = indices.size >= TRIANGLE_INDICES * 2 && indices.size % TRIANGLE_INDICES == 0
            return validMesh && validTris &&
                ((bounds!!.max.x - bounds.min.x) > cellSize || (bounds.max.z - bounds.min.z) > cellSize)
        }

        private fun buildPartitionedSurface(
            geometry: MeshGeometry,
            triCount: Int,
            posOffset: Int,
            cellSize: Float,
        ): PartitionedSurface {
            val triKeys = LongArray(triCount)
            val cellCounts = assignTrianglesToCells(geometry, triCount, posOffset, cellSize, triKeys)
            if (cellCounts.size <= 1) return PartitionedSurface(geometry, chunks = null)
            return reorderIndicesAndBounds(geometry, triCount, posOffset, triKeys, cellCounts)
        }

        private fun assignTrianglesToCells(
            geometry: MeshGeometry,
            triCount: Int,
            posOffset: Int,
            cellSize: Float,
            triKeys: LongArray,
        ): HashMap<Long, Int> {
            val verts = geometry.vertices
            val indices = geometry.indices
            val stride = geometry.format.strideFloats
            val invCell = 1f / cellSize
            val cellCounts = HashMap<Long, Int>()
            for (t in 0 until triCount) {
                val i0 = indices[t * TRIANGLE_INDICES] * stride + posOffset
                val i1 = indices[t * TRIANGLE_INDICES + 1] * stride + posOffset
                val i2 = indices[t * TRIANGLE_INDICES + 2] * stride + posOffset
                val midX = (verts[i0] + verts[i1] + verts[i2]) / TRIANGLE_INDICES
                val midZ = (verts[i0 + 2] + verts[i1 + 2] + verts[i2 + 2]) / TRIANGLE_INDICES
                val cx = floor(midX * invCell).toInt()
                val cz = floor(midZ * invCell).toInt()
                val key = (cz.toLong() shl CELL_KEY_SHIFT) or (cx.toLong() and CELL_KEY_MASK)
                triKeys[t] = key
                cellCounts[key] = (cellCounts[key] ?: 0) + 1
            }
            return cellCounts
        }

        private fun reorderIndicesAndBounds(
            geometry: MeshGeometry,
            triCount: Int,
            posOffset: Int,
            triKeys: LongArray,
            cellCounts: HashMap<Long, Int>,
        ): PartitionedSurface {
            val verts = geometry.vertices
            val indices = geometry.indices
            val stride = geometry.format.strideFloats
            val sortedKeys = cellCounts.keys.sorted()
            val chunkCount = sortedKeys.size
            val keyToChunk = HashMap<Long, Int>(chunkCount * 2)
            val firstIndices = IntArray(chunkCount)
            val indexCounts = IntArray(chunkCount)
            val cursors = IntArray(chunkCount)
            val chunkBounds = initChunkBounds(chunkCount)
            var indexOffset = 0
            for (c in 0 until chunkCount) {
                val key = sortedKeys[c]
                keyToChunk[key] = c
                val count = cellCounts.getValue(key) * TRIANGLE_INDICES
                firstIndices[c] = indexOffset
                indexCounts[c] = count
                cursors[c] = indexOffset
                indexOffset += count
            }
            val sortedIndices = IntArray(indices.size)
            for (t in 0 until triCount) {
                val chunk = keyToChunk.getValue(triKeys[t])
                val dst = cursors[chunk]
                val v0 = indices[t * TRIANGLE_INDICES]
                val v1 = indices[t * TRIANGLE_INDICES + 1]
                val v2 = indices[t * TRIANGLE_INDICES + 2]
                sortedIndices[dst] = v0
                sortedIndices[dst + 1] = v1
                sortedIndices[dst + 2] = v2
                cursors[chunk] = dst + TRIANGLE_INDICES

                val b = chunk * FLOATS_PER_BOUNDS
                expandBounds(chunkBounds, b, verts, v0 * stride + posOffset)
                expandBounds(chunkBounds, b, verts, v1 * stride + posOffset)
                expandBounds(chunkBounds, b, verts, v2 * stride + posOffset)
            }
            val chunks = SpatialSurfaceChunks(chunkCount, firstIndices, indexCounts, chunkBounds, sortedIndices.size)
            return PartitionedSurface(MeshGeometry(verts, sortedIndices, geometry.format), chunks)
        }

        private fun initChunkBounds(chunkCount: Int): FloatArray = FloatArray(chunkCount * FLOATS_PER_BOUNDS).apply {
            for (c in 0 until chunkCount) {
                val b = c * FLOATS_PER_BOUNDS
                this[b] = Float.POSITIVE_INFINITY
                this[b + 1] = Float.POSITIVE_INFINITY
                this[b + 2] = Float.POSITIVE_INFINITY
                this[b + 3] = Float.NEGATIVE_INFINITY
                this[b + 4] = Float.NEGATIVE_INFINITY
                this[b + 5] = Float.NEGATIVE_INFINITY
            }
        }

        private fun expandBounds(bounds: FloatArray, base: Int, verts: FloatArray, offset: Int) {
            val x = verts[offset]
            val y = verts[offset + 1]
            val z = verts[offset + 2]
            bounds[base] = min(bounds[base], x)
            bounds[base + 1] = min(bounds[base + 1], y)
            bounds[base + 2] = min(bounds[base + 2], z)
            bounds[base + 3] = max(bounds[base + 3], x)
            bounds[base + 4] = max(bounds[base + 4], y)
            bounds[base + 5] = max(bounds[base + 5], z)
        }
    }
}

@Suppress("LongParameterList")
internal fun pointToAabbDistSq(
    eye: Vec3f,
    minX: Float,
    minY: Float,
    minZ: Float,
    maxX: Float,
    maxY: Float,
    maxZ: Float,
): Float {
    val cx = eye.x.coerceIn(minX, maxX)
    val cy = eye.y.coerceIn(minY, maxY)
    val cz = eye.z.coerceIn(minZ, maxZ)
    val dx = eye.x - cx
    val dy = eye.y - cy
    val dz = eye.z - cz
    return dx * dx + dy * dy + dz * dz
}

private fun squaredCutoff(distance: Float): Float =
    if (distance > 0f && distance.isFinite()) distance * distance else Float.POSITIVE_INFINITY

private fun isRenderableProjection(m: FloatArray): Boolean {
    var allZero = true
    var isIdentity = true
    for (i in 0 until 16) {
        val v = m[i]
        if (!v.isFinite()) return false
        if (v != 0f) allZero = false
        val expected = if (i % 5 == 0) 1f else 0f
        if (v != expected) isIdentity = false
    }
    return !allZero && !isIdentity
}

/**
 * Extracts 6 Gribb-Hartmann frustum planes from column-major [viewProjection] into [out] without
 * allocating. Returns `false` when [viewProjection] is zero, identity, or non-finite so callers
 * conservatively skip frustum culling.
 */
internal fun extractSurfaceFrustumPlanes(viewProjection: Mat4, out: FloatArray): Boolean {
    val m = viewProjection.data
    if (!isRenderableProjection(m)) return false
    val r3x = m[3]
    val r3y = m[7]
    val r3z = m[11]
    val r3w = m[15]
    writePlane(out, 0, r3x + m[0], r3y + m[4], r3z + m[8], r3w + m[12])
    writePlane(out, 1, r3x - m[0], r3y - m[4], r3z - m[8], r3w - m[12])
    writePlane(out, 2, r3x + m[1], r3y + m[5], r3z + m[9], r3w + m[13])
    writePlane(out, 3, r3x - m[1], r3y - m[5], r3z - m[9], r3w - m[13])
    writePlane(out, 4, r3x + m[2], r3y + m[6], r3z + m[10], r3w + m[14])
    writePlane(out, 5, r3x - m[2], r3y - m[6], r3z - m[10], r3w - m[14])
    return true
}

private fun writePlane(out: FloatArray, index: Int, a: Float, b: Float, c: Float, d: Float) {
    val base = index * FLOATS_PER_PLANE
    out[base] = a
    out[base + 1] = b
    out[base + 2] = c
    out[base + 3] = d
}

@Suppress("LongParameterList")
internal fun aabbIntersectsSurfaceFrustum(
    planes: FloatArray,
    minX: Float,
    minY: Float,
    minZ: Float,
    maxX: Float,
    maxY: Float,
    maxZ: Float,
): Boolean {
    var base = 0
    while (base < SURFACE_FRUSTUM_FLOATS) {
        val a = planes[base]
        val b = planes[base + 1]
        val c = planes[base + 2]
        val d = planes[base + 3]
        val lenSq = a * a + b * b + c * c
        if (lenSq > DEGENERATE_PLANE_SQ && lenSq.isFinite() && d.isFinite()) {
            val px = if (a >= 0f) maxX else minX
            val py = if (b >= 0f) maxY else minY
            val pz = if (c >= 0f) maxZ else minZ
            if (a * px + b * py + c * pz + d < 0f) return false
        }
        base += FLOATS_PER_PLANE
    }
    return true
}
