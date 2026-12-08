/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("TooManyFunctions")

package com.awakekt.awake.core.geometry

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Recomputes area-weighted smooth vertex normals from triangle positions and writes them into the
 * [VertexSemantic.Normal] attribute of a new [MeshGeometry]. Returns this mesh unchanged when the
 * format carries no [VertexSemantic.Normal] attribute.
 *
 * @return New [MeshGeometry] with unit-length area-weighted vertex normals.
 */
fun MeshGeometry.recomputeNormals(): MeshGeometry {
    val posOff = format.floatOffsetOf(VertexSemantic.Position)
    val normOff = format.floatOffsetOf(VertexSemantic.Normal)
    if (posOff < 0 || normOff < 0) return this

    val stride = format.strideFloats
    val vertCount = vertices.size / stride
    val accum = FloatArray(vertCount * 3)
    val triCount = indices.size / 3
    for (t in 0 until triCount) {
        val i0 = indices[t * 3]
        val i1 = indices[t * 3 + 1]
        val i2 = indices[t * 3 + 2]
        accumulateFaceNormal(vertices, stride, posOff, i0, i1, i2, accum)
    }

    val out = vertices.copyOf()
    for (v in 0 until vertCount) {
        val nx = accum[v * 3]
        val ny = accum[v * 3 + 1]
        val nz = accum[v * 3 + 2]
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        val dst = v * stride + normOff
        if (len > NORM_EPS) {
            out[dst] = nx / len
            out[dst + 1] = ny / len
            out[dst + 2] = nz / len
        } else {
            out[dst] = 0f
            out[dst + 1] = 1f
            out[dst + 2] = 0f
        }
    }
    return MeshGeometry(out, indices.copyOf(), format)
}

/**
 * Computes Gram-Schmidt orthogonal vertex tangents `(tx, ty, tz, handedness)` from
 * [VertexSemantic.Position], [VertexSemantic.Normal], and [VertexSemantic.Uv], writing them into
 * [VertexSemantic.Tangent]. Returns this mesh unchanged if any required attribute is absent.
 *
 * @return New [MeshGeometry] with populated unit tangents and handedness (`+1` or `-1`).
 */
fun MeshGeometry.computeTangents(): MeshGeometry {
    val posOff = format.floatOffsetOf(VertexSemantic.Position)
    val normOff = format.floatOffsetOf(VertexSemantic.Normal)
    val uvOff = format.floatOffsetOf(VertexSemantic.Uv)
    val tanOff = format.floatOffsetOf(VertexSemantic.Tangent)
    val hasInputs = posOff >= 0 && normOff >= 0 && uvOff >= 0
    if (!hasInputs || tanOff < 0) return this

    val stride = format.strideFloats
    val vertCount = vertices.size / stride
    val tan1 = FloatArray(vertCount * 3)
    val tan2 = FloatArray(vertCount * 3)
    val triCount = indices.size / 3
    for (t in 0 until triCount) {
        accumulateTriangleTangent(vertices, indices, t, stride, posOff, uvOff, tan1, tan2)
    }

    val out = vertices.copyOf()
    for (v in 0 until vertCount) {
        writeOrthogonalTangent(out, v, stride, normOff, tanOff, tan1, tan2)
    }
    return MeshGeometry(out, indices.copyOf(), format)
}

/**
 * Unifies triangle winding across each connected component via BFS edge traversal so neighboring
 * triangles traverse every shared edge in opposite directions, eliminating [MeshProblem.Kind.Winding]
 * faults.
 *
 * @return New [MeshGeometry] with consistent per-component triangle winding.
 */
fun MeshGeometry.fixWinding(): MeshGeometry {
    val triCount = indices.size / 3
    if (triCount <= 1) return this

    val outIndices = indices.copyOf()
    val edgeToTris = HashMap<Long, MutableList<Int>>(triCount * 2)
    for (t in 0 until triCount) {
        val a = outIndices[t * 3]
        val b = outIndices[t * 3 + 1]
        val c = outIndices[t * 3 + 2]
        edgeToTris.getOrPut(undirectedEdgeKey(a, b)) { mutableListOf() }.add(t)
        edgeToTris.getOrPut(undirectedEdgeKey(b, c)) { mutableListOf() }.add(t)
        edgeToTris.getOrPut(undirectedEdgeKey(c, a)) { mutableListOf() }.add(t)
    }

    val visited = BooleanArray(triCount)
    val queue = IntArray(triCount)
    for (seed in 0 until triCount) {
        if (visited[seed]) continue
        visited[seed] = true
        var head = 0
        var tail = 0
        queue[tail++] = seed
        while (head < tail) {
            val cur = queue[head++]
            tail = propagateWindingFromTriangle(cur, outIndices, edgeToTris, visited, queue, tail)
        }
    }
    return MeshGeometry(vertices.copyOf(), outIndices, format)
}

