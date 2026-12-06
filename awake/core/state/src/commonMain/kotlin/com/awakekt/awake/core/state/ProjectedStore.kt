/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.state

import kotlinx.coroutines.CoroutineScope

/**
 * Immutable state for a UI surface whose display snapshot is projected from external simulation or
 * session state.
 *
 * Keeping [visible] distinct from [snapshot] allows hosts to either drop or retain the last
 * snapshot while hidden without defining bespoke per-surface wrapper state classes.
 *
 * @param S The projected immutable display snapshot type.
 * @property visible Whether the surface is currently open.
 * @property snapshot Latest projected snapshot, or `null` when unavailable or hidden.
 */
data class ProjectedState<out S>(
    val visible: Boolean = false,
    val snapshot: S? = null,
) {
    /** True when the surface is open and has a non-null [snapshot] ready to display. */
    val isShown: Boolean get() = visible && snapshot != null
}

/**
 * Standard intent contract for a [ProjectedStore]: [Sync] replaces the projected state and
 * [Action] emits a one-shot user action [A] for the session boundary to handle.
 */
sealed interface ProjectedIntent<out S, out A> {
    /**
     * Replaces the store's projected visibility and snapshot.
     *
     * @param S Projected snapshot type.
     * @property visible Whether the projected surface should be visible.
     * @property snapshot Latest immutable snapshot, or `null` when unavailable.
     */
    data class Sync<S>(val visible: Boolean, val snapshot: S?) : ProjectedIntent<S, Nothing>

    /**
     * Forwards a discrete user [action] as a frame-drained effect.
     *
     * @param A Discrete user action type.
     * @property action Discrete user action to emit as a one-shot effect.
     */
    data class Action<A>(val action: A) : ProjectedIntent<Nothing, A>
}

/**
 * Standard [ReducerStore] shape for projected UI surfaces whose effects are the surface's own
 * user action type [A].
 */
typealias ProjectedStore<S, A> = ReducerStore<ProjectedState<S>, ProjectedIntent<S, A>, A>

/**
 * Creates a pure [ProjectedStore] backed by [reducerStore] without custom reducer boilerplate.
 *
 * @param S Projected snapshot type.
 * @param A Discrete user action type drained as one-shot effects.
 * @param initialVisible Initial visibility prior to the first sync pass.
 * @param scope Coroutine scope governing background emissions; pass [childStoreScope] when owned by a session.
 */
fun <S, A> projectedStore(
    initialVisible: Boolean = false,
    scope: CoroutineScope? = null,
): ProjectedStore<S, A> {
    val initial = ProjectedState<S>(visible = initialVisible)
    val reduce: (ProjectedState<S>, ProjectedIntent<S, A>) -> Pair<ProjectedState<S>, A?> = { state, intent ->
        when (intent) {
            is ProjectedIntent.Sync -> state.copy(visible = intent.visible, snapshot = intent.snapshot) to null
            is ProjectedIntent.Action -> state to intent.action
        }
    }
    return if (scope != null) {
        reducerStore(initialState = initial, scope = scope, reducer = reduce)
    } else {
        reducerStore(initialState = initial, reducer = reduce)
    }
}

/**
 * Dispatches [ProjectedIntent.Sync] only when [visible] or [snapshot] differs from the store's
 * current value, returning `true` when state changed and `false` with zero allocations when idle.
 */
fun <S, A> ProjectedStore<S, A>.syncIfChanged(visible: Boolean, snapshot: S?): Boolean {
    val current = value
    if (current.visible == visible && current.snapshot == snapshot) return false
    dispatch(ProjectedIntent.Sync(visible, snapshot))
    return true
}

/** Dispatches a user [action] into this [ProjectedStore] as a frame-drained effect. */
fun <S, A> ProjectedStore<S, A>.dispatchAction(action: A) {
    dispatch(ProjectedIntent.Action(action))
}
