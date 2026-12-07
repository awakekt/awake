/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.awakekt.awake.core.audio

import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest
import kotlin.js.JsAny
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Executes the real `WebAudioPlayer`, `WebAudioContext`, and `WebMusicStream` JS interop blocks
 * against a simulated iOS Safari environment (read-only `HTMLAudioElement.volume`, `NotAllowedError`
 * outside user gestures, `interrupted` `AudioContext`, and touch `pointerdown -> touchend ->
 * pointerup -> click` sequences).
 */
class WebAudioMobileSafariTest {

    @Test
    fun installSetsPlaybackAudioSessionAndTouchPointerDownDoesNotUnlockOrStripListeners() = runTest {
        val sim = createIosSafariSim()
        val player = WebAudioPlayer(context = simContext(sim), ownsContext = true, env = simEnv(sim))

        assertEquals("playback", simAudioSessionType(sim))
        val installedListeners = simListenerCount(sim)
        assertTrue(installedListeners >= 8, "Expected persistent gesture + lifecycle listeners, got $installedListeners")

        // Touch pointerdown does not grant WebKit user activation and must never strip unlock listeners.
        simDispatchTouchPointerDown(sim, trusted = true)
        flushMicrotasks().await<JsAny?>()
        assertEquals("suspended", simContextState(sim))
        assertEquals(0, simResumeCalls(sim))
        assertEquals(0, simSilentBufferStarts(sim))
        assertEquals(0, simAudioElementCount(sim))
        assertEquals(installedListeners, simListenerCount(sim))

        // Full tap sequence (pointerdown[touch] -> touchend -> pointerup -> click) unlocks AudioContext
        // with a 1-sample silent AudioBufferSourceNode and primes ONE shared HTMLAudioElement with a
        // 46-byte silent WAV data URI without issuing duplicate play() calls.
        simDispatchTapSequence(sim, trusted = true)
        flushMicrotasks().await<JsAny?>()

        assertEquals("running", simContextState(sim))
        assertTrue(simSilentBufferStarts(sim) >= 1, "Expected 1-sample silent AudioBufferSourceNode on trusted gesture")
        assertTrue(simResumeCalls(sim) >= 1)
        assertEquals(installedListeners, simListenerCount(sim), "Unlock listeners must stay persistent for interruptions")

        assertEquals(1, simAudioElementCount(sim))
        assertTrue(simPrimaryAudioPlaysInline(sim))
        assertEquals("", simPrimaryAudioPlaysInlineAttr(sim))
        assertEquals("auto", simPrimaryAudioPreload(sim))
        assertEquals(1, simPrimaryAudioPlayCalls(sim), "touchend -> pointerup -> click must not issue duplicate play() calls")
        assertEquals(SILENT_WAV_DATA_URI, simPrimaryAudioSrc(sim))
        assertEquals(46, decodeDataUriByteLength(SILENT_WAV_DATA_URI))
        assertTrue(simPrimaryAudioPaused(sim), "Silent prime element should pause cleanly after activation resolves")

        // Subsequent tap before any track starts must not re-prime or call play() again.
        simDispatchTapSequence(sim, trusted = true)
        flushMicrotasks().await<JsAny?>()
        assertEquals(1, simPrimaryAudioPlayCalls(sim))

        player.dispose()
        assertEquals(0, simListenerCount(sim), "dispose() must remove all window and document listeners")
    }

    @Test
    fun mousePointerDownUnlocksImmediatelyWithoutWaitingForPointerUp() = runTest {
        val sim = createIosSafariSim()
        val player = WebAudioPlayer(context = simContext(sim), ownsContext = true, env = simEnv(sim))

        simDispatchMousePointerDown(sim, trusted = true)
        flushMicrotasks().await<JsAny?>()

        assertEquals("running", simContextState(sim))
        assertEquals(1, simSilentBufferStarts(sim))
        assertEquals(1, simAudioElementCount(sim))
        assertEquals(1, simPrimaryAudioPlayCalls(sim))

        player.dispose()
    }

