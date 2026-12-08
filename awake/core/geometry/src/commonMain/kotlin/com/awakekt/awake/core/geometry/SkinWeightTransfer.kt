/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("TooManyFunctions", "MatchingDeclarationName")

package com.awakekt.awake.core.geometry

import kotlin.math.cbrt
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Configuration controlling skin-weight transfer and optional post-transfer smoothing in
 * [transferSkinWeights].
 *
 * @property maxInfluences Maximum joint influences retained per vertex (`1..4`, defaults to `4`).
 * @property blendNeighbors Number of closest reference triangles blended per target vertex (`>= 1`).
 *   `1` uses strict closest-point barycentric interpolation; `3` blends smoothly across triangle
 *   boundaries.
 * @property distanceFalloffPower Exponent applied to inverse-distance weights when
 *   [blendNeighbors] is greater than `1`.
 * @property smoothingIterations Optional number of Laplacian weight-smoothing passes applied after
 *   transfer (`0` disables post-smoothing).
 * @property smoothingStrength Per-pass Laplacian blend factor in `0..1` when
 *   [smoothingIterations] is positive.
 * @property weldTolerance Coincident vertex clustering distance used during smoothing so UV seam
 *   split vertices receive identical weights and never crack apart under deformation.
 */
data class SkinWeightTransferConfig(
    val maxInfluences: Int = SKIN_SLOTS,
    val blendNeighbors: Int = 3,
    val distanceFalloffPower: Float = 2f,
    val smoothingIterations: Int = 0,
    val smoothingStrength: Float = 0.5f,
    val weldTolerance: Float = DEFAULT_SEAM_TOLERANCE,
) {
    init {
        require(maxInfluences in 1..SKIN_SLOTS) {
            "maxInfluences must be in 1..$SKIN_SLOTS, got $maxInfluences."
        }
        require(blendNeighbors >= 1) { "blendNeighbors must be >= 1, got $blendNeighbors." }
        require(distanceFalloffPower > 0f) { "distanceFalloffPower must be > 0, got $distanceFalloffPower." }
        require(smoothingIterations >= 0) { "smoothingIterations must be >= 0, got $smoothingIterations." }
        require(smoothingStrength in 0f..1f) { "smoothingStrength must be in 0..1, got $smoothingStrength." }
    }
}

/**
 * Transfers GPU skinning attributes ([VertexSemantic.JointIndices] and [VertexSemantic.JointWeights])
 * from a rigged [reference] mesh onto this [MeshGeometry] via closest-point-on-triangle barycentric
 * surface lookup.
 *
 * Use this to automatically skin custom armor, clothing, hairstyles, cloaks, or remastered shells
 * aligned over a canonical rigged base body without hand-painting weights. If this mesh is static
 * (lacks skin attributes), its [VertexFormat] is upgraded automatically to include `JointIndices`
 * and `JointWeights` while preserving all existing attributes (positions, normals, colors, UVs,
 * tangents) and triangle indices.
 *
 * @param reference Skinned reference [MeshGeometry] providing source surface geometry and bone weights.
 * @param config Influence limit, neighbor blending, and optional post-transfer smoothing settings.
 * @return Skinned [MeshGeometry] whose vertices carry normalized top-[SkinWeightTransferConfig.maxInfluences]
 *   joint weights derived from [reference].
 */
fun MeshGeometry.transferSkinWeights(
    reference: MeshGeometry,
    config: SkinWeightTransferConfig = SkinWeightTransferConfig(),
): MeshGeometry {
    val refPosOff = reference.format.floatOffsetOf(VertexSemantic.Position)
    val refJOff = reference.format.floatOffsetOf(VertexSemantic.JointIndices)
    val refWOff = reference.format.floatOffsetOf(VertexSemantic.JointWeights)
    require(refPosOff >= 0 && refJOff >= 0 && refWOff >= 0) {
        "Reference mesh must carry Position, JointIndices, and JointWeights attributes."
    }
    val srcPosOff = format.floatOffsetOf(VertexSemantic.Position)
    require(srcPosOff >= 0) { "Target mesh must carry a Position attribute." }
    require(reference.indices.size >= 3) { "Reference mesh must contain at least one triangle." }

    val outFormat = ensureSkinnedFormat(format)
    val outVerts = copyAttributesToFormat(this, outFormat)
    populateTransferredWeights(this, reference, srcPosOff, refPosOff, refJOff, refWOff, outFormat, outVerts, config)

    val transferred = MeshGeometry(outVerts, indices.copyOf(), outFormat)
    return if (config.smoothingIterations > 0) {
        transferred.smoothSkinWeights(
            iterations = config.smoothingIterations,
            strength = config.smoothingStrength,
            weldTolerance = config.weldTolerance,
        )
    } else {
        transferred
    }
}

