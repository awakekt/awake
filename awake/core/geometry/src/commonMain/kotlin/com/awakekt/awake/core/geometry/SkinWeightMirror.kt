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

/**
 * Coordinate axis normal to the symmetry plane used by [mirrorSkinWeights].
 */
enum class MirrorAxis {
    /** Reflects across the YZ plane (`x -> -x`). */
    X,

    /** Reflects across the XZ plane (`y -> -y`). */
    Y,

    /** Reflects across the XY plane (`z -> -z`). */
    Z,
}

/**
 * Half-space side along a [MirrorAxis] supplying authoritative skin weights in [mirrorSkinWeights].
 */
enum class MirrorSide {
    /** Copies skin weights from vertices with positive axis coordinates onto the negative side. */
    Positive,

    /** Copies skin weights from vertices with negative axis coordinates onto the positive side. */
    Negative,
}

/**
 * Asymmetric dominant-joint vertex counts detected between a paired left/right bone by
 * [auditSkinWeightSymmetry].
 *
 * @property leftJoint Bone/joint index for the first member of the mirrored pair.
 * @property rightJoint Bone/joint index for the opposite member of the mirrored pair.
 * @property leftVertexCount Number of vertices whose dominant skin influence is [leftJoint].
 * @property rightVertexCount Number of vertices whose dominant skin influence is [rightJoint].
 */
data class JointSymmetryMismatch(
    val leftJoint: Int,
    val rightJoint: Int,
    val leftVertexCount: Int,
    val rightVertexCount: Int,
)

/**
 * Summary returned by [auditSkinWeightSymmetry] detailing left/right dominant-joint balance and
 * triangle counts directly bridging pairs of distinct dominant joints.
 *
 * @property mismatches Paired joints whose relative dominant-vertex count discrepancy exceeds the
 *   configured tolerance ratio.
 * @property directBridgeCounts Number of triangles directly connecting each unordered pair of
 *   distinct dominant joints `(minJoint, maxJoint)`.
 * @property isSymmetric `true` when [mismatches] is empty.
 */
data class SkinWeightSymmetryReport(
    val mismatches: List<JointSymmetryMismatch>,
    val directBridgeCounts: Map<Pair<Int, Int>, Int>,
    val isSymmetric: Boolean,
)

/**
 * Audits left/right skin-weight symmetry across [jointPairs] and tallies triangles directly
 * bridging distinct dominant joints.
 *
 * Each vertex is assigned to its dominant joint (the joint index holding the largest summed weight
 * across the 4 skinning slots). A paired entry `(left, right)` is flagged in
 * [SkinWeightSymmetryReport.mismatches] whenever
 * `|leftCount - rightCount| / max(leftCount, rightCount) > toleranceRatio`. Both unidirectional
 * (`L -> R`) and bidirectional (`L -> R, R -> L`) pair maps are supported without duplicate reports.
 *
 * @param jointPairs Map pairing left and right joint indices.
 * @param toleranceRatio Maximum tolerated relative difference in dominant-vertex count (`>= 0`).
 * @return [SkinWeightSymmetryReport] listing asymmetric pairs and cross-bone bridge triangle counts.
 */
fun MeshGeometry.auditSkinWeightSymmetry(
    jointPairs: Map<Int, Int>,
    toleranceRatio: Float = DEFAULT_SYMMETRY_TOLERANCE_RATIO,
): SkinWeightSymmetryReport {
    require(toleranceRatio.isFinite() && toleranceRatio >= 0f) {
        "toleranceRatio must be finite and >= 0, got $toleranceRatio."
    }
    val jOff = format.floatOffsetOf(VertexSemantic.JointIndices)
    val wOff = format.floatOffsetOf(VertexSemantic.JointWeights)
    require(jOff >= 0 && wOff >= 0) {
        "MeshGeometry must carry JointIndices and JointWeights attributes to audit skin symmetry."
    }

    val stride = format.strideFloats
    val vertCount = vertices.size / stride
    val dominantJoint = IntArray(vertCount) { NO_JOINT }
    val dominantCounts = HashMap<Int, Int>()
    for (v in 0 until vertCount) {
        val dom = findDominantJoint(vertices, v * stride, jOff, wOff)
        dominantJoint[v] = dom
        if (dom != NO_JOINT) {
            dominantCounts[dom] = (dominantCounts[dom] ?: 0) + 1
        }
    }

    val mismatches = collectSymmetryMismatches(jointPairs, dominantCounts, toleranceRatio)
    val bridgeCounts = collectDirectBridgeCounts(indices, dominantJoint)
    return SkinWeightSymmetryReport(
        mismatches = mismatches,
        directBridgeCounts = bridgeCounts,
        isSymmetric = mismatches.isEmpty(),
    )
}