    @Test
    fun queuedPlayMusicStreamBeforeGestureRetriesOnceOnNextTapWithZeroDuplicatePlays() = runTest {
        val sim = createIosSafariSim()
        val player = WebAudioPlayer(context = simContext(sim), ownsContext = true, env = simEnv(sim))

        // Starting music before any user gesture gets NotAllowedError and queues pendingPlay.
        val trackA = MusicStreamSource.EncodedBytes("bgm/harbor.ogg", byteArrayOf(0x4F, 0x67, 0x67, 0x53))
        assertTrue(player.playMusicStream(trackA, volume = 0.5f, loop = true))
        flushMicrotasks().await<JsAny?>()

        assertEquals(1, simAudioElementCount(sim))
        assertEquals(1, simPrimaryAudioPlayCalls(sim))
        assertTrue(simPrimaryAudioPaused(sim), "play() outside gesture must remain paused until next gesture")
        assertEquals("blob:ios-sim/1", simPrimaryAudioSrc(sim))

        // Touch pointerdown must not trigger play().
        simDispatchTouchPointerDown(sim, trusted = true)
        flushMicrotasks().await<JsAny?>()
        assertEquals(1, simPrimaryAudioPlayCalls(sim))

        // One full tap retries pendingPlay ONCE across touchend -> pointerup -> click and keeps trackA src.
        simDispatchTapSequence(sim, trusted = true)
        flushMicrotasks().await<JsAny?>()
        assertEquals(2, simPrimaryAudioPlayCalls(sim), "Tap must issue exactly one retry play() call")
        assertFalse(simPrimaryAudioPaused(sim), "Queued music track must now be actively playing")
        assertEquals("blob:ios-sim/1", simPrimaryAudioSrc(sim), "Active track src must not be overwritten with silent WAV")
        assertFalse(simPrimaryAudioMuted(sim))

        player.dispose()
    }

    @Test
    fun trackSwitchingReusesSingleElementAtomicallyWithoutPauseOrRemoveAttributeAndRevokesBlobs() = runTest {
        val sim = createIosSafariSim()
        val firstPlayer = WebAudioPlayer(context = simContext(sim), ownsContext = true, env = simEnv(sim))

        // First tap primes the single page-wide HTMLAudioElement.
        simDispatchTapSequence(sim, trusted = true)
        flushMicrotasks().await<JsAny?>()
        assertEquals(1, simAudioElementCount(sim))

        // Switch through multiple Blob and URL tracks outside any gesture.
        val trackA = MusicStreamSource.EncodedBytes("bgm/zone_a.ogg", byteArrayOf(1, 2, 3, 4))
        val trackB = MusicStreamSource.EncodedBytes("bgm/zone_b.ogg", byteArrayOf(5, 6, 7, 8))
        val trackC = MusicStreamSource.FilePath("bgm/zone_c", "/audio/zone_c.mp3")

        assertTrue(firstPlayer.playMusicStream(trackA, volume = 0.8f, loop = true))
        flushMicrotasks().await<JsAny?>()
        assertFalse(simPrimaryAudioPaused(sim))
        val pausesBeforeSwitch = simPrimaryAudioPauseCalls(sim)
        val removeSrcBeforeSwitch = simPrimaryAudioRemoveSrcCalls(sim)

        assertTrue(firstPlayer.playMusicStream(trackB, volume = 0.7f, loop = true))
        flushMicrotasks().await<JsAny?>()
        assertEquals(1, simAudioElementCount(sim), "Track switching must reuse one page-wide HTMLAudioElement")
        assertEquals(pausesBeforeSwitch, simPrimaryAudioPauseCalls(sim), "Track switch must not call pause() before src swap")
        assertEquals(removeSrcBeforeSwitch, simPrimaryAudioRemoveSrcCalls(sim), "Track switch must not call removeAttribute('src')")
        assertEquals("blob:ios-sim/1", simRevokedBlobUrlsJoined(sim), "Previous blob URL must be revoked on swap")
        assertFalse(simPrimaryAudioPaused(sim))

        assertTrue(firstPlayer.playMusicStream(trackC, volume = 0.6f, loop = false))
        flushMicrotasks().await<JsAny?>()
        assertEquals(1, simAudioElementCount(sim))
        assertEquals(pausesBeforeSwitch, simPrimaryAudioPauseCalls(sim))
        assertEquals("blob:ios-sim/1,blob:ios-sim/2", simRevokedBlobUrlsJoined(sim))
        assertEquals("/audio/zone_c.mp3", simPrimaryAudioSrc(sim))
        assertFalse(simPrimaryAudioPaused(sim))

        // Recreating WebAudioPlayer across scene switches still reuses the exact same unlocked element.
        firstPlayer.dispose()
        val secondPlayer = WebAudioPlayer(context = simContext(sim), ownsContext = true, env = simEnv(sim))
        assertTrue(secondPlayer.playMusicStream(MusicStreamSource.FilePath("bgm/zone_d", "/audio/zone_d.mp3"), volume = 0.5f, loop = true))
        flushMicrotasks().await<JsAny?>()
        assertEquals(1, simAudioElementCount(sim), "Page-wide element must persist across WebAudioPlayer instances")
        assertFalse(simPrimaryAudioPaused(sim), "Activation must survive across scene player recreation without a new tap")

        secondPlayer.dispose()
    }

