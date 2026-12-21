/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.webgpu.renderer

import com.awakekt.awake.render.command.GpuPassExecutor
import com.awakekt.awake.render.command.GpuPassInput
import com.awakekt.awake.render.command.PreparedDraw
import com.awakekt.awake.render.command.drawsForRecording
import com.awakekt.awake.render.passes.RenderPassSlot
import com.awakekt.awake.render.passes.recordPassFeatures
import com.awakekt.awake.render.passes.recordSceneOpaquePhase
import com.awakekt.awake.render.passes.recordScenePostOpaquePhase
import com.awakekt.awake.render.renderer.RenderDrawStage
import com.awakekt.awake.render.renderer.RenderDrawStages
import com.awakekt.awake.render.texture.RenderTarget
import com.awakekt.awake.webgpu.pipeline.bundles.BundleLayout
import com.awakekt.awake.webgpu.texture.OffscreenRenderTarget
import io.ygdrasil.webgpu.GPULoadOp
import io.ygdrasil.webgpu.GPUStoreOp
import io.ygdrasil.webgpu.GPUTextureFormat
import io.ygdrasil.webgpu.RenderPassColorAttachment
import io.ygdrasil.webgpu.RenderPassDepthStencilAttachment
import io.ygdrasil.webgpu.RenderPassDescriptor
import io.ygdrasil.webgpu.beginRenderPass

