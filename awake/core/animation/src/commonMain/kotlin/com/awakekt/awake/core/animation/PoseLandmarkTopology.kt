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
 * Stateless topology and anatomical math helpers shared by [PoseLandmarkSolver].
 */
internal object PoseLandmarkTopology {
    private const val NO_BONE = -1
    private const val VEC_FLOATS = 3
    private const val MIN_SEG_LEN = 1e-4f
    private const val TWIST_BEND_MIN = 0.10f
    private const val TWIST_BEND_FULL = 0.45f
    private const val SMOOTH_THREE = 3f
    private const val SMOOTH_TWO = 2f

    private val LEFT_RIGHT_MIRROR_MAP: Map<RigSlot, RigSlot> = mapOf(
        RigSlot.LeftUpperArm to RigSlot.RightUpperArm,
        RigSlot.RightUpperArm to RigSlot.LeftUpperArm,
        RigSlot.LeftLowerArm to RigSlot.RightLowerArm,
        RigSlot.RightLowerArm to RigSlot.LeftLowerArm,
        RigSlot.LeftHand to RigSlot.RightHand,
        RigSlot.RightHand to RigSlot.LeftHand,
        RigSlot.LeftUpperLeg to RigSlot.RightUpperLeg,
        RigSlot.RightUpperLeg to RigSlot.LeftUpperLeg,
        RigSlot.LeftLowerLeg to RigSlot.RightLowerLeg,
        RigSlot.RightLowerLeg to RigSlot.LeftLowerLeg,
        RigSlot.LeftFoot to RigSlot.RightFoot,
        RigSlot.RightFoot to RigSlot.LeftFoot,
    )

    fun resolveCanonicalSlots(
        rawSlots: Map<RigSlot, Int>,
        bindPos: FloatArray,
        expectedForward: Vec3f?,
        scratchQuat: Quat,
    ): Map<RigSlot, Int> {
        val expectedFwd = expectedForward ?: return rawSlots
        val lBone = firstBone(rawSlots, RigSlot.LeftUpperLeg, RigSlot.LeftUpperArm)
        val rBone = firstBone(rawSlots, RigSlot.RightUpperLeg, RigSlot.RightUpperArm)
        val hipsBone = rawSlots[RigSlot.Hips]
        val upBone = firstBone(rawSlots, RigSlot.Spine, RigSlot.Chest, RigSlot.Neck, RigSlot.Head)
        val hasSides = lBone != null && rBone != null
        val hasSpine = hipsBone != null && upBone != null
        val derivedFront = Vec3f()
        val hasValidBasis = hasSides && hasSpine && buildAnatomicalBasis(
            bindPosVec(bindPos, lBone),
            bindPosVec(bindPos, rBone),
            bindPosVec(bindPos, hipsBone),
            bindPosVec(bindPos, upBone),
            scratchQuat,
            derivedFront,
        )
        val isMirrored = hasValidBasis &&
            (derivedFront.x * expectedFwd.x + derivedFront.y * expectedFwd.y + derivedFront.z * expectedFwd.z) < 0f
        return if (isMirrored) {
            rawSlots.entries.associate { (slot, boneIdx) -> (LEFT_RIGHT_MIRROR_MAP[slot] ?: slot) to boneIdx }
        } else {
            rawSlots
        }
    }

    fun detectClavicleBone(
        slots: Map<RigSlot, Int>,
        parentOf: IntArray,
        upperArmSlot: RigSlot,
        oppositeArmSlot: RigSlot,
    ): Int? {
        val armBone = slots[upperArmSlot] ?: return null
        val candidate = parentOf[armBone]
        val isUnusedBone = candidate != NO_BONE && candidate !in slots.values
        val headBone = slots[RigSlot.Head]
        val oppArmBone = slots[oppositeArmSlot]
        val isDedicated = isUnusedBone &&
            !isAncestorOf(parentOf, candidate, headBone) &&
            !isAncestorOf(parentOf, candidate, oppArmBone)
        return if (isDedicated) candidate else null
    }

    fun measureTargetLegLength(slots: Map<RigSlot, Int>, bindPos: FloatArray): Float {
        val lUpper = slots[RigSlot.LeftUpperLeg]
        val lLower = slots[RigSlot.LeftLowerLeg]
        val lFoot = slots[RigSlot.LeftFoot]
        if (lUpper != null && lLower != null && lFoot != null) {
            val len = IkPoseWorkspace.distanceBetween(bindPosVec(bindPos, lUpper), bindPosVec(bindPos, lLower)) +
                IkPoseWorkspace.distanceBetween(bindPosVec(bindPos, lLower), bindPosVec(bindPos, lFoot))
            if (len > MIN_SEG_LEN) return len
        }
        return 1f
    }

