/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MatchingDeclarationName")

package com.awakekt.awake.compose.game

import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.ModifierNodeElement
import com.awakekt.awake.compose.ui.input.pointer.PointerEvent
import com.awakekt.awake.compose.ui.input.pointer.PointerEventPass
import com.awakekt.awake.compose.ui.input.pointer.PointerEventType
import com.awakekt.awake.compose.ui.node.LayoutNode
import com.awakekt.awake.compose.ui.node.NodeAttachedModifierNode
import com.awakekt.awake.compose.ui.node.OnPlacedModifierNode
import com.awakekt.awake.compose.ui.node.PointerInputNode
import com.awakekt.awake.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Arbitrates touch dragging versus vertical scrolling for scrollable item grids.
 *
 * When passed to [Modifier.dragSource], a touch finger moving past the drag threshold before a
 * long press scrolls the list in whole [pitchPx] steps via [onSteps], while holding until long
 * press arms the item drag. Mouse input always starts dragging immediately past the threshold.
 *
 * @property pitchPx Height of one scroll step (for example one grid row), in pixels.
 * @property onSteps Callback receiving the signed row delta to scroll (positive moves down the list).
 */
class TouchDragScrollArbitrator(
    val pitchPx: Float,
    var onSteps: (Int) -> Unit = {},
) {
    init {
        require(pitchPx.isFinite() && pitchPx > 0f) { "pitchPx must be finite and positive: $pitchPx" }
    }

    private var lastY: Int = 0

    internal fun start(y: Int) {
        lastY = y
    }

    internal fun move(y: Int) {
        val steps = ((y - lastY) / pitchPx).toInt()
        if (steps != 0) {
            lastY += (steps * pitchPx).toInt()
            onSteps(-steps)
        }
    }
}

/**
 * Registers this node's placed bounds as drop zone [id] inside [state], removing it when detached.
 *
 * If [state] or [id] changes across recompositions (such as across a scene reload), the zone moves
 * immediately to the new state/identifier at its last placed bounds without waiting for another
 * layout shift.
 */
fun <T : Any> Modifier.dropTarget(state: DragDropState<T>, id: String): Modifier =
    this then DropTargetElement(state, id)

/**
 * Makes this node a drag source carrying [payload] into [state] while preserving taps and clicks.
 *
 * Coordinates reported to [state] are root viewport pixels. Dragging starts once the pointer moves
 * past the drag threshold (8 dp scaled by density), or after a long press on touch contacts when
 * [touchScroll] is provided. Releasing a drag consumes the release event during the initial pass
 * so an accompanying `Modifier.clickable` (in either order) does not fire a click.
 */
fun <T : Any> Modifier.dragSource(
    state: DragDropState<T>,
    payload: T,
    enabled: Boolean = true,
    touchScroll: TouchDragScrollArbitrator? = null,
    onDrop: ((DragDropEvent<T>) -> Unit)? = null,
): Modifier = if (!enabled) this else this then DragSourceElement(state, payload, touchScroll, onDrop)

/**
 * Scrolls [arbitrator] vertically when dragged by touch over an empty slot that has no drag payload
 * to arbitrate.
 */
fun Modifier.emptyTouchDragScroll(arbitrator: TouchDragScrollArbitrator): Modifier =
    this then EmptyTouchScrollElement(arbitrator)

private val DefaultDragSlop = 8.dp
private const val MOUSE_POINTER_ID = 0L

private class DropTargetElement<T : Any>(
    private val state: DragDropState<T>,
    private val id: String,
) : ModifierNodeElement<DropTargetNode<T>>() {
    override fun create(): DropTargetNode<T> = DropTargetNode(state, id)

    override fun update(node: DropTargetNode<T>) = node.moveTo(state, id)

    override fun toString(): String = "dropTarget($id)"
}

