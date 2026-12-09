/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.ui.node

/**
 * One of a [LayoutNode]'s two child lists, with only the operations reconciliation needs.
 *
 * Not a `MutableList`: a caller holding one could restructure the tree between measure and place,
 * leaving placement running against sizes that no longer exist. These operations are the whole
 * vocabulary -- insert at a position, move an existing node, drop the tail.
 */
class NodeChildren internal constructor(private val owner: LayoutNode? = null) {
    private val items = mutableListOf<LayoutNode>()

    /** The number of nodes in this list. */
    val size: Int get() = items.size

    /** Returns the node at [index]. */
    operator fun get(index: Int): LayoutNode = items[index]

    /**
     * The valid positions in this list.
     *
     * Builds a new `IntRange` on every read, so a loop that runs every frame over every node must
     * write `0 until size` instead: that compiles to a plain counted loop and allocates nothing.
     */
    val indices: IntRange get() = items.indices

    /** Covariant, so this doubles as the `List<Measurable>` a [MeasurePolicy] receives. */
    fun asList(): List<LayoutNode> = items

    /** Appends [node] and makes this list's owner its parent. */
    fun add(node: LayoutNode) {
        node.parent = owner
        items += node
        owner?.adjustSubtreeLayerCount(layerContribution(node))
        owner?.markDrawDirty()
    }

    /** Inserts [node] at [index], or at the end if [index] is past it, and makes the owner its parent. */
    fun insertAt(index: Int, node: LayoutNode) {
        node.parent = owner
        items.add(index.coerceAtMost(items.size), node)
        owner?.adjustSubtreeLayerCount(layerContribution(node))
        owner?.markDrawDirty()
    }

    /** Moves an existing node into position -- how a keyed list survives reordering. */
    fun move(from: Int, to: Int) {
        if (from == to) return
        items.add(to, items.removeAt(from))
        owner?.markDrawDirty()
    }

    /** Drops everything from [index] onward: what the latest pass no longer declares. */
    fun truncateFrom(index: Int) {
        if (items.size <= index) return
        while (items.size > index) {
            val removed = items.removeAt(items.size - 1)
            owner?.adjustSubtreeLayerCount(-layerContribution(removed))
            removed.parent = null
            removed.dispose()
        }
        owner?.markDrawDirty()
    }

    /** Removes every node, detaching each from its parent and disposing it. */
    fun clear() {
        if (items.isEmpty()) return
        while (items.isNotEmpty()) {
            val removed = items.removeAt(items.lastIndex)
            owner?.adjustSubtreeLayerCount(-layerContribution(removed))
            removed.parent = null
            removed.dispose()
        }
        owner?.markDrawDirty()
    }

    /** Removes every node and detaches it from its parent, without disposing it. */
    fun clearWithoutDispose() {
        if (items.isEmpty()) return
        var removedLayers = 0
        for (i in 0 until items.size) {
            val removed = items[i]
            removedLayers += layerContribution(removed)
            removed.parent = null
        }
        items.clear()
        owner?.adjustSubtreeLayerCount(-removedLayers)
        owner?.markDrawDirty()
    }

    /** Replaces the contents with [nodes], parented to the owner; the previous nodes are detached, not disposed. */
    fun setFrom(nodes: List<LayoutNode>) {
        if (items.size == nodes.size) {
            var same = true
            var i = 0
            while (same && i < items.size) {
                same = items[i] === nodes[i]
                i++
            }
            if (same) return
        }
        var delta = 0
        for (i in 0 until items.size) {
            val removed = items[i]
            delta -= layerContribution(removed)
            removed.parent = null
        }
        items.clear()
        for (i in 0 until nodes.size) {
            val added = nodes[i]
            added.parent = owner
            items.add(added)
            delta += layerContribution(added)
        }
        owner?.adjustSubtreeLayerCount(delta)
        owner?.markDrawDirty()
    }

    private fun layerContribution(node: LayoutNode): Int =
        node.subtreeLayerCount + if (owner != null && owner.layers === this) 1 else 0
}
