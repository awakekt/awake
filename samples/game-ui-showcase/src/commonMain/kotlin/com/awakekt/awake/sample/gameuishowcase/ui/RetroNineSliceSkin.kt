/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.sample.gameuishowcase.ui

import com.awakekt.awake.compose.foundation.sheet.SheetState
import com.awakekt.awake.compose.foundation.sheet.SliceInsets
import com.awakekt.awake.compose.foundation.skin.SheetRect
import com.awakekt.awake.compose.foundation.skin.Skin
import com.awakekt.awake.compose.ui.graphics.ImageBitmap
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.ui.game.theme.GamePalette
import com.awakekt.awake.ui.game.theme.GamePalettes
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.compose.foundation.skin.skin as buildSkin

/**
 * Pixel-art bitmap nine-slice skin preset demonstrating `ImageBitmap` + `SliceInsets` layered
 * with procedural `Skin.ink` and custom bar painting via `Skin + Skin`.
 */
internal object RetroNineSliceSkin {
    private const val ATLAS_WIDTH = 96
    private const val ATLAS_HEIGHT = 72
    private const val TILE_SIZE = 24

    private data class BevelTilePalette(
        val fill: Int,
        val outer: Int,
        val light: Int,
        val shadow: Int,
        val rivet: Int? = null,
    )

    fun palette(): GamePalette = GamePalettes.Dark.copy(
        name = "retro-9slice",
        background = Color.fromHex(0x222034),
        surface = Color.fromHex(0x323C59),
        muted = Color.fromHex(0x455273),
        foreground = Color.fromHex(0xFBF2E6),
        mutedForeground = Color.fromHex(0xBAC7DE),
        border = Color.fromHex(0xCBDBFC),
        hairline = Color.fromHex(0x5B6EE1),
        primary = Color.fromHex(0xFBF236),
        primaryForeground = Color.fromHex(0x222034),
        buttonTop = Color.fromHex(0x5B6EE1),
        buttonBottom = Color.fromHex(0x3F4EA8),
        buttonEdge = Color.fromHex(0xCBDBFC),
        buttonForeground = Color.fromHex(0xFFFFFF),
        positive = Color.fromHex(0x6ABE30),
        warning = Color.fromHex(0xDF7126),
        destructive = Color.fromHex(0xD95763),
        tag = Color.fromHex(0x3F3F74),
        tagForeground = Color.fromHex(0xFFFFFF),
        track = Color.fromHex(0x171422),
        meter = Color.fromHex(0xAC3232),
    )

    fun skin(): Skin {
        val sheet = buildSpriteSheet()
        val slice = SliceInsets(4)
        val bitmapBase = buildSkin(sheet) {
            frame(GameSkinKeys.WindowFrame, SheetRect(0, 0, 24, 24), slice)
            frame(GameSkinKeys.DialogFrame, SheetRect(0, 0, 24, 24), slice)
            frame(GameSkinKeys.PanelFrame, SheetRect(24, 0, 24, 24), slice)
            frame(GameSkinKeys.TooltipFrame, SheetRect(0, 0, 24, 24), slice)
            frame(GameSkinKeys.GaugeTrack, SheetRect(48, 0, 24, 24), slice)
            states(
                key = GameSkinKeys.ButtonFace,
                rect = SheetRect(0, 24, 96, 24),
                slice = slice,
            )
            states(
                key = GameSkinKeys.SlotFrame,
                rect = SheetRect(0, 48, 72, 24),
                states = listOf(SheetState.Normal, SheetState.Hovered, SheetState.Selected),
                slice = slice,
            )
        }
        val inkAndBarOverlay = buildSkin {
            bar(GameSkinKeys.GaugeFill) { value, _ ->
                val fillW = (width * value).coerceAtLeast(0f)
                if (fillW > 0f) {
                    drawRect(0f, 0f, fillW, height.toFloat(), Color.fromHex(0xD95763))
                    drawRect(0f, 0f, fillW, 3f, Color.fromHex(0xFF9AA2))
                }
            }
            bar(MpGaugeFill) { value, _ ->
                val fillW = (width * value).coerceAtLeast(0f)
                if (fillW > 0f) {
                    drawRect(0f, 0f, fillW, height.toFloat(), Color.fromHex(0x4F7DF3))
                    drawRect(0f, 0f, fillW, 3f, Color.fromHex(0x9BB7FF))
                }
            }
            ink(GameSkinKeys.WindowFrame, Color.fromHex(0xFBF236))
            ink(GameSkinKeys.ButtonFace, Color.White)
        }
        return bitmapBase + inkAndBarOverlay
    }

    private data class TileSpec(val x: Int, val y: Int, val palette: BevelTilePalette)

