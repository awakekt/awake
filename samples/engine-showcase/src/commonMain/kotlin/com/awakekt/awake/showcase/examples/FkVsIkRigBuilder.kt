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
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.geometry.VertexSemantic
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.inverse
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Procedural skinned meshes, skeletons, and skins shared by the Segmented FK vs. Spline/Ribbon IK
 * showcase and headless render-diff tests.
 *
 * Both rigs use the exact same mesh topology and vertex colours so any pixel difference when
 * overlaid at the same transform comes purely from kinematics and deformation.
 */
internal object FkVsIkRigBuilder {
    const val JOINT_COUNT = 9
    const val RIG_LENGTH = 4.0f
    const val SEGMENT_LENGTH = RIG_LENGTH / (JOINT_COUNT - 1)

    private const val TUBE_RINGS = 48
    private const val TUBE_SIDES = 16
    private const val TUBE_BASE_RADIUS = 0.34f
    private const val TUBE_TIP_RADIUS = 0.14f

    private const val RIBBON_RINGS = 48
    private const val RIBBON_HALF_WIDTH = 0.38f
    private const val RIBBON_HALF_THICK = 0.025f

    /** Standard top-down parent-child FK chain (`seg_0 -> seg_1 -> ... -> seg_8`). */
    val fkSkeleton: Skeleton = run {
        val bones = List(JOINT_COUNT) { i ->
            Bone(
                translation = if (i == 0) Vec3f(0f, 0f, 0f) else Vec3f(0f, SEGMENT_LENGTH, 0f),
                rotation = Quat.IDENTITY,
                scale = Vec3f(1f, 1f, 1f),
                matrix = null,
                children = if (i + 1 < JOINT_COUNT) listOf(i + 1) else emptyList(),
                name = "fk_$i",
            )
        }
        Skeleton(bones, roots = listOf(0))
    }

    val fkChain: List<Int> = List(JOINT_COUNT) { it }
    val fkSkin: Skin = buildSkin(fkSkeleton, fkChain)

