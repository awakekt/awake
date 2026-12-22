/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.audio

import com.awakekt.awake.core.audio.AudioClip
import com.awakekt.awake.core.audio.AudioPlayer
import com.awakekt.awake.core.audio.MusicStreamSource

/**
 * Spatial region on the XZ ground plane associated with a background music track identifier [K].
 *
 * @param K Track identifier type (for example a string asset key or enum).
 */
interface MusicZone<K : Any> {
    /** Identifier of the track played while the listener is inside this zone. */
    val trackId: K

    /** Returns `true` when world coordinates ([x], [z]) lie inside this zone. */
    fun contains(x: Float, z: Float): Boolean
}

/**
 * Axis-aligned rectangular [MusicZone] on the XZ plane (`minX..maxX`, `minZ..maxZ` inclusive).
 *
 * @param K Track identifier type.
 * @property minX Minimum X coordinate of the zone.
 * @property minZ Minimum Z coordinate of the zone.
 * @property maxX Maximum X coordinate of the zone.
 * @property maxZ Maximum Z coordinate of the zone.
 * @property trackId Identifier of the track played inside this rectangle.
 */
data class RectMusicZone<K : Any>(
    val minX: Float,
    val minZ: Float,
    val maxX: Float,
    val maxZ: Float,
    override val trackId: K,
) : MusicZone<K> {
    init {
        require(minX <= maxX && minZ <= maxZ) {
            "RectMusicZone bounds must satisfy min <= max: ($minX..$maxX, $minZ..$maxZ)"
        }
    }

    override fun contains(x: Float, z: Float): Boolean = x in minX..maxX && z in minZ..maxZ
}

/**
 * Frame-thread background music controller supporting spatial zones, lazy track loading, decoded
 * [AudioClip] or compressed [MusicStreamSource] playback, pinned fallback tracks, and
 * memory-pressure eviction without steady-state per-frame allocations.
 *
 * Call [updatePlayback] each frame with the desired track identifier (typically resolved via
 * [resolveZoneTrack] or overridden by combat/boss/flight states). When a requested track is not yet
 * cached, [onRequestTrack] is invoked once and [fallbackTrackId] plays until [putClip] or
 * [putStream] delivers the loaded asset.
 *
 * @param K Track identifier type.
 * @property preferStream When `true`, plays cached [MusicStreamSource] entries via
 *   [AudioPlayer.playMusicStream] before falling back to decoded [AudioClip]s.
 * @param fallbackTrackId Optional track played while a newly requested zone track is loading.
 * @param onRequestTrack Callback invoked when an uncached track identifier is needed.
 * @param onEvicted Optional callback notified whenever an inactive track is evicted from cache.
 */
