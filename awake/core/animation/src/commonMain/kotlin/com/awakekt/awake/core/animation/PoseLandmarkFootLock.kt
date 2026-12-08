/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("TooManyFunctions", "MatchingDeclarationName")

package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Thresholds controlling grounded foot-contact detection and Two-Bone IK pinning in
 * [AnimationClip.pinPlantedFeet].
 *
 * @property floorY Reference Y height of the ground plane in model space (defaults to `0f`).
 * @property maxContactHeight Maximum ankle/foot height above [floorY] eligible for ground contact
 *   (`>= 0`, defaults to `0.08f`).
 * @property maxHorizontalSpeed Maximum horizontal (XZ) ankle speed in skeleton units per second
 *   considered planted (`>= 0`, defaults to `0.35f`).
 * @property minStanceFrames Minimum number of consecutive grounded frames required to form a valid
 *   stance window (`>= 1`, defaults to `3`).
 * @property blendFrames Number of transition frames before and after each stance window used for
 *   smoothstep blend-in and blend-out ramps (`>= 0`, defaults to `3`).
 * @property sampleRateHz Resampling rate in Hz used when baking solved leg channels (`> 0`,
 *   defaults to `30f`).
 * @property lockVerticalY When `true`, pins the foot vertically to its average stance height as
 *   well as horizontally; when `false`, locks only horizontal XZ drift.
 * @property softLimit Reach extension cap forwarded to [TwoBoneIkSolver.solve] (`0.5..1.0`).
 */
data class FootLockConfig(
    val floorY: Float = 0f,
    val maxContactHeight: Float = DEFAULT_MAX_CONTACT_HEIGHT,
    val maxHorizontalSpeed: Float = DEFAULT_MAX_HORIZONTAL_SPEED,
    val minStanceFrames: Int = DEFAULT_MIN_STANCE_FRAMES,
    val blendFrames: Int = DEFAULT_BLEND_FRAMES,
    val sampleRateHz: Float = DEFAULT_FOOT_LOCK_SAMPLE_RATE_HZ,
    val lockVerticalY: Boolean = true,
    val softLimit: Float = TwoBoneIkSolver.DEFAULT_SOFT_LIMIT,
) {
    init {
        require(floorY.isFinite()) { "floorY must be finite, got $floorY." }
        require(maxContactHeight.isFinite() && maxContactHeight >= 0f) {
            "maxContactHeight must be finite and >= 0, got $maxContactHeight."
        }
        require(maxHorizontalSpeed.isFinite() && maxHorizontalSpeed >= 0f) {
            "maxHorizontalSpeed must be finite and >= 0, got $maxHorizontalSpeed."
        }
        require(minStanceFrames >= 1) { "minStanceFrames must be >= 1, got $minStanceFrames." }
        require(blendFrames >= 0) { "blendFrames must be >= 0, got $blendFrames." }
        require(sampleRateHz.isFinite() && sampleRateHz > 0f) {
            "sampleRateHz must be finite and > 0, got $sampleRateHz."
        }
        require(softLimit.isFinite() && softLimit in MIN_SOFT_LIMIT..1f) {
            "softLimit must be in $MIN_SOFT_LIMIT..1.0, got $softLimit."
        }
    }
}

/**
 * Eliminates motion-capture foot skate by detecting low-velocity grounded stance windows for each
 * leg, computing the average contact anchor per stance interval, and pinning ankle positions onto
 * those anchors via [TwoBoneIkSolver] with smoothstep blend-in and blend-out ramps.
 *
 * Works directly on clips produced by [PoseLandmarkSolver.buildClip] or any retargeted humanoid
 * [AnimationClip]. Non-leg channels (hips, spine, torso, head, arms, scales, and translations) are
 * preserved verbatim while solved leg rotation channels are baked cleanly with shortest-arc
 * quaternion sign continuity.
 *
 * @param skeleton Target humanoid [Skeleton] driving forward kinematics and leg IK chains.
 * @param config Contact height, horizontal speed, stance length, and blend-ramp thresholds.
 * @param profileMatch Matched humanoid slots (defaults to [Skeleton.matchProfile] on
 *   [RigProfile.Humanoid]).
 * @param newName Name assigned to the cleaned clip (defaults to this clip's [AnimationClip.name]).
 * @return Cleaned [AnimationClip] with pinned stance feet and untouched airborne swing arcs.
 */