/**
 * Repairs asymmetric GPU skin weights by mirroring the 4-slot joint weights from [sourceSide] onto
 * the opposite side of [axis] while swapping paired joint indices bidirectionally through
 * [jointPairs].
 *
 * Vertex positions, normals, colors, UVs, tangents, and triangle indices are copied bit-identically.
 * Vertices lying on the center plane (`|coord| <= centerTolerance`) or having no source vertex
 * within [maxMatchDistance] of their mirrored coordinate are preserved untouched.
 *
 * @param jointPairs Map pairing left and right joint indices (treated bidirectionally).
 * @param sourceSide Half-space side supplying the authoritative skin weights.
 * @param axis Symmetry plane axis across which coordinates are mirrored.
 * @param centerTolerance Half-width around zero treated as the center symmetry plane (`>= 0`).
 * @param maxMatchDistance Maximum Euclidean distance from a mirrored target coordinate to its
 *   matched source vertex (`>= 0`).
 * @return New [MeshGeometry] with mirrored skin weights and untouched geometry attributes.
 */
fun MeshGeometry.mirrorSkinWeights(
    jointPairs: Map<Int, Int>,
    sourceSide: MirrorSide = MirrorSide.Positive,
    axis: MirrorAxis = MirrorAxis.X,
    centerTolerance: Float = DEFAULT_CENTER_TOLERANCE,
    maxMatchDistance: Float = DEFAULT_MAX_MATCH_DISTANCE,
): MeshGeometry {
    require(centerTolerance.isFinite() && centerTolerance >= 0f) {
        "centerTolerance must be finite and >= 0, got $centerTolerance."
    }
    require(maxMatchDistance.isFinite() && maxMatchDistance >= 0f) {
        "maxMatchDistance must be finite and >= 0, got $maxMatchDistance."
    }
    val posOff = format.floatOffsetOf(VertexSemantic.Position)
    val jOff = format.floatOffsetOf(VertexSemantic.JointIndices)
    val wOff = format.floatOffsetOf(VertexSemantic.JointWeights)
    require(posOff >= 0 && jOff >= 0 && wOff >= 0) {
        "MeshGeometry must carry Position, JointIndices, and JointWeights attributes to mirror skin weights."
    }

    val stride = format.strideFloats
    val vertCount = vertices.size / stride
    val outVerts = vertices.copyOf()
    if (vertCount == 0) return MeshGeometry(outVerts, indices.copyOf(), format)

    val swapMap = buildBidirectionalJointMap(jointPairs)
    val cellSize = max(maxMatchDistance, MIN_CELL_SIZE).toDouble()
    val invCellSize = 1.0 / cellSize
    val sourceGrid = buildSourceVertexGrid(vertices, stride, posOff, vertCount, sourceSide, axis, centerTolerance, invCellSize)
    val maxDistSq = maxMatchDistance.toDouble() * maxMatchDistance.toDouble()

    for (v in 0 until vertCount) {
        val base = v * stride
        val px = vertices[base + posOff]
        val py = vertices[base + posOff + 1]
        val pz = vertices[base + posOff + 2]
        if (!isOnTargetSide(axisCoord(px, py, pz, axis), sourceSide, centerTolerance)) continue

        val mx = if (axis == MirrorAxis.X) -px else px
        val my = if (axis == MirrorAxis.Y) -py else py
        val mz = if (axis == MirrorAxis.Z) -pz else pz
        val matched = findNearestSourceVertex(
            sourceGrid, vertices, stride, posOff, mx.toDouble(), my.toDouble(), mz.toDouble(), invCellSize, maxDistSq,
        )
        if (matched >= 0) {
            copySwappedSkinSlots(vertices, matched * stride, outVerts, base, jOff, wOff, swapMap)
        }
    }
    return MeshGeometry(outVerts, indices.copyOf(), format)
}

