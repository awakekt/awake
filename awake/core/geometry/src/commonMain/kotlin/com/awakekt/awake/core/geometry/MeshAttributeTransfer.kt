/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("TooManyFunctions", "MatchingDeclarationName")

package com.awakekt.awake.core.geometry

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Transfers texture coordinates ([VertexSemantic.Uv]) — and smooth vertex normals
 * ([VertexSemantic.Normal]) when absent or uninitialized — from [source] onto this [MeshGeometry]
 * using closest-point-on-triangle barycentric projection.
 *
 * Designed for remeshed or Catmull-Clark subdivided geometry (for example output from
 * [MeshQuadrangulator] or [MeshRemesher]) that carries positions and triangle topology without
 * UVs. Face-normal similarity weighted by [normalWeight] prevents thin front/back shells from
 * matching opposite-facing triangles, and when [preserveSeams] is `true`, each triangle corner is
 * nudged slightly toward its face centroid during source-triangle selection and split cleanly
 * whenever incident triangles fall on distinct UV islands so UV seams never smear across the atlas.
 *
 * The resulting mesh upgrades its [VertexFormat] cleanly (for example to
 * [VertexFormat.PositionNormalColorUv] when starting from color-carrying static layouts) so it
 * chains directly into [transferSkinWeights].
 *
 * @param source Reference [MeshGeometry] providing source positions and UVs (and optional normals).
 * @param normalWeight Penalty multiplier applied to `(1 - dot(targetNormal, sourceNormal))^2`
 *   during closest-triangle selection (`>= 0`, defaults to `0.01f`).
 * @param preserveSeams When `true`, uses per-corner centroid nudging and automatic vertex splitting
 *   along UV discontinuities so UV islands stay cleanly separated.
 * @return New [MeshGeometry] carrying transferred UVs and smooth normals.
 */
fun MeshGeometry.transferUvs(
    source: MeshGeometry,
    normalWeight: Float = DEFAULT_NORMAL_WEIGHT,
    preserveSeams: Boolean = true,
): MeshGeometry {
    require(normalWeight.isFinite() && normalWeight >= 0f) {
        "normalWeight must be finite and >= 0, got $normalWeight."
    }
    val srcPosOff = source.format.floatOffsetOf(VertexSemantic.Position)
    val srcUvOff = source.format.floatOffsetOf(VertexSemantic.Uv)
    require(srcPosOff >= 0 && srcUvOff >= 0) {
        "Source mesh must carry Position and Uv attributes."
    }
    require(source.indices.size >= 3) { "Source mesh must contain at least one triangle." }

    val tgtPosOff = format.floatOffsetOf(VertexSemantic.Position)
    require(tgtPosOff >= 0) { "Target mesh must carry a Position attribute." }

    val outFormat = ensureNormalAndUvFormat(format)
    val baseVerts = copyAttributesToFormat(this, outFormat)
    val vertCount = baseVerts.size / outFormat.strideFloats
    if (vertCount == 0 || indices.size < 3) {
        return MeshGeometry(baseVerts, indices.copyOf(), outFormat)
    }

    val ctx = buildAttributeTransferContext(this, source, outFormat, baseVerts, srcPosOff, srcUvOff, normalWeight)
    return if (preserveSeams) {
        transferSeamPreserving(this, ctx)
    } else {
        transferPerVertex(this, ctx)
    }
}

private class AttributeTransferContext(
    val source: MeshGeometry,
    val srcUvOff: Int,
    val srcNormOff: Int,
    val srcHasValidNormals: Boolean,
    val srcGrid: ReferenceTriangleGrid,
    val srcTriNormals: FloatArray,
    val outFormat: VertexFormat,
    val baseVerts: FloatArray,
    val tgtPosOff: Int,
    val tgtNormOff: Int,
    val tgtUvOff: Int,
    val writeNormals: Boolean,
    val tgtSmoothNormals: FloatArray,
    val tgtTriNormals: FloatArray,
    val normalWeight: Float,
    val stamp: IntArray,
    val closestOut: FloatArray,
    var stampCounter: Int = 0,
) {
    fun nextStamp(): Int = ++stampCounter
}

