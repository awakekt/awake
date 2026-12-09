/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.parity

import com.awakekt.awake.asset.shaderpack.LitShadowUniformLayout
import com.awakekt.awake.asset.shaderpack.PackShaderSets
import com.awakekt.awake.asset.shaderpack.forMobileSimpleLit
import com.awakekt.awake.asset.shaders.RenderPlan
import com.awakekt.awake.asset.shaders.ScenePipeline
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.math.Lens
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.engine.platform.HeadlessSurface
import com.awakekt.awake.engine.platform.dsl.AppSpecBuilder
import com.awakekt.awake.render.command.GpuDrawPreparationSource
import com.awakekt.awake.render.command.GpuDrawPreparer
import com.awakekt.awake.render.passes.RenderDrawCommand
import com.awakekt.awake.render.passes.ScenePassCompiler
import com.awakekt.awake.render.passes.directionalShadowBox
import com.awakekt.awake.render.passes.uniforms.EnvironmentUniforms
import com.awakekt.awake.render.passes.uniforms.SceneLight
import com.awakekt.awake.render.passes.uniforms.skinnedMaterialFloats
import com.awakekt.awake.render.pipeline.AlphaMode
import com.awakekt.awake.render.pipeline.CullMode
import com.awakekt.awake.render.pipeline.DepthCasterKind
import com.awakekt.awake.render.pipeline.DepthRenderKey
import com.awakekt.awake.render.pipeline.PipelineKey
import com.awakekt.awake.render.pipeline.PipelineVariant
import com.awakekt.awake.render.renderer.Renderer
import com.awakekt.awake.render.renderer.SkinnedUniformLayout
import com.awakekt.awake.render.renderer.createMaterial
import com.awakekt.awake.render.testing.HeadlessRenderSession
import com.awakekt.awake.render.texture.TextureAsset
import com.awakekt.awake.vulkan.application.VulkanEngine
import com.awakekt.awake.webgpu.webGpuHeadlessPlan
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * End-to-end headless Vulkan + WebGPU visual and draw-count parity verification for textured
 * `VertexFormat.PositionNormalColorUvSkin` skinned-instanced rendering across:
 * 1. Full PBR (`PackShaderSets.SkinnedInstancedTextured` + `SkinnedInstancedTexturedShadowDepth`).
 * 2. Lean mobile SimpleLit (`RenderPlan.forMobileSimpleLit()` -> `SkinnedInstancedTexturedSimpleLit`).
 * 3. Masked/cutout shadow casters (`SkinnedInstancedMaskedTexturedShadowDepth`).
 *
 * Negative controls (verified on both backends):
 * - Disabling `canInstanceSkinned` emits 4 separate color draws and 4 separate shadow draws instead
 *   of 1 instanced color draw and 1 instanced shadow draw, while rendering pixel-identically.
 * - Zeroing joint palettes collapses all 4 skinned instances and removes their cast shadows.
 * - Masked cutout casters cast shadows strictly under their opaque texels (neither a solid card
 *   nor an empty shadow map).
 */
class TexturedSkinnedInstancingParityTest {

    @Test
    fun vulkanAndWebGpuFoldTexturedSkinnedPbrToOneColorAndOneShadowDrawWithPixelParity() = runBlocking {
        val vulkanFrame = runPbrParity(HeadlessUiBackend.Vulkan, mobileSimpleLit = false)
        val webGpuFrame = runPbrParity(HeadlessUiBackend.WebGpu, mobileSimpleLit = false)
        val maxCrossBackendDiff = maxChannelDiff(vulkanFrame, webGpuFrame)
        println("textured skinned-instanced PBR Vulkan vs WebGPU maxDiff=$maxCrossBackendDiff")
        assertTrue(
            maxCrossBackendDiff <= CROSS_BACKEND_TOLERANCE,
            "Vulkan and WebGPU textured skinned-instanced PBR frames diverged: maxChannelDiff=$maxCrossBackendDiff",
        )
    }

