/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.ui.relocation

import com.awakekt.awake.compose.ui.node.LayoutModifierNode
import com.awakekt.awake.compose.ui.node.LayoutNode

/**
 * A modifier node that can scroll or relocate its viewport so a descendant's bounds become visible.
 *
 * Scroll containers in `:foundation` (`verticalScroll`, `horizontalScroll`) implement this
 * interface, and [LayoutNode.bringIntoView] walks from the requesting node up through every
 * ancestor responder. Each responder adjusts its own axis and writes the tree-space translation
 * applied to descendants into `shift` so outer responders receive the child's updated position.
 */
interface BringIntoViewModifierNode {
    /**
     * Brings the tree-space rectangle in [childBounds] (`[left, top, right, bottom]`) into this
     * responder's tree-space [viewportBounds] (`[left, top, right, bottom]`), writing the
     * tree-space translation applied to descendants `(dx, dy)` into [shift] (`shift[0]` horizontal,
     * `shift[1]` vertical).
     *
     * For example, scrolling a vertical viewport downward by `40` pixels moves descendants upward
     * by `40` pixels, so `shift[1] = -40`.
     */
    fun bringChildIntoView(
        childBounds: IntArray,
        viewportBounds: IntArray,
        shift: IntArray,
    )
}

/**
 * Walks up from this node through enclosing [BringIntoViewModifierNode] ancestors, asking each to
 * scroll or relocate so the tree-space rectangle `[left, top, right, bottom]` is visible, padded by
 * up to [margin] pixels on each side when the enclosing viewport has room for it.
 *
 * Stops at overlay layer boundaries so a control inside a modal dialog or popup scrolls only
 * containers inside that layer and never moves scrollers behind it. Returns `true` if any ancestor
 * shifted the target rectangle.
 */
fun LayoutNode.bringIntoView(
    left: Int,
    top: Int,
    right: Int,
    bottom: Int,
    margin: Int = 0,
): Boolean {
    val safeMargin = margin.coerceAtLeast(0)
    var curLeft = left
    var curTop = top
    var curRight = right
    var curBottom = bottom
    var moved = false
    var child: LayoutNode = this
    var current = parent
    while (current != null) {
        if (isOverlayLayerOf(current, child)) break
        val delta = dispatchNodeBringIntoView(current, curLeft, curTop, curRight, curBottom, safeMargin)
        if (delta != 0L) {
            val dx = unpackX(delta)
            val dy = unpackY(delta)
            curLeft += dx
            curRight += dx
            curTop += dy
            curBottom += dy
            moved = true
        }
        child = current
        current = current.parent
    }
    if (moved) RelocationTracker.markScrolled()
    return moved
}

/**
 * Computes a geometry hash of every enclosing [BringIntoViewModifierNode]'s current tree-space
 * viewport bounds, stopping at overlay layer boundaries.
 *
 * Changes whenever an ancestor scroll viewport moves or resizes (for instance when `imePadding()`
 * shrinks the screen for an on-screen keyboard), allowing focused controls to re-verify visibility
 * without allocating. Returns `0` when no enclosing responder exists.
 */
fun LayoutNode.bringIntoViewViewportHash(): Int {
    var hash = 0
    var child: LayoutNode = this
    var current = parent
    while (current != null) {
        if (isOverlayLayerOf(current, child)) break
        hash = mixNodeViewportHash(current, hash)
        child = current
        current = current.parent
    }
    return hash
}

/**
 * Tracks whether a [LayoutNode.bringIntoView] call shifted an ancestor scroll offset during the
 * active placement pass so `layoutTree` can re-place once in the same frame without lag.
 */
internal object RelocationTracker {
    private var scrolled: Boolean = false

    fun clearScrolled() {
        scrolled = false
    }

    fun markScrolled() {
        scrolled = true
    }

    fun consumeScrolled(): Boolean {
        val had = scrolled
        scrolled = false
        return had
    }
}

private const val IDX_LEFT = 0
private const val IDX_TOP = 1
private const val IDX_RIGHT = 2
private const val IDX_BOTTOM = 3
private const val IDX_SHIFT_X = 0
private const val IDX_SHIFT_Y = 1
private const val HASH_MULTIPLIER = 31
private const val LOW_INT_MASK = 0xFFFFFFFFL
private const val HIGH_INT_SHIFT = 32

// Reused on the frame thread so bring-into-view dispatch and viewport hashing allocate nothing.
private val childBoundsScratch = IntArray(4)
private val viewportBoundsScratch = IntArray(4)
private val shiftScratch = IntArray(2)

private fun isOverlayLayerOf(parent: LayoutNode, child: LayoutNode): Boolean {
    val layers = parent.layers
    for (i in 0 until layers.size) {
        if (layers[i] === child) return true
    }
    return false
}

