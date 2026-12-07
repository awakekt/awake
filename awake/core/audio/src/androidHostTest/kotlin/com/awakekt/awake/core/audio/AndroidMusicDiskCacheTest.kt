/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.audio

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

internal class AndroidMusicDiskCacheTest {

    @Test
    fun materializeWritesContentAddressedFileAndDeduplicatesIdenticalBytes() {
        val tempRoot = Files.createTempDirectory("awake-music-cache-test").toFile()
        try {
            var nowMs = 1_000L
            val cache = AndroidMusicDiskCache(cacheRootDir = tempRoot, nowMs = { nowMs })
            val payload = byteArrayOf(0x4F, 0x67, 0x67, 0x53, 0x00, 0x02, 0x11, 0x22)
            val expectedHash = sha256Hex(payload)

            val first = assertIs<MusicStreamSource.FilePath>(
                cache.materialize(MusicStreamSource.EncodedBytes("bgm/harbor_town.ogg?v=3", payload)),
            )
            val materializedFile = File(first.path)
            assertTrue(materializedFile.isFile)
            assertEquals(AUDIO_STREAMS_CACHE_DIR, materializedFile.parentFile?.name)
            assertEquals("$expectedHash.ogg", materializedFile.name)
            assertContentEquals(payload, materializedFile.readBytes())
            assertEquals("audio/ogg", first.mimeType)

            // Re-materializing identical bytes reuses the exact content-addressed path and updates LRU timestamp.
            nowMs = 5_000L
            val second = assertIs<MusicStreamSource.FilePath>(
                cache.materialize(MusicStreamSource.EncodedBytes("bgm/copy_of_town.ogg", payload)),
            )
            assertEquals(first.path, second.path)
            assertEquals(1, cache.streamsDir.listFiles()?.size)
            assertTrue(materializedFile.lastModified() >= 4_000L)

            // FilePath sources pass through untouched.
            val existingPath = MusicStreamSource.FilePath("bgm/direct", "/data/bgm/direct.mp3")
            assertEquals(existingPath, cache.materialize(existingPath))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun materializePrunesOldestCachedFilesWhenExceedingByteAndFileLimits() {
        val tempRoot = Files.createTempDirectory("awake-music-cache-prune").toFile()
        try {
            var nowMs = 10_000L
            val cache = AndroidMusicDiskCache(
                cacheRootDir = tempRoot,
                maxCacheBytes = 200L,
                maxCacheFiles = 2,
                nowMs = { nowMs },
            )
            val trackA = ByteArray(90) { 1 }
            val trackB = ByteArray(90) { 2 }
            val trackC = ByteArray(90) { 3 }

            val fileA = File(assertIs<MusicStreamSource.FilePath>(cache.materialize(MusicStreamSource.EncodedBytes("a.mp3", trackA))).path)
            nowMs = 20_000L
            val fileB = File(assertIs<MusicStreamSource.FilePath>(cache.materialize(MusicStreamSource.EncodedBytes("b.mp3", trackB))).path)

            // Touch trackA so it becomes more recent than trackB before adding trackC.
            nowMs = 30_000L
            cache.materialize(MusicStreamSource.EncodedBytes("a.mp3", trackA))

            nowMs = 40_000L
            val fileC = File(assertIs<MusicStreamSource.FilePath>(cache.materialize(MusicStreamSource.EncodedBytes("c.mp3", trackC))).path)

            assertTrue(fileA.isFile, "Recently accessed trackA must be retained")
            assertFalse(fileB.exists(), "Least-recently-used trackB must be pruned to satisfy cache cap")
            assertTrue(fileC.isFile, "Newly materialized trackC must be retained")
            val remaining = cache.streamsDir.listFiles().orEmpty()
            assertEquals(2, remaining.size)
            assertTrue(remaining.none { it.name.endsWith(".tmp") })
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun inferMusicCacheExtensionUsesPathOrMimeFallback() {
        assertEquals("mp3", inferMusicCacheExtension("bgm/theme.MP3?v=2#loop", null))
        assertEquals("ogg", inferMusicCacheExtension("bgm/ambient", "audio/ogg; codecs=vorbis"))
        assertEquals("m4a", inferMusicCacheExtension("bgm/boss", "audio/mp4"))
        assertEquals("bin", inferMusicCacheExtension("bgm/unknown", null))
    }

    @Test
    fun playerMaterializesEncodedBytesOnMusicExecutorBeforeCallingMediaPlayerOpener() {
        val tempRoot = Files.createTempDirectory("awake-music-executor-cache").toFile()
        try {
            val pendingTasks = ArrayDeque<() -> Unit>()
            val cache = AndroidMusicDiskCache(tempRoot)
            val receivedSources = mutableListOf<MusicStreamSource>()
            val player = AndroidAudioPlayer(
                maxConcurrentOneShots = 4,
                maxStaticSfxBytes = AndroidAudioPlayer.DEFAULT_MAX_STATIC_SFX_BYTES,
                staticSfxThresholdBytes = AndroidAudioPlayer.DEFAULT_STATIC_SFX_THRESHOLD_BYTES,
                hooks = AndroidAudioHooks(
                    prepareMusicSource = cache::materialize,
                    streamOpener = { source, _, _ ->
                        receivedSources += source
                        object : AndroidMusicStreamHandle {
                            override var isPlaying: Boolean = true
                            override fun setVolume(effectiveVolume: Float) = Unit
                            override fun stop() {
                                isPlaying = false
                            }
                        }
                    },
                    runMusicTask = { task -> pendingTasks.addLast(task) },
                    synchronousMusic = false,
                ),
            )

            val payload = byteArrayOf(0x49, 0x44, 0x33, 0x04, 0x00, 0x01, 0x02, 0x03)
            assertTrue(player.playMusicStream(MusicStreamSource.EncodedBytes("bgm/harbor.mp3", payload)))
            assertFalse(cache.streamsDir.exists(), "Disk materialization must not run on caller thread")
            assertTrue(receivedSources.isEmpty())

            while (pendingTasks.isNotEmpty()) {
                pendingTasks.removeFirst().invoke()
            }

            val opened = assertIs<MusicStreamSource.FilePath>(receivedSources.single())
            val cachedFile = File(opened.path)
            assertTrue(cachedFile.isFile)
            assertEquals("${sha256Hex(payload)}.mp3", cachedFile.name)
            assertContentEquals(payload, cachedFile.readBytes())
            player.dispose()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun materializeFallsBackToEncodedBytesWhenCacheRootCannotBeCreated() {
        val blockingFile = Files.createTempFile("awake-music-cache-file", ".lock").toFile()
        try {
            val cache = AndroidMusicDiskCache(cacheRootDir = blockingFile)
            val source = MusicStreamSource.EncodedBytes("bgm/theme.ogg", byteArrayOf(1, 2, 3, 4))
            val result = cache.materialize(source)
            assertEquals(source, result)
        } finally {
            blockingFile.delete()
        }
    }
}
