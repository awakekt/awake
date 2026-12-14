/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.host

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FrameWorkBudgetTest {
    @Test
    fun runWithinBudgetStopsWhenWallClockRunsOutAndRespectsMinUnits() {
        var nowNanos = 0L
        val budget = FrameWorkBudget(budgetMillis = 2.0, nanoTime = { nowNanos })
        budget.beginFrame()

        var queueRemaining = 10
        val done = budget.runWithinBudget(maxUnits = 10, minUnits = 1) {
            queueRemaining -= 1
            nowNanos += 900_000L // 0.9 ms per step -> 3 steps = 2.7 ms > 2.0 ms
            queueRemaining > 0
        }

        assertEquals(3, done, "runs while remaining > 0 (0ms, 0.9ms, 1.8ms -> stops at 2.7ms)")
        assertEquals(3, budget.completedUnits)
        assertEquals(1, budget.yieldedCount)
        assertTrue(budget.isExhausted)
        assertEquals(0.0, budget.remainingMillis)

        // Second subsystem in the same frame still gets its guaranteed minUnits = 1 without starving,
        // or 0 if minUnits = 0.
        var secondRan = 0
        val skipped = budget.runWithinBudget(maxUnits = 5, minUnits = 0) {
            secondRan += 1
            true
        }
        assertEquals(0, skipped)
        assertEquals(0, secondRan)
        assertEquals(2, budget.yieldedCount)

        val guaranteed = budget.runWithinBudget(maxUnits = 5, minUnits = 1) {
            secondRan += 1
            true
        }
        assertEquals(1, guaranteed)
        assertEquals(1, secondRan)

        budget.finishFrame()
        assertEquals(1L, budget.totalFrames)
        assertEquals(1L, budget.overBudgetFrames)
    }

    @Test
    fun finishFrameOnlyCountsOverrunsAndBeginFrameAutoClosesPreviousFrame() {
        var nowNanos = 0L
        val budget = FrameWorkBudget(budgetMillis = 4.0, nanoTime = { nowNanos })

        budget.beginFrame()
        nowNanos += 1_500_000L // 1.5 ms -> under budget
        budget.beginFrame() // auto-closes frame 1
        assertEquals(0L, budget.overBudgetFrames)
        assertEquals(2L, budget.totalFrames)

        nowNanos += 5_000_000L // 5.0 ms -> over budget
        budget.finishFrame()
        budget.finishFrame() // idempotent
        assertEquals(1L, budget.overBudgetFrames)

        budget.resetStats()
        assertEquals(0L, budget.totalFrames)
        assertEquals(0L, budget.overBudgetFrames)
    }

    @Test
    fun rejectsNonPositiveOrNonFiniteBudgets() {
        assertFailsWith<IllegalArgumentException> { FrameWorkBudget(budgetMillis = 0.0) }
        assertFailsWith<IllegalArgumentException> { FrameWorkBudget(budgetMillis = -1.0) }
        assertFailsWith<IllegalArgumentException> { FrameWorkBudget(budgetMillis = Double.NaN) }
        assertFailsWith<IllegalArgumentException> { FrameWorkBudget(budgetMillis = Double.POSITIVE_INFINITY) }
        val budget = FrameWorkBudget(budgetMillis = 2.0)
        budget.beginFrame()
        assertFalse(budget.isExhausted)
    }
}
