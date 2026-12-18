/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:OptIn(UnsafeWasmMemoryApi::class, ExperimentalWasmJsInterop::class, ExperimentalWasmInterop::class)

package com.awakekt.awake.core.audio

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.wasm.ExperimentalWasmInterop
import kotlin.wasm.unsafe.UnsafeWasmMemoryApi
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

/**
 * Browser audio playback through Web Audio (mono/stereo signed 16-bit little-endian PCM) and a
 * single reusable page-wide `HTMLAudioElement` for streaming compressed background music.
 *
 * Install before the first user interaction. Sets `navigator.audioSession.type = 'playback'` when
 * supported, keeps persistent trusted gesture listeners (`touchend`, `pointerup`, `click`,
 * `keydown`, and non-touch `pointerdown`) plus lifecycle recovery (`visibilitychange`, `pageshow`,
 * `focus`), synchronously plays a 1-sample silent `AudioBufferSourceNode` and resumes suspended or
 * interrupted `AudioContext` instances, and primes/reuses one unlocked `HTMLAudioElement` across
 * track and scene switches.
 * Volume changes affect active sounds, including looping sources and background music.
 * [dispose] stops all sources, removes the gesture and lifecycle listeners, and closes the owned
 * context.
 */
class WebAudioPlayer internal constructor(
    private val context: JsAny,
    output: JsAny = audioDestination(context),
    private val ownsContext: Boolean = false,
    env: JsAny = defaultWebAudioEnv(),
) : AudioPlayer {
    /** Creates a browser AudioContext and installs its user-gesture unlock handlers. */
    constructor() : this(createAudioContext(), ownsContext = true)

    private val graph = createAudioGraph(context, output)
    private val musicController = getOrCreateSharedMusicController(env)
    private val unlock = if (ownsContext) installAudioUnlock(context, env, musicController) else null
    private val buffers = WebAudioBufferCache(MAX_CACHED_BUFFERS)
    private val sounds = mutableSetOf<WebSoundHandle>()
    private var music: WebSoundHandle? = null
    private var musicStream: WebMusicStreamHandle? = null
    private var musicStreamVolume: Float = 1f
    private var disposed = false

    override var masterVolume: Float = 1f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (clamped == field) return
            field = clamped
            setAudioGain(graph.master, field)
            updateMusicStreamVolume()
        }

    override var sfxVolume: Float = 1f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (clamped == field) return
            field = clamped
            setAudioGain(graph.sfx, field)
        }

    override var musicVolume: Float = 0.6f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (clamped == field) return
            field = clamped
            setAudioGain(graph.music, field)
            updateMusicStreamVolume()
        }

    init {
        setAudioGain(graph.music, musicVolume)
    }

    override fun playSound(clip: AudioClip, volume: Float, pan: Float, loop: Boolean): SoundHandle? =
        play(clip, graph.sfx, volume, pan, loop)

    override fun playMusic(clip: AudioClip, volume: Float, loop: Boolean) {
        stopMusic()
        music = play(clip, graph.music, volume, 0f, loop)
    }

    override fun playMusicStream(source: MusicStreamSource, volume: Float, loop: Boolean): Boolean {
        if (disposed || !source.isValidSource()) return false
        // Stop any Web Audio PCM music without pausing or clearing the reusable HTMLAudioElement.
        music?.stop()
        music = null
        musicStreamVolume = volume.coerceIn(0f, 1f)
        val started = startWebMusicStream(musicController, source, effectiveMusicStreamVolume(), loop)
        if (started == null) {
            musicStream?.let { stopWebMusicStream(musicController, it) }
        }
        musicStream = started
        return started != null
    }

    override fun stopMusic() {
        music?.stop()
        music = null
        musicStream?.let { stopWebMusicStream(musicController, it) }
        musicStream = null
    }

    override fun dispose() {
        if (disposed) return
        disposed = true
        stopMusic()
        sounds.toList().forEach { it.stop() }
        buffers.clear()
        unlock?.let(::removeAudioUnlock)
        disconnectAudioGraph(graph)
        if (ownsContext) closeAudioContext(context)
    }

    private fun effectiveMusicStreamVolume(): Float =
        (masterVolume * musicVolume * musicStreamVolume).coerceIn(0f, 1f)

    private fun updateMusicStreamVolume() {
        musicStream?.let { setWebMusicStreamVolume(musicController, it, effectiveMusicStreamVolume()) }
    }

    private fun play(clip: AudioClip, bus: JsAny, volume: Float, pan: Float, loop: Boolean): WebSoundHandle? {
        if (disposed || !clip.supportsWebAudio()) return null
        val buffer = buffers.getOrPut(clip) { createPcmBuffer(context, clip) }
        val sound = WebSoundHandle(buffer, bus, volume, pan, loop)
        sounds.add(sound)
        return sound
    }

    /** Number of decoded Web Audio buffers currently retained (for tests). */
    internal val cachedBufferCount: Int get() = buffers.size

    private inner class WebSoundHandle(buffer: JsAny, bus: JsAny, volume: Float, pan: Float, loop: Boolean) : SoundHandle {
        private val voice = startAudioVoice(context, buffer, bus, volume.coerceIn(0f, 1f), pan.coerceIn(-1f, 1f), loop) {
            sounds.remove(this)
        }

        override val isPlaying: Boolean get() = voice.playing

        override fun update(volume: Float, pan: Float) {
            updateAudioVoice(voice, volume.coerceIn(0f, 1f), pan.coerceIn(-1f, 1f))
        }

        override fun stop() = stopAudioVoice(voice)
    }
}

