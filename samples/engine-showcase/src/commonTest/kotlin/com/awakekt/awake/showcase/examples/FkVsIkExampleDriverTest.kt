/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.showcase.examples

import com.awakekt.awake.core.animation.AnimationPose
import com.awakekt.awake.core.animation.RigProblem
import com.awakekt.awake.core.animation.SplineIkConfig
import com.awakekt.awake.core.animation.SplineIkSolver
import com.awakekt.awake.core.animation.SplineStretchMode
import com.awakekt.awake.core.geometry.validate
import com.awakekt.awake.core.math.Vec3f
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FkVsIkExampleDriverTest {
    @Test
    fun proceduralTubeAndRibbonMeshesHaveValidSkinnedGeometry() {
        listOf(FkVsIkRigBuilder.tubeGeometry, FkVsIkRigBuilder.ribbonGeometry).forEach { mesh ->
            val vertexCount = mesh.vertices.size / mesh.format.strideFloats
            assertTrue(vertexCount > 100, "Expected high-density skinned mesh, got $vertexCount vertices.")
            assertTrue(mesh.indices.isNotEmpty() && mesh.indices.size % 3 == 0, "Expected valid triangle indices.")
            assertTrue(mesh.indices.all { it in 0 until vertexCount }, "Triangle index out of vertex bounds.")
            assertTrue(mesh.vertices.all { it.isFinite() }, "Mesh vertices contain non-finite floats.")
        }
    }

    @Test
    fun splineIkTracksStretchedTipWhileRigidFkLeavesLargeGap() {
        val solver = SplineIkSolver(
            FkVsIkRigBuilder.ribbonSkeleton,
            FkVsIkRigBuilder.ribbonChain,
            SplineIkConfig(stretchMode = SplineStretchMode.StretchVolumePreserving),
        )
        val pose = AnimationPose(FkVsIkRigBuilder.ribbonSkeleton)
        val controls = listOf(
            Vec3f(0f, 0f, 0f),
            Vec3f(0.4f, 2.0f, 0.2f),
            Vec3f(-0.3f, 4.0f, -0.2f),
            Vec3f(0.2f, 6.0f, 0.1f),
        )
        solver.solveRibbon(pose, controls, floatArrayOf(0f, 0.4f, 1.0f, 1.8f))

        val tip = Vec3f()
        solver.boneWorldPosition(FkVsIkRigBuilder.JOINT_COUNT - 1, tip)
        assertTrue(tip.distanceTo(controls[3]) < 1e-2f, "Spline/Ribbon IK tip should lock onto control point 3; got $tip")
        assertEquals(FkVsIkRigBuilder.RIG_LENGTH, solver.restLength, 1e-3f)
        assertTrue(solver.lastStretchFactor > 1.45f, "Expected >1.45x stretch, got ${solver.lastStretchFactor}")
    }

    @Test
    fun rigAuditReportsCleanActiveRigInjectedFaultsAndBrokenHumanoid() {
        val active = FkVsIkRigAudit.evaluate(
            FkVsIkRigAuditPreset.ActiveRig,
            FkVsIkRigBuilder.ribbonSkeleton,
            FkVsIkRigBuilder.ribbonSkin,
            FkVsIkRigBuilder.tubeGeometry,
        )
        assertEquals("SplineChain", active.profileName)
        assertEquals(100, active.coveragePercent)
        assertEquals(0, active.errorCount, "Expected clean showcase rig, got: ${active.problems}")
        assertEquals(0, active.warningCount, "Expected zero warnings on showcase rig, got: ${active.problems}")

        val faults = FkVsIkRigAudit.evaluate(
            FkVsIkRigAuditPreset.InjectFaults,
            FkVsIkRigBuilder.fkSkeleton,
            FkVsIkRigBuilder.fkSkin,
            FkVsIkRigBuilder.tubeGeometry,
        )
        val faultKinds = faults.problems.map { it.kind }.toSet()
        assertTrue(RigProblem.Kind.NegativeScale in faultKinds)
        assertTrue(RigProblem.Kind.OutlierBoneLength in faultKinds)
        assertTrue(RigProblem.Kind.InverseBindMismatch in faultKinds)
        assertTrue(faults.flaggedBoneIndices.isNotEmpty(), "Injected faults should highlight offending bone indices.")

        val brokenHuman = FkVsIkRigAudit.evaluate(
            FkVsIkRigAuditPreset.BrokenHumanoid,
            FkVsIkRigBuilder.fkSkeleton,
            FkVsIkRigBuilder.fkSkin,
            FkVsIkRigBuilder.tubeGeometry,
        )
        assertEquals("Humanoid", brokenHuman.profileName)
        val humanKinds = brokenHuman.problems.map { it.kind }.toSet()
        assertTrue(RigProblem.Kind.MissingProfileBone in humanKinds)
        assertTrue(RigProblem.Kind.AnatomyOrder in humanKinds)
        assertTrue(RigProblem.Kind.AnatomySide in humanKinds)
        assertTrue(RigProblem.Kind.SymmetryMismatch in humanKinds)
    }

    @Test
    fun skinnedLodAndQuadWireframeAndBipedRigValidateCleanly() {
        val fullTris = FkVsIkRigBuilder.tubeGeometry.indices.size / 3
        val lodTris = FkVsIkBipedAndQuadRig.tubeLodGeometry.indices.size / 3
        val quadLodTris = FkVsIkBipedAndQuadRig.tubeQuadLodGeometry.indices.size / 3
        assertTrue(lodTris < fullTris * 0.65f, "Expected simplified skinned LOD < 65% triangles, got $lodTris vs $fullTris")
        assertTrue(quadLodTris < fullTris * 0.60f, "Expected quad-simplified LOD < 60% triangles, got $quadLodTris vs $fullTris")
        assertTrue(FkVsIkBipedAndQuadRig.tubeQuadLod.quadMesh.quadCoverage > 0.85f, "Quad LOD should preserve clean quads")
        assertTrue(FkVsIkBipedAndQuadRig.tubeQuadLodGeometry.validate().isEmpty(), "Quad LOD geometry must validate cleanly")
        assertTrue(FkVsIkBipedAndQuadRig.tubeQuadMesh.quadCoverage > 0.90f, "Tube should convert >90% into clean quads")
        assertTrue(FkVsIkBipedAndQuadRig.tubeQuadEdges.isNotEmpty())

        val lodAudit = FkVsIkRigAudit.evaluate(
            FkVsIkRigAuditPreset.ActiveRig,
            FkVsIkRigBuilder.ribbonSkeleton,
            FkVsIkRigBuilder.ribbonSkin,
            FkVsIkBipedAndQuadRig.tubeLodGeometry,
        )
        assertEquals(0, lodAudit.errorCount, "Skinned LOD should have 0 rig/weight errors, got: ${lodAudit.problems}")

        val bipedAudit = FkVsIkRigAudit.evaluate(
            FkVsIkRigAuditPreset.ActiveRig,
            FkVsIkBipedAndQuadRig.bipedSkeleton,
            FkVsIkBipedAndQuadRig.bipedSkin,
            FkVsIkBipedAndQuadRig.bipedGeometry,
        )
        assertEquals(0, bipedAudit.errorCount, "Biped FootPlacement rig should have 0 errors, got: ${bipedAudit.problems}")
    }
}
