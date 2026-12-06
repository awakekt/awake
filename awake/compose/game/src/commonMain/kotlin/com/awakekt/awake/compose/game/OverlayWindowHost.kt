/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.compose.game

import com.awakekt.awake.compose.foundation.clickable
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.BoxMeasurePolicy
import com.awakekt.awake.compose.foundation.layout.fillMaxSize
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.key
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.ModifierNodeElement
import com.awakekt.awake.compose.ui.input.pointer.PointerEvent
import com.awakekt.awake.compose.ui.input.pointer.PointerEventPass
import com.awakekt.awake.compose.ui.input.pointer.PointerEventType
import com.awakekt.awake.compose.ui.layout.Layer
import com.awakekt.awake.compose.ui.layout.LayerKind
import com.awakekt.awake.compose.ui.node.PointerInputNode

/**
 * Unstyled, reactive multi-window host rendering declared floating and modal windows in [stack]'s
 * back-to-front Z-order.
 *
 * - Each visible window is wrapped in `key(id)` so its remembered state survives reordering.
 * - Floating (`modal = false`) windows promote themselves on initial press without blocking child
 *   input. When [closeOnEscape] is `true` and no modal window is active, pressing `Escape` closes
 *   the front-most closable floating window whose `dismissOnEscape` is `true` and passes `Escape`
 *   through untouched once none remain.
 * - Modal (`modal = true`) windows render in a `LayerKind.Dialog` modal layer that traps focus,
 *   blocks pointer clicks behind them, reports `InputOwnership.isModalOpen`, renders the optional
 *   [modalScrim], and intercepts `Escape` before any floating window underneath.
 */
context(_: Composer)
fun OverlayWindowHost(
    stack: OverlayWindowStack,
    modifier: Modifier = Modifier,
    closeOnEscape: Boolean = true,
    modalScrim: (
        context(Composer)
        () -> Unit
    )? = null,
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
    val modalActive = hasVisibleModal(ordered, scope)

    Box(modifier.fillMaxSize()) {
        for (i in 0 until ordered.size) {
            val id = ordered[i]
            val entry = scope.entriesById[id] ?: continue
            if (!entry.modal) {
                key(id) {
                    Box(entry.modifier.bringToFrontOnPress(stack, id)) {
                        entry.content()
                    }
                }
            }
        }
    }

    if (closeOnEscape && !modalActive) {
        val escapeTarget = findFrontEscapeEntry(ordered, scope, stack)
        if (escapeTarget != null) {
            Layer(
                kind = LayerKind.Popup,
                modal = false,
                dismissOnOutsideClick = false,
                dismissOnEscape = true,
                onDismissRequest = { dismissWindow(stack, escapeTarget) },
                measurePolicy = BoxMeasurePolicy(),
            )
        }
    }

    for (i in 0 until ordered.size) {
        val id = ordered[i]
        val entry = scope.entriesById[id] ?: continue
        if (entry.modal) {
            RenderModalWindow(stack, entry, modalScrim)
        }
    }
}

context(_: Composer)
private fun RenderModalWindow(
    stack: OverlayWindowStack,
    entry: OverlayWindowScope.Entry,
    modalScrim: (
        context(Composer)
        () -> Unit
    )?,
) {
    val dismiss: () -> Unit = { dismissWindow(stack, entry) }
    key(entry.id) {
        Layer(
            kind = LayerKind.Dialog,
            modifier = Modifier.fillMaxSize(),
            modal = true,
            dismissOnOutsideClick = false,
            dismissOnEscape = entry.dismissOnEscape,
            onDismissRequest = dismiss,
            measurePolicy = BoxMeasurePolicy(),
        ) {
            if (entry.dismissOnOutsideClick || modalScrim != null) {
                val scrimMod = if (entry.dismissOnOutsideClick) {
                    Modifier.fillMaxSize().clickable(onClick = dismiss)
                } else {
                    Modifier.fillMaxSize()
                }
                Box(scrimMod) {
                    if (modalScrim != null) modalScrim()
                }
            }
            Box(entry.modifier.bringToFrontOnPress(stack, entry.id)) {
                entry.content()
            }
        }
    }
}

private fun hasVisibleModal(ordered: List<String>, scope: OverlayWindowScope): Boolean {
    for (i in 0 until ordered.size) {
        if (scope.entriesById[ordered[i]]?.modal == true) return true
    }
    return false
}

private fun findFrontEscapeEntry(
    ordered: List<String>,
    scope: OverlayWindowScope,
    stack: OverlayWindowStack,
): OverlayWindowScope.Entry? {
    for (i in ordered.size - 1 downTo 0) {
        val id = ordered[i]
        val entry = scope.entriesById[id] ?: continue
        if (!entry.modal && entry.dismissOnEscape && stack.isCloseFrontCandidate(id)) {
            return entry
        }
    }
    return null
}

private fun dismissWindow(stack: OverlayWindowStack, entry: OverlayWindowScope.Entry) {
    val onClose = entry.onClose
    if (onClose != null) {
        onClose()
    } else {
        stack.close(entry.id)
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
