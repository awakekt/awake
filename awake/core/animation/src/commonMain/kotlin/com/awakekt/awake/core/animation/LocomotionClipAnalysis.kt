/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MatchingDeclarationName")

package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Contact-derived ground-speed and slip diagnostics returned by [measureContactLocomotionSpeed].
 *
 * In an in-place forward locomotion cycle, a planted contact bone (foot, paw, or hoof) sweeps
 * opposite the character's forward axis at the clip's natural ground travel speed. Measuring that
 * stance velocity directly yields accurate `walkReferenceSpeed` / `runReferenceSpeed` values for
 * [LocomotionConfig] and flags backward-slipping ("moonwalking") cycles automatically.
 *
 * @property medianContactSpeed Median forward ground speed across planted contact intervals
 *   (skeleton units per second), or `0f` when no forward-moving contacts were detected.
 * @property meanContactSpeed Arithmetic mean forward ground speed across planted contact intervals
 *   (skeleton units per second), or `0f` when no forward-moving contacts were detected.
 * @property forwardContactSamples Number of planted contact intervals moving opposite the forward
 *   axis (consistent with forward travel).
 * @property backwardSlipSamples Number of planted contact intervals moving along the forward axis
 *   (indicative of reverse ground slip / moonwalking).
 * @property totalContactSamples Total number of planted contact intervals evaluated, including
 *   stationary intervals.
 */
data class ContactLocomotionMetrics(
    val medianContactSpeed: Float,
    val meanContactSpeed: Float,
    val forwardContactSamples: Int,
    val backwardSlipSamples: Int,
    val totalContactSamples: Int,
) {
    /** Fraction of planted contact intervals exhibiting backward ground slip (`0f..1f`). */
    val slipRatio: Float
        get() = if (totalContactSamples > 0) {
            backwardSlipSamples.toFloat() / totalContactSamples
        } else {
            0f
        }
}

/**
 * Describes a subset of skeleton bones to time-shift and optionally amplify during
 * [rephaseBoneGroups].
 *
 * To align a limb whose native forward peak occurs at `peakPhase` (found via
 * [findPeakForwardPhase]) so its peak lands at `targetPhase` in the output cycle, set
 * `phaseShift = peakPhase - targetPhase`.
 *
 * @property boneIndices Skeleton bone indices belonging to this phase-shifted group.
 * @property phaseShift Normalized cycle offset added when sampling the source clip at output
 *   phase `u` (wrapped modulo `1f` into `[0f, 1f)`).
 * @property rotationGain Multiplicative scale applied to each bone's rotation excursion around
 *   the reference pose (`1f` preserves authored amplitude, `> 1f` amplifies stride along each
 *   bone's authored rotation axis, `0f` holds the reference orientation).
 */
data class BonePhaseGroup(
    val boneIndices: Set<Int>,
    val phaseShift: Float,
    val rotationGain: Float = 1f,
) {
    init {
        require(phaseShift.isFinite()) { "phaseShift must be finite, got $phaseShift." }
        require(rotationGain.isFinite() && rotationGain >= 0f) {
            "rotationGain must be finite and >= 0, got $rotationGain."
        }
    }
}

/**
 * Measures the planted-contact ground locomotion speed and backward-slip count of this in-place
 * locomotion [AnimationClip].
 *
 * At each cyclic sample, the lowest bone(s) among [contactBoneIndices] along [upAxis] within
 * `verticalSpan * contactBandFraction` are treated as supporting ground contact, and their
 * backward sweep velocity along `-[forwardAxis]` is accumulated into [ContactLocomotionMetrics].
 *
 * @param skeleton Skeleton associated with this animation clip.
 * @param contactBoneIndices Non-empty list of ground-contact bone indices (e.g., feet, paws, hooves).
 * @param forwardAxis Character forward direction in model space (defaults to `-Z`).
 * @param upAxis World/model up axis used to identify the lowest supporting contact bones.
 * @param sampleCount Number of uniform cyclic samples across the clip duration (`>= 2`).
 * @param contactBandFraction Fraction of the skeleton's vertical span above the lowest contact
 *   bone still considered planted (`>= 0f`, defaults to `0.03f`).
 * @return [ContactLocomotionMetrics] containing median/mean contact speed and slip counters.
 */
