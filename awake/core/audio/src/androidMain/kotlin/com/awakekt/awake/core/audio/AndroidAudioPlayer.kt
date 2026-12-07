/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.audio

import android.os.SystemClock
import android.util.Log
import java.io.File
import java.util.IdentityHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Internal seam bundle for deterministic JVM host testing of [AndroidAudioPlayer]. */
internal data class AndroidAudioHooks(
    val nowMs: () -> Long = SystemClock::elapsedRealtime,
    val staticSfxOpener: (AudioClip, Int, SfxTrackRequest) -> VolumeAwareSoundHandle? = ::openAndroidStaticSfxHandle,
    val streamingSfxOpener: (AudioClip, Int, SfxTrackRequest) -> VolumeAwareSoundHandle? = ::openAndroidStreamingSfxHandle,
    val pcmMusicOpener: (AudioClip, Float, Boolean) -> AndroidMusicStreamHandle? = ::openAndroidPcmMusic,
    val streamOpener: (MusicStreamSource, Float, Boolean) -> AndroidMusicStreamHandle? = ::openAndroidMediaPlayerStream,
    val prepareMusicSource: (MusicStreamSource) -> MusicStreamSource = { it },
    val runMusicTask: (() -> Unit) -> Unit = { task -> task() },
    val shutdownMusicExecutor: () -> Unit = {},
    val synchronousMusic: Boolean = true,
)

/**
 * Android low-latency audio player built on `AudioTrack` (`MODE_STATIC` with aggregate byte budget
 * and automatic `MODE_STREAM` fallback) for sound effects and `MediaPlayer` / `AudioTrack` for
 * background music.
 *
 * Music open, disk cache materialization, replacement, stop, and disposal all serialize through a
 * single dedicated music executor and generation counter so Binder IPC never stalls frame
 * rendering and rapid track transitions never overlap or leak handles.
 *
 * @param maxConcurrentOneShots Maximum number of concurrent non-looping sound effects before the
 *   oldest active one-shot track is evicted and released.
 * @param maxStaticSfxBytes Maximum aggregate live `MODE_STATIC` PCM bytes before oldest static
 *   one-shot tracks are evicted.
 * @param staticSfxThresholdBytes Maximum single-clip PCM byte length eligible for `MODE_STATIC`
 *   before routing directly to `MODE_STREAM`.
 * @param hooks Internal factory and scheduling seams for host unit tests.
 */
