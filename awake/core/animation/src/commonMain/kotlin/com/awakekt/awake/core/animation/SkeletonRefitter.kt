/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.inverse

/**
 * Axis along which a [BoneProportionOverride] scales a bone.
 */
enum class BoneScaleAxis {
    /** Scales uniformly on X, Y, and Z. */
    Uniform,

    /** Scales horizontally along the local X axis. */
    Width,

    /** Scales vertically along the local Y axis. */
    Height,

    /** Scales forward/back along the local Z axis. */
    Depth,
}

/**
 * Runtime proportion override applied to a named bone inside a [Skeleton].
 *
 * @property boneName Exact or namespace-stripped target bone name.
 * @property axis Axis affected by [scale].
 * @property scale Multiplicative scale factor (clamped to `[0.25, 3.0]`).
 * @property childCompensate When true, direct child bones receive inverse scale compensation so
 *   scaling a torso or limb segment does not unintentionally inflate descendants.
 */
data class BoneProportionOverride(
    val boneName: String,
    val axis: BoneScaleAxis,
    val scale: Float,
    val childCompensate: Boolean = true,
)

/**
 * Additive bind-pose translation offset applied to a named bone when morphing a rig.
 *
 * @property boneName Exact or namespace-stripped target bone name.
 * @property dx Translation delta along X.
 * @property dy Translation delta along Y.
 * @property dz Translation delta along Z.
 * @property regionTag Optional metadata label describing the affected region.
 */
data class JointTranslationDelta(
    val boneName: String,
    val dx: Float,
    val dy: Float,
    val dz: Float,
    val regionTag: String = "",
)

/**
 * Result of refitting a [Skeleton] and [Skin] with proportion overrides and joint translation deltas.
 *
 * @property skeleton Refitted skeleton with updated bind-pose bone TRS transforms.
 * @property skin Refitted skin with updated inverse bind matrices matching [skeleton].
 * @property globalBindTransforms Global bind-pose transform for every bone in [skeleton].
 */
data class RefittedRig(
    val skeleton: Skeleton,
    val skin: Skin,
    val globalBindTransforms: List<Mat4>,
)

/**
 * Engine-neutral dynamic skeleton proportion refitter and animation clip scale adapter.
 *
 * Preserves authored root scales (such as centimeter `0.01` rigs) while applying user-driven
 * proportion overrides, child compensation, and exact inverse bind matrix recomputation.
 */
object SkeletonRefitter {
    private const val MIN_OVERRIDE_SCALE = 0.25f
    private const val MAX_OVERRIDE_SCALE = 3.0f
    private const val AUTHORED_SCALE_EPSILON = 1e-5f
    private const val VEC3_STRIDE = 3

    /**
     * Refits [skeleton] and [skin] using [overrides] and [jointDeltas], recomputing global bind
     * transforms and exact inverse bind matrices for the refitted hierarchy.
     *
     * @param skeleton Authored rest-pose skeleton.
     * @param skin Authored mesh skin bound to [skeleton].
     * @param overrides Runtime bone proportion overrides.
     * @param jointDeltas Optional bind-pose bone translation deltas.
     * @return Refitted [RefittedRig] ready for GPU skinning and animation playback.
     */
    fun refit(
        skeleton: Skeleton,
        skin: Skin,
        overrides: List<BoneProportionOverride> = emptyList(),
        jointDeltas: List<JointTranslationDelta> = emptyList(),
    ): RefittedRig {
        val boneCount = skeleton.bones.size
        val localScales = Array(boneCount) { Vec3f(1f, 1f, 1f) }
        val localOffsets = Array(boneCount) { Vec3f(0f, 0f, 0f) }

        applyOverrides(skeleton, overrides, localScales)
        applyJointDeltas(skeleton, jointDeltas, localOffsets)

        val newBones = List(boneCount) { idx ->
            val src = skeleton.bones[idx]
            val deltaS = localScales[idx]
            val deltaT = localOffsets[idx]
            val newScale = Vec3f(
                (src.scale.x * deltaS.x).coerceAtLeast(AUTHORED_SCALE_EPSILON),
                (src.scale.y * deltaS.y).coerceAtLeast(AUTHORED_SCALE_EPSILON),
                (src.scale.z * deltaS.z).coerceAtLeast(AUTHORED_SCALE_EPSILON),
            )
            val newTrans = Vec3f(
                src.translation.x + deltaT.x,
                src.translation.y + deltaT.y,
                src.translation.z + deltaT.z,
            )
            src.copy(translation = newTrans, scale = newScale, matrix = null)
        }
        val newSkeleton = Skeleton(bones = newBones, roots = skeleton.roots)
        val globals = computeGlobalBindTransforms(newSkeleton)
        val newSkin = recomputeSkin(skin, globals)
        return RefittedRig(newSkeleton, newSkin, globals)
    }

