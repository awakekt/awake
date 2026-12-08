/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Single timestamped frame of 3D humanoid body landmarks (for example extracted from a reference
 * video by MediaPipe Pose, MoveNet, SMPL, or optical motion capture) mapped onto [RigSlot]s.
 *
 * @property timestampSeconds Frame timestamp in seconds.
 * @property positions World-space 3D landmark positions indexed by semantic [RigSlot].
 * @property confidences Optional per-slot visibility/confidence scores in `0..1`. Absent entries
 *   default to `1f`.
 * @property headLeft Optional unit vector pointing toward the subject's anatomical left ear in
 *   landmark world space (derived from ear landmarks when available).
 * @property headForward Optional unit vector pointing out of the subject's face in landmark world
 *   space (orthogonalized from nose and ear landmarks when available).
 */
data class HumanoidLandmarkFrame(
    val timestampSeconds: Float,
    val positions: Map<RigSlot, Vec3f>,
    val confidences: Map<RigSlot, Float> = emptyMap(),
    val headLeft: Vec3f? = null,
    val headForward: Vec3f? = null,
) {
    /** Factory adapters for standard 3D pose-estimator output formats. */
    companion object {
        private const val MP_COUNT = 33
        private const val MP_NOSE = 0
        private const val MP_LEFT_EAR = 7
        private const val MP_RIGHT_EAR = 8
        private const val MP_LEFT_SHOULDER = 11
        private const val MP_RIGHT_SHOULDER = 12
        private const val MP_LEFT_ELBOW = 13
        private const val MP_RIGHT_ELBOW = 14
        private const val MP_LEFT_WRIST = 15
        private const val MP_RIGHT_WRIST = 16
        private const val MP_LEFT_HIP = 23
        private const val MP_RIGHT_HIP = 24
        private const val MP_LEFT_KNEE = 25
        private const val MP_RIGHT_KNEE = 26
        private const val MP_LEFT_ANKLE = 27
        private const val MP_RIGHT_ANKLE = 28

        /**
         * Builds a [HumanoidLandmarkFrame] from a flattened 33-landmark `(x, y, z)` world-coordinate
         * array matching the MediaPipe Pose 33-point layout (99 floats).
         *
         * MediaPipe outputs `+Y` downward in camera coordinates; leaving [flipY] as `true` converts
         * directly into Awake's `+Y`-up convention.
         *
         * @param worldLandmarks33 Flattened array of at least 99 floats (`33 * 3`).
         * @param timestampSeconds Timestamp of this video frame in seconds.
         * @param visibilities Optional 33-element visibility/confidence array (`0..1`).
         * @param flipY Negates Y coordinates to convert Y-down camera coordinates to Y-up.
         * @param flipZ Negates Z coordinates when mirroring camera depth sign.
         * @return Populated [HumanoidLandmarkFrame] ready for [PoseLandmarkSolver].
         */
        fun fromMediaPipeWorldLandmarks(
            worldLandmarks33: FloatArray,
            timestampSeconds: Float = 0f,
            visibilities: FloatArray? = null,
            flipY: Boolean = true,
            flipZ: Boolean = false,
        ): HumanoidLandmarkFrame {
            require(worldLandmarks33.size >= MP_COUNT * VEC_FLOATS) {
                "MediaPipe world landmarks require at least ${MP_COUNT * VEC_FLOATS} floats, got ${worldLandmarks33.size}."
            }
            val ySign = if (flipY) -1f else 1f
            val zSign = if (flipZ) -1f else 1f
            fun pt(idx: Int): Vec3f = Vec3f(
                worldLandmarks33[idx * VEC_FLOATS],
                worldLandmarks33[idx * VEC_FLOATS + 1] * ySign,
                worldLandmarks33[idx * VEC_FLOATS + 2] * zSign,
            )
            fun vis(idx: Int): Float = visibilities?.getOrNull(idx) ?: 1f

            val lHip = pt(MP_LEFT_HIP)
            val rHip = pt(MP_RIGHT_HIP)
            val lShoulder = pt(MP_LEFT_SHOULDER)
            val rShoulder = pt(MP_RIGHT_SHOULDER)
            val nose = pt(MP_NOSE)
            val lEar = pt(MP_LEFT_EAR)
            val rEar = pt(MP_RIGHT_EAR)
            val hips = midpoint(lHip, rHip)
            val neck = midpoint(lShoulder, rShoulder)
            val spine = lerpVec(hips, neck, SPINE_LERP)
            val chest = lerpVec(hips, neck, CHEST_LERP)

            // When MediaPipe ear landmarks are present, center Head between the ears (directly above
            // the neck) and derive a full 3D head orientation from (LeftEar - RightEar) and (Nose - EarMid).
            val earSpan = Vec3f()
            val hasEars = IkPoseWorkspace.normalizeDelta(rEar, lEar, earSpan) > MIN_SEG_LEN
            val headCenter = if (hasEars) midpoint(lEar, rEar) else nose
            val headLeftVec = if (hasEars) earSpan else null
            val headForwardVec = if (hasEars) {
                val noseDelta = Vec3f()
                if (IkPoseWorkspace.normalizeDelta(headCenter, nose, noseDelta) > MIN_SEG_LEN) {
                    val orthoFwd = Vec3f()
                    if (IkPoseWorkspace.projectPerpendicularUnit(noseDelta, earSpan, orthoFwd)) orthoFwd else null
                } else {
                    null
                }
            } else {
                null
            }

            val map = linkedMapOf(
                RigSlot.Hips to hips,
                RigSlot.Spine to spine,
                RigSlot.Chest to chest,
                RigSlot.Neck to neck,
                RigSlot.Head to headCenter,
                RigSlot.LeftUpperArm to lShoulder,
                RigSlot.LeftLowerArm to pt(MP_LEFT_ELBOW),
                RigSlot.LeftHand to pt(MP_LEFT_WRIST),
                RigSlot.RightUpperArm to rShoulder,
                RigSlot.RightLowerArm to pt(MP_RIGHT_ELBOW),
                RigSlot.RightHand to pt(MP_RIGHT_WRIST),
                RigSlot.LeftUpperLeg to lHip,
                RigSlot.LeftLowerLeg to pt(MP_LEFT_KNEE),
                RigSlot.LeftFoot to pt(MP_LEFT_ANKLE),
                RigSlot.RightUpperLeg to rHip,
                RigSlot.RightLowerLeg to pt(MP_RIGHT_KNEE),
                RigSlot.RightFoot to pt(MP_RIGHT_ANKLE),
            )
            return HumanoidLandmarkFrame(
                timestampSeconds = timestampSeconds,
                positions = map,
                confidences = buildMediaPipeConfidences(visibilities),
                headLeft = headLeftVec,
                headForward = headForwardVec,
            )
        }

        private fun buildMediaPipeConfidences(visibilities: FloatArray?): Map<RigSlot, Float> {
            if (visibilities == null) return emptyMap()
            fun vis(idx: Int): Float = visibilities.getOrNull(idx) ?: 1f
            val hipsVis = minOf(vis(MP_LEFT_HIP), vis(MP_RIGHT_HIP))
            val shVis = minOf(vis(MP_LEFT_SHOULDER), vis(MP_RIGHT_SHOULDER))
            return linkedMapOf(
                RigSlot.Hips to hipsVis,
                RigSlot.Spine to minOf(hipsVis, shVis),
                RigSlot.Chest to shVis,
                RigSlot.Neck to shVis,
                RigSlot.Head to vis(MP_NOSE),
                RigSlot.LeftUpperArm to vis(MP_LEFT_SHOULDER),
                RigSlot.LeftLowerArm to vis(MP_LEFT_ELBOW),
                RigSlot.LeftHand to vis(MP_LEFT_WRIST),
                RigSlot.RightUpperArm to vis(MP_RIGHT_SHOULDER),
                RigSlot.RightLowerArm to vis(MP_RIGHT_ELBOW),
                RigSlot.RightHand to vis(MP_RIGHT_WRIST),
                RigSlot.LeftUpperLeg to vis(MP_LEFT_HIP),
                RigSlot.LeftLowerLeg to vis(MP_LEFT_KNEE),
                RigSlot.LeftFoot to vis(MP_LEFT_ANKLE),
                RigSlot.RightUpperLeg to vis(MP_RIGHT_HIP),
                RigSlot.RightLowerLeg to vis(MP_RIGHT_KNEE),
                RigSlot.RightFoot to vis(MP_RIGHT_ANKLE),
            )
        }
    }
}

