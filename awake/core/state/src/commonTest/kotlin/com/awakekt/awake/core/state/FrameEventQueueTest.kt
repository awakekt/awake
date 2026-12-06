/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.state

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FrameEventQueueTest {
    private sealed interface FleetEvent {
        data class HullBreach(val deck: Int, val severity: Int) : FleetEvent
        data class DockRequest(val bayId: String) : FleetEvent
        data class CommsPing(val channel: String) : FleetEvent
    }

    @Test
    fun routesTypedEventsSupportsReentrantEmitAndUnsubscribesCleanly() {
        val queue = FrameEventQueue<FleetEvent>()
        val router = FrameEventRouter<Int, FleetEvent>()
        val hullLog = mutableListOf<String>()
        val bayLog = mutableListOf<String>()
        val pingLog = mutableListOf<String>()

        val hullSub = router.on<FleetEvent.HullBreach> { tick, alert ->
            hullLog += "t$tick:d${alert.deck}:s${alert.severity}"
            if (alert.severity >= 3) {
                queue.emit(FleetEvent.CommsPing("mayday-${alert.deck}"))
            }
        }
        val baySub = router.on<FleetEvent.DockRequest> { tick, req ->
            bayLog += "t$tick:${req.bayId}"
        }
        router.on<FleetEvent.CommsPing> { tick, ping ->
            pingLog += "t$tick:${ping.channel}"
        }

        assertEquals(0, router.drain(context = 1, queue = queue))
        assertEquals(0L, queue.totalDrained)

        assertTrue(queue.emit(FleetEvent.HullBreach(deck = 4, severity = 3)))
        assertTrue(queue.emit(FleetEvent.DockRequest(bayId = "alpha-2")))
        assertEquals(2, queue.pendingCount)

        assertEquals(2, router.drain(context = 10, queue = queue))
        assertEquals(listOf("t10:d4:s3"), hullLog)
        assertEquals(listOf("t10:alpha-2"), bayLog)
        assertTrue(pingLog.isEmpty())
        assertEquals(1, queue.pendingCount)

        assertEquals(1, router.drain(context = 11, queue = queue))
        assertEquals(listOf("t11:mayday-4"), pingLog)
        assertTrue(queue.isEmpty)
        assertEquals(3L, queue.totalEmitted)
        assertEquals(3L, queue.totalDrained)

        hullSub.close()
        baySub.close()
        assertEquals(1, router.subscriberCount)
        queue.emit(FleetEvent.HullBreach(deck = 1, severity = 1))
        assertEquals(1, router.drain(context = 12, queue = queue))
        assertEquals(1, hullLog.size)
    }

    @Test
    fun enforcesOverflowPoliciesDeterministically() {
        val dropOldest = FrameEventQueue<Int>(EventQueueConfig(maxPending = 2, overflow = EventOverflowPolicy.DropOldest))
        assertTrue(dropOldest.emit(1))
        assertTrue(dropOldest.emit(2))
        assertTrue(dropOldest.emit(3))
        assertEquals(1L, dropOldest.droppedCount)
        val oldest = mutableListOf<Int>()
        dropOldest.drain { oldest += it }
        assertEquals(listOf(2, 3), oldest)

        val dropNewest = FrameEventQueue<Int>(EventQueueConfig(maxPending = 2, overflow = EventOverflowPolicy.DropNewest))
        assertTrue(dropNewest.emit(1))
        assertTrue(dropNewest.emit(2))
        assertFalse(dropNewest.emit(3))
        assertEquals(1L, dropNewest.droppedCount)
        val newest = mutableListOf<Int>()
        dropNewest.drain { newest += it }
        assertEquals(listOf(1, 2), newest)

        val reject = FrameEventQueue<Int>(EventQueueConfig(maxPending = 1, overflow = EventOverflowPolicy.Reject))
        assertTrue(reject.emit(9))
        assertFailsWith<IllegalStateException> { reject.emit(10) }
    }
}