@Suppress("LongParameterList")
private fun buildAttributeTransferContext(
    target: MeshGeometry,
    source: MeshGeometry,
    outFormat: VertexFormat,
    baseVerts: FloatArray,
    srcPosOff: Int,
    srcUvOff: Int,
    normalWeight: Float,
): AttributeTransferContext {
    val srcStride = source.format.strideFloats
    val srcNormOff = source.format.floatOffsetOf(VertexSemantic.Normal)
    val srcHasValidNormals = srcNormOff >= 0 && hasValidNormals(source.vertices, srcStride, srcNormOff)
    val srcGrid = buildReferenceTriangleGrid(source, srcPosOff)
    val srcTriNormals = computeTriangleFaceNormals(source.vertices, srcStride, srcPosOff, source.indices)

    val outStride = outFormat.strideFloats
    val outPosOff = outFormat.floatOffsetOf(VertexSemantic.Position)
    val outNormOff = outFormat.floatOffsetOf(VertexSemantic.Normal)
    val outUvOff = outFormat.floatOffsetOf(VertexSemantic.Uv)
    val tgtNormOff = target.format.floatOffsetOf(VertexSemantic.Normal)
    val writeNormals = tgtNormOff < 0 || !hasValidNormals(target.vertices, target.format.strideFloats, tgtNormOff)

    val tgtSmoothNormals = computeSmoothVertexNormals(baseVerts, outStride, outPosOff, target.indices)
    val tgtTriNormals = computeTriangleFaceNormals(baseVerts, outStride, outPosOff, target.indices)

    return AttributeTransferContext(
        source = source,
        srcUvOff = srcUvOff,
        srcNormOff = srcNormOff,
        srcHasValidNormals = srcHasValidNormals,
        srcGrid = srcGrid,
        srcTriNormals = srcTriNormals,
        outFormat = outFormat,
        baseVerts = baseVerts,
        tgtPosOff = outPosOff,
        tgtNormOff = outNormOff,
        tgtUvOff = outUvOff,
        writeNormals = writeNormals,
        tgtSmoothNormals = tgtSmoothNormals,
        tgtTriNormals = tgtTriNormals,
        normalWeight = normalWeight,
        stamp = IntArray(srcGrid.triCount),
        closestOut = FloatArray(4),
    )
}

private fun transferPerVertex(target: MeshGeometry, ctx: AttributeTransferContext): MeshGeometry {
    val stride = ctx.outFormat.strideFloats
    val vertCount = ctx.baseVerts.size / stride
    val outVerts = ctx.baseVerts
    val sampleOut = FloatArray(5)

    for (v in 0 until vertCount) {
        val base = v * stride
        val px = outVerts[base + ctx.tgtPosOff]
        val py = outVerts[base + ctx.tgtPosOff + 1]
        val pz = outVerts[base + ctx.tgtPosOff + 2]
        val qnx: Float
        val qny: Float
        val qnz: Float
        if (ctx.writeNormals) {
            qnx = ctx.tgtSmoothNormals[v * 3]
            qny = ctx.tgtSmoothNormals[v * 3 + 1]
            qnz = ctx.tgtSmoothNormals[v * 3 + 2]
        } else {
            qnx = outVerts[base + ctx.tgtNormOff]
            qny = outVerts[base + ctx.tgtNormOff + 1]
            qnz = outVerts[base + ctx.tgtNormOff + 2]
        }
        val bestTri = queryBestSourceTriangle(ctx, px, py, pz, qnx, qny, qnz)
        evaluateSourceAttributes(ctx, bestTri, px, py, pz, v, sampleOut)
        outVerts[base + ctx.tgtUvOff] = sampleOut[0]
        outVerts[base + ctx.tgtUvOff + 1] = sampleOut[1]
        if (ctx.writeNormals) {
            outVerts[base + ctx.tgtNormOff] = sampleOut[2]
            outVerts[base + ctx.tgtNormOff + 1] = sampleOut[3]
            outVerts[base + ctx.tgtNormOff + 2] = sampleOut[4]
        }
    }
    return MeshGeometry(outVerts, target.indices.copyOf(), ctx.outFormat)
}