    @Test
    fun vulkanAndWebGpuFoldTexturedSkinnedSimpleLitToOneColorAndOneShadowDrawWithPixelParity() = runBlocking {
        val vulkanFrame = runPbrParity(HeadlessUiBackend.Vulkan, mobileSimpleLit = true)
        val webGpuFrame = runPbrParity(HeadlessUiBackend.WebGpu, mobileSimpleLit = true)
        val maxCrossBackendDiff = maxChannelDiff(vulkanFrame, webGpuFrame)
        println("textured skinned-instanced SimpleLit Vulkan vs WebGPU maxDiff=$maxCrossBackendDiff")
        assertTrue(
            maxCrossBackendDiff <= CROSS_BACKEND_TOLERANCE,
            "Vulkan and WebGPU textured skinned-instanced SimpleLit frames diverged: maxChannelDiff=$maxCrossBackendDiff",
        )
    }

    @Test
    fun vulkanAndWebGpuCastMaskedTexturedSkinnedInstancedCutoutShadows() = runBlocking {
        for (backend in listOf(HeadlessUiBackend.Vulkan, HeadlessUiBackend.WebGpu)) {
            verifyMaskedCutoutShadow(backend)
        }
    }

    @Test
    fun vulkanAndWebGpuFoldUnlitOpaqueTexturedSkinnedToOneColorAndOneShadowDrawWithPixelParity() = runBlocking {
        val vulkanFrame = runUnlitOpaqueParity(HeadlessUiBackend.Vulkan)
        val webGpuFrame = runUnlitOpaqueParity(HeadlessUiBackend.WebGpu)
        val maxCrossBackendDiff = maxChannelDiff(vulkanFrame, webGpuFrame)
        println("unlit opaque textured skinned-instanced Vulkan vs WebGPU maxDiff=$maxCrossBackendDiff")
        assertTrue(
            maxCrossBackendDiff <= CROSS_BACKEND_TOLERANCE,
            "Vulkan and WebGPU unlit opaque textured skinned-instanced frames diverged: maxChannelDiff=$maxCrossBackendDiff",
        )
    }

    @Test
    fun vulkanAndWebGpuFoldUnlitMaskedTexturedSkinnedWithColorAndShadowCutoutParity() = runBlocking {
        val vulkanFrame = runUnlitMaskedParity(HeadlessUiBackend.Vulkan)
        val webGpuFrame = runUnlitMaskedParity(HeadlessUiBackend.WebGpu)
        val maxCrossBackendDiff = maxChannelDiff(vulkanFrame, webGpuFrame)
        println("unlit masked textured skinned-instanced Vulkan vs WebGPU maxDiff=$maxCrossBackendDiff")
        assertTrue(
            maxCrossBackendDiff <= CROSS_BACKEND_TOLERANCE,
            "Vulkan and WebGPU unlit masked textured skinned-instanced frames diverged: maxChannelDiff=$maxCrossBackendDiff",
        )
    }

    private suspend fun runPbrParity(backend: HeadlessUiBackend, mobileSimpleLit: Boolean): ByteArray {
        val basePlan = texturedSkinnedPlan()
        val plan = if (mobileSimpleLit) basePlan.forMobileSimpleLit() else basePlan
        val tier = if (mobileSimpleLit) "SimpleLit" else "PBR"
        return open(backend, plan).use { session ->
            val renderer = session.renderer
            val target = renderer.createRenderTarget(SIZE, SIZE)
            val groundMesh = renderer.createMesh(plane(GROUND_HALF, y = 0f))
            val groundMaterial = renderer.createMaterial(LitShadowUniformLayout)
            val actorMesh = renderer.createMesh(texturedSkinnedQuad())
            val actorMaterial = renderer.createMaterial(SkinnedUniformLayout, texture = patternedTexture())
            try {
                val preparer = assertNotNull((renderer as GpuDrawPreparationSource).gpuDrawPreparer)
                assertTrue(
                    preparer.canInstanceSkinned(VertexFormat.PositionNormalColorUvSkin, CullMode.None),
                    "$backend ($tier): backend must report canInstanceSkinned for PositionNormalColorUvSkin",
                )
                val label = "$backend ($tier)"
                val lens = sceneLens()
                val sun = shadowedSun(SUN_DIR, renderer)
                val ground = RenderDrawCommand(groundMesh, groundMaterial)
                val allDraws = listOf(ground) + actorDraws(actorMesh, actorMaterial)

                val instancedPacket = compileShadowed(renderer, lens, sun, allDraws, preparer)
                assertFoldedSkinnedPacket(instancedPacket, label)
                val instancedPixels = renderPixels(renderer, target, instancedPacket)

                val singlePacket = compileShadowed(renderer, lens, sun, allDraws, NonInstancedSkinnedPreparer(preparer))
                assertSingleSkinnedPacket(singlePacket, label)
                val singlePixels = renderPixels(renderer, target, singlePacket)
                assertPixelParity(label, instancedPixels, singlePixels)

                val collapsedDraws = listOf(ground) + actorDraws(actorMesh, actorMaterial, zeroPalettes = true)
                val collapsedPixels = renderPixels(renderer, target, compileShadowed(renderer, lens, sun, collapsedDraws, preparer))
                assertCollapsedDiffers(label, instancedPixels, collapsedPixels)
                instancedPixels
            } finally {
                renderer.waitIdle()
                groundMesh.destroy()
                groundMaterial.destroy()
                actorMesh.destroy()
                actorMaterial.destroy()
                target.destroy()
            }
        }
    }