/**
 * Tuning options for [PoseLandmarkSolver].
 *
 * @property minConfidence Minimum landmark confidence in `0..1` required to update a joint; lower
 *   confidence landmarks fall back to bind/previous orientation.
 * @property smoothingAlpha Exponential quaternion smoothing factor in `(0..1]` applied across
 *   frames in [PoseLandmarkSolver.buildClip]. Lower values damp camera pose jitter; `1f` disables
 *   temporal filtering.
 * @property alignInitialFacingToTarget When `true`, rotates the landmark sequence around the vertical
 *   Y axis so its first frame faces the same horizontal direction as the target skeleton's bind pose.
 * @property autoScaleHipsTranslation When `true`, scales hips displacement by the ratio of target
 *   leg length to landmark leg length.
 * @property hipTranslationScale Multiplier applied on top of hips root displacement (`0f` locks
 *   hips in place for in-place locomotion/emote clips).
 * @property groundFloorY Optional Y floor height; when set, shifts the solved hips vertically per
 *   frame so the lowest foot sits cleanly on [groundFloorY] without sinking or floating.
 * @property maxHeadAngleRadians Maximum head rotation relative to the torso in radians, preventing
 *   noisy nose/ear estimates from twisting or pitching the neck past anatomical limits.
 * @property targetForward Optional world-space horizontal forward vector the target skeleton
 *   actually faces in its bind pose (for example `Vec3f(0f, 0f, -1f)` for a `-Z`-facing asset).
 *   When `null`, forward is derived from `(Left - Right) x Up`. Providing [targetForward] lets
 *   [PoseLandmarkSolver] detect mirrored/left-handed rigs where bone names have `Left` on `+X`
 *   while the mesh faces `-Z` and canonicalize left/right slot ownership so limbs bend forward and
 *   all rotations stay proper right-handed `SO(3)` transforms.
 */
data class LandmarkSolveConfig(
    val minConfidence: Float = 0.25f,
    val smoothingAlpha: Float = 0.55f,
    val alignInitialFacingToTarget: Boolean = true,
    val autoScaleHipsTranslation: Boolean = true,
    val hipTranslationScale: Float = 1f,
    val groundFloorY: Float? = null,
    val maxHeadAngleRadians: Float = DEFAULT_MAX_HEAD_RADIANS,
    val targetForward: Vec3f? = null,
)

/**
 * Reconstructs skeletal poses and ready-to-play [AnimationClip]s on any [RigProfile.Humanoid]-matched
 * [Skeleton] directly from 3D body landmark tracks (such as MediaPipe Pose 3D video capture).
 *
 * Solves bone rotations purely from anatomical frame bases and limb directions, making the output
 * invariant to each target rig's bone naming, local roll axes, rest pose, and proportions.
 *
 * @property targetSkeleton Destination humanoid skeleton.
 * @property profileMatch Matched humanoid slot indices (defaults to [Skeleton.matchProfile] on
 *   [RigProfile.Humanoid]).
 * @property config Filtering, facing alignment, root translation, and ground-contact options.
 */
