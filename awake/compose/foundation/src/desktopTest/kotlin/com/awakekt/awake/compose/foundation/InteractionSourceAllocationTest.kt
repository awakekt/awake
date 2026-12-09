/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.foundation

import com.awakekt.awake.compose.foundation.interaction.Interaction
import com.awakekt.awake.compose.foundation.interaction.InteractionSource
import com.awakekt.awake.testing.allocation.assertAllocatesAtMost
import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * An [InteractionSource] costs what it did before read tracking existed (#1512, stage a).
 *
 * A host that does not skip unchanged composition passes must not pay for tracking: creating a source
 * allocates one object of 24 bytes (three counts), and reading or emitting allocates nothing. The
 * tracking state exists only for a pass that asked for it. A plugin's install benchmark creates
 * many sources, so a few bytes more per source shows up there.
 */
class InteractionSourceAllocationTest {
    @Test
    fun creatingSourcesAllocatesWhatItDidBeforeTracking() {
        val sources = arrayOfNulls<InteractionSource>(COUNT)
        val reading = readAllocation(COUNT) {
            for (i in 0 until COUNT) sources[i] = InteractionSource()
        }
        println("InteractionSource: $reading")
        assertAllocatesAtMost(reading, SOURCE_BYTES, "creating InteractionSource")
    }

    @Test
    fun readingAndEmittingAllocateNothingWithoutATrackingPass() {
        val source = InteractionSource()
        val hover = Interaction.Hover.Enter
        val exit = Interaction.Hover.Exit(hover)
        var hovered = 0
        val reading = readAllocation(COUNT) {
            repeat(COUNT) {
                source.tryEmit(hover)
                if (source.isHovered) hovered++
                source.tryEmit(exit)
            }
        }
        assertTrue(hovered >= COUNT)
        assertAllocatesNothing(reading, "reading and emitting on InteractionSource")
    }

    @Test
    fun countsStillPairUpAndIgnoreUnmatchedEnds() {
        val source = InteractionSource()
        source.tryEmit(Interaction.Hover.Exit(Interaction.Hover.Enter))
        assertTrue(!source.isHovered)
        val press = Interaction.Press.Press
        source.tryEmit(press)
        source.tryEmit(press)
        source.tryEmit(Interaction.Press.Release(press))
        assertTrue(source.isPressed)
        source.reset()
        assertTrue(!source.isPressed)
    }

    private companion object {
        const val COUNT = 20_000

        // What main allocates per source, measured with the array slot included.
        const val SOURCE_BYTES = 24L
    }
}
