/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan

import com.awakekt.awake.asset.shaderpack.LitShadowUniformLayout
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.geometry.generate.generate
import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import com.awakekt.awake.core.math.Lens
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.render.material.PbrChannelMask
import com.awakekt.awake.render.passes.RenderDrawCommand
import com.awakekt.awake.render.passes.ScenePassCompiler
import com.awakekt.awake.render.passes.SceneUpscale
import com.awakekt.awake.render.passes.shadowCascadeUniforms
import com.awakekt.awake.render.passes.uniforms.EnvironmentUniforms
import com.awakekt.awake.render.passes.uniforms.MaterialUniformLayouts
import com.awakekt.awake.render.passes.uniforms.SceneLight
import com.awakekt.awake.render.renderer.SceneUpscaling
import com.awakekt.awake.render.renderer.createMaterial
import com.awakekt.awake.render.texture.PbrTextureSet
import com.awakekt.awake.render.texture.TextureAsset
import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import com.awakekt.awake.vulkan.device.GraphicsDevice
import com.awakekt.awake.vulkan.gen.VulkanDescriptors
import com.awakekt.awake.vulkan.material.Material
import com.awakekt.awake.vulkan.pipeline.DepthOnlyPipeline
import com.awakekt.awake.vulkan.renderer.FrameBlockKind
import com.awakekt.awake.vulkan.renderer.Renderer
import com.awakekt.awake.vulkan.renderer.renderUiToTexture
import com.awakekt.awake.vulkan.texture.DepthTarget
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies Vulkan Wave 1 hot-path optimizations.
 *
 * Covers zero-allocation `DepthOnlyPipeline.writeCascade` via reused `UniformWriter`, shared lazy
 * cascade uniform writes and pre-resolved `depthPipeline` dispatch in `DepthPrePassFeature`,
 * zero-allocation indexed `matchesLastWritten` in `Material` and `FrameUniformBuffers`, and UI
 * pipeline staging from coalesced `uiRuns`.
 */
class VulkanBackendHotPathTest {

    @Test
    fun writeCascadeAllocatesNothingWhenAlternatingMatrices() {
        val graphicsDevice = GraphicsDevice().apply { createHeadless() }
        val depthTarget = DepthTarget(graphicsDevice, layers = 4, arrayed = true, comparison = true)
        val layout = Material.createDescriptorSetLayout(graphicsDevice)
        val pipeline = DepthOnlyPipeline(
            graphicsDevice,
            depthTarget.renderPass,
            layout,
            runBlocking { packShaderPair("shadow_depth") },
            VertexFormat.PositionNormalColor,
            depthTarget.size,
            cascadeCount = 4,
            framesInFlight = 2,
        )
        val matrixA = Mat4().apply { data[12] = 1f }
        val matrixB = Mat4().apply { data[12] = -1f }
        try {
            val reading = readAllocation(unitsPerWindow = UNITS_PER_WINDOW) {
                repeat(UNITS_PER_WINDOW) { step ->
                    pipeline.writeCascade(frameIndex = 0, cascade = 0, viewProjection = if (step % 2 == 0) matrixA else matrixB)
                }
            }
            assertAllocatesNothing(reading, "Vulkan DepthOnlyPipeline.writeCascade")
        } finally {
            pipeline.destroy()
            depthTarget.destroy()
            VulkanDescriptors.vkDestroyDescriptorSetLayout(graphicsDevice.device, layout.handle)
            graphicsDevice.destroy()
        }
    }