@Suppress("TooManyFunctions")
class PoseLandmarkSolver(
    val targetSkeleton: Skeleton,
    val profileMatch: RigProfileMatch = targetSkeleton.matchProfile(RigProfile.Humanoid),
    val config: LandmarkSolveConfig = LandmarkSolveConfig(),
) {
    private val boneCount = targetSkeleton.bones.size
    private val parentOf = buildParentIndices(targetSkeleton)
    private val topoOrder = buildTopologicalOrder(targetSkeleton, parentOf)
    private val bindPos = FloatArray(boneCount * VEC_FLOATS)
    private val bindRot = FloatArray(boneCount * QUAT_FLOATS)
    private val bindScale = FloatArray(boneCount * VEC_FLOATS)

    private val curPos = FloatArray(boneCount * VEC_FLOATS)
    private val curRot = FloatArray(boneCount * QUAT_FLOATS)
    private val curScale = FloatArray(boneCount * VEC_FLOATS)

    private val slots: Map<RigSlot, Int>
    private val bindPelvisBasisInv = Quat(0f, 0f, 0f, 1f)
    private val bindTorsoBasisInv = Quat(0f, 0f, 0f, 1f)
    private val bindPelvisFront = Vec3f(0f, 0f, 1f)
    private val bindTorsoFront = Vec3f(0f, 0f, 1f)
    private val targetLegLength: Float

    // Preallocated scratch vectors & quaternions.
    private val vA = Vec3f()
    private val vB = Vec3f()
    private val vC = Vec3f()
    private val vX = Vec3f()
    private val vY = Vec3f()
    private val vZ = Vec3f()
    private val qA = Quat()
    private val qB = Quat()
    private val qC = Quat()
    private val qD = Quat()
    private val qParent = Quat()
    private val qParentInv = Quat()

    init {
        val bindPose = AnimationPose(targetSkeleton)
        evaluateSkeletonGlobals(targetSkeleton, parentOf, topoOrder, bindPose, bindPos, bindRot, bindScale)
        slots = resolveCanonicalSlots(profileMatch.slotToBone)
        initBindAnatomicalBases()
        targetLegLength = measureTargetLegLength()
    }

    /**
     * Solves a single [HumanoidLandmarkFrame] directly into [outPose].
     *
     * @param frame Timestamped 3D landmark frame.
     * @param outPose Target [AnimationPose] updated in place.
     * @param yawAlignmentRadians Optional yaw offset around `+Y` rotating landmark coordinates into
     *   the target skeleton's forward convention.
     * @param referenceHips Optional reference hips landmark position (usually frame 0) from which
     *   relative root displacement is measured.
     * @param landmarkLegLength Optional landmark leg length used to scale root displacement to the
     *   target skeleton's proportions.
     */
    fun solveFrame(
        frame: HumanoidLandmarkFrame,
        outPose: AnimationPose,
        yawAlignmentRadians: Float = 0f,
        referenceHips: Vec3f? = null,
        landmarkLegLength: Float? = null,
    ) {
        outPose.resetToBindPose()
        evaluateSkeletonGlobals(targetSkeleton, parentOf, topoOrder, outPose, curPos, curRot, curScale)
        val yawQuat = buildYawQuat(yawAlignmentRadians)

        val lHip = alignedPoint(frame, RigSlot.LeftUpperLeg, yawQuat)
        val rHip = alignedPoint(frame, RigSlot.RightUpperLeg, yawQuat)
        val lShoulder = alignedPoint(frame, RigSlot.LeftUpperArm, yawQuat)
        val rShoulder = alignedPoint(frame, RigSlot.RightUpperArm, yawQuat)
        val hipsPt = alignedPoint(frame, RigSlot.Hips, yawQuat) ?: pairMidpoint(lHip, rHip)
        val neckPt = alignedPoint(frame, RigSlot.Neck, yawQuat) ?: pairMidpoint(lShoulder, rShoulder)
        val spinePt = alignedPoint(frame, RigSlot.Spine, yawQuat) ?: lerpPair(hipsPt, neckPt, SPINE_LERP)
        val headPt = alignedPoint(frame, RigSlot.Head, yawQuat)

        // 1. Pelvis orientation + scaled root translation.
        val hipsBone = slots[RigSlot.Hips]
        if (hipsBone != null) {
            solvePelvis(hipsBone, hipsPt, lHip, rHip, spinePt ?: neckPt, referenceHips, landmarkLegLength, outPose)
        }
        evaluateSkeletonGlobals(targetSkeleton, parentOf, topoOrder, outPose, curPos, curRot, curScale)

        // 2. Torso (Spine / Chest) + Head orientation.
        solveTorsoAndHead(
            lShoulder = lShoulder,
            rShoulder = rShoulder,
            spinePt = spinePt ?: hipsPt,
            neckPt = neckPt,
            headPt = headPt,
            headLeft = rotateOptional(frame.headLeft, yawQuat),
            headForward = rotateOptional(frame.headForward, yawQuat),
            outPose = outPose,
        )
        evaluateSkeletonGlobals(targetSkeleton, parentOf, topoOrder, outPose, curPos, curRot, curScale)

        // 3. Arms & legs in topological upper -> lower order.
        solveAllLimbs(frame, yawQuat, lShoulder, rShoulder, lHip, rHip, outPose)

        // 4. Optional ground floor pinning so feet rest cleanly on groundFloorY.
        val floorY = config.groundFloorY
        if (floorY != null && hipsBone != null) {
            applyFloorClamp(hipsBone, floorY, outPose)
        }
    }

    @Suppress("LongParameterList")
    private fun solveAllLimbs(
        frame: HumanoidLandmarkFrame,
        yawQuat: Quat,
        lShoulder: Vec3f?,
        rShoulder: Vec3f?,
        lHip: Vec3f?,
        rHip: Vec3f?,
        outPose: AnimationPose,
    ) {
        val armPole = Vec3f(-bindTorsoFront.x, -bindTorsoFront.y, -bindTorsoFront.z)
        solveArmOrLeg(
            upperSlot = RigSlot.LeftUpperArm,
            lowerSlot = RigSlot.LeftLowerArm,
            endSlot = RigSlot.LeftHand,
            pStart = lShoulder,
            pMid = alignedPoint(frame, RigSlot.LeftLowerArm, yawQuat),
            pEnd = alignedPoint(frame, RigSlot.LeftHand, yawQuat),
            bindPoleHint = armPole,
            outPose = outPose,
        )
        solveArmOrLeg(
            upperSlot = RigSlot.RightUpperArm,
            lowerSlot = RigSlot.RightLowerArm,
            endSlot = RigSlot.RightHand,
            pStart = rShoulder,
            pMid = alignedPoint(frame, RigSlot.RightLowerArm, yawQuat),
            pEnd = alignedPoint(frame, RigSlot.RightHand, yawQuat),
            bindPoleHint = armPole,
            outPose = outPose,
        )
        solveArmOrLeg(
            upperSlot = RigSlot.LeftUpperLeg,
            lowerSlot = RigSlot.LeftLowerLeg,
            endSlot = RigSlot.LeftFoot,
            pStart = lHip,
            pMid = alignedPoint(frame, RigSlot.LeftLowerLeg, yawQuat),
            pEnd = alignedPoint(frame, RigSlot.LeftFoot, yawQuat),
            bindPoleHint = bindPelvisFront,
            outPose = outPose,
        )
        solveArmOrLeg(
            upperSlot = RigSlot.RightUpperLeg,
            lowerSlot = RigSlot.RightLowerLeg,
            endSlot = RigSlot.RightFoot,
            pStart = rHip,
            pMid = alignedPoint(frame, RigSlot.RightLowerLeg, yawQuat),
            pEnd = alignedPoint(frame, RigSlot.RightFoot, yawQuat),
            bindPoleHint = bindPelvisFront,
            outPose = outPose,
        )
    }

    /**
     * Converts an ordered sequence of [HumanoidLandmarkFrame]s into a smooth, ready-to-play
     * [AnimationClip] bound directly to [targetSkeleton].
     *
     * @param frames Non-empty sequence of landmark frames with non-decreasing timestamps.
     * @param clipName Human-readable clip name attached to the output [AnimationClip].
     * @return Baked [AnimationClip] targeting all matched bones in [profileMatch].
     */
    fun buildClip(
        frames: List<HumanoidLandmarkFrame>,
        clipName: String = "landmark_mocap",
    ): AnimationClip {
        require(frames.isNotEmpty()) { "PoseLandmarkSolver.buildClip requires at least one frame." }
        val yawAlign = if (config.alignInitialFacingToTarget) computeInitialYawAlignment(frames.first()) else 0f
        val yawQuat = buildYawQuat(yawAlign)
        val firstFrame = frames.first()
        val refHips = alignedPoint(firstFrame, RigSlot.Hips, yawQuat)
            ?: pairMidpoint(
                alignedPoint(firstFrame, RigSlot.LeftUpperLeg, yawQuat),
                alignedPoint(firstFrame, RigSlot.RightUpperLeg, yawQuat),
            )
        val landmarkLegLen = measureLandmarkLegLength(frames, yawQuat)

        val activeBones = slots.values.distinct().sorted()
        val hipsBone = slots[RigSlot.Hips]
        val frameCount = frames.size
        val times = FloatArray(frameCount) { i ->
            val t = frames[i].timestampSeconds - frames.first().timestampSeconds
            if (i > 0) maxOf(t, 0f) else 0f
        }
        // Guarantee strictly increasing timestamps for AnimationSampler binary search.
        for (i in 1 until frameCount) {
            if (times[i] <= times[i - 1]) times[i] = times[i - 1] + MIN_FRAME_DT
        }

        val rotBuffers = Array(activeBones.size) { FloatArray(frameCount * QUAT_FLOATS) }
        val hipsTransBuffer = if (hipsBone != null) FloatArray(frameCount * VEC_FLOATS) else null
        val alpha = config.smoothingAlpha.coerceIn(MIN_SMOOTH_ALPHA, 1f)
        val pose = AnimationPose(targetSkeleton)

        for (f in 0 until frameCount) {
            solveFrame(frames[f], pose, yawAlign, refHips, landmarkLegLen)
            recordSmoothedFrameChannels(pose, activeBones, hipsBone, rotBuffers, hipsTransBuffer, f, alpha, qA, qB, qC)
        }

        val channels = ArrayList<AnimationChannel>(activeBones.size + 1)
        if (hipsBone != null && hipsTransBuffer != null) {
            channels += AnimationChannel(
                targetBone = hipsBone,
                property = AnimationProperty.Translation,
                sampler = AnimationSampler(times.copyOf(), hipsTransBuffer, VEC_FLOATS),
            )
        }
        for (idx in activeBones.indices) {
            channels += AnimationChannel(
                targetBone = activeBones[idx],
                property = AnimationProperty.Rotation,
                sampler = AnimationSampler(times.copyOf(), rotBuffers[idx], QUAT_FLOATS),
            )
        }
        return AnimationClip(name = clipName, channels = channels)
    }

    @Suppress("LongParameterList")
    private fun solvePelvis(
        hipsBone: Int,
        hipsPt: Vec3f?,
        lHip: Vec3f?,
        rHip: Vec3f?,
        upPt: Vec3f?,
        refHips: Vec3f?,
        landmarkLegLength: Float?,
        outPose: AnimationPose,
    ) {
        val hasHipsSides = lHip != null && rHip != null
        val hasVertical = upPt != null && hipsPt != null
        if (hasHipsSides && hasVertical && buildAnatomicalBasis(lHip, rHip, hipsPt, upPt, qA, vZ)) {
            SplineIkMath.multiplyQuatInto(bindPelvisBasisInv, qA, qB)
            IkPoseWorkspace.readQuat(bindRot, hipsBone, qC)
            SplineIkMath.multiplyQuatInto(qC, qB, qD)
            writeTargetGlobalRotation(hipsBone, qD, outPose)
        }
        val canTranslate = hipsPt != null && refHips != null && config.hipTranslationScale != 0f
        if (canTranslate) {
            val autoScale = if (config.autoScaleHipsTranslation && landmarkLegLength != null && landmarkLegLength > MIN_SEG_LEN) {
                (targetLegLength / landmarkLegLength).coerceIn(MIN_SCALE, MAX_SCALE)
            } else {
                1f
            }
            val scale = autoScale * config.hipTranslationScale
            IkPoseWorkspace.readVec(bindPos, hipsBone, vA)
            vB.set(
                vA.x + (hipsPt.x - refHips.x) * scale,
                vA.y + (hipsPt.y - refHips.y) * scale,
                vA.z + (hipsPt.z - refHips.z) * scale,
            )
            writeTargetGlobalTranslation(hipsBone, vB, outPose)
        }
    }

    @Suppress("LongParameterList")
    private fun solveTorsoAndHead(
        lShoulder: Vec3f?,
        rShoulder: Vec3f?,
        spinePt: Vec3f?,
        neckPt: Vec3f?,
        headPt: Vec3f?,
        headLeft: Vec3f?,
        headForward: Vec3f?,
        outPose: AnimationPose,
    ) {
        val torsoDelta = Quat(0f, 0f, 0f, 1f)
        val hasShoulders = lShoulder != null && rShoulder != null
        val hasTorsoAxis = spinePt != null && neckPt != null
        if (hasShoulders && hasTorsoAxis && buildAnatomicalBasis(lShoulder, rShoulder, spinePt, neckPt, qA, vZ)) {
            SplineIkMath.multiplyQuatInto(bindTorsoBasisInv, qA, torsoDelta)
            IkPoseWorkspace.normalizeQuatInPlace(torsoDelta)
            applyTorsoDelta(torsoDelta, outPose)
        }
        solveHeadRelativeToTorso(torsoDelta, neckPt, headPt, headLeft, headForward, outPose)
    }

    private fun applyTorsoDelta(torsoDelta: Quat, outPose: AnimationPose) {
        val spineBone = slots[RigSlot.Spine]
        val chestBone = slots[RigSlot.Chest]
        if (spineBone != null && chestBone != null) {
            IkPoseWorkspace.readQuat(bindRot, spineBone, qC)
            IkPoseWorkspace.setQuat(qD, 0f, 0f, 0f, 1f)
            IkPoseWorkspace.slerpInto(qD, torsoDelta, HALF_TORSO_WEIGHT, qA)
            SplineIkMath.multiplyQuatInto(qC, qA, qD)
            writeTargetGlobalRotation(spineBone, qD, outPose)
            evaluateSkeletonGlobals(targetSkeleton, parentOf, topoOrder, outPose, curPos, curRot, curScale)

            IkPoseWorkspace.readQuat(bindRot, chestBone, qC)
            SplineIkMath.multiplyQuatInto(qC, torsoDelta, qD)
            writeTargetGlobalRotation(chestBone, qD, outPose)
            return
        }
        val targetBone = spineBone ?: chestBone ?: return
        IkPoseWorkspace.readQuat(bindRot, targetBone, qC)
        SplineIkMath.multiplyQuatInto(qC, torsoDelta, qD)
        writeTargetGlobalRotation(targetBone, qD, outPose)
    }

    @Suppress("LongParameterList")
    private fun solveHeadRelativeToTorso(
        torsoDelta: Quat,
        neckPt: Vec3f?,
        headPt: Vec3f?,
        headLeft: Vec3f?,
        headForward: Vec3f?,
        outPose: AnimationPose,
    ) {
        val headBone = slots[RigSlot.Head] ?: return
        evaluateSkeletonGlobals(targetSkeleton, parentOf, topoOrder, outPose, curPos, curRot, curScale)
        val solvedFromBasis = headLeft != null && headForward != null &&
            solveHeadFromBasis(headBone, torsoDelta, headLeft, headForward, outPose)
        if (!solvedFromBasis && neckPt != null && headPt != null) {
            solveHeadFromDirection(headBone, torsoDelta, neckPt, headPt, outPose)
        }
    }

    private fun solveHeadFromBasis(
        headBone: Int,
        torsoDelta: Quat,
        headLeft: Vec3f,
        headForward: Vec3f,
        outPose: AnimationPose,
    ): Boolean {
        if (!buildHeadBasis(headLeft, headForward, qA)) return false
        SplineIkMath.multiplyQuatInto(bindTorsoBasisInv, qA, qB)
        IkPoseWorkspace.setConjugate(torsoDelta, qParentInv)
        SplineIkMath.multiplyQuatInto(qParentInv, qB, qC)
        IkPoseWorkspace.scaleQuatAngleInPlace(qC, 1f, config.maxHeadAngleRadians)
        SplineIkMath.multiplyQuatInto(torsoDelta, qC, qD)
        IkPoseWorkspace.readQuat(bindRot, headBone, qB)
        SplineIkMath.multiplyQuatInto(qB, qD, qC)
        writeTargetGlobalRotation(headBone, qC, outPose)
        return true
    }

    private fun solveHeadFromDirection(
        headBone: Int,
        torsoDelta: Quat,
        neckPt: Vec3f,
        headPt: Vec3f,
        outPose: AnimationPose,
    ) {
        val neckBone = slots[RigSlot.Neck]
        val refOrigin = if (neckBone != null) bindPosVec(neckBone) else bindPosVec(parentOf[headBone].coerceAtLeast(0))
        val bindHeadDir = Vec3f()
        val bindLen = IkPoseWorkspace.normalizeDelta(refOrigin, bindPosVec(headBone), bindHeadDir)
        val curDir = Vec3f()
        val curLen = IkPoseWorkspace.normalizeDelta(neckPt, headPt, curDir)
        if (bindLen > MIN_SEG_LEN && curLen > MIN_SEG_LEN) {
            val torsoHeadDir = Vec3f()
            SplineIkMath.rotateInto(torsoDelta, bindHeadDir, torsoHeadDir)
            SplineIkMath.fromToQuat(torsoHeadDir, curDir, bindTorsoFront, qA)
            IkPoseWorkspace.scaleQuatAngleInPlace(qA, 1f, config.maxHeadAngleRadians)
            SplineIkMath.multiplyQuatInto(torsoDelta, qA, qD)
            IkPoseWorkspace.readQuat(bindRot, headBone, qB)
            SplineIkMath.multiplyQuatInto(qB, qD, qC)
            writeTargetGlobalRotation(headBone, qC, outPose)
        }
    }

    @Suppress("LongParameterList")
    private fun solveArmOrLeg(
        upperSlot: RigSlot,
        lowerSlot: RigSlot,
        endSlot: RigSlot,
        pStart: Vec3f?,
        pMid: Vec3f?,
        pEnd: Vec3f?,
        bindPoleHint: Vec3f,
        outPose: AnimationPose,
    ) {
        val upperBone = slots[upperSlot]
        val lowerBone = slots[lowerSlot]
        val endBone = slots[endSlot]
        val hasBones = upperBone != null && lowerBone != null && endBone != null
        val hasPoints = pStart != null && pMid != null
        if (!hasBones || !hasPoints) return

        val bindUpperDir = Vec3f()
        val bindLowerDir = Vec3f()
        val bindUpperLen = IkPoseWorkspace.normalizeDelta(bindPosVec(upperBone), bindPosVec(lowerBone), bindUpperDir)
        val bindLowerLen = IkPoseWorkspace.normalizeDelta(bindPosVec(lowerBone), bindPosVec(endBone), bindLowerDir)
        val desiredUpperDir = Vec3f()
        val desiredUpperLen = IkPoseWorkspace.normalizeDelta(pStart, pMid, desiredUpperDir)
        if (bindUpperLen <= MIN_SEG_LEN || desiredUpperLen <= MIN_SEG_LEN) return

        solveUpperLimbBone(upperBone, bindUpperDir, desiredUpperDir, pMid, pEnd, bindPoleHint, outPose)
        if (pEnd != null && bindLowerLen > MIN_SEG_LEN) {
            solveLowerLimbBone(upperBone, lowerBone, bindLowerDir, desiredUpperDir, pMid, pEnd, outPose)
        }
    }

    @Suppress("LongParameterList")
    private fun solveUpperLimbBone(
        upperBone: Int,
        bindUpperDir: Vec3f,
        desiredUpperDir: Vec3f,
        pMid: Vec3f,
        pEnd: Vec3f?,
        bindPoleHint: Vec3f,
        outPose: AnimationPose,
    ) {
        SplineIkMath.fromToQuat(bindUpperDir, desiredUpperDir, bindPoleHint, qA)
        IkPoseWorkspace.readQuat(bindRot, upperBone, qB)
        SplineIkMath.multiplyQuatInto(qB, qA, qC)
        if (pEnd != null) {
            val desiredLowerDir = Vec3f()
            if (IkPoseWorkspace.normalizeDelta(pMid, pEnd, desiredLowerDir) > MIN_SEG_LEN) {
                applyLimbBendTwist(bindUpperDir, desiredUpperDir, desiredLowerDir, bindPoleHint, qA, qC)
            }
        }
        writeTargetGlobalRotation(upperBone, qC, outPose)
        evaluateSkeletonGlobals(targetSkeleton, parentOf, topoOrder, outPose, curPos, curRot, curScale)
    }

    @Suppress("LongParameterList")
    private fun solveLowerLimbBone(
        upperBone: Int,
        lowerBone: Int,
        bindLowerDir: Vec3f,
        desiredUpperDir: Vec3f,
        pMid: Vec3f,
        pEnd: Vec3f,
        outPose: AnimationPose,
    ) {
        val desiredLowerDir = Vec3f()
        if (IkPoseWorkspace.normalizeDelta(pMid, pEnd, desiredLowerDir) <= MIN_SEG_LEN) return

        IkPoseWorkspace.readQuat(curRot, upperBone, qA)
        IkPoseWorkspace.readQuat(bindRot, upperBone, qB)
        IkPoseWorkspace.setConjugate(qB, qParentInv)
        SplineIkMath.multiplyQuatInto(qParentInv, qA, qC)

        SplineIkMath.rotateInto(qC, bindLowerDir, vA)
        SplineIkMath.fromToQuat(vA, desiredLowerDir, desiredUpperDir, qD)

        IkPoseWorkspace.readQuat(bindRot, lowerBone, qB)
        SplineIkMath.multiplyQuatInto(qB, qC, qA)
        SplineIkMath.multiplyQuatInto(qA, qD, qB)
        writeTargetGlobalRotation(lowerBone, qB, outPose)
        evaluateSkeletonGlobals(targetSkeleton, parentOf, topoOrder, outPose, curPos, curRot, curScale)
    }

    private fun applyFloorClamp(hipsBone: Int, floorY: Float, outPose: AnimationPose) {
        evaluateSkeletonGlobals(targetSkeleton, parentOf, topoOrder, outPose, curPos, curRot, curScale)
        val lFoot = slots[RigSlot.LeftFoot]
        val rFoot = slots[RigSlot.RightFoot]
        var minFootY = Float.POSITIVE_INFINITY
        if (lFoot != null) minFootY = minOf(minFootY, curPos[lFoot * VEC_FLOATS + 1])
        if (rFoot != null) minFootY = minOf(minFootY, curPos[rFoot * VEC_FLOATS + 1])
        if (!minFootY.isFinite()) return

        val shiftY = floorY - minFootY
        IkPoseWorkspace.readVec(curPos, hipsBone, vA)
        vA.y += shiftY
        writeTargetGlobalTranslation(hipsBone, vA, outPose)
    }

    private fun writeTargetGlobalRotation(boneIdx: Int, desiredGlobalRot: Quat, outPose: AnimationPose) {
        IkPoseWorkspace.normalizeQuatInPlace(desiredGlobalRot)
        val parent = parentOf[boneIdx]
        if (parent == NO_BONE) {
            IkPoseWorkspace.writeQuat(outPose.rotation, boneIdx, desiredGlobalRot)
            return
        }
        IkPoseWorkspace.readQuat(curRot, parent, qParent)
        IkPoseWorkspace.setConjugate(qParent, qParentInv)
        SplineIkMath.multiplyQuatInto(desiredGlobalRot, qParentInv, qParent)
        IkPoseWorkspace.normalizeQuatInPlace(qParent)
        IkPoseWorkspace.writeQuat(outPose.rotation, boneIdx, qParent)
    }

    private fun writeTargetGlobalTranslation(boneIdx: Int, desiredGlobalPos: Vec3f, outPose: AnimationPose) {
        val parent = parentOf[boneIdx]
        if (parent == NO_BONE) {
            IkPoseWorkspace.writeVec(outPose.translation, boneIdx, desiredGlobalPos)
            return
        }
        IkPoseWorkspace.readVec(curPos, parent, vX)
        IkPoseWorkspace.readQuat(curRot, parent, qParent)
        IkPoseWorkspace.readVec(curScale, parent, vY)
        IkPoseWorkspace.setConjugate(qParent, qParentInv)
        vZ.set(desiredGlobalPos.x - vX.x, desiredGlobalPos.y - vX.y, desiredGlobalPos.z - vX.z)
        SplineIkMath.rotateInto(qParentInv, vZ, vX)
        vX.set(
            SplineIkMath.safeDivide(vX.x, vY.x),
            SplineIkMath.safeDivide(vX.y, vY.y),
            SplineIkMath.safeDivide(vX.z, vY.z),
        )
        IkPoseWorkspace.writeVec(outPose.translation, boneIdx, vX)
    }

    private fun firstBone(rawSlots: Map<RigSlot, Int>, vararg candidates: RigSlot): Int? =
        candidates.firstNotNullOfOrNull { rawSlots[it] }

    private fun resolveCanonicalSlots(rawSlots: Map<RigSlot, Int>): Map<RigSlot, Int> {
        val expectedFwd = config.targetForward ?: return rawSlots
        val lBone = firstBone(rawSlots, RigSlot.LeftUpperLeg, RigSlot.LeftUpperArm)
        val rBone = firstBone(rawSlots, RigSlot.RightUpperLeg, RigSlot.RightUpperArm)
        val hipsBone = rawSlots[RigSlot.Hips]
        val upBone = firstBone(rawSlots, RigSlot.Spine, RigSlot.Chest, RigSlot.Neck, RigSlot.Head)
        val hasSides = lBone != null && rBone != null
        val hasSpine = hipsBone != null && upBone != null
        val derivedFront = Vec3f()
        val hasValidBasis = hasSides && hasSpine &&
            buildAnatomicalBasis(bindPosVec(lBone), bindPosVec(rBone), bindPosVec(hipsBone), bindPosVec(upBone), qA, derivedFront)
        val isMirrored = hasValidBasis &&
            (derivedFront.x * expectedFwd.x + derivedFront.y * expectedFwd.y + derivedFront.z * expectedFwd.z) < 0f
        return if (isMirrored) {
            rawSlots.entries.associate { (slot, boneIdx) -> (LEFT_RIGHT_MIRROR_MAP[slot] ?: slot) to boneIdx }
        } else {
            rawSlots
        }
    }

    private fun initBindAnatomicalBases() {
        initBindPelvisBasis()
        initBindTorsoBasis()
    }

    private fun initBindPelvisBasis() {
        val hips = slots[RigSlot.Hips]
        val lHip = slots[RigSlot.LeftUpperLeg]
        val rHip = slots[RigSlot.RightUpperLeg]
        val spine = slots[RigSlot.Spine] ?: slots[RigSlot.Chest] ?: slots[RigSlot.Head]
        val hasSides = lHip != null && rHip != null
        val hasAxis = hips != null && spine != null
        if (hasSides && hasAxis &&
            buildAnatomicalBasis(bindPosVec(lHip), bindPosVec(rHip), bindPosVec(hips), bindPosVec(spine), qA, bindPelvisFront)
        ) {
            IkPoseWorkspace.setConjugate(qA, bindPelvisBasisInv)
        }
    }

    private fun initBindTorsoBasis() {
        val lSh = slots[RigSlot.LeftUpperArm]
        val rSh = slots[RigSlot.RightUpperArm]
        val neck = slots[RigSlot.Neck] ?: slots[RigSlot.Head]
        val torsoBase = slots[RigSlot.Spine] ?: slots[RigSlot.Hips]
        val hasSides = lSh != null && rSh != null
        val hasAxis = torsoBase != null && neck != null
        if (hasSides && hasAxis &&
            buildAnatomicalBasis(bindPosVec(lSh), bindPosVec(rSh), bindPosVec(torsoBase), bindPosVec(neck), qA, bindTorsoFront)
        ) {
            IkPoseWorkspace.setConjugate(qA, bindTorsoBasisInv)
        } else {
            bindTorsoFront.set(bindPelvisFront)
            bindTorsoBasisInv.set(bindPelvisBasisInv)
        }
    }

    /**
     * Computes the horizontal yaw rotation (radians around `+Y`) that aligns [firstFrame]'s facing
     * direction with [targetSkeleton]'s canonical bind-pose front vector.
     *
     * [buildClip] applies this automatically when [LandmarkSolveConfig.alignInitialFacingToTarget]
     * is `true`; real-time callers invoking [solveFrame] directly can compute it once from their
     * reference frame and pass it as `yawAlignmentRadians`.
     *
     * @param firstFrame Reference landmark frame establishing the subject's initial facing direction.
     * @return Yaw angle in radians around `+Y`, or `0f` if the frame lacks torso/hip landmarks.
     */
    fun computeInitialYawAlignment(firstFrame: HumanoidLandmarkFrame): Float {
        val lHip = firstFrame.positions[RigSlot.LeftUpperLeg] ?: firstFrame.positions[RigSlot.LeftUpperArm]
        val rHip = firstFrame.positions[RigSlot.RightUpperLeg] ?: firstFrame.positions[RigSlot.RightUpperArm]
        val up = firstFrame.positions[RigSlot.Neck] ?: firstFrame.positions[RigSlot.Spine] ?: firstFrame.positions[RigSlot.Head]
        val hasSides = lHip != null && rHip != null
        if (!hasSides || up == null) return 0f
        val hips = firstFrame.positions[RigSlot.Hips] ?: midpoint(lHip, rHip)
        val srcFront = Vec3f()
        return if (buildAnatomicalBasis(lHip, rHip, hips, up, qA, srcFront)) {
            atan2(bindPelvisFront.x, bindPelvisFront.z) - atan2(srcFront.x, srcFront.z)
        } else {
            0f
        }
    }

    private fun measureTargetLegLength(): Float {
        val lUpper = slots[RigSlot.LeftUpperLeg]
        val lLower = slots[RigSlot.LeftLowerLeg]
        val lFoot = slots[RigSlot.LeftFoot]
        if (lUpper != null && lLower != null && lFoot != null) {
            val len = IkPoseWorkspace.distanceBetween(bindPosVec(lUpper), bindPosVec(lLower)) +
                IkPoseWorkspace.distanceBetween(bindPosVec(lLower), bindPosVec(lFoot))
            if (len > MIN_SEG_LEN) return len
        }
        return 1f
    }

    private fun measureLandmarkLegLength(frames: List<HumanoidLandmarkFrame>, yawQuat: Quat): Float? =
        frames.firstNotNullOfOrNull { frame -> measureFrameLegLength(frame, yawQuat) }

    private fun measureFrameLegLength(frame: HumanoidLandmarkFrame, yawQuat: Quat): Float? {
        val hip = alignedPoint(frame, RigSlot.LeftUpperLeg, yawQuat)
        val knee = alignedPoint(frame, RigSlot.LeftLowerLeg, yawQuat)
        val ankle = alignedPoint(frame, RigSlot.LeftFoot, yawQuat)
        val hasAll = hip != null && knee != null && ankle != null
        val len = if (hasAll) {
            IkPoseWorkspace.distanceBetween(hip, knee) + IkPoseWorkspace.distanceBetween(knee, ankle)
        } else {
            0f
        }
        return if (len > MIN_SEG_LEN) len else null
    }

    private fun alignedPoint(frame: HumanoidLandmarkFrame, slot: RigSlot, yawQuat: Quat): Vec3f? {
        val conf = frame.confidences[slot] ?: 1f
        val raw = if (conf >= config.minConfidence) frame.positions[slot] else null
        return raw?.let { Vec3f().also { out -> SplineIkMath.rotateInto(yawQuat, it, out) } }
    }

    private fun bindPosVec(boneIdx: Int): Vec3f =
        Vec3f(bindPos[boneIdx * VEC_FLOATS], bindPos[boneIdx * VEC_FLOATS + 1], bindPos[boneIdx * VEC_FLOATS + 2])
}

