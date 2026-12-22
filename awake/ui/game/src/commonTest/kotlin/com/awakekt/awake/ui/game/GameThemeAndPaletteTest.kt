/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.ui.game

import com.awakekt.awake.compose.foundation.skin.LocalSkin
import com.awakekt.awake.compose.foundation.skin.SurfaceStyle
import com.awakekt.awake.compose.foundation.skin.skin
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.testing.composeFrame
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.color.ColorContrast
import com.awakekt.awake.core.color.contrastRatio
import com.awakekt.awake.ui.game.theme.GameMetrics
import com.awakekt.awake.ui.game.theme.GameOnTrack
import com.awakekt.awake.ui.game.theme.GamePalette
import com.awakekt.awake.ui.game.theme.GamePalettes
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.ui.game.theme.GameTheme
import com.awakekt.awake.ui.game.theme.gameControlHeight
import com.awakekt.awake.ui.game.theme.gamePalette
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class GameThemeAndPaletteTest {

    @Test
    fun builtInDarkAndLightPalettesMeetWcagAaContrast() {
        val palettes = listOf(GamePalettes.Dark, GamePalettes.Light)
        for (p in palettes) {
            assertTrue(
                p.foreground.contrastRatio(p.surface) >= ColorContrast.AA_NORMAL,
                "${p.name} foreground on surface must meet WCAG AA (${p.foreground.contrastRatio(p.surface)})",
            )
            assertTrue(
                p.foreground.contrastRatio(p.background) >= ColorContrast.AA_NORMAL,
                "${p.name} foreground on background must meet WCAG AA",
            )
            assertTrue(
                p.mutedForeground.contrastRatio(p.surface) >= ColorContrast.AA_NORMAL,
                "${p.name} mutedForeground on surface must meet WCAG AA (${p.mutedForeground.contrastRatio(p.surface)})",
            )
            assertTrue(
                p.primaryForeground.contrastRatio(p.primary) >= ColorContrast.AA_NORMAL,
                "${p.name} primaryForeground on primary must meet WCAG AA (${p.primaryForeground.contrastRatio(p.primary)})",
            )
            assertTrue(
                p.buttonForeground.contrastRatio(p.buttonTop) >= ColorContrast.AA_NORMAL,
                "${p.name} buttonForeground on buttonTop must meet WCAG AA (${p.buttonForeground.contrastRatio(p.buttonTop)})",
            )
            assertTrue(
                p.buttonForeground.contrastRatio(p.buttonBottom) >= ColorContrast.AA_NORMAL,
                "${p.name} buttonForeground on buttonBottom must meet WCAG AA (${p.buttonForeground.contrastRatio(p.buttonBottom)})",
            )
            assertTrue(
                p.tagForeground.contrastRatio(p.tag) >= ColorContrast.AA_NORMAL,
                "${p.name} tagForeground on tag must meet WCAG AA",
            )
            assertTrue(
                p.onTrack().foreground.contrastRatio(p.track) >= ColorContrast.AA_NORMAL,
                "${p.name} onTrack foreground on track must meet WCAG AA",
            )
        }
        assertFalse(GamePalettes.Dark.isLight)
        assertTrue(GamePalettes.Light.isLight)
    }

    @Test
    fun paletteOpenTokensAndScalesResolveAndClamp() {
        val rare = Color.fromHex(0x3B82F6)
        val epic = Color.fromHex(0xA855F7)
        val palette = GamePalettes.Dark.copy(
            tokens = mapOf("gold" to Color.fromHex(0xFFD700)),
            scales = mapOf("rarity" to listOf(rare, epic)),
        )
        assertEquals(Color.fromHex(0xFFD700), palette.token("gold"))
        assertNull(palette.token("missing"))
        assertEquals(Color.White, palette.token("missing", Color.White))
        assertEquals(listOf(rare, epic), palette.scale("rarity"))
        assertEquals(rare, palette.scaleAt("rarity", -5, listOf(Color.White)))
        assertEquals(epic, palette.scaleAt("rarity", 99, listOf(Color.White)))
        assertEquals(Color.White, palette.scaleAt("missing", 0, listOf(Color.White)))
    }

    @Test
    fun gameThemeProvidesPaletteMetricsTouchAndSkinAndOnTrackSwitchesLightPalette() {
        var pointerHeight = 0f
        var touchHeight = 0f
        var lightOnTrackPalette: GamePalette? = null
        var darkOnTrackPalette: GamePalette? = null
        var hasSkinInside = false
        var clearedSkinInside = true

        val customSkin = skin {
            frame(GameSkinKeys.PanelFrame, SurfaceStyle(top = Color.fromHex(0x222222)))
        }

        composeFrame(320, 200) {
            GameTheme(palette = GamePalettes.Light, metrics = GameMetrics.Default, touch = false, skin = customSkin) {
                pointerHeight = gameControlHeight().value
                hasSkinInside = LocalSkin.current === customSkin
                GameOnTrack {
                    lightOnTrackPalette = gamePalette
                }
                GameTheme(palette = GamePalettes.Dark, touch = true, clearSkin = true) {
                    touchHeight = gameControlHeight().value
                    clearedSkinInside = LocalSkin.current != null
                    GameOnTrack {
                        darkOnTrackPalette = gamePalette
                    }
                }
            }
        }

        assertEquals(GameMetrics.Default.controlHeight.value, pointerHeight)
        assertEquals(GameMetrics.Default.touchTargetHeight.value, touchHeight)
        assertTrue(hasSkinInside)
        assertFalse(clearedSkinInside)
        assertSame(GamePalettes.Dark, lightOnTrackPalette)
        assertSame(GamePalettes.Dark, darkOnTrackPalette)
    }

    @Test
    fun skinKeysHaveUniqueNamesAndCorePartsAreSubsetOfAllParts() {
        val names = GameSkinKeys.AllParts.map { it.name }
        assertEquals(names.size, names.toSet().size, "GameSkinKeys names must be unique")
        for (coreKey in GameSkinKeys.CoreParts) {
            assertTrue(coreKey in GameSkinKeys.AllParts, "Core part ${coreKey.name} must be in AllParts")
            assertNotNull(coreKey.name)
        }
    }
}
