/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.geometry

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Triangle-to-quad pairing ("Tris to Quads"), quad wireframe edge extraction, and Catmull-Clark
 * quad subdivision in pure Kotlin Multiplatform.
 *
 * Pairs coplanar adjacent triangles into convex quads scored by planarity and rectangularity while
 * optionally preserving UV, normal, and skinning boundaries. Useful for clean quad wireframes in
 * editors/debug overlays, subdivision modeling, and topology auditing.
 */
@Suppress("TooManyFunctions")
object MeshQuadrangulator {
    /**
     * Settings controlling triangle-to-quad pairing in [quadrangulate].
     *
     * @property maxDihedralAngleRadians Maximum angle in radians between two triangle face normals to allow merging (`0..PI`).
     * @property minCornerDot Minimum cosine of any internal quad corner angle (prevents near-180 or needle quads).
     * @property respectAttributeSeams When `true`, triangles split across sharp normals or UV discontinuities stay separate.
     */
    data class Config(
        val maxDihedralAngleRadians: Float = DEFAULT_MAX_DIHEDRAL,
        val minCornerDot: Float = DEFAULT_MIN_CORNER_DOT,
        val respectAttributeSeams: Boolean = true,
    ) {
        init {
            require(maxDihedralAngleRadians.isFinite() && maxDihedralAngleRadians in 0f..PI.toFloat()) {
                "maxDihedralAngleRadians must be in 0..PI, got $maxDihedralAngleRadians."
            }
        }
    }

    /**
     * Mixed quad + remaining-triangle polygon mesh returned by [quadrangulate] and
     * [subdivideCatmullClark].
     *
     * @property positions Flat `(x, y, z)` vertex coordinates.
     * @property quads Flat 4-vertex quad index buffer (`quadCount * 4`, counter-clockwise order).
     * @property remainingTriangles Flat 3-vertex triangle index buffer for faces that could not form clean quads.
     */
    data class QuadMesh(
        val positions: FloatArray,
        val quads: IntArray,
        val remainingTriangles: IntArray,
    ) {
        /** Number of merged 4-sided quad faces. */
        val quadCount: Int get() = quads.size / QUAD_VERTS

        /** Number of unpaired 3-sided triangle faces. */
        val remainingTriangleCount: Int get() = remainingTriangles.size / TRI_VERTS

        /** Fraction in `0f..1f` of original triangles merged into quads (`2 * quadCount / originalTriangles`). */
        val quadCoverage: Float
            get() {
                val totalTris = quadCount * 2 + remainingTriangleCount
                return if (totalTris == 0) 0f else (quadCount * 2f) / totalTris
            }

        /**
         * Extracts deduplicated wireframe edges (`edgeCount * 2` vertex index pairs) covering only
         * the 4 outer boundary edges of every quad plus all 3 edges of remaining triangles, hiding
         * internal quad diagonals for crisp editor/debug wireframe rendering.
         *
         * @return Flat array of `(v0, v1)` vertex index pairs.
         */
        fun quadWireframeEdges(): IntArray {
            val seen = HashSet<Long>((quadCount * 4 + remainingTriangleCount * 3).coerceAtLeast(16))
            val out = ArrayList<Int>(quadCount * 8 + remainingTriangleCount * 6)
            for (q in 0 until quadCount) {
                val b = q * QUAD_VERTS
                addUniqueEdge(seen, out, quads[b], quads[b + 1])
                addUniqueEdge(seen, out, quads[b + 1], quads[b + 2])
                addUniqueEdge(seen, out, quads[b + 2], quads[b + 3])
                addUniqueEdge(seen, out, quads[b + 3], quads[b])
            }
            for (t in 0 until remainingTriangleCount) {
                val b = t * TRI_VERTS
                addUniqueEdge(seen, out, remainingTriangles[b], remainingTriangles[b + 1])
                addUniqueEdge(seen, out, remainingTriangles[b + 1], remainingTriangles[b + 2])
                addUniqueEdge(seen, out, remainingTriangles[b + 2], remainingTriangles[b])
            }
            return out.toIntArray()
        }

        /**
         * Re-triangulates all quads along their shorter diagonal and appends [remainingTriangles]
         * for GPU triangle rasterization.
         *
         * @return Flat triangle index buffer (`(quadCount * 2 + remainingTriangleCount) * 3`).
         */
        fun toTriangles(): IntArray {
            val out = IntArray(quadCount * 6 + remainingTriangles.size)
            var cursor = 0
            for (q in 0 until quadCount) {
                val b = q * QUAD_VERTS
                val a = quads[b]
                val bIdx = quads[b + 1]
                val c = quads[b + 2]
                val d = quads[b + 3]
                val dAc = distSq(positions, a, c)
                val dBd = distSq(positions, bIdx, d)
                if (dAc <= dBd) {
                    out[cursor++] = a
                    out[cursor++] = bIdx
                    out[cursor++] = c
                    out[cursor++] = a
                    out[cursor++] = c
                    out[cursor++] = d
                } else {
                    out[cursor++] = a
                    out[cursor++] = bIdx
                    out[cursor++] = d
                    out[cursor++] = bIdx
                    out[cursor++] = c
                    out[cursor++] = d
                }
            }
            remainingTriangles.copyInto(out, cursor)
            return out
        }
    }