    private val retroTiles = listOf(
        // Row 0: WindowFrame, PanelFrame, GaugeTrack
        TileSpec(0, 0, BevelTilePalette(0xFF283152.toInt(), 0xFF0E101C.toInt(), 0xFFCBDBFC.toInt(), 0xFF5B6EE1.toInt(), 0xFFFBF236.toInt())),
        TileSpec(24, 0, BevelTilePalette(0xFF344166.toInt(), 0xFF14182B.toInt(), 0xFF639BFF.toInt(), 0xFF1F2742.toInt())),
        TileSpec(48, 0, BevelTilePalette(0xFF161324.toInt(), 0xFF090710.toInt(), 0xFF2B2740.toInt(), 0xFF5B6EE1.toInt())),
        // Row 1: ButtonFace (Normal, Hovered, Pressed, Disabled)
        TileSpec(0, 24, BevelTilePalette(0xFF5B6EE1.toInt(), 0xFF14182B.toInt(), 0xFFCBDBFC.toInt(), 0xFF2E3A87.toInt())),
        TileSpec(24, 24, BevelTilePalette(0xFF6D82F5.toInt(), 0xFF14182B.toInt(), 0xFFFFFFFF.toInt(), 0xFF3B4BA3.toInt())),
        TileSpec(48, 24, BevelTilePalette(0xFF3B499E.toInt(), 0xFF14182B.toInt(), 0xFF26306B.toInt(), 0xFF8AA4E6.toInt())),
        TileSpec(72, 24, BevelTilePalette(0xFF3A3F54.toInt(), 0xFF1B1E2B.toInt(), 0xFF59607A.toInt(), 0xFF262A3B.toInt())),
        // Row 2: SlotFrame (Normal, Hovered, Selected)
        TileSpec(0, 48, BevelTilePalette(0xFF232B45.toInt(), 0xFF0E101C.toInt(), 0xFF8AA4E6.toInt(), 0xFF151A2E.toInt(), 0xFF639BFF.toInt())),
        TileSpec(24, 48, BevelTilePalette(0xFF2F3A5E.toInt(), 0xFF0E101C.toInt(), 0xFFCBDBFC.toInt(), 0xFF1E2640.toInt(), 0xFF8AA4E6.toInt())),
        TileSpec(48, 48, BevelTilePalette(0xFF3D4770.toInt(), 0xFF0E101C.toInt(), 0xFFFBF236.toInt(), 0xFFAC7E1E.toInt(), 0xFFFFFFFF.toInt())),
    )

    /**
     * Generates a crisp 96x72 pixel-art 9-slice atlas laid out in three rows of 24x24 tiles.
     *
     * Row 0 holds WindowFrame, PanelFrame, and GaugeTrack. Row 1 holds the 4-state ButtonFace strip.
     * Row 2 holds the 3-state SlotFrame strip.
     */
    private fun buildSpriteSheet(): ImageBitmap {
        val bytes = ByteArray(ATLAS_WIDTH * ATLAS_HEIGHT * 4)
        for (tile in retroTiles) {
            paintBevelTile(bytes, tile.x, tile.y, tile.palette)
        }
        return ImageBitmap(ATLAS_WIDTH, ATLAS_HEIGHT, bytes)
    }

    private fun paintBevelTile(bytes: ByteArray, ox: Int, oy: Int, palette: BevelTilePalette) {
        for (y in 0 until TILE_SIZE) {
            for (x in 0 until TILE_SIZE) {
                writeArgb(bytes, ox + x, oy + y, bevelColorAt(x, y, palette))
            }
        }
        val rivet = palette.rivet ?: return
        for (rx in intArrayOf(3, 20)) {
            for (ry in intArrayOf(3, 20)) {
                writeArgb(bytes, ox + rx, oy + ry, rivet)
            }
        }
    }

    private fun bevelColorAt(x: Int, y: Int, palette: BevelTilePalette): Int {
        val edge = minOf(x, y, TILE_SIZE - 1 - x, TILE_SIZE - 1 - y)
        return when (edge) {
            0 -> palette.outer
            1 -> if (x == 1 || y == 1) palette.light else palette.shadow
            2 -> if (x == 2 || y == 2) palette.light else palette.shadow
            else -> palette.fill
        }
    }

    private fun writeArgb(bytes: ByteArray, x: Int, y: Int, argb: Int) {
        if (x !in 0 until ATLAS_WIDTH || y !in 0 until ATLAS_HEIGHT) return
        val idx = (y * ATLAS_WIDTH + x) * 4
        bytes[idx] = ((argb shr 16) and 0xFF).toByte()
        bytes[idx + 1] = ((argb shr 8) and 0xFF).toByte()
        bytes[idx + 2] = (argb and 0xFF).toByte()
        bytes[idx + 3] = ((argb ushr 24) and 0xFF).toByte()
    }
}
