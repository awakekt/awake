/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("TooManyFunctions")

package com.awakekt.awake.core.geometry

import kotlin.math.sqrt

/**
 * Internal 2x2 checkerboard un-subdivision pass (exact inverse of Catmull-Clark and regular grid
 * subdivision) with T-junction pruning so output meshes stay watertight.
 */
internal object QuadUnsubdivider {
    private const val QUAD_VERTS = 4
    private const val TRI_VERTS = 3
    private const val POS_FLOATS = 3

    private class PatchCandidate(
        val center: Int,
        val quads: IntArray,
        val spokes: IntArray,
        val corners: IntArray,
        val seedPriority: Int,
    )

    fun unsubdivideOnce(mesh: MeshQuadrangulator.QuadMesh): QuadSimplifier.Result {
        val vertCount = mesh.positions.size / POS_FLOATS
        val quadCount = mesh.quadCount
        if (quadCount < 4) return identityResult(mesh, vertCount)

        val incidence = buildVertexQuadIncidence(vertCount, mesh.quads, quadCount)
        val boundary = findQuadBoundaryVertices(vertCount, mesh.quads, quadCount, mesh.remainingTriangles)
        val candidates = collectPatchCandidates(vertCount, mesh.quads, incidence, boundary)
        return if (candidates.isEmpty()) {
            identityResult(mesh, vertCount)
        } else {
            val selected = selectCheckerboardPatches(candidates, incidence, quadCount)
            val pruned = pruneTJunctionPatches(selected, incidence, boundary)
            emitUnsubdividedMesh(mesh, vertCount, quadCount, pruned)
        }
    }

    private fun identityResult(mesh: MeshQuadrangulator.QuadMesh, vertCount: Int): QuadSimplifier.Result =
        QuadSimplifier.Result(
            quadMesh = MeshQuadrangulator.QuadMesh(
                mesh.positions.copyOf(),
                mesh.quads.copyOf(),
                mesh.remainingTriangles.copyOf(),
            ),
            vertexRemap = IntArray(vertCount) { it },
        )

    private fun buildVertexQuadIncidence(vertCount: Int, quads: IntArray, quadCount: Int): Array<IntArray> {
        val counts = IntArray(vertCount)
        for (i in 0 until quadCount * QUAD_VERTS) counts[quads[i]]++
        val result = Array(vertCount) { IntArray(counts[it]) }
        val cursor = IntArray(vertCount)
        for (q in 0 until quadCount) {
            val base = q * QUAD_VERTS
            for (k in 0 until QUAD_VERTS) {
                val v = quads[base + k]
                result[v][cursor[v]++] = q
            }
        }
        return result
    }

    private fun findQuadBoundaryVertices(
        vertCount: Int,
        quads: IntArray,
        quadCount: Int,
        remainingTris: IntArray,
    ): BooleanArray {
        val edgeCount = HashMap<Long, Int>(quadCount * 2 + remainingTris.size)
        for (q in 0 until quadCount) {
            val b = q * QUAD_VERTS
            for (k in 0 until QUAD_VERTS) {
                val key = undirectedEdgeKey(quads[b + k], quads[b + (k + 1) % QUAD_VERTS])
                edgeCount[key] = (edgeCount[key] ?: 0) + 1
            }
        }
        val triCount = remainingTris.size / TRI_VERTS
        for (t in 0 until triCount) {
            val b = t * TRI_VERTS
            for (k in 0 until TRI_VERTS) {
                val key = undirectedEdgeKey(remainingTris[b + k], remainingTris[b + (k + 1) % TRI_VERTS])
                edgeCount[key] = (edgeCount[key] ?: 0) + 1
            }
        }
        val boundary = BooleanArray(vertCount)
        for ((key, count) in edgeCount) {
            if (count == 1) {
                boundary[(key ushr 32).toInt()] = true
                boundary[(key and 0xFFFFFFFFL).toInt()] = true
            }
        }
        return boundary
    }

    private fun collectPatchCandidates(
        vertCount: Int,
        quads: IntArray,
        incidence: Array<IntArray>,
        boundary: BooleanArray,
    ): Map<Int, PatchCandidate> {
        val out = HashMap<Int, PatchCandidate>()
        for (v in 0 until vertCount) {
            if (boundary[v] || incidence[v].size != 4) continue
            buildPatchCandidate(v, quads, incidence, boundary)?.let { out[v] = it }
        }
        return out
    }

