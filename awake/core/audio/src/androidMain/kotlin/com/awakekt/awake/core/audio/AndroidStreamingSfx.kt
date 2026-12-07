/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal const val SFX_STREAM_BUFFER_BYTES: Int = 32 * 1024
internal const val SFX_STREAM_CHUNK_BYTES: Int = 8 * 1024
internal const val SFX_STREAM_DRAIN_SAFETY_MARGIN_MS: Long = 120L
internal const val SFX_STREAM_MAX_DRAIN_MS: Long = 3_200L

private const val BITS_PER_BYTE = 8
private const val MILLIS_PER_SECOND = 1_000L

/** Sound handle capable of deferred start and live master/SFX bus volume updates. */
internal interface VolumeAwareSoundHandle : SoundHandle {
    fun start()
    fun applyCurrentVolumes()
}

/** Parameters for opening a static or streaming Android SFX handle. */
internal data class SfxTrackRequest(
    val volume: Float,
    val pan: Float,
    val loop: Boolean,
    val computeEffectiveVolume: (Float) -> Float,
    val onFinished: (VolumeAwareSoundHandle) -> Unit,
)

/**
 * Minimal track abstraction for `AudioTrack.MODE_STREAM` playback so dual-owner release
 * ref-counting, gain/pan updates, and tail-drain interruption can be verified deterministically
 * on JVM host tests.
 */
internal interface PcmTrackSink {
    val isInitialized: Boolean
    val isPlayingState: Boolean
    fun writeBlocking(data: ByteArray, offset: Int, count: Int): Int
    fun setGain(effectiveVolume: Float, pan: Float)
    fun play()
    fun pauseFlushStop()
    fun stopAfterDrain()
    fun release()
}

/**
 * Computes the sample-rate-aware tail drain wait in milliseconds after the final PCM chunk is
 * written to a `MODE_STREAM` [AudioTrack] ring buffer.
 *
 * Scales with `minOf(bufferBytes, totalPcmBytes)` and bytes-per-second so low-rate mono clips
 * (such as 22.05 kHz or 11.025 kHz mono) finish draining their 32 KiB ring buffer without
 * truncation while remaining bounded by [SFX_STREAM_MAX_DRAIN_MS] (`>= 1600 ms`).
 */
internal fun computeStreamTailDrainMillis(
    bufferBytes: Int,
    totalPcmBytes: Int,
    sampleRate: Int,
    channels: Int,
    bitsPerSample: Int,
): Long {
    val bytesPerSample = bitsPerSample / BITS_PER_BYTE
    val bytesPerSecond = sampleRate.toLong() * channels.toLong() * bytesPerSample.toLong()
    val queuedBytes = minOf(bufferBytes, totalPcmBytes).toLong()
    return if (bytesPerSecond <= 0L || queuedBytes <= 0L) {
        0L
    } else {
        val drainMs = (queuedBytes * MILLIS_PER_SECOND + bytesPerSecond - 1L) / bytesPerSecond
        (drainMs + SFX_STREAM_DRAIN_SAFETY_MARGIN_MS).coerceAtMost(SFX_STREAM_MAX_DRAIN_MS)
    }
}

/** Applies linear volume and stereo balance pan to an initialized Android [AudioTrack]. */
@Suppress("DEPRECATION")
internal fun applyAudioTrackGainAndPan(track: AudioTrack, effectiveVolume: Float, pan: Float) {
    val volumeClamped = effectiveVolume.coerceIn(0f, 1f)
    val panClamped = pan.coerceIn(-1f, 1f)
    if (panClamped == 0f) {
        track.setVolume(volumeClamped)
    } else {
        val leftGain = (volumeClamped * (1f - panClamped.coerceAtLeast(0f))).coerceIn(0f, 1f)
        val rightGain = (volumeClamped * (1f + panClamped.coerceAtMost(0f))).coerceIn(0f, 1f)
        track.setStereoVolume(leftGain, rightGain)
    }
}

