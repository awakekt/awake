/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.showcase.examples

import com.awakekt.awake.core.animation.AnimationPose
import com.awakekt.awake.core.animation.BoneAxis
import com.awakekt.awake.core.animation.CcdIkConfig
import com.awakekt.awake.core.animation.CcdIkSolver
import com.awakekt.awake.core.animation.FabrikIkConfig
import com.awakekt.awake.core.animation.FabrikIkSolver
import com.awakekt.awake.core.animation.FootPlacementConfig
import com.awakekt.awake.core.animation.FootPlacementSolver
import com.awakekt.awake.core.animation.FootTarget
import com.awakekt.awake.core.animation.IkJointConstraint
import com.awakekt.awake.core.animation.LookAtIkConfig
import com.awakekt.awake.core.animation.LookAtIkSolver
import com.awakekt.awake.core.animation.Skin
import com.awakekt.awake.core.animation.SplineIkConfig
import com.awakekt.awake.core.animation.SplineIkSolver
import com.awakekt.awake.core.animation.SplineStretchMode
import com.awakekt.awake.core.animation.TwoBoneIkSolver
import com.awakekt.awake.core.geometry.MeshTopologyReport
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.World
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.mesh.Mesh
import com.awakekt.awake.render.passes.uniforms.RenderDebugView
import com.awakekt.awake.render.renderer.LineSegment
import com.awakekt.awake.render.renderer.SkinnedUniformLayout
import com.awakekt.awake.render.renderer.createMaterial
import com.awakekt.awake.scene.binding.Scene
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.rendering.animation.SkinnedPose
import com.awakekt.awake.scene.rendering.debug.debugSettings
import com.awakekt.awake.scene.rendering.mesh.MeshRenderer
import com.awakekt.awake.scene.runtime.SceneAppLifecycleRuntime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class FkVsIkMeshPreset(val label: String, val meshAssetId: String) {
    Tube("Tube", "fk-ik-tube"),
    TubeLod("Tri LOD", "fk-ik-tube-lod"),
    TubeQuadLod("Quad LOD", "fk-ik-tube-quad-lod"),
    Ribbon("Ribbon", "fk-ik-ribbon"),
}

internal enum class FkVsIkSolverMode(val label: String) {
    SplineRibbon("Spline"),
    TwoBone("2-Bone"),
    Fabrik("FABRIK"),
    Ccd("CCD"),
    LookAt("Look-At"),
    FootPlacement("Foot IK"),
}

internal enum class FkVsIkMotionPreset(val label: String) {
    SBendTwist("S-Bend"),
    StretchSquash("Stretch"),
    Coil3D("3D Coil"),
}

internal enum class FkVsIkLayoutMode {
    SideBySide,
    FkOnly,
    IkOnly,
}

/**
 * Drives the side-by-side Segmented FK (left) vs. selectable IK solver (right) showcase:
 * [SplineIkSolver], [TwoBoneIkSolver], [FabrikIkSolver], constrained [CcdIkSolver],
 * [LookAtIkSolver], and bipedal [FootPlacementSolver], plus live `Skeleton.validate` /
 * `detectProfile` rig diagnostics, skin-preserving QEM LODs, and clean [MeshQuadrangulator] quad
 * wireframes.
 */
@Suppress("TooManyFunctions")
internal object FkVsIkExampleDriver {
    var solverMode: FkVsIkSolverMode = FkVsIkSolverMode.SplineRibbon
    var meshPreset: FkVsIkMeshPreset = FkVsIkMeshPreset.Tube
    var motionPreset: FkVsIkMotionPreset = FkVsIkMotionPreset.SBendTwist
    var stretchMode: SplineStretchMode = SplineStretchMode.StretchVolumePreserving
    var shadingView: RenderDebugView = RenderDebugView.Off
    var layoutMode: FkVsIkLayoutMode = FkVsIkLayoutMode.SideBySide
    var rigAuditPreset: FkVsIkRigAuditPreset = FkVsIkRigAuditPreset.ActiveRig
    var showWireframeOverlay: Boolean = true
    var showQuadWireframe: Boolean = false
    var showGuides: Boolean = true
    var showRigSkeletons: Boolean = true
    var playing: Boolean = true
    var phase: Float = 0.22f