/**
 * Welds coincident vertices within [tolerance] while preserving and smoothly merging all
 * interleaved attributes (normals, UVs, colors, tangents, and top-4 normalized GPU skin weights).
 *
 * @param tolerance Maximum Euclidean distance between vertices to weld.
 * @return Welded [MeshGeometry] with compacted vertices and remapped attributes.
 */
fun MeshGeometry.weld(tolerance: Float = DEFAULT_WELD_TOLERANCE): MeshGeometry {
    val positions = extractPositions(this)
    val result = MeshHealer.weld(positions, indices, tolerance)
    return remapMeshAttributes(this, result.positions, result.indices, result.vertexRemap)
}

/**
 * Simplifies this [MeshGeometry] toward [targetTriangleRatio] using Garland-Heckbert QEM edge
 * collapse while automatically remapping and normalizing all interleaved attributes — including
 * `JointIndices` and `JointWeights` for skinned character LODs.
 *
 * @param targetTriangleRatio Desired surviving triangle ratio (`0f..1f`).
 * @param lockBoundaries When `true`, preserves open boundary loops / modular seams at exact coordinates.
 * @return Simplified [MeshGeometry] with preserved attributes and normalized top-4 skin weights.
 */
fun MeshGeometry.simplify(
    targetTriangleRatio: Float,
    lockBoundaries: Boolean = false,
): MeshGeometry {
    val positions = extractPositions(this)
    val result = MeshSimplifier.simplify(positions, indices, targetTriangleRatio, lockBoundaries)
    return remapMeshAttributes(this, result.positions, result.indices, result.vertexRemap)
}

internal fun remapMeshAttributes(
    source: MeshGeometry,
    newPositions: FloatArray,
    newIndices: IntArray,
    vertexRemap: IntArray,
): MeshGeometry {
    val format = source.format
    val stride = format.strideFloats
    val newVertCount = newPositions.size / 3
    val outVerts = FloatArray(newVertCount * stride)
    val weightSums = FloatArray(newVertCount)
    val posOff = format.floatOffsetOf(VertexSemantic.Position)
    val jointIdxOff = format.floatOffsetOf(VertexSemantic.JointIndices)
    val jointWOff = format.floatOffsetOf(VertexSemantic.JointWeights)
    val hasSkin = jointIdxOff >= 0 && jointWOff >= 0
    val skinMaps = if (hasSkin) Array(newVertCount) { HashMap<Int, Float>() } else null
    val minDistSq = computeMinRemapDistSq(source, newPositions, vertexRemap, posOff)

    val oldVertCount = source.vertices.size / stride
    for (oldV in 0 until oldVertCount) {
        val newV = vertexRemap[oldV]
        if (newV !in 0 until newVertCount) continue
        val distSq = remapDistSq(source.vertices, oldV * stride + posOff, newPositions, newV * 3)
        // Weight each collapsed source vertex by inverse squared distance to the surviving vertex
        // position so chained edge collapses never bleed far-away skin weights onto an endpoint.
        val sampleWeight = (minDistSq[newV] + REMAP_DIST_EPS) / (distSq + REMAP_DIST_EPS)
        weightSums[newV] += sampleWeight
        accumulateVertexAttributes(source, oldV, outVerts, newV, sampleWeight)
        if (skinMaps != null) {
            accumulateSkinWeights(source.vertices, oldV * stride, jointIdxOff, jointWOff, sampleWeight, skinMaps[newV])
        }
    }

    finalizeRemappedVertices(outVerts, newPositions, weightSums, format, posOff, jointIdxOff, jointWOff, skinMaps)
    val cleanIndices = stripDegenerateTriangles(newPositions, newIndices)
    return MeshGeometry(outVerts, cleanIndices, format)
}