fun AnimationClip.measureContactLocomotionSpeed(
    skeleton: Skeleton,
    contactBoneIndices: List<Int>,
    forwardAxis: Vec3f = Vec3f(0f, 0f, -1f),
    upAxis: Vec3f = Vec3f.UP,
    sampleCount: Int = DEFAULT_ANALYSIS_SAMPLES,
    contactBandFraction: Float = DEFAULT_CONTACT_BAND_FRACTION,
): ContactLocomotionMetrics {
    validateContactBones(skeleton, contactBoneIndices)
    require(sampleCount >= 2) { "sampleCount must be >= 2, got $sampleCount." }
    require(contactBandFraction.isFinite() && contactBandFraction >= 0f) {
        "contactBandFraction must be finite and >= 0, got $contactBandFraction."
    }
    val fwdNorm = normalizeRequiredAxis(forwardAxis, "forwardAxis")
    val upNorm = normalizeRequiredAxis(upAxis, "upAxis")
    if (duration <= TIME_EPS) {
        return ContactLocomotionMetrics(0f, 0f, 0, 0, 0)
    }

    val dt = duration / sampleCount
    val fk = SkeletonFkWorkspace(skeleton)
    val pose = AnimationPose(skeleton)
    val heights = Array(contactBoneIndices.size) { FloatArray(sampleCount) }
    val forwards = Array(contactBoneIndices.size) { FloatArray(sampleCount) }
    var minSkeletonUp = Float.POSITIVE_INFINITY
    var maxSkeletonUp = Float.NEGATIVE_INFINITY

    for (s in 0 until sampleCount) {
        pose.resetToBindPose()
        pose.sample(this, s * dt)
        fk.evaluate(pose)
        for (b in 0 until skeleton.bones.size) {
            val u = fk.dotBonePosition(b, upNorm)
            if (u < minSkeletonUp) minSkeletonUp = u
            if (u > maxSkeletonUp) maxSkeletonUp = u
        }
        for (p in contactBoneIndices.indices) {
            val bone = contactBoneIndices[p]
            heights[p][s] = fk.dotBonePosition(bone, upNorm)
            forwards[p][s] = fk.dotBonePosition(bone, fwdNorm)
        }
    }

    val verticalSpan = (maxSkeletonUp - minSkeletonUp).coerceAtLeast(0f)
    val tolerance = maxOf(verticalSpan * contactBandFraction, MIN_CONTACT_TOLERANCE)
    return summarizeContactIntervals(heights, forwards, sampleCount, dt, tolerance)
}

/**
 * Finds the normalized cycle phase `u` in `[0f, 1f)` at which [boneIndex] reaches its maximum
 * forward reach along [forwardAxis].
 *
 * @param skeleton Skeleton associated with this animation clip.
 * @param boneIndex Target bone index in `0 until skeleton.bones.size`.
 * @param forwardAxis Character forward direction in model space (defaults to `-Z`).
 * @param sampleCount Number of uniform cyclic samples across the clip duration (`>= 2`).
 * @return Normalized phase in `[0f, 1f)` of peak forward extension, or `0f` for zero-length clips.
 */
fun AnimationClip.findPeakForwardPhase(
    skeleton: Skeleton,
    boneIndex: Int,
    forwardAxis: Vec3f = Vec3f(0f, 0f, -1f),
    sampleCount: Int = DEFAULT_ANALYSIS_SAMPLES,
): Float {
    require(boneIndex in 0 until skeleton.bones.size) {
        "boneIndex ($boneIndex) must be in 0 until ${skeleton.bones.size}."
    }
    require(sampleCount >= 2) { "sampleCount must be >= 2, got $sampleCount." }
    val fwdNorm = normalizeRequiredAxis(forwardAxis, "forwardAxis")
    if (duration <= TIME_EPS) return 0f

    val fk = SkeletonFkWorkspace(skeleton)
    val pose = AnimationPose(skeleton)
    var bestU = 0f
    var bestForward = Float.NEGATIVE_INFINITY
    for (s in 0 until sampleCount) {
        val u = s.toFloat() / sampleCount
        pose.resetToBindPose()
        pose.sample(this, u * duration)
        fk.evaluate(pose)
        val fwd = fk.dotBonePosition(boneIndex, fwdNorm)
        if (fwd > bestForward) {
            bestForward = fwd
            bestU = u
        }
    }
    return bestU
}

