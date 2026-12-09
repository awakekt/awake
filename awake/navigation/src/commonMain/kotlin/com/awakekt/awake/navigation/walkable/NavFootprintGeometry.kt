/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MatchingDeclarationName", "TooManyFunctions")

package com.awakekt.awake.navigation.walkable

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private const val AREA_EPSILON = 1e-6f
private const val POINT_EPSILON = 1e-5f

/**
 * Whether ([px], [pz]) lies inside or on the boundary of the 2D XZ triangle `(a, b, c)`.
 *
 * Degenerate triangles (such as vertical wall triangles whose XZ projection is a segment) fall back
 * to point-on-segment distance checks against all three edges.
 */
@Suppress("LongParameterList")
internal fun pointInTriangleXz(
    px: Float,
    pz: Float,
    ax: Float,
    az: Float,
    bx: Float,
    bz: Float,
    cx: Float,
    cz: Float,
): Boolean {
    val area2 = cross2(bx - ax, bz - az, cx - ax, cz - az)
    return if (abs(area2) <= AREA_EPSILON) {
        pointOnSegmentXz(px, pz, ax, az, bx, bz) ||
            pointOnSegmentXz(px, pz, bx, bz, cx, cz) ||
            pointOnSegmentXz(px, pz, cx, cz, ax, az)
    } else {
        val c1 = cross2(bx - ax, bz - az, px - ax, pz - az)
        val c2 = cross2(cx - bx, cz - bz, px - bx, pz - bz)
        val c3 = cross2(ax - cx, az - cz, px - cx, pz - cz)
        val eps = POINT_EPSILON * abs(area2)
        val allNonNeg = c1 >= -eps && c2 >= -eps && c3 >= -eps
        val allNonPos = c1 <= eps && c2 <= eps && c3 <= eps
        allNonNeg || allNonPos
    }
}

/**
 * Exact 2D overlap test between an XZ triangle `(a, b, c)` and the axis-aligned square
 * `[minX, maxX] × [minZ, maxZ]`.
 *
 * Uses AABB rejection followed by 2D SAT on the triangle's three edges for non-degenerate
 * triangles, and Liang-Barsky segment-vs-box intersection for zero-XZ-area vertical wall triangles.
 */
@Suppress("LongParameterList")
internal fun triangleOverlapsSquareXz(
    ax: Float,
    az: Float,
    bx: Float,
    bz: Float,
    cx: Float,
    cz: Float,
    minX: Float,
    minZ: Float,
    maxX: Float,
    maxZ: Float,
): Boolean {
    val triMinX = min(ax, min(bx, cx))
    val triMaxX = max(ax, max(bx, cx))
    val triMinZ = min(az, min(bz, cz))
    val triMaxZ = max(az, max(bz, cz))
    val disjointX = triMaxX < minX || triMinX > maxX
    val disjointZ = triMaxZ < minZ || triMinZ > maxZ
    if (disjointX || disjointZ) return false
    val area2 = cross2(bx - ax, bz - az, cx - ax, cz - az)
    return if (abs(area2) <= AREA_EPSILON) {
        segmentOverlapsBoxXz(ax, az, bx, bz, minX, minZ, maxX, maxZ) ||
            segmentOverlapsBoxXz(bx, bz, cx, cz, minX, minZ, maxX, maxZ) ||
            segmentOverlapsBoxXz(cx, cz, ax, az, minX, minZ, maxX, maxZ)
    } else {
        val sign = if (area2 > 0f) 1f else -1f
        edgeAllowsBox(ax, az, bx, bz, sign, minX, minZ, maxX, maxZ) &&
            edgeAllowsBox(bx, bz, cx, cz, sign, minX, minZ, maxX, maxZ) &&
            edgeAllowsBox(cx, cz, ax, az, sign, minX, minZ, maxX, maxZ)
    }
}

/**
 * Interpolates world Y on a non-degenerate triangle at XZ point ([px], [pz]), clamping barycentric
 * weights onto the triangle when the sample centre sits slightly outside a touching cell.
 */