/** Configuration bundle for creating an [AndroidStreamingSfxHandle]. */
internal class StreamingSfxSpec(
    val pcm: ByteArray,
    val alignedSize: Int,
    val loop: Boolean,
    val tailDrainMillis: Long,
    val initialVolume: Float,
    val initialPan: Float,
    val computeEffectiveVolume: (Float) -> Float,
    val onFinished: (VolumeAwareSoundHandle) -> Unit,
    val sleepDrain: (Long) -> Unit = Thread::sleep,
)

/**
 * Opens an `AudioTrack.MODE_STATIC` SFX handle for clips within the static AudioFlinger budget.
 */
internal fun openAndroidStaticSfxHandle(
    clip: AudioClip,
    alignedSize: Int,
    request: SfxTrackRequest,
): VolumeAwareSoundHandle? = runCatching {
    val track = buildStaticAudioTrack(clip, alignedSize, isMusic = false)
    if (track == null) {
        null
    } else {
        if (request.loop) {
            val frameSize = (clip.bitsPerSample / BITS_PER_BYTE) * clip.channels
            val totalFrames = alignedSize / frameSize
            if (totalFrames > 0) track.setLoopPoints(0, totalFrames, -1)
        }
        AndroidStaticSoundHandle(
            track = track,
            request = request,
        )
    }
}.onFailure { error ->
    logTrackWarning("AudioTrack creation failed for clip '${clip.id}': ${error.message}")
}.getOrNull()

/**
 * Opens an `AudioTrack.MODE_STREAM` SFX handle using a 32 KiB ring buffer, dual-owner
 * `track.release()` ref-counting, sample-rate-aware tail drain wait, and live volume/pan updates.
 */
