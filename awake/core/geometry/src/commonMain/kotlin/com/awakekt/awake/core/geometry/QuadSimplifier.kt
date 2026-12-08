/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("TooManyFunctions")

package com.awakekt.awake.core.geometry

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Quad-preserving mesh simplification in pure Kotlin Multiplatform:
 *
 * - [unsubdivide] collapses 2x2 regular quad patches back into single quads (4x reduction per
 *   iteration — the exact inverse of Catmull-Clark and regular grid subdivision) while preventing
 *   T-junctions.
 * - [simplify] decimates quad meshes toward an arbitrary [targetQuadRatio] by collapsing
 *   lowest-error **quad chords (edge rings / poly-strips)** scored by Garland-Heckbert QEM plus
 *   aspect-ratio regularization, keeping concentric animation edge loops intact instead of
 *   breaking them into irregular triangles.
 */
object QuadSimplifier {
    private const val QUAD_VERTS = 4
    private const val POS_FLOATS = 3
    private const val QUADRIC_FLOATS = 10
    private const val MIN_SURVIVING_QUADS = 4
    private const val MIN_CLOSED_RING_LEN = 4
    private const val LENGTH_REG_WEIGHT = 0.02
    private const val COLLINEAR_BOUNDARY_DOT = -0.98f
    private const val MIN_FLIP_NORMAL_DOT = 0.25f
    private const val EPS = 1e-6f

    /**
     * Simplified quad mesh paired with a full vertex remap table from original vertex indices
     * into the surviving compacted vertices (for remapping UVs, normals, colors, and skin weights).
     *
     * @property quadMesh Surviving quad-dominant mesh.
     * @property vertexRemap Mapping from original vertex index to surviving vertex index (`-1` if unreferenced).
     */
    data class Result(
        val quadMesh: MeshQuadrangulator.QuadMesh,
        val vertexRemap: IntArray,
    )

    /**
     * Collapses regular 2x2 quad patches back into 1 quad per patch for [iterations] sweeps
     * (4x quad reduction per sweep on subdivided grids, cubes, spheres, and tubes).
     *
     * @param mesh Source [MeshQuadrangulator.QuadMesh].
     * @param iterations Number of un-subdivide passes (`>= 1`).
     * @return Watertight [Result] with zero T-junctions and composed `vertexRemap`.
     */
    fun unsubdivide(mesh: MeshQuadrangulator.QuadMesh, iterations: Int = 1): Result {
        require(iterations >= 1) { "iterations must be >= 1, got $iterations." }
        val origVertCount = mesh.positions.size / POS_FLOATS
        var current = mesh
        var composedRemap = IntArray(origVertCount) { it }

        repeat(iterations) {
            val step = QuadUnsubdivider.unsubdivideOnce(current)
            if (step.quadMesh.quadCount == current.quadCount) return Result(current, composedRemap)
            composedRemap = composeRemap(composedRemap, step.vertexRemap)
            current = step.quadMesh
        }
        return Result(current, composedRemap)
    }

    /**
     * Decimates [mesh] toward `mesh.quadCount * targetQuadRatio` quads by iteratively collapsing
     * the lowest-cost valid quad chord (edge ring / poly-strip) scored by QEM plus rung-length
     * regularization so surviving faces remain clean, well-proportioned quads.
     *
     * @param mesh Source [MeshQuadrangulator.QuadMesh].
     * @param targetQuadRatio Target fraction of surviving quads in `0f..1f`.
     * @param lockBoundaries When `true`, pins curved open rims and boundary corners at their exact
     *   3D coordinates while allowing collinear boundary seams to slide smoothly in place.
     * @return Compacted [Result] preserving quad topology and tracking `vertexRemap`.
     */
    fun simplify(
        mesh: MeshQuadrangulator.QuadMesh,
        targetQuadRatio: Float,
        lockBoundaries: Boolean = true,
    ): Result {
        val ratio = targetQuadRatio.coerceIn(0f, 1f)
        val vertCount = mesh.positions.size / POS_FLOATS
        val quadCount = mesh.quadCount
        val targetQuads = (quadCount * ratio).roundToInt().coerceAtLeast(MIN_SURVIVING_QUADS)
        if (quadCount <= targetQuads) {
            return Result(
                quadMesh = MeshQuadrangulator.QuadMesh(
                    mesh.positions.copyOf(),
                    mesh.quads.copyOf(),
                    mesh.remainingTriangles.copyOf(),
                ),
                vertexRemap = IntArray(vertCount) { it },
            )
        }

        val state = ChordState(
            pos = mesh.positions.copyOf(),
            quads = mesh.quads.copyOf(),
            quadAlive = BooleanArray(quadCount) { true },
            remap = IntArray(vertCount) { it },
            quadrics = buildInitialQuadrics(mesh.positions, mesh.quads, quadCount),
            isBoundary = BooleanArray(vertCount),
            isPinned = BooleanArray(vertCount),
            aliveQuads = quadCount,
        )
        markBoundaryAndPinnedVertices(state, lockBoundaries)

        while (state.aliveQuads > targetQuads) {
            val best = findBestCollapsibleChord(state, lockBoundaries) ?: break
            applyChordCollapse(state, best)
        }

        val survivingQuads = collectAliveQuads(state)
        return compactQuadMeshResult(state.pos, survivingQuads, mesh.remainingTriangles, state.remap)
    }

