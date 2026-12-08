/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("TooManyFunctions", "MatchingDeclarationName")

package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Output of [extractRootMotion], separating an in-place locomotion clip from its stripped root
 * displacement trajectory.
 *
 * For every keyframe `k` of the root translation channel, adding the extracted displacement stored
 * in [rootTranslations] at `(k * 3)..(k * 3 + 2)` to [inPlaceClip]'s root translation reconstructs
 * the original clip's root position.
 *
 * @property inPlaceClip Animation clip with locked root translation drift stripped out.
 * @property totalDisplacement Net extracted displacement from the first keyframe to the last keyframe.
 * @property rootTranslations Flat `(dx, dy, dz)` extracted displacement per root keyframe relative
 *   to keyframe 0 (length `keyframeCount * 3`, or empty when the clip has no root translation channel).
 */
data class RootMotionResult(
    val inPlaceClip: AnimationClip,
    val totalDisplacement: Vec3f,
    val rootTranslations: FloatArray,
) {
    /** Compares [inPlaceClip], [totalDisplacement], and the contents of [rootTranslations]. */
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RootMotionResult) return false
        return inPlaceClip == other.inPlaceClip &&
            totalDisplacement == other.totalDisplacement &&
            rootTranslations.contentEquals(other.rootTranslations)
    }

    /** Computes a content-based hash code covering [inPlaceClip], [totalDisplacement], and [rootTranslations]. */
    override fun hashCode(): Int {
        var result = inPlaceClip.hashCode()
        result = 31 * result + totalDisplacement.hashCode()
        result = 31 * result + rootTranslations.contentHashCode()
        return result
    }
}

/**
 * Slices this [AnimationClip] to the time interval `[startSeconds, endSeconds]`, inserting exact
 * interpolated keyframes at both endpoints, rebasing all timestamps so `startSeconds` becomes `0f`,
 * and preserving channel target bones and properties.
 *
 * @param startSeconds Start time of the slice in seconds (`>= 0`).
 * @param endSeconds End time of the slice in seconds (`>= startSeconds`).
 * @param newName Name assigned to the trimmed clip (defaults to this clip's [AnimationClip.name]).
 * @return Trimmed [AnimationClip] spanning `[0f, endSeconds - startSeconds]`.
 */
fun AnimationClip.trim(
    startSeconds: Float,
    endSeconds: Float,
    newName: String? = name,
): AnimationClip {
    require(startSeconds.isFinite() && startSeconds >= 0f) {
        "startSeconds must be finite and >= 0, got $startSeconds."
    }
    require(endSeconds.isFinite() && endSeconds >= startSeconds) {
        "endSeconds ($endSeconds) must be finite and >= startSeconds ($startSeconds)."
    }
    val outChannels = ArrayList<AnimationChannel>(channels.size)
    for (channel in channels) {
        outChannels += trimChannel(channel, startSeconds, endSeconds)
    }
    return AnimationClip(name = newName, channels = outChannels)
}

/**
 * Converts this [AnimationClip] into a seamless loop by smoothly crossfading the tail window
 * `[duration - blendDurationSeconds, duration]` into the head window `[0, blendDurationSeconds]`
 * using C1 smoothstep weights and shortest-arc quaternion slerp.
 *
 * The resulting clip has duration `duration - effectiveBlend` (with `effectiveBlend` clamped to at
 * most `duration * 0.5f`), where frame 0 and the final frame match identically so cyclic playback
 * wraps with zero pose or velocity pop.
 *
 * @param blendDurationSeconds Overlap duration in seconds used to crossfade tail into head (`>= 0`).
 * @param sampleRateHz Output keyframe sampling rate in Hz (`> 0`, defaults to `30f`).
 * @param newName Name assigned to the loopable clip (defaults to this clip's [AnimationClip.name]).
 * @return Seamlessly loopable [AnimationClip].
 */