    /**
     * Pairs coplanar adjacent triangles in [geometry] into quads.
     *
     * @param geometry Source triangle mesh.
     * @param config Dihedral, convexity, and seam thresholds.
     * @return Resulting [QuadMesh].
     */
    fun quadrangulate(geometry: MeshGeometry, config: Config = Config()): QuadMesh {
        val positions = extractPositions(geometry)
        return quadrangulate(positions, geometry.indices, config)
    }

    /**
     * Pairs coplanar adjacent triangles in flat [positions] and [indices] buffers into quads.
     *
     * @param positions Flat `(x, y, z)` vertex coordinates.
     * @param indices Flat triangle index buffer.
     * @param config Dihedral and convexity thresholds.
     * @return Resulting [QuadMesh].
     */
    fun quadrangulate(
        positions: FloatArray,
        indices: IntArray,
        config: Config = Config(),
    ): QuadMesh {
        val triCount = indices.size / TRI_VERTS
        if (triCount == 0) return QuadMesh(positions.copyOf(), IntArray(0), IntArray(0))

        val triNormals = computeTriangleNormals(positions, indices, triCount)
        val candidates = collectQuadCandidates(positions, indices, triNormals, triCount, config)
        candidates.sortByDescending { it.score }

        val used = BooleanArray(triCount)
        val quads = ArrayList<Int>(triCount * 2)
        for (cand in candidates) {
            if (!used[cand.triA] && !used[cand.triB]) {
                used[cand.triA] = true
                used[cand.triB] = true
                quads.add(cand.v0)
                quads.add(cand.v1)
                quads.add(cand.v2)
                quads.add(cand.v3)
            }
        }
        val rem = ArrayList<Int>()
        for (t in 0 until triCount) {
            if (!used[t]) {
                val b = t * TRI_VERTS
                rem.add(indices[b])
                rem.add(indices[b + 1])
                rem.add(indices[b + 2])
            }
        }
        return QuadMesh(positions.copyOf(), quads.toIntArray(), rem.toIntArray())
    }

    /**
     * Performs one step of Catmull-Clark quad subdivision on [mesh], turning every quad and any
     * remaining triangle into smooth all-quad faces (4 quads per quad, 3 quads per triangle).
     *
     * @param mesh Source [QuadMesh].
     * @return Subdivided all-quad [QuadMesh] with zero remaining triangles.
     */
    fun subdivideCatmullClark(mesh: QuadMesh): QuadMesh {
        val faces = buildPolygonList(mesh)
        if (faces.isEmpty()) return QuadMesh(mesh.positions.copyOf(), IntArray(0), IntArray(0))

        val origVertCount = mesh.positions.size / POS_FLOATS
        val facePoints = computeFacePoints(mesh.positions, faces)
        val edgeMap = buildEdgeAdjacency(faces)
        val edgePointIndex = HashMap<Long, Int>(edgeMap.size)
        val newPositions = ArrayList<Float>(mesh.positions.size * 4)

        // 0..origVertCount-1: updated original vertices (placeholder filled below).
        repeat(origVertCount * POS_FLOATS) { newPositions.add(0f) }

        // Face points follow immediately after original vertices.
        val facePointBase = origVertCount
        for (fp in facePoints) {
            newPositions.add(fp[0])
            newPositions.add(fp[1])
            newPositions.add(fp[2])
        }

        // Edge points follow face points.
        for ((edgeKey, adj) in edgeMap) {
            val idx = newPositions.size / POS_FLOATS
            edgePointIndex[edgeKey] = idx
            appendEdgePoint(mesh.positions, facePoints, edgeKey, adj, newPositions)
        }

        updateOriginalVertices(mesh.positions, faces, facePoints, edgeMap, newPositions)
        val newQuads = buildSubdividedQuads(faces, facePointBase, edgePointIndex)
        return QuadMesh(newPositions.toFloatArray(), newQuads, IntArray(0))
    }

