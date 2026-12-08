/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.showcase.examples

import com.awakekt.awake.core.animation.Bone
import com.awakekt.awake.core.animation.Skeleton
import com.awakekt.awake.core.animation.Skin
import com.awakekt.awake.core.geometry.InterleavedVertices
import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.core.geometry.MeshQuadrangulator
import com.awakekt.awake.core.geometry.MeshTopologyReport
import com.awakekt.awake.core.geometry.QuadSimplifiedGeometry
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.geometry.VertexSemantic
import com.awakekt.awake.core.geometry.auditTopology
import com.awakekt.awake.core.geometry.recomputeNormals
import com.awakekt.awake.core.geometry.simplify
import com.awakekt.awake.core.geometry.simplifyQuads
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.inverse

/**
 * Procedural bipedal lower-body rig (for [com.awakekt.awake.core.animation.FootPlacementSolver]),
 * skin-preserving simplified LOD tube (via `MeshGeometry.simplify`), and clean quad wireframe
 * edge data (via [MeshQuadrangulator]) used by the `fk-vs-ik` showcase.
 */
internal object FkVsIkBipedAndQuadRig {
    const val BIPED_JOINT_COUNT = 7
    const val HIPS_BONE = 0
    val leftLegChain: List<Int> = listOf(1, 2, 3)
    val rightLegChain: List<Int> = listOf(4, 5, 6)

    // Scaled cleanly (~3.6m tall lower body) so it fills the shared fk-vs-ik camera framing nicely.
    private const val HIPS_Y = 2.90f
    private const val HIP_HALF_X = 0.48f
    private const val UPPER_LEG_LEN = 1.35f
    private const val LOWER_LEG_LEN = 1.35f

