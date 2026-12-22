/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.ui.game.theme

import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.color.ColorContrast

/**
 * Semantic, genre-agnostic color palette for game UIs.
 *
 * Game screens read these semantic roles (or game-defined extensions backed by [token] and [scale])
 * rather than embedding raw color literals, allowing an entire game UI to switch themes cleanly
 * while keeping text contrast legible across panels, dark HUD tracks, and live 3D scenes.
 *
 * @property name Unique theme identifier (for example `"game-dark"` or `"game-light"`).
 * @property background Full-screen base backdrop surface.
 * @property surface Panel surface used by windows, cards, dialogs, and popovers.
 * @property muted Recessed well inside a panel (empty slots, input fields, secondary wells).
 * @property track Darkest fill used by gauge tracks, HUD strips, and sunken bars.
 * @property foreground Primary text and icon ink on [surface] and [background].
 * @property mutedForeground Secondary label ink, captions, and subtle chrome.
 * @property primary Primary accent color (active tabs, headings, focus rings, highlights).
 * @property primaryForeground Ink drawn over [primary] and [accentFill].
 * @property border Strong interactive border (buttons, inputs, active slots, window rims).
 * @property destructive Error, warning-critical, or irreversible action color.
 * @property positive Success, active buff, gain, or ready-state color.
 * @property warning Caution, cooldown-low, or attention-needed color.
 * @property onWorld High-contrast ink floating directly over an unpanelled 3D world, paired with [shade].
 * @property tag Compact corner badge background fill, paired with [tagForeground].
 * @property tagForeground Ink drawn over [tag].
 * @property hairline Quiet divider and subtle panel-rim line; defaults to [border].
 * @property shade Drop-shadow, outline, and text-rim color; kept dark even on light themes.
 * @property accentFill Accent color used as a filled surface (checked switches, active pills).
 * @property meter Default progress/resource fill drawn over [track].
 * @property buttonTop Filled primary button vertical gradient start color.
 * @property buttonBottom Filled primary button vertical gradient end color.
 * @property buttonEdge Filled primary button border color.
 * @property buttonForeground Ink drawn on filled primary buttons.
 * @property windowOpacity Default alpha applied to floating windows over a live scene (`1f` for opaque).
 * @property trackInks Optional palette whose inks remain legible on [track] and unpanelled backdrops.
 * @property tokens Open map of game-defined named color tokens (for example currency or status hues).
 * @property scales Open map of game-defined ordered color ramps (for example rarity or tier tiers).
 */
@Suppress("LongParameterList")
data class GamePalette(
    val name: String,
    val background: Color,
    val surface: Color,
    val muted: Color,
    val track: Color,
    val foreground: Color,
    val mutedForeground: Color,
    val primary: Color,
    val primaryForeground: Color,
    val border: Color,
    val destructive: Color,
    val positive: Color,
    val warning: Color,
    val onWorld: Color,
    val tag: Color,
    val tagForeground: Color,
    val hairline: Color = border,
    val shade: Color = DEFAULT_SHADE,
    val accentFill: Color = primary,
    val meter: Color = primary,
    val buttonTop: Color = primary,
    val buttonBottom: Color = primary,
    val buttonEdge: Color = border,
    val buttonForeground: Color = primaryForeground,
    val windowOpacity: Float = 1f,
    val trackInks: GamePalette? = null,
    val tokens: Map<String, Color> = emptyMap(),
    val scales: Map<String, List<Color>> = emptyMap(),
) {
    /** Whether the palette's [background] is light (dark ink achieves higher WCAG contrast). */
    val isLight: Boolean get() = ColorContrast.isLight(background)

    /** Returns the palette whose inks read clearly over [track] or an unpanelled 3D backdrop. */
    fun onTrack(): GamePalette = trackInks ?: this

    /** Looks up a game-defined color in [tokens], or `null` when absent. */
    fun token(key: String): Color? = tokens[key]

    /** Looks up a game-defined color in [tokens], returning [fallback] when absent. */
    fun token(key: String, fallback: Color): Color = tokens[key] ?: fallback

    /** Looks up a game-defined ordered color ramp in [scales], or `null` when absent. */
    fun scale(key: String): List<Color>? = scales[key]

    /** Looks up a game-defined ordered color ramp in [scales], returning [fallback] when absent. */
    fun scale(key: String, fallback: List<Color>): List<Color> = scales[key] ?: fallback

    /**
     * Returns the entry at [index] (clamped to bounds) from ramp [key], or from [fallback] when
     * the scale is absent or empty.
     */
    fun scaleAt(key: String, index: Int, fallback: List<Color>): Color {
        val list = scales[key]?.takeIf { it.isNotEmpty() } ?: fallback
        require(list.isNotEmpty()) { "Scale '$key' and fallback are both empty." }
        return list[index.coerceIn(0, list.lastIndex)]
    }

    /** Shared palette constants. */
    companion object {
        /** Default dark shadow/rim color used across both dark and light game themes. */
        val DEFAULT_SHADE: Color = Color(0f, 0f, 0f, 1f)
    }
}
