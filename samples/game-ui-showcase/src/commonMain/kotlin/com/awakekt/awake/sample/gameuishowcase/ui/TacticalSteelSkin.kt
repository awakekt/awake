/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.sample.gameuishowcase.ui

import com.awakekt.awake.compose.foundation.sheet.SheetState
import com.awakekt.awake.compose.foundation.skin.Skin
import com.awakekt.awake.compose.foundation.skin.SkinBuilder
import com.awakekt.awake.compose.foundation.skin.SurfaceStyle
import com.awakekt.awake.compose.ui.graphics.drawscope.DrawScope
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.ui.game.theme.GamePalette
import com.awakekt.awake.ui.game.theme.GamePalettes
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.compose.foundation.skin.skin as buildSkin

/** Brushed gunmetal and segmented bar skin preset for the starter showcase. */
internal object TacticalSteelSkin {
    fun palette(): GamePalette = GamePalettes.Dark.copy(
        name = "tactical-steel",
        background = Color.fromHex(0x111417),
        surface = Color.fromHex(0x181C20),
        muted = Color.fromHex(0x22282E),
        foreground = Color.fromHex(0xE2E6E9),
        mutedForeground = Color.fromHex(0x8D97A1),
        border = Color.fromHex(0x4E5C69),
        hairline = Color.fromHex(0x2E363E),
        primary = Color.fromHex(0x8BB0C2),
        primaryForeground = Color.fromHex(0x101417),
        buttonTop = Color.fromHex(0x3C5261),
        buttonBottom = Color.fromHex(0x2B3B47),
        buttonEdge = Color.fromHex(0x7DA0B2),
        buttonForeground = Color.fromHex(0xEDF2F5),
        positive = Color.fromHex(0x6D9E7E),
        warning = Color.fromHex(0xC49A4E),
        destructive = Color.fromHex(0xB85252),
        tag = Color.fromHex(0x252D34),
        tagForeground = Color.fromHex(0xC6D2DB),
        track = Color.fromHex(0x0B0D10),
        meter = Color.fromHex(0x9E3E42),
    )

    fun skin(): Skin = buildSkin {
        addFrames()
        addBars()
        addControls()
        ink(GameSkinKeys.WindowFrame, Color.fromHex(0xD8E1E8))
        ink(GameSkinKeys.ButtonFace, Color.fromHex(0xEDF2F5))
    }

    private fun SkinBuilder.addFrames() {
        frame(
            GameSkinKeys.WindowFrame,
            SurfaceStyle(
                top = Color.fromHex(0x1A1F24),
                bottom = Color.fromHex(0x121519),
                edge = Color.fromHex(0x64788A),
                edgeWidth = 1.5f,
                highlight = Color.White.withAlpha(0.16f),
                radius = 2f,
            ),
        )
        frame(
            GameSkinKeys.DialogFrame,
            SurfaceStyle(
                top = Color.fromHex(0x1D2228),
                bottom = Color.fromHex(0x13171C),
                edge = Color.fromHex(0x7B92A6),
                edgeWidth = 1.5f,
                radius = 2f,
            ),
        )
        frame(
            GameSkinKeys.PanelFrame,
            SurfaceStyle(
                top = Color.fromHex(0x20262C),
                bottom = Color.fromHex(0x191E24),
                edge = Color.fromHex(0x3D4954),
                edgeWidth = 1f,
                radius = 2f,
            ),
        )
        frame(
            GameSkinKeys.TooltipFrame,
            SurfaceStyle(
                top = Color.fromHex(0x161A1F),
                bottom = Color.fromHex(0x101317),
                edge = Color.fromHex(0x64788A),
                edgeWidth = 1.2f,
                radius = 2f,
            ),
        )
        frame(
            GameSkinKeys.GaugeTrack,
            SurfaceStyle(
                top = Color.fromHex(0x0B0E11),
                edge = Color.fromHex(0x39444F),
                edgeWidth = 1f,
                radius = 1f,
            ),
        )
    }

    private fun SkinBuilder.addBars() {
        bar(GameSkinKeys.GaugeFill) { value, _ ->
            drawSegmentedBar(value, Color.fromHex(0x993E42))
        }
        bar(MpGaugeFill) { value, _ ->
            drawSegmentedBar(value, Color.fromHex(0x4F758F))
        }
    }

    private fun DrawScope.drawSegmentedBar(value: Float, fillColor: Color) {
        val fillW = (width * value).coerceAtLeast(0f)
        if (fillW > 0f) {
            drawRect(0f, 0f, fillW, height.toFloat(), fillColor)
            val seg = 16f
            var x = seg
            while (x < fillW) {
                drawRect(x, 0f, 1.5f, height.toFloat(), Color.fromHex(0x0B0E11).withAlpha(0.55f))
                x += seg
            }
        }
    }

    private fun SkinBuilder.addControls() {
        states(
            GameSkinKeys.ButtonFace,
            mapOf(
                SheetState.Normal to SurfaceStyle(
                    top = Color.fromHex(0x3B505E),
                    bottom = Color.fromHex(0x2A3A45),
                    edge = Color.fromHex(0x7D9EB0),
                    edgeWidth = 1.2f,
                    radius = 2f,
                ),
                SheetState.Hovered to SurfaceStyle(
                    top = Color.fromHex(0x486273),
                    bottom = Color.fromHex(0x344857),
                    edge = Color.fromHex(0x9CB9C9),
                    edgeWidth = 1.2f,
                    radius = 2f,
                ),
                SheetState.Pressed to SurfaceStyle(
                    top = Color.fromHex(0x263540),
                    bottom = Color.fromHex(0x324552),
                    edge = Color.fromHex(0x637E8F),
                    edgeWidth = 1.2f,
                    radius = 2f,
                ),
            ),
        )
        states(
            GameSkinKeys.SlotFrame,
            mapOf(
                SheetState.Normal to SurfaceStyle(
                    top = Color.fromHex(0x161A1F),
                    edge = Color.fromHex(0x3D4954),
                    edgeWidth = 1f,
                    radius = 2f,
                ),
                SheetState.Selected to SurfaceStyle(
                    top = Color.fromHex(0x232D36),
                    edge = Color.fromHex(0x9CB9C9),
                    edgeWidth = 1.8f,
                    radius = 2f,
                ),
            ),
        )
    }
}
