/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.geometry

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Pure Kotlin Multiplatform isotropic triangle remesher (Botsch & Kobbelt incremental pipeline:
 * split long edges, collapse short edges, flip edges to equalize vertex valences toward 6, and
 * apply tangential Laplacian relaxation).
 *
 * Uses unboxed primitive backing buffers (`FloatArray`, `IntArray`, and open-addressing
 * `LongArray` edge tables) so high-poly meshes remesh without per-vertex/per-edge boxing pressure.
 * Turns uneven or sliver-heavy triangle meshes into uniform-density topology that bends cleanly
 * under skeletal skinning and Spline/FABRIK IK.
 */
@Suppress("TooManyFunctions")
object MeshRemesher {
    /**
     * Remeshed triangle geometry returned by [remesh].
     *
     * @property positions Flat `(x, y, z)` vertex coordinates.
     * @property indices Flat compacted triangle index buffer.
     */
    data class Result(
        val positions: FloatArray,
        val indices: IntArray,
    )

    /**
     * Remeshes [positions]/[indices] toward uniform edge length [targetEdgeLength].
     *
     * @param positions Flat `(x, y, z)` vertex coordinates.
     * @param indices Flat triangle index buffer.
     * @param targetEdgeLength Desired triangle edge length (`> 0`).
     * @param iterations Number of split/collapse/flip/relax sweeps (`>= 1`).
     * @param lockBoundaries When `true`, open boundary vertices remain fixed in place.
     * @return Compacted [Result] with uniform triangle density.
     */
    fun remesh(
        positions: FloatArray,
        indices: IntArray,
        targetEdgeLength: Float,
        iterations: Int = DEFAULT_ITERATIONS,
        lockBoundaries: Boolean = true,
    ): Result {
        require(targetEdgeLength.isFinite() && targetEdgeLength > 0f) {
            "targetEdgeLength must be positive, got $targetEdgeLength."
        }
        require(iterations >= 1) { "iterations must be >= 1, got $iterations." }
        if (indices.size < 3) return Result(positions.copyOf(), indices.copyOf())

        val verts = FloatBuffer(positions.size * 2).apply { addAll(positions) }
        var tris = IntBuffer(indices.size * 2).apply { addAll(indices) }
        var scratchTris = IntBuffer(indices.size * 2)

        val maxLenSq = (targetEdgeLength * SPLIT_FACTOR).let { it * it }
        val minLenSq = (targetEdgeLength * COLLAPSE_FACTOR).let { it * it }

        repeat(iterations) {
            scratchTris.clear()
            splitLongEdges(verts, tris, scratchTris, maxLenSq)
            val tmpSplit = tris
            tris = scratchTris
            scratchTris = tmpSplit

            scratchTris.clear()
            collapseShortEdges(verts, tris, scratchTris, minLenSq, lockBoundaries)
            val tmpCollapse = tris
            tris = scratchTris
            scratchTris = tmpCollapse

            equalizeValences(verts, tris)
            tangentialRelax(verts, tris, lockBoundaries)
        }
        return compactResult(verts, tris)
    }

    private fun splitLongEdges(verts: FloatBuffer, tris: IntBuffer, outTris: IntBuffer, maxLenSq: Float) {
        val triCount = tris.size / 3
        val edgeMidpoint = LongEdgeTable(triCount * 2)
        val src = tris.data

        for (t in 0 until triCount) {
            val a = src[t * 3]
            val b = src[t * 3 + 1]
            val c = src[t * 3 + 2]
            val mAb = maybeSplitEdge(verts, edgeMidpoint, a, b, maxLenSq)
            val mBc = maybeSplitEdge(verts, edgeMidpoint, b, c, maxLenSq)
            val mCa = maybeSplitEdge(verts, edgeMidpoint, c, a, maxLenSq)
            emitSplitTriangles(outTris, a, b, c, mAb, mBc, mCa)
        }
    }

    private fun maybeSplitEdge(
        verts: FloatBuffer,
        edgeMidpoint: LongEdgeTable,
        u: Int,
        v: Int,
        maxLenSq: Float,
    ): Int {
        if (bufDistSq(verts.data, u, v) <= maxLenSq) return -1
        val slot = edgeMidpoint.findOrInsertSlot(undirectedEdgeKey(u, v))
        return if (edgeMidpoint.counts[slot] > 0) {
            edgeMidpoint.val0[slot]
        } else {
            val d = verts.data
            val idx = verts.add3(
                (d[u * 3] + d[v * 3]) * 0.5f,
                (d[u * 3 + 1] + d[v * 3 + 1]) * 0.5f,
                (d[u * 3 + 2] + d[v * 3 + 2]) * 0.5f,
            )
            edgeMidpoint.val0[slot] = idx
            edgeMidpoint.counts[slot] = 1
            idx
        }
    }

