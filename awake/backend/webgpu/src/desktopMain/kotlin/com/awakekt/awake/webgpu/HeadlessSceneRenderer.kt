/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.webgpu

import com.awakekt.awake.asset.shaderpack.PackShaderSets
import com.awakekt.awake.asset.shaderpack.trailScenePipeline
import com.awakekt.awake.asset.shaders.ContentFeatureAttacher
import com.awakekt.awake.asset.shaders.EngineShaderSets
import com.awakekt.awake.asset.shaders.ShaderSet
import com.awakekt.awake.asset.shaders.toRequests
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.render.passes.OpaqueRenderFeature
import com.awakekt.awake.render.passes.uniforms.MAX_SHADOW_TARGET_LAYERS
import com.awakekt.awake.render.passes2d.UiRenderFeature
import com.awakekt.awake.render.pipeline.AlphaMode
import com.awakekt.awake.render.pipeline.DepthCasterKind
import com.awakekt.awake.render.pipeline.DepthRenderKey
import com.awakekt.awake.render.pipeline.GroupBindings
import com.awakekt.awake.render.pipeline.PipelineRegistry
import com.awakekt.awake.render.pipeline.PipelineTable
import com.awakekt.awake.render.pipeline.PipelineVariant
import com.awakekt.awake.render.renderer.ShadowDepthFormat
import com.awakekt.awake.render.testing.HeadlessRenderSession
import com.awakekt.awake.webgpu.application.WebGpuContentFeatureGpu
import com.awakekt.awake.webgpu.debug.LineRenderPipeline
import com.awakekt.awake.webgpu.device.GraphicsDevice
import com.awakekt.awake.webgpu.device.withGpuTiming
import com.awakekt.awake.webgpu.handles.DescriptorSetLayoutHandle
import com.awakekt.awake.webgpu.pipeline.CascadeUniformBuffers
import com.awakekt.awake.webgpu.pipeline.DepthOnlyPipeline
import com.awakekt.awake.webgpu.pipeline.DepthPrePassFeature
import com.awakekt.awake.webgpu.pipeline.RenderPipeline
import com.awakekt.awake.webgpu.pipeline.UiShaderSources
import com.awakekt.awake.webgpu.pipeline.WebGpuDepthPipelineSpec
import com.awakekt.awake.webgpu.pipeline.WebGpuLinePass
import com.awakekt.awake.webgpu.pipeline.WebGpuPipelineFactory
import com.awakekt.awake.webgpu.pipeline.WebGpuShaderResolver
import com.awakekt.awake.webgpu.pipeline.WebGpuUiPass
import com.awakekt.awake.webgpu.swapchain.SwapchainManager
import com.awakekt.awake.webgpu.texture.DepthTarget
import com.awakekt.awake.webgpu.texture.webGpuDepthFormat
import io.ygdrasil.webgpu.GPUPrimitiveTopology
import io.ygdrasil.webgpu.GPUTextureFormat
import io.ygdrasil.webgpu.glfwContextRenderer
import kotlinx.coroutines.runBlocking
import com.awakekt.awake.webgpu.renderer.Renderer as WebGpuRenderer

/**
 * A WebGPU renderer over wgpu-native that can draw a lit, shadowed scene.
 *
 * [webGpuHeadlessUi]'s sibling. Built the same way `WebGpuEngine` builds its own: `lit_shadow` as
 * the scene pipeline, and a depth pre-pass whose target is layered and arrayed, because the shader
 * declares `texture_depth_2d_array`: it starts at the default cascades and grows to the layers a
 * frame draws, up to [MAX_SHADOW_TARGET_LAYERS]. Content
 * features attach through the renderer's `ContentFeatureHost`.
 *
 * **This is wgpu-native, not a browser** -- see [webGpuHeadlessUi] for what that leaves uncovered.
 */
fun webGpuHeadlessScene(): HeadlessRenderSession = webGpuHeadlessScene(ShadowDepthFormat.Default)

/**
 * [webGpuHeadlessScene] with its shadow array, and every caster pipeline drawing into it, in
 * [shadowDepthFormat], as `WebGpuEngine.shadowDepthFormat` builds them (#1709).
 */
