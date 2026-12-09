/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.renderer

import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.render.command.GpuEnvironmentState
import com.awakekt.awake.render.command.GpuPassInput
import com.awakekt.awake.render.command.PreparedDraw
import com.awakekt.awake.render.command.SortedDraws
import com.awakekt.awake.render.passes.RenderPassSlot
import com.awakekt.awake.render.passes.recordSceneOpaquePhase
import com.awakekt.awake.render.passes.recordScenePostOpaquePhase
import com.awakekt.awake.render.pipeline.BindingSemantic
import com.awakekt.awake.render.renderer.GpuFramePart
import com.awakekt.awake.render.renderer.RenderViewport
import com.awakekt.awake.vulkan.Vulkan
import com.awakekt.awake.vulkan.device.GraphicsDevice
import com.awakekt.awake.vulkan.enums.VkFormat
import com.awakekt.awake.vulkan.enums.VkImageLayout
import com.awakekt.awake.vulkan.gen.VulkanCommands
import com.awakekt.awake.vulkan.pipeline.RenderPipeline
import com.awakekt.awake.vulkan.pipeline.createSceneOpaqueStoreDepthRenderPass
import com.awakekt.awake.vulkan.pipeline.createScenePostOpaqueRenderPass
import com.awakekt.awake.vulkan.texture.DepthTarget
import com.awakekt.awake.vulkan.texture.OffscreenRenderTarget

/** Cached Vulkan render passes, descriptor sets, and telemetry for split main-depth reuse. */
internal class SplitMainDepthState(
    graphicsDevice: GraphicsDevice,
    sceneDepthTarget: DepthTarget?,
) {
    var opaqueStoreDepthRenderPass: Long = 0L
    var opaqueStoreDepthFormat: VkFormat = VkFormat.VK_FORMAT_UNDEFINED
    var postOpaqueContinueRenderPass: Long = 0L
    var postOpaqueContinueFormat: VkFormat = VkFormat.VK_FORMAT_UNDEFINED
    var postOpaquePresentRenderPass: Long = 0L
    var postOpaquePresentFormat: VkFormat = VkFormat.VK_FORMAT_UNDEFINED
    val descriptorCache: MainDepthDescriptorCache? = sceneDepthTarget?.let { target ->
        MainDepthDescriptorCache(graphicsDevice, target.descriptorSetLayout, target.sampler)
    }
    var reuses: Long = 0L

    fun destroyRenderPasses(device: Long) {
        if (opaqueStoreDepthRenderPass != 0L) {
            Vulkan.vkDestroyRenderPass(device, opaqueStoreDepthRenderPass)
            opaqueStoreDepthRenderPass = 0L
        }
        if (postOpaqueContinueRenderPass != 0L) {
            Vulkan.vkDestroyRenderPass(device, postOpaqueContinueRenderPass)
            postOpaqueContinueRenderPass = 0L
        }
        if (postOpaquePresentRenderPass != 0L) {
            Vulkan.vkDestroyRenderPass(device, postOpaquePresentRenderPass)
            postOpaquePresentRenderPass = 0L
        }
    }
}

internal val Renderer.mainDepthDescriptorCache: MainDepthDescriptorCache?
    get() = splitMainDepth.descriptorCache

internal val Renderer.mainDepthReuses: Long
    get() = splitMainDepth.reuses

/** Parameters for recording a split 1x scene pass that reuses main-pass depth as `SceneDepth`. */
internal data class SplitSceneTarget(
    val commandBuffer: Long,
    val framebuffer: Long,
    val mainDepthView: Long,
    val phase2RenderPass: Long,
    val sceneWidth: Int,
    val sceneHeight: Int,
    val outputWidth: Int,
    val outputHeight: Int,
    val scaled: OffscreenRenderTarget?,
    val sceneViewport: RenderViewport?,
    val clearRgba: Color,
    val mergeUiIntoScene: Boolean,
    val timer: GpuFrameTimer?,
)

