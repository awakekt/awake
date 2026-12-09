/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("MatchingDeclarationName", "TooManyFunctions")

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
    var cursor = skipJsonWhitespace(source, startIndex, endExclusive)
    if (cursor >= endExclusive || source[cursor] != '[') return null
    cursor = skipJsonWhitespace(source, cursor + 1, endExclusive)
    return when {
        cursor >= endExclusive -> null
        source[cursor] == ']' -> {
            val after = skipJsonWhitespace(source, cursor + 1, endExclusive)
            if (after == endExclusive) FloatArray(0) else null
        }
        else -> parseNonEmptyFloatArray(source, cursor, endExclusive)
    }
}

private fun parseNonEmptyFloatArray(
    source: CharSequence,
    firstTokenStart: Int,
    endExclusive: Int,
): FloatArray? {
    val slabs = FloatSlabBuilder()
    var cursor = firstTokenStart
    var valid = true
    var done = false
    while (valid && !done) {
        val tokenEnd = scanJsonNumberEnd(source, cursor, endExclusive)
        val value = if (tokenEnd >= 0) parseJsonFloatToken(source, cursor, tokenEnd) else Float.NaN
        if (!value.isFinite()) {
            valid = false
        } else {
            slabs.add(value)
            cursor = skipJsonWhitespace(source, tokenEnd, endExclusive)
            when {
                cursor >= endExclusive -> valid = false
                source[cursor] == ',' -> {
                    cursor = skipJsonWhitespace(source, cursor + 1, endExclusive)
                    if (cursor >= endExclusive) valid = false
                }
                source[cursor] == ']' -> {
                    if (skipJsonWhitespace(source, cursor + 1, endExclusive) == endExclusive) done = true else valid = false
                }
                else -> valid = false
            }
        }
    }
    return if (valid) slabs.toFloatArray() else null
}

/**
 * Scans [json] for JSON objects directly containing `"<requiredProperty>": "<requiredValue>"` and
 * `"<targetField>": [ ... ]`, decodes each matching numeric array directly into a [FloatArray]
 * without per-element `String` allocations, and rewrites each matched array in place to `[slot]`.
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
    val spans = scanMatchingArraySpans(json, requiredProperty, requiredValue, targetField)
    return if (spans == null || spans.isEmpty()) null else buildExtractedArrays(json, spans)
}

private fun buildExtractedArrays(json: String, spans: IntArray): ExtractedJsonFloatArrays? {
    val count = spans.size / 2
    val arrays = ArrayList<FloatArray>(count)
    var valid = true
    var i = 0
    while (valid && i < count) {
        val parsed = parseJsonFloatArray(json, spans[i * 2], spans[i * 2 + 1])
        if (parsed == null) {
            valid = false
        } else {
            arrays.add(parsed)
            i++
        }
    }
    return if (valid) ExtractedJsonFloatArrays(rewriteJsonWithSlotIndices(json, spans), arrays) else null
}

/**
 * Sentinel leading float written by [extractJsonFloatArrays] (`[-3.4028235e38, slot]`) so custom
 * serializers reading from [currentExtractedJsonFloatArrays] cannot collide with ordinary single-element
 * numeric arrays.
 */
const val EXTRACTED_FLOAT_ARRAY_SENTINEL: Float = -3.4028235e38f

private const val EXTRACTED_SENTINEL_JSON = "-3.4028235e38"