private class DropTargetNode<T : Any>(
    private var state: DragDropState<T>,
    private var id: String,
) : Modifier.Node(),
    OnPlacedModifierNode {
    private var laid: Boolean = false
    private var lastX: Int = 0
    private var lastY: Int = 0
    private var lastWidth: Int = 0
    private var lastHeight: Int = 0

    fun moveTo(nextState: DragDropState<T>, nextId: String) {
        if (nextState === state && nextId == id) return
        if (laid) state.removeZone(id)
        state = nextState
        id = nextId
        if (laid) state.placeZone(id, lastX, lastY, lastWidth, lastHeight)
    }

    override fun onPlaced(x: Int, y: Int, width: Int, height: Int) {
        if (sameBounds(x, y, width, height)) return
        laid = true
        lastX = x
        lastY = y
        lastWidth = width
        lastHeight = height
        state.placeZone(id, x, y, width, height)
    }

    private fun sameBounds(x: Int, y: Int, width: Int, height: Int): Boolean {
        val sameOrigin = lastX == x && lastY == y
        val sameSize = lastWidth == width && lastHeight == height
        return laid && sameOrigin && sameSize
    }

    override fun onDetach() {
        if (laid) state.removeZone(id)
        laid = false
    }

    override fun toString(): String = "dropTarget($id)"
}

private class DragSourceElement<T : Any>(
    private val state: DragDropState<T>,
    private val payload: T,
    private val touchScroll: TouchDragScrollArbitrator?,
    private val onDrop: ((DragDropEvent<T>) -> Unit)?,
) : ModifierNodeElement<DragSourceNode<T>>() {
    override fun create(): DragSourceNode<T> = DragSourceNode(state, payload, touchScroll, onDrop)

    override fun update(node: DragSourceNode<T>) {
        node.state = state
        node.payload = payload
        node.touchScroll = touchScroll
        node.onDrop = onDrop
    }

    override fun toString(): String = "dragSource()"
}

private enum class DragGesture { Waiting, Armed, Dragging, Scrolling }

