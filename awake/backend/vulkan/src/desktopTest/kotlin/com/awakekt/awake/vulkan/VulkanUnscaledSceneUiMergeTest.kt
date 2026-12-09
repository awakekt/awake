/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan

import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import com.awakekt.awake.core.math.Lens
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.text.font.FontWeight
import com.awakekt.awake.core.text.font.UiFonts
import com.awakekt.awake.render.effects.PostProcessingStack
import com.awakekt.awake.render.effects.ToneMappingGradeEffect
import com.awakekt.awake.render.imagepass.ImagePassPlacement
import com.awakekt.awake.render.passes.OpaqueRenderFeature
import com.awakekt.awake.render.passes.RenderDrawCommand
import com.awakekt.awake.render.passes.ScenePassCompiler
import com.awakekt.awake.render.passes.uniforms.DEFAULT_SCENE_LIGHT
import com.awakekt.awake.render.passes.uniforms.EnvironmentUniforms
import com.awakekt.awake.render.passes2d.UiRenderFeature
import com.awakekt.awake.render.pipeline.EffectQuality
import com.awakekt.awake.render.renderer.RenderViewport
import com.awakekt.awake.vulkan.commands.TransferContext
import com.awakekt.awake.vulkan.debug.LineRenderPipeline
import com.awakekt.awake.vulkan.device.GraphicsDevice
import com.awakekt.awake.vulkan.material.Material
import com.awakekt.awake.vulkan.pipeline.PipelineTable
import com.awakekt.awake.vulkan.pipeline.RenderPipeline
import com.awakekt.awake.vulkan.pipeline.VulkanLinePass
import com.awakekt.awake.vulkan.pipeline.VulkanUiPass
import com.awakekt.awake.vulkan.pipeline.createSceneRenderPass
import com.awakekt.awake.vulkan.renderer.Renderer
import com.awakekt.awake.vulkan.swapchain.SwapchainManager
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Verifies unscaled 1.0x Scene + UI render-pass merging on Vulkan:
 * - Native 1x single-sample frames without post-passes or UI image passes record Scene and UI in
 *   one `createScenePresentRenderPass` pass (`frameRenderPasses == 1`), avoiding a full-res color
 *   DRAM flush + `LOAD` round-trip.
 * - All UI primitive variants (quads, rounded quads, glyphs, textured quads) and scene-viewport
 *   sub-rects render with full-output UI coordinates inside the merged pass.
 * - MSAA (`sampleCount > 1`), `renderScale < 1f`, and UI `ImagePassRun` fall back cleanly to
 *   separate passes with zero validation errors.
 */
class VulkanUnscaledSceneUiMergeTest {

    @Test
    fun unscaledSingleSampleSceneAndUiMergeIntoOnePassAndRespectSceneViewport() {
        withRenderer(sampleCount = 1) { renderer ->
            val mesh = renderer.createMesh(MeshGeometry(FULLSCREEN_QUAD_VERTICES, FULLSCREEN_QUAD_INDICES, VertexFormat.PositionNormalColor))
            val sceneMaterial = renderer.createMaterial()
            val uiTexture = renderer.createMaterial(
                texture = com.awakekt.awake.render.texture.TextureAsset(
                    width = 1,
                    height = 1,
                    data = byteArrayOf(0, 0, -1, -1),
                ),
            )
            val font = UiFonts.default()
            val glyphRect = checkNotNull(font.glyphFor('H', FontWeight.Normal))
            try {
                val primitives = listOf(
                    UiDrawPrimitive.Quad(x = 2f, y = 2f, w = 14f, h = 14f, color = Color(1f, 0f, 0f, 1f)),
                    UiDrawPrimitive.RoundedQuad(x = 20f, y = 2f, w = 14f, h = 14f, color = Color(0f, 1f, 0f, 1f), radius = 3f),
                    UiDrawPrimitive.Texture(x = 38f, y = 2f, w = 14f, h = 14f, material = uiTexture),
                    UiDrawPrimitive.Glyph(
                        x = 2f,
                        y = 40f,
                        w = 14f * glyphRect.widthEm,
                        h = 14f * glyphRect.heightEm,
                        u0 = glyphRect.u0,
                        v0 = glyphRect.v0,
                        u1 = glyphRect.u1,
                        v1 = glyphRect.v1,
                        color = Color.White,
                        font = font,
                    ),
                )
                renderer.drawUi(primitives, font)
                // Restrict Scene to the bottom-right quadrant while UI stays full-swapchain.
                val subViewport = RenderViewport(x = 32f, y = 32f, width = 32f, height = 32f)
                drawFrame(renderer, listOf(RenderDrawCommand(mesh, sceneMaterial)), viewport = subViewport)
                assertEquals(1, renderer.frameRenderPasses, "unscaled 1x Scene + UI must merge into 1 render pass")
                val alternateHandle = checkNotNull(renderer.uiRenderPipeline).alternateGraphicsPipelineHandle
                assertNotEquals(0L, alternateHandle, "merged pass must lazily build scene-compatible UI pipeline")

                // Steady-state second frame reuses the exact same alternate VkPipeline handle.
                renderer.drawUi(primitives, font)
                drawFrame(renderer, listOf(RenderDrawCommand(mesh, sceneMaterial)), viewport = subViewport)
                assertEquals(1, renderer.frameRenderPasses)
                assertEquals(alternateHandle, checkNotNull(renderer.uiRenderPipeline).alternateGraphicsPipelineHandle)

                assertMergedPixels(runBlocking { renderer.readPresentedPixels() }.data)
                assertFallbackPassCounts(renderer, mesh, sceneMaterial, primitives.first())
            } finally {
                uiTexture.destroy()
                sceneMaterial.destroy()
                mesh.destroy()
            }
        }
    }