fun AnimationClip.makeLoopable(
    blendDurationSeconds: Float,
    sampleRateHz: Float = DEFAULT_LOOP_SAMPLE_RATE_HZ,
    newName: String? = name,
): AnimationClip {
    require(blendDurationSeconds.isFinite() && blendDurationSeconds >= 0f) {
        "blendDurationSeconds must be finite and >= 0, got $blendDurationSeconds."
    }
    require(sampleRateHz.isFinite() && sampleRateHz > 0f) {
        "sampleRateHz must be finite and > 0, got $sampleRateHz."
    }
    val clipDuration = duration
    val effectiveBlend = blendDurationSeconds.coerceAtMost(clipDuration * HALF)
    if (channels.isEmpty() || clipDuration <= TIME_EPS || effectiveBlend <= TIME_EPS) {
        return copy(name = newName)
    }

    val outDuration = clipDuration - effectiveBlend
    val steps = ceil((outDuration * sampleRateHz).toDouble()).toInt().coerceAtLeast(1)
    val outTimes = FloatArray(steps + 1) { i ->
        if (i == steps) outDuration else (i.toFloat() / sampleRateHz).coerceAtMost(outDuration)
    }

    val outChannels = ArrayList<AnimationChannel>(channels.size)
    for (channel in channels) {
        outChannels += makeLoopableChannel(channel, outTimes, clipDuration, effectiveBlend)
    }
    return AnimationClip(name = newName, channels = outChannels)
}

/**
 * Mirrors this [AnimationClip] across the plane perpendicular to [mirrorAxis] by automatically
 * pairing left/right bones on [skeleton] (first through [RigProfile.Humanoid], then falling back
 * to standard left/right naming patterns), swapping left/right channels, and reflecting translation
 * vectors and rotation quaternions across the mirror plane.
 *
 * Applying [mirror] twice with the same [skeleton] and [mirrorAxis] is an involution that
 * round-trips back to the original pose.
 *
 * @param skeleton Skeleton whose bone names and anatomical slots determine left/right channel pairs.
 * @param mirrorAxis Non-zero normal vector of the symmetry plane (defaults to [Vec3f.RIGHT], i.e. `+X`).
 * @param newName Name assigned to the mirrored clip (defaults to this clip's [AnimationClip.name]).
 * @return Mirrored [AnimationClip] with swapped L/R targets and reflected transforms.
 */
fun AnimationClip.mirror(
    skeleton: Skeleton,
    mirrorAxis: Vec3f = Vec3f.RIGHT,
    newName: String? = name,
): AnimationClip {
    val axisLen = mirrorAxis.length3()
    require(axisLen.isFinite() && axisLen > AXIS_EPS) {
        "mirrorAxis must be finite and non-zero, got $mirrorAxis."
    }
    val nx = mirrorAxis.x / axisLen
    val ny = mirrorAxis.y / axisLen
    val nz = mirrorAxis.z / axisLen
    val mirrorBoneMap = buildMirrorBoneMap(skeleton)
    val parentBindWorldRots = computeParentBindWorldRotations(skeleton)

    val outChannels = ArrayList<AnimationChannel>(channels.size)
    for (channel in channels) {
        val source = channel.targetBone
        val target = if (source in mirrorBoneMap.indices) {
            mirrorBoneMap[source]
        } else {
            source
        }
        outChannels += AnimationChannel(
            targetBone = target,
            property = channel.property,
            sampler = mirrorSampler(
                property = channel.property,
                sampler = channel.sampler,
                sourceBone = source,
                targetBone = target,
                skeleton = skeleton,
                parentBindWorldRots = parentBindWorldRots,
                nx = nx,
                ny = ny,
                nz = nz,
            ),
        )
    }
    return AnimationClip(name = newName, channels = outChannels)
}

/**
 * Extracts translational root motion from [rootBoneIndex]'s [AnimationProperty.Translation] channel
 * so locomotion clips play cleanly in place while returning the stripped displacement trajectory.
 *
 * Locked axes are pinned to their initial keyframe value `(x0, y0, z0)` inside
 * [RootMotionResult.inPlaceClip], while the removed deltas `(x - x0, y - y0, z - z0)` on locked
 * axes are returned in [RootMotionResult.rootTranslations] and summarized in
 * [RootMotionResult.totalDisplacement].
 *
 * @param rootBoneIndex Bone index whose translation channel carries root locomotion drift.
 * @param lockHorizontalXZ When `true`, strips horizontal `X` and `Z` translation drift.
 * @param lockVerticalY When `true`, strips vertical `Y` translation drift as well.
 * @param newName Name assigned to [RootMotionResult.inPlaceClip] (defaults to this clip's [AnimationClip.name]).
 * @return [RootMotionResult] containing the in-place clip, total displacement, and per-keyframe deltas.
 */
