/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.state

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * Functional reducer signature for unidirectional state transitions.
 *
 * @param S The state type.
 * @param I The intent/action type.
 * @param E The effect type.
 */
fun interface Reducer<S, in I, out E> {
    /**
     * Given the current [state] and incoming [intent], returns the new state and an optional [E] effect.
     *
     * @param state The current state snapshot.
     * @param intent The incoming action or intent to process.
     * @return A pair containing the updated state and an optional side effect.
     */
    fun reduce(state: S, intent: I): Pair<S, E?>
}

/**
 * Synchronous, single-consumption source of one-shot [E] side effects.
 *
 * Implemented by both [ReducerStore] and [MutableEffectStore] so frame-loop coordinators such as
 * [EffectDrainer] can drain heterogeneous stores uniformly.
 *
 * @param E The one-shot effect type.
 */
interface EffectSource<out E> {
    /**
     * Synchronously drains all pending effects in FIFO order.
     *
     * Consumed effects are removed from the queue; a subsequent drain call will be empty unless
     * new effects were queued in the interim.
     */
    fun drainEffects(): List<E>

    /**
     * Synchronously invokes [action] for each pending effect in FIFO order without allocating an
     * intermediate list on hot frame paths.
     */
    fun drainEffects(action: (E) -> Unit) {
        drainEffects().forEach(action)
    }

    /**
     * Whether at least one effect is currently queued and awaiting [drainEffects].
     *
     * Allows skip-unchanged UI hosts (such as Compose `DrainEffects`) to wake on effect-only
     * dispatches without polling or consuming queued effects destructively.
     */
    val hasPendingEffects: Boolean get() = false

    /**
     * Observable stream of one-shot effects for asynchronous or UI collectors.
     *
     * Shares the same single-consumption queue as [drainEffects]; choose either synchronous
     * frame draining or coroutine collection for a given store.
     */
    val effects: Flow<E>
}

/**
 * Unidirectional Data Flow (UDF) / MVI contract store.
 *
 * Enforces strict separation between immutable [State], user [Intent], pure state transitions,
 * and one-shot side [Effect]s.
 *
 * Frame-loop safe:
 * Game loops and engine sessions can call [drainEffects] synchronously once per frame without
 * launching coroutines or using Compose invalidation.
 *
 * Equivalent to:
 * - **Redux Toolkit** (React): `createSlice` / Reducer with actions & listener middleware
 * - **MVI** (Android / Kotlin): Model-View-Intent pattern
 * - **The Elm Architecture** (TEA): `update : Msg -> Model -> (Model, Cmd Msg)`
 * - **UDF Store**: Unidirectional Data Flow architecture
 *
 * @param S The state type.
 * @param I The intent/action type.
 * @param E The one-shot effect type.
 */
interface ReducerStore<S, in I, out E> :
    Store<S>,
    EffectSource<E> {
    /**
     * Dispatches an [intent] to mutate state via the pure [Reducer].
     *
     * @param intent The user action or event to dispatch.
     */
    fun dispatch(intent: I)

    override fun drainEffects(): List<E>

    override val effects: Flow<E>
}

/**
 * Base store for synchronous MVI/UDF state holders that mutate [state] and emit one-shot [E]
 * effects without launching coroutines on the frame thread.
 *
 * Subclasses expose domain-specific `dispatch` or action methods that call [updateState] and
 * [emitEffect], while game loops drain queued effects synchronously once per frame via
 * [drainEffects].
 *
 * @param S The state type.
 * @param E The one-shot effect type.
 * @param initialState The initial state value.
 * @param scope Coroutine scope governing derived state projections.
 */
