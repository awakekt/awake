/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.math

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The 8 world-space corner points of a [Lens]'s view frustum, computed analytically from
 * its eye/center/up/fovY/near/far -- no matrix inversion needed (`Mat4` has none). Corners
 * are ordered near-then-far, each quad counter-clockwise starting bottom-left as seen from
 * [Lens.eye]: `[nearBL, nearBR, nearTR, nearTL, farBL, farBR, farTR, farTL]`.
 */
object Frustum {
    /**
     * Computes the 8 world-space corner points of the view frustum for [camera] at [aspect].
     *
     * @param camera The lens providing eye, target, up orientation, and projection parameters.
     * @param aspect The aspect ratio (width / height) of the viewport.
     * @return The 8 corner points ordered near-then-far, each quad counter-clockwise starting bottom-left.
     */
    fun corners(camera: Lens, aspect: Float): List<com.awakekt.awake.core.math.Vec3f> {
        val forward = (camera.center - camera.eye).normalized()
        val right = forward.cross(lookAtUp(forward, camera.up)).normalized()
        val up = right.cross(forward)

        // An orthographic lens is a BOX: the same half-height at the near plane and the far one,
        // and it comes from `orthoHalfHeight`, not from a field of view the projection never
        // reads. Deriving a cone from `fovYRadians` regardless of projection made every consumer
        // of this wrong for such a camera at once -- culling kept whatever the cone happened to
        // cover, and a cascade fit for a 5m-wide top-down view came out 480m across, whose texels
        // are coarse enough that lit surfaces self-shadow.
        val orthographic = camera.projection == Lens.Projection.Orthographic
        val nearHalfHeight =
            if (orthographic) camera.orthoHalfHeight else tan(camera.fovYRadians / 2f) * camera.near
        val farHalfHeight =
            if (orthographic) camera.orthoHalfHeight else tan(camera.fovYRadians / 2f) * camera.far
        val nearHalfWidth = nearHalfHeight * aspect
        val farHalfWidth = farHalfHeight * aspect

        val nearCenter = camera.eye + forward * camera.near
        val farCenter = camera.eye + forward * camera.far

        return listOf(
            nearCenter - right * nearHalfWidth - up * nearHalfHeight,
            nearCenter + right * nearHalfWidth - up * nearHalfHeight,
            nearCenter + right * nearHalfWidth + up * nearHalfHeight,
            nearCenter - right * nearHalfWidth + up * nearHalfHeight,
            farCenter - right * farHalfWidth - up * farHalfHeight,
            farCenter + right * farHalfWidth - up * farHalfHeight,
            farCenter + right * farHalfWidth + up * farHalfHeight,
            farCenter - right * farHalfWidth + up * farHalfHeight,
        )
    }

    /** Maximum number of planes written by [writePlanes]. */
    const val MAX_PLANES: Int = 6

    /** Number of floats per plane (`nx, ny, nz, distance`) written by [writePlanes]. */
    const val FLOATS_PER_PLANE: Int = 4

    /** Required float capacity for buffers passed to [writePlanes]. */
    const val PLANE_ARRAY_SIZE: Int = MAX_PLANES * FLOATS_PER_PLANE

    /**
     * Writes the up-to-6 world-space frustum planes of [camera] at [aspect] into [out]
     * (`nx, ny, nz, distance` per plane, normals pointing inward) without allocating.
     *
     * Matches [planes] identically while allocating zero `Vec3f`, `Plane`, or `List` objects.
     * Returns the number of valid non-degenerate planes written (`0..6`).
     */
    fun writePlanes(camera: Lens, aspect: Float, out: FloatArray): Int {
        if (aspect.isNaN() || aspect <= 0f || out.size < PLANE_ARRAY_SIZE) return 0
        val fdx = camera.center.x - camera.eye.x
        val fdy = camera.center.y - camera.eye.y
        val fdz = camera.center.z - camera.eye.z
        val fLen = sqrt(fdx * fdx + fdy * fdy + fdz * fdz)
        return if (!fLen.isFinite() || fLen <= 0f) {
            0
        } else {
            writePlanesFromForward(camera, aspect, fdx / fLen, fdy / fLen, fdz / fLen, out)
        }
    }