fun AnimationClip.extractRootMotion(
    rootBoneIndex: Int,
    lockHorizontalXZ: Boolean = true,
    lockVerticalY: Boolean = false,
    newName: String? = name,
): RootMotionResult {
    require(rootBoneIndex >= 0) { "rootBoneIndex must be >= 0, got $rootBoneIndex." }
    var extractedDeltas = FloatArray(0)
    var totalDisp = Vec3f.ZERO
    val outChannels = ArrayList<AnimationChannel>(channels.size)

    for (channel in channels) {
        val isRootTrans = channel.targetBone == rootBoneIndex &&
            channel.property == AnimationProperty.Translation &&
            channel.sampler.times.isNotEmpty()
        if (!isRootTrans) {
            outChannels += copyChannel(channel)
            continue
        }
        val sampler = channel.sampler
        val keyCount = sampler.times.size
        val inPlaceVals = sampler.values.copyOf()
        val deltas = FloatArray(keyCount * VEC_FLOATS)
        val x0 = sampler.values[0]
        val y0 = sampler.values[1]
        val z0 = sampler.values[2]
        for (k in 0 until keyCount) {
            val base = k * VEC_FLOATS
            val dx = if (lockHorizontalXZ) sampler.values[base] - x0 else 0f
            val dy = if (lockVerticalY) sampler.values[base + 1] - y0 else 0f
            val dz = if (lockHorizontalXZ) sampler.values[base + 2] - z0 else 0f
            deltas[base] = dx
            deltas[base + 1] = dy
            deltas[base + 2] = dz
            if (lockHorizontalXZ) {
                inPlaceVals[base] = x0
                inPlaceVals[base + 2] = z0
            }
            if (lockVerticalY) {
                inPlaceVals[base + 1] = y0
            }
        }
        val lastBase = (keyCount - 1) * VEC_FLOATS
        extractedDeltas = deltas
        totalDisp = Vec3f(deltas[lastBase], deltas[lastBase + 1], deltas[lastBase + 2])
        outChannels += AnimationChannel(
            targetBone = channel.targetBone,
            property = channel.property,
            sampler = AnimationSampler(sampler.times.copyOf(), inPlaceVals, sampler.componentsPerKeyframe),
        )
    }

    return RootMotionResult(
        inPlaceClip = AnimationClip(name = newName, channels = outChannels),
        totalDisplacement = totalDisp,
        rootTranslations = extractedDeltas,
    )
}

private fun trimChannel(channel: AnimationChannel, startSeconds: Float, endSeconds: Float): AnimationChannel {
    val sampler = channel.sampler
    if (sampler.times.isEmpty()) return copyChannel(channel)

    val comps = sampler.componentsPerKeyframe
    val timesList = ArrayList<Float>(sampler.times.size + 2)
    val valuesList = ArrayList<Float>((sampler.times.size + 2) * comps)
    val sampleBuf = FloatArray(comps)

    // Exact start endpoint rebased to 0f.
    sampleSamplerExact(sampler, channel.property, startSeconds, sampleBuf)
    timesList += 0f
    appendFloats(valuesList, sampleBuf, comps)

    // Strict interior keyframes copied verbatim and rebased.
    val srcTimes = sampler.times
    val srcVals = sampler.values
    for (i in srcTimes.indices) {
        val t = srcTimes[i]
        if (t > startSeconds + TIME_EPS && t < endSeconds - TIME_EPS) {
            timesList += (t - startSeconds)
            val base = i * comps
            for (c in 0 until comps) valuesList += srcVals[base + c]
        }
    }

    // Exact end endpoint when span > 0.
    if (endSeconds - startSeconds > TIME_EPS) {
        sampleSamplerExact(sampler, channel.property, endSeconds, sampleBuf)
        timesList += (endSeconds - startSeconds)
        appendFloats(valuesList, sampleBuf, comps)
    }

    val outValues = valuesList.toFloatArray()
    if (channel.property == AnimationProperty.Rotation && comps == QUAT_FLOATS) {
        enforceQuatContinuity(outValues, timesList.size)
    }
    return AnimationChannel(
        targetBone = channel.targetBone,
        property = channel.property,
        sampler = AnimationSampler(timesList.toFloatArray(), outValues, comps),
    )
}

