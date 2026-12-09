/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.io

/**
 * Result of extracting numeric JSON arrays from a JSON document for zero-string-allocation
 * decoding (#2011).
 *
 * @property rewrittenJson JSON document with each extracted array replaced by a two-element
 * sentinel and slot index (`[EXTRACTED_FLOAT_ARRAY_SENTINEL, slot]`) corresponding to [arrays].
 * @property arrays Decoded `FloatArray` payloads in slot order.
 */
class ExtractedJsonFloatArrays(
    val rewrittenJson: String,
    val arrays: List<FloatArray>,
)
