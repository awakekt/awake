/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.io

private val extractedJsonFloatArrays = ThreadLocal<List<FloatArray>?>()

@PublishedApi
internal actual fun getExtractedJsonFloatArrays(): List<FloatArray>? = extractedJsonFloatArrays.get()

@PublishedApi
internal actual fun setExtractedJsonFloatArrays(arrays: List<FloatArray>?) {
    if (arrays == null) extractedJsonFloatArrays.remove() else extractedJsonFloatArrays.set(arrays)
}