private fun makeLoopableChannel(
    channel: AnimationChannel,
    outTimes: FloatArray,
    clipDuration: Float,
    effectiveBlend: Float,
): AnimationChannel {
    val sampler = channel.sampler
    if (sampler.times.isEmpty()) return copyChannel(channel)

    val comps = sampler.componentsPerKeyframe
    val frameCount = outTimes.size
    val outValues = FloatArray(frameCount * comps)
    val tailSample = FloatArray(comps)
    val headSample = FloatArray(comps)
    val qTail = Quat()
    val qHead = Quat()
    val qBlended = Quat()

    for (f in 0 until frameCount) {
        val t = outTimes[f]
        val dstBase = f * comps
        if (t < effectiveBlend) {
            val u = (t / effectiveBlend).coerceIn(0f, 1f)
            val alpha = u * u * (3f - 2f * u)
            sampleSamplerExact(sampler, channel.property, clipDuration - effectiveBlend + t, tailSample)
            sampleSamplerExact(sampler, channel.property, t, headSample)
            blendSample(channel.property, comps, tailSample, headSample, alpha, outValues, dstBase, qTail, qHead, qBlended)
        } else {
            sampleSamplerExact(sampler, channel.property, t, headSample)
            for (c in 0 until comps) outValues[dstBase + c] = headSample[c]
        }
    }
    if (channel.property == AnimationProperty.Rotation && comps == QUAT_FLOATS) {
        enforceQuatContinuity(outValues, frameCount)
    }
    return AnimationChannel(
        targetBone = channel.targetBone,
        property = channel.property,
        sampler = AnimationSampler(outTimes.copyOf(), outValues, comps),
    )
}

@Suppress("LongParameterList")
private fun blendSample(
    property: AnimationProperty,
    comps: Int,
    tailSample: FloatArray,
    headSample: FloatArray,
    alpha: Float,
    outValues: FloatArray,
    dstBase: Int,
    qTail: Quat,
    qHead: Quat,
    qBlended: Quat,
) {
    if (property == AnimationProperty.Rotation && comps == QUAT_FLOATS) {
        IkPoseWorkspace.setQuat(qTail, tailSample[0], tailSample[1], tailSample[2], tailSample[3])
        IkPoseWorkspace.setQuat(qHead, headSample[0], headSample[1], headSample[2], headSample[3])
        IkPoseWorkspace.normalizeQuatInPlace(qTail)
        IkPoseWorkspace.normalizeQuatInPlace(qHead)
        IkPoseWorkspace.slerpInto(qTail, qHead, alpha, qBlended)
        outValues[dstBase] = qBlended.x
        outValues[dstBase + 1] = qBlended.y
        outValues[dstBase + 2] = qBlended.z
        outValues[dstBase + 3] = qBlended.w
    } else {
        for (c in 0 until comps) {
            outValues[dstBase + c] = tailSample[c] + (headSample[c] - tailSample[c]) * alpha
        }
    }
}

@Suppress("LongParameterList")
private fun mirrorSampler(
    property: AnimationProperty,
    sampler: AnimationSampler,
    sourceBone: Int,
    targetBone: Int,
    skeleton: Skeleton,
    parentBindWorldRots: Array<Quat>,
    nx: Float,
    ny: Float,
    nz: Float,
): AnimationSampler {
    val comps = sampler.componentsPerKeyframe
    val keyCount = sampler.times.size
    val outValues = sampler.values.copyOf()
    val srcBind = skeleton.bones.getOrNull(sourceBone)
    val dstBind = skeleton.bones.getOrNull(targetBone)
    val srcParentWorld = parentBindWorldRots.getOrNull(sourceBone) ?: Quat.IDENTITY
    val dstParentWorld = parentBindWorldRots.getOrNull(targetBone) ?: Quat.IDENTITY
    when (property) {
        AnimationProperty.Translation -> if (comps == VEC_FLOATS) {
            mirrorTranslationKeys(
                outValues = outValues,
                keyCount = keyCount,
                srcBindT = srcBind?.translation ?: Vec3f.ZERO,
                dstBindT = dstBind?.translation ?: Vec3f.ZERO,
                srcParentWorld = srcParentWorld,
                dstParentWorldInv = conjugateUnitQuat(dstParentWorld),
                nx = nx,
                ny = ny,
                nz = nz,
            )
        }
        AnimationProperty.Rotation -> if (comps == QUAT_FLOATS) {
            mirrorRotationKeys(
                outValues = outValues,
                keyCount = keyCount,
                srcBindQ = normalizeUnitQuat(srcBind?.rotation ?: Quat.IDENTITY),
                dstBindQ = normalizeUnitQuat(dstBind?.rotation ?: Quat.IDENTITY),
                srcParentWorld = srcParentWorld,
                dstParentWorld = dstParentWorld,
                nx = nx,
                ny = ny,
                nz = nz,
            )
            enforceQuatContinuity(outValues, keyCount)
        }
        AnimationProperty.Scale -> Unit
    }
    return AnimationSampler(sampler.times.copyOf(), outValues, comps)
}