    var isActive: Boolean = false
        private set

    var fkTipErrorMeters: Float = 0f
        private set

    var ikTipErrorMeters: Float = 0f
        private set

    var splineStretchRatio: Float = 1f
        private set

    var rigAuditReport: FkVsIkRigAuditReport = FkVsIkRigAudit.evaluate(
        FkVsIkRigAuditPreset.ActiveRig,
        FkVsIkRigBuilder.ribbonSkeleton,
        FkVsIkRigBuilder.ribbonSkin,
        FkVsIkRigBuilder.tubeGeometry,
    )
        private set

    /** Topology quality report of the active tube/LOD mesh. */
    val activeTopologyReport: MeshTopologyReport
        get() = when (meshPreset) {
            FkVsIkMeshPreset.TubeLod -> FkVsIkBipedAndQuadRig.tubeLodTopologyReport
            FkVsIkMeshPreset.TubeQuadLod -> FkVsIkBipedAndQuadRig.tubeQuadLodTopologyReport
            else -> FkVsIkBipedAndQuadRig.tubeTopologyReport
        }

    private const val SIDE_OFFSET_X = 1.75f
    private const val OFF_SCREEN_Y = -50f
    private const val CYCLE_SPEED = 0.22f
    private const val JOINT_COUNT = FkVsIkRigBuilder.JOINT_COUNT
    private const val MID_JOINT_INDEX = JOINT_COUNT / 2
    private const val BIPED_JOINTS = FkVsIkBipedAndQuadRig.BIPED_JOINT_COUNT
    private const val MATRIX_FLOATS = 16

    private val fkPose = AnimationPose(FkVsIkRigBuilder.fkSkeleton)
    private val ribbonPose = AnimationPose(FkVsIkRigBuilder.ribbonSkeleton)
    private val limbIkPose = AnimationPose(FkVsIkRigBuilder.fkSkeleton)
    private val twoBonePose = AnimationPose(FkVsIkRigBuilder.twoBoneSkeleton)
    private val bipedFkPose = AnimationPose(FkVsIkBipedAndQuadRig.bipedSkeleton)
    private val bipedIkPose = AnimationPose(FkVsIkBipedAndQuadRig.bipedSkeleton)
    internal val fkPalette = FloatArray(JOINT_COUNT * MATRIX_FLOATS)
    internal val ikPalette = FloatArray(JOINT_COUNT * MATRIX_FLOATS)

    private val splineSolvers: Map<SplineStretchMode, SplineIkSolver> = SplineStretchMode.entries.associateWith { mode ->
        SplineIkSolver(
            skeleton = FkVsIkRigBuilder.ribbonSkeleton,
            chain = FkVsIkRigBuilder.ribbonChain,
            config = SplineIkConfig(aimAxis = BoneAxis.PosY, upAxis = BoneAxis.PosZ, stretchMode = mode),
        )
    }

    internal val activeSplineSolver: SplineIkSolver
        get() = splineSolvers.getValue(stretchMode)

    private val twoBoneSolver = TwoBoneIkSolver.fromChain(FkVsIkRigBuilder.twoBoneSkeleton, FkVsIkRigBuilder.twoBoneChain)

    private val fabrikSolver = FabrikIkSolver(
        skeleton = FkVsIkRigBuilder.fkSkeleton,
        chain = FkVsIkRigBuilder.fkChain,
        config = FabrikIkConfig(maxIterations = 16, tolerance = 1e-3f, maxBendRadians = 0.85f),
    )

    private val ccdSolver = CcdIkSolver(
        skeleton = FkVsIkRigBuilder.fkSkeleton,
        chain = FkVsIkRigBuilder.fkChain,
        config = CcdIkConfig(maxIterations = 28, tolerance = 1e-3f, dampingFactor = 0.75f),
        constraints = List(JOINT_COUNT - 1) { idx ->
            if (idx == 0) {
                IkJointConstraint.Cone(maxAngleRadians = 1.0f)
            } else {
                IkJointConstraint.Hinge(axis = Vec3f(0f, 0f, 1f), minAngleRadians = 0f, maxAngleRadians = 0.72f)
            }
        },
    )