internal fun openAndroidStreamingSfxHandle(
    clip: AudioClip,
    alignedSize: Int,
    request: SfxTrackRequest,
): VolumeAwareSoundHandle? = runCatching {
    val channelConfig = if (clip.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
    val encoding = if (clip.bitsPerSample == 8) AudioFormat.ENCODING_PCM_8BIT else AudioFormat.ENCODING_PCM_16BIT
    val minBuffer = AudioTrack.getMinBufferSize(clip.sampleRate, channelConfig, encoding)
    val bufferBytes = maxOf(minBuffer, SFX_STREAM_BUFFER_BYTES)
    val format = AudioFormat.Builder()
        .setSampleRate(clip.sampleRate)
        .setChannelMask(channelConfig)
        .setEncoding(encoding)
        .build()
    val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
    val track = AudioTrack.Builder()
        .setAudioAttributes(attributes)
        .setAudioFormat(format)
        .setBufferSizeInBytes(bufferBytes)
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build()
    if (track.state != AudioTrack.STATE_INITIALIZED) {
        track.release()
        logTrackWarning(
            "Streaming SFX AudioTrack init failed for clip '${clip.id}' (bytes=$alignedSize, rate=${clip.sampleRate}, ch=${clip.channels})",
        )
        null
    } else {
        val drainMs = computeStreamTailDrainMillis(
            bufferBytes = bufferBytes,
            totalPcmBytes = alignedSize,
            sampleRate = clip.sampleRate,
            channels = clip.channels,
            bitsPerSample = clip.bitsPerSample,
        )
        AndroidStreamingSfxHandle(
            sink = AndroidAudioTrackSink(track),
            spec = StreamingSfxSpec(
                pcm = clip.pcmBytes,
                alignedSize = alignedSize,
                loop = request.loop,
                tailDrainMillis = drainMs,
                initialVolume = request.volume,
                initialPan = request.pan,
                computeEffectiveVolume = request.computeEffectiveVolume,
                onFinished = request.onFinished,
            ),
        )
    }
}.onFailure { error ->
    logTrackWarning("Streaming SFX AudioTrack creation failed for clip '${clip.id}': ${error.message}")
}.getOrNull()

internal fun buildStaticAudioTrack(clip: AudioClip, alignedSize: Int, isMusic: Boolean): AudioTrack? {
    val format = AudioFormat.Builder()
        .setSampleRate(clip.sampleRate)
        .setChannelMask(if (clip.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO)
        .setEncoding(if (clip.bitsPerSample == 8) AudioFormat.ENCODING_PCM_8BIT else AudioFormat.ENCODING_PCM_16BIT)
        .build()
    val attributes = AudioAttributes.Builder()
        .setUsage(if (isMusic) AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_GAME)
        .setContentType(if (isMusic) AudioAttributes.CONTENT_TYPE_MUSIC else AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
    val track = AudioTrack.Builder()
        .setAudioAttributes(attributes)
        .setAudioFormat(format)
        .setBufferSizeInBytes(alignedSize)
        .setTransferMode(AudioTrack.MODE_STATIC)
        .build()
    val valid = track.state == AudioTrack.STATE_INITIALIZED && track.write(clip.pcmBytes, 0, alignedSize) > 0
    return if (valid) {
        track
    } else {
        track.release()
        logTrackWarning(
            "AudioTrack init/write failed for clip '${clip.id}' (bytes=$alignedSize, rate=${clip.sampleRate}, ch=${clip.channels})",
        )
        null
    }
}

internal class AndroidStaticSoundHandle(
    private val track: AudioTrack,
    private val request: SfxTrackRequest,
) : VolumeAwareSoundHandle {
    @Volatile
    private var userVolume: Float = request.volume

    @Volatile
    private var userPan: Float = request.pan

    private val stopped = AtomicBoolean(false)

    init {
        applyCurrentVolumes()
    }

    override fun start() {
        runIgnoringFailure {
            if (!stopped.get() && track.state == AudioTrack.STATE_INITIALIZED) {
                track.play()
            }
        }
    }

    override val isPlaying: Boolean
        get() = runCatching {
            !stopped.get() &&
                track.state == AudioTrack.STATE_INITIALIZED &&
                track.playState == AudioTrack.PLAYSTATE_PLAYING
        }.getOrDefault(false)

    override fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        runIgnoringFailure {
            if (track.state == AudioTrack.STATE_INITIALIZED) {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.stop()
                }
                track.release()
            }
        }
        request.onFinished(this)
    }

    override fun update(volume: Float, pan: Float) {
        userVolume = volume
        userPan = pan
        applyCurrentVolumes()
    }

    override fun applyCurrentVolumes() {
        if (stopped.get() || track.state != AudioTrack.STATE_INITIALIZED) return
        val effectiveVolume = request.computeEffectiveVolume(userVolume)
        runIgnoringFailure { applyAudioTrackGainAndPan(track, effectiveVolume, userPan) }
    }
}

/**
 * Streaming SFX handle backed by a [PcmTrackSink] and a dedicated daemon feeder thread.
 *
 * Uses dual-owner ref-counting (handle owner + started feeder thread owner) plus transient retains
 * around live gain updates so `sink.release()` runs exactly once after all active callers finish,
 * whether playback ends naturally after tail drain or is interrupted early by [stop].
 */
internal class AndroidStreamingSfxHandle(
    private val sink: PcmTrackSink,
    private val spec: StreamingSfxSpec,
) : VolumeAwareSoundHandle {
    @Volatile
    private var userVolume: Float = spec.initialVolume

    @Volatile
    private var userPan: Float = spec.initialPan

    @Volatile
    private var writerThread: Thread? = null

    private val started = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)
    private val releaseRefs = AtomicInteger(1)

    init {
        applyCurrentVolumes()
    }

    override val isPlaying: Boolean
        get() = !stopRequested.get() && !finished.get() && withLiveTrack(false) {
            sink.isInitialized && sink.isPlayingState
        }

    override fun start() {
        if (!started.compareAndSet(false, true)) return
        if (stopRequested.get() || !tryRetainTrack()) return
        applyCurrentVolumes()
        runIgnoringFailure { sink.play() }
        val thread = Thread(::pumpPcm, "awake-android-pcm-sfx").apply {
            isDaemon = true
        }
        writerThread = thread
        thread.start()
        if (stopRequested.get()) {
            thread.interrupt()
        }
    }

    override fun update(volume: Float, pan: Float) {
        userVolume = volume
        userPan = pan
        applyCurrentVolumes()
    }

    override fun applyCurrentVolumes() {
        if (stopRequested.get() || finished.get()) return
        val effectiveVolume = spec.computeEffectiveVolume(userVolume).coerceIn(0f, 1f)
        val pan = userPan
        withLiveTrack(Unit) {
            if (sink.isInitialized) {
                sink.setGain(effectiveVolume, pan)
            }
        }
    }

    override fun stop() {
        if (!stopRequested.compareAndSet(false, true)) return
        runIgnoringFailure { sink.pauseFlushStop() }
        writerThread?.interrupt()
        spec.onFinished(this)
        releaseWhenDone()
    }

    internal fun awaitWriterForTest(timeoutMs: Long = 2_000L) {
        writerThread?.join(timeoutMs)
    }

    private fun pumpPcm() {
        try {
            val completed = writeAllChunks()
            if (completed && !spec.loop && !stopRequested.get()) {
                if (spec.tailDrainMillis > 0L) {
                    runIgnoringFailure { spec.sleepDrain(spec.tailDrainMillis) }
                }
                if (!stopRequested.get()) {
                    runIgnoringFailure { sink.stopAfterDrain() }
                }
            }
        } catch (_: Throwable) {
            // Interrupted or AudioTrack stopped during teardown.
        } finally {
            finished.set(true)
            spec.onFinished(this)
            releaseWhenDone()
            if (stopRequested.compareAndSet(false, true)) {
                releaseWhenDone()
            }
        }
    }

    private fun writeAllChunks(): Boolean {
        var offset = 0
        while (!stopRequested.get() && offset < spec.alignedSize) {
            val count = minOf(SFX_STREAM_CHUNK_BYTES, spec.alignedSize - offset)
            val written = sink.writeBlocking(spec.pcm, offset, count)
            if (written <= 0) return false
            offset += written
            if (offset >= spec.alignedSize && spec.loop) {
                offset = 0
            }
        }
        return offset >= spec.alignedSize
    }

    private inline fun <T> withLiveTrack(fallback: T, block: () -> T): T =
        if (!tryRetainTrack()) {
            fallback
        } else {
            try {
                runCatching(block).getOrDefault(fallback)
            } finally {
                releaseWhenDone()
            }
        }

    private fun tryRetainTrack(): Boolean {
        while (true) {
            val current = releaseRefs.get()
            if (current <= 0) return false
            if (releaseRefs.compareAndSet(current, current + 1)) return true
        }
    }

    private fun releaseWhenDone() {
        if (releaseRefs.decrementAndGet() == 0) {
            runIgnoringFailure { sink.release() }
        }
    }
}

private class AndroidAudioTrackSink(
    private val track: AudioTrack,
) : PcmTrackSink {
    override val isInitialized: Boolean
        get() = track.state == AudioTrack.STATE_INITIALIZED

    override val isPlayingState: Boolean
        get() = track.playState == AudioTrack.PLAYSTATE_PLAYING

    override fun writeBlocking(data: ByteArray, offset: Int, count: Int): Int =
        track.write(data, offset, count, AudioTrack.WRITE_BLOCKING)

    override fun setGain(effectiveVolume: Float, pan: Float) {
        applyAudioTrackGainAndPan(track, effectiveVolume, pan)
    }

    override fun play() {
        if (isInitialized) track.play()
    }

    override fun pauseFlushStop() {
        if (isInitialized) {
            track.pause()
            track.flush()
            track.stop()
        }
    }

    override fun stopAfterDrain() {
        if (isInitialized && isPlayingState) {
            track.stop()
        }
    }

    override fun release() {
        track.release()
    }
}