fun AnimationClip.pinPlantedFeet(
    skeleton: Skeleton,
    config: FootLockConfig = FootLockConfig(),
    profileMatch: RigProfileMatch = skeleton.matchProfile(RigProfile.Humanoid),
    newName: String? = name,
): AnimationClip {
    val leftChain = resolveContiguousChain(skeleton, profileMatch, RigSlot.LeftUpperLeg, RigSlot.LeftLowerLeg, RigSlot.LeftFoot)
    val rightChain = resolveContiguousChain(skeleton, profileMatch, RigSlot.RightUpperLeg, RigSlot.RightLowerLeg, RigSlot.RightFoot)
    val hasLeg = leftChain != null || rightChain != null
    val hasClipData = channels.isNotEmpty() && duration > TIME_EPS
    val times = if (hasLeg && hasClipData) buildSampleTimestamps(this, config.sampleRateHz) else FloatArray(0)
    if (times.size < 2) return copy(name = newName)

    val parentOf = buildParentIndices(skeleton)
    val topoOrder = buildTopologicalOrder(skeleton, parentOf)
    val trajectory = sampleLegTrajectories(this, skeleton, parentOf, topoOrder, times, leftChain, rightChain)
    val activeLegs = buildActiveLegs(skeleton, times, config, leftChain, trajectory.leftFootPos, rightChain, trajectory.rightFootPos)
    return if (activeLegs.isEmpty()) {
        copy(name = newName)
    } else {
        bakePinnedLegChannels(
            clip = this,
            skeleton = skeleton,
            parentOf = parentOf,
            topoOrder = topoOrder,
            times = times,
            config = config,
            leftHipBone = leftChain?.get(0),
            rightHipBone = rightChain?.get(0),
            activeLegs = activeLegs,
            newName = newName,
        )
    }
}

private class StanceWindow(val start: Int, val end: Int, val anchorX: Float, val anchorY: Float, val anchorZ: Float)

private class FootLockPlan(
    val hasStances: Boolean,
    val weights: FloatArray,
    val targets: FloatArray,
)

private class ActiveLegState(
    val chain: List<Int>,
    val plan: FootLockPlan,
    val solver: TwoBoneIkSolver,
    val buffers: Array<FloatArray>,
)

@Suppress("LongParameterList")
private fun buildActiveLegs(
    skeleton: Skeleton,
    times: FloatArray,
    config: FootLockConfig,
    leftChain: List<Int>?,
    leftFootPos: FloatArray,
    rightChain: List<Int>?,
    rightFootPos: FloatArray,
): List<ActiveLegState> {
    val result = ArrayList<ActiveLegState>(2)
    maybeCreateActiveLeg(skeleton, leftChain, leftFootPos, times, config)?.let { result += it }
    maybeCreateActiveLeg(skeleton, rightChain, rightFootPos, times, config)?.let { result += it }
    return result
}

private fun maybeCreateActiveLeg(
    skeleton: Skeleton,
    chain: List<Int>?,
    footPos: FloatArray,
    times: FloatArray,
    config: FootLockConfig,
): ActiveLegState? {
    if (chain == null) return null
    val plan = buildFootLockPlan(footPos, times, config)
    return if (plan.hasStances) {
        ActiveLegState(
            chain = chain,
            plan = plan,
            solver = TwoBoneIkSolver.fromChain(skeleton, chain),
            buffers = Array(3) { FloatArray(times.size * QUAT_FLOATS) },
        )
    } else {
        null
    }
}

private class LegTrajectories(
    val leftFootPos: FloatArray,
    val rightFootPos: FloatArray,
)

private fun resolveContiguousChain(
    skeleton: Skeleton,
    match: RigProfileMatch,
    upper: RigSlot,
    lower: RigSlot,
    foot: RigSlot,
): List<Int>? {
    val chain = match.chainOf(upper, lower, foot) ?: return null
    val bones = skeleton.bones
    val valid = chain[0] in bones.indices &&
        chain[1] in bones[chain[0]].children &&
        chain[2] in bones[chain[1]].children
    return if (valid) chain else null
}

