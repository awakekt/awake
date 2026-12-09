/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.io

import kotlin.native.concurrent.ThreadLocal

@ThreadLocal
private var extractedJsonFloatArrays: List<FloatArray>? = null

@PublishedApi
internal actual fun getExtractedJsonFloatArrays(): List<FloatArray>? = extractedJsonFloatArrays

@PublishedApi
internal actual fun setExtractedJsonFloatArrays(arrays: List<FloatArray>?) {
    extractedJsonFloatArrays = arrays
}
