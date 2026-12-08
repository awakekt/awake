/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.foundation

import com.awakekt.awake.compose.foundation.text.TextFieldState
import com.awakekt.awake.core.input.TextEditAction
import com.awakekt.awake.testing.allocation.assertAllocatesAtMost
import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A [TextFieldState] costs what it did before read tracking existed (#1512, stage a).
 *
 * A host that does not skip unchanged composition passes must not pay for tracking: a state is one
 * object of [STATE_BYTES] bytes, and reading it allocates nothing. The tracking state exists only for a
 * pass that asked for it.
 */
class TextFieldStateAllocationTest {
    @Test
    fun creatingStatesAllocatesWhatItDidBeforeTracking() {
        val states = arrayOfNulls<TextFieldState>(COUNT)
        val reading = readAllocation(COUNT) {
            for (i in 0 until COUNT) states[i] = TextFieldState()
        }
        println("TextFieldState: $reading")
        assertAllocatesAtMost(reading, STATE_BYTES, "creating TextFieldState")
    }

    @Test
    fun readingAllocatesNothingWithoutATrackingPass() {
        val state = TextFieldState("hello")
        var sum = 0
        val reading = readAllocation(COUNT) {
            repeat(COUNT) { sum += state.text.length + state.cursor + state.selectionStart + state.selectionEnd }
        }
        assertTrue(sum >= COUNT * 20)
        assertAllocatesNothing(reading, "reading TextFieldState")
    }

    @Test
    fun editingStillWorksWithoutATrackingPass() {
        val state = TextFieldState("ab")
        state.apply(TextEditAction.Backspace)
        state.insert("xy")
        assertEquals("axy", state.text)
        assertEquals(3, state.cursor)
    }

    private companion object {
        const val COUNT = 20_000

        // What main allocates per state, measured with the array slot included.
        const val STATE_BYTES = 56L
    }
}