    private val lookAtSolver = LookAtIkSolver(
        skeleton = FkVsIkRigBuilder.fkSkeleton,
        chain = FkVsIkRigBuilder.fkChain,
        config = LookAtIkConfig(aimAxis = BoneAxis.PosY, maxAngleRadians = 1.35f),
    )

    private val footPlacementSolver = FootPlacementSolver(
        skeleton = FkVsIkBipedAndQuadRig.bipedSkeleton,
        hipsBone = FkVsIkBipedAndQuadRig.HIPS_BONE,
        leftLegChain = FkVsIkBipedAndQuadRig.leftLegChain,
        rightLegChain = FkVsIkBipedAndQuadRig.rightLegChain,
        config = FootPlacementConfig(maxPelvisDrop = 0.95f, maxFootLift = 0.95f, pelvisSmoothingRate = 0f),
    )

    internal val controlPoints = List(4) { Vec3f(0f, 0f, 0f) }
    private val controlTwists = FloatArray(4)
    internal val rootUp = Vec3f(0f, 0f, 1f)
    internal val limbTarget = Vec3f(0f, 2.5f, 0f)
    internal val limbPole = Vec3f(-1.35f, 2.25f, 0.6f)
    internal val lookAtTarget = Vec3f(1.8f, 4.6f, 0.8f)
    internal val leftFootTarget = FootTarget()
    internal val rightFootTarget = FootTarget()
    private val leftKneePole = Vec3f(-0.48f, 1.5f, 2.0f)
    private val rightKneePole = Vec3f(0.48f, 1.5f, 2.0f)
    internal val fkWorldJoints = List(JOINT_COUNT) { Vec3f(0f, 0f, 0f) }
    internal val ikWorldJoints = List(JOINT_COUNT) { Vec3f(0f, 0f, 0f) }
    internal val bipedFkWorld = List(BIPED_JOINTS) { Vec3f(0f, 0f, 0f) }
    internal val bipedIkWorld = List(BIPED_JOINTS) { Vec3f(0f, 0f, 0f) }
    private val overlayLines = ArrayList<LineSegment>(2048)

    // Scratch math objects reused every frame.
    private val scratchMat = Mat4()
    private val scratchDir = Vec3f(0f, 1f, 0f)
    private val scratchUp = Vec3f(0f, 0f, 1f)
    private val scratchRight = Vec3f(1f, 0f, 0f)
    private val scratchRot = Quat()
    private val scratchPrevRot = Quat()
    private val scratchInvPrevRot = Quat()
    private val scratchLocalRot = Quat()
    private val fkSegmentOffset = Vec3f(0f, FkVsIkRigBuilder.SEGMENT_LENGTH, 0f)
    private val fkRootOffset = Vec3f(0f, 0f, 0f)

    private var fkEntity: Entity? = null
    private var ikEntity: Entity? = null
    private var appliedMeshKey: Pair<FkVsIkMeshPreset, Boolean>? = null
    private var auditedKey: Triple<FkVsIkRigAuditPreset, FkVsIkSolverMode, FkVsIkMeshPreset>? = null
    internal var fkOriginX: Float = -SIDE_OFFSET_X
    internal var ikOriginX: Float = SIDE_OFFSET_X
    internal var slopeAngleRad: Float = 0f

    fun createTubeMesh(runtime: SceneAppLifecycleRuntime): Mesh =
        runtime.renderer.createMesh(FkVsIkRigBuilder.tubeGeometry)

    fun createTubeLodMesh(runtime: SceneAppLifecycleRuntime): Mesh =
        runtime.renderer.createMesh(FkVsIkBipedAndQuadRig.tubeLodGeometry)

    fun createTubeQuadLodMesh(runtime: SceneAppLifecycleRuntime): Mesh =
        runtime.renderer.createMesh(FkVsIkBipedAndQuadRig.tubeQuadLodGeometry)

    fun createRibbonMesh(runtime: SceneAppLifecycleRuntime): Mesh =
        runtime.renderer.createMesh(FkVsIkRigBuilder.ribbonGeometry)

