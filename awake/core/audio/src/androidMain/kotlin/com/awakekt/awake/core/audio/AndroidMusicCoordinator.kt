/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.audio

/**
 * Serializes Android background music playback (`playMusic`, `playMusicStream`, `stopMusic`, and
 * `dispose`) through a single executor and monotonic generation counter so Binder IPC never runs
 * on the caller thread and rapid track switches never overlap or leak handles.
 */
internal class AndroidMusicCoordinator(
    private val hooks: AndroidAudioHooks,
    private val effectiveBusVolume: () -> Float,
) {
    private val lock = Any()
    private var activeStream: AndroidMusicStreamHandle? = null
    private var activeTrackVolume: Float = 1f
    private var generation: Long = 0L

    @Volatile
    private var disposed: Boolean = false

    fun playClip(clip: AudioClip, volume: Float, loop: Boolean) {
        val transition = beginTransition(volume) ?: return
        enqueue(onRejected = { transition.previousStream?.stop() }) {
            transition.previousStream?.stop()
            if (isCurrent(transition.generation)) {
                val opened = hooks.pcmMusicOpener(clip, transition.initialVolume, loop)
                if (opened != null) {
                    attachOpened(opened, transition.generation, transition.initialVolume)
                }
            }
        }
    }

    fun playStream(source: MusicStreamSource, volume: Float, loop: Boolean): Boolean {
        val transition = if (source.isValidSource()) beginTransition(volume) else null
        if (transition == null) return false
        var syncStarted = true
        enqueue(
            onRejected = {
                transition.previousStream?.stop()
                if (hooks.synchronousMusic) syncStarted = false
            },
        ) {
            transition.previousStream?.stop()
            val prepared = if (isCurrent(transition.generation)) {
                hooks.prepareMusicSource(source)
            } else {
                null
            }
            val opened = if (prepared != null && isCurrent(transition.generation)) {
                hooks.streamOpener(prepared, transition.initialVolume, loop)
            } else {
                null
            }
            val kept = opened != null && attachOpened(opened, transition.generation, transition.initialVolume)
            if (hooks.synchronousMusic) syncStarted = kept
        }
        return !hooks.synchronousMusic || syncStarted
    }

    fun stop() {
        val previous = synchronized(lock) {
            generation++
            val current = activeStream
            activeStream = null
            current
        }
        if (previous != null) {
            enqueue(onRejected = previous::stop) { previous.stop() }
        }
    }

    fun updateVolume() {
        val stream: AndroidMusicStreamHandle?
        val volume: Float
        synchronized(lock) {
            stream = activeStream
            volume = computeEffectiveVolume()
        }
        stream?.setVolume(volume)
    }

    fun dispose() {
        val previous: AndroidMusicStreamHandle?
        synchronized(lock) {
            if (disposed) return
            disposed = true
            generation++
            previous = activeStream
            activeStream = null
        }
        if (previous != null) {
            enqueue(onRejected = previous::stop) { previous.stop() }
        }
        hooks.shutdownMusicExecutor()
    }

    private data class Transition(
        val generation: Long,
        val initialVolume: Float,
        val previousStream: AndroidMusicStreamHandle?,
    )

    private fun beginTransition(volume: Float): Transition? = synchronized(lock) {
        if (disposed) {
            null
        } else {
            val nextGeneration = ++generation
            val previous = activeStream
            activeStream = null
            activeTrackVolume = volume.coerceIn(0f, 1f)
            Transition(
                generation = nextGeneration,
                initialVolume = computeEffectiveVolume(),
                previousStream = previous,
            )
        }
    }

    private fun isCurrent(expectedGeneration: Long): Boolean = synchronized(lock) {
        !disposed && generation == expectedGeneration
    }

    private fun attachOpened(
        stream: AndroidMusicStreamHandle,
        expectedGeneration: Long,
        openedVolume: Float,
    ): Boolean {
        var latestVolume = openedVolume
        val keep = synchronized(lock) {
            if (!disposed && generation == expectedGeneration) {
                activeStream = stream
                latestVolume = computeEffectiveVolume()
                true
            } else {
                false
            }
        }
        return if (!keep) {
            stream.stop()
            false
        } else {
            if (latestVolume != openedVolume) {
                stream.setVolume(latestVolume)
            }
            true
        }
    }

    private fun computeEffectiveVolume(): Float =
        (effectiveBusVolume() * activeTrackVolume).coerceIn(0f, 1f)

    private fun enqueue(onRejected: () -> Unit = {}, task: () -> Unit) {
        runCatching { hooks.runMusicTask(task) }.onFailure { onRejected() }
    }
}
