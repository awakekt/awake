/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.navigation.walkable

import com.awakekt.awake.core.math.Vec3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 3D layered A* search helper backing [NavPathQuery] when [NavSurface.isLayered] is true (#1810).
 *
 * Reuses the owning [NavPathQuery]'s [NavNodeTable] and [NavOpenHeap] so warm layered queries
 * allocate nothing. Nodes are packed as `(x, z, layer)` via [packLayeredSample]; transitions
 * between adjacent samples require a standable target layer within the agent's step/slope reach.
 */
internal class NavLayeredPathQuery(
    private val surface: NavSurface,
    private val nodes: NavNodeTable,
    private val open: NavOpenHeap,
    private val maxExpandedNodes: Int,
    private val snapSamples: Int,
) {
    private var required = 1
    private var maxStepRise = 0f
    private var maxDiagonalRise = 0f
    private var goalX = 0
    private var goalZ = 0
    private var goalY = 0f
    private var best = NO_PARENT
    private var bestDistance = Float.MAX_VALUE

    var lastExpandedNodes: Int = 0
        private set

    fun findPath(from: Vec3f, to: Vec3f, agent: NavAgent, out: NavPath): NavPathStatus {
        out.clear()
        required = agent.requiredClearance(surface.sampleSize)
        val slopeRise = tan(agent.maxSlopeDegrees * PI.toFloat() / STRAIGHT_ANGLE_DEGREES) * surface.sampleSize
        maxStepRise = min(surface.maxLayerStep, max(agent.stepHeight, slopeRise))
        maxDiagonalRise = min(surface.maxLayerStep * SQRT2, max(agent.stepHeight, slopeRise * SQRT2))
        val fromX = surface.sampleOf(from.x, surface.originX)
        val fromZ = surface.sampleOf(from.z, surface.originZ)
        val start = snapLayered(fromX, fromZ, from.y)
        out.status = if (start == NO_PARENT) NavPathStatus.NoPath else route(start, from, to, out)
        return out.status
    }

    private fun route(start: Long, from: Vec3f, to: Vec3f, out: NavPath): NavPathStatus {
        val toX = surface.sampleOf(to.x, surface.originX)
        val toZ = surface.sampleOf(to.z, surface.originZ)
        val exactGoalLayer = surface.bestStandableLayerAt(toX, toZ, to.y, required)
        val snappedGoal = if (exactGoalLayer >= 0) {
            packLayeredSample(toX, toZ, exactGoalLayer)
        } else {
            snapLayered(toX, toZ, to.y)
        }
        val hasTargetGoal = snappedGoal != NO_PARENT
        val targetKey = if (hasTargetGoal) snappedGoal else packLayeredSample(toX, toZ, 0)
        val targetY = if (hasTargetGoal) {
            surface.layerHeight(unpackLayeredX(snappedGoal), unpackLayeredZ(snappedGoal), unpackLayer(snappedGoal))
        } else {
            to.y
        }
        val reached = search(start, targetKey, hasTargetGoal, targetY)
        reconstruct(start, if (reached) targetKey else best, out)
        surface.smoothLayered(out, required, maxStepRise, maxDiagonalRise)
        val complete = reached && exactGoalLayer >= 0
        val startX = unpackLayeredX(start)
        val startZ = unpackLayeredZ(start)
        if (startX == surface.sampleOf(from.x, surface.originX) && startZ == surface.sampleOf(from.z, surface.originZ)) {
            out.set(0, from.x, surface.layerHeight(startX, startZ, unpackLayer(start)), from.z)
        }
        if (complete) {
            out.set(out.size - 1, to.x, surface.layerHeight(toX, toZ, exactGoalLayer), to.z)
        }
        return if (complete) NavPathStatus.Complete else NavPathStatus.Partial
    }

    private fun search(start: Long, goal: Long, goalReachable: Boolean, targetY: Float): Boolean {
        nodes.reset()
        open.clear()
        goalX = unpackLayeredX(goal)
        goalZ = unpackLayeredZ(goal)
        goalY = targetY
        best = start
        bestDistance = distanceToGoal(start)
        nodes.setCost(nodes.slotOf(start), 0f)
        open.push(start, octileDistance(unpackLayeredX(start), unpackLayeredZ(start), goalX, goalZ), 0f)
        var expanded = 0
        var reached = false
        while (!reached && !open.isEmpty && expanded < maxExpandedNodes) {
            val current = open.pop()
            val slot = nodes.slotOf(current)
            reached = goalReachable && current == goal
            if (!reached && !nodes.isClosed(slot)) {
                nodes.close(slot)
                expanded++
                remember(current)
                expand(current, slot)
            }
        }
        lastExpandedNodes = expanded
        if (reached) best = goal
        return reached
    }

    private fun remember(key: Long) {
        val distance = distanceToGoal(key)
        if (distance < bestDistance) {
            bestDistance = distance
            best = key
        }
    }

    private fun distanceToGoal(key: Long): Float {
        val x = unpackLayeredX(key)
        val z = unpackLayeredZ(key)
        val y = surface.layerHeight(x, z, unpackLayer(key))
        val dy = abs(y - goalY) / surface.sampleSize
        return octileDistance(x, z, goalX, goalZ) + dy
    }

    private fun expand(current: Long, slot: Int) {
        val x = unpackLayeredX(current)
        val z = unpackLayeredZ(current)
        val hereY = surface.layerHeight(x, z, unpackLayer(current))
        val cost = nodes.cost(slot)
        for (direction in 0 until DIRECTIONS) {
            val dx = DIRECTION_X[direction]
            val dz = DIRECTION_Z[direction]
            val nx = x + dx
            val nz = z + dz
            val diagonal = dx != 0 && dz != 0
            val nextLayer = findConnectedLayer(x, z, hereY, nx, nz, diagonal)
            if (nextLayer >= 0) {
                relax(current, nx, nz, nextLayer, cost + if (diagonal) SQRT2 else 1f)
            }
        }
    }

    @Suppress("LongParameterList")
    private fun findConnectedLayer(x: Int, z: Int, hereY: Float, nx: Int, nz: Int, diagonal: Boolean): Int {
        val riseLimit = if (diagonal) maxDiagonalRise else maxStepRise
        val targetLayer = surface.connectedStandableLayer(nx, nz, hereY, required, riseLimit)
        if (targetLayer < 0 || !diagonal) return targetLayer
        val targetY = surface.layerHeight(nx, nz, targetLayer)
        val sideA = surface.hasBridgeCornerLayer(nx, z, hereY, targetY, required, maxStepRise)
        val sideB = surface.hasBridgeCornerLayer(x, nz, hereY, targetY, required, maxStepRise)
        return if (sideA && sideB) targetLayer else -1
    }

    private fun relax(parent: Long, x: Int, z: Int, layer: Int, cost: Float) {
        val key = packLayeredSample(x, z, layer)
        val slot = nodes.slotOf(key)
        if (nodes.isClosed(slot) || cost >= nodes.cost(slot)) return
        nodes.setCost(slot, cost)
        nodes.setParent(slot, parent)
        open.push(key, cost + octileDistance(x, z, goalX, goalZ), cost)
    }

    private fun reconstruct(start: Long, end: Long, out: NavPath) {
        var node = end
        while (node != NO_PARENT) {
            val x = unpackLayeredX(node)
            val z = unpackLayeredZ(node)
            val layer = unpackLayer(node)
            val worldX = surface.originX + x * surface.sampleSize
            val worldZ = surface.originZ + z * surface.sampleSize
            val worldY = surface.layerHeight(x, z, layer)
            out.add(worldX, if (worldY.isNaN()) 0f else worldY, worldZ)
            node = if (node == start) NO_PARENT else nodes.parent(nodes.slotOf(node))
        }
        out.reverse()
    }

    private fun snapLayered(x: Int, z: Int, targetY: Float): Long {
        val direct = surface.bestStandableLayerAt(x, z, targetY, required)
        if (direct >= 0) return packLayeredSample(x, z, direct)
        return surface.snapLayeredInRings(x, z, targetY, required, snapSamples)
    }

    private companion object {
        const val STRAIGHT_ANGLE_DEGREES = 180f
        const val DIRECTIONS = 8
        val SQRT2 = sqrt(2f)
        val DIRECTION_X = intArrayOf(1, -1, 0, 0, 1, 1, -1, -1)
        val DIRECTION_Z = intArrayOf(0, 0, 1, -1, 1, -1, 1, -1)
    }
}

private fun NavSurface.snapLayeredInRings(
    x: Int,
    z: Int,
    targetY: Float,
    required: Int,
    snapSamples: Int,
): Long {
    var found = NO_PARENT
    var foundDistSq = Int.MAX_VALUE
    var foundDy = Float.POSITIVE_INFINITY
    var ring = 1
    while (ring <= snapSamples && ring * ring <= foundDistSq) {
        for (dz in -ring..ring) {
            for (dx in -ring..ring) {
                val distSq = dx * dx + dz * dz
                val onRing = abs(dx) == ring || abs(dz) == ring
                val candidate = if (onRing && distSq <= foundDistSq) {
                    bestStandableLayerAt(x + dx, z + dz, targetY, required)
                } else {
                    -1
                }
                val dy = if (candidate >= 0) abs(layerHeight(x + dx, z + dz, candidate) - targetY) else Float.POSITIVE_INFINITY
                if (candidate >= 0 && (distSq < foundDistSq || dy < foundDy)) {
                    found = packLayeredSample(x + dx, z + dz, candidate)
                    foundDistSq = distSq
                    foundDy = dy
                }
            }
        }
        ring++
    }
    return found
}

private fun octileDistance(x: Int, z: Int, goalX: Int, goalZ: Int): Float {
    val dx = abs(x - goalX).toFloat()
    val dz = abs(z - goalZ).toFloat()
    return dx + dz + (OCTILE_DIAGONAL_DELTA) * min(dx, dz)
}

private fun NavSurface.bestStandableLayerAt(x: Int, z: Int, targetY: Float, required: Int): Int {
    val count = layerCount(x, z)
    var bestLayer = -1
    var bestDy = Float.POSITIVE_INFINITY
    for (layer in 0 until count) {
        if (layerClearance(x, z, layer) < required) continue
        val dy = abs(layerHeight(x, z, layer) - targetY)
        if (dy < bestDy) {
            bestDy = dy
            bestLayer = layer
        }
    }
    return bestLayer
}

private val OCTILE_DIAGONAL_DELTA = sqrt(2f) - 2f
