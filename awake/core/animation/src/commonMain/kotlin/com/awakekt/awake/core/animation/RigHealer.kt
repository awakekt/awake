/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.inverse
import kotlin.math.abs

/**
 * Asset-time rig and skin-weight repair utilities — the auto-fix counterpart to [Skeleton.validate]
 * and [validateSkinWeights], mirroring `MeshHealer` in `:awake:core:geometry`.
 */
object RigHealer {
    /**
     * Result of removing unused joints from a [Skin] via [compactUnusedJoints].
     *
     * @property skin Compacted [Skin] containing only joints referenced with positive weight.
     * @property jointIndices Remapped per-vertex joint indices (`vertexCount * 4`) addressing [skin].
     * @property oldToNewJoint Lookup array of size `originalSkin.joints.size` mapping each old joint index to its compacted index, or `-1` if removed.
     */
    data class CompactedSkin(
        val skin: Skin,
        val jointIndices: IntArray,
        val oldToNewJoint: IntArray,
    )

    /**
     * Repairs per-vertex 4-influence skinning arrays (`JOINTS_0` / `WEIGHTS_0`) in place so every
     * vertex references valid joints (`0 until jointCount`), carries finite non-negative weights,
     * and sums to `1.0`.
     *
     * Vertices whose weights all collapse to zero are anchored to joint `0` with weight `1.0`.
     *
     * @param jointIndices Flattened joint indices (`vertexCount * 4`), modified in place.
     * @param jointWeights Flattened joint weights (`vertexCount * 4`), modified in place.
     * @param jointCount Number of joints in the owning [Skin] (`>= 1`).
     * @return Number of vertices whose indices or weights were modified.
     */
    fun normalizeSkinWeights(
        jointIndices: IntArray,
        jointWeights: FloatArray,
        jointCount: Int,
    ): Int {
        require(jointCount > 0) { "jointCount must be positive, got $jointCount." }
        require(jointIndices.size == jointWeights.size && jointIndices.size % JOINTS_PER_VERTEX == 0) {
            "jointIndices (${jointIndices.size}) and jointWeights (${jointWeights.size}) must match and be multiples of $JOINTS_PER_VERTEX."
        }
        val vertexCount = jointIndices.size / JOINTS_PER_VERTEX
        var fixedVertices = 0
        for (v in 0 until vertexCount) {
            if (normalizeVertexWeights(jointIndices, jointWeights, v * JOINTS_PER_VERTEX, jointCount)) {
                fixedVertices++
            }
        }
        return fixedVertices
    }

    /**
     * Prunes variable-influence vertex skinning arrays (`vertexCount * influencesPerVertex`) down to
     * the top 4 strongest valid joint influences per vertex and normalizes the surviving weights to
     * sum to `1.0`.
     *
     * @param jointIndices Source joint indices (`vertexCount * influencesPerVertex`).
     * @param jointWeights Source joint weights (`vertexCount * influencesPerVertex`).
     * @param influencesPerVertex Number of raw influences stored per vertex (`>= 1`).
     * @param jointCount Number of valid joints in the owning [Skin] (`>= 1`).
     * @return Pair of packed `(jointIndices4, jointWeights4)` arrays of length `vertexCount * 4`.
     */
    fun pruneSkinWeights(
        jointIndices: IntArray,
        jointWeights: FloatArray,
        influencesPerVertex: Int,
        jointCount: Int,
    ): Pair<IntArray, FloatArray> {
        require(influencesPerVertex >= 1) { "influencesPerVertex must be >= 1, got $influencesPerVertex." }
        require(jointCount > 0) { "jointCount must be positive, got $jointCount." }
        require(jointIndices.size == jointWeights.size && jointIndices.size % influencesPerVertex == 0) {
            "Source skin arrays must match and be multiples of $influencesPerVertex."
        }
        val vertexCount = jointIndices.size / influencesPerVertex
        val outIndices = IntArray(vertexCount * JOINTS_PER_VERTEX)
        val outWeights = FloatArray(vertexCount * JOINTS_PER_VERTEX)
        val topIdx = IntArray(JOINTS_PER_VERTEX)
        val topW = FloatArray(JOINTS_PER_VERTEX)

        for (v in 0 until vertexCount) {
            selectTopFourInfluences(
                jointIndices,
                jointWeights,
                v * influencesPerVertex,
                influencesPerVertex,
                jointCount,
                topIdx,
                topW,
            )
            val dst = v * JOINTS_PER_VERTEX
            for (slot in 0 until JOINTS_PER_VERTEX) {
                outIndices[dst + slot] = topIdx[slot]
                outWeights[dst + slot] = topW[slot]
            }
        }
        normalizeSkinWeights(outIndices, outWeights, jointCount)
        return outIndices to outWeights
    }

    /**
     * Returns a copy of [skin] whose [Skin.inverseBindMatrices] are recomputed directly from
     * [skeleton]'s bind-pose global transforms (`inverse(bindGlobal[bone])`), repairing drifted or
     * uninitialized inverse bind matrices.
     *
     * @param skeleton Skeleton defining the bind pose.
     * @param skin Skin whose inverse bind matrices should be refreshed.
     * @return New [Skin] aligned with [skeleton]'s bind pose.
     */
    fun recomputeInverseBindMatrices(skeleton: Skeleton, skin: Skin): Skin {
        val globals = skeleton.computeBindGlobals()
        val refreshed = skin.joints.mapIndexed { idx, bone ->
            val fallback = skin.inverseBindMatrices.getOrElse(idx) { Mat4() }
            if (bone in skeleton.bones.indices) globals[bone].inverse() ?: fallback else fallback
        }
        return skin.copy(inverseBindMatrices = refreshed)
    }