/** Parameters for recording the resolved 3D scene pass (single or split main-depth reuse). */
internal data class ResolvedScenePassRequest(
    val commandBuffer: Long,
    val frameIndex: Int,
    val acquiredImageIndex: Int,
    val reuseMainDepth: Boolean,
    val directPresentPass: Long,
    val mergeUiIntoScene: Boolean,
    val framebuffer: Long,
    val scaled: OffscreenRenderTarget?,
    val sceneWidth: Int,
    val sceneHeight: Int,
    val outputWidth: Int,
    val outputHeight: Int,
    val sceneViewport: RenderViewport?,
    val clearRgba: Color,
    val sorted: SortedDraws<out PreparedDraw>,
    val primary: RenderPipeline,
    val viewProjection: Mat4,
    val cameraEye: Vec3f,
    val environment: GpuEnvironmentState,
    val scenePassInput: GpuPassInput?,
    val timer: GpuFrameTimer?,
)

/** Records the resolved scene pass, splitting into opaque + read-only post-opaque when [ResolvedScenePassRequest.reuseMainDepth] holds. */
internal fun Renderer.recordResolvedScenePass(request: ResolvedScenePassRequest): VulkanFrameContext =
    if (request.reuseMainDepth) {
        recordSplitResolvedScenePass(request)
    } else {
        recordSingleResolvedScenePass(request)
    }

private fun Renderer.recordSplitResolvedScenePass(request: ResolvedScenePassRequest): VulkanFrameContext {
    val mainDepthView = request.scaled?.depthImageView ?: depthImageViews[request.acquiredImageIndex]
    val phase2Pass = if (request.directPresentPass != 0L) {
        ensureScenePostOpaquePresentRenderPass()
    } else {
        ensureScenePostOpaqueContinueRenderPass()
    }
    if (request.mergeUiIntoScene) warmMergedUiPipelines(phase2Pass)
    val context = VulkanFrameContext(
        renderer = this,
        commandBuffer = request.commandBuffer,
        frameIndex = request.frameIndex,
        groupedDrawCalls = request.sorted.opaqueByPipeline,
        transparentDrawCalls = request.sorted.transparent,
        primaryPipeline = request.primary,
        viewProjection = request.viewProjection,
        cameraEye = request.cameraEye,
        environment = request.environment,
        passInput = request.scenePassInput,
        acquiredImageIndex = request.acquiredImageIndex,
        uiTargetRenderPass = if (request.mergeUiIntoScene) phase2Pass else 0L,
    )
    return recordSplitMainDepthScene(
        target = SplitSceneTarget(
            commandBuffer = request.commandBuffer,
            framebuffer = request.framebuffer,
            mainDepthView = mainDepthView,
            phase2RenderPass = phase2Pass,
            sceneWidth = request.sceneWidth,
            sceneHeight = request.sceneHeight,
            outputWidth = request.outputWidth,
            outputHeight = request.outputHeight,
            scaled = request.scaled,
            sceneViewport = request.sceneViewport,
            clearRgba = request.clearRgba,
            mergeUiIntoScene = request.mergeUiIntoScene,
            timer = request.timer,
        ),
        context = context,
    )
}

private fun Renderer.recordSingleResolvedScenePass(request: ResolvedScenePassRequest): VulkanFrameContext {
    if (request.mergeUiIntoScene) warmMergedUiPipelines(request.directPresentPass)
    statsCounter.recordPass()
    VulkanCommands.vkCmdBeginRenderPassColorDepth(
        commandBuffer = request.commandBuffer,
        renderPass = if (request.directPresentPass != 0L) request.directPresentPass else renderPipeline.renderPass,
        framebuffer = request.framebuffer,
        width = request.sceneWidth,
        height = request.sceneHeight,
        r = request.clearRgba.r,
        g = request.clearRgba.g,
        b = request.clearRgba.b,
        a = request.clearRgba.a,
        depth = 1f,
    )
    val singleContext = VulkanFrameContext(
        renderer = this,
        commandBuffer = request.commandBuffer,
        frameIndex = request.frameIndex,
        groupedDrawCalls = request.sorted.opaqueByPipeline,
        transparentDrawCalls = request.sorted.transparent,
        primaryPipeline = request.primary,
        viewProjection = request.viewProjection,
        cameraEye = request.cameraEye,
        environment = request.environment,
        passInput = request.scenePassInput,
        acquiredImageIndex = request.acquiredImageIndex,
        uiTargetRenderPass = if (request.mergeUiIntoScene) request.directPresentPass else 0L,
    )
    setSceneViewportAndScissor(
        request.commandBuffer,
        request.scaled,
        request.sceneViewport,
        request.outputWidth,
        request.outputHeight,
        request.sceneWidth,
        request.sceneHeight,
    )
    bindDepthSets(request.commandBuffer)
    recordSharedPassFeatures(RenderPassSlot.Scene, singleContext.withSurfaceSize(request.sceneWidth, request.sceneHeight))
    finishSceneRenderPass(request.commandBuffer, request.frameIndex, singleContext, request.mergeUiIntoScene, request.timer)
    return singleContext
}