private fun computeMinRemapDistSq(
    source: MeshGeometry,
    newPositions: FloatArray,
    vertexRemap: IntArray,
    posOff: Int,
): FloatArray {
    val stride = source.format.strideFloats
    val newVertCount = newPositions.size / 3
    val minDistSq = FloatArray(newVertCount) { Float.POSITIVE_INFINITY }
    val oldVertCount = source.vertices.size / stride
    for (oldV in 0 until oldVertCount) {
        val newV = vertexRemap[oldV]
        if (newV !in 0 until newVertCount) continue
        val d2 = remapDistSq(source.vertices, oldV * stride + posOff, newPositions, newV * 3)
        if (d2 < minDistSq[newV]) minDistSq[newV] = d2
    }
    for (v in 0 until newVertCount) {
        if (!minDistSq[v].isFinite()) minDistSq[v] = 0f
    }
    return minDistSq
}

private fun remapDistSq(srcVerts: FloatArray, srcPosBase: Int, newPositions: FloatArray, newPosBase: Int): Float {
    val dx = srcVerts[srcPosBase] - newPositions[newPosBase]
    val dy = srcVerts[srcPosBase + 1] - newPositions[newPosBase + 1]
    val dz = srcVerts[srcPosBase + 2] - newPositions[newPosBase + 2]
    return dx * dx + dy * dy + dz * dz
}

private fun stripDegenerateTriangles(positions: FloatArray, indices: IntArray): IntArray {
    val triCount = indices.size / 3
    val kept = ArrayList<Int>(indices.size)
    for (t in 0 until triCount) {
        val a = indices[t * 3]
        val b = indices[t * 3 + 1]
        val c = indices[t * 3 + 2]
        if (a == b || b == c || c == a) continue
        val e1x = positions[b * 3] - positions[a * 3]
        val e1y = positions[b * 3 + 1] - positions[a * 3 + 1]
        val e1z = positions[b * 3 + 2] - positions[a * 3 + 2]
        val e2x = positions[c * 3] - positions[a * 3]
        val e2y = positions[c * 3 + 1] - positions[a * 3 + 1]
        val e2z = positions[c * 3 + 2] - positions[a * 3 + 2]
        val cx = e1y * e2z - e1z * e2y
        val cy = e1z * e2x - e1x * e2z
        val cz = e1x * e2y - e1y * e2x
        if (cx * cx + cy * cy + cz * cz > DEGEN_AREA_SQ_EPS) {
            kept.add(a)
            kept.add(b)
            kept.add(c)
        }
    }
    return kept.toIntArray()
}

private fun accumulateVertexAttributes(
    source: MeshGeometry,
    oldV: Int,
    outVerts: FloatArray,
    newV: Int,
    sampleWeight: Float,
) {
    val format = source.format
    val stride = format.strideFloats
    val srcBase = oldV * stride
    val dstBase = newV * stride
    val src = source.vertices
    for (entry in format.entries) {
        val sem = entry.attribute.semantic
        if (sem == VertexSemantic.Position || sem == VertexSemantic.JointIndices || sem == VertexSemantic.JointWeights) {
            continue
        }
        val off = entry.offsetBytes / Float.SIZE_BYTES
        val count = entry.attribute.format.componentCount
        for (c in 0 until count) {
            outVerts[dstBase + off + c] += src[srcBase + off + c] * sampleWeight
        }
    }
}

@Suppress("LongParameterList")
private fun accumulateSkinWeights(
    src: FloatArray,
    srcBase: Int,
    jointIdxOff: Int,
    jointWOff: Int,
    sampleWeight: Float,
    bucket: MutableMap<Int, Float>,
) {
    for (slot in 0 until SKIN_SLOTS) {
        val w = src[srcBase + jointWOff + slot]
        if (w.isFinite() && w > 0f) {
            val j = src[srcBase + jointIdxOff + slot].toRawBits()
            bucket[j] = (bucket[j] ?: 0f) + w * sampleWeight
        }
    }
}

