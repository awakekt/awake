/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.game

/** Internal docking and Z-order helper backing [OverlayWindowStack]. */
internal class OverlayWindowDockTable {
    private class Rule(val hostId: String, val active: () -> Boolean)

    private val docksByChild = HashMap<String, ArrayList<Rule>>()

    fun dock(childId: String, hostId: String, active: () -> Boolean) {
        val rules = docksByChild.getOrPut(childId) { ArrayList() }
        rules.removeAll { it.hostId == hostId }
        rules.add(Rule(hostId, active))
    }

    fun undock(childId: String, hostId: String): Boolean {
        val rules = docksByChild[childId] ?: return false
        val removed = rules.removeAll { it.hostId == hostId }
        if (removed && rules.isEmpty()) docksByChild.remove(childId)
        return removed
    }

    fun activeHostOf(childId: String, openIds: Set<String>): String? {
        val rules = docksByChild[childId] ?: return null
        return rules.firstOrNull { it.hostId in openIds && it.active() }?.hostId
    }

    fun moveToFront(id: String, zOrder: MutableList<String>, openIds: Set<String>): Boolean {
        val existingIndex = zOrder.indexOf(id)
        val dockedChildren = collectDockedChildren(id, openIds)
        val shouldMove = existingIndex >= 0 && (existingIndex != zOrder.lastIndex || dockedChildren.isNotEmpty())
        if (shouldMove) {
            zOrder.removeAt(existingIndex)
            zOrder.add(id)
            for (i in 0 until dockedChildren.size) {
                val child = dockedChildren[i]
                if (zOrder.remove(child)) zOrder.add(child)
            }
        }
        return shouldMove
    }

    fun rebuildVisibleOrder(zOrder: List<String>, openIds: Set<String>, into: MutableList<String>) {
        into.clear()
        for (i in 0 until zOrder.size) {
            val id = zOrder[i]
            if (id in openIds && activeHostOf(id, openIds) == null) {
                into.add(id)
                appendDockedChildren(id, zOrder, openIds, into)
            }
        }
        for (i in 0 until zOrder.size) {
            val id = zOrder[i]
            if (id in openIds && id !in into) into.add(id)
        }
    }

    private fun collectDockedChildren(hostId: String, openIds: Set<String>): List<String> {
        var found: ArrayList<String>? = null
        for ((childId, rules) in docksByChild) {
            if (childId in openIds && rules.any { it.hostId == hostId && it.active() }) {
                (found ?: ArrayList<String>().also { found = it }).add(childId)
            }
        }
        return found ?: emptyList()
    }

    private fun appendDockedChildren(
        hostId: String,
        zOrder: List<String>,
        openIds: Set<String>,
        into: MutableList<String>,
    ) {
        for (i in 0 until zOrder.size) {
            val candidate = zOrder[i]
            if (candidate in openIds && activeHostOf(candidate, openIds) == hostId && candidate !in into) {
                into.add(candidate)
            }
        }
    }
}
