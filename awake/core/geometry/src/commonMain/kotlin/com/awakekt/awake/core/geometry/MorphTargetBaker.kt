/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.geometry

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Per-vertex displacement target (blendshape / morph target) applied on top of a base mesh.
 *
 * [positionDeltas] stores three floats `(dx, dy, dz)` per vertex; optional [normalDeltas] stores
 * three floats per vertex; optional [regionMask] stores one scalar mask weight per vertex in
 * `[0, 1]` scaling the target's influence locally.
 *
 * @property id Stable identifier matching the target name (for example from a glTF `targetNames` list).
 * @property positionDeltas Flattened per-vertex position offsets (`vertexCount * 3` floats).
 * @property normalDeltas Optional flattened per-vertex normal offsets (`vertexCount * 3` floats).
 * @property regionMask Optional per-vertex attenuation mask (`vertexCount` floats in `[0, 1]`).
 */
class MorphTarget(
    val id: String,
    val positionDeltas: FloatArray,
    val normalDeltas: FloatArray? = null,
    val regionMask: FloatArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MorphTarget) return false
        return id == other.id &&
            positionDeltas.contentEquals(other.positionDeltas) &&
            nullableFloatArrayEquals(normalDeltas, other.normalDeltas) &&
            nullableFloatArrayEquals(regionMask, other.regionMask)
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = HASH_PRIME * result + positionDeltas.contentHashCode()
        result = HASH_PRIME * result + (normalDeltas?.contentHashCode() ?: 0)
        result = HASH_PRIME * result + (regionMask?.contentHashCode() ?: 0)
        return result
    }

    override fun toString(): String = "MorphTarget(id=$id, vertices=${positionDeltas.size / VEC3_STRIDE})"

    private fun nullableFloatArrayEquals(a: FloatArray?, b: FloatArray?): Boolean = when {
        a == null && b == null -> true
        a != null && b != null -> a.contentEquals(b)
        else -> false
    }

    private companion object {
        const val HASH_PRIME = 31
        const val VEC3_STRIDE = 3
    }
}

/**
 * Output arrays produced by [MorphTargetBaker.bake].
 *
 * @property positions Baked vertex positions (`vertexCount * 3` floats).
 * @property normals Baked, re-normalized vertex normals (`vertexCount * 3` floats).
 */
class BakedMorphGeometry(
    val positions: FloatArray,
    val normals: FloatArray,
)

/**
 * Engine-neutral CPU morph-target (blendshape) baker supporting weighted accumulation, optional
 * per-vertex regional masks, and unit normal re-normalization.
 */
object MorphTargetBaker {
    private const val WEIGHT_EPSILON = 1e-4f
    private const val NORMAL_EPSILON = 1e-6f
    private const val VEC3_STRIDE = 3

    /**
     * Bakes [morphTargets] weighted by [weights] onto copies of [basePositions] and [baseNormals].
     *
     * @param basePositions Rest-pose vertex positions (`vertexCount * 3` floats).
     * @param baseNormals Rest-pose vertex normals (`vertexCount * 3` floats).
     * @param morphTargets Morph targets to accumulate.
     * @param weights Map from [MorphTarget.id] to signed scalar blend weight.
     * @return Newly allocated [BakedMorphGeometry] containing the deformed positions and unit normals.
     */
    fun bake(
        basePositions: FloatArray,
        baseNormals: FloatArray,
        morphTargets: List<MorphTarget>,
        weights: Map<String, Float>,
    ): BakedMorphGeometry {
        val outPositions = FloatArray(basePositions.size)
        val outNormals = FloatArray(baseNormals.size)
        bakeInto(basePositions, baseNormals, morphTargets, weights, outPositions, outNormals)
        return BakedMorphGeometry(outPositions, outNormals)
    }

    /**
     * Zero-allocation variant of [bake] writing deformed positions and unit normals directly into
     * caller-owned [outPositions] and [outNormals] buffers.
     *
     * @param basePositions Rest-pose vertex positions (`vertexCount * 3` floats).
     * @param baseNormals Rest-pose vertex normals (`vertexCount * 3` floats).
     * @param morphTargets Morph targets to accumulate.
     * @param weights Map from [MorphTarget.id] to signed scalar blend weight.
     * @param outPositions Destination position buffer (same length as [basePositions]).
     * @param outNormals Destination normal buffer (same length as [baseNormals]).
     */
    fun bakeInto(
        basePositions: FloatArray,
        baseNormals: FloatArray,
        morphTargets: List<MorphTarget>,
        weights: Map<String, Float>,
        outPositions: FloatArray,
        outNormals: FloatArray,
    ) {
        require(outPositions.size == basePositions.size) { "outPositions size must match basePositions." }
        require(outNormals.size == baseNormals.size) { "outNormals size must match baseNormals." }
        basePositions.copyInto(outPositions)
        baseNormals.copyInto(outNormals)
        val vertexCount = basePositions.size / VEC3_STRIDE
        var normalsModified = false
        for (target in morphTargets) {
            val weight = weights[target.id] ?: 0f
            if (abs(weight) >= WEIGHT_EPSILON && target.positionDeltas.size == basePositions.size) {
                accumulateTarget(target, weight, vertexCount, outPositions, outNormals)
                if (target.normalDeltas?.size == baseNormals.size) normalsModified = true
            }
        }
        if (normalsModified) normalizeVec3Array(outNormals, vertexCount)
    }

    private fun accumulateTarget(
        target: MorphTarget,
        weight: Float,
        vertexCount: Int,
        outPositions: FloatArray,
        outNormals: FloatArray,
    ) {
        val posDeltas = target.positionDeltas
        val nrmDeltas = target.normalDeltas?.takeIf { it.size == outNormals.size }
        val mask = target.regionMask?.takeIf { it.size == vertexCount }
        for (v in 0 until vertexCount) {
            val eff = if (mask != null) weight * mask[v] else weight
            if (abs(eff) >= WEIGHT_EPSILON) {
                val base = v * VEC3_STRIDE
                outPositions[base] += posDeltas[base] * eff
                outPositions[base + 1] += posDeltas[base + 1] * eff
                outPositions[base + 2] += posDeltas[base + 2] * eff
                if (nrmDeltas != null) {
                    outNormals[base] += nrmDeltas[base] * eff
                    outNormals[base + 1] += nrmDeltas[base + 1] * eff
                    outNormals[base + 2] += nrmDeltas[base + 2] * eff
                }
            }
        }
    }

    private fun normalizeVec3Array(normals: FloatArray, vertexCount: Int) {
        for (v in 0 until vertexCount) {
            val base = v * VEC3_STRIDE
            val nx = normals[base]
            val ny = normals[base + 1]
            val nz = normals[base + 2]
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            if (len > NORMAL_EPSILON) {
                normals[base] = nx / len
                normals[base + 1] = ny / len
                normals[base + 2] = nz / len
            }
        }
    }
}
