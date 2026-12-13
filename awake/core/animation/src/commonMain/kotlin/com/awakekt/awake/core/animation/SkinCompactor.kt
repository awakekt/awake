/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Mat4

/**
 * Result of compacting a [Skin] to fit within a GPU joint budget.
 *
 * @property skin Compacted [Skin] whose joint count does not exceed the requested maximum.
 * @property jointRemap Mapping from original skin joint index to compacted skin joint index,
 *   or `null` when [skin] was already within budget and required no remapping.
 */
class CompactedSkin(
    val skin: Skin,
    val jointRemap: IntArray?,
)

/**
 * Utilities for compacting oversized mesh skins to GPU joint budgets and remapping modular part
 * skeletons onto a shared target rig.
 */
object SkinCompactor {
    /** Default GPU joint palette limit shared by Awake's skinning shaders. */
    const val DEFAULT_MAX_JOINTS: Int = 64
    private const val WEIGHT_EPSILON = 1e-4f

    /**
     * Compacts [skin] down to the weighted joints referenced by [jointIndicesPerPrimitive] and
     * [jointWeightsPerPrimitive] whenever [skin] exceeds [maxJoints].
     *
     * @param skin Source mesh skin.
     * @param jointIndicesPerPrimitive Per-primitive vertex joint index arrays (`4` ints per vertex).
     * @param jointWeightsPerPrimitive Per-primitive vertex joint weight arrays (`4` floats per vertex).
     * @param maxJoints Maximum number of GPU skinning joints allowed (defaults to [DEFAULT_MAX_JOINTS]).
     * @return [CompactedSkin] carrying the compacted skin and optional old-to-new joint remap array.
     */
    fun compactToMaxJoints(
        skin: Skin,
        jointIndicesPerPrimitive: List<IntArray?>,
        jointWeightsPerPrimitive: List<FloatArray?>,
        maxJoints: Int = DEFAULT_MAX_JOINTS,
    ): CompactedSkin {
        require(maxJoints > 0) { "maxJoints must be positive." }
        if (skin.joints.size <= maxJoints) return CompactedSkin(skin, null)
        val used = BooleanArray(skin.joints.size)
        val count = minOf(jointIndicesPerPrimitive.size, jointWeightsPerPrimitive.size)
        for (i in 0 until count) {
            markUsedJoints(jointIndicesPerPrimitive[i], jointWeightsPerPrimitive[i], used)
        }
        val remap = IntArray(skin.joints.size)
        val newJoints = ArrayList<Int>(maxJoints)
        val newIbms = ArrayList<Mat4>(maxJoints)
        for (oldIdx in skin.joints.indices) {
            if (used[oldIdx] && newJoints.size < maxJoints) {
                remap[oldIdx] = newJoints.size
                newJoints += skin.joints[oldIdx]
                newIbms += skin.inverseBindMatrices[oldIdx]
            }
        }
        return CompactedSkin(Skin(newJoints, newIbms), remap)
    }

    /**
     * Applies [jointRemap] to a copy of [jointIndices].
     *
     * @param jointIndices Source per-vertex joint indices.
     * @param jointRemap Old-slot to new-slot index map.
     * @return Newly allocated remapped joint index array.
     */
    fun remapJointIndices(jointIndices: IntArray, jointRemap: IntArray): IntArray =
        IntArray(jointIndices.size) { idx ->
            val oldSlot = jointIndices[idx]
            if (oldSlot in jointRemap.indices) jointRemap[oldSlot] else oldSlot
        }

    /**
     * Builds a lookup from both full bone names and namespace-stripped suffixes (after `:`) to
     * skin joint slot indices.
     *
     * @param skeleton Skeleton owning the bones referenced by [skin].
     * @param skin Skin whose joint slots are indexed.
     * @return Map from bone name (and optional short suffix) to skin joint slot index.
     */
    fun buildSkinSlotLookup(skeleton: Skeleton, skin: Skin): Map<String, Int> {
        val map = HashMap<String, Int>(skin.joints.size * 2)
        for ((slotIdx, boneIdx) in skin.joints.withIndex()) {
            val name = skeleton.bones.getOrNull(boneIdx)?.name
            if (!name.isNullOrBlank()) {
                map[name] = slotIdx
                val colon = name.lastIndexOf(':')
                if (colon in 0 until name.lastIndex) {
                    val short = name.substring(colon + 1)
                    if (short !in map) map[short] = slotIdx
                }
            }
        }
        return map
    }

    /**
     * Builds a skin-slot remap array mapping every joint in [partSkin] (named in [partSkeleton])
     * to its corresponding slot index in [targetLookup].
     *
     * @param partSkeleton Skeleton owning the bones of the modular part.
     * @param partSkin Skin of the modular part.
     * @param targetLookup Lookup built from the target rig via [buildSkinSlotLookup].
     * @return IntArray mapping each [partSkin] joint index to its target skin joint slot.
     */
    fun buildJointRemap(
        partSkeleton: Skeleton,
        partSkin: Skin,
        targetLookup: Map<String, Int>,
    ): IntArray = IntArray(partSkin.joints.size) { slotIdx ->
        val boneName = partSkeleton.bones.getOrNull(partSkin.joints[slotIdx])?.name
        val resolved = boneName?.let { name ->
            targetLookup[name] ?: targetLookup[name.substringAfterLast(':')]
        }
        resolved ?: slotIdx
    }

    private fun markUsedJoints(indices: IntArray?, weights: FloatArray?, used: BooleanArray) {
        if (indices == null || weights == null) return
        val len = minOf(indices.size, weights.size)
        for (k in 0 until len) {
            val jointSlot = indices[k]
            if (weights[k] > WEIGHT_EPSILON && jointSlot in used.indices) {
                used[jointSlot] = true
            }
        }
    }
}