private fun countLayoutModifiersIfHasResponder(node: LayoutNode): Int {
    val nodes = node.retainedModifierNodes
    var layoutLinks = 0
    var hasResponder = false
    for (i in 0 until nodes.size) {
        val modifierNode = nodes[i]?.node ?: continue
        if (modifierNode is LayoutModifierNode) layoutLinks += 1
        if (modifierNode is BringIntoViewModifierNode) hasResponder = true
    }
    return if (hasResponder) layoutLinks else -1
}

@Suppress("LongParameterList")
private fun dispatchNodeBringIntoView(
    node: LayoutNode,
    left: Int,
    top: Int,
    right: Int,
    bottom: Int,
    margin: Int,
): Long {
    var layoutLinks = countLayoutModifiersIfHasResponder(node)
    if (layoutLinks < 0) return 0L
    val nodes = node.retainedModifierNodes
    var curLeft = left
    var curTop = top
    var curRight = right
    var curBottom = bottom
    var totalDx = 0
    var totalDy = 0
    for (i in nodes.lastIndex downTo 0) {
        val modifierNode = nodes[i]?.node ?: continue
        if (modifierNode is LayoutModifierNode) layoutLinks -= 1
        if (modifierNode is BringIntoViewModifierNode) {
            fillViewportBounds(node, layoutLinks)
            val vpWidth = viewportBoundsScratch[IDX_RIGHT] - viewportBoundsScratch[IDX_LEFT]
            val vpHeight = viewportBoundsScratch[IDX_BOTTOM] - viewportBoundsScratch[IDX_TOP]
            val marginX = margin.coerceAtMost(((vpWidth - (curRight - curLeft)) / 2).coerceAtLeast(0))
            val marginY = margin.coerceAtMost(((vpHeight - (curBottom - curTop)) / 2).coerceAtLeast(0))
            childBoundsScratch[IDX_LEFT] = curLeft - marginX
            childBoundsScratch[IDX_TOP] = curTop - marginY
            childBoundsScratch[IDX_RIGHT] = curRight + marginX
            childBoundsScratch[IDX_BOTTOM] = curBottom + marginY
            shiftScratch[IDX_SHIFT_X] = 0
            shiftScratch[IDX_SHIFT_Y] = 0
            modifierNode.bringChildIntoView(childBoundsScratch, viewportBoundsScratch, shiftScratch)
            val dx = shiftScratch[IDX_SHIFT_X]
            val dy = shiftScratch[IDX_SHIFT_Y]
            if (dx != 0 || dy != 0) {
                curLeft += dx
                curRight += dx
                curTop += dy
                curBottom += dy
                totalDx += dx
                totalDy += dy
            }
        }
    }
    return packShift(totalDx, totalDy)
}

private fun mixNodeViewportHash(node: LayoutNode, initialHash: Int): Int {
    var layoutLinks = countLayoutModifiersIfHasResponder(node)
    if (layoutLinks < 0) return initialHash
    val nodes = node.retainedModifierNodes
    var hash = initialHash
    for (i in nodes.lastIndex downTo 0) {
        val modifierNode = nodes[i]?.node ?: continue
        if (modifierNode is LayoutModifierNode) layoutLinks -= 1
        if (modifierNode is BringIntoViewModifierNode) {
            node.drawBoundsAt(layoutLinks, viewportBoundsScratch)
            hash = hash * HASH_MULTIPLIER + (node.absoluteX + viewportBoundsScratch[IDX_LEFT])
            hash = hash * HASH_MULTIPLIER + (node.absoluteY + viewportBoundsScratch[IDX_TOP])
            hash = hash * HASH_MULTIPLIER + viewportBoundsScratch[IDX_RIGHT]
            hash = hash * HASH_MULTIPLIER + viewportBoundsScratch[IDX_BOTTOM]
        }
    }
    return hash
}

private fun fillViewportBounds(node: LayoutNode, depth: Int) {
    node.drawBoundsAt(depth, viewportBoundsScratch)
    val vpLeft = node.absoluteX + viewportBoundsScratch[IDX_LEFT]
    val vpTop = node.absoluteY + viewportBoundsScratch[IDX_TOP]
    val vpWidth = viewportBoundsScratch[IDX_RIGHT]
    val vpHeight = viewportBoundsScratch[IDX_BOTTOM]
    viewportBoundsScratch[IDX_LEFT] = vpLeft
    viewportBoundsScratch[IDX_TOP] = vpTop
    viewportBoundsScratch[IDX_RIGHT] = vpLeft + vpWidth
    viewportBoundsScratch[IDX_BOTTOM] = vpTop + vpHeight
}

private fun packShift(dx: Int, dy: Int): Long =
    (dx.toLong() shl HIGH_INT_SHIFT) or (dy.toLong() and LOW_INT_MASK)

private fun unpackX(packed: Long): Int = (packed shr HIGH_INT_SHIFT).toInt()

private fun unpackY(packed: Long): Int = (packed and LOW_INT_MASK).toInt()
