/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.character

import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.physics.BodyHandle
import com.awakekt.awake.physics.CapsuleShape
import com.awakekt.awake.physics.CollisionLayer
import com.awakekt.awake.physics.CollisionLayers
import com.awakekt.awake.physics.PhysicsWorld
import com.awakekt.awake.physics.SphereShape

/**
 * Zero-allocation physics backface probe and escape-destination search for characters trapped
 * inside closed static triangle-mesh colliders.
 *
 * Character shape sweeps collide with triangle back faces, whereas [PhysicsWorld.raycast] ignores
 * back faces. A surface hit by a sphere sweep, ignored by a short forward ray straddling the hit
 * point, and hit by a reverse ray from just outside back inward on the same static [BodyHandle]
 * proves the probe sits behind an outward-facing triangle. Requiring multiple directions on the
 * same body prevents false positives inside normal front-facing rooms, walls, dungeons, and roofs.
 *
 * @param staticLayer Collision layer mask queried for enclosing static mesh geometry.
 */
class EnclosedMeshProbe(
    private val staticLayer: CollisionLayer = CollisionLayers.World,
) {
    private var cachedProbeRadius: Float = -1f
    private var cachedProbeShape: SphereShape? = null
    private val probeOrigin = Vec3f()
    private val probeTarget = Vec3f()
    private val rayOrigin = Vec3f()
    private val rayDir = Vec3f()
    private val sweepEnd = Vec3f()
    private val checkOrigin = Vec3f()
    private val hitHandles = arrayOfNulls<BodyHandle>(DIR_COUNT)
    private val hitX = FloatArray(DIR_COUNT)
    private val hitY = FloatArray(DIR_COUNT)
    private val hitZ = FloatArray(DIR_COUNT)
    private val hitDist = FloatArray(DIR_COUNT)

    /**
     * Checks whether [position] is enclosed by outward-facing triangle back faces of one static
     * mesh body and, if so, writes a clear escape point into [out] and returns `true`.
     *
     * @param physics Physics world to query.
     * @param controller Character controller supplying capsule shape, skin width, and self body.
     * @param position Current character center position in world space.
     * @param out Destination vector populated with the escape position when returning `true`.
     * @param groundHeight Optional terrain height lookup `(x, z) -> y?` used to reject escape points
     *   below ground level.
     */
    fun findEscape(
        physics: PhysicsWorld,
        controller: CharacterController,
        position: Vec3f,
        out: Vec3f,
        groundHeight: ((Float, Float) -> Float?)? = null,
    ): Boolean {
        val shape = controller.config.shape
        val probe = probeShapeFor(shape.radius)
        val ctx = ProbeContext(physics, shape, probe, controller.body, groundHeight, HORIZ_REACH, UP_REACH)
        val body = probeEnclosure(ctx, position) ?: return false
        val clearance = shape.halfHeight + shape.radius + controller.config.skinWidth + ESCAPE_CLEARANCE
        val roofEscaped = hitHandles[DIR_UP] == body &&
            tryRoofRing(ctx, position.x, hitY[DIR_UP] + clearance, position.z, body, out)
        return roofEscaped || tryHorizontalExit(ctx, position, shape.radius, body, out)
    }

    /**
     * Returns `true` when [position] is surrounded by outward-facing triangle back faces of a
     * single static mesh body.
     */
    fun isEnclosed(
        physics: PhysicsWorld,
        controller: CharacterController,
        position: Vec3f,
    ): Boolean {
        val shape = controller.config.shape
        val probe = probeShapeFor(shape.radius)
        val ctx = ProbeContext(physics, shape, probe, controller.body, null, ENCLOSED_HORIZ_REACH, ENCLOSED_UP_REACH)
        return probeEnclosure(ctx, position) != null
    }

    private fun probeEnclosure(ctx: ProbeContext, at: Vec3f): BodyHandle? {
        probeOrigin.set(at.x, at.y + HORIZ_LIFT, at.z)
        for (i in 0 until DIR_COUNT) {
            hitHandles[i] = null
            hitDist[i] = Float.POSITIVE_INFINITY
            recordBackface(ctx, i)
        }
        return dominantEnclosingBody(hitHandles)
    }

    private fun recordBackface(ctx: ProbeContext, slot: Int) {
        val dx = DIR_X[slot]
        val dy = DIR_Y[slot]
        val dz = DIR_Z[slot]
        val reach = if (slot == DIR_UP) ctx.upReach else ctx.horizReach
        probeTarget.set(probeOrigin.x + dx * reach, probeOrigin.y + dy * reach, probeOrigin.z + dz * reach)
        val hit = ctx.physics.shapeCast(ctx.probeShape, probeOrigin, probeTarget, staticLayer, ctx.ignore) ?: return
        val p = hit.point
        val dist = (p.x - probeOrigin.x) * dx + (p.y - probeOrigin.y) * dy + (p.z - probeOrigin.z) * dz
        val inRange = dist >= -ctx.probeShape.radius && dist <= reach + ctx.probeShape.radius
        if (inRange && isConfirmedBackface(ctx, p.x, p.y, p.z, slot, hit.handle)) {
            hitHandles[slot] = hit.handle
            hitX[slot] = p.x
            hitY[slot] = p.y
            hitZ[slot] = p.z
            hitDist[slot] = dist.coerceAtLeast(0f)
        }
    }

    @Suppress("LongParameterList")
    private fun isConfirmedBackface(
        ctx: ProbeContext,
        hx: Float,
        hy: Float,
        hz: Float,
        dirIndex: Int,
        expected: BodyHandle,
    ): Boolean {
        val dx = DIR_X[dirIndex]
        val dy = DIR_Y[dirIndex]
        val dz = DIR_Z[dirIndex]
        rayOrigin.set(hx - dx * RAY_STRADDLE, hy - dy * RAY_STRADDLE, hz - dz * RAY_STRADDLE)
        rayDir.set(dx, dy, dz)
        val fwd = ctx.physics.raycast(rayOrigin, rayDir, RAY_STRADDLE * 2f, staticLayer, ctx.ignore)
        val rev = if (fwd != null && fwd.handle == expected) {
            null
        } else {
            rayOrigin.set(hx + dx * RAY_STRADDLE, hy + dy * RAY_STRADDLE, hz + dz * RAY_STRADDLE)
            rayDir.set(-dx, -dy, -dz)
            ctx.physics.raycast(rayOrigin, rayDir, RAY_STRADDLE * 2f, staticLayer, ctx.ignore)
        }
        return rev != null && rev.handle == expected && rev.distance > MIN_REV_HIT_DIST
    }

    @Suppress("LongParameterList")
    private fun tryRoofRing(
        ctx: ProbeContext,
        baseX: Float,
        roofCenterY: Float,
        baseZ: Float,
        body: BodyHandle,
        out: Vec3f,
    ): Boolean {
        var found = false
        for (i in ROOF_OFFSETS_X.indices) {
            out.set(baseX + ROOF_OFFSETS_X[i], roofCenterY, baseZ + ROOF_OFFSETS_Z[i])
            if (isFreeAndOutside(ctx, out, body)) {
                found = true
                break
            }
        }
        return found
    }

    private fun tryHorizontalExit(
        ctx: ProbeContext,
        at: Vec3f,
        radius: Float,
        body: BodyHandle,
        out: Vec3f,
    ): Boolean {
        val step = radius + WALL_EXIT_CLEARANCE
        var rank = 0
        var found = false
        while (rank < HORIZ_DIR_COUNT && !found) {
            val dir = nthNearestHorizDir(hitHandles, hitDist, body, rank++)
            if (dir < 0) break
            val exitX = hitX[dir] + DIR_X[dir] * step
            val exitZ = hitZ[dir] + DIR_Z[dir] * step
            for (lift in EXIT_LIFTS) {
                out.set(exitX, at.y + lift, exitZ)
                if (isFreeAndOutside(ctx, out, body)) {
                    found = true
                    break
                }
            }
        }
        return found
    }

    private fun isFreeAndOutside(ctx: ProbeContext, cand: Vec3f, body: BodyHandle): Boolean {
        val groundY = ctx.groundHeight?.invoke(cand.x, cand.z)
        val footY = cand.y - (ctx.shape.halfHeight + ctx.shape.radius)
        val aboveGround = groundY == null || footY >= groundY - TERRAIN_TOLERANCE
        sweepEnd.set(cand.x, cand.y + CLEARANCE_SWEEP, cand.z)
        val clearSweep = aboveGround &&
            ctx.physics.shapeCast(ctx.shape, cand, sweepEnd, staticLayer, ctx.ignore) == null
        return clearSweep && !isInsideBody(ctx, cand, body)
    }

    private fun isInsideBody(ctx: ProbeContext, pos: Vec3f, body: BodyHandle): Boolean {
        checkOrigin.set(pos.x, pos.y + HORIZ_LIFT, pos.z)
        var horizHits = 0
        for (h in 0 until HORIZ_DIR_COUNT) {
            if (hitsBackfaceOf(ctx, checkOrigin, h, body)) horizHits++
        }
        return horizHits >= MIN_HORIZ_ONLY ||
            (horizHits >= MIN_HORIZ_WITH_ROOF && hitsBackfaceOf(ctx, checkOrigin, DIR_UP, body))
    }

    private fun hitsBackfaceOf(ctx: ProbeContext, origin: Vec3f, dirIndex: Int, expected: BodyHandle): Boolean {
        val reach = if (dirIndex == DIR_UP) ctx.upReach else ctx.horizReach
        probeTarget.set(
            origin.x + DIR_X[dirIndex] * reach,
            origin.y + DIR_Y[dirIndex] * reach,
            origin.z + DIR_Z[dirIndex] * reach,
        )
        val hit = ctx.physics.shapeCast(ctx.probeShape, origin, probeTarget, staticLayer, ctx.ignore)
        return hit != null &&
            hit.handle == expected &&
            isConfirmedBackface(ctx, hit.point.x, hit.point.y, hit.point.z, dirIndex, expected)
    }

    private fun probeShapeFor(radius: Float): SphereShape {
        val targetRadius = radius.coerceIn(MIN_PROBE_RADIUS, MAX_PROBE_RADIUS)
        val existing = cachedProbeShape
        return if (existing != null && cachedProbeRadius == targetRadius) {
            existing
        } else {
            cachedProbeRadius = targetRadius
            SphereShape(targetRadius).also { cachedProbeShape = it }
        }
    }
}

