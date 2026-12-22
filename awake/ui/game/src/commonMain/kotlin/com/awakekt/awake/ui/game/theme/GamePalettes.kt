/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.ui.game.theme

import com.awakekt.awake.core.color.Color

/**
 * Built-in, vendor-neutral [GamePalette] presets with WCAG AA text contrast out of the box.
 *
 * Games can adopt [Dark] or [Light] directly, customize individual roles with [GamePalette.copy],
 * or supply their own palettes and skins through [GameTheme].
 */
object GamePalettes {
    /**
     * Default dark game UI palette: deep slate surfaces, crisp ivory foreground ink, and warm amber
     * accents designed to stay legible over busy 3D scenes without washing out gameplay.
     */
    val Dark: GamePalette = GamePalette(
        name = "game-dark",
        background = Color.fromHex(0x10131A),
        surface = Color.fromHex(0x171B24),
        muted = Color.fromHex(0x212734),
        track = Color.fromHex(0x0B0E14),
        foreground = Color.fromHex(0xF1F3F7),
        mutedForeground = Color.fromHex(0xA3ADBE),
        primary = Color.fromHex(0xE0A94B),
        primaryForeground = Color.fromHex(0x16120B),
        border = Color.fromHex(0x394256),
        hairline = Color.fromHex(0x2A3140),
        destructive = Color.fromHex(0xE55B5B),
        positive = Color.fromHex(0x4CC38A),
        warning = Color.fromHex(0xE8B34A),
        onWorld = Color.fromHex(0xFFFFFF),
        tag = Color.fromHex(0x2B3344),
        tagForeground = Color.fromHex(0xF1F3F7),
        accentFill = Color.fromHex(0xC98D32),
        meter = Color.fromHex(0xE0A94B),
        buttonTop = Color.fromHex(0x806232),
        buttonBottom = Color.fromHex(0x5E4724),
        buttonEdge = Color.fromHex(0xC8A15A),
        buttonForeground = Color.fromHex(0xFFFDF7),
        windowOpacity = 0.96f,
    )

    /**
     * Built-in light game UI palette: warm stone surfaces, high-contrast ink, and deep bronze
     * accents, paired with dark [GamePalette.trackInks] so HUD bars and strips over the 3D scene
     * remain legible.
     */
    val Light: GamePalette = GamePalette(
        name = "game-light",
        background = Color.fromHex(0xF2EFE9),
        surface = Color.fromHex(0xFAF8F4),
        muted = Color.fromHex(0xE8E3D9),
        track = Color.fromHex(0x1C2029),
        foreground = Color.fromHex(0x1A1D24),
        mutedForeground = Color.fromHex(0x525B6B),
        primary = Color.fromHex(0x8F5E14),
        primaryForeground = Color.fromHex(0xFFFFFF),
        border = Color.fromHex(0xB8B0A0),
        hairline = Color.fromHex(0xD5CFC3),
        destructive = Color.fromHex(0xB82E2E),
        positive = Color.fromHex(0x1E7B4F),
        warning = Color.fromHex(0x9C650C),
        onWorld = Color.fromHex(0xFFFFFF),
        tag = Color.fromHex(0xDDD6C8),
        tagForeground = Color.fromHex(0x1A1D24),
        accentFill = Color.fromHex(0x8F5E14),
        meter = Color.fromHex(0x8F5E14),
        buttonTop = Color.fromHex(0x7B5926),
        buttonBottom = Color.fromHex(0x5B411B),
        buttonEdge = Color.fromHex(0x9E7A3E),
        buttonForeground = Color.fromHex(0xFFFFFF),
        windowOpacity = 0.98f,
        trackInks = Dark,
    )
}