@Suppress("LongParameterList")
private fun populateTransferredWeights(
    target: MeshGeometry,
    reference: MeshGeometry,
    srcPosOff: Int,
    refPosOff: Int,
    refJOff: Int,
    refWOff: Int,
    outFormat: VertexFormat,
    outVerts: FloatArray,
    config: SkinWeightTransferConfig,
) {
    val srcStride = target.format.strideFloats
    val outStride = outFormat.strideFloats
    val outJOff = outFormat.floatOffsetOf(VertexSemantic.JointIndices)
    val outWOff = outFormat.floatOffsetOf(VertexSemantic.JointWeights)
    val vertCount = target.vertices.size / srcStride
    val grid = buildReferenceTriangleGrid(reference, refPosOff)
    val k = config.blendNeighbors
    val bestDistSq = FloatArray(k)
    val bestTri = IntArray(k)
    val bestU = FloatArray(k)
    val bestV = FloatArray(k)
    val bestW = FloatArray(k)
    val stamp = IntArray(grid.triCount)
    val closestOut = FloatArray(4)
    val bucket = HashMap<Int, Float>(16)

    for (v in 0 until vertCount) {
        val px = target.vertices[v * srcStride + srcPosOff]
        val py = target.vertices[v * srcStride + srcPosOff + 1]
        val pz = target.vertices[v * srcStride + srcPosOff + 2]
        val hits = queryNearestTriangles(
            grid, px, py, pz, stamp, v + 1, k, bestDistSq, bestTri, bestU, bestV, bestW, closestOut,
        )
        accumulateTransferredWeights(
            reference, refJOff, refWOff, hits, bestDistSq, bestTri, bestU, bestV, bestW, config.distanceFalloffPower, bucket,
        )
        writeNormalizedTopInfluences(outVerts, v * outStride, outJOff, outWOff, bucket, config.maxInfluences)
    }
}

/**
 * Smooths per-vertex GPU skin weights across connected triangle edges using topological Laplacian
 * diffusion while keeping coincident UV-seam vertices locked together so texture seams never tear.
 *
 * Particularly useful for converting legacy 1-bone rigid weights into organic multi-bone blends
 * across knees, elbows, shoulders, and hips, or softening harsh weight boundaries after
 * [transferSkinWeights].
 *
 * @param iterations Number of Laplacian smoothing sweeps (`>= 0`). `0` returns this mesh unchanged.
 * @param strength Per-iteration neighbor blend weight in `0..1` (defaults to `0.5f`).
 * @param weldTolerance Maximum distance within which coincident UV-split vertices share a single
 *   canonical weight distribution during smoothing.
 * @return New [MeshGeometry] with smoothed, normalized top-4 skin weights and untouched topology/UVs.
 */
fun MeshGeometry.smoothSkinWeights(
    iterations: Int = 2,
    strength: Float = 0.5f,
    weldTolerance: Float = DEFAULT_SEAM_TOLERANCE,
): MeshGeometry {
    require(iterations >= 0) { "iterations must be >= 0, got $iterations." }
    require(strength in 0f..1f) { "strength must be in 0..1, got $strength." }
    val posOff = format.floatOffsetOf(VertexSemantic.Position)
    val jOff = format.floatOffsetOf(VertexSemantic.JointIndices)
    val wOff = format.floatOffsetOf(VertexSemantic.JointWeights)
    val hasSkin = posOff >= 0 && jOff >= 0 && wOff >= 0
    val stride = format.strideFloats
    val vertCount = vertices.size / stride
    val skipSmoothing = !hasSkin || iterations == 0 || strength <= 0f
    val emptyMesh = vertCount == 0 || indices.size < 3
    if (skipSmoothing || emptyMesh) return this

    val weldResult = MeshHealer.weld(extractPositions(this), indices, weldTolerance)
    val remap = weldResult.vertexRemap
    val canonCount = weldResult.positions.size / 3
    var curWeights = buildCanonicalWeightTable(this, remap, canonCount, jOff, wOff)
    val neighbors = buildCanonicalAdjacency(canonCount, weldResult.indices)
    var nextWeights = Array(canonCount) { HashMap<Int, Float>(8) }

    repeat(iterations) {
        runLaplacianSmoothPass(curWeights, nextWeights, neighbors, strength)
        val tmp = curWeights
        curWeights = nextWeights
        nextWeights = tmp
    }

    val outVerts = vertices.copyOf()
    for (v in 0 until vertCount) {
        val c = remap[v]
        if (c in 0 until canonCount) {
            writeNormalizedTopInfluences(outVerts, v * stride, jOff, wOff, curWeights[c], SKIN_SLOTS)
        }
    }
    return MeshGeometry(outVerts, indices.copyOf(), format)
}

