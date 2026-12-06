/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.runtime

import kotlin.test.Test
import kotlin.test.assertEquals

private object EffectBox

class EffectsTest {
    private val root = FakeNode()

    private fun pass(content: context(Composer) () -> Unit) {
        reconcile(FakeApplier(root), root, content)
    }

    @Test
    fun disposableEffectRunsOnEnterRestartsOnKeyChangeAndDisposesOnLeave() {
        val log = mutableListOf<String>()
        var show = true
        var activeKey = "alpha"

        val content: context(Composer)
        () -> Unit = {
            if (show) {
                key("panel") {
                    node(
                        EffectBox,
                        content = {
                            DisposableEffect(activeKey) {
                                val captured = activeKey
                                log += "enter:$captured"
                                onDispose { log += "dispose:$captured" }
                            }
                        },
                    )
                }
            }
        }

        // First pass enters; unchanged second pass does nothing.
        pass(content)
        pass(content)
        assertEquals(listOf("enter:alpha"), log)

        // Changing key disposes the old effect and enters the new one.
        activeKey = "beta"
        pass(content)
        assertEquals(listOf("enter:alpha", "dispose:alpha", "enter:beta"), log)

        // Removing the branch disposes the active effect.
        show = false
        pass(content)
        assertEquals(listOf("enter:alpha", "dispose:alpha", "enter:beta", "dispose:beta"), log)
    }

    @Test
    fun multiKeyDisposableEffectAndSideEffectWorkAcrossPasses() {
        val events = mutableListOf<String>()
        var k1 = 1
        var k2 = "a"
        var k3 = true
        var published = 0

        val content: context(Composer)
        () -> Unit = {
            node(
                EffectBox,
                content = {
                    DisposableEffect(k1, k2, k3) {
                        val tag = "$k1-$k2-$k3"
                        events += "start:$tag"
                        onDispose { events += "stop:$tag" }
                    }
                    SideEffect { published++ }
                },
            )
        }

        pass(content)
        pass(content)
        assertEquals(listOf("start:1-a-true"), events)
        assertEquals(2, published)

        k3 = false
        pass(content)
        assertEquals(listOf("start:1-a-true", "stop:1-a-true", "start:1-a-false"), events)
        assertEquals(3, published)
    }
}