    @Suppress("LongParameterList")
    private fun emitSplitTriangles(
        out: IntBuffer,
        a: Int,
        b: Int,
        c: Int,
        mAb: Int,
        mBc: Int,
        mCa: Int,
    ) {
        val splitCount = (if (mAb >= 0) 1 else 0) + (if (mBc >= 0) 1 else 0) + (if (mCa >= 0) 1 else 0)
        when (splitCount) {
            0 -> out.add3(a, b, c)
            1 -> emitOneEdgeSplit(out, a, b, c, mAb, mBc, mCa)
            2 -> emitTwoEdgeSplit(out, a, b, c, mAb, mBc, mCa)
            else -> {
                out.add3(a, mAb, mCa)
                out.add3(mAb, b, mBc)
                out.add3(mCa, mBc, c)
                out.add3(mAb, mBc, mCa)
            }
        }
    }

    @Suppress("LongParameterList")
    private fun emitOneEdgeSplit(out: IntBuffer, a: Int, b: Int, c: Int, mAb: Int, mBc: Int, mCa: Int) {
        when {
            mAb >= 0 -> {
                out.add3(a, mAb, c)
                out.add3(mAb, b, c)
            }
            mBc >= 0 -> {
                out.add3(a, b, mBc)
                out.add3(a, mBc, c)
            }
            else -> {
                out.add3(a, b, mCa)
                out.add3(mCa, b, c)
            }
        }
    }

    @Suppress("LongParameterList")
    private fun emitTwoEdgeSplit(out: IntBuffer, a: Int, b: Int, c: Int, mAb: Int, mBc: Int, mCa: Int) {
        when {
            mAb < 0 -> {
                out.add3(mCa, mBc, c)
                out.add3(a, b, mBc)
                out.add3(a, mBc, mCa)
            }
            mBc < 0 -> {
                out.add3(a, mAb, mCa)
                out.add3(mAb, b, c)
                out.add3(mAb, c, mCa)
            }
            else -> {
                out.add3(mAb, b, mBc)
                out.add3(a, mAb, mBc)
                out.add3(a, mBc, c)
            }
        }
    }

    private fun collapseShortEdges(
        verts: FloatBuffer,
        tris: IntBuffer,
        outTris: IntBuffer,
        minLenSq: Float,
        lockBoundaries: Boolean,
    ) {
        val vertCount = verts.size / 3
        val boundary = if (lockBoundaries) findBoundaryVertices(vertCount, tris) else BooleanArray(vertCount)
        val remap = IntArray(vertCount) { it }
        val touched = BooleanArray(vertCount)
        val triCount = tris.size / 3
        val src = tris.data
        val vData = verts.data
        for (t in 0 until triCount) {
            val a = resolveRoot(remap, src[t * 3])
            val b = resolveRoot(remap, src[t * 3 + 1])
            val c = resolveRoot(remap, src[t * 3 + 2])
            tryCollapseEdge(vData, remap, boundary, touched, a, b, minLenSq)
            tryCollapseEdge(vData, remap, boundary, touched, b, c, minLenSq)
            tryCollapseEdge(vData, remap, boundary, touched, c, a, minLenSq)
        }
        for (t in 0 until triCount) {
            val a = resolveRoot(remap, src[t * 3])
            val b = resolveRoot(remap, src[t * 3 + 1])
            val c = resolveRoot(remap, src[t * 3 + 2])
            if (a != b && b != c && c != a) outTris.add3(a, b, c)
        }
    }