@Suppress("LongParameterList")
private fun mirrorTranslationKeys(
    outValues: FloatArray,
    keyCount: Int,
    srcBindT: Vec3f,
    dstBindT: Vec3f,
    srcParentWorld: Quat,
    dstParentWorldInv: Quat,
    nx: Float,
    ny: Float,
    nz: Float,
) {
    val tmpLocal = Vec3f()
    val tmpWorld = Vec3f()
    val tmpMirroredLocal = Vec3f()
    for (k in 0 until keyCount) {
        val base = k * VEC_FLOATS
        tmpLocal.set(
            outValues[base] - srcBindT.x,
            outValues[base + 1] - srcBindT.y,
            outValues[base + 2] - srcBindT.z,
        )
        rotateVecByUnitQuat(srcParentWorld, tmpLocal, tmpWorld)
        val twoDot = 2f * (tmpWorld.x * nx + tmpWorld.y * ny + tmpWorld.z * nz)
        tmpWorld.set(
            tmpWorld.x - twoDot * nx,
            tmpWorld.y - twoDot * ny,
            tmpWorld.z - twoDot * nz,
        )
        rotateVecByUnitQuat(dstParentWorldInv, tmpWorld, tmpMirroredLocal)
        outValues[base] = dstBindT.x + tmpMirroredLocal.x
        outValues[base + 1] = dstBindT.y + tmpMirroredLocal.y
        outValues[base + 2] = dstBindT.z + tmpMirroredLocal.z
    }
}

@Suppress("LongParameterList")
private fun mirrorRotationKeys(
    outValues: FloatArray,
    keyCount: Int,
    srcBindQ: Quat,
    dstBindQ: Quat,
    srcParentWorld: Quat,
    dstParentWorld: Quat,
    nx: Float,
    ny: Float,
    nz: Float,
) {
    val srcBindInv = conjugateUnitQuat(srcBindQ)
    val srcParentInv = conjugateUnitQuat(srcParentWorld)
    val dstParentInv = conjugateUnitQuat(dstParentWorld)
    // Precompute right-side factors:
    // R_worldDelta = srcParentWorld * qLocal * (srcBindInv * srcParentInv)
    // qOut         = dstParentInv * mirrorWorld(R_worldDelta) * (dstParentWorld * dstBindQ)
    val srcRight = mulQuat(srcBindInv, srcParentInv)
    val dstRight = mulQuat(dstParentWorld, dstBindQ)
    val qLocal = Quat()
    val tmp1 = Quat()
    val worldDelta = Quat()
    val mirroredWorld = Quat()
    val qOut = Quat()

    for (k in 0 until keyCount) {
        val base = k * QUAT_FLOATS
        IkPoseWorkspace.setQuat(qLocal, outValues[base], outValues[base + 1], outValues[base + 2], outValues[base + 3])
        IkPoseWorkspace.normalizeQuatInPlace(qLocal)
        mulQuatInto(srcParentWorld, qLocal, tmp1)
        mulQuatInto(tmp1, srcRight, worldDelta)

        // Reflection M = I - 2 n n^T conjugates rotation R -> M R M,
        // mapping quaternion imaginary vector v -> 2(v . n)n - v while keeping w intact.
        val twoDot = 2f * (worldDelta.x * nx + worldDelta.y * ny + worldDelta.z * nz)
        IkPoseWorkspace.setQuat(
            mirroredWorld,
            twoDot * nx - worldDelta.x,
            twoDot * ny - worldDelta.y,
            twoDot * nz - worldDelta.z,
            worldDelta.w,
        )

        mulQuatInto(dstParentInv, mirroredWorld, tmp1)
        mulQuatInto(tmp1, dstRight, qOut)
        IkPoseWorkspace.normalizeQuatInPlace(qOut)
        outValues[base] = qOut.x
        outValues[base + 1] = qOut.y
        outValues[base + 2] = qOut.z
        outValues[base + 3] = qOut.w
    }
}