    private suspend fun runUnlitOpaqueParity(backend: HeadlessUiBackend): ByteArray {
        val label = "$backend (unlit opaque)"
        return open(backend, texturedSkinnedPlan()).use { session ->
            val renderer = session.renderer
            val target = renderer.createRenderTarget(SIZE, SIZE)
            val groundMesh = renderer.createMesh(plane(GROUND_HALF, y = 0f))
            val groundMaterial = renderer.createMaterial(LitShadowUniformLayout)
            val actorMesh = renderer.createMesh(texturedSkinnedQuad())
            val actorMaterial = renderer.createMaterial(SkinnedUniformLayout, texture = patternedTexture())
            try {
                val preparer = assertNotNull((renderer as GpuDrawPreparationSource).gpuDrawPreparer)
                val lens = sceneLens()
                val sun = shadowedSun(SUN_DIR, renderer)
                val ground = RenderDrawCommand(groundMesh, groundMaterial)
                val unlitDraws = listOf(ground) + actorDraws(actorMesh, actorMaterial, unlit = true)

                val instancedPacket = compileShadowed(renderer, lens, sun, unlitDraws, preparer)
                assertFoldedSkinnedPacket(instancedPacket, label, expectedAlphaMode = AlphaMode.Opaque)
                val instancedPixels = renderPixels(renderer, target, instancedPacket)

                val singlePacket = compileShadowed(renderer, lens, sun, unlitDraws, NonInstancedSkinnedPreparer(preparer))
                assertSingleSkinnedPacket(singlePacket, label)
                val singlePixels = renderPixels(renderer, target, singlePacket)
                assertPixelParity(label, instancedPixels, singlePixels)

                val litDraws = listOf(ground) + actorDraws(actorMesh, actorMaterial, unlit = false)
                val litPixels = renderPixels(renderer, target, compileShadowed(renderer, lens, sun, litDraws, preparer))
                val litVsUnlitDiff = countDifferingPixels(instancedPixels, litPixels, tolerance = 12)
                assertTrue(
                    litVsUnlitDiff > 100,
                    "$label: unlit skinned-instanced crowd must visually differ from lit crowd (changedPixels=$litVsUnlitDiff)",
                )
                instancedPixels
            } finally {
                renderer.waitIdle()
                groundMesh.destroy()
                groundMaterial.destroy()
                actorMesh.destroy()
                actorMaterial.destroy()
                target.destroy()
            }
        }
    }

