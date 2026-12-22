/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.compose.game

import com.awakekt.awake.compose.foundation.layout.BoxScope
import com.awakekt.awake.compose.foundation.layout.BoxWithConstraints
import com.awakekt.awake.compose.foundation.layout.fillMaxSize
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.compositionLocalOf
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.provides
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Alignment
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.unit.Dp
import com.awakekt.awake.compose.ui.unit.dp

/**
 * Measured room available to a responsive screen or HUD container, expressed in layout [Dp]
 * units, along with its derived [WindowSizeClass] tiers.
 *
 * Provided to descendants by [WindowSizeBox] (or a scaled HUD root) via [LocalWindowSize].
 *
 * @property width Measured width in layout [Dp].
 * @property height Measured height in layout [Dp].
 */
data class WindowSize(
    val width: Dp,
    val height: Dp,
) {
    /** Width-only responsive tier (`< 600.dp` Compact, `< 840.dp` Medium, `>= 840.dp` Expanded). */
    val widthSizeClass: WindowSizeClass
        get() = when {
            width.value < COMPACT_WIDTH.value -> WindowSizeClass.Compact
            width.value >= EXPANDED_WIDTH.value -> WindowSizeClass.Expanded
            else -> WindowSizeClass.Medium
        }

    /** Height-only responsive tier (`< 480.dp` Compact, `< 900.dp` Medium, `>= 900.dp` Expanded). */
    val heightSizeClass: WindowSizeClass
        get() = when {
            height.value < COMPACT_HEIGHT.value -> WindowSizeClass.Compact
            height.value >= EXPANDED_HEIGHT_CLASS.value -> WindowSizeClass.Expanded
            else -> WindowSizeClass.Medium
        }

    /**
     * Combined responsive tier that classifies short landscape phones as [WindowSizeClass.Compact]:
     * [WindowSizeClass.Compact] when `width < 600.dp` or `height < 480.dp`,
     * [WindowSizeClass.Expanded] when `width >= 840.dp` and `height >= 600.dp`, and
     * [WindowSizeClass.Medium] otherwise.
     */
    val sizeClass: WindowSizeClass
        get() = when {
            width.value < COMPACT_WIDTH.value || height.value < COMPACT_HEIGHT.value -> WindowSizeClass.Compact
            width.value >= EXPANDED_WIDTH.value && height.value >= EXPANDED_COMBINED_HEIGHT.value ->
                WindowSizeClass.Expanded
            else -> WindowSizeClass.Medium
        }

    /** True when [sizeClass] is [WindowSizeClass.Compact]. */
    val isCompact: Boolean get() = sizeClass == WindowSizeClass.Compact

    /** True when [sizeClass] is [WindowSizeClass.Medium]. */
    val isMedium: Boolean get() = sizeClass == WindowSizeClass.Medium

    /** True when [sizeClass] is [WindowSizeClass.Expanded]. */
    val isExpanded: Boolean get() = sizeClass == WindowSizeClass.Expanded

    /** True when [width] exceeds [height]. */
    val isLandscape: Boolean get() = width.value > height.value

    /**
     * True when the room is landscape and wide enough (`width >= 600.dp`) to arrange a touch
     * screen into two side-by-side panes (such as a landscape phone or tablet).
     */
    val supportsTwoPane: Boolean get() = width.value > height.value && width.value >= COMPACT_WIDTH.value

    /** Breakpoint constants and pixel factories for [WindowSize]. */
    companion object {
        /** Width below which a window is classified as [WindowSizeClass.Compact]. */
        val COMPACT_WIDTH: Dp = 600.dp

        /** Height below which a window is classified as [WindowSizeClass.Compact]. */
        val COMPACT_HEIGHT: Dp = 480.dp

        /** Width at or above which a window reaches [WindowSizeClass.Expanded]. */
        val EXPANDED_WIDTH: Dp = 840.dp

        /** Height at or above which a wide window reaches combined [WindowSizeClass.Expanded]. */
        val EXPANDED_COMBINED_HEIGHT: Dp = 600.dp

        /** Height at or above which [heightSizeClass] reaches [WindowSizeClass.Expanded]. */
        val EXPANDED_HEIGHT_CLASS: Dp = 900.dp

        /**
         * Default [WindowSize] read when no [WindowSizeBox] or root provider is installed,
         * representing a desktop-sized room so unmeasured windows keep their full layout.
         */
        val Unmeasured: WindowSize = WindowSize(1280.dp, 720.dp)

        /**
         * Creates a [WindowSize] from device pixel dimensions and a layout [density] scale
         * (clamped above zero).
         */
        fun fromPixels(widthPx: Float, heightPx: Float, density: Float): WindowSize {
            val safeDensity = density.coerceAtLeast(MIN_DENSITY)
            return WindowSize((widthPx / safeDensity).dp, (heightPx / safeDensity).dp)
        }

        /**
         * Creates a [WindowSize] from integer device pixel dimensions and a layout [density]
         * scale (clamped above zero).
         */
        fun fromPixels(widthPx: Int, heightPx: Int, density: Float): WindowSize =
            fromPixels(widthPx.toFloat(), heightPx.toFloat(), density)
    }
}

/**
 * The measured [WindowSize] provided by the nearest [WindowSizeBox] or HUD root;
 * [WindowSize.Unmeasured] outside one.
 */
val LocalWindowSize = compositionLocalOf { WindowSize.Unmeasured }

/**
 * Measures the available room inside [modifier] and provides it to [content] via [LocalWindowSize].
 *
 * An unbounded axis (such as a child inside a scrolling column or wrapping container) inherits
 * that axis from the outer [LocalWindowSize] rather than reporting an unbounded dimension.
 */
context(_: Composer)
fun WindowSizeBox(
    modifier: Modifier = Modifier.fillMaxSize(),
    contentAlignment: Alignment = Alignment.TopStart,
    content: context(Composer) BoxScope.() -> Unit,
) {
    val outer = LocalWindowSize.current
    BoxWithConstraints(modifier = modifier, contentAlignment = contentAlignment) {
        val width = boundedDp(maxWidth, outer.width)
        val height = boundedDp(maxHeight, outer.height)
        val size = remember(width, height) { WindowSize(width, height) }
        CompositionLocalProvider(LocalWindowSize provides size) {
            content()
        }
    }
}

private fun boundedDp(value: Dp, fallback: Dp): Dp =
    if (value.value.isFinite() && value.value < UNBOUNDED_DP) value else fallback

private const val MIN_DENSITY = 0.01f
private const val UNBOUNDED_DP = 100_000f
