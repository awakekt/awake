/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.navigation.walkable

import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.navigation.grid.BLOCKED_COLOR
import com.awakekt.awake.navigation.grid.BLOCKED_COLOR_ALTERNATE
import com.awakekt.awake.navigation.grid.NavGroundHeight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NavSurfaceDebugLinesTest {
    private val flat = NavGroundHeight { _, _ -> 0f }
    private val agent = NavAgent(radius = 0.4f)

    @Test
    fun singleTileDrawsBlockedCrossesClearanceTicksAndPath() {
        val region = NavRegion(0f, 0f, 10, 10, 1f)
        val tile = bakeNavSurface(
            region = region,
            ground = flat,
            agent = agent,
            areas = NavAreas(noWalk = listOf(NavFootprint.Rect(4f, 4f, 5f, 5f))),
        )
        val blockedSamples = (0 until tile.width * tile.depth).count { idx ->
            tile.clearance(idx % tile.width, idx / tile.width) == 0
        }
        assertEquals(4, blockedSamples)

        val blockedOnly = navSurfaceDebugLines(tile, surfaceAt = { _, _ -> 0f })
        assertEquals(blockedSamples * 2, blockedOnly.size, "each blocked sample draws one two-segment cross")
        assertTrue(blockedOnly.all { it.color == BLOCKED_COLOR })

        val wideAgent = NavAgent(radius = 1.2f)
        val withClearance = navSurfaceDebugLines(tile, surfaceAt = { _, _ -> 0f }, agent = wideAgent, showClearance = true)
        assertTrue(withClearance.any { it.color == SURFACE_NARROW_COLOR }, "narrow-margin samples should render in narrow color")
        assertTrue(withClearance.any { it.color == SURFACE_CLEAR_COLOR }, "standable samples should render clearance ticks")

        val path = NavPath()
        NavPathQuery(tile, flat).findPath(Vec3f(1f, 0f, 1f), Vec3f(8f, 0f, 8f), agent, path)
        assertEquals(NavPathStatus.Complete, path.status)

        val withPath = navSurfaceDebugLines(tile, surfaceAt = { _, _ -> 0f }, path = path)
        val pathLines = withPath.filter { it.color == SURFACE_PATH_COLOR }
        assertEquals((path.size - 1) + 2, pathLines.size, "path draws N-1 polyline segments plus 2-segment goal cross")
    }

    @Test
    fun tiledSurfaceDrawsLoadedTilesCheckerboardAndOutlines() {
        val tiled = NavTiledSurface(tilesX = 2, tilesZ = 2, tileSamples = 6, sampleSize = 1f)
        val blockerA = NavAreas(noWalk = listOf(NavFootprint.Rect(2f, 2f, 2f, 2f)))
        val blockerB = NavAreas(noWalk = listOf(NavFootprint.Rect(8f, 2f, 8f, 2f)))
        tiled.put(0, 0, bakeNavSurface(tiled.regionOf(0, 0), flat, agent, blockerA))
        tiled.put(1, 0, bakeNavSurface(tiled.regionOf(1, 0), flat, agent, blockerB))

        val lines = navSurfaceDebugLines(tiled, surfaceAt = { _, _ -> 0f })
        assertTrue(lines.any { it.color == BLOCKED_COLOR }, "tile (0,0) blocked sample uses primary color")
        assertTrue(lines.any { it.color == BLOCKED_COLOR_ALTERNATE }, "tile (1,0) blocked sample uses alternate color")
        // 2 loaded tiles * 4 edges * 8 outline segments + 2 blocked crosses * 2 segments = 68.
        assertEquals(2 * 32 + 4, lines.size)
    }

    @Test
    fun layeredSurfaceDrawsElevatedLayerAndBridgePathAtBridgeElevation() {
        val region = NavRegion(0f, 0f, 16, 12, 1f)
        val riverGround = NavGroundHeight { x, _ -> if (x in 5.5f..9.5f) -2f else 0f }
        val bridge = NavWalkableSurface.Deck(NavFootprint.Rect(4.5f, 4f, 10.5f, 8f), elevationY = 1.2f, thickness = 0.2f)
        // Ramp steps up from 0 -> 0.4 -> 0.8 -> 1.2 on both sides so agent can cross.
        val westStep1 = NavWalkableSurface.Deck(NavFootprint.Rect(2.5f, 4f, 3.5f, 8f), elevationY = 0.4f)
        val westStep2 = NavWalkableSurface.Deck(NavFootprint.Rect(3.5f, 4f, 4.5f, 8f), elevationY = 0.8f)
        val eastStep2 = NavWalkableSurface.Deck(NavFootprint.Rect(10.5f, 4f, 11.5f, 8f), elevationY = 0.8f)
        val eastStep1 = NavWalkableSurface.Deck(NavFootprint.Rect(11.5f, 4f, 12.5f, 8f), elevationY = 0.4f)
        val layered = bakeLayeredNavSurface(
            region = region,
            ground = riverGround,
            agent = NavAgent(radius = 0.4f, stepHeight = 0.5f),
            areas = NavAreas(water = NavWater(surfaceY = -0.5f, maxDepth = 0.2f)),
            surfaces = listOf(westStep1, westStep2, bridge, eastStep2, eastStep1),
        )
        val path = NavPath()
        val status = NavPathQuery(layered, riverGround).findPath(
            Vec3f(1f, 0f, 6f),
            Vec3f(14f, 0f, 6f),
            NavAgent(radius = 0.4f, stepHeight = 0.5f),
            path,
        )
        assertEquals(NavPathStatus.Complete, status)

        val lines = navSurfaceDebugLines(layered, region, surfaceAt = { x, z -> riverGround.heightAt(x, z) }, path = path)
        assertTrue(lines.any { it.color == SURFACE_ELEVATED_LAYER_COLOR }, "elevated layers should render in elevated layer color")
        val pathSegments = lines.filter { it.color == SURFACE_PATH_COLOR }
        assertTrue(pathSegments.any { it.start.y > 1.3f || it.end.y > 1.3f }, "bridge path segments must sit at bridge elevation")
    }
}