@Suppress("LongParameterList")
private fun finalizeRemappedVertices(
    outVerts: FloatArray,
    newPositions: FloatArray,
    weightSums: FloatArray,
    format: VertexFormat,
    posOff: Int,
    jointIdxOff: Int,
    jointWOff: Int,
    skinMaps: Array<HashMap<Int, Float>>?,
) {
    val stride = format.strideFloats
    val normOff = format.floatOffsetOf(VertexSemantic.Normal)
    val tanOff = format.floatOffsetOf(VertexSemantic.Tangent)
    val vertCount = weightSums.size
    for (v in 0 until vertCount) {
        val dst = v * stride
        val inv = if (weightSums[v] > NORM_EPS) 1f / weightSums[v] else 1f
        for (entry in format.entries) {
            val sem = entry.attribute.semantic
            val skip = sem == VertexSemantic.Position || sem == VertexSemantic.JointIndices || sem == VertexSemantic.JointWeights
            if (!skip) {
                val off = entry.offsetBytes / Float.SIZE_BYTES
                for (c in 0 until entry.attribute.format.componentCount) {
                    outVerts[dst + off + c] *= inv
                }
            }
        }
        outVerts[dst + posOff] = newPositions[v * 3]
        outVerts[dst + posOff + 1] = newPositions[v * 3 + 1]
        outVerts[dst + posOff + 2] = newPositions[v * 3 + 2]
        if (normOff >= 0) normalizeVec3InPlace(outVerts, dst + normOff)
        if (tanOff >= 0) {
            normalizeVec3InPlace(outVerts, dst + tanOff)
            outVerts[dst + tanOff + 3] = if (outVerts[dst + tanOff + 3] < 0f) -1f else 1f
        }
        if (skinMaps != null) writeTopFourSkinWeights(outVerts, dst, jointIdxOff, jointWOff, skinMaps[v])
    }
}

private fun writeTopFourSkinWeights(
    outVerts: FloatArray,
    dstBase: Int,
    jointIdxOff: Int,
    jointWOff: Int,
    weights: Map<Int, Float>,
) {
    val top = weights.entries.sortedByDescending { it.value }.take(SKIN_SLOTS)
    var sum = 0f
    for (entry in top) sum += entry.value
    if (sum <= NORM_EPS) {
        outVerts[dstBase + jointIdxOff] = Float.fromBits(0)
        outVerts[dstBase + jointWOff] = 1f
        for (slot in 1 until SKIN_SLOTS) {
            outVerts[dstBase + jointIdxOff + slot] = Float.fromBits(0)
            outVerts[dstBase + jointWOff + slot] = 0f
        }
        return
    }
    val inv = 1f / sum
    for (slot in 0 until SKIN_SLOTS) {
        val entry = top.getOrNull(slot)
        outVerts[dstBase + jointIdxOff + slot] = Float.fromBits(entry?.key ?: 0)
        outVerts[dstBase + jointWOff + slot] = (entry?.value ?: 0f) * inv
    }
}

@Suppress("LongParameterList")
private fun accumulateFaceNormal(
    verts: FloatArray,
    stride: Int,
    posOff: Int,
    i0: Int,
    i1: Int,
    i2: Int,
    accum: FloatArray,
) {
    val p0 = i0 * stride + posOff
    val p1 = i1 * stride + posOff
    val p2 = i2 * stride + posOff
    val e1x = verts[p1] - verts[p0]
    val e1y = verts[p1 + 1] - verts[p0 + 1]
    val e1z = verts[p1 + 2] - verts[p0 + 2]
    val e2x = verts[p2] - verts[p0]
    val e2y = verts[p2 + 1] - verts[p0 + 1]
    val e2z = verts[p2 + 2] - verts[p0 + 2]
    val nx = e1y * e2z - e1z * e2y
    val ny = e1z * e2x - e1x * e2z
    val nz = e1x * e2y - e1y * e2x
    for (v in intArrayOf(i0, i1, i2)) {
        accum[v * 3] += nx
        accum[v * 3 + 1] += ny
        accum[v * 3 + 2] += nz
    }
}

@Suppress("LongParameterList")
private fun accumulateTriangleTangent(
    verts: FloatArray,
    indices: IntArray,
    tri: Int,
    stride: Int,
    posOff: Int,
    uvOff: Int,
    tan1: FloatArray,
    tan2: FloatArray,
) {
    val i0 = indices[tri * 3]
    val i1 = indices[tri * 3 + 1]
    val i2 = indices[tri * 3 + 2]
    val p0 = i0 * stride + posOff
    val p1 = i1 * stride + posOff
    val p2 = i2 * stride + posOff
    val u0 = i0 * stride + uvOff
    val u1 = i1 * stride + uvOff
    val u2 = i2 * stride + uvOff

    val x1 = verts[p1] - verts[p0]
    val y1 = verts[p1 + 1] - verts[p0 + 1]
    val z1 = verts[p1 + 2] - verts[p0 + 2]
    val x2 = verts[p2] - verts[p0]
    val y2 = verts[p2 + 1] - verts[p0 + 1]
    val z2 = verts[p2 + 2] - verts[p0 + 2]
    val s1 = verts[u1] - verts[u0]
    val t1 = verts[u1 + 1] - verts[u0 + 1]
    val s2 = verts[u2] - verts[u0]
    val t2 = verts[u2 + 1] - verts[u0 + 1]
    val det = s1 * t2 - s2 * t1
    if (abs(det) <= NORM_EPS) return
    val r = 1f / det
    val sx = (t2 * x1 - t1 * x2) * r
    val sy = (t2 * y1 - t1 * y2) * r
    val sz = (t2 * z1 - t1 * z2) * r
    val tx = (s1 * x2 - s2 * x1) * r
    val ty = (s1 * y2 - s2 * y1) * r
    val tz = (s1 * z2 - s2 * z1) * r
    for (v in intArrayOf(i0, i1, i2)) {
        tan1[v * 3] += sx
        tan1[v * 3 + 1] += sy
        tan1[v * 3 + 2] += sz
        tan2[v * 3] += tx
        tan2[v * 3 + 1] += ty
        tan2[v * 3 + 2] += tz
    }
}

