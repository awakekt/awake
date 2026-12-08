/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Configuration for cross-skeleton animation retargeting performed by [AnimationRetargeter].
 *
 * @property sourceToTargetRotation Unit rotation mapping source model space into target model
 *   space (for example `Rx(+90°)` when retargeting a `-Z`-up source onto a `+Y`-up target).
 * @property alignRestLimbDirections When `true`, aligns each matched limb segment's bind direction
 *   to the source skeleton's bind direction (handling T-pose to A-pose differences without torso
 *   clipping).
 * @property retargetRootTranslation When `true`, transfers scaled hips displacement from source to
 *   target.
 * @property translationScale Optional explicit scale applied to retargeted hips displacement. When
 *   `null`, [AnimationRetargeter] derives the ratio from target/source bind hips height above feet.
 * @property preserveUnmappedTargetBindPose When `true`, resets unmapped target bones to their bind
 *   transforms on each [AnimationRetargeter.retargetPose] call.
 */
data class RetargetConfig(
    val sourceToTargetRotation: Quat = Quat(),
    val alignRestLimbDirections: Boolean = true,
    val retargetRootTranslation: Boolean = true,
    val translationScale: Float? = null,
    val preserveUnmappedTargetBindPose: Boolean = true,
)

/**
 * Explicit source-to-target bone mapping consumed by [AnimationRetargeter].
 *
 * @property sourceToTargetBone Map from source bone index to target bone index.
 * @property hipsSourceBone Optional source hips/root bone index for translation transfer.
 * @property hipsTargetBone Optional target hips/root bone index for translation transfer.
 * @property restDirectionPairs Optional list of `(sourceBone, sourceChildBone, targetBone, targetChildBone)`
 *   limb direction segments used for bind-pose T-pose/A-pose alignment.
 */
data class RetargetMapping(
    val sourceToTargetBone: Map<Int, Int>,
    val hipsSourceBone: Int? = null,
    val hipsTargetBone: Int? = null,
    val restDirectionPairs: List<RestDirectionPair> = emptyList(),
) {
    /**
     * Matched limb segment `(sourceBone -> sourceChildBone)` paired with
     * `(targetBone -> targetChildBone)` for automatic bind-pose direction normalization.
     *
     * @property sourceBone Source parent bone index.
     * @property sourceChildBone Source child bone index defining the limb axis.
     * @property targetBone Target parent bone index.
     * @property targetChildBone Target child bone index defining the limb axis.
     */
    data class RestDirectionPair(
        val sourceBone: Int,
        val sourceChildBone: Int,
        val targetBone: Int,
        val targetChildBone: Int,
    )

    /** Factory methods for deriving [RetargetMapping] from [RigProfile] matches. */
    companion object {
        private val LIMB_SLOT_SEGMENTS: List<Pair<RigSlot, RigSlot>> = listOf(
            RigSlot.LeftUpperArm to RigSlot.LeftLowerArm,
            RigSlot.LeftLowerArm to RigSlot.LeftHand,
            RigSlot.RightUpperArm to RigSlot.RightLowerArm,
            RigSlot.RightLowerArm to RigSlot.RightHand,
            RigSlot.LeftUpperLeg to RigSlot.LeftLowerLeg,
            RigSlot.LeftLowerLeg to RigSlot.LeftFoot,
            RigSlot.RightUpperLeg to RigSlot.RightLowerLeg,
            RigSlot.RightLowerLeg to RigSlot.RightFoot,
            RigSlot.FrontLeftUpperLeg to RigSlot.FrontLeftFoot,
            RigSlot.FrontRightUpperLeg to RigSlot.FrontRightFoot,
            RigSlot.BackLeftUpperLeg to RigSlot.BackLeftFoot,
            RigSlot.BackRightUpperLeg to RigSlot.BackRightFoot,
            RigSlot.LeftWingRoot to RigSlot.LeftWingTip,
            RigSlot.RightWingRoot to RigSlot.RightWingTip,
        )

        /**
         * Builds a [RetargetMapping] by matching [sourceSkeleton] and [targetSkeleton] against the
         * same [RigProfile] (defaulting to [RigProfile.Humanoid]) and pairing every shared [RigSlot].
         *
         * @param sourceSkeleton Skeleton authored with the source animation clip.
         * @param targetSkeleton Destination skeleton that will receive the retargeted motion.
         * @param profile Shared anatomical profile (e.g., [RigProfile.Humanoid], [RigProfile.Quadruped]).
         * @return Derived [RetargetMapping] ready for [AnimationRetargeter].
         */
        fun fromProfile(
            sourceSkeleton: Skeleton,
            targetSkeleton: Skeleton,
            profile: RigProfile = RigProfile.Humanoid,
        ): RetargetMapping {
            val srcMatch = sourceSkeleton.matchProfile(profile)
            val tgtMatch = targetSkeleton.matchProfile(profile)
            return fromProfileMatches(srcMatch, tgtMatch)
        }

        /**
         * Builds a [RetargetMapping] directly from pre-evaluated [RigProfileMatch] results.
         *
         * @param sourceMatch Matched slots on the source skeleton.
         * @param targetMatch Matched slots on the target skeleton.
         * @return Derived [RetargetMapping] pairing all slots present in both matches.
         */
        fun fromProfileMatches(
            sourceMatch: RigProfileMatch,
            targetMatch: RigProfileMatch,
        ): RetargetMapping {
            val boneMap = LinkedHashMap<Int, Int>()
            for ((slot, srcBone) in sourceMatch.slotToBone) {
                val tgtBone = targetMatch.slotToBone[slot] ?: continue
                boneMap[srcBone] = tgtBone
            }
            val pairs = ArrayList<RestDirectionPair>()
            for ((parentSlot, childSlot) in LIMB_SLOT_SEGMENTS) {
                addRestDirectionPairIfComplete(sourceMatch, targetMatch, parentSlot, childSlot, pairs)
            }
            return RetargetMapping(
                sourceToTargetBone = boneMap,
                hipsSourceBone = sourceMatch.slotToBone[RigSlot.Hips],
                hipsTargetBone = targetMatch.slotToBone[RigSlot.Hips],
                restDirectionPairs = pairs,
            )
        }

        private fun addRestDirectionPairIfComplete(
            sourceMatch: RigProfileMatch,
            targetMatch: RigProfileMatch,
            parentSlot: RigSlot,
            childSlot: RigSlot,
            out: MutableList<RestDirectionPair>,
        ) {
            val sParent = sourceMatch.slotToBone[parentSlot]
            val sChild = sourceMatch.slotToBone[childSlot]
            val tParent = targetMatch.slotToBone[parentSlot]
            val tChild = targetMatch.slotToBone[childSlot]
            val hasSource = sParent != null && sChild != null
            val hasTarget = tParent != null && tChild != null
            if (hasSource && hasTarget) {
                out += RestDirectionPair(sParent, sChild, tParent, tChild)
            }
        }
    }
}