    @Test
    fun depthPrePassSharesCascadeWritesSkipsEmptyCascadesAndUsesPreResolvedPipelines() {
        val session = vulkanHeadlessScene(SIZE, SIZE)
        val renderer = session.renderer as Renderer
        val depthPrePass = assertNotNull(renderer.depthPrePassFeature, "headless scene has a shadow depth pre-pass")
        val target = renderer.createRenderTarget(SIZE, SIZE)
        val white = TextureAsset(data = byteArrayOf(-1, -1, -1, -1), width = 1, height = 1)
        val plainMat = renderer.createMaterial(LitShadowUniformLayout)
        val texMat = renderer.createMaterial(texture = white, uniformFloatCount = MaterialUniformLayouts.PbrTextured.total, pbrTextures = null)
        val plainMesh = renderer.createMesh(generate { cube(size = 0.8f) })
        val texMesh = renderer.createMesh(texturedQuad())
        val instancedMesh = renderer.createMesh(texturedQuad())
        try {
            val camera = Lens(eye = Vec3f(0f, 6f, 8f), center = Vec3f.ZERO, fovYRadians = 1f, near = 0.1f, far = 40f)
            val baseLight = SceneLight(direction = Vec3f(0.4f, 1f, 0.3f), color = Vec3f(1f, 1f, 1f))
            val cascades = shadowCascadeUniforms(baseLight, camera, 1f, renderer.clipSpace)
            val light = baseLight.copy(cascades = cascades)
            val activeCascades = cascades.viewProjections.size.toLong()
            val draws = listOf(
                RenderDrawCommand(plainMesh, plainMat, Mat4()),
                RenderDrawCommand(texMesh, texMat, Mat4().apply { data[12] = 1.5f }),
                RenderDrawCommand(instancedMesh, texMat, Mat4().apply { data[12] = -1.5f }),
                RenderDrawCommand(instancedMesh, texMat, Mat4().apply { data[12] = -2.5f }),
            )
            val writesBefore = depthPrePass.cascadeWrites
            val hitsBefore = depthPrePass.preResolvedPipelineHits
            renderer.renderSceneToTexture(target, camera, draws, light)
            val writesAfterPopulated = depthPrePass.cascadeWrites
            val hitsAfterPopulated = depthPrePass.preResolvedPipelineHits

            assertTrue(
                writesAfterPopulated - writesBefore <= activeCascades,
                "shared cascade slots must write at most once per active cascade ($activeCascades), wrote ${writesAfterPopulated - writesBefore}",
            )
            assertTrue(
                hitsAfterPopulated > hitsBefore,
                "shadow depth pass must take the pre-resolved depthPipeline fast path",
            )

            val movedCamera = Lens(eye = Vec3f(4f, 7f, 9f), center = Vec3f(1f, 0f, 0f), fovYRadians = 1f, near = 0.1f, far = 40f)
            val movedLight = baseLight.copy(cascades = shadowCascadeUniforms(baseLight, movedCamera, 1f, renderer.clipSpace))
            renderer.renderSceneToTexture(target, movedCamera, emptyList(), movedLight)
            assertEquals(
                writesAfterPopulated,
                depthPrePass.cascadeWrites,
                "0-draw cascades must not upload cascade uniform matrices",
            )
        } finally {
            plainMesh.destroy()
            texMesh.destroy()
            instancedMesh.destroy()
            plainMat.destroy()
            texMat.destroy()
            target.destroy()
            session.close()
        }
    }

    @Test
    fun materialUniformSlotMatchesLastWrittenAllocatesNothing() {
        val session = vulkanHeadlessScene(SIZE, SIZE)
        val renderer = session.renderer as Renderer
        val material = renderer.createMaterial(LitShadowUniformLayout) as Material
        val payload = FloatArray(LitShadowUniformLayout.total) { it * 0.25f }
        try {
            material.updateUniformBuffer(frameIndex = 0, drawSlotIndex = 0, values = payload, frameBlock = FrameBlockKind.Identity)
            val reading = readAllocation(unitsPerWindow = UNITS_PER_WINDOW) {
                repeat(UNITS_PER_WINDOW) {
                    material.updateUniformBuffer(frameIndex = 0, drawSlotIndex = 0, values = payload, frameBlock = FrameBlockKind.Identity)
                }
            }
            assertAllocatesNothing(reading, "Vulkan Material.UniformSlot.matchesLastWritten")
        } finally {
            material.destroy()
            session.close()
        }
    }

    @Test
    fun uiOffscreenStagingEnsuresRoundedAndTexturedPipelinesFromCoalescedRuns() {
        val session = vulkanHeadlessScene(SIZE, SIZE)
        val renderer = session.renderer as Renderer
        val target = renderer.createRenderTarget(SIZE, SIZE)
        val texture = TextureAsset(data = byteArrayOf(0, -1, 0, -1), width = 1, height = 1)
        val material = renderer.createMaterial(texture = texture)
        try {
            val primitives = listOf(
                UiDrawPrimitive.RoundedQuad(4f, 4f, 24f, 24f, radius = 4f, color = Color(1f, 0f, 0f, 1f)),
                UiDrawPrimitive.Texture(32f, 4f, 24f, 24f, material = material),
            )
            renderer.renderUiToTexture(target, primitives, font = null)
            val pixels = runBlocking { renderer.readPixels(target) }
            val redSample = (16 * SIZE + 16) * 4
            val greenSample = (16 * SIZE + 44) * 4
            assertTrue((pixels.data[redSample].toInt() and 0xFF) > 180, "rounded quad should render red")
            assertTrue((pixels.data[greenSample + 1].toInt() and 0xFF) > 180, "textured quad should render green")
        } finally {
            material.destroy()
            target.destroy()
            session.close()
        }
    }

