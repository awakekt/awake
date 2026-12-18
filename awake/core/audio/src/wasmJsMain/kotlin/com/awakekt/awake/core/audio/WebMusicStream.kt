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
import kotlin.wasm.unsafe.Pointer
import kotlin.wasm.unsafe.UnsafeWasmMemoryApi
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

/**
 * Valid 46-byte 44.1 kHz 16-bit mono PCM WAV containing one silent sample, used to prime the
 * page-wide reusable `HTMLAudioElement` on the first trusted gesture before any track starts.
 */
internal const val SILENT_WAV_DATA_URI =
    "data:audio/wav;base64,UklGRiYAAABXQVZFZm10IBAAAAABAAEARKwAAIhYAQACABAAZGF0YQIAAAAAAA=="

/**
 * Starts streaming encoded audio through the browser's single reusable page-wide
 * `HTMLAudioElement`, avoiding full-track PCM decoding into Web Audio buffers and preserving
 * mobile Safari media activation across scene and track switches. Returns `null` when DOM audio
 * is absent.
 */
internal fun startWebMusicStream(
    musicController: JsAny,
    source: MusicStreamSource,
    effectiveVolume: Float,
    loop: Boolean,
): WebMusicStreamHandle? {
    val volume = effectiveVolume.coerceIn(0f, 1f)
    return when (source) {
        is MusicStreamSource.FilePath -> {
            if (source.path.isBlank()) null else startAudioElementFromUrl(musicController, source.path, volume, loop)
        }
        is MusicStreamSource.EncodedBytes -> {
            if (source.bytes.isEmpty()) {
                null
            } else {
                val blob = audioBlobOf(source.bytes, source.mimeType.orEmpty())
                startAudioElementFromBlob(musicController, blob, volume, loop)
            }
        }
    }
}

private fun audioBlobOf(bytes: ByteArray, mimeType: String): JsAny = withScopedMemoryAllocator { allocator ->
    val base = allocator.allocate(maxOf(bytes.size, 1))
    storeBytesToLinearMemory(base, bytes)
    audioBlobFromLinearMemory(wasmMemory, base.address.toInt(), bytes.size, mimeType)
}

internal fun storeBytesToLinearMemory(base: Pointer, bytes: ByteArray) {
    val words = bytes.size / Int.SIZE_BYTES
    for (word in 0 until words) {
        val at = word * Int.SIZE_BYTES
        val packed = (bytes[at].toInt() and BYTE_MASK) or
            ((bytes[at + 1].toInt() and BYTE_MASK) shl BYTE_1_SHIFT) or
            ((bytes[at + 2].toInt() and BYTE_MASK) shl BYTE_2_SHIFT) or
            ((bytes[at + 3].toInt() and BYTE_MASK) shl BYTE_3_SHIFT)
        (base + at).storeInt(packed)
    }
    for (at in words * Int.SIZE_BYTES until bytes.size) {
        (base + at).storeByte(bytes[at])
    }
}

internal fun getOrCreateSharedMusicController(env: JsAny): JsAny =
    getOrCreateSharedMusicControllerJs(env, SILENT_WAV_DATA_URI)