private fun AudioClip.supportsWebAudio(): Boolean =
    bitsPerSample == 16 &&
        channels in 1..2 &&
        sampleRate in 3_000..384_000 &&
        pcmBytes.isNotEmpty() &&
        pcmBytes.size % (channels * 2) == 0

private fun createPcmBuffer(context: JsAny, clip: AudioClip): JsAny = withScopedMemoryAllocator { allocator ->
    val bytes = clip.pcmBytes
    val base = allocator.allocate(bytes.size)
    storeBytesToLinearMemory(base, bytes)
    createPcm16AudioBuffer(
        wasmMemory,
        base.address.toInt(),
        context,
        clip.channels,
        bytes.size / (clip.channels * 2),
        clip.sampleRate,
    )
}

/**
 * Bounded LRU cache mapping [AudioClip] to decoded Web Audio `AudioBuffer` handles keyed by
 * `clip.id` with an `O(1)` reference-identity fast path, avoiding `AudioClip.hashCode()` (which
 * hashes the entire uncompressed `pcmBytes` array) on every repeated [WebAudioPlayer.playSound].
 */
private class WebAudioBufferCache(private val maxEntries: Int) {
    private class Entry(var clip: AudioClip, val buffer: JsAny)

    private val byId = HashMap<String, ArrayList<Entry>>()
    private val lru = LinkedHashSet<Entry>()

    val size: Int get() = lru.size

    inline fun getOrPut(clip: AudioClip, create: () -> JsAny): JsAny {
        find(clip)?.let { return it }
        val buffer = create()
        insert(clip, buffer)
        return buffer
    }

    fun find(clip: AudioClip): JsAny? {
        val bucket = byId[clip.id] ?: return null
        var hit: Entry? = null
        for (i in bucket.indices) {
            val entry = bucket[i]
            if (entry.clip === clip) {
                hit = entry
                break
            }
        }
        if (hit == null) {
            for (i in bucket.indices) {
                val entry = bucket[i]
                if (samePcm(entry.clip, clip)) {
                    entry.clip = clip
                    hit = entry
                    break
                }
            }
        }
        if (hit != null) touch(hit)
        return hit?.buffer
    }

    fun insert(clip: AudioClip, buffer: JsAny) {
        val entry = Entry(clip, buffer)
        val bucket = byId.getOrPut(clip.id) { ArrayList(1) }
        bucket.add(entry)
        lru.add(entry)
        while (lru.size > maxEntries) evictOldest()
    }

    fun clear() {
        byId.clear()
        lru.clear()
    }

    private fun touch(entry: Entry) {
        lru.remove(entry)
        lru.add(entry)
    }

    private fun evictOldest() {
        val oldest = lru.iterator().next()
        lru.remove(oldest)
        val id = oldest.clip.id
        val bucket = byId[id] ?: return
        bucket.remove(oldest)
        if (bucket.isEmpty()) byId.remove(id)
    }

    private fun samePcm(a: AudioClip, b: AudioClip): Boolean {
        val sameFormat = a.sampleRate == b.sampleRate && a.channels == b.channels && a.bitsPerSample == b.bitsPerSample
        return sameFormat && a.pcmBytes.size == b.pcmBytes.size && a.pcmBytes.contentEquals(b.pcmBytes)
    }
}

private const val MAX_CACHED_BUFFERS = 128