    private suspend fun runUnlitMaskedParity(backend: HeadlessUiBackend): ByteArray {
        val label = "$backend (unlit masked)"
        return open(backend, texturedSkinnedPlan()).use { session ->
            val renderer = session.renderer
            val target = renderer.createRenderTarget(SIZE, SIZE)
            val groundMesh = renderer.createMesh(plane(GROUND_HALF, y = 0f))
            val groundMaterial = renderer.createMaterial(LitShadowUniformLayout)
            val casterMesh = renderer.createMesh(horizontalTexturedSkinnedQuad(half = 0.65f, y = 1.6f))
            val maskedMaterial = renderer.createMaterial(SkinnedUniformLayout, texture = halfClearTexture())
            try {
                val preparer = assertNotNull((renderer as GpuDrawPreparationSource).gpuDrawPreparer)
                val lens = Lens(eye = Vec3f(0f, 6.2f, 5.2f), center = Vec3f.ZERO, fovYRadians = 0.9f, near = 0.1f, far = 40f)
                val sun = shadowedSun(SUN_DIR, renderer)
                val ground = RenderDrawCommand(groundMesh, groundMaterial)
                val maskedDraws = listOf(ground) + actorDraws(
                    casterMesh,
                    maskedMaterial,
                    unlit = true,
                    alphaMode = AlphaMode.Masked,
                    alphaCutoff = 0.5f,
                    baseY = 0f,
                )

                val instancedPacket = compileShadowed(renderer, lens, sun, maskedDraws, preparer)
                assertFoldedSkinnedPacket(instancedPacket, label, expectedAlphaMode = AlphaMode.Masked)
                val instancedPixels = renderPixels(renderer, target, instancedPacket)

                val singlePacket = compileShadowed(renderer, lens, sun, maskedDraws, NonInstancedSkinnedPreparer(preparer))
                assertSingleSkinnedPacket(singlePacket, label)
                val singlePixels = renderPixels(renderer, target, singlePacket)
                assertPixelParity(label, instancedPixels, singlePixels)

                assertUnlitMaskedControls(
                    label, renderer, target, lens, sun, preparer, ground, casterMesh, maskedMaterial, instancedPixels,
                )
                instancedPixels
            } finally {
                renderer.waitIdle()
                groundMesh.destroy()
                groundMaterial.destroy()
                casterMesh.destroy()
                maskedMaterial.destroy()
                target.destroy()
            }
        }
    }

    private suspend fun assertUnlitMaskedControls(
        label: String,
        renderer: Renderer,
        target: com.awakekt.awake.render.texture.RenderTarget,
        lens: Lens,
        sun: SceneLight,
        preparer: GpuDrawPreparer,
        ground: RenderDrawCommand,
        casterMesh: com.awakekt.awake.render.mesh.Mesh,
        maskedMaterial: com.awakekt.awake.render.material.Material,
        instancedPixels: ByteArray,
    ) {
        val litGroundPixels = renderPixels(renderer, target, compileShadowed(renderer, lens, sun, listOf(ground), preparer))
        val solidDraws = listOf(ground) + actorDraws(
            casterMesh,
            maskedMaterial,
            unlit = true,
            alphaMode = AlphaMode.Opaque,
            alphaCutoff = 0f,
            baseY = 0f,
        )
        val solidPixels = renderPixels(renderer, target, compileShadowed(renderer, lens, sun, solidDraws, preparer))
        val maskedChanged = countDifferingPixels(instancedPixels, litGroundPixels, tolerance = 15)
        val solidChanged = countDifferingPixels(solidPixels, litGroundPixels, tolerance = 15)
        println("$label cutout check: maskedChanged=$maskedChanged solidChanged=$solidChanged")
        assertTrue(maskedChanged > 100, "$label: masked skinned-instanced crowd must render cutouts and cast cutout shadows")
        assertTrue(
            solidChanged > maskedChanged + 100,
            "$label: masked cutouts must discard transparent halves in color & shadow (masked=$maskedChanged, solid=$solidChanged)",
        )

        val litMaskedDraws = listOf(ground) + actorDraws(
            casterMesh,
            maskedMaterial,
            unlit = false,
            alphaMode = AlphaMode.Masked,
            alphaCutoff = 0.5f,
            baseY = 0f,
        )
        val litMaskedPixels = renderPixels(renderer, target, compileShadowed(renderer, lens, sun, litMaskedDraws, preparer))
        val litVsUnlitDiff = countDifferingPixels(instancedPixels, litMaskedPixels, tolerance = 12)
        assertTrue(
            litVsUnlitDiff > 50,
            "$label: unlit masked skinned-instanced crowd must visually differ from lit masked crowd (changedPixels=$litVsUnlitDiff)",
        )
    }