@Suppress("LongParameterList")
internal fun sampleTriangleHeight(
    px: Float,
    pz: Float,
    ax: Float,
    ay: Float,
    az: Float,
    bx: Float,
    by: Float,
    bz: Float,
    cx: Float,
    cy: Float,
    cz: Float,
): Float {
    val area2 = cross2(bx - ax, bz - az, cx - ax, cz - az)
    if (abs(area2) <= AREA_EPSILON) return max(ay, max(by, cy))
    val invArea = 1f / area2
    var wA = cross2(cx - bx, cz - bz, px - bx, pz - bz) * invArea
    var wB = cross2(ax - cx, az - cz, px - cx, pz - cz) * invArea
    var wC = 1f - wA - wB
    var fallback = false
    if (wA < 0f || wB < 0f || wC < 0f) {
        wA = wA.coerceAtLeast(0f)
        wB = wB.coerceAtLeast(0f)
        wC = wC.coerceAtLeast(0f)
        val sum = wA + wB + wC
        if (sum > 0f) {
            val inv = 1f / sum
            wA *= inv
            wB *= inv
            wC *= inv
        } else {
            fallback = true
        }
    }
    return if (fallback) (ay + by + cy) / TRIANGLE_VERTICES else wA * ay + wB * by + wC * cy
}

/** True when the box has at least one corner on the inside side of oriented edge `p0 -> p1`. */
@Suppress("LongParameterList")
private fun edgeAllowsBox(
    x0: Float,
    z0: Float,
    x1: Float,
    z1: Float,
    orientationSign: Float,
    minX: Float,
    minZ: Float,
    maxX: Float,
    maxZ: Float,
): Boolean {
    // Normal pointing into the triangle: orientationSign * (-(z1 - z0), (x1 - x0)).
    val nx = orientationSign * -(z1 - z0)
    val nz = orientationSign * (x1 - x0)
    // Maximize n · (corner - p0) over the 4 corners of the box.
    val bestX = if (nx >= 0f) maxX else minX
    val bestZ = if (nz >= 0f) maxZ else minZ
    val maxSigned = nx * (bestX - x0) + nz * (bestZ - z0)
    return maxSigned >= -POINT_EPSILON * (abs(nx) + abs(nz))
}

@Suppress("LongParameterList")
private fun pointOnSegmentXz(
    px: Float,
    pz: Float,
    ax: Float,
    az: Float,
    bx: Float,
    bz: Float,
): Boolean {
    val dx = bx - ax
    val dz = bz - az
    val lenSq = dx * dx + dz * dz
    val t = if (lenSq <= AREA_EPSILON) 0f else (((px - ax) * dx + (pz - az) * dz) / lenSq).coerceIn(0f, 1f)
    val nearX = ax + dx * t
    val nearZ = az + dz * t
    val ex = px - nearX
    val ez = pz - nearZ
    return ex * ex + ez * ez <= POINT_EPSILON * POINT_EPSILON
}

@Suppress("LongParameterList")
private fun segmentOverlapsBoxXz(
    x0: Float,
    z0: Float,
    x1: Float,
    z1: Float,
    minX: Float,
    minZ: Float,
    maxX: Float,
    maxZ: Float,
): Boolean {
    var tMin = 0f
    var tMax = 1f
    var possible = true
    val dx = x1 - x0
    val dz = z1 - z0
    if (abs(dx) <= AREA_EPSILON) {
        if (x0 < minX || x0 > maxX) possible = false
    } else {
        val invDx = 1f / dx
        val tx1 = (minX - x0) * invDx
        val tx2 = (maxX - x0) * invDx
        tMin = max(tMin, min(tx1, tx2))
        tMax = min(tMax, max(tx1, tx2))
    }
    if (possible) {
        if (abs(dz) <= AREA_EPSILON) {
            if (z0 < minZ || z0 > maxZ) possible = false
        } else {
            val invDz = 1f / dz
            val tz1 = (minZ - z0) * invDz
            val tz2 = (maxZ - z0) * invDz
            tMin = max(tMin, min(tz1, tz2))
            tMax = min(tMax, max(tz1, tz2))
        }
    }
    return possible && tMax >= tMin - POINT_EPSILON
}

private fun cross2(ax: Float, az: Float, bx: Float, bz: Float): Float = ax * bz - az * bx

private const val TRIANGLE_VERTICES = 3
