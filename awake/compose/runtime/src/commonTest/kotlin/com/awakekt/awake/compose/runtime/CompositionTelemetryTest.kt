/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.runtime

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CompositionTelemetryTest {
    private class Node(val type: Any, val key: Any?) {
        val children = mutableListOf<Node>()
        val layers = mutableListOf<Node>()
    }

    private class TreeApplier(root: Node) : Applier {
        private val stack = ArrayDeque<Node>().apply { addLast(root) }
        private fun list(slot: Slot) = if (slot == Slot.Children) stack.last().children else stack.last().layers

        override fun childCount(slot: Slot): Int = list(slot).size
        override fun typeAt(slot: Slot, index: Int): Any = list(slot)[index].type
        override fun keyAt(slot: Slot, index: Int): Any? = list(slot)[index].key
        override fun nodeAt(slot: Slot, index: Int): Any = list(slot)[index]
        override fun createAt(slot: Slot, index: Int, type: Any, key: Any?) {
            list(slot).add(index, Node(type, key))
        }
        override fun moveTo(slot: Slot, from: Int, to: Int) {
            val items = list(slot)
            items.add(to, items.removeAt(from))
        }
        override fun truncateFrom(slot: Slot, index: Int) {
            val items = list(slot)
            while (items.size > index) items.removeAt(items.lastIndex)
        }
        override fun down(slot: Slot, index: Int) {
            stack.addLast(list(slot)[index])
        }
        override fun up() {
            stack.removeLast()
        }
    }

    @Test
    fun recordsPassesNodeChurnInvalidationCausesAndScopeHotspots() {
        val root = Node("root", null)
        val composition = Composition(TreeApplier(root), root).apply {
            explains = true
            telemetry = CompositionTelemetry()
        }
        val telemetry = composition.telemetry!!
        val order = mutableStateOf(listOf("a", "b"))

        fun render() {
            composition.reconcile {
                traceCompositionScope("header") {
                    node("box")
                }
                traceCompositionScope("list") {
                    for (item in order.value) {
                        key(item) {
                            node("row")
                            node("label")
                        }
                    }
                }
            }
        }

        // First pass: creates 1 header node + 4 list nodes = 5 created.
        render()
        assertEquals(1L, telemetry.passCount)
        assertEquals(5, telemetry.lastPassEmittedNodes)
        assertEquals(5, telemetry.lastPassCreatedNodes)
        assertEquals(0, telemetry.lastPassMovedNodes)

        // State write reorders keyed items -> 0 created, keyed nodes moved, cause = StateWritten.
        order.value = listOf("b", "a")
        render()
        assertEquals(2L, telemetry.passCount)
        assertEquals(10L, telemetry.totalEmittedNodes)
        assertEquals(5L, telemetry.totalCreatedNodes)
        assertEquals(2, telemetry.lastPassMovedNodes)
        assertEquals(1L, telemetry.invalidationCount(PhaseReadCause.StateWritten))

        val ranked = telemetry.topScopes(limit = 5)
        assertEquals(listOf("list", "header"), ranked.map(CompositionScopeStat::name))
        assertEquals(8L, telemetry.scopeStat("list")?.emittedNodes)
        assertEquals(4L, telemetry.scopeStat("list")?.createdNodes)
        assertEquals(2L, telemetry.scopeStat("header")?.passes)

        telemetry.reset()
        assertEquals(0L, telemetry.passCount)
        assertNull(telemetry.scopeStat("list"))
    }
}
