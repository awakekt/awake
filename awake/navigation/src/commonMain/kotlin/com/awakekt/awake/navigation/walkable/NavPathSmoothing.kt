/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.navigation.walkable

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Whether an agent needing [required] clearance can stand at sample ([x], [z]).
 */
internal fun NavSurface.standable(x: Int, z: Int, required: Int): Boolean = clearance(x, z) >= required

/** The sample nearest world [coordinate] along an axis starting at [origin]. */
internal fun NavSurface.sampleOf(coordinate: Float, origin: Float): Int = ((coordinate - origin) / sampleSize).roundToInt()

/**
 * Drops, in place, every waypoint of [path] the one before it can already see past, turning the
 * search's staircase into straight runs between the corners that matter. The path's ends stay.
 *
 * Waypoints sit on sample centres, which is what the search writes. Each kept waypoint is copied to
 * an index no later than its own, so compacting needs no second buffer.
 */
internal fun NavSurface.smooth(path: NavPath, required: Int) {
    if (path.size <= 2) return
    var write = 1
    var anchorX = sampleOf(path.x(0), originX)
    var anchorZ = sampleOf(path.z(0), originZ)
    for (index in 2 until path.size) {
        val toX = sampleOf(path.x(index), originX)
        val toZ = sampleOf(path.z(index), originZ)
        if (!hasClearLine(anchorX, anchorZ, toX, toZ, required)) {
            val corner = index - 1
            path.set(write++, path.x(corner), path.y(corner), path.z(corner))
            anchorX = sampleOf(path.x(corner), originX)
            anchorZ = sampleOf(path.z(corner), originZ)
        }
    }
    val last = path.size - 1
    path.set(write++, path.x(last), path.y(last), path.z(last))
    path.size = write
}

/**
 * Whether the segment between two sample centres crosses only samples the agent can stand on.
 *
 * A supercover walk, visiting every sample the segment touches rather than one per column as a
 * drawn line would: a thin diagonal gap is what a drawn line skips and a walking agent cannot fit
 * through. Where the segment passes exactly through a corner shared by four samples, both side
 * samples must be standable, the same rule the search applies to a diagonal step; without it,
 * smoothing would cut the corner the search refused to.
 */
internal fun NavSurface.hasClearLine(startX: Int, startZ: Int, endX: Int, endZ: Int, required: Int): Boolean {
    var x = startX
    var z = startZ
    var doubleX = abs(endX - startX)
    var doubleZ = abs(endZ - startZ)
    val stepX = if (endX > startX) 1 else -1
    val stepZ = if (endZ > startZ) 1 else -1
    var remaining = doubleX + doubleZ
    var error = doubleX - doubleZ
    doubleX *= 2
    doubleZ *= 2
    var clear = standable(x, z, required)
    while (remaining > 0 && clear) {
        when {
            error > 0 -> {
                x += stepX
                error -= doubleZ
                remaining--
            }
            error < 0 -> {
                z += stepZ
                error += doubleX
                remaining--
            }
            else -> {
                clear = standable(x + stepX, z, required) && standable(x, z + stepZ, required)
                x += stepX
                z += stepZ
                error += doubleX - doubleZ
                remaining -= 2
            }
        }
        if (clear) clear = standable(x, z, required)
    }
    return clear
}

/**
 * Reusable layered clearance & elevation-preserving line-of-sight smoother owned by
 * [NavLayeredPathQuery] so warm layered queries allocate nothing (#1810).
 */
internal class LayeredClearanceChecker(private val surface: NavSurface) {
    private var required = 1
    private var maxStepRise = 0f
    private var maxDiagonalRise = 0f
    private var anchorX = 0
    private var anchorZ = 0
    private var anchorY = 0f

    fun configure(required: Int, maxStepRise: Float, maxDiagonalRise: Float) {
        this.required = required
        this.maxStepRise = maxStepRise
        this.maxDiagonalRise = maxDiagonalRise
    }

    /**
     * Returns the standable layer at ([nx], [nz]) reachable from `([x], [z], [hereY])`, checking
     * both bridge corner cells for diagonal steps, or `-1` when no layer connects.
     */
    fun findConnectedLayer(x: Int, z: Int, hereY: Float, nx: Int, nz: Int): Int {
        val diagonal = nx != x && nz != z
        val riseLimit = if (diagonal) maxDiagonalRise else maxStepRise
        val targetLayer = connectedLayer(nx, nz, hereY, riseLimit)
        if (targetLayer < 0 || !diagonal) return targetLayer
        val targetY = surface.layerHeight(nx, nz, targetLayer)
        val sideA = hasBridgeCorner(nx, z, hereY, targetY)
        val sideB = hasBridgeCorner(x, nz, hereY, targetY)
        return if (sideA && sideB) targetLayer else -1
    }