@Suppress("LongParameterList")
private fun sampleLegTrajectories(
    clip: AnimationClip,
    skeleton: Skeleton,
    parentOf: IntArray,
    topoOrder: IntArray,
    times: FloatArray,
    leftChain: List<Int>?,
    rightChain: List<Int>?,
): LegTrajectories {
    val frameCount = times.size
    val boneCount = skeleton.bones.size
    val pose = AnimationPose(skeleton)
    val gPos = FloatArray(boneCount * VEC_FLOATS)
    val gRot = FloatArray(boneCount * QUAT_FLOATS)
    val gScale = FloatArray(boneCount * VEC_FLOATS)
    val leftPos = FloatArray(frameCount * VEC_FLOATS)
    val rightPos = FloatArray(frameCount * VEC_FLOATS)

    for (f in 0 until frameCount) {
        pose.resetToBindPose()
        pose.sample(clip, times[f])
        evaluateSkeletonGlobals(skeleton, parentOf, topoOrder, pose, gPos, gRot, gScale)
        if (leftChain != null) copyVec3(gPos, leftChain[2], leftPos, f)
        if (rightChain != null) copyVec3(gPos, rightChain[2], rightPos, f)
    }
    return LegTrajectories(leftPos, rightPos)
}

private fun buildFootLockPlan(
    footPos: FloatArray,
    times: FloatArray,
    config: FootLockConfig,
): FootLockPlan {
    val frameCount = times.size
    val grounded = detectGroundedFrames(footPos, times, config)
    val windows = extractStanceWindows(footPos, grounded, config.minStanceFrames)
    val weights = FloatArray(frameCount)
    val targets = FloatArray(frameCount * VEC_FLOATS)

    for (wIdx in windows.indices) {
        val win = windows[wIdx]
        val prevEnd = if (wIdx > 0) windows[wIdx - 1].end else -1
        val nextStart = if (wIdx + 1 < windows.size) windows[wIdx + 1].start else frameCount
        applyWindowWithRamps(win, prevEnd, nextStart, frameCount, config.blendFrames, weights, targets)
    }
    return FootLockPlan(hasStances = windows.isNotEmpty(), weights = weights, targets = targets)
}

private fun detectGroundedFrames(
    footPos: FloatArray,
    times: FloatArray,
    config: FootLockConfig,
): BooleanArray {
    val frameCount = times.size
    val grounded = BooleanArray(frameCount)
    val heightCeiling = config.floorY + config.maxContactHeight
    for (f in 0 until frameCount) {
        val y = footPos[f * VEC_FLOATS + 1]
        if (y > heightCeiling) continue
        val lo = (f - 1).coerceAtLeast(0)
        val hi = (f + 1).coerceAtMost(frameCount - 1)
        val dt = (times[hi] - times[lo]).coerceAtLeast(MIN_DT)
        val dx = footPos[hi * VEC_FLOATS] - footPos[lo * VEC_FLOATS]
        val dz = footPos[hi * VEC_FLOATS + 2] - footPos[lo * VEC_FLOATS + 2]
        val speed = sqrt(dx * dx + dz * dz) / dt
        if (speed <= config.maxHorizontalSpeed) {
            grounded[f] = true
        }
    }
    return grounded
}

private fun extractStanceWindows(
    footPos: FloatArray,
    grounded: BooleanArray,
    minStanceFrames: Int,
): List<StanceWindow> {
    val windows = ArrayList<StanceWindow>()
    var f = 0
    val count = grounded.size
    while (f < count) {
        if (!grounded[f]) {
            f++
            continue
        }
        val start = f
        while (f < count && grounded[f]) f++
        val end = f - 1
        val len = end - start + 1
        if (len >= minStanceFrames) {
            var sx = 0f
            var sy = 0f
            var sz = 0f
            for (k in start..end) {
                sx += footPos[k * VEC_FLOATS]
                sy += footPos[k * VEC_FLOATS + 1]
                sz += footPos[k * VEC_FLOATS + 2]
            }
            val inv = 1f / len
            windows += StanceWindow(start, end, sx * inv, sy * inv, sz * inv)
        }
    }
    return windows
}