    /** Bipedal lower-body skeleton: Hips (0) -> Left (1,2,3) and Right (4,5,6) legs + feet. */
    val bipedSkeleton: Skeleton = Skeleton(
        bones = listOf(
            Bone(Vec3f(0f, HIPS_Y, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(1, 4), "Hips"),
            Bone(Vec3f(-HIP_HALF_X, -0.10f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(2), "LeftUpperLeg"),
            Bone(Vec3f(0f, -UPPER_LEG_LEN, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(3), "LeftLowerLeg"),
            Bone(Vec3f(0f, -LOWER_LEG_LEN, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "LeftFoot"),
            Bone(Vec3f(HIP_HALF_X, -0.10f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(5), "RightUpperLeg"),
            Bone(Vec3f(0f, -UPPER_LEG_LEN, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(6), "RightLowerLeg"),
            Bone(Vec3f(0f, -LOWER_LEG_LEN, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "RightFoot"),
        ),
        roots = listOf(0),
    )

    val bipedSkin: Skin = buildBipedSkin()

    /** Skinned procedural lower-body mesh (pelvis block, left/right thighs, shins, and flat boots). */
    val bipedGeometry: MeshGeometry = buildBipedGeometry()

    /** Skin-preserving 40% triangle LOD built directly from [FkVsIkRigBuilder.tubeGeometry] via `simplify`. */
    val tubeLodGeometry: MeshGeometry =
        FkVsIkRigBuilder.tubeGeometry.simplify(targetTriangleRatio = 0.40f, lockBoundaries = true).recomputeNormals()

    /** Quad-preserving 40% LOD built via QEM quad-chord collapse (`simplifyQuads`), keeping clean rings. */
    val tubeQuadLod: QuadSimplifiedGeometry =
        FkVsIkRigBuilder.tubeGeometry.simplifyQuads(targetQuadRatio = 0.40f, lockBoundaries = true)

    /** GPU-ready skinned geometry for [tubeQuadLod] with smooth recomputed normals. */
    val tubeQuadLodGeometry: MeshGeometry = tubeQuadLod.geometry.recomputeNormals()

    /** Diagonal-free quad wireframe edges for the simplified quad LOD. */
    val tubeQuadLodEdges: IntArray = tubeQuadLod.quadMesh.quadWireframeEdges()

    /** Clean quad conversion of [FkVsIkRigBuilder.tubeGeometry] (hiding internal triangle diagonals). */
    val tubeQuadMesh: MeshQuadrangulator.QuadMesh = MeshQuadrangulator.quadrangulate(FkVsIkRigBuilder.tubeGeometry)

    /** Deduplicated quad wireframe edge index pairs `(v0, v1)` for [FkVsIkRigBuilder.tubeGeometry]. */
    val tubeQuadEdges: IntArray = tubeQuadMesh.quadWireframeEdges()

    /** Topology quality audit of the full tube mesh. */
    val tubeTopologyReport: MeshTopologyReport = FkVsIkRigBuilder.tubeGeometry.auditTopology()

    /** Topology quality audit of the simplified skinned triangle LOD mesh. */
    val tubeLodTopologyReport: MeshTopologyReport = tubeLodGeometry.auditTopology()

    /** Topology quality audit of the quad-chord simplified skinned LOD mesh. */
    val tubeQuadLodTopologyReport: MeshTopologyReport = tubeQuadLodGeometry.auditTopology()

    /**
     * Skins vertex [vertexIndex] of [geometry] by [jointPalette] into [out] (for live deformed
     * quad wireframe overlays).
     */
    fun skinVertexPosition(
        geometry: MeshGeometry,
        vertexIndex: Int,
        jointPalette: FloatArray,
        offsetX: Float,
        out: Vec3f,
    ) {
        val stride = geometry.format.strideFloats
        val base = vertexIndex * stride
        val posOff = geometry.format.floatOffsetOf(VertexSemantic.Position)
        val jOff = geometry.format.floatOffsetOf(VertexSemantic.JointIndices)
        val wOff = geometry.format.floatOffsetOf(VertexSemantic.JointWeights)
        val px = geometry.vertices[base + posOff]
        val py = geometry.vertices[base + posOff + 1]
        val pz = geometry.vertices[base + posOff + 2]
        var sx = 0f
        var sy = 0f
        var sz = 0f
        for (slot in 0 until 4) {
            val w = geometry.vertices[base + wOff + slot]
            if (w > 0f) {
                val j = geometry.vertices[base + jOff + slot].toRawBits()
                val m = j * 16
                if (m + 15 < jointPalette.size) {
                    sx += (jointPalette[m] * px + jointPalette[m + 4] * py + jointPalette[m + 8] * pz + jointPalette[m + 12]) * w
                    sy += (jointPalette[m + 1] * px + jointPalette[m + 5] * py + jointPalette[m + 9] * pz + jointPalette[m + 13]) * w
                    sz += (jointPalette[m + 2] * px + jointPalette[m + 6] * py + jointPalette[m + 10] * pz + jointPalette[m + 14]) * w
                }
            }
        }
        out.set(sx + offsetX, sy, sz)
    }

    private fun buildBipedSkin(): Skin {
        val globals = Array(BIPED_JOINT_COUNT) { Mat4() }
        fun visit(bone: Int, parent: Mat4?) {
            val local = bipedSkeleton.bones[bone].localTransform()
            globals[bone] = if (parent == null) local else Mat4.multiplyColumnMajor(parent, local)
            bipedSkeleton.bones[bone].children.forEach { visit(it, globals[bone]) }
        }
        visit(0, null)
        val joints = (0 until BIPED_JOINT_COUNT).toList()
        return Skin(joints, joints.map { requireNotNull(globals[it].inverse()) })
    }

    private fun buildBipedGeometry(): MeshGeometry {
        // 7 crisp boxes: pelvis (0), left thigh (1), left shin (2), left boot (3), right thigh (4), right shin (5), right boot (6).
        val boxCount = 7
        val verts = InterleavedVertices(VertexFormat.PositionNormalColorSkin, boxCount * 24)
        val indices = ArrayList<Int>(boxCount * 36)
        val hipY = HIPS_Y - 0.10f
        val kneeY = hipY - UPPER_LEG_LEN
        val ankleY = kneeY - LOWER_LEG_LEN

        appendRigBox(verts, indices, 0, 0f, HIPS_Y + 0.05f, 0f, 0.64f, 0.24f, 0.30f, 0, 0.88f, 0.66f, 0.22f)
        appendRigBox(verts, indices, 1, -HIP_HALF_X, (hipY + kneeY) * 0.5f, 0f, 0.19f, UPPER_LEG_LEN * 0.48f, 0.19f, 1, 0.22f, 0.72f, 0.88f)
        appendRigBox(verts, indices, 2, -HIP_HALF_X, (kneeY + ankleY) * 0.5f, 0f, 0.16f, LOWER_LEG_LEN * 0.48f, 0.16f, 2, 0.20f, 0.56f, 0.86f)
        appendRigBox(verts, indices, 3, -HIP_HALF_X, ankleY - 0.05f, 0.18f, 0.17f, 0.08f, 0.34f, 3, 0.96f, 0.64f, 0.18f)
        appendRigBox(verts, indices, 4, HIP_HALF_X, (hipY + kneeY) * 0.5f, 0f, 0.19f, UPPER_LEG_LEN * 0.48f, 0.19f, 4, 0.86f, 0.38f, 0.46f)
        appendRigBox(verts, indices, 5, HIP_HALF_X, (kneeY + ankleY) * 0.5f, 0f, 0.16f, LOWER_LEG_LEN * 0.48f, 0.16f, 5, 0.76f, 0.28f, 0.44f)
        appendRigBox(verts, indices, 6, HIP_HALF_X, ankleY - 0.05f, 0.18f, 0.17f, 0.08f, 0.34f, 6, 0.96f, 0.64f, 0.18f)
        return verts.build(indices.toIntArray())
    }

    @Suppress("LongParameterList")
    private fun appendRigBox(
        verts: InterleavedVertices,
        indices: MutableList<Int>,
        boxIndex: Int,
        cx: Float,
        cy: Float,
        cz: Float,
        hx: Float,
        hy: Float,
        hz: Float,
        joint: Int,
        r: Float,
        g: Float,
        b: Float,
    ) {
        val base = boxIndex * 24
        val faces = arrayOf(
            // +Z, -Z, +X, -X, +Y, -Y: (nx, ny, nz, 4 corners in CCW order)
            floatArrayOf(0f, 0f, 1f, -hx, -hy, hz, hx, -hy, hz, hx, hy, hz, -hx, hy, hz),
            floatArrayOf(0f, 0f, -1f, hx, -hy, -hz, -hx, -hy, -hz, -hx, hy, -hz, hx, hy, -hz),
            floatArrayOf(1f, 0f, 0f, hx, -hy, hz, hx, -hy, -hz, hx, hy, -hz, hx, hy, hz),
            floatArrayOf(-1f, 0f, 0f, -hx, -hy, -hz, -hx, -hy, hz, -hx, hy, hz, -hx, hy, -hz),
            floatArrayOf(0f, 1f, 0f, -hx, hy, hz, hx, hy, hz, hx, hy, -hz, -hx, hy, -hz),
            floatArrayOf(0f, -1f, 0f, -hx, -hy, -hz, hx, -hy, -hz, hx, -hy, hz, -hx, -hy, hz),
        )
        for (f in 0 until 6) {
            val fd = faces[f]
            val vBase = base + f * 4
            for (c in 0 until 4) {
                val vi = vBase + c
                verts.put(vi, VertexSemantic.Position, cx + fd[3 + c * 3], cy + fd[4 + c * 3], cz + fd[5 + c * 3])
                verts.put(vi, VertexSemantic.Normal, fd[0], fd[1], fd[2])
                verts.put(vi, VertexSemantic.Color, r, g, b)
                verts.put(vi, VertexSemantic.JointIndices, Float.fromBits(joint), Float.fromBits(0), Float.fromBits(0), Float.fromBits(0))
                verts.put(vi, VertexSemantic.JointWeights, 1f, 0f, 0f, 0f)
            }
            indices.add(vBase)
            indices.add(vBase + 1)
            indices.add(vBase + 2)
            indices.add(vBase)
            indices.add(vBase + 2)
            indices.add(vBase + 3)
        }
    }
}
