/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.audio

import com.awakekt.awake.core.audio.AudioClip
import com.awakekt.awake.core.audio.AudioPlayer
import com.awakekt.awake.core.audio.MusicStreamSource
import com.awakekt.awake.core.audio.SoundHandle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ZoneMusicControllerTest {

    private class RecordingAudioPlayer(var supportsStreams: Boolean = true) : AudioPlayer {
        override var masterVolume: Float = 1f
        override var sfxVolume: Float = 1f
        override var musicVolume: Float = 1f
        val playedClips = mutableListOf<String>()
        val playedStreams = mutableListOf<String>()
        var stops: Int = 0

        override fun playSound(clip: AudioClip, volume: Float, pan: Float, loop: Boolean): SoundHandle? = null

        override fun playMusic(clip: AudioClip, volume: Float, loop: Boolean) {
            playedClips += clip.id
        }

        override fun playMusicStream(source: MusicStreamSource, volume: Float, loop: Boolean): Boolean {
            if (!supportsStreams) return false
            playedStreams += source.id
            return true
        }

        override fun stopMusic() {
            stops++
        }

        override fun dispose() = Unit
    }

    private fun clip(id: String) = AudioClip(id = id, name = id, pcmBytes = ByteArray(16))

    private fun stream(id: String) = MusicStreamSource.FilePath(id = id, path = "/music/$id.mp3")

    @Test
    fun resolvesZonesRequestsMissingTracksAndSwitchesWhenLoaded() {
        val player = RecordingAudioPlayer()
        val requested = mutableListOf<String>()
        val controller = ZoneMusicController<String>(
            preferStream = false,
            fallbackTrackId = "field",
            onRequestTrack = { requested += it },
        )
        controller.putClip("field", clip("field"), pinned = true)

        val zones = listOf(
            RectMusicZone(0f, 0f, 50f, 50f, "town"),
            RectMusicZone(100f, 0f, 200f, 100f, "dungeon"),
        )
        assertEquals("town", controller.resolveZoneTrack(zones, 25f, 25f))
        assertEquals("dungeon", controller.resolveZoneTrack(zones, 150f, 50f))
        assertEquals("field", controller.resolveZoneTrack(zones, -10f, -10f))

        // Uncached zone track triggers one request and plays pinned fallback until loaded.
        assertTrue(controller.updatePlayback(player, "town"))
        assertEquals(listOf("town"), requested)
        assertEquals("field", controller.playingTrackId)
        assertEquals(listOf("field"), player.playedClips)

        // Steady frame with unchanged track/audibility/cache is a no-op.
        assertFalse(controller.updatePlayback(player, "town"))
        assertEquals(1, requested.size)

        // Delivering the requested clip transitions automatically on the next update.
        controller.putClip("town", clip("town"))
        assertTrue(controller.updatePlayback(player, "town"))
        assertEquals("town", controller.playingTrackId)
        assertEquals(listOf("field", "town"), player.playedClips)
    }

    @Test
    fun prefersStreamsWhenConfiguredAndFallsBackToClipWhenUnsupported() {
        val streamPlayer = RecordingAudioPlayer(supportsStreams = true)
        val controller = ZoneMusicController<String>(preferStream = true)
        controller.putStream("boss", stream("boss"))
        controller.putClip("boss", clip("boss"))

        assertTrue(controller.updatePlayback(streamPlayer, "boss"))
        assertEquals(listOf("boss"), streamPlayer.playedStreams)
        assertTrue(streamPlayer.playedClips.isEmpty())
        assertEquals("boss", controller.playingStream?.id)
        assertNull(controller.playingClip)

        val clipOnlyPlayer = RecordingAudioPlayer(supportsStreams = false)
        val fallbackController = ZoneMusicController<String>(preferStream = true)
        fallbackController.putStream("boss", stream("boss"))
        fallbackController.putClip("boss", clip("boss"))

        assertTrue(fallbackController.updatePlayback(clipOnlyPlayer, "boss"))
        assertTrue(clipOnlyPlayer.playedStreams.isEmpty())
        assertEquals(listOf("boss"), clipOnlyPlayer.playedClips)
    }

    @Test
    fun stopsWhenMutedResumesWhenAudibleAndEvictsInactiveTracks() {
        val player = RecordingAudioPlayer()
        val evicted = mutableListOf<String>()
        val controller = ZoneMusicController<String>(
            fallbackTrackId = "field",
            onEvicted = { evicted += it },
        )
        controller.putClip("field", clip("field"), pinned = true)
        controller.putClip("town", clip("town"))
        controller.putClip("cave", clip("cave"))

        assertTrue(controller.updatePlayback(player, "town"))
        assertEquals("town", controller.playingTrackId)

        // Evicting keeps currently playing ("town") and pinned ("field"), dropping "cave".
        controller.evictInactive(keepPinned = true)
        assertEquals(listOf("cave"), evicted)

        // Muting music volume stops playback; unmuting resumes it.
        player.musicVolume = 0f
        assertTrue(controller.updatePlayback(player, "town"))
        assertEquals(1, player.stops)
        assertNull(controller.playingTrackId)

        player.musicVolume = 1f
        assertTrue(controller.updatePlayback(player, "town"))
        assertEquals("town", controller.playingTrackId)

        controller.clear()
        assertNull(controller.playingTrackId)
    }

    @Test
    fun rejectsInvertedRectMusicZone() {
        assertFailsWith<IllegalArgumentException> { RectMusicZone(10f, 0f, 5f, 10f, "bad") }
        assertFailsWith<IllegalArgumentException> { RectMusicZone(0f, 10f, 10f, 5f, "bad") }
    }
}