@JsFun(
    """
(env, silentWavUri) => {
    const KEY = '__awakeCoreSharedMusicController';
    const root = env && env.global ? env.global : globalThis;
    if (root[KEY]) return root[KEY];

    const state = {
        element: null,
        objectUrl: null,
        trackSeq: 0,
        hasActiveTrack: false,
        loop: false,
        volume: 1,
        primed: false,
        pendingPlay: false,
        playToken: 0,
        playInFlight: 0,
        internalPause: false,
    };

    const revokeObjectUrl = (url) => {
        if (!url) return;
        const urlApi = env && env.URL;
        if (urlApi && typeof urlApi.revokeObjectURL === 'function') {
            try { urlApi.revokeObjectURL(url); } catch (_) {}
        }
    };

    const applyVolume = (element, volume) => {
        const clamped = !(volume > 0) ? 0 : (volume >= 1 ? 1 : volume);
        try { element.volume = clamped; } catch (_) {}
        element.muted = clamped <= 0;
    };

    const ensureElement = () => {
        if (state.element) return state.element;
        const AudioCtor = env && env.Audio;
        if (typeof AudioCtor !== 'function') return null;
        const element = new AudioCtor();
        element.playsInline = true;
        if (typeof element.setAttribute === 'function') {
            element.setAttribute('playsinline', '');
        }
        element.preload = 'auto';
        if (typeof element.addEventListener === 'function') {
            element.addEventListener('pause', () => {
                if (!state.internalPause && state.hasActiveTrack && !element.ended) {
                    state.pendingPlay = true;
                }
            });
            element.addEventListener('ended', () => {
                if (state.hasActiveTrack && !state.loop) {
                    state.hasActiveTrack = false;
                    state.pendingPlay = false;
                }
            });
        }
        state.element = element;
        return element;
    };

    const tryPlay = (isPrime) => {
        const element = state.element;
        if (!element || state.playInFlight !== 0) return;
        const token = ++state.playToken;
        state.playInFlight = token;
        let playPromise;
        try {
            playPromise = element.play();
        } catch (_) {
            if (state.playToken === token) {
                state.playInFlight = 0;
                if (!isPrime && state.hasActiveTrack) {
                    state.pendingPlay = true;
                }
            }
            return;
        }
        const onResolved = () => {
            if (state.playToken !== token) return;
            state.playInFlight = 0;
            state.primed = true;
            if (isPrime) {
                if (!state.hasActiveTrack) {
                    state.internalPause = true;
                    try { element.pause(); } catch (_) {}
                    state.internalPause = false;
                }
            } else {
                state.pendingPlay = false;
            }
        };
        const onRejected = () => {
            if (state.playToken !== token) return;
            state.playInFlight = 0;
            if (!isPrime && state.hasActiveTrack) {
                state.pendingPlay = true;
            }
        };
        if (playPromise && typeof playPromise.then === 'function') {
            playPromise.then(onResolved, onRejected);
        } else {
            onResolved();
        }
    };

    const startSource = (nextUrl, nextObjectUrl, volume, loop) => {
        const element = ensureElement();
        if (!element) {
            revokeObjectUrl(nextObjectUrl);
            return null;
        }
        const previousObjectUrl = state.objectUrl;
        state.objectUrl = nextObjectUrl;
        state.trackSeq++;
        const trackId = state.trackSeq;
        state.hasActiveTrack = true;
        state.loop = loop;
        state.volume = volume;
        state.pendingPlay = true;
        // Invalidate any stale in-flight play() from priming or a previous track before swapping src.
        state.playToken++;
        state.playInFlight = 0;

        element.loop = loop;
        applyVolume(element, volume);
        state.internalPause = true;
        try {
            element.src = nextUrl;
        } finally {
            state.internalPause = false;
        }
        if (previousObjectUrl && previousObjectUrl !== nextObjectUrl) {
            revokeObjectUrl(previousObjectUrl);
        }
        tryPlay(false);
        return { trackId };
    };

    const controller = {
        startUrl(url, volume, loop) {
            return startSource(url, null, volume, loop);
        },
        startBlob(blob, volume, loop) {
            const urlApi = env && env.URL;
            if (!urlApi || typeof urlApi.createObjectURL !== 'function') return null;
            const AudioCtor = env && env.Audio;
            if (typeof AudioCtor !== 'function') return null;
            const objectUrl = urlApi.createObjectURL(blob);
            return startSource(objectUrl, objectUrl, volume, loop);
        },
        setVolume(handle, volume) {
            if (!handle || handle.trackId !== state.trackSeq || !state.hasActiveTrack || !state.element) return;
            state.volume = volume;
            applyVolume(state.element, volume);
        },
        stop(handle) {
            if (!handle || handle.trackId !== state.trackSeq) return;
            const wasActive = state.hasActiveTrack;
            state.hasActiveTrack = false;
            state.pendingPlay = false;
            state.playToken++;
            state.playInFlight = 0;
            if (wasActive && state.element) {
                state.internalPause = true;
                try { state.element.pause(); } catch (_) {}
                state.internalPause = false;
            }
            const previousObjectUrl = state.objectUrl;
            state.objectUrl = null;
            revokeObjectUrl(previousObjectUrl);
        },
        onTrustedGesture() {
            if (state.hasActiveTrack) {
                if (state.pendingPlay || (state.element && state.element.paused && !state.element.ended)) {
                    tryPlay(false);
                }
            } else if (!state.primed && state.playInFlight === 0) {
                const element = ensureElement();
                if (!element) return;
                element.loop = false;
                element.muted = true;
                state.internalPause = true;
                try {
                    element.src = silentWavUri;
                } finally {
                    state.internalPause = false;
                }
                tryPlay(true);
            }
        },
        onLifecycleResume() {
            if (state.hasActiveTrack && (state.pendingPlay || (state.element && state.element.paused && !state.element.ended))) {
                tryPlay(false);
            }
        },
    };

    root[KEY] = controller;
    return controller;
}
""",
)
internal external fun getOrCreateSharedMusicControllerJs(env: JsAny, silentWavUri: String): JsAny

@JsFun(
    """
(memory, byteOffset, byteSize, mimeType) => {
    const view = new Uint8Array(memory.buffer, byteOffset, byteSize);
    return mimeType ? new Blob([view], { type: mimeType }) : new Blob([view]);
}
""",
)
internal external fun audioBlobFromLinearMemory(
    memory: JsAny,
    byteOffset: Int,
    byteSize: Int,
    mimeType: String,
): JsAny

@JsFun("(controller, url, volume, loop) => controller.startUrl(url, volume, loop)")
internal external fun startAudioElementFromUrl(
    controller: JsAny,
    url: String,
    volume: Float,
    loop: Boolean,
): WebMusicStreamHandle?

@JsFun("(controller, blob, volume, loop) => controller.startBlob(blob, volume, loop)")
internal external fun startAudioElementFromBlob(
    controller: JsAny,
    blob: JsAny,
    volume: Float,
    loop: Boolean,
): WebMusicStreamHandle?

@JsFun("(controller, stream, volume) => controller.setVolume(stream, volume)")
internal external fun setWebMusicStreamVolume(controller: JsAny, stream: WebMusicStreamHandle, volume: Float)

@JsFun("(controller, stream) => controller.stop(stream)")
internal external fun stopWebMusicStream(controller: JsAny, stream: WebMusicStreamHandle)

private const val BYTE_MASK = 0xFF
private const val BYTE_1_SHIFT = 8
private const val BYTE_2_SHIFT = 16
private const val BYTE_3_SHIFT = 24