/** Transitional adapter while the recording body moves out of extension files. */
internal class RendererGpuPassExecutor(
    internal val renderer: Renderer,
) : GpuPassExecutor {
    /** Count of scaled frames whose upscale and UI overlay were recorded in a single swapchain pass. */
    internal var mergedUpscaleUiPasses: Long = 0L
        private set

    override fun draw(input: GpuPassInput) {
        if (renderer.graphicsDevice.isDeviceLost) {
            renderer.uiRuns = emptyList()
            return
        }
        with(renderer) {
            val stages = drawStages
            stages?.begin(RenderDrawStage.Prepare)
            swapchainManager.syncSurface()
            // Per frame, not per UI pass: a post or upscale step and a UI step sharing a shader would
            // otherwise share a uniform slot, and the last write of the frame wins for both.
            imagePassExecutor.beginPass()
            val renderingContext = graphicsDevice.wgpuContext.renderingContext
            val outputWidth = renderingContext.width.toInt()
            val outputHeight = renderingContext.height.toInt()
            val useWireframe = wireframe && wireframeRenderPipeline != null
            val activeRenderPipeline = if (useWireframe) wireframeRenderPipeline!! else renderPipeline
            val primary = PrimaryPipelineBinding(activeRenderPipeline.handle, useWireframe)
            check(input.resolvedPath) { "WebGPU requires a resolved GpuPassInput." }
            settleShadowArray(input)
            settleMaskTarget(input)
            val scaled = sceneScale.resolve(outputWidth, outputHeight, renderScale)
            val sceneInput = if (scaled == null) input else sceneScale.sceneInput(input, scaled, outputWidth, outputHeight)
            val sceneSampleCount = scaled?.sampleCount ?: swapchainManager.sampleCount
            val reuseMainDepth = canReuseMainDepthForSceneDepth(
                sceneInput,
                sceneSampleCount,
                scaled?.width ?: outputWidth,
                scaled?.height ?: outputHeight,
            )
            val sorted = input.drawsForRecording()
            val encoder = createRenderEncoder()
            stages.next(RenderDrawStage.Prepare, RenderDrawStage.Upload)
            graphicsDevice.frameUniforms.stage(uniformUploads, sceneInput)
            flushUniformUploads()
            com.awakekt.awake.render.passes.prepareFrameResources(
                renderFeatures,
                0,
                com.awakekt.awake.webgpu.texture.TextureUploads(graphicsDevice),
            )
            stages.next(RenderDrawStage.Upload, RenderDrawStage.Record)
            val colorTexture = renderingContext.getCurrentTexture()
            val colorView = colorTexture.createView()
            recordDepthPasses(encoder, input, view = swapchainManager, reuseMainDepth = reuseMainDepth)
            val output = com.awakekt.awake.webgpu.pipeline.WebGpuImagePassParentTarget(
                colorTexture = colorTexture,
                colorView = colorView,
                colorFormat = swapchainManager.imageFormatWebGpu,
                width = outputWidth,
                height = outputHeight,
                isOffscreen = false,
                sampleable = true,
            )
            var uiRecorded = false
            if (scaled == null) {
                val sceneAttachment = SceneAttachment(
                    swapchainManager.multisampleColorView,
                    requireNotNull(swapchainManager.depthTextureView),
                    output,
                    swapchainManager.sampleCount,
                )
                if (reuseMainDepth) {
                    recordSplitMainDepthScene(encoder, sceneAttachment, input, sorted, primary)
                } else {
                    recordScene(encoder, sceneAttachment, input, sorted, primary)
                }
            } else {
                val scaledAttachment = scaled.attachment()
                if (reuseMainDepth) {
                    recordSplitMainDepthScene(encoder, scaledAttachment, sceneInput, sorted, primary)
                } else {
                    recordScene(encoder, scaledAttachment, sceneInput, sorted, primary)
                }
                val upscale = sceneScale.upscale(scaled, outputWidth, outputHeight, sceneUpscaling)
                uiRecorded = recordScaledOutput(
                    encoder = encoder,
                    output = output,
                    upscale = upscale,
                    input = input,
                    opaqueDraws = sorted,
                    primaryPipeline = primary.pipeline,
                )
            }
            recordPostPasses(encoder, input.postPasses)
            if (!uiRecorded) {
                recordUiOverlay(
                    encoder,
                    colorTexture,
                    colorView,
                    sorted,
                    primary.pipeline,
                    input.viewProjection,
                    input.cameraEye,
                )
            }
            // Staged UI is one frame's: a frame that stages none draws none, not the last one again.
            uiRuns = emptyList()
            stages.next(RenderDrawStage.Record, RenderDrawStage.Submit)
            submitRenderCommands(encoder)
            colorView.close()
            presentedColor = PresentedColor(colorTexture, outputWidth, outputHeight, swapchainManager.imageFormatWebGpu)
            gpuFrameTimer?.publish()
            statsCounter.bufferCreationTotals(
                argumentBuffers = retainedBundles.counts.argsBuffersCreated,
                instanceBuffers = bufferPools.creations.instanceBuffers,
                uniformBuffers = bufferPools.creations.uniformSlots,
            )
            val packets = (gpuDrawPreparer as WebGpuDrawPreparer).resolvedDraws
            statsCounter.drawReuseTotals(packets.built, packets.reused, retainedBundles.counts.encoded)
            statsCounter.publish(gpuFrameTimer?.lastMs)
            stages?.end(RenderDrawStage.Submit)
        }
    }

    override fun renderToTexture(target: RenderTarget, input: GpuPassInput) {
        val renderer = this.renderer
        if (renderer.graphicsDevice.isDeviceLost) return
        check(input.resolvedPath) { "WebGPU requires a resolved GpuPassInput." }
        val offscreen = target as OffscreenRenderTarget
        renderer.ensureShadowLayers(input)
        renderer.ensureMaskTarget(target.width, target.height, input, offscreen.sampleCount)
        val reuseMainDepth = renderer.canReuseMainDepthForSceneDepth(
            input,
            offscreen.sampleCount,
            offscreen.width,
            offscreen.height,
        )
        renderer.graphicsDevice.frameUniforms.stage(renderer.uniformUploads, input)
        renderer.flushUniformUploads()
        renderer.imagePassExecutor.beginPass()
        val primary = PrimaryPipelineBinding(pipeline = renderer.renderPipeline.handle, wireframe = false)
        val sorted = input.drawsForRecording()
        val encoder = renderer.createRenderEncoder()
        com.awakekt.awake.render.passes.prepareFrameResources(
            renderer.renderFeatures,
            0,
            com.awakekt.awake.webgpu.texture.TextureUploads(renderer.graphicsDevice),
        )
        recordDepthPasses(encoder, input, view = offscreen, reuseMainDepth = reuseMainDepth)
        if (reuseMainDepth) {
            recordSplitMainDepthScene(encoder, offscreen.attachment(), input, sorted, primary)
        } else {
            recordScene(encoder, offscreen.attachment(), input, sorted, primary)
        }
        recordPostPasses(encoder, input.postPasses)
        renderer.submitRenderCommands(encoder)
    }

    private fun recordDepthPasses(
        encoder: io.ygdrasil.webgpu.GPUCommandEncoder,
        input: GpuPassInput,
        view: Any,
        reuseMainDepth: Boolean,
    ) {
        renderer.depthPrePass?.recordCommands(encoder, input.prePasses, input.environment, view, input.cameraEye)
        renderer.recordSceneDepthPass(encoder, input, reuseMainDepth = reuseMainDepth)
        renderer.recordMaskPass(encoder, input)
    }

    /** The scene pass and its post chain into [attachment], at [attachment]'s own size. */
    private fun recordScene(
        encoder: io.ygdrasil.webgpu.GPUCommandEncoder,
        attachment: SceneAttachment,
        input: GpuPassInput,
        sorted: com.awakekt.awake.render.command.SortedDraws<out PreparedDraw>,
        primary: PrimaryPipelineBinding,
    ) {
        val target = attachment.resolved
        val sceneRect = input.viewport?.clampedTo(target.width.toFloat(), target.height.toFloat())
        val resolveTarget = target.colorView.takeIf { attachment.multisampleColor != null }
        renderer.statsCounter.recordPass()
        val scenePass = encoder.beginRenderPass(
            RenderPassDescriptor(
                colorAttachments = listOf(
                    RenderPassColorAttachment(
                        view = attachment.multisampleColor ?: target.colorView,
                        resolveTarget = resolveTarget,
                        loadOp = GPULoadOp.Clear,
                        clearValue = renderer.clearColorValue(input.environment),
                        storeOp = sceneColorStoreOp(hasResolveTarget = resolveTarget != null),
                    ),
                ),
                depthStencilAttachment = RenderPassDepthStencilAttachment(
                    view = attachment.depth,
                    depthClearValue = 1.0f,
                    depthLoadOp = GPULoadOp.Clear,
                    depthStoreOp = SCENE_DEPTH_STORE_OP,
                ),
            ),
        )
        sceneRect?.let { rect ->
            scenePass.setViewport(rect.x, rect.y, rect.width, rect.height, 0f, 1f)
            scenePass.setScissorRect(rect.x.toUInt(), rect.y.toUInt(), rect.width.toUInt(), rect.height.toUInt())
        }
        recordPassFeatures(
            renderer.renderFeatures,
            RenderPassSlot.Scene,
            renderer.sceneContext(
                scenePass,
                sorted,
                primary.pipeline,
                input.viewProjection,
                input.cameraEye,
                SurfaceSize(target.width, target.height),
                input.environment,
                input,
                retained = renderer.retainedPass(
                    // The depth view, not the colour: a swapchain's colour is a new texture every frame.
                    attachment.depth,
                    BundleLayout(listOf(target.colorFormat), GPUTextureFormat.Depth32Float, attachment.sampleCount),
                ),
            ),
        )
        finishScenePass(encoder, scenePass, target, input)
    }

    /**
     * Splits a 1x scene pass into an opaque depth-storing pass followed by a read-only-depth pass
     * that binds [SceneAttachment.depth] as `SceneDepth`, eliminating the duplicate depth pre-pass.
     */
    private fun recordSplitMainDepthScene(
        encoder: io.ygdrasil.webgpu.GPUCommandEncoder,
        attachment: SceneAttachment,
        input: GpuPassInput,
        sorted: com.awakekt.awake.render.command.SortedDraws<out PreparedDraw>,
        primary: PrimaryPipelineBinding,
    ) {
        recordSplitOpaquePhase(encoder, attachment, input, sorted, primary)
        recordSplitPostOpaquePhase(encoder, attachment, input, sorted, primary)
        renderer.mainDepthReuses += 1L
    }

    private fun recordSplitOpaquePhase(
        encoder: io.ygdrasil.webgpu.GPUCommandEncoder,
        attachment: SceneAttachment,
        input: GpuPassInput,
        sorted: com.awakekt.awake.render.command.SortedDraws<out PreparedDraw>,
        primary: PrimaryPipelineBinding,
    ) {
        val target = attachment.resolved
        renderer.statsCounter.recordPass()
        val opaquePass = encoder.beginRenderPass(
            RenderPassDescriptor(
                colorAttachments = listOf(
                    RenderPassColorAttachment(
                        view = target.colorView,
                        loadOp = GPULoadOp.Clear,
                        clearValue = renderer.clearColorValue(input.environment),
                        storeOp = GPUStoreOp.Store,
                    ),
                ),
                depthStencilAttachment = RenderPassDepthStencilAttachment(
                    view = attachment.depth,
                    depthClearValue = 1.0f,
                    depthLoadOp = GPULoadOp.Clear,
                    depthStoreOp = GPUStoreOp.Store,
                ),
            ),
        )
        recordSceneOpaquePhase(
            renderer.renderFeatures,
            renderer.sceneContext(
                opaquePass,
                sorted,
                primary.pipeline,
                input.viewProjection,
                input.cameraEye,
                SurfaceSize(target.width, target.height),
                input.environment,
                input,
                retained = renderer.retainedPass(
                    attachment.depth,
                    BundleLayout(listOf(target.colorFormat), GPUTextureFormat.Depth32Float, attachment.sampleCount),
                ),
            ),
        )
        opaquePass.end()
    }

    private fun recordSplitPostOpaquePhase(
        encoder: io.ygdrasil.webgpu.GPUCommandEncoder,
        attachment: SceneAttachment,
        input: GpuPassInput,
        sorted: com.awakekt.awake.render.command.SortedDraws<out PreparedDraw>,
        primary: PrimaryPipelineBinding,
    ) {
        val target = attachment.resolved
        renderer.statsCounter.recordPass()
        val postPass = encoder.beginRenderPass(
            RenderPassDescriptor(
                colorAttachments = listOf(
                    RenderPassColorAttachment(
                        view = target.colorView,
                        loadOp = GPULoadOp.Load,
                        storeOp = GPUStoreOp.Store,
                    ),
                ),
                depthStencilAttachment = RenderPassDepthStencilAttachment(
                    view = attachment.depth,
                    depthReadOnly = true,
                ),
            ),
        )
        recordScenePostOpaquePhase(
            renderer.renderFeatures,
            renderer.sceneContext(
                postPass,
                sorted,
                primary.pipeline,
                input.viewProjection,
                input.cameraEye,
                SurfaceSize(target.width, target.height),
                input.environment,
                input,
                activeSceneDepthView = attachment.depth,
            ),
        )
        finishScenePass(encoder, postPass, target, input)
    }

    private fun finishScenePass(
        encoder: io.ygdrasil.webgpu.GPUCommandEncoder,
        scenePass: io.ygdrasil.webgpu.GPURenderPassEncoder,
        target: com.awakekt.awake.webgpu.pipeline.WebGpuImagePassParentTarget,
        input: GpuPassInput,
    ) {
        if (!input.postPassChain.isEmpty) {
            renderer.imagePassExecutor.executeImagePass(
                commandEncoder = encoder,
                currentPassEncoder = scenePass,
                parentTarget = target,
                chain = input.postPassChain,
                stats = renderer.statsCounter,
            ).end()
        } else {
            scenePass.end()
        }
    }

    /**
     * Records a scaled frame's [upscale] onto [output], merging the UI overlay into the same
     * native-resolution swapchain render pass whenever [upscale] draws directly onto [output]
     * with no transient targets or snapshots. Returns whether the UI overlay was already recorded.
     */
    @Suppress("LongParameterList")
    private fun recordScaledOutput(
        encoder: io.ygdrasil.webgpu.GPUCommandEncoder,
        output: com.awakekt.awake.webgpu.pipeline.WebGpuImagePassParentTarget,
        upscale: com.awakekt.awake.render.imagepass.ImagePassChain,
        input: GpuPassInput,
        opaqueDraws: com.awakekt.awake.render.command.SortedDraws<out PreparedDraw>,
        primaryPipeline: com.awakekt.awake.render.command.PipelineHandle,
    ): Boolean {
        val merges = input.postPasses.isEmpty() && renderer.imagePassExecutor.drawsOnlyOnActiveTarget(upscale)
        val hasUiDraws = merges && renderer.uiRenderPipeline != null && renderer.uiRuns.isNotEmpty()
        if (hasUiDraws) {
            renderer.syncUiScreenSizes(output.width.toFloat(), output.height.toFloat())
        }
        renderer.statsCounter.recordPass()
        val pass = encoder.beginRenderPass(
            RenderPassDescriptor(
                colorAttachments = listOf(
                    RenderPassColorAttachment(
                        view = output.colorView,
                        loadOp = GPULoadOp.Clear,
                        clearValue = renderer.clearColorValue(input.environment),
                        storeOp = GPUStoreOp.Store,
                    ),
                ),
            ),
        )
        if (!merges) {
            renderer.imagePassExecutor.executeImagePass(encoder, pass, output, upscale, renderer.statsCounter).end()
            return false
        }
        renderer.imagePassExecutor.recordInOpenPass(pass, output, upscale, renderer.statsCounter)
        if (hasUiDraws) {
            val context = renderer.sceneContext(
                encoder = pass,
                opaqueDraws = opaqueDraws,
                primaryPipeline = primaryPipeline,
                viewProjection = input.viewProjection,
                cameraEye = input.cameraEye,
                surface = SurfaceSize(output.width, output.height),
                commandEncoder = encoder,
                parentTarget = output,
            )
            recordPassFeatures(
                renderer.renderFeatures,
                RenderPassSlot.Ui,
                context,
            )
            context.encoder.end()
        } else {
            pass.end()
        }
        mergedUpscaleUiPasses += 1L
        return true
    }

    /** Records the UI overlay owned by this executor after the scene pass. */
    @Suppress("LongParameterList")
    internal fun recordUiOverlay(
        encoder: io.ygdrasil.webgpu.GPUCommandEncoder,
        colorTexture: io.ygdrasil.webgpu.GPUTexture,
        colorView: io.ygdrasil.webgpu.GPUTextureView,
        opaqueDraws: com.awakekt.awake.render.command.SortedDraws<out com.awakekt.awake.render.command.PreparedDraw>,
        primaryPipeline: com.awakekt.awake.render.command.PipelineHandle,
        viewProjection: com.awakekt.awake.core.math.Mat4,
        cameraEye: com.awakekt.awake.core.math.Vec3f,
    ) {
        val renderer = this.renderer
        val renderingContext = renderer.graphicsDevice.wgpuContext.renderingContext
        if (renderer.uiRenderPipeline == null || renderer.uiRuns.isEmpty()) return

        val width = renderingContext.width.toInt()
        val height = renderingContext.height.toInt()
        renderer.syncUiScreenSizes(width.toFloat(), height.toFloat())
        renderer.statsCounter.recordPass()
        val initialPass = encoder.beginRenderPass(
            RenderPassDescriptor(
                colorAttachments = listOf(
                    RenderPassColorAttachment(
                        view = colorView,
                        loadOp = GPULoadOp.Load,
                        storeOp = GPUStoreOp.Store,
                    ),
                ),
            ),
        )
        val context = renderer.sceneContext(
            encoder = initialPass,
            opaqueDraws = opaqueDraws,
            primaryPipeline = primaryPipeline,
            viewProjection = viewProjection,
            cameraEye = cameraEye,
            surface = SurfaceSize(width, height),
            commandEncoder = encoder,
            parentTarget = com.awakekt.awake.webgpu.pipeline.WebGpuImagePassParentTarget(
                colorTexture = colorTexture,
                colorView = colorView,
                colorFormat = renderer.swapchainManager.imageFormatWebGpu,
                width = width,
                height = height,
                isOffscreen = false,
                sampleable = true,
            ),
        )
        recordPassFeatures(
            renderer.renderFeatures,
            RenderPassSlot.Ui,
            context,
        )
        context.encoder.end()
    }
}