    private fun assertMergedPixels(pixels: ByteArray) {
        // Red UI quad at (8, 8) (outside sceneViewport) rendered in full-output coordinates.
        assertTrue(channel(pixels, 8, 8, 0) > 200 && channel(pixels, 8, 8, 1) < 20, "UI quad missing in merged pass")
        // Green rounded UI quad at (27, 9).
        assertTrue(channel(pixels, 27, 9, 1) > 200 && channel(pixels, 27, 9, 0) < 20, "UI rounded quad missing in merged pass")
        // Blue textured UI quad at (45, 9).
        assertTrue(channel(pixels, 45, 9, 2) > 200 && channel(pixels, 45, 9, 0) < 20, "UI textured quad missing in merged pass")
        // Scene geometry inside subViewport at (48, 48) is non-black.
        assertTrue(
            channel(pixels, 48, 48, 0) + channel(pixels, 48, 48, 1) + channel(pixels, 48, 48, 2) > 50,
            "Scene geometry missing inside sceneViewport",
        )
    }

    private fun assertFallbackPassCounts(
        renderer: Renderer,
        mesh: com.awakekt.awake.render.mesh.Mesh,
        sceneMaterial: com.awakekt.awake.render.material.Material,
        quad: UiDrawPrimitive,
    ) {
        // Scaled frames still use 2 passes (offscreen scaled scene + merged upscale/UI).
        renderer.renderScale = 0.5f
        renderer.drawUi(listOf(quad), font = null)
        drawFrame(renderer, listOf(RenderDrawCommand(mesh, sceneMaterial)))
        assertEquals(2, renderer.frameRenderPasses, "scaled frame should use offscreen scene + merged upscale/UI")
        renderer.renderScale = 1f

        // UI ImagePassRun falls back to separate UI pass.
        renderer.effectQuality = EffectQuality.High
        val chain = PostProcessingStack.buildChain(
            listOf(ToneMappingGradeEffect(exposure = 1.0f)),
            renderer.imagePassTargetContext(),
        )
        renderer.drawUi(listOf(quad), font = null, imagePasses = listOf(ImagePassPlacement(1, chain)))
        drawFrame(renderer, listOf(RenderDrawCommand(mesh, sceneMaterial)))
        assertTrue(renderer.frameRenderPasses >= 2, "UI ImagePassRun must fall back to separate UI pass")
    }

