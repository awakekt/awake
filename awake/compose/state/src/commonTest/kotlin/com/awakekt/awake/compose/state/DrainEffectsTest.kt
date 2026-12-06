/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.state

import com.awakekt.awake.compose.runtime.Applier
import com.awakekt.awake.compose.runtime.Composition
import com.awakekt.awake.compose.runtime.RememberHolder
import com.awakekt.awake.compose.runtime.Slot
import com.awakekt.awake.core.state.reducerStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DrainEffectsTest {
    private class Root : RememberHolder {
        private val slots = mutableListOf<Any?>()
        override val rememberSlots: List<Any?> get() = slots
    }

    private object NoNodes : Applier {
        override fun childCount(slot: Slot) = 0

        override fun typeAt(slot: Slot, index: Int): Any? = null

        override fun keyAt(slot: Slot, index: Int): Any? = null

        override fun nodeAt(slot: Slot, index: Int): Any = Unit

        override fun createAt(slot: Slot, index: Int, type: Any, key: Any?): Any = Unit

        override fun moveTo(slot: Slot, from: Int, to: Int) = Unit

        override fun truncateFrom(slot: Slot, index: Int) = Unit

        override fun down(slot: Slot, index: Int) = Unit

        override fun up() = Unit
    }

    @Test
    fun drainsQueuedEffectsOnceAndWakesSkippedCompositionOnEffectOnlyDispatch() {
        val store = reducerStore<Int, String, String>(0) { state, intent ->
            when (intent) {
                "ping" -> state to "pong"
                "bump" -> (state + 1) to "bumped:${state + 1}"
                else -> state to null
            }
        }
        val observed = mutableListOf<String>()
        val composition = Composition(NoNodes, Root())

        fun frame() {
            composition.reconcile {
                DrainEffects(store) { effect -> observed += effect }
            }
        }

        // Initial frame: nothing queued, stays valid on idle.
        frame()
        assertTrue(observed.isEmpty())
        assertFalse(store.hasPendingEffects)
        assertFalse(composition.isInvalid)

        // Effect-only dispatch (state stays 0): invalidates composition so next frame drains it.
        store.dispatch("ping")
        assertTrue(store.hasPendingEffects)
        assertTrue(composition.isInvalid)

        frame()
        assertEquals(listOf("pong"), observed)
        assertFalse(store.hasPendingEffects)
        assertFalse(composition.isInvalid)

        // Subsequent idle frame remains valid and does not replay effects.
        frame()
        assertEquals(listOf("pong"), observed)
        assertFalse(composition.isInvalid)

        // Multiple effects drain in FIFO order.
        store.dispatch("bump")
        store.dispatch("ping")
        assertTrue(composition.isInvalid)
        frame()
        assertEquals(listOf("pong", "bumped:1", "pong"), observed)
        assertFalse(composition.isInvalid)

        store.close()
    }

    @Test
    fun reentrantEffectQueuedDuringHandlerWakesNextFrame() {
        val store = reducerStore<Unit, String, String>(Unit) { state, intent -> state to intent }
        val observed = mutableListOf<String>()
        val composition = Composition(NoNodes, Root())

        fun frame() {
            composition.reconcile {
                DrainEffects(store) { effect ->
                    observed += effect
                    if (effect == "first") store.dispatch("second")
                }
            }
        }

        frame()
        store.dispatch("first")
        assertTrue(composition.isInvalid)

        // Re-entrant dispatch runs on the same frame or marks the next frame invalid without dropping.
        frame()
        if (composition.isInvalid) frame()
        assertEquals(listOf("first", "second"), observed)
        assertFalse(store.hasPendingEffects)
        assertFalse(composition.isInvalid)

        store.close()
    }
}