private fun buildCanonicalWeightTable(
    geom: MeshGeometry,
    remap: IntArray,
    canonCount: Int,
    jOff: Int,
    wOff: Int,
): Array<HashMap<Int, Float>> {
    val stride = geom.format.strideFloats
    val vertCount = geom.vertices.size / stride
    val weights = Array(canonCount) { HashMap<Int, Float>(8) }
    for (v in 0 until vertCount) {
        val c = remap[v]
        if (c !in 0 until canonCount) continue
        val base = v * stride
        val map = weights[c]
        for (s in 0 until SKIN_SLOTS) {
            val w = geom.vertices[base + wOff + s]
            if (w.isFinite() && w > 0f) {
                val j = geom.vertices[base + jOff + s].toRawBits()
                map[j] = (map[j] ?: 0f) + w
            }
        }
    }
    for (c in 0 until canonCount) {
        normalizeWeightMapInPlace(weights[c])
    }
    return weights
}

private fun runLaplacianSmoothPass(
    curWeights: Array<HashMap<Int, Float>>,
    nextWeights: Array<HashMap<Int, Float>>,
    neighbors: Array<IntArray>,
    strength: Float,
) {
    val selfFactor = 1f - strength
    for (c in curWeights.indices) {
        val dst = nextWeights[c]
        dst.clear()
        val adj = neighbors[c]
        if (adj.isEmpty()) {
            dst.putAll(curWeights[c])
            continue
        }
        for ((j, w) in curWeights[c]) {
            dst[j] = w * selfFactor
        }
        val nbrFactor = strength / adj.size
        for (n in adj) {
            for ((j, w) in curWeights[n]) {
                dst[j] = (dst[j] ?: 0f) + w * nbrFactor
            }
        }
        trimAndNormalizeWeightMapInPlace(dst, SKIN_SLOTS)
    }
}

private fun ensureSkinnedFormat(format: VertexFormat): VertexFormat {
    if (format.floatOffsetOf(VertexSemantic.JointIndices) >= 0 &&
        format.floatOffsetOf(VertexSemantic.JointWeights) >= 0
    ) {
        return format
    }
    return when (format) {
        VertexFormat.PositionNormalColorUv -> VertexFormat.PositionNormalColorUvSkin
        VertexFormat.PositionNormalColor -> VertexFormat.PositionNormalColorSkin
        else -> {
            val nextLoc = (format.attributes.maxOfOrNull { it.location } ?: -1) + 1
            VertexFormat(
                format.attributes + listOf(
                    VertexAttribute(VertexSemantic.JointIndices, GpuDataShape.UInt4, location = nextLoc),
                    VertexAttribute(VertexSemantic.JointWeights, GpuDataShape.Vec4, location = nextLoc + 1),
                ),
            )
        }
    }
}

internal fun copyAttributesToFormat(source: MeshGeometry, targetFormat: VertexFormat): FloatArray {
    if (source.format == targetFormat) return source.vertices.copyOf()
    val srcStride = source.format.strideFloats
    val dstStride = targetFormat.strideFloats
    val vertCount = source.vertices.size / srcStride
    val out = FloatArray(vertCount * dstStride)
    for (entry in source.format.entries) {
        val sem = entry.attribute.semantic
        val dstOff = targetFormat.floatOffsetOf(sem)
        if (dstOff < 0) continue
        val srcOff = entry.offsetBytes / Float.SIZE_BYTES
        val count = entry.attribute.format.componentCount
        for (v in 0 until vertCount) {
            val sBase = v * srcStride + srcOff
            val dBase = v * dstStride + dstOff
            for (c in 0 until count) {
                out[dBase + c] = source.vertices[sBase + c]
            }
        }
    }
    return out
}

internal class ReferenceTriangleGrid(
    val refVerts: FloatArray,
    val refStride: Int,
    val refPosOff: Int,
    val refIndices: IntArray,
    val triCount: Int,
    val minX: Float,
    val minY: Float,
    val minZ: Float,
    val invCellSize: Float,
    val dimX: Int,
    val dimY: Int,
    val dimZ: Int,
    val cellStarts: IntArray,
    val cellTris: IntArray,
)