    /** Classic Ribbon IK layout: sibling deform joints under one unscaled root (`ribbon_root -> ribbon_0..8`). */
    val ribbonSkeleton: Skeleton = run {
        val bones = buildList {
            add(
                Bone(
                    translation = Vec3f(0f, 0f, 0f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3f(1f, 1f, 1f),
                    matrix = null,
                    children = List(JOINT_COUNT) { it + 1 },
                    name = "ribbon_root",
                ),
            )
            for (i in 0 until JOINT_COUNT) {
                add(
                    Bone(
                        translation = Vec3f(0f, i * SEGMENT_LENGTH, 0f),
                        rotation = Quat.IDENTITY,
                        scale = Vec3f(1f, 1f, 1f),
                        matrix = null,
                        children = emptyList(),
                        name = "ribbon_$i",
                    ),
                )
            }
        }
        Skeleton(bones, roots = listOf(0))
    }

    val ribbonChain: List<Int> = List(JOINT_COUNT) { it + 1 }
    val ribbonSkin: Skin = buildSkin(ribbonSkeleton, ribbonChain)

    /** 3-joint analytic Two-Bone limb (`limb_root -> limb_mid -> limb_tip`, two 2.0m segments). */
    val twoBoneSkeleton: Skeleton = Skeleton(
        bones = listOf(
            Bone(Vec3f(0f, 0f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(1), "limb_root"),
            Bone(Vec3f(0f, RIG_LENGTH * 0.5f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(2), "limb_mid"),
            Bone(Vec3f(0f, RIG_LENGTH * 0.5f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "limb_tip"),
        ),
        roots = listOf(0),
    )

    val twoBoneChain: List<Int> = listOf(0, 1, 2)

    /** Tapered 4m tube/tail skinned across [JOINT_COUNT] joints with an axial stripe so twist reads clearly. */
    val tubeGeometry: MeshGeometry = buildTubeGeometry()

    /** Flat 4m double-sided ribbon skinned across [JOINT_COUNT] joints with colour-coded left/right edges. */
    val ribbonGeometry: MeshGeometry = buildRibbonGeometry()

    private fun buildSkin(skeleton: Skeleton, joints: List<Int>): Skin {
        val globals = Array(skeleton.bones.size) { Mat4() }
        fun visit(bone: Int, parent: Mat4?) {
            val local = skeleton.bones[bone].localTransform()
            globals[bone] = if (parent == null) local else Mat4.multiplyColumnMajor(parent, local)
            skeleton.bones[bone].children.forEach { visit(it, globals[bone]) }
        }
        skeleton.roots.forEach { visit(it, null) }
        return Skin(joints, joints.map { requireNotNull(globals[it].inverse()) })
    }

    private fun buildTubeGeometry(): MeshGeometry {
        val ringStride = TUBE_SIDES + 1
        val bodyVerts = (TUBE_RINGS + 1) * ringStride
        // +2 center vertices + 2 cap rings for clean flat end-cap normals.
        val totalVerts = bodyVerts + 2 + ringStride * 2
        val verts = InterleavedVertices(VertexFormat.PositionNormalColorSkin, totalVerts)
        val indices = ArrayList<Int>(TUBE_RINGS * TUBE_SIDES * 6 + TUBE_SIDES * 6)

        for (ring in 0..TUBE_RINGS) {
            val v = ring.toFloat() / TUBE_RINGS
            val y = v * RIG_LENGTH
            val radius = TUBE_BASE_RADIUS + (TUBE_TIP_RADIUS - TUBE_BASE_RADIUS) * v
            val band = if ((ring / 3) % 2 == 0) 1.0f else 0.84f

            for (side in 0..TUBE_SIDES) {
                val u = side.toFloat() / TUBE_SIDES
                val angle = (u * 2.0 * PI).toFloat()
                val nx = sin(angle)
                val nz = cos(angle)
                val idx = ring * ringStride + side

                verts.put(idx, VertexSemantic.Position, nx * radius, y, nz * radius)
                verts.put(idx, VertexSemantic.Normal, nx, 0f, nz)
                // Bright gold stripe along +Z (nz > 0.85) makes axial twist immediately visible.
                val (r, g, b) = when {
                    nz > 0.84f -> Triple(0.98f * band, 0.68f * band, 0.16f * band)
                    nx > 0.5f -> Triple(0.22f * band, 0.68f * band, 0.86f * band)
                    nx < -0.5f -> Triple(0.84f * band, 0.34f * band, 0.42f * band)
                    else -> Triple(0.76f * band, 0.80f * band, 0.86f * band)
                }
                verts.put(idx, VertexSemantic.Color, r, g, b)
                writeLinearSkinWeights(verts, idx, y)
            }
        }

        for (ring in 0 until TUBE_RINGS) {
            for (side in 0 until TUBE_SIDES) {
                val a = ring * ringStride + side
                val b = a + 1
                val c = (ring + 1) * ringStride + side
                val d = c + 1
                indices.add(a)
                indices.add(b)
                indices.add(d)
                indices.add(a)
                indices.add(d)
                indices.add(c)
            }
        }

        appendTubeCaps(verts, indices, bodyVerts, ringStride)
        return verts.build(indices.toIntArray())
    }

    private fun appendTubeCaps(
        verts: InterleavedVertices,
        indices: MutableList<Int>,
        bodyVerts: Int,
        ringStride: Int,
    ) {
        val bottomCenter = bodyVerts
        val bottomRingStart = bodyVerts + 1
        val topCenter = bottomRingStart + ringStride
        val topRingStart = topCenter + 1

        verts.put(bottomCenter, VertexSemantic.Position, 0f, 0f, 0f)
        verts.put(bottomCenter, VertexSemantic.Normal, 0f, -1f, 0f)
        verts.put(bottomCenter, VertexSemantic.Color, 0.45f, 0.50f, 0.58f)
        writeLinearSkinWeights(verts, bottomCenter, 0f)

        verts.put(topCenter, VertexSemantic.Position, 0f, RIG_LENGTH, 0f)
        verts.put(topCenter, VertexSemantic.Normal, 0f, 1f, 0f)
        verts.put(topCenter, VertexSemantic.Color, 0.98f, 0.72f, 0.22f)
        writeLinearSkinWeights(verts, topCenter, RIG_LENGTH)

        for (side in 0..TUBE_SIDES) {
            val angle = (side.toFloat() / TUBE_SIDES * 2.0 * PI).toFloat()
            val sx = sin(angle)
            val sz = cos(angle)

            val bi = bottomRingStart + side
            verts.put(bi, VertexSemantic.Position, sx * TUBE_BASE_RADIUS, 0f, sz * TUBE_BASE_RADIUS)
            verts.put(bi, VertexSemantic.Normal, 0f, -1f, 0f)
            verts.put(bi, VertexSemantic.Color, 0.45f, 0.50f, 0.58f)
            writeLinearSkinWeights(verts, bi, 0f)

            val ti = topRingStart + side
            verts.put(ti, VertexSemantic.Position, sx * TUBE_TIP_RADIUS, RIG_LENGTH, sz * TUBE_TIP_RADIUS)
            verts.put(ti, VertexSemantic.Normal, 0f, 1f, 0f)
            verts.put(ti, VertexSemantic.Color, 0.98f, 0.72f, 0.22f)
            writeLinearSkinWeights(verts, ti, RIG_LENGTH)
        }

        for (side in 0 until TUBE_SIDES) {
            indices.add(bottomCenter)
            indices.add(bottomRingStart + side + 1)
            indices.add(bottomRingStart + side)

            indices.add(topCenter)
            indices.add(topRingStart + side)
            indices.add(topRingStart + side + 1)
        }
    }

    private fun buildRibbonGeometry(): MeshGeometry {
        // Extruded thin ribbon strip: 4 faces per ring (front +Z, back -Z, right +X, left -X),
        // split vertices per face for crisp flat normals (8 vertices per ring).
        val vertsPerRing = 8
        val totalVerts = (RIBBON_RINGS + 1) * vertsPerRing
        val verts = InterleavedVertices(VertexFormat.PositionNormalColorSkin, totalVerts)
        val indices = ArrayList<Int>(RIBBON_RINGS * 4 * 6)

        val hw = RIBBON_HALF_WIDTH
        val ht = RIBBON_HALF_THICK

        for (ring in 0..RIBBON_RINGS) {
            val v = ring.toFloat() / RIBBON_RINGS
            val y = v * RIG_LENGTH
            val band = if ((ring / 3) % 2 == 0) 1.0f else 0.86f
            val base = ring * vertsPerRing

            // Front face (+Z): left (-X, cyan) to right (+X, warm amber)
            putRibbonVertex(verts, base + 0, -hw, y, ht, 0f, 0f, 1f, 0.16f * band, 0.74f * band, 0.88f * band)
            putRibbonVertex(verts, base + 1, hw, y, ht, 0f, 0f, 1f, 0.96f * band, 0.56f * band, 0.18f * band)
            // Back face (-Z): reversed color gradient so flips/twists read immediately
            putRibbonVertex(verts, base + 2, hw, y, -ht, 0f, 0f, -1f, 0.82f * band, 0.34f * band, 0.44f * band)
            putRibbonVertex(verts, base + 3, -hw, y, -ht, 0f, 0f, -1f, 0.24f * band, 0.46f * band, 0.82f * band)
            // Right edge (+X)
            putRibbonVertex(verts, base + 4, hw, y, ht, 1f, 0f, 0f, 0.98f * band, 0.68f * band, 0.20f * band)
            putRibbonVertex(verts, base + 5, hw, y, -ht, 1f, 0f, 0f, 0.98f * band, 0.68f * band, 0.20f * band)
            // Left edge (-X)
            putRibbonVertex(verts, base + 6, -hw, y, -ht, -1f, 0f, 0f, 0.18f * band, 0.80f * band, 0.92f * band)
            putRibbonVertex(verts, base + 7, -hw, y, ht, -1f, 0f, 0f, 0.18f * band, 0.80f * band, 0.92f * band)
        }

        for (ring in 0 until RIBBON_RINGS) {
            val r0 = ring * vertsPerRing
            val r1 = (ring + 1) * vertsPerRing
            for (face in 0 until 4) {
                val a = r0 + face * 2
                val b = a + 1
                val c = r1 + face * 2
                val d = c + 1
                indices.add(a)
                indices.add(b)
                indices.add(d)
                indices.add(a)
                indices.add(d)
                indices.add(c)
            }
        }

        return verts.build(indices.toIntArray())
    }

    @Suppress("LongParameterList")
    private fun putRibbonVertex(
        verts: InterleavedVertices,
        index: Int,
        x: Float,
        y: Float,
        z: Float,
        nx: Float,
        ny: Float,
        nz: Float,
        r: Float,
        g: Float,
        b: Float,
    ) {
        verts.put(index, VertexSemantic.Position, x, y, z)
        verts.put(index, VertexSemantic.Normal, nx, ny, nz)
        verts.put(index, VertexSemantic.Color, r, g, b)
        writeLinearSkinWeights(verts, index, y)
    }

    private fun writeLinearSkinWeights(verts: InterleavedVertices, index: Int, y: Float) {
        val scaled = ((y / RIG_LENGTH) * (JOINT_COUNT - 1)).coerceIn(0f, (JOINT_COUNT - 1).toFloat())
        val j0 = floor(scaled).toInt().coerceIn(0, JOINT_COUNT - 2)
        val j1 = j0 + 1
        val w1 = (scaled - j0).coerceIn(0f, 1f)
        val w0 = 1f - w1
        verts.put(
            index,
            VertexSemantic.JointIndices,
            Float.fromBits(j0),
            Float.fromBits(j1),
            Float.fromBits(0),
            Float.fromBits(0),
        )
        verts.put(index, VertexSemantic.JointWeights, w0, w1, 0f, 0f)
    }
}
