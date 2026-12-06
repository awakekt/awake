/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.game

import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.getValue
import com.awakekt.awake.compose.runtime.mutableStateOf
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.runtime.setValue

/**
 * Reactive, unstyled Z-order, docking, and dismissal state for floating overlay windows in a game
 * or tool UI.
 *
 * Keeps window layering purely in Compose state (never on an ECS `World`): opening a window or
 * pressing inside it promotes it to the top of [visibleOrder], docked child windows stay strictly
 * above their active host window, and [closeFront] dismisses the front-most closable non-docked
 * window (matching Escape / Back dismissal). Steady-state frames allocate nothing.
 */
class OverlayWindowStack {
    private val zOrder = ArrayList<String>()
    private val openIds = HashSet<String>()
    private val closeHandlers = HashMap<String, () -> Unit>()
    private val docks = OverlayWindowDockTable()
    private val cachedVisible = ArrayList<String>()
    private var orderDirty = true

    /** Incremented whenever visibility, Z-order, or dock bindings change so Compose recomposes cleanly. */
    private var revision by mutableStateOf(0)

    /** Visible window IDs in back-to-front paint order; reading subscribes the current composition. */
    val visibleOrder: List<String>
        get() {
            revision
            if (orderDirty) {
                docks.rebuildVisibleOrder(zOrder, openIds, cachedVisible)
                orderDirty = false
            }
            return cachedVisible
        }

    /** ID of the topmost currently visible window, or `null` when no windows are open. */
    val frontWindowId: String?
        get() = visibleOrder.lastOrNull()

    /** Whether [id] is currently open in this stack. */
    fun isOpen(id: String): Boolean {
        revision
        return id in openIds
    }

    /** Opens [id] and promotes it (along with any active docked children) to the front. */
    fun open(id: String) {
        require(id.isNotBlank()) { "Window id must not be blank" }
        if (id !in zOrder) {
            zOrder.add(id)
            orderDirty = true
        }
        val newlyOpened = openIds.add(id)
        val moved = docks.moveToFront(id, zOrder, openIds)
        if (newlyOpened || moved) markDirty()
    }

    /** Closes [id] if currently open. */
    fun close(id: String) {
        if (openIds.remove(id)) markDirty()
    }

    /** Moves [id] (and any windows actively docked to it) to the topmost Z-order position. */
    fun bringToFront(id: String): Boolean {
        val moved = docks.moveToFront(id, zOrder, openIds)
        if (moved) markDirty()
        return moved
    }

    /**
     * Docks [childId] above [hostId] whenever both are open and [active] returns `true`.
     * While docked, bringing [hostId] to front keeps [childId] above it and [closeFront] skips
     * [childId] so dismissal targets the host.
     */
    fun dock(childId: String, hostId: String, active: () -> Boolean = { true }) {
        require(childId != hostId) { "A window cannot dock to itself: '$childId'" }
        docks.dock(childId, hostId, active)
        markDirty()
    }

    /** Removes the dock relationship between [childId] and [hostId]. */
    fun undock(childId: String, hostId: String) {
        if (docks.undock(childId, hostId)) markDirty()
    }

    /** Registers or clears the close callback invoked for [id] by [closeFront]. */
    fun setCloseHandler(id: String, onClose: (() -> Unit)?) {
        if (onClose == null) closeHandlers.remove(id) else closeHandlers[id] = onClose
    }

    /**
     * Asks the front-most closable non-docked open window to close (e.g. on Escape/Back).
     * Returns `true` if a close handler was invoked.
     */
    fun closeFront(): Boolean {
        val target = visibleOrder.lastOrNull { id ->
            docks.activeHostOf(id, openIds) == null && closeHandlers[id] != null
        } ?: return false
        closeHandlers[target]?.invoke()
        return true
    }

    internal fun isCloseFrontCandidate(id: String): Boolean =
        docks.activeHostOf(id, openIds) == null && closeHandlers[id] != null

    internal fun syncDeclarativeWindow(id: String, visible: Boolean, onClose: (() -> Unit)?) {
        setCloseHandler(id, onClose)
        if (visible) {
            if (id !in openIds) open(id)
        } else {
            if (id !in zOrder) {
                zOrder.add(id)
                orderDirty = true
            }
            close(id)
        }
    }

    private fun markDirty() {
        orderDirty = true
        revision++
    }
}

/** Toggles [id] between open (promoted to front) and closed. */
fun OverlayWindowStack.toggle(id: String) {
    if (isOpen(id)) close(id) else open(id)
}

/** Synchronizes [id]'s open flag to [open], promoting it to the front on `false -> true`. */
fun OverlayWindowStack.setOpen(id: String, open: Boolean) {
    if (open) {
        if (!isOpen(id)) open(id)
    } else {
        close(id)
    }
}

context(_: Composer)
/** Remembers a reactive [OverlayWindowStack] for the lifetime of this composition node. */
fun rememberOverlayWindowStack(): OverlayWindowStack = remember { OverlayWindowStack() }