    fun createBipedMesh(runtime: SceneAppLifecycleRuntime): Mesh =
        runtime.renderer.createMesh(FkVsIkBipedAndQuadRig.bipedGeometry)

    fun createMaterial(runtime: SceneAppLifecycleRuntime): Material =
        runtime.renderer.createMaterial(SkinnedUniformLayout)

    fun resetDefaults() {
        solverMode = FkVsIkSolverMode.SplineRibbon
        meshPreset = FkVsIkMeshPreset.Tube
        motionPreset = FkVsIkMotionPreset.SBendTwist
        stretchMode = SplineStretchMode.StretchVolumePreserving
        shadingView = RenderDebugView.Off
        layoutMode = FkVsIkLayoutMode.SideBySide
        rigAuditPreset = FkVsIkRigAuditPreset.ActiveRig
        showWireframeOverlay = true
        showQuadWireframe = false
        showGuides = true
        showRigSkeletons = true
        playing = true
        phase = 0.22f
        appliedMeshKey = null
        auditedKey = null
    }

    fun attach(instance: Scene, runtime: SceneAppLifecycleRuntime) {
        fkEntity = instance.roots.find { it.name == "fk-rig" }?.entity
        ikEntity = instance.roots.find { it.name == "ik-rig" }?.entity
        appliedMeshKey = null
        auditedKey = null
        isActive = true

        fkEntity?.let { runtime.world.add(it, SkinnedPose(fkPalette)) }
        ikEntity?.let { runtime.world.add(it, SkinnedPose(ikPalette)) }
        evaluateFrame(runtime, 0f)
    }

    fun detach(world: World) {
        isActive = false
        fkEntity = null
        ikEntity = null
        appliedMeshKey = null
        overlayLines.clear()
        val settings = world.debugSettings()
        settings.renderDebugView = RenderDebugView.Off
        settings.showWireframe = false
    }

    fun advance(runtime: SceneAppLifecycleRuntime, delta: Float) {
        if (!isActive) return
        if (playing) {
            phase = (phase + delta * CYCLE_SPEED) % 1f
        }
        evaluateFrame(runtime, delta)
    }

    fun debugOverlayLines(): List<LineSegment> = if (isActive) overlayLines else emptyList()

    fun refreshRigAudit(): FkVsIkRigAuditReport {
        val key = Triple(rigAuditPreset, solverMode, meshPreset)
        if (auditedKey != key) {
            val activeSkeleton = when (solverMode) {
                FkVsIkSolverMode.SplineRibbon -> FkVsIkRigBuilder.ribbonSkeleton
                FkVsIkSolverMode.FootPlacement -> FkVsIkBipedAndQuadRig.bipedSkeleton
                else -> FkVsIkRigBuilder.fkSkeleton
            }
            val activeSkin = when (solverMode) {
                FkVsIkSolverMode.SplineRibbon -> FkVsIkRigBuilder.ribbonSkin
                FkVsIkSolverMode.FootPlacement -> FkVsIkBipedAndQuadRig.bipedSkin
                else -> FkVsIkRigBuilder.fkSkin
            }
            val geometry = when {
                solverMode == FkVsIkSolverMode.FootPlacement -> FkVsIkBipedAndQuadRig.bipedGeometry
                meshPreset == FkVsIkMeshPreset.TubeLod -> FkVsIkBipedAndQuadRig.tubeLodGeometry
                meshPreset == FkVsIkMeshPreset.TubeQuadLod -> FkVsIkBipedAndQuadRig.tubeQuadLodGeometry
                meshPreset == FkVsIkMeshPreset.Ribbon -> FkVsIkRigBuilder.ribbonGeometry
                else -> FkVsIkRigBuilder.tubeGeometry
            }
            rigAuditReport = FkVsIkRigAudit.evaluate(rigAuditPreset, activeSkeleton, activeSkin, geometry)
            auditedKey = key
        }
        return rigAuditReport
    }

