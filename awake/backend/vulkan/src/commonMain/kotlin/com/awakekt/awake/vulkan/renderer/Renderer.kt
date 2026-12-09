/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.renderer

import com.awakekt.awake.asset.shaders.AttachedContentFeature
import com.awakekt.awake.asset.shaders.ContentFeatureHost
import com.awakekt.awake.asset.shaders.ContentFeatureSource
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.graphics2d.TextureCompositeMode
import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import com.awakekt.awake.core.math.ClipSpace
import com.awakekt.awake.core.text.font.UiFont
import com.awakekt.awake.render.capture.FramebufferAttachment
import com.awakekt.awake.render.capture.FramebufferAttachmentData
import com.awakekt.awake.render.command.COVERING_EXEMPT_MASK_LAYER
import com.awakekt.awake.render.command.GpuDrawPreparationSource
import com.awakekt.awake.render.command.GpuDrawPreparer
import com.awakekt.awake.render.command.GpuEnvironmentState
import com.awakekt.awake.render.command.GpuPassExecutor
import com.awakekt.awake.render.command.GpuPassInput
import com.awakekt.awake.render.command.GpuShadowCascadeData
import com.awakekt.awake.render.command.GpuSubPass
import com.awakekt.awake.render.command.MASK_LAYER_COUNT
import com.awakekt.awake.render.command.PreparedDraw
import com.awakekt.awake.render.imagepass.ImagePassPlacement
import com.awakekt.awake.render.mesh.GpuDynamicMeshes
import com.awakekt.awake.render.passes.MaskTargetSizing
import com.awakekt.awake.render.passes.RenderFeature
import com.awakekt.awake.render.passes.RenderPassSlot
import com.awakekt.awake.render.passes.ShadowArrayResidency
import com.awakekt.awake.render.passes.SharedOpaqueRenderFeature
import com.awakekt.awake.render.passes.debug.DebugLineLayout
import com.awakekt.awake.render.passes.recordPassFeatures
import com.awakekt.awake.render.passes2d.DynamicRunArrayPool
import com.awakekt.awake.render.passes2d.RetainedDrawRunCache
import com.awakekt.awake.render.passes2d.UiRun
import com.awakekt.awake.render.pipeline.BindingLayout
import com.awakekt.awake.render.pipeline.BindingSemantic
import com.awakekt.awake.render.pipeline.CullMode
import com.awakekt.awake.render.pipeline.EffectQuality
import com.awakekt.awake.render.pipeline.GpuCapability
import com.awakekt.awake.render.pipeline.GpuCapabilityKind
import com.awakekt.awake.render.pipeline.GpuCompressedTextures
import com.awakekt.awake.render.pipeline.GpuDeviceClass
import com.awakekt.awake.render.pipeline.ShaderReplacement
import com.awakekt.awake.render.pipeline.recommendedEffectQuality
import com.awakekt.awake.render.pipeline.resolve
import com.awakekt.awake.render.renderer.AntiAliasing
import com.awakekt.awake.render.renderer.GpuResourceStats
import com.awakekt.awake.render.renderer.LineSegment
import com.awakekt.awake.render.renderer.PresentIntervalTracker
import com.awakekt.awake.render.renderer.RenderFrameStats
import com.awakekt.awake.render.renderer.RenderScale
import com.awakekt.awake.render.renderer.RenderStatsCounter
import com.awakekt.awake.render.renderer.SceneUpscaling
import com.awakekt.awake.render.renderer.ShadowBudget
import com.awakekt.awake.render.renderer.ShadowDepthFormat
import com.awakekt.awake.render.renderer.TextureSampling
import com.awakekt.awake.render.renderer.UiTargetCompositeMode
import com.awakekt.awake.render.renderer.UiUploadStats
import com.awakekt.awake.render.texture.PbrTextureSet
import com.awakekt.awake.render.texture.RenderTarget
import com.awakekt.awake.render.texture.TextureAsset
import com.awakekt.awake.vulkan.Vulkan
import com.awakekt.awake.vulkan.commands.TransferContext
import com.awakekt.awake.vulkan.debug.LineMesh
import com.awakekt.awake.vulkan.device.DeferredResourceReaper
import com.awakekt.awake.vulkan.device.DeviceCapabilities
import com.awakekt.awake.vulkan.device.GraphicsDevice
import com.awakekt.awake.vulkan.device.destroyOrRetire
import com.awakekt.awake.vulkan.device.registerReaper
import com.awakekt.awake.vulkan.device.unregisterReaper
import com.awakekt.awake.vulkan.gen.VulkanBuffers
import com.awakekt.awake.vulkan.gen.VulkanDescriptors
import com.awakekt.awake.vulkan.mesh.AlphaInstanceBuffer
import com.awakekt.awake.vulkan.mesh.FrameInstanceBuffer
import com.awakekt.awake.vulkan.mesh.InstanceBuffer
import com.awakekt.awake.vulkan.mesh.Mesh
import com.awakekt.awake.vulkan.mesh.SkinnedInstanceBuffer
import com.awakekt.awake.vulkan.models.VkClearColorValue
import com.awakekt.awake.vulkan.models.VkClearDepthStencilValue
import com.awakekt.awake.vulkan.pipeline.DepthPrePassFeature
import com.awakekt.awake.vulkan.pipeline.PipelineTable
import com.awakekt.awake.vulkan.pipeline.RenderPipeline
import com.awakekt.awake.vulkan.pipeline.ShaderPair
import com.awakekt.awake.vulkan.pipeline.UiShaderPairs
import com.awakekt.awake.vulkan.pipeline.VulkanCommandRecorder
import com.awakekt.awake.vulkan.pipeline.VulkanImagePassExecutor
import com.awakekt.awake.vulkan.pipeline.VulkanRenderFrameContext
import com.awakekt.awake.vulkan.swapchain.SwapchainManager
import com.awakekt.awake.vulkan.texture.DepthTarget
import com.awakekt.awake.vulkan.texture.OffscreenRenderTarget
import com.awakekt.awake.vulkan.texture.Texture
import com.awakekt.awake.vulkan.ui.DynamicMesh
import com.awakekt.awake.vulkan.ui.UiRenderPipeline
import com.awakekt.awake.render.material.Material as RenderMaterial
import com.awakekt.awake.render.mesh.Mesh as RenderMesh
import com.awakekt.awake.render.renderer.Renderer as RenderRenderer

