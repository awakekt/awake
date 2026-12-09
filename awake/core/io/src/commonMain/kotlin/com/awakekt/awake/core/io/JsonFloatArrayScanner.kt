/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.io

/**
 * Returns the extracted `FloatArray` payloads scoped to the current thread via
 * [withExtractedJsonFloatArrays], or `null` when no extraction scope is active.
 */
fun currentExtractedJsonFloatArrays(): List<FloatArray>? = getExtractedJsonFloatArrays()

/**
 * Runs [block] with [arrays] bound as the current thread's extracted JSON float arrays, restoring
 * any previous scope when [block] completes or throws.
 */
inline fun <T> withExtractedJsonFloatArrays(arrays: List<FloatArray>, block: () -> T): T {
    val previous = getExtractedJsonFloatArrays()
    setExtractedJsonFloatArrays(arrays)
    return try {
        block()
    } finally {
        setExtractedJsonFloatArrays(previous)
    }
}

@PublishedApi
internal expect fun getExtractedJsonFloatArrays(): List<FloatArray>?

@PublishedApi
internal expect fun setExtractedJsonFloatArrays(arrays: List<FloatArray>?)

/**
 * Parses a JSON array of finite numbers (`[ 0.0, -1.5, 2.5e-3 ]`) from `source[startIndex until endExclusive)`
 * directly into a [FloatArray] using slab buffers and an allocation-free IEEE-754 float parser,
 * avoiding per-element `String` allocations (#2011).
 *
 * Returns `null` if the slice is not a valid JSON array of finite numbers, allowing callers to fall
 * back to standard JSON error reporting.
 */
fun parseJsonFloatArray(
    source: CharSequence,
    startIndex: Int = 0,
    endExclusive: Int = source.length,
): FloatArray? {
    var cursor = JsonFloatTokenParser.skipWhitespace(source, startIndex, endExclusive)
    if (cursor >= endExclusive || source[cursor] != '[') return null
    cursor = JsonFloatTokenParser.skipWhitespace(source, cursor + 1, endExclusive)
    return when {
        cursor >= endExclusive -> null
        source[cursor] == ']' ->
            if (JsonFloatTokenParser.skipWhitespace(source, cursor + 1, endExclusive) == endExclusive) {
                FloatArray(0)
            } else {
                null
            }
        else -> parseNonEmptyFloatArray(source, cursor, endExclusive)
    }
}

/**
 * Scans [json] for JSON objects directly containing `"<requiredProperty>": "<requiredValue>"` and
 * `"<targetField>": [ ... ]`, decodes each matching numeric array directly into a [FloatArray]
 * without per-element `String` allocations, and rewrites each matched array in place to
 * `[EXTRACTED_FLOAT_ARRAY_SENTINEL, slot]`.
 *
 * Returns `null` when no matching array exists or if any matched array is malformed (so callers can
 * pass the original [json] straight to `kotlinx.serialization` for normal error reporting).
 */
fun extractJsonFloatArrays(
    json: String,
    requiredProperty: String,
    requiredValue: String,
    targetField: String,
): ExtractedJsonFloatArrays? {
    if (!json.contains(requiredValue) || !json.contains(targetField)) return null
    val spans = JsonFloatSpanScanner(json, requiredProperty, requiredValue, targetField).scan()
    return if (spans == null || spans.isEmpty()) null else buildExtractedArrays(json, spans)
}

/**
 * Sentinel leading float written by [extractJsonFloatArrays] (`[-3.4028235e38, slot]`) so custom
 * serializers reading from [currentExtractedJsonFloatArrays] cannot collide with ordinary single-element
 * numeric arrays.
 */
const val EXTRACTED_FLOAT_ARRAY_SENTINEL: Float = -3.4028235e38f

private const val EXTRACTED_SENTINEL_JSON = "-3.4028235e38"
private const val PLACEHOLDER_BUDGET = 24

private fun parseNonEmptyFloatArray(
    source: CharSequence,
    firstTokenStart: Int,
    endExclusive: Int,
): FloatArray? {
    val slabs = FloatSlabAccumulator()
    var cursor = firstTokenStart
    var valid = true
    var done = false
    while (valid && !done) {
        val tokenEnd = JsonFloatTokenParser.scanNumberEnd(source, cursor, endExclusive)
        val value = if (tokenEnd >= 0) JsonFloatTokenParser.parseToken(source, cursor, tokenEnd) else Float.NaN
        if (!value.isFinite()) {
            valid = false
        } else {
            slabs.add(value)
            cursor = JsonFloatTokenParser.skipWhitespace(source, tokenEnd, endExclusive)
            when {
                cursor >= endExclusive -> valid = false
                source[cursor] == ',' -> {
                    cursor = JsonFloatTokenParser.skipWhitespace(source, cursor + 1, endExclusive)
                    if (cursor >= endExclusive) valid = false
                }
                source[cursor] == ']' ->
                    if (JsonFloatTokenParser.skipWhitespace(source, cursor + 1, endExclusive) == endExclusive) {
                        done = true
                    } else {
                        valid = false
                    }
                else -> valid = false
            }
        }
    }
    return if (valid) slabs.toFloatArray() else null
}

private fun buildExtractedArrays(json: String, spans: IntArray): ExtractedJsonFloatArrays? {
    val count = spans.size / 2
    val arrays = ArrayList<FloatArray>(count)
    var valid = true
    var i = 0
    while (valid && i < count) {
        val parsed = parseJsonFloatArray(json, spans[i * 2], spans[i * 2 + 1])
        if (parsed == null) valid = false else arrays.add(parsed)
        i++
    }
    return if (valid) ExtractedJsonFloatArrays(rewriteJsonWithSlotIndices(json, spans), arrays) else null
}

private fun rewriteJsonWithSlotIndices(json: String, spans: IntArray): String {
    val count = spans.size / 2
    var removedChars = 0
    for (i in 0 until count) removedChars += spans[i * 2 + 1] - spans[i * 2]
    val builder = StringBuilder((json.length - removedChars + count * PLACEHOLDER_BUDGET).coerceAtLeast(16))
    var lastCopied = 0
    for (i in 0 until count) {
        val start = spans[i * 2]
        val end = spans[i * 2 + 1]
        builder.append(json, lastCopied, start)
        builder.append('[').append(EXTRACTED_SENTINEL_JSON).append(',').append(i).append(']')
        lastCopied = end
    }
    builder.append(json, lastCopied, json.length)
    return builder.toString()
}