private fun transferSeamPreserving(target: MeshGeometry, ctx: AttributeTransferContext): MeshGeometry {
    val stride = ctx.outFormat.strideFloats
    val origVertCount = ctx.baseVerts.size / stride
    val triCount = target.indices.size / 3
    val outIndices = target.indices.copyOf()
    val state = SeamSplitState(ctx.baseVerts, stride, origVertCount)
    val sampleOut = FloatArray(5)

    for (t in 0 until triCount) {
        processTriangleCorners(target.indices, t, ctx, state, outIndices, sampleOut)
    }

    populateUnvisitedVertices(ctx, state, sampleOut)
    val finalVerts = state.finalizeVertices(ctx.tgtUvOff, ctx.tgtNormOff, ctx.writeNormals)
    return MeshGeometry(finalVerts, outIndices, ctx.outFormat)
}

@Suppress("LongParameterList")
private fun processTriangleCorners(
    indices: IntArray,
    tri: Int,
    ctx: AttributeTransferContext,
    state: SeamSplitState,
    outIndices: IntArray,
    sampleOut: FloatArray,
) {
    val stride = ctx.outFormat.strideFloats
    val posOff = ctx.tgtPosOff
    val verts = ctx.baseVerts
    val i0 = indices[tri * 3]
    val i1 = indices[tri * 3 + 1]
    val i2 = indices[tri * 3 + 2]

    val b0 = i0 * stride + posOff
    val b1 = i1 * stride + posOff
    val b2 = i2 * stride + posOff
    val cx = (verts[b0] + verts[b1] + verts[b2]) * THIRD
    val cy = (verts[b0 + 1] + verts[b1 + 1] + verts[b2 + 1]) * THIRD
    val cz = (verts[b0 + 2] + verts[b1 + 2] + verts[b2 + 2]) * THIRD

    val fnx = ctx.tgtTriNormals[tri * 3]
    val fny = ctx.tgtTriNormals[tri * 3 + 1]
    val fnz = ctx.tgtTriNormals[tri * 3 + 2]

    for (c in 0 until 3) {
        val vIdx = indices[tri * 3 + c]
        val vb = vIdx * stride + posOff
        val px = verts[vb]
        val py = verts[vb + 1]
        val pz = verts[vb + 2]
        val qx = px + SEAM_CENTROID_NUDGE * (cx - px)
        val qy = py + SEAM_CENTROID_NUDGE * (cy - py)
        val qz = pz + SEAM_CENTROID_NUDGE * (cz - pz)
        val bestTri = queryBestSourceTriangle(ctx, qx, qy, qz, fnx, fny, fnz)
        evaluateSourceAttributes(ctx, bestTri, px, py, pz, vIdx, sampleOut)
        val assigned = state.assignCorner(
            origVertex = vIdx,
            u = sampleOut[0],
            v = sampleOut[1],
            nx = sampleOut[2],
            ny = sampleOut[3],
            nz = sampleOut[4],
        )
        outIndices[tri * 3 + c] = assigned
    }
}

private fun populateUnvisitedVertices(
    ctx: AttributeTransferContext,
    state: SeamSplitState,
    sampleOut: FloatArray,
) {
    val stride = ctx.outFormat.strideFloats
    for (v in 0 until state.origVertCount) {
        if (state.isAssigned(v)) continue
        val base = v * stride
        val px = ctx.baseVerts[base + ctx.tgtPosOff]
        val py = ctx.baseVerts[base + ctx.tgtPosOff + 1]
        val pz = ctx.baseVerts[base + ctx.tgtPosOff + 2]
        val bestTri = queryBestSourceTriangle(
            ctx,
            px,
            py,
            pz,
            ctx.tgtSmoothNormals[v * 3],
            ctx.tgtSmoothNormals[v * 3 + 1],
            ctx.tgtSmoothNormals[v * 3 + 2],
        )
        evaluateSourceAttributes(ctx, bestTri, px, py, pz, v, sampleOut)
        state.assignCorner(v, sampleOut[0], sampleOut[1], sampleOut[2], sampleOut[3], sampleOut[4])
    }
}