    @Test
    fun readOnlyVolumeMirrorsMutedPropertyWhenEffectiveVolumeHitsZero() = runTest {
        val sim = createIosSafariSim()
        val player = WebAudioPlayer(context = simContext(sim), ownsContext = true, env = simEnv(sim))

        simDispatchTapSequence(sim, trusted = true)
        flushMicrotasks().await<JsAny?>()

        assertTrue(player.playMusicStream(MusicStreamSource.FilePath("bgm/town", "/audio/town.mp3"), volume = 0.5f, loop = true))
        flushMicrotasks().await<JsAny?>()
        assertFalse(simPrimaryAudioMuted(sim))

        player.musicVolume = 0f
        assertTrue(simPrimaryAudioMuted(sim), "Zero musicVolume must set element.muted = true on iOS Safari")

        player.musicVolume = 0.6f
        assertFalse(simPrimaryAudioMuted(sim), "Non-zero musicVolume must clear element.muted")

        player.masterVolume = 0f
        assertTrue(simPrimaryAudioMuted(sim), "Zero masterVolume must set element.muted = true on iOS Safari")

        player.masterVolume = 1f
        assertFalse(simPrimaryAudioMuted(sim))

        assertTrue(player.playMusicStream(MusicStreamSource.FilePath("bgm/silent", "/audio/silent.mp3"), volume = 0f, loop = true))
        assertTrue(simPrimaryAudioMuted(sim), "Track volume 0 must start with element.muted = true")

        player.dispose()
    }

    @Test
    fun interruptedAudioContextAndPausedMusicRecoverOnLifecycleAndNextGesture() = runTest {
        val sim = createIosSafariSim()
        val player = WebAudioPlayer(context = simContext(sim), ownsContext = true, env = simEnv(sim))

        simDispatchTapSequence(sim, trusted = true)
        flushMicrotasks().await<JsAny?>()
        assertTrue(player.playMusicStream(MusicStreamSource.FilePath("bgm/field", "/audio/field.mp3"), volume = 0.6f, loop = true))
        flushMicrotasks().await<JsAny?>()
        assertEquals("running", simContextState(sim))
        assertFalse(simPrimaryAudioPaused(sim))

        // Simulate OS interruption (phone call / lock screen): context -> interrupted, audio element paused.
        simSetContextState(sim, "interrupted")
        simSimulateOsAudioInterrupt(sim)
        assertTrue(simPrimaryAudioPaused(sim))
        val playsBeforeHidden = simPrimaryAudioPlayCalls(sim)

        // Hidden visibilitychange must not retry playback.
        simDispatchVisibility(sim, "hidden")
        flushMicrotasks().await<JsAny?>()
        assertEquals(playsBeforeHidden, simPrimaryAudioPlayCalls(sim))
        assertEquals("interrupted", simContextState(sim))

        // Visible visibilitychange + pageshow + focus recover without overlapping duplicate play() calls.
        simDispatchVisibility(sim, "visible")
        simDispatchWindowLifecycle(sim, "pageshow")
        simDispatchWindowLifecycle(sim, "focus")
        flushMicrotasks().await<JsAny?>()

        assertEquals("running", simContextState(sim))
        assertFalse(simPrimaryAudioPaused(sim))
        assertEquals(playsBeforeHidden + 1, simPrimaryAudioPlayCalls(sim), "Lifecycle bursts must not trigger duplicate play() calls")

        // Now simulate a stricter interruption where lifecycle resume is rejected until a new trusted gesture.
        simSetAllowLifecycleResume(sim, false)
        simSetContextState(sim, "interrupted")
        simSetPrimaryAudioActivated(sim, false)
        simSimulateOsAudioInterrupt(sim)
        val silentStartsBefore = simSilentBufferStarts(sim)

        simDispatchVisibility(sim, "visible")
        flushMicrotasks().await<JsAny?>()
        assertEquals("interrupted", simContextState(sim))
        assertTrue(simPrimaryAudioPaused(sim))

        // Next trusted tap recovers both interrupted AudioContext (with 1-sample silent buffer) and music element.
        simDispatchTapSequence(sim, trusted = true)
        flushMicrotasks().await<JsAny?>()
        assertEquals("running", simContextState(sim))
        assertTrue(simSilentBufferStarts(sim) > silentStartsBefore)
        assertFalse(simPrimaryAudioPaused(sim))

        player.dispose()
    }
}

