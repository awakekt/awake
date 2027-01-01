/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.project.cli

import com.awakekt.awake.core.audio.OfflineAudioMixer
import com.awakekt.awake.engine.platform.HeadlessSurface
import com.awakekt.awake.project.runtime.GameRecording
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.net.URLClassLoader
import java.util.ServiceConfigurationError
import java.util.ServiceLoader

internal const val RECORD_TICKS = 60
private const val STARTUP_TIMEOUT_MS = 60_000L

/** Use integer tick boundaries so that changing output FPS cannot change gameplay or input order. */
internal fun ticksForFrame(frame: Int, fps: Int): Int =
    (frame + 1) * RECORD_TICKS / fps - frame * RECORD_TICKS / fps

/** Execute only explicitly requested, trusted local code. The parent supplies Core's types. */
@Suppress("TooGenericExceptionCaught")
internal fun recordGame(game: File, request: TrailerCaptureRequest, frames: Int): TrailerCaptureReport {
    val index = recordingIndex(game)
    val thread = Thread.currentThread()
    val previous = thread.contextClassLoader
    return try {
        URLClassLoader(arrayOf(index.toURI().toURL()), GameRecording::class.java.classLoader).use { loader ->
            thread.contextClassLoader = loader
            val recording = recordingProvider(loader, game)
            runBlocking {
                RecordingOutput.write(request) { mixer, present ->
                    playRecording(recording, request, frames, mixer, present)
                }
            }
        }
    } catch (error: LinkageError) {
        throw CommandFailure("incompatible game or native library: $error", error)
    } catch (error: Exception) {
        throw CommandFailure("record failed: ${error.message}", error)
    } finally {
        thread.contextClassLoader = previous
    }
}

private fun recordingIndex(game: File): File {
    val index = game.resolve("lib/awake-classpath.jar")
    if (!index.isFile) throw UsageException("missing $index; run installDist with the game-distribution plugin")
    return index
}

private fun recordingProvider(loader: ClassLoader, game: File): GameRecording = try {
    ServiceLoader.load(GameRecording::class.java, loader).singleOrNull()
        ?: throw CommandFailure("expected exactly one GameRecording service in $game")
} catch (error: ServiceConfigurationError) {
    throw CommandFailure("cannot load game recording: ${error.message}", error)
}

private suspend fun playRecording(
    recording: GameRecording,
    request: TrailerCaptureRequest,
    frames: Int,
    mixer: OfflineAudioMixer,
    present: (ByteArray) -> Unit,
) {
    val engine = recording.create(mixer)
    val step = 1f / RECORD_TICKS
    var tick = 0L
    var finished = false
    try {
        engine.create(HeadlessSurface(request.width, request.height))
        withTimeout(STARTUP_TIMEOUT_MS) {
            while (!engine.isReady) {
                engine.startupError?.let { throw CommandFailure("game startup failed: $it", it) }
                delay(10)
            }
        }
        for (frame in 0 until frames) {
            repeat(ticksForFrame(frame, request.fps)) {
                if (!finished) {
                    recording.beforeTick(tick++)
                    engine.update(step)
                    engine.deviceLoss?.let { throw CommandFailure("device lost: $it", it) }
                    finished = recording.finished()
                }
                // Keep the last partial frame in sync without advancing a completed simulation.
                mixer.advance(step)
            }
            val image = engine.readPresentedPixels()
            check(image.width == request.width && image.height == request.height) { "unexpected framebuffer size" }
            present(image.data)
            if (finished) break
        }
    } finally {
        engine.dispose()
    }
}