private class SeamSplitState(
    private val baseVerts: FloatArray,
    private val stride: Int,
    val origVertCount: Int,
) {
    private var vertCount = origVertCount
    private var vertBuffer = baseVerts.copyOf()
    private var uvSumU = FloatArray(origVertCount)
    private var uvSumV = FloatArray(origVertCount)
    private var normSumX = FloatArray(origVertCount)
    private var normSumY = FloatArray(origVertCount)
    private var normSumZ = FloatArray(origVertCount)
    private var hitCount = IntArray(origVertCount)
    private var nextVariant = IntArray(origVertCount) { -1 }

    fun isAssigned(v: Int): Boolean = hitCount[v] > 0

    @Suppress("LongParameterList")
    fun assignCorner(origVertex: Int, u: Float, v: Float, nx: Float, ny: Float, nz: Float): Int {
        var targetSlot = -1
        if (hitCount[origVertex] == 0) {
            targetSlot = origVertex
        } else {
            var cur = origVertex
            var prev = origVertex
            while (cur != -1) {
                val inv = 1f / hitCount[cur]
                val meanU = uvSumU[cur] * inv
                val meanV = uvSumV[cur] * inv
                if (abs(meanU - u) <= UV_SEAM_MERGE_EPS && abs(meanV - v) <= UV_SEAM_MERGE_EPS) {
                    targetSlot = cur
                    break
                }
                prev = cur
                cur = nextVariant[cur]
            }
            if (targetSlot == -1) {
                val splitIdx = allocateSplitVertex(origVertex)
                nextVariant[prev] = splitIdx
                targetSlot = splitIdx
            }
        }
        accumulateSlot(targetSlot, u, v, nx, ny, nz)
        return targetSlot
    }

    fun finalizeVertices(uvOff: Int, normOff: Int, writeNormals: Boolean): FloatArray {
        val out = vertBuffer.copyOf(vertCount * stride)
        for (i in 0 until vertCount) {
            val count = hitCount[i]
            if (count <= 0) continue
            val inv = 1f / count
            val base = i * stride
            out[base + uvOff] = uvSumU[i] * inv
            out[base + uvOff + 1] = uvSumV[i] * inv
            if (writeNormals) {
                val nx = normSumX[i]
                val ny = normSumY[i]
                val nz = normSumZ[i]
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                if (len > ATTR_NORM_EPS) {
                    out[base + normOff] = nx / len
                    out[base + normOff + 1] = ny / len
                    out[base + normOff + 2] = nz / len
                } else {
                    out[base + normOff] = 0f
                    out[base + normOff + 1] = 1f
                    out[base + normOff + 2] = 0f
                }
            }
        }
        return out
    }

    @Suppress("LongParameterList")
    private fun accumulateSlot(idx: Int, u: Float, v: Float, nx: Float, ny: Float, nz: Float) {
        uvSumU[idx] += u
        uvSumV[idx] += v
        normSumX[idx] += nx
        normSumY[idx] += ny
        normSumZ[idx] += nz
        hitCount[idx]++
    }

    private fun allocateSplitVertex(origVertex: Int): Int {
        val idx = vertCount++
        if (idx >= hitCount.size) growCapacity()
        val srcBase = origVertex * stride
        val dstBase = idx * stride
        baseVerts.copyInto(vertBuffer, destinationOffset = dstBase, startIndex = srcBase, endIndex = srcBase + stride)
        nextVariant[idx] = -1
        return idx
    }

    private fun growCapacity() {
        val nextCap = max(hitCount.size * 2, vertCount + 16)
        vertBuffer = vertBuffer.copyOf(nextCap * stride)
        uvSumU = uvSumU.copyOf(nextCap)
        uvSumV = uvSumV.copyOf(nextCap)
        normSumX = normSumX.copyOf(nextCap)
        normSumY = normSumY.copyOf(nextCap)
        normSumZ = normSumZ.copyOf(nextCap)
        hitCount = hitCount.copyOf(nextCap)
        val oldSize = nextVariant.size
        nextVariant = nextVariant.copyOf(nextCap)
        for (i in oldSize until nextCap) nextVariant[i] = -1
    }
}

