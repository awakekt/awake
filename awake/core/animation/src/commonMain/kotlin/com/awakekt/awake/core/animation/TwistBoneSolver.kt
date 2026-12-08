/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Zero-allocation swing-twist decomposition of [rotation] about [twistAxis] into [outSwing] and
 * [outTwist] satisfying `rotation ≈ outSwing * outTwist` under Awake's [Quat.times] convention.
 *
 * [outTwist] encodes pure axial roll around [twistAxis] (shortest arc, non-negative `w`), while
 * [outSwing] encodes the perpendicular swing component whose imaginary axis has zero projection
 * onto [twistAxis]. Safely handles the 180-degree pure-swing singularity (`w ≈ 0` and zero axial
 * projection) by assigning identity to [outTwist] and the normalized [rotation] to [outSwing].
 *
 * Safe when [outSwing] or [outTwist] aliases [rotation]. Allocates zero bytes.
 *
 * @param rotation Input orientation quaternion (normalized internally).
 * @param twistAxis Axial roll axis (normalized internally).
 * @param outSwing Destination quaternion receiving the swing component.
 * @param outTwist Destination quaternion receiving the axial twist component.
 */
fun swingTwistDecompose(
    rotation: Quat,
    twistAxis: Vec3f,
    outSwing: Quat,
    outTwist: Quat,
) {
    // Snapshot all inputs before writing outputs so caller aliasing is always safe.
    var rx = rotation.x
    var ry = rotation.y
    var rz = rotation.z
    var rw = rotation.w
    val qLen = sqrt(rx * rx + ry * ry + rz * rz + rw * rw)
    if (qLen <= TWIST_EPSILON) {
        IkPoseWorkspace.setQuat(outSwing, 0f, 0f, 0f, 1f)
        IkPoseWorkspace.setQuat(outTwist, 0f, 0f, 0f, 1f)
        return
    }
    val invQLen = 1f / qLen
    rx *= invQLen
    ry *= invQLen
    rz *= invQLen
    rw *= invQLen

    val axisLen = sqrt(twistAxis.x * twistAxis.x + twistAxis.y * twistAxis.y + twistAxis.z * twistAxis.z)
    if (axisLen <= TWIST_EPSILON) {
        IkPoseWorkspace.setQuat(outSwing, rx, ry, rz, rw)
        IkPoseWorkspace.setQuat(outTwist, 0f, 0f, 0f, 1f)
        return
    }
    val ax = twistAxis.x / axisLen
    val ay = twistAxis.y / axisLen
    val az = twistAxis.z / axisLen
    val proj = rx * ax + ry * ay + rz * az
    val tx = ax * proj
    val ty = ay * proj
    val tz = az * proj
    val twistLenSq = tx * tx + ty * ty + tz * tz + rw * rw
    if (twistLenSq <= SINGULARITY_EPSILON_SQ) {
        // 180-degree pure swing perpendicular to twistAxis: twist is identity, swing carries the full turn.
        IkPoseWorkspace.setQuat(outTwist, 0f, 0f, 0f, 1f)
        IkPoseWorkspace.setQuat(outSwing, rx, ry, rz, rw)
    } else {
        val invTwistLen = 1f / sqrt(twistLenSq)
        val sign = if (rw < 0f) -1f else 1f
        val qtx = tx * invTwistLen * sign
        val qty = ty * invTwistLen * sign
        val qtz = tz * invTwistLen * sign
        val qtw = rw * invTwistLen * sign
        IkPoseWorkspace.setQuat(outTwist, qtx, qty, qtz, qtw)

        // Awake Quat.times: outSwing * outTwist == rotation  ==>  outSwing = rotation * outTwist^-1.
        // Using b = (-qtx, -qty, -qtz, qtw) and a = (rx, ry, rz, rw) in Awake's swapped Hamilton product:
        val sx = qtw * rx - qtx * rw - qty * rz + qtz * ry
        val sy = qtw * ry + qtx * rz - qty * rw - qtz * rx
        val sz = qtw * rz - qtx * ry + qty * rx - qtz * rw
        val sw = qtw * rw + qtx * rx + qty * ry + qtz * rz
        IkPoseWorkspace.setQuat(outSwing, sx, sy, sz, sw)
        IkPoseWorkspace.normalizeQuatInPlace(outSwing)
    }
}

/**
 * Configuration binding one driving bone to a helper twist bone solved by [TwistBoneSolver].
 *
 * Positive [weight] (for example `0.5f`) propagates a fraction of [sourceBoneIndex]'s axial roll
 * onto [twistBoneIndex] (ideal for forearm twist driven by the wrist); negative [weight] (for
 * example `-0.5f`) counter-rotates a child upper-arm or thigh twist bone to prevent candy-wrapper
 * mesh collapse at shoulders and hips.
 *
 * @property sourceBoneIndex Zero-based index of the bone whose local rotation supplies axial twist.
 * @property twistBoneIndex Zero-based index of the helper twist bone updated by [TwistBoneSolver.apply].
 * @property twistAxis Local bone axis along which axial roll is extracted and distributed.
 * @property weight Fraction of the extracted twist angle applied to [twistBoneIndex] (defaults to `0.5f`).
 */