/**
 * Bind-pose-invariant cross-skeleton animation retargeter.
 *
 * Transfers skeletal motion from [sourceSkeleton] to [targetSkeleton] across differing bone names,
 * local roll axes, rest poses (such as T-pose versus A-pose), coordinate up-axes, and character
 * heights.
 *
 * - Runtime path ([retargetPose]): preallocates all working buffers at construction and allocates
 *   zero bytes per frame.
 * - Offline / bake path ([retargetClip]): samples a source [AnimationClip] into a standalone
 *   [AnimationClip] bound directly to [targetSkeleton].
 *
 * @property sourceSkeleton Skeleton whose poses/clips serve as input.
 * @property targetSkeleton Destination skeleton receiving retargeted poses/clips.
 * @property mapping Bone correspondence between [sourceSkeleton] and [targetSkeleton].
 * @property config Axis alignment, limb rest-pose normalization, and root translation settings.
 */
@Suppress("TooManyFunctions")
class AnimationRetargeter(
    val sourceSkeleton: Skeleton,
    val targetSkeleton: Skeleton,
    val mapping: RetargetMapping,
    val config: RetargetConfig = RetargetConfig(),
) {
    private val srcCount = sourceSkeleton.bones.size
    private val tgtCount = targetSkeleton.bones.size
    private val srcParent = buildParentIndices(sourceSkeleton)
    private val tgtParent = buildParentIndices(targetSkeleton)
    private val srcOrder = buildTopologicalOrder(sourceSkeleton, srcParent)
    private val tgtOrder = buildTopologicalOrder(targetSkeleton, tgtParent)

    // For each target bone index, corresponding source bone index or NO_BONE.
    private val srcForTgt = IntArray(tgtCount) { NO_BONE }
    private val mappedTargetBones: IntArray

    private val alignRot = Quat(
        config.sourceToTargetRotation.x,
        config.sourceToTargetRotation.y,
        config.sourceToTargetRotation.z,
        config.sourceToTargetRotation.w,
    ).also { IkPoseWorkspace.normalizeQuatInPlace(it) }
    private val alignRotInv = Quat().also { IkPoseWorkspace.setConjugate(alignRot, it) }

    // Precomputed bind-pose globals.
    private val srcBindGlobalPos = FloatArray(srcCount * VEC_FLOATS)
    private val srcBindGlobalRotInv = FloatArray(srcCount * QUAT_FLOATS)
    private val tgtBindGlobalPos = FloatArray(tgtCount * VEC_FLOATS)
    private val tgtBindGlobalRot = FloatArray(tgtCount * QUAT_FLOATS)
    private val tgtEffectiveBindRot = FloatArray(tgtCount * QUAT_FLOATS)

    // Preallocated runtime global pose buffers (zero allocation during retargetPose).
    private val srcCurPos = FloatArray(srcCount * VEC_FLOATS)
    private val srcCurRot = FloatArray(srcCount * QUAT_FLOATS)
    private val srcCurScale = FloatArray(srcCount * VEC_FLOATS)
    private val tgtCurPos = FloatArray(tgtCount * VEC_FLOATS)
    private val tgtCurRot = FloatArray(tgtCount * QUAT_FLOATS)
    private val tgtCurScale = FloatArray(tgtCount * VEC_FLOATS)

    private val hipsSrcBone: Int = mapping.hipsSourceBone?.takeIf { it in 0 until srcCount } ?: NO_BONE
    private val hipsTgtBone: Int = mapping.hipsTargetBone?.takeIf { it in 0 until tgtCount } ?: NO_BONE

    /** Resolved scale factor applied to retargeted hips displacement. */
    val resolvedTranslationScale: Float

    // Scratch math objects reused every frame to guarantee 0 B/frame in retargetPose.
    private val scratchPos = Vec3f()
    private val scratchScale = Vec3f()
    private val scratchParentPos = Vec3f()
    private val scratchParentScale = Vec3f()
    private val scratchDeltaVec = Vec3f()
    private val scratchAlignedVec = Vec3f()
    private val scratchX = Vec3f()
    private val scratchY = Vec3f()
    private val scratchZ = Vec3f()
    private val scratchLocalRot = Quat()
    private val scratchParentRot = Quat()
    private val scratchParentRotInv = Quat()
    private val scratchSrcGlobalRot = Quat()
    private val scratchSrcBindInv = Quat()
    private val scratchModelDelta = Quat()
    private val scratchAlignedDelta = Quat()
    private val scratchTgtBindRot = Quat()
    private val scratchDesiredGlobal = Quat()
    private val scratchTempRot = Quat()

    init {
        val mapped = ArrayList<Int>(mapping.sourceToTargetBone.size)
        for ((srcBone, tgtBone) in mapping.sourceToTargetBone) {
            require(srcBone in 0 until srcCount) {
                "RetargetMapping source bone $srcBone is outside 0 until $srcCount."
            }
            require(tgtBone in 0 until tgtCount) {
                "RetargetMapping target bone $tgtBone is outside 0 until $tgtCount."
            }
            srcForTgt[tgtBone] = srcBone
            mapped += tgtBone
        }
        mappedTargetBones = mapped.toIntArray()

        val srcBindRot = FloatArray(srcCount * QUAT_FLOATS)
        val srcBindScale = FloatArray(srcCount * VEC_FLOATS)
        evaluateBindGlobals(sourceSkeleton, srcParent, srcOrder, srcBindGlobalPos, srcBindRot, srcBindScale)
        for (i in 0 until srcCount) {
            IkPoseWorkspace.readQuat(srcBindRot, i, scratchTempRot)
            IkPoseWorkspace.setConjugate(scratchTempRot, scratchSrcBindInv)
            IkPoseWorkspace.writeQuat(srcBindGlobalRotInv, i, scratchSrcBindInv)
        }

        val tgtBindScale = FloatArray(tgtCount * VEC_FLOATS)
        evaluateBindGlobals(targetSkeleton, tgtParent, tgtOrder, tgtBindGlobalPos, tgtBindGlobalRot, tgtBindScale)
        tgtBindGlobalRot.copyInto(tgtEffectiveBindRot)

        if (config.alignRestLimbDirections) {
            applyRestLimbAlignments()
        }
        resolvedTranslationScale = config.translationScale ?: inferTranslationScale()
    }

    /**
     * Retargets [sourcePose] (on [sourceSkeleton]) into [targetPose] (on [targetSkeleton]) in place
     * without heap allocations.
     *
     * @param sourcePose Current animated pose sampled on [sourceSkeleton].
     * @param targetPose Destination pose on [targetSkeleton] updated in place.
     */
    fun retargetPose(sourcePose: AnimationPose, targetPose: AnimationPose) {
        if (config.preserveUnmappedTargetBindPose) {
            targetPose.resetToBindPose()
        }
        evaluatePoseGlobals(sourceSkeleton, srcParent, srcOrder, sourcePose, srcCurPos, srcCurRot, srcCurScale)

        for (i in tgtOrder.indices) {
            val tgtBone = tgtOrder[i]
            val srcBone = srcForTgt[tgtBone]
            val parent = tgtParent[tgtBone]
            if (srcBone == NO_BONE) {
                propagateUnmappedTargetBone(tgtBone, parent, targetPose)
            } else {
                solveMappedTargetBone(srcBone, tgtBone, parent, targetPose)
            }
        }
    }

    /**
     * Bakes [sourceClip] (authored for [sourceSkeleton]) into a standalone [AnimationClip] bound to
     * [targetSkeleton].
     *
     * @param sourceClip Source animation clip to retarget.
     * @param sampleRateHz Uniform sampling frequency in Hz. Pass `<= 0f` to reuse the exact sorted
     *   union of timestamps present in [sourceClip].
     * @param name Optional clip name for the baked output (defaults to [AnimationClip.name]).
     * @return Retargeted [AnimationClip] containing rotation channels for mapped bones (and hips
     *   translation when [RetargetConfig.retargetRootTranslation] is enabled).
     */
    fun retargetClip(
        sourceClip: AnimationClip,
        sampleRateHz: Float = DEFAULT_BAKE_FPS,
        name: String? = sourceClip.name,
    ): AnimationClip {
        val times = buildSampleTimestamps(sourceClip, sampleRateHz)
        val frameCount = times.size
        val activeTargets = tgtOrder.filter { srcForTgt[it] != NO_BONE }
        val rotBuffers = Array(activeTargets.size) { FloatArray(frameCount * QUAT_FLOATS) }
        val writeHipsTrans = config.retargetRootTranslation && hipsSrcBone != NO_BONE && hipsTgtBone != NO_BONE
        val hipsTransBuffer = if (writeHipsTrans) FloatArray(frameCount * VEC_FLOATS) else null

        val srcPose = AnimationPose(sourceSkeleton)
        val tgtPose = AnimationPose(targetSkeleton)

        for (f in 0 until frameCount) {
            srcPose.resetToBindPose()
            srcPose.sample(sourceClip, times[f])
            retargetPose(srcPose, tgtPose)

            for (idx in activeTargets.indices) {
                val bone = activeTargets[idx]
                writeContinuousQuatSample(tgtPose.rotation, bone * QUAT_FLOATS, rotBuffers[idx], f)
            }
            if (hipsTransBuffer != null) {
                val srcBase = hipsTgtBone * VEC_FLOATS
                val dstBase = f * VEC_FLOATS
                hipsTransBuffer[dstBase] = tgtPose.translation[srcBase]
                hipsTransBuffer[dstBase + 1] = tgtPose.translation[srcBase + 1]
                hipsTransBuffer[dstBase + 2] = tgtPose.translation[srcBase + 2]
            }
        }

        val channels = ArrayList<AnimationChannel>(activeTargets.size + 1)
        if (hipsTransBuffer != null) {
            channels += AnimationChannel(
                targetBone = hipsTgtBone,
                property = AnimationProperty.Translation,
                sampler = AnimationSampler(times.copyOf(), hipsTransBuffer, VEC_FLOATS),
            )
        }
        for (idx in activeTargets.indices) {
            channels += AnimationChannel(
                targetBone = activeTargets[idx],
                property = AnimationProperty.Rotation,
                sampler = AnimationSampler(times.copyOf(), rotBuffers[idx], QUAT_FLOATS),
            )
        }
        return AnimationClip(name = name, channels = channels)
    }

    private fun propagateUnmappedTargetBone(tgtBone: Int, parent: Int, targetPose: AnimationPose) {
        readBoneLocalTrs(targetSkeleton, targetPose, tgtBone, scratchPos, scratchLocalRot, scratchScale)
        composeGlobalTrs(parent, tgtCurPos, tgtCurRot, tgtCurScale, tgtBone)
    }

    private fun solveMappedTargetBone(srcBone: Int, tgtBone: Int, parent: Int, targetPose: AnimationPose) {
        // World-space bind-to-current rotation delta on the source skeleton: deltaS = S_cur o S_bind^-1.
        IkPoseWorkspace.readQuat(srcCurRot, srcBone, scratchSrcGlobalRot)
        IkPoseWorkspace.readQuat(srcBindGlobalRotInv, srcBone, scratchSrcBindInv)
        SplineIkMath.multiplyQuatInto(scratchSrcBindInv, scratchSrcGlobalRot, scratchModelDelta)

        // Transform delta into target model space: deltaT = R_align o deltaS o R_align^-1.
        SplineIkMath.multiplyQuatInto(alignRotInv, scratchModelDelta, scratchTempRot)
        SplineIkMath.multiplyQuatInto(scratchTempRot, alignRot, scratchAlignedDelta)

        // Apply delta to target bone's aligned bind global orientation.
        IkPoseWorkspace.readQuat(tgtEffectiveBindRot, tgtBone, scratchTgtBindRot)
        SplineIkMath.multiplyQuatInto(scratchTgtBindRot, scratchAlignedDelta, scratchDesiredGlobal)
        IkPoseWorkspace.normalizeQuatInPlace(scratchDesiredGlobal)

        // Convert desired model-space rotation into parent-local rotation.
        if (parent == NO_BONE) {
            scratchLocalRot.set(scratchDesiredGlobal)
        } else {
            IkPoseWorkspace.readQuat(tgtCurRot, parent, scratchParentRot)
            IkPoseWorkspace.setConjugate(scratchParentRot, scratchParentRotInv)
            SplineIkMath.multiplyQuatInto(scratchDesiredGlobal, scratchParentRotInv, scratchLocalRot)
            IkPoseWorkspace.normalizeQuatInPlace(scratchLocalRot)
        }
        IkPoseWorkspace.writeQuat(targetPose.rotation, tgtBone, scratchLocalRot)

        // Local translation & scale (with scaled hips root translation when mapped).
        readPoseTranslationAndScale(targetPose, tgtBone, scratchPos, scratchScale)
        if (config.retargetRootTranslation && tgtBone == hipsTgtBone && srcBone == hipsSrcBone) {
            computeScaledHipsLocalTranslation(parent, targetPose, scratchPos)
            IkPoseWorkspace.writeVec(targetPose.translation, tgtBone, scratchPos)
        }
        composeGlobalTrs(parent, tgtCurPos, tgtCurRot, tgtCurScale, tgtBone)
    }

    private fun computeScaledHipsLocalTranslation(parent: Int, targetPose: AnimationPose, outLocalPos: Vec3f) {
        IkPoseWorkspace.readVec(srcCurPos, hipsSrcBone, scratchDeltaVec)
        IkPoseWorkspace.readVec(srcBindGlobalPos, hipsSrcBone, scratchParentPos)
        scratchDeltaVec.set(
            scratchDeltaVec.x - scratchParentPos.x,
            scratchDeltaVec.y - scratchParentPos.y,
            scratchDeltaVec.z - scratchParentPos.z,
        )
        SplineIkMath.rotateInto(alignRot, scratchDeltaVec, scratchAlignedVec)
        IkPoseWorkspace.readVec(tgtBindGlobalPos, hipsTgtBone, scratchX)
        scratchX.set(
            scratchX.x + scratchAlignedVec.x * resolvedTranslationScale,
            scratchX.y + scratchAlignedVec.y * resolvedTranslationScale,
            scratchX.z + scratchAlignedVec.z * resolvedTranslationScale,
        )
        if (parent == NO_BONE) {
            outLocalPos.set(scratchX)
            return
        }
        IkPoseWorkspace.readVec(tgtCurPos, parent, scratchParentPos)
        IkPoseWorkspace.readQuat(tgtCurRot, parent, scratchParentRot)
        IkPoseWorkspace.readVec(tgtCurScale, parent, scratchParentScale)
        IkPoseWorkspace.setConjugate(scratchParentRot, scratchParentRotInv)
        scratchY.set(
            scratchX.x - scratchParentPos.x,
            scratchX.y - scratchParentPos.y,
            scratchX.z - scratchParentPos.z,
        )
        SplineIkMath.rotateInto(scratchParentRotInv, scratchY, scratchZ)
        outLocalPos.set(
            SplineIkMath.safeDivide(scratchZ.x, scratchParentScale.x),
            SplineIkMath.safeDivide(scratchZ.y, scratchParentScale.y),
            SplineIkMath.safeDivide(scratchZ.z, scratchParentScale.z),
        )
        // Keep local scale intact from targetPose.
        readPoseTranslationAndScale(targetPose, hipsTgtBone, scratchY, scratchScale)
    }

    private fun applyRestLimbAlignments() {
        val fallback = Vec3f(0f, 0f, 1f)
        for (pair in mapping.restDirectionPairs) {
            alignRestLimbPair(pair, fallback)
        }
    }

    private fun alignRestLimbPair(pair: RetargetMapping.RestDirectionPair, fallback: Vec3f) {
        val srcValid = pair.sourceBone in 0 until srcCount && pair.sourceChildBone in 0 until srcCount
        val tgtValid = pair.targetBone in 0 until tgtCount && pair.targetChildBone in 0 until tgtCount
        if (!srcValid || !tgtValid) return

        IkPoseWorkspace.readVec(srcBindGlobalPos, pair.sourceBone, scratchParentPos)
        IkPoseWorkspace.readVec(srcBindGlobalPos, pair.sourceChildBone, scratchPos)
        val srcLen = IkPoseWorkspace.normalizeDelta(scratchParentPos, scratchPos, scratchDeltaVec)
        IkPoseWorkspace.readVec(tgtBindGlobalPos, pair.targetBone, scratchParentPos)
        IkPoseWorkspace.readVec(tgtBindGlobalPos, pair.targetChildBone, scratchPos)
        val tgtLen = IkPoseWorkspace.normalizeDelta(scratchParentPos, scratchPos, scratchY)
        if (srcLen > LIMB_MIN_LEN && tgtLen > LIMB_MIN_LEN) {
            SplineIkMath.rotateInto(alignRot, scratchDeltaVec, scratchAlignedVec)
            SplineIkMath.fromToQuat(scratchY, scratchAlignedVec, fallback, scratchModelDelta)
            IkPoseWorkspace.readQuat(tgtBindGlobalRot, pair.targetBone, scratchTgtBindRot)
            SplineIkMath.multiplyQuatInto(scratchTgtBindRot, scratchModelDelta, scratchDesiredGlobal)
            IkPoseWorkspace.normalizeQuatInPlace(scratchDesiredGlobal)
            IkPoseWorkspace.writeQuat(tgtEffectiveBindRot, pair.targetBone, scratchDesiredGlobal)
        }
    }

    private fun inferTranslationScale(): Float {
        if (hipsSrcBone == NO_BONE || hipsTgtBone == NO_BONE) return 1f
        val srcHipsHeight = computeAlignedBoneHeightAboveMin(srcBindGlobalPos, srcCount, hipsSrcBone, alignRot)
        val tgtHipsHeight = computeAlignedBoneHeightAboveMin(tgtBindGlobalPos, tgtCount, hipsTgtBone, null)
        return if (srcHipsHeight > MIN_HEIGHT_RATIO && tgtHipsHeight > MIN_HEIGHT_RATIO) {
            (tgtHipsHeight / srcHipsHeight).coerceIn(MIN_TRANSLATION_SCALE, MAX_TRANSLATION_SCALE)
        } else {
            1f
        }
    }

    private fun computeAlignedBoneHeightAboveMin(
        positions: FloatArray,
        count: Int,
        hipsBone: Int,
        rot: Quat?,
    ): Float {
        var minY = Float.POSITIVE_INFINITY
        var hipsY = 0f
        for (i in 0 until count) {
            IkPoseWorkspace.readVec(positions, i, scratchDeltaVec)
            val y = if (rot != null) {
                SplineIkMath.rotateInto(rot, scratchDeltaVec, scratchAlignedVec)
                scratchAlignedVec.y
            } else {
                scratchDeltaVec.y
            }
            if (y < minY) minY = y
            if (i == hipsBone) hipsY = y
        }
        return abs(hipsY - minY)
    }

    private fun evaluateBindGlobals(
        skeleton: Skeleton,
        parentOf: IntArray,
        order: IntArray,
        outPos: FloatArray,
        outRot: FloatArray,
        outScale: FloatArray,
    ) {
        val bindPose = AnimationPose(skeleton)
        evaluatePoseGlobals(skeleton, parentOf, order, bindPose, outPos, outRot, outScale)
    }

    private fun evaluatePoseGlobals(
        skeleton: Skeleton,
        parentOf: IntArray,
        order: IntArray,
        pose: AnimationPose,
        outPos: FloatArray,
        outRot: FloatArray,
        outScale: FloatArray,
    ) {
        for (i in order.indices) {
            val boneIdx = order[i]
            readBoneLocalTrs(skeleton, pose, boneIdx, scratchPos, scratchLocalRot, scratchScale)
            composeGlobalTrs(parentOf[boneIdx], outPos, outRot, outScale, boneIdx)
        }
    }

    private fun readBoneLocalTrs(
        skeleton: Skeleton,
        pose: AnimationPose,
        boneIdx: Int,
        outPos: Vec3f,
        outRot: Quat,
        outScale: Vec3f,
    ) {
        val baked = skeleton.bones[boneIdx].matrix
        if (baked != null) {
            SplineIkMath.decomposeBakedMatrix(baked, outPos, outRot, outScale, scratchX, scratchY, scratchZ)
        } else {
            readPoseTranslationAndScale(pose, boneIdx, outPos, outScale)
            IkPoseWorkspace.readQuat(pose.rotation, boneIdx, outRot)
            IkPoseWorkspace.normalizeQuatInPlace(outRot)
        }
    }

    private fun composeGlobalTrs(
        parent: Int,
        globalPos: FloatArray,
        globalRot: FloatArray,
        globalScale: FloatArray,
        boneIdx: Int,
    ) {
        if (parent == NO_BONE) {
            IkPoseWorkspace.writeVec(globalPos, boneIdx, scratchPos)
            IkPoseWorkspace.writeQuat(globalRot, boneIdx, scratchLocalRot)
            IkPoseWorkspace.writeVec(globalScale, boneIdx, scratchScale)
            return
        }
        IkPoseWorkspace.readVec(globalPos, parent, scratchParentPos)
        IkPoseWorkspace.readQuat(globalRot, parent, scratchParentRot)
        IkPoseWorkspace.readVec(globalScale, parent, scratchParentScale)
        scratchX.set(
            scratchPos.x * scratchParentScale.x,
            scratchPos.y * scratchParentScale.y,
            scratchPos.z * scratchParentScale.z,
        )
        SplineIkMath.rotateInto(scratchParentRot, scratchX, scratchY)
        scratchPos.set(
            scratchParentPos.x + scratchY.x,
            scratchParentPos.y + scratchY.y,
            scratchParentPos.z + scratchY.z,
        )
        SplineIkMath.multiplyQuatInto(scratchLocalRot, scratchParentRot, scratchTempRot)
        IkPoseWorkspace.normalizeQuatInPlace(scratchTempRot)
        scratchScale.set(
            scratchParentScale.x * scratchScale.x,
            scratchParentScale.y * scratchScale.y,
            scratchParentScale.z * scratchScale.z,
        )
        IkPoseWorkspace.writeVec(globalPos, boneIdx, scratchPos)
        IkPoseWorkspace.writeQuat(globalRot, boneIdx, scratchTempRot)
        IkPoseWorkspace.writeVec(globalScale, boneIdx, scratchScale)
    }

    private fun readPoseTranslationAndScale(pose: AnimationPose, boneIdx: Int, outPos: Vec3f, outScale: Vec3f) {
        val base = boneIdx * VEC_FLOATS
        outPos.set(pose.translation[base], pose.translation[base + 1], pose.translation[base + 2])
        outScale.set(pose.scale[base], pose.scale[base + 1], pose.scale[base + 2])
    }

    /** Convenience constructors for building [AnimationRetargeter] from a shared [RigProfile]. */
    companion object {
        /**
         * Creates an [AnimationRetargeter] automatically pairing [sourceSkeleton] and
         * [targetSkeleton] through [profile] (defaults to [RigProfile.Humanoid]).
         *
         * @param sourceSkeleton Source rig holding the animation to copy.
         * @param targetSkeleton Target rig receiving the animation.
         * @param profile Shared anatomical profile used to match bones by slot.
         * @param config Retargeting options (axis alignment, rest limb alignment, root scaling).
         * @return Configured [AnimationRetargeter].
         */
        fun fromProfile(
            sourceSkeleton: Skeleton,
            targetSkeleton: Skeleton,
            profile: RigProfile = RigProfile.Humanoid,
            config: RetargetConfig = RetargetConfig(),
        ): AnimationRetargeter = AnimationRetargeter(
            sourceSkeleton = sourceSkeleton,
            targetSkeleton = targetSkeleton,
            mapping = RetargetMapping.fromProfile(sourceSkeleton, targetSkeleton, profile),
            config = config,
        )
    }
}

