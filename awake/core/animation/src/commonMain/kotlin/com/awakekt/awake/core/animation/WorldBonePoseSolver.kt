/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.ceil

/**
 * Solves model-space (world-space relative to the character root) rotation deltas top-down along a
 * [Skeleton] hierarchy starting from a fixed reference pose.
 *
 * Applying local-space bone offsets cumulatively down a kinematic chain causes ancestor rotations
 * (such as pelvis pitch during a leap or torso lean during a turn) to alter every descendant's
 * world orientation, often canceling or inverting lower-limb and foot angles.
 * [WorldBonePoseSolver] avoids that coupling by converting each bone's desired world-space delta
 * from the reference pose directly into the parent-local rotation needed under the parent's
 * already-solved world rotation.
 *
 * Passing `null` from a delta callback lets a bone passively follow its parent (preserving its
 * reference local rotation), whereas returning [Quat.IDENTITY] actively pins the bone to its
 * exact reference world orientation regardless of ancestor rotation.
 *
 * @property skeleton Target skeleton hierarchy defining bone indices, parents, and bind poses.
 * @param referencePose Neutral reference pose (defaults to [skeleton]'s bind pose) from which
 *   model-space rotation deltas are measured.
 */
class WorldBonePoseSolver(
    val skeleton: Skeleton,
    referencePose: AnimationPose = AnimationPose(skeleton),
) {
    private val boneCount: Int = skeleton.bones.size
    private val parentOf: IntArray = buildParentIndices(skeleton)
    private val topoOrder: IntArray = buildTopologicalOrder(skeleton, parentOf)

    private val refLocalPos = FloatArray(boneCount * VEC_FLOATS)
    private val refLocalRot = FloatArray(boneCount * QUAT_FLOATS)
    private val refLocalScale = FloatArray(boneCount * VEC_FLOATS)
    private val refWorldPos = FloatArray(boneCount * VEC_FLOATS)
    private val refWorldRot = FloatArray(boneCount * QUAT_FLOATS)
    private val refWorldScale = FloatArray(boneCount * VEC_FLOATS)

    private val curWorldRot = FloatArray(boneCount * QUAT_FLOATS)
    private val curWorldScale = FloatArray(boneCount * VEC_FLOATS)

    private val scratchPos = Vec3f()
    private val scratchScale = Vec3f()
    private val scratchParentPos = Vec3f()
    private val scratchParentScale = Vec3f()
    private val scratchX = Vec3f()
    private val scratchY = Vec3f()
    private val scratchZ = Vec3f()
    private val scratchLocalRot = Quat()
    private val scratchParentRot = Quat()
    private val scratchParentRotInv = Quat()
    private val scratchRefWorldRot = Quat()
    private val scratchDelta = Quat()
    private val scratchTargetWorldRot = Quat()

    init {
        require(referencePose.rotation.size == boneCount * QUAT_FLOATS) {
            "referencePose skeleton size (${referencePose.rotation.size / QUAT_FLOATS}) " +
                "must match skeleton bone count ($boneCount)."
        }
        snapshotReferencePose(referencePose)
    }

    /**
     * Copies bone [boneIndex]'s model-space position in the reference pose into [out].
     *
     * @param boneIndex Skeleton bone index in `0 until skeleton.bones.size`.
     * @param out Destination vector populated with the reference world position.
     * @return [out].
     */
    fun referenceWorldPosition(boneIndex: Int, out: Vec3f = Vec3f()): Vec3f {
        require(boneIndex in 0 until boneCount) {
            "boneIndex ($boneIndex) must be in 0 until $boneCount."
        }
        IkPoseWorkspace.readVec(refWorldPos, boneIndex, out)
        return out
    }

    /**
     * Copies bone [boneIndex]'s model-space rotation in the reference pose into [out].
     *
     * @param boneIndex Skeleton bone index in `0 until skeleton.bones.size`.
     * @param out Destination quaternion populated with the reference world rotation.
     * @return [out].
     */
    fun referenceWorldRotation(boneIndex: Int, out: Quat = Quat()): Quat {
        require(boneIndex in 0 until boneCount) {
            "boneIndex ($boneIndex) must be in 0 until $boneCount."
        }
        IkPoseWorkspace.readQuat(refWorldRot, boneIndex, out)
        return out
    }

    /**
     * Writes a solved pose into [pose] by applying per-bone model-space rotation deltas on top of
     * the reference pose in topological parent-before-child order, allocating nothing per call.
     *
     * For each bone `i`:
     * - When [worldDelta] returns a non-null quaternion `delta`, bone `i` achieves model-space
     *   orientation `normalize(refWorldRot[i] * delta)` (reference orientation first, then
     *   `delta`), solving `localRot = targetWorldRot * currentParentWorldRot.conjugate()`.
     * - When [worldDelta] returns `null`, bone `i` retains its reference local rotation and rides
     *   along with its parent's solved orientation.
     *
     * @param pose Destination [AnimationPose] whose local TRS buffers are overwritten.
     * @param rootBoneIndex Optional bone index receiving [rootWorldOffset] (default `-1`, none).
     * @param rootWorldOffset Optional model-space translation offset applied to [rootBoneIndex].
     * @param worldDelta Callback returning the desired model-space rotation delta for each bone,
     *   or `null` to keep the bone's reference local rotation.
     */
    fun applyWorldRotationDeltas(
        pose: AnimationPose,
        rootBoneIndex: Int = NO_BONE,
        rootWorldOffset: Vec3f? = null,
        worldDelta: (boneIndex: Int) -> Quat?,
    ) {
        require(pose.rotation.size == boneCount * QUAT_FLOATS) {
            "pose skeleton size (${pose.rotation.size / QUAT_FLOATS}) " +
                "must match skeleton bone count ($boneCount)."
        }
        for (idx in topoOrder.indices) {
            val boneIdx = topoOrder[idx]
            val parent = parentOf[boneIdx]
            updateCurrentWorldScale(boneIdx, parent)
            solveBoneRotation(boneIdx, parent, worldDelta(boneIdx))
            solveBoneTranslation(boneIdx, parent, rootBoneIndex, rootWorldOffset)
            IkPoseWorkspace.writeVec(pose.translation, boneIdx, scratchPos)
            IkPoseWorkspace.writeQuat(pose.rotation, boneIdx, scratchLocalRot)
            IkPoseWorkspace.writeVec(pose.scale, boneIdx, scratchScale)
        }
    }

    /**
     * Bakes a time-varying model-space rotation delta procedural motion into a standalone
     * [AnimationClip] with hemisphere-continuous quaternion keyframes.
     *
     * When [looping] is `true`, the final keyframe at [durationSeconds] evaluates `normalizedTime =
     * 0f` so cyclic playback closes without a seam.
     *
     * @param name Optional name assigned to the baked [AnimationClip].
     * @param durationSeconds Clip length in seconds (`> 0`).
     * @param sampleRateHz Keyframe sampling rate in Hz (`> 0`, defaults to `30f`).
     * @param looping When `true`, matches the final keyframe to normalized time `0f`.
     * @param rootBoneIndex Optional bone index receiving [rootWorldOffset] (default `-1`, none).
     * @param rootWorldOffset Optional per-sample model-space translation offset for [rootBoneIndex].
     * @param worldDelta Callback returning the desired model-space rotation delta for `(boneIndex,
     *   normalizedTime)`, or `null` to keep the bone's reference local rotation.
     * @return Baked [AnimationClip] containing translation and rotation channels for the skeleton.
     */
    fun bakeWorldDeltaClip(
        name: String?,
        durationSeconds: Float,
        sampleRateHz: Float = DEFAULT_BAKE_SAMPLE_RATE_HZ,
        looping: Boolean = false,
        rootBoneIndex: Int = NO_BONE,
        rootWorldOffset: ((normalizedTime: Float) -> Vec3f)? = null,
        worldDelta: (boneIndex: Int, normalizedTime: Float) -> Quat?,
    ): AnimationClip {
        require(durationSeconds.isFinite() && durationSeconds > 0f) {
            "durationSeconds must be finite and > 0, got $durationSeconds."
        }
        require(sampleRateHz.isFinite() && sampleRateHz > 0f) {
            "sampleRateHz must be finite and > 0, got $sampleRateHz."
        }
        if (boneCount == 0) return AnimationClip(name = name, channels = emptyList())

        val steps = ceil((durationSeconds * sampleRateHz).toDouble()).toInt().coerceAtLeast(1)
        val frameCount = steps + 1
        val times = FloatArray(frameCount) { f ->
            if (f == steps) durationSeconds else (f.toFloat() / steps) * durationSeconds
        }
        val transBuffers = Array(boneCount) { FloatArray(frameCount * VEC_FLOATS) }
        val rotBuffers = Array(boneCount) { FloatArray(frameCount * QUAT_FLOATS) }
        val workPose = AnimationPose(skeleton)

        for (f in 0 until frameCount) {
            val u = if (looping && f == steps) 0f else f.toFloat() / steps
            val offset = rootWorldOffset?.invoke(u)
            applyWorldRotationDeltas(workPose, rootBoneIndex, offset) { boneIdx ->
                worldDelta(boneIdx, u)
            }
            recordFrameBuffers(workPose, f, transBuffers, rotBuffers)
        }

        val channels = ArrayList<AnimationChannel>(boneCount * 2)
        for (b in 0 until boneCount) {
            channels += AnimationChannel(
                targetBone = b,
                property = AnimationProperty.Translation,
                sampler = AnimationSampler(times.copyOf(), transBuffers[b], VEC_FLOATS),
            )
            channels += AnimationChannel(
                targetBone = b,
                property = AnimationProperty.Rotation,
                sampler = AnimationSampler(times.copyOf(), rotBuffers[b], QUAT_FLOATS),
            )
        }
        return AnimationClip(name = name, channels = channels)
    }

    private fun snapshotReferencePose(referencePose: AnimationPose) {
        for (idx in topoOrder.indices) {
            val boneIdx = topoOrder[idx]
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
                IkPoseWorkspace.readVec(referencePose.translation, boneIdx, scratchPos)
                IkPoseWorkspace.readQuat(referencePose.rotation, boneIdx, scratchLocalRot)
                IkPoseWorkspace.normalizeQuatInPlace(scratchLocalRot)
                IkPoseWorkspace.readVec(referencePose.scale, boneIdx, scratchScale)
            }
            IkPoseWorkspace.writeVec(refLocalPos, boneIdx, scratchPos)
            IkPoseWorkspace.writeQuat(refLocalRot, boneIdx, scratchLocalRot)
            IkPoseWorkspace.writeVec(refLocalScale, boneIdx, scratchScale)
            composeReferenceGlobal(boneIdx, parentOf[boneIdx])
        }
    }

    private fun composeReferenceGlobal(boneIdx: Int, parent: Int) {
        if (parent == NO_BONE) {
            IkPoseWorkspace.writeVec(refWorldPos, boneIdx, scratchPos)
            IkPoseWorkspace.writeQuat(refWorldRot, boneIdx, scratchLocalRot)
            IkPoseWorkspace.writeVec(refWorldScale, boneIdx, scratchScale)
            return
        }
        IkPoseWorkspace.readVec(refWorldPos, parent, scratchParentPos)
        IkPoseWorkspace.readQuat(refWorldRot, parent, scratchParentRot)
        IkPoseWorkspace.readVec(refWorldScale, parent, scratchParentScale)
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
        SplineIkMath.multiplyQuatInto(scratchLocalRot, scratchParentRot, scratchTargetWorldRot)
        IkPoseWorkspace.normalizeQuatInPlace(scratchTargetWorldRot)
        scratchScale.set(
            scratchParentScale.x * scratchScale.x,
            scratchParentScale.y * scratchScale.y,
            scratchParentScale.z * scratchScale.z,
        )
        IkPoseWorkspace.writeVec(refWorldPos, boneIdx, scratchPos)
        IkPoseWorkspace.writeQuat(refWorldRot, boneIdx, scratchTargetWorldRot)
        IkPoseWorkspace.writeVec(refWorldScale, boneIdx, scratchScale)
    }

    private fun updateCurrentWorldScale(boneIdx: Int, parent: Int) {
        IkPoseWorkspace.readVec(refLocalScale, boneIdx, scratchScale)
        if (parent == NO_BONE) {
            IkPoseWorkspace.writeVec(curWorldScale, boneIdx, scratchScale)
        } else {
            IkPoseWorkspace.readVec(curWorldScale, parent, scratchParentScale)
            scratchX.set(
                scratchParentScale.x * scratchScale.x,
                scratchParentScale.y * scratchScale.y,
                scratchParentScale.z * scratchScale.z,
            )
            IkPoseWorkspace.writeVec(curWorldScale, boneIdx, scratchX)
        }
    }

    private fun solveBoneRotation(boneIdx: Int, parent: Int, delta: Quat?) {
        if (delta != null) {
            scratchDelta.set(delta)
            IkPoseWorkspace.normalizeQuatInPlace(scratchDelta)
            IkPoseWorkspace.readQuat(refWorldRot, boneIdx, scratchRefWorldRot)
            SplineIkMath.multiplyQuatInto(scratchRefWorldRot, scratchDelta, scratchTargetWorldRot)
            IkPoseWorkspace.normalizeQuatInPlace(scratchTargetWorldRot)
            IkPoseWorkspace.writeQuat(curWorldRot, boneIdx, scratchTargetWorldRot)
            if (parent == NO_BONE) {
                scratchLocalRot.set(scratchTargetWorldRot)
            } else {
                IkPoseWorkspace.readQuat(curWorldRot, parent, scratchParentRot)
                IkPoseWorkspace.setConjugate(scratchParentRot, scratchParentRotInv)
                SplineIkMath.multiplyQuatInto(scratchTargetWorldRot, scratchParentRotInv, scratchLocalRot)
                IkPoseWorkspace.normalizeQuatInPlace(scratchLocalRot)
            }
        } else {
            IkPoseWorkspace.readQuat(refLocalRot, boneIdx, scratchLocalRot)
            if (parent == NO_BONE) {
                IkPoseWorkspace.writeQuat(curWorldRot, boneIdx, scratchLocalRot)
            } else {
                IkPoseWorkspace.readQuat(curWorldRot, parent, scratchParentRot)
                SplineIkMath.multiplyQuatInto(scratchLocalRot, scratchParentRot, scratchTargetWorldRot)
                IkPoseWorkspace.normalizeQuatInPlace(scratchTargetWorldRot)
                IkPoseWorkspace.writeQuat(curWorldRot, boneIdx, scratchTargetWorldRot)
            }
        }
    }

    private fun solveBoneTranslation(
        boneIdx: Int,
        parent: Int,
        rootBoneIndex: Int,
        rootWorldOffset: Vec3f?,
    ) {
        IkPoseWorkspace.readVec(refLocalPos, boneIdx, scratchPos)
        if (boneIdx != rootBoneIndex || rootWorldOffset == null) return
        if (parent == NO_BONE) {
            scratchPos.set(
                scratchPos.x + rootWorldOffset.x,
                scratchPos.y + rootWorldOffset.y,
                scratchPos.z + rootWorldOffset.z,
            )
            return
        }
        IkPoseWorkspace.readQuat(curWorldRot, parent, scratchParentRot)
        IkPoseWorkspace.setConjugate(scratchParentRot, scratchParentRotInv)
        SplineIkMath.rotateInto(scratchParentRotInv, rootWorldOffset, scratchY)
        IkPoseWorkspace.readVec(curWorldScale, parent, scratchParentScale)
        scratchPos.set(
            scratchPos.x + SplineIkMath.safeDivide(scratchY.x, scratchParentScale.x),
            scratchPos.y + SplineIkMath.safeDivide(scratchY.y, scratchParentScale.y),
            scratchPos.z + SplineIkMath.safeDivide(scratchY.z, scratchParentScale.z),
        )
    }

    private fun recordFrameBuffers(
        pose: AnimationPose,
        frameIndex: Int,
        transBuffers: Array<FloatArray>,
        rotBuffers: Array<FloatArray>,
    ) {
        val tDst = frameIndex * VEC_FLOATS
        for (b in 0 until boneCount) {
            val tSrc = b * VEC_FLOATS
            val tb = transBuffers[b]
            tb[tDst] = pose.translation[tSrc]
            tb[tDst + 1] = pose.translation[tSrc + 1]
            tb[tDst + 2] = pose.translation[tSrc + 2]
            writeContinuousQuatSample(pose.rotation, b * QUAT_FLOATS, rotBuffers[b], frameIndex)
        }
    }
}

private const val NO_BONE = -1
private const val VEC_FLOATS = 3
private const val QUAT_FLOATS = 4
private const val DEFAULT_BAKE_SAMPLE_RATE_HZ = 30f