private fun computeParentBindWorldRotations(skeleton: Skeleton): Array<Quat> {
    val count = skeleton.bones.size
    val parentWorld = Array(count) { Quat.IDENTITY }
    val visited = BooleanArray(count)
    fun dfs(boneIdx: Int, parentRot: Quat) {
        if (boneIdx !in 0 until count || visited[boneIdx]) return
        visited[boneIdx] = true
        parentWorld[boneIdx] = parentRot
        val bone = skeleton.bones[boneIdx]
        val localRot = normalizeUnitQuat(bone.rotation)
        val worldRot = normalizeUnitQuat(mulQuat(parentRot, localRot))
        for (child in bone.children) {
            dfs(child, worldRot)
        }
    }
    for (root in skeleton.roots) {
        dfs(root, Quat.IDENTITY)
    }
    return parentWorld
}

private fun normalizeUnitQuat(q: Quat): Quat {
    val lenSq = q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w
    if (lenSq <= AXIS_EPS * AXIS_EPS) return Quat.IDENTITY
    val inv = 1f / sqrt(lenSq)
    return Quat(q.x * inv, q.y * inv, q.z * inv, q.w * inv)
}

private fun conjugateUnitQuat(q: Quat): Quat = Quat(-q.x, -q.y, -q.z, q.w)

private fun mulQuat(a: Quat, b: Quat): Quat = Quat().also { mulQuatInto(a, b, it) }

private fun mulQuatInto(a: Quat, b: Quat, out: Quat) {
    val x = a.w * b.x + a.x * b.w + a.y * b.z - a.z * b.y
    val y = a.w * b.y - a.x * b.z + a.y * b.w + a.z * b.x
    val z = a.w * b.z + a.x * b.y - a.y * b.x + a.z * b.w
    val w = a.w * b.w - a.x * b.x - a.y * b.y - a.z * b.z
    IkPoseWorkspace.setQuat(out, x, y, z, w)
}

private fun rotateVecByUnitQuat(q: Quat, v: Vec3f, out: Vec3f) {
    val tx = 2f * (q.y * v.z - q.z * v.y)
    val ty = 2f * (q.z * v.x - q.x * v.z)
    val tz = 2f * (q.x * v.y - q.y * v.x)
    out.set(
        v.x + q.w * tx + (q.y * tz - q.z * ty),
        v.y + q.w * ty + (q.z * tx - q.x * tz),
        v.z + q.w * tz + (q.x * ty - q.y * tx),
    )
}

private fun buildMirrorBoneMap(skeleton: Skeleton): IntArray {
    val count = skeleton.bones.size
    val mirrorOf = IntArray(count) { it }
    val paired = BooleanArray(count)
    pairHumanoidMirrorSlots(skeleton, mirrorOf, paired)
    pairFallbackMirrorNames(skeleton, mirrorOf, paired)
    return mirrorOf
}

private fun pairHumanoidMirrorSlots(skeleton: Skeleton, mirrorOf: IntArray, paired: BooleanArray) {
    val match = skeleton.matchProfile(RigProfile.Humanoid)
    for ((leftSlot, rightSlot) in HUMANOID_MIRROR_SLOTS) {
        val leftBone = match.slotToBone[leftSlot]
        val rightBone = match.slotToBone[rightSlot]
        if (leftBone != null && rightBone != null) {
            tryPairBones(leftBone, rightBone, mirrorOf, paired)
        }
    }
}

private fun pairFallbackMirrorNames(skeleton: Skeleton, mirrorOf: IntArray, paired: BooleanArray) {
    val count = skeleton.bones.size
    val exactByName = HashMap<String, Int>(count)
    val lowerByName = HashMap<String, Int>(count)
    for (i in 0 until count) {
        val name = skeleton.bones[i].name
        if (name != null) {
            if (name !in exactByName) exactByName[name] = i
            val lower = name.lowercase()
            if (lower !in lowerByName) lowerByName[lower] = i
        }
    }
    for (i in 0 until count) {
        val partner = findFallbackPartner(i, skeleton, paired, exactByName, lowerByName)
        if (partner >= 0) {
            tryPairBones(i, partner, mirrorOf, paired)
        }
    }
}

