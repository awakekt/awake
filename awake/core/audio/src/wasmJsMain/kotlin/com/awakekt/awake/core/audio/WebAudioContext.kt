/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.awakekt.awake.core.audio

import kotlin.js.JsAny

@JsFun("() => new AudioContext()")
internal external fun createAudioContext(): JsAny

@JsFun("(context) => context.destination")
internal external fun audioDestination(context: JsAny): JsAny

@JsFun(
    """
() => ({
    global: globalThis,
    window: typeof window !== 'undefined' ? window : null,
    document: typeof document !== 'undefined' ? document : null,
    navigator: typeof navigator !== 'undefined' ? navigator : null,
    Audio: typeof Audio !== 'undefined' ? Audio : null,
    URL: typeof URL !== 'undefined' ? URL : null,
})
""",
)
internal external fun defaultWebAudioEnv(): JsAny

internal fun installAudioUnlock(context: JsAny): JsAny {
    val env = defaultWebAudioEnv()
    return installAudioUnlock(context, env, getOrCreateSharedMusicController(env))
}

@JsFun(
    """
(context, env, musicController) => {
    const nav = env && env.navigator;
    try {
        if (nav && nav.audioSession) {
            nav.audioSession.type = 'playback';
        }
    } catch (_) {}

    const win = env && env.window;
    const doc = env && env.document;
    let silentBuffer = null;

    const resumeContext = (withSilentBuffer) => {
        if (!context || context.state === 'running' || context.state === 'closed') return;
        if (withSilentBuffer) {
            try {
                if (typeof context.createBuffer === 'function' && typeof context.createBufferSource === 'function') {
                    if (!silentBuffer) {
                        silentBuffer = context.createBuffer(1, 1, context.sampleRate || 22050);
                    }
                    const source = context.createBufferSource();
                    source.buffer = silentBuffer;
                    if (context.destination) {
                        source.connect(context.destination);
                    }
                    source.onended = () => {
                        try { source.disconnect(); } catch (_) {}
                    };
                    source.start(0);
                }
            } catch (_) {}
        }
        try {
            const promise = context.resume();
            if (promise && typeof promise.catch === 'function') {
                promise.catch(error => {
                    if (typeof console !== 'undefined' && typeof console.warn === 'function') {
                        console.warn('Awake audio could not resume:', error);
                    }
                });
            }
        } catch (_) {}
    };

    const onGesture = (event) => {
        if (!event || !event.isTrusted) return;
        // Touch pointerdown does not grant WebKit user activation; keep listeners installed for touchend/pointerup/click.
        if (event.type === 'pointerdown' && event.pointerType === 'touch') return;
        resumeContext(true);
        if (musicController && typeof musicController.onTrustedGesture === 'function') {
            musicController.onTrustedGesture();
        }
    };

    const onLifecycleResume = () => {
        resumeContext(false);
        if (musicController && typeof musicController.onLifecycleResume === 'function') {
            musicController.onLifecycleResume();
        }
    };

    const onVisibilityChange = () => {
        if (doc && doc.visibilityState === 'visible') {
            onLifecycleResume();
        }
    };

    if (win && typeof win.addEventListener === 'function') {
        win.addEventListener('pointerdown', onGesture, true);
        win.addEventListener('pointerup', onGesture, true);
        win.addEventListener('touchend', onGesture, true);
        win.addEventListener('click', onGesture, true);
        win.addEventListener('keydown', onGesture, true);
        win.addEventListener('pageshow', onLifecycleResume);
        win.addEventListener('focus', onLifecycleResume);
    }
    if (doc && typeof doc.addEventListener === 'function') {
        doc.addEventListener('visibilitychange', onVisibilityChange);
    }

    return { win, doc, onGesture, onLifecycleResume, onVisibilityChange };
}
""",
)
internal external fun installAudioUnlock(context: JsAny, env: JsAny, musicController: JsAny): JsAny

@JsFun(
    """
(unlock) => {
    if (!unlock) return;
    const { win, doc, onGesture, onLifecycleResume, onVisibilityChange } = unlock;
    if (win && typeof win.removeEventListener === 'function') {
        win.removeEventListener('pointerdown', onGesture, true);
        win.removeEventListener('pointerup', onGesture, true);
        win.removeEventListener('touchend', onGesture, true);
        win.removeEventListener('click', onGesture, true);
        win.removeEventListener('keydown', onGesture, true);
        win.removeEventListener('pageshow', onLifecycleResume);
        win.removeEventListener('focus', onLifecycleResume);
    }
    if (doc && typeof doc.removeEventListener === 'function') {
        doc.removeEventListener('visibilitychange', onVisibilityChange);
    }
}
""",
)
internal external fun removeAudioUnlock(unlock: JsAny)

@JsFun("(context) => { if (context.state !== 'closed') context.close().catch(error => console.warn('Awake audio could not close:', error)); }")
internal external fun closeAudioContext(context: JsAny)
