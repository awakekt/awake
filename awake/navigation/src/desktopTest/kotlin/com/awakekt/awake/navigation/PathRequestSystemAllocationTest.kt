/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.navigation

import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.ecs.World
import com.awakekt.awake.navigation.grid.NavGroundHeight
import com.awakekt.awake.navigation.walkable.NavAgent
import com.awakekt.awake.navigation.walkable.NavAreas
import com.awakekt.awake.navigation.walkable.NavFootprint
import com.awakekt.awake.navigation.walkable.NavObstacle
import com.awakekt.awake.navigation.walkable.NavPath
import com.awakekt.awake.navigation.walkable.NavPathQuery
import com.awakekt.awake.navigation.walkable.NavPathStatus
import com.awakekt.awake.navigation.walkable.NavRegion
import com.awakekt.awake.navigation.walkable.NavSurfaceMesh
import com.awakekt.awake.navigation.walkable.NavWalkableSurface
import com.awakekt.awake.navigation.walkable.NavWater
import com.awakekt.awake.navigation.walkable.bakeLayeredNavSurface
import com.awakekt.awake.navigation.walkable.bakeNavSurface
import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Allocation gates for #1810:
 * - Inline [PathRequestSystem] answering into [PathRequest.path] or a caller-owned [NavPath] must
 *   allocate 0 bytes per request once warm.
 * - A warm [NavPathQuery] over a layered heightfield surface must also allocate 0 bytes per query.
 */
class PathRequestSystemAllocationTest {
    private val agent = NavAgent(radius = 0.4f)
    private val flat = NavGroundHeight { _, _ -> 0f }

    @Test
    fun inlinePathRequestIntoPooledBufferAllocatesNothingOnceWarm() {
        val surface = bakeNavSurface(
            region = NavRegion(0f, 0f, 32, 32, 1f),
            ground = flat,
            agent = agent,
            areas = NavAreas(obstacles = listOf(NavObstacle(NavFootprint.Rect(14f, 6f, 18f, 24f), 0f, 4f))),
        )
        val mesh = NavSurfaceMesh(surface, agent, flat)
        val system = PathRequestSystem(mesh)
        val world = World()
        val entity = world.create()
        val request = PathRequest()
        world.add(entity, request)
        val from = Vec3f(4f, 0f, 16f)
        val toA = Vec3f(28f, 0f, 16f)
        val toB = Vec3f(26f, 0f, 24f)
        var toggle = false

        val reading = readAllocation(unitsPerWindow = 50) {
            toggle = !toggle
            request.requestPath(from, if (toggle) toA else toB)
            system.update(world, 0.016f)
        }

        assertEquals(PathStatus.Ready, request.status)
        assertTrue(request.path.size >= 3)
        println("PERF PathRequestSystem inline pooled NavPath: $reading")
        assertAllocatesNothing(reading, "inline PathRequestSystem into PathRequest.path")

        // Lazy List<Vec3f> convenience view remains consistent with the buffer.
        assertEquals(request.path.size, request.waypoints.size)
        assertEquals(request.path.x(0), request.waypoints[0].x)
        assertEquals(request.path.z(request.path.size - 1), request.waypoints.last().z)
    }

    @Test
    fun inlinePathRequestIntoCallerOwnedNavPathAllocatesNothingOnceWarm() {
        val surface = bakeNavSurface(
            region = NavRegion(0f, 0f, 24, 24, 1f),
            ground = flat,
            agent = agent,
            areas = NavAreas(obstacles = listOf(NavObstacle(NavFootprint.Rect(10f, 4f, 13f, 18f), 0f, 3f))),
        )
        val system = PathRequestSystem(NavSurfaceMesh(surface, agent, flat))
        val world = World()
        val entity = world.create()
        val request = PathRequest()
        world.add(entity, request)
        val callerPath = NavPath()
        val from = Vec3f(2f, 0f, 12f)
        val to = Vec3f(21f, 0f, 12f)

        val reading = readAllocation(unitsPerWindow = 50) {
            request.requestPath(from, to, callerPath)
            system.update(world, 0.016f)
        }

        assertEquals(PathStatus.Ready, request.status)
        assertTrue(callerPath === request.path)
        assertTrue(callerPath.size >= 3)
        println("PERF PathRequestSystem inline caller-owned NavPath: $reading")
        assertAllocatesNothing(reading, "inline PathRequestSystem into caller-owned NavPath")
    }

    @Test
    fun warmLayeredBridgeQueryAllocatesNothing() {
        val region = NavRegion(0f, 0f, 20, 16, 1f)
        val river = NavGroundHeight { x, _ -> if (x in 6.5f..12.5f) -2f else 0f }
        val bridge = NavWalkableSurface.Deck(NavFootprint.Rect(6f, 6f, 13f, 10f), elevationY = 0.25f, thickness = 0.2f)
        val layered = bakeLayeredNavSurface(
            region = region,
            ground = river,
            agent = agent,
            areas = NavAreas(water = NavWater(surfaceY = -0.2f, maxDepth = 0.2f)),
            surfaces = listOf(bridge),
        )
        val query = NavPathQuery(layered, river)
        val path = NavPath()
        val from = Vec3f(2f, 0f, 8f)
        val to = Vec3f(17f, 0f, 8f)

        val reading = readAllocation(unitsPerWindow = 50) {
            query.findPath(from, to, agent, path)
        }

        assertEquals(NavPathStatus.Complete, path.status)
        println("PERF NavPathQuery layered bridge: $reading")
        assertAllocatesNothing(reading, "warm layered NavPathQuery")
    }
}