@Suppress("LongParameterList")
private fun recordSmoothedFrameChannels(
    pose: AnimationPose,
    activeBones: List<Int>,
    hipsBone: Int?,
    rotBuffers: Array<FloatArray>,
    hipsTransBuffer: FloatArray?,
    frameIdx: Int,
    alpha: Float,
    qA: Quat,
    qB: Quat,
    qC: Quat,
) {
    for (i in activeBones.indices) {
        val bone = activeBones[i]
        val buf = rotBuffers[i]
        IkPoseWorkspace.readQuat(pose.rotation, bone, qA)
        IkPoseWorkspace.normalizeQuatInPlace(qA)
        if (frameIdx > 0 && alpha < 1f) {
            IkPoseWorkspace.readQuat(buf, frameIdx - 1, qB)
            IkPoseWorkspace.slerpInto(qB, qA, alpha, qC)
            qA.set(qC)
        }
        if (frameIdx > 0) {
            IkPoseWorkspace.readQuat(buf, frameIdx - 1, qB)
            val dot = qB.x * qA.x + qB.y * qA.y + qB.z * qA.z + qB.w * qA.w
            if (dot < 0f) IkPoseWorkspace.setQuat(qA, -qA.x, -qA.y, -qA.z, -qA.w)
        }
        IkPoseWorkspace.writeQuat(buf, frameIdx, qA)
    }
    if (hipsBone != null && hipsTransBuffer != null) {
        val srcBase = hipsBone * VEC_FLOATS
        val dstBase = frameIdx * VEC_FLOATS
        var tx = pose.translation[srcBase]
        var ty = pose.translation[srcBase + 1]
        var tz = pose.translation[srcBase + 2]
        if (frameIdx > 0 && alpha < 1f) {
            val pBase = (frameIdx - 1) * VEC_FLOATS
            tx = hipsTransBuffer[pBase] + (tx - hipsTransBuffer[pBase]) * alpha
            ty = hipsTransBuffer[pBase + 1] + (ty - hipsTransBuffer[pBase + 1]) * alpha
            tz = hipsTransBuffer[pBase + 2] + (tz - hipsTransBuffer[pBase + 2]) * alpha
        }
        hipsTransBuffer[dstBase] = tx
        hipsTransBuffer[dstBase + 1] = ty
        hipsTransBuffer[dstBase + 2] = tz
    }
}