@Suppress("LongParameterList")
private fun writeOrthogonalTangent(
    out: FloatArray,
    v: Int,
    stride: Int,
    normOff: Int,
    tanOff: Int,
    tan1: FloatArray,
    tan2: FloatArray,
) {
    val nBase = v * stride + normOff
    val tBase = v * stride + tanOff
    val nx = out[nBase]
    val ny = out[nBase + 1]
    val nz = out[nBase + 2]
    val tx = tan1[v * 3]
    val ty = tan1[v * 3 + 1]
    val tz = tan1[v * 3 + 2]
    val dot = nx * tx + ny * ty + nz * tz
    var ox = tx - nx * dot
    var oy = ty - ny * dot
    var oz = tz - nz * dot
    val len = sqrt(ox * ox + oy * oy + oz * oz)
    if (len > NORM_EPS) {
        ox /= len
        oy /= len
        oz /= len
    } else {
        ox = 1f
        oy = 0f
        oz = 0f
    }
    val cx = ny * tz - nz * ty
    val cy = nz * tx - nx * tz
    val cz = nx * ty - ny * tx
    val handDot = cx * tan2[v * 3] + cy * tan2[v * 3 + 1] + cz * tan2[v * 3 + 2]
    out[tBase] = ox
    out[tBase + 1] = oy
    out[tBase + 2] = oz
    out[tBase + 3] = if (handDot < 0f) -1f else 1f
}

@Suppress("LongParameterList")
private fun propagateWindingFromTriangle(
    cur: Int,
    indices: IntArray,
    edgeToTris: Map<Long, List<Int>>,
    visited: BooleanArray,
    queue: IntArray,
    initialTail: Int,
): Int {
    var tail = initialTail
    val a = indices[cur * 3]
    val b = indices[cur * 3 + 1]
    val c = indices[cur * 3 + 2]
    val edges = intArrayOf(a, b, b, c, c, a)
    for (e in 0 until 3) {
        val u = edges[e * 2]
        val v = edges[e * 2 + 1]
        val neighbors = edgeToTris[undirectedEdgeKey(u, v)] ?: continue
        for (nb in neighbors) {
            if (!visited[nb]) {
                visited[nb] = true
                if (hasSameDirectedEdge(indices, nb, u, v)) {
                    val tmp = indices[nb * 3 + 1]
                    indices[nb * 3 + 1] = indices[nb * 3 + 2]
                    indices[nb * 3 + 2] = tmp
                }
                queue[tail++] = nb
            }
        }
    }
    return tail
}

private fun hasSameDirectedEdge(indices: IntArray, tri: Int, u: Int, v: Int): Boolean {
    val a = indices[tri * 3]
    val b = indices[tri * 3 + 1]
    val c = indices[tri * 3 + 2]
    val e0 = a == u && b == v
    val e1 = b == u && c == v
    val e2 = c == u && a == v
    return e0 || e1 || e2
}

private fun normalizeVec3InPlace(arr: FloatArray, base: Int) {
    val x = arr[base]
    val y = arr[base + 1]
    val z = arr[base + 2]
    val len = sqrt(x * x + y * y + z * z)
    if (len > NORM_EPS) {
        arr[base] = x / len
        arr[base + 1] = y / len
        arr[base + 2] = z / len
    }
}

private const val SKIN_SLOTS = 4
private const val NORM_EPS = 1e-6f
private const val REMAP_DIST_EPS = 1e-6f
private const val DEGEN_AREA_SQ_EPS = 1e-12f
private const val DEFAULT_WELD_TOLERANCE = 1e-4f