    /**
     * Scales animated [AnimationProperty.Scale] channels across [clips] so playback preserves
     * active [overrides] instead of resetting bone scales to authored keyframes.
     *
     * @param clips Source animation clips keyed by clip name.
     * @param skeleton Skeleton matching the target bone indices inside [clips].
     * @param overrides Active bone proportion overrides.
     * @return Map of clip names to proportion-adapted [AnimationClip] instances.
     */
    fun scaleClips(
        clips: Map<String, AnimationClip>,
        skeleton: Skeleton,
        overrides: List<BoneProportionOverride>,
    ): Map<String, AnimationClip> {
        val boneMultipliers = if (clips.isEmpty() || overrides.isEmpty()) {
            emptyMap()
        } else {
            buildMultiplierMap(skeleton, overrides)
        }
        if (boneMultipliers.isEmpty()) return clips
        val out = LinkedHashMap<String, AnimationClip>(clips.size)
        for ((name, clip) in clips) {
            out[name] = scaleClip(clip, boneMultipliers)
        }
        return out
    }

    /**
     * Resolves a bone index in [skeleton] by exact name, case-insensitive name, or suffix after
     * common rig namespace separators (`:`, `.`, `/`).
     *
     * @param skeleton Skeleton to search.
     * @param name Target bone name or short suffix.
     * @return Zero-based bone index, or `-1` if no bone matches.
     */
    fun findBoneIndexFlexible(skeleton: Skeleton, name: String): Int {
        val exact = skeleton.findBoneIndex(name)
        if (exact >= 0) return exact
        val lower = name.lowercase()
        val caseMatch = skeleton.bones.indexOfFirst { it.name?.lowercase() == lower }
        return if (caseMatch >= 0) {
            caseMatch
        } else {
            skeleton.bones.indexOfFirst { bone -> matchesShortSuffix(bone.name, lower) }
        }
    }

    private fun applyOverrides(
        skeleton: Skeleton,
        overrides: List<BoneProportionOverride>,
        localScales: Array<Vec3f>,
    ) {
        for (override in overrides) {
            val idx = findBoneIndexFlexible(skeleton, override.boneName)
            if (idx < 0) continue
            val factor = axisScaleVector(override.axis, override.scale.coerceIn(MIN_OVERRIDE_SCALE, MAX_OVERRIDE_SCALE))
            localScales[idx] = multiplyVec(localScales[idx], factor)
            if (override.childCompensate) {
                compensateChildren(skeleton.bones[idx].children, factor, localScales)
            }
        }
    }

    private fun compensateChildren(children: List<Int>, factor: Vec3f, localScales: Array<Vec3f>) {
        val inv = Vec3f(1f / factor.x, 1f / factor.y, 1f / factor.z)
        for (childIdx in children) {
            if (childIdx in localScales.indices) {
                localScales[childIdx] = multiplyVec(localScales[childIdx], inv)
            }
        }
    }