internal fun buildReferenceTriangleGrid(reference: MeshGeometry, posOff: Int): ReferenceTriangleGrid {
    val verts = reference.vertices
    val stride = reference.format.strideFloats
    val indices = reference.indices
    val triCount = indices.size / 3
    val aabb = computeMeshAabb(verts, stride, posOff)
    val minX = aabb[0]; val minY = aabb[1]; val minZ = aabb[2]
    val maxX = aabb[3]; val maxY = aabb[4]; val maxZ = aabb[5]

    val span = max(max(maxX - minX, maxY - minY), maxZ - minZ).coerceAtLeast(GRID_EPS)
    val targetCellsPerAxis = cbrt(triCount.toDouble()).toInt().coerceIn(4, MAX_GRID_DIM)
    val invCell = targetCellsPerAxis / span
    val dimX = (floor((maxX - minX) * invCell).toInt() + 1).coerceIn(1, MAX_GRID_DIM)
    val dimY = (floor((maxY - minY) * invCell).toInt() + 1).coerceIn(1, MAX_GRID_DIM)
    val dimZ = (floor((maxZ - minZ) * invCell).toInt() + 1).coerceIn(1, MAX_GRID_DIM)

    val triBounds = IntArray(triCount * 6)
    for (t in 0 until triCount) {
        computeTriCellRange(verts, stride, posOff, indices, t, minX, minY, minZ, invCell, dimX, dimY, dimZ, triBounds)
    }
    val (starts, cellTris) = buildTriangleCellCsr(triCount, dimX, dimY, dimZ, triBounds)
    return ReferenceTriangleGrid(
        refVerts = verts,
        refStride = stride,
        refPosOff = posOff,
        refIndices = indices,
        triCount = triCount,
        minX = minX,
        minY = minY,
        minZ = minZ,
        invCellSize = invCell,
        dimX = dimX,
        dimY = dimY,
        dimZ = dimZ,
        cellStarts = starts,
        cellTris = cellTris,
    )
}

private fun computeMeshAabb(verts: FloatArray, stride: Int, posOff: Int): FloatArray {
    var minX = Float.POSITIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var minZ = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    var maxZ = Float.NEGATIVE_INFINITY
    val vCount = verts.size / stride
    for (v in 0 until vCount) {
        val base = v * stride + posOff
        val x = verts[base]; val y = verts[base + 1]; val z = verts[base + 2]
        if (x < minX) minX = x
        if (y < minY) minY = y
        if (z < minZ) minZ = z
        if (x > maxX) maxX = x
        if (y > maxY) maxY = y
        if (z > maxZ) maxZ = z
    }
    return floatArrayOf(minX, minY, minZ, maxX, maxY, maxZ)
}

private fun buildTriangleCellCsr(
    triCount: Int,
    dimX: Int,
    dimY: Int,
    dimZ: Int,
    triBounds: IntArray,
): Pair<IntArray, IntArray> {
    val totalCells = dimX * dimY * dimZ
    val counts = IntArray(totalCells)
    for (t in 0 until triCount) {
        forEachTriCell(triBounds, t, dimX, dimY) { cellIdx -> counts[cellIdx]++ }
    }
    val starts = IntArray(totalCells + 1)
    for (i in 0 until totalCells) {
        starts[i + 1] = starts[i] + counts[i]
    }
    val cellTris = IntArray(starts[totalCells])
    val cursor = starts.copyOf(totalCells)
    for (t in 0 until triCount) {
        forEachTriCell(triBounds, t, dimX, dimY) { cellIdx -> cellTris[cursor[cellIdx]++] = t }
    }
    return starts to cellTris
}

private inline fun forEachTriCell(triBounds: IntArray, tri: Int, dimX: Int, dimY: Int, action: (Int) -> Unit) {
    val tb = tri * 6
    for (cz in triBounds[tb + 2]..triBounds[tb + 5]) {
        val zOff = cz * dimY * dimX
        for (cy in triBounds[tb + 1]..triBounds[tb + 4]) {
            val yzOff = zOff + cy * dimX
            for (cx in triBounds[tb]..triBounds[tb + 3]) {
                action(yzOff + cx)
            }
        }
    }
}

