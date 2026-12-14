/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.host

/**
 * Census record describing one [ManagedLruCache] owned by a [SceneResourceScope].
 *
 * @property name Human-readable name identifying the cache.
 * @property entries Number of live entries currently held.
 * @property estimatedBytes Current total estimated bytes reported by the cache.
 * @property pinnedEntries Number of currently pinned keys.
 * @property evictions Cumulative eviction count since cache creation.
 */
data class CacheCensusEntry(
    val name: String,
    val entries: Int,
    val estimatedBytes: Long,
    val pinnedEntries: Int,
    val evictions: Long,
)

/**
 * Point-in-time retention snapshot returned by [SceneResourceScope.snapshot] for memory diagnostics
 * and leak assertions.
 *
 * @property scopeName Name of the owning [SceneResourceScope].
 * @property isClosed Whether the scope has already been closed.
 * @property trackedResources Number of live [AutoCloseable] resources tracked by the scope.
 * @property totalCacheEntries Sum of live entries across all registered caches.
 * @property estimatedCacheBytes Sum of estimated bytes across all registered caches.
 * @property caches Per-cache census entries in registration order.
 */
data class ResourceScopeSnapshot(
    val scopeName: String,
    val isClosed: Boolean,
    val trackedResources: Int,
    val totalCacheEntries: Int,
    val estimatedCacheBytes: Long,
    val caches: List<CacheCensusEntry>,
)

/**
 * Deterministic lifetime and [MemoryPressure] scope for scene, screen, or feature resources.
 *
 * Resources registered with [track], [registerCache], [onTrim], and [onClose] are trimmed together
 * on [MemoryPressure] events and torn down deterministically in reverse registration order when
 * [close] is called. An exception thrown while closing one resource is isolated so subsequent
 * resources are never leaked.
 *
 * @property name Diagnostic name identifying this scope (for example, a scene or feature name).
 * @param autoTrimOnPressure When `true`, automatically subscribes to [MemoryPressure] and forwards
 *   pressure signals to [trim] until [close].
 */
class SceneResourceScope(
    val name: String,
    autoTrimOnPressure: Boolean = true,
) : AutoCloseable {
    private class NamedCache(
        val name: String,
        val cache: ManagedLruCache<*, *>,
    )

    private val closeables = ArrayList<AutoCloseable>()
    private val caches = ArrayList<NamedCache>()
    private val trimListeners = ArrayList<(MemoryPressureLevel) -> Unit>()
    private val closeHooks = ArrayList<() -> Unit>()
    private var pressureSubscription: AutoCloseable? = null

    /** Whether [close] has already torn down this scope. */
    var isClosed: Boolean = false
        private set

    init {
        if (autoTrimOnPressure) {
            pressureSubscription = MemoryPressure.subscribe(::trim)
        }
    }

    /**
     * Registers [resource] to be closed automatically when this scope closes and returns it.
     *
     * @param T Concrete [AutoCloseable] resource type.
     * @param resource Resource whose lifetime is bound to this scope.
     * @return The registered [resource].
     */
    fun <T : AutoCloseable> track(resource: T): T {
        checkOpen()
        closeables.add(resource)
        return resource
    }

    /**
     * Registers [cache] under [cacheName] so it is included in [snapshot], trimmed by [trim], and
     * closed by [close].
     *
     * @param K Cache key type.
     * @param V Cache value type.
     * @param cacheName Diagnostic name reported in [ResourceScopeSnapshot.caches].
     * @param cache Cache owned by this scope.
     * @return The registered [cache].
     */
    fun <K : Any, V : Any> registerCache(cacheName: String, cache: ManagedLruCache<K, V>): ManagedLruCache<K, V> {
        checkOpen()
        caches.add(NamedCache(cacheName, cache))
        closeables.add(cache)
        return cache
    }

    /**
     * Registers [action] to run whenever [trim] is invoked (either directly or via [MemoryPressure]).
     *
     * @param action Callback receiving the reported [MemoryPressureLevel].
     */
    fun onTrim(action: (MemoryPressureLevel) -> Unit) {
        checkOpen()
        trimListeners.add(action)
    }

    /**
     * Registers a cleanup [action] to run during [close].
     *
     * @param action Cleanup callback executed once when this scope closes.
     */
    fun onClose(action: () -> Unit) {
        checkOpen()
        closeHooks.add(action)
    }

    /**
     * Trims all registered caches and invokes all [onTrim] callbacks at [level].
     *
     * @param level Memory-pressure severity to propagate.
     */
    fun trim(level: MemoryPressureLevel = MemoryPressureLevel.Low) {
        if (isClosed) return
        for (i in 0 until caches.size) {
            runCatching { caches[i].cache.trim(level) }.getOrDefault(Unit)
        }
        for (i in 0 until trimListeners.size) {
            runCatching { trimListeners[i](level) }.getOrDefault(Unit)
        }
    }

    /** Captures a point-in-time [ResourceScopeSnapshot] of tracked resources and cache retention. */
    fun snapshot(): ResourceScopeSnapshot {
        var totalEntries = 0
        var totalBytes = 0L
        val cacheSnapshots = ArrayList<CacheCensusEntry>(caches.size)
        for (i in 0 until caches.size) {
            val named = caches[i]
            val c = named.cache
            totalEntries += c.size
            totalBytes += c.totalBytes
            cacheSnapshots.add(
                CacheCensusEntry(
                    name = named.name,
                    entries = c.size,
                    estimatedBytes = c.totalBytes,
                    pinnedEntries = c.pinnedCount,
                    evictions = c.evictionCount,
                ),
            )
        }
        return ResourceScopeSnapshot(
            scopeName = name,
            isClosed = isClosed,
            trackedResources = closeables.size,
            totalCacheEntries = totalEntries,
            estimatedCacheBytes = totalBytes,
            caches = cacheSnapshots,
        )
    }

    /**
     * Idempotently unsubscribes from [MemoryPressure], runs [onClose] hooks, closes every tracked
     * resource in reverse registration order, and clears all internal references.
     */
    override fun close() {
        if (isClosed) return
        isClosed = true
        pressureSubscription?.close()
        pressureSubscription = null
        for (i in closeHooks.lastIndex downTo 0) {
            runCatching { closeHooks[i]() }.getOrDefault(Unit)
        }
        for (i in closeables.lastIndex downTo 0) {
            runCatching { closeables[i].close() }.getOrDefault(Unit)
        }
        closeHooks.clear()
        trimListeners.clear()
        caches.clear()
        closeables.clear()
    }

    private fun checkOpen() {
        check(!isClosed) { "SceneResourceScope '$name' has already been closed." }
    }
}