    @Suppress("LongParameterList")
    private fun tryCollapseEdge(
        verts: FloatArray,
        remap: IntArray,
        boundary: BooleanArray,
        touched: BooleanArray,
        uRaw: Int,
        vRaw: Int,
        minLenSq: Float,
    ) {
        val u = resolveRoot(remap, uRaw)
        val v = resolveRoot(remap, vRaw)
        val freeEndpoints = u != v && !touched[u] && !touched[v]
        val bothBoundary = boundary[u] && boundary[v]
        if (freeEndpoints && !bothBoundary && bufDistSq(verts, u, v) < minLenSq) {
            val keep = if (!boundary[u] && boundary[v]) v else u
            val drop = if (keep == u) v else u
            if (!boundary[keep]) {
                verts[keep * 3] = (verts[u * 3] + verts[v * 3]) * 0.5f
                verts[keep * 3 + 1] = (verts[u * 3 + 1] + verts[v * 3 + 1]) * 0.5f
                verts[keep * 3 + 2] = (verts[u * 3 + 2] + verts[v * 3 + 2]) * 0.5f
            }
            remap[drop] = keep
            touched[keep] = true
            touched[drop] = true
        }
    }

    private fun equalizeValences(verts: FloatBuffer, tris: IntBuffer) {
        val vertCount = verts.size / 3
        val triCount = tris.size / 3
        val valence = IntArray(vertCount)
        val edgeTable = LongEdgeTable(triCount * 2)
        val tData = tris.data
        for (t in 0 until triCount) {
            val a = tData[t * 3]
            val b = tData[t * 3 + 1]
            val c = tData[t * 3 + 2]
            registerEdge(edgeTable, valence, t, a, b)
            registerEdge(edgeTable, valence, t, b, c)
            registerEdge(edgeTable, valence, t, c, a)
        }
        val flipped = BooleanArray(triCount)
        val sharedScratch = IntArray(4)
        val normalScratch = FloatArray(9)
        val vData = verts.data
        for (slot in edgeTable.keys.indices) {
            if (edgeTable.keys[slot] == EMPTY_KEY || edgeTable.counts[slot] != 2) continue
            val t0 = edgeTable.val0[slot]
            val t1 = edgeTable.val1[slot]
            if (!flipped[t0] && !flipped[t1]) {
                if (tryFlipSharedEdge(vData, tData, valence, t0, t1, sharedScratch, normalScratch)) {
                    flipped[t0] = true
                    flipped[t1] = true
                }
            }
        }
    }

    @Suppress("LongParameterList")
    private fun tryFlipSharedEdge(
        verts: FloatArray,
        tris: IntArray,
        valence: IntArray,
        t0: Int,
        t1: Int,
        sharedOut: IntArray,
        normalScratch: FloatArray,
    ): Boolean {
        if (!findSharedDirectedEdge(tris, t0, t1, sharedOut)) return false
        val u = sharedOut[0]
        val v = sharedOut[1]
        val opp0 = sharedOut[2]
        val opp1 = sharedOut[3]
        val before = valenceError(valence[u]) + valenceError(valence[v]) + valenceError(valence[opp0]) + valenceError(valence[opp1])
        val after = valenceError(valence[u] - 1) + valenceError(valence[v] - 1) + valenceError(valence[opp0] + 1) + valenceError(valence[opp1] + 1)
        val shouldFlip = opp0 != opp1 && after < before && normalsAgreeAfterFlip(verts, u, v, opp0, opp1, normalScratch)
        if (shouldFlip) {
            tris[t0 * 3] = opp0
            tris[t0 * 3 + 1] = u
            tris[t0 * 3 + 2] = opp1
            tris[t1 * 3] = opp1
            tris[t1 * 3 + 1] = v
            tris[t1 * 3 + 2] = opp0
            valence[u]--
            valence[v]--
            valence[opp0]++
            valence[opp1]++
        }
        return shouldFlip
    }

    private fun tangentialRelax(verts: FloatBuffer, tris: IntBuffer, lockBoundaries: Boolean) {
        val vertCount = verts.size / 3
        val boundary = if (lockBoundaries) findBoundaryVertices(vertCount, tris) else BooleanArray(vertCount)
        val sumPos = FloatArray(vertCount * 3)
        val neighborCount = IntArray(vertCount)
        val normals = FloatArray(vertCount * 3)
        val triCount = tris.size / 3
        val vData = verts.data
        val tData = tris.data

        for (t in 0 until triCount) {
            val a = tData[t * 3]
            val b = tData[t * 3 + 1]
            val c = tData[t * 3 + 2]
            accumulateRelaxTri(vData, a, b, c, sumPos, neighborCount, normals)
        }
        for (v in 0 until vertCount) {
            if (!boundary[v] && neighborCount[v] > 0) {
                relaxSingleVertex(vData, v, sumPos, neighborCount[v], normals)
            }
        }
    }