private class ProbeContext(
    val physics: PhysicsWorld,
    val shape: CapsuleShape,
    val probeShape: SphereShape,
    val ignore: BodyHandle?,
    val groundHeight: ((Float, Float) -> Float?)?,
    val horizReach: Float,
    val upReach: Float,
)

private fun dominantEnclosingBody(hitHandles: Array<BodyHandle?>): BodyHandle? {
    var result: BodyHandle? = null
    for (i in 0 until DIR_COUNT) {
        val handle = hitHandles[i]
        if (handle != null && isEnclosedBy(hitHandles, handle)) {
            result = handle
            break
        }
    }
    return result
}

private fun isEnclosedBy(hitHandles: Array<BodyHandle?>, handle: BodyHandle): Boolean {
    var horizCount = 0
    for (h in 0 until HORIZ_DIR_COUNT) {
        if (hitHandles[h] == handle) horizCount++
    }
    return horizCount >= MIN_HORIZ_ONLY || (hitHandles[DIR_UP] == handle && horizCount >= MIN_HORIZ_WITH_ROOF)
}

private fun nthNearestHorizDir(
    hitHandles: Array<BodyHandle?>,
    hitDist: FloatArray,
    body: BodyHandle,
    rank: Int,
): Int {
    var chosen = -1
    var prevMin = -1f
    for (step in 0..rank) {
        var best = -1
        var bestD = Float.POSITIVE_INFINITY
        for (h in 0 until HORIZ_DIR_COUNT) {
            val d = hitDist[h]
            if (hitHandles[h] == body && d > prevMin && d < bestD) {
                bestD = d
                best = h
            }
        }
        chosen = best
        if (best < 0) break
        prevMin = bestD
    }
    return chosen
}

