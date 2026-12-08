/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.inverse
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SplineIkSolverTest {
    @Test
    fun straightSplineMatchesBindPose() {
        val (skeleton, skin, chain) = hierarchicalChain(boneCount = 6, segmentLength = 0.8f)
        val solver = SplineIkSolver(skeleton, chain)
        val pose = AnimationPose(skeleton)
        val controls = listOf(Vec3f(0f, 0f, 0f), Vec3f(0f, 2f, 0f), Vec3f(0f, 4f, 0f))

        solver.solve(pose, controls)

        assertEquals(4f, solver.restLength, EPS)
        assertEquals(4f, solver.lastSplineLength, EPS)
        assertEquals(1f, solver.lastStretchFactor, EPS)

        val palette = pose.jointPalette(skin)
        val jointMat = Mat4()
        for (i in chain.indices) {
            val world = skin.jointTransform(palette, i, jointMat)!!
            assertVec3Near(Vec3f(0f, i * 0.8f, 0f), Vec3f(world.m03, world.m13, world.m23), 1e-3f)
        }
    }

    @Test
    fun sBendMatchesExactCurveOnBothHierarchicalAndFlatRibbonSkeletons() {
        val hierarchical = hierarchicalChain(boneCount = 9, segmentLength = 0.5f)
        val flatRibbon = flatRibbonSkeleton(jointCount = 9, segmentLength = 0.5f)

        val controls = listOf(
            Vec3f(0f, 0f, 0f),
            Vec3f(1.2f, 1.3f, 0.3f),
            Vec3f(-1.1f, 2.7f, -0.3f),
            Vec3f(0.6f, 4.0f, 0.2f),
        )

        val hSolver = SplineIkSolver(hierarchical.skeleton, hierarchical.chain, SplineIkConfig(stretchMode = SplineStretchMode.StretchToFit))
        val fSolver = SplineIkSolver(flatRibbon.skeleton, flatRibbon.chain, SplineIkConfig(stretchMode = SplineStretchMode.StretchToFit))
        val hPose = AnimationPose(hierarchical.skeleton)
        val fPose = AnimationPose(flatRibbon.skeleton)

        hSolver.solve(hPose, controls, startTwistRadians = 0f, endTwistRadians = PI.toFloat())
        fSolver.solve(fPose, controls, startTwistRadians = 0f, endTwistRadians = PI.toFloat())

        val hPalette = hPose.jointPalette(hierarchical.skin)
        val fPalette = fPose.jointPalette(flatRibbon.skin)
        val hMat = Mat4()
        val fMat = Mat4()
        val curvePt = Vec3f()

        for (i in hierarchical.chain.indices) {
            val hw = hierarchical.skin.jointTransform(hPalette, i, hMat)!!
            val fw = flatRibbon.skin.jointTransform(fPalette, i, fMat)!!
            hSolver.sampleCurve(i.toFloat() / (hierarchical.chain.size - 1), curvePt)

            assertVec3Near(curvePt, Vec3f(hw.m03, hw.m13, hw.m23), 1e-3f)
            assertVec3Near(curvePt, Vec3f(fw.m03, fw.m13, fw.m23), 1e-3f)
            // Hierarchical and flat ribbon rigs must arrive at the exact same world joint positions and orientations.
            for (k in 0 until 16) {
                assertEquals(hw.data[k], fw.data[k], 1e-3f, "joint $i matrix entry $k differed between hierarchical and flat ribbon")
            }
        }
    }

    @Test
    fun preserveLengthKeepsRestSegmentSpacingAndExtrapolatesPastShortSpline() {
        val (skeleton, skin, chain) = hierarchicalChain(boneCount = 5, segmentLength = 1f)
        val solver = SplineIkSolver(skeleton, chain, SplineIkConfig(stretchMode = SplineStretchMode.PreserveLength))
        val pose = AnimationPose(skeleton)

        // Spline is 6m long (1.5x restLength = 4m): tip must stop at 4m along the spline.
        solver.solve(pose, listOf(Vec3f(0f, 0f, 0f), Vec3f(0f, 3f, 0f), Vec3f(0f, 6f, 0f)))
        assertEquals(1f, solver.lastStretchFactor, EPS)
        val paletteLong = pose.jointPalette(skin)
        val tipLong = skin.jointTransform(paletteLong, 4)!!
        assertVec3Near(Vec3f(0f, 4f, 0f), Vec3f(tipLong.m03, tipLong.m13, tipLong.m23), 1e-3f)

        // Spline is 2m long (0.5x restLength = 4m): trailing bones extrapolate smoothly along +Y to y = 4m.
        solver.solve(pose, listOf(Vec3f(0f, 0f, 0f), Vec3f(0f, 1f, 0f), Vec3f(0f, 2f, 0f)))
        val paletteShort = pose.jointPalette(skin)
        val tipShort = skin.jointTransform(paletteShort, 4)!!
        assertVec3Near(Vec3f(0f, 4f, 0f), Vec3f(tipShort.m03, tipShort.m13, tipShort.m23), 1e-3f)
    }

    @Test
    fun volumePreservingScalesCrossSectionWithoutCompoundingInHierarchy() {
        val hierarchical = hierarchicalChain(boneCount = 6, segmentLength = 1f)
        val flat = flatRibbonSkeleton(jointCount = 6, segmentLength = 1f)
        val config = SplineIkConfig(stretchMode = SplineStretchMode.StretchVolumePreserving)

        // Stretch to 2.0x rest length (5m -> 10m): expected lateral scale = 1 / sqrt(2) ~= 0.7071.
        val controls = listOf(Vec3f(0f, 0f, 0f), Vec3f(0f, 5f, 0f), Vec3f(0f, 10f, 0f))
        val expectedLateral = 1f / sqrt(2f)

        val hSolver = SplineIkSolver(hierarchical.skeleton, hierarchical.chain, config)
        val fSolver = SplineIkSolver(flat.skeleton, flat.chain, config)
        val hPose = AnimationPose(hierarchical.skeleton)
        val fPose = AnimationPose(flat.skeleton)

        hSolver.solve(hPose, controls)
        fSolver.solve(fPose, controls)

        val hPalette = hPose.jointPalette(hierarchical.skin)
        val fPalette = fPose.jointPalette(flat.skin)

        for (i in 0 until 6) {
            val hw = hierarchical.skin.jointTransform(hPalette, i)!!
            val fw = flat.skin.jointTransform(fPalette, i)!!
            val hScaleX = sqrt(hw.m00 * hw.m00 + hw.m10 * hw.m10 + hw.m20 * hw.m20)
            val fScaleX = sqrt(fw.m00 * fw.m00 + fw.m10 * fw.m10 + fw.m20 * fw.m20)
            val fScaleY = sqrt(fw.m01 * fw.m01 + fw.m11 * fw.m11 + fw.m21 * fw.m21)

            // No exponential compounding down the hierarchy: every joint has lateral scale ~ 0.7071.
            assertEquals(expectedLateral, hScaleX, 1e-3f, "hierarchical joint $i scaleX")
            assertEquals(expectedLateral, fScaleX, 1e-3f, "flat ribbon joint $i scaleX")
            // Flat ribbon keeps aim axis unscaled (1.0) while scaling perpendicular axes.
            assertEquals(1f, fScaleY, 1e-3f, "flat ribbon joint $i scaleY")
            // Positions still land cleanly along y = 0..10m despite scaled parents.
            assertEquals(i * 2f, hw.m13, 1e-3f, "hierarchical joint $i y position")
            assertEquals(i * 2f, fw.m13, 1e-3f, "flat ribbon joint $i y position")
        }
    }

    @Test
    fun parallelTransportAvoidsGimbalFlipsThrough3dLoop() {
        val (skeleton, _, chain) = hierarchicalChain(boneCount = 13, segmentLength = 0.5f)
        val solver = SplineIkSolver(skeleton, chain, SplineIkConfig(stretchMode = SplineStretchMode.StretchToFit))
        val pose = AnimationPose(skeleton)

        // 3D curve sweeping through +Z (parallel to default rootUp = (0,0,1)) and bending backwards.
        val controls = listOf(
            Vec3f(0f, 0f, 0f),
            Vec3f(0.5f, 1.5f, 1.5f),
            Vec3f(-0.4f, 2.5f, 3.0f),
            Vec3f(-1.2f, 1.5f, 4.2f),
            Vec3f(0.2f, 0.2f, 5.0f),
        )
        solver.solve(pose, controls, rootUp = Vec3f(0f, 0f, 1f))

        val prevUp = Vec3f()
        val currUp = Vec3f()
        val rot = Quat()
        for (i in chain.indices) {
            solver.boneWorldRotation(i, rot)
            val rotatedZ = rot.rotate(Vec3f(0f, 0f, 1f))
            currUp.set(rotatedZ)
            if (i > 0) {
                val dot = prevUp.dot(currUp)
                assertTrue(dot > 0.8f, "Twist flip detected between bones ${i - 1} and $i: dot=$dot")
            }
            prevUp.set(currUp)
        }
    }

    @Test
    fun solveRibbonInterpolatesPerControlTwistsSmoothly() {
        val (skeleton, _, chain) = flatRibbonSkeleton(jointCount = 9, segmentLength = 0.5f)
        val solver = SplineIkSolver(skeleton, chain, SplineIkConfig(stretchMode = SplineStretchMode.StretchToFit))
        val pose = AnimationPose(skeleton)

        val controls = listOf(Vec3f(0f, 0f, 0f), Vec3f(0f, 2f, 0f), Vec3f(0f, 4f, 0f))
        val twists = floatArrayOf(0f, (PI / 2.0).toFloat(), PI.toFloat())
        solver.solveRibbon(pose, controls, twists)

        val rot = Quat()
        // At bone 0 (u=0): twist = 0 -> local +Z points along +Z.
        solver.boneWorldRotation(0, rot)
        assertVec3Near(Vec3f(0f, 0f, 1f), rot.rotate(Vec3f(0f, 0f, 1f)), 1e-3f)
        // At mid bone 4 (u=0.5): twist = +90 deg around +Y -> local +Z rotates to +X.
        solver.boneWorldRotation(4, rot)
        assertVec3Near(Vec3f(1f, 0f, 0f), rot.rotate(Vec3f(0f, 0f, 1f)), 1e-3f)
        // At tip bone 8 (u=1.0): twist = +180 deg around +Y -> local +Z rotates to -Z.
        solver.boneWorldRotation(8, rot)
        assertVec3Near(Vec3f(0f, 0f, -1f), rot.rotate(Vec3f(0f, 0f, 1f)), 1e-3f)
    }

    @Test
    fun weightZeroLeavesPoseUnchangedAndHalfBlendsSmoothly() {
        val (skeleton, _, chain) = hierarchicalChain(boneCount = 4, segmentLength = 1f)
        val solver = SplineIkSolver(skeleton, chain)
        val pose = AnimationPose(skeleton)
        val controls = listOf(Vec3f(0f, 0f, 0f), Vec3f(1.5f, 1.5f, 0f), Vec3f(3f, 2f, 0f))

        solver.solve(pose, controls, weight = 0f)
        assertVec3Near(Vec3f(0f, 0f, 0f), pose.boneTranslation(0), EPS)
        assertEquals(1f, pose.boneRotation(0).w, EPS)

        solver.solve(pose, controls, weight = 0.5f)
        assertTrue(abs(pose.boneRotation(0).z) > 0.05f, "weight = 0.5 should blend toward curved IK rotation")
    }

    @Test
    fun respectsAnimatedParentBoneOutsideChain() {
        // Bone 0 is a character pelvis shifted to (2, 1, 0) and rotated 90 deg around Z;
        // bones 1..4 are a tail chain attached under bone 0.
        val bones = listOf(
            Bone(Vec3f(2f, 1f, 0f), Quat.fromAxisAngle(Vec3f(0f, 0f, 1f), (PI / 2.0).toFloat()), Vec3f(1f, 1f, 1f), null, listOf(1), "pelvis"),
            Bone(Vec3f(0f, 0f, 0f), Quat.IDENTITY, Vec3f(1f, 1f, 1f), null, listOf(2), "tail_0"),
            Bone(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f(1f, 1f, 1f), null, listOf(3), "tail_1"),
            Bone(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f(1f, 1f, 1f), null, emptyList(), "tail_2"),
        )
        val skeleton = Skeleton(bones, roots = listOf(0))
        val skin = buildSkinFromBindPose(skeleton, joints = listOf(0, 1, 2, 3))
        val solver = SplineIkSolver(skeleton, chain = listOf(1, 2, 3))
        val pose = AnimationPose(skeleton)

        val controls = listOf(Vec3f(2f, 1f, 0f), Vec3f(2f, 2f, 0.5f), Vec3f(2f, 3f, 0f))
        solver.solve(pose, controls)

        val palette = pose.jointPalette(skin)
        val tipWorld = skin.jointTransform(palette, 3)!!
        assertVec3Near(Vec3f(2f, 3f, 0f), Vec3f(tipWorld.m03, tipWorld.m13, tipWorld.m23), 1e-3f)
    }

    @Test
    fun validatesConfigurationAndInputs() {
        val (skeleton, _, chain) = hierarchicalChain(boneCount = 3, segmentLength = 1f)
        assertFailsWith<IllegalArgumentException> {
            SplineIkConfig(aimAxis = BoneAxis.PosY, upAxis = BoneAxis.NegY)
        }
        assertFailsWith<IllegalArgumentException> {
            SplineIkSolver(skeleton, chain = listOf(0))
        }
        assertFailsWith<IllegalArgumentException> {
            SplineIkSolver(skeleton, chain = listOf(0, 0))
        }
        val solver = SplineIkSolver(skeleton, chain)
        val pose = AnimationPose(skeleton)
        assertFailsWith<IllegalArgumentException> {
            solver.solve(pose, listOf(Vec3f(0f, 0f, 0f)))
        }
        assertFailsWith<IllegalArgumentException> {
            solver.solveRibbon(pose, listOf(Vec3f(0f, 0f, 0f), Vec3f(0f, 2f, 0f)), floatArrayOf(0f))
        }
    }

    @Test
    fun customBoneAxesAlignCorrectly() {
        val bones = List(4) { i ->
            Bone(
                translation = if (i == 0) Vec3f(0f, 0f, 0f) else Vec3f(1f, 0f, 0f),
                rotation = Quat.IDENTITY,
                scale = Vec3f(1f, 1f, 1f),
                matrix = null,
                children = if (i < 3) listOf(i + 1) else emptyList(),
            )
        }
        val skeleton = Skeleton(bones, roots = listOf(0))
        val solver = SplineIkSolver(
            skeleton,
            chain = listOf(0, 1, 2, 3),
            config = SplineIkConfig(aimAxis = BoneAxis.PosX, upAxis = BoneAxis.PosY),
        )
        val pose = AnimationPose(skeleton)
        solver.solve(pose, listOf(Vec3f(0f, 0f, 0f), Vec3f(3f, 0f, 0f)), rootUp = Vec3f(0f, 1f, 0f))

        val rot = Quat()
        solver.boneWorldRotation(0, rot)
        assertVec3Near(Vec3f(1f, 0f, 0f), rot.rotate(Vec3f(1f, 0f, 0f)), 1e-3f)
        assertVec3Near(Vec3f(0f, 1f, 0f), rot.rotate(Vec3f(0f, 1f, 0f)), 1e-3f)
    }

    private data class RigFixture(val skeleton: Skeleton, val skin: Skin, val chain: List<Int>)

    private fun hierarchicalChain(boneCount: Int, segmentLength: Float): RigFixture {
        val bones = List(boneCount) { i ->
            Bone(
                translation = if (i == 0) Vec3f(0f, 0f, 0f) else Vec3f(0f, segmentLength, 0f),
                rotation = Quat.IDENTITY,
                scale = Vec3f(1f, 1f, 1f),
                matrix = null,
                children = if (i + 1 < boneCount) listOf(i + 1) else emptyList(),
                name = "seg_$i",
            )
        }
        val skeleton = Skeleton(bones, roots = listOf(0))
        val chain = List(boneCount) { it }
        return RigFixture(skeleton, buildSkinFromBindPose(skeleton, chain), chain)
    }

    private fun flatRibbonSkeleton(jointCount: Int, segmentLength: Float): RigFixture {
        val bones = buildList {
            add(
                Bone(
                    translation = Vec3f(0f, 0f, 0f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3f(1f, 1f, 1f),
                    matrix = null,
                    children = List(jointCount) { it + 1 },
                    name = "ribbon_root",
                ),
            )
            for (i in 0 until jointCount) {
                add(
                    Bone(
                        translation = Vec3f(0f, i * segmentLength, 0f),
                        rotation = Quat.IDENTITY,
                        scale = Vec3f(1f, 1f, 1f),
                        matrix = null,
                        children = emptyList(),
                        name = "ribbon_$i",
                    ),
                )
            }
        }
        val skeleton = Skeleton(bones, roots = listOf(0))
        val chain = List(jointCount) { it + 1 }
        return RigFixture(skeleton, buildSkinFromBindPose(skeleton, chain), chain)
    }

    private fun buildSkinFromBindPose(skeleton: Skeleton, joints: List<Int>): Skin {
        val globals = Array(skeleton.bones.size) { Mat4() }
        fun visit(bone: Int, parent: Mat4?) {
            val local = skeleton.bones[bone].localTransform()
            globals[bone] = if (parent == null) local else Mat4.multiplyColumnMajor(parent, local)
            skeleton.bones[bone].children.forEach { visit(it, globals[bone]) }
        }
        skeleton.roots.forEach { visit(it, null) }
        val inverseBinds = joints.map { globals[it].inverse()!! }
        return Skin(joints, inverseBinds)
    }

    private fun assertVec3Near(expected: Vec3f, actual: Vec3f, tol: Float) {
        assertEquals(expected.x, actual.x, tol, "x mismatch: expected $expected, got $actual")
        assertEquals(expected.y, actual.y, tol, "y mismatch: expected $expected, got $actual")
        assertEquals(expected.z, actual.z, tol, "z mismatch: expected $expected, got $actual")
    }

    private companion object {
        const val EPS = 1e-4f
    }
}
