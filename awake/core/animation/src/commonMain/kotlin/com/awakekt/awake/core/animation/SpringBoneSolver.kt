/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.sqrt

/**
 * Collision primitive attached to a skeleton bone that repels simulated spring-bone particles
 * (for example, keeping hair strands, braids, capes, or skirts from clipping into the head or torso).
 */
sealed interface SpringCollider {
    /** Skeleton bone index whose model-space transform drives this collider. */
    val boneIndex: Int

    /** Collision radius in meters. */
    val radius: Float

    /** Sphere collider offset in [boneIndex]'s local space. */
    data class Sphere(
        override val boneIndex: Int,
        /** Local X offset from [boneIndex] in meters. */
        val offsetX: Float = 0f,
        /** Local Y offset from [boneIndex] in meters. */
        val offsetY: Float = 0f,
        /** Local Z offset from [boneIndex] in meters. */
        val offsetZ: Float = 0f,
        override val radius: Float,
    ) : SpringCollider {
        init {
            require(radius > 0f) { "Sphere collider radius must be positive: $radius" }
        }
    }

    /** Capsule collider spanning `(start -> end)` in [boneIndex]'s local space. */
    data class Capsule(
        override val boneIndex: Int,
        /** Local X coordinate of the capsule segment start in meters. */
        val startX: Float,
        /** Local Y coordinate of the capsule segment start in meters. */
        val startY: Float,
        /** Local Z coordinate of the capsule segment start in meters. */
        val startZ: Float,
        /** Local X coordinate of the capsule segment end in meters. */
        val endX: Float,
        /** Local Y coordinate of the capsule segment end in meters. */
        val endY: Float,
        /** Local Z coordinate of the capsule segment end in meters. */
        val endZ: Float,
        override val radius: Float,
    ) : SpringCollider {
        init {
            require(radius > 0f) { "Capsule collider radius must be positive: $radius" }
        }
    }
}

/**
 * Physical tuning parameters for a [SpringBoneSolver] chain.
 *
 * @property stiffness Rest-pose restoring stiffness (`>= 0`). Higher values snap back faster.
 * @property drag Aerodynamic velocity damping per step in `[0, 1]`.
 * @property gravityX World/model X gravity acceleration (`m/s^2`).
 * @property gravityY World/model Y gravity acceleration (`m/s^2`, negative pulls down).
 * @property gravityZ World/model Z gravity acceleration (`m/s^2`).
 * @property hitRadius Particle radius added to collider radii when resolving contacts.
 * @property maxAngleRad Maximum swing cone angle from bind pose in radians (`<= 0` disables clamping).
 */
data class SpringChainConfig(
    val stiffness: Float = 18f,
    val drag: Float = 0.25f,
    val gravityX: Float = 0f,
    val gravityY: Float = -9.81f,
    val gravityZ: Float = 0f,
    val hitRadius: Float = 0.02f,
    val maxAngleRad: Float = 1.35f,
) {
    init {
        require(stiffness >= 0f) { "stiffness must be non-negative: $stiffness" }
        require(drag in 0f..1f) { "drag must be in 0..1: $drag" }
        require(hitRadius >= 0f) { "hitRadius must be non-negative: $hitRadius" }
    }
}

/**
 * Deterministic, zero-allocation Verlet spring-bone secondary motion solver for hair strands,
 * ribbons, braids, capes, tails, and hanging accessories.
 *
 * Evaluates a contiguous parent-child bone [chain] with optional bone-attached [SpringCollider]
 * avoidance and writes parent-local rotations directly back into an [AnimationPose]. Once
 * constructed, repeated [step] calls allocate zero heap objects.
 */
