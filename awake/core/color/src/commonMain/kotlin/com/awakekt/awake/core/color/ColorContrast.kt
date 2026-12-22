/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.color

import kotlin.math.pow

/**
 * WCAG 2.x relative luminance and contrast helpers for verifying foreground/background legibility
 * and detecting light vs. dark surfaces without hardcoding theme names.
 */
object ColorContrast {
    /** Minimum WCAG 2.x AA contrast ratio for standard body text (`4.5:1`). */
    const val AA_NORMAL: Float = 4.5f

    /** Minimum WCAG 2.x AA contrast ratio for large text and UI components (`3.0:1`). */
    const val AA_LARGE: Float = 3.0f

    /** Minimum WCAG 2.x AAA contrast ratio for standard body text (`7.0:1`). */
    const val AAA_NORMAL: Float = 7.0f

    /** Minimum WCAG 2.x AAA contrast ratio for large text (`4.5:1`). */
    const val AAA_LARGE: Float = 4.5f

    /**
     * Computes the WCAG 2.x relative luminance of [color] in `[0, 1]` (`0` for black, `1` for
     * white), ignoring alpha.
     */
    fun relativeLuminance(color: Color): Float =
        LUMA_RED * linearize(color.r) +
            LUMA_GREEN * linearize(color.g) +
            LUMA_BLUE * linearize(color.b)

    /**
     * Computes the WCAG 2.x contrast ratio between [first] and [second] in `[1, 21]` (order
     * independent).
     */
    fun ratio(first: Color, second: Color): Float {
        val a = relativeLuminance(first)
        val b = relativeLuminance(second)
        val lighter = maxOf(a, b)
        val darker = minOf(a, b)
        return (lighter + LUMA_OFFSET) / (darker + LUMA_OFFSET)
    }

    /**
     * Returns `true` when [color] is perceptually light (black ink yields higher contrast on it
     * than white ink).
     */
    fun isLight(color: Color): Boolean = ratio(color, Color.Black) > ratio(color, Color.White)

    private fun linearize(channel: Float): Float {
        val c = channel.coerceIn(0f, 1f)
        return if (c <= SRGB_LINEAR_THRESHOLD) {
            c / SRGB_LINEAR_SCALE
        } else {
            ((c + SRGB_OFFSET) / SRGB_DIVISOR).toDouble().pow(SRGB_EXPONENT).toFloat()
        }
    }

    private const val LUMA_RED = 0.2126f
    private const val LUMA_GREEN = 0.7152f
    private const val LUMA_BLUE = 0.0722f
    private const val LUMA_OFFSET = 0.05f
    private const val SRGB_LINEAR_THRESHOLD = 0.03928f
    private const val SRGB_LINEAR_SCALE = 12.92f
    private const val SRGB_OFFSET = 0.055f
    private const val SRGB_DIVISOR = 1.055f
    private const val SRGB_EXPONENT = 2.4
}

/** WCAG 2.x relative luminance of this color in `[0, 1]`. */
fun Color.relativeLuminance(): Float = ColorContrast.relativeLuminance(this)

/** WCAG 2.x contrast ratio against [other] in `[1, 21]`. */
fun Color.contrastRatio(other: Color): Float = ColorContrast.ratio(this, other)

/** Whether this color is perceptually light (higher contrast against black than white). */
val Color.isLight: Boolean get() = ColorContrast.isLight(this)

/** Whether this foreground color meets WCAG AA contrast over [background]. */
fun Color.meetsContrastAA(background: Color, largeText: Boolean = false): Boolean =
    contrastRatio(background) >= if (largeText) ColorContrast.AA_LARGE else ColorContrast.AA_NORMAL

/** Whether this foreground color meets WCAG AAA contrast over [background]. */
fun Color.meetsContrastAAA(background: Color, largeText: Boolean = false): Boolean =
    contrastRatio(background) >= if (largeText) ColorContrast.AAA_LARGE else ColorContrast.AAA_NORMAL
