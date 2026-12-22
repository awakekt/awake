/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.sample.gameuishowcase.ui

import com.awakekt.awake.compose.foundation.sheet.SheetState
import com.awakekt.awake.compose.foundation.skin.BarKey
import com.awakekt.awake.compose.foundation.skin.Skin
import com.awakekt.awake.compose.foundation.skin.SkinBuilder
import com.awakekt.awake.compose.foundation.skin.SurfaceStyle
import com.awakekt.awake.compose.foundation.skin.skin
import com.awakekt.awake.compose.ui.graphics.drawscope.DrawScope
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.ui.game.theme.GamePalette
import com.awakekt.awake.ui.game.theme.GamePalettes
import com.awakekt.awake.ui.game.theme.GameSkinKeys

/** Secondary bar skin key used by the showcase's MP gauge so HP and MP stay distinct when skinned. */
internal val MpGaugeFill: BarKey = BarKey("showcase.mp.fill")

/** Preset themes and skins demonstrating live reskinning of the exact same `:awake:ui:game` tree. */
internal enum class ShowcaseSkinPreset(
    val label: String,
    val backdropTop: Color,
    val backdropBottom: Color,
    val palette: GamePalette,
    val skin: Skin?,
) {
    DefaultDark(
        label = "Default Dark",
        backdropTop = Color.fromHex(0x181716),
        backdropBottom = Color.fromHex(0x0E0E0D),
        palette = GamePalettes.Dark,
        skin = null,
    ),
    DefaultLight(
        label = "Default Light",
        backdropTop = Color.fromHex(0xDDD8CE),
        backdropBottom = Color.fromHex(0xC6BFB1),
        palette = GamePalettes.Light,
        skin = null,
    ),
    FantasyGold(
        label = "Bronze & Stone",
        backdropTop = Color.fromHex(0x211B16),
        backdropBottom = Color.fromHex(0x120F0C),
        palette = fantasyPalette(),
        skin = fantasyGoldSkin(),
    ),
    SciFiNeon(
        label = "Tactical Steel",
        backdropTop = Color.fromHex(0x14181C),
        backdropBottom = Color.fromHex(0x0B0E11),
        palette = TacticalSteelSkin.palette(),
        skin = TacticalSteelSkin.skin(),
    ),
    RetroNineSlice(
        label = "Retro 9-Slice",
        backdropTop = Color.fromHex(0x1A1E2B),
        backdropBottom = Color.fromHex(0x0F121B),
        palette = RetroNineSliceSkin.palette(),
        skin = RetroNineSliceSkin.skin(),
    ),
}

private fun fantasyPalette(): GamePalette = GamePalettes.Dark.copy(
    name = "bronze-stone",
    background = Color.fromHex(0x1A1613),
    surface = Color.fromHex(0x231E19),
    muted = Color.fromHex(0x2E2720),
    foreground = Color.fromHex(0xEBE3D5),
    mutedForeground = Color.fromHex(0xA69B8A),
    border = Color.fromHex(0x8C734B),
    hairline = Color.fromHex(0x473B2C),
    primary = Color.fromHex(0xC9A769),
    primaryForeground = Color.fromHex(0x1A150E),
    buttonTop = Color.fromHex(0x7D5E32),
    buttonBottom = Color.fromHex(0x574020),
    buttonEdge = Color.fromHex(0xBFA068),
    buttonForeground = Color.fromHex(0xF5EFE3),
    positive = Color.fromHex(0x699E7A),
    warning = Color.fromHex(0xC4964B),
    destructive = Color.fromHex(0xB84D4D),
    tag = Color.fromHex(0x362E25),
    tagForeground = Color.fromHex(0xE3D7C3),
    track = Color.fromHex(0x120F0C),
    meter = Color.fromHex(0x9C3538),
)

private fun fantasyGoldSkin(): Skin = skin {
    addBronzeFrames()
    addBronzeBars()
    addBronzeControls()
    ink(GameSkinKeys.WindowFrame, Color.fromHex(0xF6D993))
    ink(GameSkinKeys.ButtonFace, Color.fromHex(0xFFF6E3))
}