@JsFun(
    """
() => {
    const windowListeners = new Map();
    const documentListeners = new Map();
    const addListener = (map, type, fn, capture) => {
        const key = type + ':' + (!!capture);
        if (!map.has(key)) map.set(key, []);
        const list = map.get(key);
        if (!list.includes(fn)) list.push(fn);
    };
    const removeListener = (map, type, fn, capture) => {
        const key = type + ':' + (!!capture);
        const list = map.get(key);
        if (!list) return;
        const idx = list.indexOf(fn);
        if (idx >= 0) list.splice(idx, 1);
    };
    const dispatch = (map, type, event, capture) => {
        const key = type + ':' + (!!capture);
        const list = (map.get(key) || []).slice();
        for (const fn of list) fn(event);
    };

    const state = {
        inTrustedActivatingGesture: false,
        allowLifecycleResume: true,
        audioElements: [],
        revokedBlobUrls: [],
        nextBlobId: 1,
        audioSession: { type: 'auto' },
    };

    const win = {
        addEventListener(type, fn, capture) { addListener(windowListeners, type, fn, capture); },
        removeEventListener(type, fn, capture) { removeListener(windowListeners, type, fn, capture); },
    };

    const doc = {
        visibilityState: 'visible',
        addEventListener(type, fn, capture) { addListener(documentListeners, type, fn, capture); },
        removeEventListener(type, fn, capture) { removeListener(documentListeners, type, fn, capture); },
    };

    const context = {
        state: 'suspended',
        sampleRate: 44100,
        destination: {},
        silentBufferStarts: 0,
        resumeCalls: 0,
        createGain: () => ({ gain: { value: 1 }, connect() {}, disconnect() {} }),
        createStereoPanner: () => ({ pan: { value: 0 }, connect() {}, disconnect() {} }),
        createBuffer: (channels, length, sampleRate) => ({
            numberOfChannels: channels,
            length,
            sampleRate,
            getChannelData: () => new Float32Array(length),
        }),
        createBufferSource() {
            return {
                buffer: null,
                loop: false,
                onended: null,
                connect() {},
                disconnect() {},
                start() {
                    if (this.buffer && this.buffer.numberOfChannels === 1 && this.buffer.length === 1) {
                        context.silentBufferStarts++;
                    }
                },
                stop() {},
            };
        },
        resume() {
            this.resumeCalls++;
            if (this.state === 'closed') return Promise.resolve();
            const canResume = state.inTrustedActivatingGesture || (state.allowLifecycleResume && this.state === 'interrupted');
            if (!canResume) {
                return Promise.reject(Object.assign(new Error('NotAllowedError'), { name: 'NotAllowedError' }));
            }
            this.state = 'running';
            return Promise.resolve();
        },
        close() {
            this.state = 'closed';
            return Promise.resolve();
        },
    };

    class SimulatedIosAudioElement {
        constructor() {
            this._src = '';
            this._attrs = {};
            this._listeners = new Map();
            this.playsInline = false;
            this.preload = '';
            this.loop = false;
            this.muted = false;
            this.paused = true;
            this.ended = false;
            this.activated = false;
            this.playCalls = 0;
            this.pauseCalls = 0;
            this.removeSrcCalls = 0;
            state.audioElements.push(this);
        }
        get volume() { return 1; }
        get src() { return this._src; }
        set src(value) {
            this._src = String(value);
            if (!this._src) this.paused = true;
        }
        setAttribute(name, value) { this._attrs[name] = String(value); }
        getAttribute(name) { return Object.prototype.hasOwnProperty.call(this._attrs, name) ? this._attrs[name] : ''; }
        removeAttribute(name) {
            delete this._attrs[name];
            if (name === 'src') {
                this.removeSrcCalls++;
                this._src = '';
            }
        }
        addEventListener(type, fn) {
            if (!this._listeners.has(type)) this._listeners.set(type, []);
            this._listeners.get(type).push(fn);
        }
        dispatchLocal(type) {
            const list = (this._listeners.get(type) || []).slice();
            for (const fn of list) fn({ type, target: this });
        }
        pause() {
            this.pauseCalls++;
            this.paused = true;
            this.dispatchLocal('pause');
        }
        simulateOsInterrupt() {
            this.paused = true;
            this.dispatchLocal('pause');
        }
        play() {
            this.playCalls++;
            const allowed = this.activated || state.inTrustedActivatingGesture;
            return new Promise((resolve, reject) => {
                Promise.resolve().then(() => {
                    if (!allowed) {
                        reject(Object.assign(new Error('NotAllowedError'), { name: 'NotAllowedError' }));
                        return;
                    }
                    this.activated = true;
                    this.paused = false;
                    resolve();
                });
            });
        }
    }

    const urlApi = {
        createObjectURL: () => 'blob:ios-sim/' + (state.nextBlobId++),
        revokeObjectURL: (url) => { state.revokedBlobUrls.push(url); },
    };

    const env = {
        global: {},
        window: win,
        document: doc,
        navigator: { audioSession: state.audioSession },
        Audio: SimulatedIosAudioElement,
        URL: urlApi,
    };

    return {
        env,
        state,
        context,
        dispatchTouchPointerDown(trusted) {
            dispatch(windowListeners, 'pointerdown', { type: 'pointerdown', pointerType: 'touch', isTrusted: trusted }, true);
        },
        dispatchMousePointerDown(trusted) {
            const prev = state.inTrustedActivatingGesture;
            state.inTrustedActivatingGesture = !!trusted;
            try {
                dispatch(windowListeners, 'pointerdown', { type: 'pointerdown', pointerType: 'mouse', isTrusted: trusted }, true);
            } finally {
                state.inTrustedActivatingGesture = prev;
            }
        },
        dispatchTapSequence(trusted) {
            dispatch(windowListeners, 'pointerdown', { type: 'pointerdown', pointerType: 'touch', isTrusted: trusted }, true);
            const prev = state.inTrustedActivatingGesture;
            state.inTrustedActivatingGesture = !!trusted;
            try {
                dispatch(windowListeners, 'touchend', { type: 'touchend', isTrusted: trusted }, true);
                dispatch(windowListeners, 'pointerup', { type: 'pointerup', pointerType: 'touch', isTrusted: trusted }, true);
                dispatch(windowListeners, 'click', { type: 'click', isTrusted: trusted }, true);
            } finally {
                state.inTrustedActivatingGesture = prev;
            }
        },
        dispatchVisibility(visibilityState) {
            doc.visibilityState = visibilityState;
            dispatch(documentListeners, 'visibilitychange', { type: 'visibilitychange' }, false);
        },
        dispatchWindowLifecycle(type) {
            dispatch(windowListeners, type, { type }, false);
        },
        listenerCount() {
            let total = 0;
            for (const list of windowListeners.values()) total += list.length;
            for (const list of documentListeners.values()) total += list.length;
            return total;
        },
    };
}
""",
)
private external fun createIosSafariSim(): JsAny

