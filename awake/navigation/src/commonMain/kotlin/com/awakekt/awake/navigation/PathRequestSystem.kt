/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.navigation

import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.Family1System
import com.awakekt.awake.ecs.World
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Answers every [PathStatus.Pending] request from [navMesh].
 *
 * Requests in any other state are left alone, so an answered route survives until its owner asks
 * for another one — a behaviour that has already reached [PathStatus.Ready] must not have its
 * waypoints replaced underneath it.
 *
 * With no [searchScope] the search runs inline on the frame thread, which is what a single-tile
 * grid and a handful of agents want: no dispatch, no latency, and a deterministic single-threaded
 * schedule. Pass a scope — the same one the runtime gives `WorldPartitionSystem` — and searches run
 * off the frame thread instead, with answers applied here on the next update. The component's API
 * is identical either way, which is the whole reason it was request-and-poll from the start.
 *
 * The off-thread half never touches the `World`: it is handed copies of the endpoints and returns
 * waypoints, exactly as [CellContent][com.awakekt.awake.world.CellContent] does
 * for cell loads. `World` is not thread-safe and this is not the place that finds out.
 *
 * [navMesh] is read from whichever thread the scope dispatches to, so an implementation used this
 * way must tolerate that — `StreamedNavGrid` does, by snapshotting its resident tiles per search.
 *
 * @param navMesh The navigation mesh backing pathfinding queries.
 * @param searchScope Optional coroutine scope for background queries, or `null` to run synchronously.
 */
class PathRequestSystem(
    private val navMesh: NavMesh,
    private val searchScope: CoroutineScope? = null,
) : Family1System<PathRequest>(PathRequest::class) {

    /** In-flight searches, so a cancelled or re-issued request can drop the one it replaced. */
    private val inFlight = HashMap<Entity, Search>()

    /**
     * Finished searches waiting for a frame thread. Unlimited for the same reason cell streaming's
     * is: silently dropping an answer would leave an agent pending forever.
     */
    private val answers = Channel<Answer>(Channel.UNLIMITED)

    private var nextSearchId = 0L

    override fun begin(world: World, delta: Float) {
        if (searchScope != null) applyAnswers(world)
    }

    override fun process(world: World, delta: Float, entity: Entity, component: PathRequest) {
        when {
            component.status != PathStatus.Pending -> abandon(entity)
            searchScope == null -> answerInline(component)
            entity !in inFlight -> issue(entity, component)
        }
    }

    override fun end(world: World, delta: Float) {
        abandonRequestsThatAreGone(world)
    }

    override fun update(world: World, delta: Float) = runTick(world, delta) { entity, component ->
        process(world, delta, entity, component)
    }

    /**
     * Starts one search, against copies of the endpoints.
     *
     * Copies because [PathRequest.start] and [PathRequest.goal] are owned, mutable, and rewritten
     * the moment the entity asks for a different route — a search reading them from another thread
     * would answer a question nobody asked.
     */
    private fun issue(entity: Entity, request: PathRequest) {
        val scope = searchScope ?: return
        val id = nextSearchId++
        val generation = request.queryGeneration
        val start = Vec3f(request.start.x, request.start.y, request.start.z)
        val goal = Vec3f(request.goal.x, request.goal.y, request.goal.z)
        val job = scope.launch {
            val waypoints = navMesh.findPath(start, goal)
            answers.trySend(Answer(entity, id, generation, waypoints))
        }
        inFlight[entity] = Search(id, job)
    }

    /**
     * Applies every answer that is still the answer to the question its request is asking.
     *
     * Two checks, because they catch different things. The search id rejects an answer from a job
     * this system has already replaced; [PathRequest.queryGeneration] rejects an answer whose
     * question the *requester* withdrew, which a status check cannot see once it has asked again.
     */
    private fun applyAnswers(world: World) {
        while (true) {
            val answer = answers.tryReceive().getOrNull() ?: return
            apply(world, answer)
        }
    }

    private fun apply(world: World, answer: Answer) {
        if (inFlight[answer.entity]?.id != answer.id) return
        inFlight.remove(answer.entity)
        val request = world.get<PathRequest>(answer.entity) ?: return
        val current = request.status == PathStatus.Pending &&
            request.queryGeneration == answer.generation
        if (current) answer(request, answer.waypoints)
    }

    private fun answerInline(request: PathRequest) {
        navMesh.findPath(request.start, request.goal, request.path)
        request.applyBufferAnswer()
    }

    private fun answer(request: PathRequest, waypoints: List<Vec3f>) {
        request.waypoints = waypoints
        request.status = if (waypoints.isEmpty()) PathStatus.Unreachable else PathStatus.Ready
    }

    /** Stops [entity]'s search, if it has one. Short-circuits before boxing [entity] when none are in flight. */
    private fun abandon(entity: Entity) {
        if (inFlight.isEmpty()) return
        inFlight.remove(entity)?.job?.cancel()
    }

    /** An entity destroyed mid-search never comes back through the family, so sweep for it. */
    private fun abandonRequestsThatAreGone(world: World) {
        if (inFlight.isEmpty()) return
        val gone = inFlight.keys.filter { world.get<PathRequest>(it) == null }
        gone.forEach { abandon(it) }
    }

    private class Search(val id: Long, val job: Job)

    private class Answer(
        val entity: Entity,
        val id: Long,
        val generation: Int,
        val waypoints: List<Vec3f>,
    )
}
