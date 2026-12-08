/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.geometry

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Deformation and topology quality audit complementing [MeshGeometry.validate].
 *
 * Flags mesh characteristics that pass structural validation yet deform poorly under skeletal
 * skinning, IK bending, or subdivision: non-manifold edges, open boundary holes, sliver triangles,
 * extreme vertex valence poles, and low quad-flow conversion ratio.
 *
 * @property vertexCount Total vertices in the mesh.
 * @property triangleCount Total triangles in the mesh.
 * @property nonManifoldEdgeCount Edges shared by 3 or more triangles.
 * @property openBoundaryEdgeCount Edges belonging to only 1 triangle (seams or holes).
 * @property sliverTriangleCount Triangles whose aspect ratio (`longestEdge / minAltitude`) exceeds the audit threshold.
 * @property highValencePoleCount Vertices with more than [HIGH_VALENCE_LIMIT] incident edges (prone to pinching under skinning).
 * @property quadCoverage Fraction in `0f..1f` of triangles convertible into clean quads via [MeshQuadrangulator].
 */
data class MeshTopologyReport(
    val vertexCount: Int,
    val triangleCount: Int,
    val nonManifoldEdgeCount: Int,
    val openBoundaryEdgeCount: Int,
    val sliverTriangleCount: Int,
    val highValencePoleCount: Int,
    val quadCoverage: Float,
) {
    /** Whether the mesh is watertight and manifold (`nonManifoldEdgeCount == 0 && openBoundaryEdgeCount == 0`). */
    val isClosedManifold: Boolean get() = nonManifoldEdgeCount == 0 && openBoundaryEdgeCount == 0

    /** Thresholds shared with [auditTopology]. */
    companion object {
        /** Default aspect ratio above which a triangle counts as a skinny sliver. */
        const val DEFAULT_SLIVER_ASPECT_RATIO: Float = 8f

        /** Edge valence above which a vertex is flagged as a high-valence deformation pole. */
        const val HIGH_VALENCE_LIMIT: Int = 7
    }
}

/**
 * Audits the topological and deformation quality of this [MeshGeometry].
 *
 * @param sliverAspectRatio Aspect ratio threshold (`longestEdge / minAltitude`) for counting skinny sliver triangles.
 * @return [MeshTopologyReport] summarizing manifoldness, boundaries, slivers, poles, and quad flow.
 */
fun MeshGeometry.auditTopology(
    sliverAspectRatio: Float = MeshTopologyReport.DEFAULT_SLIVER_ASPECT_RATIO,
): MeshTopologyReport {
    val positions = extractPositions(this)
    val vertexCount = positions.size / 3
    val triCount = indices.size / 3
    if (vertexCount == 0 || triCount == 0) {
        return MeshTopologyReport(vertexCount, triCount, 0, 0, 0, 0, 0f)
    }

    val edgeCounts = HashMap<Long, Int>(triCount * 2)
    val valence = IntArray(vertexCount)
    var slivers = 0
    for (t in 0 until triCount) {
        val a = indices[t * 3]
        val b = indices[t * 3 + 1]
        val c = indices[t * 3 + 2]
        incrementEdgeCount(edgeCounts, a, b, valence)
        incrementEdgeCount(edgeCounts, b, c, valence)
        incrementEdgeCount(edgeCounts, c, a, valence)
        if (triangleAspectRatio(positions, a, b, c) > sliverAspectRatio) slivers++
    }

    var nonManifold = 0
    var openBoundary = 0
    for (count in edgeCounts.values) {
        when {
            count > 2 -> nonManifold++
            count == 1 -> openBoundary++
        }
    }
    var highPoles = 0
    for (v in valence) {
        if (v > MeshTopologyReport.HIGH_VALENCE_LIMIT) highPoles++
    }
    val quadMesh = MeshQuadrangulator.quadrangulate(positions, indices)
    return MeshTopologyReport(
        vertexCount = vertexCount,
        triangleCount = triCount,
        nonManifoldEdgeCount = nonManifold,
        openBoundaryEdgeCount = openBoundary,
        sliverTriangleCount = slivers,
        highValencePoleCount = highPoles,
        quadCoverage = quadMesh.quadCoverage,
    )
}

private fun incrementEdgeCount(edgeCounts: MutableMap<Long, Int>, u: Int, v: Int, valence: IntArray) {
    val key = undirectedEdgeKey(u, v)
    val prev = edgeCounts[key] ?: 0
    edgeCounts[key] = prev + 1
    if (prev == 0) {
        if (u in valence.indices) valence[u]++
        if (v in valence.indices) valence[v]++
    }
}

private fun triangleAspectRatio(pos: FloatArray, a: Int, b: Int, c: Int): Float {
    val ab = edgeLen(pos, a, b)
    val bc = edgeLen(pos, b, c)
    val ca = edgeLen(pos, c, a)
    val longest = max(ab, max(bc, ca))
    val e1x = pos[b * 3] - pos[a * 3]
    val e1y = pos[b * 3 + 1] - pos[a * 3 + 1]
    val e1z = pos[b * 3 + 2] - pos[a * 3 + 2]
    val e2x = pos[c * 3] - pos[a * 3]
    val e2y = pos[c * 3 + 1] - pos[a * 3 + 1]
    val e2z = pos[c * 3 + 2] - pos[a * 3 + 2]
    val cx = e1y * e2z - e1z * e2y
    val cy = e1z * e2x - e1x * e2z
    val cz = e1x * e2y - e1y * e2x
    val twiceArea = sqrt(cx * cx + cy * cy + cz * cz)
    if (twiceArea <= AREA_EPS) return Float.POSITIVE_INFINITY
    val minAltitude = twiceArea / longest
    return longest / minAltitude
}

private fun edgeLen(pos: FloatArray, a: Int, b: Int): Float {
    val dx = pos[b * 3] - pos[a * 3]
    val dy = pos[b * 3 + 1] - pos[a * 3 + 1]
    val dz = pos[b * 3 + 2] - pos[a * 3 + 2]
    return sqrt(dx * dx + dy * dy + dz * dz)
}

private const val AREA_EPS = 1e-8f