    private fun buildPatchCandidate(
        center: Int,
        quads: IntArray,
        incidence: Array<IntArray>,
        boundary: BooleanArray,
    ): PatchCandidate? {
        val inc = incidence[center]
        val orderedQuads = IntArray(4)
        val spokes = IntArray(4)
        val corners = IntArray(4)
        val used = BooleanArray(4)

        orderedQuads[0] = inc[0]
        used[0] = true
        val firstCornerIdx = indexInQuad(quads, inc[0], center)
        if (firstCornerIdx < 0) return null
        val b0 = inc[0] * QUAD_VERTS
        spokes[0] = quads[b0 + (firstCornerIdx + 1) % QUAD_VERTS]
        corners[0] = quads[b0 + (firstCornerIdx + 2) % QUAD_VERTS]
        var nextSpoke = quads[b0 + (firstCornerIdx + 3) % QUAD_VERTS]
        var complete = true

        for (step in 1 until 4) {
            val found = findNextQuadAroundCenter(quads, inc, used, center, nextSpoke)
            if (found == null) {
                complete = false
                break
            }
            used[found] = true
            val q = inc[found]
            orderedQuads[step] = q
            val ci = indexInQuad(quads, q, center)
            val b = q * QUAD_VERTS
            spokes[step] = quads[b + (ci + 1) % QUAD_VERTS]
            corners[step] = quads[b + (ci + 2) % QUAD_VERTS]
            nextSpoke = quads[b + (ci + 3) % QUAD_VERTS]
        }
        val valid = complete &&
            nextSpoke == spokes[0] &&
            allFourDistinct(corners) &&
            spokesEligible(spokes, incidence, boundary)
        return if (valid) {
            PatchCandidate(center, orderedQuads, spokes, corners, computeSeedPriority(corners, incidence, boundary))
        } else {
            null
        }
    }

    private fun findNextQuadAroundCenter(
        quads: IntArray,
        inc: IntArray,
        used: BooleanArray,
        center: Int,
        expectedFirstSpoke: Int,
    ): Int? {
        for (i in 0 until 4) {
            if (used[i]) continue
            val q = inc[i]
            val ci = indexInQuad(quads, q, center)
            if (ci >= 0 && quads[q * QUAD_VERTS + (ci + 1) % QUAD_VERTS] == expectedFirstSpoke) {
                return i
            }
        }
        return null
    }

    private fun spokesEligible(spokes: IntArray, incidence: Array<IntArray>, boundary: BooleanArray): Boolean {
        for (s in spokes) {
            val deg = incidence[s].size
            val ok = if (boundary[s]) deg == 2 else deg == 4
            if (!ok) return false
        }
        return true
    }

    private fun computeSeedPriority(corners: IntArray, incidence: Array<IntArray>, boundary: BooleanArray): Int {
        var score = 0
        for (c in corners) {
            if (boundary[c]) score += 4
            if (incidence[c].size != 4) score += 6
        }
        return score
    }