    /**
     * In-place line-of-sight smoothing for a layered [NavPath]: keeps corners wherever the
     * supercover walk loses layer connectivity, misses the destination layer height, or deviates
     * vertically from a straight 3D ramp (preserving bridge crests and ramp transitions).
     */
    fun smooth(path: NavPath) {
        if (path.size <= 2) return
        var write = 1
        setAnchor(path, 0)
        for (index in 2 until path.size) {
            val toX = surface.sampleOf(path.x(index), surface.originX)
            val toZ = surface.sampleOf(path.z(index), surface.originZ)
            val toY = path.y(index)
            if (!hasClearLineTo(toX, toZ, toY)) {
                val corner = index - 1
                path.set(write++, path.x(corner), path.y(corner), path.z(corner))
                setAnchor(path, corner)
            }
        }
        val last = path.size - 1
        path.set(write++, path.x(last), path.y(last), path.z(last))
        path.size = write
    }

    private fun setAnchor(path: NavPath, index: Int) {
        anchorX = surface.sampleOf(path.x(index), surface.originX)
        anchorZ = surface.sampleOf(path.z(index), surface.originZ)
        anchorY = path.y(index)
    }

    private fun connectedLayer(x: Int, z: Int, fromY: Float, maxRise: Float): Int {
        val count = surface.layerCount(x, z)
        var bestLayer = -1
        var bestDy = Float.POSITIVE_INFINITY
        for (layer in 0 until count) {
            if (surface.layerClearance(x, z, layer) < required) continue
            val dy = abs(surface.layerHeight(x, z, layer) - fromY)
            if (dy <= maxRise && dy < bestDy) {
                bestDy = dy
                bestLayer = layer
            }
        }
        return bestLayer
    }

    private fun hasBridgeCorner(x: Int, z: Int, fromY: Float, toY: Float): Boolean {
        val count = surface.layerCount(x, z)
        for (layer in 0 until count) {
            if (surface.layerClearance(x, z, layer) < required) continue
            val y = surface.layerHeight(x, z, layer)
            if (abs(y - fromY) <= maxStepRise && abs(y - toY) <= maxStepRise) return true
        }
        return false
    }

    private fun hasClearLineTo(endX: Int, endZ: Int, endY: Float): Boolean {
        var x = anchorX
        var z = anchorZ
        var curY = anchorY
        var doubleX = abs(endX - anchorX)
        var doubleZ = abs(endZ - anchorZ)
        val stepX = if (endX > anchorX) 1 else -1
        val stepZ = if (endZ > anchorZ) 1 else -1
        val totalSteps = doubleX + doubleZ
        var remaining = totalSteps
        var error = doubleX - doubleZ
        doubleX *= 2
        doubleZ *= 2
        var clear = connectedLayer(x, z, curY, LAYER_MATCH_EPS) >= 0
        while (remaining > 0 && clear) {
            val nextX: Int
            val nextZ: Int
            when {
                error > 0 -> {
                    nextX = x + stepX
                    nextZ = z
                    error -= doubleZ
                    remaining--
                }
                error < 0 -> {
                    nextX = x
                    nextZ = z + stepZ
                    error += doubleX
                    remaining--
                }
                else -> {
                    nextX = x + stepX
                    nextZ = z + stepZ
                    error += doubleX - doubleZ
                    remaining -= 2
                }
            }
            val nextLayer = findConnectedLayer(x, z, curY, nextX, nextZ)
            if (nextLayer < 0) {
                clear = false
            } else {
                curY = surface.layerHeight(nextX, nextZ, nextLayer)
                x = nextX
                z = nextZ
                val progress = if (totalSteps > 0) (totalSteps - remaining).toFloat() / totalSteps else 1f
                val expectedY = anchorY + (endY - anchorY) * progress
                if (abs(curY - expectedY) > ELEVATION_DEVIATION_EPS) clear = false
            }
        }
        return clear && abs(curY - endY) <= LAYER_MATCH_EPS
    }
}

private const val LAYER_MATCH_EPS = 0.1f
private const val ELEVATION_DEVIATION_EPS = 0.15f
