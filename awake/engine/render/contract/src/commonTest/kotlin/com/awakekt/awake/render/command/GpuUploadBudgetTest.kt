/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.command

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GpuUploadBudgetTest {
    @Test
    fun enforcesByteCountAndWallClockLimitsWhileGuaranteeingFirstAndRequiredUploads() {
        var nowNanos = 0L
        val budget = GpuUploadBudget(
            maxBytesPerFrame = 1024L,
            maxUploadsPerFrame = 3,
            maxMillisPerFrame = 2.0,
            nanoTime = { nowNanos },
        )
        budget.beginFrame()

        // First upload always succeeds even if larger than maxBytesPerFrame so large assets never starve.
        assertTrue(budget.canUpload(2048L))
        budget.recordUpload(2048L)

        // Second non-required upload is blocked by bytes.
        assertFalse(budget.canUpload(16L))
        budget.recordDeferred()

        // Required uploads (for example UI font atlases) bypass throttle.
        assertTrue(budget.canUpload(512L, required = true))
        budget.recordUpload(512L)
        assertEquals(2560L, budget.frameUploadedBytes)
        assertEquals(2, budget.frameUploadCount)
        assertEquals(1, budget.frameDeferredCount)

        // Next frame resets per-frame limits while retaining cumulative totals.
        budget.beginFrame()
        assertTrue(budget.canUpload(256L))
        budget.recordUpload(256L)
        nowNanos += 2_500_000L // 2.5 ms > 2.0 ms wall-clock cap
        assertFalse(budget.canUpload(16L))

        assertEquals(2816L, budget.totalUploadedBytes)
        assertEquals(3L, budget.totalUploads)
        assertEquals(1L, budget.totalDeferred)

        budget.resetStats()
        assertEquals(0L, budget.totalUploadedBytes)
        assertEquals(0L, budget.totalUploads)
        assertEquals(0L, budget.totalDeferred)
    }

    @Test
    fun enforcesUploadCountLimit() {
        val budget = GpuUploadBudget(
            maxBytesPerFrame = 10_000L,
            maxUploadsPerFrame = 2,
            maxMillisPerFrame = 10.0,
            nanoTime = { 0L },
        )
        budget.beginFrame()
        assertTrue(budget.canUpload(100L))
        budget.recordUpload(100L)
        assertTrue(budget.canUpload(100L))
        budget.recordUpload(100L)
        assertFalse(budget.canUpload(100L))
    }
}
