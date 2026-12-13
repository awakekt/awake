/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.awakekt.awake.asset.shaderdsl

// Reading one character makes V8 flatten a concatenated string in place: the same string object
// then points at one flat copy, and the pieces it was built from can be collected.
@JsFun("(text) => { text.charCodeAt(0); return text; }")
private external fun flattenJsString(text: String): String

internal actual fun compactText(text: String): String = flattenJsString(text)
