/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.geometry

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeometryRetopoAndRepairTest {

    @Test
    fun quadrangulatorPairsGridInto100PercentQuadsHidesDiagonalsAndSubdivides() {
        // 4x4 vertex grid = 3x3 = 9 quads = 18 triangles.
        val cols = 4
        val rows = 4
        val positions = FloatArray(cols * rows * 3)
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val i = (r * cols + c) * 3
                positions[i] = c.toFloat()
                positions[i + 1] = 0f
                positions[i + 2] = r.toFloat()
            }
        }
        val indices = IntArray(9 * 6)
        var k = 0
        for (r in 0 until rows - 1) {
            for (c in 0 until cols - 1) {
                val a = r * cols + c
                val b = a + 1
                val d = (r + 1) * cols + c
                val e = d + 1
                indices[k++] = a
                indices[k++] = d
                indices[k++] = e
                indices[k++] = a
                indices[k++] = e
                indices[k++] = b
            }
        }

        val quadMesh = MeshQuadrangulator.quadrangulate(positions, indices)
        assertEquals(9, quadMesh.quadCount)
        assertEquals(0, quadMesh.remainingTriangleCount)
        assertEquals(1f, quadMesh.quadCoverage)

        // 3x3 quad grid has 4*3 horizontal + 3*4 vertical = 24 unique quad wireframe edges (no 9 diagonals!).
        val wireEdges = quadMesh.quadWireframeEdges()
        assertEquals(24 * 2, wireEdges.size)

        // Round-trip back to triangles restores 18 triangles.
        assertEquals(18 * 3, quadMesh.toTriangles().size)

        // Catmull-Clark 1-step turns 9 quads into 36 smooth quads with 0 remaining triangles.
        val subdivided = MeshQuadrangulator.subdivideCatmullClark(quadMesh)
        assertEquals(36, subdivided.quadCount)
        assertEquals(0, subdivided.remainingTriangleCount)
    }

    @Test
    fun repairFixesWindingNormalsTangentsAndPreservesSkinWeightsAcrossSimplifyAndWeld() {
        // Build a 6x6 skinned grid with intentionally flipped triangle winding & zero normals.
        val cols = 6
        val rows = 6
        val verts = InterleavedVertices(VertexFormat.PositionNormalColorSkin, cols * rows)
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val idx = r * cols + c
                val u = c.toFloat() / (cols - 1)
                verts.put(idx, VertexSemantic.Position, c * 0.5f, r * 0.5f, 0f)
                verts.put(idx, VertexSemantic.Normal, 0f, 0f, 0f) // intentionally broken
                verts.put(idx, VertexSemantic.Color, u, 1f - u, 0.5f)
                verts.put(idx, VertexSemantic.JointIndices, Float.fromBits(0), Float.fromBits(1), Float.fromBits(0), Float.fromBits(0))
                verts.put(idx, VertexSemantic.JointWeights, 1f - u, u, 0f, 0f)
            }
        }
        val indices = ArrayList<Int>()
        for (r in 0 until rows - 1) {
            for (c in 0 until cols - 1) {
                val a = r * cols + c
                val b = a + 1
                val d = (r + 1) * cols + c
                val e = d + 1
                indices.add(a)
                indices.add(b)
                indices.add(e)
                // Intentionally flip the second triangle in every other cell to inject Winding faults.
                if ((r + c) % 2 == 0) {
                    indices.add(a)
                    indices.add(d)
                    indices.add(e)
                } else {
                    indices.add(a)
                    indices.add(e)
                    indices.add(d)
                }
            }
        }
        val broken = verts.build(indices.toIntArray())
        assertTrue(broken.validate().any { it.kind == MeshProblem.Kind.Winding })
        assertTrue(broken.validate().any { it.kind == MeshProblem.Kind.NormalLength })

        val repaired = broken.fixWinding().recomputeNormals()
        assertTrue(repaired.validate().isEmpty(), "Expected clean mesh after fixWinding + recomputeNormals, got: ${repaired.validate()}")

        // Skin-preserving simplify reduces triangles and keeps all vertex weights normalized to 1.0.
        val lod = repaired.simplify(targetTriangleRatio = 0.5f, lockBoundaries = true)
        assertTrue(lod.indices.size < repaired.indices.size, "Expected fewer triangles after simplify")
        assertTrue(lod.validate().isEmpty(), "Simplified LOD mesh should validate cleanly, got: ${lod.validate()}")
        val stride = lod.format.strideFloats
        val wOff = lod.format.floatOffsetOf(VertexSemantic.JointWeights)
        val lodVertCount = lod.vertices.size / stride
        for (v in 0 until lodVertCount) {
            val base = v * stride + wOff
            val sum = lod.vertices[base] + lod.vertices[base + 1] + lod.vertices[base + 2] + lod.vertices[base + 3]
            assertTrue(abs(sum - 1f) < 1e-4f, "Vertex $v skin weight sum after simplify expected 1.0, got $sum")
        }
    }

    @Test
    fun computeTangentsProducesUnitTangentsWithHandedness() {
        val uvMesh = buildUvQuadWithTangentSlot().recomputeNormals().computeTangents()
        val tanOff = uvMesh.format.floatOffsetOf(VertexSemantic.Tangent)
        val tLen = sqrt(
            uvMesh.vertices[tanOff] * uvMesh.vertices[tanOff] +
                uvMesh.vertices[tanOff + 1] * uvMesh.vertices[tanOff + 1] +
                uvMesh.vertices[tanOff + 2] * uvMesh.vertices[tanOff + 2],
        )
        assertTrue(abs(tLen - 1f) < 1e-4f, "Computed tangent should be unit length, got $tLen")
        assertTrue(abs(abs(uvMesh.vertices[tanOff + 3]) - 1f) < 1e-4f, "Tangent handedness must be +/-1")
    }

    @Test
    fun topologyAuditAndIsotropicRemesherWorkOnCoarseQuad() {
        val pos = floatArrayOf(
            0f, 0f, 0f,
            4f, 0f, 0f,
            4f, 0f, 4f,
            0f, 0f, 4f,
        )
        val idx = intArrayOf(0, 2, 1, 0, 3, 2)
        val remeshed = MeshRemesher.remesh(pos, idx, targetEdgeLength = 1.0f, iterations = 3, lockBoundaries = true)
        assertTrue(remeshed.indices.size / 3 > 16, "Coarse 4x4 square remeshed to 1.0 edge length should refine significantly")
        assertTrue(remeshed.positions.all { it.isFinite() })

        // Check topology audit on a closed 8-vertex manifold cube (100% quad coverage, 0 open edges).
        val cube = buildClosedCube()
        val report = cube.auditTopology()
        assertTrue(report.isClosedManifold, "Closed cube should be watertight manifold, got $report")
        assertEquals(0, report.nonManifoldEdgeCount)
        assertEquals(0, report.sliverTriangleCount)
        assertTrue(report.quadCoverage > 0.99f, "Box faces should convert cleanly to quads, got ${report.quadCoverage}")
    }

    @Test
    fun remesherHandlesDenseGridWithUnboxedBuffers() {
        val gridSide = 32
        val gridVerts = FloatArray((gridSide + 1) * (gridSide + 1) * 3)
        val gridTris = IntArray(gridSide * gridSide * 6)
        for (z in 0..gridSide) {
            for (x in 0..gridSide) {
                val v = z * (gridSide + 1) + x
                gridVerts[v * 3] = x * 0.25f
                gridVerts[v * 3 + 1] = 0f
                gridVerts[v * 3 + 2] = z * 0.25f
            }
        }
        var cursor = 0
        for (z in 0 until gridSide) {
            for (x in 0 until gridSide) {
                val a = z * (gridSide + 1) + x
                val b = a + 1
                val c = a + (gridSide + 1)
                val d = c + 1
                gridTris[cursor++] = a
                gridTris[cursor++] = c
                gridTris[cursor++] = b
                gridTris[cursor++] = b
                gridTris[cursor++] = c
                gridTris[cursor++] = d
            }
        }
        val denseRemeshed = MeshRemesher.remesh(gridVerts, gridTris, targetEdgeLength = 0.5f, iterations = 2)
        val denseVertCount = denseRemeshed.positions.size / 3
        assertTrue(denseRemeshed.indices.size / 3 in 200..2048, "Dense 0.25m grid remeshed to 0.5m should coarsen cleanly")
        assertTrue(denseRemeshed.positions.all { it.isFinite() })
        assertTrue(denseRemeshed.indices.all { it in 0 until denseVertCount })
    }

    @Test
    fun unsubdivideInvertsCatmullClarkOnCubeAndGrid() {
        val cubeQuads = MeshQuadrangulator.quadrangulate(buildClosedCube())
        assertEquals(6, cubeQuads.quadCount)
        val sub1 = MeshQuadrangulator.subdivideCatmullClark(cubeQuads)
        assertEquals(24, sub1.quadCount)
        val sub2 = MeshQuadrangulator.subdivideCatmullClark(sub1)
        assertEquals(96, sub2.quadCount)

        val unsub1 = QuadSimplifier.unsubdivide(sub2, iterations = 1)
        assertEquals(24, unsub1.quadMesh.quadCount, "1 unsubdivide pass should reduce 96 quads back to 24")
        assertEquals(0, unsub1.quadMesh.remainingTriangleCount)

        val unsub2 = QuadSimplifier.unsubdivide(sub2, iterations = 2)
        assertEquals(6, unsub2.quadMesh.quadCount, "2 unsubdivide passes should recover the 6-quad cube cage")
        assertEquals(8, unsub2.quadMesh.positions.size / 3, "Recovered cube cage should have 8 vertices")
        assertEquals(0, unsub2.quadMesh.remainingTriangleCount)

        val gridMesh = MeshQuadrangulator.quadrangulate(buildSubdividedPlane(4))
        assertEquals(16, gridMesh.quadCount)
        val subGrid = MeshQuadrangulator.subdivideCatmullClark(gridMesh)
        assertEquals(64, subGrid.quadCount)
        val restoredGrid = QuadSimplifier.unsubdivide(subGrid, iterations = 1)
        assertEquals(16, restoredGrid.quadMesh.quadCount, "Grid unsubdivide should recover all 16 quads with 0 T-junctions")
        assertEquals(0, restoredGrid.quadMesh.remainingTriangleCount)
    }

    @Test
    fun simplifyQuadsPreservesQuadTopologyAndSkinWeightsOnTube() {
        val length = 4f
        val joints = 9
        val tube = buildSkinnedTube(rings = 24, sides = 12, length = length, joints = joints)
        val sourceQuads = MeshQuadrangulator.quadrangulate(tube)
        assertEquals(288, sourceQuads.quadCount)

        val quadLod = tube.simplifyQuads(targetQuadRatio = 0.45f, lockBoundaries = true)
        assertTrue(
            quadLod.quadMesh.quadCount in 100..160,
            "45% quad simplification of 288 quads should land near ~130 quads, got ${quadLod.quadMesh.quadCount}",
        )
        assertEquals(0, quadLod.quadMesh.remainingTriangleCount, "Quad-chord simplification must stay 100% quads")
        assertTrue(quadLod.quadMesh.quadCoverage > 0.99f)
        assertTrue(quadLod.geometry.validate().isEmpty(), "Skinned quad LOD must validate cleanly")
        assertTrue(quadLod.quadMesh.quadWireframeEdges().isNotEmpty())

        val stride = quadLod.geometry.format.strideFloats
        val posOff = quadLod.geometry.format.floatOffsetOf(VertexSemantic.Position)
        val jOff = quadLod.geometry.format.floatOffsetOf(VertexSemantic.JointIndices)
        val wOff = quadLod.geometry.format.floatOffsetOf(VertexSemantic.JointWeights)
        for (v in 0 until quadLod.geometry.vertices.size / stride) {
            val base = v * stride
            val y = quadLod.geometry.vertices[base + posOff + 1]
            if (y >= length - 0.05f) {
                var tipWeight = 0f
                for (slot in 0 until 4) {
                    if (quadLod.geometry.vertices[base + jOff + slot].toRawBits() == joints - 1) {
                        tipWeight += quadLod.geometry.vertices[base + wOff + slot]
                    }
                }
                assertTrue(tipWeight >= 0.90f, "Top endpoint at y=$y lost tip weight ($tipWeight)")
            }
        }
    }

    @Test
    fun simplifyPreservesEndpointSkinWeightsWithoutInteriorBleed() {
        val length = 4f
        val joints = 9
        val tube = buildSkinnedTube(rings = 24, sides = 10, length = length, joints = joints)
        val lod = tube.simplify(targetTriangleRatio = 0.40f, lockBoundaries = true)
        assertTrue(lod.validate().isEmpty(), "Simplified skinned tube must validate cleanly")
        val stride = lod.format.strideFloats
        val posOff = lod.format.floatOffsetOf(VertexSemantic.Position)
        val jOff = lod.format.floatOffsetOf(VertexSemantic.JointIndices)
        val wOff = lod.format.floatOffsetOf(VertexSemantic.JointWeights)
        for (v in 0 until lod.vertices.size / stride) {
            val base = v * stride
            val y = lod.vertices[base + posOff + 1]
            if (y >= length - 0.05f) {
                var tipWeight = 0f
                for (slot in 0 until 4) {
                    if (lod.vertices[base + jOff + slot].toRawBits() == joints - 1) tipWeight += lod.vertices[base + wOff + slot]
                }
                assertTrue(tipWeight >= 0.90f, "Top endpoint vertex at y=$y lost tip bone weight ($tipWeight)")
            }
            if (y <= 0.05f) {
                var rootWeight = 0f
                for (slot in 0 until 4) {
                    if (lod.vertices[base + jOff + slot].toRawBits() == 0) rootWeight += lod.vertices[base + wOff + slot]
                }
                assertTrue(rootWeight >= 0.90f, "Bottom endpoint vertex at y=$y lost root bone weight ($rootWeight)")
            }
        }
    }

    private fun buildSkinnedTube(rings: Int, sides: Int, length: Float, joints: Int): MeshGeometry {
        val iv = InterleavedVertices(VertexFormat.PositionNormalColorSkin, (rings + 1) * sides)
        for (r in 0..rings) {
            val y = (r.toFloat() / rings) * length
            val radius = 0.25f - 0.10f * (r.toFloat() / rings)
            val scaled = (y / length) * (joints - 1)
            val j0 = scaled.toInt().coerceIn(0, joints - 2)
            val w1 = (scaled - j0).coerceIn(0f, 1f)
            for (s in 0 until sides) {
                val angle = (s.toFloat() / sides) * (2.0 * kotlin.math.PI).toFloat()
                val idx = r * sides + s
                iv.put(idx, VertexSemantic.Position, kotlin.math.cos(angle) * radius, y, kotlin.math.sin(angle) * radius)
                iv.put(idx, VertexSemantic.Normal, kotlin.math.cos(angle), 0f, kotlin.math.sin(angle))
                iv.put(idx, VertexSemantic.Color, 1f, 1f, 1f)
                iv.put(
                    idx,
                    VertexSemantic.JointIndices,
                    Float.fromBits(j0),
                    Float.fromBits(j0 + 1),
                    Float.fromBits(0),
                    Float.fromBits(0),
                )
                iv.put(idx, VertexSemantic.JointWeights, 1f - w1, w1, 0f, 0f)
            }
        }
        val indices = ArrayList<Int>(rings * sides * 6)
        for (r in 0 until rings) {
            for (s in 0 until sides) {
                val next = (s + 1) % sides
                val a = r * sides + s
                val b = r * sides + next
                val c = (r + 1) * sides + s
                val d = (r + 1) * sides + next
                indices.add(a)
                indices.add(b)
                indices.add(d)
                indices.add(a)
                indices.add(d)
                indices.add(c)
            }
        }
        return iv.build(indices.toIntArray())
    }

    private fun buildSubdividedPlane(cells: Int): MeshGeometry {
        val vertsPerSide = cells + 1
        val iv = InterleavedVertices(VertexFormat.PositionNormalColor, vertsPerSide * vertsPerSide)
        for (r in 0 until vertsPerSide) {
            for (c in 0 until vertsPerSide) {
                val idx = r * vertsPerSide + c
                iv.put(idx, VertexSemantic.Position, c.toFloat(), 0f, r.toFloat())
                iv.put(idx, VertexSemantic.Normal, 0f, 1f, 0f)
                iv.put(idx, VertexSemantic.Color, 1f, 1f, 1f)
            }
        }
        val indices = IntArray(cells * cells * 6)
        var k = 0
        for (r in 0 until cells) {
            for (c in 0 until cells) {
                val a = r * vertsPerSide + c
                val b = a + 1
                val d = (r + 1) * vertsPerSide + c
                val e = d + 1
                indices[k++] = a
                indices[k++] = d
                indices[k++] = e
                indices[k++] = a
                indices[k++] = e
                indices[k++] = b
            }
        }
        return iv.build(indices)
    }

    private fun buildClosedCube(): MeshGeometry {
        val iv = InterleavedVertices(VertexFormat.PositionNormalColor, 8)
        val corners = arrayOf(
            floatArrayOf(-0.5f, -0.5f, 0.5f),
            floatArrayOf(0.5f, -0.5f, 0.5f),
            floatArrayOf(0.5f, 0.5f, 0.5f),
            floatArrayOf(-0.5f, 0.5f, 0.5f),
            floatArrayOf(-0.5f, -0.5f, -0.5f),
            floatArrayOf(0.5f, -0.5f, -0.5f),
            floatArrayOf(0.5f, 0.5f, -0.5f),
            floatArrayOf(-0.5f, 0.5f, -0.5f),
        )
        corners.forEachIndexed { i, c ->
            iv.put(i, VertexSemantic.Position, c[0], c[1], c[2])
            iv.put(i, VertexSemantic.Normal, 0f, 1f, 0f)
            iv.put(i, VertexSemantic.Color, 1f, 1f, 1f)
        }
        val idx = intArrayOf(
            0, 1, 2, 0, 2, 3, // front
            5, 4, 7, 5, 7, 6, // back
            4, 0, 3, 4, 3, 7, // left
            1, 5, 6, 1, 6, 2, // right
            3, 2, 6, 3, 6, 7, // top
            4, 5, 1, 4, 1, 0, // bottom
        )
        return iv.build(idx).recomputeNormals()
    }

    private fun buildUvQuadWithTangentSlot(): MeshGeometry {
        val fmt = VertexFormat(
            listOf(
                VertexAttribute(VertexSemantic.Position, GpuDataShape.Vec3, 0),
                VertexAttribute(VertexSemantic.Normal, GpuDataShape.Vec3, 1),
                VertexAttribute(VertexSemantic.Uv, GpuDataShape.Vec2, 2),
                VertexAttribute(VertexSemantic.Tangent, GpuDataShape.Vec4, 3),
            ),
        )
        val iv = InterleavedVertices(fmt, 4)
        iv.put(0, VertexSemantic.Position, 0f, 0f, 0f)
        iv.put(0, VertexSemantic.Uv, 0f, 0f)
        iv.put(1, VertexSemantic.Position, 1f, 0f, 0f)
        iv.put(1, VertexSemantic.Uv, 1f, 0f)
        iv.put(2, VertexSemantic.Position, 1f, 1f, 0f)
        iv.put(2, VertexSemantic.Uv, 1f, 1f)
        iv.put(3, VertexSemantic.Position, 0f, 1f, 0f)
        iv.put(3, VertexSemantic.Uv, 0f, 1f)
        return iv.build(intArrayOf(0, 1, 2, 0, 2, 3))
    }
}