private fun findFallbackPartner(
    boneIndex: Int,
    skeleton: Skeleton,
    paired: BooleanArray,
    exactByName: Map<String, Int>,
    lowerByName: Map<String, Int>,
): Int {
    if (paired[boneIndex]) return -1
    val candidate = skeleton.bones[boneIndex].name?.let(::swapSideInBoneName)
    return candidate?.let { exactByName[it] ?: lowerByName[it.lowercase()] } ?: -1
}

private fun tryPairBones(a: Int, b: Int, mirrorOf: IntArray, paired: BooleanArray) {
    if (a != b && !paired[a] && !paired[b]) {
        mirrorOf[a] = b
        mirrorOf[b] = a
        paired[a] = true
        paired[b] = true
    }
}

private fun swapSideInBoneName(rawName: String): String? {
    val colon = rawName.lastIndexOf(':')
    val prefix = if (colon >= 0) rawName.substring(0, colon + 1) else ""
    val local = if (colon >= 0) rawName.substring(colon + 1) else rawName
    val swapped = swapContainsSide(local, WORD_SIDE_PAIRS)
        ?: swapSuffixSide(local)
        ?: swapPrefixSide(local)
        ?: swapContainsSide(local, INFIX_SIDE_PAIRS)
    return swapped?.let { prefix + it }
}

private fun swapContainsSide(name: String, pairs: List<Pair<String, String>>): String? {
    var result: String? = null
    for ((a, b) in pairs) {
        when {
            name.contains(a) -> result = name.replace(a, b)
            name.contains(b) -> result = name.replace(b, a)
        }
        if (result != null) break
    }
    return result
}

private fun swapSuffixSide(name: String): String? {
    var result: String? = null
    for ((a, b) in SUFFIX_SIDE_PAIRS) {
        when {
            name.endsWith(a) -> result = name.dropLast(a.length) + b
            name.endsWith(b) -> result = name.dropLast(b.length) + a
        }
        if (result != null) break
    }
    return result
}

private fun swapPrefixSide(name: String): String? {
    var result: String? = null
    for ((a, b) in PREFIX_SIDE_PAIRS) {
        when {
            name.startsWith(a) -> result = b + name.drop(a.length)
            name.startsWith(b) -> result = a + name.drop(b.length)
        }
        if (result != null) break
    }
    return result
}

private fun sampleSamplerExact(
    sampler: AnimationSampler,
    property: AnimationProperty,
    timeSeconds: Float,
    out: FloatArray,
) {
    val times = sampler.times
    val values = sampler.values
    val comps = sampler.componentsPerKeyframe
    when {
        times.isEmpty() -> out.fill(0f)
        timeSeconds <= times.first() -> values.copyInto(out, 0, 0, comps)
        timeSeconds >= times.last() -> {
            val lastBase = (times.size - 1) * comps
            values.copyInto(out, 0, lastBase, lastBase + comps)
        }
        else -> {
            val hi = findFirstKeyAtOrAfter(times, timeSeconds)
            val lo = hi - 1
            val span = times[hi] - times[lo]
            val t = if (span > TIME_EPS) ((timeSeconds - times[lo]) / span).coerceIn(0f, 1f) else 0f
            interpolateSamplerKeyPair(values, property, comps, lo * comps, hi * comps, t, out)
        }
    }
}

@Suppress("LongParameterList")
private fun interpolateSamplerKeyPair(
    values: FloatArray,
    property: AnimationProperty,
    comps: Int,
    loBase: Int,
    hiBase: Int,
    t: Float,
    out: FloatArray,
) {
    if (property == AnimationProperty.Rotation && comps == QUAT_FLOATS) {
        val qa = Quat(values[loBase], values[loBase + 1], values[loBase + 2], values[loBase + 3])
        val qb = Quat(values[hiBase], values[hiBase + 1], values[hiBase + 2], values[hiBase + 3])
        IkPoseWorkspace.normalizeQuatInPlace(qa)
        IkPoseWorkspace.normalizeQuatInPlace(qb)
        val qOut = Quat()
        IkPoseWorkspace.slerpInto(qa, qb, t, qOut)
        out[0] = qOut.x
        out[1] = qOut.y
        out[2] = qOut.z
        out[3] = qOut.w
    } else {
        for (c in 0 until comps) {
            val a = values[loBase + c]
            out[c] = a + (values[hiBase + c] - a) * t
        }
    }
}

