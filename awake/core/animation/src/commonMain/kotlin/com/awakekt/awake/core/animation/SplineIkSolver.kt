/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.catmullRomCentripetal
import kotlin.math.sqrt

/**
 * Zero-allocation Spline and Ribbon IK solver over an ordered chain of bones in a [Skeleton].
 *
 * Fits [chain] along a centripetal Catmull-Rom curve defined by model-space control points,
 * transports orientation smoothly using a rotation-minimizing (Bishop) frame so 3D S-bends and
 * loops never flip at inflection points, applies either a start-to-end twist ramp ([solve]) or
 * per-control-point ribbon twists ([solveRibbon]), and writes parent-relative TRS transforms back
 * into an [AnimationPose].
 *
 * Works identically on both hierarchical parent-child bone chains (tails, spines, tentacles) and
 * flat sibling deform joints under a shared root (classic ribbon rigs). Once constructed, repeated
 * [solve] and [solveRibbon] calls for the same or smaller control-point count allocate nothing.
 *
 * @property skeleton Skeleton whose bone hierarchy and bind pose define rest lengths and ancestry.
 * @property chain Ordered bone indices from root to tip (at least 2 distinct valid bone indices).
 * @property config Solver axes, stretch behavior, and Catmull-Rom sampling settings.
 */