@JsFun("(sim) => sim.env")
private external fun simEnv(sim: JsAny): JsAny

@JsFun("(sim) => sim.context")
private external fun simContext(sim: JsAny): JsAny

@JsFun("(sim) => sim.state.audioSession.type")
private external fun simAudioSessionType(sim: JsAny): String

@JsFun("(sim) => sim.listenerCount()")
private external fun simListenerCount(sim: JsAny): Int

@JsFun("(sim) => sim.context.state")
private external fun simContextState(sim: JsAny): String

@JsFun("(sim, value) => { sim.context.state = value; }")
private external fun simSetContextState(sim: JsAny, value: String)

@JsFun("(sim, allow) => { sim.state.allowLifecycleResume = allow; }")
private external fun simSetAllowLifecycleResume(sim: JsAny, allow: Boolean)

@JsFun("(sim) => sim.context.resumeCalls")
private external fun simResumeCalls(sim: JsAny): Int

@JsFun("(sim) => sim.context.silentBufferStarts")
private external fun simSilentBufferStarts(sim: JsAny): Int

@JsFun("(sim) => sim.state.audioElements.length")
private external fun simAudioElementCount(sim: JsAny): Int

@JsFun("(sim) => sim.state.audioElements[0].playsInline")
private external fun simPrimaryAudioPlaysInline(sim: JsAny): Boolean

