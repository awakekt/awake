/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.awakekt.awake.core.audio

import kotlin.js.JsAny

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
    private val buffers = mutableMapOf<AudioClip, JsAny>()
    private val sounds = mutableSetOf<WebSoundHandle>()
    private var music: WebSoundHandle? = null
    private var musicStream: WebMusicStreamHandle? = null
    private var musicStreamVolume: Float = 1f
    private var disposed = false

    override var masterVolume: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            setAudioGain(graph.master, field)
            updateMusicStreamVolume()
        }

    override var sfxVolume: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            setAudioGain(graph.sfx, field)
        }

    override var musicVolume: Float = 0.6f
        set(value) {
            field = value.coerceIn(0f, 1f)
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

private fun createPcmBuffer(context: JsAny, clip: AudioClip): JsAny =
    createAudioBuffer(context, clip.channels, clip.pcmBytes.size / (clip.channels * 2), clip.sampleRate) { frame, channel ->
        val offset = (frame * clip.channels + channel) * 2
        val sample = (clip.pcmBytes[offset].toInt() and 0xFF) or (clip.pcmBytes[offset + 1].toInt() shl 8)
        sample.toShort().toDouble() / 32768.0
    }