private fun findDominantJoint(verts: FloatArray, base: Int, jOff: Int, wOff: Int): Int {
    val slotJoints = IntArray(MIRROR_SKIN_SLOTS)
    val slotSums = FloatArray(MIRROR_SKIN_SLOTS)
    var uniqueCount = 0
    for (s in 0 until MIRROR_SKIN_SLOTS) {
        val w = verts[base + wOff + s]
        if (!w.isFinite() || w <= 0f) continue
        val j = verts[base + jOff + s].toRawBits()
        var found = -1
        for (u in 0 until uniqueCount) {
            if (slotJoints[u] == j) {
                found = u
                break
            }
        }
        if (found >= 0) {
            slotSums[found] += w
        } else {
            slotJoints[uniqueCount] = j
            slotSums[uniqueCount] = w
            uniqueCount++
        }
    }
    var bestJoint = NO_JOINT
    var bestWeight = 0f
    for (u in 0 until uniqueCount) {
        if (slotSums[u] > bestWeight) {
            bestWeight = slotSums[u]
            bestJoint = slotJoints[u]
        }
    }
    return bestJoint
}

private fun collectSymmetryMismatches(
    jointPairs: Map<Int, Int>,
    dominantCounts: Map<Int, Int>,
    toleranceRatio: Float,
): List<JointSymmetryMismatch> {
    val seenPairs = HashSet<Long>(jointPairs.size)
    val mismatches = ArrayList<JointSymmetryMismatch>()
    for ((left, right) in jointPairs) {
        if (left != right && seenPairs.add(canonicalJointPairKey(left, right))) {
            val lc = dominantCounts[left] ?: 0
            val rc = dominantCounts[right] ?: 0
            val maxCount = max(lc, rc)
            if (maxCount > 0 && abs(lc - rc).toFloat() / maxCount.toFloat() > toleranceRatio) {
                mismatches += JointSymmetryMismatch(
                    leftJoint = left,
                    rightJoint = right,
                    leftVertexCount = lc,
                    rightVertexCount = rc,
                )
            }
        }
    }
    return mismatches
}

private fun collectDirectBridgeCounts(
    indices: IntArray,
    dominantJoint: IntArray,
): Map<Pair<Int, Int>, Int> {
    val counts = LinkedHashMap<Pair<Int, Int>, Int>()
    val triCount = indices.size / 3
    val vertCount = dominantJoint.size
    for (t in 0 until triCount) {
        val i0 = indices[t * 3]
        val i1 = indices[t * 3 + 1]
        val i2 = indices[t * 3 + 2]
        if (i0 !in 0 until vertCount || i1 !in 0 until vertCount || i2 !in 0 until vertCount) continue
        val j0 = dominantJoint[i0]
        val j1 = dominantJoint[i1]
        val j2 = dominantJoint[i2]
        incrementBridgePair(counts, j0, j1)
        if (j2 != j0) incrementBridgePair(counts, j1, j2)
        if (j2 != j1) incrementBridgePair(counts, j0, j2)
    }
    return counts
}

private fun incrementBridgePair(counts: MutableMap<Pair<Int, Int>, Int>, a: Int, b: Int) {
    if (a == NO_JOINT || b == NO_JOINT || a == b) return
    val key = if (a < b) a to b else b to a
    counts[key] = (counts[key] ?: 0) + 1
}

private fun buildBidirectionalJointMap(jointPairs: Map<Int, Int>): HashMap<Int, Int> {
    val swap = HashMap<Int, Int>(jointPairs.size * 2)
    for ((a, b) in jointPairs) {
        swap[a] = b
        swap[b] = a
    }
    return swap
}

@Suppress("LongParameterList")
private fun buildSourceVertexGrid(
    verts: FloatArray,
    stride: Int,
    posOff: Int,
    vertCount: Int,
    sourceSide: MirrorSide,
    axis: MirrorAxis,
    centerTolerance: Float,
    invCellSize: Double,
): HashMap<Long, MutableList<Int>> {
    val grid = HashMap<Long, MutableList<Int>>()
    for (v in 0 until vertCount) {
        val base = v * stride + posOff
        val px = verts[base]
        val py = verts[base + 1]
        val pz = verts[base + 2]
        if (!isOnSourceSide(axisCoord(px, py, pz, axis), sourceSide, centerTolerance)) continue
        val cx = floor(px.toDouble() * invCellSize).toLong()
        val cy = floor(py.toDouble() * invCellSize).toLong()
        val cz = floor(pz.toDouble() * invCellSize).toLong()
        val key = mirrorCellHash(cx, cy, cz)
        grid.getOrPut(key) { ArrayList(4) }.add(v)
    }
    return grid
}