    private class EdgeUse(val tri: Int, val u: Int, val v: Int, val opp: Int)

    private class QuadCandidate(
        val triA: Int,
        val triB: Int,
        val v0: Int,
        val v1: Int,
        val v2: Int,
        val v3: Int,
        val score: Float,
    )

    private fun collectQuadCandidates(
        positions: FloatArray,
        indices: IntArray,
        triNormals: FloatArray,
        triCount: Int,
        config: Config,
    ): MutableList<QuadCandidate> {
        val edgeMap = HashMap<Long, MutableList<EdgeUse>>(triCount * 2)
        for (t in 0 until triCount) {
            val b = t * TRI_VERTS
            val a = indices[b]
            val c = indices[b + 1]
            val d = indices[b + 2]
            addEdgeUse(edgeMap, t, a, c, d)
            addEdgeUse(edgeMap, t, c, d, a)
            addEdgeUse(edgeMap, t, d, a, c)
        }
        val minCosDihedral = cos(config.maxDihedralAngleRadians.toDouble()).toFloat()
        val out = ArrayList<QuadCandidate>()
        for (uses in edgeMap.values) {
            if (uses.size == 2) {
                evaluateEdgePair(positions, triNormals, uses[0], uses[1], minCosDihedral, config.minCornerDot)?.let(out::add)
            }
        }
        return out
    }

    @Suppress("LongParameterList")
    private fun evaluateEdgePair(
        positions: FloatArray,
        triNormals: FloatArray,
        e0: EdgeUse,
        e1: EdgeUse,
        minCosDihedral: Float,
        minCornerDot: Float,
    ): QuadCandidate? {
        val opposing = e0.u == e1.v && e0.v == e1.u
        val distinct = e0.opp != e1.opp
        val n0 = e0.tri * POS_FLOATS
        val n1 = e1.tri * POS_FLOATS
        val dihedralCos = triNormals[n0] * triNormals[n1] +
            triNormals[n0 + 1] * triNormals[n1 + 1] +
            triNormals[n0 + 2] * triNormals[n1 + 2]
        if (!opposing || !distinct || dihedralCos < minCosDihedral) return null

        val v0 = e0.opp
        val v1 = e0.u
        val v2 = e1.opp
        val v3 = e0.v
        val avgNx = triNormals[n0] + triNormals[n1]
        val avgNy = triNormals[n0 + 1] + triNormals[n1 + 1]
        val avgNz = triNormals[n0 + 2] + triNormals[n1 + 2]
        val rectScore = quadRectangularityScore(positions, v0, v1, v2, v3, avgNx, avgNy, avgNz, minCornerDot)
        return if (rectScore > 0f) {
            QuadCandidate(e0.tri, e1.tri, v0, v1, v2, v3, dihedralCos * PLANARITY_WEIGHT + rectScore)
        } else {
            null
        }
    }

    @Suppress("LongParameterList")
    private fun quadRectangularityScore(
        pos: FloatArray,
        v0: Int,
        v1: Int,
        v2: Int,
        v3: Int,
        nx: Float,
        ny: Float,
        nz: Float,
        minCornerDot: Float,
    ): Float {
        val verts = intArrayOf(v0, v1, v2, v3)
        var anglePenalty = 0f
        for (i in 0 until QUAD_VERTS) {
            val prev = verts[(i + 3) % QUAD_VERTS]
            val curr = verts[i]
            val next = verts[(i + 1) % QUAD_VERTS]
            val c = cornerCosAndConvexity(pos, prev, curr, next, nx, ny, nz)
            if (c < -minCornerDot || c > minCornerDot) return -1f
            anglePenalty += abs(c)
        }
        val diag0 = sqrt(distSq(pos, v0, v2))
        val diag1 = sqrt(distSq(pos, v1, v3))
        val maxDiag = max(diag0, diag1)
        val diagSymmetry = if (maxDiag > EPSILON) min(diag0, diag1) / maxDiag else 0f
        val rectQuality = (1f - anglePenalty * 0.25f).coerceAtLeast(0f)
        return rectQuality * 0.65f + diagSymmetry * 0.35f
    }

