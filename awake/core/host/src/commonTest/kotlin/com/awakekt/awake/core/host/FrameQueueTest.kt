/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.host

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FrameQueueTest {
    @Test
    fun runQueuedExecutesDispatchedWorkInFifoOrder() {
        val queue = FrameQueue()
        val log = mutableListOf<Int>()

        queue.dispatch(EmptyCoroutineContext, Runnable { log += 1 })
        queue.dispatch(EmptyCoroutineContext, Runnable { log += 2 })
        queue.dispatch(EmptyCoroutineContext, Runnable { log += 3 })

        assertEquals(emptyList(), log)
        assertEquals(3, queue.runQueued())
        assertEquals(listOf(1, 2, 3), log)
        assertEquals(0, queue.runQueued())
    }

    @Test
    fun reentrantDispatchesWaitForNextFrame() {
        val queue = FrameQueue()
        val log = mutableListOf<String>()

        queue.dispatch(
            EmptyCoroutineContext,
            Runnable {
                log += "frame1"
                queue.dispatch(EmptyCoroutineContext, Runnable { log += "frame2" })
            },
        )

        assertEquals(1, queue.runQueued())
        assertEquals(listOf("frame1"), log)

        assertEquals(1, queue.runQueued())
        assertEquals(listOf("frame1", "frame2"), log)
    }

    @Test
    fun exceptionInQueuedTaskClearsSnapshotForNextFrame() {
        val queue = FrameQueue()
        val log = mutableListOf<String>()

        queue.dispatch(EmptyCoroutineContext, Runnable { log += "before" })
        queue.dispatch(EmptyCoroutineContext, Runnable { error("boom") })
        queue.dispatch(EmptyCoroutineContext, Runnable { log += "skipped" })

        assertFailsWith<IllegalStateException> {
            queue.runQueued()
        }
        assertEquals(listOf("before"), log)

        queue.dispatch(EmptyCoroutineContext, Runnable { log += "after" })
        assertEquals(1, queue.runQueued())
        assertEquals(listOf("before", "after"), log)
    }

    @Test
    fun clearDropsPendingTasksWithoutRunningThem() {
        val queue = FrameQueue()
        var ran = 0

        queue.dispatch(EmptyCoroutineContext, Runnable { ran++ })
        queue.dispatch(EmptyCoroutineContext, Runnable { ran++ })

        assertEquals(2, queue.clear())
        assertEquals(0, queue.runQueued())
        assertEquals(0, ran)
    }

    @Test
    fun coroutinesResumeAcrossFramesWhenRunQueuedIsCalled() {
        val queue = FrameQueue()
        val scope = CoroutineScope(Job() + queue)
        val steps = mutableListOf<String>()

        scope.launch {
            steps += "step1"
            yield()
            steps += "step2"
        }

        assertEquals(emptyList(), steps)
        assertEquals(1, queue.runQueued())
        assertEquals(listOf("step1"), steps)

        assertEquals(1, queue.runQueued())
        assertEquals(listOf("step1", "step2"), steps)
    }
}
