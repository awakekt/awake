/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.webgpu

import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.geometry.generate.generate
import com.awakekt.awake.core.graphics2d.BlendMode
import com.awakekt.awake.core.graphics2d.TextureCompositeMode
import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import com.awakekt.awake.core.math.Lens
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.engine.platform.HeadlessSurface
import com.awakekt.awake.render.command.GpuDrawPreparationSource
import com.awakekt.awake.render.imagepass.ImagePassChain
import com.awakekt.awake.render.material.PbrChannelMask
import com.awakekt.awake.render.passes.RenderDrawCommand
import com.awakekt.awake.render.passes.ScenePassCompiler
import com.awakekt.awake.render.passes.SceneUpscale
import com.awakekt.awake.render.passes.shadowCascadeUniforms
import com.awakekt.awake.render.passes.uniforms.EnvironmentUniforms
import com.awakekt.awake.render.passes.uniforms.MaterialUniformLayouts
import com.awakekt.awake.render.passes.uniforms.SceneLight
import com.awakekt.awake.render.passes2d.TexturedPrimitiveRun
import com.awakekt.awake.render.passes2d.UiPipelineKind
import com.awakekt.awake.render.pipeline.MultisampleState
import com.awakekt.awake.render.renderer.RenderStatsCounter
import com.awakekt.awake.render.renderer.SceneUpscaling
import com.awakekt.awake.render.renderer.createMaterial
import com.awakekt.awake.render.texture.PbrTextureSet
import com.awakekt.awake.render.texture.TextureAsset
import com.awakekt.awake.showcase.app.EngineShowcaseRenderPlan
import com.awakekt.awake.webgpu.material.Material
import com.awakekt.awake.webgpu.material.dropDrawGroups
import com.awakekt.awake.webgpu.mesh.SkinnedInstanceBuffer
import com.awakekt.awake.webgpu.pipeline.WebGpuUiRunRecorder
import com.awakekt.awake.webgpu.renderer.Renderer
import com.awakekt.awake.webgpu.renderer.RendererGpuPassExecutor
import com.awakekt.awake.webgpu.renderer.SCENE_DEPTH_STORE_OP
import com.awakekt.awake.webgpu.renderer.createRenderEncoder
import com.awakekt.awake.webgpu.renderer.ensureTextureQuadPipeline
import com.awakekt.awake.webgpu.renderer.ensureUiQuadPipeline
import com.awakekt.awake.webgpu.renderer.sceneColorStoreOp
import com.awakekt.awake.webgpu.renderer.submitRenderCommands
import com.awakekt.awake.webgpu.texture.OffscreenRenderTarget
import io.ygdrasil.webgpu.GPULoadOp
import io.ygdrasil.webgpu.GPUStoreOp
import io.ygdrasil.webgpu.RenderPassColorAttachment
import io.ygdrasil.webgpu.RenderPassDescriptor
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies WebGPU Wave 1 hot-path optimizations.
 *
 * Covers transient depth and MSAA color attachment discard (`GPUStoreOp.Discard`), cached
 * `WebGpuBindGroupHandle` on `Material.drawBindGroups` with eviction on drop/anisotropy/destroy,
 * `WebGpuUiRunRecorder` redundant `setPipeline` elision and reset across image passes, and shared
 * lazy cascade uniform uploads with pre-resolved `depthPipeline` dispatch in `DepthPrePassFeature`.
 */
class WebGpuBackendHotPathTest {

    @Test
    fun sceneAttachmentStoreOpsDiscardTransientDepthAndResolvedMsaaColor() {
        assertEquals(GPUStoreOp.Discard, SCENE_DEPTH_STORE_OP, "scene depth is transient and never read post-pass")
        assertEquals(GPUStoreOp.Discard, sceneColorStoreOp(hasResolveTarget = true), "MSAA color is discarded after resolve")
        assertEquals(GPUStoreOp.Store, sceneColorStoreOp(hasResolveTarget = false), "single-sample color must be stored")
    }