internal fun Renderer.recordSplitMainDepthScene(
    target: SplitSceneTarget,
    context: VulkanFrameContext,
): VulkanFrameContext {
    val commandBuffer = target.commandBuffer
    val phase1Pass = ensureSceneOpaqueStoreDepthRenderPass()
    statsCounter.recordPass()
    VulkanCommands.vkCmdBeginRenderPassColorDepth(
        commandBuffer = commandBuffer,
        renderPass = phase1Pass,
        framebuffer = target.framebuffer,
        width = target.sceneWidth,
        height = target.sceneHeight,
        r = target.clearRgba.r,
        g = target.clearRgba.g,
        b = target.clearRgba.b,
        a = target.clearRgba.a,
        depth = 1f,
    )
    setSceneViewportAndScissor(
        commandBuffer,
        target.scaled,
        target.sceneViewport,
        target.outputWidth,
        target.outputHeight,
        target.sceneWidth,
        target.sceneHeight,
    )
    bindDepthSets(commandBuffer)
    recordSceneOpaquePhase(renderFeatures, context.withSurfaceSize(target.sceneWidth, target.sceneHeight))
    Vulkan.vkCmdEndRenderPass(commandBuffer)

    val cache = requireNotNull(mainDepthDescriptorCache)
    val fallbackSet = requireNotNull(sceneDepthTarget).binding().descriptorSetHandle
    commandRecorder.setEngineDescriptorSet(BindingSemantic.SceneDepth, cache.descriptorSetFor(target.mainDepthView))
    try {
        statsCounter.recordPass()
        VulkanCommands.vkCmdBeginRenderPassEmpty(
            commandBuffer = commandBuffer,
            renderPass = target.phase2RenderPass,
            framebuffer = target.framebuffer,
            width = target.sceneWidth,
            height = target.sceneHeight,
        )
        commandRecorder.beginPass(commandBuffer)
        setSceneViewportAndScissor(
            commandBuffer,
            target.scaled,
            target.sceneViewport,
            target.outputWidth,
            target.outputHeight,
            target.sceneWidth,
            target.sceneHeight,
        )
        bindDepthSets(commandBuffer)
        recordScenePostOpaquePhase(renderFeatures, context.withSurfaceSize(target.sceneWidth, target.sceneHeight))
        finishSceneRenderPass(commandBuffer, context.frameIndex, context, target.mergeUiIntoScene, target.timer)
        splitMainDepth.reuses += 1L
    } finally {
        commandRecorder.setEngineDescriptorSet(BindingSemantic.SceneDepth, fallbackSet)
    }
    return context
}

