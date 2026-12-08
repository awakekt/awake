/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Shared zero-allocation forward-kinematics workspace and quaternion utilities used by
 * [TwoBoneIkSolver], [FabrikIkSolver], and [CcdIkSolver].
 */
@Suppress("TooManyFunctions")
internal class IkPoseWorkspace(
    val skeleton: Skeleton,
    val chainIndices: IntArray,
) {
    val boneCount: Int = skeleton.bones.size
    val chainSize: Int = chainIndices.size
    val boneParent: IntArray = IntArray(boneCount) { NO_PARENT }

    // Model-space global pose arrays indexed by skeleton bone index.
    val globalPos: FloatArray = FloatArray(boneCount * VEC_FLOATS)
    val globalRot: FloatArray = FloatArray(boneCount * QUAT_FLOATS)
    val globalScale: FloatArray = FloatArray(boneCount * VEC_FLOATS)

    // Precomputed topological order containing only chainIndices and their unique ancestors.
    private val evalOrder: IntArray

    /** Number of bones evaluated per [evaluatePose] call (chain + unique ancestors only). */
    val evaluatedBoneCount: Int get() = evalOrder.size

    // Pre-solve local rotations of chain bones (for blending with weight < 1).
    val initialLocalRot: FloatArray = FloatArray(chainSize * QUAT_FLOATS)

    // Working local rotations of chain bones during iterative solves.
    val workingLocalRot: FloatArray = FloatArray(chainSize * QUAT_FLOATS)

    // Bind-pose local rotations of chain bones (for joint constraint clamping).
    val bindLocalRot: FloatArray = FloatArray(chainSize * QUAT_FLOATS)

    // Scratch instances reused across calls to guarantee zero per-frame allocation.
    private val scratchPos = Vec3f()
    private val scratchScale = Vec3f()
    private val scratchParentPos = Vec3f()
    private val scratchParentScale = Vec3f()
    private val scratchX = Vec3f()
    private val scratchY = Vec3f()
    private val scratchZ = Vec3f()
    private val scratchRot = Quat()
    private val scratchParentRot = Quat()
    private val scratchLocalRot = Quat()
    private val scratchInvRot = Quat()
    private val scratchDelta = Quat()
    private val scratchInitRot = Quat()
    private val scratchBlended = Quat()

    init {
        for (parent in 0 until boneCount) {
            val children = skeleton.bones[parent].children
            for (c in children.indices) {
                val child = children[c]
                if (child in 0 until boneCount) boneParent[child] = parent
            }
        }
        for (i in 0 until chainSize) {
            val bone = skeleton.bones[chainIndices[i]]
            val mat = bone.matrix
            if (mat != null) {
                SplineIkMath.decomposeBakedMatrix(mat, scratchPos, scratchRot, scratchScale, scratchX, scratchY, scratchZ)
                writeQuat(bindLocalRot, i, scratchRot)
            } else {
                writeQuat(bindLocalRot, i, bone.rotation)
            }
        }
        evalOrder = buildEvalOrder()
    }

    /** Evaluates model-space global TRS for chain bones and their ancestors only, and snapshots chain rotations. */
    fun evaluatePose(pose: AnimationPose) {
        for (i in evalOrder.indices) {
            computeGlobal(evalOrder[i], pose)
        }
        for (i in 0 until chainSize) {
            val bone = chainIndices[i]
            val qBase = bone * QUAT_FLOATS
            val dst = i * QUAT_FLOATS
            for (k in 0 until QUAT_FLOATS) {
                val value = pose.rotation[qBase + k]
                initialLocalRot[dst + k] = value
                workingLocalRot[dst + k] = value
            }
        }
    }

    /** Re-evaluates global transforms along [chainIndices] starting at [fromChainIndex] using [workingLocalRot]. */
    fun propagateChainGlobals(pose: AnimationPose, fromChainIndex: Int) {
        for (i in fromChainIndex until chainSize) {
            val boneIndex = chainIndices[i]
            val parent = boneParent[boneIndex]
            readPoseLocalPositionAndScale(pose, boneIndex, scratchPos, scratchScale)
            readQuat(workingLocalRot, i, scratchLocalRot)
            if (parent == NO_PARENT) {
                writeVec(globalPos, boneIndex, scratchPos)
                writeQuat(globalRot, boneIndex, scratchLocalRot)
                writeVec(globalScale, boneIndex, scratchScale)
            } else {
                readVec(globalPos, parent, scratchParentPos)
                readQuat(globalRot, parent, scratchParentRot)
                readVec(globalScale, parent, scratchParentScale)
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
                SplineIkMath.multiplyQuatInto(scratchLocalRot, scratchParentRot, scratchRot)
                scratchScale.set(
                    scratchParentScale.x * scratchScale.x,
                    scratchParentScale.y * scratchScale.y,
                    scratchParentScale.z * scratchScale.z,
                )
                writeVec(globalPos, boneIndex, scratchPos)
                writeQuat(globalRot, boneIndex, scratchRot)
                writeVec(globalScale, boneIndex, scratchScale)
            }
        }
    }

    /** Writes [workingLocalRot] blended with [initialLocalRot] by [weight] into [pose]. */
    fun commitWorkingRotations(pose: AnimationPose, count: Int, weight: Float) {
        for (i in 0 until count) {
            val boneIndex = chainIndices[i]
            val qBase = boneIndex * QUAT_FLOATS
            readQuat(workingLocalRot, i, scratchLocalRot)
            if (weight >= 1f) {
                pose.rotation[qBase] = scratchLocalRot.x
                pose.rotation[qBase + 1] = scratchLocalRot.y
                pose.rotation[qBase + 2] = scratchLocalRot.z
                pose.rotation[qBase + 3] = scratchLocalRot.w
            } else {
                readQuat(initialLocalRot, i, scratchInitRot)
                slerpInto(scratchInitRot, scratchLocalRot, weight, scratchBlended)
                pose.rotation[qBase] = scratchBlended.x
                pose.rotation[qBase + 1] = scratchBlended.y
                pose.rotation[qBase + 2] = scratchBlended.z
                pose.rotation[qBase + 3] = scratchBlended.w
            }
        }
    }

    /** Converts desired model-space rotation [targetGlobalRot] of chain bone [chainIdx] into parent-local [outLocalRot]. */
    fun toLocalRotation(chainIdx: Int, targetGlobalRot: Quat, outLocalRot: Quat) {
        val parent = boneParent[chainIndices[chainIdx]]
        if (parent == NO_PARENT) {
            outLocalRot.set(targetGlobalRot)
        } else {
            readQuat(globalRot, parent, scratchParentRot)
            setConjugate(scratchParentRot, scratchInvRot)
            SplineIkMath.multiplyQuatInto(targetGlobalRot, scratchInvRot, outLocalRot)
        }
        normalizeQuatInPlace(outLocalRot)
    }

    /** Applies [constraint] to parent-local [localRot] relative to chain bone [chainIdx]'s bind orientation. */
    fun clampLocalConstraint(chainIdx: Int, constraint: IkJointConstraint, localRot: Quat) {
        when (constraint) {
            IkJointConstraint.None -> Unit
            is IkJointConstraint.Cone -> clampCone(chainIdx, constraint.maxAngleRadians, localRot)
            is IkJointConstraint.Hinge -> clampHinge(chainIdx, constraint, localRot)
        }
    }

    /** Copies model-space position of chain bone [chainIdx] into [out]. */
    fun readChainWorldPos(chainIdx: Int, out: Vec3f): Vec3f {
        readVec(globalPos, chainIndices[chainIdx], out)
        return out
    }

    /** Copies model-space rotation of chain bone [chainIdx] into [out]. */
    fun readChainWorldRot(chainIdx: Int, out: Quat): Quat {
        readQuat(globalRot, chainIndices[chainIdx], out)
        return out
    }

    private fun clampCone(chainIdx: Int, maxAngle: Float, localRot: Quat) {
        readQuat(bindLocalRot, chainIdx, scratchParentRot)
        setConjugate(scratchParentRot, scratchInvRot)
        // deltaBone = bindLocalRot^-1 o localRot
        SplineIkMath.multiplyQuatInto(localRot, scratchInvRot, scratchDelta)
        canonicalizePositiveW(scratchDelta)
        val sinHalf = sqrt(
            scratchDelta.x * scratchDelta.x +
                scratchDelta.y * scratchDelta.y +
                scratchDelta.z * scratchDelta.z,
        )
        val angle = 2f * atan2(sinHalf, scratchDelta.w)
        if (angle > maxAngle && sinHalf > SplineIkMath.EPSILON) {
            val half = maxAngle * 0.5f
            val factor = sin(half) / sinHalf
            setQuat(
                scratchDelta,
                scratchDelta.x * factor,
                scratchDelta.y * factor,
                scratchDelta.z * factor,
                cos(half),
            )
            SplineIkMath.multiplyQuatInto(scratchDelta, scratchParentRot, localRot)
            normalizeQuatInPlace(localRot)
        }
    }

    private fun clampHinge(chainIdx: Int, hinge: IkJointConstraint.Hinge, localRot: Quat) {
        readQuat(bindLocalRot, chainIdx, scratchParentRot)
        setConjugate(scratchParentRot, scratchInvRot)
        SplineIkMath.multiplyQuatInto(localRot, scratchInvRot, scratchDelta)
        canonicalizePositiveW(scratchDelta)
        // Swing-twist decomposition: project quaternion vector part onto hinge unit axis.
        val proj = scratchDelta.x * hinge.unitAxisX +
            scratchDelta.y * hinge.unitAxisY +
            scratchDelta.z * hinge.unitAxisZ
        var angle = 2f * atan2(proj, scratchDelta.w)
        if (angle > PI.toFloat()) angle -= TWO_PI
        if (angle < -PI.toFloat()) angle += TWO_PI
        val clamped = angle.coerceIn(hinge.minAngleRadians, hinge.maxAngleRadians)
        val half = clamped * 0.5f
        val s = sin(half)
        setQuat(
            scratchDelta,
            hinge.unitAxisX * s,
            hinge.unitAxisY * s,
            hinge.unitAxisZ * s,
            cos(half),
        )
        SplineIkMath.multiplyQuatInto(scratchDelta, scratchParentRot, localRot)
        normalizeQuatInPlace(localRot)
    }

    private fun buildEvalOrder(): IntArray {
        val included = BooleanArray(boneCount)
        val stack = IntArray(boneCount)
        val order = IntArray(boneCount)
        var orderSize = 0
        for (i in chainIndices.indices) {
            var cur = chainIndices[i]
            var depth = 0
            while (cur != NO_PARENT && !included[cur] && depth < boneCount) {
                included[cur] = true
                stack[depth++] = cur
                cur = boneParent[cur]
            }
            while (depth > 0) {
                order[orderSize++] = stack[--depth]
            }
        }
        return order.copyOf(orderSize)
    }

    private fun computeGlobal(boneIndex: Int, pose: AnimationPose) {
        val parent = boneParent[boneIndex]
        val bone = skeleton.bones[boneIndex]
        val baked = bone.matrix
        if (baked != null) {
            SplineIkMath.decomposeBakedMatrix(baked, scratchPos, scratchLocalRot, scratchScale, scratchX, scratchY, scratchZ)
        } else {
            readPoseLocalPositionAndScale(pose, boneIndex, scratchPos, scratchScale)
            val qBase = boneIndex * QUAT_FLOATS
            setQuat(
                scratchLocalRot,
                pose.rotation[qBase],
                pose.rotation[qBase + 1],
                pose.rotation[qBase + 2],
                pose.rotation[qBase + 3],
            )
        }

        if (parent == NO_PARENT) {
            writeVec(globalPos, boneIndex, scratchPos)
            writeQuat(globalRot, boneIndex, scratchLocalRot)
            writeVec(globalScale, boneIndex, scratchScale)
        } else {
            readVec(globalPos, parent, scratchParentPos)
            readQuat(globalRot, parent, scratchParentRot)
            readVec(globalScale, parent, scratchParentScale)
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
            SplineIkMath.multiplyQuatInto(scratchLocalRot, scratchParentRot, scratchRot)
            scratchScale.set(
                scratchParentScale.x * scratchScale.x,
                scratchParentScale.y * scratchScale.y,
                scratchParentScale.z * scratchScale.z,
            )
            writeVec(globalPos, boneIndex, scratchPos)
            writeQuat(globalRot, boneIndex, scratchRot)
            writeVec(globalScale, boneIndex, scratchScale)
        }
    }

    private fun readPoseLocalPositionAndScale(pose: AnimationPose, boneIndex: Int, outPos: Vec3f, outScale: Vec3f) {
        val vBase = boneIndex * VEC_FLOATS
        outPos.set(pose.translation[vBase], pose.translation[vBase + 1], pose.translation[vBase + 2])
        outScale.set(pose.scale[vBase], pose.scale[vBase + 1], pose.scale[vBase + 2])
    }

    companion object {
        fun readVec(array: FloatArray, index: Int, out: Vec3f) {
            val base = index * VEC_FLOATS
            out.set(array[base], array[base + 1], array[base + 2])
        }

        fun writeVec(array: FloatArray, index: Int, value: Vec3f) {
            val base = index * VEC_FLOATS
            array[base] = value.x
            array[base + 1] = value.y
            array[base + 2] = value.z
        }

        fun setQuat(out: Quat, x: Float, y: Float, z: Float, w: Float) {
            out.x = x
            out.y = y
            out.z = z
            out.w = w
        }

        fun setConjugate(src: Quat, out: Quat) {
            out.x = -src.x
            out.y = -src.y
            out.z = -src.z
            out.w = src.w
        }

        fun readQuat(array: FloatArray, index: Int, out: Quat) {
            val base = index * QUAT_FLOATS
            out.x = array[base]
            out.y = array[base + 1]
            out.z = array[base + 2]
            out.w = array[base + 3]
        }

        fun writeQuat(array: FloatArray, index: Int, value: Quat) {
            val base = index * QUAT_FLOATS
            array[base] = value.x
            array[base + 1] = value.y
            array[base + 2] = value.z
            array[base + 3] = value.w
        }

        fun canonicalizePositiveW(q: Quat) {
            if (q.w < 0f) setQuat(q, -q.x, -q.y, -q.z, -q.w)
        }

        fun normalizeQuatInPlace(q: Quat) {
            val len = sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w)
            if (len > SplineIkMath.EPSILON) {
                val inv = 1f / len
                setQuat(q, q.x * inv, q.y * inv, q.z * inv, q.w * inv)
            } else {
                setQuat(q, 0f, 0f, 0f, 1f)
            }
        }

        fun scaleQuatAngleInPlace(q: Quat, factor: Float, maxAngle: Float) {
            canonicalizePositiveW(q)
            val sinHalf = sqrt(q.x * q.x + q.y * q.y + q.z * q.z)
            if (sinHalf <= SplineIkMath.EPSILON) return
            val angle = 2f * atan2(sinHalf, q.w)
            val scaled = (angle * factor).coerceAtMost(maxAngle)
            val half = scaled * 0.5f
            val ratio = sin(half) / sinHalf
            setQuat(q, q.x * ratio, q.y * ratio, q.z * ratio, cos(half))
        }

        fun slerpInto(from: Quat, to: Quat, t: Float, out: Quat) {
            var dot = from.x * to.x + from.y * to.y + from.z * to.z + from.w * to.w
            var tx = to.x
            var ty = to.y
            var tz = to.z
            var tw = to.w
            if (dot < 0f) {
                dot = -dot
                tx = -tx
                ty = -ty
                tz = -tz
                tw = -tw
            }
            if (dot > SLERP_LINEAR_THRESHOLD) {
                setQuat(
                    out,
                    from.x + (tx - from.x) * t,
                    from.y + (ty - from.y) * t,
                    from.z + (tz - from.z) * t,
                    from.w + (tw - from.w) * t,
                )
                normalizeQuatInPlace(out)
                return
            }
            val sinHalf = sqrt((1f - dot * dot).coerceAtLeast(0f))
            val halfAngle = atan2(sinHalf, dot)
            val w0 = sin((1f - t) * halfAngle) / sinHalf
            val w1 = sin(t * halfAngle) / sinHalf
            setQuat(
                out,
                from.x * w0 + tx * w1,
                from.y * w0 + ty * w1,
                from.z * w0 + tz * w1,
                from.w * w0 + tw * w1,
            )
        }

        fun normalizeDelta(from: Vec3f, to: Vec3f, out: Vec3f): Float {
            val dx = to.x - from.x
            val dy = to.y - from.y
            val dz = to.z - from.z
            val len = sqrt(dx * dx + dy * dy + dz * dz)
            if (len > SplineIkMath.EPSILON) {
                val inv = 1f / len
                out.set(dx * inv, dy * inv, dz * inv)
            } else {
                out.set(0f, 1f, 0f)
            }
            return len
        }

        fun projectPerpendicularUnit(v: Vec3f, unitAxis: Vec3f, out: Vec3f, epsilon: Float = PLANE_EPSILON): Boolean {
            val dot = v.x * unitAxis.x + v.y * unitAxis.y + v.z * unitAxis.z
            val px = v.x - unitAxis.x * dot
            val py = v.y - unitAxis.y * dot
            val pz = v.z - unitAxis.z * dot
            val len = sqrt(px * px + py * py + pz * pz)
            if (len <= epsilon) return false
            val inv = 1f / len
            out.set(px * inv, py * inv, pz * inv)
            return true
        }

        fun crossInto(a: Vec3f, b: Vec3f, out: Vec3f): Float {
            val cx = a.y * b.z - a.z * b.y
            val cy = a.z * b.x - a.x * b.z
            val cz = a.x * b.y - a.y * b.x
            out.set(cx, cy, cz)
            return sqrt(cx * cx + cy * cy + cz * cz)
        }

        fun distanceBetween(a: Vec3f, b: Vec3f): Float {
            val dx = a.x - b.x
            val dy = a.y - b.y
            val dz = a.z - b.z
            return sqrt(dx * dx + dy * dy + dz * dz)
        }

        fun validateHierarchicalChain(skeleton: Skeleton, chain: List<Int>, solverName: String, exactSize: Int? = null) {
            if (exactSize != null) {
                require(chain.size == exactSize) { "$solverName requires exactly $exactSize bones, got ${chain.size}." }
            } else {
                require(chain.size >= 2) { "$solverName requires at least 2 bones in the chain, got ${chain.size}." }
            }
            val boneCount = skeleton.bones.size
            val seen = BooleanArray(boneCount)
            for (i in chain.indices) {
                val bone = chain[i]
                require(bone in 0 until boneCount) { "$solverName chain[$i] = $bone is outside 0 until $boneCount." }
                require(!seen[bone]) { "$solverName chain contains duplicate bone index $bone." }
                seen[bone] = true
                if (i > 0) {
                    val prev = chain[i - 1]
                    require(bone in skeleton.bones[prev].children) {
                        "$solverName requires a contiguous parent-child chain: bone $bone is not a child of bone $prev."
                    }
                }
            }
        }
    }
}

private const val NO_PARENT = -1
private const val VEC_FLOATS = 3
private const val QUAT_FLOATS = 4
private const val SLERP_LINEAR_THRESHOLD = 0.9995f
private const val PLANE_EPSILON = 1e-4f
private const val TWO_PI = (2.0 * PI).toFloat()