    /**
     * Strips joints from [skin] that carry zero weight across every vertex, returning a compacted
     * [Skin] and remapped `jointIndices` array. Helps bring imported rigs with unused helper or
     * facial joints back under Awake's 64-joint GPU skinning palette limit.
     *
     * @param skin Source skin binding.
     * @param jointIndices Flattened 4-influence vertex joint indices.
     * @param jointWeights Flattened 4-influence vertex joint weights.
     * @param weightThreshold Minimum positive weight required to keep a joint.
     * @return A [CompactedSkin] holding the pruned skin, remapped vertex indices, and old-to-new map.
     */
    fun compactUnusedJoints(
        skin: Skin,
        jointIndices: IntArray,
        jointWeights: FloatArray,
        weightThreshold: Float = WEIGHT_KEEP_THRESHOLD,
    ): CompactedSkin {
        require(jointIndices.size == jointWeights.size) {
            "jointIndices (${jointIndices.size}) and jointWeights (${jointWeights.size}) must match."
        }
        val used = BooleanArray(skin.joints.size)
        for (i in jointIndices.indices) {
            val j = jointIndices[i]
            val w = jointWeights[i]
            if (j in used.indices && w.isFinite() && w > weightThreshold) {
                used[j] = true
            }
        }
        if (used.none { it } && skin.joints.isNotEmpty()) {
            used[0] = true
        }

        val oldToNew = IntArray(skin.joints.size) { -1 }
        val newJoints = mutableListOf<Int>()
        val newIbms = mutableListOf<Mat4>()
        for (j in skin.joints.indices) {
            if (used[j]) {
                oldToNew[j] = newJoints.size
                newJoints += skin.joints[j]
                newIbms += skin.inverseBindMatrices.getOrElse(j) { Mat4() }
            }
        }

        val remapped = IntArray(jointIndices.size) { i ->
            val old = jointIndices[i]
            val mapped = if (old in oldToNew.indices) oldToNew[old] else -1
            if (mapped >= 0) mapped else 0
        }
        return CompactedSkin(
            skin = Skin(newJoints, newIbms),
            jointIndices = remapped,
            oldToNewJoint = oldToNew,
        )
    }

    private fun normalizeVertexWeights(
        jointIndices: IntArray,
        jointWeights: FloatArray,
        base: Int,
        jointCount: Int,
    ): Boolean {
        var sum = 0f
        var changed = false
        for (slot in 0 until JOINTS_PER_VERTEX) {
            val idx = base + slot
            val j = jointIndices[idx]
            var w = jointWeights[idx]
            if (!w.isFinite() || w < 0f) {
                w = 0f
                jointWeights[idx] = 0f
                changed = true
            }
            if (j !in 0 until jointCount) {
                jointIndices[idx] = 0
                if (w > 0f) {
                    w = 0f
                    jointWeights[idx] = 0f
                }
                changed = true
            }
            sum += w
        }
        if (sum <= WEIGHT_ZERO_EPS) {
            jointIndices[base] = 0
            jointWeights[base] = 1f
            for (slot in 1 until JOINTS_PER_VERTEX) {
                jointIndices[base + slot] = 0
                jointWeights[base + slot] = 0f
            }
            changed = true
        } else if (abs(sum - 1f) > NORMALIZE_EPS) {
            val inv = 1f / sum
            for (slot in 0 until JOINTS_PER_VERTEX) {
                jointWeights[base + slot] *= inv
            }
            changed = true
        }
        return changed
    }

    @Suppress("LongParameterList")
    private fun selectTopFourInfluences(
        srcIndices: IntArray,
        srcWeights: FloatArray,
        base: Int,
        count: Int,
        jointCount: Int,
        topIdx: IntArray,
        topW: FloatArray,
    ) {
        topIdx.fill(0)
        topW.fill(0f)
        for (k in 0 until count) {
            val j = srcIndices[base + k]
            val w = srcWeights[base + k]
            val valid = j in 0 until jointCount && w.isFinite() && w > 0f
            if (valid) insertInfluence(topIdx, topW, j, w)
        }
    }

    private fun insertInfluence(topIdx: IntArray, topW: FloatArray, joint: Int, weight: Float) {
        for (s in 0 until JOINTS_PER_VERTEX) {
            if (topW[s] > 0f && topIdx[s] == joint) {
                topW[s] += weight
                return
            }
        }
        var minSlot = 0
        for (s in 1 until JOINTS_PER_VERTEX) {
            if (topW[s] < topW[minSlot]) minSlot = s
        }
        if (weight > topW[minSlot]) {
            topIdx[minSlot] = joint
            topW[minSlot] = weight
        }
    }
}

private const val JOINTS_PER_VERTEX = 4
private const val WEIGHT_ZERO_EPS = 1e-6f
private const val WEIGHT_KEEP_THRESHOLD = 1e-6f
private const val NORMALIZE_EPS = 1e-5f