@Suppress("LongParameterList")
private fun applyLimbBendTwist(
    bindUpperDir: Vec3f,
    desiredUpperDir: Vec3f,
    desiredLowerDir: Vec3f,
    bindPoleHint: Vec3f,
    swingQuat: Quat,
    inOutUpperGlobalRot: Quat,
) {
    val diff = Vec3f(
        desiredUpperDir.x - desiredLowerDir.x,
        desiredUpperDir.y - desiredLowerDir.y,
        desiredUpperDir.z - desiredLowerDir.z,
    )
    val desiredPole = Vec3f()
    val bindPole = Vec3f()
    val hasBend = IkPoseWorkspace.projectPerpendicularUnit(diff, desiredUpperDir, desiredPole, BEND_PLANE_EPS)
    val hasBindPole = hasBend && IkPoseWorkspace.projectPerpendicularUnit(bindPoleHint, bindUpperDir, bindPole)
    if (!hasBindPole) return

    val curPole = Vec3f()
    SplineIkMath.rotateInto(swingQuat, bindPole, curPole)
    if (IkPoseWorkspace.projectPerpendicularUnit(curPole, desiredUpperDir, curPole)) {
        val dot = (curPole.x * desiredPole.x + curPole.y * desiredPole.y + curPole.z * desiredPole.z).coerceIn(-1f, 1f)
        val cross = Vec3f()
        IkPoseWorkspace.crossInto(curPole, desiredPole, cross)
        val sinVal = cross.x * desiredUpperDir.x + cross.y * desiredUpperDir.y + cross.z * desiredUpperDir.z
        val half = atan2(sinVal, dot) * 0.5f
        val s = sin(half)
        val twist = Quat(desiredUpperDir.x * s, desiredUpperDir.y * s, desiredUpperDir.z * s, cos(half))
        val out = Quat()
        SplineIkMath.multiplyQuatInto(inOutUpperGlobalRot, twist, out)
        IkPoseWorkspace.normalizeQuatInPlace(out)
        inOutUpperGlobalRot.set(out)
    }
}