    private fun assertFoldedSkinnedPacket(
        packet: com.awakekt.awake.render.command.GpuPassInput,
        label: String,
        expectedAlphaMode: AlphaMode = AlphaMode.Opaque,
    ) {
        val colorDraws = packet.resolvedOpaqueDraws.filter { it.vertexFormat == VertexFormat.PositionNormalColorUvSkin }
        assertEquals(1, colorDraws.size, "$label: 4 textured skinned meshes must fold into 1 color draw")
        assertEquals(ACTOR_COUNT, colorDraws[0].instances, "$label: folded color draw must carry all $ACTOR_COUNT instances")
        val shadowPass = assertNotNull(packet.prePasses.firstOrNull(), "$label: shadow pre-pass must be scheduled")
        val shadowDraws = shadowPass.resolvedDraws.filter { it.vertexFormat == VertexFormat.PositionNormalColorUvSkin }
        assertEquals(1, shadowDraws.size, "$label: 4 textured skinned casters must fold into 1 shadow draw")
        assertEquals(ACTOR_COUNT, shadowDraws[0].instances, "$label: folded shadow draw must carry all $ACTOR_COUNT instances")
        assertEquals(
            DepthRenderKey(DepthCasterKind.SkinnedInstanced, expectedAlphaMode),
            shadowDraws[0].depthRenderKey,
            "$label: folded caster must carry expected depthRenderKey",
        )
        assertNotNull(shadowDraws[0].depthPipeline, "$label: folded caster must resolve a depth pipeline")
        assertNotNull(shadowDraws[0].depthJointPaletteBinding, "$label: folded caster must bind joint palettes")
    }

    private fun assertSingleSkinnedPacket(packet: com.awakekt.awake.render.command.GpuPassInput, label: String) {
        val colorDraws = packet.resolvedOpaqueDraws.filter { it.vertexFormat == VertexFormat.PositionNormalColorUvSkin }
        val shadowDraws = packet.prePasses.first().resolvedDraws.filter { it.vertexFormat == VertexFormat.PositionNormalColorUvSkin }
        assertEquals(ACTOR_COUNT, colorDraws.size, "$label: uninstanced control must emit $ACTOR_COUNT color draws")
        assertEquals(ACTOR_COUNT, shadowDraws.size, "$label: uninstanced control must emit $ACTOR_COUNT shadow draws")
    }

    private fun assertPixelParity(label: String, instancedPixels: ByteArray, singlePixels: ByteArray) {
        val diff = maxChannelDiff(instancedPixels, singlePixels)
        val differingPixels = countDifferingPixels(instancedPixels, singlePixels, INSTANCED_VS_SINGLE_TOLERANCE)
        println("$label instanced(1) vs single($ACTOR_COUNT): maxChannelDiff=$diff differingPixels=$differingPixels")
        assertTrue(
            diff <= INSTANCED_VS_SINGLE_TOLERANCE,
            "$label: skinned-instanced textured render must match single draws pixel-identically (maxDiff=$diff)",
        )
    }

    private fun assertCollapsedDiffers(label: String, instancedPixels: ByteArray, collapsedPixels: ByteArray) {
        val collapsedDiff = countDifferingPixels(instancedPixels, collapsedPixels, tolerance = 12)
        assertTrue(
            collapsedDiff > 200,
            "$label: collapsing joint palettes must visibly remove posed actors & shadows (changedPixels=$collapsedDiff)",
        )
    }

    private suspend fun verifyMaskedCutoutShadow(backend: HeadlessUiBackend) {
        open(backend, texturedSkinnedPlan()).use { session ->
            val renderer = session.renderer
            val target = renderer.createRenderTarget(SIZE, SIZE)
            val groundMesh = renderer.createMesh(plane(GROUND_HALF, y = 0f))
            val groundMaterial = renderer.createMaterial(LitShadowUniformLayout)
            val casterMesh = renderer.createMesh(horizontalTexturedSkinnedQuad(half = 1.6f, y = 1.8f))
            val maskedMaterial = renderer.createMaterial(SkinnedUniformLayout, texture = halfClearTexture())
            try {
                val preparer = assertNotNull((renderer as GpuDrawPreparationSource).gpuDrawPreparer)
                val lens = Lens(eye = Vec3f(0f, 7f, 4f), center = Vec3f.ZERO, fovYRadians = 0.9f, near = 0.1f, far = 40f)
                val sun = shadowedSun(Vec3f(0f, 1f, 0f), renderer)
                val ground = RenderDrawCommand(groundMesh, groundMaterial)
                val maskedInstanced = RenderDrawCommand(
                    mesh = casterMesh,
                    material = maskedMaterial,
                    alphaMode = AlphaMode.Masked,
                    alphaCutoff = 0.5f,
                    instanceModels = listOf(Mat4().translate(-1.8f, 0f, 0f), Mat4().translate(1.8f, 0f, 0f)),
                    instanceJointPalettes = listOf(palette(0f), palette(0f)),
                )
                val maskedPacket = compileShadowed(renderer, lens, sun, listOf(ground, maskedInstanced), preparer)
                assertMaskedShadowPacket(maskedPacket, backend)

                val maskedPixels = renderPixels(renderer, target, maskedPacket)
                val litGroundPixels = renderPixels(renderer, target, compileShadowed(renderer, lens, sun, listOf(ground), preparer))
                val solidDraws = listOf(ground, maskedInstanced.copy(alphaMode = AlphaMode.Opaque))
                val solidPixels = renderPixels(renderer, target, compileShadowed(renderer, lens, sun, solidDraws, preparer))

                val maskedChanged = countDifferingPixels(maskedPixels, litGroundPixels, tolerance = 15)
                val solidChanged = countDifferingPixels(solidPixels, litGroundPixels, tolerance = 15)
                println("$backend masked skinned-instanced cutout: maskedChanged=$maskedChanged solidChanged=$solidChanged")
                assertTrue(maskedChanged > 100, "$backend: masked skinned-instanced draw must render and cast cutout shadow")
                assertTrue(
                    solidChanged > maskedChanged + 100,
                    "$backend: masked cutout must discard transparent half (maskedChanged=$maskedChanged, solidChanged=$solidChanged)",
                )
            } finally {
                renderer.waitIdle()
                groundMesh.destroy()
                groundMaterial.destroy()
                casterMesh.destroy()
                maskedMaterial.destroy()
                target.destroy()
            }
        }
    }