@Suppress("LongParameterList")
private fun queryBestSourceTriangle(
    ctx: AttributeTransferContext,
    qx: Float,
    qy: Float,
    qz: Float,
    nx: Float,
    ny: Float,
    nz: Float,
): Int {
    val grid = ctx.srcGrid
    val stampId = ctx.nextStamp()
    val hasNormal = nx * nx + ny * ny + nz * nz > ATTR_NORM_EPS * ATTR_NORM_EPS
    val cx = floor((qx - grid.minX) * grid.invCellSize).toInt().coerceIn(0, grid.dimX - 1)
    val cy = floor((qy - grid.minY) * grid.invCellSize).toInt().coerceIn(0, grid.dimY - 1)
    val cz = floor((qz - grid.minZ) * grid.invCellSize).toInt().coerceIn(0, grid.dimZ - 1)
    val cellSize = 1f / grid.invCellSize

    var bestTri = -1
    var bestScore = Float.POSITIVE_INFINITY
    var earlyExit = false

    for (radius in 0..ATTR_MAX_SEARCH_RADIUS) {
        val x0 = max(0, cx - radius)
        val x1 = min(grid.dimX - 1, cx + radius)
        val y0 = max(0, cy - radius)
        val y1 = min(grid.dimY - 1, cy + radius)
        val z0 = max(0, cz - radius)
        val z1 = min(grid.dimZ - 1, cz + radius)
        val result = scanAttrGridRegion(ctx, x0, x1, y0, y1, z0, z1, qx, qy, qz, nx, ny, nz, hasNormal, stampId, bestTri, bestScore)
        bestTri = result.bestTri
        bestScore = result.bestScore
        val shellDist = radius * cellSize
        val guaranteed = bestTri >= 0 && ((radius == 0 && bestScore == 0f) || (radius >= 1 && bestScore <= shellDist * shellDist))
        if (guaranteed) {
            earlyExit = true
            break
        }
    }

    if (!earlyExit) {
        for (t in 0 until grid.triCount) {
            if (ctx.stamp[t] == stampId) continue
            ctx.stamp[t] = stampId
            val score = scoreSourceTriangle(ctx, t, qx, qy, qz, nx, ny, nz, hasNormal)
            if (score < bestScore) {
                bestScore = score
                bestTri = t
            }
        }
    }
    return if (bestTri >= 0) bestTri else 0
}

private class BestTriResult(val bestTri: Int, val bestScore: Float)

@Suppress("LongParameterList", "NestedBlockDepth")
private fun scanAttrGridRegion(
    ctx: AttributeTransferContext,
    x0: Int,
    x1: Int,
    y0: Int,
    y1: Int,
    z0: Int,
    z1: Int,
    qx: Float,
    qy: Float,
    qz: Float,
    nx: Float,
    ny: Float,
    nz: Float,
    hasNormal: Boolean,
    stampId: Int,
    initialBestTri: Int,
    initialBestScore: Float,
): BestTriResult {
    val grid = ctx.srcGrid
    var bestTri = initialBestTri
    var bestScore = initialBestScore
    for (z in z0..z1) {
        val zOff = z * grid.dimY * grid.dimX
        for (y in y0..y1) {
            val yzOff = zOff + y * grid.dimX
            for (x in x0..x1) {
                val cellIdx = yzOff + x
                val start = grid.cellStarts[cellIdx]
                val end = grid.cellStarts[cellIdx + 1]
                for (entry in start until end) {
                    val t = grid.cellTris[entry]
                    if (ctx.stamp[t] == stampId) continue
                    ctx.stamp[t] = stampId
                    val score = scoreSourceTriangle(ctx, t, qx, qy, qz, nx, ny, nz, hasNormal)
                    if (score < bestScore) {
                        bestScore = score
                        bestTri = t
                    }
                }
            }
        }
    }
    return BestTriResult(bestTri, bestScore)
}