    private fun evaluateFrame(runtime: SceneAppLifecycleRuntime, @Suppress("UNUSED_PARAMETER") delta: Float) {
        syncMeshPreset(runtime)
        syncLayoutTransforms(runtime.world)
        val settings = runtime.world.debugSettings()
        settings.renderDebugView = shadingView
        settings.showWireframe = showWireframeOverlay

        refreshRigAudit()
        updateTargets(phase)

        if (solverMode == FkVsIkSolverMode.FootPlacement) {
            evaluateFootPlacementFrame()
        } else {
            evaluateChainSolverFrame()
        }
    }

    private fun evaluateChainSolverFrame() {
        val activeIkSkin = solveRightChainRig()
        solveSegmentedFk()
        fkPose.jointPalette(FkVsIkRigBuilder.fkSkin, fkPalette)

        extractWorldJointPositions(FkVsIkRigBuilder.fkSkin, fkPalette, fkOriginX, fkWorldJoints, JOINT_COUNT)
        extractWorldJointPositions(activeIkSkin, ikPalette, ikOriginX, ikWorldJoints, JOINT_COUNT)

        val activeTarget = when (solverMode) {
            FkVsIkSolverMode.SplineRibbon -> controlPoints[3]
            FkVsIkSolverMode.LookAt -> lookAtTarget
            else -> limbTarget
        }
        fkTipErrorMeters = distanceToTarget(fkWorldJoints[JOINT_COUNT - 1], activeTarget, fkOriginX)
        ikTipErrorMeters = if (solverMode == FkVsIkSolverMode.LookAt) {
            lookAtSolver.lastAimErrorRadians
        } else {
            distanceToTarget(ikWorldJoints[JOINT_COUNT - 1], activeTarget, ikOriginX)
        }
        FkVsIkOverlays.rebuildChainOverlays(this, overlayLines)
    }

    private fun evaluateFootPlacementFrame() {
        bipedFkPose.resetToBindPose()
        bipedFkPose.jointPalette(FkVsIkBipedAndQuadRig.bipedSkin, fkPalette)

        bipedIkPose.resetToBindPose()
        footPlacementSolver.solve(
            pose = bipedIkPose,
            leftTarget = leftFootTarget,
            rightTarget = rightFootTarget,
            leftPole = leftKneePole,
            rightPole = rightKneePole,
            deltaSeconds = 0f,
            weight = 1f,
        )
        bipedIkPose.jointPalette(FkVsIkBipedAndQuadRig.bipedSkin, ikPalette)

        extractWorldJointPositions(FkVsIkBipedAndQuadRig.bipedSkin, fkPalette, fkOriginX, bipedFkWorld, BIPED_JOINTS)
        extractWorldJointPositions(FkVsIkBipedAndQuadRig.bipedSkin, ikPalette, ikOriginX, bipedIkWorld, BIPED_JOINTS)

        // Compare how far FK's feet sit off the sloped plane vs FootPlacementSolver's grounded feet.
        val fkLeftErr = kotlin.math.abs(bipedFkWorld[3].y - leftFootTarget.groundY)
        val fkRightErr = kotlin.math.abs(bipedFkWorld[6].y - rightFootTarget.groundY)
        fkTipErrorMeters = (fkLeftErr + fkRightErr) * 0.5f
        ikTipErrorMeters = (footPlacementSolver.lastLeftError + footPlacementSolver.lastRightError) * 0.5f
        splineStretchRatio = 1f
        FkVsIkOverlays.rebuildBipedOverlays(this, overlayLines)
    }

