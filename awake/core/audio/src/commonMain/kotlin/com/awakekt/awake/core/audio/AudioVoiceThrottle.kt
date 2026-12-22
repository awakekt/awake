/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.audio

/**
 * Zero-allocation voice throttle for non-looping sound effects.
 *
 * Prevents dense audio bursts (such as area-of-effect impacts or simultaneous pickups) from
 * saturating Web Audio or mobile mixers by enforcing:
 * - a per-`(sourceId, clipId)` cooldown ([cooldownSeconds]),
 * - a per-clip per-frame cap ([maxSameClipPerFrame]), and
 * - a global per-frame voice cap ([maxPerFrame]).
 *
 * Backed by flat primitive arrays of size [capacity] so steady-state frame checks allocate nothing
 * and evict the oldest tracked `(sourceId, clipId)` entry when full.
 *
 * @param cooldownSeconds Minimum elapsed seconds between consecutive plays of the same clip from
 *   the same source.
 * @param maxPerFrame Maximum total voices permitted during a single frame.
 * @param maxSameClipPerFrame Maximum voices sharing the same clip identifier during a single frame.
 * @param capacity Fixed number of `(sourceId, clipId)` history slots tracked simultaneously.
 */
class AudioVoiceThrottle(
    private val cooldownSeconds: Double = DEFAULT_COOLDOWN_SECONDS,
    private val maxPerFrame: Int = DEFAULT_MAX_PER_FRAME,
    private val maxSameClipPerFrame: Int = DEFAULT_MAX_SAME_CLIP_PER_FRAME,
    capacity: Int = DEFAULT_CAPACITY,
) {
    init {
        require(cooldownSeconds.isFinite() && cooldownSeconds >= 0.0) {
            "cooldownSeconds must be finite and non-negative: $cooldownSeconds"
        }
        require(maxPerFrame >= 0) { "maxPerFrame must be non-negative: $maxPerFrame" }
        require(maxSameClipPerFrame >= 0) { "maxSameClipPerFrame must be non-negative: $maxSameClipPerFrame" }
        require(capacity > 0) { "capacity must be positive: $capacity" }
    }

    private val capacitySize = capacity
    private val sourceIds = LongArray(capacity)
    private val clipIds = arrayOfNulls<String>(capacity)
    private val lastPlayedAt = DoubleArray(capacity) { Double.NEGATIVE_INFINITY }
    private val lastPlayedFrame = LongArray(capacity)
    private var count = 0
    private var now = 0.0
    private var frameId = 1L

    /** Number of voices permitted so far during the current frame. */
    var playedThisFrame: Int = 0
        private set

    /** Advances the monotonic throttle clock by [delta] seconds and resets the per-frame counter. */
    fun beginFrame(delta: Float) {
        if (delta.isFinite() && delta > 0f) now += delta.toDouble()
        frameId++
        playedThisFrame = 0
    }

    /**
     * Returns `true` and records playback when `(sourceId, clipId)` is within cooldown and
     * per-frame burst limits.
     */
    fun allow(sourceId: Long, clipId: String): Boolean {
        if (playedThisFrame >= maxPerFrame) return false
        val slot = findSlot(sourceId, clipId)
        val cooling = matches(slot, sourceId, clipId) && now - lastPlayedAt[slot] < cooldownSeconds
        val permitted = !cooling && sameClipCountThisFrame(clipId) < maxSameClipPerFrame
        if (permitted) record(slot, sourceId, clipId)
        return permitted
    }

    /** Clears all tracked clip timestamps and resets the throttle clock. */
    fun reset() {
        for (i in 0 until count) {
            sourceIds[i] = 0L
            clipIds[i] = null
            lastPlayedAt[i] = Double.NEGATIVE_INFINITY
            lastPlayedFrame[i] = 0L
        }
        count = 0
        now = 0.0
        frameId = 1L
        playedThisFrame = 0
    }

    private fun record(slot: Int, sourceId: Long, clipId: String) {
        if (slot == count) count++
        sourceIds[slot] = sourceId
        clipIds[slot] = clipId
        lastPlayedAt[slot] = now
        lastPlayedFrame[slot] = frameId
        playedThisFrame++
    }

    private fun sameClipCountThisFrame(clipId: String): Int {
        var same = 0
        if (playedThisFrame > 0) {
            for (i in 0 until count) {
                if (lastPlayedFrame[i] == frameId && sameClip(clipIds[i], clipId)) same++
            }
        }
        return same
    }

    private fun findSlot(sourceId: Long, clipId: String): Int {
        var oldestIndex = 0
        var oldestTime = Double.POSITIVE_INFINITY
        var found = -1
        for (i in 0 until count) {
            if (sourceIds[i] == sourceId && sameClip(clipIds[i], clipId)) {
                found = i
                break
            }
            if (lastPlayedAt[i] < oldestTime) {
                oldestTime = lastPlayedAt[i]
                oldestIndex = i
            }
        }
        return when {
            found >= 0 -> found
            count < capacitySize -> count
            else -> oldestIndex
        }
    }

    private fun matches(index: Int, sourceId: Long, clipId: String): Boolean =
        index < count && sourceIds[index] == sourceId && sameClip(clipIds[index], clipId)

    private fun sameClip(a: String?, b: String): Boolean = a === b || a == b

    /** Default voice throttle limits. */
    companion object {
        /** Default minimum gap between repeated plays of one clip from the same source (50 ms). */
        const val DEFAULT_COOLDOWN_SECONDS: Double = 0.05

        /** Default maximum non-looping voices started on a single frame. */
        const val DEFAULT_MAX_PER_FRAME: Int = 12

        /** Default maximum simultaneous voices sharing one clip identifier per frame. */
        const val DEFAULT_MAX_SAME_CLIP_PER_FRAME: Int = 4

        /** Default number of `(sourceId, clipId)` history entries tracked in fixed arrays. */
        const val DEFAULT_CAPACITY: Int = 32
    }
}