@Suppress("LongParameterList")
private fun scoreSourceTriangle(
    ctx: AttributeTransferContext,
    tri: Int,
    qx: Float,
    qy: Float,
    qz: Float,
    nx: Float,
    ny: Float,
    nz: Float,
    hasNormal: Boolean,
): Float {
    closestPointOnTriangle(ctx.srcGrid, tri, qx, qy, qz, ctx.closestOut)
    var score = ctx.closestOut[0]
    if (hasNormal && ctx.normalWeight > 0f) {
        val nBase = tri * 3
        val snx = ctx.srcTriNormals[nBase]
        val sny = ctx.srcTriNormals[nBase + 1]
        val snz = ctx.srcTriNormals[nBase + 2]
        if (snx != 0f || sny != 0f || snz != 0f) {
            val dot = (nx * snx + ny * sny + nz * snz).coerceIn(-1f, 1f)
            val diff = 1f - dot
            score += ctx.normalWeight * diff * diff
        }
    }
    return score
}

@Suppress("LongParameterList")
private fun evaluateSourceAttributes(
    ctx: AttributeTransferContext,
    tri: Int,
    px: Float,
    py: Float,
    pz: Float,
    origVertex: Int,
    out: FloatArray,
) {
    closestPointOnTriangle(ctx.srcGrid, tri, px, py, pz, ctx.closestOut)
    val u = ctx.closestOut[1]
    val v = ctx.closestOut[2]
    val w = ctx.closestOut[3]

    val srcVerts = ctx.source.vertices
    val srcStride = ctx.source.format.strideFloats
    val srcIndices = ctx.source.indices
    val b0 = srcIndices[tri * 3] * srcStride
    val b1 = srcIndices[tri * 3 + 1] * srcStride
    val b2 = srcIndices[tri * 3 + 2] * srcStride

    val uvOff = ctx.srcUvOff
    out[0] = u * srcVerts[b0 + uvOff] + v * srcVerts[b1 + uvOff] + w * srcVerts[b2 + uvOff]
    out[1] = u * srcVerts[b0 + uvOff + 1] + v * srcVerts[b1 + uvOff + 1] + w * srcVerts[b2 + uvOff + 1]

    if (ctx.writeNormals) {
        writeInterpolatedNormal(ctx, srcVerts, b0, b1, b2, u, v, w, origVertex, out)
    }
}

@Suppress("LongParameterList")
private fun writeInterpolatedNormal(
    ctx: AttributeTransferContext,
    srcVerts: FloatArray,
    b0: Int,
    b1: Int,
    b2: Int,
    u: Float,
    v: Float,
    w: Float,
    origVertex: Int,
    out: FloatArray,
) {
    if (ctx.srcHasValidNormals) {
        val nOff = ctx.srcNormOff
        val nx = u * srcVerts[b0 + nOff] + v * srcVerts[b1 + nOff] + w * srcVerts[b2 + nOff]
        val ny = u * srcVerts[b0 + nOff + 1] + v * srcVerts[b1 + nOff + 1] + w * srcVerts[b2 + nOff + 1]
        val nz = u * srcVerts[b0 + nOff + 2] + v * srcVerts[b1 + nOff + 2] + w * srcVerts[b2 + nOff + 2]
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len > ATTR_NORM_EPS) {
            out[2] = nx / len
            out[3] = ny / len
            out[4] = nz / len
            return
        }
    }
    out[2] = ctx.tgtSmoothNormals[origVertex * 3]
    out[3] = ctx.tgtSmoothNormals[origVertex * 3 + 1]
    out[4] = ctx.tgtSmoothNormals[origVertex * 3 + 2]
}

private fun ensureNormalAndUvFormat(format: VertexFormat): VertexFormat {
    val hasNormal = format.floatOffsetOf(VertexSemantic.Normal) >= 0
    val hasUv = format.floatOffsetOf(VertexSemantic.Uv) >= 0
    if (hasNormal && hasUv) return format
    return when (format) {
        VertexFormat.PositionColorUv,
        VertexFormat.PositionColor,
        VertexFormat.PositionNormalColor,
        -> VertexFormat.PositionNormalColorUv
        VertexFormat.PositionNormalColorSkin -> VertexFormat.PositionNormalColorUvSkin
        else -> {
            val attrs = ArrayList(format.attributes)
            var nextLoc = (attrs.maxOfOrNull { it.location } ?: -1) + 1
            if (!hasNormal) {
                attrs += VertexAttribute(VertexSemantic.Normal, GpuDataShape.Vec3, location = nextLoc++)
            }
            if (!hasUv) {
                attrs += VertexAttribute(VertexSemantic.Uv, GpuDataShape.Vec2, location = nextLoc)
            }
            VertexFormat(attrs)
        }
    }
}

