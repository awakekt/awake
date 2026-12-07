/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.audio

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class AndroidStreamingSfxTest {

    @Test
    fun computeStreamTailDrainMillisCoversLowSampleRateMonoClipsWithoutTruncation() {
        val ring = SFX_STREAM_BUFFER_BYTES // 32 KiB
        val largePcm = 256 * 1024

        // 48 kHz stereo 16-bit: 32768 / 192000 = 171 ms + 120 ms margin = 291 ms.
        val drain48Stereo = computeStreamTailDrainMillis(ring, largePcm, sampleRate = 48_000, channels = 2, bitsPerSample = 16)
        assertTrue(drain48Stereo in 200L..400L, "Expected ~291 ms for 48 kHz stereo, got $drain48Stereo")

        // 22.05 kHz mono 16-bit: 32768 / 44100 = 743 ms -> must not truncate.
        val drain22Mono = computeStreamTailDrainMillis(ring, largePcm, sampleRate = 22_050, channels = 1, bitsPerSample = 16)
        assertTrue(drain22Mono >= 744L, "22.05 kHz mono 32 KiB ring requires >= 744 ms drain, got $drain22Mono")

        // 11.025 kHz mono 16-bit: 32768 / 22050 = 1486 ms -> requires cap >= 1600 ms so it never truncates.
        val drain11Mono = computeStreamTailDrainMillis(ring, largePcm, sampleRate = 11_025, channels = 1, bitsPerSample = 16)
        assertTrue(drain11Mono >= 1_487L, "11.025 kHz mono 32 KiB ring requires >= 1487 ms drain, got $drain11Mono")
        assertTrue(SFX_STREAM_MAX_DRAIN_MS >= 1_600L, "Drain cap must be >= 1600 ms")

        // Short fallback clip smaller than 32 KiB scales to actual clip bytes rather than full ring.
        val shortFallback = computeStreamTailDrainMillis(ring, totalPcmBytes = 4_410, sampleRate = 22_050, channels = 1, bitsPerSample = 16)
        assertTrue(shortFallback in 100L..250L, "Short 100 ms clip should wait ~220 ms, got $shortFallback")

        // Ultra-low sample rate caps cleanly; invalid format returns 0.
        val ultraLow = computeStreamTailDrainMillis(ring, largePcm, sampleRate = 1_000, channels = 1, bitsPerSample = 8)
        assertEquals(SFX_STREAM_MAX_DRAIN_MS, ultraLow)
        assertEquals(0L, computeStreamTailDrainMillis(ring, totalPcmBytes = 0, sampleRate = 44_100, channels = 1, bitsPerSample = 16))
        assertEquals(0L, computeStreamTailDrainMillis(ring, largePcm, sampleRate = 0, channels = 1, bitsPerSample = 16))
    }

    @Test
    fun streamingSfxNaturalCompletionDrainsTailAndReleasesTrackExactlyOnce() {
        val pcm = ByteArray(20_000) { index -> (index and 0x7F).toByte() }
        val sink = FakePcmTrackSink()
        val observedDrainMs = mutableListOf<Long>()
        val finishedCallbacks = AtomicInteger(0)

        val handle = AndroidStreamingSfxHandle(
            sink = sink,
            spec = StreamingSfxSpec(
                pcm = pcm,
                alignedSize = pcm.size,
                loop = false,
                tailDrainMillis = 864L,
                initialVolume = 0.75f,
                initialPan = -0.5f,
                computeEffectiveVolume = { v -> v * 0.5f },
                onFinished = { finishedCallbacks.incrementAndGet() },
                sleepDrain = { ms -> observedDrainMs += ms },
            ),
        )
        handle.start()
        handle.awaitWriterForTest()

        assertContentEquals(pcm, sink.writtenBytes())
        assertEquals(listOf(864L), observedDrainMs)
        assertEquals(1, sink.stopAfterDrainCount.get())
        assertEquals(1, sink.releaseCount.get(), "Track must be released exactly once on natural completion")
        assertFalse(sink.touchedAfterRelease.get(), "Sink must never be accessed after release()")
        assertFalse(handle.isPlaying)
        assertTrue(finishedCallbacks.get() >= 1)

        // Calling stop() after natural completion must not release a second time or touch sink.
        handle.stop()
        assertEquals(1, sink.releaseCount.get())
        assertFalse(sink.touchedAfterRelease.get())
    }

    @Test
    fun streamingSfxStopInterruptsTailDrainImmediatelyAndReleasesSafely() {
        val pcm = ByteArray(4_096) { 1 }
        val sink = FakePcmTrackSink()
        val enteredDrain = CountDownLatch(1)
        val drainInterrupted = AtomicBoolean(false)

        val handle = AndroidStreamingSfxHandle(
            sink = sink,
            spec = StreamingSfxSpec(
                pcm = pcm,
                alignedSize = pcm.size,
                loop = false,
                tailDrainMillis = 1_600L,
                initialVolume = 1f,
                initialPan = 0f,
                computeEffectiveVolume = { it },
                onFinished = {},
                sleepDrain = { ms ->
                    enteredDrain.countDown()
                    try {
                        Thread.sleep(ms)
                    } catch (interrupted: InterruptedException) {
                        drainInterrupted.set(true)
                        throw interrupted
                    }
                },
            ),
        )
        handle.start()
        assertTrue(enteredDrain.await(2, TimeUnit.SECONDS), "Writer should enter tail drain wait")

        val stopStartNanos = System.nanoTime()
        handle.stop()
        handle.awaitWriterForTest(timeoutMs = 1_000L)
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stopStartNanos)

        assertTrue(drainInterrupted.get(), "stop() must interrupt tail drain immediately")
        assertTrue(elapsedMs < 600L, "stop() must return promptly instead of waiting 1600 ms (took ${elapsedMs}ms)")
        assertEquals(1, sink.pauseFlushStopCount.get())
        assertEquals(1, sink.releaseCount.get(), "Dual-owner ref-count must release track exactly once")
        assertFalse(sink.touchedAfterRelease.get())
        assertFalse(handle.isPlaying)
    }

    @Test
    fun streamingSfxPropagatesMasterSfxVolumeAndPanChangesWhilePlaying() {
        var master = 1.0f
        var sfx = 1.0f
        val sink = FakePcmTrackSink()
        val writeBlocked = CountDownLatch(1)
        val releaseWrite = CountDownLatch(1)
        sink.onBeforeWrite = {
            writeBlocked.countDown()
            releaseWrite.await(2, TimeUnit.SECONDS)
        }

        val handle = AndroidStreamingSfxHandle(
            sink = sink,
            spec = StreamingSfxSpec(
                pcm = ByteArray(1_024),
                alignedSize = 1_024,
                loop = false,
                tailDrainMillis = 0L,
                initialVolume = 0.5f,
                initialPan = 0.0f,
                computeEffectiveVolume = { userVol -> (master * sfx * userVol).coerceIn(0f, 1f) },
                onFinished = {},
                sleepDrain = {},
            ),
        )
        handle.start()
        assertTrue(writeBlocked.await(2, TimeUnit.SECONDS))

        master = 0.5f
        sfx = 0.8f
        handle.applyCurrentVolumes()
        assertEquals(0.2f, sink.lastVolume, 0.0001f)
        assertEquals(0.0f, sink.lastPan, 0.0001f)

        handle.update(volume = 1.0f, pan = 0.6f)
        assertEquals(0.4f, sink.lastVolume, 0.0001f)
        assertEquals(0.6f, sink.lastPan, 0.0001f)

        releaseWrite.countDown()
        handle.stop()
        handle.awaitWriterForTest()
        assertEquals(1, sink.releaseCount.get())

        // Volume updates after stop/release must be safe no-ops.
        handle.update(volume = 0.9f, pan = -0.3f)
        assertFalse(sink.touchedAfterRelease.get())
    }

    private class FakePcmTrackSink : PcmTrackSink {
        private val released = AtomicBoolean(false)
        private val buffer = mutableListOf<Byte>()
        val releaseCount = AtomicInteger(0)
        val pauseFlushStopCount = AtomicInteger(0)
        val stopAfterDrainCount = AtomicInteger(0)
        val touchedAfterRelease = AtomicBoolean(false)

        @Volatile
        var lastVolume: Float = 0f

        @Volatile
        var lastPan: Float = 0f

        @Volatile
        var playing: Boolean = false

        @Volatile
        var onBeforeWrite: (() -> Unit)? = null

        override val isInitialized: Boolean
            get() {
                checkLive()
                return !released.get()
            }

        override val isPlayingState: Boolean
            get() {
                checkLive()
                return playing
            }

        override fun writeBlocking(data: ByteArray, offset: Int, count: Int): Int {
            checkLive()
            onBeforeWrite?.invoke()
            synchronized(buffer) {
                for (i in offset until offset + count) {
                    buffer += data[i]
                }
            }
            return count
        }

        override fun setGain(effectiveVolume: Float, pan: Float) {
            checkLive()
            lastVolume = effectiveVolume
            lastPan = pan
        }

        override fun play() {
            checkLive()
            playing = true
        }

        override fun pauseFlushStop() {
            checkLive()
            playing = false
            pauseFlushStopCount.incrementAndGet()
        }

        override fun stopAfterDrain() {
            checkLive()
            playing = false
            stopAfterDrainCount.incrementAndGet()
        }

        override fun release() {
            released.set(true)
            releaseCount.incrementAndGet()
        }

        fun writtenBytes(): ByteArray = synchronized(buffer) { buffer.toByteArray() }

        private fun checkLive() {
            if (released.get()) {
                touchedAfterRelease.set(true)
            }
        }
    }
}