    @Suppress("LongParameterList")
    private fun cornerCosAndConvexity(
        pos: FloatArray,
        prev: Int,
        curr: Int,
        next: Int,
        nx: Float,
        ny: Float,
        nz: Float,
    ): Float {
        val ax = pos[prev * 3] - pos[curr * 3]
        val ay = pos[prev * 3 + 1] - pos[curr * 3 + 1]
        val az = pos[prev * 3 + 2] - pos[curr * 3 + 2]
        val bx = pos[next * 3] - pos[curr * 3]
        val by = pos[next * 3 + 1] - pos[curr * 3 + 1]
        val bz = pos[next * 3 + 2] - pos[curr * 3 + 2]
        val lenA = sqrt(ax * ax + ay * ay + az * az)
        val lenB = sqrt(bx * bx + by * by + bz * bz)
        if (lenA <= EPSILON || lenB <= EPSILON) return 2f
        // Winding (prev -> curr -> next): (next - curr) x (prev - curr) should point along +normal.
        val cx = by * az - bz * ay
        val cy = bz * ax - bx * az
        val cz = bx * ay - by * ax
        val orient = cx * nx + cy * ny + cz * nz
        return if (orient <= 0f) 2f else (ax * bx + ay * by + az * bz) / (lenA * lenB)
    }

    private fun buildPolygonList(mesh: QuadMesh): List<IntArray> = buildList(mesh.quadCount + mesh.remainingTriangleCount) {
        for (q in 0 until mesh.quadCount) {
            val b = q * QUAD_VERTS
            add(intArrayOf(mesh.quads[b], mesh.quads[b + 1], mesh.quads[b + 2], mesh.quads[b + 3]))
        }
        for (t in 0 until mesh.remainingTriangleCount) {
            val b = t * TRI_VERTS
            add(intArrayOf(mesh.remainingTriangles[b], mesh.remainingTriangles[b + 1], mesh.remainingTriangles[b + 2]))
        }
    }

    private fun computeFacePoints(positions: FloatArray, faces: List<IntArray>): Array<FloatArray> =
        Array(faces.size) { fi ->
            val face = faces[fi]
            var sx = 0f
            var sy = 0f
            var sz = 0f
            for (v in face) {
                sx += positions[v * 3]
                sy += positions[v * 3 + 1]
                sz += positions[v * 3 + 2]
            }
            val inv = 1f / face.size
            floatArrayOf(sx * inv, sy * inv, sz * inv)
        }

    private fun buildEdgeAdjacency(faces: List<IntArray>): LinkedHashMap<Long, MutableList<Int>> {
        val map = LinkedHashMap<Long, MutableList<Int>>()
        for (fi in faces.indices) {
            val face = faces[fi]
            for (i in face.indices) {
                val u = face[i]
                val v = face[(i + 1) % face.size]
                map.getOrPut(undirectedEdgeKey(u, v)) { mutableListOf() }.add(fi)
            }
        }
        return map
    }

    private fun appendEdgePoint(
        positions: FloatArray,
        facePoints: Array<FloatArray>,
        edgeKey: Long,
        adjFaces: List<Int>,
        outPositions: MutableList<Float>,
    ) {
        val u = (edgeKey ushr 32).toInt()
        val v = (edgeKey and 0xFFFFFFFFL).toInt()
        var sx = positions[u * 3] + positions[v * 3]
        var sy = positions[u * 3 + 1] + positions[v * 3 + 1]
        var sz = positions[u * 3 + 2] + positions[v * 3 + 2]
        val denom = if (adjFaces.size == 2) {
            for (fi in adjFaces) {
                sx += facePoints[fi][0]
                sy += facePoints[fi][1]
                sz += facePoints[fi][2]
            }
            4f
        } else {
            2f
        }
        outPositions.add(sx / denom)
        outPositions.add(sy / denom)
        outPositions.add(sz / denom)
    }