    private fun applyJointDeltas(
        skeleton: Skeleton,
        jointDeltas: List<JointTranslationDelta>,
        localOffsets: Array<Vec3f>,
    ) {
        for (delta in jointDeltas) {
            val idx = findBoneIndexFlexible(skeleton, delta.boneName)
            if (idx >= 0) {
                val prev = localOffsets[idx]
                localOffsets[idx] = Vec3f(prev.x + delta.dx, prev.y + delta.dy, prev.z + delta.dz)
            }
        }
    }

    private fun computeGlobalBindTransforms(skeleton: Skeleton): List<Mat4> {
        val count = skeleton.bones.size
        val globals = MutableList(count) { Mat4() }
        val visited = BooleanArray(count)
        fun walk(idx: Int, parentWorld: Mat4) {
            if (idx !in 0 until count || visited[idx]) return
            visited[idx] = true
            val world = Mat4.multiplyColumnMajor(parentWorld, skeleton.bones[idx].localTransform())
            globals[idx] = world
            for (child in skeleton.bones[idx].children) walk(child, world)
        }
        val identity = Mat4()
        for (root in skeleton.roots) walk(root, identity)
        for (i in 0 until count) {
            if (!visited[i]) globals[i] = skeleton.bones[i].localTransform()
        }
        return globals
    }

    private fun recomputeSkin(skin: Skin, globals: List<Mat4>): Skin {
        val newIbms = List(skin.joints.size) { slotIdx ->
            val boneIdx = skin.joints[slotIdx]
            val world = globals.getOrNull(boneIdx)
            world?.inverse() ?: skin.inverseBindMatrices.getOrNull(slotIdx) ?: Mat4()
        }
        return Skin(joints = skin.joints, inverseBindMatrices = newIbms)
    }

    private fun buildMultiplierMap(
        skeleton: Skeleton,
        overrides: List<BoneProportionOverride>,
    ): Map<Int, Vec3f> {
        val scales = Array(skeleton.bones.size) { Vec3f(1f, 1f, 1f) }
        applyOverrides(skeleton, overrides, scales)
        val map = HashMap<Int, Vec3f>()
        for (i in scales.indices) {
            val v = scales[i]
            if (v.x != 1f || v.y != 1f || v.z != 1f) map[i] = v
        }
        return map
    }

    private fun scaleClip(clip: AnimationClip, multipliers: Map<Int, Vec3f>): AnimationClip {
        var changed = false
        val newChannels = clip.channels.map { ch ->
            val mult = if (ch.property == AnimationProperty.Scale) multipliers[ch.targetBone] else null
            if (mult != null && ch.sampler.componentsPerKeyframe == VEC3_STRIDE) {
                changed = true
                val src = ch.sampler.values
                val dst = FloatArray(src.size)
                var i = 0
                while (i + 2 < src.size) {
                    dst[i] = src[i] * mult.x
                    dst[i + 1] = src[i + 1] * mult.y
                    dst[i + 2] = src[i + 2] * mult.z
                    i += VEC3_STRIDE
                }
                ch.copy(sampler = ch.sampler.copy(values = dst))
            } else {
                ch
            }
        }
        return if (changed) clip.copy(channels = newChannels) else clip
    }
}

private val RIG_NAME_SEPARATORS = charArrayOf(':', '.', '/')

private fun matchesShortSuffix(boneName: String?, lowerTarget: String): Boolean {
    if (boneName.isNullOrBlank()) return false
    val sep = boneName.lastIndexOfAny(RIG_NAME_SEPARATORS)
    return sep in 0 until boneName.lastIndex && boneName.substring(sep + 1).lowercase() == lowerTarget
}

private fun axisScaleVector(axis: BoneScaleAxis, s: Float): Vec3f = when (axis) {
    BoneScaleAxis.Uniform -> Vec3f(s, s, s)
    BoneScaleAxis.Width -> Vec3f(s, 1f, 1f)
    BoneScaleAxis.Height -> Vec3f(1f, s, 1f)
    BoneScaleAxis.Depth -> Vec3f(1f, 1f, s)
}

private fun multiplyVec(a: Vec3f, b: Vec3f): Vec3f = Vec3f(a.x * b.x, a.y * b.y, a.z * b.z)
