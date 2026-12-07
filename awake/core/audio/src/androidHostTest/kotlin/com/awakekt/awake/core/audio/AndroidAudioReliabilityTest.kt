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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

internal class AndroidAudioReliabilityTest {

    @Test
    fun staticByteBudgetEvictsOldestStaticTracksBeforeExceedingCap() {
        var nowMs = 0L
        val staticHandles = mutableListOf<FakeSfxHandle>()
        val streamingHandles = mutableListOf<FakeSfxHandle>()
        val player = AndroidAudioPlayer(
            maxConcurrentOneShots = 16,
            maxStaticSfxBytes = 300,
            staticSfxThresholdBytes = 150,
            hooks = AndroidAudioHooks(
                nowMs = { nowMs },
                staticSfxOpener = { _, _, req ->
                    FakeSfxHandle(req).also { staticHandles += it }
                },
                streamingSfxOpener = { _, _, req ->
                    FakeSfxHandle(req).also { streamingHandles += it }
                },
            ),
        )

        val clip120 = pcmClip("s1", bytes = 120)
        val h1 = assertNotNull(player.playSound(clip120))
        val h2 = assertNotNull(player.playSound(pcmClip("s2", bytes = 120)))
        assertEquals(240, player.liveStaticSfxBytes)
        assertEquals(0, streamingHandles.size)
        assertTrue(h1.isPlaying)
        assertTrue(h2.isPlaying)

        // Third 120-byte clip would reach 360 > 300, so oldest static handle (h1) must be evicted first.
        val h3 = assertNotNull(player.playSound(pcmClip("s3", bytes = 120)))
        assertEquals(1, staticHandles[0].stopCount)
        assertFalse(h1.isPlaying)
        assertTrue(h2.isPlaying)
        assertTrue(h3.isPlaying)
        assertEquals(240, player.liveStaticSfxBytes)
        assertEquals(0, streamingHandles.size)

        // Manual stop frees static bytes immediately so another 120-byte clip fits without evicting h3.
        h2.stop()
        assertEquals(120, player.liveStaticSfxBytes)
        nowMs = 10L
        val h4 = assertNotNull(player.playSound(pcmClip("s4", bytes = 120)))
        assertEquals(0, staticHandles[2].stopCount)
        assertTrue(h3.isPlaying)
        assertTrue(h4.isPlaying)
        assertEquals(240, player.liveStaticSfxBytes)

        player.dispose()
        assertEquals(0, player.liveStaticSfxBytes)
        assertFalse(h3.isPlaying)
        assertFalse(h4.isPlaying)
    }

    @Test
    fun largeSfxAndStaticInitFailureFallbackToModeStreamWithLiveVolumeSync() {
        var failStaticInit = false
        val staticAttempts = mutableListOf<String>()
        val streamingOpened = mutableListOf<Pair<String, FakeSfxHandle>>()
        val player = AndroidAudioPlayer(
            maxConcurrentOneShots = 8,
            maxStaticSfxBytes = 512,
            staticSfxThresholdBytes = 200,
            hooks = AndroidAudioHooks(
                nowMs = { 0L },
                staticSfxOpener = { clip, _, req ->
                    staticAttempts += clip.id
                    if (failStaticInit) null else FakeSfxHandle(req)
                },
                streamingSfxOpener = { clip, _, req ->
                    FakeSfxHandle(req).also { streamingOpened += clip.id to it }
                },
            ),
        )

        // Populate static budget with one 180-byte clip first.
        val smallStatic = assertNotNull(player.playSound(pcmClip("small_static", bytes = 180)))
        assertEquals(180, player.liveStaticSfxBytes)
        assertEquals(listOf("small_static"), staticAttempts)

        // Clip larger than threshold routes directly to MODE_STREAM without attempting static or evicting smallStatic.
        val largeStream = assertNotNull(player.playSound(pcmClip("large_boom", bytes = 400), volume = 0.5f, pan = -0.25f))
        assertEquals(listOf("small_static"), staticAttempts)
        assertEquals(1, streamingOpened.size)
        assertEquals("large_boom", streamingOpened[0].first)
        assertTrue(smallStatic.isPlaying)
        assertEquals(180, player.liveStaticSfxBytes)
        assertEquals(0.5f, streamingOpened[0].second.lastEffectiveVolume, 0.0001f)
        assertEquals(-0.25f, streamingOpened[0].second.lastPan, 0.0001f)

        // When MODE_STATIC init fails on a small clip, it must fall back to MODE_STREAM seamlessly.
        failStaticInit = true
        val fallbackStream = assertNotNull(player.playSound(pcmClip("fallback_hit", bytes = 100), volume = 0.8f))
        assertEquals(listOf("small_static", "fallback_hit"), staticAttempts)
        assertEquals(2, streamingOpened.size)
        assertEquals("fallback_hit", streamingOpened[1].first)
        assertEquals(180, player.liveStaticSfxBytes)

        // Live masterVolume and sfxVolume changes must propagate to active streaming SFX handles.
        player.masterVolume = 0.5f
        player.sfxVolume = 0.4f
        assertEquals(0.1f, streamingOpened[0].second.lastEffectiveVolume, 0.0001f)
        assertEquals(0.16f, streamingOpened[1].second.lastEffectiveVolume, 0.0001f)

        largeStream.update(volume = 1.0f, pan = 0.75f)
        assertEquals(0.2f, streamingOpened[0].second.lastEffectiveVolume, 0.0001f)
        assertEquals(0.75f, streamingOpened[0].second.lastPan, 0.0001f)

        fallbackStream.stop()
        player.dispose()
        assertFalse(largeStream.isPlaying)
        assertEquals(0, player.liveStaticSfxBytes)
    }