    private fun assertMaskedShadowPacket(packet: com.awakekt.awake.render.command.GpuPassInput, backend: HeadlessUiBackend) {
        val shadowCasters = packet.prePasses.first().resolvedDraws.filter { it.vertexFormat == VertexFormat.PositionNormalColorUvSkin }
        assertEquals(1, shadowCasters.size, "$backend: masked skinned-instanced casters must emit 1 shadow draw")
        assertEquals(2, shadowCasters[0].instances)
        assertEquals(DepthRenderKey(DepthCasterKind.SkinnedInstanced, AlphaMode.Masked), shadowCasters[0].depthRenderKey)
        assertNotNull(shadowCasters[0].depthPipeline, "$backend: masked skinned-instanced caster must resolve depth pipeline")
    }

    private fun shadowedSun(direction: Vec3f, renderer: Renderer) = SceneLight(
        direction = direction,
        color = Vec3f(1f, 1f, 1f),
        viewProjection = directionalShadowBox(direction, renderer.clipSpace).viewProjection,
    )

    private fun compileShadowed(
        renderer: Renderer,
        lens: Lens,
        sun: SceneLight,
        draws: List<RenderDrawCommand>,
        preparer: GpuDrawPreparer,
    ) = ScenePassCompiler.compile(
        lens = lens,
        drawCalls = draws,
        light = sun,
        environment = EnvironmentUniforms.Default.copy(shadowsEnabled = true),
        clipSpace = renderer.clipSpace,
        aspect = 1f,
        drawPreparer = preparer,
    )

    private suspend fun renderPixels(
        renderer: Renderer,
        target: com.awakekt.awake.render.texture.RenderTarget,
        packet: com.awakekt.awake.render.command.GpuPassInput,
    ): ByteArray {
        renderer.renderToTexture(target, packet)
        return renderer.readPixels(target).data
    }

    private fun actorDraws(
        mesh: com.awakekt.awake.render.mesh.Mesh,
        material: com.awakekt.awake.render.material.Material,
        zeroPalettes: Boolean = false,
        unlit: Boolean = false,
        alphaMode: AlphaMode = AlphaMode.Opaque,
        alphaCutoff: Float = 0f,
        baseY: Float = 1.1f,
    ): List<RenderDrawCommand> {
        val xPositions = floatArrayOf(-2.1f, -0.7f, 0.7f, 2.1f)
        val yJointOffsets = floatArrayOf(-0.25f, 0.35f, -0.15f, 0.45f)
        val tints = listOf(
            Color(1.0f, 0.85f, 0.75f, 1f),
            Color(0.75f, 0.9f, 1.0f, 1f),
            Color(0.8f, 1.0f, 0.8f, 1f),
            Color(1.0f, 0.95f, 0.7f, 1f),
        )
        return List(ACTOR_COUNT) { index ->
            val joints = if (zeroPalettes) FloatArray(32) else palette(yJointOffsets[index])
            RenderDrawCommand(
                mesh = mesh,
                material = material,
                model = Mat4().translate(xPositions[index], baseY, 0f),
                alphaMode = alphaMode,
                alphaCutoff = alphaCutoff,
                extraUniformFloats = skinnedMaterialFloats(
                    palette = joints,
                    baseColorFactor = tints[index],
                    emissiveFactor = Color(0f, 0f, 0f, 0f),
                    unlit = unlit,
                    metallic = 0.2f,
                    roughness = 0.6f,
                ),
            )
        }
    }