    @Test
    fun msaa4xScenePassResolvesGeometryCleanlyWithDiscardStoreOps() = runBlocking {
        val plan = EngineShowcaseRenderPlan.copy(multisample = MultisampleState(MSAA_SAMPLES))
        webGpuHeadlessPlan(plan, surface = HeadlessSurface(SIZE, SIZE)).use { session ->
            val renderer = session.renderer
            val target = renderer.createRenderTarget(SIZE, SIZE)
            val mesh = renderer.createMesh(generate { cube(size = 1.4f) })
            val material = renderer.createMaterial(uniformFloatCount = MaterialUniformLayouts.LitShadow.total)
            try {
                val camera = Lens(eye = Vec3f(0f, 0f, 3.2f), center = Vec3f.ZERO, fovYRadians = 1f, near = 0.1f, far = 20f)
                val light = SceneLight(direction = Vec3f(0.3f, 0.8f, 1f), color = Vec3f(1f, 0.2f, 0.2f))
                renderer.renderSceneToTexture(target, camera, listOf(RenderDrawCommand(mesh, material, Mat4())), light)
                val pixels = renderer.readPixels(target)
                val centerIndex = ((SIZE / 2) * SIZE + (SIZE / 2)) * 4
                val red = pixels.data[centerIndex].toInt() and 0xFF
                val green = pixels.data[centerIndex + 1].toInt() and 0xFF
                assertTrue(red > 100 && red > green, "resolved MSAA center pixel should show the lit red cube (r=$red, g=$green)")
            } finally {
                renderer.waitIdle()
                mesh.destroy()
                material.destroy()
                target.destroy()
            }
        }
    }

    @Test
    fun texturedDrawCachesBindGroupHandleAndEvictsOnDropAnisotropyAndDestroy() = webGpuHeadlessScene().use { session ->
        val renderer = session.renderer as Renderer
        val texture = TextureAsset(data = ByteArray(4 * 4 * 4) { -1 }, width = 4, height = 4)
        val material = renderer.createMaterial(
            texture = texture,
            uniformFloatCount = MaterialUniformLayouts.PbrTextured.total,
            pbrTextures = null,
        ) as Material
        val mesh = renderer.createMesh(texturedQuad())
        val target = renderer.createRenderTarget(SIZE, SIZE)
        try {
            val camera = Lens(eye = Vec3f(0f, 2f, 4f), center = Vec3f.ZERO, fovYRadians = 1f, near = 0.1f, far = 20f)
            val draw = listOf(RenderDrawCommand(mesh, material, Mat4()))
            val preparer = (renderer as GpuDrawPreparationSource).gpuDrawPreparer

            val first = ScenePassCompiler.compile(camera, draw, clipSpace = renderer.clipSpace, aspect = 1f, drawPreparer = preparer)
            val second = ScenePassCompiler.compile(camera, draw, clipSpace = renderer.clipSpace, aspect = 1f, drawPreparer = preparer)
            renderer.renderToTexture(target, second)

            val firstBinding = first.resolvedOpaqueDraws.single().materialBinding
            val secondBinding = second.resolvedOpaqueDraws.single().materialBinding
            assertSame(firstBinding, secondBinding, "repeated textured draw must reuse cached WebGpuBindGroupHandle")
            assertEquals(1L, material.drawGroupsCreated, "only one draw bind group should be created")
            assertTrue(material.drawBindGroups.isNotEmpty(), "drawBindGroups should retain the active slot handle")

            val pipeline = material.drawBindGroups.keys.single()
            val buffer = material.drawBindGroups.getValue(pipeline).keys.single()
            material.dropDrawGroups(buffer)
            assertTrue(material.drawBindGroups.isEmpty(), "dropDrawGroups must evict the buffer and prune empty pipeline map")

            // Re-populate, then verify anisotropy change invalidates cached bind groups and handles cleanly.
            val third = ScenePassCompiler.compile(camera, draw, clipSpace = renderer.clipSpace, aspect = 1f, drawPreparer = preparer)
            val handleBeforeAniso = third.resolvedOpaqueDraws.single().materialBinding
            val nextAniso = if (renderer.maxAnisotropy == 1) 4 else 1
            renderer.maxAnisotropy = nextAniso
            val fourth = ScenePassCompiler.compile(camera, draw, clipSpace = renderer.clipSpace, aspect = 1f, drawPreparer = preparer)
            renderer.renderToTexture(target, fourth)
            assertNotSame(handleBeforeAniso, fourth.resolvedOpaqueDraws.single().materialBinding, "sampler rebuild must replace cached handle")
            assertTrue(material.samplerRebuilds >= 1)
        } finally {
            renderer.waitIdle()
            mesh.destroy()
            material.destroy()
            assertTrue(material.drawBindGroups.isEmpty(), "destroy must clear drawBindGroups")
            assertTrue(material.bindGroupHandles.isEmpty(), "destroy must clear bindGroupHandles")
            target.destroy()
        }
    }