    @Suppress("LongParameterList")
    fun applyLimbBendTwist(
        bindUpperDir: Vec3f,
        desiredUpperDir: Vec3f,
        desiredLowerDir: Vec3f,
        bindPoleHint: Vec3f,
        swingQuat: Quat,
        maxTwistRadians: Float,
        inOutUpperGlobalRot: Quat,
    ) {
        if (maxTwistRadians <= 0f) return
        val diffX = desiredUpperDir.x - desiredLowerDir.x
        val diffY = desiredUpperDir.y - desiredLowerDir.y
        val diffZ = desiredUpperDir.z - desiredLowerDir.z
        val dotUD = diffX * desiredUpperDir.x + diffY * desiredUpperDir.y + diffZ * desiredUpperDir.z
        val perpX = diffX - desiredUpperDir.x * dotUD
        val perpY = diffY - desiredUpperDir.y * dotUD
        val perpZ = diffZ - desiredUpperDir.z * dotUD
        val perpLen = sqrt(perpX * perpX + perpY * perpY + perpZ * perpZ)
        val bindPole = Vec3f()
        val canTwist = perpLen > TWIST_BEND_MIN &&
            IkPoseWorkspace.projectPerpendicularUnit(bindPoleHint, bindUpperDir, bindPole)
        if (!canTwist) return

        val desiredPole = Vec3f(perpX / perpLen, perpY / perpLen, perpZ / perpLen)
        val curPole = Vec3f()
        SplineIkMath.rotateInto(swingQuat, bindPole, curPole)
        if (IkPoseWorkspace.projectPerpendicularUnit(curPole, desiredUpperDir, curPole)) {
            val rawT = ((perpLen - TWIST_BEND_MIN) / (TWIST_BEND_FULL - TWIST_BEND_MIN)).coerceIn(0f, 1f)
            val bendWeight = rawT * rawT * (SMOOTH_THREE - SMOOTH_TWO * rawT)
            val dot = (curPole.x * desiredPole.x + curPole.y * desiredPole.y + curPole.z * desiredPole.z).coerceIn(-1f, 1f)
            val cross = Vec3f()
            IkPoseWorkspace.crossInto(curPole, desiredPole, cross)
            val sinVal = cross.x * desiredUpperDir.x + cross.y * desiredUpperDir.y + cross.z * desiredUpperDir.z
            val twistAngle = (atan2(sinVal, dot) * bendWeight).coerceIn(-maxTwistRadians, maxTwistRadians)
            val half = twistAngle * 0.5f
            val s = sin(half)
            val twist = Quat(desiredUpperDir.x * s, desiredUpperDir.y * s, desiredUpperDir.z * s, cos(half))
            val out = Quat()
            SplineIkMath.multiplyQuatInto(inOutUpperGlobalRot, twist, out)
            IkPoseWorkspace.normalizeQuatInPlace(out)
            inOutUpperGlobalRot.set(out)
        }
    }

    /**
     * Builds a right-handed orthonormal anatomical basis where `colX` points anatomical left
     * (`leftPt - rightPt`), `colY` points anatomical up (`upPt - basePt` orthogonalized), and `colZ`
     * points anatomical front (`colX x colY`).
     */
    fun buildAnatomicalBasis(
        leftPt: Vec3f,
        rightPt: Vec3f,
        basePt: Vec3f,
        upPt: Vec3f,
        outQuat: Quat,
        outFront: Vec3f,
    ): Boolean {
        val colX = Vec3f()
        val upRaw = Vec3f()
        val colY = Vec3f()
        val hasAxes = IkPoseWorkspace.normalizeDelta(rightPt, leftPt, colX) > MIN_SEG_LEN &&
            IkPoseWorkspace.normalizeDelta(basePt, upPt, upRaw) > MIN_SEG_LEN
        val valid = hasAxes &&
            IkPoseWorkspace.projectPerpendicularUnit(upRaw, colX, colY) &&
            IkPoseWorkspace.crossInto(colX, colY, outFront) > MIN_SEG_LEN
        if (valid) {
            val inv = 1f / sqrt(outFront.x * outFront.x + outFront.y * outFront.y + outFront.z * outFront.z)
            outFront.set(outFront.x * inv, outFront.y * inv, outFront.z * inv)
            SplineIkMath.quatFromBasis(colX, colY, outFront, outQuat)
            IkPoseWorkspace.normalizeQuatInPlace(outQuat)
        }
        return valid
    }

    fun buildHeadBasis(headLeft: Vec3f, headForward: Vec3f, outQuat: Quat): Boolean {
        val colX = Vec3f(headLeft.x, headLeft.y, headLeft.z)
        val lenX = sqrt(colX.x * colX.x + colX.y * colX.y + colX.z * colX.z)
        val colZ = Vec3f()
        val colY = Vec3f()
        val valid = lenX > MIN_SEG_LEN && run {
            colX.set(colX.x / lenX, colX.y / lenX, colX.z / lenX)
            IkPoseWorkspace.projectPerpendicularUnit(headForward, colX, colZ) &&
                IkPoseWorkspace.crossInto(colZ, colX, colY) > MIN_SEG_LEN
        }
        if (valid) {
            val lenY = sqrt(colY.x * colY.x + colY.y * colY.y + colY.z * colY.z)
            colY.set(colY.x / lenY, colY.y / lenY, colY.z / lenY)
            SplineIkMath.quatFromBasis(colX, colY, colZ, outQuat)
            IkPoseWorkspace.normalizeQuatInPlace(outQuat)
        }
        return valid
    }

    private fun firstBone(rawSlots: Map<RigSlot, Int>, vararg candidates: RigSlot): Int? =
        candidates.firstNotNullOfOrNull { rawSlots[it] }

    private fun isAncestorOf(parentOf: IntArray, potentialAncestor: Int, descendant: Int?): Boolean {
        var cur = descendant ?: NO_BONE
        var found = false
        while (cur != NO_BONE && !found) {
            found = cur == potentialAncestor
            cur = parentOf[cur]
        }
        return found
    }

    private fun bindPosVec(bindPos: FloatArray, boneIdx: Int): Vec3f =
        Vec3f(bindPos[boneIdx * VEC_FLOATS], bindPos[boneIdx * VEC_FLOATS + 1], bindPos[boneIdx * VEC_FLOATS + 2])
}