@Suppress("LongParameterList", "NestedBlockDepth")
private fun findNearestSourceVertex(
    grid: Map<Long, List<Int>>,
    verts: FloatArray,
    stride: Int,
    posOff: Int,
    mx: Double,
    my: Double,
    mz: Double,
    invCellSize: Double,
    maxDistSq: Double,
): Int {
    val cx = floor(mx * invCellSize).toLong()
    val cy = floor(my * invCellSize).toLong()
    val cz = floor(mz * invCellSize).toLong()
    var bestVertex = -1
    var bestDistSq = maxDistSq
    for (dx in -1L..1L) {
        for (dy in -1L..1L) {
            for (dz in -1L..1L) {
                val bucket = grid[mirrorCellHash(cx + dx, cy + dy, cz + dz)] ?: continue
                for (i in bucket.indices) {
                    val cand = bucket[i]
                    val base = cand * stride + posOff
                    val ox = verts[base].toDouble() - mx
                    val oy = verts[base + 1].toDouble() - my
                    val oz = verts[base + 2].toDouble() - mz
                    val dSq = ox * ox + oy * oy + oz * oz
                    if (isCloserCandidate(dSq, bestDistSq, cand, bestVertex)) {
                        bestDistSq = dSq
                        bestVertex = cand
                    }
                }
            }
        }
    }
    return bestVertex
}

private fun isCloserCandidate(dSq: Double, bestDistSq: Double, cand: Int, bestVertex: Int): Boolean {
    if (dSq > bestDistSq) return false
    return bestVertex == -1 || dSq < bestDistSq || cand < bestVertex
}

@Suppress("LongParameterList")
private fun copySwappedSkinSlots(
    srcVerts: FloatArray,
    srcBase: Int,
    dstVerts: FloatArray,
    dstBase: Int,
    jOff: Int,
    wOff: Int,
    swapMap: Map<Int, Int>,
) {
    for (s in 0 until MIRROR_SKIN_SLOTS) {
        val rawJoint = srcVerts[srcBase + jOff + s].toRawBits()
        val weight = srcVerts[srcBase + wOff + s]
        val swappedJoint = swapMap[rawJoint] ?: rawJoint
        dstVerts[dstBase + jOff + s] = Float.fromBits(swappedJoint)
        dstVerts[dstBase + wOff + s] = weight
    }
}

private fun axisCoord(x: Float, y: Float, z: Float, axis: MirrorAxis): Float = when (axis) {
    MirrorAxis.X -> x
    MirrorAxis.Y -> y
    MirrorAxis.Z -> z
}

private fun isOnSourceSide(coord: Float, sourceSide: MirrorSide, centerTolerance: Float): Boolean = when (sourceSide) {
    MirrorSide.Positive -> coord > centerTolerance
    MirrorSide.Negative -> coord < -centerTolerance
}

private fun isOnTargetSide(coord: Float, sourceSide: MirrorSide, centerTolerance: Float): Boolean = when (sourceSide) {
    MirrorSide.Positive -> coord < -centerTolerance
    MirrorSide.Negative -> coord > centerTolerance
}

private fun canonicalJointPairKey(a: Int, b: Int): Long {
    val lo = min(a, b).toLong() and 0xFFFFFFFFL
    val hi = max(a, b).toLong() and 0xFFFFFFFFL
    return (lo shl 32) or hi
}

private fun mirrorCellHash(cx: Long, cy: Long, cz: Long): Long {
    var h = HASH_SEED
    h = HASH_MULTIPLIER * h + cx
    h = HASH_MULTIPLIER * h + cy
    h = HASH_MULTIPLIER * h + cz
    return h
}

private const val NO_JOINT = -1
private const val MIRROR_SKIN_SLOTS = 4
private const val DEFAULT_SYMMETRY_TOLERANCE_RATIO = 0.25f
private const val DEFAULT_CENTER_TOLERANCE = 1e-3f
private const val DEFAULT_MAX_MATCH_DISTANCE = 0.05f
private const val MIN_CELL_SIZE = 1e-4f
private const val HASH_MULTIPLIER = 31L
private const val HASH_SEED = 1125899906842597L
