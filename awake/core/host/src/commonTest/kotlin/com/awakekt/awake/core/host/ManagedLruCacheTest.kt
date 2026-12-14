/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.host

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ManagedLruCacheTest {
    @BeforeTest
    fun setUp() {
        MemoryPressure.resetForTesting()
    }

    @AfterTest
    fun tearDown() {
        MemoryPressure.resetForTesting()
    }

    @Test
    fun evictsLeastRecentlyUsedByEntryAndByteLimitsAndRespectsPins() {
        val evicted = mutableListOf<String>()
        val cache = ManagedLruCache<String, ByteArray>(
            maxEntries = 3,
            maxBytes = 250L,
            weightOf = { it.size.toLong() },
            onEvict = { key, _ -> evicted.add(key) },
            trimOnPressure = null,
        )

        cache.put("a", ByteArray(100))
        cache.put("b", ByteArray(100))
        cache.pin("a")
        // Touch "a" and add "c" (300 bytes > 250 byte cap): "a" is pinned, so "b" is evicted instead.
        cache.put("c", ByteArray(100))

        assertTrue(cache.containsKey("a"))
        assertFalse(cache.containsKey("b"))
        assertTrue(cache.containsKey("c"))
        assertEquals(listOf("b"), evicted)
        assertEquals(200L, cache.totalBytes)
        assertEquals(1L, cache.evictionCount)

        // Adding "d" (100 bytes -> 300 > 250): "a" is pinned, so "c" is evicted.
        cache.put("d", ByteArray(100))
        assertEquals(listOf("b", "c"), evicted)
        assertTrue(cache.containsKey("a"))
        assertTrue(cache.containsKey("d"))

        // Unpinning "a" allows normal LRU order again.
        assertFalse(cache.unpin("a"))
        assertEquals(0, cache.pinnedCount)
        cache.get("d") // "a" is now LRU
        cache.put("e", ByteArray(100))
        assertEquals(listOf("b", "c", "a"), evicted)

        cache.close()
        assertEquals(0, cache.size)
        assertEquals(0L, cache.totalBytes)
        assertTrue(cache.isClosed)
        assertEquals(listOf("b", "c", "a", "d", "e"), evicted)
    }

    @Test
    fun respondsToMemoryPressureLevelsAndReleasesPinnedEntriesOnClose() {
        val evicted = mutableListOf<String>()
        val cache = ManagedLruCache<String, ByteArray>(
            maxEntries = 10,
            weightOf = { it.size.toLong() },
            onEvict = { key, _ -> evicted.add(key) },
            trimOnPressure = MemoryPressureLevel.Low,
            lowPressureRetainFraction = 0.25f,
        )

        repeat(8) { index -> cache.put("k$index", ByteArray(10)) }
        cache.pin("k0")

        // Moderate is below threshold Low -> no trim.
        MemoryPressure.trim(MemoryPressureLevel.Moderate)
        assertEquals(8, cache.size)

        // Low retains floor(8 * 0.25) = 2 entries (k0 pinned + newest k7).
        MemoryPressure.trim(MemoryPressureLevel.Low)
        assertEquals(2, cache.size)
        assertTrue(cache.containsKey("k0"))
        assertTrue(cache.containsKey("k7"))

        // Critical evicts every unpinned entry, keeping only pinned k0.
        MemoryPressure.trim(MemoryPressureLevel.Critical)
        assertEquals(1, cache.size)
        assertTrue(cache.containsKey("k0"))

        // Close releases pinned entries too and unsubscribes.
        cache.close()
        cache.close() // idempotent
        assertEquals(0, cache.size)
        assertEquals(0, cache.pinnedCount)
        assertEquals(8, evicted.size)
        assertFailsWith<IllegalStateException> { cache.put("after", ByteArray(1)) }
    }

    @Test
    fun tracksHitsMissesAndRemove() {
        val cache = ManagedLruCache<String, String>(maxEntries = 4, trimOnPressure = null)
        assertNull(cache.get("missing"))
        assertEquals(1L, cache.missCount)

        val value = cache.getOrPut("x") { "hello" }
        assertEquals("hello", value)
        assertEquals("hello", cache.get("x"))
        assertEquals(1L, cache.hitCount)
        assertEquals(2L, cache.missCount)

        assertEquals("hello", cache.remove("x"))
        assertNull(cache.remove("x"))
        cache.close()
    }
}