data class TwistBoneConfig(
    val sourceBoneIndex: Int,
    val twistBoneIndex: Int,
    val twistAxis: Vec3f,
    val weight: Float = DEFAULT_TWIST_WEIGHT,
) {
    init {
        require(sourceBoneIndex >= 0) { "sourceBoneIndex must be >= 0, got $sourceBoneIndex." }
        require(twistBoneIndex >= 0) { "twistBoneIndex must be >= 0, got $twistBoneIndex." }
        require(twistAxis.length3() > TWIST_EPSILON) { "twistAxis must be non-zero, got $twistAxis." }
        require(weight.isFinite()) { "weight must be finite, got $weight." }
    }
}

/**
 * Zero-allocation procedural twist-bone solver distributing axial roll from source limb joints onto
 * helper forearm, upper-arm, or thigh twist bones to eliminate candy-wrapper skinning collapse.
 *
 * Prepacks all [configs] into primitive arrays and preallocates scratch quaternions at construction
 * so calling [apply] every frame allocates **0 bytes**.
 *
 * @property configs Ordered list of twist-bone distribution bindings evaluated during [apply].
 */
class TwistBoneSolver(
    val configs: List<TwistBoneConfig>,
) {
    private val count = configs.size
    private val sourceBones = IntArray(count)
    private val twistBones = IntArray(count)
    private val unitAxes = FloatArray(count * VEC_FLOATS)
    private val weights = FloatArray(count)

    // Preallocated scratch objects so apply(pose) allocates zero bytes per frame.
    private val scratchSource = Quat()
    private val scratchSwing = Quat()
    private val scratchTwist = Quat()
    private val scratchAxis = Vec3f()
    private val scratchScaled = Quat()
    private val scratchBase = Quat()
    private val scratchOut = Quat()

    init {
        for (i in 0 until count) {
            val cfg = configs[i]
            sourceBones[i] = cfg.sourceBoneIndex
            twistBones[i] = cfg.twistBoneIndex
            weights[i] = cfg.weight
            val len = cfg.twistAxis.length3()
            val base = i * VEC_FLOATS
            unitAxes[base] = cfg.twistAxis.x / len
            unitAxes[base + 1] = cfg.twistAxis.y / len
            unitAxes[base + 2] = cfg.twistAxis.z / len
        }
    }

    /**
     * Evaluates every configured twist binding on [pose] in place, applying the weighted axial roll
     * of each source bone onto its target twist bone with zero heap allocation.
     *
     * @param pose Working [AnimationPose] updated in place after clip sampling / IK.
     */
    fun apply(pose: AnimationPose) {
        val rotBuffer = pose.rotation
        val boneCount = rotBuffer.size / QUAT_FLOATS
        for (i in 0 until count) {
            val srcBone = sourceBones[i]
            val dstBone = twistBones[i]
            if (srcBone >= boneCount || dstBone >= boneCount) continue

            val axisBase = i * VEC_FLOATS
            val ax = unitAxes[axisBase]
            val ay = unitAxes[axisBase + 1]
            val az = unitAxes[axisBase + 2]
            scratchAxis.set(ax, ay, az)

            IkPoseWorkspace.readQuat(rotBuffer, srcBone, scratchSource)
            swingTwistDecompose(scratchSource, scratchAxis, scratchSwing, scratchTwist)

            val sinHalf = scratchTwist.x * ax + scratchTwist.y * ay + scratchTwist.z * az
            val twistAngle = 2f * atan2(sinHalf, scratchTwist.w)
            val scaledHalf = twistAngle * weights[i] * HALF_ANGLE
            val s = sin(scaledHalf)
            IkPoseWorkspace.setQuat(scratchScaled, ax * s, ay * s, az * s, cos(scaledHalf))

            IkPoseWorkspace.readQuat(rotBuffer, dstBone, scratchBase)
            SplineIkMath.multiplyQuatInto(scratchScaled, scratchBase, scratchOut)
            IkPoseWorkspace.normalizeQuatInPlace(scratchOut)
            IkPoseWorkspace.writeQuat(rotBuffer, dstBone, scratchOut)
        }
    }
}

private const val DEFAULT_TWIST_WEIGHT = 0.5f
private const val HALF_ANGLE = 0.5f
private const val VEC_FLOATS = 3
private const val QUAT_FLOATS = 4
private const val TWIST_EPSILON = 1e-6f
private const val SINGULARITY_EPSILON_SQ = 1e-12f