    @Suppress("LongParameterList")
    private fun accumulateRelaxTri(
        verts: FloatArray,
        a: Int,
        b: Int,
        c: Int,
        sumPos: FloatArray,
        neighborCount: IntArray,
        normals: FloatArray,
    ) {
        val ax = verts[a * 3]
        val ay = verts[a * 3 + 1]
        val az = verts[a * 3 + 2]
        val bx = verts[b * 3]
        val by = verts[b * 3 + 1]
        val bz = verts[b * 3 + 2]
        val cx = verts[c * 3]
        val cy = verts[c * 3 + 1]
        val cz = verts[c * 3 + 2]
        val e1x = bx - ax
        val e1y = by - ay
        val e1z = bz - az
        val e2x = cx - ax
        val e2y = cy - ay
        val e2z = cz - az
        val nx = e1y * e2z - e1z * e2y
        val ny = e1z * e2x - e1x * e2z
        val nz = e1x * e2y - e1y * e2x

        normals[a * 3] += nx
        normals[a * 3 + 1] += ny
        normals[a * 3 + 2] += nz
        sumPos[a * 3] += bx + cx
        sumPos[a * 3 + 1] += by + cy
        sumPos[a * 3 + 2] += bz + cz
        neighborCount[a] += 2

        normals[b * 3] += nx
        normals[b * 3 + 1] += ny
        normals[b * 3 + 2] += nz
        sumPos[b * 3] += cx + ax
        sumPos[b * 3 + 1] += cy + ay
        sumPos[b * 3 + 2] += cz + az
        neighborCount[b] += 2

        normals[c * 3] += nx
        normals[c * 3 + 1] += ny
        normals[c * 3 + 2] += nz
        sumPos[c * 3] += ax + bx
        sumPos[c * 3 + 1] += ay + by
        sumPos[c * 3 + 2] += az + bz
        neighborCount[c] += 2
    }

    private fun relaxSingleVertex(
        verts: FloatArray,
        v: Int,
        sumPos: FloatArray,
        count: Int,
        normals: FloatArray,
    ) {
        val base = v * 3
        val inv = 1f / count
        val qx = sumPos[base] * inv - verts[base]
        val qy = sumPos[base + 1] * inv - verts[base + 1]
        val qz = sumPos[base + 2] * inv - verts[base + 2]
        val nx = normals[base]
        val ny = normals[base + 1]
        val nz = normals[base + 2]
        val nLen = sqrt(nx * nx + ny * ny + nz * nz)
        if (nLen <= REMESH_EPS) return
        val unx = nx / nLen
        val uny = ny / nLen
        val unz = nz / nLen
        val dot = qx * unx + qy * uny + qz * unz
        verts[base] += (qx - unx * dot) * RELAX_FACTOR
        verts[base + 1] += (qy - uny * dot) * RELAX_FACTOR
        verts[base + 2] += (qz - unz * dot) * RELAX_FACTOR
    }

    private fun compactResult(verts: FloatBuffer, tris: IntBuffer): Result {
        val vertCount = verts.size / 3
        val remap = IntArray(vertCount) { -1 }
        val outPos = FloatBuffer(verts.size)
        val outIdx = IntArray(tris.size)
        val vData = verts.data
        val tData = tris.data
        for (i in 0 until tris.size) {
            val old = tData[i]
            var mapped = remap[old]
            if (mapped < 0) {
                mapped = outPos.add3(vData[old * 3], vData[old * 3 + 1], vData[old * 3 + 2])
                remap[old] = mapped
            }
            outIdx[i] = mapped
        }
        return Result(outPos.toFloatArray(), outIdx)
    }

    private fun findBoundaryVertices(vertCount: Int, tris: IntBuffer): BooleanArray {
        val triCount = tris.size / 3
        val edgeCount = LongEdgeTable(triCount * 2)
        val tData = tris.data
        for (t in 0 until triCount) {
            val a = tData[t * 3]
            val b = tData[t * 3 + 1]
            val c = tData[t * 3 + 2]
            edgeCount.increment(undirectedEdgeKey(a, b))
            edgeCount.increment(undirectedEdgeKey(b, c))
            edgeCount.increment(undirectedEdgeKey(c, a))
        }
        val boundary = BooleanArray(vertCount)
        val keys = edgeCount.keys
        val counts = edgeCount.counts
        for (slot in keys.indices) {
            val key = keys[slot]
            if (key != EMPTY_KEY && counts[slot] == 1) {
                boundary[(key ushr 32).toInt()] = true
                boundary[(key and 0xFFFFFFFFL).toInt()] = true
            }
        }
        return boundary
    }

