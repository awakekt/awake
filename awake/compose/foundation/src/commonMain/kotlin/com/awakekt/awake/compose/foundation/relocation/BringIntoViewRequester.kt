/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.foundation.relocation

import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.ModifierNodeElement
import com.awakekt.awake.compose.ui.node.LayoutNode
import com.awakekt.awake.compose.ui.node.NodeAttachedModifierNode
import com.awakekt.awake.compose.ui.node.OnPlacedModifierNode
import com.awakekt.awake.compose.ui.relocation.bringIntoView
import com.awakekt.awake.core.math2d.Rectangle
import kotlin.math.roundToInt

/**
 * Brings the bounds of a node decorated with [bringIntoViewRequester] into view by scrolling any
 * enclosing scroll containers.
 *
 * Create and retain an instance with `remember { BringIntoViewRequester() }`, attach it with
 * [Modifier.bringIntoViewRequester], and call [bringIntoView] when the element should become
 * visible (for example when focusing a field, validating an off-screen input, or jumping to a
 * section of a form).
 */
interface BringIntoViewRequester {
    /**
     * Scrolls enclosing scroll containers so [rect] (in the attached node's local pixel
     * coordinates, or the entire node when `null`) is visible.
     *
     * When the node has already been placed, enclosing scroll states update synchronously. When
     * called before the node's first placement, the request is queued and fulfilled as soon as
     * layout places the node, within the same frame.
     */
    fun bringIntoView(rect: Rectangle? = null)
}

/** Creates a [BringIntoViewRequester] for use with [Modifier.bringIntoViewRequester]. */
fun BringIntoViewRequester(): BringIntoViewRequester = BringIntoViewRequesterImpl()

/**
 * Attaches [bringIntoViewRequester] to this node so calls to
 * [BringIntoViewRequester.bringIntoView] scroll enclosing scroll containers to keep this node (or
 * a sub-rectangle within it) visible.
 */
fun Modifier.bringIntoViewRequester(bringIntoViewRequester: BringIntoViewRequester): Modifier =
    this then BringIntoViewRequesterElement(bringIntoViewRequester)

private class BringIntoViewRequesterImpl : BringIntoViewRequester {
    private val nodes = ArrayList<BringIntoViewRequesterNode>(1)
    private var hasQueuedBeforeAttach: Boolean = false
    private var queuedRectBeforeAttach: Rectangle? = null

    fun attach(node: BringIntoViewRequesterNode) {
        if (node !in nodes) nodes += node
        if (hasQueuedBeforeAttach) {
            node.request(queuedRectBeforeAttach)
            hasQueuedBeforeAttach = false
            queuedRectBeforeAttach = null
        }
    }

    fun detach(node: BringIntoViewRequesterNode) {
        nodes.remove(node)
    }

    override fun bringIntoView(rect: Rectangle?) {
        if (nodes.isEmpty()) {
            hasQueuedBeforeAttach = true
            queuedRectBeforeAttach = rect
            return
        }
        for (i in 0 until nodes.size) {
            nodes[i].request(rect)
        }
    }
}

private class BringIntoViewRequesterElement(
    private val requester: BringIntoViewRequester,
) : ModifierNodeElement<BringIntoViewRequesterNode>() {
    override fun create(): BringIntoViewRequesterNode = BringIntoViewRequesterNode()

    override fun update(node: BringIntoViewRequesterNode) {
        node.updateRequester(requester)
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is BringIntoViewRequesterElement && requester === other.requester)

    override fun hashCode(): Int = requester.hashCode()

    override fun toString(): String = "bringIntoViewRequester()"
}

private class BringIntoViewRequesterNode :
    Modifier.Node(),
    NodeAttachedModifierNode,
    OnPlacedModifierNode {
    private var requester: BringIntoViewRequesterImpl? = null
    private var owner: LayoutNode? = null
    private var placed: Boolean = false
    private var placedX: Int = 0
    private var placedY: Int = 0
    private var placedWidth: Int = 0
    private var placedHeight: Int = 0
    private var hasPending: Boolean = false
    private var pendingRect: Rectangle? = null

    fun updateRequester(next: BringIntoViewRequester) {
        val nextImpl = next as? BringIntoViewRequesterImpl
        if (requester === nextImpl) return
        requester?.detach(this)
        requester = nextImpl
        nextImpl?.attach(this)
    }

    override fun onAttachedTo(node: LayoutNode) {
        owner = node
    }

    override fun onDetach() {
        requester?.detach(this)
        requester = null
        owner = null
        placed = false
        hasPending = false
        pendingRect = null
    }

    override fun onPlaced(x: Int, y: Int, width: Int, height: Int) {
        placed = true
        placedX = x
        placedY = y
        placedWidth = width
        placedHeight = height
        if (hasPending) {
            val rect = pendingRect
            hasPending = false
            pendingRect = null
            dispatch(rect)
        }
    }

    fun request(rect: Rectangle?) {
        if (!placed || owner == null) {
            hasPending = true
            pendingRect = rect
            return
        }
        dispatch(rect)
    }

    private fun dispatch(rect: Rectangle?) {
        val target = owner ?: return
        if (rect == null) {
            target.bringIntoView(placedX, placedY, placedX + placedWidth, placedY + placedHeight)
        } else {
            val left = placedX + rect.x.roundToInt()
            val top = placedY + rect.y.roundToInt()
            val right = placedX + (rect.x + rect.width).roundToInt()
            val bottom = placedY + (rect.y + rect.height).roundToInt()
            target.bringIntoView(left, top, right, bottom)
        }
    }

    override fun toString(): String = "bringIntoViewRequester()"
}
