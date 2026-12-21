/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.webgpu.renderer

import com.awakekt.awake.asset.shaders.AttachedContentFeature
import com.awakekt.awake.asset.shaders.ContentFeatureHost
import com.awakekt.awake.asset.shaders.ContentFeatureSource
import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.graphics2d.TextureCompositeMode
import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import com.awakekt.awake.core.math.ClipSpace
import com.awakekt.awake.core.math.times
import com.awakekt.awake.core.text.font.UiFont
import com.awakekt.awake.render.capture.FramebufferAttachment
import com.awakekt.awake.render.capture.FramebufferAttachmentData
import com.awakekt.awake.render.command.GpuDrawPreparationSource
import com.awakekt.awake.render.command.GpuDrawPreparer
import com.awakekt.awake.render.command.GpuEnvironmentState
import com.awakekt.awake.render.command.GpuPassExecutor
import com.awakekt.awake.render.command.GpuPassInput
import com.awakekt.awake.render.command.GpuSubPass
import com.awakekt.awake.render.imagepass.ImagePassPlacement
import com.awakekt.awake.render.passes.RenderFeature
import com.awakekt.awake.render.passes.debug.DebugLineLayout
import com.awakekt.awake.render.passes.uniforms.DrawBlockWriters
import com.awakekt.awake.render.passes2d.DynamicRunArrayPool
import com.awakekt.awake.render.passes2d.RetainedDrawRunCache
import com.awakekt.awake.render.passes2d.UiRun
import com.awakekt.awake.render.pipeline.BindingSemantic
import com.awakekt.awake.render.pipeline.EffectQuality
import com.awakekt.awake.render.pipeline.GpuDeviceClass
import com.awakekt.awake.render.pipeline.recommendedEffectQuality
import com.awakekt.awake.render.renderer.AntiAliasing
import com.awakekt.awake.render.renderer.GpuResourceStats
import com.awakekt.awake.render.renderer.LineSegment
import com.awakekt.awake.render.renderer.RenderDrawStages
import com.awakekt.awake.render.renderer.RenderFrameStats
import com.awakekt.awake.render.renderer.RenderScale
import com.awakekt.awake.render.renderer.RenderStatsCounter
import com.awakekt.awake.render.renderer.SceneUpscaling
import com.awakekt.awake.render.renderer.ShadowBudget
import com.awakekt.awake.render.renderer.TextureSampling
import com.awakekt.awake.render.renderer.UiTargetCompositeMode
import com.awakekt.awake.render.renderer.UiUploadStats
import com.awakekt.awake.render.texture.PbrTextureSet
import com.awakekt.awake.render.texture.RenderTarget
import com.awakekt.awake.render.texture.TextureAsset
import com.awakekt.awake.webgpu.debug.LineMesh
import com.awakekt.awake.webgpu.debug.LineRenderPipeline
import com.awakekt.awake.webgpu.device.GraphicsDevice
import com.awakekt.awake.webgpu.material.Material
import com.awakekt.awake.webgpu.mesh.AlphaInstanceBuffer
import com.awakekt.awake.webgpu.mesh.FrameInstanceBuffer
import com.awakekt.awake.webgpu.mesh.InstanceBuffer
import com.awakekt.awake.webgpu.mesh.Mesh
import com.awakekt.awake.webgpu.mesh.SkinnedInstanceBuffer
import com.awakekt.awake.webgpu.pipeline.DepthPrePassFeature
import com.awakekt.awake.webgpu.pipeline.RenderPipeline
import com.awakekt.awake.webgpu.pipeline.WebGpuImagePassExecutor
import com.awakekt.awake.webgpu.pipeline.WebGpuRenderFrameContext
import com.awakekt.awake.webgpu.pipeline.hasBindingGroup
import com.awakekt.awake.webgpu.swapchain.SwapchainManager
import com.awakekt.awake.webgpu.texture.DepthTarget
import com.awakekt.awake.webgpu.texture.OffscreenRenderTarget
import com.awakekt.awake.webgpu.texture.Texture
import com.awakekt.awake.webgpu.ui.DynamicMesh
import com.awakekt.awake.webgpu.ui.UiRenderPipeline
import com.awakekt.awake.webgpu.ui.UiTargetCompositePipeline
import kotlinx.coroutines.CoroutineScope
import com.awakekt.awake.core.color.Color as AwakeColor
import com.awakekt.awake.render.material.Material as RenderMaterial
import com.awakekt.awake.render.mesh.Mesh as RenderMesh
import com.awakekt.awake.render.renderer.Renderer as RenderRenderer
import io.ygdrasil.webgpu.Color as GpuColor