    private class ChordState(
        val pos: FloatArray,
        val quads: IntArray,
        val quadAlive: BooleanArray,
        val remap: IntArray,
        val quadrics: DoubleArray,
        val isBoundary: BooleanArray,
        val isPinned: BooleanArray,
        var aliveQuads: Int,
    )

    private class ChordCandidate(
        val quads: IntArray,
        val sideA: IntArray,
        val sideB: IntArray,
        val targetPos: FloatArray,
        val cost: Double,
    )

    private fun composeRemap(prev: IntArray, next: IntArray): IntArray = IntArray(prev.size) { i ->
        val p = prev[i]
        if (p in next.indices) next[p] else -1
    }

    private fun buildInitialQuadrics(pos: FloatArray, quads: IntArray, quadCount: Int): DoubleArray {
        val vertCount = pos.size / POS_FLOATS
        val quadrics = DoubleArray(vertCount * QUADRIC_FLOATS)
        for (q in 0 until quadCount) {
            val b = q * QUAD_VERTS
            val v0 = quads[b]
            val v1 = quads[b + 1]
            val v2 = quads[b + 2]
            val v3 = quads[b + 3]
            accumulateTriQuadric(pos, quadrics, v0, v1, v2)
            accumulateTriQuadric(pos, quadrics, v0, v2, v3)
        }
        return quadrics
    }