    private fun texturedSkinnedPlan(): RenderPlan = RenderPlan(
        primary = ScenePipeline(
            key = PipelineKey.Primary,
            shaders = PackShaderSets.LitShadow,
            vertexFormat = VertexFormat.PositionNormalColor,
        ),
        depthPrePassShaderSet = PackShaderSets.ShadowDepth,
        sceneDepthShaderSet = PackShaderSets.SceneDepth,
        depthPrePassVariants = mapOf(
            DepthCasterKind.Instanced to PackShaderSets.InstancedShadowDepth,
            DepthCasterKind.Skinned to PackShaderSets.SkinnedShadowDepth,
            DepthCasterKind.SkinnedInstanced to PackShaderSets.SkinnedInstancedShadowDepth,
        ),
        depthPrePassKeyedVariants = mapOf(
            DepthRenderKey(DepthCasterKind.Skinned, AlphaMode.Masked) to PackShaderSets.SkinnedMaskedTexturedShadowDepth,
            DepthRenderKey(DepthCasterKind.SkinnedInstanced, AlphaMode.Masked) to
                PackShaderSets.SkinnedInstancedMaskedTexturedShadowDepth,
        ),
        scenePipelines = listOf(
            ScenePipeline(
                key = PipelineKey.Format(VertexFormat.PositionNormalColorUvSkin),
                shaders = PackShaderSets.SkinnedTextured,
                vertexFormat = VertexFormat.PositionNormalColorUvSkin,
                depthShaders = PackShaderSets.SkinnedTexturedShadowDepth,
                buildBackCulled = true,
            ),
            ScenePipeline(
                key = PipelineKey.InstancedFormat(VertexFormat.PositionNormalColorUvSkin),
                shaders = PackShaderSets.SkinnedInstancedTextured,
                vertexFormat = VertexFormat.PositionNormalColorUvSkin,
                variant = PipelineVariant.Instanced,
                depthShaders = PackShaderSets.SkinnedInstancedTexturedShadowDepth,
            ),
        ),
    )

    private suspend fun open(backend: HeadlessUiBackend, plan: RenderPlan): HeadlessRenderSession {
        if (backend == HeadlessUiBackend.WebGpu) return webGpuHeadlessPlan(plan, surface = HeadlessSurface(SIZE, SIZE))
        val ready = CompletableDeferred<Renderer>()
        val app = AppSpecBuilder().apply { ready { ready.complete(it) } }.build().createLifecycle()
        val engine = VulkanEngine(app, plan)
        engine.create(HeadlessSurface(SIZE, SIZE))
        val renderer = withTimeout(30_000) { ready.await() }
        return object : HeadlessRenderSession {
            override val renderer = renderer
            override fun close() = engine.dispose()
        }
    }

    private fun sceneLens() = Lens(
        eye = Vec3f(0f, 3.2f, 7.2f),
        center = Vec3f(0f, 0.8f, 0f),
        fovYRadians = 0.85f,
        near = 0.1f,
        far = 40f,
    )

    private fun palette(yOffset: Float): FloatArray = Mat4().data + Mat4().translate(0f, yOffset, 0f).data