    @Test
    fun uiRunRecorderElidesRedundantTexturePipelineBindsAndResetsOnImagePass() = webGpuHeadlessScene().use { session ->
        val renderer = session.renderer as Renderer
        val target = renderer.createRenderTarget(SIZE, SIZE) as OffscreenRenderTarget
        val texture = TextureAsset(data = byteArrayOf(-1, -1, -1, -1), width = 1, height = 1)
        val materialA = renderer.createMaterial(texture = texture) as Material
        val materialB = renderer.createMaterial(texture = texture) as Material
        try {
            val quadPipeline = prepareUiTexturePipelines(renderer)
            val runA = texturedUiRun(materialA, BlendMode.SourceOver)
            val runB = texturedUiRun(materialB, BlendMode.SourceOver)
            val runPlus = texturedUiRun(materialA, BlendMode.Plus)
            val encoder = renderer.createRenderEncoder()
            val activePass = encoder.beginRenderPass(clearColorPassDescriptor(target))
            val recorder = WebGpuUiRunRecorder(
                encoder = activePass,
                quad = quadPipeline,
                roundedQuad = null,
                glyph = null,
                textures = renderer.uiTextureRenderPipelines,
                textureMeshForPrimitive = renderer::textureMeshForPrimitive,
                executeImagePass = { activePass },
                stats = RenderStatsCounter(),
            )
            recorder.bindPipeline(UiPipelineKind.Texture)
            recorder.drawTexturePrimitive(runA, 0)
            recorder.drawTexturePrimitive(runB, 1)
            recorder.drawTexturePrimitive(runA, 2)
            recorder.drawTexturePrimitive(runB, 3)
            assertEquals(1, recorder.pipelineBinds, "4 consecutive textures with identical compositeMode bind the pipeline once")

            recorder.drawTexturePrimitive(runPlus, 4)
            assertEquals(2, recorder.pipelineBinds, "switching compositeMode binds the new texture pipeline")

            recorder.executeImagePass(ImagePassChain.Empty, hasMoreImagePasses = false)
            recorder.drawTexturePrimitive(runPlus, 5)
            assertEquals(3, recorder.pipelineBinds, "executeImagePass resets boundPipeline so the resumed pass rebinds")

            activePass.end()
            renderer.submitRenderCommands(encoder)
        } finally {
            renderer.waitIdle()
            materialA.destroy()
            materialB.destroy()
            target.destroy()
        }
    }

    private fun prepareUiTexturePipelines(renderer: Renderer) = renderer.run {
        ensureUiQuadPipeline()
        ensureTextureQuadPipeline(TextureCompositeMode(BlendMode.SourceOver, premultiplied = false))
        ensureTextureQuadPipeline(TextureCompositeMode(BlendMode.Plus, premultiplied = false))
        val quadPipeline = requireNotNull(uiRenderPipeline)
        quadPipeline.writeScreenSize(SIZE.toFloat(), SIZE.toFloat())
        uiTextureRenderPipelines.values.forEach { it.writeScreenSize(SIZE.toFloat(), SIZE.toFloat()) }
        quadPipeline
    }