    private fun registerEdge(edgeTable: LongEdgeTable, valence: IntArray, tri: Int, u: Int, v: Int) {
        val key = undirectedEdgeKey(u, v)
        if (edgeTable.addTriangle(key, tri)) {
            valence[u]++
            valence[v]++
        }
    }

    private fun findSharedDirectedEdge(tris: IntArray, t0: Int, t1: Int, out: IntArray): Boolean {
        val b0 = t0 * 3
        val b1 = t1 * 3
        for (i in 0 until 3) {
            val u0 = tris[b0 + i]
            val v0 = tris[b0 + (i + 1) % 3]
            val opp0 = tris[b0 + (i + 2) % 3]
            for (j in 0 until 3) {
                val u1 = tris[b1 + j]
                val v1 = tris[b1 + (j + 1) % 3]
                if (u0 == v1 && v0 == u1) {
                    out[0] = u0
                    out[1] = v0
                    out[2] = opp0
                    out[3] = tris[b1 + (j + 2) % 3]
                    return true
                }
            }
        }
        return false
    }

    @Suppress("LongParameterList")
    private fun normalsAgreeAfterFlip(
        verts: FloatArray,
        u: Int,
        v: Int,
        opp0: Int,
        opp1: Int,
        scratch: FloatArray,
    ): Boolean {
        writeUnitNormal(verts, u, v, opp0, scratch, 0)
        writeUnitNormal(verts, opp0, u, opp1, scratch, 3)
        writeUnitNormal(verts, opp1, v, opp0, scratch, 6)
        val dot0 = scratch[0] * scratch[3] + scratch[1] * scratch[4] + scratch[2] * scratch[5]
        val dot1 = scratch[0] * scratch[6] + scratch[1] * scratch[7] + scratch[2] * scratch[8]
        return dot0 > FLIP_MIN_NORMAL_DOT && dot1 > FLIP_MIN_NORMAL_DOT
    }

