/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.audio

/**
 * Tracks finite-duration one-shot [SoundHandle] instances and guarantees bounded concurrency,
 * bounded aggregate static PCM byte usage, and timely release on backends whose static tracks
 * remain in a playing state after buffer completion.
 */
internal class OneShotTrackReaper(
    private val nowMs: () -> Long,
    private val maxConcurrent: Int = DEFAULT_MAX_CONCURRENT_ONE_SHOTS,
    private val reapMarginMs: Long = DEFAULT_REAP_MARGIN_MS,
    private val maxStaticBytes: Int = Int.MAX_VALUE,
) {
    init {
        require(maxConcurrent > 0) { "maxConcurrent must be positive, got $maxConcurrent." }
        require(reapMarginMs >= 0L) { "reapMarginMs must be non-negative, got $reapMarginMs." }
        require(maxStaticBytes > 0) { "maxStaticBytes must be positive, got $maxStaticBytes." }
    }

    private data class TrackedHandle(
        val handle: SoundHandle,
        val expiresAtMs: Long,
        val staticBytes: Int,
    )

    private val tracked = ArrayDeque<TrackedHandle>()

    val activeCount: Int
        get() = tracked.size

    var activeStaticBytes: Int = 0
        private set

    fun reap() {
        if (tracked.isEmpty()) return
        val now = nowMs()
        var index = 0
        while (index < tracked.size) {
            val entry = tracked[index]
            if (now >= entry.expiresAtMs || !entry.handle.isPlaying) {
                evictAt(index)
            } else {
                index++
            }
        }
    }

    fun reserveSlot(requestedStaticBytes: Int = 0, reservedStaticBytes: Int = 0) {
        reap()
        while (tracked.size >= maxConcurrent && tracked.isNotEmpty()) {
            evictAt(0)
        }
        evictStaticBytesFor(requestedStaticBytes, reservedStaticBytes)
    }

    fun reserveStaticBytes(requestedStaticBytes: Int, reservedStaticBytes: Int = 0) {
        reap()
        evictStaticBytesFor(requestedStaticBytes, reservedStaticBytes)
    }

    fun canFitStaticBytes(requestedStaticBytes: Int, reservedStaticBytes: Int = 0): Boolean =
        activeStaticBytes.toLong() + reservedStaticBytes.toLong() + requestedStaticBytes.toLong() <= maxStaticBytes.toLong()

    fun track(handle: SoundHandle, durationMillis: Long, staticBytes: Int = 0) {
        val bytes = staticBytes.coerceAtLeast(0)
        val expiresAtMs = nowMs() + durationMillis.coerceAtLeast(0L) + reapMarginMs
        tracked.addLast(TrackedHandle(handle = handle, expiresAtMs = expiresAtMs, staticBytes = bytes))
        activeStaticBytes += bytes
    }

    fun remove(handle: SoundHandle) {
        val index = tracked.indexOfFirst { it.handle === handle }
        if (index >= 0) {
            val removed = tracked.removeAt(index)
            activeStaticBytes = (activeStaticBytes - removed.staticBytes).coerceAtLeast(0)
        }
    }

    fun stopAll() {
        while (tracked.isNotEmpty()) {
            evictAt(0)
        }
        activeStaticBytes = 0
    }

    private fun evictStaticBytesFor(requestedStaticBytes: Int, reservedStaticBytes: Int) {
        if (requestedStaticBytes <= 0) return
        while (!canFitStaticBytes(requestedStaticBytes, reservedStaticBytes)) {
            val oldestStaticIndex = tracked.indexOfFirst { it.staticBytes > 0 }
            if (oldestStaticIndex < 0) break
            evictAt(oldestStaticIndex)
        }
    }

    private fun evictAt(index: Int) {
        val removed = tracked.removeAt(index)
        activeStaticBytes = (activeStaticBytes - removed.staticBytes).coerceAtLeast(0)
        removed.handle.stop()
    }

    companion object {
        const val DEFAULT_MAX_CONCURRENT_ONE_SHOTS: Int = 16
        const val DEFAULT_REAP_MARGIN_MS: Long = 150L
    }
}