    @Test
    fun playMusicAndPlayMusicStreamSerializeThroughSingleExecutorAndGenerationCounter() {
        val pendingTasks = ArrayDeque<() -> Unit>()
        val events = mutableListOf<String>()
        var executorShutdownCount = 0
        val player = createSerializedMusicPlayer(pendingTasks, events) { executorShutdownCount++ }

        val clipA = pcmClip("bgm_pcm_a", bytes = 128)
        val streamB = MusicStreamSource.EncodedBytes("bgm/town.ogg", byteArrayOf(1, 2, 3, 4))
        val clipC = pcmClip("bgm_pcm_c", bytes = 128)

        // Rapidly mix playMusic and playMusicStream: nothing runs on caller thread, stale opens skip completely.
        player.playMusic(clipA, volume = 1.0f, loop = true)
        assertTrue(player.playMusicStream(streamB, volume = 0.5f, loop = true))
        player.masterVolume = 0.5f
        assertEquals(0, events.size, "neither playMusic nor playMusicStream may run openers on caller thread")

        drain(pendingTasks)
        assertEquals(
            listOf(
                "prepare:bgm/town.ogg",
                "open-stream:bgm/town.ogg:0.3:true",
                "vol:bgm/town.ogg:0.15",
            ),
            events,
        )

        // Switching from playMusicStream to playMusic must stop streamB BEFORE opening clipC on the same executor.
        events.clear()
        player.playMusic(clipC, volume = 1.0f, loop = false)
        assertEquals(0, events.size)
        drain(pendingTasks)
        assertEquals(listOf("stop:bgm/town.ogg", "open-pcm:bgm_pcm_c:0.3:false"), events)

        // Dispose must stop active PCM music on the single executor and shut down the executor once.
        events.clear()
        player.dispose()
        assertEquals(1, executorShutdownCount)
        drain(pendingTasks)
        assertEquals(listOf("stop:bgm_pcm_c"), events)

        // Post-dispose music calls are ignored.
        player.playMusic(clipA)
        assertFalse(player.playMusicStream(streamB))
        assertTrue(pendingTasks.isEmpty())
    }

    private fun createSerializedMusicPlayer(
        pendingTasks: ArrayDeque<() -> Unit>,
        events: MutableList<String>,
        onShutdown: () -> Unit,
    ): AndroidAudioPlayer = AndroidAudioPlayer(
        maxConcurrentOneShots = 4,
        maxStaticSfxBytes = 512 * 1024,
        staticSfxThresholdBytes = 256 * 1024,
        hooks = AndroidAudioHooks(
            nowMs = { 0L },
            pcmMusicOpener = { clip, initialVolume, loop ->
                events += "open-pcm:${clip.id}:$initialVolume:$loop"
                RecordingMusicHandle(clip.id, initialVolume, events)
            },
            prepareMusicSource = { source ->
                events += "prepare:${source.id}"
                source
            },
            streamOpener = { source, initialVolume, loop ->
                events += "open-stream:${source.id}:$initialVolume:$loop"
                RecordingMusicHandle(source.id, initialVolume, events)
            },
            runMusicTask = { task -> pendingTasks.addLast(task) },
            shutdownMusicExecutor = onShutdown,
            synchronousMusic = false,
        ),
    )

    @Test
    fun invalidStaticByteBudgetParametersAreRejected() {
        assertFailsWith<IllegalArgumentException> {
            AndroidAudioPlayer(maxStaticSfxBytes = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            AndroidAudioPlayer(staticSfxThresholdBytes = 0)
        }
    }

    private fun drain(queue: ArrayDeque<() -> Unit>) {
        while (queue.isNotEmpty()) {
            queue.removeFirst().invoke()
        }
    }

    private fun pcmClip(id: String, bytes: Int): AudioClip = AudioClip(
        id = id,
        name = id,
        pcmBytes = ByteArray(bytes),
        sampleRate = 44_100,
        channels = 1,
        bitsPerSample = 16,
    )

    private class FakeSfxHandle(
        private val request: SfxTrackRequest,
    ) : VolumeAwareSoundHandle {
        private var userVolume: Float = request.volume
        private var userPan: Float = request.pan
        var lastEffectiveVolume: Float = request.computeEffectiveVolume(userVolume)
        var lastPan: Float = userPan
        var stopCount: Int = 0
        override var isPlaying: Boolean = false

        override fun start() {
            isPlaying = true
            applyCurrentVolumes()
        }

        override fun applyCurrentVolumes() {
            if (!isPlaying) return
            lastEffectiveVolume = request.computeEffectiveVolume(userVolume)
            lastPan = userPan
        }

        override fun update(volume: Float, pan: Float) {
            userVolume = volume
            userPan = pan
            applyCurrentVolumes()
        }

        override fun stop() {
            if (!isPlaying && stopCount > 0) return
            stopCount++
            isPlaying = false
            request.onFinished(this)
        }
    }

    private class RecordingMusicHandle(
        private val id: String,
        initialVolume: Float,
        private val events: MutableList<String>,
    ) : AndroidMusicStreamHandle {
        var lastVolume: Float = initialVolume
        override var isPlaying: Boolean = true

        override fun setVolume(effectiveVolume: Float) {
            lastVolume = effectiveVolume
            events += "vol:$id:$effectiveVolume"
        }

        override fun stop() {
            if (!isPlaying) return
            isPlaying = false
            events += "stop:$id"
        }
    }
}