    private fun solveRightChainRig(): Skin = when (solverMode) {
        FkVsIkSolverMode.SplineRibbon -> {
            val solver = splineSolvers.getValue(stretchMode)
            ribbonPose.resetToBindPose()
            solver.solveRibbon(ribbonPose, controlPoints, controlTwists, rootUp)
            ribbonPose.jointPalette(FkVsIkRigBuilder.ribbonSkin, ikPalette)
            splineStretchRatio = if (solver.restLength > 1e-5f) solver.lastSplineLength / solver.restLength else 1f
            FkVsIkRigBuilder.ribbonSkin
        }
        FkVsIkSolverMode.TwoBone -> {
            twoBonePose.resetToBindPose()
            twoBoneSolver.solve(twoBonePose, limbTarget, poleTarget = limbPole)
            limbIkPose.resetToBindPose()
            limbIkPose.setBoneTransform(0, fkRootOffset, twoBonePose.boneRotation(0))
            limbIkPose.setBoneTransform(MID_JOINT_INDEX, fkSegmentOffset, twoBonePose.boneRotation(1))
            limbIkPose.jointPalette(FkVsIkRigBuilder.fkSkin, ikPalette)
            splineStretchRatio = 1f
            FkVsIkRigBuilder.fkSkin
        }
        FkVsIkSolverMode.Fabrik -> {
            limbIkPose.resetToBindPose()
            fabrikSolver.solve(limbIkPose, limbTarget, poleTarget = limbPole)
            limbIkPose.jointPalette(FkVsIkRigBuilder.fkSkin, ikPalette)
            splineStretchRatio = 1f
            FkVsIkRigBuilder.fkSkin
        }
        FkVsIkSolverMode.Ccd -> {
            limbIkPose.resetToBindPose()
            ccdSolver.solve(limbIkPose, limbTarget)
            limbIkPose.jointPalette(FkVsIkRigBuilder.fkSkin, ikPalette)
            splineStretchRatio = 1f
            FkVsIkRigBuilder.fkSkin
        }
        FkVsIkSolverMode.LookAt -> {
            limbIkPose.resetToBindPose()
            lookAtSolver.solve(limbIkPose, lookAtTarget)
            limbIkPose.jointPalette(FkVsIkRigBuilder.fkSkin, ikPalette)
            splineStretchRatio = 1f
            FkVsIkRigBuilder.fkSkin
        }
        FkVsIkSolverMode.FootPlacement -> FkVsIkBipedAndQuadRig.bipedSkin
    }

    private fun syncMeshPreset(runtime: SceneAppLifecycleRuntime) {
        val isBiped = solverMode == FkVsIkSolverMode.FootPlacement
        val key = meshPreset to isBiped
        if (appliedMeshKey == key) return
        val material = runtime.requireMaterial("fk-ik-material")
        val leftMeshId = when {
            isBiped -> "fk-ik-biped"
            meshPreset == FkVsIkMeshPreset.TubeLod || meshPreset == FkVsIkMeshPreset.TubeQuadLod -> "fk-ik-tube"
            else -> meshPreset.meshAssetId
        }
        val rightMeshId = if (isBiped) "fk-ik-biped" else meshPreset.meshAssetId
        fkEntity?.let { runtime.world.add(it, MeshRenderer(runtime.requireMesh(leftMeshId), material)) }
        ikEntity?.let { runtime.world.add(it, MeshRenderer(runtime.requireMesh(rightMeshId), material)) }
        appliedMeshKey = key
    }

    private fun syncLayoutTransforms(world: World) {
        val fk = fkEntity?.let { world.get<Transform>(it) }
        val ik = ikEntity?.let { world.get<Transform>(it) }
        when (layoutMode) {
            FkVsIkLayoutMode.SideBySide -> {
                fkOriginX = -SIDE_OFFSET_X
                ikOriginX = SIDE_OFFSET_X
                fk?.position?.set(fkOriginX, 0f, 0f)
                ik?.position?.set(ikOriginX, 0f, 0f)
            }
            FkVsIkLayoutMode.FkOnly -> {
                fkOriginX = 0f
                ikOriginX = SIDE_OFFSET_X
                fk?.position?.set(0f, 0f, 0f)
                ik?.position?.set(0f, OFF_SCREEN_Y, 0f)
            }
            FkVsIkLayoutMode.IkOnly -> {
                fkOriginX = -SIDE_OFFSET_X
                ikOriginX = 0f
                fk?.position?.set(0f, OFF_SCREEN_Y, 0f)
                ik?.position?.set(0f, 0f, 0f)
            }
        }
    }

    private fun updateTargets(p: Float) {
        val angle = (p * 2.0 * PI).toFloat()
        val s = sin(angle)
        val c = cos(angle)
        updateSplineControls(angle, s, c)
        updateLimbAndAimTargets(angle, s, c)
        updateSlopedGroundTargets(s)
    }