@Suppress("LongParameterList")
private fun computeTriCellRange(
    verts: FloatArray,
    stride: Int,
    posOff: Int,
    indices: IntArray,
    tri: Int,
    minX: Float,
    minY: Float,
    minZ: Float,
    invCell: Float,
    dimX: Int,
    dimY: Int,
    dimZ: Int,
    outBounds: IntArray,
) {
    val a = indices[tri * 3] * stride + posOff
    val b = indices[tri * 3 + 1] * stride + posOff
    val c = indices[tri * 3 + 2] * stride + posOff
    val tMinX = min(verts[a], min(verts[b], verts[c]))
    val tMaxX = max(verts[a], max(verts[b], verts[c]))
    val tMinY = min(verts[a + 1], min(verts[b + 1], verts[c + 1]))
    val tMaxY = max(verts[a + 1], max(verts[b + 1], verts[c + 1]))
    val tMinZ = min(verts[a + 2], min(verts[b + 2], verts[c + 2]))
    val tMaxZ = max(verts[a + 2], max(verts[b + 2], verts[c + 2]))

    val tb = tri * 6
    outBounds[tb] = floor((tMinX - minX) * invCell).toInt().coerceIn(0, dimX - 1)
    outBounds[tb + 1] = floor((tMinY - minY) * invCell).toInt().coerceIn(0, dimY - 1)
    outBounds[tb + 2] = floor((tMinZ - minZ) * invCell).toInt().coerceIn(0, dimZ - 1)
    outBounds[tb + 3] = floor((tMaxX - minX) * invCell).toInt().coerceIn(0, dimX - 1)
    outBounds[tb + 4] = floor((tMaxY - minY) * invCell).toInt().coerceIn(0, dimY - 1)
    outBounds[tb + 5] = floor((tMaxZ - minZ) * invCell).toInt().coerceIn(0, dimZ - 1)
}

@Suppress("LongParameterList")
private fun queryNearestTriangles(
    grid: ReferenceTriangleGrid,
    px: Float,
    py: Float,
    pz: Float,
    stamp: IntArray,
    stampId: Int,
    k: Int,
    bestDistSq: FloatArray,
    bestTri: IntArray,
    bestU: FloatArray,
    bestV: FloatArray,
    bestW: FloatArray,
    closestOut: FloatArray,
): Int {
    for (i in 0 until k) {
        bestDistSq[i] = Float.POSITIVE_INFINITY
        bestTri[i] = -1
    }
    var found = 0
    val cx = floor((px - grid.minX) * grid.invCellSize).toInt().coerceIn(0, grid.dimX - 1)
    val cy = floor((py - grid.minY) * grid.invCellSize).toInt().coerceIn(0, grid.dimY - 1)
    val cz = floor((pz - grid.minZ) * grid.invCellSize).toInt().coerceIn(0, grid.dimZ - 1)
    val cellSize = 1f / grid.invCellSize

    for (radius in 0..MAX_SEARCH_RADIUS) {
        val x0 = max(0, cx - radius)
        val x1 = min(grid.dimX - 1, cx + radius)
        val y0 = max(0, cy - radius)
        val y1 = min(grid.dimY - 1, cy + radius)
        val z0 = max(0, cz - radius)
        val z1 = min(grid.dimZ - 1, cz + radius)
        found = scanGridRegion(
            grid, x0, x1, y0, y1, z0, z1, px, py, pz, stamp, stampId, k, found,
            bestDistSq, bestTri, bestU, bestV, bestW, closestOut,
        )
        val worstNeeded = if (found >= k) bestDistSq[k - 1] else Float.POSITIVE_INFINITY
        val shellDist = (radius + 0.5f) * cellSize
        if (found >= k && worstNeeded <= shellDist * shellDist) {
            return found
        }
    }

    if (found < k) {
        for (t in 0 until grid.triCount) {
            if (stamp[t] == stampId) continue
            stamp[t] = stampId
            found = testAndInsertTriangle(
                grid, t, px, py, pz, k, found, bestDistSq, bestTri, bestU, bestV, bestW, closestOut,
            )
        }
    }
    return found
}

@Suppress("LongParameterList")
private fun scanGridRegion(
    grid: ReferenceTriangleGrid,
    x0: Int,
    x1: Int,
    y0: Int,
    y1: Int,
    z0: Int,
    z1: Int,
    px: Float,
    py: Float,
    pz: Float,
    stamp: IntArray,
    stampId: Int,
    k: Int,
    initialFound: Int,
    bestDistSq: FloatArray,
    bestTri: IntArray,
    bestU: FloatArray,
    bestV: FloatArray,
    bestW: FloatArray,
    closestOut: FloatArray,
): Int {
    var found = initialFound
    for (z in z0..z1) {
        val zOff = z * grid.dimY * grid.dimX
        for (y in y0..y1) {
            val yzOff = zOff + y * grid.dimX
            for (x in x0..x1) {
                found = scanSingleCell(
                    grid, yzOff + x, px, py, pz, stamp, stampId, k, found,
                    bestDistSq, bestTri, bestU, bestV, bestW, closestOut,
                )
            }
        }
    }
    return found
}