/**
 * Synthesizes a seamlessly looping [AnimationClip] by sampling independent bone groups at shifted
 * normalized phases of this clip and optionally scaling their rotation excursion around
 * [referencePose].
 *
 * Useful for converting an artist-authored walk cycle into a trot, bound, or rotary gallop while
 * keeping every limb's authored hinge axes and joint articulation curves intact.
 *
 * @param skeleton Skeleton associated with this animation clip.
 * @param groups Disjoint bone groups defining per-group phase offsets and rotation gains.
 * @param referencePose Neutral reference pose about which `rotationGain` scales bone rotations
 *   (defaults to [skeleton]'s bind pose when `null`).
 * @param durationSeconds Duration of the output looping clip in seconds (defaults to [duration]).
 * @param sampleRateHz Output keyframe sampling rate in Hz (`> 0`, defaults to `30f`).
 * @param ungroupedGain Rotation gain applied to channels whose target bone is not in any group.
 * @param newName Optional name assigned to the output clip (defaults to this clip's [name]).
 * @return Seamlessly looping re-phased [AnimationClip] preserving this clip's channel layout.
 */
fun AnimationClip.rephaseBoneGroups(
    skeleton: Skeleton,
    groups: List<BonePhaseGroup>,
    referencePose: AnimationPose? = null,
    durationSeconds: Float = duration,
    sampleRateHz: Float = DEFAULT_REPHASE_SAMPLE_RATE_HZ,
    ungroupedGain: Float = 1f,
    newName: String? = name,
): AnimationClip {
    val boneCount = skeleton.bones.size
    require(durationSeconds.isFinite() && durationSeconds >= 0f) {
        "durationSeconds must be finite and >= 0, got $durationSeconds."
    }
    require(sampleRateHz.isFinite() && sampleRateHz > 0f) {
        "sampleRateHz must be finite and > 0, got $sampleRateHz."
    }
    require(ungroupedGain.isFinite() && ungroupedGain >= 0f) {
        "ungroupedGain must be finite and >= 0, got $ungroupedGain."
    }
    if (referencePose != null) {
        require(referencePose.rotation.size == boneCount * QUAT_FLOATS) {
            "referencePose skeleton size (${referencePose.rotation.size / QUAT_FLOATS}) " +
                "must match skeleton bone count ($boneCount)."
        }
    }
    val boneToGroup = buildDisjointGroupLookup(boneCount, groups)
    val hasNoInput = channels.isEmpty() || boneCount == 0
    val hasNoSpan = duration <= TIME_EPS || durationSeconds <= TIME_EPS
    if (hasNoInput || hasNoSpan) {
        return copy(name = newName)
    }

    val steps = ceil((durationSeconds * sampleRateHz).toDouble()).toInt().coerceAtLeast(1)
    val frameCount = steps + 1
    val times = FloatArray(frameCount) { f ->
        if (f == steps) durationSeconds else (f.toFloat() / steps) * durationSeconds
    }
    val refPose = referencePose ?: AnimationPose(skeleton)
    val outBuffers = Array(channels.size) { idx ->
        FloatArray(frameCount * channels[idx].sampler.componentsPerKeyframe)
    }
    sampleRephasedFrames(
        clip = this,
        skeleton = skeleton,
        groups = groups,
        boneToGroup = boneToGroup,
        refPose = refPose,
        ungroupedGain = ungroupedGain,
        steps = steps,
        outBuffers = outBuffers,
    )
    val outChannels = ArrayList<AnimationChannel>(channels.size)
    for (c in channels.indices) {
        val ch = channels[c]
        outChannels += AnimationChannel(
            targetBone = ch.targetBone,
            property = ch.property,
            sampler = AnimationSampler(times.copyOf(), outBuffers[c], ch.sampler.componentsPerKeyframe),
        )
    }
    return AnimationClip(name = newName, channels = outChannels)
}

