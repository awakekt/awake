/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.state

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContextualDrainerCollectTest {
    private data class SimFrame(
        var open: Boolean = false,
        var revision: Int = 0,
        var gold: Int = 100,
    )

    @Test
    fun bindProjectedWithFingerprintSkipsHiddenAndUnchangedAndResetsOnReopen() {
        val drainer = ContextualEffectDrainer<SimFrame>()
        val store = projectedStore<Int, Unit>()
        val frame = SimFrame()
        var fingerprintCalls = 0
        var projectCalls = 0

        drainer.bindProjected(
            store = store,
            closeWithDrainer = true,
            isVisible = { it.open },
            fingerprint = {
                fingerprintCalls++
                add(it.revision).add(it.gold)
            },
            project = {
                projectCalls++
                it.gold
            },
        )

        // Hidden frames skip both fingerprint and projection.
        drainer.sync(frame)
        drainer.sync(frame)
        assertEquals(0, fingerprintCalls)
        assertEquals(0, projectCalls)
        assertFalse(store.value.isShown)

        // Opening projects immediately.
        frame.open = true
        drainer.sync(frame)
        assertEquals(1, fingerprintCalls)
        assertEquals(1, projectCalls)
        assertEquals(100, store.value.snapshot)

        // Unchanged open frame evaluates fingerprint once and skips projection.
        drainer.sync(frame)
        assertEquals(2, fingerprintCalls)
        assertEquals(1, projectCalls)

        // Changing fingerprinted data re-projects.
        frame.gold = 250
        drainer.sync(frame)
        assertEquals(3, fingerprintCalls)
        assertEquals(2, projectCalls)
        assertEquals(250, store.value.snapshot)

        // Closing drops snapshot and resets gate so reopening with same data projects cleanly.
        frame.open = false
        drainer.sync(frame)
        assertNull(store.value.snapshot)
        assertEquals(3, fingerprintCalls)

        frame.open = true
        drainer.sync(frame)
        assertEquals(4, fingerprintCalls)
        assertEquals(3, projectCalls)
        assertEquals(250, store.value.snapshot)

        drainer.close()
    }

    @Test
    fun collectBuffersFlowEmissionsForFrameThreadAndCancelsOnClose() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val flow = MutableSharedFlow<String>(extraBufferCapacity = 16)
        val drainer = ContextualEffectDrainer<String>()
        val received = mutableListOf<String>()

        val handle = drainer.collect(scope = scope, flow = flow) { ctx, value ->
            received += "$ctx:$value"
        }

        // Emissions before sync are buffered and never invoke onValue off-frame.
        assertTrue(flow.tryEmit("packet-1"))
        assertTrue(flow.tryEmit("packet-2"))
        assertTrue(received.isEmpty())

        drainer.sync("frame-1")
        assertEquals(listOf("frame-1:packet-1", "frame-1:packet-2"), received)

        // Idle frame delivers nothing.
        drainer.sync("frame-2")
        assertEquals(2, received.size)

        // Closing the handle unsubscribes and cancels collection.
        handle.close()
        assertEquals(0, flow.subscriptionCount.value)
        assertTrue(flow.tryEmit("packet-3"))
        drainer.sync("frame-3")
        assertEquals(2, received.size)

        drainer.close()
        scope.cancel()
    }

    @Test
    fun collectRespectsOverflowPoliciesAndDrainerTeardown() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val oldestFlow = MutableSharedFlow<Int>(extraBufferCapacity = 16)
        val newestFlow = MutableSharedFlow<Int>(extraBufferCapacity = 16)
        val drainer = ContextualEffectDrainer<Unit>()
        val oldestSeen = mutableListOf<Int>()
        val newestSeen = mutableListOf<Int>()

        drainer.collect(
            scope = scope,
            flow = oldestFlow,
            config = EventQueueConfig(maxPending = 2, overflow = EventOverflowPolicy.DropOldest),
        ) { _, value -> oldestSeen += value }

        drainer.collect(
            scope = scope,
            flow = newestFlow,
            config = EventQueueConfig(maxPending = 2, overflow = EventOverflowPolicy.DropNewest),
        ) { _, value -> newestSeen += value }

        for (v in 1..4) {
            oldestFlow.tryEmit(v)
            newestFlow.tryEmit(v)
        }
        drainer.sync(Unit)
        assertEquals(listOf(3, 4), oldestSeen)
        assertEquals(listOf(1, 2), newestSeen)

        // Closing the drainer cancels all collected flows automatically.
        drainer.close()
        assertEquals(0, oldestFlow.subscriptionCount.value)
        assertEquals(0, newestFlow.subscriptionCount.value)
        scope.cancel()
    }
}
