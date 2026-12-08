/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.geometry

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MeshAttributeTransferTest {
    @Test
    fun transfersUvsAndNormalsOntoCatmullClarkSubdividedTorsoWithCleanSeamSeparation() {
        val source = buildSkinnedUvTorso(radius = 0.5f, height = 1.0f, rings = 6, sectors = 12)

        // Weld positions, quadrangulate into clean quads, and Catmull-Clark subdivide (no UVs/normals).
        val welded = MeshHealer.weld(extractPositions(source), source.indices, tolerance = 1e-4f)
        val quadMesh = MeshQuadrangulator.quadrangulate(welded.positions, welded.indices)
        val subdivided = MeshQuadrangulator.subdivideCatmullClark(quadMesh)
        val subIndices = subdivided.toTriangles()
        val subVertCount = subdivided.positions.size / 3

        // Build a raw PositionColor mesh with no UVs or normals (just like post-retopo geometry).
        val rawVerts = InterleavedVertices(VertexFormat.PositionColor, subVertCount)
        for (v in 0 until subVertCount) {
            rawVerts.put(
                v,
                VertexSemantic.Position,
                subdivided.positions[v * 3],
                subdivided.positions[v * 3 + 1],
                subdivided.positions[v * 3 + 2],
            )
            rawVerts.put(v, VertexSemantic.Color, 1f, 1f, 1f)
        }
        val rawSubdivided = rawVerts.build(subIndices)

        val uvMesh = rawSubdivided.transferUvs(source, normalWeight = 0.01f, preserveSeams = true)
        assertEquals(VertexFormat.PositionNormalColorUv, uvMesh.format)
        assertEquals(subIndices.size, uvMesh.indices.size)
        val outVertCount = uvMesh.vertices.size / uvMesh.format.strideFloats
        assertTrue(outVertCount > subVertCount, "Expected UV seam vertices to split cleanly")
        assertTorsoUvsAndNoSeamWrap(uvMesh)

        // Verify seamless chaining straight into transferSkinWeights(source).
        val skinned = uvMesh.transferSkinWeights(source)
        assertEquals(VertexFormat.PositionNormalColorUvSkin, skinned.format)
        val skStride = skinned.format.strideFloats
        val wOff = skinned.format.floatOffsetOf(VertexSemantic.JointWeights)
        val skCount = skinned.vertices.size / skStride
        for (v in 0 until skCount) {
            val wb = v * skStride + wOff
            val sum = skinned.vertices[wb] + skinned.vertices[wb + 1] + skinned.vertices[wb + 2] + skinned.vertices[wb + 3]
            assertEquals(1f, sum, 1e-4f)
        }
    }

    private fun assertTorsoUvsAndNoSeamWrap(uvMesh: MeshGeometry) {
        val stride = uvMesh.format.strideFloats
        val posOff = uvMesh.format.floatOffsetOf(VertexSemantic.Position)
        val normOff = uvMesh.format.floatOffsetOf(VertexSemantic.Normal)
        val uvOff = uvMesh.format.floatOffsetOf(VertexSemantic.Uv)
        val outVertCount = uvMesh.vertices.size / stride
        var maxVErr = 0f
        var maxCyclicUErr = 0f
        for (v in 0 until outVertCount) {
            val base = v * stride
            val x = uvMesh.vertices[base + posOff]
            val y = uvMesh.vertices[base + posOff + 1]
            val z = uvMesh.vertices[base + posOff + 2]
            val nx = uvMesh.vertices[base + normOff]
            val ny = uvMesh.vertices[base + normOff + 1]
            val nz = uvMesh.vertices[base + normOff + 2]
            assertEquals(1f, sqrt(nx * nx + ny * ny + nz * nz), 1e-3f, "Transferred normal must be unit length")

            val u = uvMesh.vertices[base + uvOff]
            val vv = uvMesh.vertices[base + uvOff + 1]
            val angle = atan2(z, x).let { if (it < 0f) it + TWO_PI else it }
            val rawDu = abs(u - angle / TWO_PI)
            maxCyclicUErr = maxOf(maxCyclicUErr, minOf(rawDu, 1f - rawDu))
            maxVErr = maxOf(maxVErr, abs(vv - y))
        }
        assertTrue(maxCyclicUErr < 0.05f, "Expected bounded U error < 0.05, got $maxCyclicUErr")
        assertTrue(maxVErr < 0.05f, "Expected bounded V error < 0.05, got $maxVErr")

        val triCount = uvMesh.indices.size / 3
        for (t in 0 until triCount) {
            val u0 = uvMesh.vertices[uvMesh.indices[t * 3] * stride + uvOff]
            val u1 = uvMesh.vertices[uvMesh.indices[t * 3 + 1] * stride + uvOff]
            val u2 = uvMesh.vertices[uvMesh.indices[t * 3 + 2] * stride + uvOff]
            val uSpan = maxOf(u0, u1, u2) - minOf(u0, u1, u2)
            assertTrue(uSpan < 0.25f, "Triangle $t wrapped across the UV seam with uSpan=$uSpan ($u0, $u1, $u2)")
        }
    }

    @Test
    fun normalWeightPreventsFrontAndBackUvIslandsFromBleedingOnThinShell() {
        // Build a thin front/back shell (z = +0.005 front island u in [0.0..0.4], z = -0.005 back island u in [0.6..1.0]).
        val source = buildThinFrontBackShell(zHalfThickness = 0.005f)
        // Target shell sits slightly shifted (front at +0.002, back at -0.002) with opposite face normals.
        val target = buildThinFrontBackShell(zHalfThickness = 0.002f, zeroUvs = true)

        val transferred = target.transferUvs(source, normalWeight = 0.01f, preserveSeams = true)
        val stride = transferred.format.strideFloats
        val normOff = transferred.format.floatOffsetOf(VertexSemantic.Normal)
        val uvOff = transferred.format.floatOffsetOf(VertexSemantic.Uv)
        val vertCount = transferred.vertices.size / stride

        var frontChecked = 0
        var backChecked = 0
        for (v in 0 until vertCount) {
            val base = v * stride
            val nz = transferred.vertices[base + normOff + 2]
            val u = transferred.vertices[base + uvOff]
            if (nz > 0.5f) {
                assertTrue(u <= 0.41f, "Front-facing vertex bled into back UV island: u=$u")
                frontChecked++
            } else if (nz < -0.5f) {
                assertTrue(u >= 0.59f, "Back-facing vertex bled into front UV island: u=$u")
                backChecked++
            }
        }
        assertTrue(frontChecked > 0 && backChecked > 0)
    }

    private companion object {
        const val TWO_PI = (2.0 * PI).toFloat()

        fun buildSkinnedUvTorso(radius: Float, height: Float, rings: Int, sectors: Int): MeshGeometry {
            val fmt = VertexFormat.PositionNormalColorUvSkin
            val cols = sectors + 1
            val verts = InterleavedVertices(fmt, (rings + 1) * cols)
            for (r in 0..rings) {
                val fracY = r.toFloat() / rings
                val y = fracY * height
                for (s in 0..sectors) {
                    val fracU = s.toFloat() / sectors
                    val a = fracU * TWO_PI
                    val nx = cos(a)
                    val nz = sin(a)
                    val idx = r * cols + s
                    verts.put(idx, VertexSemantic.Position, nx * radius, y, nz * radius)
                    verts.put(idx, VertexSemantic.Normal, nx, 0f, nz)
                    verts.put(idx, VertexSemantic.Color, 1f, 1f, 1f)
                    verts.put(idx, VertexSemantic.Uv, fracU, fracY)
                    verts.put(
                        idx,
                        VertexSemantic.JointIndices,
                        Float.fromBits(0),
                        Float.fromBits(1),
                        Float.fromBits(0),
                        Float.fromBits(0),
                    )
                    verts.put(idx, VertexSemantic.JointWeights, 1f - fracY, fracY, 0f, 0f)
                }
            }
            val indices = IntArray(rings * sectors * 6)
            var p = 0
            for (r in 0 until rings) {
                for (s in 0 until sectors) {
                    val a = r * cols + s
                    val b = a + 1
                    val c = (r + 1) * cols + s
                    val d = c + 1
                    // Outward CCW winding around +Y cylinder.
                    indices[p++] = a; indices[p++] = c; indices[p++] = b
                    indices[p++] = b; indices[p++] = c; indices[p++] = d
                }
            }
            return verts.build(indices)
        }

        fun buildThinFrontBackShell(zHalfThickness: Float, zeroUvs: Boolean = false): MeshGeometry {
            val fmt = VertexFormat.PositionNormalColorUv
            val verts = InterleavedVertices(fmt, 8)
            // Front quad (+Z normal), UV u in [0.0, 0.4]
            val fU0 = if (zeroUvs) 0f else 0.0f
            val fU1 = if (zeroUvs) 0f else 0.4f
            verts.put(0, VertexSemantic.Position, -0.5f, 0f, zHalfThickness)
            verts.put(1, VertexSemantic.Position, 0.5f, 0f, zHalfThickness)
            verts.put(2, VertexSemantic.Position, 0.5f, 1f, zHalfThickness)
            verts.put(3, VertexSemantic.Position, -0.5f, 1f, zHalfThickness)
            for (i in 0..3) {
                verts.put(i, VertexSemantic.Normal, 0f, 0f, 1f)
                verts.put(i, VertexSemantic.Color, 1f, 1f, 1f)
            }
            verts.put(0, VertexSemantic.Uv, fU0, 0f)
            verts.put(1, VertexSemantic.Uv, fU1, 0f)
            verts.put(2, VertexSemantic.Uv, fU1, 1f)
            verts.put(3, VertexSemantic.Uv, fU0, 1f)

            // Back quad (-Z normal), UV u in [0.6, 1.0]
            val bU0 = if (zeroUvs) 0f else 0.6f
            val bU1 = if (zeroUvs) 0f else 1.0f
            verts.put(4, VertexSemantic.Position, -0.5f, 0f, -zHalfThickness)
            verts.put(5, VertexSemantic.Position, 0.5f, 0f, -zHalfThickness)
            verts.put(6, VertexSemantic.Position, 0.5f, 1f, -zHalfThickness)
            verts.put(7, VertexSemantic.Position, -0.5f, 1f, -zHalfThickness)
            for (i in 4..7) {
                verts.put(i, VertexSemantic.Normal, 0f, 0f, -1f)
                verts.put(i, VertexSemantic.Color, 1f, 1f, 1f)
            }
            verts.put(4, VertexSemantic.Uv, bU0, 0f)
            verts.put(5, VertexSemantic.Uv, bU1, 0f)
            verts.put(6, VertexSemantic.Uv, bU1, 1f)
            verts.put(7, VertexSemantic.Uv, bU0, 1f)

            // Front CCW (+Z), Back CCW (-Z).
            val indices = intArrayOf(
                0, 1, 2, 0, 2, 3,
                4, 6, 5, 4, 7, 6,
            )
            return verts.build(indices)
        }
    }
}