fun webGpuHeadlessScene(shadowDepthFormat: ShadowDepthFormat): HeadlessRenderSession = runBlocking {
    val shadowTextureFormat = webGpuDepthFormat(shadowDepthFormat)
    // Errors from before this session are not its own; the build's backstop has their tests.
    WebGpuUncapturedErrors.drain()
    val context = glfwContextRenderer(
        width = 1,
        height = 1,
        title = "awake-render-parity-scene",
        onUncapturedError = { error -> WebGpuUncapturedErrors.report(error) },
    )
    val graphicsDevice = GraphicsDevice()
    graphicsDevice.create(context.wgpuContext.withGpuTiming { error -> WebGpuUncapturedErrors.report(error) })
    val swapchainManager = SwapchainManager(graphicsDevice, FRAMES_IN_FLIGHT)
    swapchainManager.create()
    val scenePipeline = RenderPipeline(
        graphicsDevice,
        swapchainManager,
        DescriptorSetLayoutHandle(0),
        wgsl(PackShaderSets.LitShadow),
        // One WGSL file carries both stages on this backend.
        ByteArray(0),
        VertexFormat.PositionNormalColor,
        "vertexMain",
        "fragmentMain",
        bindingsByGroup = PackShaderSets.LitShadow.webGpu.bindingsByGroup,
        bindingsMetadataAvailable = PackShaderSets.LitShadow.webGpu.bindingsMetadataAvailable,
    )
    val backCulledScenePipeline = RenderPipeline(
        graphicsDevice,
        swapchainManager,
        DescriptorSetLayoutHandle(0),
        wgsl(PackShaderSets.LitShadow),
        ByteArray(0),
        VertexFormat.PositionNormalColor,
        "vertexMain",
        "fragmentMain",
        bindingsByGroup = PackShaderSets.LitShadow.webGpu.bindingsByGroup,
        bindingsMetadataAvailable = PackShaderSets.LitShadow.webGpu.bindingsMetadataAvailable,
        cullMode = io.ygdrasil.webgpu.GPUCullMode.Back,
    )
    val atlasPipeline = RenderPipeline(
        graphicsDevice,
        swapchainManager,
        DescriptorSetLayoutHandle(0),
        wgsl(PackShaderSets.Sprite),
        ByteArray(0),
        VertexFormat.PositionUv,
        "vertexMain",
        "fragmentMain",
        variant = PipelineVariant.AlphaBlended,
        bindingsByGroup = PackShaderSets.Sprite.webGpu.bindingsByGroup,
        bindingsMetadataAvailable = PackShaderSets.Sprite.webGpu.bindingsMetadataAvailable,
    )
    val distanceFieldPipeline = RenderPipeline(
        graphicsDevice,
        swapchainManager,
        DescriptorSetLayoutHandle(0),
        wgsl(PackShaderSets.WorldText),
        ByteArray(0),
        VertexFormat.PositionUvColor,
        "vertexMain",
        "fragmentMain",
        variant = PipelineVariant.AlphaBlended,
        bindingsByGroup = PackShaderSets.WorldText.webGpu.bindingsByGroup,
        bindingsMetadataAvailable = PackShaderSets.WorldText.webGpu.bindingsMetadataAvailable,
    )
    val texturedPipeline = RenderPipeline(
        graphicsDevice,
        swapchainManager,
        DescriptorSetLayoutHandle(0),
        wgsl(PackShaderSets.Textured),
        ByteArray(0),
        VertexFormat.PositionNormalColorUv,
        "vertexMain",
        "fragmentMain",
        bindingsByGroup = PackShaderSets.Textured.webGpu.bindingsByGroup,
        bindingsMetadataAvailable = PackShaderSets.Textured.webGpu.bindingsMetadataAvailable,
    )
    val skinnedTexturedPipeline = RenderPipeline(
        graphicsDevice,
        swapchainManager,
        DescriptorSetLayoutHandle(0),
        wgsl(PackShaderSets.SkinnedTextured),
        ByteArray(0),
        VertexFormat.PositionNormalColorUvSkin,
        "vertexMain",
        "fragmentMain",
        bindingsByGroup = PackShaderSets.SkinnedTextured.webGpu.bindingsByGroup,
        bindingsMetadataAvailable = PackShaderSets.SkinnedTextured.webGpu.bindingsMetadataAvailable,
    )

    // The opaque formats' wireframe-overlay companions, as buildPipelineTable builds them.
    suspend fun edgeCompanion(shaders: ShaderSet, format: VertexFormat) = RenderPipeline(
        graphicsDevice,
        swapchainManager,
        DescriptorSetLayoutHandle(0),
        wgsl(shaders),
        ByteArray(0),
        format,
        "vertexMain",
        "fragmentMain",
        topology = GPUPrimitiveTopology.LineList,
        variant = PipelineVariant.EdgeOverlay,
        bindingsByGroup = shaders.webGpu.bindingsByGroup,
        bindingsMetadataAvailable = shaders.webGpu.bindingsMetadataAvailable,
    )
    val edgePipelines = mapOf(
        VertexFormat.PositionNormalColor to edgeCompanion(PackShaderSets.LitShadow, VertexFormat.PositionNormalColor),
        VertexFormat.PositionNormalColorUv to edgeCompanion(PackShaderSets.Textured, VertexFormat.PositionNormalColorUv),
        VertexFormat.PositionNormalColorUvSkin to edgeCompanion(PackShaderSets.SkinnedTextured, VertexFormat.PositionNormalColorUvSkin),
    )

    // The textured format's blended companions, as RenderPlan builds them.
    suspend fun texturedCompanion(variant: PipelineVariant) = RenderPipeline(
        graphicsDevice,
        swapchainManager,
        DescriptorSetLayoutHandle(0),
        wgsl(PackShaderSets.Textured),
        ByteArray(0),
        VertexFormat.PositionNormalColorUv,
        "vertexMain",
        "fragmentMain",
        variant = variant,
        bindingsByGroup = PackShaderSets.Textured.webGpu.bindingsByGroup,
        bindingsMetadataAvailable = PackShaderSets.Textured.webGpu.bindingsMetadataAvailable,
    )
    val transparentTexturedPipeline = texturedCompanion(PipelineVariant.AlphaBlended)
    val additiveTexturedPipeline = texturedCompanion(PipelineVariant.AdditiveBlended)
    // Tinting copies per instance, as a played project's render plan builds it.
    val instancedTexturedPipeline = RenderPipeline(
        graphicsDevice,
        swapchainManager,
        DescriptorSetLayoutHandle(0),
        wgsl(PackShaderSets.InstancedTexturedTinted),
        ByteArray(0),
        VertexFormat.PositionNormalColorUv,
        "vertexMain",
        "fragmentMain",
        variant = PipelineVariant.InstancedTinted,
        bindingsByGroup = PackShaderSets.InstancedTexturedTinted.webGpu.bindingsByGroup,
        bindingsMetadataAvailable = PackShaderSets.InstancedTexturedTinted.webGpu.bindingsMetadataAvailable,
    )

    // The back-culled twins a render plan builds for the textured format and its instanced pipeline,
    // so copies of a single-sided textured prop draw, and fold, as a played project's do.
    suspend fun backCulledTextured(shaders: ShaderSet, variant: PipelineVariant) = RenderPipeline(
        graphicsDevice,
        swapchainManager,
        DescriptorSetLayoutHandle(0),
        wgsl(shaders),
        ByteArray(0),
        VertexFormat.PositionNormalColorUv,
        "vertexMain",
        "fragmentMain",
        variant = variant,
        bindingsByGroup = shaders.webGpu.bindingsByGroup,
        bindingsMetadataAvailable = shaders.webGpu.bindingsMetadataAvailable,
        cullMode = io.ygdrasil.webgpu.GPUCullMode.Back,
    )
    val backCulledTexturedPipeline = backCulledTextured(PackShaderSets.Textured, PipelineVariant.Opaque)
    val backCulledInstancedTexturedPipeline = backCulledTextured(PackShaderSets.InstancedTexturedTinted, PipelineVariant.InstancedTinted)
    // The sprite pipeline RenderPlan builds for PipelineKey.Particle.
    val spritePipeline = RenderPipeline(
        graphicsDevice,
        swapchainManager,
        DescriptorSetLayoutHandle(0),
        wgsl(PackShaderSets.Particle),
        ByteArray(0),
        VertexFormat.PositionUv,
        "vertexMain",
        "fragmentMain",
        variant = PipelineVariant.AlphaBlendedParticle,
        materialBindings = GroupBindings.ParticleMaterial,
        bindingsByGroup = PackShaderSets.Particle.webGpu.bindingsByGroup,
        bindingsMetadataAvailable = PackShaderSets.Particle.webGpu.bindingsMetadataAvailable,
    )
    val depthPrePass = buildHeadlessDepthPrePass(graphicsDevice, shadowDepthFormat, shadowTextureFormat)
    val linePipeline = LineRenderPipeline(graphicsDevice, swapchainManager, wgsl(EngineShaderSets.DebugLine))
    // Content features attach as WebGpuEngine attaches them, casting into the cascades.
    val contentPipelines = PipelineRegistry(WebGpuPipelineFactory(graphicsDevice, swapchainManager, WebGpuShaderResolver()))
    val trailPipelines = contentPipelines.register(listOf(trailScenePipeline()).toRequests(ShaderSet::webGpu)).values.single()
    val attacher = ContentFeatureAttacher(WebGpuContentFeatureGpu(graphicsDevice, contentPipelines, depthPrePass))
    val renderer = WebGpuRenderer(
        graphicsDevice = graphicsDevice,
        swapchainManager = swapchainManager,
        pipelines = PipelineTable(
            primary = scenePipeline,
            primaryFormat = VertexFormat.PositionNormalColor,
            byFormat = mapOf(
                VertexFormat.PositionNormalColorUv to texturedPipeline,
                VertexFormat.PositionUv to atlasPipeline,
                VertexFormat.PositionUvColor to distanceFieldPipeline,
                VertexFormat.PositionRgbaUv to trailPipelines.fill,
                VertexFormat.PositionNormalColorUvSkin to skinnedTexturedPipeline,
            ),
            instancedByFormat = mapOf(VertexFormat.PositionNormalColorUv to instancedTexturedPipeline),
            transparentByFormat = mapOf(VertexFormat.PositionNormalColorUv to transparentTexturedPipeline, VertexFormat.PositionUv to atlasPipeline),
            blendedRasterByFormat = mapOf(VertexFormat.PositionRgbaUv to trailPipelines.blendedRasterVariants),
            additiveByFormat = mapOf(
                VertexFormat.PositionNormalColorUv to additiveTexturedPipeline,
                VertexFormat.PositionRgbaUv to requireNotNull(trailPipelines.additive),
            ),
            backCulledByFormat = mapOf(
                VertexFormat.PositionNormalColor to backCulledScenePipeline,
                VertexFormat.PositionNormalColorUv to backCulledTexturedPipeline,
            ),
            instancedBackCulledByFormat = mapOf(VertexFormat.PositionNormalColorUv to backCulledInstancedTexturedPipeline),
            particlePipelines = mapOf(VertexFormat.PositionUv to spritePipeline),
            edgesByFormat = edgePipelines,
        ),
        lineRenderPipeline = linePipeline,
        uiShaderSources = UiShaderSources(
            quad = wgsl(EngineShaderSets.UiQuad),
            glyph = wgsl(EngineShaderSets.UiGlyph),
            texture = wgsl(EngineShaderSets.UiTexture),
            roundedQuad = wgsl(EngineShaderSets.UiRoundedQuad),
            targetComposite = wgsl(EngineShaderSets.UiTargetComposite),
            decoratedGlyph = wgsl(EngineShaderSets.UiDecoratedGlyph),
        ),
        maxFramesInFlight = FRAMES_IN_FLIGHT,
        renderFeatures = listOf(
            attacher.beforeGeometry,
            OpaqueRenderFeature(
                WebGpuLinePass(linePipeline),
                beforeTransparent = listOf(attacher.beforeTransparent),
                opaqueGeometry = listOf(attacher.opaqueGeometry),
                afterOpaque = listOf(attacher.afterOpaque),
            ),
            attacher.afterGeometry,
            UiRenderFeature(WebGpuUiPass()),
        ),
        depthPrePass = depthPrePass,
    )
    renderer.contentFeatureHost = attacher
    object : HeadlessRenderSession {
        override val renderer = renderer

        override fun close() {
            renderer.destroy()
            scenePipeline.destroy()
            backCulledScenePipeline.destroy()
            texturedPipeline.destroy()
            atlasPipeline.destroy()
            distanceFieldPipeline.destroy()
            skinnedTexturedPipeline.destroy()
            instancedTexturedPipeline.destroy()
            backCulledTexturedPipeline.destroy()
            backCulledInstancedTexturedPipeline.destroy()
            transparentTexturedPipeline.destroy()
            additiveTexturedPipeline.destroy()
            spritePipeline.destroy()
            edgePipelines.values.forEach { it.destroy() }
            contentPipelines.destroyAll { it.destroy() }
            attacher.releaseAll()
            graphicsDevice.destroy()
            WebGpuUncapturedErrors.failIfAny("webGpuHeadlessScene's session")
        }
    }
}

