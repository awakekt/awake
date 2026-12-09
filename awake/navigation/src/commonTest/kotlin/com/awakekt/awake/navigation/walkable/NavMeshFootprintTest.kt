/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.navigation.walkable

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.navigation.grid.NavGroundHeight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NavMeshFootprintTest {
    private val flat = NavGroundHeight { _, _ -> 0f }
    private val agent = NavAgent(radius = 0.4f, height = 1.8f, stepHeight = 0.3f)

    @Test
    fun concaveLShapedMeshBlocksOnlyItsWingsAndLeavesCourtyardWalkable() {
        // L-shape in local XZ: horizontal wing [0..8] x [0..2], vertical wing [0..2] x [2..8].
        // Courtyard [4..7] x [4..7] is inside the mesh AABB but outside every triangle.
        val vertices = floatArrayOf(
            0f, 0f, 0f,
            8f, 0f, 0f,
            8f, 0f, 2f,
            2f, 0f, 2f,
            2f, 0f, 8f,
            0f, 0f, 8f,
        )
        val indices = intArrayOf(
            0, 1, 2,
            0, 2, 3,
            0, 3, 4,
            0, 4, 5,
        )
        val transform = Mat4().translate(4f, 0f, 4f)
        val mesh = NavFootprint.Mesh(vertices, indices, transform)

        assertEquals(4f, mesh.minX, 1e-4f)
        assertEquals(12f, mesh.maxX, 1e-4f)
        assertEquals(4f, mesh.minZ, 1e-4f)
        assertEquals(12f, mesh.maxZ, 1e-4f)
        assertTrue(mesh.contains(6f, 5f))
        assertTrue(mesh.contains(5f, 10f))
        assertFalse(mesh.contains(10f, 10f))

        val tile = bakeNavSurface(
            region = NavRegion(0f, 0f, 20, 20, 1f),
            ground = flat,
            agent = agent,
            areas = NavAreas(obstacles = listOf(NavObstacle(mesh, minY = 0f, maxY = 3f))),
        )
        assertEquals(0, tile.clearance(6, 5), "horizontal wing must be blocked")
        assertEquals(0, tile.clearance(5, 10), "vertical wing must be blocked")
        assertTrue(tile.clearance(10, 10) >= agent.requiredClearance(1f), "courtyard inside mesh AABB must remain walkable")
    }

    @Test
    fun verticalFenceMeshWithZeroXzAreaBlocksCellsAndForcesDetour() {
        // Thin vertical fence along Z = 10 from X = 4 to X = 14, height Y = 0..2.5.
        val vertices = floatArrayOf(
            4f, 0f, 10f,
            14f, 0f, 10f,
            14f, 2.5f, 10f,
            4f, 2.5f, 10f,
        )
        val indices = intArrayOf(0, 1, 2, 0, 2, 3)
        val fence = NavFootprint.Mesh(vertices, indices)

        assertEquals(0f, fence.minY, 1e-4f)
        assertEquals(2.5f, fence.maxY, 1e-4f)
        assertTrue(fence.contains(9f, 10f))
        assertFalse(fence.contains(9f, 12f))

        val tile = bakeNavSurface(
            region = NavRegion(0f, 0f, 20, 20, 1f),
            ground = flat,
            agent = agent,
            areas = NavAreas(obstacles = listOf(NavObstacle(fence))),
        )
        for (x in 4..14) {
            assertEquals(0, tile.clearance(x, 10), "fence sample ($x, 10) must be blocked")
        }
        val query = NavPathQuery(tile, flat)
        val path = NavPath()
        val status = query.findPath(Vec3f(9f, 0f, 6f), Vec3f(9f, 0f, 14f), agent, path)
        assertEquals(NavPathStatus.Complete, status)
        assertTrue(path.size >= 3, "route must detour around the vertical fence")
    }

    @Test
    fun meshObstacleRespectsStepHeightAndOverheadHeadroom() {
        val quadVertices = floatArrayOf(
            4f, 0f, 4f,
            8f, 0f, 4f,
            8f, 0f, 8f,
            4f, 0f, 8f,
        )
        val quadIndices = intArrayOf(0, 1, 2, 0, 2, 3)
        val lowKerb = NavFootprint.Mesh(quadVertices, quadIndices, Mat4().translate(0f, 0.2f, 0f))
        val highArch = NavFootprint.Mesh(quadVertices, quadIndices, Mat4().translate(0f, 2.5f, 0f))

        val kerbTile = bakeNavSurface(
            NavRegion(0f, 0f, 12, 12, 1f),
            flat,
            agent,
            NavAreas(obstacles = listOf(NavObstacle(lowKerb, minY = 0f, maxY = 0.2f))),
        )
        assertTrue(kerbTile.clearance(6, 6) > 0, "kerb below stepHeight must not block")

        val archTile = bakeNavSurface(
            NavRegion(0f, 0f, 12, 12, 1f),
            flat,
            agent,
            NavAreas(obstacles = listOf(NavObstacle(highArch, minY = 2.5f, maxY = 3.5f))),
        )
        assertTrue(archTile.clearance(6, 6) > 0, "arch above agent height must not block")
    }

    @Test
    fun meshFootprintHandlesEmptyAndValidatesInput() {
        val empty = NavFootprint.Mesh(FloatArray(0), IntArray(0))
        assertEquals(0, empty.triangleCount)
        assertFalse(empty.contains(0f, 0f))

        assertFailsWith<IllegalArgumentException> { NavFootprint.Mesh(floatArrayOf(0f, 0f), IntArray(0)) }
        assertFailsWith<IllegalArgumentException> { NavFootprint.Mesh(floatArrayOf(0f, 0f, 0f), intArrayOf(0, 0)) }
        assertFailsWith<IllegalArgumentException> { NavFootprint.Mesh(floatArrayOf(0f, 0f, 0f), intArrayOf(0, 0, 5)) }
    }
}
