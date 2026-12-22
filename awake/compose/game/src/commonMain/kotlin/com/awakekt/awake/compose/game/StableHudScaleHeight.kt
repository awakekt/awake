/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.game

import com.awakekt.awake.compose.ui.platform.EdgeInsets
import com.awakekt.awake.compose.ui.platform.WindowInsets

/**
 * Tracks a stable viewport height for touch-screen HUD scaling: the tallest height observed at the
 * current viewport width.
 *
 * On mobile devices and mobile browsers, a viewport only shrinks vertically at the same width when
 * transient chrome takes the bottom or top edge — such as an on-screen keyboard resizing the
 * document (`interactive-widget=resizes-content`) or a browser address bar reappearing. Resolving
 * HUD scale against the shrunken height would rescale every HUD element and open window while the
 * user types and jump them back when the keyboard closes. Any width change (rotation, foldable
 * transition, or split-screen resize) resets the tracked height.
 */
class StableHudScaleHeight {
    private var trackedWidth: Float = 0f
    private var tallestHeight: Float = 0f

    /**
     * Returns the viewport height to resolve HUD scale against for a [widthPx] by [heightPx]
     * surface. On non-touch devices ([isTouch] is `false`), returns [heightPx] directly.
     */
    fun resolve(widthPx: Float, heightPx: Float, isTouch: Boolean): Float {
        if (!isTouch) return heightPx
        if (widthPx != trackedWidth) {
            trackedWidth = widthPx
            tallestHeight = heightPx
        } else if (heightPx > tallestHeight) {
            tallestHeight = heightPx
        }
        return tallestHeight
    }

    /** Clears the remembered viewport width and tallest height. */
    fun reset() {
        trackedWidth = 0f
        tallestHeight = 0f
    }
}

/**
 * Scales both [WindowInsets.systemBars] and [WindowInsets.ime] by [factor], returning this
 * instance unchanged when [factor] is `1f` or both edge insets are empty.
 *
 * Use `insets.scaledBy(hostDensity / hudScale)` when a HUD root overrides `LocalDensity` with a
 * custom pixel-per-unit scale so `systemBarsPadding`, `safeDrawingPadding`, and `imePadding`
 * continue covering the exact physical pixel extents reported by the host.
 */
fun WindowInsets.scaledBy(factor: Float): WindowInsets {
    if (factor == 1f || (systemBars.isEmpty && ime.isEmpty)) return this
    return WindowInsets(
        systemBars = systemBars.scaleBy(factor),
        ime = ime.scaleBy(factor),
    )
}

private fun EdgeInsets.scaleBy(factor: Float): EdgeInsets =
    if (isEmpty) this else EdgeInsets(left * factor, top * factor, right * factor, bottom * factor)