@Suppress("LongParameterList")
private fun applyWindowWithRamps(
    win: StanceWindow,
    prevEnd: Int,
    nextStart: Int,
    frameCount: Int,
    blendFrames: Int,
    weights: FloatArray,
    targets: FloatArray,
) {
    for (f in win.start..win.end) {
        weights[f] = 1f
        writeAnchor(targets, f, win.anchorX, win.anchorY, win.anchorZ)
    }
    if (blendFrames <= 0) return

    if (win.start > 0) {
        val availBefore = if (prevEnd < 0) win.start else (win.start - prevEnd - 1) / 2
        val rampIn = min(blendFrames, availBefore)
        for (k in 1..rampIn) {
            val f = win.start - k
            val u = 1f - k.toFloat() / (rampIn + 1f)
            weights[f] = u * u * (3f - 2f * u)
            writeAnchor(targets, f, win.anchorX, win.anchorY, win.anchorZ)
        }
    }
    if (win.end < frameCount - 1) {
        val availAfter = if (nextStart >= frameCount) frameCount - 1 - win.end else (nextStart - win.end - 1) / 2
        val rampOut = min(blendFrames, availAfter)
        for (k in 1..rampOut) {
            val f = win.end + k
            val u = 1f - k.toFloat() / (rampOut + 1f)
            weights[f] = u * u * (3f - 2f * u)
            writeAnchor(targets, f, win.anchorX, win.anchorY, win.anchorZ)
        }
    }
}

@Suppress("LongParameterList")
private fun bakePinnedLegChannels(
    clip: AnimationClip,
    skeleton: Skeleton,
    parentOf: IntArray,
    topoOrder: IntArray,
    times: FloatArray,
    config: FootLockConfig,
    leftHipBone: Int?,
    rightHipBone: Int?,
    activeLegs: List<ActiveLegState>,
    newName: String?,
): AnimationClip {
    val frameCount = times.size
    val boneCount = skeleton.bones.size
    val pose = AnimationPose(skeleton)
    val gPos = FloatArray(boneCount * VEC_FLOATS)
    val gRot = FloatArray(boneCount * QUAT_FLOATS)
    val gScale = FloatArray(boneCount * VEC_FLOATS)
    val targetPos = Vec3f()
    val poleVec = Vec3f()
    val footRot = Quat()

    for (f in 0 until frameCount) {
        pose.resetToBindPose()
        pose.sample(clip, times[f])
        evaluateSkeletonGlobals(skeleton, parentOf, topoOrder, pose, gPos, gRot, gScale)
        for (leg in activeLegs) {
            solveAndRecordLegFrame(
                pose, leg.chain, leg.plan, leg.solver, gPos, gRot, f, config, leftHipBone, rightHipBone,
                targetPos, poleVec, footRot, leg.buffers,
            )
        }
    }

    val replacedBones = HashSet<Int>(activeLegs.size * 3)
    for (leg in activeLegs) replacedBones.addAll(leg.chain)

    val outChannels = ArrayList<AnimationChannel>(clip.channels.size + replacedBones.size)
    for (ch in clip.channels) {
        if (ch.property == AnimationProperty.Rotation && ch.targetBone in replacedBones) continue
        outChannels += AnimationChannel(
            targetBone = ch.targetBone,
            property = ch.property,
            sampler = AnimationSampler(ch.sampler.times.copyOf(), ch.sampler.values.copyOf(), ch.sampler.componentsPerKeyframe),
        )
    }
    for (leg in activeLegs) {
        appendLegChannels(outChannels, leg.chain, leg.buffers, times)
    }
    return AnimationClip(name = newName, channels = outChannels)
}

@Suppress("LongParameterList")
private fun solveAndRecordLegFrame(
    pose: AnimationPose,
    chain: List<Int>,
    plan: FootLockPlan,
    solver: TwoBoneIkSolver,
    gPos: FloatArray,
    gRot: FloatArray,
    frameIdx: Int,
    config: FootLockConfig,
    leftHipBone: Int?,
    rightHipBone: Int?,
    targetPos: Vec3f,
    poleVec: Vec3f,
    footRot: Quat,
    outBuffers: Array<FloatArray>,
) {
    val w = plan.weights[frameIdx]
    if (w > 0f) {
        val tBase = frameIdx * VEC_FLOATS
        val footY = if (config.lockVerticalY) plan.targets[tBase + 1] else gPos[chain[2] * VEC_FLOATS + 1]
        targetPos.set(plan.targets[tBase], footY, plan.targets[tBase + 2])
        IkPoseWorkspace.readQuat(gRot, chain[2], footRot)
        val pole = computeKneePoleHint(gPos, chain[0], chain[1], chain[2], leftHipBone, rightHipBone, poleVec)
        solver.solve(
            pose = pose,
            targetPosition = targetPos,
            poleTarget = pole,
            targetRotation = footRot,
            weight = w,
            softLimit = config.softLimit,
        )
    }
    for (c in 0 until 3) {
        writeContinuousQuatSample(pose.rotation, chain[c] * QUAT_FLOATS, outBuffers[c], frameIdx)
    }
}