/**
 * Phase 2.5 milestone 2 slice 1 (see docs/mvp-plan.md): real wgpu4k implementation of a
 * single triangle/cube draw. No fences/semaphores/frame-in-flight bookkeeping -- the
 * browser's own frame pacing replaces what `SwapchainManager`'s Vulkan sync fields are for.
 *
 * For the primary pipeline, the packet's material binding is not consulted at all: each draw takes its own
 * uniform buffer + bind group from `GpuBufferPoolManager.uniformSlotForDraw`, the counterpart to
 * Vulkan's per-draw uniform slots. Sharing one buffer across draws would clobber every draw's MVP
 * but the last, since `queue.writeBuffer` is queue-scheduled rather than interleaved mid-encoder.
 * A draw call resolved to `additionalPipelines` instead uses its own [Material]'s uniform buffer +
 * texture bind group.
 *
 * This class is deliberately just the class body (fields, constructor, the 3D resource API,
 * and [destroy]) -- the rest of its behavior lives in sibling files as `internal` extension
 * functions on `Renderer`, all in this same package: [RendererUiPipelines.kt] (lazy UI
 * pipeline construction), [RendererDraw3D.kt] (the 3D frame path + debug lines),
 * [RendererDrawUi.kt] (UI primitive staging), and [RendererVertexWriters.kt] (pure
 * vertex-buffer writers). Every field a moved function touches is `internal`, not `private`,
 * to stay accessible from those extension files -- `internal` stays module-scoped
 * (`awake:backend:webgpu` only), so this is not a real encapsulation loss.
 */
