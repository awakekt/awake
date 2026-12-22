/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.game

import com.awakekt.awake.compose.foundation.clickable
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.foundation.layout.Spacer
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.mutableStateOf
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.platform.ComposeHost
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.compose.ui.platform.PointerFrame
import com.awakekt.awake.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DragDropTest {

    @Test
    fun mouseDragDeliversToSmallestDropZoneAcrossDensities() {
        for (density in listOf(1f, 2f)) {
            val drag = DragDropState<String>()
            var dropped: DragDropEvent<String>? = null
            val host = ComposeHost(density = density)
            val widthPx = (240 * density).roundToInt()
            val heightPx = (120 * density).roundToInt()
            val content: context(Composer)
            () -> Unit = {
                Row(Modifier.size(240.dp, 120.dp)) {
                    Spacer(
                        Modifier.size(60.dp, 60.dp)
                            .dragSource(drag, payload = "potion") { dropped = it },
                    )
                    Box(Modifier.size(140.dp, 100.dp).dropTarget(drag, "bag")) {
                        Spacer(Modifier.size(50.dp, 50.dp).dropTarget(drag, "bag.slot.0"))
                    }
                }
            }
            host.frame(FrameInput(widthPx, heightPx), content)

            val startX = (20 * density).roundToInt()
            val startY = (20 * density).roundToInt()
            val overSlotX = (80 * density).roundToInt()
            val overSlotY = (25 * density).roundToInt()

            host.frame(FrameInput(widthPx, heightPx, pointerX = startX, pointerY = startY, pointerDown = true), content)
            assertNull(drag.active, "press alone must not start drag before slop")

            host.frame(FrameInput(widthPx, heightPx, pointerX = overSlotX, pointerY = overSlotY, pointerDown = true), content)
            val active = assertNotNull(drag.active, "moving past slop must activate drag at density $density")
            assertEquals("potion", active.payload)

            host.frame(FrameInput(widthPx, heightPx, pointerX = overSlotX, pointerY = overSlotY, pointerDown = false), content)
            assertNull(drag.active)
            val event = assertNotNull(dropped)
            assertEquals("bag.slot.0", event.targetId, "smallest inner slot zone must beat enclosing bag zone")
            val drained = drag.drainForOwner("bag")
            assertEquals(listOf(event), drained)
            assertFalse(drag.hasPendingDrops)
        }
    }

    @Test
    fun dragSuppressesClickWhileTapStillClicksInBothModifierOrders() {
        for (clickableFirst in listOf(true, false)) {
            val drag = DragDropState<String>()
            var clicks = 0
            val host = ComposeHost()
            val content: context(Composer)
            () -> Unit = {
                val base = Modifier.size(60.dp, 60.dp)
                val combined = if (clickableFirst) {
                    base.clickable { clicks++ }.dragSource(drag, payload = "sword")
                } else {
                    base.dragSource(drag, payload = "sword").clickable { clicks++ }
                }
                Spacer(combined)
            }
            host.frame(FrameInput(200, 100), content)

            // Short tap inside slop fires click and does not enqueue a drop.
            host.frame(FrameInput(200, 100, pointerX = 20, pointerY = 20, pointerDown = true), content)
            host.frame(FrameInput(200, 100, pointerX = 22, pointerY = 21, pointerDown = false), content)
            assertEquals(1, clicks, "tap should click when clickableFirst=$clickableFirst")
            assertFalse(drag.hasPendingDrops)

            // Drag past slop enqueues drop and suppresses click on release.
            host.frame(FrameInput(200, 100, pointerX = 20, pointerY = 20, pointerDown = true), content)
            host.frame(FrameInput(200, 100, pointerX = 45, pointerY = 20, pointerDown = true), content)
            host.frame(FrameInput(200, 100, pointerX = 45, pointerY = 20, pointerDown = false), content)
            assertEquals(1, clicks, "drag release must not trigger click when clickableFirst=$clickableFirst")
            assertTrue(drag.hasPendingDrops)
        }
    }

    @Test
    fun releaseUnclaimedAndEndFrameExpireUnhandledDrops() {
        val drag = DragDropState<String>()
        drag.placeZone("panel", 0, 0, 100, 100)
        val drop = drag.finishDrag("ring", 20f, 20f)
        assertEquals("panel", drop.targetId)

        val drained = drag.drainForOwner("panel")
        assertEquals(1, drained.size)
        // Panel declines the drop and releases it for off-zone consumers.
        drag.releaseUnclaimed(drained.single())

        var acceptedPayload: String? = null
        assertTrue(drag.consumeUnclaimed { acceptedPayload = it.payload; true })
        assertEquals("ring", acceptedPayload)
        assertFalse(drag.hasPendingDrops)

        // Unclaimed drop survives one endFrame call and expires on the second.
        drag.finishDrag("stale", 500f, 500f)
        drag.endFrame()
        assertTrue(drag.hasPendingDrops)
        drag.endFrame()
        assertFalse(drag.hasPendingDrops)
    }

    @Test
    fun dropTargetMovesZoneImmediatelyWhenStateReplacesWithoutLayoutShift() {
        val first = DragDropState<String>()
        val second = DragDropState<String>()
        val activeState = mutableStateOf(first)
        val host = ComposeHost()
        val content: context(Composer)
        () -> Unit = {
            Spacer(Modifier.size(80.dp, 80.dp).dropTarget(activeState.value, "slot.1"))
        }
        host.frame(FrameInput(100, 100), content)
        assertEquals("slot.1", first.targetAt(10f, 10f))
        assertNull(second.targetAt(10f, 10f))

        activeState.value = second
        host.frame(FrameInput(100, 100), content)
        assertNull(first.targetAt(10f, 10f), "old state must release zone when reassigned")
        assertEquals("slot.1", second.targetAt(10f, 10f), "new state must immediately know last bounds")
    }

    @Test
    fun touchArbitratorScrollsBeforeLongPressAndEmptySlotScrollsDirectly() {
        val drag = DragDropState<String>()
        var scrolledSteps = 0
        val arbitrator = TouchDragScrollArbitrator(pitchPx = 20f) { scrolledSteps += it }
        val host = ComposeHost()
        val content: context(Composer)
        () -> Unit = {
            Row(Modifier.size(160.dp, 120.dp)) {
                Spacer(Modifier.size(80.dp, 120.dp).dragSource(drag, "item", touchScroll = arbitrator))
                Spacer(Modifier.size(80.dp, 120.dp).emptyTouchDragScroll(arbitrator))
            }
        }
        host.frame(FrameInput(200, 200), content)

        // Touch swipe upward on draggable slot scrolls instead of dragging.
        listOf(
            PointerFrame(pointerId = 1L, x = 20, y = 80, down = true),
            PointerFrame(pointerId = 1L, x = 20, y = 40, down = true),
            PointerFrame(pointerId = 1L, x = 20, y = 40, down = false),
        ).forEach { host.frame(FrameInput(200, 200, pointers = listOf(it)), content) }
        assertNull(drag.active)
        assertFalse(drag.hasPendingDrops)
        assertEquals(2, scrolledSteps, "40px upward drag at 20px pitch scrolls +2 rows")

        // Touch swipe downward on empty slot scrolls back.
        listOf(
            PointerFrame(pointerId = 2L, x = 110, y = 40, down = true),
            PointerFrame(pointerId = 2L, x = 110, y = 80, down = true),
            PointerFrame(pointerId = 2L, x = 110, y = 80, down = false),
        ).forEach { host.frame(FrameInput(200, 200, pointers = listOf(it)), content) }
        assertEquals(0, scrolledSteps)
    }
}
