/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.geometry

import com.awakekt.awake.core.math.Ray
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.sqrt

private const val TRI_INDICES = 3
private const val POS_FLOATS = 3
private const val UV_FLOATS = 2
private const val DET_EPSILON = 1e-7f
private const val BARY_EPSILON = 1e-6f

/**
 * Result of intersecting a [Ray] against an indexed triangle mesh, including interpolated
 * surface UV coordinates suitable for direct 3D texture painting and decal placement.
 */
data class MeshUvHit(
    /** Zero-based triangle index (`indices[triangleIndex * 3 .. +2]`). */
    val triangleIndex: Int,
    /** Positive distance along [Ray.direction] from [Ray.origin] to [point]. */
    val distance: Float,
    /** Hit position in the mesh's coordinate space. */
    val point: Vec3f,
    /** Geometric unit face normal of the intersected triangle. */
    val normal: Vec3f,
    /** Interpolated horizontal texture coordinate (`0` when no UVs were provided). */
    val u: Float,
    /** Interpolated vertical texture coordinate (`0` when no UVs were provided). */
    val v: Float,
    /** Barycentric weight of the triangle's second vertex (`v1`). */
    val baryU: Float,
    /** Barycentric weight of the triangle's third vertex (`v2`). */
    val baryV: Float,
)

/**
 * Pure multiplatform ray-to-UV triangle mesh raycaster using Möller–Trumbore intersection.
 * Performs zero per-triangle heap allocations during traversal and only allocates a single
 * [MeshUvHit] when an intersection is found.
 */
object MeshUvRaycaster {

    /**
     * Casts [ray] against tightly packed 3-float [positions], optional 2-float [uvs], and triangle
     * [indices]. Returns the closest hit within `(0, maxDistance]`, or `null` if the ray misses.
     */
    fun raycast(
        ray: Ray,
        positions: FloatArray,
        uvs: FloatArray?,
        indices: IntArray,
        backfaceCulling: Boolean = false,
        maxDistance: Float = Float.POSITIVE_INFINITY,
    ): MeshUvHit? {
        val triCount = indices.size / TRI_INDICES
        if (triCount == 0 || positions.size < POS_FLOATS) return null
        val state = BestHitAccumulator(maxDistance)
        val vertCount = positions.size / POS_FLOATS
        for (tri in 0 until triCount) {
            val base = tri * TRI_INDICES
            val i0 = indices[base]
            val i1 = indices[base + 1]
            val i2 = indices[base + 2]
            if (i0 in 0 until vertCount && i1 in 0 until vertCount && i2 in 0 until vertCount) {
                testTriangle(
                    ray = ray,
                    triIndex = tri,
                    positions = positions,
                    p0 = i0 * POS_FLOATS,
                    p1 = i1 * POS_FLOATS,
                    p2 = i2 * POS_FLOATS,
                    backfaceCulling = backfaceCulling,
                    best = state,
                )
            }
        }
        return state.toHitOrNull(ray, positions, uvs, indices)
    }

    /**
     * Casts [ray] directly against an interleaved [MeshGeometry] using its declared
     * [VertexFormat] (`Position` and optional `Uv` semantics).
     */
    fun raycast(
        ray: Ray,
        geometry: MeshGeometry,
        backfaceCulling: Boolean = false,
        maxDistance: Float = Float.POSITIVE_INFINITY,
    ): MeshUvHit? {
        val posOff = geometry.format.floatOffsetOf(VertexSemantic.Position)
        val stride = geometry.format.strideFloats
        val bounds = geometry.bounds
        val canHit = posOff >= 0 && stride >= POS_FLOATS && (bounds == null || ray.intersectAabb(bounds) != null)
        if (!canHit) return null
        val uvOff = geometry.format.floatOffsetOf(VertexSemantic.Uv)
        val verts = geometry.vertices
        val vertCount = verts.size / stride
        val triCount = geometry.indices.size / TRI_INDICES
        val state = BestHitAccumulator(maxDistance)
        for (tri in 0 until triCount) {
            val base = tri * TRI_INDICES
            val i0 = geometry.indices[base]
            val i1 = geometry.indices[base + 1]
            val i2 = geometry.indices[base + 2]
            if (i0 in 0 until vertCount && i1 in 0 until vertCount && i2 in 0 until vertCount) {
                testTriangle(
                    ray = ray,
                    triIndex = tri,
                    positions = verts,
                    p0 = i0 * stride + posOff,
                    p1 = i1 * stride + posOff,
                    p2 = i2 * stride + posOff,
                    backfaceCulling = backfaceCulling,
                    best = state,
                )
            }
        }
        return state.toInterleavedHitOrNull(ray, verts, stride, posOff, uvOff, geometry.indices)
    }