    private fun selectCheckerboardPatches(
        candidates: Map<Int, PatchCandidate>,
        incidence: Array<IntArray>,
        quadCount: Int,
    ): MutableList<PatchCandidate> {
        val spokeToCandidates = HashMap<Int, MutableList<PatchCandidate>>(candidates.size * 4)
        for (cand in candidates.values) {
            for (s in cand.spokes) spokeToCandidates.getOrPut(s) { ArrayList(2) }.add(cand)
        }
        val sortedSeeds = candidates.values.sortedWith(compareByDescending<PatchCandidate> { it.seedPriority }.thenBy { it.center })
        val quadClaimed = BooleanArray(quadCount)
        val visitedCenter = HashSet<Int>(candidates.size)
        val selected = ArrayList<PatchCandidate>(candidates.size / 2 + 1)
        val queue = ArrayDeque<PatchCandidate>()

        for (seed in sortedSeeds) {
            if (seed.center in visitedCenter || anyQuadClaimed(seed.quads, quadClaimed)) continue
            visitedCenter.add(seed.center)
            claimQuads(seed.quads, quadClaimed)
            selected.add(seed)
            queue.addLast(seed)

            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                for (spoke in cur.spokes) {
                    val nextCenter = findOppositeCenterAcrossSpoke(cur, spoke, spokeToCandidates, incidence)
                    if (nextCenter != null && nextCenter.center !in visitedCenter && !anyQuadClaimed(nextCenter.quads, quadClaimed)) {
                        visitedCenter.add(nextCenter.center)
                        claimQuads(nextCenter.quads, quadClaimed)
                        selected.add(nextCenter)
                        queue.addLast(nextCenter)
                    }
                }
            }
        }
        return selected
    }

    private fun findOppositeCenterAcrossSpoke(
        cur: PatchCandidate,
        spoke: Int,
        spokeToCandidates: Map<Int, List<PatchCandidate>>,
        incidence: Array<IntArray>,
    ): PatchCandidate? = if (incidence[spoke].size == 4) {
        spokeToCandidates[spoke]?.firstOrNull { cand -> cand.center != cur.center && !sharesAnyQuad(cur.quads, cand.quads) }
    } else {
        null
    }

    private fun pruneTJunctionPatches(
        selected: MutableList<PatchCandidate>,
        incidence: Array<IntArray>,
        boundary: BooleanArray,
    ): List<PatchCandidate> {
        val active = BooleanArray(selected.size) { true }
        val spokeUsage = HashMap<Int, Int>(selected.size * 4)
        for (p in selected) {
            for (s in p.spokes) spokeUsage[s] = (spokeUsage[s] ?: 0) + 1
        }
        var changed = true
        while (changed) {
            changed = false
            for (i in selected.indices) {
                if (active[i] && !arePatchSpokesClosed(selected[i], spokeUsage, incidence, boundary)) {
                    active[i] = false
                    for (s in selected[i].spokes) spokeUsage[s] = (spokeUsage[s] ?: 1) - 1
                    changed = true
                }
            }
        }
        return selected.indices.filter { active[it] }.map { selected[it] }
    }

    private fun arePatchSpokesClosed(
        patch: PatchCandidate,
        spokeUsage: Map<Int, Int>,
        incidence: Array<IntArray>,
        boundary: BooleanArray,
    ): Boolean {
        for (s in patch.spokes) {
            val needed = if (boundary[s]) 1 else 2
            val invalidBoundary = boundary[s] && incidence[s].size != 2
            if ((spokeUsage[s] ?: 0) < needed || invalidBoundary) return false
        }
        return true
    }

    private fun emitUnsubdividedMesh(
        mesh: MeshQuadrangulator.QuadMesh,
        vertCount: Int,
        quadCount: Int,
        patches: List<PatchCandidate>,
    ): QuadSimplifier.Result {
        val consumedQuad = BooleanArray(quadCount)
        val rawRemap = IntArray(vertCount) { it }
        val outQuads = ArrayList<Int>(quadCount * QUAD_VERTS)

        for (p in patches) {
            for (q in p.quads) consumedQuad[q] = true
            rawRemap[p.center] = p.corners[0]
            for (k in 0 until 4) {
                rawRemap[p.spokes[k]] = p.corners[k]
            }
            outQuads.add(p.corners[0])
            outQuads.add(p.corners[1])
            outQuads.add(p.corners[2])
            outQuads.add(p.corners[3])
        }
        for (q in 0 until quadCount) {
            if (consumedQuad[q]) continue
            val b = q * QUAD_VERTS
            outQuads.add(mesh.quads[b])
            outQuads.add(mesh.quads[b + 1])
            outQuads.add(mesh.quads[b + 2])
            outQuads.add(mesh.quads[b + 3])
        }
        return compactQuadMeshResult(mesh.positions, outQuads.toIntArray(), mesh.remainingTriangles, rawRemap)
    }

    private fun indexInQuad(quads: IntArray, q: Int, vertex: Int): Int {
        val b = q * QUAD_VERTS
        for (k in 0 until QUAD_VERTS) {
            if (quads[b + k] == vertex) return k
        }
        return -1
    }

    private fun allFourDistinct(v: IntArray): Boolean = allFourDistinct(v[0], v[1], v[2], v[3])

    private fun anyQuadClaimed(quads: IntArray, claimed: BooleanArray): Boolean {
        for (q in quads) if (claimed[q]) return true
        return false
    }

    private fun claimQuads(quads: IntArray, claimed: BooleanArray) {
        for (q in quads) claimed[q] = true
    }

    private fun sharesAnyQuad(a: IntArray, b: IntArray): Boolean {
        for (qa in a) {
            for (qb in b) if (qa == qb) return true
        }
        return false
    }
}