    private fun texturedUiRun(material: Material, blendMode: BlendMode) = TexturedPrimitiveRun(
        texture = material,
        vertices = floatArrayOf(
            0f, 0f, 1f, 1f, 1f, 1f, 0f, 0f,
            8f, 0f, 1f, 1f, 1f, 1f, 1f, 0f,
            8f, 8f, 1f, 1f, 1f, 1f, 1f, 1f,
            0f, 8f, 1f, 1f, 1f, 1f, 0f, 1f,
        ),
        indices = intArrayOf(0, 1, 2, 2, 3, 0),
        blendMode = blendMode,
        premultiplied = false,
    )

    private fun clearColorPassDescriptor(target: OffscreenRenderTarget) = RenderPassDescriptor(
        colorAttachments = listOf(
            RenderPassColorAttachment(
                view = target.colorView,
                loadOp = GPULoadOp.Clear,
                clearValue = io.ygdrasil.webgpu.Color(0.0, 0.0, 0.0, 0.0),
                storeOp = GPUStoreOp.Store,
            ),
        ),
    )

    @Test
    fun depthPrePassSharesCascadeWritesSkipsEmptyCascadesAndUsesPreResolvedPipelines() = webGpuHeadlessScene().use { session ->
        val renderer = session.renderer as Renderer
        val depthPrePass = assertNotNull(renderer.depthPrePass, "headless scene has a shadow depth pre-pass")
        val target = renderer.createRenderTarget(SIZE, SIZE)
        val white = TextureAsset(data = byteArrayOf(-1, -1, -1, -1), width = 1, height = 1)
        val plainMat = renderer.createMaterial(uniformFloatCount = MaterialUniformLayouts.LitShadow.total)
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
                "shared cascade buffers must write at most once per active cascade ($activeCascades), wrote ${writesAfterPopulated - writesBefore}",
            )
            assertTrue(
                hitsAfterPopulated > hitsBefore,
                "shadow depth pass must take the pre-resolved depthPipeline fast path",
            )