internal fun buildParentIndices(skeleton: Skeleton): IntArray {
    val count = skeleton.bones.size
    val parent = IntArray(count) { NO_BONE }
    for (p in 0 until count) {
        val children = skeleton.bones[p].children
        for (c in children.indices) {
            val child = children[c]
            if (child in 0 until count) parent[child] = p
        }
    }
    return parent
}

internal fun buildTopologicalOrder(skeleton: Skeleton, parentOf: IntArray): IntArray {
    val count = skeleton.bones.size
    val visited = BooleanArray(count)
    val order = IntArray(count)
    var outSize = 0

    fun visit(bone: Int) {
        if (bone !in 0 until count || visited[bone]) return
        visited[bone] = true
        order[outSize++] = bone
        val children = skeleton.bones[bone].children
        for (c in children.indices) {
            visit(children[c])
        }
    }

    for (r in skeleton.roots.indices) {
        visit(skeleton.roots[r])
    }
    for (b in 0 until count) {
        if (!visited[b] && parentOf[b] == NO_BONE) visit(b)
    }
    for (b in 0 until count) {
        if (!visited[b]) visit(b)
    }
    return order.copyOf(outSize)
}

internal fun buildSampleTimestamps(clip: AnimationClip, sampleRateHz: Float): FloatArray = when {
    sampleRateHz <= 0f -> {
        val unique = HashSet<Float>()
        for (ch in clip.channels) {
            for (t in ch.sampler.times) unique += t
        }
        if (unique.isEmpty()) floatArrayOf(0f) else unique.toFloatArray().also { it.sort() }
    }
    clip.duration <= 0f -> floatArrayOf(0f)
    else -> {
        val duration = clip.duration
        val steps = ceil((duration * sampleRateHz).toDouble()).toInt().coerceAtLeast(1)
        FloatArray(steps + 1) { i ->
            if (i == steps) duration else (i.toFloat() / sampleRateHz).coerceAtMost(duration)
        }
    }
}

