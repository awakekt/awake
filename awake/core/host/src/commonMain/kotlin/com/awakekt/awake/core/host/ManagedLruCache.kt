/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.host

/**
 * Bounded least-recently-used cache with entry-count and byte-weight caps, key pinning,
 * deterministic eviction callbacks, optional [MemoryPressure] trimming, and [AutoCloseable]
 * teardown.
 *
 * Keys should be immutable value types (never mutable `data class` instances whose `hashCode` can
 * change after insertion). Pinned entries are skipped by LRU eviction and [trim], and are released
 * only when explicitly removed via [remove] or when the cache is closed via [close].
 *
 * Not thread-safe: confine reads and mutations to a single owning thread (such as the frame thread)
 * or synchronize externally.
 *
 * @param K Key type stored in the cache.
 * @param V Value type stored in the cache.
 * @property maxEntries Maximum number of unpinned-evictable entries retained before LRU eviction.
 * @property maxBytes Maximum estimated bytes retained before LRU eviction.
 * @param weightOf Computes the non-negative estimated byte weight of a value.
 * @param onEvict Invoked whenever an entry is evicted, replaced, removed, trimmed, or closed.
 * @param trimOnPressure Minimum [MemoryPressureLevel] that triggers automatic trimming, or `null`
 *   to disable automatic [MemoryPressure] subscription.
 * @param lowPressureRetainFraction Fraction of current entries and bytes retained on
 *   [MemoryPressureLevel.Low] trims, in `[0f, 1f]`.
 */