@Suppress("LongParameterList")
private fun sampleRephasedFrames(
    clip: AnimationClip,
    skeleton: Skeleton,
    groups: List<BonePhaseGroup>,
    boneToGroup: IntArray,
    refPose: AnimationPose,
    ungroupedGain: Float,
    steps: Int,
    outBuffers: Array<FloatArray>,
) {
    val frameCount = steps + 1
    val srcDuration = clip.duration
    val ungroupedPose = AnimationPose(skeleton)
    val groupPoses = Array(groups.size) { AnimationPose(skeleton) }
    val scratchRef = Quat()
    val scratchRefInv = Quat()
    val scratchSrc = Quat()
    val scratchDelta = Quat()
    val scratchOut = Quat()
    val scaledQuatBuf = FloatArray(QUAT_FLOATS)

    for (f in 0 until frameCount) {
        val u = if (f == steps) 0f else f.toFloat() / steps
        ungroupedPose.copyFrom(refPose)
        ungroupedPose.sample(clip, wrapPhase(u) * srcDuration)
        for (g in groups.indices) {
            val gp = groupPoses[g]
            gp.copyFrom(refPose)
            gp.sample(clip, wrapPhase(u + groups[g].phaseShift) * srcDuration)
        }
        for (c in clip.channels.indices) {
            val ch = clip.channels[c]
            val bone = ch.targetBone
            val groupIdx = if (bone in boneToGroup.indices) boneToGroup[bone] else UNGROUPED
            val srcPose = if (groupIdx >= 0) groupPoses[groupIdx] else ungroupedPose
            val gain = if (groupIdx >= 0) groups[groupIdx].rotationGain else ungroupedGain
            writeRephasedChannelFrame(
                property = ch.property,
                bone = bone,
                srcPose = srcPose,
                refPose = refPose,
                gain = gain,
                frameIndex = f,
                dst = outBuffers[c],
                scratchRef = scratchRef,
                scratchRefInv = scratchRefInv,
                scratchSrc = scratchSrc,
                scratchDelta = scratchDelta,
                scratchOut = scratchOut,
                scaledQuatBuf = scaledQuatBuf,
            )
        }
    }
}

@Suppress("LongParameterList")
private fun writeRephasedChannelFrame(
    property: AnimationProperty,
    bone: Int,
    srcPose: AnimationPose,
    refPose: AnimationPose,
    gain: Float,
    frameIndex: Int,
    dst: FloatArray,
    scratchRef: Quat,
    scratchRefInv: Quat,
    scratchSrc: Quat,
    scratchDelta: Quat,
    scratchOut: Quat,
    scaledQuatBuf: FloatArray,
) {
    when (property) {
        AnimationProperty.Translation -> {
            val s = bone * VEC_FLOATS
            val d = frameIndex * VEC_FLOATS
            dst[d] = srcPose.translation[s]
            dst[d + 1] = srcPose.translation[s + 1]
            dst[d + 2] = srcPose.translation[s + 2]
        }
        AnimationProperty.Scale -> {
            val s = bone * VEC_FLOATS
            val d = frameIndex * VEC_FLOATS
            dst[d] = srcPose.scale[s]
            dst[d + 1] = srcPose.scale[s + 1]
            dst[d + 2] = srcPose.scale[s + 2]
        }
        AnimationProperty.Rotation -> {
            if (gain == 1f) {
                writeContinuousQuatSample(srcPose.rotation, bone * QUAT_FLOATS, dst, frameIndex)
            } else {
                IkPoseWorkspace.readQuat(refPose.rotation, bone, scratchRef)
                IkPoseWorkspace.normalizeQuatInPlace(scratchRef)
                IkPoseWorkspace.readQuat(srcPose.rotation, bone, scratchSrc)
                IkPoseWorkspace.normalizeQuatInPlace(scratchSrc)
                IkPoseWorkspace.setConjugate(scratchRef, scratchRefInv)
                SplineIkMath.multiplyQuatInto(scratchRefInv, scratchSrc, scratchDelta)
                IkPoseWorkspace.scaleQuatAngleInPlace(scratchDelta, gain, MAX_SCALED_ROTATION_RAD)
                SplineIkMath.multiplyQuatInto(scratchRef, scratchDelta, scratchOut)
                IkPoseWorkspace.normalizeQuatInPlace(scratchOut)
                scaledQuatBuf[0] = scratchOut.x
                scaledQuatBuf[1] = scratchOut.y
                scaledQuatBuf[2] = scratchOut.z
                scaledQuatBuf[3] = scratchOut.w
                writeContinuousQuatSample(scaledQuatBuf, 0, dst, frameIndex)
            }
        }
    }
}

