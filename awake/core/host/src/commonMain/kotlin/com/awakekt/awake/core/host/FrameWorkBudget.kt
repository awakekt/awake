/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.host

import kotlin.time.TimeSource

/**
 * Shared wall-clock per-frame work budget for coordinating streaming, spawning, decoding, and other
 * incremental subsystems across one frame without stacking unbounded frame spikes.
 *
 * Call [beginFrame] once at the start of a frame, let each participating subsystem run incremental
 * steps through [runWithinBudget] or by polling [hasRemaining], and optionally call [finishFrame]
 * at the end of the frame to record overrun statistics.
 *
 * Steady-state calls allocate nothing.
 *
 * @param budgetMillis Default wall-clock budget per frame in milliseconds.
 * @param nanoTime Monotonic nanosecond clock source; defaults to [TimeSource.Monotonic].
 */
class FrameWorkBudget(
    budgetMillis: Double = DEFAULT_BUDGET_MILLIS,
    private val nanoTime: () -> Long = defaultMonotonicNanos(),
) {
    /** Default per-frame budget in milliseconds applied by [beginFrame] when no override is given. */
    var budgetMillis: Double = validateBudget(budgetMillis)
        set(value) {
            field = validateBudget(value)
        }

    /** Active budget in milliseconds for the frame started by the latest [beginFrame]. */
    var activeBudgetMillis: Double = this.budgetMillis
        private set

    private var frameStartNanos: Long = nanoTime()
    private var activeBudgetNanos: Long = millisToNanos(this.budgetMillis)
    private var frameOpen: Boolean = false

    /** Units of work recorded via [recordUnit] or [runWithinBudget] during the current frame. */
    var completedUnits: Int = 0
        private set

    /** Times a subsystem yielded remaining work because the budget ran out during the current frame. */
    var yieldedCount: Int = 0
        private set

    /** Total frames started by [beginFrame] since construction or the last [resetStats]. */
    var totalFrames: Long = 0L
        private set

    /** Total frames whose elapsed work time exceeded [activeBudgetMillis]. */
    var overBudgetFrames: Long = 0L
        private set

    /** Elapsed wall-clock time since [beginFrame], in milliseconds. */
    val elapsedMillis: Double
        get() = (nanoTime() - frameStartNanos).coerceAtLeast(0L) / NANOS_PER_MILLI

    /** Remaining wall-clock budget for the current frame, in milliseconds, clamped to `0.0`. */
    val remainingMillis: Double
        get() = (activeBudgetMillis - elapsedMillis).coerceAtLeast(0.0)

    /** Whether the active wall-clock budget for the current frame has been exhausted. */
    val isExhausted: Boolean
        get() = !hasRemaining()

    /**
     * Starts a new budgeted frame using [overrideBudgetMillis] (defaulting to [budgetMillis]).
     *
     * If the previous frame was not explicitly closed with [finishFrame], its overrun status is
     * recorded before resetting the per-frame counters.
     *
     * @param overrideBudgetMillis Per-frame budget override in milliseconds.
     */
    fun beginFrame(overrideBudgetMillis: Double = budgetMillis) {
        if (frameOpen) finishFrame()
        val validated = validateBudget(overrideBudgetMillis)
        activeBudgetMillis = validated
        activeBudgetNanos = millisToNanos(validated)
        frameStartNanos = nanoTime()
        completedUnits = 0
        yieldedCount = 0
        totalFrames += 1L
        frameOpen = true
    }

    /** Returns `true` while elapsed frame time since [beginFrame] is strictly below [activeBudgetMillis]. */
    fun hasRemaining(): Boolean = (nanoTime() - frameStartNanos) < activeBudgetNanos

    /** Records that one unit of budgeted work completed during the current frame. */
    fun recordUnit() {
        completedUnits += 1
    }

    /** Records that a subsystem deferred remaining work to a future frame due to budget exhaustion. */
    fun recordYield() {
        yieldedCount += 1
    }

    /**
     * Closes the current frame and updates [overBudgetFrames] if elapsed time reached or exceeded
     * [activeBudgetMillis]. Idempotent when called more than once for the same frame.
     */
    fun finishFrame() {
        if (!frameOpen) return
        if ((nanoTime() - frameStartNanos) >= activeBudgetNanos) {
            overBudgetFrames += 1L
        }
        frameOpen = false
    }

    /**
     * Runs [step] repeatedly while more work exists, up to [maxUnits] iterations, stopping once
     * [hasRemaining] becomes `false` after at least [minUnits] steps have run.
     *
     * [step] returns `true` when it performed a unit of work (and more work may remain) or `false`
     * when the caller's queue is drained. When [step] stops early because the budget is exhausted
     * before reaching [maxUnits], [recordYield] is called automatically.
     *
     * @param maxUnits Maximum number of steps to run in this frame.
     * @param minUnits Guaranteed minimum steps to run when work exists, preventing starvation.
     * @param step Incremental work unit returning `true` if work was done or `false` if drained.
     * @return Number of work units completed during this call.
     */
    inline fun runWithinBudget(
        maxUnits: Int = Int.MAX_VALUE,
        minUnits: Int = 1,
        step: () -> Boolean,
    ): Int {
        require(maxUnits >= 0) { "maxUnits must be non-negative, was $maxUnits" }
        require(minUnits >= 0) { "minUnits must be non-negative, was $minUnits" }
        var done = 0
        var active = true
        while (active && done < maxUnits) {
            if (done >= minUnits && !hasRemaining()) {
                recordYield()
                active = false
            } else if (!step()) {
                active = false
            } else {
                done += 1
                recordUnit()
            }
        }
        return done
    }

    /** Resets cumulative frame and overrun counters without altering [budgetMillis]. */
    fun resetStats() {
        totalFrames = 0L
        overBudgetFrames = 0L
        completedUnits = 0
        yieldedCount = 0
    }

    /** Standard frame-work budget presets in milliseconds. */
    companion object {
        /** Balanced desktop streaming budget (~25% of a 60 fps frame). */
        const val DEFAULT_BUDGET_MILLIS: Double = 4.0

        /** Conservative handheld/mobile streaming budget leaving headroom for tile-GPU submission. */
        const val MOBILE_BUDGET_MILLIS: Double = 2.5

        /** Tight post-teleport settle budget so newly entered dense areas stream without stutter. */
        const val SETTLE_BUDGET_MILLIS: Double = 2.0

        private const val NANOS_PER_MILLI: Double = 1_000_000.0

        private fun validateBudget(millis: Double): Double {
            require(millis.isFinite() && millis > 0.0) { "budgetMillis must be finite and positive, was $millis" }
            return millis
        }

        private fun millisToNanos(millis: Double): Long = (millis * NANOS_PER_MILLI).toLong().coerceAtLeast(1L)

        private fun defaultMonotonicNanos(): () -> Long {
            val origin = TimeSource.Monotonic.markNow()
            return { origin.elapsedNow().inWholeNanoseconds }
        }
    }
}