private suspend fun buildHeadlessDepthPrePass(
    graphicsDevice: GraphicsDevice,
    depthFormat: ShadowDepthFormat,
    textureFormat: GPUTextureFormat,
): DepthPrePassFeature {
    val sharedCascades = CascadeUniformBuffers(graphicsDevice, MAX_SHADOW_TARGET_LAYERS)
    val built = ArrayList<DepthOnlyPipeline>()
    val builder = HeadlessDepthBuilder(graphicsDevice, textureFormat, sharedCascades, built)
    var depthTarget: DepthTarget? = null
    var completed = false
    return try {
        // As WebGpuEngine builds it: the default cascades, grown to the layers a frame draws (#1688).
        val target = DepthTarget(
            graphicsDevice,
            size = DepthTarget.DORMANT_SIZE,
            layers = 1,
            arrayed = true,
            comparison = true,
            format = depthFormat,
        )
        depthTarget = target
        val feature = DepthPrePassFeature(
            depthTarget = target,
            depthOnlyPipeline = builder.build(PackShaderSets.ShadowDepth, VertexFormat.PositionNormalColor),
            // As WebGpuEngine builds it when a render plan opts particles into shadows.
            variantPipelines = mapOf(
                DepthCasterKind.Particle to builder.build(PackShaderSets.ParticleShadowDepth, VertexFormat.PositionUv, PipelineVariant.AlphaBlendedParticle),
            ),
            // As WebGpuEngine builds it: every other opaque scene format casts through the same shader.
            formatPipelines = mapOf(
                VertexFormat.PositionNormalColorUv to builder.build(PackShaderSets.ShadowDepth, VertexFormat.PositionNormalColorUv),
                VertexFormat.PositionNormalColorUvSkin to builder.build(PackShaderSets.SkinnedTexturedShadowDepth, VertexFormat.PositionNormalColorUvSkin),
            ),
            keyedVariantPipelines = mapOf(
                DepthRenderKey(DepthCasterKind.Ordinary, AlphaMode.Masked) to builder.build(PackShaderSets.MaskedTexturedShadowDepth, VertexFormat.PositionNormalColorUv),
                DepthRenderKey(DepthCasterKind.Skinned, AlphaMode.Masked) to builder.build(PackShaderSets.SkinnedMaskedTexturedShadowDepth, VertexFormat.PositionNormalColorUvSkin),
                DepthRenderKey(DepthCasterKind.Instanced, AlphaMode.Masked) to builder.build(PackShaderSets.InstancedMaskedTexturedShadowDepth, VertexFormat.PositionNormalColorUv, PipelineVariant.Instanced),
            ),
            instancedFormatPipelines = mapOf(
                VertexFormat.PositionNormalColorUv to builder.build(PackShaderSets.InstancedTexturedShadowDepth, VertexFormat.PositionNormalColorUv, PipelineVariant.Instanced),
            ),
            ownedCascadeBuffers = sharedCascades,
        )
        completed = true
        feature
    } finally {
        if (!completed) {
            built.forEach(DepthOnlyPipeline::destroy)
            depthTarget?.destroy()
            sharedCascades.destroy()
        }
    }
}

private class HeadlessDepthBuilder(
    private val graphicsDevice: GraphicsDevice,
    private val textureFormat: GPUTextureFormat,
    private val sharedCascades: CascadeUniformBuffers,
    private val built: MutableList<DepthOnlyPipeline>,
) {
    suspend fun build(
        shaders: ShaderSet,
        format: VertexFormat,
        variant: PipelineVariant = PipelineVariant.Opaque,
    ): DepthOnlyPipeline = DepthOnlyPipeline(
        WebGpuDepthPipelineSpec(
            graphicsDevice = graphicsDevice,
            shaderCode = wgsl(shaders),
            vertexFormat = format,
            cascadeCount = MAX_SHADOW_TARGET_LAYERS,
            variant = variant,
            bindingsByGroup = shaders.webGpu.bindingsByGroup,
            bindingsMetadataAvailable = shaders.webGpu.bindingsMetadataAvailable,
            depthFormat = textureFormat,
            sharedCascadeBuffers = sharedCascades,
        ),
    ).also { built += it }
}