private const val HORIZ_LIFT = 0.1f
private const val HORIZ_REACH = 4.0f
private const val UP_REACH = 5.0f
private const val ENCLOSED_HORIZ_REACH = 30.0f
private const val ENCLOSED_UP_REACH = 35.0f
private const val RAY_STRADDLE = 0.15f
private const val MIN_REV_HIT_DIST = 0.001f
private const val MIN_PROBE_RADIUS = 0.15f
private const val MAX_PROBE_RADIUS = 0.3f
private const val MIN_HORIZ_ONLY = 3
private const val MIN_HORIZ_WITH_ROOF = 2
private const val ESCAPE_CLEARANCE = 0.06f
private const val WALL_EXIT_CLEARANCE = 0.25f
private const val CLEARANCE_SWEEP = 0.05f
private const val TERRAIN_TOLERANCE = 0.5f
private const val HORIZ_DIR_COUNT = 4
private const val DIR_UP = 4
private const val DIR_COUNT = 5
private val DIR_X = floatArrayOf(1f, -1f, 0f, 0f, 0f)
private val DIR_Y = floatArrayOf(0f, 0f, 0f, 0f, 1f)
private val DIR_Z = floatArrayOf(0f, 0f, 1f, -1f, 0f)

// Straight above first, then a horizontal ring to clear narrow central columns.
private val ROOF_OFFSETS_X = floatArrayOf(0f, 1.1f, -1.1f, 0f, 0f, 0.85f, -0.85f, 0.85f, -0.85f)
private val ROOF_OFFSETS_Z = floatArrayOf(0f, 0f, 0f, 1.1f, -1.1f, 0.85f, 0.85f, -0.85f, -0.85f)
private val EXIT_LIFTS = floatArrayOf(0f, 0.35f, 1.15f)