    private fun accumulateTriQuadric(pos: FloatArray, quadrics: DoubleArray, i0: Int, i1: Int, i2: Int) {
        val x0 = pos[i0 * 3].toDouble()
        val y0 = pos[i0 * 3 + 1].toDouble()
        val z0 = pos[i0 * 3 + 2].toDouble()
        val e1x = pos[i1 * 3].toDouble() - x0
        val e1y = pos[i1 * 3 + 1].toDouble() - y0
        val e1z = pos[i1 * 3 + 2].toDouble() - z0
        val e2x = pos[i2 * 3].toDouble() - x0
        val e2y = pos[i2 * 3 + 1].toDouble() - y0
        val e2z = pos[i2 * 3 + 2].toDouble() - z0
        var nx = e1y * e2z - e1z * e2y
        var ny = e1z * e2x - e1x * e2z
        var nz = e1x * e2y - e1y * e2x
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len <= 1e-12) return
        nx /= len
        ny /= len
        nz /= len
        val d = -(nx * x0 + ny * y0 + nz * z0)
        addPlaneToVertex(quadrics, i0, nx, ny, nz, d)
        addPlaneToVertex(quadrics, i1, nx, ny, nz, d)
        addPlaneToVertex(quadrics, i2, nx, ny, nz, d)
    }

    private fun addPlaneToVertex(quadrics: DoubleArray, v: Int, a: Double, b: Double, c: Double, d: Double) {
        val base = v * QUADRIC_FLOATS
        quadrics[base + 0] += a * a
        quadrics[base + 1] += a * b
        quadrics[base + 2] += a * c
        quadrics[base + 3] += a * d
        quadrics[base + 4] += b * b
        quadrics[base + 5] += b * c
        quadrics[base + 6] += b * d
        quadrics[base + 7] += c * c
        quadrics[base + 8] += c * d
        quadrics[base + 9] += d * d
    }

    private fun markBoundaryAndPinnedVertices(state: ChordState, lockBoundaries: Boolean) {
        val edgeCount = HashMap<Long, Int>(state.quadAlive.size * 2)
        for (q in state.quadAlive.indices) {
            val b = q * QUAD_VERTS
            for (k in 0 until QUAD_VERTS) {
                val key = undirectedEdgeKey(state.quads[b + k], state.quads[b + (k + 1) % QUAD_VERTS])
                edgeCount[key] = (edgeCount[key] ?: 0) + 1
            }
        }
        val boundaryNeighbors = HashMap<Int, MutableList<Int>>()
        for ((key, count) in edgeCount) {
            if (count != 1) continue
            val u = (key ushr 32).toInt()
            val v = (key and 0xFFFFFFFFL).toInt()
            state.isBoundary[u] = true
            state.isBoundary[v] = true
            boundaryNeighbors.getOrPut(u) { ArrayList(2) }.add(v)
            boundaryNeighbors.getOrPut(v) { ArrayList(2) }.add(u)
        }
        if (!lockBoundaries) return
        for ((v, nbrs) in boundaryNeighbors) {
            if (nbrs.size != 2 || !areBoundaryEdgesCollinear(state.pos, v, nbrs[0], nbrs[1])) {
                state.isPinned[v] = true
            }
        }
    }

    private fun areBoundaryEdgesCollinear(pos: FloatArray, center: Int, n0: Int, n1: Int): Boolean {
        val cx = pos[center * 3]
        val cy = pos[center * 3 + 1]
        val cz = pos[center * 3 + 2]
        val d0x = pos[n0 * 3] - cx
        val d0y = pos[n0 * 3 + 1] - cy
        val d0z = pos[n0 * 3 + 2] - cz
        val d1x = pos[n1 * 3] - cx
        val d1y = pos[n1 * 3 + 1] - cy
        val d1z = pos[n1 * 3 + 2] - cz
        val l0 = sqrt(d0x * d0x + d0y * d0y + d0z * d0z)
        val l1 = sqrt(d1x * d1x + d1y * d1y + d1z * d1z)
        if (l0 <= EPS || l1 <= EPS) return false
        val dot = (d0x * d1x + d0y * d1y + d0z * d1z) / (l0 * l1)
        return dot <= COLLINEAR_BOUNDARY_DOT
    }

    private fun findBestCollapsibleChord(state: ChordState, lockBoundaries: Boolean): ChordCandidate? {
        val edgeToQuads = buildLiveEdgeAdjacency(state)
        val visitedChordKey = HashSet<Long>(state.aliveQuads * 2)
        val candidates = ArrayList<ChordCandidate>()

        for (q in state.quadAlive.indices) {
            if (!state.quadAlive[q]) continue
            // Each quad has 2 orthogonal chord directions: axis 0 (edges 0 & 2) and axis 1 (edges 1 & 3).
            for (axis in 0 until 2) {
                val key = (q.toLong() shl 1) or axis.toLong()
                if (key in visitedChordKey) continue
                traceChord(state, edgeToQuads, q, axis, visitedChordKey, lockBoundaries)?.let(candidates::add)
            }
        }
        candidates.sortBy { it.cost }
        for (cand in candidates) {
            if (!chordCausesNormalFlip(state, cand)) return cand
        }
        return null
    }

    private fun buildLiveEdgeAdjacency(state: ChordState): HashMap<Long, IntArray> {
        val map = HashMap<Long, IntArray>(state.aliveQuads * 2)
        for (q in state.quadAlive.indices) {
            if (!state.quadAlive[q]) continue
            val b = q * QUAD_VERTS
            for (k in 0 until QUAD_VERTS) {
                val key = undirectedEdgeKey(state.quads[b + k], state.quads[b + (k + 1) % QUAD_VERTS])
                val arr = map[key]
                if (arr == null) {
                    map[key] = intArrayOf(q, -1, 1)
                } else {
                    if (arr[2] == 1) arr[1] = q
                    arr[2]++
                }
            }
        }
        return map
    }

    @Suppress("LongParameterList")
    private fun traceChord(
        state: ChordState,
        edgeToQuads: Map<Long, IntArray>,
        startQuad: Int,
        startAxis: Int,
        visitedChordKey: MutableSet<Long>,
        lockBoundaries: Boolean,
    ): ChordCandidate? {
        val b = startQuad * QUAD_VERTS
        val startA = state.quads[b + startAxis]
        val startB = state.quads[b + (startAxis + 1) % QUAD_VERTS]
        val oppStartA = state.quads[b + (startAxis + 3) % QUAD_VERTS]
        val oppStartB = state.quads[b + (startAxis + 2) % QUAD_VERTS]
        val forward = walkChordDirection(state, edgeToQuads, startQuad, startA, startB, visitedChordKey)
        val backward = if (forward.hitStart) {
            ChordWalk(ArrayList(), ArrayList(), ArrayList())
        } else {
            walkChordDirection(state, edgeToQuads, startQuad, oppStartA, oppStartB, visitedChordKey)
        }
        visitedChordKey.add((startQuad.toLong() shl 1) or startAxis.toLong())

        val quadList = ArrayList<Int>(forward.quads.size + backward.quads.size + 1)
        val sideA = ArrayList<Int>(quadList.size + 2)
        val sideB = ArrayList<Int>(quadList.size + 2)
        assembleChordLists(startQuad, startA, startB, oppStartA, oppStartB, forward, backward, quadList, sideA, sideB)

        val badClosed = forward.hitStart && quadList.size < MIN_CLOSED_RING_LEN
        return if (badClosed || !hasDisjointRungs(sideA, sideB)) {
            null
        } else {
            scoreChordCandidate(state, quadList.toIntArray(), sideA.toIntArray(), sideB.toIntArray(), lockBoundaries)
        }
    }

    @Suppress("LongParameterList")
    private fun assembleChordLists(
        startQuad: Int,
        startA: Int,
        startB: Int,
        oppStartA: Int,
        oppStartB: Int,
        forward: ChordWalk,
        backward: ChordWalk,
        quadList: MutableList<Int>,
        sideA: MutableList<Int>,
        sideB: MutableList<Int>,
    ) {
        if (!forward.hitStart) {
            for (i in backward.quads.lastIndex downTo 0) quadList.add(backward.quads[i])
            for (i in backward.sideA.lastIndex downTo 0) {
                sideA.add(backward.sideA[i])
                sideB.add(backward.sideB[i])
            }
            sideA.add(oppStartA)
            sideB.add(oppStartB)
        }
        quadList.add(startQuad)
        sideA.add(startA)
        sideB.add(startB)
        for (i in forward.quads.indices) quadList.add(forward.quads[i])
        for (i in forward.sideA.indices) {
            sideA.add(forward.sideA[i])
            sideB.add(forward.sideB[i])
        }
    }

    private class ChordWalk(
        val quads: ArrayList<Int>,
        val sideA: ArrayList<Int>,
        val sideB: ArrayList<Int>,
        var hitStart: Boolean = false,
    )

    @Suppress("LongParameterList")
    private fun walkChordDirection(
        state: ChordState,
        edgeToQuads: Map<Long, IntArray>,
        startQuad: Int,
        firstA: Int,
        firstB: Int,
        visitedChordKey: MutableSet<Long>,
    ): ChordWalk {
        val walk = ChordWalk(ArrayList(), ArrayList(), ArrayList())
        var curQuad = startQuad
        var a = firstA
        var b = firstB
        val seenQuads = HashSet<Int>()
        seenQuads.add(startQuad)
        var running = true

        while (running) {
            val nextQuad = stepAcrossEdge(edgeToQuads, curQuad, a, b)
            if (nextQuad == startQuad) {
                walk.hitStart = true
                running = false
            } else if (nextQuad < 0 || !seenQuads.add(nextQuad)) {
                running = false
            } else {
                val oppEdge = findOppositeEdge(state.quads, nextQuad, a, b)
                if (oppEdge == null) {
                    running = false
                } else {
                    visitedChordKey.add((nextQuad.toLong() shl 1) or (oppEdge[2].toLong() and 1L))
                    walk.quads.add(nextQuad)
                    a = oppEdge[0]
                    b = oppEdge[1]
                    walk.sideA.add(a)
                    walk.sideB.add(b)
                    curQuad = nextQuad
                }
            }
        }
        return walk
    }

    private fun stepAcrossEdge(edgeToQuads: Map<Long, IntArray>, curQuad: Int, a: Int, b: Int): Int {
        val adj = edgeToQuads[undirectedEdgeKey(a, b)]
        return if (adj != null && adj[2] == 2) {
            if (adj[0] == curQuad) adj[1] else adj[0]
        } else {
            -1
        }
    }

    private fun findOppositeEdge(quads: IntArray, q: Int, a: Int, b: Int): IntArray? {
        val base = q * QUAD_VERTS
        var found: IntArray? = null
        var k = 0
        while (k < QUAD_VERTS && found == null) {
            val u = quads[base + k]
            val v = quads[base + (k + 1) % QUAD_VERTS]
            found = when {
                u == a && v == b -> intArrayOf(quads[base + (k + 3) % QUAD_VERTS], quads[base + (k + 2) % QUAD_VERTS], k)
                u == b && v == a -> intArrayOf(quads[base + (k + 2) % QUAD_VERTS], quads[base + (k + 3) % QUAD_VERTS], k)
                else -> null
            }
            k++
        }
        return found
    }

    private fun hasDisjointRungs(sideA: List<Int>, sideB: List<Int>): Boolean {
        val seen = HashSet<Int>(sideA.size * 2)
        for (i in sideA.indices) {
            if (sideA[i] == sideB[i] || !seen.add(sideA[i]) || !seen.add(sideB[i])) return false
        }
        return true
    }

    private fun scoreChordCandidate(
        state: ChordState,
        quads: IntArray,
        sideA: IntArray,
        sideB: IntArray,
        lockBoundaries: Boolean,
    ): ChordCandidate? {
        val rungs = sideA.size
        val targetPos = FloatArray(rungs * POS_FLOATS)
        var totalCost = 0.0
        for (i in 0 until rungs) {
            val a = sideA[i]
            val b = sideB[i]
            val pinnedBoth = lockBoundaries && state.isPinned[a] && state.isPinned[b]
            if (pinnedBoth) return null
            writeRungTargetPos(state, a, b, lockBoundaries, targetPos, i * POS_FLOATS)
            val tx = targetPos[i * POS_FLOATS].toDouble()
            val ty = targetPos[i * POS_FLOATS + 1].toDouble()
            val tz = targetPos[i * POS_FLOATS + 2].toDouble()
            val qem = evalCombinedQuadric(state.quadrics, a, b, tx, ty, tz)
            val dx = (state.pos[b * 3] - state.pos[a * 3]).toDouble()
            val dy = (state.pos[b * 3 + 1] - state.pos[a * 3 + 1]).toDouble()
            val dz = (state.pos[b * 3 + 2] - state.pos[a * 3 + 2]).toDouble()
            totalCost += qem + LENGTH_REG_WEIGHT * (dx * dx + dy * dy + dz * dz)
        }
        return ChordCandidate(quads, sideA, sideB, targetPos, totalCost / rungs)
    }

    @Suppress("LongParameterList")
    private fun writeRungTargetPos(
        state: ChordState,
        a: Int,
        b: Int,
        lockBoundaries: Boolean,
        out: FloatArray,
        base: Int,
    ) {
        val pinA = lockBoundaries && (state.isPinned[a] || (state.isBoundary[a] && !state.isBoundary[b]))
        val pinB = lockBoundaries && (state.isPinned[b] || (state.isBoundary[b] && !state.isBoundary[a]))
        when {
            pinA && !pinB -> copyPos(state.pos, a, out, base)
            pinB && !pinA -> copyPos(state.pos, b, out, base)
            else -> {
                out[base] = (state.pos[a * 3] + state.pos[b * 3]) * 0.5f
                out[base + 1] = (state.pos[a * 3 + 1] + state.pos[b * 3 + 1]) * 0.5f
                out[base + 2] = (state.pos[a * 3 + 2] + state.pos[b * 3 + 2]) * 0.5f
            }
        }
    }

    private fun copyPos(pos: FloatArray, v: Int, out: FloatArray, base: Int) {
        out[base] = pos[v * 3]
        out[base + 1] = pos[v * 3 + 1]
        out[base + 2] = pos[v * 3 + 2]
    }

    private fun evalCombinedQuadric(
        q: DoubleArray,
        a: Int,
        b: Int,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val ba = a * QUADRIC_FLOATS
        val bb = b * QUADRIC_FLOATS
        val q0 = q[ba + 0] + q[bb + 0]
        val q1 = q[ba + 1] + q[bb + 1]
        val q2 = q[ba + 2] + q[bb + 2]
        val q3 = q[ba + 3] + q[bb + 3]
        val q4 = q[ba + 4] + q[bb + 4]
        val q5 = q[ba + 5] + q[bb + 5]
        val q6 = q[ba + 6] + q[bb + 6]
        val q7 = q[ba + 7] + q[bb + 7]
        val q8 = q[ba + 8] + q[bb + 8]
        val q9 = q[ba + 9] + q[bb + 9]
        val err = q0 * x * x + 2.0 * q1 * x * y + 2.0 * q2 * x * z + 2.0 * q3 * x +
            q4 * y * y + 2.0 * q5 * y * z + 2.0 * q6 * y +
            q7 * z * z + 2.0 * q8 * z + q9
        return if (err > 0.0) err else 0.0
    }

    private fun chordCausesNormalFlip(state: ChordState, chord: ChordCandidate): Boolean {
        val removed = HashSet<Int>(chord.quads.size * 2)
        for (q in chord.quads) removed.add(q)
        val overrideIdx = HashMap<Int, Int>(chord.sideA.size * 2)
        for (i in chord.sideA.indices) {
            overrideIdx[chord.sideA[i]] = i
            overrideIdx[chord.sideB[i]] = i
        }
        val oldN = FloatArray(3)
        val newN = FloatArray(3)
        val tempPos = FloatArray(12)

        for (q in state.quadAlive.indices) {
            if (state.quadAlive[q] && q !in removed) {
                if (quadFlipsUnderChord(state, chord, overrideIdx, q, oldN, newN, tempPos)) return true
            }
        }
        return false
    }

    @Suppress("LongParameterList")
    private fun quadFlipsUnderChord(
        state: ChordState,
        chord: ChordCandidate,
        overrideIdx: Map<Int, Int>,
        q: Int,
        oldN: FloatArray,
        newN: FloatArray,
        tempPos: FloatArray,
    ): Boolean {
        val b = q * QUAD_VERTS
        val v0 = state.quads[b]
        val v1 = state.quads[b + 1]
        val v2 = state.quads[b + 2]
        val v3 = state.quads[b + 3]
        if (!touchesAnyVertex(overrideIdx, v0, v1, v2, v3) || !quadNormalUnit(state.pos, v0, v1, v2, v3, oldN)) {
            return false
        }
        writeSubstitutedQuad(state.pos, chord.targetPos, overrideIdx, v0, v1, v2, v3, tempPos)
        val okNew = quadNormalUnit(tempPos, 0, 1, 2, 3, newN)
        val dot = oldN[0] * newN[0] + oldN[1] * newN[1] + oldN[2] * newN[2]
        return !okNew || dot < MIN_FLIP_NORMAL_DOT
    }

    private fun touchesAnyVertex(map: Map<Int, Int>, v0: Int, v1: Int, v2: Int, v3: Int): Boolean {
        val firstPair = v0 in map || v1 in map
        val secondPair = v2 in map || v3 in map
        return firstPair || secondPair
    }

    @Suppress("LongParameterList")
    private fun writeSubstitutedQuad(
        pos: FloatArray,
        targetPos: FloatArray,
        overrideIdx: Map<Int, Int>,
        v0: Int,
        v1: Int,
        v2: Int,
        v3: Int,
        out: FloatArray,
    ) {
        val corners = intArrayOf(v0, v1, v2, v3)
        for (k in 0 until QUAD_VERTS) {
            val v = corners[k]
            val rung = overrideIdx[v]
            if (rung != null) {
                out[k * 3] = targetPos[rung * 3]
                out[k * 3 + 1] = targetPos[rung * 3 + 1]
                out[k * 3 + 2] = targetPos[rung * 3 + 2]
            } else {
                out[k * 3] = pos[v * 3]
                out[k * 3 + 1] = pos[v * 3 + 1]
                out[k * 3 + 2] = pos[v * 3 + 2]
            }
        }
    }

    private fun applyChordCollapse(state: ChordState, chord: ChordCandidate) {
        for (q in chord.quads) {
            if (state.quadAlive[q]) {
                state.quadAlive[q] = false
                state.aliveQuads--
            }
        }
        for (i in chord.sideA.indices) {
            val a = resolveRemapRoot(state.remap, chord.sideA[i])
            val b = resolveRemapRoot(state.remap, chord.sideB[i])
            if (a == b) continue
            state.pos[a * 3] = chord.targetPos[i * 3]
            state.pos[a * 3 + 1] = chord.targetPos[i * 3 + 1]
            state.pos[a * 3 + 2] = chord.targetPos[i * 3 + 2]
            for (k in 0 until QUADRIC_FLOATS) {
                state.quadrics[a * QUADRIC_FLOATS + k] += state.quadrics[b * QUADRIC_FLOATS + k]
            }
            state.isBoundary[a] = state.isBoundary[a] || state.isBoundary[b]
            state.isPinned[a] = state.isPinned[a] || state.isPinned[b]
            state.remap[b] = a
        }
        for (q in state.quadAlive.indices) {
            if (!state.quadAlive[q]) continue
            val base = q * QUAD_VERTS
            val v0 = resolveRemapRoot(state.remap, state.quads[base])
            val v1 = resolveRemapRoot(state.remap, state.quads[base + 1])
            val v2 = resolveRemapRoot(state.remap, state.quads[base + 2])
            val v3 = resolveRemapRoot(state.remap, state.quads[base + 3])
            state.quads[base] = v0
            state.quads[base + 1] = v1
            state.quads[base + 2] = v2
            state.quads[base + 3] = v3
            if (!allFourDistinct(v0, v1, v2, v3)) {
                state.quadAlive[q] = false
                state.aliveQuads--
            }
        }
    }

    private fun collectAliveQuads(state: ChordState): IntArray {
        val out = IntArray(state.aliveQuads * QUAD_VERTS)
        var cursor = 0
        for (q in state.quadAlive.indices) {
            if (!state.quadAlive[q]) continue
            val b = q * QUAD_VERTS
            out[cursor++] = state.quads[b]
            out[cursor++] = state.quads[b + 1]
            out[cursor++] = state.quads[b + 2]
            out[cursor++] = state.quads[b + 3]
        }
        return out
    }
}