internal fun writeContinuousQuatSample(
    poseRotations: FloatArray,
    srcBase: Int,
    dstBuffer: FloatArray,
    frameIndex: Int,
) {
    var qx = poseRotations[srcBase]
    var qy = poseRotations[srcBase + 1]
    var qz = poseRotations[srcBase + 2]
    var qw = poseRotations[srcBase + 3]
    val len = sqrt(qx * qx + qy * qy + qz * qz + qw * qw)
    if (len > SplineIkMath.EPSILON) {
        val inv = 1f / len
        qx *= inv
        qy *= inv
        qz *= inv
        qw *= inv
    } else {
        qx = 0f
        qy = 0f
        qz = 0f
        qw = 1f
    }
    val dstBase = frameIndex * QUAT_FLOATS
    if (frameIndex > 0) {
        val prevBase = (frameIndex - 1) * QUAT_FLOATS
        val dot = dstBuffer[prevBase] * qx +
            dstBuffer[prevBase + 1] * qy +
            dstBuffer[prevBase + 2] * qz +
            dstBuffer[prevBase + 3] * qw
        if (dot < 0f) {
            qx = -qx
            qy = -qy
            qz = -qz
            qw = -qw
        }
    }
    dstBuffer[dstBase] = qx
    dstBuffer[dstBase + 1] = qy
    dstBuffer[dstBase + 2] = qz
    dstBuffer[dstBase + 3] = qw
}

private const val NO_BONE = -1
private const val VEC_FLOATS = 3
private const val QUAT_FLOATS = 4
private const val LIMB_MIN_LEN = 1e-4f
private const val MIN_HEIGHT_RATIO = 0.05f
private const val MIN_TRANSLATION_SCALE = 0.1f
private const val MAX_TRANSLATION_SCALE = 10f
private const val DEFAULT_BAKE_FPS = 30f
