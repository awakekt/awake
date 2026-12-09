/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.runtime

import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import kotlin.test.Test

private class CountingPolledInt(var revision: Int) : PolledIntState() {
    override fun readInt(): Int = revision
}

/**
 * Verifies that [PolledIntState] reads and `isInvalid` checks allocate zero bytes even when
 * values exceed JVM's `-128..127` integer cache (where `PolledState<Int>` boxes every read).
 */
class PolledIntStateAllocationTest {

    @Test
    fun steadyStatePolledIntReadsAndInvalidationChecksAllocateNothingAboveIntegerCache() {
        val root = FakeNode()
        val composition = Composition(FakeApplier(root), root)
        val first = CountingPolledInt(START_REVISION)
        val second = CountingPolledInt(START_REVISION + 10_000)
        val secondDelegated by second
        var sink = 0
        val content: context(Composer)
        () -> Unit = {
            repeat(READS_PER_PASS) {
                sink += first.intValue + secondDelegated
            }
        }

        // Warm up before measuring.
        repeat(WARM_UP_PASSES) {
            first.revision++
            second.revision++
            composition.reconcile(content)
            if (composition.isInvalid) sink++
        }

        val reading = readAllocation(unitsPerWindow = PASSES) {
            repeat(PASSES) {
                first.revision++
                second.revision++
                composition.reconcile(content)
                if (composition.isInvalid) sink++
            }
        }
        assertAllocatesNothing(reading, "PolledIntState tracked reads and isInvalid above 127 (sink=$sink)")
    }

    @Test
    fun phaseReadsWithPolledIntAllocatesNothingAboveIntegerCache() {
        val reads = PhaseReads()
        val counter = CountingPolledInt(START_REVISION)
        var sink = 0

        repeat(WARM_UP_PASSES) {
            counter.revision++
            reads.beginPass()
            reads.recording {
                repeat(READS_PER_PASS) { sink += counter.intValue }
            }
            if (reads.isInvalid) sink++
        }

        val reading = readAllocation(unitsPerWindow = PASSES) {
            repeat(PASSES) {
                counter.revision++
                reads.beginPass()
                reads.recording {
                    repeat(READS_PER_PASS) { sink += counter.intValue }
                }
                if (reads.isInvalid) sink++
            }
        }
        assertAllocatesNothing(reading, "PhaseReads recording/polling PolledIntState above 127 (sink=$sink)")
    }

    private companion object {
        const val START_REVISION = 10_000
        const val READS_PER_PASS = 16
        const val WARM_UP_PASSES = 2_000
        const val PASSES = 2_000
    }
}