/**
 * Generic packet renderer: the `Renderer.draw(GpuPassInput)` entry point --
 * owns the depth buffer, framebuffers, and per-frame command buffers, and orchestrates a
 * whole frame (wait/acquire -> update packet draw resources -> record -> submit ->
 * present), extracted verbatim from `VulkanApplication`'s `createDepthResources`/
 * `createFramebuffers`/`createCommandBuffer`/`drawFrame`/`recordCommandBuffer` functions.
 *
 * The backend receives already compiled GPU packets. Camera and scene policy stay in the shared
 * render-passes compiler; this class only translates packet handles into Vulkan commands.
 *
 * Takes a raw command-pool handle rather than a
 * [com.awakekt.awake.vulkan.commands.TransferContext] instance: it only needs
 * *a* pool to allocate per-frame command buffers from (the same pool `VulkanApplication`
 * already shared with one-time upload commands), not the one-time-command machinery itself.
 *
 * Still only renders to a single render pass / graphics pipeline (this demo has one of
 * each) -- multiple pipelines per frame is a real future need (once there's more than one
 * `Material`/shader combination) but out of scope for this pass.
 *
 * This class is deliberately just the class body (fields, constructor, `init`, the 3D
 * resource API, and [destroy]) -- the rest of its behavior lives in sibling files as
 * `internal` extension functions on `Renderer`, all in this same package:
 * [RendererUiPipelines.kt] (lazy UI pipeline construction), [RendererSwapchain.kt] (swapchain
 * lifecycle), [RendererDraw3D.kt] (the 3D frame/command-buffer path), [RendererDrawUi.kt]
 * (UI primitive staging), and [RendererVertexWriters.kt] (pure vertex-buffer writers). Every
 * field a moved function touches is `internal`, not `private`, to stay accessible from those
 * extension files -- `internal` stays module-scoped (`awake:backend:vulkan` only), so this is
 * not a real encapsulation loss.
 */