    @Suppress("LongMethod", "LongParameterList")
    private fun writePlanesFromForward(
        camera: Lens,
        aspect: Float,
        fx: Float,
        fy: Float,
        fz: Float,
        out: FloatArray,
    ): Int {
        val rawUpX = camera.up.x
        val rawUpY = camera.up.y
        val rawUpZ = camera.up.z
        val cx0 = fy * rawUpZ - fz * rawUpY
        val cy0 = fz * rawUpX - fx * rawUpZ
        val cz0 = fx * rawUpY - fy * rawUpX
        val upLenSq = rawUpX * rawUpX + rawUpY * rawUpY + rawUpZ * rawUpZ
        val useCallerUp = cx0 * cx0 + cy0 * cy0 + cz0 * cz0 > LOOK_AT_PARALLEL_EPSILON * upLenSq
        val upX = if (useCallerUp) rawUpX else 0f
        val upY = resolveFallbackUpY(useCallerUp, rawUpY, fy)
        val upZ = resolveFallbackUpZ(useCallerUp, rawUpZ, fy)

        val rRawX = fy * upZ - fz * upY
        val rRawY = fz * upX - fx * upZ
        val rRawZ = fx * upY - fy * upX
        val rLen = sqrt(rRawX * rRawX + rRawY * rRawY + rRawZ * rRawZ)
        if (!rLen.isFinite() || rLen <= 0f) return 0
        val rx = rRawX / rLen
        val ry = rRawY / rLen
        val rz = rRawZ / rLen

        val ux = ry * fz - rz * fy
        val uy = rz * fx - rx * fz
        val uz = rx * fy - ry * fx

        val orthographic = camera.projection == Lens.Projection.Orthographic
        val nearHalfH = if (orthographic) camera.orthoHalfHeight else tan(camera.fovYRadians * 0.5f) * camera.near
        val farHalfH = if (orthographic) camera.orthoHalfHeight else tan(camera.fovYRadians * 0.5f) * camera.far
        val nearHalfW = nearHalfH * aspect
        val farHalfW = farHalfH * aspect

        val ncx = camera.eye.x + fx * camera.near
        val ncy = camera.eye.y + fy * camera.near
        val ncz = camera.eye.z + fz * camera.near
        val fcx = camera.eye.x + fx * camera.far
        val fcy = camera.eye.y + fy * camera.far
        val fcz = camera.eye.z + fz * camera.far

        val nrx = rx * nearHalfW
        val nry = ry * nearHalfW
        val nrz = rz * nearHalfW
        val nux = ux * nearHalfH
        val nuy = uy * nearHalfH
        val nuz = uz * nearHalfH

        val frx = rx * farHalfW
        val fry = ry * farHalfW
        val frz = rz * farHalfW
        val fux = ux * farHalfH
        val fuy = uy * farHalfH
        val fuz = uz * farHalfH

        val nblX = ncx - nrx - nux
        val nblY = ncy - nry - nuy
        val nblZ = ncz - nrz - nuz
        val nbrX = ncx + nrx - nux
        val nbrY = ncy + nry - nuy
        val nbrZ = ncz + nrz - nuz
        val ntrX = ncx + nrx + nux
        val ntrY = ncy + nry + nuy
        val ntrZ = ncz + nrz + nuz
        val ntlX = ncx - nrx + nux
        val ntlY = ncy - nry + nuy
        val ntlZ = ncz - nrz + nuz

        val fblX = fcx - frx - fux
        val fblY = fcy - fry - fuy
        val fblZ = fcz - frz - fuz
        val fbrX = fcx + frx - fux
        val fbrY = fcy + fry - fuy
        val fbrZ = fcz + frz - fuz
        val ftrX = fcx + frx + fux
        val ftrY = fcy + fry + fuy
        val ftrZ = fcz + frz + fuz
        val ftlX = fcx - frx + fux
        val ftlY = fcy - fry + fuy
        val ftlZ = fcz - frz + fuz

        var count = 0
        count = writePlaneThrough(out, count, nblX, nblY, nblZ, nbrX, nbrY, nbrZ, fbrX, fbrY, fbrZ)
        count = writePlaneThrough(out, count, ntrX, ntrY, ntrZ, ntlX, ntlY, ntlZ, ftrX, ftrY, ftrZ)
        count = writePlaneThrough(out, count, nblX, nblY, nblZ, fblX, fblY, fblZ, ntlX, ntlY, ntlZ)
        count = writePlaneThrough(out, count, nbrX, nbrY, nbrZ, ntrX, ntrY, ntrZ, ftrX, ftrY, ftrZ)
        count = writePlaneThrough(out, count, nblX, nblY, nblZ, ntlX, ntlY, ntlZ, ntrX, ntrY, ntrZ)
        count = writePlaneThrough(out, count, fblX, fblY, fblZ, ftrX, ftrY, ftrZ, ftlX, ftlY, ftlZ)
        return count
    }

