/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.renderer

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.render.command.CommandRecorder
import com.awakekt.awake.render.command.GpuEnvironmentState
import com.awakekt.awake.render.command.GpuPassInput
import com.awakekt.awake.render.command.PipelineHandle
import com.awakekt.awake.render.command.PreparedDraw
import com.awakekt.awake.render.imagepass.ImagePassChain
import com.awakekt.awake.render.pipeline.EffectQuality
import com.awakekt.awake.vulkan.pipeline.RenderPipeline
import com.awakekt.awake.vulkan.pipeline.UiPipelineSet
import com.awakekt.awake.vulkan.pipeline.VulkanImagePassParentTarget
import com.awakekt.awake.vulkan.pipeline.VulkanRenderFrameContext

/**
 * Vulkan-side implementation of [VulkanRenderFrameContext] -- the one class bridging the
 * contract interface to real [Renderer] internals. Every member is a one-line delegation,
 * and this is the only file allowed to reference both sides together.
 * Cheap to allocate once per frame (holds references only, copies nothing).
 *
 * Named [VulkanFrameContext] to mirror [WebGpuFrameContext] on the sibling backend.
 */
@Suppress("LongParameterList")
internal class VulkanFrameContext(
    private val renderer: Renderer,
    override val commandBuffer: Long,
    override val frameIndex: Int,
    override val groupedDrawCalls: Map<out PipelineHandle, List<PreparedDraw>>,
    override val transparentDrawCalls: List<PreparedDraw> = emptyList(),
    override val primaryPipeline: RenderPipeline,
    override val viewProjection: Mat4,
    override val cameraEye: Vec3f,
    override val environment: GpuEnvironmentState = GpuEnvironmentState.Default,
    override val passInput: GpuPassInput? = null,
    private val acquiredImageIndex: Int = 0,
    override val surfaceWidth: Int = renderer.swapchainManager.extent.width,
    override val surfaceHeight: Int = renderer.swapchainManager.extent.height,
    private val uiTargetRenderPass: Long = 0L,
) : VulkanRenderFrameContext {
    override val lineMesh get() = renderer.lineMesh
    override val stats get() = renderer.statsCounter
    override val uiRuns get() = renderer.uiRuns
    override val effectQuality: EffectQuality get() = renderer.effectQuality

    /** Copy targeting a scene pass whose extent differs from the swapchain's (scaled or offscreen). */
    fun withSurfaceSize(width: Int, height: Int): VulkanFrameContext =
        if (width == surfaceWidth && height == surfaceHeight) {
            this
        } else {
            VulkanFrameContext(
                renderer = renderer,
                commandBuffer = commandBuffer,
                frameIndex = frameIndex,
                groupedDrawCalls = groupedDrawCalls,
                transparentDrawCalls = transparentDrawCalls,
                primaryPipeline = primaryPipeline,
                viewProjection = viewProjection,
                cameraEye = cameraEye,
                environment = environment,
                passInput = passInput,
                acquiredImageIndex = acquiredImageIndex,
                surfaceWidth = width,
                surfaceHeight = height,
                uiTargetRenderPass = uiTargetRenderPass,
            )
        }

    /** Aimed at [commandBuffer] here, once per pass, clearing cached state for the new render pass. */
    override val recorder: CommandRecorder = renderer.commandRecorder.apply {
        beginPass(this@VulkanFrameContext.commandBuffer)
    }

    override fun uiPipelines(): UiPipelineSet? {
        val quad = renderer.uiRenderPipeline ?: return null
        return UiPipelineSet(
            quad = quad,
            glyph = renderer.uiGlyphRenderPipeline,
            decoratedGlyph = renderer.uiDecoratedGlyphRenderPipeline,
            textures = renderer.uiTextureRenderPipelines,
            roundedQuad = renderer.uiRoundedQuadRenderPipeline,
            fontAtlases = renderer.fontAtlases,
            targetRenderPass = uiTargetRenderPass,
        )
    }

    override fun textureMeshForPrimitive(index: Int) = renderer.textureMeshForPrimitive(index)

    @Suppress("ReturnCount")
    override fun executeImagePass(chain: ImagePassChain, hasMoreImagePasses: Boolean) {
        val uiPipeline = renderer.uiRenderPipeline ?: return
        val swapchain = renderer.swapchainManager
        val framebuffer = renderer.uiFramebuffers.getOrNull(acquiredImageIndex) ?: return
        val colorImage = swapchain.images.getOrNull(acquiredImageIndex) ?: return
        val colorImageView = swapchain.imageViews.getOrNull(acquiredImageIndex) ?: return

        val parentTarget = VulkanImagePassParentTarget(
            framebuffer = framebuffer,
            colorImage = colorImage,
            colorImageView = colorImageView,
            colorFormat = swapchain.imageFormat,
            width = swapchain.extent.width,
            height = swapchain.extent.height,
            isOffscreen = false,
            finalRenderPass = uiPipeline.renderPass,
            sampleable = swapchain.sampleable,
        )

        renderer.imagePassExecutor.executeImagePass(
            commandBuffer = commandBuffer,
            frameIndex = frameIndex,
            parentTarget = parentTarget,
            chain = chain,
            hasMoreImagePasses = hasMoreImagePasses,
            stats = stats,
        )
    }
}