@Suppress("LongParameterList")
private fun evaluateSkeletonGlobals(
    skeleton: Skeleton,
    parentOf: IntArray,
    topoOrder: IntArray,
    pose: AnimationPose,
    outPos: FloatArray,
    outRot: FloatArray,
    outScale: FloatArray,
) {
    val localPos = Vec3f()
    val localScale = Vec3f()
    val localRot = Quat()
    val pPos = Vec3f()
    val pScale = Vec3f()
    val pRot = Quat()
    val tmpA = Vec3f()
    val tmpB = Vec3f()
    val tmpC = Vec3f()
    val tmpQ = Quat()

    for (i in topoOrder.indices) {
        val boneIdx = topoOrder[i]
        val baked = skeleton.bones[boneIdx].matrix
        if (baked != null) {
            SplineIkMath.decomposeBakedMatrix(baked, localPos, localRot, localScale, tmpA, tmpB, tmpC)
        } else {
            val vBase = boneIdx * VEC_FLOATS
            localPos.set(pose.translation[vBase], pose.translation[vBase + 1], pose.translation[vBase + 2])
            localScale.set(pose.scale[vBase], pose.scale[vBase + 1], pose.scale[vBase + 2])
            IkPoseWorkspace.readQuat(pose.rotation, boneIdx, localRot)
            IkPoseWorkspace.normalizeQuatInPlace(localRot)
        }
        val parent = parentOf[boneIdx]
        if (parent == NO_BONE) {
            IkPoseWorkspace.writeVec(outPos, boneIdx, localPos)
            IkPoseWorkspace.writeQuat(outRot, boneIdx, localRot)
            IkPoseWorkspace.writeVec(outScale, boneIdx, localScale)
        } else {
            IkPoseWorkspace.readVec(outPos, parent, pPos)
            IkPoseWorkspace.readQuat(outRot, parent, pRot)
            IkPoseWorkspace.readVec(outScale, parent, pScale)
            tmpA.set(localPos.x * pScale.x, localPos.y * pScale.y, localPos.z * pScale.z)
            SplineIkMath.rotateInto(pRot, tmpA, tmpB)
            localPos.set(pPos.x + tmpB.x, pPos.y + tmpB.y, pPos.z + tmpB.z)
            SplineIkMath.multiplyQuatInto(localRot, pRot, tmpQ)
            IkPoseWorkspace.normalizeQuatInPlace(tmpQ)
            localScale.set(pScale.x * localScale.x, pScale.y * localScale.y, pScale.z * localScale.z)
            IkPoseWorkspace.writeVec(outPos, boneIdx, localPos)
            IkPoseWorkspace.writeQuat(outRot, boneIdx, tmpQ)
            IkPoseWorkspace.writeVec(outScale, boneIdx, localScale)
        }
    }
}