/** Updates every built UI pipeline's screen-size uniform when the target dimensions changed. */
internal fun Renderer.syncUiScreenSizes(width: Float, height: Float) {
    uiRenderPipeline?.writeScreenSize(width, height)
    uiGlyphRenderPipeline?.writeScreenSize(width, height)
    uiDecoratedGlyphRenderPipeline?.writeScreenSize(width, height)
    for (pipeline in uiTextureRenderPipelines.values) {
        pipeline.writeScreenSize(width, height)
    }
    uiRoundedQuadRenderPipeline?.writeScreenSize(width, height)
}

internal class PresentedColor(
    val texture: io.ygdrasil.webgpu.GPUTexture,
    val width: Int,
    val height: Int,
    val format: io.ygdrasil.webgpu.GPUTextureFormat,
)

@Suppress("UnusedParameter")
private fun recordPostPasses(
    encoder: io.ygdrasil.webgpu.GPUCommandEncoder,
    postPasses: List<com.awakekt.awake.render.command.GpuSubPass>,
) {
    if (postPasses.isEmpty()) return
}

/**
 * Store op for the scene colour attachment: discard the transient multisample texture once it
 * resolves into `resolveTarget`, matching Vulkan's `DONT_CARE`.
 */
internal fun sceneColorStoreOp(hasResolveTarget: Boolean): GPUStoreOp =
    if (hasResolveTarget) GPUStoreOp.Discard else GPUStoreOp.Store

/** The scene pass's depth attachment is `RenderAttachment`-only and never read post-pass. */
internal val SCENE_DEPTH_STORE_OP: GPUStoreOp = GPUStoreOp.Discard

/** Ends [done] and begins [following], when a profile is listening. */
private fun RenderDrawStages?.next(done: RenderDrawStage, following: RenderDrawStage) {
    if (this == null) return
    end(done)
    begin(following)
}
