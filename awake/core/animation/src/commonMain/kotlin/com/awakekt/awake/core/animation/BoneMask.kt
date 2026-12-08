/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

/**
 * Per-bone blend weights (`0f..1f`) controlling which bones participate in partial-body
 * ([AnimationPose.blendMasked]) or additive ([AnimationPose.blendAdditive]) animation layering.
 *
 * Example: play an attack clip on the upper body (`BoneMask.fromSubtree(skeleton, spineBone)`)
 * while locomotion continues driving the legs.
 *
 * @param weights Per-bone weights indexed identically to [Skeleton.bones].
 */
class BoneMask(
    weights: FloatArray,
) {
    internal val weights: FloatArray = FloatArray(weights.size) { i ->
        val w = weights[i]
        require(w.isFinite() && w in 0f..1f) { "BoneMask weight[$i] must be in 0..1, got $w." }
        w
    }

    /** Number of bones covered by this mask. */
    val boneCount: Int get() = weights.size

    /**
     * Returns the weight for [boneIndex] (`0f..1f`), or `0f` if out of bounds.
     *
     * @param boneIndex Zero-based index into [Skeleton.bones].
     * @return Weight in `0f..1f`.
     */
    fun weightOf(boneIndex: Int): Float = if (boneIndex in weights.indices) weights[boneIndex] else 0f

    /**
     * Returns a new [BoneMask] with every bone weight inverted (`1f - weight`).
     *
     * @return Complement mask.
     */
    fun inverted(): BoneMask = BoneMask(FloatArray(weights.size) { i -> 1f - weights[i] })

    /** Factory helpers for constructing masks over a [Skeleton]. */
    companion object {
        /**
         * Creates a mask weighting every bone in [skeleton] by [weight] (`1f` by default).
         *
         * @param skeleton Target skeleton.
         * @param weight Uniform weight applied to all bones (`0f..1f`).
         * @return Uniform [BoneMask].
         */
        fun all(skeleton: Skeleton, weight: Float = 1f): BoneMask =
            BoneMask(FloatArray(skeleton.bones.size) { weight })

        /**
         * Creates a mask activating [boneIndices] with [weight] and leaving all other bones at `0f`.
         *
         * @param skeleton Target skeleton.
         * @param boneIndices Bone indices to include.
         * @param weight Weight assigned to included bones (`0f..1f`).
         * @return Sparse [BoneMask].
         */
        fun fromBones(skeleton: Skeleton, boneIndices: Iterable<Int>, weight: Float = 1f): BoneMask {
            val arr = FloatArray(skeleton.bones.size)
            for (bone in boneIndices) {
                require(bone in skeleton.bones.indices) { "Bone index $bone is outside 0 until ${skeleton.bones.size}." }
                arr[bone] = weight
            }
            return BoneMask(arr)
        }

        /**
         * Creates a mask activating [rootBone] and every descendant reachable from it in [skeleton].
         *
         * @param skeleton Target skeleton.
         * @param rootBone Root of the subtree to mask (for example, `Spine` or `LeftShoulder`).
         * @param weight Weight assigned to every bone in the subtree (`0f..1f`).
         * @return Subtree [BoneMask].
         */
        fun fromSubtree(skeleton: Skeleton, rootBone: Int, weight: Float = 1f): BoneMask {
            require(rootBone in skeleton.bones.indices) { "rootBone $rootBone is outside 0 until ${skeleton.bones.size}." }
            val arr = FloatArray(skeleton.bones.size)
            val visited = BooleanArray(skeleton.bones.size)
            fun mark(bone: Int) {
                if (bone !in skeleton.bones.indices || visited[bone]) return
                visited[bone] = true
                arr[bone] = weight
                skeleton.bones[bone].children.forEach(::mark)
            }
            mark(rootBone)
            return BoneMask(arr)
        }
    }
}
