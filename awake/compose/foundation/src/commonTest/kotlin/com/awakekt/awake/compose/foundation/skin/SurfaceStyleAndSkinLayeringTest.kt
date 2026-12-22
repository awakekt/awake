/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.foundation.skin

import com.awakekt.awake.compose.foundation.interaction.Interaction
import com.awakekt.awake.compose.foundation.interaction.InteractionSource
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.foundation.sheet.SheetState
import com.awakekt.awake.compose.foundation.sheet.SliceInsets
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.provides
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.graphics.ImageBitmap
import com.awakekt.awake.compose.ui.platform.ComposeHost
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val WindowKey = FrameKey("surface.window")
private val ActionButtonKey = StatesKey("surface.button")
private val ExtraPanelKey = FrameKey("surface.extra")

class SurfaceStyleAndSkinLayeringTest {
    @Test
    fun surfaceStyleFrameAndStatesDrawThroughSkinWithoutImageSheet() {
        val windowSurface = SurfaceStyle(
            top = Color.fromHex("#2A2622"),
            bottom = Color.fromHex("#181512"),
            edge = Color.fromHex("#6B5A3E"),
            bevelMid = Color.fromHex("#4E4330"),
            shadow = Color(0f, 0f, 0f, 0.45f),
            radius = 6f,
            band = Color.fromHex("#3D3428"),
            bandBottom = Color.fromHex("#28221A"),
            bandHeight = 24f,
            bandLine = Color.fromHex("#7D6B4B"),
            innerShade = Color(0f, 0f, 0f, 0.2f),
            innerShadeDepth = 3f,
            well = Color.fromHex("#12100E"),
            wellEdge = Color.fromHex("#4A3F2E"),
            wellShade = Color(0f, 0f, 0f, 0.3f),
            wellLeft = 8f,
            wellTop = 28f,
            wellRight = 8f,
            wellBottom = 8f,
        )
        val normalBtn = SurfaceStyle(top = Color.fromHex("#6B5A3E"), bottom = Color.fromHex("#4E4330"), radius = 4f)
        val hoveredBtn = SurfaceStyle(top = Color.fromHex("#826E4D"), bottom = Color.fromHex("#5F523B"), radius = 4f)
        val procedural = skin {
            frame(WindowKey, windowSurface, slice = SliceInsets(left = 4, top = 24, right = 4, bottom = 4))
            states(ActionButtonKey, mapOf(SheetState.Normal to normalBtn, SheetState.Hovered to hoveredBtn))
            ink(ActionButtonKey, mapOf(SheetState.Normal to Color.White, SheetState.Disabled to Color.fromHex("#888888")))
        }
        assertEquals(SliceInsets(left = 4, top = 24, right = 4, bottom = 4), procedural.sliceInsets(WindowKey))
        assertEquals(Color.White, procedural.ink(ActionButtonKey, SheetState.Normal))
        assertEquals(Color.White, procedural.ink(ActionButtonKey, SheetState.Pressed))
        assertEquals(Color.fromHex("#888888"), procedural.ink(ActionButtonKey, SheetState.Disabled))

        val source = InteractionSource()
        val host = ComposeHost()
        val frame = host.frame(FrameInput(200, 120)) {
            CompositionLocalProvider(LocalSkin provides procedural) {
                Box(Modifier.size(160.dp, 100.dp).skinPart(WindowKey)) {
                    Box(Modifier.size(80.dp, 28.dp).skinPart(ActionButtonKey, source))
                }
            }
        }
        assertTrue(frame.primitives.isNotEmpty(), "Procedural SurfaceStyle skin must emit draw primitives")
    }

    @Test
    fun skinPlusLayersOverridesOverBasePreservingDistinctBitmapSheets() {
        val baseSheet = ImageBitmap(16, 16, ByteArray(16 * 16 * 4))
        val overrideSheet = ImageBitmap(16, 16, ByteArray(16 * 16 * 4))

        val baseSkin = skin(baseSheet) {
            frame(WindowKey, SheetRect(0, 0, 8, 8))
            frame(ExtraPanelKey, SurfaceStyle(top = Color.fromHex("#1F232A"), radius = 4f))
            ink(WindowKey, Color.White)
            ink(ExtraPanelKey, Color.fromHex("#CCCCCC"))
        }
        val overrideSkin = skin(overrideSheet) {
            frame(WindowKey, SheetRect(8, 0, 8, 8))
            ink(WindowKey, Color.fromHex("#FFD700"))
        }

        val combined = baseSkin + overrideSkin
        assertTrue(WindowKey in combined)
        assertTrue(ExtraPanelKey in combined)
        assertEquals(setOf<PartKey<*>>(WindowKey, ExtraPanelKey), combined.keys)
        assertEquals(8, combined.resolve(WindowKey)!!.srcX, "override frame must win")
        assertEquals(Color.fromHex("#FFD700"), combined.ink(WindowKey), "override ink must win")
        assertEquals(Color.fromHex("#CCCCCC"), combined.ink(ExtraPanelKey), "base ink falls through")
        assertNull(combined.ink(ActionButtonKey))
    }

    @Test
    fun inkResolvesInteractionSourceAndRejectsMissingNormal() {
        assertFailsWith<IllegalArgumentException> {
            skin { states(ActionButtonKey, mapOf(SheetState.Hovered to SurfaceStyle(top = Color.White))) }
        }
        assertFailsWith<IllegalArgumentException> {
            skin { ink(ActionButtonKey, mapOf(SheetState.Hovered to Color.White)) }
        }
        val themed = skin {
            ink(
                ActionButtonKey,
                mapOf(
                    SheetState.Normal to Color.fromHex("#EEEEEE"),
                    SheetState.Hovered to Color.fromHex("#FFD700"),
                    SheetState.Disabled to Color.fromHex("#666666"),
                ),
            )
        }
        val source = InteractionSource()
        assertEquals(Color.fromHex("#EEEEEE"), themed.ink(ActionButtonKey, source))
        source.tryEmit(Interaction.Hover.Enter)
        assertEquals(Color.fromHex("#FFD700"), themed.ink(ActionButtonKey, source))
        source.tryEmit(Interaction.Press.Press)
        assertEquals(Color.fromHex("#FFD700"), themed.ink(ActionButtonKey, source), "Pressed falls back to Hovered")
        assertEquals(Color.fromHex("#666666"), themed.ink(ActionButtonKey, source, enabled = false))
    }

    @Test
    fun standaloneSurfaceStyleModifierDrawsMultiStopAndAsymmetricTab() {
        val tab = SurfaceStyle(
            top = Color.fromHex("#E0D5C0"),
            stops = listOf(Color.fromHex("#F5EFE2"), Color.fromHex("#E0D5C0"), Color.fromHex("#C8B99D")),
            edge = Color.fromHex("#7A6E5A"),
            highlight = Color.White,
            shade = Color.fromHex("#5A5040"),
            radius = 5f,
            topRadius = 0f,
            tabSeam = Color.fromHex("#887C68"),
        )
        val host = ComposeHost()
        val frame = host.frame(FrameInput(120, 40)) {
            Box(Modifier.size(100.dp, 28.dp).surfaceStyle(tab))
        }
        assertTrue(frame.primitives.isNotEmpty(), "Standalone surfaceStyle modifier must draw primitives")
    }
}
