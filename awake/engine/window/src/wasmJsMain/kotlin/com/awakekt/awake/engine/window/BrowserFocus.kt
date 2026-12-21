/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.awakekt.awake.engine.window

import com.awakekt.awake.engine.platform.WindowLifecycle
import kotlinx.browser.document
import kotlinx.browser.window

/**
 * Subscribes to browser tab visibility and window focus events so [lifecycle] receives live
 * `AppFrame.isFocused` and `AppFrame.isBackgroundThrottled` updates automatically.
 */
internal fun bindBrowserFocusAndVisibility(lifecycle: WindowLifecycle) {
    fun sync() {
        val hidden = isBrowserDocumentHidden()
        lifecycle.setBackgroundThrottled(hidden)
        lifecycle.setWindowFocused(!hidden && isBrowserDocumentFocused())
    }
    sync()
    document.addEventListener("visibilitychange") { sync() }
    window.addEventListener("focus") { sync() }
    window.addEventListener("blur") {
        lifecycle.setWindowFocused(false)
        lifecycle.setBackgroundThrottled(isBrowserDocumentHidden())
    }
}

@JsFun("() => document.hidden === true")
private external fun isBrowserDocumentHidden(): Boolean

@JsFun("() => typeof document.hasFocus === 'function' ? document.hasFocus() : true")
private external fun isBrowserDocumentFocused(): Boolean
