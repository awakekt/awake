/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.ui.platform

import com.awakekt.awake.compose.runtime.compositionLocalOf

/**
 * Shared pacing clock for continuous HUD updates (such as cooldown sweeps, fades, or regenerating
 * counters) so multiple pieces align onto one recomposition frame per beat instead of invalidating
 * the whole Compose tree at 60 Hz.
 *
 * Adapts automatically from [baseIntervalSeconds] (10 Hz default) down to [slowIntervalSeconds]
 * (5 Hz below ~35 FPS) and [verySlowIntervalSeconds] (4 Hz below ~20 FPS) using an allocation-free
 * EMA over clamped frame deltas.
 */
class UiBeat(
    val baseIntervalSeconds: Float = DEFAULT_INTERVAL_SECONDS,
    val slowIntervalSeconds: Float = SLOW_INTERVAL_SECONDS,
    val verySlowIntervalSeconds: Float = VERY_SLOW_INTERVAL_SECONDS,
) {
    /** Monotonic beat counter incremented each time [advance] crosses the active interval. */
    var tick: Long = 0L
        private set

    /** Optional caller-supplied floor in seconds (e.g., 0.20f on a Low graphics preset). */
    var minIntervalSeconds: Float = 0f

    private var elapsed = 0f
    private var smoothedDelta = 0f

    /** Current active interval in seconds after applying [minIntervalSeconds] and frame-time adaptation. */
    val intervalSeconds: Float
        get() {
            val floor = maxOf(baseIntervalSeconds, minIntervalSeconds)
            return when {
                smoothedDelta >= VERY_SLOW_FRAME_SECONDS -> maxOf(floor, verySlowIntervalSeconds)
                smoothedDelta >= SLOW_FRAME_SECONDS -> maxOf(floor, slowIntervalSeconds)
                else -> floor
            }
        }

    /** Advances the beat clock by [deltaSeconds], incrementing [tick] once the active interval elapses. */
    fun advance(deltaSeconds: Float) {
        if (!deltaSeconds.isFinite() || deltaSeconds <= 0f) return
        val clamped = deltaSeconds.coerceAtMost(MAX_TRACKED_DELTA_SECONDS)
        smoothedDelta = if (smoothedDelta == 0f) clamped else smoothedDelta + (clamped - smoothedDelta) * EMA_ALPHA
        elapsed += deltaSeconds
        if (elapsed < intervalSeconds) return
        elapsed = 0f
        tick += 1L
    }

    /** Default adaptive intervals and frame-time thresholds. */
    companion object {
        /** 10 Hz default HUD pacing interval. */
        const val DEFAULT_INTERVAL_SECONDS: Float = 0.10f

        /** 5 Hz interval applied when sustained frame rate drops below ~35 FPS. */
        const val SLOW_INTERVAL_SECONDS: Float = 0.20f

        /** 4 Hz interval applied when sustained frame rate drops below ~20 FPS. */
        const val VERY_SLOW_INTERVAL_SECONDS: Float = 0.25f

        private const val SLOW_FRAME_SECONDS = 0.0285f
        private const val VERY_SLOW_FRAME_SECONDS = 0.050f
        private const val MAX_TRACKED_DELTA_SECONDS = 0.25f
        private const val EMA_ALPHA = 0.125f
    }
}

/**
 * Coalesces per-frame deltas onto a [UiBeat] without allocating, eliminating copy-pasted
 * `pendingDelta` / `if (beatDue)` state machines across HUD systems.
 */
class BeatAccumulator {
    private var pendingDelta = 0f
    private var lastSeenTick = UNSET_TICK

    /**
     * Folds [delta] into this accumulator and returns the elapsed seconds to apply now:
     * - `0f` while waiting off-beat;
     * - all accumulated seconds (including [delta]) when [beat] ticks, when [beat] is `null`,
     *   or when [flushNow] is `true`.
     */
    fun collect(beat: UiBeat?, delta: Float, flushNow: Boolean = false): Float = when {
        !delta.isFinite() || delta <= 0f -> 0f
        beat == null -> flushPending() + delta
        else -> collectOnBeat(beat, delta, flushNow)
    }

    private fun collectOnBeat(beat: UiBeat, delta: Float, flushNow: Boolean): Float {
        val currentTick = beat.tick
        if (lastSeenTick == UNSET_TICK) lastSeenTick = currentTick
        val beatMoved = currentTick != lastSeenTick
        return if (flushNow || beatMoved) {
            val total = pendingDelta + delta
            pendingDelta = 0f
            lastSeenTick = currentTick
            total
        } else {
            pendingDelta += delta
            0f
        }
    }

    /** Returns any off-beat time buffered so far and clears the buffer without advancing beat sync. */
    fun flushPending(): Float {
        val total = pendingDelta
        pendingDelta = 0f
        return total
    }

    /** Clears buffered time and forgets the last observed beat tick. */
    fun reset() {
        pendingDelta = 0f
        lastSeenTick = UNSET_TICK
    }

    private companion object {
        const val UNSET_TICK = Long.MIN_VALUE
    }
}

/**
 * The shared [UiBeat] driving paced HUD updates in this composition, provided by [ComposeHost].
 */
val LocalUiBeat = compositionLocalOf<UiBeat?> { null }
