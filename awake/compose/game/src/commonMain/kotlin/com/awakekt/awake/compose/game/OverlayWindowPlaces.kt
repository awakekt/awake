/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.game

import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.compositionLocalOf
import com.awakekt.awake.compose.runtime.getValue
import com.awakekt.awake.compose.runtime.mutableStateOf
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.runtime.setValue

/**
 * Saved offset of a movable overlay window from its default anchor position.
 *
 * @property x Horizontal offset from the window's anchor, in caller-defined units (typically dp).
 * @property y Vertical offset from the window's anchor, in caller-defined units (typically dp).
 */
data class OverlayWindowPlace(val x: Float, val y: Float)

/**
 * Persistence contract for movable overlay window positions keyed by window identifier.
 *
 * Pairs with [OverlayWindowHost] and [OverlayWindowStack] so draggable game windows can remember
 * where the player placed them across sessions or layout profiles and snap back immediately when
 * [clear] or [clearAll] bumps [version].
 */
interface OverlayWindowPlaceStore {
    /**
     * Observed revision incremented whenever saved places are cleared or the active key scope
     * changes, so open windows re-read their saved offset immediately.
     */
    val version: Int get() = 0

    /** Returns the saved place for [id], or `null` if the window has never been moved. */
    fun load(id: String): OverlayWindowPlace?

    /** Records [place] for the window identified by [id]. */
    fun save(id: String, place: OverlayWindowPlace)

    /** Removes any saved place for [id] so the window returns to its default anchor. */
    fun clear(id: String) = Unit

    /** Removes every saved window place in this store. */
    fun clearAll() = Unit
}

/**
 * In-memory [OverlayWindowPlaceStore] backed by a hash map and observed [version] state.
 *
 * Suitable for tests, previews, and sessions that do not persist window positions to disk.
 */
class InMemoryOverlayWindowPlaceStore : OverlayWindowPlaceStore {
    private val places = HashMap<String, OverlayWindowPlace>()

    override var version: Int by mutableStateOf(0)
        private set

    override fun load(id: String): OverlayWindowPlace? = places[id]

    override fun save(id: String, place: OverlayWindowPlace) {
        places[id] = place
    }

    override fun clear(id: String) {
        if (places.remove(id) != null) version++
    }

    override fun clearAll() {
        if (places.isNotEmpty()) {
            places.clear()
            version++
        }
    }
}

/**
 * Returns a view over this store that prefixes every window identifier with [prefix] (or leaves
 * identifiers unprefixed when [prefix] returns `null`), keeping positions separate across layout
 * profiles or screen-size classes.
 *
 * [OverlayWindowPlaceStore.version] changes whenever [prefix] changes; [prefix] may read observed
 * Compose state so open windows re-dock immediately on profile switches.
 */
fun OverlayWindowPlaceStore.scopedBy(prefix: () -> String?): OverlayWindowPlaceStore =
    ScopedOverlayWindowPlaceStore(this, prefix)

/** Optional ambient [OverlayWindowPlaceStore] provided to movable windows inside an overlay host. */
val LocalOverlayWindowPlaceStore = compositionLocalOf<OverlayWindowPlaceStore?> { null }

/** Remembers an [InMemoryOverlayWindowPlaceStore] across recompositions. */
context(_: Composer)
fun rememberOverlayWindowPlaceStore(): InMemoryOverlayWindowPlaceStore = remember { InMemoryOverlayWindowPlaceStore() }

private class ScopedOverlayWindowPlaceStore(
    private val inner: OverlayWindowPlaceStore,
    private val prefix: () -> String?,
) : OverlayWindowPlaceStore {
    override val version: Int
        get() = inner.version * PREFIX_HASH_MULTIPLIER + (prefix()?.hashCode() ?: 0)

    override fun load(id: String): OverlayWindowPlace? = inner.load(key(id))

    override fun save(id: String, place: OverlayWindowPlace) = inner.save(key(id), place)

    override fun clear(id: String) = inner.clear(key(id))

    override fun clearAll() = inner.clearAll()

    private fun key(id: String): String = prefix()?.let { "$it$id" } ?: id
}

private const val PREFIX_HASH_MULTIPLIER = 31
