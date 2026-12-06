/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.state

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Collects [flow] asynchronously on [scope] into a bounded thread-safe buffer and delivers queued
 * values to [onValue] synchronously on the frame thread during [ContextualEffectDrainer.sync].
 *
 * Keeps background network/disk/settings collectors off the frame context [C], allocates nothing
 * on idle frames, and automatically cancels collection and closes the buffer when either the
 * returned handle or [ContextualEffectDrainer.close] runs.
 */
fun <C, T : Any> ContextualEffectDrainer<C>.collect(
    scope: CoroutineScope,
    flow: Flow<T>,
    config: EventQueueConfig = EventQueueConfig(),
    onValue: (C, T) -> Unit,
): AutoCloseable {
    val overflow = when (config.overflow) {
        EventOverflowPolicy.DropOldest -> BufferOverflow.DROP_OLDEST
        EventOverflowPolicy.DropNewest -> BufferOverflow.DROP_LATEST
        EventOverflowPolicy.Reject -> BufferOverflow.SUSPEND
    }
    val channel = Channel<T>(capacity = config.maxPending, onBufferOverflow = overflow)
    val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        flow.collect { value ->
            val result = channel.trySend(value)
            if (config.overflow == EventOverflowPolicy.Reject && result.isFailure) {
                error("Flow buffer reached maxPending (${config.maxPending})")
            }
        }
    }
    val resource = AutoCloseable {
        job.cancel()
        channel.close()
    }
    val handle = onSync(closeable = resource) { context ->
        while (true) {
            val next = channel.tryReceive().getOrNull() ?: break
            onValue(context, next)
        }
    }
    return AutoCloseable {
        handle.close()
        resource.close()
    }
}
