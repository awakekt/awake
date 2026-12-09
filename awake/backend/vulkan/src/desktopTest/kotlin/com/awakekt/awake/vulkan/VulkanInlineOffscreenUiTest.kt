/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan

import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import com.awakekt.awake.render.effects.BlurChain
import com.awakekt.awake.render.effects.LayerBlurEffect
import com.awakekt.awake.render.imagepass.ImagePassPlacement
import com.awakekt.awake.render.imagepass.ImagePassSource
import com.awakekt.awake.render.pipeline.EffectQuality
import com.awakekt.awake.render.renderer.UiTargetCompositeMode
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies that Vulkan records offscreen UI passes (`drawUiToTexture` including blur chains and
 * `compositeUiTargets`) inline into the frame command buffer without synchronous `vkWaitForFence`
 * stalls (`synchronousOffscreenCommandSubmits == 0L`), even with multiple differently-sized layers
 * and repeated writes to the same ping-pong target within a single frame.
 */
class VulkanInlineOffscreenUiTest {

    @Test
    fun multiSizeOffscreenLayersAndBlurRecordInlineWithZeroSynchronousFenceWaits() =
        withPresentableUiRenderer(SIZE, FRAMES_IN_FLIGHT) { renderer ->
            renderer.effectQuality = EffectQuality.High
            val layerA = renderer.createRenderTarget(32, 32)
            val blurA = renderer.createRenderTarget(32, 32)
            val layerB = renderer.createRenderTarget(48, 24)
            val matBlurA = renderer.createMaterial(renderTarget = blurA)
            val matB = renderer.createMaterial(renderTarget = layerB)
            try {
                val blur = requireNotNull(BlurChain.forRadius(6f, EffectQuality.High, targetOutputLevel = 0))
                val blurPlacement = ImagePassPlacement(
                    primitiveIndex = 0,
                    chain = LayerBlurEffect.buildChain(
                        source = ImagePassSource.RenderTargetColor(layerA),
                        blur = blur,
                        width = layerA.width,
                        height = layerA.height,
                    ),
                )
                val submitsBefore = renderer.synchronousOffscreenCommandSubmits
                val inlineBefore = renderer.inlineOffscreenUiPassesRecorded

                repeat(FRAMES) {
                    renderer.drawUiToTexture(layerA, listOf(UiDrawPrimitive.Quad(8f, 8f, 16f, 16f, Color(1f, 0f, 0f, 1f))), null)
                    renderer.drawUiToTexture(blurA, emptyList(), null, imagePasses = listOf(blurPlacement))
                    renderer.drawUiToTexture(layerB, listOf(UiDrawPrimitive.Quad(0f, 0f, 48f, 24f, Color(0f, 1f, 0f, 1f))), null)
                    renderer.drawUi(
                        primitives = listOf(
                            UiDrawPrimitive.Texture(0f, 0f, 32f, 32f, material = matBlurA, premultiplied = true),
                            UiDrawPrimitive.Texture(16f, 36f, 48f, 24f, material = matB, premultiplied = true),
                        ),
                        font = null,
                    )
                    renderer.presentWithoutScene()
                }

                assertEquals(
                    submitsBefore,
                    renderer.synchronousOffscreenCommandSubmits,
                    "Steady-state frames with blurred/offscreen UI layers must trigger 0 synchronous fence waits",
                )
                assertEquals(
                    inlineBefore + FRAMES * 3L,
                    renderer.inlineOffscreenUiPassesRecorded,
                    "All 3 offscreen UI passes per frame must record inline in the frame command buffer",
                )
                val pixels = runBlocking { renderer.readPresentedPixels() }.data
                assertTrue(channel(pixels, 16, 16, 0) > 150, "Blurred layer A center missing red")
                assertTrue(channel(pixels, 6, 16, 0) > 15, "Blur halo missing outside layer A inner square")
                assertTrue(channel(pixels, 40, 48, 1) > 200 && channel(pixels, 40, 48, 0) < 20, "Layer B green missing")
            } finally {
                matB.destroy()
                matBlurA.destroy()
                layerB.destroy()
                blurA.destroy()
                layerA.destroy()
            }
        }

    @Test
    fun destinationBlendPingPongCompositesRecordInlineWithZeroSynchronousFenceWaits() =
        withPresentableUiRenderer(SIZE, FRAMES_IN_FLIGHT) { renderer ->
            val first = renderer.createRenderTarget(SIZE, SIZE)
            val second = renderer.createRenderTarget(SIZE, SIZE)
            val source = renderer.createRenderTarget(SIZE, SIZE)
            val resultMaterial = renderer.createMaterial(renderTarget = first)
            try {
                val submitsBefore = renderer.synchronousOffscreenCommandSubmits
                val inlineBefore = renderer.inlineOffscreenUiPassesRecorded

                repeat(FRAMES) {
                    // Reproduces GraphicsLayerCompositor.FrameTargets ping-ponging `source` and `first` twice in one frame.
                    renderer.drawUiToTexture(first, listOf(UiDrawPrimitive.Quad(0f, 0f, 64f, 64f, Color(0.5f, 0f, 0f, 1f))), null)
                    renderer.drawUiToTexture(source, listOf(UiDrawPrimitive.Quad(0f, 0f, 64f, 64f, Color(0f, 0.5f, 0f, 1f))), null)
                    renderer.compositeUiTargets(first, source, second, UiTargetCompositeMode.Screen)
                    // Second draw into the SAME `source` target and second composite into `first` with a different mode!
                    renderer.drawUiToTexture(source, listOf(UiDrawPrimitive.Quad(0f, 0f, 64f, 64f, Color(0f, 0f, 0.5f, 1f))), null)
                    renderer.compositeUiTargets(second, source, first, UiTargetCompositeMode.SourceOver)
                    renderer.drawUi(listOf(UiDrawPrimitive.Texture(0f, 0f, 64f, 64f, material = resultMaterial, premultiplied = true)), null)
                    renderer.presentWithoutScene()
                }

                assertEquals(
                    submitsBefore,
                    renderer.synchronousOffscreenCommandSubmits,
                    "Ping-pong destination-blend composites must trigger 0 synchronous fence waits",
                )
                assertEquals(inlineBefore + FRAMES * 5L, renderer.inlineOffscreenUiPassesRecorded)

                val pixels = runBlocking { renderer.readPresentedPixels() }.data
                // Final pass draws opaque blue (0, 0, 0.5) SourceOver Screen(red 0.5, green 0.5) -> blue ~128.
                assertTrue(channel(pixels, 32, 32, 2) > 90 && channel(pixels, 32, 32, 0) < 25, "Ping-pong composite pixels wrong")
            } finally {
                resultMaterial.destroy()
                source.destroy()
                second.destroy()
                first.destroy()
            }
        }

    private fun channel(rgba: ByteArray, x: Int, y: Int, component: Int): Int =
        rgba[(y * SIZE + x) * 4 + component].toInt() and 0xFF

    private companion object {
        const val SIZE = 64
        const val FRAMES_IN_FLIGHT = 2
        const val FRAMES = 6
    }
}
