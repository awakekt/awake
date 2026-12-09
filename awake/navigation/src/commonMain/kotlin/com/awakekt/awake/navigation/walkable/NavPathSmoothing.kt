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
 * Returns the standable layer index at ([x], [z]) nearest to [fromY] within [maxRise], or `-1`
 * when no layer connects.
 */
internal fun NavSurface.connectedStandableLayer(
    x: Int,
    z: Int,
    fromY: Float,
    required: Int,
    maxRise: Float,
): Int {
    val count = layerCount(x, z)
    var bestLayer = -1
    var bestDy = Float.POSITIVE_INFINITY
    for (layer in 0 until count) {
        if (layerClearance(x, z, layer) < required) continue
        val dy = abs(layerHeight(x, z, layer) - fromY)
        if (dy <= maxRise && dy < bestDy) {
            bestDy = dy
            bestLayer = layer
        }
    }
    return bestLayer
}

/**
 * Whether side cell ([x], [z]) has a standable layer connected to both [fromY] and [toY] within
 * [maxRise], preventing diagonal steps from cutting corners across blocked cells or other layers.
 */
@Suppress("LongParameterList")
internal fun NavSurface.hasBridgeCornerLayer(
    x: Int,
    z: Int,
    fromY: Float,
    toY: Float,
    required: Int,
    maxRise: Float,
): Boolean {
    val count = layerCount(x, z)
    for (layer in 0 until count) {
        if (layerClearance(x, z, layer) < required) continue
        val y = layerHeight(x, z, layer)
        if (abs(y - fromY) <= maxRise && abs(y - toY) <= maxRise) return true
    }
    return false
}

/**
 * In-place line-of-sight smoothing for a layered [NavPath]: keeps corners wherever the supercover
 * walk loses layer connectivity, misses the destination layer height, or deviates vertically from
 * a straight 3D ramp (preserving bridge crests and ramp transitions).
 */
internal fun NavSurface.smoothLayered(
    path: NavPath,
    required: Int,
    maxStepRise: Float,
    maxDiagonalRise: Float,
) {
    if (path.size <= 2) return
    var write = 1
    var anchorX = sampleOf(path.x(0), originX)
    var anchorZ = sampleOf(path.z(0), originZ)
    var anchorY = path.y(0)
    for (index in 2 until path.size) {
        val toX = sampleOf(path.x(index), originX)
        val toZ = sampleOf(path.z(index), originZ)
        val toY = path.y(index)
        if (!hasClearLayeredLine(anchorX, anchorZ, anchorY, toX, toZ, toY, required, maxStepRise, maxDiagonalRise)) {
            val corner = index - 1
            path.set(write++, path.x(corner), path.y(corner), path.z(corner))
            anchorX = sampleOf(path.x(corner), originX)
            anchorZ = sampleOf(path.z(corner), originZ)
            anchorY = path.y(corner)
        }
    }
    val last = path.size - 1
    path.set(write++, path.x(last), path.y(last), path.z(last))
    path.size = write
}

@Suppress("LongParameterList")
internal fun NavSurface.hasClearLayeredLine(
    startX: Int,
    startZ: Int,
    startY: Float,
    endX: Int,
    endZ: Int,
    endY: Float,
    required: Int,
    maxStepRise: Float,
    maxDiagonalRise: Float,
): Boolean {
    var x = startX
    var z = startZ
    var curY = startY
    var doubleX = abs(endX - startX)
    var doubleZ = abs(endZ - startZ)
    val stepX = if (endX > startX) 1 else -1
    val stepZ = if (endZ > startZ) 1 else -1
    val totalSteps = doubleX + doubleZ
    var remaining = totalSteps
    var error = doubleX - doubleZ
    doubleX *= 2
    doubleZ *= 2
    var clear = connectedStandableLayer(x, z, curY, required, LAYER_MATCH_EPS) >= 0
    while (remaining > 0 && clear) {
        val diagonal = error == 0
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
        val nextY = stepLayeredClearance(x, z, curY, nextX, nextZ, diagonal, required, maxStepRise, maxDiagonalRise)
        if (nextY.isNaN()) {
            clear = false
        } else {
            curY = nextY
            x = nextX
            z = nextZ
            val progress = if (totalSteps > 0) (totalSteps - remaining).toFloat() / totalSteps else 1f
            val expectedY = startY + (endY - startY) * progress
            if (abs(curY - expectedY) > ELEVATION_DEVIATION_EPS) clear = false
        }
    }
    return clear && abs(curY - endY) <= LAYER_MATCH_EPS
}

@Suppress("LongParameterList")
private fun NavSurface.stepLayeredClearance(
    fromX: Int,
    fromZ: Int,
    fromY: Float,
    toX: Int,
    toZ: Int,
    diagonal: Boolean,
    required: Int,
    maxStepRise: Float,
    maxDiagonalRise: Float,
): Float {
    val riseLimit = if (diagonal) maxDiagonalRise else maxStepRise
    val nextLayer = connectedStandableLayer(toX, toZ, fromY, required, riseLimit)
    return if (nextLayer < 0) {
        Float.NaN
    } else {
        val nextY = layerHeight(toX, toZ, nextLayer)
        val cornersOk = !diagonal || (
            hasBridgeCornerLayer(toX, fromZ, fromY, nextY, required, maxStepRise) &&
                hasBridgeCornerLayer(fromX, toZ, fromY, nextY, required, maxStepRise)
            )
        if (cornersOk) nextY else Float.NaN
    }
}

private const val LAYER_MATCH_EPS = 0.1f
private const val ELEVATION_DEVIATION_EPS = 0.15f