class Renderer internal constructor(
    graphicsDevice: GraphicsDevice,
    swapchainManager: SwapchainManager,
    /** Every 3D [RenderPipeline] this renderer can draw with -- see [pipelinesByFormat]'s doc
     * comment for how a generic draw command picks one. Replaces what used to be 5 separate flat
     * constructor params (`renderPipeline`/`additionalPipelinesByFormat`/
     * `wireframePipelinesByFormat`/`instancedPipelinesByFormat`/
     * `skinnedInstancedPipelinesByFormat`) -- grouped because they always travel together and
     * two of the old params shared the exact same `Map<VertexFormat, RenderPipeline>` type,
     * a real risk when passed positionally. Each field below is unpacked into this class's own
     * same-named `internal val` in the constructor body, so every sibling extension file
     * ([RendererDraw3D.kt], [RendererUiPipelines.kt], etc.) keeps reading `renderPipeline`/
     * `depthTarget`/... exactly as before -- this is a constructor-shape change only. */
    internal val pipelines: PipelineTable,
    /** Every feature sharing a pass this renderer begins, in paint order within its own
     * [RenderPassSlot]: sky before opaque geometry (the sky draws with depth test/write off),
     * scene before UI (UI draws on top). Each feature owns and destroys its own pipelines --
     * see [destroy]. The depth pre-pass is not in this list: it owns its own pass, see
     * [depthPrePass]. */
    internal val renderFeatures: List<RenderFeature<VulkanRenderFrameContext>>,
    internal val transferContext: TransferContext,
    /** The 4 UI shader pairs this renderer lazily builds pipelines from -- replaces the old
     * `uiShaders`/`uiGlyphShaders`/`uiTextureShaders`/`uiRoundedQuadShaders` flat params. */
    uiShaderPairs: UiShaderPairs,
    internal val maxFramesInFlight: Int,
    /** Not part of [renderFeatures] -- it owns its own render pass and runs before the scene
     * pass is even recorded. Non-null only when the app's bootstrap opted into one (see
     * `VulkanEngine`'s own `depthPrePassShaderSet` doc comment). `null` (default) is the
     * "no pre-pass ever existed" path: every material built by this instance keeps its original
     * 3-binding descriptor set layout, and packet preparation keeps writing the exact same
     * 8-float light block it always did -- zero behavior change for every caller that doesn't
     * opt in. */
    internal val depthPrePass: DepthPrePassFeature? = null,
    /** The camera-space depth pass, when the plan opted into one. Same type as [depthPrePass];
     * its shader reads the camera matrix instead of the light's, and it is not gated on
     * [shadowsEnabled] because nothing about it is a shadow. */
    private val sceneDepthPass: DepthPrePassFeature? = null,
    /** The mask's pass, when the plan opted into one: scene depth's pipelines over the masked
     * draws, a layer per mask layer, recorded only on frames something is masked. */
    internal val maskPass: DepthPrePassFeature? = null,
    /** The anti-aliasing mode the engine built the scene pass for, after any fallback (#1791). */
    antiAliasing: AntiAliasing = AntiAliasing.Off,
    /** The anti-aliasing modes this device offers (#1791). */
    override val supportedAntiAliasing: Set<AntiAliasing> =
        setOf(AntiAliasing.Off),
) : RenderRenderer,
    GpuDrawPreparationSource,
    ContentFeatureHost {
    /** The mode in effect: the one the scene pass was built for, or Off and FXAA switched since (#1791). */
    override var antiAliasing: AntiAliasing = antiAliasing
        private set

    override fun switchAntiAliasing(requested: AntiAliasing): Boolean {
        antiAliasing = AntiAliasing.switchWithoutRebuild(antiAliasing, requested, supportedAntiAliasing)
        return antiAliasing == requested
    }

    private var gpuDrawPreparerInstance: VulkanDrawPreparer? = null
    private var offscreenDrawPreparerInstance: VulkanDrawPreparer? = null

    override val gpuDrawPreparer: GpuDrawPreparer
        get() = gpuDrawPreparerInstance ?: VulkanDrawPreparer(this).also { gpuDrawPreparerInstance = it }

    override val offscreenDrawPreparer: GpuDrawPreparer
        get() = offscreenDrawPreparerInstance ?: VulkanDrawPreparer(this, offscreen = true).also { offscreenDrawPreparerInstance = it }

    internal fun resetDrawPreparersAfterTrim() {
        gpuDrawPreparerInstance?.resetAfterTrim()
        offscreenDrawPreparerInstance?.resetAfterTrim()
    }

    internal val gpuPassExecutor: GpuPassExecutor by lazy { RendererGpuPassExecutor(this) }

    override val clipSpace: ClipSpace = ClipSpace.Vulkan

    /** Where [attachContentFeature] goes, set by the engine that built this renderer. */
    internal var contentFeatureHost: ContentFeatureHost? = null

    /** One-shot hook invoked once after the first submitted frame, used to persist warmed pipeline caches. */
    internal var onFirstFrameSubmitted: (() -> Unit)? = null

    /** Optional hook invoked during [trimMemory] so the owning engine can drop CPU shader caches. */
    internal var onTrimMemory: (() -> Unit)? = null

    override val supportsSceneDepth: Boolean
        get() = contentFeatureHost?.supportsSceneDepth == true

    override suspend fun attachContentFeature(source: ContentFeatureSource): AttachedContentFeature =
        checkNotNull(contentFeatureHost) {
            "This renderer was built without an engine, so it cannot attach content features."
        }.attachContentFeature(source)

    /** Set by the engine that built this renderer, over its pipeline registry. */
    internal var shaderReplacement: ShaderReplacement? = null

    // Safe: each branch returns the capability its kind names.
    @Suppress("UNCHECKED_CAST")
    override fun <T : GpuCapability> capability(kind: GpuCapabilityKind<T>): T? = when (kind) {
        ShaderReplacement -> shaderReplacement as T?
        GpuCompressedTextures -> compressedTextures as T
        GpuDynamicMeshes -> dynamicMeshes as T
        else -> null
    }

    /** Meshes rewritten in place, one vertex buffer per frame in flight. */
    private val dynamicMeshes = VulkanDynamicMeshes(this)

    /** Block-compressed textures, in the families this device enabled. */
    private val compressedTextures = VulkanCompressedTextures(this)

    /** The time between presented frames, measured at each present call's return (#1699). */
    internal val presentIntervals = PresentIntervalTracker()

    /** Counts every draw this renderer records; published once per submitted frame. */
    internal val statsCounter = RenderStatsCounter().also { it.presentIntervals = presentIntervals }

    /** Null when the device's graphics queue cannot write timestamps. */
    internal val gpuFrameTimer = GpuFrameTimer.createOrNull(graphicsDevice, maxFramesInFlight)

    /**
     * Whether presented frames write their GPU timestamps. Always on in use; a test turns it off to
     * measure what the timing itself costs a frame, against the same frames untimed.
     */
    internal var presentedFrameTiming = true

    /**
     * Whether presented frames emit intermediate per-part `BOTTOM_OF_PIPE` timestamps. Defaults to
     * `false` on mobile TBDR GPUs (where mid-frame `BOTTOM_OF_PIPE` drains stall tile overlap) and
     * automatically arms for a window whenever [frameGpuTiming] is read by a diagnostics overlay.
     */
    internal var detailedPartTiming: Boolean = graphicsDevice.deviceClass != GpuDeviceClass.Mobile
    private var detailedPartTimingWindow: Int = 0

    internal fun consumeDetailedPartTiming(): Boolean = when {
        detailedPartTiming -> true
        detailedPartTimingWindow > 0 -> {
            detailedPartTimingWindow -= 1
            true
        }
        else -> false
    }

    /** What the recording thread waited on this frame: the GPU's fences and the swapchain (#1709). */
    internal val frameWaits = FrameWaits()

    /** Built when read, from the timer's last parts and the waits: a host that never reads it pays nothing. */
    override val frameGpuTiming: com.awakekt.awake.render.renderer.FrameGpuTiming
        get() {
            if (!detailedPartTiming) detailedPartTimingWindow = DETAILED_TIMING_WINDOW_FRAMES
            return com.awakekt.awake.render.renderer.FrameGpuTiming(
                partMs = gpuFrameTimer?.lastPartMs?.copyOf() ?: FloatArray(com.awakekt.awake.render.renderer.GpuFramePart.entries.size) { Float.NaN },
                frameResourceWaitMs = frameWaits.lastFenceMs,
                acquireWaitMs = frameWaits.lastAcquireMs,
            )
        }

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

    override val surfaceAspect: Float
        get() = swapchainManager.extent.let { extent ->
            if (extent.height > 0) extent.width.toFloat() / extent.height.toFloat() else 16f / 9f
        }

    override val outputWidth: Int get() = swapchainManager.extent.width

    override val outputHeight: Int get() = swapchainManager.extent.height

    override val surfaceWidth: Int get() = RenderScale.sceneExtent(outputWidth, renderScale)

    override val surfaceHeight: Int get() = RenderScale.sceneExtent(outputHeight, renderScale)

    override var renderScale: Float = RenderScale.FULL
        set(value) {
            field = RenderScale.coerce(value)
        }

    override var sceneUpscaling: SceneUpscaling = SceneUpscaling.Off

    internal val sceneScale = SceneScaleTarget { width, height ->
        performCreateRenderTarget(width, height) as OffscreenRenderTarget
    }

    /** This backend's half of the shared draw-recording port -- retargeted at whichever command
     * buffer is being recorded (see [VulkanCommandRecorder.commandBuffer]) rather than rebuilt,
     * so a frame allocates no recorder at all. */
    internal val commandRecorder = VulkanCommandRecorder(statsCounter)

    /** Stateless; held here so the offscreen [renderToTexture] path reaches the same per-draw
     * recording loop the scene pass does (through `OpaqueRenderFeature`) without either side
     * duplicating it. */
    internal val sharedOpaqueFeature = SharedOpaqueRenderFeature()

    override var clearColor: Color = Color.Black

    /**
     * Whether a still scene's last prepared frame is drawn again without preparing anything, as it
     * is on WebGPU (#1555). Off by default: every frame is planned, as before. When on, the batch
     * prepared after a reused frame waits for every frame in flight, since that frame still reads the
     * slot it was prepared in. It stays opt-in until a run on a real GPU with the validation layers on
     * shows none of them complain.
     */
    var redrawsStillFrames: Boolean = false

    /** See this class's own `wireframePipelinesByFormat` constructor parameter doc comment. */
    override var wireframe: Boolean = false

    /** [clearColor] converted to this backend's clear-value type -- read fresh every render
     * pass (not cached), so a [clearColor] mutation takes effect on the very next frame. */
    internal val clearColorValue: VkClearColorValue
        get() = clearColorValue(GpuEnvironmentState.Default)

    /** The clear value for a pass carrying [environment]: its own clear colour, else [clearColor]. */
    internal fun clearColorValue(environment: GpuEnvironmentState): VkClearColorValue =
        environment.clearColorOr(clearColor).let { VkClearColorValue.rgba(it.r, it.g, it.b, it.a) }

    internal val graphicsDevice = graphicsDevice
    internal val swapchainManager = swapchainManager

    override val deviceClass: GpuDeviceClass
        get() = graphicsDevice.deviceClass

    /** `VkPhysicalDeviceProperties.deviceName`; null before the device exists (#1700). */
    override val deviceName: String?
        get() = graphicsDevice.capabilities.takeIf { it !== DeviceCapabilities.Uninitialized }?.deviceName?.takeIf { it.isNotBlank() }

    /** `VkPhysicalDeviceProperties.vendorID` (#1700). */
    override val vendorId: Int?
        get() = graphicsDevice.vendorId.takeIf { it != 0 }

    /** `VkPhysicalDeviceProperties.driverVersion`, read unsigned (#1700). */
    override val driverVersion: Long?
        get() = graphicsDevice.capabilities.takeIf { it !== DeviceCapabilities.Uninitialized }?.driverVersion?.toUInt()?.toLong()

    /** Hardware capabilities, negotiated Vulkan version, and enabled features for this device. */
    val capabilities: DeviceCapabilities
        get() = graphicsDevice.capabilities

    /** The shadow depth array's device memory, as its allocation reported it (#1688): a 1x1 stand-in's
     * few bytes while no light casts, since the array is released then (#1698). */
    override val shadowMapBytes: Long get() = depthTarget?.allocatedBytes ?: 0L

    override val maskTargetBytes: Long get() = maskTarget?.allocatedBytes ?: 0L

    override val sceneDepthTargetBytes: Long get() = sceneDepthTarget?.allocatedBytes ?: 0L

    /** The format the engine built the shadow depth pass for (#1698). */
    override val shadowDepthFormat: ShadowDepthFormat
        get() = depthTarget?.format ?: ShadowDepthFormat.Default

    /**
     * Its cascades are planned from the next frame (#1688); its map size is the shadow array's from
     * the next frame that draws a shadow, which reallocates it once (#1698).
     */
    override var shadowBudget: ShadowBudget = ShadowBudget.Default

    /** When the shadow array is allocated and released (#1698). */
    internal val shadowResidency = ShadowArrayResidency()

    /** When the camera-space scene-depth target is allocated and released back to its 1x1 stand-in. */
    internal val sceneDepthResidency = ShadowArrayResidency()

    /** When the mask target is allocated and released back to its 1x1x3 stand-in. */
    internal val maskResidency = ShadowArrayResidency()

    /** The scene-depth target's extent for the scene it is drawn over. */
    internal val sceneDepthSizing = MaskTargetSizing()

    /** The mask target's edge for the scene it is drawn over (#1709): see [settleMaskTarget]. */
    internal val maskSizing = MaskTargetSizing()

    internal val anyScenePipelineSamplesSceneDepth: Boolean = pipelines.anyDeclaresSceneDepth()

    override var effectQuality: EffectQuality = graphicsDevice.deviceClass.recommendedEffectQuality()
    internal val renderPipeline = pipelines.primary

    /** Binding ABI used for the first scene bind before a feature selects its own pipeline. */
    internal val bindingLayout = pipelines.primary.bindingLayout

    /** Non-null exactly when [depthPrePass] is -- read by [createMaterial] (its descriptor set
     * layout gains the depth bindings) and by the uniform-writing paths, never for drawing. */
    internal val depthTarget: DepthTarget? = depthPrePass?.depthTarget
    internal val depthPrePassFeature: DepthPrePassFeature? get() = depthPrePass
    internal val sceneDepthPassFeature: DepthPrePassFeature? get() = sceneDepthPass

    /** Non-null exactly when [sceneDepthPass] is -- bound per frame at
     * [BindingSemantic.SceneDepth] for whatever declares it. */
    internal val sceneDepthTarget: DepthTarget? = sceneDepthPass?.depthTarget

    /** Non-null exactly when [maskPass] is -- bound at [BindingSemantic.MaskDepth] for whatever declares it. */
    internal val maskTarget: DepthTarget? = maskPass?.depthTarget
    internal val uiShaders: ShaderPair = uiShaderPairs.quad
    internal val uiGlyphShaders: ShaderPair = uiShaderPairs.glyph
    internal val uiDecoratedGlyphShaders: ShaderPair? = uiShaderPairs.decoratedGlyph
    internal val uiTextureShaders: ShaderPair = uiShaderPairs.texture
    internal val uiRoundedQuadShaders: ShaderPair = uiShaderPairs.roundedQuad
    internal val uiTargetCompositeShaders: ShaderPair? = uiShaderPairs.targetComposite

    /** Every 3D pipeline this renderer can draw with, keyed by the [VertexFormat] it expects
     * -- packet preparation resolves each draw command against this table via
     * its mesh format; a format
     * with no entry here is skipped (not drawn), not force-drawn through [renderPipeline] --
     * see packet preparation's own guard for why silently rendering wrong-format vertex
     * data through the wrong pipeline would be worse than not drawing it at all. */
    internal val pipelinesByFormat: Map<VertexFormat, RenderPipeline> =
        mapOf(pipelines.primary.vertexFormat to pipelines.primary) + pipelines.byFormat
    internal val wireframePipelinesByFormat: Map<VertexFormat, RenderPipeline> =
        pipelines.wireframeByFormat
    internal val backCulledPipelinesByFormat: Map<VertexFormat, RenderPipeline> =
        pipelines.backCulledByFormat
    internal val transparentPipelinesByFormat: Map<VertexFormat, RenderPipeline> =
        pipelines.transparentByFormat
    internal val instancedPipelinesByFormat: Map<VertexFormat, RenderPipeline> =
        pipelines.instancedByFormat
    internal val skinnedInstancedPipelinesByFormat: Map<VertexFormat, RenderPipeline> =
        pipelines.skinnedInstancedByFormat

    /** Resolves [format]/[cullMode] to the pipeline that should actually draw it this frame --
     * the [wireframePipelinesByFormat] entry when [wireframe] is on and one was built for
     * [format] (wireframe wins outright, same as before this param existed -- a wireframe view
     * shows both sides regardless of a mesh's own cull mode), otherwise the
     * [backCulledPipelinesByFormat] entry when [cullMode] asks for it and one was built,
     * otherwise the normal [pipelinesByFormat] entry -- the same "can't build/find the variant,
     * fall back to filled rather than dropping the draw" shape [wireframe] already established. */
    internal fun pipelineFor(
        format: VertexFormat,
        cullMode: CullMode = CullMode.None,
        transparent: Boolean = false,
        additive: Boolean = false,
        depthWrite: Boolean = false,
        solidOpaque: Boolean = false,
    ): RenderPipeline? = pipelines.resolve(format, cullMode, transparent, wireframe, additive, depthWrite, solidOpaque)

    internal val device get() = graphicsDevice.device
    internal val physicalDevice get() = graphicsDevice.physicalDevice
    internal val graphicsQueue get() = graphicsDevice.graphicsQueue
    internal val presentQueue get() = graphicsDevice.presentQueue

    internal var depthImages: List<Long> = emptyList()
    internal var depthImageMemories: List<Long> = emptyList()
    internal var depthImageViews: List<Long> = emptyList()
    internal var multisampleColors: List<com.awakekt.awake.vulkan.texture.ColorAttachment> = emptyList()
    internal var sceneToPresentRenderPass: Long = 0
    internal var sceneToPresentRenderPassFormat: com.awakekt.awake.vulkan.enums.VkFormat =
        com.awakekt.awake.vulkan.enums.VkFormat.VK_FORMAT_UNDEFINED
    internal var sceneOpaqueStoreDepthRenderPass: Long = 0
    internal var sceneOpaqueStoreDepthFormat: com.awakekt.awake.vulkan.enums.VkFormat =
        com.awakekt.awake.vulkan.enums.VkFormat.VK_FORMAT_UNDEFINED
    internal var scenePostOpaqueContinueRenderPass: Long = 0
    internal var scenePostOpaqueContinueFormat: com.awakekt.awake.vulkan.enums.VkFormat =
        com.awakekt.awake.vulkan.enums.VkFormat.VK_FORMAT_UNDEFINED
    internal var scenePostOpaquePresentRenderPass: Long = 0
    internal var scenePostOpaquePresentFormat: com.awakekt.awake.vulkan.enums.VkFormat =
        com.awakekt.awake.vulkan.enums.VkFormat.VK_FORMAT_UNDEFINED

    /** Descriptor sets referencing main-pass depth views when post-opaque features reuse main depth. */
    internal val mainDepthDescriptorCache: MainDepthDescriptorCache? = sceneDepthTarget?.let { target ->
        MainDepthDescriptorCache(graphicsDevice, target.descriptorSetLayout, target.sampler)
    }

    /** Count of frames/offscreen renders that reused main-pass depth as `SceneDepth` instead of running a pre-pass. */
    internal var mainDepthReuses: Long = 0L

    // Reused every call, NOT transferContext.runOneTimeCommands() -- that allocates a fresh
    // command buffer it never frees, fine for one-time startup uploads but not for
    // renderToTexture()/readPixels() running every frame. Built lazily on first use.
    internal var offscreenCommandBuffer: Long = 0
    internal var offscreenFence: Long = 0

    // submitOffscreenCommands's own pair, and the frame slot its outstanding work wrote.
    internal var submittedOffscreenCommandBuffer: Long = 0
    internal var submittedOffscreenFence: Long = 0
    internal var submittedOffscreenFrame: Int = NO_SUBMITTED_OFFSCREEN_FRAME
    internal var submittedOffscreenUploadChunks: List<com.awakekt.awake.vulkan.commands.UploadBatcher.StagingChunk> = emptyList()
    internal var activeOffscreenUploadChunks: MutableList<com.awakekt.awake.vulkan.commands.UploadBatcher.StagingChunk>? = null

    /** How many times a presented frame had to block on outstanding offscreen work sharing its slot: for tests (#1709). */
    internal var offscreenWaitsForFrame: Long = 0L

    /** Offscreen UI passes queued by `drawUiToTexture`/`compositeUiTargets` for inline frame recording. */
    internal val pendingOffscreenUiPasses = ArrayList<PendingOffscreenUiPass>()
    internal var pendingOffscreenOverflowSlots: Int = 0

    /** How many offscreen UI passes were recorded inline into frame command buffers (zero fence stall). */
    internal var inlineOffscreenUiPassesRecorded: Long = 0L

    /** How many synchronous `runOffscreenCommands` (`vkWaitForFence`) submits occurred: for tests. */
    internal var synchronousOffscreenCommandSubmits: Long = 0L

    internal var submittedOffscreenTiming: Long? = null
    internal var framebuffers: List<Long> = emptyList()
    internal var commandBuffers: LongArray = LongArray(maxFramesInFlight)

    // Lazily built on the first drawUi() call of any kind (uiRenderPipeline/uiFramebuffers)
    // and on the first call that draws a glyph (uiGlyphRenderPipeline, plus that glyph's font
    // in fontAtlases) -- see ensureUiQuadPipeline()/ensureGlyphPipeline()'s doc comments. A
    // game that never calls drawUi never builds either pipeline at all.
    internal var uiRenderPipeline: UiRenderPipeline? = null
    internal var uiFramebuffers: List<Long> = emptyList()
    internal var swapchainColorFramebuffers: List<Long> = emptyList()
    internal var uiGlyphRenderPipeline: UiRenderPipeline? = null
    internal var offscreenGlyphRenderPipeline: UiRenderPipeline? = null
    internal var uiDecoratedGlyphRenderPipeline: UiRenderPipeline? = null
    internal var offscreenDecoratedGlyphRenderPipeline: UiRenderPipeline? = null

    /** Every font's uploaded atlas, by identity -- see [ensureFontAtlas]. Released with [textureResources]. */
    internal val fontAtlases = HashMap<UiFont, Texture>()

    /** Uploaded textures referenced by [com.awakekt.awake.render.imagepass.ImagePassSource.Texture]. */
    internal val imagePassTextures = HashMap<TextureAsset, Texture>()

    // Offscreen counterparts of uiRenderPipeline/uiRoundedQuadRenderPipeline, bound to
    // renderPipeline.renderPass instead of the swapchain UI pass -- used by
    // renderUiToTexture()'s headless capture path, which has no swapchain UI pipeline to reuse.
    internal var offscreenQuadRenderPipeline: UiRenderPipeline? = null
    internal var offscreenRoundedQuadRenderPipeline: UiRenderPipeline? = null
    internal val offscreenTextureRenderPipelines = mutableMapOf<TextureCompositeMode, UiRenderPipeline>()

    // Lazily built on the first drawUi() call that has any Texture primitives -- see
    // ensureTextureQuadPipeline()'s doc comment. Reused every frame after that; a game that
    // never composites a RenderTarget never pays for this pipeline or texture mesh pool.
    internal val uiTextureRenderPipelines = mutableMapOf<TextureCompositeMode, UiRenderPipeline>()
    internal var uiTargetCompositePipeline: UiRenderPipeline? = null

    // Lazily built on the first drawUi() call that has any RoundedQuad primitives -- see
    // ensureRoundedQuadPipeline()'s doc comment. Same lazy-pay-only-if-used pattern as the
    // texture/glyph pipelines above.
    internal var uiRoundedQuadRenderPipeline: UiRenderPipeline? = null

    /** Samplers replaced for a new [maxAnisotropy], destroyed once no frame in flight can use them. */
    internal val retiredSamplers = RetiredSamplers(graphicsDevice)

    /** Defers destruction of `Mesh`/`Material`/`VulkanDynamicMesh`/owned `Texture` until in-flight frames drain. */
    internal val deferredResourceReaper = DeferredResourceReaper()

    internal val textureResources = TextureResourceManager<Texture>(Texture::estimatedGpuBytes) { texture ->
        graphicsDevice.destroyOrRetire(texture::destroy)
    }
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

    override val maxSupportedAnisotropy: Int get() = graphicsDevice.maxSamplerAnisotropy

    /**
     * Clamped to the device; a change makes the sampler of every mipmapped texture on the device
     * again, a content feature's included, where it changes how it samples, and each material or
     * content set takes the new sampler before its frame binds it (#1660). Textures uploaded later
     * are created with it.
     *
     * Setting the value it already has does nothing. Each change costs one `vkCreateSampler` per
     * linear, mipmapped texture on the frame it is set, and one descriptor write per material or
     * content slot the next time each is drawn; a slider dragged through 1, 2, 4, 8 and 16 pays that
     * four times, and its replaced samplers are destroyed once the frames in flight have drained.
     */
    override var maxAnisotropy: Int = 1
        set(value) {
            val clamped = TextureSampling.anisotropy(value, maxSupportedAnisotropy)
            if (clamped == field) return
            field = clamped
            graphicsDevice.anisotropy = clamped
            graphicsDevice.sampledTextures.forEach { retiredSamplers.retire(it.resample(clamped)) }
        }

    /**
     * Clamped by [TextureSampling.mipSkip]. Material textures, PBR maps, compressed material images and
     * content-feature textures that are never written after upload take it as they are uploaded;
     * textures already uploaded keep their levels. UI images, glyph atlases, written textures, render
     * targets and `Nearest` textures always upload whole, and a texture's `width` and `height` stay its
     * source size, so pixel rects map to the same UVs (#1660).
     */
    override var textureMipSkip: Int = 0
        set(value) {
            field = TextureSampling.mipSkip(value)
            graphicsDevice.mipSkip = field
        }
    internal val createdRenderTargets = mutableListOf<OffscreenRenderTarget>()

    internal val bufferPools = GpuBufferPoolManager(graphicsDevice, maxFramesInFlight)

    internal val imagePassExecutor = VulkanImagePassExecutor(
        graphicsDevice = graphicsDevice,
        maxFramesInFlight = maxFramesInFlight,
        meshProvider = bufferPools::imagePassMeshForStep,
        textureProvider = ::ensureImagePassTexture,
    )

    /** This frame's runs, in paint order -- staged by `drawUi`, consumed by `recordCommandBuffer`. */
    internal var uiRuns: List<UiRun<DynamicMesh>> = emptyList()

    /** Renderer-owned retained staging; its cached texture handles must die with this renderer. */
    internal val uiRunCache = RetainedDrawRunCache()

    /** Renderer-owned ping-pong staging arrays for the swapchain UI overlay's dynamic runs, so a
     * changing run reuses buffers instead of allocating per frame (#1224). Only the once-per-frame
     * overlay staging uses it; offscreen staging allocates fresh to avoid cross-contaminating it. */
    internal val uiRunArrayPool = DynamicRunArrayPool()

    internal fun textureMeshForPrimitive(index: Int): DynamicMesh = bufferPools.textureMeshForPrimitive(index)
    internal fun instanceBufferForRun(index: Int): InstanceBuffer = bufferPools.instanceBufferForRun(index)
    internal fun skinnedInstanceBufferForRun(index: Int): SkinnedInstanceBuffer = bufferPools.skinnedInstanceBufferForRun(index)
    internal fun alphaInstanceBufferForRun(index: Int): AlphaInstanceBuffer = bufferPools.alphaInstanceBufferForRun(index)
    internal fun frameInstanceBufferForRun(index: Int): FrameInstanceBuffer = bufferPools.frameInstanceBufferForRun(index)

    internal val lineMesh = LineMesh(graphicsDevice, MAX_DEBUG_LINES, maxFramesInFlight)

    init {
        depthPrePass?.stats = statsCounter
        depthPrePass?.countsShadowPasses = true
        sceneDepthPass?.stats = statsCounter
        maskPass?.stats = statsCounter
        commandRecorder.engineDescriptorSets = buildMap {
            depthTarget?.binding()?.descriptorSetHandle?.let { put(BindingSemantic.ShadowDepth, it) }
            sceneDepthTarget?.binding()?.descriptorSetHandle
                ?.let { put(BindingSemantic.SceneDepth, it) }
            maskTarget?.binding()?.descriptorSetHandle?.let { put(BindingSemantic.MaskDepth, it) }
        }
        if (swapchainManager.imageViews.isNotEmpty()) {
            ensureSceneToPresentRenderPass()
            graphicsDevice.registerReaper(deferredResourceReaper)
            transferContext.uploadBatcher.enableFrameDeferred()
        }
        createCommandBuffers(transferContext.commandPool.handle, maxFramesInFlight)
    }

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

    override fun draw(input: GpuPassInput) = gpuPassExecutor.draw(input)

    override fun renderToTexture(target: RenderTarget, input: GpuPassInput) =
        gpuPassExecutor.renderToTexture(target, input)

    override fun submitToTexture(target: RenderTarget, input: GpuPassInput) =
        gpuPassExecutor.submitToTexture(target, input)

    override suspend fun readPixels(target: RenderTarget): TextureAsset = performReadPixels(target)

    override suspend fun readPresentedPixels(): TextureAsset = performReadPresentedPixels()

    override suspend fun readFramebufferAttachment(
        target: RenderTarget,
        attachment: FramebufferAttachment,
    ): FramebufferAttachmentData = performReadFramebufferAttachment(target, attachment)

    /** Delegates to [performDrawUi] ([RendererDrawUi.kt]) -- see [performDraw]'s doc comment
     * for why. */
    override fun drawUi(primitives: List<UiDrawPrimitive>, font: UiFont?) =
        performDrawUi(primitives, font)

    override fun drawUi(
        primitives: List<UiDrawPrimitive>,
        font: UiFont?,
        imagePasses: List<ImagePassPlacement>,
    ) = performDrawUi(primitives, font, imagePasses)

    /** The fence [performDrawUi] waits on anyway, hoisted so a caller can time it as itself. */
    override fun awaitFrameResources() = waitForCurrentFrameResourceSlot()

    override fun drawUiToTexture(target: RenderTarget, primitives: List<UiDrawPrimitive>, font: UiFont?) =
        enqueueDrawUiToTexture(target, primitives, font)

    override fun drawUiToTexture(
        target: RenderTarget,
        primitives: List<UiDrawPrimitive>,
        font: UiFont?,
        imagePasses: List<ImagePassPlacement>,
    ) = enqueueDrawUiToTexture(target, primitives, font, imagePasses)

    override fun compositeUiTargets(
        destination: RenderTarget,
        source: RenderTarget,
        output: RenderTarget,
        mode: UiTargetCompositeMode,
    ) = enqueueCompositeUiTargets(destination, source, output, mode)

    /** Delegates to [performDrawDebugLines] ([RendererDraw3D.kt]) -- see [performDraw]'s doc
     * comment for why. */
    override fun drawDebugLines(lines: List<LineSegment>) = performDrawDebugLines(lines)

    /**
     * Binds the depth target's own descriptor set at the standard shadow-depth binding slot before the pass's
     * first feature. [VulkanCommandRecorder] rebinds it after a pipeline transition when the
     * selected pipeline owns that set, because a one-set content pipeline invalidates set 1.
     *
     * A no-op without one. It used to ride inside every material's set 0, which meant the target
     * had to exist before any material layout could be built; its own set removes that ordering
     * entirely.
     */
    internal fun bindDepthSets(commandBuffer: Long) {
        depthTarget?.let { map ->
            VulkanDescriptors.vkCmdBindDescriptorSet(
                commandBuffer,
                renderPipeline.pipelineLayoutHandle,
                depthBindingSlot(bindingLayout),
                map.binding().descriptorSetHandle,
            )
        }
    }

    /** Records every feature registered for [slot], in registration order, into the pass
     * [recordCommandBuffer] has already begun. */
    internal fun recordSharedPassFeatures(slot: RenderPassSlot, context: VulkanRenderFrameContext) =
        recordPassFeatures(renderFeatures, slot, context)

    internal val textureUploads = com.awakekt.awake.vulkan.texture.TextureUploads(graphicsDevice)
    internal val dirtyUniformBlocks = LinkedHashSet<com.awakekt.awake.vulkan.material.SlotBlock>()

    internal fun flushStagedUniformBlocks() {
        if (dirtyUniformBlocks.isEmpty()) return
        for (block in dirtyUniformBlocks) {
            block.flush(device)
        }
        dirtyUniformBlocks.clear()
    }

    internal fun prepareResources(frameIndex: Int, commandBuffer: Long) {
        flushPendingUploadsInto(commandBuffer)
        flushStagedUniformBlocks()
        imagePassExecutor.beginFrame(frameIndex)
        textureUploads.beginFrame(frameIndex, commandBuffer, ::flushPendingUploadsInto)
        com.awakekt.awake.render.passes.prepareFrameResources(renderFeatures, frameIndex, textureUploads)
        textureUploads.endFrame()
        flushPendingUploadsInto(commandBuffer)
    }

    /**
     * Records the depth pre-pass into [commandBuffer], on its own render pass, before the caller
     * begins the pass that samples it.
     *
     * It used to submit its own one-time buffer and block on a fence until the GPU had finished,
     * so the CPU could not record the scene pass while the GPU drew the shadow map -- a full
     * round-trip per frame to express an ordering the GPU can honour by itself. The dependency is
     * a depth write followed by a fragment-shader sample on one queue, which `DepthTarget`'s
     * render pass now declares as an outgoing subpass dependency.
     *
     * A no-op when no pre-pass was opted into ([depthPrePass] is null). When it is runtime-disabled
     * (the packet's environment flag) it renders nothing but still initialises the target's layers
     * once, because the scene pass binds them either way. Must be called outside an active render
     * pass.
     */
    internal fun recordDepthPrePass(
        commandBuffer: Long,
        frameIndex: Int,
        drawCalls: List<PreparedDraw>,
        subPasses: List<com.awakekt.awake.render.command.GpuSubPass>,
        environment: GpuEnvironmentState,
    ): Boolean {
        val feature = depthPrePass ?: return false
        return if (!environment.shadowsEnabled || subPasses.isEmpty()) {
            feature.initializeLayers(commandBuffer, renderPipeline.vertexFormat)
            false
        } else {
            feature.recordCommands(commandBuffer, frameIndex, subPasses, renderPipeline.vertexFormat, environment)
            true
        }
    }

    /**
     * The camera-space depth pass, recorded alongside [recordDepthPrePass] and under the same
     * rules: outside an active render pass, before the scene pass that samples it.
     *
     * Dynamically gated on [needsSceneDepth] so frames whose active features and pipelines do not
     * read scene depth pay zero depth passes and zero barriers after the target initializes.
     */
    internal fun recordSceneDepthPass(
        commandBuffer: Long,
        frameIndex: Int,
        drawCalls: List<PreparedDraw>,
        camera: GpuShadowCascadeData,
        environment: GpuEnvironmentState? = null,
    ): Boolean {
        val feature = sceneDepthPass ?: return false
        return if (!needsSceneDepth(environment)) {
            feature.initializeLayers(commandBuffer, renderPipeline.vertexFormat, clearDirty = true)
            false
        } else {
            feature.recordCommands(commandBuffer, frameIndex, drawCalls, renderPipeline.vertexFormat, camera, environment)
            true
        }
    }

    internal fun hasEffectiveMasks(masks: List<GpuSubPass>, environment: GpuEnvironmentState): Boolean =
        filterMasksForFrame(masks, environment).isNotEmpty()

    private val filteredMasks = ArrayList<GpuSubPass>(MASK_LAYER_COUNT)

    private fun needsCoveringExemptMask(environment: GpuEnvironmentState): Boolean {
        for (i in renderFeatures.indices) {
            if (renderFeatures[i].needsCoveringExemptMask(environment)) return true
        }
        return false
    }

    /**
     * Records [masks], the frame's mask sub-passes, into the mask's layers, outside the scene pass
     * as [recordSceneDepthPass] is. Skips [COVERING_EXEMPT_MASK_LAYER] when no attached feature
     * reads it (e.g. when depth fog is absent or hidden), and clears previously-dirty layers once
     * when a frame masks nothing so idle frames pay zero mask passes and zero barriers.
     */
    internal fun recordMaskPass(commandBuffer: Long, frameIndex: Int, masks: List<GpuSubPass>, environment: GpuEnvironmentState): Boolean {
        val feature = maskPass ?: return false
        val effective = filterMasksForFrame(masks, environment)
        return if (effective.isNotEmpty()) {
            feature.recordCommands(commandBuffer, frameIndex, effective, renderPipeline.vertexFormat, environment)
            true
        } else {
            feature.initializeLayers(commandBuffer, renderPipeline.vertexFormat, clearDirty = true)
            false
        }
    }

    private fun filterMasksForFrame(masks: List<GpuSubPass>, environment: GpuEnvironmentState): List<GpuSubPass> {
        val dropExempt = !needsCoveringExemptMask(environment)
        val dropOutlines = effectQuality == EffectQuality.Off
        if (masks.isEmpty() || (!dropExempt && !dropOutlines)) return masks
        var skipped = 0
        for (i in masks.indices) {
            if (shouldSkipMaskLayer(masks[i].targetLayer, dropExempt, dropOutlines)) skipped++
        }
        return when {
            skipped == 0 -> masks
            skipped == masks.size -> emptyList()
            else -> collectKeptMasks(masks, dropExempt, dropOutlines)
        }
    }

    private fun collectKeptMasks(
        masks: List<GpuSubPass>,
        dropExempt: Boolean,
        dropOutlines: Boolean,
    ): List<GpuSubPass> {
        filteredMasks.clear()
        for (i in masks.indices) {
            val pass = masks[i]
            if (!shouldSkipMaskLayer(pass.targetLayer, dropExempt, dropOutlines)) filteredMasks.add(pass)
        }
        return filteredMasks
    }

    private fun shouldSkipMaskLayer(layer: Int, dropExempt: Boolean, dropOutlines: Boolean): Boolean =
        (dropExempt && layer == COVERING_EXEMPT_MASK_LAYER) || (dropOutlines && layer < MASK_LAYER_COUNT)

    override fun waitIdle() {
        flushPendingOffscreenUiPassesSynchronously()
        VulkanBuffers.vkDeviceWaitIdle(device)
    }

    override fun trimMemory() = performTrimMemory()

    override fun destroy() {
        clearPendingOffscreenUiPasses()
        // Presentation frames also own references to the resources freed below. Waiting only for
        // submitted offscreen work leaves those frame slots in flight during direct teardown.
        waitIdle()
        awaitSubmittedOffscreenCommands()
        transferContext.uploadBatcher.disableFrameDeferred()
        graphicsDevice.unregisterReaper(deferredResourceReaper)
        deferredResourceReaper.destroyAll()
        dirtyUniformBlocks.clear()
        sceneScale.release()
        textureUploads.destroy()
        uiRunCache.clear()
        // "Whoever holds the list destroys it": these were constructor-injected, but this class
        // is the only thing that knows the list's full membership.
        renderFeatures.forEach { it.destroy() }
        depthPrePass?.destroy()
        mainDepthDescriptorCache?.destroy()
        sceneDepthPass?.destroy()
        maskPass?.destroy()
        var index = 0
        val count = framebuffers.size
        while (index < count) {
            Vulkan.vkDestroyFramebuffer(device, framebuffers[index])
            index += 1
        }
        swapchainColorFramebuffers.forEach { Vulkan.vkDestroyFramebuffer(device, it) }
        uiFramebuffers.forEach { Vulkan.vkDestroyFramebuffer(device, it) }
        destroyCachedSceneRenderPasses()
        uiRenderPipeline?.destroy()
        uiGlyphRenderPipeline?.destroy()
        offscreenGlyphRenderPipeline?.destroy()
        uiDecoratedGlyphRenderPipeline?.destroy()
        offscreenDecoratedGlyphRenderPipeline?.destroy()
        offscreenQuadRenderPipeline?.destroy()
        offscreenRoundedQuadRenderPipeline?.destroy()
        offscreenTextureRenderPipelines.values.forEach { it.destroy() }
        uiTextureRenderPipelines.values.forEach { it.destroy() }
        uiTargetCompositePipeline?.destroy()
        uiRoundedQuadRenderPipeline?.destroy()
        imagePassExecutor.destroy()
        imagePassTextures.clear()
        textureResources.destroy()
        retiredSamplers.destroyAll()
        createdRenderTargets.toList().forEach { it.destroy() }
        createdRenderTargets.clear()
        if (offscreenFence != 0L) Vulkan.vkDestroyFence(device, offscreenFence)
        if (submittedOffscreenFence != 0L) Vulkan.vkDestroyFence(device, submittedOffscreenFence)
        bufferPools.destroy()
        lineMesh.destroy()
        gpuFrameTimer?.destroy()
        destroyDepthResources()
    }

    /**
     * Internal sizing and format constants for the renderer, plus the neutral textures it
     * substitutes when a material has no map; nothing here is public API.
     */
    companion object {
        internal const val DEPTH_FORMAT = 126 // VkFormat.VK_FORMAT_D32_SFLOAT.value
        internal const val DETAILED_TIMING_WINDOW_FRAMES = 120

        /**
         * How many small primitives to batch into one draw run, and the size its buffers start
         * at -- not a ceiling. A single shape larger than this becomes its own run and
         * `DynamicMesh` grows to fit it, so this only trades draw calls against memory.
         */
        internal const val MAX_UI_QUADS = 256

        /**
         * The size a textured primitive's own mesh starts at: one image is one quad, nine for a
         * nine-slice, not a batch. Every textured primitive owns its mesh (see
         * `textureMeshForPrimitive`), so starting each at [MAX_UI_QUADS] reserved about 55 KB of
         * host-visible memory per primitive and frame slot for a 216-byte quad. A screen of 190
         * images held 21 MB of buffer capacity that way. Small starting buffers reduce host-visible
         * memory pressure while investigating the Android crash in #1118; `DynamicMesh` still grows
         * to fit a larger primitive.
         */
        internal const val TEXTURE_PRIMITIVE_QUADS = 1

        /** Starting size only -- LineMesh grows past it. See DebugLineLayout.INITIAL_LINES. */
        internal const val MAX_DEBUG_LINES = DebugLineLayout.INITIAL_LINES
        internal val clearDepthValue = VkClearDepthStencilValue(depth = 1f, stencil = 0)

        internal val WHITE_RGBA = Color.White

        internal val PLACEHOLDER_TEXTURE = TextureAsset(byteArrayOf(-1, -1, -1, -1), 1, 1)
        internal val NEUTRAL_METALLIC_ROUGHNESS = com.awakekt.awake.render.texture.NeutralPbrTextures.MetallicRoughness
        internal val NEUTRAL_NORMAL = com.awakekt.awake.render.texture.NeutralPbrTextures.Normal
        internal val NEUTRAL_OCCLUSION = com.awakekt.awake.render.texture.NeutralPbrTextures.Occlusion
        internal val NEUTRAL_EMISSIVE = com.awakekt.awake.render.texture.NeutralPbrTextures.Emissive
    }
}

internal fun depthBindingSlot(bindingLayout: BindingLayout): Int =
    bindingLayout.slot(BindingSemantic.ShadowDepth)