class AndroidAudioPlayer internal constructor(
    maxConcurrentOneShots: Int,
    maxStaticSfxBytes: Int,
    staticSfxThresholdBytes: Int,
    hooks: AndroidAudioHooks,
) : AudioPlayer {
    /**
     * Creates an [AndroidAudioPlayer] backed by Android `AudioTrack` and `MediaPlayer`.
     *
     * @param maxConcurrentOneShots Maximum simultaneous non-looping sound effects.
     * @param maxStaticSfxBytes Maximum aggregate live `MODE_STATIC` AudioFlinger PCM bytes.
     * @param staticSfxThresholdBytes Per-clip PCM threshold above which SFX route to `MODE_STREAM`.
     * @param musicCacheDir Optional writable cache directory used to materialize
     *   [MusicStreamSource.EncodedBytes] into content-addressed files under
     *   `<musicCacheDir>/audio-streams/` on the music executor so `MediaPlayer` avoids OEM
     *   `MediaDataSource` Binder bugs.
     */
    @JvmOverloads
    constructor(
        maxConcurrentOneShots: Int = OneShotTrackReaper.DEFAULT_MAX_CONCURRENT_ONE_SHOTS,
        maxStaticSfxBytes: Int = DEFAULT_MAX_STATIC_SFX_BYTES,
        staticSfxThresholdBytes: Int = DEFAULT_STATIC_SFX_THRESHOLD_BYTES,
        musicCacheDir: File? = null,
    ) : this(
        maxConcurrentOneShots = maxConcurrentOneShots,
        maxStaticSfxBytes = maxStaticSfxBytes,
        staticSfxThresholdBytes = staticSfxThresholdBytes,
        musicExecutor = createMusicExecutor(),
        musicCacheDir = musicCacheDir,
    )

    private constructor(
        maxConcurrentOneShots: Int,
        maxStaticSfxBytes: Int,
        staticSfxThresholdBytes: Int,
        musicExecutor: ExecutorService,
        musicCacheDir: File?,
    ) : this(
        maxConcurrentOneShots = maxConcurrentOneShots,
        maxStaticSfxBytes = maxStaticSfxBytes,
        staticSfxThresholdBytes = staticSfxThresholdBytes,
        hooks = AndroidAudioHooks(
            prepareMusicSource = musicCacheDir?.let { dir -> AndroidMusicDiskCache(dir)::materialize } ?: { it },
            runMusicTask = { task -> musicExecutor.execute(task) },
            shutdownMusicExecutor = musicExecutor::shutdown,
            synchronousMusic = false,
        ),
    )

    internal constructor(
        maxConcurrentOneShots: Int,
        streamOpener: (MusicStreamSource, Float, Boolean) -> AndroidMusicStreamHandle?,
    ) : this(
        maxConcurrentOneShots = maxConcurrentOneShots,
        maxStaticSfxBytes = DEFAULT_MAX_STATIC_SFX_BYTES,
        staticSfxThresholdBytes = DEFAULT_STATIC_SFX_THRESHOLD_BYTES,
        hooks = AndroidAudioHooks(
            streamOpener = streamOpener,
            runMusicTask = { task -> task() },
            synchronousMusic = true,
        ),
    )

    internal constructor(
        maxConcurrentOneShots: Int,
        streamOpener: (MusicStreamSource, Float, Boolean) -> AndroidMusicStreamHandle?,
        runMusicTask: (() -> Unit) -> Unit,
    ) : this(
        maxConcurrentOneShots = maxConcurrentOneShots,
        maxStaticSfxBytes = DEFAULT_MAX_STATIC_SFX_BYTES,
        staticSfxThresholdBytes = DEFAULT_STATIC_SFX_THRESHOLD_BYTES,
        hooks = AndroidAudioHooks(
            streamOpener = streamOpener,
            runMusicTask = runMusicTask,
            synchronousMusic = false,
        ),
    )

    init {
        require(maxStaticSfxBytes > 0) { "maxStaticSfxBytes must be positive, got $maxStaticSfxBytes." }
        require(staticSfxThresholdBytes > 0) {
            "staticSfxThresholdBytes must be positive, got $staticSfxThresholdBytes."
        }
    }

    private val hooks: AndroidAudioHooks = hooks

    override var masterVolume: Float = 1.0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            updateActiveHandles()
            musicCoordinator.updateVolume()
        }

    override var sfxVolume: Float = 1.0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            updateActiveHandles()
        }

    override var musicVolume: Float = 0.6f
        set(value) {
            field = value.coerceIn(0f, 1f)
            musicCoordinator.updateVolume()
        }

    private val effectiveStaticSfxThresholdBytes: Int = minOf(staticSfxThresholdBytes, maxStaticSfxBytes)
    private val activeHandles = CopyOnWriteArrayList<VolumeAwareSoundHandle>()
    private val reaperLock = Any()
    private val oneShotReaper = OneShotTrackReaper(
        nowMs = hooks.nowMs,
        maxConcurrent = maxConcurrentOneShots,
        maxStaticBytes = maxStaticSfxBytes,
    )
    private val loopingStaticBytesByHandle = IdentityHashMap<VolumeAwareSoundHandle, Int>()
    private var activeLoopingStaticBytes: Int = 0
    private val musicCoordinator = AndroidMusicCoordinator(
        hooks = hooks,
        effectiveBusVolume = { (masterVolume * musicVolume).coerceIn(0f, 1f) },
    )

    @Volatile
    private var isDisposed = false

    internal val liveStaticSfxBytes: Int
        get() = synchronized(reaperLock) {
            oneShotReaper.reap()
            oneShotReaper.activeStaticBytes + activeLoopingStaticBytes
        }

    override fun playSound(
        clip: AudioClip,
        volume: Float,
        pan: Float,
        loop: Boolean,
    ): SoundHandle? {
        val alignedSize = if (!isDisposed && clip.isValidForPlayback()) clip.alignedPcmSize() else 0
        if (alignedSize <= 0) return null

        val (created, usedStaticBytes) = createSfxHandle(clip, alignedSize, volume, pan, loop)
        return created?.let { handle ->
            attachSfxHandle(handle, clip, loop, usedStaticBytes)
        }
    }

    override fun playMusic(clip: AudioClip, volume: Float, loop: Boolean) {
        if (isDisposed) return
        if (!clip.isValidForPlayback()) {
            stopMusic()
        } else {
            reapOneShots()
            musicCoordinator.playClip(clip, volume, loop)
        }
    }

    override fun playMusicStream(source: MusicStreamSource, volume: Float, loop: Boolean): Boolean {
        val accepted = !isDisposed && musicCoordinator.playStream(source, volume, loop)
        if (accepted) {
            reapOneShots()
        }
        return accepted
    }

    override fun stopMusic() {
        musicCoordinator.stop()
        reapOneShots()
    }

    override fun dispose() {
        if (isDisposed) return
        isDisposed = true
        musicCoordinator.dispose()
        synchronized(reaperLock) {
            oneShotReaper.stopAll()
            loopingStaticBytesByHandle.clear()
            activeLoopingStaticBytes = 0
        }
        for (handle in activeHandles) {
            handle.stop()
        }
        activeHandles.clear()
    }

    private fun createSfxHandle(
        clip: AudioClip,
        alignedSize: Int,
        volume: Float,
        pan: Float,
        loop: Boolean,
    ): Pair<VolumeAwareSoundHandle?, Int> {
        val preferStatic = alignedSize <= effectiveStaticSfxThresholdBytes
        val canUseStatic = synchronized(reaperLock) {
            when {
                loop && preferStatic -> {
                    oneShotReaper.reserveStaticBytes(alignedSize, activeLoopingStaticBytes)
                    oneShotReaper.canFitStaticBytes(alignedSize, activeLoopingStaticBytes)
                }
                loop -> {
                    oneShotReaper.reap()
                    false
                }
                preferStatic -> {
                    oneShotReaper.reserveSlot(alignedSize, activeLoopingStaticBytes)
                    oneShotReaper.canFitStaticBytes(alignedSize, activeLoopingStaticBytes)
                }
                else -> {
                    oneShotReaper.reserveSlot(requestedStaticBytes = 0)
                    false
                }
            }
        }
        val request = SfxTrackRequest(
            volume = volume,
            pan = pan,
            loop = loop,
            computeEffectiveVolume = { userVol -> (masterVolume * sfxVolume * userVol).coerceIn(0f, 1f) },
            onFinished = ::onSfxHandleFinished,
        )
        val staticHandle = if (canUseStatic) hooks.staticSfxOpener(clip, alignedSize, request) else null
        return if (staticHandle != null) {
            staticHandle to alignedSize
        } else {
            hooks.streamingSfxOpener(clip, alignedSize, request) to 0
        }
    }

    private fun attachSfxHandle(
        handle: VolumeAwareSoundHandle,
        clip: AudioClip,
        loop: Boolean,
        usedStaticBytes: Int,
    ): SoundHandle? {
        activeHandles.add(handle)
        val disposedDuringStart = synchronized(reaperLock) {
            if (!isDisposed) {
                if (loop) {
                    if (usedStaticBytes > 0) {
                        loopingStaticBytesByHandle[handle] = usedStaticBytes
                        activeLoopingStaticBytes += usedStaticBytes
                    }
                } else {
                    oneShotReaper.track(handle, clip.durationMillis(), staticBytes = usedStaticBytes)
                }
            }
            isDisposed
        }
        return if (disposedDuringStart) {
            handle.stop()
            null
        } else {
            handle.start()
            handle
        }
    }

    private fun onSfxHandleFinished(handle: VolumeAwareSoundHandle) {
        activeHandles.remove(handle)
        synchronized(reaperLock) {
            oneShotReaper.remove(handle)
            loopingStaticBytesByHandle.remove(handle)?.let { bytes ->
                activeLoopingStaticBytes = (activeLoopingStaticBytes - bytes).coerceAtLeast(0)
            }
        }
    }

    private fun reapOneShots() {
        synchronized(reaperLock) {
            oneShotReaper.reap()
        }
    }

    private fun updateActiveHandles() {
        for (handle in activeHandles) {
            handle.applyCurrentVolumes()
        }
    }

    /** Default AudioFlinger static SFX memory caps for [AndroidAudioPlayer]. */
    companion object {
        /** Default aggregate live `MODE_STATIC` PCM byte cap (512 KiB). */
        const val DEFAULT_MAX_STATIC_SFX_BYTES: Int = 512 * 1024

        /** Default per-clip `MODE_STATIC` PCM threshold (256 KiB) above which SFX use `MODE_STREAM`. */
        const val DEFAULT_STATIC_SFX_THRESHOLD_BYTES: Int = 256 * 1024
    }
}

private const val ANDROID_AUDIO_LOG_TAG = "AwakeAudio"

internal inline fun runIgnoringFailure(block: () -> Unit) {
    try {
        block()
    } catch (_: Throwable) {
        // Platform audio stub or teardown race; ignore cleanly.
    }
}

internal fun logTrackWarning(message: String) {
    runIgnoringFailure { Log.w(ANDROID_AUDIO_LOG_TAG, message) }
}

private fun createMusicExecutor(): ExecutorService = Executors.newSingleThreadExecutor { runnable ->
    Thread(runnable, "awake-android-music-io").apply { isDaemon = true }
}

private fun AudioClip.alignedPcmSize(): Int {
    val frameSize = (bitsPerSample / 8) * channels
    return if (frameSize > 0) (pcmBytes.size / frameSize) * frameSize else 0
}

private fun AudioClip.isValidForPlayback(): Boolean =
    pcmBytes.isNotEmpty() &&
        sampleRate > 0 &&
        channels in 1..2 &&
        bitsPerSample in listOf(8, 16)
