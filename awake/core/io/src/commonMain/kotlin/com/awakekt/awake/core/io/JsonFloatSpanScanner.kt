/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.io

internal class JsonFloatSpanScanner(
    private val json: String,
    private val requiredProperty: String,
    private val requiredValue: String,
    private val targetField: String,
) {
    private var isObject = BooleanArray(INITIAL_STACK_DEPTH)
    private var expectKey = BooleanArray(INITIAL_STACK_DEPTH)
    private var matches = BooleanArray(INITIAL_STACK_DEPTH)
    private var targetStart = IntArray(INITIAL_STACK_DEPTH)
    private var targetEnd = IntArray(INITIAL_STACK_DEPTH)
    private var depth = 0

    private var spanData = IntArray(INITIAL_SPAN_CAPACITY)
    private var spanSize = 0

    fun scan(): IntArray? {
        var cursor = 0
        while (cursor in 0 until json.length) {
            cursor = if (json[cursor] == '"') handleString(cursor) else stepChar(json[cursor], cursor)
        }
        return if (cursor == json.length && depth == 0) sortedSpans() else null
    }

    private fun stepChar(ch: Char, cursor: Int): Int = when (ch) {
        '{' -> {
            push(objectContainer = true)
            cursor + 1
        }
        '[' -> {
            push(objectContainer = false)
            cursor + 1
        }
        '}' -> if (popObject()) cursor + 1 else -1
        ']' -> if (depth > 0 && !isObject[depth - 1]) {
            depth--
            cursor + 1
        } else {
            -1
        }
        ',' -> {
            if (depth > 0 && isObject[depth - 1]) expectKey[depth - 1] = true
            cursor + 1
        }
        else -> cursor + 1
    }

    private fun handleString(quoteStart: Int): Int {
        val quoteEnd = scanStringEnd(quoteStart)
        if (quoteEnd < 0) return -1
        var next = quoteEnd + 1
        if (depth > 0 && isObject[depth - 1] && expectKey[depth - 1]) {
            expectKey[depth - 1] = false
            val colon = JsonFloatTokenParser.skipWhitespace(json, next, json.length)
            if (colon < json.length && json[colon] == ':') {
                val valueStart = JsonFloatTokenParser.skipWhitespace(json, colon + 1, json.length)
                next = when {
                    matchesKey(quoteStart + 1, quoteEnd, requiredProperty) -> matchRequiredValue(valueStart)
                    matchesKey(quoteStart + 1, quoteEnd, targetField) -> captureArraySpan(valueStart)
                    else -> valueStart
                }
            }
        }
        return next
    }

    private fun matchRequiredValue(valueStart: Int): Int {
        var next = valueStart
        if (valueStart < json.length && json[valueStart] == '"') {
            val valEnd = scanStringEnd(valueStart)
            if (valEnd < 0) {
                next = -1
            } else {
                if (matchesKey(valueStart + 1, valEnd, requiredValue)) matches[depth - 1] = true
                next = valEnd + 1
            }
        }
        return next
    }

    private fun captureArraySpan(valueStart: Int): Int {
        if (valueStart >= json.length || json[valueStart] != '[') return valueStart
        val end = scanBracketSpanEnd(valueStart)
        val top = depth - 1
        return if (end >= 0 && targetStart[top] < 0) {
            targetStart[top] = valueStart
            targetEnd[top] = end
            end
        } else {
            -1
        }
    }

    private fun scanBracketSpanEnd(openBracket: Int): Int {
        var bracketDepth = 0
        var i = openBracket
        var result = -1
        var failed = false
        while (i < json.length && result < 0 && !failed) {
            when (json[i]) {
                '"' -> {
                    val end = scanStringEnd(i)
                    if (end < 0) failed = true else i = end + 1
                }
                '[' -> {
                    bracketDepth++
                    i++
                }
                ']' -> {
                    bracketDepth--
                    i++
                    if (bracketDepth == 0) result = i
                }
                else -> i++
            }
        }
        return result
    }

    private fun scanStringEnd(openQuote: Int): Int {
        var i = openQuote + 1
        var found = -1
        while (i < json.length && found < 0) {
            when (json[i]) {
                '\\' -> i += 2
                '"' -> found = i
                else -> i++
            }
        }
        return found
    }

    private fun matchesKey(start: Int, end: Int, expected: String): Boolean =
        end - start == expected.length && json.regionMatches(start, expected, 0, expected.length)

    private fun push(objectContainer: Boolean) {
        if (depth == isObject.size) {
            val next = isObject.size * 2
            isObject = isObject.copyOf(next)
            expectKey = expectKey.copyOf(next)
            matches = matches.copyOf(next)
            targetStart = targetStart.copyOf(next)
            targetEnd = targetEnd.copyOf(next)
        }
        isObject[depth] = objectContainer
        expectKey[depth] = objectContainer
        matches[depth] = false
        targetStart[depth] = -1
        targetEnd[depth] = -1
        depth++
    }

    private fun popObject(): Boolean {
        if (depth <= 0 || !isObject[depth - 1]) return false
        depth--
        if (matches[depth] && targetStart[depth] >= 0) {
            if (spanSize + 2 > spanData.size) spanData = spanData.copyOf(spanData.size * 2)
            spanData[spanSize++] = targetStart[depth]
            spanData[spanSize++] = targetEnd[depth]
        }
        return true
    }

    private fun sortedSpans(): IntArray {
        val count = spanSize / 2
        for (i in 1 until count) {
            val s = spanData[i * 2]
            val e = spanData[i * 2 + 1]
            var j = i - 1
            while (j >= 0 && spanData[j * 2] > s) {
                spanData[(j + 1) * 2] = spanData[j * 2]
                spanData[(j + 1) * 2 + 1] = spanData[j * 2 + 1]
                j--
            }
            spanData[(j + 1) * 2] = s
            spanData[(j + 1) * 2 + 1] = e
        }
        return if (spanSize == spanData.size) spanData else spanData.copyOf(spanSize)
    }

    private companion object {
        const val INITIAL_STACK_DEPTH = 16
        const val INITIAL_SPAN_CAPACITY = 8
    }
}