    /** Allocation-free AABB vs flat plane buffer test matching `List<Plane>.intersects`. */
    @Suppress("LongParameterList")
    fun intersectsBox(
        planes: FloatArray,
        planeCount: Int,
        minX: Float,
        minY: Float,
        minZ: Float,
        maxX: Float,
        maxY: Float,
        maxZ: Float,
    ): Boolean {
        var base = 0
        val limit = planeCount * FLOATS_PER_PLANE
        while (base < limit) {
            val nx = planes[base]
            val ny = planes[base + 1]
            val nz = planes[base + 2]
            val px = if (nx >= 0f) maxX else minX
            val py = if (ny >= 0f) maxY else minY
            val pz = if (nz >= 0f) maxZ else minZ
            if (nx * px + ny * py + nz * pz + planes[base + 3] < 0f) return false
            base += FLOATS_PER_PLANE
        }
        return true
    }

    /** Allocation-free sphere vs flat plane buffer test matching `List<Plane>.containsSphere`. */
    @Suppress("LongParameterList")
    fun containsSphere(
        planes: FloatArray,
        planeCount: Int,
        x: Float,
        y: Float,
        z: Float,
        radius: Float,
    ): Boolean {
        var base = 0
        val limit = planeCount * FLOATS_PER_PLANE
        while (base < limit) {
            if (planes[base] * x + planes[base + 1] * y + planes[base + 2] * z + planes[base + 3] < -radius) return false
            base += FLOATS_PER_PLANE
        }
        return true
    }

    /** The 12 edges of the frustum box (4 near-quad + 4 far-quad + 4 connecting), each as a
     * (start, end) corner-index pair into [corners]'s 8-element result -- a debug-line
     * renderer turns these into world-space line segments. */
    val EDGES: List<Pair<Int, Int>> = listOf(
        // near quad
        0 to 1, 1 to 2, 2 to 3, 3 to 0,
        // far quad
        4 to 5, 5 to 6, 6 to 7, 7 to 4,
        // connecting edges
        0 to 4, 1 to 5, 2 to 6, 3 to 7,
    )
}

/**
 * Whether [box] is at least partly inside the frustum [camera]/[aspect] describe -- the culling
 * test the corner list alone could not answer.
 *
 * Conservative: a box that is outside every plane individually is rejected, but a large box
 * straddling a corner can be reported as visible when it is not. That direction is the safe one
 * (drawing something invisible costs a frame's work; skipping something visible is a bug), and
 * it is what every "cheap AABB vs frustum" test does.
 */
fun Frustum.intersects(camera: Lens, aspect: Float, box: Aabb): Boolean = Frustum.planes(camera, aspect).intersects(box)

/** The 6 world-space frustum planes (bottom/top/left/right/near/far, normals pointing INTO the
 * frustum) for [camera]/[aspect] -- shared by [intersects] (box test) and
 * [containsSphere] (cheap per-point test, e.g. one per particle), computed ONCE by a caller that
 * needs to test many things against the same frustum this frame rather than recomputing 6 planes
 * per test. Degenerate planes (collinear corners) are silently dropped, same conservative "can't
 * tell, don't cull" bias [intersects] already had. */
fun Frustum.planes(camera: Lens, aspect: Float): List<Plane> {
    if (aspect.isNaN() || aspect <= 0f) return emptyList()
    val corners = corners(camera, aspect)
    val near = corners.take(NEAR_CORNER_COUNT)
    val far = corners.drop(NEAR_CORNER_COUNT)
    // Each plane is spanned by three corners, wound so its normal points INTO the frustum --
    // verified by hand against Lens's identity-view test setup (eye at origin, forward -Z):
    // every plane below passes through the eye (as a symmetric frustum's side/top/bottom
    // planes must) and gives a positive signedDistanceTo a point on the forward axis.
    return listOfNotNull(
        planeThrough(near[BOTTOM_LEFT], near[BOTTOM_RIGHT], far[BOTTOM_RIGHT]), // bottom
        planeThrough(near[TOP_RIGHT], near[TOP_LEFT], far[TOP_RIGHT]), // top
        planeThrough(near[BOTTOM_LEFT], far[BOTTOM_LEFT], near[TOP_LEFT]), // left
        planeThrough(near[BOTTOM_RIGHT], near[TOP_RIGHT], far[TOP_RIGHT]), // right
        planeThrough(near[BOTTOM_LEFT], near[TOP_LEFT], near[TOP_RIGHT]), // near
        planeThrough(far[BOTTOM_LEFT], far[TOP_RIGHT], far[TOP_LEFT]), // far
    )
}

/** Conservative point-vs-frustum test for a small sphere ([radius] around [point], e.g. one
 * billboard particle) against pre-built [planes] -- cheaper than a full [Aabb] per test since
 * there's no box to build, just one [Plane.signedDistanceTo] per plane. Same "outside every
 * plane individually" rejection rule [intersects] uses, radius-expanded so a particle isn't
 * culled the instant its CENTER crosses a plane while its visible quad still straddles it. */
