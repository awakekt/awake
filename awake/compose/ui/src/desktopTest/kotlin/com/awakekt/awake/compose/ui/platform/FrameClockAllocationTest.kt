/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.ui.platform

import com.awakekt.awake.compose.runtime.PhaseReads
import com.awakekt.awake.compose.runtime.recording
import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Verifies [FrameClock.deltaSeconds] and [FrameClock.totalSeconds] allocate zero bytes under
 * tracked reads once frame revisions exceed JVM's `-128..127` integer cache.
 */
class FrameClockAllocationTest {

    @Test
    fun trackedFrameClockReadsAllocateNothingPastIntegerCache() {
        val clock = FrameClock()
        val reads = PhaseReads()
        var sink = 0f

        // Advance well past 127 so revision cannot hit JVM's Integer.valueOf cache.
        repeat(WARM_UP_FRAMES) {
            clock.advance(FRAME_DELTA)
            reads.beginPass()
            reads.recording { sink += clock.deltaSeconds + clock.totalSeconds }
        }
        assertFalse(reads.isInvalid)
        clock.advance(FRAME_DELTA)
        assertTrue(reads.isInvalid)

        val reading = readAllocation(unitsPerWindow = MEASURED_FRAMES) {
            repeat(MEASURED_FRAMES) {
                clock.advance(FRAME_DELTA)
                reads.beginPass()
                reads.recording {
                    sink += clock.deltaSeconds + clock.totalSeconds
                }
                if (reads.isInvalid) sink += 1f
            }
        }
        assertAllocatesNothing(reading, "FrameClock tracked reads past revision 127 (sink=$sink)")
    }

    private companion object {
        const val FRAME_DELTA = 1f / 60f
        const val WARM_UP_FRAMES = 500
        const val MEASURED_FRAMES = 2_000
    }
}
