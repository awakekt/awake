/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.host

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.channels.Channel
import kotlin.coroutines.CoroutineContext

/**
 * A [CoroutineDispatcher] whose queued work executes only when the frame loop calls [runQueued] on
 * the frame thread.
 *
 * Work dispatched from any thread or coroutine waits until the next [runQueued] call. Draining the
 * queue at a deterministic point in each frame — such as before UI composition or ECS updates —
 * prevents asynchronous decodes and background callbacks from mutating frame-read state mid-frame.
 */
class FrameQueue : CoroutineDispatcher() {
    private val queued = Channel<Runnable>(Channel.UNLIMITED)

    /** Current frame's work snapshot, reused across frames to avoid per-frame allocations. */
    private val now = ArrayList<Runnable>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        queued.trySend(block)
    }

    /**
     * Runs all work dispatched before this call, in FIFO order.
     *
     * Work dispatched while [runQueued] is executing stays queued for the next call, preventing
     * unbounded same-frame cascades.
     *
     * @return Number of queued tasks executed during this call.
     */
    fun runQueued(): Int {
        while (true) {
            val next = queued.tryReceive().getOrNull() ?: break
            now += next
        }
        val count = now.size
        if (count == 0) return 0
        try {
            for (i in 0 until count) {
                now[i].run()
            }
        } finally {
            now.clear()
        }
        return count
    }

    /**
     * Discards all currently queued tasks without executing them.
     *
     * @return Number of discarded tasks.
     */
    fun clear(): Int {
        var dropped = 0
        while (queued.tryReceive().getOrNull() != null) {
            dropped++
        }
        return dropped
    }
}