private fun summarizeContactIntervals(
    heights: Array<FloatArray>,
    forwards: Array<FloatArray>,
    sampleCount: Int,
    dt: Float,
    tolerance: Float,
): ContactLocomotionMetrics {
    val forwardSpeeds = ArrayList<Float>(sampleCount)
    var backwardSlip = 0
    var totalContacts = 0
    val nextTolerance = tolerance * NEXT_SAMPLE_TOLERANCE_MULT

    for (s in 0 until sampleCount) {
        val next = (s + 1) % sampleCount
        var minUp = Float.POSITIVE_INFINITY
        for (p in heights.indices) {
            if (heights[p][s] < minUp) minUp = heights[p][s]
        }
        for (p in heights.indices) {
            if (heights[p][s] <= minUp + tolerance && heights[p][next] <= minUp + nextTolerance) {
                totalContacts++
                val groundSpeed = -(forwards[p][next] - forwards[p][s]) / dt
                when {
                    groundSpeed > MIN_CONTACT_SPEED_EPS -> forwardSpeeds += groundSpeed
                    groundSpeed < -MIN_CONTACT_SPEED_EPS -> backwardSlip++
                }
            }
        }
    }

    if (forwardSpeeds.isEmpty()) {
        return ContactLocomotionMetrics(
            medianContactSpeed = 0f,
            meanContactSpeed = 0f,
            forwardContactSamples = 0,
            backwardSlipSamples = backwardSlip,
            totalContactSamples = totalContacts,
        )
    }

    forwardSpeeds.sort()
    val mid = forwardSpeeds.size / 2
    val median = if (forwardSpeeds.size % 2 == 1) {
        forwardSpeeds[mid]
    } else {
        (forwardSpeeds[mid - 1] + forwardSpeeds[mid]) * HALF
    }
    var sum = 0f
    for (v in forwardSpeeds) sum += v
    return ContactLocomotionMetrics(
        medianContactSpeed = median,
        meanContactSpeed = sum / forwardSpeeds.size,
        forwardContactSamples = forwardSpeeds.size,
        backwardSlipSamples = backwardSlip,
        totalContactSamples = totalContacts,
    )
}

private fun validateContactBones(skeleton: Skeleton, contactBoneIndices: List<Int>) {
    require(contactBoneIndices.isNotEmpty()) { "contactBoneIndices must not be empty." }
    val count = skeleton.bones.size
    for (bone in contactBoneIndices) {
        require(bone in 0 until count) {
            "Contact bone index $bone is outside 0 until $count."
        }
    }
}

private fun buildDisjointGroupLookup(boneCount: Int, groups: List<BonePhaseGroup>): IntArray {
    val boneToGroup = IntArray(boneCount) { UNGROUPED }
    for (g in groups.indices) {
        for (bone in groups[g].boneIndices) {
            require(bone in 0 until boneCount) {
                "Group $g contains bone index $bone outside 0 until $boneCount."
            }
            require(boneToGroup[bone] == UNGROUPED) {
                "Bone index $bone appears in multiple phase groups (${boneToGroup[bone]} and $g)."
            }
            boneToGroup[bone] = g
        }
    }
    return boneToGroup
}

private fun normalizeRequiredAxis(axis: Vec3f, name: String): Vec3f {
    val lenSq = axis.x * axis.x + axis.y * axis.y + axis.z * axis.z
    val len = sqrt(lenSq)
    require(len.isFinite() && len > AXIS_EPS) {
        "$name must be finite and non-zero, got $axis."
    }
    return Vec3f(axis.x / len, axis.y / len, axis.z / len)
}