@Suppress("TooManyFunctions")
class SplineIkSolver(
    val skeleton: Skeleton,
    val chain: List<Int>,
    val config: SplineIkConfig = SplineIkConfig(),
) {
    /** Total authored bind-pose arc length across [chain]. */
    val restLength: Float

    /** Arc length of the spline evaluated in the most recent [solve] or [solveRibbon] call. */
    var lastSplineLength: Float = 0f
        private set

    /** Effective stretch factor (`lastSplineLength / restLength` when stretched, or `1f` when preserved). */
    var lastStretchFactor: Float = 1f
        private set

    private val boneCount = skeleton.bones.size
    private val chainSize = chain.size
    private val chainIndices = chain.toIntArray()
    private val boneParent = IntArray(boneCount) { NO_PARENT }
    private val isChainBone = BooleanArray(boneCount)
    private val isHierarchicalChain: Boolean
    private val restFractions = FloatArray(chainSize)
    private val restCumulative = FloatArray(chainSize)

    private val aimComp = config.aimAxis.component
    private val aimSign = config.aimAxis.sign
    private val upComp = config.upAxis.component
    private val upSign = config.upAxis.sign
    private val sideComp = 3 - aimComp - upComp
    private val sideSign = SplineIkMath.crossAxisSign(aimComp, aimSign, upComp, upSign)

    // Pre-allocated model-space global pose scratch (indexed by skeleton bone).
    private val globalPos = FloatArray(boneCount * VEC_FLOATS)
    private val globalRot = FloatArray(boneCount * QUAT_FLOATS)
    private val globalScale = FloatArray(boneCount * VEC_FLOATS)
    private val visited = BooleanArray(boneCount)

    // Solved model-space transforms per chain bone (retained for inspection via boneWorld*).
    private val solvedPos = FloatArray(chainSize * VEC_FLOATS)
    private val solvedRot = FloatArray(chainSize * QUAT_FLOATS)
    private val solvedLateralScale = FloatArray(chainSize) { 1f }

    // Reusable Catmull-Rom LUT buffers (grown only when control-point count increases).
    private var controlCapacity = 0
    private var lastControlCount = 0
    private var lastSegmentCount = 0
    private var lastTotalSamples = 0
    private var controlCoords = FloatArray(0)
    private var controlArcLengths = FloatArray(0)
    private var cumulativeLengths = FloatArray(0)
    private var samplePositions = FloatArray(0)
    private var sampleTangents = FloatArray(0)
    private var sampleUps = FloatArray(0)

    // Reusable per-solve scratch (zero heap allocations in hot path).
    private val scratchP0 = Vec3f()
    private val scratchP1 = Vec3f()
    private val scratchP2 = Vec3f()
    private val scratchP3 = Vec3f()
    private val scratchPos = Vec3f()
    private val scratchTan = Vec3f()
    private val scratchUp = Vec3f()
    private val scratchSide = Vec3f()
    private val scratchColX = Vec3f()
    private val scratchColY = Vec3f()
    private val scratchColZ = Vec3f()
    private val scratchLocalPos = Vec3f()
    private val scratchLocalScale = Vec3f()
    private val scratchParentPos = Vec3f()
    private val scratchParentScale = Vec3f()
    private val scratchExistingPos = Vec3f()
    private val scratchExistingScale = Vec3f()
    private val scratchDeltaRot = Quat()
    private val scratchTargetRot = Quat()
    private val scratchParentRot = Quat()
    private val scratchInvParentRot = Quat()
    private val scratchLocalRot = Quat()
    private val scratchExistingRot = Quat()

    init {
        require(chainSize >= 2) { "SplineIkSolver requires at least 2 bones in the chain, got $chainSize." }
        for (i in 0 until chainSize) {
            val bone = chainIndices[i]
            require(bone in 0 until boneCount) {
                "SplineIkSolver chain[$i] = $bone is outside skeleton bones (0 until $boneCount)."
            }
            require(!isChainBone[bone]) { "SplineIkSolver chain contains duplicate bone index $bone." }
            isChainBone[bone] = true
        }
        for (parent in 0 until boneCount) {
            val children = skeleton.bones[parent].children
            for (c in children.indices) {
                val child = children[c]
                if (child in 0 until boneCount) boneParent[child] = parent
            }
        }
        var hierarchical = false
        for (i in 0 until chainSize) {
            val parent = boneParent[chainIndices[i]]
            if (parent != NO_PARENT && isChainBone[parent]) {
                hierarchical = true
                break
            }
        }
        isHierarchicalChain = hierarchical
        restLength = measureBindRestLengths()
    }

    /**
     * Solves the bone chain along the centripetal Catmull-Rom spline through [controlPoints] with
     * a smooth linear twist from [startTwistRadians] at the root to [endTwistRadians] at the tip,
     * writing results into [pose] blended by [weight] (`0f` = unchanged, `1f` = full IK).
     *
     * @param pose Target pose to update in place.
     * @param controlPoints Model-space spline control points (at least 2).
     * @param rootUp Reference up vector in model space for seeding the parallel-transport frame.
     * @param startTwistRadians Axial roll in radians around the spline tangent at the first bone.
     * @param endTwistRadians Axial roll in radians around the spline tangent at the last bone.
     * @param weight Blend weight in `0..1` between the pose's existing transforms and the IK solve.
     */
    fun solve(
        pose: AnimationPose,
        controlPoints: List<Vec3f>,
        rootUp: Vec3f = DEFAULT_UP,
        startTwistRadians: Float = 0f,
        endTwistRadians: Float = 0f,
        weight: Float = 1f,
    ) {
        val clampedWeight = weight.coerceIn(0f, 1f)
        if (clampedWeight <= 0f) return
        buildCurveTables(controlPoints, rootUp)
        solveChainInternal(
            pose = pose,
            startTwist = startTwistRadians,
            endTwist = endTwistRadians,
            controlTwists = null,
            weight = clampedWeight,
        )
    }

    /**
     * Ribbon IK solve: fits the bone chain along [controlPoints] while interpolating per-control-point
     * axial roll angles from [controlTwistsRadians] smoothly along the spline arc length.
     *
     * @param pose Target pose to update in place.
     * @param controlPoints Model-space ribbon control points (at least 2).
     * @param controlTwistsRadians Axial roll angles in radians, one per entry in [controlPoints].
     * @param rootUp Reference up vector in model space for seeding the parallel-transport frame.
     * @param weight Blend weight in `0..1` between the pose's existing transforms and the IK solve.
     */
    fun solveRibbon(
        pose: AnimationPose,
        controlPoints: List<Vec3f>,
        controlTwistsRadians: FloatArray,
        rootUp: Vec3f = DEFAULT_UP,
        weight: Float = 1f,
    ) {
        require(controlTwistsRadians.size == controlPoints.size) {
            "controlTwistsRadians size (${controlTwistsRadians.size}) must match controlPoints size (${controlPoints.size})."
        }
        val clampedWeight = weight.coerceIn(0f, 1f)
        if (clampedWeight <= 0f) return
        buildCurveTables(controlPoints, rootUp)
        solveChainInternal(
            pose = pose,
            startTwist = 0f,
            endTwist = 0f,
            controlTwists = controlTwistsRadians,
            weight = clampedWeight,
        )
    }

    /**
     * Samples the most recently solved spline curve at normalized arc-length fraction
     * [normalizedDistance] in `0..1` into [out], without allocating.
     *
     * @param normalizedDistance Progress along the last solved curve in `0..1`.
     * @param out Destination vector mutated in place.
     * @return [out], for chaining.
     */
    fun sampleCurve(normalizedDistance: Float, out: Vec3f): Vec3f {
        if (lastTotalSamples == 0) {
            out.set(0f, 0f, 0f)
        } else {
            val clamped = normalizedDistance.coerceIn(0f, 1f)
            sampleDistanceInternal(clamped * lastSplineLength, out, scratchTan, scratchUp)
        }
        return out
    }

    /**
     * Writes the most recently solved model-space position of [chain]`[chainIndex]` into [out].
     *
     * @param chainIndex Zero-based index into [chain].
     * @param out Destination vector mutated in place.
     * @return [out], for chaining.
     */
    fun boneWorldPosition(chainIndex: Int, out: Vec3f): Vec3f {
        require(chainIndex in 0 until chainSize) { "chainIndex $chainIndex out of 0 until $chainSize." }
        val base = chainIndex * VEC_FLOATS
        return out.set(solvedPos[base], solvedPos[base + 1], solvedPos[base + 2])
    }

    /**
     * Writes the most recently solved model-space rotation of [chain]`[chainIndex]` into [out].
     *
     * @param chainIndex Zero-based index into [chain].
     * @param out Destination quaternion mutated in place.
     * @return [out], for chaining.
     */
    fun boneWorldRotation(chainIndex: Int, out: Quat): Quat {
        require(chainIndex in 0 until chainSize) { "chainIndex $chainIndex out of 0 until $chainSize." }
        val base = chainIndex * QUAT_FLOATS
        out.x = solvedRot[base]
        out.y = solvedRot[base + 1]
        out.z = solvedRot[base + 2]
        out.w = solvedRot[base + 3]
        return out
    }

    private fun measureBindRestLengths(): Float {
        computeGlobalPose(pose = null)
        var total = 0f
        restCumulative[0] = 0f
        for (i in 1 until chainSize) {
            val prevBase = chainIndices[i - 1] * VEC_FLOATS
            val currBase = chainIndices[i] * VEC_FLOATS
            val dx = globalPos[currBase] - globalPos[prevBase]
            val dy = globalPos[currBase + 1] - globalPos[prevBase + 1]
            val dz = globalPos[currBase + 2] - globalPos[prevBase + 2]
            total += sqrt(dx * dx + dy * dy + dz * dz)
            restCumulative[i] = total
        }
        val denom = if (total > SplineIkMath.EPSILON) total else 1f
        for (i in 0 until chainSize) {
            restFractions[i] = if (total > SplineIkMath.EPSILON) {
                restCumulative[i] / denom
            } else {
                i.toFloat() / (chainSize - 1)
            }
            val bone = chainIndices[i]
            val pSrc = bone * VEC_FLOATS
            val pDst = i * VEC_FLOATS
            solvedPos[pDst] = globalPos[pSrc]
            solvedPos[pDst + 1] = globalPos[pSrc + 1]
            solvedPos[pDst + 2] = globalPos[pSrc + 2]
            val rSrc = bone * QUAT_FLOATS
            val rDst = i * QUAT_FLOATS
            solvedRot[rDst] = globalRot[rSrc]
            solvedRot[rDst + 1] = globalRot[rSrc + 1]
            solvedRot[rDst + 2] = globalRot[rSrc + 2]
            solvedRot[rDst + 3] = globalRot[rSrc + 3]
        }
        return total
    }

    private fun computeGlobalPose(pose: AnimationPose?) {
        visited.fill(false)
        val roots = skeleton.roots
        for (r in roots.indices) visitBone(roots[r], NO_PARENT, pose)
    }

    private fun visitBone(bone: Int, parent: Int, pose: AnimationPose?) {
        if (visited[bone]) return
        visited[bone] = true
        val node = skeleton.bones[bone]
        val baked = node.matrix
        if (baked != null) {
            SplineIkMath.decomposeBakedMatrix(
                baked,
                scratchLocalPos,
                scratchLocalRot,
                scratchLocalScale,
                scratchColX,
                scratchColY,
                scratchColZ,
            )
        } else if (pose != null) {
            readVec3(pose.translation, bone, scratchLocalPos)
            readQuat(pose.rotation, bone, scratchLocalRot)
            readVec3(pose.scale, bone, scratchLocalScale)
        } else {
            scratchLocalPos.set(node.translation)
            scratchLocalRot.set(node.rotation)
            scratchLocalScale.set(node.scale)
        }
        composeGlobalBone(bone, parent, scratchLocalPos, scratchLocalRot, scratchLocalScale)
        val children = node.children
        for (c in children.indices) visitBone(children[c], bone, pose)
    }

    private fun composeGlobalBone(bone: Int, parent: Int, localPos: Vec3f, localRot: Quat, localScale: Vec3f) {
        val pBase = bone * VEC_FLOATS
        val rBase = bone * QUAT_FLOATS
        if (parent == NO_PARENT) {
            globalPos[pBase] = localPos.x
            globalPos[pBase + 1] = localPos.y
            globalPos[pBase + 2] = localPos.z
            globalRot[rBase] = localRot.x
            globalRot[rBase + 1] = localRot.y
            globalRot[rBase + 2] = localRot.z
            globalRot[rBase + 3] = localRot.w
            globalScale[pBase] = localScale.x
            globalScale[pBase + 1] = localScale.y
            globalScale[pBase + 2] = localScale.z
            return
        }
        val parentP = parent * VEC_FLOATS
        val parentR = parent * QUAT_FLOATS
        scratchParentRot.x = globalRot[parentR]
        scratchParentRot.y = globalRot[parentR + 1]
        scratchParentRot.z = globalRot[parentR + 2]
        scratchParentRot.w = globalRot[parentR + 3]
        scratchPos.set(
            localPos.x * globalScale[parentP],
            localPos.y * globalScale[parentP + 1],
            localPos.z * globalScale[parentP + 2],
        )
        SplineIkMath.rotateInto(scratchParentRot, scratchPos, scratchPos)
        globalPos[pBase] = globalPos[parentP] + scratchPos.x
        globalPos[pBase + 1] = globalPos[parentP + 1] + scratchPos.y
        globalPos[pBase + 2] = globalPos[parentP + 2] + scratchPos.z
        SplineIkMath.multiplyQuatInto(localRot, scratchParentRot, scratchTargetRot)
        globalRot[rBase] = scratchTargetRot.x
        globalRot[rBase + 1] = scratchTargetRot.y
        globalRot[rBase + 2] = scratchTargetRot.z
        globalRot[rBase + 3] = scratchTargetRot.w
        globalScale[pBase] = globalScale[parentP] * localScale.x
        globalScale[pBase + 1] = globalScale[parentP + 1] * localScale.y
        globalScale[pBase + 2] = globalScale[parentP + 2] * localScale.z
    }

    private fun buildCurveTables(controlPoints: List<Vec3f>, rootUp: Vec3f) {
        val count = controlPoints.size
        require(count >= 2) { "SplineIkSolver requires at least 2 control points, got $count." }
        if (count > controlCapacity) {
            controlCapacity = count
            val maxSamples = (count - 1) * config.subdivisionsPerSegment + 1
            controlCoords = FloatArray(count * VEC_FLOATS)
            controlArcLengths = FloatArray(count)
            cumulativeLengths = FloatArray(maxSamples)
            samplePositions = FloatArray(maxSamples * VEC_FLOATS)
            sampleTangents = FloatArray(maxSamples * VEC_FLOATS)
            sampleUps = FloatArray(maxSamples * VEC_FLOATS)
        }
        lastControlCount = count
        lastSegmentCount = count - 1
        val subs = config.subdivisionsPerSegment
        lastTotalSamples = lastSegmentCount * subs + 1

        for (i in 0 until count) {
            val pt = controlPoints[i]
            val base = i * VEC_FLOATS
            controlCoords[base] = pt.x
            controlCoords[base + 1] = pt.y
            controlCoords[base + 2] = pt.z
        }

        evaluateSegment(0, 0f, scratchPos)
        writeVec3(samplePositions, 0, scratchPos)
        cumulativeLengths[0] = 0f
        controlArcLengths[0] = 0f
        var accumulated = 0f
        var idx = 1
        for (seg in 0 until lastSegmentCount) {
            for (step in 1..subs) {
                val prevBase = (idx - 1) * VEC_FLOATS
                val prevX = samplePositions[prevBase]
                val prevY = samplePositions[prevBase + 1]
                val prevZ = samplePositions[prevBase + 2]
                evaluateSegment(seg, step.toFloat() / subs, scratchPos)
                writeVec3(samplePositions, idx, scratchPos)
                val dx = scratchPos.x - prevX
                val dy = scratchPos.y - prevY
                val dz = scratchPos.z - prevZ
                accumulated += sqrt(dx * dx + dy * dy + dz * dz)
                cumulativeLengths[idx] = accumulated
                idx++
            }
            controlArcLengths[seg + 1] = accumulated
        }
        lastSplineLength = accumulated
        computeTangentsAndBishopFrames(rootUp)
    }

    private fun computeTangentsAndBishopFrames(rootUp: Vec3f) {
        val last = lastTotalSamples - 1
        for (i in 0..last) {
            val prev = if (i > 0) i - 1 else 0
            val next = if (i < last) i + 1 else last
            val pBase = prev * VEC_FLOATS
            val nBase = next * VEC_FLOATS
            scratchTan.set(
                samplePositions[nBase] - samplePositions[pBase],
                samplePositions[nBase + 1] - samplePositions[pBase + 1],
                samplePositions[nBase + 2] - samplePositions[pBase + 2],
            )
            if (scratchTan.length3() > SplineIkMath.EPSILON) {
                scratchTan.normalize()
            } else if (i > 0) {
                readVec3(sampleTangents, i - 1, scratchTan)
            } else {
                scratchTan.set(0f, 1f, 0f)
            }
            writeVec3(sampleTangents, i, scratchTan)
        }

        readVec3(sampleTangents, 0, scratchTan)
        SplineIkMath.orthogonalizeUp(rootUp, scratchTan, scratchUp)
        writeVec3(sampleUps, 0, scratchUp)

        for (i in 1 until lastTotalSamples) {
            readVec3(sampleTangents, i - 1, scratchP0)
            readVec3(sampleTangents, i, scratchP1)
            readVec3(sampleUps, i - 1, scratchUp)
            SplineIkMath.fromToQuat(scratchP0, scratchP1, scratchUp, scratchDeltaRot)
            SplineIkMath.rotateInto(scratchDeltaRot, scratchUp, scratchUp)
            SplineIkMath.orthogonalizeUp(scratchUp, scratchP1, scratchUp)
            writeVec3(sampleUps, i, scratchUp)
        }
    }

    private fun evaluateSegment(seg: Int, localT: Float, out: Vec3f) {
        readVec3(controlCoords, seg, scratchP1)
        readVec3(controlCoords, seg + 1, scratchP2)
        if (seg > 0) {
            readVec3(controlCoords, seg - 1, scratchP0)
        } else {
            scratchP0.set(
                2f * scratchP1.x - scratchP2.x,
                2f * scratchP1.y - scratchP2.y,
                2f * scratchP1.z - scratchP2.z,
            )
        }
        if (seg + 2 < lastControlCount) {
            readVec3(controlCoords, seg + 2, scratchP3)
        } else {
            scratchP3.set(
                2f * scratchP2.x - scratchP1.x,
                2f * scratchP2.y - scratchP1.y,
                2f * scratchP2.z - scratchP1.z,
            )
        }
        catmullRomCentripetal(scratchP0, scratchP1, scratchP2, scratchP3, localT, out, config.alpha)
    }

    private fun solveChainInternal(
        pose: AnimationPose,
        startTwist: Float,
        endTwist: Float,
        controlTwists: FloatArray?,
        weight: Float,
    ) {
        computeGlobalPose(pose)
        val stretch = when (config.stretchMode) {
            SplineStretchMode.PreserveLength -> 1f
            SplineStretchMode.StretchToFit,
            SplineStretchMode.StretchVolumePreserving,
            -> if (restLength > SplineIkMath.EPSILON) lastSplineLength / restLength else 1f
        }
        lastStretchFactor = stretch

        val volumeLateral = if (config.stretchMode == SplineStretchMode.StretchVolumePreserving && stretch > SplineIkMath.EPSILON) {
            (1f / sqrt(stretch)).coerceIn(config.minVolumeScale, config.maxVolumeScale)
        } else {
            1f
        }

        for (i in 0 until chainSize) {
            val frac = restFractions[i]
            val targetDist = if (config.stretchMode == SplineStretchMode.PreserveLength) {
                restCumulative[i]
            } else {
                frac * lastSplineLength
            }
            sampleDistanceInternal(targetDist, scratchPos, scratchTan, scratchUp)
            val twist = if (controlTwists != null) {
                sampleControlTwist(targetDist, controlTwists)
            } else {
                startTwist + (endTwist - startTwist) * frac
            }
            SplineIkMath.applyAxialTwist(scratchTan, scratchUp, twist, scratchUp)
            buildBoneQuaternion(scratchTan, scratchUp, scratchTargetRot)

            writeVec3(solvedPos, i, scratchPos)
            val rDst = i * QUAT_FLOATS
            solvedRot[rDst] = scratchTargetRot.x
            solvedRot[rDst + 1] = scratchTargetRot.y
            solvedRot[rDst + 2] = scratchTargetRot.z
            solvedRot[rDst + 3] = scratchTargetRot.w
            solvedLateralScale[i] = volumeLateral
        }

        for (i in 0 until chainSize) {
            writeChainBoneLocalTrs(pose, i, weight)
        }
    }

    private fun writeChainBoneLocalTrs(pose: AnimationPose, chainIndex: Int, weight: Float) {
        val bone = chainIndices[chainIndex]
        val parent = boneParent[bone]
        readVec3(solvedPos, chainIndex, scratchPos)
        readQuat(solvedRot, chainIndex, scratchTargetRot)
        val desiredLateral = solvedLateralScale[chainIndex]
        val parentInChain = parent != NO_PARENT && isChainBone[parent]

        if (parent == NO_PARENT) {
            scratchLocalPos.set(scratchPos)
            scratchLocalRot.set(scratchTargetRot)
            computeLocalScale(desiredLateral, parentScale = 1f, out = scratchLocalScale)
        } else {
            val parentP = parent * VEC_FLOATS
            val parentR = parent * QUAT_FLOATS
            scratchParentPos.set(globalPos[parentP], globalPos[parentP + 1], globalPos[parentP + 2])
            scratchParentScale.set(globalScale[parentP], globalScale[parentP + 1], globalScale[parentP + 2])
            scratchParentRot.x = globalRot[parentR]
            scratchParentRot.y = globalRot[parentR + 1]
            scratchParentRot.z = globalRot[parentR + 2]
            scratchParentRot.w = globalRot[parentR + 3]
            scratchInvParentRot.x = -scratchParentRot.x
            scratchInvParentRot.y = -scratchParentRot.y
            scratchInvParentRot.z = -scratchParentRot.z
            scratchInvParentRot.w = scratchParentRot.w

            scratchLocalPos.set(
                scratchPos.x - scratchParentPos.x,
                scratchPos.y - scratchParentPos.y,
                scratchPos.z - scratchParentPos.z,
            )
            SplineIkMath.rotateInto(scratchInvParentRot, scratchLocalPos, scratchLocalPos)
            scratchLocalPos.set(
                SplineIkMath.safeDivide(scratchLocalPos.x, scratchParentScale.x),
                SplineIkMath.safeDivide(scratchLocalPos.y, scratchParentScale.y),
                SplineIkMath.safeDivide(scratchLocalPos.z, scratchParentScale.z),
            )
            SplineIkMath.multiplyQuatInto(scratchTargetRot, scratchInvParentRot, scratchLocalRot)
            val inheritedScale = if (parentInChain) scratchParentScale.x else 1f
            computeLocalScale(desiredLateral, inheritedScale, scratchLocalScale)
        }

        if (weight < 1f) {
            readVec3(pose.translation, bone, scratchExistingPos)
            readQuat(pose.rotation, bone, scratchExistingRot)
            readVec3(pose.scale, bone, scratchExistingScale)
            scratchExistingPos.lerp(scratchLocalPos, weight)
            Quat.nlerp(scratchExistingRot, scratchLocalRot, weight, scratchExistingRot)
            scratchExistingScale.lerp(scratchLocalScale, weight)
            pose.setBoneTransform(bone, scratchExistingPos, scratchExistingRot, scratchExistingScale)
            composeGlobalBone(bone, parent, scratchExistingPos, scratchExistingRot, scratchExistingScale)
        } else {
            pose.setBoneTransform(bone, scratchLocalPos, scratchLocalRot, scratchLocalScale)
            composeGlobalBone(bone, parent, scratchLocalPos, scratchLocalRot, scratchLocalScale)
        }
    }

    private fun computeLocalScale(desiredLateral: Float, parentScale: Float, out: Vec3f) {
        if (config.stretchMode != SplineStretchMode.StretchVolumePreserving) {
            out.set(1f, 1f, 1f)
        } else if (isHierarchicalChain) {
            val uniform = SplineIkMath.safeDivide(desiredLateral, parentScale)
            out.set(uniform, uniform, uniform)
        } else {
            val sx = if (aimComp == 0) 1f else desiredLateral
            val sy = if (aimComp == 1) 1f else desiredLateral
            val sz = if (aimComp == 2) 1f else desiredLateral
            out.set(sx, sy, sz)
        }
    }

    private fun sampleDistanceInternal(distance: Float, outPos: Vec3f, outTan: Vec3f, outUp: Vec3f) {
        when {
            lastSplineLength <= SplineIkMath.EPSILON || distance <= 0f -> {
                readVec3(samplePositions, 0, outPos)
                readVec3(sampleTangents, 0, outTan)
                readVec3(sampleUps, 0, outUp)
            }
            distance >= lastSplineLength -> {
                val last = lastTotalSamples - 1
                readVec3(samplePositions, last, outPos)
                readVec3(sampleTangents, last, outTan)
                readVec3(sampleUps, last, outUp)
                val extra = distance - lastSplineLength
                if (extra > 0f) {
                    outPos.x += outTan.x * extra
                    outPos.y += outTan.y * extra
                    outPos.z += outTan.z * extra
                }
            }
            else -> {
                var low = 0
                var high = lastTotalSamples - 1
                while (low + 1 < high) {
                    val mid = (low + high) ushr 1
                    if (cumulativeLengths[mid] <= distance) low = mid else high = mid
                }
                val d0 = cumulativeLengths[low]
                val span = cumulativeLengths[high] - d0
                val frac = if (span > SplineIkMath.EPSILON) ((distance - d0) / span).coerceIn(0f, 1f) else 0f
                lerpSample(samplePositions, low, high, frac, outPos)
                lerpSample(sampleTangents, low, high, frac, outTan)
                if (outTan.length3() > SplineIkMath.EPSILON) outTan.normalize() else readVec3(sampleTangents, low, outTan)
                lerpSample(sampleUps, low, high, frac, outUp)
                SplineIkMath.orthogonalizeUp(outUp, outTan, outUp)
            }
        }
    }

    private fun sampleControlTwist(distance: Float, twists: FloatArray): Float = when {
        distance <= 0f || lastSplineLength <= SplineIkMath.EPSILON -> twists[0]
        distance >= lastSplineLength -> twists[twists.lastIndex]
        else -> {
            var seg = 0
            while (seg < lastSegmentCount - 1 && controlArcLengths[seg + 1] < distance) seg++
            val startD = controlArcLengths[seg]
            val span = controlArcLengths[seg + 1] - startD
            val t = if (span > SplineIkMath.EPSILON) ((distance - startD) / span).coerceIn(0f, 1f) else 0f
            val smoothT = t * t * (3f - 2f * t)
            twists[seg] + (twists[seg + 1] - twists[seg]) * smoothT
        }
    }

    private fun buildBoneQuaternion(tangent: Vec3f, up: Vec3f, out: Quat) {
        scratchSide.set(
            tangent.y * up.z - tangent.z * up.y,
            tangent.z * up.x - tangent.x * up.z,
            tangent.x * up.y - tangent.y * up.x,
        )
        assignAxisColumn(aimComp, aimSign, tangent)
        assignAxisColumn(upComp, upSign, up)
        assignAxisColumn(sideComp, sideSign, scratchSide)
        SplineIkMath.quatFromBasis(scratchColX, scratchColY, scratchColZ, out)
    }

    private fun assignAxisColumn(component: Int, sign: Float, vec: Vec3f) {
        val target = when (component) {
            0 -> scratchColX
            1 -> scratchColY
            else -> scratchColZ
        }
        target.set(vec.x * sign, vec.y * sign, vec.z * sign)
    }

    private companion object {
        val DEFAULT_UP = Vec3f(0f, 0f, 1f)
    }
}

private const val NO_PARENT = -1
private const val VEC_FLOATS = 3
private const val QUAT_FLOATS = 4

private fun writeVec3(buffer: FloatArray, index: Int, value: Vec3f) {
    val base = index * 3
    buffer[base] = value.x
    buffer[base + 1] = value.y
    buffer[base + 2] = value.z
}

private fun readVec3(buffer: FloatArray, index: Int, out: Vec3f): Vec3f {
    val base = index * 3
    return out.set(buffer[base], buffer[base + 1], buffer[base + 2])
}

private fun readQuat(buffer: FloatArray, index: Int, out: Quat): Quat {
    val base = index * 4
    out.x = buffer[base]
    out.y = buffer[base + 1]
    out.z = buffer[base + 2]
    out.w = buffer[base + 3]
    return out
}

private fun lerpSample(buffer: FloatArray, low: Int, high: Int, t: Float, out: Vec3f) {
    val lo = low * 3
    val hi = high * 3
    out.set(
        buffer[lo] + (buffer[hi] - buffer[lo]) * t,
        buffer[lo + 1] + (buffer[hi + 1] - buffer[lo + 1]) * t,
        buffer[lo + 2] + (buffer[hi + 2] - buffer[lo + 2]) * t,
    )
}