@Suppress("LongParameterList")
private fun scanSingleCell(
    grid: ReferenceTriangleGrid,
    cellIdx: Int,
    px: Float,
    py: Float,
    pz: Float,
    stamp: IntArray,
    stampId: Int,
    k: Int,
    initialFound: Int,
    bestDistSq: FloatArray,
    bestTri: IntArray,
    bestU: FloatArray,
    bestV: FloatArray,
    bestW: FloatArray,
    closestOut: FloatArray,
): Int {
    var found = initialFound
    val start = grid.cellStarts[cellIdx]
    val end = grid.cellStarts[cellIdx + 1]
    for (entry in start until end) {
        val t = grid.cellTris[entry]
        if (stamp[t] == stampId) continue
        stamp[t] = stampId
        found = testAndInsertTriangle(
            grid, t, px, py, pz, k, found, bestDistSq, bestTri, bestU, bestV, bestW, closestOut,
        )
    }
    return found
}

@Suppress("LongParameterList")
private fun testAndInsertTriangle(
    grid: ReferenceTriangleGrid,
    tri: Int,
    px: Float,
    py: Float,
    pz: Float,
    k: Int,
    currentFound: Int,
    bestDistSq: FloatArray,
    bestTri: IntArray,
    bestU: FloatArray,
    bestV: FloatArray,
    bestW: FloatArray,
    out: FloatArray,
): Int {
    closestPointOnTriangle(grid, tri, px, py, pz, out)
    val dSq = out[0]
    if (currentFound >= k && dSq >= bestDistSq[k - 1]) return currentFound

    val newFound = min(currentFound + 1, k)
    var pos = newFound - 1
    while (pos > 0 && dSq < bestDistSq[pos - 1]) {
        bestDistSq[pos] = bestDistSq[pos - 1]
        bestTri[pos] = bestTri[pos - 1]
        bestU[pos] = bestU[pos - 1]
        bestV[pos] = bestV[pos - 1]
        bestW[pos] = bestW[pos - 1]
        pos--
    }
    bestDistSq[pos] = dSq
    bestTri[pos] = tri
    bestU[pos] = out[1]
    bestV[pos] = out[2]
    bestW[pos] = out[3]
    return newFound
}

/**
 * Computes the exact closest point on triangle [tri] to `(px, py, pz)` using Ericson's Voronoi
 * region projection, writing `[distSq, u, v, w]` into [out].
 */