fun List<Plane>.containsSphere(
    point: com.awakekt.awake.core.math.Vec3f,
    radius: Float,
): Boolean =
    none { plane -> plane.signedDistanceTo(point) < -radius }

/**
 * Whether [box] is at least partly inside the frustum these planes bound.
 *
 * The box half of [containsSphere]'s bargain: identical to [intersects] for the same camera, but
 * against planes the caller computed once. A test that runs per entity per frame -- or per grid
 * column and then per entity, as `com.awakekt.awake.core.spatial.SpatialGrid.queryFrustum` does --
 * would otherwise rebuild six planes each time and spend more on the frustum than on the geometry.
 */
fun List<Plane>.intersects(box: Aabb): Boolean =
    intersects(box.min.x, box.min.y, box.min.z, box.max.x, box.max.y, box.max.z)

/**
 * [intersects] for a box given as its corners' coordinates, for a caller that keeps a box as
 * floats rather than allocating an [Aabb] per entity per frame to ask.
 */
@Suppress("LongParameterList")
fun List<Plane>.intersects(minX: Float, minY: Float, minZ: Float, maxX: Float, maxY: Float, maxZ: Float): Boolean {
    // Indexed, and the corner kept in locals: this runs per entity per frame, and an iterator or
    // a corner vector per plane is garbage at exactly that rate.
    for (index in indices) {
        val plane = this[index]
        val normal = plane.normal
        // The box is outside when its most-positive corner along the normal still sits behind.
        val positiveX = if (normal.x >= 0f) maxX else minX
        val positiveY = if (normal.y >= 0f) maxY else minY
        val positiveZ = if (normal.z >= 0f) maxZ else minZ
        if (normal.x * positiveX + normal.y * positiveY + normal.z * positiveZ + plane.distance < 0f) return false
    }
    return true
}

/** `null` for three collinear points, which describe no plane. */
private fun planeThrough(
    a: com.awakekt.awake.core.math.Vec3f,
    b: com.awakekt.awake.core.math.Vec3f,
    c: com.awakekt.awake.core.math.Vec3f,
): Plane? {
    val normal = (b - a).cross(c - a)
    val len = normal.length3()
    if (len.isNaN() || len < DEGENERATE_NORMAL) return null
    return Plane.through(a, normal)
}

@Suppress("LongParameterList")
private fun writePlaneThrough(
    out: FloatArray,
    count: Int,
    ax: Float,
    ay: Float,
    az: Float,
    bx: Float,
    by: Float,
    bz: Float,
    cx: Float,
    cy: Float,
    cz: Float,
): Int {
    val abx = bx - ax
    val aby = by - ay
    val abz = bz - az
    val acx = cx - ax
    val acy = cy - ay
    val acz = cz - az
    val nx = aby * acz - abz * acy
    val ny = abz * acx - abx * acz
    val nz = abx * acy - aby * acx
    val len = sqrt(nx * nx + ny * ny + nz * nz)
    if (!len.isFinite() || len < DEGENERATE_NORMAL) return count
    val inv = 1f / len
    val ux = nx * inv
    val uy = ny * inv
    val uz = nz * inv
    val base = count * Frustum.FLOATS_PER_PLANE
    out[base] = ux
    out[base + 1] = uy
    out[base + 2] = uz
    out[base + 3] = -(ux * ax + uy * ay + uz * az)
    return count + 1
}

private const val NEAR_CORNER_COUNT = 4
private const val LOOK_AT_PARALLEL_EPSILON = 1e-10f
private const val LOOK_AT_VERTICAL_LIMIT = 0.9999f

// Matches Frustum.corners()'s own documented order: [nearBL, nearBR, nearTR, nearTL, ...].
private const val BOTTOM_LEFT = 0
private const val BOTTOM_RIGHT = 1
private const val TOP_RIGHT = 2
private const val TOP_LEFT = 3
private const val DEGENERATE_NORMAL = 1e-6f

private fun resolveFallbackUpY(useCallerUp: Boolean, rawUpY: Float, fy: Float): Float = when {
    useCallerUp -> rawUpY
    abs(fy) > LOOK_AT_VERTICAL_LIMIT -> 0f
    else -> 1f
}

private fun resolveFallbackUpZ(useCallerUp: Boolean, rawUpZ: Float, fy: Float): Float = when {
    useCallerUp -> rawUpZ
    abs(fy) > LOOK_AT_VERTICAL_LIMIT -> 1f
    else -> 0f
}