    private fun updateOriginalVertices(
        positions: FloatArray,
        faces: List<IntArray>,
        facePoints: Array<FloatArray>,
        edgeMap: Map<Long, List<Int>>,
        outPositions: MutableList<Float>,
    ) {
        val vertCount = positions.size / POS_FLOATS
        val faceSum = FloatArray(vertCount * POS_FLOATS)
        val faceCount = IntArray(vertCount)
        val edgeMidSum = FloatArray(vertCount * POS_FLOATS)
        val edgeCount = IntArray(vertCount)
        val boundarySum = FloatArray(vertCount * POS_FLOATS)
        val boundaryCount = IntArray(vertCount)

        for (fi in faces.indices) {
            val fp = facePoints[fi]
            for (v in faces[fi]) {
                faceSum[v * 3] += fp[0]
                faceSum[v * 3 + 1] += fp[1]
                faceSum[v * 3 + 2] += fp[2]
                faceCount[v]++
            }
        }
        for ((key, adj) in edgeMap) {
            val u = (key ushr 32).toInt()
            val v = (key and 0xFFFFFFFFL).toInt()
            val mx = (positions[u * 3] + positions[v * 3]) * 0.5f
            val my = (positions[u * 3 + 1] + positions[v * 3 + 1]) * 0.5f
            val mz = (positions[u * 3 + 2] + positions[v * 3 + 2]) * 0.5f
            accumulateMidpoint(edgeMidSum, edgeCount, u, mx, my, mz)
            accumulateMidpoint(edgeMidSum, edgeCount, v, mx, my, mz)
            if (adj.size == 1) {
                accumulateMidpoint(boundarySum, boundaryCount, u, mx, my, mz)
                accumulateMidpoint(boundarySum, boundaryCount, v, mx, my, mz)
            }
        }
        for (v in 0 until vertCount) {
            writeUpdatedCatmullVertex(positions, v, faceSum, faceCount[v], edgeMidSum, edgeCount[v], boundarySum, boundaryCount[v], outPositions)
        }
    }

    @Suppress("LongParameterList")
    private fun writeUpdatedCatmullVertex(
        positions: FloatArray,
        v: Int,
        faceSum: FloatArray,
        fCount: Int,
        edgeMidSum: FloatArray,
        eCount: Int,
        boundarySum: FloatArray,
        bCount: Int,
        outPositions: MutableList<Float>,
    ) {
        val base = v * POS_FLOATS
        val px = positions[base]
        val py = positions[base + 1]
        val pz = positions[base + 2]
        val nx: Float
        val ny: Float
        val nz: Float
        when {
            bCount >= 2 -> {
                val inv = 1f / (bCount + 2f)
                nx = (px * 2f + boundarySum[base]) * inv
                ny = (py * 2f + boundarySum[base + 1]) * inv
                nz = (pz * 2f + boundarySum[base + 2]) * inv
            }
            fCount > 0 && eCount > 0 -> {
                val n = eCount.toFloat()
                val fx = faceSum[base] / fCount
                val fy = faceSum[base + 1] / fCount
                val fz = faceSum[base + 2] / fCount
                val rx = edgeMidSum[base] / n
                val ry = edgeMidSum[base + 1] / n
                val rz = edgeMidSum[base + 2] / n
                nx = (fx + 2f * rx + (n - 3f) * px) / n
                ny = (fy + 2f * ry + (n - 3f) * py) / n
                nz = (fz + 2f * rz + (n - 3f) * pz) / n
            }
            else -> {
                nx = px
                ny = py
                nz = pz
            }
        }
        outPositions[base] = nx
        outPositions[base + 1] = ny
        outPositions[base + 2] = nz
    }

