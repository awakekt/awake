/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.compose.game

import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.fillMaxSize
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.key
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.ModifierNodeElement
import com.awakekt.awake.compose.ui.input.pointer.PointerEvent
import com.awakekt.awake.compose.ui.input.pointer.PointerEventPass
import com.awakekt.awake.compose.ui.input.pointer.PointerEventType
import com.awakekt.awake.compose.ui.node.PointerInputNode

/**
 * Unstyled, reactive multi-window host rendering declared windows in [stack]'s back-to-front
 * Z-order.
 *
 * Each visible window is wrapped in `key(id)` so its remembered state survives reordering, and
 * observes initial pointer presses to bring itself to the front without blocking child input.
 */
context(_: Composer)
fun OverlayWindowHost(
    stack: OverlayWindowStack,
    modifier: Modifier = Modifier,
    content: OverlayWindowScope.() -> Unit,
) {
    val scope = remember { OverlayWindowScope() }
    scope.reset()
    scope.content()
    for (i in 0 until scope.entries.size) {
        val entry = scope.entries[i]
        stack.syncDeclarativeWindow(entry.id, entry.visible, entry.onClose)
    }
    val ordered = stack.visibleOrder
    Box(modifier.fillMaxSize()) {
        for (i in 0 until ordered.size) {
            val id = ordered[i]
            val entry = scope.entriesById[id] ?: continue
            key(id) {
                Box(entry.modifier.bringToFrontOnPress(stack, id)) {
                    entry.content()
                }
            }
        }
    }
}

/**
 * Promotes [windowId] to the front of [stack] on [PointerEventPass.Initial] press without
 * consuming the event, so child interactive controls receive clicks normally.
 */
fun Modifier.bringToFrontOnPress(
    stack: OverlayWindowStack,
    windowId: String,
): Modifier = this then BringToFrontElement(stack, windowId)

private class BringToFrontElement(
    private val stack: OverlayWindowStack,
    private val windowId: String,
) : ModifierNodeElement<BringToFrontNode>() {
    override fun create(): BringToFrontNode = BringToFrontNode(stack, windowId)

    override fun update(node: BringToFrontNode) {
        node.stack = stack
        node.windowId = windowId
    }

    override fun toString(): String = "bringToFrontOnPress($windowId)"
}

private class BringToFrontNode(
    var stack: OverlayWindowStack,
    var windowId: String,
) : Modifier.Node(),
    PointerInputNode {
    override fun onPointerEvent(event: PointerEvent, pass: PointerEventPass) {
        if (pass == PointerEventPass.Initial && event.type == PointerEventType.Press) {
            stack.bringToFront(windowId)
        }
    }
}
