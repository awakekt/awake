/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.navigation

import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.navigation.walkable.NavPath
import com.awakekt.awake.navigation.walkable.NavPathStatus

/**
 * A coarse-grained facade over whatever backs navigation on a given platform -- same principle
 * as D5's physics facade in docs/mvp-plan.md (a small, hand-designed contract, not a 1:1 mirror
 * of a backend's own API), so swapping backends stays contained to one implementation.
 *
 * Implemented by `NavGrid`, `StreamedNavGrid`, and `NavSurfaceMesh`. The `List` overload stays
 * synchronous and allocating so [PathRequestSystem] can call it off-thread; the buffer-backed
 * [findPath] overload writes into a caller-owned [NavPath] so frame-thread requests allocate
 * nothing once warm (#1810).
 */
interface NavMesh {
    /**
     * Returns waypoints from [start] to [end], or an empty list if no path exists.
     *
     * @param start The starting world position.
     * @param end The destination world position.
     * @return An ordered list of waypoint positions from start to end, or an empty list if no path exists.
     */
    fun findPath(start: Vec3f, end: Vec3f): List<Vec3f>

    /**
     * Writes waypoints from [start] to [end] into [out], replacing any previous contents.
     *
     * Backends that keep reusable search state override this so repeated frame-thread queries
     * allocate nothing (#1810). The default delegates to [findPath] and copies its waypoints into
     * [out].
     *
     * @param start The starting world position.
     * @param end The destination world position.
     * @param out Caller-owned path buffer written in place.
     * @return Outcome left in [NavPath.status].
     */
    fun findPath(start: Vec3f, end: Vec3f, out: NavPath): NavPathStatus {
        out.clear()
        val points = findPath(start, end)
        for (i in points.indices) {
            val p = points[i]
            out.add(p.x, p.y, p.z)
        }
        out.status = if (points.isEmpty()) NavPathStatus.NoPath else NavPathStatus.Complete
        return out.status
    }
}