private class DragSourceNode<T : Any>(
    var state: DragDropState<T>,
    var payload: T,
    var touchScroll: TouchDragScrollArbitrator?,
    var onDrop: ((DragDropEvent<T>) -> Unit)?,
) : Modifier.Node(),
    NodeAttachedModifierNode,
    OnPlacedModifierNode,
    PointerInputNode {
    private var owner: LayoutNode? = null
    private var nodeX: Int = 0
    private var nodeY: Int = 0
    private var pressX: Int = 0
    private var pressY: Int = 0
    private var arbitrated: Boolean = false
    private var gesture: DragGesture = DragGesture.Waiting

    override fun onAttachedTo(node: LayoutNode) {
        owner = node
    }

    override fun onPlaced(x: Int, y: Int, width: Int, height: Int) {
        nodeX = x
        nodeY = y
    }

    override fun onDetach() {
        if (gesture == DragGesture.Dragging) state.cancelDrag()
        gesture = DragGesture.Waiting
        owner = null
    }

    override fun onPointerEvent(event: PointerEvent, pass: PointerEventPass) {
        if (pass == PointerEventPass.Initial) {
            handleInitialPass(event)
        } else if (pass == PointerEventPass.Main) {
            handleMainPass(event)
        }
    }

    private fun handleInitialPass(event: PointerEvent) {
        if (event.type == PointerEventType.Release && event.isCaptureHolder) {
            if (gesture == DragGesture.Dragging || gesture == DragGesture.Scrolling) {
                finishGesture(event)
            }
        }
    }

    private fun handleMainPass(event: PointerEvent) {
        when (event.type) {
            PointerEventType.Press -> {
                pressX = event.x
                pressY = event.y
                arbitrated = event.pointerId != MOUSE_POINTER_ID && touchScroll != null
                gesture = DragGesture.Waiting
                event.consume()
            }
            PointerEventType.LongPress -> if (arbitrated && gesture == DragGesture.Waiting) {
                gesture = DragGesture.Armed
                event.consume()
            }
            PointerEventType.Move -> if (event.isCaptureHolder) handleMove(event)
            PointerEventType.Release -> if (event.isCaptureHolder) finishGesture(event)
            else -> Unit
        }
    }

    private fun handleMove(event: PointerEvent) {
        val slopPx = (DefaultDragSlop.value * (owner?.density ?: 1f)).roundToInt().coerceAtLeast(1)
        val crossed = abs(event.x - pressX) >= slopPx || abs(event.y - pressY) >= slopPx
        when (gesture) {
            DragGesture.Waiting -> if (crossed) beginAfterSlop(event)
            DragGesture.Armed, DragGesture.Dragging -> {
                gesture = DragGesture.Dragging
                state.updateDrag(payload, (nodeX + event.x).toFloat(), (nodeY + event.y).toFloat())
                event.consume()
            }
            DragGesture.Scrolling -> {
                touchScroll?.move(event.y)
                event.consume()
            }
        }
    }

    private fun beginAfterSlop(event: PointerEvent) {
        if (arbitrated) {
            gesture = DragGesture.Scrolling
            touchScroll?.start(pressY)
            touchScroll?.move(event.y)
        } else {
            gesture = DragGesture.Dragging
            state.updateDrag(payload, (nodeX + event.x).toFloat(), (nodeY + event.y).toFloat())
        }
        event.consume()
    }

    private fun finishGesture(event: PointerEvent) {
        val was = gesture
        gesture = DragGesture.Waiting
        when (was) {
            DragGesture.Dragging -> {
                val drop = state.finishDrag(payload, (nodeX + event.x).toFloat(), (nodeY + event.y).toFloat())
                onDrop?.invoke(drop)
                event.consume()
            }
            DragGesture.Scrolling -> event.consume()
            DragGesture.Waiting, DragGesture.Armed -> Unit
        }
    }

    override fun toString(): String = "dragSource($gesture)"
}

private class EmptyTouchScrollElement(
    private val arbitrator: TouchDragScrollArbitrator,
) : ModifierNodeElement<EmptyTouchScrollNode>() {
    override fun create(): EmptyTouchScrollNode = EmptyTouchScrollNode(arbitrator)

    override fun update(node: EmptyTouchScrollNode) {
        node.arbitrator = arbitrator
    }

    override fun toString(): String = "emptyTouchDragScroll()"
}

private class EmptyTouchScrollNode(
    var arbitrator: TouchDragScrollArbitrator,
) : Modifier.Node(),
    NodeAttachedModifierNode,
    PointerInputNode {
    private var owner: LayoutNode? = null
    private var originY: Int = 0
    private var scrolling: Boolean = false

    override fun onAttachedTo(node: LayoutNode) {
        owner = node
    }

    override fun onDetach() {
        owner = null
        scrolling = false
    }

    override fun onPointerEvent(event: PointerEvent, pass: PointerEventPass) {
        if (pass != PointerEventPass.Main) return
        when (event.type) {
            PointerEventType.Press -> {
                originY = event.y
                scrolling = false
                event.consume()
            }
            PointerEventType.Move -> if (event.isCaptureHolder) handleScrollMove(event)
            PointerEventType.Release -> if (event.isCaptureHolder) {
                if (scrolling) event.consume()
                scrolling = false
            }
            else -> Unit
        }
    }

    private fun handleScrollMove(event: PointerEvent) {
        val slopPx = (DefaultDragSlop.value * (owner?.density ?: 1f)).roundToInt().coerceAtLeast(1)
        if (!scrolling && abs(event.y - originY) >= slopPx) {
            scrolling = true
            arbitrator.start(originY)
            arbitrator.move(event.y)
            event.consume()
        } else if (scrolling) {
            arbitrator.move(event.y)
            event.consume()
        }
    }
}
