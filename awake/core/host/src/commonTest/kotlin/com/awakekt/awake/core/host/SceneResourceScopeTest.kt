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
import kotlin.test.assertTrue

class SceneResourceScopeTest {
    @BeforeTest
    fun setUp() {
        MemoryPressure.resetForTesting()
    }

    @AfterTest
    fun tearDown() {
        MemoryPressure.resetForTesting()
    }

    @Test
    fun tracksCachesAndResourcesTrimsOnPressureAndClosesDeterministicallyInLifoOrder() {
        val events = mutableListOf<String>()
        val scope = SceneResourceScope("HarborTown")

        val textureCache = scope.registerCache(
            cacheName = "textures",
            cache = ManagedLruCache<String, ByteArray>(
                maxEntries = 8,
                weightOf = { it.size.toLong() },
                onEvict = { key, _ -> events.add("evict:$key") },
                trimOnPressure = null,
            ),
        )
        scope.track(AutoCloseable { events.add("close:resource1") })
        scope.track(AutoCloseable { error("simulated teardown failure") })
        scope.track(AutoCloseable { events.add("close:resource2") })
        scope.onTrim { level -> events.add("trim:$level") }
        scope.onClose { events.add("hook:close") }

        textureCache.put("a", ByteArray(64))
        textureCache.put("b", ByteArray(64))
        textureCache.put("c", ByteArray(64))
        textureCache.put("d", ByteArray(64))

        val beforeTrim = scope.snapshot()
        assertEquals("HarborTown", beforeTrim.scopeName)
        assertFalse(beforeTrim.isClosed)
        assertEquals(4, beforeTrim.trackedResources)
        assertEquals(4, beforeTrim.totalCacheEntries)
        assertEquals(256L, beforeTrim.estimatedCacheBytes)
        assertEquals(1, beforeTrim.caches.size)
        assertEquals("textures", beforeTrim.caches.single().name)

        MemoryPressure.trim(MemoryPressureLevel.Critical)
        assertEquals(0, textureCache.size)
        assertTrue("trim:Critical" in events)

        textureCache.put("reloaded", ByteArray(32))
        scope.close()
        scope.close() // idempotent

        val afterClose = scope.snapshot()
        assertTrue(afterClose.isClosed)
        assertEquals(0, afterClose.trackedResources)
        assertEquals(0, afterClose.totalCacheEntries)
        assertEquals(0L, afterClose.estimatedCacheBytes)
        assertTrue(textureCache.isClosed)

        // Hook runs first, then LIFO closeables despite middle resource throwing, ending with cache eviction.
        assertTrue(events.indexOf("hook:close") < events.indexOf("close:resource2"))
        assertTrue(events.indexOf("close:resource2") < events.indexOf("close:resource1"))
        assertTrue(events.indexOf("close:resource1") < events.indexOf("evict:reloaded"))

        // Closed scope ignores future MemoryPressure signals and rejects new registrations.
        val countAfterClose = events.size
        MemoryPressure.trim(MemoryPressureLevel.Critical)
        assertEquals(countAfterClose, events.size)
        assertFailsWith<IllegalStateException> { scope.track(AutoCloseable {}) }
    }
}
