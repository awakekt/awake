/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.engine.compose

import com.awakekt.awake.compose.ui.graphics.ImageBitmap
import com.awakekt.awake.compose.ui.graphics.drawscope.GraphicsLayerFrame
import com.awakekt.awake.compose.ui.graphics.drawscope.GraphicsLayerPlaceholder
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import com.awakekt.awake.core.text.font.UiFonts
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.testing.NoopRenderer
import com.awakekt.awake.render.texture.PbrTextureSet
import com.awakekt.awake.render.texture.RenderTarget
import com.awakekt.awake.render.texture.TextureAsset
import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Verifies [GraphicsLayerCompositor] avoids per-frame container and iterator allocations when a
 * frame has no active graphics layers, while still retiring stale offscreen slots and resolving
 * [ImageBitmap] textures without singleton list wrappers.
 */
class GraphicsLayerCompositorAllocationTest {
    private val font = UiFonts.default()

    @Test
    fun emptyLayersOrdinaryFrameAllocatesNothing() {
        val compositor = GraphicsLayerCompositor()
        val renderer = NoopRenderer()
        val primitives = List(PRIMITIVES) { index ->
            UiDrawPrimitive.Quad(index.toFloat(), 0f, 4f, 4f, Color.White)
        }
        val reading = readAllocation(unitsPerWindow = UNITS_PER_WINDOW) {
            repeat(UNITS_PER_WINDOW) {
                compositor.composite(renderer, primitives, emptyList(), font, WIDTH, HEIGHT)
            }
        }
        assertAllocatesNothing(reading, "GraphicsLayerCompositor.composite with empty layers")
    }

    @Test
    fun emptyLayersRetiresPreviousOffscreenSlots() {
        val compositor = GraphicsLayerCompositor()
        val renderer = CountingTargetRenderer()
        val layerFrame = GraphicsLayerFrame(
            id = 7,
            x = 0f,
            y = 0f,
            width = 32,
            height = 32,
            alpha = 1f,
            primitives = listOf(UiDrawPrimitive.Quad(0f, 0f, 32f, 32f, Color.White)),
            blurRadiusX = 0f,
            blurRadiusY = 0f,
        )
        val layerPrimitives = listOf(
            UiDrawPrimitive.Texture(0f, 0f, 32f, 32f, material = GraphicsLayerPlaceholder(7), alpha = 0.5f),
        )
        compositor.composite(renderer, layerPrimitives, listOf(layerFrame), font, WIDTH, HEIGHT)
        assertEquals(1, renderer.createdTargets, "non-flattenable layer allocates one offscreen slot")
        assertEquals(0, renderer.destroyedTargets)

        compositor.composite(
            renderer = renderer,
            primitives = listOf(UiDrawPrimitive.Quad(0f, 0f, 10f, 10f, Color.White)),
            layers = emptyList(),
            font = font,
            viewportWidth = WIDTH,
            viewportHeight = HEIGHT,
        )
        assertEquals(1, renderer.destroyedTargets, "dropping all layers retires the cached offscreen slot")
        compositor.dispose()
    }

    @Test
    fun imageBitmapPrimitivesResolveDirectlyIntoOutputList() {
        val compositor = GraphicsLayerCompositor()
        val renderer = CountingTargetRenderer()
        val bitmap = ImageBitmap(width = 2, height = 2, pixels = ByteArray(16) { -1 })
        val primitives = listOf(
            UiDrawPrimitive.Quad(0f, 0f, 8f, 8f, Color.White),
            UiDrawPrimitive.Texture(10f, 0f, 8f, 8f, material = bitmap),
            UiDrawPrimitive.Texture(20f, 0f, 8f, 8f, material = bitmap),
        )
        val output = compositor.composite(renderer, primitives, emptyList(), font, WIDTH, HEIGHT)
        assertEquals(3, output.size)
        assertIs<UiDrawPrimitive.Quad>(output[0])
        assertIs<Material>((output[1] as UiDrawPrimitive.Texture).material)
        assertIs<Material>((output[2] as UiDrawPrimitive.Texture).material)
        compositor.dispose()
    }

    private class CountingTargetRenderer : NoopRenderer() {
        var createdTargets = 0
        var destroyedTargets = 0

        override fun createRenderTarget(width: Int, height: Int): RenderTarget {
            createdTargets += 1
            return object : RenderTarget {
                override val width = width
                override val height = height
                override fun destroy() {
                    destroyedTargets += 1
                }
            }
        }

        override fun createMaterial(
            texture: TextureAsset?,
            renderTarget: RenderTarget?,
            uniformFloatCount: Int,
            pbrTextures: PbrTextureSet?,
        ): Material = object : Material {
            override fun updateUniformBuffer(uniformFloats: FloatArray) = Unit
            override fun destroy() = Unit
        }
    }

    private companion object {
        const val PRIMITIVES = 200
        const val UNITS_PER_WINDOW = 500
        const val WIDTH = 800
        const val HEIGHT = 600
    }
}
