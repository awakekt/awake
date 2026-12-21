/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioVoiceThrottleTest {

    @Test
    fun enforcesPerSourceAndClipCooldownAcrossFrames() {
        val throttle = AudioVoiceThrottle(cooldownSeconds = 0.05)
        throttle.beginFrame(0.016f)
        assertTrue(throttle.allow(sourceId = 1L, clipId = "hit"))
        assertFalse(throttle.allow(sourceId = 1L, clipId = "hit"), "same source/clip blocked in same frame")
        assertTrue(throttle.allow(sourceId = 2L, clipId = "hit"), "distinct source allowed")
        assertTrue(throttle.allow(sourceId = 1L, clipId = "crit"), "distinct clip on same source allowed")

        throttle.beginFrame(0.03f)
        assertFalse(throttle.allow(sourceId = 1L, clipId = "hit"), "cooldown not yet elapsed")

        throttle.beginFrame(0.03f)
        assertTrue(throttle.allow(sourceId = 1L, clipId = "hit"), "cooldown elapsed (0.06s >= 0.05s)")
    }

    @Test
    fun enforcesSameClipCapAndGlobalPerFrameCap() {
        val throttle = AudioVoiceThrottle(
            cooldownSeconds = 0.0,
            maxPerFrame = 5,
            maxSameClipPerFrame = 2,
        )
        throttle.beginFrame(0.016f)
        assertTrue(throttle.allow(1L, "slash"))
        assertTrue(throttle.allow(2L, "slash"))
        assertFalse(throttle.allow(3L, "slash"), "exceeded maxSameClipPerFrame=2")
        assertEquals(2, throttle.playedThisFrame)

        assertTrue(throttle.allow(1L, "heal"))
        assertTrue(throttle.allow(2L, "heal"))
        assertTrue(throttle.allow(1L, "coin"))
        assertEquals(5, throttle.playedThisFrame)
        assertFalse(throttle.allow(2L, "coin"), "exceeded maxPerFrame=5")

        throttle.beginFrame(0.016f)
        assertEquals(0, throttle.playedThisFrame)
        assertTrue(throttle.allow(3L, "slash"))
    }

    @Test
    fun evictsOldestEntryWhenCapacityIsExceeded() {
        val throttle = AudioVoiceThrottle(
            cooldownSeconds = 1.0,
            maxPerFrame = 10,
            maxSameClipPerFrame = 10,
            capacity = 2,
        )
        throttle.beginFrame(0.1f)
        assertTrue(throttle.allow(1L, "a"))
        throttle.beginFrame(0.1f)
        assertTrue(throttle.allow(2L, "b"))
        throttle.beginFrame(0.1f)
        // Inserting (3, "c") evicts oldest (1, "a"), while (2, "b") remains on cooldown.
        assertTrue(throttle.allow(3L, "c"))
        assertFalse(throttle.allow(2L, "b"))
        assertTrue(throttle.allow(1L, "a"), "evicted oldest entry is no longer blocked")
    }

    @Test
    fun ignoresInvalidDeltasAndResetsCleanly() {
        val throttle = AudioVoiceThrottle(cooldownSeconds = 0.1)
        throttle.beginFrame(Float.NaN)
        throttle.beginFrame(-5f)
        assertTrue(throttle.allow(1L, "boom"))
        throttle.beginFrame(Float.POSITIVE_INFINITY)
        assertFalse(throttle.allow(1L, "boom"), "non-finite delta must not advance clock")

        throttle.reset()
        assertEquals(0, throttle.playedThisFrame)
        assertTrue(throttle.allow(1L, "boom"), "reset clears cooldown history")
    }

    @Test
    fun rejectsInvalidConfiguration() {
        assertFailsWith<IllegalArgumentException> { AudioVoiceThrottle(cooldownSeconds = -0.1) }
        assertFailsWith<IllegalArgumentException> { AudioVoiceThrottle(cooldownSeconds = Double.NaN) }
        assertFailsWith<IllegalArgumentException> { AudioVoiceThrottle(maxPerFrame = -1) }
        assertFailsWith<IllegalArgumentException> { AudioVoiceThrottle(maxSameClipPerFrame = -1) }
        assertFailsWith<IllegalArgumentException> { AudioVoiceThrottle(capacity = 0) }
    }
}
