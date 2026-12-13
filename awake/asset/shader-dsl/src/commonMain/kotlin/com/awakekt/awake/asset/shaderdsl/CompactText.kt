/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.asset.shaderdsl

/**
 * [text] held as one run of characters.
 *
 * On wasm a `buildString` result is a JS string kept as the tree of every piece appended, about ten
 * times the size of its characters. Emitted WGSL lives as long as the pipeline built from it, so the
 * emitter hands back the flat copy. Every other target's strings are already flat.
 */
internal expect fun compactText(text: String): String
