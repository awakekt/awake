/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.navigation

import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.ecs.Poolable
import com.awakekt.awake.navigation.walkable.NavPath
import com.awakekt.awake.navigation.walkable.NavPathStatus

/** Where a [PathRequest] is in its lifecycle. */
enum class PathStatus {
    /** Nothing asked for. A fresh or cancelled request rests here. */
    Idle,

    /** Asked for, not answered. [PathRequestSystem] picks these up. */
    Pending,

    /** Answered; [PathRequest.path] (and [PathRequest.waypoints]) holds the route. */
    Ready,

    /** Answered; no route exists, and [PathRequest.path] / [PathRequest.waypoints] are empty. */
    Unreachable,
}

/**
 * One entity's outstanding navigation query.
 *
 * A request-and-poll component rather than a blocking call, because a path is not something an
 * entity can wait for inside one frame. That shape is also what the decision-runtime plan needs: a
 * `MoveTo` behaviour writes a request, stays in a running state while the status is [Pending], and
 * calls [cancel] if it is interrupted.
 *
 * [start] and [goal] are owned by this component. [requestPath] copies into them rather than
 * holding the caller's vectors, which are mutable and usually belong to a `Transform` that moves
 * out from under the query.
 *
 * [path] holds the answered waypoints in a reusable primitive buffer (either this component's own
 * pooled buffer or a caller-owned [NavPath] passed to [requestPath]), so callers reading [path]
 * pay zero per-request allocations once warm (#1810). [waypoints] stays available as a lazy
 * `List<Vec3f>` convenience view.
 */
class PathRequest : Poolable {
    /** Query origin. Owned; write it through [requestPath]. */
    val start: Vec3f = Vec3f(0f, 0f, 0f)

    /** Query destination. Owned; write it through [requestPath]. */
    val goal: Vec3f = Vec3f(0f, 0f, 0f)

    private val ownedPath: NavPath = NavPath()
    private var targetPath: NavPath = ownedPath
    private var cachedWaypoints: List<Vec3f>? = emptyList()

    /**
     * Reusable primitive waypoint buffer filled when [status] reaches [PathStatus.Ready] (#1810).
     *
     * Points to either this component's own reusable [NavPath] or the caller-owned buffer passed
     * to [requestPath]. Reading this buffer allocates nothing.
     */
    val path: NavPath get() = targetPath

    /**
     * Lifecycle position. A consumer moves it to [Pending] through [requestPath] and back to
     * [Idle] through [cancel]; [PathRequestSystem] owns the answer transitions.
     */
    var status: PathStatus = PathStatus.Idle

    /**
     * The route once [status] is [PathStatus.Ready], and empty otherwise.
     *
     * Materialised lazily from [path] when answered through a buffer-backed query so callers that
     * read [path] directly allocate nothing per request (#1810).
     */
    var waypoints: List<Vec3f>
        get() = cachedWaypoints ?: targetPath.toList().also { cachedWaypoints = it }
        set(value) {
            cachedWaypoints = value
            targetPath.clear()
            for (i in value.indices) {
                val p = value[i]
                targetPath.add(p.x, p.y, p.z)
            }
            targetPath.status = if (value.isEmpty()) NavPathStatus.NoPath else NavPathStatus.Complete
        }

    /**
     * Counts how many distinct questions this component has asked.
     *
     * [PathRequestSystem] captures it when it starts a search and rechecks it before applying the
     * answer, which is what a status check alone cannot do: an entity that cancels and immediately
     * asks again is [PathStatus.Pending] both times, so the answer to the abandoned question would
     * otherwise look like the answer to the current one.
     */
    var queryGeneration: Int = 0
        private set

    /**
     * Asks for a route from [from] to [to] into this component's own reusable [path] buffer,
     * discarding any previous answer.
     *
     * @param from Starting position in world space.
     * @param to Target destination in world space.
     */
    fun requestPath(from: Vec3f, to: Vec3f) {
        requestPath(from, to, ownedPath)
    }

    /**
     * Asks for a route from [from] to [to] written directly into the caller-owned [out] buffer,
     * discarding any previous answer (#1810).
     *
     * @param from Starting position in world space.
     * @param to Target destination in world space.
     * @param out Caller-owned [NavPath] buffer that receives the waypoints.
     */
    fun requestPath(from: Vec3f, to: Vec3f, out: NavPath) {
        start.set(from)
        goal.set(to)
        targetPath = out
        targetPath.clear()
        cachedWaypoints = emptyList()
        status = PathStatus.Pending
        queryGeneration++
    }

    /** Withdraws the query and drops any answer, whether or not one had arrived. */
    fun cancel() {
        status = PathStatus.Idle
        targetPath.clear()
        cachedWaypoints = emptyList()
        queryGeneration++
    }

    /**
     * Resets component fields to default idle state and increments [queryGeneration].
     */
    override fun reset() {
        start.set(0f, 0f, 0f)
        goal.set(0f, 0f, 0f)
        status = PathStatus.Idle
        targetPath.clear()
        targetPath = ownedPath
        ownedPath.clear()
        cachedWaypoints = emptyList()
        // Bumped rather than zeroed: a pooled component's job is to invalidate whatever the
        // previous occupant left outstanding, and a counter that restarts can match it again.
        queryGeneration++
    }

    internal fun applyBufferAnswer() {
        cachedWaypoints = if (targetPath.isEmpty) emptyList() else null
        status = if (targetPath.isEmpty) PathStatus.Unreachable else PathStatus.Ready
    }
}