@Suppress("ReturnCount", "CyclomaticComplexMethod", "LongMethod")
internal fun closestPointOnTriangle(
    grid: ReferenceTriangleGrid,
    tri: Int,
    px: Float,
    py: Float,
    pz: Float,
    out: FloatArray,
) {
    val verts = grid.refVerts
    val stride = grid.refStride
    val off = grid.refPosOff
    val aBase = grid.refIndices[tri * 3] * stride + off
    val bBase = grid.refIndices[tri * 3 + 1] * stride + off
    val cBase = grid.refIndices[tri * 3 + 2] * stride + off

    val ax = verts[aBase]; val ay = verts[aBase + 1]; val az = verts[aBase + 2]
    val abx = verts[bBase] - ax; val aby = verts[bBase + 1] - ay; val abz = verts[bBase + 2] - az
    val acx = verts[cBase] - ax; val acy = verts[cBase + 1] - ay; val acz = verts[cBase + 2] - az
    val apx = px - ax; val apy = py - ay; val apz = pz - az

    val d1 = abx * apx + aby * apy + abz * apz
    val d2 = acx * apx + acy * apy + acz * apz
    if (d1 <= 0f && d2 <= 0f) {
        writeClosest(ax, ay, az, px, py, pz, 1f, 0f, 0f, out)
        return
    }

    val bpx = px - verts[bBase]; val bpy = py - verts[bBase + 1]; val bpz = pz - verts[bBase + 2]
    val d3 = abx * bpx + aby * bpy + abz * bpz
    val d4 = acx * bpx + acy * bpy + acz * bpz
    if (d3 >= 0f && d4 <= d3) {
        writeClosest(verts[bBase], verts[bBase + 1], verts[bBase + 2], px, py, pz, 0f, 1f, 0f, out)
        return
    }

    val vc = d1 * d4 - d3 * d2
    if (vc <= 0f && d1 >= 0f && d3 <= 0f) {
        val v = d1 / (d1 - d3)
        writeClosest(ax + abx * v, ay + aby * v, az + abz * v, px, py, pz, 1f - v, v, 0f, out)
        return
    }

    val cpx = px - verts[cBase]; val cpy = py - verts[cBase + 1]; val cpz = pz - verts[cBase + 2]
    val d5 = abx * cpx + aby * cpy + abz * cpz
    val d6 = acx * cpx + acy * cpy + acz * cpz
    if (d6 >= 0f && d5 <= d6) {
        writeClosest(verts[cBase], verts[cBase + 1], verts[cBase + 2], px, py, pz, 0f, 0f, 1f, out)
        return
    }

    val vb = d5 * d2 - d1 * d6
    if (vb <= 0f && d2 >= 0f && d6 <= 0f) {
        val w = d2 / (d2 - d6)
        writeClosest(ax + acx * w, ay + acy * w, az + acz * w, px, py, pz, 1f - w, 0f, w, out)
        return
    }

    val va = d3 * d6 - d5 * d4
    if (va <= 0f && (d4 - d3) >= 0f && (d5 - d6) >= 0f) {
        val w = (d4 - d3) / ((d4 - d3) + (d5 - d6))
        val bx = verts[bBase]; val by = verts[bBase + 1]; val bz = verts[bBase + 2]
        writeClosest(
            bx + (verts[cBase] - bx) * w,
            by + (verts[cBase + 1] - by) * w,
            bz + (verts[cBase + 2] - bz) * w,
            px, py, pz, 0f, 1f - w, w, out,
        )
        return
    }

    val denom = 1f / (va + vb + vc)
    val v = vb * denom
    val w = vc * denom
    val u = 1f - v - w
    writeClosest(
        ax + abx * v + acx * w,
        ay + aby * v + acy * w,
        az + abz * v + acz * w,
        px, py, pz, u, v, w, out,
    )
}

@Suppress("LongParameterList")
private fun writeClosest(
    qx: Float,
    qy: Float,
    qz: Float,
    px: Float,
    py: Float,
    pz: Float,
    u: Float,
    v: Float,
    w: Float,
    out: FloatArray,
) {
    val dx = px - qx
    val dy = py - qy
    val dz = pz - qz
    out[0] = dx * dx + dy * dy + dz * dz
    out[1] = u
    out[2] = v
    out[3] = w
}

@Suppress("LongParameterList")
private fun accumulateTransferredWeights(
    reference: MeshGeometry,
    refJOff: Int,
    refWOff: Int,
    hits: Int,
    bestDistSq: FloatArray,
    bestTri: IntArray,
    bestU: FloatArray,
    bestV: FloatArray,
    bestW: FloatArray,
    falloffPower: Float,
    bucket: HashMap<Int, Float>,
) {
    bucket.clear()
    if (hits <= 0) return
    val minDist = sqrt(bestDistSq[0])
    val cutoffSq = (minDist * NEIGHBOR_CUTOFF_MULT + DIST_EPS) * (minDist * NEIGHBOR_CUTOFF_MULT + DIST_EPS)
    val refVerts = reference.vertices
    val refStride = reference.format.strideFloats
    val refIndices = reference.indices

    val limit = if (minDist <= EXACT_HIT_EPS) 1 else hits
    var h = 0
    while (h < limit && (h == 0 || bestDistSq[h] <= cutoffSq)) {
        val tri = bestTri[h]
        val dist = sqrt(bestDistSq[h])
        val triWeight = if (minDist <= EXACT_HIT_EPS) {
            1f
        } else {
            1f / (dist.toDouble().pow(falloffPower.toDouble()).toFloat() + DIST_EPS)
        }
        val i0 = refIndices[tri * 3]
        val i1 = refIndices[tri * 3 + 1]
        val i2 = refIndices[tri * 3 + 2]
        addVertexSkin(refVerts, i0 * refStride, refJOff, refWOff, bestU[h] * triWeight, bucket)
        addVertexSkin(refVerts, i1 * refStride, refJOff, refWOff, bestV[h] * triWeight, bucket)
        addVertexSkin(refVerts, i2 * refStride, refJOff, refWOff, bestW[h] * triWeight, bucket)
        h++
    }
}