    private fun updateSplineControls(angle: Float, s: Float, c: Float) {
        when (motionPreset) {
            FkVsIkMotionPreset.SBendTwist -> {
                controlPoints[0].set(0f, 0f, 0f)
                controlPoints[1].set(1.25f * s, 1.35f, 0.35f * c)
                controlPoints[2].set(-1.15f * s, 2.75f, -0.35f * c)
                controlPoints[3].set(0.85f * s, 4.15f + 0.30f * c, 0.25f * s)
                controlTwists[0] = 0f
                controlTwists[1] = 0.65f * s
                controlTwists[2] = 1.75f * s
                controlTwists[3] = 3.05f * s
            }
            FkVsIkMotionPreset.StretchSquash -> {
                val stretch = 1.05f + 0.45f * s
                controlPoints[0].set(0f, 0f, 0f)
                controlPoints[1].set(0.75f * c, 1.33f * stretch, 0.20f * s)
                controlPoints[2].set(-0.65f * c, 2.66f * stretch, -0.20f * s)
                controlPoints[3].set(0.55f * c, 4.00f * stretch, 0.15f * s)
                controlTwists[0] = 0f
                controlTwists[1] = 0.45f * c
                controlTwists[2] = 1.10f * c
                controlTwists[3] = 1.90f * c
            }
            FkVsIkMotionPreset.Coil3D -> {
                controlPoints[0].set(0f, 0f, 0f)
                controlPoints[1].set(0.95f * sin(angle), 1.25f, 0.95f * cos(angle))
                controlPoints[2].set(1.10f * sin(angle + 1.6f), 2.50f, 1.10f * cos(angle + 1.6f))
                controlPoints[3].set(0.95f * sin(angle + 3.2f), 3.60f + 0.45f * sin(angle * 2f), 0.95f * cos(angle + 3.2f))
                controlTwists[0] = 0f
                controlTwists[1] = 0.55f * s
                controlTwists[2] = 1.50f * s
                controlTwists[3] = 2.60f * s
            }
        }
    }

    private fun updateLimbAndAimTargets(angle: Float, s: Float, c: Float) {
        when (motionPreset) {
            FkVsIkMotionPreset.SBendTwist -> {
                val targetX = if (solverMode == FkVsIkSolverMode.Ccd) -0.95f - 0.65f * s else 1.45f * s
                limbTarget.set(targetX, 2.25f + 0.75f * c, 0.35f * sin(angle * 2f))
                limbPole.set(-1.35f, 2.25f, 0.6f + 0.5f * c)
            }
            FkVsIkMotionPreset.StretchSquash -> {
                limbTarget.set(-0.85f * c, 1.75f + 1.45f * s, 0.25f * s)
                limbPole.set(-1.35f, 2.15f, 0.5f)
            }
            FkVsIkMotionPreset.Coil3D -> {
                val targetX = if (solverMode == FkVsIkSolverMode.Ccd) -0.75f + 0.95f * s else 1.35f * s
                limbTarget.set(targetX, 2.20f + 0.65f * sin(angle * 2f), 1.15f * c)
                limbPole.set(-2.0f * c, 2.1f, 1.6f)
            }
        }
        lookAtTarget.set(2.2f * s, 4.75f + 0.75f * c, 1.1f * c)
        if (solverMode != FkVsIkSolverMode.SplineRibbon && solverMode != FkVsIkSolverMode.FootPlacement) {
            val goal = if (solverMode == FkVsIkSolverMode.LookAt) lookAtTarget else limbTarget
            controlPoints[0].set(0f, 0f, 0f)
            controlPoints[1].set(goal.x * 0.20f, goal.y * 0.36f, goal.z * 0.20f)
            controlPoints[2].set(goal.x * 0.45f, goal.y * 0.70f, goal.z * 0.45f)
            controlPoints[3].set(goal.x, goal.y, goal.z)
            controlTwists.fill(0f)
        }
    }

