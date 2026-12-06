/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.game

import com.awakekt.awake.compose.foundation.clickable
import com.awakekt.awake.compose.foundation.layout.Spacer
import com.awakekt.awake.compose.foundation.layout.offset
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.mutableStateOf
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.input.key.KeyEvent
import com.awakekt.awake.compose.ui.input.key.KeyEventType
import com.awakekt.awake.compose.ui.input.pointer.PointerEvent
import com.awakekt.awake.compose.ui.input.pointer.PointerEventType
import com.awakekt.awake.compose.ui.input.pointer.PointerInputDispatcher
import com.awakekt.awake.compose.ui.layout.MeasurePolicy
import com.awakekt.awake.compose.ui.layout.composeInto
import com.awakekt.awake.compose.ui.layout.layoutTree
import com.awakekt.awake.compose.ui.node.LayoutNode
import com.awakekt.awake.compose.ui.platform.ComposeHost
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.compose.ui.unit.Constraints
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.input.Key
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OverlayWindowHostTest {
    @Test
    fun stackManagesZOrderDockingAndFrontDismissal() {
        val stack = OverlayWindowStack()
        val closed = mutableListOf<String>()
        stack.setCloseHandler("inventory") {
            closed += "inventory"
            stack.close("inventory")
        }
        stack.setCloseHandler("merchant") {
            closed += "merchant"
            stack.close("merchant")
        }

        stack.open("inventory")
        stack.open("merchant")
        assertEquals(listOf("inventory", "merchant"), stack.visibleOrder)
        assertEquals("merchant", stack.frontWindowId)

        // Docking keeps the child strictly above its host when the host moves to front.
        stack.dock(childId = "inventory", hostId = "merchant")
        assertEquals(listOf("merchant", "inventory"), stack.visibleOrder)
        assertEquals("inventory", stack.frontWindowId)

        // Escape dismissal skips the docked child and targets the host screen instead.
        assertTrue(stack.closeFront())
        assertEquals(listOf("merchant"), closed)
        assertEquals(listOf("inventory"), stack.visibleOrder)

        // With the host closed, Escape now closes the remaining standalone window.
        assertTrue(stack.closeFront())
        assertEquals(listOf("merchant", "inventory"), closed)
        assertNull(stack.frontWindowId)
        assertFalse(stack.closeFront())
    }

    @Test
    fun hostRendersInZOrderPreservesStateOnReorderAndBringsToFrontWithoutSwallowingClicks() {
        val stack = OverlayWindowStack()
        val dispatcher = PointerInputDispatcher()
        val root = LayoutNode(
            MeasurePolicy { measurables, constraints ->
                val placed = measurables.map { it.measure(constraints) }
                layout(constraints.maxWidth, constraints.maxHeight) { placed.forEach { it.placeAt(0, 0) } }
            },
        )

        var firstOpen = true
        var secondOpen = true
        var firstClicks = 0
        var firstClosed = 0
        var rememberedToken = -1
        var nextToken = 1

        val content: context(Composer)
        () -> Unit = {
            OverlayWindowHost(stack) {
                window(id = "alpha", visible = firstOpen, onClose = { firstClosed++; firstOpen = false }) {
                    val token = remember { mutableStateOf(nextToken++) }
                    rememberedToken = token.value
                    Spacer(Modifier.size(80.dp).clickable { firstClicks++ })
                }
                window(
                    id = "beta",
                    visible = secondOpen,
                    modifier = Modifier.offset(120.dp, 0.dp),
                    onClose = { secondOpen = false },
                ) {
                    Spacer(Modifier.size(80.dp))
                }
            }
        }

        fun frame() {
            composeInto(root, content)
            root.layoutTree(Constraints.of(0, 400, 0, 300))
        }

        frame()
        assertEquals(listOf("alpha", "beta"), stack.visibleOrder)
        assertEquals(1, rememberedToken)

        // Pressing inside back window "alpha" promotes it to front AND still fires its child clickable.
        dispatcher.dispatch(root, PointerEvent(PointerEventType.Press, pointerId = 1), 20, 20)
        dispatcher.dispatch(root, PointerEvent(PointerEventType.Release, pointerId = 1), 20, 20)
        assertEquals("alpha", stack.frontWindowId)
        assertEquals(1, firstClicks)

        // Recomposing after Z-order reorder preserves alpha's remembered state via key(id).
        frame()
        assertEquals(listOf("beta", "alpha"), stack.visibleOrder)
        assertEquals(1, rememberedToken)

        // closeFront invokes alpha's declarative onClose callback.
        assertTrue(stack.closeFront())
        assertEquals(1, firstClosed)
        frame()
        assertEquals(listOf("beta"), stack.visibleOrder)
    }

    @Test
    fun escapeClosesFrontDismissableFloatingWindowAndRespectsOptOut() {
        val stack = OverlayWindowStack()
        val host = ComposeHost()
        var alphaOpen = true
        var pinnedOpen = true

        val content: context(Composer)
        () -> Unit = {
            OverlayWindowHost(stack, closeOnEscape = true) {
                window(id = "alpha", visible = alphaOpen, onClose = { alphaOpen = false }) {
                    Spacer(Modifier.size(80.dp))
                }
                window(
                    id = "pinned",
                    visible = pinnedOpen,
                    dismissOnEscape = false,
                    onClose = { pinnedOpen = false },
                ) {
                    Spacer(Modifier.size(80.dp))
                }
            }
        }

        host.frame(FrameInput(400, 300), content)
        assertEquals(listOf("alpha", "pinned"), stack.visibleOrder)

        // Escape skips "pinned" (dismissOnEscape = false) and closes "alpha" instead.
        val firstEsc = KeyEvent(Key.Escape, KeyEventType.Down)
        host.frame(FrameInput(400, 300, keyEvents = listOf(firstEsc)), content)
        assertTrue(firstEsc.isConsumed)
        assertFalse(alphaOpen)
        assertTrue(pinnedOpen)

        // Once no dismissable windows remain, Escape passes through unconsumed.
        host.frame(FrameInput(400, 300), content)
        val secondEsc = KeyEvent(Key.Escape, KeyEventType.Down)
        host.frame(FrameInput(400, 300, keyEvents = listOf(secondEsc)), content)
        assertFalse(secondEsc.isConsumed)
        assertTrue(pinnedOpen)
    }

    @Test
    fun modalWindowBlocksBehindClicksReportsModalOwnershipAndTakesEscapePriority() {
        val stack = OverlayWindowStack()
        val host = ComposeHost()
        var floatingOpen = true
        var modalOpen = true
        var floatingClicks = 0
        var modalClicks = 0

        val content: context(Composer)
        () -> Unit = {
            OverlayWindowHost(stack, closeOnEscape = true) {
                window(id = "floating", visible = floatingOpen, onClose = { floatingOpen = false }) {
                    Spacer(Modifier.size(100.dp).clickable { floatingClicks++ })
                }
                window(
                    id = "confirm",
                    visible = modalOpen,
                    modifier = Modifier.offset(150.dp, 0.dp),
                    modal = true,
                    dismissOnOutsideClick = false,
                    onClose = { modalOpen = false },
                ) {
                    Spacer(Modifier.size(80.dp).clickable { modalClicks++ })
                }
            }
        }

        val initial = host.frame(FrameInput(400, 300), content)
        assertTrue(initial.ownership.isModalOpen)

        // Clicking inside floating window's bounds is blocked while modal is active.
        host.frame(FrameInput(400, 300, pointerX = 20, pointerY = 20, pointerDown = true), content)
        host.frame(FrameInput(400, 300, pointerX = 20, pointerY = 20, pointerDown = false), content)
        assertEquals(0, floatingClicks)

        // Clicking inside the modal itself still works.
        host.frame(FrameInput(400, 300, pointerX = 170, pointerY = 20, pointerDown = true), content)
        host.frame(FrameInput(400, 300, pointerX = 170, pointerY = 20, pointerDown = false), content)
        assertEquals(1, modalClicks)

        // Escape closes the modal first, leaving the floating window open.
        host.frame(FrameInput(400, 300, keyEvents = listOf(KeyEvent(Key.Escape, KeyEventType.Down))), content)
        assertFalse(modalOpen)
        assertTrue(floatingOpen)

        val afterModal = host.frame(FrameInput(400, 300), content)
        assertFalse(afterModal.ownership.isModalOpen)
    }

    @Test
    fun modalWithDismissOnOutsideClickClosesOnBackdropPressWithScrim() {
        val stack = OverlayWindowStack()
        val host = ComposeHost()
        var modalOpen = true

        val content: context(Composer)
        () -> Unit = {
            OverlayWindowHost(
                stack = stack,
                modalScrim = { Spacer(Modifier.size(400.dp, 300.dp)) },
            ) {
                window(
                    id = "dialog",
                    visible = modalOpen,
                    modifier = Modifier.offset(100.dp, 100.dp),
                    modal = true,
                    dismissOnOutsideClick = true,
                    onClose = { modalOpen = false },
                ) {
                    Spacer(Modifier.size(80.dp))
                }
            }
        }

        host.frame(FrameInput(400, 300), content)
        assertTrue(modalOpen)

        // Click outside the dialog bounds on the scrim dismisses the modal.
        host.frame(FrameInput(400, 300, pointerX = 10, pointerY = 10, pointerDown = true), content)
        host.frame(FrameInput(400, 300, pointerX = 10, pointerY = 10, pointerDown = false), content)
        assertFalse(modalOpen)
    }
}
