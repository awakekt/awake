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
import com.awakekt.awake.compose.ui.input.pointer.PointerEvent
import com.awakekt.awake.compose.ui.input.pointer.PointerEventType
import com.awakekt.awake.compose.ui.input.pointer.PointerInputDispatcher
import com.awakekt.awake.compose.ui.layout.MeasurePolicy
import com.awakekt.awake.compose.ui.layout.composeInto
import com.awakekt.awake.compose.ui.layout.layoutTree
import com.awakekt.awake.compose.ui.node.LayoutNode
import com.awakekt.awake.compose.ui.unit.Constraints
import com.awakekt.awake.compose.ui.unit.dp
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
}