private fun SkinBuilder.addBronzeFrames() {
    frame(
        GameSkinKeys.WindowFrame,
        SurfaceStyle(
            top = Color.fromHex(0x2F2218),
            bottom = Color.fromHex(0x1E150F),
            edge = Color.fromHex(0xD4A44D),
            edgeWidth = 2f,
            radius = 6f,
        ),
    )
    frame(
        GameSkinKeys.DialogFrame,
        SurfaceStyle(
            top = Color.fromHex(0x332419),
            bottom = Color.fromHex(0x1F160F),
            edge = Color.fromHex(0xE5BA64),
            edgeWidth = 2f,
            radius = 8f,
        ),
    )
    frame(
        GameSkinKeys.PanelFrame,
        SurfaceStyle(
            top = Color.fromHex(0x39291D),
            bottom = Color.fromHex(0x2A1E15),
            edge = Color.fromHex(0x8E6932),
            edgeWidth = 1f,
            radius = 5f,
        ),
    )
    frame(
        GameSkinKeys.TooltipFrame,
        SurfaceStyle(
            top = Color.fromHex(0x241911),
            bottom = Color.fromHex(0x18100A),
            edge = Color.fromHex(0xD4A44D),
            edgeWidth = 1.5f,
            radius = 5f,
        ),
    )
    frame(
        GameSkinKeys.GaugeTrack,
        SurfaceStyle(
            top = Color.fromHex(0x140D08),
            bottom = Color.fromHex(0x1C130C),
            edge = Color.fromHex(0x8A6732),
            edgeWidth = 1f,
            radius = 4f,
        ),
    )
}

private fun SkinBuilder.addBronzeBars() {
    bar(GameSkinKeys.GaugeFill) { value, _ ->
        drawGlossedBar(value, Color.fromHex(0x9A3337))
    }
    bar(MpGaugeFill) { value, _ ->
        drawGlossedBar(value, Color.fromHex(0x395E82))
    }
}

private fun DrawScope.drawGlossedBar(value: Float, fillColor: Color) {
    val fillW = (width * value).coerceAtLeast(0f)
    if (fillW > 0f) {
        drawRoundedRect(0f, 0f, fillW, height.toFloat(), fillColor, 2f)
        drawRoundedRect(0f, 0f, fillW, height * 0.36f, Color.White.withAlpha(0.16f), 2f)
    }
}

private fun SkinBuilder.addBronzeControls() {
    states(
        GameSkinKeys.ButtonFace,
        mapOf(
            SheetState.Normal to SurfaceStyle(
                top = Color.fromHex(0x9E6E2E),
                bottom = Color.fromHex(0x6A4417),
                edge = Color.fromHex(0xE7C06D),
                edgeWidth = 1.5f,
                radius = 5f,
            ),
            SheetState.Hovered to SurfaceStyle(
                top = Color.fromHex(0xB8823A),
                bottom = Color.fromHex(0x7E531E),
                edge = Color.fromHex(0xF5D78E),
                edgeWidth = 1.5f,
                radius = 5f,
            ),
            SheetState.Pressed to SurfaceStyle(
                top = Color.fromHex(0x6A4417),
                bottom = Color.fromHex(0x865922),
                edge = Color.fromHex(0xC89D4C),
                edgeWidth = 1.5f,
                radius = 5f,
            ),
        ),
    )
    states(
        GameSkinKeys.SlotFrame,
        mapOf(
            SheetState.Normal to SurfaceStyle(
                top = Color.fromHex(0x281D14),
                bottom = Color.fromHex(0x1B130D),
                edge = Color.fromHex(0x8D6B35),
                edgeWidth = 1.5f,
                radius = 4f,
            ),
            SheetState.Selected to SurfaceStyle(
                top = Color.fromHex(0x4A3622),
                bottom = Color.fromHex(0x312316),
                edge = Color.fromHex(0xF2C96B),
                edgeWidth = 2f,
                radius = 4f,
            ),
        ),
    )
}