@Suppress("LongParameterList")
private fun computeKneePoleHint(
    gPos: FloatArray,
    hipBone: Int,
    kneeBone: Int,
    footBone: Int,
    leftHipBone: Int?,
    rightHipBone: Int?,
    outPole: Vec3f,
): Vec3f? {
    val hx = gPos[hipBone * VEC_FLOATS]
    val hy = gPos[hipBone * VEC_FLOATS + 1]
    val hz = gPos[hipBone * VEC_FLOATS + 2]
    val kx = gPos[kneeBone * VEC_FLOATS]
    val ky = gPos[kneeBone * VEC_FLOATS + 1]
    val kz = gPos[kneeBone * VEC_FLOATS + 2]
    val fx = gPos[footBone * VEC_FLOATS]
    val fy = gPos[footBone * VEC_FLOATS + 1]
    val fz = gPos[footBone * VEC_FLOATS + 2]

    // Keep the animated knee bend plane whenever the leg is already noticeably bent.
    val abx = fx - hx
    val aby = fy - hy
    val abz = fz - hz
    val lenSq = abx * abx + aby * aby + abz * abz
    val hasBend = if (lenSq > MIN_LINE_LEN_SQ) {
        val t = ((kx - hx) * abx + (ky - hy) * aby + (kz - hz) * abz) / lenSq
        val px = kx - (hx + abx * t)
        val py = ky - (hy + aby * t)
        val pz = kz - (hz + abz * t)
        px * px + py * py + pz * pz > KNEE_BEND_EPS_SQ
    } else {
        false
    }
    return when {
        hasBend -> outPole.set(kx, ky, kz)
        leftHipBone != null && rightHipBone != null -> {
            // (leftHip - rightHip) x +Y points anatomically forward for both +Z and -Z facing rigs.
            val lrx = gPos[leftHipBone * VEC_FLOATS] - gPos[rightHipBone * VEC_FLOATS]
            val lrz = gPos[leftHipBone * VEC_FLOATS + 2] - gPos[rightHipBone * VEC_FLOATS + 2]
            val fwdX = -lrz
            val fwdZ = lrx
            val fwdLen = sqrt(fwdX * fwdX + fwdZ * fwdZ)
            if (fwdLen > TIME_EPS) {
                outPole.set(kx + fwdX / fwdLen, ky, kz + fwdZ / fwdLen)
            } else {
                null
            }
        }
        else -> null
    }
}

private fun appendLegChannels(
    outChannels: MutableList<AnimationChannel>,
    chain: List<Int>?,
    buffers: Array<FloatArray>?,
    times: FloatArray,
) {
    if (chain == null || buffers == null) return
    for (c in 0 until 3) {
        outChannels += AnimationChannel(
            targetBone = chain[c],
            property = AnimationProperty.Rotation,
            sampler = AnimationSampler(times.copyOf(), buffers[c], QUAT_FLOATS),
        )
    }
}

private fun copyVec3(src: FloatArray, srcIdx: Int, dst: FloatArray, dstIdx: Int) {
    val s = srcIdx * VEC_FLOATS
    val d = dstIdx * VEC_FLOATS
    dst[d] = src[s]
    dst[d + 1] = src[s + 1]
    dst[d + 2] = src[s + 2]
}

private fun writeAnchor(dst: FloatArray, frameIdx: Int, x: Float, y: Float, z: Float) {
    val d = frameIdx * VEC_FLOATS
    dst[d] = x
    dst[d + 1] = y
    dst[d + 2] = z
}

private const val DEFAULT_MAX_CONTACT_HEIGHT = 0.08f
private const val DEFAULT_MAX_HORIZONTAL_SPEED = 0.35f
private const val DEFAULT_MIN_STANCE_FRAMES = 3
private const val DEFAULT_BLEND_FRAMES = 3
private const val DEFAULT_FOOT_LOCK_SAMPLE_RATE_HZ = 30f
private const val MIN_SOFT_LIMIT = 0.5f
private const val TIME_EPS = 1e-6f
private const val MIN_DT = 1e-5f
private const val MIN_LINE_LEN_SQ = 1e-8f
private const val KNEE_BEND_EPS_SQ = 1e-6f
private const val VEC_FLOATS = 3
private const val QUAT_FLOATS = 4