private fun rewriteJsonWithSlotIndices(json: String, spans: IntArray): String {
    val count = spans.size / 2
    var removedChars = 0
    for (i in 0 until count) removedChars += spans[i * 2 + 1] - spans[i * 2]
    val builder = StringBuilder((json.length - removedChars + count * 24).coerceAtLeast(16))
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

private fun scanMatchingArraySpans(
    json: String,
    requiredProperty: String,
    requiredValue: String,
    targetField: String,
): IntArray? {
    val state = ContainerStack()
    val spans = IntSpanList()
    val length = json.length
    var cursor = 0
    while (cursor in 0 until length) {
        cursor = if (json[cursor] == '"') {
            handleStringToken(json, cursor, requiredProperty, requiredValue, targetField, state)
        } else {
            stepJsonStructuralChar(json[cursor], cursor, state, spans)
        }
    }
    return if (cursor == length && state.isEmpty) spans.toSortedIntArray() else null
}

private fun stepJsonStructuralChar(ch: Char, cursor: Int, state: ContainerStack, spans: IntSpanList): Int = when (ch) {
    '{' -> {
        state.pushObject()
        cursor + 1
    }
    '[' -> {
        state.pushArray()
        cursor + 1
    }
    '}' -> if (state.popObject(spans)) cursor + 1 else -1
    ']' -> if (state.popArray()) cursor + 1 else -1
    ',' -> {
        state.onComma()
        cursor + 1
    }
    else -> cursor + 1
}

@Suppress("LongParameterList")
private fun handleStringToken(
    json: String,
    quoteStart: Int,
    requiredProperty: String,
    requiredValue: String,
    targetField: String,
    state: ContainerStack,
): Int {
    val quoteEnd = scanJsonStringEnd(json, quoteStart)
    if (quoteEnd < 0) return -1
    var nextCursor = quoteEnd + 1
    if (state.isExpectingKey) {
        state.markKeySeen()
        val colonPos = skipJsonWhitespace(json, quoteEnd + 1, json.length)
        if (colonPos < json.length && json[colonPos] == ':') {
            val valueStart = skipJsonWhitespace(json, colonPos + 1, json.length)
            nextCursor = when {
                matchesUnescapedString(json, quoteStart + 1, quoteEnd, requiredProperty) ->
                    matchRequiredPropertyValue(json, valueStart, requiredValue, state)
                matchesUnescapedString(json, quoteStart + 1, quoteEnd, targetField) ->
                    captureTargetArraySpan(json, valueStart, state)
                else -> valueStart
            }
        }
    }
    return nextCursor
}

private fun matchRequiredPropertyValue(
    json: String,
    valueStart: Int,
    requiredValue: String,
    state: ContainerStack,
): Int {
    var nextCursor = valueStart
    if (valueStart < json.length && json[valueStart] == '"') {
        val valEnd = scanJsonStringEnd(json, valueStart)
        if (valEnd < 0) {
            nextCursor = -1
        } else {
            if (matchesUnescapedString(json, valueStart + 1, valEnd, requiredValue)) {
                state.markObjectMatches()
            }
            nextCursor = valEnd + 1
        }
    }
    return nextCursor
}

private fun captureTargetArraySpan(json: String, valueStart: Int, state: ContainerStack): Int {
    var nextCursor = valueStart
    if (valueStart < json.length && json[valueStart] == '[') {
        val arrayEnd = scanBracketSpanEnd(json, valueStart)
        nextCursor = if (arrayEnd >= 0 && state.recordTargetSpan(valueStart, arrayEnd)) arrayEnd else -1
    }
    return nextCursor
}

private fun scanBracketSpanEnd(json: String, openBracket: Int): Int {
    val length = json.length
    var depth = 0
    var i = openBracket
    var result = -1
    var failed = false
    while (i < length && result < 0 && !failed) {
        when (json[i]) {
            '"' -> {
                val end = scanJsonStringEnd(json, i)
                if (end < 0) failed = true else i = end + 1
            }
            '[' -> {
                depth++
                i++
            }
            ']' -> {
                depth--
                i++
                if (depth == 0) result = i
            }
            else -> i++
        }
    }
    return result
}

private fun scanJsonStringEnd(source: CharSequence, openQuote: Int): Int {
    val length = source.length
    var i = openQuote + 1
    var found = -1
    while (i < length && found < 0) {
        val ch = source[i]
        if (ch == '\\') {
            i += 2
        } else if (ch == '"') {
            found = i
        } else {
            i++
        }
    }
    return found
}

private fun matchesUnescapedString(source: String, start: Int, end: Int, expected: String): Boolean =
    end - start == expected.length && source.regionMatches(start, expected, 0, expected.length)

private fun isJsonWhitespace(ch: Char): Boolean = when (ch) {
    ' ', '\t', '\n', '\r' -> true
    else -> false
}

private fun isExponentChar(ch: Char): Boolean = ch == 'e' || ch == 'E'

private fun skipJsonWhitespace(source: CharSequence, from: Int, endExclusive: Int): Int {
    var i = from
    while (i < endExclusive && isJsonWhitespace(source[i])) i++
    return i
}

private fun scanJsonNumberEnd(source: CharSequence, start: Int, endExclusive: Int): Int {
    var i = start
    if (i < endExclusive && source[i] == '-') i++
    i = if (i < endExclusive) scanIntegerPart(source, i, endExclusive) else -1
    if (i >= 0 && i < endExclusive && source[i] == '.') {
        i = scanDigits(source, i + 1, endExclusive)
    }
    if (i >= 0 && i < endExclusive && isExponentChar(source[i])) {
        i++
        if (i < endExclusive && (source[i] == '+' || source[i] == '-')) i++
        i = scanDigits(source, i, endExclusive)
    }
    return i
}

private fun scanIntegerPart(source: CharSequence, start: Int, endExclusive: Int): Int = when (source[start]) {
    '0' -> start + 1
    in '1'..'9' -> scanDigits(source, start, endExclusive)
    else -> -1
}

private fun scanDigits(source: CharSequence, start: Int, endExclusive: Int): Int {
    var i = start
    while (i < endExclusive && source[i] in '0'..'9') i++
    return if (i > start) i else -1
}

private fun parseJsonFloatToken(source: CharSequence, start: Int, end: Int): Float {
    var i = start
    val negative = source[i] == '-'
    if (negative) i++
    var mantissa = 0L
    var sigDigits = 0
    var leadingZero = true
    var fracDigits = 0
    var inFraction = false
    while (i < end) {
        val ch = source[i]
        if (ch == '.') {
            inFraction = true
            i++
        } else if (ch == 'e' || ch == 'E') {
            break
        } else {
            val digit = ch - '0'
            if (inFraction) fracDigits++
            if (digit != 0 || !leadingZero) {
                leadingZero = false
                sigDigits++
                if (sigDigits <= MAX_FAST_SIG_DIGITS) {
                    mantissa = mantissa * 10L + digit
                }
            }
            i++
        }
    }
    val exp = if (i < end) parseExponent(source, i + 1, end) else 0
    return assembleFloat(source, start, end, negative, mantissa, sigDigits, exp - fracDigits)
}

private fun parseExponent(source: CharSequence, start: Int, end: Int): Int {
    var i = start
    val neg = source[i] == '-'
    if (neg || source[i] == '+') i++
    var value = 0
    while (i < end) {
        if (value < MAX_ABS_EXPONENT_CLAMP) {
            value = value * 10 + (source[i] - '0')
        }
        i++
    }
    return if (neg) -value else value
}

@Suppress("LongParameterList")
private fun assembleFloat(
    source: CharSequence,
    start: Int,
    end: Int,
    negative: Boolean,
    mantissa: Long,
    sigDigits: Int,
    effectiveExp: Int,
): Float {
    if (sigDigits == 0) return if (negative) -0.0f else 0.0f
    val fast = tryFastExactFloat(negative, mantissa, sigDigits, effectiveExp)
    return if (!fast.isNaN()) fast else source.substring(start, end).toFloatOrNull() ?: Float.NaN
}

private fun tryFastExactFloat(negative: Boolean, mantissa: Long, sigDigits: Int, effectiveExp: Int): Float {
    if (sigDigits > MAX_FAST_SIG_DIGITS || effectiveExp !in -MAX_EXACT_POW10..MAX_EXACT_POW10) return Float.NaN
    val scaled = if (effectiveExp >= 0) {
        mantissa.toDouble() * POW10_DOUBLE[effectiveExp]
    } else {
        mantissa.toDouble() / POW10_DOUBLE[-effectiveExp]
    }
    val bits = scaled.toBits()
    val expBits = (bits ushr DOUBLE_MANTISSA_BITS) and DOUBLE_EXP_MASK
    val low = bits and DOUBLE_TO_FLOAT_LOW_MASK
    val inNormalRange = expBits in FLOAT_NORMAL_DOUBLE_EXP_MIN..FLOAT_NORMAL_DOUBLE_EXP_MAX
    val clearOfMidpoint = low < FLOAT_MIDPOINT_LOW_MIN || low > FLOAT_MIDPOINT_LOW_MAX
    return if (inNormalRange && clearOfMidpoint) {
        val result = scaled.toFloat()
        if (negative) -result else result
    } else {
        Float.NaN
    }
}

private class FloatSlabBuilder {
    private var current = FloatArray(SLAB_SIZE)
    private var inCurrent = 0
    private var fullSlabs: ArrayList<FloatArray>? = null

    fun add(value: Float) {
        if (inCurrent == SLAB_SIZE) {
            val list = fullSlabs ?: ArrayList<FloatArray>().also { fullSlabs = it }
            list.add(current)
            current = FloatArray(SLAB_SIZE)
            inCurrent = 0
        }
        current[inCurrent++] = value
    }

    fun toFloatArray(): FloatArray {
        val full = fullSlabs
        if (full == null) {
            return if (inCurrent == SLAB_SIZE) current else current.copyOf(inCurrent)
        }
        val total = full.size * SLAB_SIZE + inCurrent
        val out = FloatArray(total)
        var offset = 0
        for (i in full.indices) {
            full[i].copyInto(out, offset)
            offset += SLAB_SIZE
        }
        current.copyInto(out, offset, 0, inCurrent)
        return out
    }
}

private class IntSpanList {
    private var data = IntArray(8)
    private var size = 0

    fun add(start: Int, end: Int) {
        if (size + 2 > data.size) data = data.copyOf(data.size * 2)
        data[size++] = start
        data[size++] = end
    }

    fun toSortedIntArray(): IntArray {
        val count = size / 2
        for (i in 1 until count) {
            val keyStart = data[i * 2]
            val keyEnd = data[i * 2 + 1]
            var j = i - 1
            while (j >= 0 && data[j * 2] > keyStart) {
                data[(j + 1) * 2] = data[j * 2]
                data[(j + 1) * 2 + 1] = data[j * 2 + 1]
                j--
            }
            data[(j + 1) * 2] = keyStart
            data[(j + 1) * 2 + 1] = keyEnd
        }
        return if (size == data.size) data else data.copyOf(size)
    }
}

private class ContainerStack {
    private var isObject = BooleanArray(INITIAL_STACK_DEPTH)
    private var expectKey = BooleanArray(INITIAL_STACK_DEPTH)
    private var matches = BooleanArray(INITIAL_STACK_DEPTH)
    private var targetStart = IntArray(INITIAL_STACK_DEPTH)
    private var targetEnd = IntArray(INITIAL_STACK_DEPTH)
    private var depth = 0

    val isEmpty: Boolean get() = depth == 0
    val isExpectingKey: Boolean get() = depth > 0 && isObject[depth - 1] && expectKey[depth - 1]

    fun pushObject() {
        ensureCapacity()
        isObject[depth] = true
        expectKey[depth] = true
        matches[depth] = false
        targetStart[depth] = -1
        targetEnd[depth] = -1
        depth++
    }

    fun pushArray() {
        ensureCapacity()
        isObject[depth] = false
        expectKey[depth] = false
        matches[depth] = false
        targetStart[depth] = -1
        targetEnd[depth] = -1
        depth++
    }

    fun markKeySeen() {
        expectKey[depth - 1] = false
    }

    fun onComma() {
        if (depth > 0 && isObject[depth - 1]) expectKey[depth - 1] = true
    }

    fun markObjectMatches() {
        matches[depth - 1] = true
    }

    fun recordTargetSpan(start: Int, end: Int): Boolean {
        val top = depth - 1
        if (targetStart[top] >= 0) return false
        targetStart[top] = start
        targetEnd[top] = end
        return true
    }

    fun popObject(spans: IntSpanList): Boolean {
        if (depth <= 0 || !isObject[depth - 1]) return false
        depth--
        if (matches[depth] && targetStart[depth] >= 0) {
            spans.add(targetStart[depth], targetEnd[depth])
        }
        return true
    }

    fun popArray(): Boolean {
        if (depth <= 0 || isObject[depth - 1]) return false
        depth--
        return true
    }

    private fun ensureCapacity() {
        if (depth < isObject.size) return
        val next = isObject.size * 2
        isObject = isObject.copyOf(next)
        expectKey = expectKey.copyOf(next)
        matches = matches.copyOf(next)
        targetStart = targetStart.copyOf(next)
        targetEnd = targetEnd.copyOf(next)
    }
}

private const val SLAB_SIZE = 16_384
private const val INITIAL_STACK_DEPTH = 16
private const val MAX_FAST_SIG_DIGITS = 15
private const val MAX_EXACT_POW10 = 22
private const val MAX_ABS_EXPONENT_CLAMP = 10_000
private const val DOUBLE_MANTISSA_BITS = 52
private const val DOUBLE_EXP_MASK = 0x7FFL
private const val DOUBLE_TO_FLOAT_LOW_MASK = 0x1FFF_FFFFL
private const val FLOAT_NORMAL_DOUBLE_EXP_MIN = 897L
private const val FLOAT_NORMAL_DOUBLE_EXP_MAX = 1150L
private const val FLOAT_MIDPOINT_LOW_MIN = 0x0FFF_FFFFL
private const val FLOAT_MIDPOINT_LOW_MAX = 0x1000_0001L

private val POW10_DOUBLE = doubleArrayOf(
    1e0, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7, 1e8, 1e9, 1e10,
    1e11, 1e12, 1e13, 1e14, 1e15, 1e16, 1e17, 1e18, 1e19, 1e20, 1e21, 1e22,
)
