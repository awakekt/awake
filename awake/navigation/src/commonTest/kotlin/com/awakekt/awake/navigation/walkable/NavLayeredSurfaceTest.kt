/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.navigation.walkable

import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.navigation.grid.NavGroundHeight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NavLayeredSurfaceTest {
    private val agent = NavAgent(radius = 0.4f, height = 1.8f, stepHeight = 0.35f, maxSlopeDegrees = 45f)

    @Test
    fun pathCrossesBridgeOverBlockedWaterCells() {
        val region = NavRegion(0f, 0f, 20, 16, 1f)
        // River channel at X = 7..12 drops below water; banks at X <= 6 and X >= 13 sit at Y = 0.
        val ground = NavGroundHeight { x, _ -> if (x in 6.5f..12.5f) -2f else 0f }
        val waterAreas = NavAreas(water = NavWater(surfaceY = -0.2f, maxDepth = 0.2f))

        // Without a bridge, the river blocks crossing completely.
        val withoutBridge = bakeLayeredNavSurface(region, ground, agent, waterAreas)
        val noBridgePath = NavPath()
        val blockedStatus = NavPathQuery(withoutBridge, ground).findPath(Vec3f(2f, 0f, 8f), Vec3f(17f, 0f, 8f), agent, noBridgePath)
        assertEquals(NavPathStatus.Partial, blockedStatus, "river without bridge must block crossing")
        assertTrue(noBridgePath.x(noBridgePath.size - 1) < 7f)

        // With a bridge deck over the blocked river cells (X = 6..13, Z = 6..10, Y = 0.25f), crossing succeeds.
        val bridge = NavWalkableSurface.Deck(
            footprint = NavFootprint.Rect(6f, 6f, 13f, 10f),
            elevationY = 0.25f,
            thickness = 0.2f,
        )
        val withBridge = bakeLayeredNavSurface(region, ground, agent, waterAreas, surfaces = listOf(bridge))
        assertEquals(0, withBridge.layerCount(9, 2), "water away from bridge remains blocked")
        assertEquals(1, withBridge.layerCount(9, 8), "bridge cell over blocked water has one walkable bridge layer")
        assertEquals(0.25f, withBridge.layerHeight(9, 8, 0), 1e-3f)

        val bridgePath = NavPath()
        val status = NavPathQuery(withBridge, ground).findPath(Vec3f(2f, 0f, 8f), Vec3f(17f, 0f, 8f), agent, bridgePath)
        assertEquals(NavPathStatus.Complete, status)
        assertTrue(bridgePath.size >= 2)
        // Confirm the route reaches the far bank and stays at bridge elevation over the water.
        assertEquals(17f, bridgePath.x(bridgePath.size - 1), 1e-3f)
        var crossedAtBridgeElevation = false
        for (i in 0 until bridgePath.size) {
            val wx = bridgePath.x(i)
            val wy = bridgePath.y(i)
            val wz = bridgePath.z(i)
            if (wx in 6.5f..12.5f) {
                assertTrue(wz in 6f..10f, "bridge crossing must stay within bridge corridor; z=$wz")
                assertTrue(wy >= 0.2f, "bridge crossing must stay at bridge elevation; y=$wy")
                crossedAtBridgeElevation = true
            }
        }
        assertTrue(crossedAtBridgeElevation, "smoothed path must preserve elevated bridge waypoints over blocked river")
    }

    @Test
    fun pathCrossesSlopedRampBridgeMeshOverGroundObstacle() {
        val region = NavRegion(0f, 0f, 22, 14, 1f)
        val flat = NavGroundHeight { _, _ -> 0f }
        // Solid ground barrier across the whole map from X = 8..13, Y = 0..1.5.
        val barrier = NavObstacle(NavFootprint.Rect(8f, 0f, 13f, 14f), minY = 0f, maxY = 1.5f)

        // 3D ramp-up (X: 4..8, Y: 0..2), elevated deck (X: 8..13, Y: 2), ramp-down (X: 13..17, Y: 2..0) along Z = 5..9.
        val vertices = floatArrayOf(
            // West ramp
            4f, 0f, 5f, 8f, 2f, 5f, 8f, 2f, 9f, 4f, 0f, 9f,
            // Top deck
            8f, 2f, 5f, 13f, 2f, 5f, 13f, 2f, 9f, 8f, 2f, 9f,
            // East ramp
            13f, 2f, 5f, 17f, 0f, 5f, 17f, 0f, 9f, 13f, 2f, 9f,
        )
        val indices = intArrayOf(
            0, 1, 2, 0, 2, 3,
            4, 5, 6, 4, 6, 7,
            8, 9, 10, 8, 10, 11,
        )
        val overpass = NavWalkableSurface.Mesh(vertices, indices, thickness = 0.2f)
        val surface = bakeLayeredNavSurface(
            region = region,
            ground = flat,
            agent = agent,
            areas = NavAreas(obstacles = listOf(barrier)),
            surfaces = listOf(overpass),
        )

        val path = NavPath()
        val status = NavPathQuery(surface, flat).findPath(Vec3f(1f, 0f, 7f), Vec3f(20f, 0f, 7f), agent, path)
        assertEquals(NavPathStatus.Complete, status)
        var peakY = 0f
        for (i in 0 until path.size) {
            if (path.y(i) > peakY) peakY = path.y(i)
        }
        assertTrue(peakY >= 1.9f, "path over ramp bridge must reach overpass deck elevation (~2.0 m); peakY=$peakY")
    }

    @Test
    fun highOverpassAllowsTrafficBothAboveAndBelowWhileLowBridgeBlocksUnderneath() {
        val region = NavRegion(0f, 0f, 16, 16, 1f)
        val flat = NavGroundHeight { _, _ -> 0f }

        // High bridge at Y = 2.6, thickness = 0.2 -> underside 2.4 >= agent.height (1.8).
        val highBridge = NavWalkableSurface.Deck(NavFootprint.Rect(2f, 6f, 14f, 10f), elevationY = 2.6f, thickness = 0.2f)
        val highSurface = bakeLayeredNavSurface(region, flat, agent, surfaces = listOf(highBridge))
        assertEquals(2, highSurface.layerCount(8, 8), "high bridge column must hold ground and bridge layers")
        assertEquals(0f, highSurface.layerHeight(8, 8, 0), 1e-3f)
        assertEquals(2.6f, highSurface.layerHeight(8, 8, 1), 1e-3f)

        val query = NavPathQuery(highSurface, flat)
        val underPath = NavPath()
        assertEquals(NavPathStatus.Complete, query.findPath(Vec3f(8f, 0f, 2f), Vec3f(8f, 0f, 14f), agent, underPath))
        for (i in 0 until underPath.size) {
            assertEquals(0f, underPath.y(i), 1e-3f, "underpass route must remain on ground layer")
        }

        val overPath = NavPath()
        assertEquals(NavPathStatus.Complete, query.findPath(Vec3f(3f, 2.6f, 8f), Vec3f(13f, 2.6f, 8f), agent, overPath))
        for (i in 0 until overPath.size) {
            assertEquals(2.6f, overPath.y(i), 1e-3f, "overpass route must remain on elevated layer")
        }

        // Low bridge at Y = 1.2, thickness = 0.2 -> underside 1.0 < agent.height (1.8) blocks ground underneath.
        val lowBridge = NavWalkableSurface.Deck(NavFootprint.Rect(5f, 6f, 11f, 10f), elevationY = 1.2f, thickness = 0.2f)
        val lowSurface = bakeLayeredNavSurface(region, flat, agent, surfaces = listOf(lowBridge))
        assertEquals(1, lowSurface.layerCount(8, 8), "ground layer under low bridge must be blocked by headroom")
        assertEquals(1.2f, lowSurface.layerHeight(8, 8, 0), 1e-3f)
    }

    @Test
    fun layeredBridgeClearanceErodesAtDropOffEdges() {
        val region = NavRegion(0f, 0f, 14, 14, 0.5f)
        val chasm = NavGroundHeight { x, _ -> if (x in 2.25f..4.75f) Float.NaN else 0f }
        // Narrow 1.0 m wide bridge (2 samples wide at 0.5 m spacing) -> edge cells have clearance 3.
        val narrowBridge = NavWalkableSurface.Deck(NavFootprint.Rect(2f, 3f, 5f, 3.6f), elevationY = 0.2f)
        val surface = bakeLayeredNavSurface(region, chasm, agent, surfaces = listOf(narrowBridge))

        val narrowAgent = NavAgent(radius = 0.2f) // requiredClearance(0.5) = ceil(0.9 * 3) = 3
        val wideAgent = NavAgent(radius = 0.9f) // requiredClearance(0.5) = ceil(2.3 * 3) = 7
        val narrowPath = NavPath()
        val widePath = NavPath()
        assertEquals(NavPathStatus.Complete, NavPathQuery(surface, chasm).findPath(Vec3f(1f, 0f, 3.5f), Vec3f(6f, 0f, 3.5f), narrowAgent, narrowPath))
        assertEquals(NavPathStatus.Partial, NavPathQuery(surface, chasm).findPath(Vec3f(1f, 0f, 3.5f), Vec3f(6f, 0f, 3.5f), wideAgent, widePath))
    }
}