private fun hasValidNormals(verts: FloatArray, stride: Int, normOff: Int): Boolean {
    val vertCount = verts.size / stride
    for (v in 0 until vertCount) {
        val base = v * stride + normOff
        val nx = verts[base]
        val ny = verts[base + 1]
        val nz = verts[base + 2]
        if (nx * nx + ny * ny + nz * nz > ATTR_NORM_EPS * ATTR_NORM_EPS) return true
    }
    return false
}

private fun computeTriangleFaceNormals(
    verts: FloatArray,
    stride: Int,
    posOff: Int,
    indices: IntArray,
): FloatArray {
    val triCount = indices.size / 3
    val normals = FloatArray(triCount * 3)
    for (t in 0 until triCount) {
        val a = indices[t * 3] * stride + posOff
        val b = indices[t * 3 + 1] * stride + posOff
        val c = indices[t * 3 + 2] * stride + posOff
        val e1x = verts[b] - verts[a]
        val e1y = verts[b + 1] - verts[a + 1]
        val e1z = verts[b + 2] - verts[a + 2]
        val e2x = verts[c] - verts[a]
        val e2y = verts[c + 1] - verts[a + 1]
        val e2z = verts[c + 2] - verts[a + 2]
        val nx = e1y * e2z - e1z * e2y
        val ny = e1z * e2x - e1x * e2z
        val nz = e1x * e2y - e1y * e2x
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len > ATTR_NORM_EPS) {
            normals[t * 3] = nx / len
            normals[t * 3 + 1] = ny / len
            normals[t * 3 + 2] = nz / len
        }
    }
    return normals
}

private fun computeSmoothVertexNormals(
    verts: FloatArray,
    stride: Int,
    posOff: Int,
    indices: IntArray,
): FloatArray {
    val vertCount = verts.size / stride
    val accum = FloatArray(vertCount * 3)
    val triCount = indices.size / 3
    for (t in 0 until triCount) {
        val i0 = indices[t * 3]
        val i1 = indices[t * 3 + 1]
        val i2 = indices[t * 3 + 2]
        val a = i0 * stride + posOff
        val b = i1 * stride + posOff
        val c = i2 * stride + posOff
        val e1x = verts[b] - verts[a]
        val e1y = verts[b + 1] - verts[a + 1]
        val e1z = verts[b + 2] - verts[a + 2]
        val e2x = verts[c] - verts[a]
        val e2y = verts[c + 1] - verts[a + 1]
        val e2z = verts[c + 2] - verts[a + 2]
        val nx = e1y * e2z - e1z * e2y
        val ny = e1z * e2x - e1x * e2z
        val nz = e1x * e2y - e1y * e2x
        accum[i0 * 3] += nx; accum[i0 * 3 + 1] += ny; accum[i0 * 3 + 2] += nz
        accum[i1 * 3] += nx; accum[i1 * 3 + 1] += ny; accum[i1 * 3 + 2] += nz
        accum[i2 * 3] += nx; accum[i2 * 3 + 1] += ny; accum[i2 * 3 + 2] += nz
    }
    for (v in 0 until vertCount) {
        val nx = accum[v * 3]
        val ny = accum[v * 3 + 1]
        val nz = accum[v * 3 + 2]
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len > ATTR_NORM_EPS) {
            accum[v * 3] = nx / len
            accum[v * 3 + 1] = ny / len
            accum[v * 3 + 2] = nz / len
        } else {
            accum[v * 3] = 0f
            accum[v * 3 + 1] = 1f
            accum[v * 3 + 2] = 0f
        }
    }
    return accum
}

private const val DEFAULT_NORMAL_WEIGHT = 0.01f
private const val SEAM_CENTROID_NUDGE = 0.02f
private const val UV_SEAM_MERGE_EPS = 0.02f
private const val ATTR_MAX_SEARCH_RADIUS = 3
private const val ATTR_NORM_EPS = 1e-6f
private const val THIRD = 1f / 3f