    @Test
    fun materialPbrChannelMaskAndUpscaleDontCareAndUniformReuse() {
        withPresentableUiRenderer(SIZE, framesInFlight = 2) { renderer ->
            val white = TextureAsset(data = byteArrayOf(-1, -1, -1, -1), width = 1, height = 1)
            val albedoOnly = renderer.createMaterial(texture = white, uniformFloatCount = MaterialUniformLayouts.PbrTextured.total, pbrTextures = null)
            val normalAndEmissive = renderer.createMaterial(
                texture = white,
                uniformFloatCount = MaterialUniformLayouts.PbrTextured.total,
                pbrTextures = PbrTextureSet(normal = white, emissive = white),
            )
            val scaledTarget = renderer.createRenderTarget(SIZE / 2, SIZE / 2)
            try {
                assertEquals(PbrChannelMask.NONE, albedoOnly.pbrChannelMask)
                assertEquals(
                    PbrChannelMask.NORMAL or PbrChannelMask.EMISSIVE,
                    normalAndEmissive.pbrChannelMask,
                )
                for (upscaling in listOf(
                    SceneUpscaling.Off,
                    SceneUpscaling.sharpen(),
                    SceneUpscaling.upscaleAndSharpen(),
                )) {
                    val chain = SceneUpscale.chain(scaledTarget, SIZE, SIZE, upscaling)
                    assertTrue(
                        renderer.imagePassExecutor.overwritesFullTarget(chain),
                        "fullscreen opaque upscale chain ($upscaling) must qualify for DONT_CARE loadOp",
                    )
                }
                renderer.renderScale = 0.5f
                renderer.sceneUpscaling = SceneUpscaling.upscaleAndSharpen()
                val camera = Lens(eye = Vec3f(0f, 2f, 4f), center = Vec3f.ZERO, fovYRadians = 1f, near = 0.1f, far = 20f)
                val light = SceneLight(direction = Vec3f(0.4f, 1f, 0.3f), color = Vec3f(1f, 1f, 1f))
                val passInput = ScenePassCompiler.compile(
                    lens = camera,
                    drawCalls = emptyList(),
                    light = light,
                    environment = EnvironmentUniforms.Default,
                    clipSpace = renderer.clipSpace,
                    aspect = 1f,
                    drawPreparer = renderer.gpuDrawPreparer,
                )
                // Warm every in-flight frame slot, then verify steady frames skip upscale uniform uploads.
                repeat(4) { renderer.draw(passInput) }
                val uploadsAfterWarm = renderer.imagePassExecutor.uniformUploadCount
                repeat(4) { renderer.draw(passInput) }
                assertEquals(
                    uploadsAfterWarm,
                    renderer.imagePassExecutor.uniformUploadCount,
                    "steady scaled frames must skip redundant upscale uniform mapped-memory writes",
                )
            } finally {
                renderer.waitIdle()
                scaledTarget.destroy()
                normalAndEmissive.destroy()
                albedoOnly.destroy()
            }
        }
    }

    private fun texturedQuad(): MeshGeometry = MeshGeometry(
        vertices = floatArrayOf(
            -0.5f, 0f, -0.5f, 0f, 1f, 0f, 1f, 1f, 1f, 0f, 0f,
            0.5f, 0f, -0.5f, 0f, 1f, 0f, 1f, 1f, 1f, 1f, 0f,
            0.5f, 0f, 0.5f, 0f, 1f, 0f, 1f, 1f, 1f, 1f, 1f,
            -0.5f, 0f, 0.5f, 0f, 1f, 0f, 1f, 1f, 1f, 0f, 1f,
        ),
        indices = intArrayOf(0, 1, 2, 2, 3, 0),
        format = VertexFormat.PositionNormalColorUv,
    )

    private companion object {
        const val SIZE = 64
        const val UNITS_PER_WINDOW = 500
    }
}