    @Suppress("LongParameterList")
    private fun writeUnitNormal(verts: FloatArray, a: Int, b: Int, c: Int, out: FloatArray, base: Int) {
        val e1x = verts[b * 3] - verts[a * 3]
        val e1y = verts[b * 3 + 1] - verts[a * 3 + 1]
        val e1z = verts[b * 3 + 2] - verts[a * 3 + 2]
        val e2x = verts[c * 3] - verts[a * 3]
        val e2y = verts[c * 3 + 1] - verts[a * 3 + 1]
        val e2z = verts[c * 3 + 2] - verts[a * 3 + 2]
        val nx = e1y * e2z - e1z * e2y
        val ny = e1z * e2x - e1x * e2z
        val nz = e1x * e2y - e1y * e2x
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len > REMESH_EPS) {
            out[base] = nx / len
            out[base + 1] = ny / len
            out[base + 2] = nz / len
        } else {
            out[base] = 0f
            out[base + 1] = 0f
            out[base + 2] = 0f
        }
    }

    private fun valenceError(v: Int): Int = abs(v - IDEAL_VALENCE)

    private fun resolveRoot(remap: IntArray, start: Int): Int {
        var cur = start
        while (remap[cur] != cur) {
            remap[cur] = remap[remap[cur]]
            cur = remap[cur]
        }
        return cur
    }

    private fun bufDistSq(verts: FloatArray, a: Int, b: Int): Float {
        val dx = verts[b * 3] - verts[a * 3]
        val dy = verts[b * 3 + 1] - verts[a * 3 + 1]
        val dz = verts[b * 3 + 2] - verts[a * 3 + 2]
        return dx * dx + dy * dy + dz * dz
    }

    /** Unboxed growable `FloatArray` backing vertex positions. */
    private class FloatBuffer(initialCapacity: Int) {
        var data: FloatArray = FloatArray(initialCapacity.coerceAtLeast(MIN_BUFFER_CAPACITY))
        var size: Int = 0

        fun addAll(source: FloatArray) {
            ensureCapacity(size + source.size)
            source.copyInto(data, size)
            size += source.size
        }

        fun add3(x: Float, y: Float, z: Float): Int {
            val vertIdx = size / 3
            ensureCapacity(size + 3)
            data[size] = x
            data[size + 1] = y
            data[size + 2] = z
            size += 3
            return vertIdx
        }

        fun toFloatArray(): FloatArray = data.copyOf(size)

        private fun ensureCapacity(needed: Int) {
            if (needed <= data.size) return
            var next = data.size * 2
            while (next < needed) next *= 2
            data = data.copyOf(next)
        }
    }

    /** Unboxed growable `IntArray` backing triangle indices. */
    private class IntBuffer(initialCapacity: Int) {
        var data: IntArray = IntArray(initialCapacity.coerceAtLeast(MIN_BUFFER_CAPACITY))
        var size: Int = 0

        fun addAll(source: IntArray) {
            ensureCapacity(size + source.size)
            source.copyInto(data, size)
            size += source.size
        }

        fun add3(a: Int, b: Int, c: Int) {
            ensureCapacity(size + 3)
            data[size] = a
            data[size + 1] = b
            data[size + 2] = c
            size += 3
        }

        fun clear() {
            size = 0
        }

        private fun ensureCapacity(needed: Int) {
            if (needed <= data.size) return
            var next = data.size * 2
            while (next < needed) next *= 2
            data = data.copyOf(next)
        }
    }

    /**
     * Open-addressing primitive edge hash table keyed by non-negative packed `(u << 32) | v` keys,
     * eliminating boxed `Long` keys and per-edge `MutableList<Int>` allocations.
     */
    private class LongEdgeTable(expectedEntries: Int) {
        var keys: LongArray
        var val0: IntArray
        var val1: IntArray
        var counts: IntArray
        private var used: Int = 0

        init {
            val cap = nextPowerOfTwo((expectedEntries * 2).coerceAtLeast(MIN_BUFFER_CAPACITY))
            keys = LongArray(cap) { EMPTY_KEY }
            val0 = IntArray(cap)
            val1 = IntArray(cap)
            counts = IntArray(cap)
        }

        fun findOrInsertSlot(key: Long): Int {
            if ((used + 1) * 10 >= keys.size * 7) rehash()
            val mask = keys.size - 1
            var slot = mixHash(key) and mask
            while (true) {
                val existing = keys[slot]
                if (existing == key) return slot
                if (existing == EMPTY_KEY) {
                    keys[slot] = key
                    used++
                    return slot
                }
                slot = (slot + 1) and mask
            }
        }

        fun increment(key: Long) {
            val slot = findOrInsertSlot(key)
            counts[slot]++
        }

        fun addTriangle(key: Long, tri: Int): Boolean {
            val slot = findOrInsertSlot(key)
            val prev = counts[slot]
            if (prev == 0) {
                val0[slot] = tri
            } else if (prev == 1) {
                val1[slot] = tri
            }
            counts[slot] = prev + 1
            return prev == 0
        }

        private fun rehash() {
            val oldKeys = keys
            val oldVal0 = val0
            val oldVal1 = val1
            val oldCounts = counts
            val nextCap = oldKeys.size * 2
            val newKeys = LongArray(nextCap) { EMPTY_KEY }
            val newVal0 = IntArray(nextCap)
            val newVal1 = IntArray(nextCap)
            val newCounts = IntArray(nextCap)
            val mask = nextCap - 1
            for (i in oldKeys.indices) {
                val k = oldKeys[i]
                if (k == EMPTY_KEY) continue
                var slot = mixHash(k) and mask
                while (newKeys[slot] != EMPTY_KEY) slot = (slot + 1) and mask
                newKeys[slot] = k
                newVal0[slot] = oldVal0[i]
                newVal1[slot] = oldVal1[i]
                newCounts[slot] = oldCounts[i]
            }
            keys = newKeys
            val0 = newVal0
            val1 = newVal1
            counts = newCounts
        }

        private fun mixHash(key: Long): Int {
            var h = key xor (key ushr 33)
            h *= -0xae502812aa7333L
            h = h xor (h ushr 33)
            return h.toInt()
        }

        private fun nextPowerOfTwo(v: Int): Int {
            var n = 1
            while (n < v && n > 0) n = n shl 1
            return if (n > 0) n else 1 shl 30
        }
    }
}

private const val EMPTY_KEY = -1L
private const val MIN_BUFFER_CAPACITY = 16
private const val DEFAULT_ITERATIONS = 3
private const val SPLIT_FACTOR = 4f / 3f
private const val COLLAPSE_FACTOR = 4f / 5f
private const val RELAX_FACTOR = 0.5f
private const val IDEAL_VALENCE = 6
private const val FLIP_MIN_NORMAL_DOT = 0.6f
private const val REMESH_EPS = 1e-6f