    /** Vertical UV-mapped quad bound 100% to joint 1 so palette stride and UV orientation are exercised. */
    private fun texturedSkinnedQuad() = MeshGeometry(
        floatArrayOf(
            -0.45f, -0.45f, 0f, 0f, 0.25f, 0.968f, 1f, 1f, 1f, 0f, 0f, 0f, Float.fromBits(1), 0f, 0f, 0f, 1f, 0f, 0f,
            0.45f, -0.45f, 0f, 0f, 0.25f, 0.968f, 1f, 1f, 1f, 1f, 0f, 0f, Float.fromBits(1), 0f, 0f, 0f, 1f, 0f, 0f,
            0.45f, 0.45f, 0f, 0f, 0.25f, 0.968f, 1f, 1f, 1f, 1f, 1f, 0f, Float.fromBits(1), 0f, 0f, 0f, 1f, 0f, 0f,
            -0.45f, 0.45f, 0f, 0f, 0.25f, 0.968f, 1f, 1f, 1f, 0f, 1f, 0f, Float.fromBits(1), 0f, 0f, 0f, 1f, 0f, 0f,
        ),
        intArrayOf(0, 1, 2, 2, 3, 0),
        VertexFormat.PositionNormalColorUvSkin,
    )

    /** Horizontal UV-mapped quad bound 100% to joint 1 for overhead cutout shadow testing. */
    private fun horizontalTexturedSkinnedQuad(half: Float, y: Float) = MeshGeometry(
        floatArrayOf(
            -half, y, -half, 0f, 1f, 0f, 1f, 1f, 1f, 0f, 0f, 0f, Float.fromBits(1), 0f, 0f, 0f, 1f, 0f, 0f,
            half, y, -half, 0f, 1f, 0f, 1f, 1f, 1f, 1f, 0f, 0f, Float.fromBits(1), 0f, 0f, 0f, 1f, 0f, 0f,
            half, y, half, 0f, 1f, 0f, 1f, 1f, 1f, 1f, 1f, 0f, Float.fromBits(1), 0f, 0f, 0f, 1f, 0f, 0f,
            -half, y, half, 0f, 1f, 0f, 1f, 1f, 1f, 0f, 1f, 0f, Float.fromBits(1), 0f, 0f, 0f, 1f, 0f, 0f,
        ),
        intArrayOf(0, 1, 2, 2, 3, 0),
        VertexFormat.PositionNormalColorUvSkin,
    )

    /** Four-quadrant multi-color texture so UV inversion or channel swaps fail immediately. */
    private fun patternedTexture(): TextureAsset = TextureAsset(
        data = byteArrayOf(
            230.toByte(), 70.toByte(), 60.toByte(), 255.toByte(),
            50.toByte(), 190.toByte(), 210.toByte(), 255.toByte(),
            235.toByte(), 200.toByte(), 55.toByte(), 255.toByte(),
            165.toByte(), 85.toByte(), 220.toByte(), 255.toByte(),
        ),
        width = 2,
        height = 2,
    )

    /** Left half opaque orange, right half fully transparent (alpha = 0) for masked shadow verification. */
    private fun halfClearTexture(): TextureAsset = TextureAsset(
        data = byteArrayOf(
            235.toByte(), 140.toByte(), 40.toByte(), 255.toByte(),
            235.toByte(), 140.toByte(), 40.toByte(), 0.toByte(),
            235.toByte(), 140.toByte(), 40.toByte(), 255.toByte(),
            235.toByte(), 140.toByte(), 40.toByte(), 0.toByte(),
        ),
        width = 2,
        height = 2,
    )

    private fun maxChannelDiff(a: ByteArray, b: ByteArray): Int {
        var worst = 0
        for (i in a.indices) {
            val d = abs((a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF))
            if (d > worst) worst = d
        }
        return worst
    }

    private fun countDifferingPixels(a: ByteArray, b: ByteArray, tolerance: Int): Int {
        var count = 0
        for (pixel in 0 until SIZE * SIZE) {
            val base = pixel * 4
            var differs = false
            for (c in 0 until 4) {
                if (abs((a[base + c].toInt() and 0xFF) - (b[base + c].toInt() and 0xFF)) > tolerance) {
                    differs = true
                    break
                }
            }
            if (differs) count++
        }
        return count
    }

    /** Delegates every backend capability except skinned instancing so single-draw ground truth runs on the same session. */
    private class NonInstancedSkinnedPreparer(private val delegate: GpuDrawPreparer) : GpuDrawPreparer by delegate {
        override fun canInstanceSkinned(format: VertexFormat, cullMode: CullMode): Boolean = false
    }

    private companion object {
        const val SIZE = 128
        const val ACTOR_COUNT = 4
        const val INSTANCED_VS_SINGLE_TOLERANCE = 1
        const val CROSS_BACKEND_TOLERANCE = 2
        val SUN_DIR = Vec3f(0.25f, 1.0f, 0.35f)
    }
}