open class MutableEffectStore<S, E>(
    initialState: S,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : MutableStore<S>(initialState, scope),
    EffectSource<E> {

    private val effectChannel = Channel<E>(Channel.UNLIMITED)
    private val effectLock = PlatformLock()
    private var pendingEffectCount = 0

    override val hasPendingEffects: Boolean
        get() = effectLock.withLock { pendingEffectCount > 0 }

    /** Observable stream of one-shot effects for asynchronous or UI collectors. */
    override val effects: Flow<E> = effectChannel.receiveAsFlow()

    /**
     * Atomically updates the current state using [transform].
     *
     * @param transform Pure function computing the next state from the current state.
     */
    protected fun updateState(transform: (S) -> S) {
        update(transform)
    }

    /**
     * Synchronously enqueues a one-shot [effect] for [drainEffects] or [effects] without
     * launching a coroutine.
     *
     * @param effect The one-shot side effect to emit.
     */
    protected fun emitEffect(effect: E) {
        if (effectChannel.trySend(effect).isSuccess) {
            effectLock.withLock { pendingEffectCount++ }
        }
    }

    /**
     * Synchronously drains all pending effects in FIFO order.
     *
     * @return The list of effects queued since the previous drain, or [emptyList] if none.
     */
    override fun drainEffects(): List<E> {
        val first = effectChannel.tryReceive().getOrNull() ?: return emptyList()
        val drained = ArrayList<E>()
        drained.add(first)
        while (true) {
            val next = effectChannel.tryReceive().getOrNull() ?: break
            drained.add(next)
        }
        effectLock.withLock { pendingEffectCount = (pendingEffectCount - drained.size).coerceAtLeast(0) }
        return drained
    }

    override fun drainEffects(action: (E) -> Unit) {
        var count = 0
        try {
            while (true) {
                val next = effectChannel.tryReceive().getOrNull() ?: break
                count++
                action(next)
            }
        } finally {
            if (count > 0) {
                effectLock.withLock { pendingEffectCount = (pendingEffectCount - count).coerceAtLeast(0) }
            }
        }
    }

    override fun close() {
        super<MutableStore>.close()
        effectLock.withLock { pendingEffectCount = 0 }
        effectChannel.close()
    }
}

/**
 * Production implementation of [ReducerStore].
 *
 * @param S The state type.
 * @param I The intent/action type.
 * @param E The one-shot effect type.
 * @param initialState The initial state value.
 * @param reducer The state transition function.
 * @param scope Coroutine scope governing state flow updates and effect emissions.
 */
open class DefaultReducerStore<S, in I, out E>(
    initialState: S,
    private val reducer: Reducer<S, I, E>,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : MutableStore<S>(initialState, scope),
    ReducerStore<S, I, E> {

    private val effectChannel = Channel<E>(Channel.UNLIMITED)
    private val effectLock = PlatformLock()
    private var pendingEffectCount = 0

    override val hasPendingEffects: Boolean
        get() = effectLock.withLock { pendingEffectCount > 0 }

    override val effects: Flow<E> = effectChannel.receiveAsFlow()

    override fun dispatch(intent: I) {
        var effectToEmit: E? = null
        update { current ->
            val (nextState, effect) = reducer.reduce(current, intent)
            effectToEmit = effect
            nextState
        }

        effectToEmit?.let { eff ->
            if (effectChannel.trySend(eff).isSuccess) {
                effectLock.withLock { pendingEffectCount++ }
            }
        }
    }

    override fun drainEffects(): List<E> {
        val first = effectChannel.tryReceive().getOrNull() ?: return emptyList()
        val drained = ArrayList<E>()
        drained.add(first)
        while (true) {
            val next = effectChannel.tryReceive().getOrNull() ?: break
            drained.add(next)
        }
        effectLock.withLock { pendingEffectCount = (pendingEffectCount - drained.size).coerceAtLeast(0) }
        return drained
    }

    override fun drainEffects(action: (E) -> Unit) {
        var count = 0
        try {
            while (true) {
                val next = effectChannel.tryReceive().getOrNull() ?: break
                count++
                action(next)
            }
        } finally {
            if (count > 0) {
                effectLock.withLock { pendingEffectCount = (pendingEffectCount - count).coerceAtLeast(0) }
            }
        }
    }

    override fun close() {
        super<MutableStore>.close()
        effectLock.withLock { pendingEffectCount = 0 }
        effectChannel.close()
    }
}

/**
 * Factory creating a [ReducerStore] with the given [initialState] and [reducer].
 *
 * @param S The state type.
 * @param I The intent type.
 * @param E The effect type.
 * @param initialState The initial state value.
 * @param scope Coroutine scope governing background flow emissions, owned and cancelled by the
 *   store; pass [childStoreScope] of the app's scope to run the store under it.
 * @param reducer The pure state transition reducer.
 * @return An initialized [ReducerStore] instance.
 */
fun <S, I, E> reducerStore(
    initialState: S,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    reducer: Reducer<S, I, E>,
): ReducerStore<S, I, E> = DefaultReducerStore(initialState, reducer, scope)

/**
 * Factory creating a [ReducerStore] using a lambda reducer.
 *
 * @param S The state type.
 * @param I The intent type.
 * @param E The effect type.
 * @param initialState The initial state value.
 * @param scope Coroutine scope governing background flow emissions, owned and cancelled by the
 *   store; pass [childStoreScope] of the app's scope to run the store under it.
 * @param reducer Lambda taking state and intent, returning the updated state and optional effect.
 * @return An initialized [ReducerStore] instance.
 */
fun <S, I, E> reducerStore(
    initialState: S,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    reducer: (state: S, intent: I) -> Pair<S, E?>,
): ReducerStore<S, I, E> = DefaultReducerStore(initialState, Reducer(reducer), scope)