private fun rotateOptional(v: Vec3f?, rot: Quat): Vec3f? =
    v?.let { Vec3f().also { out -> SplineIkMath.rotateInto(rot, it, out) } }

private fun lerpPair(a: Vec3f?, b: Vec3f?, t: Float): Vec3f? =
    if (a != null && b != null) lerpVec(a, b, t) else null

/**
 * Builds a right-handed orthonormal anatomical basis where `colX` points anatomical left
 * (`leftPt - rightPt`), `colY` points anatomical up (`upPt - basePt` orthogonalized), and `colZ`
 * points anatomical front (`colX x colY`).
 */
private fun buildAnatomicalBasis(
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

private fun buildHeadBasis(headLeft: Vec3f, headForward: Vec3f, outQuat: Quat): Boolean {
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

private fun buildYawQuat(yawRadians: Float): Quat {
    if (abs(yawRadians) <= SplineIkMath.EPSILON) return Quat(0f, 0f, 0f, 1f)
    val half = yawRadians * 0.5f
    return Quat(0f, sin(half), 0f, cos(half))
}

private fun midpoint(a: Vec3f, b: Vec3f): Vec3f =
    Vec3f((a.x + b.x) * 0.5f, (a.y + b.y) * 0.5f, (a.z + b.z) * 0.5f)

private fun pairMidpoint(a: Vec3f?, b: Vec3f?): Vec3f? =
    if (a != null && b != null) midpoint(a, b) else null

private fun lerpVec(a: Vec3f, b: Vec3f, t: Float): Vec3f =
    Vec3f(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t)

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

private const val NO_BONE = -1
private const val VEC_FLOATS = 3
private const val QUAT_FLOATS = 4
private const val MIN_SEG_LEN = 1e-4f
private const val BEND_PLANE_EPS = 0.08f
private const val SPINE_LERP = 0.38f
private const val CHEST_LERP = 0.72f
private const val HALF_TORSO_WEIGHT = 0.5f
private const val MIN_FRAME_DT = 1e-3f
private const val MIN_SMOOTH_ALPHA = 0.01f
private const val MIN_SCALE = 0.1f
private const val MAX_SCALE = 10f
private const val DEFAULT_MAX_HEAD_RADIANS = 0.75f
