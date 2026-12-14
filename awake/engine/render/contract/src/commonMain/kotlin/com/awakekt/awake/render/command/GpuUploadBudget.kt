/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.command

import kotlin.time.TimeSource

/**
 * Per-frame byte, count, and wall-clock upload throttle for deferred GPU asset uploads (such as
 * streamed meshes, textures, or atlas pages).
 *
 * Prevents bursty streaming frames from saturating staging memory or causing multi-frame transfer
 * hitches while guaranteeing forward progress: the first upload of a frame (or any upload marked
 * `required = true`) is always permitted so a single large asset never starves indefinitely.
 *
 * Steady-state calls allocate nothing.
 *
 * @property maxBytesPerFrame Soft byte ceiling for non-required uploads in one frame.
 * @property maxUploadsPerFrame Maximum number of non-required uploads in one frame.
 * @property maxMillisPerFrame Wall-clock time budget in milliseconds for one frame's uploads.
 * @param nanoTime Monotonic nanosecond clock source; defaults to [TimeSource.Monotonic].
 */
class GpuUploadBudget(
    val maxBytesPerFrame: Long = DESKTOP_MAX_BYTES_PER_FRAME,
    val maxUploadsPerFrame: Int = DESKTOP_MAX_UPLOADS_PER_FRAME,
    val maxMillisPerFrame: Double = DESKTOP_MAX_MILLIS_PER_FRAME,
    private val nanoTime: () -> Long = defaultMonotonicNanos(),
) {
    private val maxNanosPerFrame: Long
    private var frameStartNanos: Long = nanoTime()

    /** Bytes uploaded during the current frame. */
    var frameUploadedBytes: Long = 0L
        private set

    /** Number of uploads recorded during the current frame. */
    var frameUploadCount: Int = 0
        private set

    /** Number of uploads deferred during the current frame. */
    var frameDeferredCount: Int = 0
        private set

    /** Cumulative bytes uploaded since construction or [resetStats]. */
    var totalUploadedBytes: Long = 0L
        private set

    /** Cumulative uploads recorded since construction or [resetStats]. */
    var totalUploads: Long = 0L
        private set

    /** Cumulative uploads deferred since construction or [resetStats]. */
    var totalDeferred: Long = 0L
        private set

    init {
        require(maxBytesPerFrame > 0L) { "maxBytesPerFrame must be positive, was $maxBytesPerFrame" }
        require(maxUploadsPerFrame > 0) { "maxUploadsPerFrame must be positive, was $maxUploadsPerFrame" }
        require(maxMillisPerFrame.isFinite() && maxMillisPerFrame > 0.0) {
            "maxMillisPerFrame must be finite and positive, was $maxMillisPerFrame"
        }
        maxNanosPerFrame = if (maxMillisPerFrame >= MAX_SAFE_MILLIS) {
            Long.MAX_VALUE
        } else {
            (maxMillisPerFrame * NANOS_PER_MILLI).toLong().coerceAtLeast(1L)
        }
    }

    /** Elapsed upload window time in milliseconds since the latest [beginFrame]. */
    val elapsedMillis: Double
        get() = (nanoTime() - frameStartNanos).coerceAtLeast(0L) / NANOS_PER_MILLI

    /** Resets per-frame counters and stamps the start of a new upload frame. */
    fun beginFrame() {
        frameStartNanos = nanoTime()
        frameUploadedBytes = 0L
        frameUploadCount = 0
        frameDeferredCount = 0
    }

    /**
     * Returns `true` if an upload of [estimatedBytes] fits within this frame's remaining byte,
     * count, and wall-clock limits.
     *
     * Always returns `true` when [required] is `true` or when no upload has yet occurred in this
     * frame (`frameUploadCount == 0`) so oversized assets still make forward progress.
     *
     * @param estimatedBytes Estimated GPU byte size of the pending upload.
     * @param required When `true`, bypasses frame throttling for latency-critical uploads (such as UI).
     * @return `true` if the caller should upload now, `false` if it should defer to a later frame.
     */
    fun canUpload(estimatedBytes: Long, required: Boolean = false): Boolean {
        require(estimatedBytes >= 0L) { "estimatedBytes must be non-negative, was $estimatedBytes" }
        return when {
            required || frameUploadCount == 0 -> true
            frameUploadCount >= maxUploadsPerFrame -> false
            maxBytesPerFrame != Long.MAX_VALUE && frameUploadedBytes + estimatedBytes > maxBytesPerFrame -> false
            else -> (nanoTime() - frameStartNanos) < maxNanosPerFrame
        }
    }

    /**
     * Records a completed upload of [bytes] against both per-frame and cumulative counters.
     *
     * @param bytes Number of bytes uploaded.
     */
    fun recordUpload(bytes: Long) {
        require(bytes >= 0L) { "bytes must be non-negative, was $bytes" }
        frameUploadedBytes += bytes
        frameUploadCount += 1
        totalUploadedBytes += bytes
        totalUploads += 1L
    }

    /** Records that an upload was deferred to a later frame due to budget limits. */
    fun recordDeferred() {
        frameDeferredCount += 1
        totalDeferred += 1L
    }

    /** Resets cumulative statistics without modifying per-frame limits. */
    fun resetStats() {
        totalUploadedBytes = 0L
        totalUploads = 0L
        totalDeferred = 0L
        frameUploadedBytes = 0L
        frameUploadCount = 0
        frameDeferredCount = 0
    }

    /** Standard upload budget presets for desktop, mobile, and unthrottled usage. */
    companion object {
        /** Default desktop byte budget per frame (8 MiB). */
        const val DESKTOP_MAX_BYTES_PER_FRAME: Long = 8L * 1024L * 1024L

        /** Default desktop upload count per frame. */
        const val DESKTOP_MAX_UPLOADS_PER_FRAME: Int = 16

        /** Default desktop wall-clock upload window per frame in milliseconds. */
        const val DESKTOP_MAX_MILLIS_PER_FRAME: Double = 3.0

        /** Default mobile byte budget per frame (2 MiB). */
        const val MOBILE_MAX_BYTES_PER_FRAME: Long = 2L * 1024L * 1024L

        /** Default mobile upload count per frame. */
        const val MOBILE_MAX_UPLOADS_PER_FRAME: Int = 6

        /** Default mobile wall-clock upload window per frame in milliseconds. */
        const val MOBILE_MAX_MILLIS_PER_FRAME: Double = 1.5

        private const val NANOS_PER_MILLI: Double = 1_000_000.0
        private const val MAX_SAFE_MILLIS: Double = 9_000_000_000_000.0

        /** Creates a balanced desktop GPU upload budget. */
        fun desktop(): GpuUploadBudget = GpuUploadBudget(
            maxBytesPerFrame = DESKTOP_MAX_BYTES_PER_FRAME,
            maxUploadsPerFrame = DESKTOP_MAX_UPLOADS_PER_FRAME,
            maxMillisPerFrame = DESKTOP_MAX_MILLIS_PER_FRAME,
        )

        /** Creates a conservative mobile GPU upload budget to avoid tile-GPU stalls and staging spikes. */
        fun mobile(): GpuUploadBudget = GpuUploadBudget(
            maxBytesPerFrame = MOBILE_MAX_BYTES_PER_FRAME,
            maxUploadsPerFrame = MOBILE_MAX_UPLOADS_PER_FRAME,
            maxMillisPerFrame = MOBILE_MAX_MILLIS_PER_FRAME,
        )

        /** Creates an unthrottled upload budget for tools, tests, or initial loading screens. */
        fun unlimited(): GpuUploadBudget = GpuUploadBudget(
            maxBytesPerFrame = Long.MAX_VALUE,
            maxUploadsPerFrame = Int.MAX_VALUE,
            maxMillisPerFrame = MAX_SAFE_MILLIS,
        )

        private fun defaultMonotonicNanos(): () -> Long {
            val origin = TimeSource.Monotonic.markNow()
            return { origin.elapsedNow().inWholeNanoseconds }
        }
    }
}