private fun wrapPhase(phase: Float): Float = ((phase % 1f) + 1f) % 1f

/** Reusable zero-allocation forward-kinematics evaluator for clip analysis routines. */
private class SkeletonFkWorkspace(private val skeleton: Skeleton) {
    private val boneCount = skeleton.bones.size
    private val parentOf = buildParentIndices(skeleton)
    private val topoOrder = buildTopologicalOrder(skeleton, parentOf)
    private val globalPos = FloatArray(boneCount * VEC_FLOATS)
    private val globalRot = FloatArray(boneCount * QUAT_FLOATS)
    private val globalScale = FloatArray(boneCount * VEC_FLOATS)

    private val scratchPos = Vec3f()
    private val scratchScale = Vec3f()
    private val scratchParentPos = Vec3f()
    private val scratchParentScale = Vec3f()
    private val scratchX = Vec3f()
    private val scratchY = Vec3f()
    private val scratchZ = Vec3f()
    private val scratchLocalRot = Quat()
    private val scratchParentRot = Quat()
    private val scratchWorldRot = Quat()

    fun evaluate(pose: AnimationPose) {
        for (i in topoOrder.indices) {
            val boneIdx = topoOrder[i]
            val baked = skeleton.bones[boneIdx].matrix
            if (baked != null) {
                SplineIkMath.decomposeBakedMatrix(
                    baked,
                    scratchPos,
                    scratchLocalRot,
                    scratchScale,
                    scratchX,
                    scratchY,
                    scratchZ,
                )
            } else {
                IkPoseWorkspace.readVec(pose.translation, boneIdx, scratchPos)
                IkPoseWorkspace.readQuat(pose.rotation, boneIdx, scratchLocalRot)
                IkPoseWorkspace.normalizeQuatInPlace(scratchLocalRot)
                IkPoseWorkspace.readVec(pose.scale, boneIdx, scratchScale)
            }
            val parent = parentOf[boneIdx]
            if (parent == UNGROUPED) {
                IkPoseWorkspace.writeVec(globalPos, boneIdx, scratchPos)
                IkPoseWorkspace.writeQuat(globalRot, boneIdx, scratchLocalRot)
                IkPoseWorkspace.writeVec(globalScale, boneIdx, scratchScale)
            } else {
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
                SplineIkMath.multiplyQuatInto(scratchLocalRot, scratchParentRot, scratchWorldRot)
                IkPoseWorkspace.normalizeQuatInPlace(scratchWorldRot)
                scratchScale.set(
                    scratchParentScale.x * scratchScale.x,
                    scratchParentScale.y * scratchScale.y,
                    scratchParentScale.z * scratchScale.z,
                )
                IkPoseWorkspace.writeVec(globalPos, boneIdx, scratchPos)
                IkPoseWorkspace.writeQuat(globalRot, boneIdx, scratchWorldRot)
                IkPoseWorkspace.writeVec(globalScale, boneIdx, scratchScale)
            }
        }
    }

    fun dotBonePosition(boneIndex: Int, unitAxis: Vec3f): Float {
        val base = boneIndex * VEC_FLOATS
        return globalPos[base] * unitAxis.x +
            globalPos[base + 1] * unitAxis.y +
            globalPos[base + 2] * unitAxis.z
    }
}

private const val UNGROUPED = -1
private const val VEC_FLOATS = 3
private const val QUAT_FLOATS = 4
private const val HALF = 0.5f
private const val AXIS_EPS = 1e-6f
private const val TIME_EPS = 1e-5f
private const val DEFAULT_ANALYSIS_SAMPLES = 60
private const val DEFAULT_CONTACT_BAND_FRACTION = 0.03f
private const val MIN_CONTACT_TOLERANCE = 1e-4f
private const val NEXT_SAMPLE_TOLERANCE_MULT = 1.5f
private const val MIN_CONTACT_SPEED_EPS = 0.02f
private const val DEFAULT_REPHASE_SAMPLE_RATE_HZ = 30f
private const val MAX_SCALED_ROTATION_RAD = (PI * 0.99).toFloat()
