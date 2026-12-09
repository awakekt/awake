/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.navigation.walkable

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Allocation-free 2D XZ triangle containment, cell overlap (2D SAT + Liang-Barsky vertical-wall
 * fallback), and barycentric height sampling for [NavFootprint.Mesh] (#1810).
 */
internal object NavFootprintGeometry {
    private const val AXES = 3
    private const val AREA_EPSILON = 1e-6f
    private const val POINT_EPSILON = 1e-5f

    /**
     * Whether ([px], [pz]) lies inside or on the boundary of triangle [triIndex] of [mesh] in XZ.
     * Degenerate vertical-wall triangles fall back to point-on-segment checks on all three edges.
     */
    fun containsPoint(mesh: NavFootprint.Mesh, triIndex: Int, px: Float, pz: Float): Boolean {
        val verts = mesh.worldVertices
        val tris = mesh.triangleIndices
        val base = triIndex * AXES
        val a = tris[base] * AXES
        val b = tris[base + 1] * AXES
        val c = tris[base + 2] * AXES
        val ax = verts[a]
        val az = verts[a + 2]
        val bx = verts[b]
        val bz = verts[b + 2]
        val cx = verts[c]
        val cz = verts[c + 2]
        val area2 = cross2(bx - ax, bz - az, cx - ax, cz - az)
        return if (abs(area2) <= AREA_EPSILON) {
            pointOnSegment(px - ax, pz - az, bx - ax, bz - az) ||
                pointOnSegment(px - bx, pz - bz, cx - bx, cz - bz) ||
                pointOnSegment(px - cx, pz - cz, ax - cx, az - cz)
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
     * Exact 2D overlap test between triangle [triIndex] of [mesh] and the square centered at
     * `([cx], [cz])` with half-extent [half].
     */
    fun overlapsCell(mesh: NavFootprint.Mesh, triIndex: Int, cx: Float, cz: Float, half: Float): Boolean {
        val verts = mesh.worldVertices
        val tris = mesh.triangleIndices
        val base = triIndex * AXES
        val a = tris[base] * AXES
        val b = tris[base + 1] * AXES
        val c = tris[base + 2] * AXES
        val ax = verts[a] - cx
        val az = verts[a + 2] - cz
        val bx = verts[b] - cx
        val bz = verts[b + 2] - cz
        val dx = verts[c] - cx
        val dz = verts[c + 2] - cz
        val disjointX = max(ax, max(bx, dx)) < -half || min(ax, min(bx, dx)) > half
        val disjointZ = max(az, max(bz, dz)) < -half || min(az, min(bz, dz)) > half
        if (disjointX || disjointZ) return false
        val area2 = cross2(bx - ax, bz - az, dx - ax, dz - az)
        return if (abs(area2) <= AREA_EPSILON) {
            segmentOverlapsCell(ax, az, bx - ax, bz - az, half) ||
                segmentOverlapsCell(bx, bz, dx - bx, dz - bz, half) ||
                segmentOverlapsCell(dx, dz, ax - dx, az - dz, half)
        } else {
            val sign = if (area2 > 0f) 1f else -1f
            edgeAllowsCell(ax, az, sign * -(bz - az), sign * (bx - ax), half) &&
                edgeAllowsCell(bx, bz, sign * -(dz - bz), sign * (dx - bx), half) &&
                edgeAllowsCell(dx, dz, sign * -(az - dz), sign * (ax - dx), half)
        }
    }

    /**
     * Interpolates world Y on triangle [triIndex] of [mesh] at XZ point ([px], [pz]), clamping
     * barycentric weights when the sample centre sits slightly outside a touching cell.
     */
    fun sampleHeight(mesh: NavFootprint.Mesh, triIndex: Int, px: Float, pz: Float): Float {
        val verts = mesh.worldVertices
        val tris = mesh.triangleIndices
        val base = triIndex * AXES
        val a = tris[base] * AXES
        val b = tris[base + 1] * AXES
        val c = tris[base + 2] * AXES
        val ax = verts[a]
        val ay = verts[a + 1]
        val az = verts[a + 2]
        val bx = verts[b]
        val by = verts[b + 1]
        val bz = verts[b + 2]
        val cx = verts[c]
        val cy = verts[c + 1]
        val cz = verts[c + 2]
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
        return if (fallback) (ay + by + cy) / AXES else wA * ay + wB * by + wC * cy
    }

    /** True when the cell `[-half, +half]^2` has a corner on the inside of inward normal `(nx, nz)`. */
    private fun edgeAllowsCell(ox: Float, oz: Float, nx: Float, nz: Float, half: Float): Boolean =
        nx * -ox + nz * -oz + (abs(nx) + abs(nz)) * (half + POINT_EPSILON) >= 0f

    private fun pointOnSegment(ox: Float, oz: Float, dx: Float, dz: Float): Boolean {
        val lenSq = dx * dx + dz * dz
        val t = if (lenSq <= AREA_EPSILON) 0f else ((ox * dx + oz * dz) / lenSq).coerceIn(0f, 1f)
        val ex = ox - dx * t
        val ez = oz - dz * t
        return ex * ex + ez * ez <= POINT_EPSILON * POINT_EPSILON
    }

    /** Liang-Barsky overlap between segment `(ox, oz) + t * (dx, dz)` and `[-half, +half]^2`. */
    private fun segmentOverlapsCell(ox: Float, oz: Float, dx: Float, dz: Float, half: Float): Boolean {
        var tMin = 0f
        var tMax = 1f
        var possible = true
        if (abs(dx) <= AREA_EPSILON) {
            if (ox < -half || ox > half) possible = false
        } else {
            val invDx = 1f / dx
            val tx1 = (-half - ox) * invDx
            val tx2 = (half - ox) * invDx
            tMin = max(tMin, min(tx1, tx2))
            tMax = min(tMax, max(tx1, tx2))
        }
        if (possible) {
            if (abs(dz) <= AREA_EPSILON) {
                if (oz < -half || oz > half) possible = false
            } else {
                val invDz = 1f / dz
                val tz1 = (-half - oz) * invDz
                val tz2 = (half - oz) * invDz
                tMin = max(tMin, min(tz1, tz2))
                tMax = min(tMax, max(tz1, tz2))
            }
        }
        return possible && tMax >= tMin - POINT_EPSILON
    }

    private fun cross2(ax: Float, az: Float, bx: Float, bz: Float): Float = ax * bz - az * bx
}