            // Move the camera/light so cascade matrices differ, but submit 0 draws: 0 cascade uploads should occur.
            val movedCamera = Lens(eye = Vec3f(4f, 7f, 9f), center = Vec3f(1f, 0f, 0f), fovYRadians = 1f, near = 0.1f, far = 40f)
            val movedLight = baseLight.copy(cascades = shadowCascadeUniforms(baseLight, movedCamera, 1f, renderer.clipSpace))
            renderer.renderSceneToTexture(target, movedCamera, emptyList(), movedLight)
            assertEquals(
                writesAfterPopulated,
                depthPrePass.cascadeWrites,
                "0-draw cascades must not upload cascade uniform matrices",
            )
        } finally {
            renderer.waitIdle()
            plainMesh.destroy()
            texMesh.destroy()
            instancedMesh.destroy()
            plainMat.destroy()
            texMat.destroy()
            target.destroy()
        }
    }

    @Test
    fun materialPbrChannelMaskAndSkinnedInstanceBufferRevisionReuse() = webGpuHeadlessScene().use { session ->
        val renderer = session.renderer as Renderer
        val white = TextureAsset(data = byteArrayOf(-1, -1, -1, -1), width = 1, height = 1)
        val albedoOnly = renderer.createMaterial(texture = white, uniformFloatCount = MaterialUniformLayouts.PbrTextured.total, pbrTextures = null)
        val mrAndOcclusion = renderer.createMaterial(
            texture = white,
            uniformFloatCount = MaterialUniformLayouts.PbrTextured.total,
            pbrTextures = PbrTextureSet(metallicRoughness = white, occlusion = white),
        )
        val skinnedBuffer = SkinnedInstanceBuffer(renderer.graphicsDevice, maxInstances = 4)
        try {
            assertEquals(PbrChannelMask.NONE, albedoOnly.pbrChannelMask)
            assertEquals(
                PbrChannelMask.METALLIC_ROUGHNESS or PbrChannelMask.OCCLUSION,
                mrAndOcclusion.pbrChannelMask,
            )
            val poseA = FloatArray(32).also { Mat4().data.copyInto(it, 0); Mat4().data.copyInto(it, 16) }
            val poseB = FloatArray(32).also { Mat4().data.copyInto(it, 0); Mat4().data.copyInto(it, 16) }
            val revisions = longArrayOf(5L, 6L)

            skinnedBuffer.update(listOf(poseA, poseB), null, revisions, revisionOffset = 0)
            assertEquals(2L, skinnedBuffer.uploads, "first frame uploads palettes and default tints")
            assertEquals(2L, skinnedBuffer.slotUploads, "first frame writes both slots")

            poseA[12] = 0.5f
            skinnedBuffer.update(listOf(poseA, poseB), null, revisions, revisionOffset = 0)
            assertEquals(2L, skinnedBuffer.uploads, "unchanged revisions skip palette upload")
            assertEquals(2L, skinnedBuffer.slotUploads, "unchanged revisions write zero slots")

            revisions[1] = 7L
            poseB[13] = 1.25f
            skinnedBuffer.update(listOf(poseA, poseB), null, revisions, revisionOffset = 0)
            assertEquals(3L, skinnedBuffer.uploads, "single dirty revision triggers one batch upload")
            assertEquals(3L, skinnedBuffer.slotUploads, "only slot 1 writes to GPU queue")
        } finally {
            renderer.waitIdle()
            skinnedBuffer.destroy()
            mrAndOcclusion.destroy()
            albedoOnly.destroy()
        }
    }

    @Test
    fun scaledFrameMergesUpscaleAndUiAndSkipsRedundantWrites() = runBlocking {
        val engine = HeadlessWebGpuEngine(plan = EngineShowcaseRenderPlan)
        val renderer = engine.boot(HeadlessSurface(SIZE, SIZE)) as Renderer
        val texture = TextureAsset(data = byteArrayOf(0, -1, 0, -1), width = 1, height = 1)
        val liveMat = renderer.createMaterial(texture = texture) as Material
        val scaledTarget = renderer.createRenderTarget(SIZE / 2, SIZE / 2)
        try {
            for (upscaling in listOf(SceneUpscaling.Off, SceneUpscaling.sharpen(), SceneUpscaling.upscaleAndSharpen())) {
                val chain = SceneUpscale.chain(scaledTarget, SIZE, SIZE, upscaling)
                assertTrue(renderer.imagePassExecutor.drawsOnlyOnActiveTarget(chain), "upscale ($upscaling) draws on active target")
            }
            renderer.renderScale = 0.5f
            renderer.sceneUpscaling = SceneUpscaling.upscaleAndSharpen()
            val passInput = compileEmptyPassInput(renderer)
            val uiPrimitives = listOf(
                UiDrawPrimitive.Quad(4f, 4f, 20f, 20f, Color(1f, 0f, 0f, 1f)),
                UiDrawPrimitive.Texture(28f, 4f, 20f, 20f, material = liveMat),
            )
            val executor = renderer.gpuPassExecutor as RendererGpuPassExecutor
            renderer.draw(passInput)
            engine.present()
            renderer.draw(passInput)
            engine.present()
            val passesWithoutUi = renderer.frameRenderPasses
            assertTrue(passesWithoutUi > 0, "WebGPU must report frameRenderPasses for steady frames")

            renderer.drawUi(uiPrimitives)
            renderer.draw(passInput)
            engine.present()
            val mergedAfterFirst = executor.mergedUpscaleUiPasses
            val quadPipeline = assertNotNull(renderer.uiRenderPipeline)
            val screenWritesAfterFirst = quadPipeline.screenSizeWrites
            val upscaleUploadsAfterFirst = renderer.imagePassExecutor.uniformUploadCount
            assertTrue(mergedAfterFirst >= 1L, "scaled frame with UI must use the merged single-pass upscale+UI path")
            assertEquals(passesWithoutUi, renderer.frameRenderPasses, "UI overlay on scaled frame adds zero extra render passes")

            repeat(4) { step ->
                renderer.drawUi(uiPrimitives)
                renderer.draw(passInput)
                if (step < 3) engine.present()
            }
            assertEquals(mergedAfterFirst + 4L, executor.mergedUpscaleUiPasses, "steady scaled frames use merged pass")
            assertEquals(passesWithoutUi, renderer.frameRenderPasses, "steady scaled frames with UI add zero extra passes")
            assertEquals(screenWritesAfterFirst, quadPipeline.screenSizeWrites, "steady frames skip screen-size writes")
            assertEquals(upscaleUploadsAfterFirst, renderer.imagePassExecutor.uniformUploadCount, "steady frames skip upscale UBO writes")

            assertMergedUiPixels(renderer.readPresentedPixels())
            engine.present()
        } finally {
            renderer.waitIdle()
            scaledTarget.destroy()
            liveMat.destroy()
            engine.destroy()
        }
    }

    private fun compileEmptyPassInput(renderer: Renderer) = ScenePassCompiler.compile(
        lens = Lens(eye = Vec3f(0f, 2f, 4f), center = Vec3f.ZERO, fovYRadians = 1f, near = 0.1f, far = 20f),
        drawCalls = emptyList(),
        light = SceneLight(direction = Vec3f(0.4f, 1f, 0.3f), color = Vec3f(1f, 1f, 1f)),
        environment = EnvironmentUniforms.Default,
        clipSpace = renderer.clipSpace,
        aspect = 1f,
        drawPreparer = renderer.gpuDrawPreparer,
    )

    private fun assertMergedUiPixels(pixels: TextureAsset) {
        val redIdx = (12 * pixels.width + 12) * 4
        val greenIdx = (12 * pixels.width + 36) * 4
        val r = pixels.data[redIdx].toInt() and 0xFF
        val g = pixels.data[redIdx + 1].toInt() and 0xFF
        val b = pixels.data[redIdx + 2].toInt() and 0xFF
        val a = pixels.data[redIdx + 3].toInt() and 0xFF
        val tg = pixels.data[greenIdx + 1].toInt() and 0xFF
        assertTrue(r > 180, "merged pass must draw UI quad (size=${pixels.width}x${pixels.height} rgba=$r,$g,$b,$a)")
        assertTrue(tg > 180, "merged pass must draw textured UI quad (size=${pixels.width}x${pixels.height} g=$tg)")
    }

    @Test
    fun uiPipelineBindGroupForFastPathReusesLiveAndPrunesRetiredOnMiss() = webGpuHeadlessScene().use { session ->
        val renderer = session.renderer as Renderer
        val texture = TextureAsset(data = byteArrayOf(0, -1, 0, -1), width = 1, height = 1)
        val liveMat = renderer.createMaterial(texture = texture) as Material
        val retiredMat = renderer.createMaterial(texture = texture) as Material
        val replacementMat = renderer.createMaterial(texture = texture) as Material
        try {
            prepareUiTexturePipelines(renderer)
            val texPipeline = assertNotNull(renderer.uiTextureRenderPipelines[TextureCompositeMode(BlendMode.SourceOver, false)])
            val liveGroupA = texPipeline.bindGroupFor(liveMat)
            val liveGroupB = texPipeline.bindGroupFor(liveMat)
            assertSame(liveGroupA, liveGroupB, "cached live UI material must return the same bind group")

            texPipeline.bindGroupFor(retiredMat)
            assertEquals(2, texPipeline.materialBindGroupCount)
            retiredMat.destroy()
            texPipeline.bindGroupFor(replacementMat)
            assertEquals(2, texPipeline.materialBindGroupCount, "cache miss must prune destroyed materials")
        } finally {
            renderer.waitIdle()
            liveMat.destroy()
            retiredMat.destroy()
            replacementMat.destroy()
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
        const val MSAA_SAMPLES = 4
    }
}