private fun addVertexSkin(
    verts: FloatArray,
    base: Int,
    jOff: Int,
    wOff: Int,
    scale: Float,
    bucket: HashMap<Int, Float>,
) {
    if (scale <= 0f) return
    for (s in 0 until SKIN_SLOTS) {
        val w = verts[base + wOff + s]
        if (w.isFinite() && w > 0f) {
            val j = verts[base + jOff + s].toRawBits()
            bucket[j] = (bucket[j] ?: 0f) + w * scale
        }
    }
}

private fun writeNormalizedTopInfluences(
    outVerts: FloatArray,
    dstBase: Int,
    jOff: Int,
    wOff: Int,
    bucket: Map<Int, Float>,
    maxInfluences: Int,
) {
    val topJoints = IntArray(SKIN_SLOTS)
    val topWeights = FloatArray(SKIN_SLOTS)
    var count = 0
    for ((j, w) in bucket) {
        if (w.isFinite() && w > 0f) {
            count = insertTopInfluence(topJoints, topWeights, count, maxInfluences, j, w)
        }
    }
    normalizeInfluenceArrays(topJoints, topWeights, count)
    for (s in 0 until SKIN_SLOTS) {
        outVerts[dstBase + jOff + s] = Float.fromBits(topJoints[s])
        outVerts[dstBase + wOff + s] = topWeights[s]
    }
}

private fun insertTopInfluence(
    topJoints: IntArray,
    topWeights: FloatArray,
    currentCount: Int,
    maxInfluences: Int,
    joint: Int,
    weight: Float,
): Int {
    val canAppend = currentCount < maxInfluences
    if (!canAppend && weight <= topWeights[maxInfluences - 1]) return currentCount
    val nextCount = if (canAppend) currentCount + 1 else maxInfluences
    var pos = nextCount - 1
    while (pos > 0 && weight > topWeights[pos - 1]) {
        topWeights[pos] = topWeights[pos - 1]
        topJoints[pos] = topJoints[pos - 1]
        pos--
    }
    topWeights[pos] = weight
    topJoints[pos] = joint
    return nextCount
}

private fun normalizeInfluenceArrays(topJoints: IntArray, topWeights: FloatArray, count: Int) {
    var sum = 0f
    for (s in 0 until count) sum += topWeights[s]
    if (sum > DIST_EPS) {
        val inv = 1f / sum
        for (s in 0 until count) topWeights[s] *= inv
    } else {
        topJoints[0] = 0
        topWeights[0] = 1f
        for (s in 1 until SKIN_SLOTS) {
            topJoints[s] = 0
            topWeights[s] = 0f
        }
    }
}

private fun normalizeWeightMapInPlace(map: HashMap<Int, Float>) {
    var sum = 0f
    for (w in map.values) if (w.isFinite() && w > 0f) sum += w
    if (sum <= DIST_EPS) {
        map.clear()
        map[0] = 1f
        return
    }
    val inv = 1f / sum
    for (k in map.keys.toList()) {
        map[k] = (map[k] ?: 0f) * inv
    }
}

private fun trimAndNormalizeWeightMapInPlace(map: HashMap<Int, Float>, maxInfluences: Int) {
    if (map.size > maxInfluences) {
        val top = map.entries.sortedByDescending { it.value }.take(maxInfluences)
        map.clear()
        for ((k, v) in top) {
            if (v > 0f) map[k] = v
        }
    }
    normalizeWeightMapInPlace(map)
}

private fun buildCanonicalAdjacency(canonCount: Int, weldedIndices: IntArray): Array<IntArray> {
    val sets = Array(canonCount) { HashSet<Int>(8) }
    val triCount = weldedIndices.size / 3
    for (t in 0 until triCount) {
        val a = weldedIndices[t * 3]
        val b = weldedIndices[t * 3 + 1]
        val c = weldedIndices[t * 3 + 2]
        if (a != b) {
            sets[a].add(b)
            sets[b].add(a)
        }
        if (b != c) {
            sets[b].add(c)
            sets[c].add(b)
        }
        if (c != a) {
            sets[c].add(a)
            sets[a].add(c)
        }
    }
    return Array(canonCount) { sets[it].toIntArray() }
}

private const val SKIN_SLOTS = 4
private const val DEFAULT_SEAM_TOLERANCE = 1e-4f
private const val MAX_GRID_DIM = 32
private const val MAX_SEARCH_RADIUS = 3
private const val GRID_EPS = 1e-5f
private const val DIST_EPS = 1e-6f
private const val EXACT_HIT_EPS = 1e-5f
private const val NEIGHBOR_CUTOFF_MULT = 2.0f
