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
 * Snapshot of an in-progress drag operation in root viewport pixels.
 *
 * @param T Type of caller-defined payload carried by the drag source.
 * @property payload Caller-defined value carried by the drag source.
 * @property screenX Current pointer x coordinate in root viewport pixels.
 * @property screenY Current pointer y coordinate in root viewport pixels.
 */
data class ActiveDrag<T : Any>(
    val payload: T,
    val screenX: Float,
    val screenY: Float,
)

/**
 * Completed drag-and-drop event in root viewport pixels.
 *
 * @param T Type of caller-defined payload dropped by the drag source.
 * @property payload Caller-defined value dropped by the drag source.
 * @property screenX Release pointer x coordinate in root viewport pixels.
 * @property screenY Release pointer y coordinate in root viewport pixels.
 * @property targetId Identifier of the smallest registered drop zone under the release point, or
 *   `null` when released outside every registered zone.
 */
data class DragDropEvent<T : Any>(
    val payload: T,
    val screenX: Float,
    val screenY: Float,
    val targetId: String?,
)

/**
 * Reactive cross-window drag-and-drop coordinator for Compose game UIs.
 *
 * Drag sources (`Modifier.dragSource`) update [active] while moving so a floating ghost overlay
 * can follow the pointer, and enqueue a [DragDropEvent] upon release. Drop zones
 * (`Modifier.dropTarget`) register their placed bounds under hierarchical identifiers such as
 * `"inventory"` or `"inventory.slot.3"`; when zones overlap, [targetAt] picks the smallest area so
 * individual slots beat their enclosing panel.
 *
 * Consumers claim drops via [drainForOwner] (for their own zones) or [consumeUnclaimed] (for drops
 * released outside any zone, such as dropping an item into the world or clearing a hotbar slot).
 * Call [endFrame] once per frame after consumers run so unclaimed drops expire after one frame.
 */
class DragDropState<T : Any> {
    private class Zone(var x: Int, var y: Int, var width: Int, var height: Int)

    private class Queued<T : Any>(val event: DragDropEvent<T>, var seen: Boolean = false)

    /** The active drag in progress, or `null` when idle. Observed by Compose readers. */
    var active: ActiveDrag<T>? by mutableStateOf(null)
        private set

    private val zones = LinkedHashMap<String, Zone>()
    private val queued = ArrayList<Queued<T>>()

    /** Whether any completed drop events are waiting to be drained or consumed. */
    val hasPendingDrops: Boolean get() = queued.isNotEmpty()

    /** Updates [active] with the current drag [payload] and root viewport coordinates. */
    fun updateDrag(payload: T, screenX: Float, screenY: Float) {
        active = ActiveDrag(payload, screenX, screenY)
    }

    /** Clears [active] without enqueueing a drop event. */
    fun cancelDrag() {
        active = null
    }

    /**
     * Completes the drag of [payload] at ([screenX], [screenY]) in root viewport pixels, resolves
     * [targetAt], enqueues the resulting [DragDropEvent], and returns it.
     */
    fun finishDrag(payload: T, screenX: Float, screenY: Float): DragDropEvent<T> {
        active = null
        val event = DragDropEvent(payload, screenX, screenY, targetAt(screenX, screenY))
        queued += Queued(event)
        return event
    }

    /**
     * Re-enqueues [event] with `targetId = null` so fallback handlers watching unclaimed drops
     * (via [consumeUnclaimed]) can take it when the targeted zone declined it.
     */
    fun releaseUnclaimed(event: DragDropEvent<T>) {
        queued += Queued(event.copy(targetId = null))
    }

    /**
     * Removes and returns all pending drops whose target equals [ownerId] or starts with
     * `"$ownerId."`, in oldest-first order.
     */
    fun drainForOwner(ownerId: String): List<DragDropEvent<T>> {
        var taken: ArrayList<DragDropEvent<T>>? = null
        var i = 0
        while (i < queued.size) {
            val event = queued[i].event
            if (ownsZone(ownerId, event.targetId)) {
                (taken ?: ArrayList<DragDropEvent<T>>().also { taken = it }).add(event)
                queued.removeAt(i)
            } else {
                i++
            }
        }
        return taken ?: emptyList()
    }

    /**
     * Offers pending drops with `targetId == null` to [tryAccept] in order, removing and returning
     * `true` for the first accepted drop.
     */
    fun consumeUnclaimed(tryAccept: (DragDropEvent<T>) -> Boolean): Boolean {
        var accepted = false
        for (i in queued.indices) {
            val item = queued[i]
            if (item.event.targetId == null && tryAccept(item.event)) {
                queued.removeAt(i)
                accepted = true
                break
            }
        }
        return accepted
    }

    /** Returns the identifier of the smallest registered drop zone containing ([screenX], [screenY]), or `null`. */
    fun targetAt(screenX: Float, screenY: Float): String? {
        var best: String? = null
        var bestArea = Long.MAX_VALUE
        for ((id, zone) in zones) {
            val inside = screenX >= zone.x &&
                screenY >= zone.y &&
                screenX < zone.x + zone.width &&
                screenY < zone.y + zone.height
            val area = zone.width.toLong() * zone.height
            if (inside && area < bestArea) {
                best = id
                bestArea = area
            }
        }
        return best
    }

    /**
     * Ages pending drop events once per frame and discards any drop that survived a full frame
     * unclaimed.
     */
    fun endFrame() {
        for (i in queued.lastIndex downTo 0) {
            if (queued[i].seen) queued.removeAt(i)
        }
        for (i in queued.indices) {
            queued[i].seen = true
        }
    }

    internal fun placeZone(id: String, x: Int, y: Int, width: Int, height: Int) {
        val existing = zones[id]
        if (existing != null) {
            existing.x = x
            existing.y = y
            existing.width = width
            existing.height = height
        } else {
            zones[id] = Zone(x, y, width, height)
        }
    }

    internal fun removeZone(id: String) {
        zones.remove(id)
    }

    private fun ownsZone(ownerId: String, targetId: String?): Boolean =
        targetId != null && (targetId == ownerId || (targetId.startsWith(ownerId) && targetId.getOrNull(ownerId.length) == '.'))
}

/** Remembers a [DragDropState] across recompositions. */
context(_: Composer)
fun <T : Any> rememberDragDropState(): DragDropState<T> = remember { DragDropState() }
