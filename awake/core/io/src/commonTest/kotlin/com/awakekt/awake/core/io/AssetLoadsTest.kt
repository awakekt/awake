/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.io

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class AssetLoadsTest {
    private val scheduler = TestCoroutineScheduler()
    private val readable = CompletableDeferred<Unit>()
    private var reads = 0
    private val loads = AssetLoads(CoroutineScope(StandardTestDispatcher(scheduler))) { path ->
        reads++
        readable.await()
        if (path == "bad") error("not an asset") else path.uppercase()
    }

    @Test
    fun everyAskForAPathSharesOneLoad() {
        assertEquals(AssetLoad.Loading, loads.request("a"))
        assertEquals(AssetLoad.Loading, loads.request("a"))
        finish()

        assertEquals(AssetLoad.Loaded("A"), loads.request("a"))
        assertEquals(mapOf("a" to "A"), loads.loaded)
        assertEquals(1, reads)
    }

    @Test
    fun aFailedLoadIsReportedAndNotTriedAgain() {
        loads.request("bad")
        finish()

        assertIs<AssetLoad.Failed>(loads.request("bad"))
        assertEquals(1, reads)
    }

    @Test
    fun releasingTheLastHoldCancelsTheLoadAndTheNextAskStartsAgain() {
        loads.hold("a")
        loads.request("a")
        scheduler.runCurrent()

        loads.release("a")
        finish()

        assertNull(loads.loaded["a"])
        assertEquals(AssetLoad.Loading, loads.request("a"))
        scheduler.runCurrent()
        assertEquals(2, reads)
    }

    @Test
    fun anAssetPutInOutlivesItsHolds() {
        loads.put("a", "ready")
        loads.hold("a")
        loads.release("a")

        assertEquals("ready", loads.loaded["a"])
    }

    @Test
    fun evictsLeastRecentlyUsedUnheldEntriesAndTrimsMemoryWithReload() {
        val evicted = mutableListOf<String>()
        loads.maxCachedEntries = 2
        loads.onEvict = { path, _ -> evicted += path }
        loads.put("kept", "KEPT")
        loads.hold("held")
        loads.request("held")
        loads.request("a")
        loads.request("b")
        finish()

        // Touch 'a' so 'b' is LRU, then load 'c': 'b' evicts while 'kept', 'held', and 'a' survive.
        assertEquals(AssetLoad.Loaded("A"), loads.request("a"))
        loads.request("c")
        scheduler.runCurrent()

        assertEquals(AssetLoad.Loaded("C"), loads.request("c"))
        assertEquals(listOf("b"), evicted)
        assertNull(loads.loaded["b"])
        assertEquals("KEPT", loads.loaded["kept"])
        assertEquals("HELD", loads.loaded["held"])
        assertEquals("A", loads.loaded["a"])
        assertEquals("C", loads.loaded["c"])

        // trimMemory() drops unheld, unkept entries ('a', 'c') and invokes onEvict, preserving kept & held.
        loads.trimMemory()
        assertNull(loads.loaded["a"])
        assertNull(loads.loaded["c"])
        assertEquals("KEPT", loads.loaded["kept"])
        assertEquals("HELD", loads.loaded["held"])
        assertEquals(setOf("b", "a", "c"), evicted.toSet())

        // Requesting a trimmed asset reloads cleanly.
        assertEquals(AssetLoad.Loading, loads.request("a"))
        scheduler.runCurrent()
        assertEquals(AssetLoad.Loaded("A"), loads.request("a"))

        // close() invokes onEvict for every remaining loaded entry without modifying entries mid-iteration.
        loads.close()
        assertEquals(setOf("b", "a", "c", "kept", "held"), evicted.toSet())
    }

    private fun finish() {
        scheduler.runCurrent()
        readable.complete(Unit)
        scheduler.runCurrent()
    }
}
