/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.io

internal object JsonFloatTokenParser {
    private fun isExponentChar(ch: Char): Boolean = ch == 'e' || ch == 'E'

    fun skipWhitespace(source: CharSequence, from: Int, endExclusive: Int): Int {
        var i = from
        while (i < endExclusive && isWhitespace(source[i])) i++
        return i
    }

    fun scanNumberEnd(source: CharSequence, start: Int, endExclusive: Int): Int {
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

    fun parseToken(source: CharSequence, start: Int, end: Int): Float {
        var i = start
        val negative = source[i] == '-'
        if (negative) i++
        var mantissa = 0L
        var sigDigits = 0
        var fracDigits = 0
        var inFraction = false
        while (i < end && !isExponentChar(source[i])) {
            val ch = source[i]
            if (ch == '.') {
                inFraction = true
            } else {
                val digit = ch - '0'
                if (inFraction) fracDigits++
                if (digit != 0 || sigDigits > 0) {
                    sigDigits++
                    if (sigDigits <= MAX_FAST_SIG_DIGITS) mantissa = mantissa * 10L + digit
                }
            }
            i++
        }
        val effectiveExp = (if (i < end) parseExponent(source, i + 1, end) else 0) - fracDigits
        val fast = tryFastExactFloat(negative, mantissa, sigDigits, effectiveExp)
        return if (!fast.isNaN()) fast else source.substring(start, end).toFloatOrNull() ?: Float.NaN
    }

    private fun isWhitespace(ch: Char): Boolean = ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r'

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

    private fun parseExponent(source: CharSequence, start: Int, end: Int): Int {
        var i = start
        val neg = source[i] == '-'
        if (neg || source[i] == '+') i++
        var value = 0
        while (i < end) {
            if (value < MAX_ABS_EXPONENT_CLAMP) value = value * 10 + (source[i] - '0')
            i++
        }
        return if (neg) -value else value
    }

    private fun tryFastExactFloat(negative: Boolean, mantissa: Long, sigDigits: Int, effectiveExp: Int): Float = when {
        sigDigits == 0 -> if (negative) -0.0f else 0.0f
        sigDigits > MAX_FAST_SIG_DIGITS || effectiveExp !in -MAX_EXACT_POW10..MAX_EXACT_POW10 -> Float.NaN
        else -> scaleExactFloat(negative, mantissa, effectiveExp)
    }

    private fun scaleExactFloat(negative: Boolean, mantissa: Long, effectiveExp: Int): Float {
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
}

internal class FloatSlabAccumulator {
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
        val full = fullSlabs ?: return if (inCurrent == SLAB_SIZE) current else current.copyOf(inCurrent)
        val out = FloatArray(full.size * SLAB_SIZE + inCurrent)
        var offset = 0
        for (i in full.indices) {
            full[i].copyInto(out, offset)
            offset += SLAB_SIZE
        }
        current.copyInto(out, offset, 0, inCurrent)
        return out
    }

    private companion object {
        const val SLAB_SIZE = 16_384
    }
}