private fun findFirstKeyAtOrAfter(times: FloatArray, time: Float): Int {
    var low = 1
    var high = times.size - 1
    while (low < high) {
        val mid = (low + high) ushr 1
        if (times[mid] < time) low = mid + 1 else high = mid
    }
    return low
}

private fun enforceQuatContinuity(values: FloatArray, frameCount: Int) {
    for (f in 0 until frameCount) {
        val base = f * QUAT_FLOATS
        var qx = values[base]
        var qy = values[base + 1]
        var qz = values[base + 2]
        var qw = values[base + 3]
        val len = sqrt(qx * qx + qy * qy + qz * qz + qw * qw)
        if (len > SplineIkMath.EPSILON) {
            val inv = 1f / len
            qx *= inv
            qy *= inv
            qz *= inv
            qw *= inv
        } else {
            qx = 0f; qy = 0f; qz = 0f; qw = 1f
        }
        if (f > 0) {
            val prev = (f - 1) * QUAT_FLOATS
            val dot = values[prev] * qx + values[prev + 1] * qy + values[prev + 2] * qz + values[prev + 3] * qw
            if (dot < 0f) {
                qx = -qx
                qy = -qy
                qz = -qz
                qw = -qw
            }
        }
        values[base] = qx
        values[base + 1] = qy
        values[base + 2] = qz
        values[base + 3] = qw
    }
}

private fun copyChannel(channel: AnimationChannel): AnimationChannel = AnimationChannel(
    targetBone = channel.targetBone,
    property = channel.property,
    sampler = AnimationSampler(
        times = channel.sampler.times.copyOf(),
        values = channel.sampler.values.copyOf(),
        componentsPerKeyframe = channel.sampler.componentsPerKeyframe,
    ),
)

private fun appendFloats(dst: MutableList<Float>, src: FloatArray, count: Int) {
    for (c in 0 until count) dst += src[c]
}

private val HUMANOID_MIRROR_SLOTS: List<Pair<RigSlot, RigSlot>> = listOf(
    RigSlot.LeftUpperArm to RigSlot.RightUpperArm,
    RigSlot.LeftLowerArm to RigSlot.RightLowerArm,
    RigSlot.LeftHand to RigSlot.RightHand,
    RigSlot.LeftUpperLeg to RigSlot.RightUpperLeg,
    RigSlot.LeftLowerLeg to RigSlot.RightLowerLeg,
    RigSlot.LeftFoot to RigSlot.RightFoot,
)

private val WORD_SIDE_PAIRS: List<Pair<String, String>> = listOf(
    "Left" to "Right",
    "left" to "right",
    "LEFT" to "RIGHT",
)

private val SUFFIX_SIDE_PAIRS: List<Pair<String, String>> = listOf(
    "_L" to "_R",
    ".L" to ".R",
    "-L" to "-R",
    " L" to " R",
    "_l" to "_r",
    ".l" to ".r",
    "-l" to "-r",
    " l" to " r",
)

private val PREFIX_SIDE_PAIRS: List<Pair<String, String>> = listOf(
    "L_" to "R_",
    "L." to "R.",
    "L-" to "R-",
    "L " to "R ",
    "l_" to "r_",
    "l." to "r.",
    "l-" to "r-",
    "l " to "r ",
)

private val INFIX_SIDE_PAIRS: List<Pair<String, String>> = listOf(
    "_L_" to "_R_",
    ".L." to ".R.",
    "-L-" to "-R-",
    " L " to " R ",
    "_l_" to "_r_",
    ".l." to ".r.",
    "-l-" to "-r-",
    " l " to " r ",
)

private const val DEFAULT_LOOP_SAMPLE_RATE_HZ = 30f
private const val HALF = 0.5f
private const val VEC_FLOATS = 3
private const val QUAT_FLOATS = 4
private const val TIME_EPS = 1e-6f
private const val AXIS_EPS = 1e-6f