internal fun Renderer.finishSceneRenderPass(
    commandBuffer: Long,
    frameIndex: Int,
    context: VulkanFrameContext,
    mergeUiIntoScene: Boolean,
    timer: GpuFrameTimer?,
) {
    if (mergeUiIntoScene) {
        val outputWidth = context.surfaceWidth
        val outputHeight = context.surfaceHeight
        timer?.mark(commandBuffer, frameIndex, GpuFramePart.Scene)
        timer?.mark(commandBuffer, frameIndex, GpuFramePart.Post, active = false)
        timer?.mark(commandBuffer, frameIndex, GpuFramePart.Upscale, active = false)
        VulkanCommands.vkCmdSetViewportRect(commandBuffer, 0f, 0f, outputWidth.toFloat(), outputHeight.toFloat(), 0f, 1f)
        VulkanCommands.vkCmdSetScissorRect(commandBuffer, 0, 0, outputWidth, outputHeight)
        recordSharedPassFeatures(RenderPassSlot.Ui, context)
        Vulkan.vkCmdEndRenderPass(commandBuffer)
    } else {
        Vulkan.vkCmdEndRenderPass(commandBuffer)
        timer?.mark(commandBuffer, frameIndex, GpuFramePart.Scene)
    }
}

/** Phase 1 of a split 1x scene pass: clears color/depth, stores both, transitions depth to read-only. */
internal fun Renderer.ensureSceneOpaqueStoreDepthRenderPass(): Long {
    val format = swapchainManager.imageFormat
    if (splitMainDepth.opaqueStoreDepthRenderPass == 0L || splitMainDepth.opaqueStoreDepthFormat != format) {
        if (splitMainDepth.opaqueStoreDepthRenderPass != 0L) {
            Vulkan.vkDestroyRenderPass(device, splitMainDepth.opaqueStoreDepthRenderPass)
            splitMainDepth.opaqueStoreDepthRenderPass = 0L
        }
        splitMainDepth.opaqueStoreDepthRenderPass = createSceneOpaqueStoreDepthRenderPass(graphicsDevice, swapchainManager)
        splitMainDepth.opaqueStoreDepthFormat = format
    }
    return splitMainDepth.opaqueStoreDepthRenderPass
}

/** Phase 2 of a split 1x scene pass: loads color, binds depth read-only, leaves color ready for follow-up passes. */
internal fun Renderer.ensureScenePostOpaqueContinueRenderPass(): Long {
    val format = swapchainManager.imageFormat
    if (splitMainDepth.postOpaqueContinueRenderPass == 0L || splitMainDepth.postOpaqueContinueFormat != format) {
        if (splitMainDepth.postOpaqueContinueRenderPass != 0L) {
            Vulkan.vkDestroyRenderPass(device, splitMainDepth.postOpaqueContinueRenderPass)
            splitMainDepth.postOpaqueContinueRenderPass = 0L
        }
        splitMainDepth.postOpaqueContinueRenderPass = createScenePostOpaqueRenderPass(
            graphicsDevice,
            swapchainManager,
            VkImageLayout.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
        )
        splitMainDepth.postOpaqueContinueFormat = format
    }
    return splitMainDepth.postOpaqueContinueRenderPass
}

/** Phase 2 of a split 1x scene pass transitioning directly to `PRESENT_SRC_KHR` (with or without merged UI). */
internal fun Renderer.ensureScenePostOpaquePresentRenderPass(): Long {
    val format = swapchainManager.imageFormat
    if (splitMainDepth.postOpaquePresentRenderPass == 0L || splitMainDepth.postOpaquePresentFormat != format) {
        if (splitMainDepth.postOpaquePresentRenderPass != 0L) {
            invalidateAlternateUiPipelines()
            Vulkan.vkDestroyRenderPass(device, splitMainDepth.postOpaquePresentRenderPass)
            splitMainDepth.postOpaquePresentRenderPass = 0L
        }
        splitMainDepth.postOpaquePresentRenderPass = createScenePostOpaqueRenderPass(
            graphicsDevice,
            swapchainManager,
            VkImageLayout.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR,
        )
        splitMainDepth.postOpaquePresentFormat = format
    }
    return splitMainDepth.postOpaquePresentRenderPass
}

/** Destroys cached direct-present and split main-depth scene render passes on teardown. */
internal fun Renderer.destroyCachedSceneRenderPasses() {
    if (sceneToPresentRenderPass != 0L) {
        Vulkan.vkDestroyRenderPass(device, sceneToPresentRenderPass)
        sceneToPresentRenderPass = 0L
    }
    splitMainDepth.destroyRenderPasses(device)
}