class SpringBoneSolver(
    /** Skeleton whose bone hierarchy defines the simulated chain and colliders. */
    val skeleton: Skeleton,
    /** Ordered contiguous parent-child bone indices participating in this spring chain. */
    val chain: List<Int>,
    /** Mutable physical tuning parameters read on every [step]. */
    var config: SpringChainConfig = SpringChainConfig(),
    colliders: List<SpringCollider> = emptyList(),
) {
    private val linkCount: Int = chain.size - 1
    private val chainIndices: IntArray = chain.toIntArray()
    private val workspace: IkPoseWorkspace
    private val colliderList: Array<SpringCollider> = colliders.toTypedArray()
    private val colliderWorkspace: IkPoseWorkspace?

    // Per-link particle state and rest geometry (flat primitive arrays -> zero allocation per step).
    private val boneLengths = FloatArray(linkCount)
    private val restLocalDirs = FloatArray(linkCount * VEC_FLOATS)
    private val curTips = FloatArray(linkCount * VEC_FLOATS)
    private val prevTips = FloatArray(linkCount * VEC_FLOATS)
    private var initialized: Boolean = false

    // Scratch buffers reused across every step() invocation.
    private val headPos = Vec3f()
    private val childPos = Vec3f()
    private val curTip = Vec3f()
    private val prevTip = Vec3f()
    private val nextTip = Vec3f()
    private val restWorldDir = Vec3f()
    private val restTip = Vec3f()
    private val newDir = Vec3f()
    private val colliderPosA = Vec3f()
    private val colliderPosB = Vec3f()
    private val bonePosScratch = Vec3f()
    private val localScratch = Vec3f()
    private val rotatedScratch = Vec3f()
    private val crossScratch = Vec3f()

    private val animRot = Quat()
    private val invRot = Quat()
    private val deltaRot = Quat()
    private val targetGlobalRot = Quat()
    private val localRotScratch = Quat()
    private val colliderBoneRot = Quat()
    private val coneConstraint: IkJointConstraint.Cone?

    init {
        IkPoseWorkspace.validateHierarchicalChain(skeleton, chain, "SpringBoneSolver")
        val boneCount = skeleton.bones.size
        for (c in colliderList) {
            require(c.boneIndex in 0 until boneCount) {
                "SpringCollider boneIndex ${c.boneIndex} is outside 0 until $boneCount"
            }
        }
        workspace = IkPoseWorkspace(skeleton, chainIndices)
        val uniqueColliderBones = colliderList.map { it.boneIndex }.distinct().toIntArray()
        colliderWorkspace = if (uniqueColliderBones.isEmpty()) null else IkPoseWorkspace(skeleton, uniqueColliderBones)
        coneConstraint = if (config.maxAngleRad > 0f) IkJointConstraint.Cone(config.maxAngleRad) else null
    }

    /** Captures current pose tip positions as stationary rest state (call after teleports or spawns). */
    fun reset(pose: AnimationPose) {
        workspace.evaluatePose(pose)
        for (i in 0 until linkCount) {
            workspace.readChainWorldPos(i, headPos)
            workspace.readChainWorldPos(i + 1, childPos)
            workspace.readChainWorldRot(i, animRot)
            val len = IkPoseWorkspace.normalizeDelta(headPos, childPos, restWorldDir)
            boneLengths[i] = len
            IkPoseWorkspace.setConjugate(animRot, invRot)
            SplineIkMath.rotateInto(invRot, restWorldDir, localScratch)
            IkPoseWorkspace.writeVec(restLocalDirs, i, localScratch)
            IkPoseWorkspace.writeVec(curTips, i, childPos)
            IkPoseWorkspace.writeVec(prevTips, i, childPos)
        }
        initialized = true
    }

    /**
     * Advances the spring chain by [deltaSeconds] under gravity plus an optional external force
     * (for example wind or character acceleration) and updates [pose] in place.
     */
    fun step(
        pose: AnimationPose,
        deltaSeconds: Float,
        externalForceX: Float = 0f,
        externalForceY: Float = 0f,
        externalForceZ: Float = 0f,
    ) {
        if (deltaSeconds <= 0f) return
        if (!initialized) {
            reset(pose)
            return
        }
        val dt = deltaSeconds.coerceAtMost(MAX_STEP_SECONDS)
        val dt2 = dt * dt
        workspace.evaluatePose(pose)
        colliderWorkspace?.evaluatePose(pose)

        val dragKeep = 1f - config.drag
        val stiffStep = (config.stiffness * dt2).coerceAtMost(1f)
        val forceX = (config.gravityX + externalForceX) * dt2
        val forceY = (config.gravityY + externalForceY) * dt2
        val forceZ = (config.gravityZ + externalForceZ) * dt2

        for (i in 0 until linkCount) {
            solveLink(pose, i, dragKeep, stiffStep, forceX, forceY, forceZ)
        }
        workspace.commitWorkingRotations(pose, linkCount, weight = 1f)
    }

    @Suppress("LongParameterList")
    private fun solveLink(
        pose: AnimationPose,
        linkIndex: Int,
        dragKeep: Float,
        stiffStep: Float,
        forceX: Float,
        forceY: Float,
        forceZ: Float,
    ) {
        val len = boneLengths[linkIndex]
        if (len <= SplineIkMath.EPSILON) return

        workspace.readChainWorldPos(linkIndex, headPos)
        workspace.readChainWorldRot(linkIndex, animRot)
        IkPoseWorkspace.readVec(restLocalDirs, linkIndex, localScratch)
        SplineIkMath.rotateInto(animRot, localScratch, restWorldDir)
        restTip.set(
            headPos.x + restWorldDir.x * len,
            headPos.y + restWorldDir.y * len,
            headPos.z + restWorldDir.z * len,
        )

        IkPoseWorkspace.readVec(curTips, linkIndex, curTip)
        IkPoseWorkspace.readVec(prevTips, linkIndex, prevTip)
        val vx = (curTip.x - prevTip.x) * dragKeep
        val vy = (curTip.y - prevTip.y) * dragKeep
        val vz = (curTip.z - prevTip.z) * dragKeep

        nextTip.set(
            curTip.x + vx + (restTip.x - curTip.x) * stiffStep + forceX,
            curTip.y + vy + (restTip.y - curTip.y) * stiffStep + forceY,
            curTip.z + vz + (restTip.z - curTip.z) * stiffStep + forceZ,
        )

        projectLength(headPos, nextTip, len)
        resolveColliders(nextTip)
        projectLength(headPos, nextTip, len)

        IkPoseWorkspace.normalizeDelta(headPos, nextTip, newDir)
        shortestArcInto(restWorldDir, newDir, deltaRot)
        SplineIkMath.multiplyQuatInto(deltaRot, animRot, targetGlobalRot)
        workspace.toLocalRotation(linkIndex, targetGlobalRot, localRotScratch)
        coneConstraint?.let { workspace.clampLocalConstraint(linkIndex, it, localRotScratch) }

        IkPoseWorkspace.writeQuat(workspace.workingLocalRot, linkIndex, localRotScratch)
        workspace.propagateChainGlobals(pose, linkIndex)
        workspace.readChainWorldPos(linkIndex + 1, childPos)
        IkPoseWorkspace.writeVec(prevTips, linkIndex, curTip)
        IkPoseWorkspace.writeVec(curTips, linkIndex, childPos)
    }

    private fun projectLength(origin: Vec3f, point: Vec3f, targetLen: Float) {
        val dx = point.x - origin.x
        val dy = point.y - origin.y
        val dz = point.z - origin.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        if (dist > SplineIkMath.EPSILON) {
            val scale = targetLen / dist
            point.set(origin.x + dx * scale, origin.y + dy * scale, origin.z + dz * scale)
        }
    }

    private fun resolveColliders(point: Vec3f) {
        val colWs = colliderWorkspace ?: return
        for (i in colliderList.indices) {
            when (val col = colliderList[i]) {
                is SpringCollider.Sphere -> resolveSphere(colWs, col, point)
                is SpringCollider.Capsule -> resolveCapsule(colWs, col, point)
            }
        }
    }

    private fun resolveSphere(colWs: IkPoseWorkspace, col: SpringCollider.Sphere, point: Vec3f) {
        transformLocalPoint(colWs, col.boneIndex, col.offsetX, col.offsetY, col.offsetZ, colliderPosA)
        pushOutsidePoint(colliderPosA, col.radius + config.hitRadius, point)
    }

    private fun resolveCapsule(colWs: IkPoseWorkspace, col: SpringCollider.Capsule, point: Vec3f) {
        transformLocalPoint(colWs, col.boneIndex, col.startX, col.startY, col.startZ, colliderPosA)
        transformLocalPoint(colWs, col.boneIndex, col.endX, col.endY, col.endZ, colliderPosB)
        val abx = colliderPosB.x - colliderPosA.x
        val aby = colliderPosB.y - colliderPosA.y
        val abz = colliderPosB.z - colliderPosA.z
        val abLenSq = abx * abx + aby * aby + abz * abz
        val t = if (abLenSq > SplineIkMath.EPSILON) {
            val apx = point.x - colliderPosA.x
            val apy = point.y - colliderPosA.y
            val apz = point.z - colliderPosA.z
            ((apx * abx + apy * aby + apz * abz) / abLenSq).coerceIn(0f, 1f)
        } else {
            0f
        }
        colliderPosA.set(colliderPosA.x + abx * t, colliderPosA.y + aby * t, colliderPosA.z + abz * t)
        pushOutsidePoint(colliderPosA, col.radius + config.hitRadius, point)
    }

    private fun transformLocalPoint(
        colWs: IkPoseWorkspace,
        boneIndex: Int,
        lx: Float,
        ly: Float,
        lz: Float,
        out: Vec3f,
    ) {
        IkPoseWorkspace.readVec(colWs.globalPos, boneIndex, bonePosScratch)
        IkPoseWorkspace.readQuat(colWs.globalRot, boneIndex, colliderBoneRot)
        localScratch.set(lx, ly, lz)
        SplineIkMath.rotateInto(colliderBoneRot, localScratch, rotatedScratch)
        out.set(
            bonePosScratch.x + rotatedScratch.x,
            bonePosScratch.y + rotatedScratch.y,
            bonePosScratch.z + rotatedScratch.z,
        )
    }

    private fun pushOutsidePoint(center: Vec3f, minRadius: Float, point: Vec3f) {
        val dx = point.x - center.x
        val dy = point.y - center.y
        val dz = point.z - center.z
        val distSq = dx * dx + dy * dy + dz * dz
        if (distSq < minRadius * minRadius) {
            val dist = sqrt(distSq)
            if (dist > SplineIkMath.EPSILON) {
                val scale = minRadius / dist
                point.set(center.x + dx * scale, center.y + dy * scale, center.z + dz * scale)
            } else {
                point.set(center.x, center.y + minRadius, center.z)
            }
        }
    }

    private fun shortestArcInto(fromUnit: Vec3f, toUnit: Vec3f, out: Quat) {
        val dot = (fromUnit.x * toUnit.x + fromUnit.y * toUnit.y + fromUnit.z * toUnit.z).coerceIn(-1f, 1f)
        if (dot > OPPOSITE_HIGH) {
            IkPoseWorkspace.setQuat(out, 0f, 0f, 0f, 1f)
            return
        }
        if (dot < OPPOSITE_LOW) {
            val orthoX = if (fromUnit.x * fromUnit.x < 0.8f) 1f else 0f
            val orthoY = if (fromUnit.x * fromUnit.x < 0.8f) 0f else 1f
            localScratch.set(orthoX, orthoY, 0f)
            val len = IkPoseWorkspace.crossInto(fromUnit, localScratch, crossScratch)
            val inv = if (len > SplineIkMath.EPSILON) 1f / len else 1f
            IkPoseWorkspace.setQuat(out, crossScratch.x * inv, crossScratch.y * inv, crossScratch.z * inv, 0f)
            return
        }
        IkPoseWorkspace.crossInto(fromUnit, toUnit, crossScratch)
        val w = 1f + dot
        val len = sqrt(
            crossScratch.x * crossScratch.x +
                crossScratch.y * crossScratch.y +
                crossScratch.z * crossScratch.z +
                w * w,
        )
        val inv = if (len > SplineIkMath.EPSILON) 1f / len else 1f
        IkPoseWorkspace.setQuat(out, crossScratch.x * inv, crossScratch.y * inv, crossScratch.z * inv, w * inv)
    }

    private companion object {
        const val VEC_FLOATS = 3
        const val MAX_STEP_SECONDS = 0.05f
        const val OPPOSITE_HIGH = 0.99999f
        const val OPPOSITE_LOW = -0.99999f
    }
}