/**
 * Compacts surviving vertices referenced by [quads] and [remainingTris] (resolving [rawRemap])
 * into a tight [QuadSimplifier.Result] with clean indices and full `vertexRemap`.
 */
internal fun compactQuadMeshResult(
    positions: FloatArray,
    quads: IntArray,
    remainingTris: IntArray,
    rawRemap: IntArray,
): QuadSimplifier.Result {
    val vertCount = positions.size / 3
    val compactIdx = IntArray(vertCount) { -1 }
    val outPos = ArrayList<Float>(positions.size)

    fun mapVertex(v: Int): Int {
        val r = resolveRemapRoot(rawRemap, v)
        var dst = compactIdx[r]
        if (dst < 0) {
            dst = outPos.size / 3
            compactIdx[r] = dst
            outPos.add(positions[r * 3])
            outPos.add(positions[r * 3 + 1])
            outPos.add(positions[r * 3 + 2])
        }
        return dst
    }

    val finalQuads = ArrayList<Int>(quads.size)
    var i = 0
    while (i + 3 < quads.size) {
        val a = mapVertex(quads[i])
        val b = mapVertex(quads[i + 1])
        val c = mapVertex(quads[i + 2])
        val d = mapVertex(quads[i + 3])
        if (allFourDistinct(a, b, c, d)) {
            finalQuads.add(a)
            finalQuads.add(b)
            finalQuads.add(c)
            finalQuads.add(d)
        }
        i += 4
    }

    val finalTris = ArrayList<Int>(remainingTris.size)
    var t = 0
    while (t + 2 < remainingTris.size) {
        val a = mapVertex(remainingTris[t])
        val b = mapVertex(remainingTris[t + 1])
        val c = mapVertex(remainingTris[t + 2])
        if (a != b && b != c && c != a) {
            finalTris.add(a)
            finalTris.add(b)
            finalTris.add(c)
        }
        t += 3
    }

    val fullRemap = IntArray(vertCount) { old ->
        val r = resolveRemapRoot(rawRemap, old)
        compactIdx[r]
    }
    return QuadSimplifier.Result(
        quadMesh = MeshQuadrangulator.QuadMesh(outPos.toFloatArray(), finalQuads.toIntArray(), finalTris.toIntArray()),
        vertexRemap = fullRemap,
    )
}

internal fun allFourDistinct(a: Int, b: Int, c: Int, d: Int): Boolean {
    val pair0 = a != b && a != c && a != d
    val pair1 = b != c && b != d && c != d
    return pair0 && pair1
}

internal fun resolveRemapRoot(remap: IntArray, start: Int): Int {
    var cur = start
    while (remap[cur] != cur) {
        remap[cur] = remap[remap[cur]]
        cur = remap[cur]
    }
    return cur
}

internal fun quadNormalUnit(pos: FloatArray, a: Int, b: Int, c: Int, d: Int, out: FloatArray): Boolean {
    val d1x = pos[c * 3] - pos[a * 3]
    val d1y = pos[c * 3 + 1] - pos[a * 3 + 1]
    val d1z = pos[c * 3 + 2] - pos[a * 3 + 2]
    val d2x = pos[d * 3] - pos[b * 3]
    val d2y = pos[d * 3 + 1] - pos[b * 3 + 1]
    val d2z = pos[d * 3 + 2] - pos[b * 3 + 2]
    val nx = d1y * d2z - d1z * d2y
    val ny = d1z * d2x - d1x * d2z
    val nz = d1x * d2y - d1y * d2x
    val len = sqrt(nx * nx + ny * ny + nz * nz)
    if (len <= 1e-7f) return false
    out[0] = nx / len
    out[1] = ny / len
    out[2] = nz / len
    return true
}