    @Test
    fun multisampledSceneWithUiFallsBackToSeparateUiPass() {
        withRenderer(sampleCount = 4) { renderer ->
            val mesh = renderer.createMesh(MeshGeometry(FULLSCREEN_QUAD_VERTICES, FULLSCREEN_QUAD_INDICES, VertexFormat.PositionNormalColor))
            val material = renderer.createMaterial()
            try {
                renderer.drawUi(listOf(UiDrawPrimitive.Quad(0f, 0f, 16f, 16f, Color.White)), null)
                drawFrame(renderer, listOf(RenderDrawCommand(mesh, material)))
                assertEquals(2, renderer.frameRenderPasses, "MSAA scene + UI must keep separate 1x UI pass after resolve")
                assertEquals(0L, checkNotNull(renderer.uiRenderPipeline).alternateGraphicsPipelineHandle)
            } finally {
                material.destroy()
                mesh.destroy()
            }
        }
    }

    private fun withRenderer(sampleCount: Int, block: (Renderer) -> Unit) {
        val device = GraphicsDevice()
        device.createHeadless()
        try {
            val swapchain = SwapchainManager(device, FRAMES_IN_FLIGHT)
            swapchain.createHeadlessPresentable(SIZE, SIZE)
            val layout = Material.createDescriptorSetLayout(device)
            val renderPass = createSceneRenderPass(device, swapchain, sampleCount = sampleCount)
            val pipeline = RenderPipeline(
                device,
                swapchain,
                renderPass,
                layout,
                runBlocking { packShaderPair("triangle") },
                VertexFormat.PositionNormalColor,
                vertexEntryPoint = "vertexMain",
                fragmentEntryPoint = "fragmentMain",
                multisample = com.awakekt.awake.render.pipeline.MultisampleState(count = sampleCount),
            )
            val transfer = TransferContext(device)
            val lines = LineRenderPipeline(
                device,
                swapchain,
                renderPass,
                runBlocking { packShaderPair("debug_line") },
                FRAMES_IN_FLIGHT,
                sampleCount = sampleCount,
            )
            val renderer = Renderer(
                graphicsDevice = device,
                swapchainManager = swapchain,
                pipelines = PipelineTable(primary = pipeline, primaryFormat = VertexFormat.PositionNormalColor),
                uiShaderPairs = runBlocking { defaultUiShaderPairs() },
                transferContext = transfer,
                renderFeatures = listOf(OpaqueRenderFeature(VulkanLinePass(lines)), UiRenderFeature(VulkanUiPass())),
                maxFramesInFlight = FRAMES_IN_FLIGHT,
            )
            swapchain.createSyncObjects()
            val cleanup = headlessCleanup(device, transfer, renderPass, layout, pipeline)
            try {
                block(renderer)
            } finally {
                renderer.destroy()
                swapchain.destroy()
                swapchain.destroySyncObjects()
                cleanup()
            }
        } finally {
            device.destroy()
        }
    }

    private fun drawFrame(
        renderer: Renderer,
        draws: List<RenderDrawCommand>,
        viewport: RenderViewport? = null,
    ) {
        renderer.draw(
            ScenePassCompiler.compile(
                lens = Lens(eye = Vec3f(0f, 0f, 2f), center = Vec3f(0f, 0f, 0f), fovYRadians = 1f, near = 0.1f, far = 10f),
                drawCalls = draws,
                light = DEFAULT_SCENE_LIGHT,
                environment = EnvironmentUniforms.Default,
                clipSpace = renderer.clipSpace,
                aspect = 1f,
                viewport = viewport,
                drawPreparer = renderer.gpuDrawPreparer,
            ),
        )
    }

    private fun channel(rgba: ByteArray, x: Int, y: Int, component: Int): Int =
        rgba[(y * SIZE + x) * 4 + component].toInt() and 0xFF

    private companion object {
        const val SIZE = 64
        const val FRAMES_IN_FLIGHT = 2
        val FULLSCREEN_QUAD_VERTICES = floatArrayOf(
            -1f, -1f, 0f, 0f, 0f, 1f, 0.2f, 0.6f, 0.9f,
            1f, -1f, 0f, 0f, 0f, 1f, 0.2f, 0.6f, 0.9f,
            1f, 1f, 0f, 0f, 0f, 1f, 0.2f, 0.6f, 0.9f,
            -1f, 1f, 0f, 0f, 0f, 1f, 0.2f, 0.6f, 0.9f,
        )
        val FULLSCREEN_QUAD_INDICES = intArrayOf(0, 1, 2, 0, 2, 3)
    }
}
