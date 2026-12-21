/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.asset.shaderpack

import com.awakekt.awake.core.math.Aabb
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f

/**
 * Allocation-free world-space AABB frustum and distance culler for procedural surface features
 * ([StylizedWaterRenderFeature] and [CloudLayerRenderFeature]).
 *
 * Extracts the six Gribb-Hartmann frustum planes directly from a column-major `viewProjection`
 * matrix without allocating `Plane`, `Vec3f`, or `List` objects. Conservative when [bounds] is
 * null or when a plane is degenerate (such as an uninitialized test matrix).
 */
internal class SurfaceBoundsCuller(bounds: Aabb?) {
    private val hasBounds: Boolean = bounds != null
    private val localMinX: Float = bounds?.min?.x ?: 0f
    private val localMinY: Float = bounds?.min?.y ?: 0f
    private val localMinZ: Float = bounds?.min?.z ?: 0f
    private val localMaxX: Float = bounds?.max?.x ?: 0f
    private val localMaxY: Float = bounds?.max?.y ?: 0f
    private val localMaxZ: Float = bounds?.max?.z ?: 0f

    /** Squared Euclidean distance from [eye] to the closest point on `(bounds + origin)`, or `0f` when unbounded. */
    fun distanceSquaredTo(origin: Vec3f, eye: Vec3f): Float {
        if (!hasBounds) return 0f
        val cx = eye.x.coerceIn(localMinX + origin.x, localMaxX + origin.x)
        val cy = eye.y.coerceIn(localMinY + origin.y, localMaxY + origin.y)
        val cz = eye.z.coerceIn(localMinZ + origin.z, localMaxZ + origin.z)
        val dx = eye.x - cx
        val dy = eye.y - cy
        val dz = eye.z - cz
        return dx * dx + dy * dy + dz * dz
    }

    /**
     * Whether `(bounds + origin)` intersects [viewProjection]'s frustum and lies within
     * [maxDrawDistance] of [eye] (when `maxDrawDistance > 0f`).
     */
    fun isVisible(
        viewProjection: Mat4,
        origin: Vec3f,
        eye: Vec3f,
        maxDrawDistance: Float,
    ): Boolean {
        if (!hasBounds) return true
        val beyondMax = maxDrawDistance > 0f &&
            maxDrawDistance.isFinite() &&
            distanceSquaredTo(origin, eye) > maxDrawDistance * maxDrawDistance
        return !beyondMax && intersectsFrustum(viewProjection.data, origin)
    }

    private fun intersectsFrustum(m: FloatArray, origin: Vec3f): Boolean {
        val minX = localMinX + origin.x
        val minY = localMinY + origin.y
        val minZ = localMinZ + origin.z
        val maxX = localMaxX + origin.x
        val maxY = localMaxY + origin.y
        val maxZ = localMaxZ + origin.z

        // Column-major Mat4 rows: R_r = (m[r], m[4+r], m[8+r], m[12+r]).
        val r3x = m[3]
        val r3y = m[7]
        val r3z = m[11]
        val r3w = m[15]

        val insideHorizontal =
            planeAccepts(r3x + m[0], r3y + m[4], r3z + m[8], r3w + m[12], minX, minY, minZ, maxX, maxY, maxZ) &&
                planeAccepts(r3x - m[0], r3y - m[4], r3z - m[8], r3w - m[12], minX, minY, minZ, maxX, maxY, maxZ)
        val insideVertical = insideHorizontal &&
            planeAccepts(r3x + m[1], r3y + m[5], r3z + m[9], r3w + m[13], minX, minY, minZ, maxX, maxY, maxZ) &&
            planeAccepts(r3x - m[1], r3y - m[5], r3z - m[9], r3w - m[13], minX, minY, minZ, maxX, maxY, maxZ)
        return insideVertical &&
            planeAccepts(r3x + m[2], r3y + m[6], r3z + m[10], r3w + m[14], minX, minY, minZ, maxX, maxY, maxZ) &&
            planeAccepts(r3x - m[2], r3y - m[6], r3z - m[10], r3w - m[14], minX, minY, minZ, maxX, maxY, maxZ)
    }

    @Suppress("LongParameterList")
    private fun planeAccepts(
        a: Float,
        b: Float,
        c: Float,
        d: Float,
        minX: Float,
        minY: Float,
        minZ: Float,
        maxX: Float,
        maxY: Float,
        maxZ: Float,
    ): Boolean {
        val degenerate = a == 0f && b == 0f && c == 0f && d == 0f
        val px = if (a >= 0f) maxX else minX
        val py = if (b >= 0f) maxY else minY
        val pz = if (c >= 0f) maxZ else minZ
        return degenerate || a * px + b * py + c * pz + d >= 0f
    }
}