// Internal constructor, not a public one: `renderFeatures` takes
// `RenderFeature<WebGpuRenderFrameContext>`, and that context type is internal, so a public
// constructor exposes it and fails the wasm compile. Nothing outside this module constructs a
// Renderer -- `WebGpuEngine` builds it -- so narrowing the constructor is cheaper than widening
// the context type's visibility just to satisfy the signature.
class Renderer internal constructor(
    graphicsDevice: GraphicsDevice,
    swapchainManager: SwapchainManager,
    internal val pipelines: com.awakekt.awake.webgpu.pipeline.PipelineTable,
    internal val lineRenderPipeline: LineRenderPipeline,
    internal val uiShaderSources: com.awakekt.awake.webgpu.pipeline.UiShaderSources,
    maxFramesInFlight: Int,
    internal val depthPrePass: DepthPrePassFeature? = null,
    /** The camera-space depth pass, when the plan opted into one. Same type as [depthPrePass];
     * only the matrix its shader reads differs. */
    internal val sceneDepthPass: DepthPrePassFeature? = null,
    /** The mask's pass, when the plan opted into one: scene depth's pipelines over the masked
     * draws, a layer per mask layer, recorded only on frames something is masked. */
    internal val maskPass: DepthPrePassFeature? = null,
    internal val renderFeatures: List<RenderFeature<WebGpuRenderFrameContext>> = emptyList(),
    /** The engine's scope, where GPU timestamps are read back; null, as for a headless renderer, times nothing. */
    backgroundScope: CoroutineScope? = null,
    /** The anti-aliasing mode the engine built the scene pass for, after any fallback (#1791). */
    antiAliasing: AntiAliasing = AntiAliasing.Off,
    /** The anti-aliasing modes this device offers (#1791). */
    override val supportedAntiAliasing: Set<AntiAliasing> =
        setOf(AntiAliasing.Off),
) : RenderRenderer,
    GpuDrawPreparationSource,
    ContentFeatureHost {
    /** Whether the underlying `GPUDevice` has been reported lost; when true, draw and submission calls no-op cleanly. */
    val isDeviceLost: Boolean
        get() = graphicsDevice.isDeviceLost

    /** The mode in effect: the one the scene pass was built for, or Off and FXAA switched since (#1791). */
    override var antiAliasing: AntiAliasing = antiAliasing
        private set

    override fun switchAntiAliasing(requested: AntiAliasing): Boolean {
        antiAliasing = AntiAliasing.switchWithoutRebuild(antiAliasing, requested, supportedAntiAliasing)
        return antiAliasing == requested
    }

    private val webGpuDrawPreparerDelegate = lazy { WebGpuDrawPreparer(this) }

    override val gpuDrawPreparer: GpuDrawPreparer by webGpuDrawPreparerDelegate

    internal val gpuPassExecutor: GpuPassExecutor by lazy { RendererGpuPassExecutor(this) }

    internal val renderPipeline: RenderPipeline get() = pipelines.primary
    internal val primaryVertexFormat: VertexFormat get() = pipelines.primary.vertexFormat
    internal val wireframeRenderPipeline: RenderPipeline? get() = pipelines.wireframeByFormat[primaryVertexFormat]
    internal val backCulledRenderPipeline: RenderPipeline? get() = pipelines.backCulledByFormat[primaryVertexFormat]
    internal val backCulledPipelines: Map<VertexFormat, RenderPipeline> get() = pipelines.backCulledByFormat
    internal val transparentPipelines: Map<VertexFormat, RenderPipeline> get() = pipelines.transparentByFormat
    internal val additionalPipelines: Map<VertexFormat, RenderPipeline> get() = pipelines.byFormat
    internal val instancedPipelines: Map<VertexFormat, RenderPipeline> get() = pipelines.instancedByFormat
    internal val skinnedInstancedPipelines: Map<VertexFormat, RenderPipeline> get() = pipelines.skinnedInstancedByFormat
    internal val particlePipelines: Map<VertexFormat, RenderPipeline> get() = pipelines.particlePipelines

    internal val uiShaderCode: ByteArray get() = uiShaderSources.quad
    internal val uiGlyphShaderCode: ByteArray get() = uiShaderSources.glyph
    internal val uiDecoratedGlyphShaderCode: ByteArray? get() = uiShaderSources.decoratedGlyph
    internal val uiTextureShaderCode: ByteArray get() = uiShaderSources.texture
    internal val uiRoundedQuadShaderCode: ByteArray get() = uiShaderSources.roundedQuad
    internal val uiTargetCompositeShaderCode: ByteArray
        get() = requireNotNull(uiShaderSources.targetComposite) {
            "Sampled UI target composition requires the ui_target_composite shader."
        }

    // WebGPU's NDC has +Y up -- confirmed by this module's own ui_quad.wgsl comment
    // ("pixel-space is Y-down, NDC is Y-up") -- so unlike Vulkan (+Y down NDC) no flip is
    // needed here. Depth is 0..1 on both, unlike OpenGL's -1..1.
    override val clipSpace: ClipSpace = ClipSpace.WebGpu

    /** Where [attachContentFeature] goes, set by the engine that built this renderer. */
    internal var contentFeatureHost: ContentFeatureHost? = null

    override val supportsSceneDepth: Boolean
        get() = contentFeatureHost?.supportsSceneDepth == true

    /** A 1x1 shadow map bound for a pipeline that declares the group when [depthPrePass] is null;
     * set by the engine, destroyed here. */
    internal var depthPrePassPlaceholder: DepthTarget? = null

    override suspend fun attachContentFeature(source: ContentFeatureSource): AttachedContentFeature =
        checkNotNull(contentFeatureHost) {
            "This renderer was built without an engine, so it cannot attach content features."
        }.attachContentFeature(source)

    /** Set by the engine that built this renderer, over its pipeline registry. */
    internal var shaderReplacement: com.awakekt.awake.render.pipeline.ShaderReplacement? = null

    @Suppress("UNCHECKED_CAST")
    override fun <T : com.awakekt.awake.render.pipeline.GpuCapability> capability(
        kind: com.awakekt.awake.render.pipeline.GpuCapabilityKind<T>,
    ): T? = when (kind) {
        com.awakekt.awake.render.pipeline.ShaderReplacement -> shaderReplacement as T?
        com.awakekt.awake.render.pipeline.GpuImageUpload -> imageUpload as T
        com.awakekt.awake.render.pipeline.GpuCompressedTextures -> compressedTextures as T
        com.awakekt.awake.render.mesh.GpuDynamicMeshes -> dynamicMeshes as T
        else -> null
    }

    /** Meshes rewritten in place on the queue; see [WebGpuDynamicMeshes]. */
    private val dynamicMeshes by lazy { WebGpuDynamicMeshes(this) }

    /** Fills textures from browser images on the GPU; see [ExternalImageUpload]. */
    internal val imageUpload by lazy { ExternalImageUpload(this) }

    /** Uploads block-compressed textures in the families this device was granted. */
    private val compressedTextures by lazy { WebGpuCompressedTextures(this) }

    /** Counts every draw this renderer records; published once per submitted frame. */
    internal val statsCounter = RenderStatsCounter()

    /** Each pass's retained render bundles: the opaque scene and every shadow cascade. */
    internal val retainedBundles = com.awakekt.awake.webgpu.pipeline.bundles.RetainedBundleStore(graphicsDevice.wgpuContext.device)

    /**
     * Whether the scene pass's opaque draws and each shadow cascade's casters are kept as render
     * bundles, replayed with one `executeBundles` a pass, and recorded again only where they
     * changed (#1555). On by default. Off records every draw directly each frame, as before: the
     * first thing to turn off if a frame draws differently on some browser or GPU. Turning it off
     * releases every kept bundle.
     */
    var keepsRenderBundles: Boolean = true
        set(value) {
            field = value
            if (!value) retainedBundles.destroy()
            depthPrePass?.retainedBundles = retainedBundles.takeIf { value }
        }

    /** This pass's kept bundles, or null when [keepsRenderBundles] is off. */
    internal fun retainedPass(key: Any, layout: com.awakekt.awake.webgpu.pipeline.bundles.BundleLayout) =
        if (keepsRenderBundles) retainedBundles.pass(key, layout) else null

    /** The draw being prepared, filled again for each one; see [WebGpuPreparedDraw]. */
    internal val preparedDraw = WebGpuPreparedDraw()

    /** The latest main-pass colour, valid until the host returns this surface texture. */
    internal var presentedColor: PresentedColor? = null
    internal val gpuFrameTimer = backgroundScope?.let { GpuFrameTimer.createOrNull(graphicsDevice.wgpuContext.device, it) }

    override val frameStats: RenderFrameStats?
        get() = statsCounter.latest

    override val frameRenderPasses: Int
        get() = statsCounter.latestRenderPasses

    override val frameUiUploads: UiUploadStats?
        get() = statsCounter.latestUiUploads

    override val framePassStats: com.awakekt.awake.render.renderer.RenderPassStats?
        get() = statsCounter.latestPasses

    override val frameBufferCreations: com.awakekt.awake.render.renderer.BufferCreationStats?
        get() = statsCounter.latestBufferCreations

    override val frameDrawReuse: com.awakekt.awake.render.renderer.DrawReuseStats?
        get() = statsCounter.latestDrawReuse

    override val surfaceAspect: Float
        get() = graphicsDevice.wgpuContext.renderingContext.let { context ->
            if (context.height > 0u) context.width.toFloat() / context.height.toFloat() else 16f / 9f
        }

    override val outputWidth: Int get() = graphicsDevice.wgpuContext.renderingContext.width.toInt()

    override val outputHeight: Int get() = graphicsDevice.wgpuContext.renderingContext.height.toInt()

    /** The scaled scene target's size below full [renderScale], else the surface's. */
    override val surfaceWidth: Int get() = RenderScale.sceneExtent(outputWidth, renderScale)

    override val surfaceHeight: Int get() = RenderScale.sceneExtent(outputHeight, renderScale)

    override var renderScale: Float = RenderScale.FULL
        set(value) {
            field = RenderScale.coerce(value)
        }

    override var sceneUpscaling: SceneUpscaling = SceneUpscaling.Off

    /** WebGPU's own ceiling: every adapter accepts `maxAnisotropy` up to 16 and clamps it below that. */
    override val maxSupportedAnisotropy: Int get() = MAX_WEBGPU_ANISOTROPY

    /**
     * Clamped to 16; a change makes the sampler of every linear, mipmapped texture on the device
     * again -- content features' included -- and bumps its sampler generation, so each cached bind
     * group is built again before it is next bound (#1660). Setting the value it already has does
     * nothing; a change costs one `createSampler` per such texture on the frame it is set, and one
     * bind group per material or content group the next time each is drawn. Textures created later
     * take the current value.
     */
    override var maxAnisotropy: Int = 1
        set(value) {
            val clamped = TextureSampling.anisotropy(value, maxSupportedAnisotropy)
            if (clamped == field) return
            field = clamped
            graphicsDevice.applyAnisotropy(clamped)
        }

    /**
     * Clamped by [TextureSampling.mipSkip]. Material textures, PBR maps, compressed material images and
     * content-feature textures that are never written after upload take it as they are uploaded;
     * textures already uploaded keep their levels. UI images, glyph atlases, written textures, render
     * targets and `Nearest` textures always upload whole, and a texture's `width` and `height` stay its
     * source size, so pixel rects map to the same UVs (#1660). An image copied on the GPU in a browser
     * is drawn at full size before its kept levels are copied out, so its upload still peaks at full
     * size; only the memory it holds afterwards drops.
     */
    override var textureMipSkip: Int = 0
        set(value) {
            field = TextureSampling.mipSkip(value)
            graphicsDevice.mipSkip = field
        }

    /** The target the scene renders into below full [renderScale]; see [SceneScaleTarget]. */
    internal val sceneScale = SceneScaleTarget(
        graphicsDevice = graphicsDevice,
        sampleCount = { renderPipeline.multisample.count },
        onTargetDestroyed = { target -> target.activeDepthView?.let { bufferPools.dropMainSceneDepthView(it) } },
    )

    /** Count of frames/offscreen renders that reused main-pass depth as `SceneDepth` instead of running a pre-pass. */
    internal var mainDepthReuses: Long = 0L

    override var clearColor: AwakeColor = AwakeColor.Black

    /** See [wireframeRenderPipeline]'s doc comment. `false` by default -- and a no-op even
     * when set `true` if [wireframeRenderPipeline] was never built (this backend's
     * `wireframeSupport` opt-out), same "flag with nothing to switch to just stays filled"
     * shape as Vulkan's `Renderer.pipelineFor`. WebGPU has no `VK_POLYGON_MODE_LINE`
     * equivalent -- topology is fixed per pipeline, not a per-draw-call rasterizer setting --
     * so this backend swaps the whole bound pipeline (`renderPipeline` <-> [wireframeRenderPipeline])
     * and each mesh's index buffer (triangle indices <-> its own derived line-index buffer,
     * see `mesh.Mesh`'s doc comment) instead of a barycentric-coordinate fragment shader, which
     * would need every mesh re-authored with a duplicated, non-indexed vertex buffer just to
     * carry a per-vertex barycentric attribute. */
    override var wireframe: Boolean = false

    /** [clearColor] converted to this backend's clear-value type -- see the Vulkan `Renderer`'s
     * own `clearColorValue` for why this is a fresh-read `get()`, not a cached field. */
    internal val clearColorValue: GpuColor
        get() = clearColorValue(GpuEnvironmentState.Default)

    /** The clear value for a pass carrying [environment]: its own clear colour, else [clearColor]. */
    internal fun clearColorValue(environment: GpuEnvironmentState): GpuColor =
        environment.clearColorOr(clearColor).let { GpuColor(it.r.toDouble(), it.g.toDouble(), it.b.toDouble(), it.a.toDouble()) }

    internal val graphicsDevice = graphicsDevice
    internal val swapchainManager = swapchainManager

    override val deviceClass: GpuDeviceClass
        get() = graphicsDevice.deviceClass

    /**
     * The adapter's `GPUAdapterInfo.device`, else its `description` (#1700). wgpu-native puts the GPU's
     * name in `device` (`llvmpipe (LLVM 20.1.2, 256 bits)`) and the driver's in `description`; a
     * browser may leave both empty to avoid fingerprinting, and often does, and this is then null.
     */
    override val deviceName: String?
        get() = graphicsDevice.adapterReport?.let { report -> report.device.ifBlank { report.description } }?.takeIf { it.isNotBlank() }

    /**
     * Its cascades are planned from the next frame (#1688), and its map size reallocates the shadow
     * array before the next frame that draws shadows (#1698).
     */
    override var shadowBudget: ShadowBudget = ShadowBudget.Default

    /** How many shadow array layers stay resident, frame by frame: see [settleShadowArray] (#1698). */
    internal val shadowResidency = com.awakekt.awake.render.passes.ShadowArrayResidency()

    /** When the camera-space scene-depth target is allocated and released back to its 1x1 stand-in. */
    internal val sceneDepthResidency = com.awakekt.awake.render.passes.ShadowArrayResidency()

    /** When the mask target is allocated and released back to its 1x1x3 stand-in. */
    internal val maskResidency = com.awakekt.awake.render.passes.ShadowArrayResidency()

    /** The scene-depth target's extent for the scene it is drawn over. */
    internal val sceneDepthSizing = com.awakekt.awake.render.passes.MaskTargetSizing()

    /** The mask target's edge for the scene it is drawn over (#1709): see [settleMaskTarget]. */
    internal val maskSizing = com.awakekt.awake.render.passes.MaskTargetSizing()

    /** Whether any 3D scene pipeline in [pipelines] declares the `SceneDepth` bind group. */
    internal val anyScenePipelineSamplesSceneDepth: Boolean =
        pipelineDeclaresSceneDepth(pipelines.primary) ||
            anyScenePipelineDeclaresDepth(pipelines.byFormat) ||
            anyScenePipelineDeclaresDepth(pipelines.backCulledByFormat) ||
            anyScenePipelineDeclaresDepth(pipelines.transparentByFormat) ||
            anyScenePipelineDeclaresDepth(pipelines.additiveByFormat) ||
            anyScenePipelineDeclaresDepth(pipelines.instancedByFormat) ||
            anyScenePipelineDeclaresDepth(pipelines.instancedBackCulledByFormat) ||
            anyScenePipelineDeclaresDepth(pipelines.skinnedInstancedByFormat) ||
            anyScenePipelineDeclaresDepth(pipelines.particlePipelines) ||
            anyScenePipelineDeclaresDepth(pipelines.additiveParticlePipelines) ||
            anyScenePipelineDeclaresDepth(pipelines.solidByFormat) ||
            anyScenePipelineDeclaresDepth(pipelines.solidBackCulledByFormat) ||
            anyScenePipelineDeclaresDepth(pipelines.solidInstancedByFormat) ||
            anyScenePipelineDeclaresDepth(pipelines.solidInstancedBackCulledByFormat) ||
            anyScenePipelineDeclaresDepth(pipelines.solidSkinnedInstancedByFormat) ||
            pipelines.blendedRasterByFormat.values.any { byVariant -> byVariant.values.any(::pipelineDeclaresSceneDepth) }

    /** Whether every mask layer holds the far plane or a frame's draws: false for a new texture, zero-filled. */
    internal var maskCleared = false
    internal val filteredMasks = ArrayList<GpuSubPass>()

    /** The shadow depth array's bytes as allocated now; it grows with the layers a frame draws. */
    override val shadowMapBytes: Long get() = depthPrePass?.depthTarget?.allocatedBytes ?: 0L

    override val maskTargetBytes: Long get() = maskPass?.depthTarget?.allocatedBytes ?: 0L

    override val sceneDepthTargetBytes: Long get() = sceneDepthPass?.depthTarget?.allocatedBytes ?: 0L

    /** The shadow array's own depth format, chosen when the engine started (#1709). */
    override val shadowDepthFormat: com.awakekt.awake.render.renderer.ShadowDepthFormat
        get() = depthPrePass?.depthTarget?.format ?: com.awakekt.awake.render.renderer.ShadowDepthFormat.Default

    override var effectQuality: EffectQuality = graphicsDevice.deviceClass.recommendedEffectQuality()

    /** Stateless; the one implementation of "record all opaque draws, grouped by pipeline",
     * shared verbatim with the Vulkan backend through [WebGpuCommandRecorder]. */

    /** Stateless; the one implementation of procedural skybox drawing, shared verbatim across backends. */

    internal val bufferPools = GpuBufferPoolManager(graphicsDevice)

    /** Uploaded textures referenced by [com.awakekt.awake.render.imagepass.ImagePassSource.Texture]. */
    internal val imagePassTextures = HashMap<TextureAsset, Texture>()

    internal val imagePassExecutor = WebGpuImagePassExecutor(
        graphicsDevice = graphicsDevice,
        meshProvider = bufferPools::imagePassMeshForStep,
        textureProvider = ::ensureImagePassTexture,
    )

    init {
        depthPrePass?.stats = statsCounter
        depthPrePass?.retainedBundles = retainedBundles.takeIf { keepsRenderBundles }
        depthPrePass?.countsShadowPasses = true
        sceneDepthPass?.stats = statsCounter
        maskPass?.stats = statsCounter
        swapchainManager.onSurfaceResize = { imagePassExecutor.releaseTransientTargets() }
        swapchainManager.onDepthViewRetired = { bufferPools.dropMainSceneDepthView(it) }
    }

    /** This frame's per-draw uniform blocks, written before the frame records -- see [UniformUploads]. */
    internal val uniformUploads = UniformUploads()

    /** The writers draws' own blocks are packed with, kept so a moving draw allocates no block per frame. */
    internal val drawBlockWriters = DrawBlockWriters()

    internal fun instanceBufferForRun(index: Int): InstanceBuffer = bufferPools.instanceBufferForRun(index)
    internal fun skinnedInstanceBufferForRun(index: Int): SkinnedInstanceBuffer = bufferPools.skinnedInstanceBufferForRun(index)
    internal fun alphaInstanceBufferForRun(index: Int): AlphaInstanceBuffer = bufferPools.alphaInstanceBufferForRun(index)
    internal fun frameInstanceBufferForRun(index: Int): FrameInstanceBuffer = bufferPools.frameInstanceBufferForRun(index)

    // Lazily built on the first drawUi() call of any kind (uiRenderPipeline) and on the
    // first call that draws a glyph (uiGlyphRenderPipeline) -- see
    // ensureUiQuadPipeline()/ensureGlyphPipeline()'s doc comments. A game that never calls
    // drawUi never builds either pipeline at all.
    internal var uiRenderPipeline: UiRenderPipeline? = null
    internal var uiGlyphRenderPipeline: UiRenderPipeline? = null
    internal var uiDecoratedGlyphRenderPipeline: UiRenderPipeline? = null

    // Lazily built on the first drawUi() call that has any Texture primitives -- see
    // ensureTextureQuadPipeline()'s doc comment.
    internal val uiTextureRenderPipelines = mutableMapOf<TextureCompositeMode, UiRenderPipeline>()
    internal val uiTargetCompositePipelines = mutableMapOf<UiTargetCompositeMode, UiTargetCompositePipeline>()

    // Lazily built on the first drawUi() call that has any RoundedQuad primitives outside an
    // active convex-path clip -- see ensureRoundedQuadPipeline()'s doc comment. Mirrors
    // Vulkan's Renderer.uiRoundedQuadRenderPipeline (same lazy-pay-only-if-used pattern).
    internal var uiRoundedQuadRenderPipeline: UiRenderPipeline? = null

    internal val textureResources = TextureResourceManager<Texture>(Texture::estimatedGpuBytes, Texture::destroy)
    internal val createdRenderTargets = mutableListOf<OffscreenRenderTarget>()
    internal var liveMeshCount = 0
    internal var liveMeshBytes = 0L
    internal var liveMaterialCount = 0

    override val gpuResourceStats: GpuResourceStats
        get() = GpuResourceStats(
            liveMeshes = liveMeshCount,
            liveMaterials = liveMaterialCount,
            liveTextures = textureResources.count,
            liveRenderTargets = createdRenderTargets.size,
            livePooledBuffers = bufferPools.liveBufferCount,
            liveMeshBytes = liveMeshBytes,
            estimatedTextureBytes = textureResources.totalBytes,
        )

    /** This frame's runs, in paint order -- staged by `performDrawUi`, consumed by `performDraw`. */
    internal var uiRuns: List<UiRun<DynamicMesh>> = emptyList()

    /** Renderer-owned retained staging; its cached texture handles must die with this renderer. */
    internal val uiRunCache = RetainedDrawRunCache()

    /** Renderer-owned ping-pong staging arrays for the swapchain UI overlay's dynamic runs, so a
     * changing run reuses buffers instead of allocating per frame (#1224). Only the once-per-frame
     * overlay staging uses it; offscreen staging allocates fresh to avoid cross-contaminating it. */
    internal val uiRunArrayPool = DynamicRunArrayPool()

    internal fun textureMeshForPrimitive(index: Int): DynamicMesh = bufferPools.textureMeshForPrimitive(index)

    internal val lineMesh = LineMesh(graphicsDevice, MAX_DEBUG_LINES)

    override fun createMesh(geometry: MeshGeometry): RenderMesh = performCreateMesh(geometry)

    override fun createMeshSharingVertices(vertices: RenderMesh, geometry: MeshGeometry): RenderMesh =
        (vertices as? Mesh)?.takeIf { it.format == geometry.format }?.sharingVertices(geometry.indices, geometry.bounds)?.let(::trackMesh)
            ?: performCreateMesh(geometry)

    override fun createMaterial(
        texture: TextureAsset?,
        renderTarget: RenderTarget?,
        uniformFloatCount: Int,
        pbrTextures: PbrTextureSet?,
    ): RenderMaterial = performCreateMaterial(texture, renderTarget, uniformFloatCount, pbrTextures)

    override fun createRenderTarget(width: Int, height: Int): RenderTarget = performCreateRenderTarget(width, height)

    override suspend fun readPixels(target: RenderTarget): TextureAsset = performReadPixels(target)

    override suspend fun readPresentedPixels(): TextureAsset = performReadPresentedPixels()

    override suspend fun readFramebufferAttachment(
        target: RenderTarget,
        attachment: FramebufferAttachment,
    ): FramebufferAttachmentData = performReadFramebufferAttachment(target, attachment)

    /** Stages this frame's UI overlay content -- delegates to [performDrawUi]
     * ([RendererDrawUi.kt]). Named differently from the extension function it calls: an
     * extension function can't share its name with a member function it's called from
     * without the member call winning resolution and recursing into itself. */
    override fun drawUi(primitives: List<UiDrawPrimitive>, font: UiFont?) = performDrawUi(primitives, font)

    override fun drawUi(
        primitives: List<UiDrawPrimitive>,
        font: UiFont?,
        imagePasses: List<ImagePassPlacement>,
    ) = performDrawUi(primitives, font, imagePasses)

    override fun drawUiToTexture(target: RenderTarget, primitives: List<UiDrawPrimitive>, font: UiFont?) =
        performDrawUiToTexture(target, primitives, font)

    override fun drawUiToTexture(
        target: RenderTarget,
        primitives: List<UiDrawPrimitive>,
        font: UiFont?,
        imagePasses: List<ImagePassPlacement>,
    ) = performDrawUiToTexture(target, primitives, font, imagePasses)

    override fun compositeUiTargets(
        destination: RenderTarget,
        source: RenderTarget,
        output: RenderTarget,
        mode: UiTargetCompositeMode,
    ) = performCompositeUiTargets(destination, source, output, mode)

    /** Stages this frame's world-space debug lines -- delegates to [performDrawDebugLines]
     * ([RendererDraw3D.kt]). See [drawUi]'s doc comment for why this can't just be the
     * extracted body under the same name. */
    override fun drawDebugLines(lines: List<LineSegment>) = performDrawDebugLines(lines)

    /** Told around each stage of [draw] while installed; see [observeDrawStages]. */
    internal var drawStages: RenderDrawStages? = null

    override fun observeDrawStages(stages: RenderDrawStages?) {
        drawStages = stages
    }

    override fun draw(input: GpuPassInput) = gpuPassExecutor.draw(input)

    override fun renderToTexture(target: RenderTarget, input: GpuPassInput) =
        gpuPassExecutor.renderToTexture(target, input)

    override fun trimMemory() = performTrimMemory()

    private fun pipelineDeclaresSceneDepth(pipeline: RenderPipeline): Boolean =
        pipeline.handle.hasBindingGroup(pipeline.bindingLayout.slot(BindingSemantic.SceneDepth))

    private fun anyScenePipelineDeclaresDepth(map: Map<VertexFormat, RenderPipeline>): Boolean =
        map.values.any(::pipelineDeclaresSceneDepth)

    override fun destroy() {
        gpuFrameTimer?.destroy()
        retainedBundles.destroy()
        sceneScale.release()
        uiRunCache.clear()
        imagePassExecutor.destroy()
        bufferPools.destroy()
        uiRenderPipeline?.destroy()
        uiDecoratedGlyphRenderPipeline?.destroy()
        uiGlyphRenderPipeline?.destroy()
        uiTextureRenderPipelines.values.forEach { it.destroy() }
        uiTargetCompositePipelines.values.forEach(UiTargetCompositePipeline::destroy)
        uiTargetCompositePipelines.clear()
        uiRoundedQuadRenderPipeline?.destroy()
        imagePassTextures.clear()
        textureResources.destroy()
        imageUpload.close()
        createdRenderTargets.toList().forEach { it.destroy() }
        createdRenderTargets.clear()
        lineMesh.destroy()
        depthPrePass?.destroy()
        sceneDepthPass?.destroy()
        maskPass?.destroy()
        if (webGpuDrawPreparerDelegate.isInitialized()) webGpuDrawPreparerDelegate.value.sharedDepth.destroy()
        depthPrePassPlaceholder?.destroy()
    }

    /**
     * Holds the renderer's internal sizing and neutral-texture constants; nothing in it is public
     * API.
     */
    companion object {
        /** WebGPU's largest `maxAnisotropy`: implementations clamp anything above it. */
        internal const val MAX_WEBGPU_ANISOTROPY = 16

        /** Matches the Vulkan backend's own batching budget; see its MAX_UI_QUADS. */
        internal const val MAX_UI_QUADS = 256

        /** Matches the Vulkan backend's textured-primitive starting size; see its TEXTURE_PRIMITIVE_QUADS. */
        internal const val TEXTURE_PRIMITIVE_QUADS = 1

        /** Starting size only -- LineMesh grows past it. See DebugLineLayout.INITIAL_LINES. */
        internal const val MAX_DEBUG_LINES = DebugLineLayout.INITIAL_LINES
        internal val WHITE_RGBA = AwakeColor.White

        internal val NEUTRAL_METALLIC_ROUGHNESS = com.awakekt.awake.render.texture.NeutralPbrTextures.MetallicRoughness
        internal val NEUTRAL_NORMAL = com.awakekt.awake.render.texture.NeutralPbrTextures.Normal
        internal val NEUTRAL_OCCLUSION = com.awakekt.awake.render.texture.NeutralPbrTextures.Occlusion
        internal val NEUTRAL_EMISSIVE = com.awakekt.awake.render.texture.NeutralPbrTextures.Emissive
    }
}