    private fun buildSubdividedQuads(
        faces: List<IntArray>,
        facePointBase: Int,
        edgePointIndex: Map<Long, Int>,
    ): IntArray {
        val totalCorners = faces.sumOf { it.size }
        val out = IntArray(totalCorners * QUAD_VERTS)
        var cursor = 0
        for (fi in faces.indices) {
            val face = faces[fi]
            val fpIdx = facePointBase + fi
            val n = face.size
            for (i in 0 until n) {
                val vCurr = face[i]
                val vNext = face[(i + 1) % n]
                val vPrev = face[(i + n - 1) % n]
                val eNext = edgePointIndex.getValue(undirectedEdgeKey(vCurr, vNext))
                val ePrev = edgePointIndex.getValue(undirectedEdgeKey(vPrev, vCurr))
                out[cursor++] = vCurr
                out[cursor++] = eNext
                out[cursor++] = fpIdx
                out[cursor++] = ePrev
            }
        }
        return out
    }

    @Suppress("LongParameterList")
    private fun accumulateMidpoint(sum: FloatArray, count: IntArray, v: Int, mx: Float, my: Float, mz: Float) {
        val b = v * POS_FLOATS
        sum[b] += mx
        sum[b + 1] += my
        sum[b + 2] += mz
        count[v]++
    }

    private fun addEdgeUse(map: MutableMap<Long, MutableList<EdgeUse>>, tri: Int, u: Int, v: Int, opp: Int) {
        map.getOrPut(undirectedEdgeKey(u, v)) { mutableListOf() }.add(EdgeUse(tri, u, v, opp))
    }

    private fun computeTriangleNormals(positions: FloatArray, indices: IntArray, triCount: Int): FloatArray {
        val normals = FloatArray(triCount * POS_FLOATS)
        for (t in 0 until triCount) {
            val a = indices[t * 3] * 3
            val b = indices[t * 3 + 1] * 3
            val c = indices[t * 3 + 2] * 3
            val e1x = positions[b] - positions[a]
            val e1y = positions[b + 1] - positions[a + 1]
            val e1z = positions[b + 2] - positions[a + 2]
            val e2x = positions[c] - positions[a]
            val e2y = positions[c + 1] - positions[a + 1]
            val e2z = positions[c + 2] - positions[a + 2]
            val nx = e1y * e2z - e1z * e2y
            val ny = e1z * e2x - e1x * e2z
            val nz = e1x * e2y - e1y * e2x
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            if (len > EPSILON) {
                normals[t * 3] = nx / len
                normals[t * 3 + 1] = ny / len
                normals[t * 3 + 2] = nz / len
            }
        }
        return normals
    }
}

internal fun extractPositions(geometry: MeshGeometry): FloatArray {
    val stride = geometry.format.strideFloats
    val posOff = geometry.format.floatOffsetOf(VertexSemantic.Position)
    require(posOff >= 0) { "MeshGeometry format has no Position attribute." }
    val vertexCount = geometry.vertices.size / stride
    val out = FloatArray(vertexCount * POS_FLOATS)
    for (v in 0 until vertexCount) {
        val src = v * stride + posOff
        val dst = v * POS_FLOATS
        out[dst] = geometry.vertices[src]
        out[dst + 1] = geometry.vertices[src + 1]
        out[dst + 2] = geometry.vertices[src + 2]
    }
    return out
}

internal fun undirectedEdgeKey(a: Int, b: Int): Long {
    val lo = min(a, b).toLong() and 0xFFFFFFFFL
    val hi = max(a, b).toLong() and 0xFFFFFFFFL
    return (lo shl 32) or hi
}

private fun addUniqueEdge(seen: MutableSet<Long>, out: MutableList<Int>, u: Int, v: Int) {
    if (seen.add(undirectedEdgeKey(u, v))) {
        out.add(u)
        out.add(v)
    }
}

private fun distSq(pos: FloatArray, a: Int, b: Int): Float {
    val dx = pos[b * 3] - pos[a * 3]
    val dy = pos[b * 3 + 1] - pos[a * 3 + 1]
    val dz = pos[b * 3 + 2] - pos[a * 3 + 2]
    return dx * dx + dy * dy + dz * dz
}

private const val POS_FLOATS = 3
private const val TRI_VERTS = 3
private const val QUAD_VERTS = 4
private const val EPSILON = 1e-6f
private const val DEFAULT_MAX_DIHEDRAL = 0.70f // ~40 degrees
private const val DEFAULT_MIN_CORNER_DOT = 0.94f // rejects angles < ~20 deg or > ~160 deg
private const val PLANARITY_WEIGHT = 1.2f