    private fun updateSlopedGroundTargets(sineWave: Float) {
        // Seesaw slope tilted by up to +/-28 degrees around Z, centered at y = 0.38m.
        slopeAngleRad = 0.48f * sineWave
        val baseY = 0.38f
        val slope = kotlin.math.tan(slopeAngleRad.toDouble()).toFloat()
        val nx = -sin(slopeAngleRad)
        val ny = cos(slopeAngleRad)
        leftFootTarget.groundY = baseY + (-0.48f) * slope
        leftFootTarget.groundNormal.set(nx, ny, 0f)
        leftFootTarget.hasGroundHit = true
        rightFootTarget.groundY = baseY + 0.48f * slope
        rightFootTarget.groundNormal.set(nx, ny, 0f)
        rightFootTarget.hasGroundHit = true
    }

    private fun solveSegmentedFk() {
        fkPose.resetToBindPose()
        scratchPrevRot.set(Quat.IDENTITY)
        for (i in 0 until JOINT_COUNT) {
            val zone = when {
                i <= 2 -> 0
                i <= 5 -> 1
                else -> 2
            }
            val a = controlPoints[zone]
            val b = controlPoints[zone + 1]
            scratchDir.set(b.x - a.x, b.y - a.y, b.z - a.z)
            if (scratchDir.length3() > 1e-5f) scratchDir.normalize() else scratchDir.set(0f, 1f, 0f)

            val frac = i.toFloat() / (JOINT_COUNT - 1)
            val twist = controlTwists[0] + (controlTwists[3] - controlTwists[0]) * frac
            buildFixedUpBoneRotation(scratchDir, twist, scratchRot)

            if (i == 0) {
                fkPose.setBoneTransform(0, fkRootOffset, scratchRot)
            } else {
                scratchInvPrevRot.x = -scratchPrevRot.x
                scratchInvPrevRot.y = -scratchPrevRot.y
                scratchInvPrevRot.z = -scratchPrevRot.z
                scratchInvPrevRot.w = scratchPrevRot.w
                multiplyQuatInto(scratchRot, scratchInvPrevRot, scratchLocalRot)
                fkPose.setBoneTransform(i, fkSegmentOffset, scratchLocalRot)
            }
            scratchPrevRot.set(scratchRot)
        }
    }

    private fun buildFixedUpBoneRotation(unitAim: Vec3f, twistRadians: Float, out: Quat) {
        val dotZ = unitAim.z
        scratchUp.set(-unitAim.x * dotZ, -unitAim.y * dotZ, 1f - unitAim.z * dotZ)
        if (scratchUp.length3() < 1e-4f) {
            scratchUp.set(1f - unitAim.x * unitAim.x, -unitAim.y * unitAim.x, -unitAim.z * unitAim.x)
        }
        scratchUp.normalize()
        scratchRight.set(
            unitAim.y * scratchUp.z - unitAim.z * scratchUp.y,
            unitAim.z * scratchUp.x - unitAim.x * scratchUp.z,
            unitAim.x * scratchUp.y - unitAim.y * scratchUp.x,
        ).normalize()
        val ct = cos(twistRadians)
        val st = sin(twistRadians)
        scratchUp.set(
            scratchUp.x * ct + scratchRight.x * st,
            scratchUp.y * ct + scratchRight.y * st,
            scratchUp.z * ct + scratchRight.z * st,
        ).normalize()
        scratchRight.set(
            unitAim.y * scratchUp.z - unitAim.z * scratchUp.y,
            unitAim.z * scratchUp.x - unitAim.x * scratchUp.z,
            unitAim.x * scratchUp.y - unitAim.y * scratchUp.x,
        ).normalize()
        quatFromColumnsInto(scratchRight, unitAim, scratchUp, out)
    }

    private fun extractWorldJointPositions(
        skin: Skin,
        palette: FloatArray,
        offsetX: Float,
        out: List<Vec3f>,
        count: Int,
    ) {
        for (i in 0 until count) {
            val mat = skin.jointTransform(palette, i, scratchMat) ?: continue
            out[i].set(mat.m03 + offsetX, mat.m13, mat.m23)
        }
    }

    private fun distanceToTarget(jointWorld: Vec3f, targetLocal: Vec3f, offsetX: Float): Float {
        val dx = jointWorld.x - (targetLocal.x + offsetX)
        val dy = jointWorld.y - targetLocal.y
        val dz = jointWorld.z - targetLocal.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }
}