@JsFun("(sim) => sim.state.audioElements[0].getAttribute('playsinline')")
private external fun simPrimaryAudioPlaysInlineAttr(sim: JsAny): String

@JsFun("(sim) => sim.state.audioElements[0].preload")
private external fun simPrimaryAudioPreload(sim: JsAny): String

@JsFun("(sim) => sim.state.audioElements[0].playCalls")
private external fun simPrimaryAudioPlayCalls(sim: JsAny): Int

@JsFun("(sim) => sim.state.audioElements[0].pauseCalls")
private external fun simPrimaryAudioPauseCalls(sim: JsAny): Int

@JsFun("(sim) => sim.state.audioElements[0].removeSrcCalls")
private external fun simPrimaryAudioRemoveSrcCalls(sim: JsAny): Int

@JsFun("(sim) => sim.state.audioElements[0].src")
private external fun simPrimaryAudioSrc(sim: JsAny): String

@JsFun("(sim) => sim.state.audioElements[0].paused")
private external fun simPrimaryAudioPaused(sim: JsAny): Boolean

@JsFun("(sim) => sim.state.audioElements[0].muted")
private external fun simPrimaryAudioMuted(sim: JsAny): Boolean

@JsFun("(sim, activated) => { sim.state.audioElements[0].activated = activated; }")
private external fun simSetPrimaryAudioActivated(sim: JsAny, activated: Boolean)

@JsFun("(sim) => { sim.state.audioElements[0].simulateOsInterrupt(); }")
private external fun simSimulateOsAudioInterrupt(sim: JsAny)

@JsFun("(sim) => sim.state.revokedBlobUrls.join(',')")
private external fun simRevokedBlobUrlsJoined(sim: JsAny): String

@JsFun("(sim, trusted) => sim.dispatchTouchPointerDown(trusted)")
private external fun simDispatchTouchPointerDown(sim: JsAny, trusted: Boolean)

@JsFun("(sim, trusted) => sim.dispatchMousePointerDown(trusted)")
private external fun simDispatchMousePointerDown(sim: JsAny, trusted: Boolean)

@JsFun("(sim, trusted) => sim.dispatchTapSequence(trusted)")
private external fun simDispatchTapSequence(sim: JsAny, trusted: Boolean)

@JsFun("(sim, state) => sim.dispatchVisibility(state)")
private external fun simDispatchVisibility(sim: JsAny, state: String)

@JsFun("(sim, type) => sim.dispatchWindowLifecycle(type)")
private external fun simDispatchWindowLifecycle(sim: JsAny, type: String)

@JsFun("() => Promise.resolve().then(() => Promise.resolve()).then(() => Promise.resolve()).then(() => Promise.resolve())")
private external fun flushMicrotasks(): Promise<JsAny?>

@JsFun(
    """
(uri) => {
    const b64 = uri.slice(uri.indexOf(',') + 1);
    const bin = atob(b64);
    if (bin.slice(0, 4) !== 'RIFF' || bin.slice(8, 12) !== 'WAVE') return -1;
    return bin.length;
}
""",
)
private external fun decodeDataUriByteLength(uri: String): Int