/**
 * Paired GPU-ready triangulated [MeshGeometry] and its underlying quad-dominant [QuadMesh]
 * returned by [MeshGeometry.simplifyQuads].
 *
 * @property geometry GPU-ready mesh with preserved/remapped attributes (normals, UVs, colors, skin weights).
 * @property quadMesh Quad-dominant topology whose `quadWireframeEdges()` render clean diagonal-free quad loops.
 */
data class QuadSimplifiedGeometry(
    val geometry: MeshGeometry,
    val quadMesh: MeshQuadrangulator.QuadMesh,
)

/**
 * Converts this [MeshGeometry] to quads, simplifies it toward [targetQuadRatio] via QEM quad-chord
 * collapse ([QuadSimplifier.simplify]), and remaps all interleaved attributes — including
 * normalized top-4 GPU skin weights — into a GPU-ready [MeshGeometry] alongside the clean
 * [MeshQuadrangulator.QuadMesh].
 *
 * @param targetQuadRatio Target surviving quad ratio (`0f..1f`).
 * @param lockBoundaries When `true`, pins curved open rims and corners at exact 3D coordinates.
 * @param quadrangulateConfig Dihedral and rectangularity settings for the initial tris-to-quads pass.
 * @return [QuadSimplifiedGeometry] containing both the skinned GPU mesh and clean quad wireframe mesh.
 */
fun MeshGeometry.simplifyQuads(
    targetQuadRatio: Float,
    lockBoundaries: Boolean = true,
    quadrangulateConfig: MeshQuadrangulator.Config = MeshQuadrangulator.Config(),
): QuadSimplifiedGeometry {
    val sourceQuads = MeshQuadrangulator.quadrangulate(this, quadrangulateConfig)
    val simplified = QuadSimplifier.simplify(sourceQuads, targetQuadRatio, lockBoundaries)
    val triIndices = simplified.quadMesh.toTriangles()
    val remapped = remapMeshAttributes(this, simplified.quadMesh.positions, triIndices, simplified.vertexRemap)
    return QuadSimplifiedGeometry(remapped, simplified.quadMesh)
}