class ManagedLruCache<K : Any, V : Any>(
    val maxEntries: Int,
    val maxBytes: Long = Long.MAX_VALUE,
    private val weightOf: (V) -> Long = { 0L },
    private val onEvict: (K, V) -> Unit = { _, _ -> },
    private val trimOnPressure: MemoryPressureLevel? = MemoryPressureLevel.Low,
    private val lowPressureRetainFraction: Float = DEFAULT_LOW_PRESSURE_RETAIN_FRACTION,
) : AutoCloseable {
    private class Entry<V : Any>(
        val value: V,
        val bytes: Long,
    )

    private val entries = LinkedHashMap<K, Entry<V>>()
    private val pinCounts = HashMap<K, Int>()
    private var pressureSubscription: AutoCloseable? = null

    /** Current number of live entries in the cache. */
    val size: Int get() = entries.size

    /** Current estimated total bytes across all live entries. */
    var totalBytes: Long = 0L
        private set

    /** Number of distinct keys currently pinned against LRU eviction and [trim]. */
    val pinnedCount: Int get() = pinCounts.size

    /** Cumulative count of cache hits returned by [get] or [getOrPut]. */
    var hitCount: Long = 0L
        private set

    /** Cumulative count of cache misses observed by [get] or [getOrPut]. */
    var missCount: Long = 0L
        private set

    /** Cumulative count of entries evicted due to capacity, byte budget, or [trim]. */
    var evictionCount: Long = 0L
        private set

    /** Whether [close] has been called on this cache. */
    var isClosed: Boolean = false
        private set

    init {
        require(maxEntries > 0) { "maxEntries must be positive, was $maxEntries" }
        require(maxBytes >= 0L) { "maxBytes must be non-negative, was $maxBytes" }
        require(lowPressureRetainFraction in 0f..1f) {
            "lowPressureRetainFraction must be in 0..1, was $lowPressureRetainFraction"
        }
        val threshold = trimOnPressure
        if (threshold != null) {
            pressureSubscription = MemoryPressure.subscribe { level ->
                if (level.ordinal >= threshold.ordinal) trim(level)
            }
        }
    }

    /**
     * Returns the cached value for [key] and promotes it to most-recently-used, or `null` on miss.
     *
     * @param key Key to look up.
     * @return The cached value, or `null` if absent.
     */
    fun get(key: K): V? {
        val entry = entries.remove(key)
        if (entry == null) {
            missCount += 1L
            return null
        }
        entries[key] = entry
        hitCount += 1L
        return entry.value
    }

    /**
     * Inserts or replaces [value] under [key], promoting it to most-recently-used and evicting
     * oldest unpinned entries until both [maxEntries] and [maxBytes] are satisfied.
     *
     * @param key Key to associate with [value].
     * @param value Value to store.
     * @return The previous value bound to [key], or `null` if none existed.
     */
    fun put(key: K, value: V): V? {
        check(!isClosed) { "ManagedLruCache has been closed." }
        val bytes = weightOf(value).coerceAtLeast(0L)
        val previous = entries.remove(key)
        if (previous != null) {
            totalBytes = (totalBytes - previous.bytes).coerceAtLeast(0L)
        }
        entries[key] = Entry(value, bytes)
        totalBytes += bytes
        if (previous != null && previous.value !== value) {
            onEvict(key, previous.value)
        }
        evictToLimits(maxEntries, maxBytes)
        return previous?.value
    }

    /**
     * Removes [key] from the cache, clears any pin held on it, and invokes [onEvict] if present.
     *
     * @param key Key to remove.
     * @return The removed value, or `null` if [key] was absent.
     */
    fun remove(key: K): V? {
        pinCounts.remove(key)
        val removed = entries.remove(key) ?: return null
        totalBytes = (totalBytes - removed.bytes).coerceAtLeast(0L)
        onEvict(key, removed.value)
        return removed.value
    }

    /** Returns `true` if [key] is currently stored in this cache without changing LRU order. */
    fun containsKey(key: K): Boolean = entries.containsKey(key)

    /**
     * Increments the pin count for [key] so LRU eviction and [trim] keep it resident until matching
     * [unpin] calls drop its pin count to zero.
     *
     * @param key Key to protect from eviction.
     */
    fun pin(key: K) {
        pinCounts[key] = (pinCounts[key] ?: 0) + 1
    }

    /**
     * Decrements the pin count for [key]. Once unpinned, [key] becomes eligible for LRU eviction
     * and the cache immediately trims if it is currently over [maxEntries] or [maxBytes].
     *
     * @param key Key previously passed to [pin].
     * @return `true` if [key] remains pinned after decrementing, `false` if now unpinned.
     */
    fun unpin(key: K): Boolean {
        val current = pinCounts[key] ?: return false
        return if (current <= 1) {
            pinCounts.remove(key)
            evictToLimits(maxEntries, maxBytes)
            false
        } else {
            pinCounts[key] = current - 1
            true
        }
    }

    /** Returns `true` when [key] currently has a positive pin count. */
    fun isPinned(key: K): Boolean = (pinCounts[key] ?: 0) > 0

    /**
     * Trims unpinned entries according to [level]:
     * - [MemoryPressureLevel.Moderate]: retains at most half of current entries and bytes.
     * - [MemoryPressureLevel.Low]: retains at most [lowPressureRetainFraction] of current entries and bytes.
     * - [MemoryPressureLevel.Critical]: evicts every unpinned entry immediately.
     *
     * @param level Severity determining how aggressively unpinned entries are evicted.
     */
    fun trim(level: MemoryPressureLevel = MemoryPressureLevel.Low) {
        if (isClosed || entries.isEmpty()) return
        val retainFraction = when (level) {
            MemoryPressureLevel.Moderate -> MODERATE_RETAIN_FRACTION
            MemoryPressureLevel.Low -> lowPressureRetainFraction
            MemoryPressureLevel.Critical -> 0f
        }
        val targetEntries = (entries.size * retainFraction).toInt()
        val targetBytes = (totalBytes * retainFraction.toDouble()).toLong()
        evictToLimits(targetEntries, targetBytes)
    }

    /**
     * Releases all entries (including pinned ones), clears pins, invokes [onEvict] for every
     * released entry, and unsubscribes from [MemoryPressure]. Idempotent.
     */
    override fun close() {
        if (isClosed) return
        isClosed = true
        pressureSubscription?.close()
        pressureSubscription = null
        pinCounts.clear()
        val snapshot = entries.entries.map { it.key to it.value.value }
        entries.clear()
        totalBytes = 0L
        for ((key, value) in snapshot) {
            runCatching { onEvict(key, value) }.getOrDefault(Unit)
        }
    }

    private fun evictToLimits(targetEntries: Int, targetBytes: Long) {
        if (entries.size <= targetEntries && totalBytes <= targetBytes) return
        val iterator = entries.entries.iterator()
        while (iterator.hasNext() && (entries.size > targetEntries || totalBytes > targetBytes)) {
            val oldest = iterator.next()
            val key = oldest.key
            val entry = oldest.value
            if (isPinned(key)) continue
            iterator.remove()
            totalBytes = (totalBytes - entry.bytes).coerceAtLeast(0L)
            evictionCount += 1L
            onEvict(key, entry.value)
        }
    }

    /** Default pressure-trim retention constants for [ManagedLruCache]. */
    companion object {
        /** Default fraction of entries/bytes retained during [MemoryPressureLevel.Low] trims. */
        const val DEFAULT_LOW_PRESSURE_RETAIN_FRACTION: Float = 0.25f
        private const val MODERATE_RETAIN_FRACTION: Float = 0.5f
    }
}