    @Suppress("LongParameterList")
    private fun testTriangle(
        ray: Ray,
        triIndex: Int,
        positions: FloatArray,
        p0: Int,
        p1: Int,
        p2: Int,
        backfaceCulling: Boolean,
        best: BestHitAccumulator,
    ) {
        val v0x = positions[p0]
        val v0y = positions[p0 + 1]
        val v0z = positions[p0 + 2]
        val e1x = positions[p1] - v0x
        val e1y = positions[p1 + 1] - v0y
        val e1z = positions[p1 + 2] - v0z
        val e2x = positions[p2] - v0x
        val e2y = positions[p2 + 1] - v0y
        val e2z = positions[p2 + 2] - v0z

        val dx = ray.direction.x
        val dy = ray.direction.y
        val dz = ray.direction.z
        val hx = dy * e2z - dz * e2y
        val hy = dz * e2x - dx * e2z
        val hz = dx * e2y - dy * e2x
        val det = e1x * hx + e1y * hy + e1z * hz
        val validDet = if (backfaceCulling) det >= DET_EPSILON else (det <= -DET_EPSILON || det >= DET_EPSILON)
        if (!validDet) return

        val invDet = 1f / det
        val sx = ray.origin.x - v0x
        val sy = ray.origin.y - v0y
        val sz = ray.origin.z - v0z
        val u = invDet * (sx * hx + sy * hy + sz * hz)
        val qx = sy * e1z - sz * e1y
        val qy = sz * e1x - sx * e1z
        val qz = sx * e1y - sy * e1x
        val v = invDet * (dx * qx + dy * qy + dz * qz)
        val insideTri = u >= -BARY_EPSILON && v >= -BARY_EPSILON && (u + v) <= 1f + BARY_EPSILON
        if (insideTri) {
            val t = invDet * (e2x * qx + e2y * qy + e2z * qz)
            if (t > DET_EPSILON && t < best.distance) {
                best.triIndex = triIndex
                best.distance = t
                best.baryU = u.coerceIn(0f, 1f)
                best.baryV = v.coerceIn(0f, 1f - best.baryU)
            }
        }
    }

    private fun hasUvIndices(uvs: FloatArray?, i0: Int, i1: Int, i2: Int): Boolean {
        if (uvs == null) return false
        val maxNeeded = maxOf(i0, i1, i2) * UV_FLOATS + 1
        return maxNeeded < uvs.size
    }

    private fun computeFaceNormal(positions: FloatArray, p0: Int, p1: Int, p2: Int): Vec3f {
        val e1x = positions[p1] - positions[p0]
        val e1y = positions[p1 + 1] - positions[p0 + 1]
        val e1z = positions[p1 + 2] - positions[p0 + 2]
        val e2x = positions[p2] - positions[p0]
        val e2y = positions[p2 + 1] - positions[p0 + 1]
        val e2z = positions[p2 + 2] - positions[p0 + 2]
        val nx = e1y * e2z - e1z * e2y
        val ny = e1z * e2x - e1x * e2z
        val nz = e1x * e2y - e1y * e2x
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        return if (len > DET_EPSILON) Vec3f(nx / len, ny / len, nz / len) else Vec3f(0f, 1f, 0f)
    }

    private class BestHitAccumulator(var distance: Float) {
        var triIndex: Int = -1
        var baryU: Float = 0f
        var baryV: Float = 0f

        fun toHitOrNull(ray: Ray, positions: FloatArray, uvs: FloatArray?, indices: IntArray): MeshUvHit? {
            if (triIndex < 0) return null
            val base = triIndex * TRI_INDICES
            val i0 = indices[base]
            val i1 = indices[base + 1]
            val i2 = indices[base + 2]
            val w0 = 1f - baryU - baryV
            var hitU = 0f
            var hitV = 0f
            if (uvs != null && hasUvIndices(uvs, i0, i1, i2)) {
                hitU = w0 * uvs[i0 * UV_FLOATS] + baryU * uvs[i1 * UV_FLOATS] + baryV * uvs[i2 * UV_FLOATS]
                hitV = w0 * uvs[i0 * UV_FLOATS + 1] + baryU * uvs[i1 * UV_FLOATS + 1] + baryV * uvs[i2 * UV_FLOATS + 1]
            }
            val normal = computeFaceNormal(positions, i0 * POS_FLOATS, i1 * POS_FLOATS, i2 * POS_FLOATS)
            return MeshUvHit(triIndex, distance, ray.pointAt(distance), normal, hitU, hitV, baryU, baryV)
        }

        @Suppress("LongParameterList")
        fun toInterleavedHitOrNull(
            ray: Ray,
            verts: FloatArray,
            stride: Int,
            posOff: Int,
            uvOff: Int,
            indices: IntArray,
        ): MeshUvHit? {
            if (triIndex < 0) return null
            val base = triIndex * TRI_INDICES
            val i0 = indices[base]
            val i1 = indices[base + 1]
            val i2 = indices[base + 2]
            val w0 = 1f - baryU - baryV
            var hitU = 0f
            var hitV = 0f
            if (uvOff >= 0) {
                hitU = w0 * verts[i0 * stride + uvOff] + baryU * verts[i1 * stride + uvOff] + baryV * verts[i2 * stride + uvOff]
                hitV = w0 * verts[i0 * stride + uvOff + 1] + baryU * verts[i1 * stride + uvOff + 1] + baryV * verts[i2 * stride + uvOff + 1]
            }
            val normal = computeFaceNormal(verts, i0 * stride + posOff, i1 * stride + posOff, i2 * stride + posOff)
            return MeshUvHit(triIndex, distance, ray.pointAt(distance), normal, hitU, hitV, baryU, baryV)
        }
    }
}
