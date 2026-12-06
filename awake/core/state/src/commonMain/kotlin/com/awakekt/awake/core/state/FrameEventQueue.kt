/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.state

/**
 * Policy applied by [FrameEventQueue] when [FrameEventQueue.emit] arrives while the pending
 * buffer has reached its configured [EventQueueConfig.maxPending] capacity.
 */
enum class EventOverflowPolicy {
    /** Evict the oldest queued event so newer events are preserved. */
    DropOldest,

    /** Discard the incoming event while keeping earlier queued events intact. */
    DropNewest,

    /** Reject the incoming event by throwing [IllegalStateException]. */
    Reject,
}

/**
 * Capacity and overflow policy configuration for a [FrameEventQueue].
 *
 * @property maxPending Maximum number of queued events allowed before [overflow] triggers.
 * @property overflow Behavior applied when [maxPending] is reached.
 */
data class EventQueueConfig(
    val maxPending: Int = DEFAULT_MAX_PENDING,
    val overflow: EventOverflowPolicy = EventOverflowPolicy.DropOldest,
) {
    init {
        require(maxPending > 0) { "maxPending must be > 0, was $maxPending" }
    }

    /** Default constants for [EventQueueConfig]. */
    companion object {
        /** Default queue capacity when callers do not configure a custom budget. */
        const val DEFAULT_MAX_PENDING: Int = 256
    }
}

/**
 * Deterministic, double-buffered, zero-allocation-when-idle FIFO queue for discrete frame events.
 *
 * Producers call [emit] when a discrete event occurs instead of mutating polling counters.
 * Consumers drain the queue once per frame boundary via [drain] or [FrameEventRouter.drain].
 * Re-entrant calls to [emit] inside a drain callback enqueue safely into the alternate buffer
 * for the next drain pass without modifying the active buffer mid-iteration.
 *
 * @param E Base type of events stored in this queue.
 * @property config Capacity and overflow policy for this queue.
 */
class FrameEventQueue<E : Any>(
    val config: EventQueueConfig = EventQueueConfig(),
) {
    private var incoming = ArrayList<E>()
    private var draining = ArrayList<E>()

    /** Number of events waiting for the next [drain] pass. */
    val pendingCount: Int get() = incoming.size

    /** True when no events are queued (zero-allocation fast-path guard). */
    val isEmpty: Boolean get() = incoming.isEmpty()

    /** Total events accepted since creation or last [resetStats]. */
    var totalEmitted: Long = 0L
        private set

    /** Total events delivered to [drain] callbacks since creation or last [resetStats]. */
    var totalDrained: Long = 0L
        private set

    /** Total events discarded due to [EventOverflowPolicy.DropOldest] or [EventOverflowPolicy.DropNewest]. */
    var droppedCount: Long = 0L
        private set

    /** Enqueues [event], applying [EventQueueConfig.overflow] if full; returns `true` when queued. */
    fun emit(event: E): Boolean {
        if (incoming.size >= config.maxPending) {
            when (config.overflow) {
                EventOverflowPolicy.DropOldest -> {
                    incoming.removeAt(0)
                    droppedCount++
                }
                EventOverflowPolicy.DropNewest -> {
                    droppedCount++
                    return false
                }
                EventOverflowPolicy.Reject -> {
                    error("FrameEventQueue capacity exceeded (${config.maxPending})")
                }
            }
        }
        incoming.add(event)
        totalEmitted++
        return true
    }

    /**
     * Swaps buffers and delivers every pending event to [action] in FIFO order.
     *
     * Idle calls return `0` immediately with zero allocations. Any events emitted during [action]
     * are buffered for the next [drain] pass.
     */
    inline fun drain(action: (E) -> Unit): Int {
        val batch = swapForDrain() ?: return 0
        var delivered = 0
        try {
            var index = 0
            while (index < batch.size) {
                action(batch[index])
                delivered++
                index++
            }
        } finally {
            batch.clear()
            recordDrained(delivered)
        }
        return delivered
    }

    /** Drops all queued events without delivering them. */
    fun clear() {
        incoming.clear()
    }

    /** Resets diagnostic counters without touching currently queued events. */
    fun resetStats() {
        totalEmitted = 0L
        totalDrained = 0L
        droppedCount = 0L
    }

    @PublishedApi
    internal fun swapForDrain(): ArrayList<E>? {
        if (incoming.isEmpty()) return null
        val batch = incoming
        incoming = draining
        draining = batch
        return batch
    }

    @PublishedApi
    internal fun recordDrained(count: Int) {
        totalDrained += count.toLong()
    }
}

/**
 * Typed multi-subscriber dispatcher draining a [FrameEventQueue] into feature handlers.
 *
 * Subscribers filter by concrete subtype via [on] or listen to all events via [onAny], receiving
 * a deterministic [AutoCloseable] handle for clean teardown. Idle drains allocate nothing.
 *
 * @param C Frame context type forwarded to every subscriber.
 * @param E Base event type routed by this dispatcher.
 */
class FrameEventRouter<C, E : Any> {
    private val listeners = ArrayList<(C, E) -> Unit>()

    /** Number of active subscriptions registered on this router. */
    val subscriberCount: Int get() = listeners.size

    /** Subscribes [handler] to every event drained from a queue; closing the handle unsubscribes it. */
    fun onAny(handler: (C, E) -> Unit): AutoCloseable {
        listeners.add(handler)
        return AutoCloseable { listeners.remove(handler) }
    }

    /** Subscribes [handler] to events matching reified subtype [T]. */
    inline fun <reified T : E> on(noinline handler: (C, T) -> Unit): AutoCloseable =
        onAny { context, event -> if (event is T) handler(context, event) }

    /**
     * Drains all pending events from [queue] and delivers each event to matching subscribers in
     * registration order. Returns the number of events drained (`0` with zero allocations when idle).
     */
    fun drain(context: C, queue: FrameEventQueue<E>): Int {
        if (queue.isEmpty) return 0
        return queue.drain { event -> dispatch(context, event) }
    }

    /** Removes all registered subscribers. */
    fun clear() {
        listeners.clear()
    }

    private fun dispatch(context: C, event: E) {
        var index = 0
        while (index < listeners.size) {
            listeners[index](context, event)
            index++
        }
    }
}