class ZoneMusicController<K : Any>(
    val preferStream: Boolean = false,
    private val fallbackTrackId: K? = null,
    private val onRequestTrack: (K) -> Unit = {},
    private val onEvicted: (K) -> Unit = {},
) {
    private val clips = HashMap<K, AudioClip>()
    private val streams = HashMap<K, MusicStreamSource>()
    private val pinned = HashSet<K>()
    private val requested = HashSet<K>()

    private var lastDesired: K? = null
    private var lastAudible: Boolean = false
    private var cacheVersion: Int = 0
    private var resolvedVersion: Int = -1

    /** Track identifier most recently passed to [updatePlayback]. */
    var desiredTrackId: K? = null
        private set

    /** Track identifier currently playing on the [AudioPlayer], or `null` when stopped. */
    var playingTrackId: K? = null
        private set

    /** Currently playing decoded [AudioClip], or `null` when streaming or stopped. */
    var playingClip: AudioClip? = null
        private set

    /** Currently playing compressed [MusicStreamSource], or `null` when playing a clip or stopped. */
    var playingStream: MusicStreamSource? = null
        private set

    /** Registers a decoded [AudioClip] for [trackId]; [pinned] keeps it warm across [evictInactive]. */
    fun putClip(trackId: K, clip: AudioClip, pinned: Boolean = false) {
        clips[trackId] = clip
        requested.remove(trackId)
        if (pinned) this.pinned += trackId
        cacheVersion++
    }

    /** Registers a compressed [MusicStreamSource] for [trackId]; [pinned] keeps it warm across [evictInactive]. */
    fun putStream(trackId: K, stream: MusicStreamSource, pinned: Boolean = false) {
        streams[trackId] = stream
        requested.remove(trackId)
        if (pinned) this.pinned += trackId
        cacheVersion++
    }

    /**
     * Resolves the first zone in [zones] containing ([x], [z]), or [defaultTrackId] when outside
     * every zone.
     */
    fun resolveZoneTrack(
        zones: List<MusicZone<K>>,
        x: Float,
        z: Float,
        defaultTrackId: K? = fallbackTrackId,
    ): K? {
        var matched = defaultTrackId
        for (i in zones.indices) {
            val zone = zones[i]
            if (zone.contains(x, z)) {
                matched = zone.trackId
                break
            }
        }
        return matched
    }

    /**
     * Synchronizes [player] with [desiredTrackId] at [volume]. Short-circuits with zero allocations
     * when the desired track, audibility, and cache state are unchanged since the previous call.
     *
     * Returns `true` when playback was started, switched, or stopped on this call.
     */
    fun updatePlayback(
        player: AudioPlayer,
        desiredTrackId: K?,
        volume: Float = DEFAULT_VOLUME,
    ): Boolean {
        val audible = player.masterVolume * player.musicVolume * volume > MIN_AUDIBLE_GAIN
        val unchanged = desiredTrackId == lastDesired && audible == lastAudible && resolvedVersion == cacheVersion
        if (unchanged) return false
        this.desiredTrackId = desiredTrackId
        lastDesired = desiredTrackId
        lastAudible = audible
        resolvedVersion = cacheVersion
        return if (!audible || desiredTrackId == null) {
            stopIfPlaying(player)
        } else {
            val activeId = resolveAvailableTrack(desiredTrackId)
            activeId != null && startTrackIfNeeded(player, activeId, volume)
        }
    }

    /**
     * Drops cached tracks other than the currently playing track (and optionally [pinned] tracks
     * when [keepPinned] is `true`), notifying [onEvicted] for each removed identifier.
     */
    fun evictInactive(keepPinned: Boolean = true) {
        val active = playingTrackId
        val evicted = ArrayList<K>()
        evictMapEntries(clips, active, pinned, keepPinned, evicted)
        evictMapEntries(streams, active, pinned, keepPinned, evicted)
        for (i in evicted.indices) {
            requested.remove(evicted[i])
            onEvicted(evicted[i])
        }
        if (evicted.isNotEmpty()) cacheVersion++
    }

    /** Drops every cached track and resets active playback tracking on scene teardown. */
    fun clear() {
        clips.clear()
        streams.clear()
        pinned.clear()
        requested.clear()
        playingTrackId = null
        playingClip = null
        playingStream = null
        desiredTrackId = null
        lastDesired = null
        lastAudible = false
        cacheVersion++
    }

    private fun resolveAvailableTrack(desired: K): K? {
        val hasDesired = (preferStream && desired in streams) || desired in clips || desired in streams
        if (hasDesired) return desired
        if (requested.add(desired)) onRequestTrack(desired)
        val fallback = fallbackTrackId
        val hasFallback = fallback != null &&
            ((preferStream && fallback in streams) || fallback in clips || fallback in streams)
        return if (hasFallback) fallback else null
    }

    private fun startTrackIfNeeded(player: AudioPlayer, trackId: K, volume: Float): Boolean {
        val stream = if (preferStream) streams[trackId] else null
        return when {
            stream != null && stream === playingStream -> false
            stream != null && player.playMusicStream(stream, volume = volume, loop = true) -> {
                playingTrackId = trackId
                playingStream = stream
                playingClip = null
                true
            }
            else -> startClipIfNeeded(player, trackId, volume)
        }
    }

    private fun startClipIfNeeded(player: AudioPlayer, trackId: K, volume: Float): Boolean {
        val clip = clips[trackId]
        val changed = clip != null && clip !== playingClip && clip != playingClip
        if (changed) {
            player.playMusic(clip, volume = volume, loop = true)
            playingTrackId = trackId
            playingClip = clip
            playingStream = null
        }
        return changed
    }

    private fun stopIfPlaying(player: AudioPlayer): Boolean {
        val wasPlaying = playingClip != null || playingStream != null
        if (wasPlaying) {
            playingTrackId = null
            playingClip = null
            playingStream = null
            player.stopMusic()
        }
        return wasPlaying
    }

    /** Default playback constants for [ZoneMusicController]. */
    companion object {
        /** Default background music playback volume multiplier. */
        const val DEFAULT_VOLUME: Float = 0.6f

        private const val MIN_AUDIBLE_GAIN = 1e-4f
    }
}

private fun <K, V> evictMapEntries(
    map: MutableMap<K, V>,
    active: K?,
    pinned: Set<K>,
    keepPinned: Boolean,
    evicted: MutableList<K>,
) {
    val iterator = map.entries.iterator()
    while (iterator.hasNext()) {
        val key = iterator.next().key
        val keep = key == active || (keepPinned && key in pinned)
        if (!keep) {
            iterator.remove()
            if (key !in evicted) evicted += key
        }
    }
}
